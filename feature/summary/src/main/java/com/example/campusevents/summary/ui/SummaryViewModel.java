package com.example.campusevents.summary.ui;

import android.content.ContentResolver;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import com.example.campusevents.contract.common.CallHandle;
import com.example.campusevents.contract.common.ResultCode;
import com.example.campusevents.contract.summary.ActivityNote;
import com.example.campusevents.contract.summary.ActivitySummaryApi;
import com.example.campusevents.summary.NoteTextReader;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Owns drafts and in-flight work across rotation. Every delivered result is identity-scoped. */
public final class SummaryViewModel extends ViewModel {
    final MutableLiveData<Integer> changes = new MutableLiveData<>(0);
    String notes = "", summary = "", message = "正在加载活动摘要…";
    long owner, version, pickerOwner;
    boolean dirty, ready, busy;
    private boolean restored;
    private long readSequence, operationSequence;
    private CallHandle reading, operation;
    private ContentResolver pendingResolver;
    private Uri pendingUri;
    private long pendingOwner;
    private final ActivitySummaryApi api;
    private final ExecutorService importer = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    SummaryViewModel(ActivitySummaryApi api) { this.api = api; }

    void restore(Bundle state) {
        if (restored) return;
        restored = true;
        if (state == null) return;
        owner = state.getLong("summary.owner");
        version = state.getLong("summary.version");
        dirty = state.getBoolean("summary.dirty");
        notes = state.getString("summary.notes", "");
        summary = state.getString("summary.result", "");
        pickerOwner = state.getLong("summary.pickerOwner");
    }

    void saveState(Bundle state) {
        state.putLong("summary.owner", owner);
        state.putLong("summary.version", version);
        state.putBoolean("summary.dirty", dirty);
        state.putString("summary.notes", notes);
        state.putString("summary.result", summary);
        state.putLong("summary.pickerOwner", pickerOwner);
    }

    void editNotes(String value) { if (ready && !busy) { notes = value; edited(); } }
    void editSummary(String value) { if (ready && !busy) { summary = value; edited(); } }
    private void edited() { dirty = true; message = "有未保存的修改"; changed(); }

    void load(long eventId, boolean discard) {
        if (busy) return;
        cancelReads();
        long request = readSequence;
        ready = false;
        changed();
        reading = api.get(eventId).enqueue(result -> {
            if (request != readSequence) return;
            reading = null;
            if (!result.success) {
                if (result.code == ResultCode.SESSION_CHANGED || result.code == ResultCode.NOT_LOGGED_IN
                        || result.code == ResultCode.FORBIDDEN) clearDraft();
                message = result.message;
            } else {
                ActivityNote saved = result.data;
                if (discard || owner != saved.userId || !dirty) {
                    accept(saved);
                    message = saved.version == 0 ? "还没有保存过摘要，先记录活动笔记吧" : "已加载保存的笔记与摘要";
                } else {
                    message = version != saved.version ? "保存内容已更新；当前草稿已保留，请重新加载后再保存" : "有未保存的修改";
                }
                ready = true;
            }
            changed();
            if (pendingUri != null) {
                ContentResolver resolver = pendingResolver;
                Uri uri = pendingUri;
                long pickedBy = pendingOwner;
                clearPendingImport();
                if (ready && owner == pickedBy) startImport(resolver, uri, pickedBy);
            }
        });
    }

    void generate(long eventId) {
        if (!ready || busy) return;
        begin("正在提取笔记中的重点语句…");
        long request = operationSequence;
        operation = api.generate(eventId, notes).enqueue(result -> {
            if (request != operationSequence) return;
            busy = false;
            operation = null;
            if (result.success) {
                summary = result.data;
                dirty = true;
                message = "摘要已生成，可编辑；点击保存后持久保存";
            } else handleFailure(result.code, result.message);
            changed();
        });
    }

    void save(long eventId) {
        if (!ready || busy) return;
        begin("正在保存…");
        long request = operationSequence;
        operation = api.save(eventId, notes, summary, version).enqueue(result -> {
            if (request != operationSequence) return;
            busy = false;
            operation = null;
            if (result.success) { accept(result.data); message = "笔记与摘要已保存"; }
            else handleFailure(result.code, result.message);
            changed();
        });
    }

    void importText(ContentResolver resolver, Uri uri) {
        long pickedBy = pickerOwner;
        pickerOwner = 0;
        if (busy || pickedBy == 0 || pickedBy != owner) {
            message = "身份或页面状态已变化，请重新选择笔记文件";
            changed();
            return;
        }
        // A picker result may arrive before onResume's identity query after process restoration.
        if (!ready) {
            pendingResolver = resolver;
            pendingUri = uri;
            pendingOwner = pickedBy;
            return;
        }
        startImport(resolver, uri, pickedBy);
    }

    private void startImport(ContentResolver resolver, Uri uri, long pickedBy) {
        begin("正在导入笔记…");
        long request = operationSequence;
        importer.execute(() -> {
            String text = null;
            String error = null;
            try (InputStream stream = resolver.openInputStream(uri)) {
                text = NoteTextReader.read(stream);
            } catch (Exception failure) {
                error = "导入失败，请选择不超过20000字的UTF-8纯文本文件";
            }
            String imported = text;
            String problem = error;
            main.post(() -> {
                if (request != operationSequence || owner != pickedBy) return;
                busy = false;
                if (problem == null) {
                    notes = imported;
                    summary = "";
                    dirty = true;
                    message = "笔记已导入，点击生成摘要后可编辑并保存";
                } else message = problem;
                changed();
            });
        });
    }

    void status(String text) { message = text; changed(); }

    void identityChanged(long eventId) {
        operationSequence++;
        if (operation != null) operation.cancelDelivery();
        operation = null;
        busy = false;
        clearDraft();
        load(eventId, true);
    }

    private void begin(String text) {
        cancelReads();
        operationSequence++;
        busy = true;
        message = text;
        changed();
    }

    private void handleFailure(ResultCode code, String text) {
        if (code == ResultCode.SESSION_CHANGED || code == ResultCode.NOT_LOGGED_IN || code == ResultCode.FORBIDDEN) {
            clearDraft();
        }
        message = text;
    }

    private void accept(ActivityNote note) {
        owner = note.userId;
        version = note.version;
        notes = note.notes;
        summary = note.summary;
        dirty = false;
    }

    private void clearDraft() {
        clearPendingImport();
        owner = version = pickerOwner = 0;
        notes = summary = "";
        dirty = ready = false;
    }

    private void clearPendingImport() { pendingResolver = null; pendingUri = null; pendingOwner = 0; }

    void cancelReads() {
        readSequence++;
        if (reading != null) reading.cancelDelivery();
        reading = null;
    }

    private void changed() { changes.setValue(changes.getValue() + 1); }

    @Override protected void onCleared() {
        cancelReads();
        operationSequence++;
        clearPendingImport();
        if (operation != null) operation.cancelDelivery();
        importer.shutdownNow();
    }
}

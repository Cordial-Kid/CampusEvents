package com.example.campusevents.summary.ui;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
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
import com.example.campusevents.summary.NotePhotos;
import com.example.campusevents.summary.OcrTextFormatter;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Owns drafts and in-flight work across rotation. Every delivered result is identity-scoped. */
public final class SummaryViewModel extends ViewModel {
    enum Screen { NOTES, PREVIEW, EDIT }

    final MutableLiveData<Integer> changes = new MutableLiveData<>(0);
    String notes = "", summary = "", message = "正在加载活动摘要…";
    long owner, version;
    private long pickerOwner;
    boolean dirty, ready, busy;
    private Screen screen = Screen.PREVIEW;
    /** Cache file handed to the camera app; survives process death through saved state. */
    String capturePath;
    private boolean restored;
    private long readSequence, operationSequence;
    private CallHandle reading, operation;
    private ContentResolver pendingResolver;
    private Uri pendingUri;
    private File pendingTemporary;
    private long pendingOwner;
    private TextRecognizer recognizer;
    private final ActivitySummaryApi api;
    private final ExecutorService decoder = Executors.newSingleThreadExecutor();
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
        screen = Screen.valueOf(state.getString("summary.screen", Screen.PREVIEW.name()));
        pickerOwner = state.getLong("summary.pickerOwner");
        capturePath = state.getString("summary.capturePath");
    }

    void saveState(Bundle state) {
        state.putLong("summary.owner", owner);
        state.putLong("summary.version", version);
        state.putBoolean("summary.dirty", dirty);
        state.putString("summary.notes", notes);
        state.putString("summary.result", summary);
        state.putString("summary.screen", screen.name());
        state.putLong("summary.pickerOwner", pickerOwner);
        state.putString("summary.capturePath", capturePath);
    }

    void editNotes(String value) { if (ready && !busy) { notes = value; edited(); } }
    void editSummary(String value) { if (ready && !busy) { summary = value; edited(); } }
    private void edited() { dirty = true; message = "有未保存的修改"; changed(); }

    Screen screen() {
        return screen == Screen.PREVIEW && summary.trim().isEmpty() ? Screen.NOTES : screen;
    }

    void show(Screen next) {
        if (!ready || busy) return;
        screen = next;
        changed();
    }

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
                if (discard || owner != saved.userId) screen = Screen.PREVIEW;
                if (discard || owner != saved.userId || !dirty) {
                    accept(saved);
                    message = saved.version == 0 ? "" : "已保存";
                } else {
                    message = version != saved.version ? "保存内容已更新；当前草稿已保留，请重新加载后再保存" : "有未保存的修改";
                }
                ready = true;
            }
            changed();
            if (pendingUri != null) {
                ContentResolver resolver = pendingResolver;
                Uri uri = pendingUri;
                File temporary = pendingTemporary;
                long pickedBy = pendingOwner;
                pendingResolver = null;
                pendingUri = null;
                pendingTemporary = null;
                pendingOwner = 0;
                if (ready && owner == pickedBy) startRecognition(resolver, uri, temporary, pickedBy);
                else delete(temporary);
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
                screen = Screen.PREVIEW;
                dirty = true;
                message = "摘要已生成";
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

    /** Reserves a camera output file for the current user; returns null when capture should not start. */
    File prepareCapture(Context context) {
        if (!preparePicker()) return null;
        try {
            File file = NotePhotos.newCaptureFile(context);
            capturePath = file.getAbsolutePath();
            return file;
        } catch (IOException failure) {
            pickerUnavailable("无法准备拍照，请稍后重试");
            return null;
        }
    }

    boolean preparePicker() {
        if (!ready || busy || pickerOwner != 0) return false;
        pickerOwner = owner;
        return true;
    }

    void captureFinished(Context context, boolean saved) {
        File file = capturePath == null ? null : new File(capturePath);
        capturePath = null;
        if (!saved || file == null || !file.isFile() || file.length() == 0) {
            if (saved && pickerOwner != 0) status("相机未保存照片，请重拍或从相册选择图片");
            pickerOwner = 0;
            delete(file);
            return;
        }
        picked(context.getContentResolver(), Uri.fromFile(file), file);
    }

    void imagePicked(ContentResolver resolver, Uri uri) {
        picked(resolver, uri, null);
    }

    void pickerUnavailable(String text) {
        pickerOwner = 0;
        delete(capturePath == null ? null : new File(capturePath));
        capturePath = null;
        status(text);
    }

    private void picked(ContentResolver resolver, Uri uri, File temporary) {
        long pickedBy = pickerOwner;
        pickerOwner = 0;
        if (uri == null) return;
        if (busy || pickedBy == 0 || pickedBy != owner) {
            delete(temporary);
            message = "身份或页面状态已变化，请重新选择图片";
            changed();
            return;
        }
        // A picker/camera result may arrive before onResume's identity query after process restoration.
        if (!ready) {
            pendingResolver = resolver;
            pendingUri = uri;
            pendingTemporary = temporary;
            pendingOwner = pickedBy;
            return;
        }
        startRecognition(resolver, uri, temporary, pickedBy);
    }

    private void startRecognition(ContentResolver resolver, Uri uri, File temporary, long pickedBy) {
        begin("正在识别图片中的文字…");
        long request = operationSequence;
        decoder.execute(() -> {
            Bitmap bitmap;
            int rotation;
            try {
                rotation = NotePhotos.rotationDegrees(resolver, uri);
                bitmap = NotePhotos.decode(resolver, uri);
            } catch (IOException | RuntimeException | OutOfMemoryError failure) {
                delete(temporary);
                main.post(() -> recognized(request, pickedBy, null, "无法读取这张图片，请换一张试试"));
                return;
            }
            delete(temporary);
            main.post(() -> {
                if (request != operationSequence) { bitmap.recycle(); return; }
                String failureMessage = "文字识别失败，请确认图片清晰后重试";
                try {
                    if (recognizer == null) {
                        recognizer = TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
                    }
                    recognizer.process(InputImage.fromBitmap(bitmap, rotation)).addOnCompleteListener(done -> {
                        bitmap.recycle();
                        if (request != operationSequence) return;
                        if (done.isSuccessful()) recognized(request, pickedBy, toNotes(done.getResult()), null);
                        else recognized(request, pickedBy, null, failureMessage);
                    });
                } catch (RuntimeException failure) {
                    bitmap.recycle();
                    recognized(request, pickedBy, null, failureMessage);
                }
            });
        });
    }

    private void recognized(long request, long pickedBy, String text, String problem) {
        if (request != operationSequence || owner != pickedBy) return;
        busy = false;
        if (problem != null) {
            message = problem;
        } else if (text == null || text.trim().isEmpty()) {
            message = "没有识别到文字，请让文字占满画面、光线充足后重拍";
        } else {
            String separator = notes.isEmpty() || notes.endsWith("\n\n") ? ""
                    : notes.endsWith("\n") ? "\n" : "\n\n";
            int available = ActivitySummaryApi.MAX_NOTES_LENGTH - notes.length() - separator.length();
            int added = Math.max(0, Math.min(text.length(), available));
            if (added > 0 && added < text.length() && Character.isHighSurrogate(text.charAt(added - 1))) added--;
            if (added > 0) {
                notes += separator + text.substring(0, added);
                dirty = true;
            }
            if (added < text.length()) {
                message = "笔记已达20000字上限，超出部分未加入";
            } else {
                message = "已识别 " + text.length() + " 字并追加到笔记末尾，请校对后生成摘要";
            }
        }
        changed();
    }

    private static String toNotes(Text result) {
        List<List<String>> blocks = new ArrayList<>();
        for (Text.TextBlock block : result.getTextBlocks()) {
            List<String> lines = new ArrayList<>();
            for (Text.Line line : block.getLines()) lines.add(line.getText());
            blocks.add(lines);
        }
        return OcrTextFormatter.format(blocks);
    }

    private static void delete(File file) {
        //noinspection ResultOfMethodCallIgnored
        if (file != null) file.delete();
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
        clearPendingPhoto();
        delete(capturePath == null ? null : new File(capturePath));
        capturePath = null;
        owner = version = pickerOwner = 0;
        notes = summary = "";
        screen = Screen.PREVIEW;
        dirty = ready = false;
    }

    private void clearPendingPhoto() {
        delete(pendingTemporary);
        pendingResolver = null;
        pendingUri = null;
        pendingTemporary = null;
        pendingOwner = 0;
    }

    void cancelReads() {
        readSequence++;
        if (reading != null) reading.cancelDelivery();
        reading = null;
    }

    private void changed() { changes.setValue(changes.getValue() + 1); }

    @Override protected void onCleared() {
        cancelReads();
        operationSequence++;
        delete(capturePath == null ? null : new File(capturePath));
        clearPendingPhoto();
        if (operation != null) operation.cancelDelivery();
        decoder.shutdown();
        if (recognizer != null) recognizer.close();
    }
}

package com.example.campusevents.summary;

import android.content.ContentValues;
import android.database.Cursor;
import com.example.campusevents.contract.common.AsyncCall;
import com.example.campusevents.contract.common.ResultCode;
import com.example.campusevents.contract.session.Role;
import com.example.campusevents.contract.summary.ActivityNote;
import com.example.campusevents.contract.summary.ActivitySummaryApi;
import com.example.campusevents.platform.data.BusinessException;
import com.example.campusevents.platform.data.DataAccess;
import com.example.campusevents.platform.data.ReadScope;
import com.example.campusevents.platform.db.SchemaContributor;
import com.example.campusevents.platform.invalidation.ChangeTopic;
import com.example.campusevents.platform.port.EventReadPort;

public final class SummaryModule implements ActivitySummaryApi {
    private final DataAccess data;
    private final EventReadPort events;

    public SummaryModule(DataAccess data, EventReadPort events) {
        this.data = data;
        this.events = events;
    }

    public static SchemaContributor schema() { return new SummarySchema(); }
    public ActivitySummaryApi api() { return this; }

    @Override public AsyncCall<ActivityNote> get(long eventId) {
        return data.read(scope -> read(scope, student(scope, eventId), eventId));
    }

    @Override public AsyncCall<String> generate(long eventId, String notes) {
        return data.read(scope -> {
            student(scope, eventId);
            return SummaryEngine.generate(valid(notes, MAX_NOTES_LENGTH, "笔记"));
        });
    }

    @Override public AsyncCall<ActivityNote> save(long eventId, String notes, String summary, long expectedVersion) {
        return data.write(tx -> {
            long userId = student(tx, eventId);
            String cleanNotes = valid(notes, MAX_NOTES_LENGTH, "笔记");
            String cleanSummary = valid(summary, MAX_SUMMARY_LENGTH, "摘要");
            ActivityNote before = read(tx, userId, eventId);
            if (expectedVersion != before.version) {
                throw new BusinessException(ResultCode.STALE_DATA, "摘要已在其他页面更新，请先重新加载再编辑");
            }
            ContentValues values = new ContentValues();
            values.put("notes", cleanNotes);
            values.put("summary", cleanSummary);
            values.put("version", before.version + 1);
            values.put("updatedAt", tx.now());
            String[] args = {Long.toString(userId), Long.toString(eventId)};
            if (before.version == 0) {
                values.put("userId", userId);
                values.put("eventId", eventId);
                tx.db().insertOrThrow("event_notes", null, values);
            } else {
                tx.db().update("event_notes", values, "userId=? AND eventId=?", args);
            }
            tx.invalidate(ChangeTopic.SUMMARY, eventId);
            return read(tx, userId, eventId);
        });
    }

    private long student(ReadScope scope, long eventId) {
        if (scope.actor() == null) throw new BusinessException(ResultCode.NOT_LOGGED_IN, "请登录学生账号后使用个人活动摘要");
        if (scope.actor().role != Role.STUDENT) throw new BusinessException(ResultCode.FORBIDDEN, "活动笔记与摘要仅限学生本人使用");
        events.require(scope, eventId);
        return scope.actor().userId;
    }

    private ActivityNote read(ReadScope scope, long userId, long eventId) {
        try (Cursor cursor = scope.db().rawQuery(
                "SELECT notes,summary,version,updatedAt FROM event_notes WHERE userId=? AND eventId=?",
                new String[]{Long.toString(userId), Long.toString(eventId)})) {
            if (!cursor.moveToFirst()) return new ActivityNote(userId, eventId, "", "", 0, 0);
            return new ActivityNote(userId, eventId, cursor.getString(0), cursor.getString(1), cursor.getLong(2), cursor.getLong(3));
        }
    }

    private static String valid(String text, int limit, String label) {
        if (text == null || text.trim().isEmpty() || text.length() > limit) {
            throw new BusinessException(ResultCode.INVALID_INPUT, label + "须为1–" + limit + "字，且不能全为空白");
        }
        return text.trim();
    }
}

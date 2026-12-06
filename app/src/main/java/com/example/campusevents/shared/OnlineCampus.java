package com.example.campusevents.shared;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Handler;
import android.os.Looper;
import com.example.campusevents.contract.browse.BrowseTimeline;
import com.example.campusevents.contract.browse.EventBrowseApi;
import com.example.campusevents.contract.browse.EventView;
import com.example.campusevents.contract.common.ApiResult;
import com.example.campusevents.contract.common.AsyncCall;
import com.example.campusevents.contract.common.ModuleValue;
import com.example.campusevents.contract.common.ResultCode;
import com.example.campusevents.contract.event.EventAdminApi;
import com.example.campusevents.contract.event.EventFilter;
import com.example.campusevents.contract.event.EventInput;
import com.example.campusevents.contract.event.EventReadApi;
import com.example.campusevents.contract.event.EventRecord;
import com.example.campusevents.contract.event.EventStatus;
import com.example.campusevents.contract.event.SourceType;
import com.example.campusevents.contract.registration.AttendanceApi;
import com.example.campusevents.contract.registration.AttendanceView;
import com.example.campusevents.contract.registration.CancelReason;
import com.example.campusevents.contract.registration.RegistrationApi;
import com.example.campusevents.contract.registration.RegistrationItem;
import com.example.campusevents.contract.registration.RegistrationStatus;
import com.example.campusevents.contract.registration.RegistrationSummary;
import com.example.campusevents.contract.session.Role;
import com.example.campusevents.contract.session.SessionApi;
import com.example.campusevents.contract.session.SessionSnapshot;
import com.example.campusevents.contract.session.UserSnapshot;
import com.example.campusevents.platform.Platform;
import com.example.campusevents.platform.db.CampusDatabase;
import com.example.campusevents.platform.effect.EffectKey;
import com.example.campusevents.platform.invalidation.ChangeSet;
import com.example.campusevents.platform.invalidation.ChangeTopic;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.IOException;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static com.example.campusevents.shared.SharedClient.fields;

/** Remote adapters for the existing Activity, Browse, Registration and Session screens. */
public final class OnlineCampus {
    private static final long REMOTE_OFFSET = 1_000_000_000L;
    private final Platform platform;
    private final EventReadApi cachedEvents;
    private final String origin;
    private final SharedPreferences preferences;
    private final File legacyDatabase;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private volatile String token;
    private volatile UserSnapshot viewer;
    private volatile long generation;

    public OnlineCampus(Context context, String origin, Platform platform, EventReadApi cachedEvents) {
        this.platform = platform;
        this.cachedEvents = cachedEvents;
        this.origin = origin;
        preferences = context.getSharedPreferences("campus_shared", Context.MODE_PRIVATE);
        legacyDatabase = context.getDatabasePath(CampusDatabase.NAME);
        token = origin.equals(preferences.getString("origin", "")) ? preferences.getString("token", "") : "";
    }

    public static boolean isRemoteEvent(long eventId) { return eventId > REMOTE_OFFSET; }
    public static long remoteEventId(long eventId) { return eventId - REMOTE_OFFSET; }
    private static long localId(long remote) { return Math.addExact(REMOTE_OFFSET, remote); }

    SharedClient client() { return new SharedClient(origin, token); }

    public UserSnapshot viewer() { return viewer; }

    public boolean hasLegacyDatabase() { return legacyDatabase.isFile(); }

    public AsyncCall<Integer> importLocalEvents() {
        return call(() -> {
            if (!legacyDatabase.isFile()) return 0;
            List<JSONObject> drafts = new ArrayList<>();
            try (SQLiteDatabase db = SQLiteDatabase.openDatabase(legacyDatabase.getPath(), null, SQLiteDatabase.OPEN_READONLY);
                 Cursor row = db.rawQuery("SELECT title,location,description,startAt,endAt,registrationDeadline,capacity,category,"
                         + "sourceType,sourceName,sourceUrl FROM events WHERE status='ACTIVE' ORDER BY id", null)) {
                while (row.moveToNext()) {
                    drafts.add(fields("title", row.getString(0), "location", row.getString(1), "description", row.getString(2),
                            "start_at", row.getLong(3), "end_at", row.getLong(4), "deadline", row.getLong(5),
                            "capacity", row.getInt(6), "category", row.getString(7),
                            "source_type", row.getString(8), "source_name", row.getString(9), "source_url", row.getString(10)));
                }
            }
            int added = 0;
            for (int start = 0; start < drafts.size(); start += 100) {
                int end = Math.min(drafts.size(), start + 100);
                JSONObject response = client().request("POST", "/api/events/import", fields("events", new JSONArray(drafts.subList(start, end))));
                added += response.getInt("added");
            }
            if (added > 0) platform.invalidation().publishCommitted(Collections.singletonList(new ChangeSet(ChangeTopic.EVENT_CONTENT, 0)));
            return added;
        });
    }

    public void attendanceChanged(long id) {
        platform.invalidation().publishCommitted(Collections.singletonList(new ChangeSet(ChangeTopic.REGISTRATION, id)));
    }

    public SessionApi session() {
        return new SessionApi() {
            @Override public AsyncCall<SessionSnapshot> register(String username, String name, String password) {
                return call(() -> authenticate("/api/register", fields("username", username.trim(), "name", name.trim(), "password", password)), true);
            }
            @Override public AsyncCall<SessionSnapshot> login(String username, String password) {
                return call(() -> authenticate("/api/login", fields("username", username.trim(), "password", password)), true);
            }
            @Override public AsyncCall<SessionSnapshot> logout() {
                return call(() -> {
                    if (!token.isEmpty()) {
                        try { client().request("POST", "/api/logout", fields()); }
                        catch (SharedClient.HttpError failure) { if (failure.code != 401) throw failure; }
                    }
                    return applySession("", null);
                }, true);
            }
            @Override public AsyncCall<SessionSnapshot> current() {
                return call(() -> {
                    if (token.isEmpty()) return reflect(null);
                    try {
                        return reflect(decodeUser(client().get("/api/events").optJSONObject("user")));
                    } catch (SharedClient.HttpError failure) {
                        if (failure.code == 401) return applySession("", null);
                        throw failure;
                    } catch (IOException unavailable) {
                        SessionSnapshot saved = await(platform.sessionApi().current());
                        viewer = saved.user;
                        return saved;
                    }
                }, true);
            }
            @Override public AsyncCall<List<UserSnapshot>> listDemoUsers() { return call(OnlineCampus::unsupported); }
            @Override public AsyncCall<SessionSnapshot> switchDemoUser(long id) { return call(OnlineCampus::unsupported); }
        };
    }

    public EventReadApi reads() {
        return new EventReadApi() {
            @Override public AsyncCall<List<EventRecord>> list(EventFilter filter) {
                return call(() -> {
                    List<EventRecord> result = new ArrayList<>();
                    for (EventView entry : timeline(filter).events) result.add(entry.event);
                    return result;
                });
            }
            @Override public AsyncCall<EventRecord> get(long eventId) { return call(() -> load().entry(eventId).event); }
        };
    }

    public EventAdminApi admin() {
        return new EventAdminApi() {
            @Override public AsyncCall<EventRecord> create(EventInput input) {
                return call(() -> {
                    long created = client().request("POST", "/api/events", eventInput(input, 0)).getLong("id");
                    return eventChanged(localId(created));
                });
            }
            @Override public AsyncCall<EventRecord> update(long id, long version, EventInput input) {
                return call(() -> {
                    client().request("PUT", eventPath(id), eventInput(input, version));
                    return eventChanged(id);
                });
            }
            @Override public AsyncCall<EventRecord> cancel(long id, long version) {
                return call(() -> {
                    client().request("POST", eventPath(id) + "/cancel", fields("version", version));
                    return eventChanged(id);
                });
            }
        };
    }

    public EventBrowseApi browse() {
        return new EventBrowseApi() {
            @Override public AsyncCall<BrowseTimeline> timeline(EventFilter filter) {
                return call(() -> OnlineCampus.this.timeline(filter));
            }
            @Override public AsyncCall<List<EventView>> list(EventFilter filter) {
                return call(() -> OnlineCampus.this.timeline(filter).events);
            }
            @Override public AsyncCall<EventView> detail(long id) {
                return call(() -> {
                    try {
                        Snapshot snapshot = load();
                        return snapshot.entry(id).view(snapshot.now);
                    } catch (SharedClient.HttpError failure) { throw failure; }
                    catch (IOException unavailable) {
                        return cachedView(await(cachedEvents.get(id)));
                    }
                });
            }
        };
    }

    public RegistrationApi registration() {
        return new RegistrationApi() {
            @Override public AsyncCall<RegistrationSummary> getSummary(long id) {
                return call(() -> load().entry(id).summary());
            }
            @Override public AsyncCall<RegistrationSummary> register(long id) { return changeRegistration(id, "/register"); }
            @Override public AsyncCall<RegistrationSummary> cancelRegistration(long id) { return changeRegistration(id, "/unregister"); }
            @Override public AsyncCall<List<RegistrationItem>> listMine() {
                return call(() -> {
                    Snapshot snapshot = load();
                    requireStudent();
                    List<RegistrationItem> items = new ArrayList<>();
                    for (Entry entry : snapshot.entries) {
                        if (entry.summary().myStatus != RegistrationStatus.NONE) items.add(entry.registrationItem());
                    }
                    return items;
                });
            }
        };
    }

    public AttendanceApi attendance() {
        return new AttendanceApi() {
            @Override public AsyncCall<AttendanceView> get(long id) { return call(() -> attendanceFor(id)); }
            @Override public AsyncCall<AttendanceView> checkIn(long id) {
                return call(() -> { throw new Rejected(ResultCode.INVALID_INPUT, "请选择拍照或 NFC 签到"); });
            }
            @Override public AsyncCall<AttendanceView> submitFeedback(long id, int rating, String feedback) {
                return call(() -> {
                    client().request("POST", eventPath(id) + "/feedback", fields("rating", rating, "feedback", feedback.trim()));
                    attendanceChanged(id);
                    return attendanceFor(id);
                });
            }
        };
    }

    private AttendanceView attendanceFor(long id) throws Exception {
        Snapshot snapshot = load();
        requireStudent();
        return snapshot.entry(id).attendance(viewer.userId, snapshot.now);
    }

    private void requireStudent() throws Rejected {
        if (viewer == null) throw new Rejected(ResultCode.NOT_LOGGED_IN, "请先登录");
        if (viewer.role != Role.STUDENT) throw new Rejected(ResultCode.FORBIDDEN, "此操作仅限学生");
    }

    private AsyncCall<RegistrationSummary> changeRegistration(long id, String suffix) {
        return call(() -> {
            client().request("POST", eventPath(id) + suffix, fields());
            attendanceChanged(id);
            return load().entry(id).summary();
        });
    }

    private EventRecord eventChanged(long id) throws Exception {
        platform.invalidation().publishCommitted(Collections.singletonList(new ChangeSet(ChangeTopic.EVENT_CONTENT, id)));
        return load().entry(id).event;
    }

    private static String eventPath(long id) throws Rejected {
        if (!isRemoteEvent(id)) throw new Rejected(ResultCode.EVENT_NOT_FOUND, "该活动不在当前活动库中");
        return "/api/events/" + remoteEventId(id);
    }

    private static JSONObject eventInput(EventInput input, long version) {
        return fields("title", input.title, "location", input.location, "description", input.description,
                "start_at", input.startAt, "end_at", input.endAt, "deadline", input.registrationDeadline,
                "capacity", input.capacity, "category", input.category, "version", version,
                "source_type", input.sourceType.name(), "source_name", input.sourceName, "source_url", input.sourceUrl);
    }

    private SessionSnapshot authenticate(String path, JSONObject body) throws Exception {
        JSONObject response = new SharedClient(origin, "").request("POST", path, body);
        return applySession(response.getString("token"), decodeUser(response.getJSONObject("user")));
    }

    private SessionSnapshot applySession(String updated, UserSnapshot user) throws Exception {
        token = updated;
        generation++;
        preferences.edit().putString("origin", origin).putString("token", updated).apply();
        return reflect(user);
    }

    private SessionSnapshot reflect(UserSnapshot user) throws Exception {
        SessionSnapshot local = await(platform.reflectSession(user));
        viewer = local.user;
        return local;
    }

    private static UserSnapshot decodeUser(JSONObject user) throws JSONException {
        return user == null ? null : new UserSnapshot(localId(user.getLong("id")), user.getString("name"),
                "admin".equals(user.getString("role")) ? Role.ADMIN : Role.STUDENT);
    }

    private Snapshot load() throws Exception {
        JSONObject data = client().get("/api/events");
        UserSnapshot user = decodeUser(data.optJSONObject("user"));
        // A restored token may be used by the first activity request before the shell's session read finishes.
        if ((viewer == null) != (user == null) || viewer != null && user != null && viewer.userId != user.userId) reflect(user);
        JSONArray items = data.getJSONArray("events");
        List<Entry> entries = new ArrayList<>(items.length());
        for (int i = 0; i < items.length(); i++) entries.add(new Entry(items.getJSONObject(i)));
        cache(entries);
        return new Snapshot(entries, data.optLong("now", System.currentTimeMillis()), user);
    }

    private BrowseTimeline timeline(EventFilter filter) throws Exception {
        List<EventView> rows = new ArrayList<>();
        try {
            Snapshot snapshot = load();
            for (Entry entry : snapshot.entries) if (matching(entry.event, filter)) rows.add(entry.view(snapshot.now));
            return new BrowseTimeline(snapshot.user, rows);
        } catch (SharedClient.HttpError failure) { throw failure; }
        catch (IOException unavailable) {
            for (EventRecord event : await(cachedEvents.list(filter))) {
                if (isRemoteEvent(event.id)) rows.add(cachedView(event));
            }
            if (rows.isEmpty()) throw unavailable;
            return new BrowseTimeline(viewer, rows);
        }
    }

    private static EventView cachedView(EventRecord event) {
        return new EventView(event, System.currentTimeMillis(), ModuleValue.notReady(), ModuleValue.notReady());
    }

    private static boolean matching(EventRecord event, EventFilter filter) {
        if (filter == null) return true;
        if (!filter.includeCancelled && event.status == EventStatus.CANCELLED) return false;
        if (filter.startAtFrom != null && event.startAt < filter.startAtFrom) return false;
        if (filter.startAtUntil != null && event.startAt >= filter.startAtUntil) return false;
        if (filter.category != null && !filter.category.equals(event.category)) return false;
        if (filter.keyword == null) return true;
        String keyword = filter.keyword.toLowerCase(Locale.ROOT);
        return event.title.toLowerCase(Locale.ROOT).contains(keyword) || event.location.toLowerCase(Locale.ROOT).contains(keyword);
    }

    private void cache(List<Entry> entries) throws Exception {
        await(platform.dataAccess().write(tx -> {
            boolean changed = false;
            for (Entry entry : entries) {
                EventRecord event = entry.event;
                ContentValues data = new ContentValues();
                data.put("title", event.title); data.put("description", event.description); data.put("location", event.location);
                data.put("startAt", event.startAt); data.put("endAt", event.endAt);
                data.put("registrationDeadline", event.registrationDeadline);
                data.put("capacity", event.capacity); data.put("category", event.category);
                data.put("sourceType", event.sourceType.name()); data.put("sourceName", event.sourceName); data.put("sourceUrl", event.sourceUrl);
                data.put("status", event.status.name()); data.put("createdBy", event.createdBy);
                data.put("createdAt", event.createdAt); data.put("updatedAt", event.updatedAt); data.put("version", event.version);
                String[] id = {Long.toString(event.id)};
                try (android.database.Cursor present = tx.db().rawQuery("SELECT version FROM events WHERE id=?", id)) {
                    if (present.moveToFirst()) {
                        if (present.getLong(0) == event.version) continue;
                        tx.db().update("events", data, "id=?", id);
                    } else {
                        data.put("id", event.id);
                        tx.db().insertOrThrow("events", null, data);
                    }
                }
                changed = true;
            }
            if (changed) tx.requestEffect(EffectKey.REMINDER_RECONCILE);
            return null;
        }));
    }

    private static <T> T await(AsyncCall<T> request) throws Exception {
        AtomicReference<ApiResult<T>> result = new AtomicReference<>();
        CountDownLatch delivered = new CountDownLatch(1);
        request.enqueue(value -> { result.set(value); delivered.countDown(); });
        if (!delivered.await(10, TimeUnit.SECONDS)) throw new Rejected(ResultCode.DATABASE_ERROR, "本机缓存暂不可用");
        ApiResult<T> value = result.get();
        if (!value.success) throw new Rejected(value.code, value.message);
        return value.data;
    }

    private interface Task<T> { T run() throws Exception; }

    private <T> AsyncCall<T> call(Task<T> task) { return call(task, false); }

    private <T> AsyncCall<T> call(Task<T> task, boolean sessionRequest) {
        AtomicBoolean enqueued = new AtomicBoolean();
        return callback -> {
            if (!enqueued.compareAndSet(false, true)) throw new IllegalStateException("Request already enqueued");
            AtomicBoolean cancelled = new AtomicBoolean();
            long captured = generation;
            io.execute(() -> {
                ApiResult<T> result;
                try {
                    if (!sessionRequest && captured != generation) throw new Rejected(ResultCode.SESSION_CHANGED, "账号已切换，请刷新");
                    result = ApiResult.ok(task.run());
                } catch (Rejected failure) {
                    result = ApiResult.failure(failure.code, failure.getMessage());
                } catch (SharedClient.HttpError failure) {
                    int code = failure.code;
                    if (code == 401 && !sessionRequest && !token.isEmpty()) {
                        try { applySession("", null); }
                        catch (Exception ignored) { }
                    }
                    ResultCode resultCode = code == 401 ? (sessionRequest ? ResultCode.INVALID_CREDENTIALS : ResultCode.NOT_LOGGED_IN)
                            : code == 403 ? ResultCode.FORBIDDEN
                            : code == 404 ? ResultCode.EVENT_NOT_FOUND : code == 409 ? ResultCode.STALE_DATA : ResultCode.INVALID_INPUT;
                    result = ApiResult.failure(resultCode, failure.getMessage());
                } catch (Exception failure) {
                    result = ApiResult.failure(ResultCode.INTERNAL_ERROR, "暂时无法连接活动服务，请刷新重试");
                }
                ApiResult<T> completed = result;
                main.post(() -> {
                    if (cancelled.get()) return;
                    if (!sessionRequest && captured != generation) {
                        callback.onResult(ApiResult.failure(ResultCode.SESSION_CHANGED, "账号已切换，请刷新"));
                    } else callback.onResult(completed);
                });
            });
            return () -> cancelled.set(true);
        };
    }

    private static <T> T unsupported() throws Rejected { throw new Rejected(ResultCode.FORBIDDEN, "请使用账号和密码登录"); }

    private static final class Rejected extends Exception {
        final ResultCode code;
        Rejected(ResultCode code, String message) { super(message); this.code = code; }
    }

    private static final class Snapshot {
        final List<Entry> entries;
        final long now;
        final UserSnapshot user;
        Snapshot(List<Entry> entries, long now, UserSnapshot user) {
            this.entries = entries; this.now = now; this.user = user;
        }
        Entry entry(long id) throws Rejected {
            for (Entry entry : entries) if (entry.event.id == id) return entry;
            throw new Rejected(ResultCode.EVENT_NOT_FOUND, "活动不存在或已移除");
        }
    }

    private static final class Entry {
        final JSONObject data;
        final EventRecord event;
        Entry(JSONObject data) throws JSONException {
            this.data = data;
            event = new EventRecord(localId(data.getLong("id")), data.getString("title"), data.getString("description"),
                    data.getString("location"), data.getLong("start_at"), data.getLong("end_at"), data.getLong("deadline"),
                    data.getInt("capacity"), data.getString("category"), SourceType.valueOf(data.optString("source_type", "MANUAL")),
                    data.optString("source_name", ""), data.optString("source_url", ""),
                    data.optInt("cancelled") == 1 ? EventStatus.CANCELLED : EventStatus.ACTIVE, 1,
                    data.optLong("created_at"), data.optLong("updated_at"), data.getLong("version"));
        }
        RegistrationSummary summary() {
            boolean cancelled = event.status == EventStatus.CANCELLED;
            boolean active = data.optBoolean("registered") && !cancelled;
            RegistrationStatus status = active ? RegistrationStatus.REGISTERED
                    : data.isNull("registered_at") && !data.optBoolean("registered") ? RegistrationStatus.NONE : RegistrationStatus.CANCELLED;
            CancelReason reason = status != RegistrationStatus.CANCELLED ? CancelReason.NONE
                    : cancelled ? CancelReason.EVENT_CANCELLED : CancelReason.USER_CANCELLED;
            int count = cancelled ? 0 : data.optInt("registered_count");
            boolean canRegister = data.optBoolean("can_register");
            ResultCode rejection = canRegister ? ResultCode.OK : cancelled ? ResultCode.EVENT_CANCELLED
                    : active ? ResultCode.ALREADY_REGISTERED : count >= event.capacity ? ResultCode.EVENT_FULL : ResultCode.REGISTRATION_CLOSED;
            return new RegistrationSummary(count, Math.max(0, event.capacity - count), status, reason, canRegister, rejection, data.optBoolean("can_cancel"));
        }
        EventView view(long now) { return new EventView(event, now, ModuleValue.ready(summary()), ModuleValue.notReady()); }
        RegistrationItem registrationItem() {
            RegistrationSummary summary = summary();
            return new RegistrationItem(event.id, event, summary.myStatus, summary.cancelReason,
                    data.optLong("registered_at", event.startAt), data.isNull("cancelled_at") ? null : data.optLong("cancelled_at"));
        }
        AttendanceView attendance(long userId, long now) {
            Long at = data.isNull("checked_at") ? null : data.optLong("checked_at");
            Integer rating = data.isNull("rating") ? null : data.optInt("rating");
            boolean open = data.optBoolean("can_check_in");
            boolean active = summary().myStatus == RegistrationStatus.REGISTERED;
            String photo = data.optString("photo_state", "");
            String message = at != null ? "已签到，可以提交反馈" : !active ? "仅有效报名可签到"
                    : "pending".equals(photo) ? "照片待管理员审核"
                    : open ? "rejected".equals(photo) ? "照片已驳回，可重拍或使用 NFC" : "签到开放中"
                    : now < event.startAt ? "活动开始后可签到" : "活动已结束，签到已关闭";
            return new AttendanceView(userId, at, rating, data.optString("feedback", ""), open,
                    at != null && active, message);
        }
    }
}

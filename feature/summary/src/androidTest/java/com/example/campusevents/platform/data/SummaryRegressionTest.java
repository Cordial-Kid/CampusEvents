package com.example.campusevents.platform.data;

import android.content.Context;
import android.content.ContextWrapper;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.example.campusevents.contract.common.*;
import com.example.campusevents.contract.event.*;
import com.example.campusevents.contract.summary.*;
import com.example.campusevents.platform.db.*;
import com.example.campusevents.platform.invalidation.DataInvalidation;
import com.example.campusevents.platform.port.EventReadPort;
import com.example.campusevents.summary.SummaryModule;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.*;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class SummaryRegressionTest {
    private Context context;
    private SerialDataAccess data;
    private ActivitySummaryApi api;
    private static final EventRecord EVENT = new EventRecord(1, "摘要测试", "介绍", "教室", 10, 20, 5,
            10, "TECH", SourceType.MANUAL, "测试数据", "", EventStatus.ACTIVE, 1, 0, 0, 1);
    private final SchemaContributor fixture = new SchemaContributor() {
        public String id() { return "events-fixture"; }
        public void create(SQLiteDatabase db) { db.execSQL("CREATE TABLE events(id INTEGER PRIMARY KEY)"); db.execSQL("INSERT INTO events VALUES(1)"); }
        public void migrate(SQLiteDatabase db, int oldVersion, int newVersion) {}
    };
    private final EventReadPort events = new EventReadPort() {
        public EventRecord require(ReadScope s, long id) {
            if (id != 1) throw new BusinessException(ResultCode.EVENT_NOT_FOUND, "活动不存在");
            return EVENT;
        }
        public List<EventRecord> list(ReadScope s, EventFilter filter) { return Collections.singletonList(EVENT); }
    };

    @Before public void setUp() throws Exception {
        Context base = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File directory = new File(base.getCacheDir(), "summary-test-" + UUID.randomUUID());
        assertTrue(directory.mkdirs());
        context = new ContextWrapper(base) {
            @Override public Context getApplicationContext() { return this; }
            @Override public File getDatabasePath(String name) { return new File(directory, name); }
            @Override public SQLiteDatabase openOrCreateDatabase(String name, int mode, SQLiteDatabase.CursorFactory factory) {
                return SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name), factory);
            }
            @Override public SQLiteDatabase openOrCreateDatabase(String name, int mode, SQLiteDatabase.CursorFactory factory, android.database.DatabaseErrorHandler handler) {
                return SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name).getPath(), factory, handler);
            }
        };
        open();
    }

    private void open() throws Exception {
        data = new SerialDataAccess(new CampusDatabase(context, Arrays.asList(fixture, SummaryModule.schema())), new DataInvalidation());
        api = new SummaryModule(data, events).api();
        data.start();
        assertTrue(await(data.current()).success);
    }
    private void close() throws Exception { data.close(); assertTrue(data.awaitClosed(10, TimeUnit.SECONDS)); }
    @After public void tearDown() throws Exception {
        close();
        File file = context.getDatabasePath(CampusDatabase.NAME);
        SQLiteDatabase.deleteDatabase(file);
        file.getParentFile().delete();
    }

    @Test public void generatedPreviewIsEditableAndSurvivesReopening() throws Exception {
        await(data.login("student_a", "Student123!"));
        assertEquals(0, await(api.get(1)).data.version);
        assertTrue(await(api.generate(1, "学习数据库事务。记录活动收获。")).success);
        assertEquals("", await(api.get(1)).data.summary);
        assertTrue(await(api.save(1, "学习数据库事务。", "手动编辑后的摘要", 0)).success);
        close(); open();
        ActivityNote saved = await(api.get(1)).data;
        assertEquals("手动编辑后的摘要", saved.summary);
        assertEquals("学习数据库事务。", saved.notes);
        assertEquals(1, saved.version);
    }

    @Test public void studentsAreIsolatedAndOtherRolesCannotReadOrWrite() throws Exception {
        assertEquals(ResultCode.NOT_LOGGED_IN, await(api.get(1)).code);
        await(data.login("admin", "Admin123!"));
        assertEquals(ResultCode.FORBIDDEN, await(api.save(1, "笔记", "摘要", 0)).code);
        assertEquals(ResultCode.FORBIDDEN, await(api.generate(1, "笔记")).code);
        await(data.login("student_a", "Student123!"));
        assertTrue(await(api.save(1, "甲笔记", "甲摘要", 0)).success);
        await(data.login("student_b", "Student123!"));
        assertEquals("", await(api.get(1)).data.summary);
        assertTrue(await(api.save(1, "乙笔记", "乙摘要", 0)).success);
        await(data.login("student_a", "Student123!"));
        assertEquals("甲摘要", await(api.get(1)).data.summary);
    }

    @Test public void staleSavesAndInvalidInputDoNotOverwriteSavedNotes() throws Exception {
        await(data.login("student_a", "Student123!"));
        assertTrue(await(api.save(1, "原笔记", "原摘要", 0)).success);
        assertEquals(ResultCode.STALE_DATA, await(api.save(1, "旧页面", "旧内容", 0)).code);
        assertEquals(ResultCode.INVALID_INPUT, await(api.save(1, " ", "摘要", 1)).code);
        assertEquals(ResultCode.INVALID_INPUT, await(api.generate(1, String.join("", Collections.nCopies(20001, "字")))).code);
        assertEquals(ResultCode.EVENT_NOT_FOUND, await(api.save(999, "笔记", "摘要", 0)).code);
        assertEquals("原摘要", await(api.get(1)).data.summary);
        assertEquals(2, await(api.save(1, "新笔记", "新摘要", 1)).data.version);
    }

    @Test public void upgradesV1AndV2WithoutLosingExistingRows() throws Exception {
        close();
        for (int oldVersion : new int[]{1, 2}) {
            SQLiteDatabase.deleteDatabase(context.getDatabasePath(CampusDatabase.NAME));
            SQLiteOpenHelper old = new SQLiteOpenHelper(context, CampusDatabase.NAME, null, oldVersion) {
                public void onCreate(SQLiteDatabase db) {
                    db.execSQL("CREATE TABLE users(id INTEGER PRIMARY KEY,displayName TEXT,role TEXT)");
                    db.execSQL("INSERT INTO users VALUES(2,'学生甲','STUDENT')");
                    db.execSQL("CREATE TABLE app_session(singletonId INTEGER PRIMARY KEY,currentUserId INTEGER,epoch INTEGER)");
                    db.execSQL("INSERT INTO app_session VALUES(1,2,7)");
                    db.execSQL("CREATE TABLE system_effects(effectKey TEXT PRIMARY KEY,requestedVersion INTEGER DEFAULT 0,appliedVersion INTEGER DEFAULT 0,attempts INTEGER DEFAULT 0,lastError TEXT DEFAULT '',updatedAt INTEGER)");
                    fixture.create(db);
                }
                public void onUpgrade(SQLiteDatabase db, int before, int after) { throw new AssertionError(); }
            };
            old.getWritableDatabase(); old.close();
            CampusDatabase upgraded = new CampusDatabase(context, Arrays.asList(fixture, SummaryModule.schema()));
            SQLiteDatabase db = upgraded.getWritableDatabase();
            try (Cursor rows = db.rawQuery("SELECT currentUserId,epoch FROM app_session", null)) {
                assertTrue(rows.moveToFirst()); assertTrue(rows.isNull(0)); assertEquals(8, rows.getLong(1));
            }
            db.execSQL("INSERT INTO event_notes VALUES(2,1,'旧库升级后的笔记','摘要',1,100)");
            try (Cursor fk = db.rawQuery("PRAGMA foreign_key_check", null)) { assertFalse(fk.moveToFirst()); }
            upgraded.close();
        }
        open();
    }

    private <T> ApiResult<T> await(AsyncCall<T> call) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<ApiResult<T>> result = new AtomicReference<>();
        call.enqueue(value -> { result.set(value); done.countDown(); });
        assertTrue(done.await(10, TimeUnit.SECONDS));
        return result.get();
    }
}

package com.example.campusevents.platform.data;

import android.content.Context;
import android.content.ContextWrapper;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.example.campusevents.contract.common.*;
import com.example.campusevents.contract.session.*;
import com.example.campusevents.platform.db.*;
import com.example.campusevents.platform.invalidation.DataInvalidation;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.*;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class AccountRegressionTest {
    private Context context;
    private SerialDataAccess data;
    private final SchemaContributor schema = new SchemaContributor() {
        public String id() { return "account-test-data"; }
        public void create(SQLiteDatabase db) { db.execSQL("CREATE TABLE test_notes(userId INTEGER REFERENCES users(id),content TEXT)"); }
        public void migrate(SQLiteDatabase db, int before, int after) {}
    };
    @Before public void setUp() throws Exception {
        Context base = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File directory = new File(base.getCacheDir(), "accounts-" + UUID.randomUUID());
        assertTrue(directory.mkdirs());
        context = new ContextWrapper(base) {
            @Override public Context getApplicationContext() { return this; }
            @Override public File getDatabasePath(String name) { return new File(directory, name); }
            @Override public SQLiteDatabase openOrCreateDatabase(String name, int mode, SQLiteDatabase.CursorFactory factory) { return SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name), factory); }
            @Override public SQLiteDatabase openOrCreateDatabase(String name, int mode, SQLiteDatabase.CursorFactory factory, android.database.DatabaseErrorHandler handler) { return SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name).getPath(), factory, handler); }
        };
        open();
    }
    private void open() throws Exception {
        data = new SerialDataAccess(new CampusDatabase(context, Collections.singletonList(schema)), new DataInvalidation());
        data.start(); assertTrue(await(data.current()).success);
    }
    private void close() throws Exception { data.close(); assertTrue(data.awaitClosed(20, TimeUnit.SECONDS)); }
    @After public void tearDown() throws Exception {
        close();
        File db = context.getDatabasePath(CampusDatabase.NAME);
        SQLiteDatabase.deleteDatabase(db); db.getParentFile().delete();
    }

    @Test public void registerAuthenticatesStudentAndRejectsCaseInsensitiveDuplicates() throws Exception {
        SessionSnapshot session = await(data.register("Alice_01", "同学甲", "Alice123!")).data;
        assertNotNull(session.user); assertEquals(Role.STUDENT, session.user.role); assertTrue(session.user.userId > 3);
        assertEquals(ResultCode.USERNAME_TAKEN, await(data.register("ALICE_01", "另一个昵称", "Other123!")).code);
        assertEquals(session.epoch, await(data.current()).data.epoch);
        String stored = await(data.read(scope -> {
            try (Cursor row = scope.db().rawQuery("SELECT passwordHash FROM accounts WHERE username='alice_01'", null)) { row.moveToFirst(); return row.getString(0); }
        })).data;
        assertTrue(stored.startsWith("pbkdf2_sha1$")); assertFalse(stored.contains("Alice123!"));
    }

    @Test public void wrongCredentialsAndDisabledDemoApisCannotChangeIdentity() throws Exception {
        SessionSnapshot session = await(data.login("student_a", "Student123!")).data;
        assertEquals(ResultCode.INVALID_CREDENTIALS, await(data.login("admin", "wrong123")).code);
        assertEquals(ResultCode.INVALID_CREDENTIALS, await(data.login("no_account", "Wrong123!")).code);
        assertEquals(ResultCode.FORBIDDEN, await(data.switchDemoUser(1)).code);
        assertEquals(ResultCode.FORBIDDEN, await(data.listDemoUsers()).code);
        assertEquals(2, await(data.current()).data.user.userId);
        assertEquals(session.epoch, await(data.current()).data.epoch);
    }

    @Test public void sessionSurvivesReopenAndLogoutRequiresPasswordToReturn() throws Exception {
        long id = await(data.register("bob_01", "同学乙", "Bob12345")).data.user.userId;
        close(); open();
        assertEquals(id, await(data.current()).data.user.userId);
        long before = await(data.current()).data.epoch;
        assertNull(await(data.logout()).data.user);
        assertEquals(before + 1, await(data.current()).data.epoch);
        assertEquals(before + 1, await(data.logout()).data.epoch);
        assertEquals(id, await(data.login("BOB_01", "Bob12345")).data.user.userId);
    }

    @Test public void validationDoesNotInsertUsersOrChangeSession() throws Exception {
        assertEquals(ResultCode.INVALID_INPUT, await(data.register("abc", "昵称", "Strong123")).code);
        assertEquals(ResultCode.INVALID_INPUT, await(data.register("valid_name", " ", "Strong123")).code);
        assertEquals(ResultCode.INVALID_INPUT, await(data.register("valid_name", "昵称", "weak")).code);
        assertNull(await(data.current()).data.user);
        assertEquals(Integer.valueOf(3), await(data.read(scope -> {
            try (Cursor count = scope.db().rawQuery("SELECT count(*) FROM users", null)) { count.moveToFirst(); return count.getInt(0); }
        })).data);
    }

    @Test public void logoutInvalidatesPreviouslyQueuedPersonalWrites() throws Exception {
        await(data.login("student_a", "Student123!"));
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1), done = new CountDownLatch(2);
        data.read(scope -> { entered.countDown(); try { assertTrue(release.await(15, TimeUnit.SECONDS)); } catch (InterruptedException e) { throw new AssertionError(e); } return null; }).enqueue(r -> {});
        assertTrue(entered.await(15, TimeUnit.SECONDS));
        AtomicReference<ResultCode> logout = new AtomicReference<>(), write = new AtomicReference<>();
        data.logout().enqueue(r -> { logout.set(r.code); done.countDown(); });
        data.write(tx -> { tx.db().execSQL("INSERT INTO test_notes VALUES(2,'stale')"); return null; })
                .enqueue(r -> { write.set(r.code); done.countDown(); });
        release.countDown(); assertTrue(done.await(15, TimeUnit.SECONDS));
        assertEquals(ResultCode.OK, logout.get()); assertEquals(ResultCode.SESSION_CHANGED, write.get());
    }

    @Test public void v3UpgradePreservesUserDataButRequiresRealLogin() throws Exception {
        close(); SQLiteDatabase.deleteDatabase(context.getDatabasePath(CampusDatabase.NAME));
        SQLiteOpenHelper old = new SQLiteOpenHelper(context, CampusDatabase.NAME, null, 3) {
            public void onCreate(SQLiteDatabase db) {
                db.execSQL("CREATE TABLE users(id INTEGER PRIMARY KEY,displayName TEXT NOT NULL,role TEXT NOT NULL)");
                db.execSQL("INSERT INTO users VALUES(1,'管理员','ADMIN'),(2,'学生甲','STUDENT'),(3,'学生乙','STUDENT')");
                db.execSQL("CREATE TABLE app_session(singletonId INTEGER PRIMARY KEY,currentUserId INTEGER REFERENCES users(id),epoch INTEGER)");
                db.execSQL("INSERT INTO app_session VALUES(1,2,7)");
                db.execSQL("CREATE TABLE system_effects(effectKey TEXT PRIMARY KEY,requestedVersion INTEGER DEFAULT 0,appliedVersion INTEGER DEFAULT 0,attempts INTEGER DEFAULT 0,lastError TEXT DEFAULT '',updatedAt INTEGER)");
                schema.create(db); db.execSQL("INSERT INTO test_notes VALUES(2,'保留原笔记')");
            }
            public void onUpgrade(SQLiteDatabase db, int before, int after) { throw new AssertionError(); }
        };
        old.getWritableDatabase(); old.close(); open();
        assertNull(await(data.current()).data.user); assertEquals(8, await(data.current()).data.epoch);
        assertEquals(2, await(data.login("student_a", "Student123!")).data.user.userId);
        assertEquals("保留原笔记", await(data.read(scope -> {
            try (Cursor row = scope.db().rawQuery("SELECT content FROM test_notes WHERE userId=2", null)) { row.moveToFirst(); return row.getString(0); }
        })).data);
    }

    private <T> ApiResult<T> await(AsyncCall<T> call) throws Exception {
        CountDownLatch done = new CountDownLatch(1); AtomicReference<ApiResult<T>> result = new AtomicReference<>();
        call.enqueue(value -> { result.set(value); done.countDown(); });
        assertTrue(done.await(20, TimeUnit.SECONDS)); return result.get();
    }
}

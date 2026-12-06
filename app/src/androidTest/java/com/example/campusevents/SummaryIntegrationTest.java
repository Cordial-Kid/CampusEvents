package com.example.campusevents;

import android.os.SystemClock;
import android.widget.EditText;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.example.campusevents.bootstrap.AppGraph;
import com.example.campusevents.contract.common.*;
import com.example.campusevents.contract.event.*;
import com.example.campusevents.contract.session.UserSnapshot;
import com.example.campusevents.platform.effect.EffectKey;
import com.example.campusevents.platform.invalidation.ChangeTopic;
import com.example.campusevents.platform.ui.*;
import com.example.campusevents.summary.R;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Predicate;
import org.junit.*;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Real activity, SQLite and Fragment restoration; test only touches its own unique event. */
@RunWith(AndroidJUnit4.class)
public class SummaryIntegrationTest {
    private AppGraph graph;
    private ActivityScenario<MainActivity> scenario;
    private Long originalUser;
    private long eventId;

    @Before public void setUp() throws Exception {
        graph = ((CampusApplication) InstrumentationRegistry.getInstrumentation()
                .getTargetContext().getApplicationContext()).graph();
        UserSnapshot original = await(graph.platform.sessionApi().current()).user;
        originalUser = original == null ? null : original.userId;
        await(graph.platform.sessionApi().login("admin", "Admin123!"));
        long start = System.currentTimeMillis() + TimeUnit.DAYS.toMillis(2);
        eventId = await(graph.admin.create(new EventInput("summary-test-" + System.nanoTime(),
                "活动摘要集成测试", "测试教室", start, start + 3600000, start - 3600000,
                10, "TECH", SourceType.MANUAL, "测试数据", ""))).id;
        await(graph.platform.sessionApi().login("student_a", "Student123!"));
        scenario = ActivityScenario.launch(MainActivity.class);
        openDetail();
    }

    @Test public void editSaveRecreateAndSwitchUsersKeepPersonalNotesSeparate() throws Exception {
        waitFor(a -> notes(a).isShown() && notes(a).isEnabled() && !summary(a).isShown());
        scenario.onActivity(a -> notes(a).setText("讲师演示SQLite事务。事务保证数据一致性。活动最后进行了分组讨论。"));
        scenario.recreate();
        waitFor(a -> notes(a) != null && notes(a).isEnabled() && notes(a).getText().toString().contains("SQLite"));
        scenario.onActivity(a -> a.findViewById(R.id.summary_generate).performClick());
        waitFor(a -> preview(a).isShown() && preview(a).length() > 0 && !notes(a).isShown() && !summary(a).isShown());
        scenario.onActivity(a -> a.findViewById(R.id.summary_edit_result).performClick());
        waitFor(a -> summary(a).isShown() && summary(a).isEnabled() && !preview(a).isShown());
        scenario.onActivity(a -> summary(a).setText("手动编辑：学会使用事务，课后练习数据回滚。"));
        scenario.recreate();
        waitFor(a -> summary(a) != null && summary(a).isShown() && summary(a).isEnabled()
                && summary(a).getText().toString().startsWith("手动编辑："));
        scenario.onActivity(a -> a.findViewById(R.id.summary_edit_result).performClick());
        waitFor(a -> preview(a).isShown() && a.findViewById(R.id.summary_save).isEnabled());
        scenario.onActivity(a -> a.findViewById(R.id.summary_save).performClick());
        waitFor(a -> ((TextView) a.findViewById(R.id.summary_status))
                .getText().toString().equals("笔记与摘要已保存"));
        scenario.recreate();
        waitFor(a -> preview(a) != null && preview(a).isShown() && preview(a).getText().toString().startsWith("手动编辑："));
        scenario.onActivity(a -> a.findViewById(R.id.summary_back_to_notes).performClick());
        waitFor(a -> notes(a).isShown() && notes(a).getText().toString().contains("SQLite") && !preview(a).isShown());
        scenario.onActivity(a -> a.findViewById(R.id.summary_view_result).performClick());
        waitFor(a -> preview(a).isShown() && !notes(a).isShown());
        await(graph.platform.sessionApi().login("student_b", "Student123!"));
        openDetail();
        waitFor(a -> notes(a).isShown() && notes(a).isEnabled() && notes(a).length() == 0 && !preview(a).isShown());
        await(graph.platform.sessionApi().login("student_a", "Student123!"));
        openDetail();
        waitFor(a -> preview(a).isShown() && preview(a).getText().toString().startsWith("手动编辑："));
    }

    private void openDetail() {
        scenario.onActivity(a -> a.open(Route.event(ScreenKey.EVENT_DETAIL, eventId)));
        int toggle = R.id.summary_toggle;
        waitFor(a -> a.findViewById(toggle) != null);
        scenario.onActivity(a -> a.findViewById(toggle).performClick());
        waitFor(a -> a.findViewById(R.id.summary_form) != null && a.findViewById(R.id.summary_form).isShown());
    }
    private EditText notes(MainActivity a) { return a.findViewById(R.id.summary_notes); }
    private EditText summary(MainActivity a) { return a.findViewById(R.id.summary_result); }
    private TextView preview(MainActivity a) { return a.findViewById(R.id.summary_preview); }

    @After public void tearDown() throws Exception {
        if (scenario != null) scenario.close();
        if (graph == null) return;
        if (eventId > 0) await(graph.platform.dataAccess().write(tx -> {
            tx.db().delete("event_notes", "eventId=?", new String[]{Long.toString(eventId)});
            tx.db().delete("events", "id=?", new String[]{Long.toString(eventId)});
            tx.invalidate(ChangeTopic.EVENT_CONTENT, eventId);
            return null;
        }));
        if (originalUser != null) TestAccounts.restore(graph, originalUser);
        else {
            CountDownLatch done = new CountDownLatch(1);
            graph.platform.dataAccess().write(tx -> {
                tx.db().execSQL("UPDATE app_session SET currentUserId=NULL,epoch=epoch+1 WHERE singletonId=1");
                tx.requestEffect(EffectKey.REMINDER_RECONCILE);
                tx.invalidate(ChangeTopic.SESSION, 0);
                return null;
            }).enqueue(result -> done.countDown());
            assertTrue(done.await(10, TimeUnit.SECONDS));
        }
    }

    private void waitFor(Predicate<MainActivity> check) {
        long deadline = SystemClock.uptimeMillis() + 15000;
        while (SystemClock.uptimeMillis() < deadline) {
            AtomicBoolean ready = new AtomicBoolean();
            scenario.onActivity(a -> ready.set(check.test(a)));
            if (ready.get()) return;
            SystemClock.sleep(50);
        }
        fail("Summary UI did not reach the expected state");
    }

    private <T> T await(AsyncCall<T> call) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<ApiResult<T>> result = new AtomicReference<>();
        call.enqueue(value -> { result.set(value); done.countDown(); });
        assertTrue(done.await(10, TimeUnit.SECONDS));
        assertTrue(result.get().message, result.get().success);
        return result.get().data;
    }
}

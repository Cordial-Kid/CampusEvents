package com.example.campusevents;

import static androidx.test.espresso.Espresso.onData;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.Visibility.GONE;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withEffectiveVisibility;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.example.campusevents.bootstrap.AppGraph;
import com.example.campusevents.contract.common.ApiResult;
import com.example.campusevents.contract.common.AsyncCall;
import com.example.campusevents.contract.common.ResultCode;
import com.example.campusevents.contract.event.EventFilter;
import com.example.campusevents.contract.event.EventInput;
import com.example.campusevents.contract.event.EventRecord;
import com.example.campusevents.contract.event.SourceType;
import com.example.campusevents.contract.session.SessionSnapshot;
import com.example.campusevents.platform.effect.EffectKey;
import com.example.campusevents.platform.invalidation.ChangeTopic;
import com.example.campusevents.platform.ui.Route;
import com.example.campusevents.platform.ui.RouteArgs;
import com.example.campusevents.platform.ui.ScreenKey;
import com.example.campusevents.ui.DetailFragment;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

/** Exercises the real composition root without requiring C/D's pending feature implementations. */
@RunWith(AndroidJUnit4.class)
public final class ShellIntegrationTest {
    private static final long TIMEOUT_MS = 10_000;
    private ActivityScenario<MainActivity> scenario;
    private AppGraph graph;
    private SessionSnapshot originalSession;
    private long createdEventId;

    @Before public void launchApplication() throws Exception {
        CampusApplication application = (CampusApplication) InstrumentationRegistry
                .getInstrumentation().getTargetContext().getApplicationContext();
        graph = application.graph();
        originalSession = await(graph.platform.sessionApi().current());
        scenario = ActivityScenario.launch(MainActivity.class);
        waitForActivity("Account UI was not loaded", activity ->
                activity.findViewById(R.id.shell_account_name) != null);
    }

    @Test public void editorGuardsNavigationAndRestoresDraft() throws Exception {
        await(graph.platform.sessionApi().login("admin", "Admin123!"));
        waitForActivity("Administrator session missing", a -> adminVisible(a));
        scenario.onActivity(a -> a.open(Route.to(ScreenKey.ADMIN_CREATE)));
        waitForActivity("Editor missing", a -> a.findViewById(com.example.campusevents.event.R.id.event_input_title) != null);
        scenario.onActivity(a -> {
            assertEquals(View.VISIBLE, a.findViewById(R.id.shell_back).getVisibility());
            ((android.widget.EditText) a.findViewById(com.example.campusevents.event.R.id.event_input_title)).setText("未保存草稿");
            Spinner category = a.findViewById(com.example.campusevents.event.R.id.event_category_choice);
            assertEquals("科技", category.getSelectedItem().toString());
            Spinner source = a.findViewById(com.example.campusevents.event.R.id.event_input_source_type);
            assertEquals("人工录入", source.getSelectedItem().toString());
        });
        scenario.recreate();
        waitForActivity("Draft missing after recreation", a -> {
            TextView title = a.findViewById(com.example.campusevents.event.R.id.event_input_title);
            return title != null && "未保存草稿".contentEquals(title.getText());
        });
        onView(withId(R.id.shell_back)).perform(click());
        onView(androidx.test.espresso.matcher.ViewMatchers.withText("尚未保存的修改")).check(matches(isDisplayed()));
        onView(androidx.test.espresso.matcher.ViewMatchers.withText("继续编辑")).perform(click());
        onView(withId(R.id.shell_back)).perform(click());
        onView(androidx.test.espresso.matcher.ViewMatchers.withText("尚未保存的修改")).check(matches(isDisplayed()));
        onView(androidx.test.espresso.matcher.ViewMatchers.withText("放弃修改")).perform(click());
        waitForActivity("Editor did not close", a -> a.findViewById(com.example.campusevents.event.R.id.event_input_title) == null);
    }

    @Test public void editorSaveStaysVisibleInLandscapeAndWithKeyboard() throws Exception {
        await(graph.platform.sessionApi().login("admin", "Admin123!"));
        waitForActivity("Admin missing", a -> adminVisible(a));
        scenario.onActivity(a -> a.open(Route.to(ScreenKey.ADMIN_CREATE)));
        waitForActivity("Editor missing", a -> a.findViewById(com.example.campusevents.event.R.id.event_save) != null);
        onView(withId(com.example.campusevents.event.R.id.event_save)).check(matches(isDisplayed()));
        scenario.onActivity(a -> {
            assertEquals(View.GONE, a.findViewById(R.id.shell_navigation).getVisibility());
            a.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        });
        waitForActivity("Landscape not applied", a -> a.getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE);
        onView(withId(com.example.campusevents.event.R.id.event_input_title)).perform(click());
        onView(withId(com.example.campusevents.event.R.id.event_save)).check(matches(isDisplayed()));
        androidx.test.espresso.Espresso.closeSoftKeyboard();
        scenario.onActivity(a -> a.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT));
    }

    @Test public void eventTimeIsSelectedInCalendarAndClock() throws Exception {
        await(graph.platform.sessionApi().login("admin", "Admin123!"));
        waitForActivity("Admin missing", a -> adminVisible(a));
        scenario.onActivity(a -> a.open(Route.to(ScreenKey.ADMIN_CREATE)));
        int start = com.example.campusevents.event.R.id.event_input_start;
        waitForActivity("Time selector missing", a -> a.findViewById(start) instanceof android.widget.Button);
        onView(withId(start)).perform(androidx.test.espresso.action.ViewActions.scrollTo(), click());
        onView(withId(android.R.id.button1)).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog()).perform(click());
        scenario.onActivity(a -> {
            androidx.fragment.app.Fragment editor = a.getSupportFragmentManager().findFragmentById(R.id.shell_screen);
            androidx.fragment.app.DialogFragment dialog = (androidx.fragment.app.DialogFragment)
                    editor.getChildFragmentManager().findFragmentByTag("event.schedule.clock");
            assertNotNull(dialog);
            android.widget.TimePicker clock = dialog.requireDialog().findViewById(com.example.campusevents.event.R.id.event_clock);
            clock.setHour(16);
            clock.setMinute(20);
        });
        onView(withId(android.R.id.button1)).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog()).perform(click());
        waitForActivity("Time was not applied", a -> {
            TextView field = a.findViewById(start);
            return field != null && field.getText().toString().endsWith("16:20");
        });
    }

    @After public void restoreDemoData() throws Exception {
        if (scenario != null) scenario.close();
        if (graph == null) return;
        if (createdEventId > 0) {
            // Cleanup is limited to this test's own newly created row and uses the shared queue.
            await(graph.platform.dataAccess().write(tx -> {
                tx.db().delete("events", "id=?", new String[]{Long.toString(createdEventId)});
                tx.invalidate(ChangeTopic.EVENT_CONTENT, createdEventId);
                return null;
            }));
        }
        if (originalSession == null) return;
        if (originalSession.user != null) {
            TestAccounts.restore(graph, originalSession.user.userId);
        } else {
            // There is deliberately no public logout API for the demonstration selector.
            ApiResult<Void> cleanup = awaitResult(graph.platform.dataAccess().<Void>write(tx -> {
                tx.db().execSQL("UPDATE app_session SET currentUserId=NULL,epoch=epoch+1 WHERE singletonId=1");
                tx.requestEffect(EffectKey.REMINDER_RECONCILE);
                tx.invalidate(ChangeTopic.SESSION, 0);
                return null;
            }));
            // A generic command retains its captured epoch, even when this test changes the session.
            assertEquals(ResultCode.SESSION_CHANGED, cleanup.code);
            assertNull(await(graph.platform.sessionApi().current()).user);
        }
    }

    @Test public void authenticatedRoleControlsAdministratorEntry() throws Exception {
        selectIdentity("管理员 · 管理员", true);
        onView(withId(R.id.shell_admin)).check(matches(isDisplayed()));
        selectIdentity("学生甲 · 学生", false);
        scenario.onActivity(a -> assertTrue(!adminVisible(a)));
        waitForActivity("Student event screen was not restored after switching", activity ->
                activity.getSupportFragmentManager().findFragmentById(R.id.shell_screen) != null);
    }

    @Test public void realCreateAndTextEditAppearInAdministratorList() throws Exception {
        selectIdentity("管理员 · 管理员", true);
        String originalTitle = "shell-test-" + System.nanoTime();
        long startAt = System.currentTimeMillis() + TimeUnit.DAYS.toMillis(7);
        EventInput input = new EventInput(originalTitle, "Shell integration test", "Test classroom",
                startAt, startAt + TimeUnit.HOURS.toMillis(2),
                startAt - TimeUnit.DAYS.toMillis(1), 20, "TECH", SourceType.MANUAL,
                "Instrumentation test data", "");
        EventRecord created = await(graph.admin.create(input));
        createdEventId = created.id;
        assertTrue(createdEventId > 0);
        assertEquals(1, created.version);

        onView(withId(R.id.shell_admin)).perform(click());
        waitForActivity("Created event did not appear in administrator list", activity ->
                containsText(activity.findViewById(com.example.campusevents.event.R.id.event_rows), originalTitle));

        String editedTitle = originalTitle + "-edited";
        EventInput editedInput = new EventInput(editedTitle, created.description, created.location,
                created.startAt, created.endAt, created.registrationDeadline, created.capacity,
                created.category, created.sourceType, created.sourceName, created.sourceUrl);
        EventRecord edited = await(graph.admin.update(created.id, created.version, editedInput));
        assertEquals(created.version + 1, edited.version);
        assertEquals(editedTitle, await(graph.events.readApi().get(created.id)).title);

        onView(withId(com.example.campusevents.event.R.id.event_refresh)).perform(click());
        waitForActivity("Edited title did not appear after refreshing administrator list", activity -> {
            View rows = activity.findViewById(com.example.campusevents.event.R.id.event_rows);
            return containsText(rows, editedTitle) && !containsText(rows, originalTitle);
        });
    }

    @Test public void detailPanelsKeepTheirEventAcrossActivityRecreation() throws Exception {
        selectIdentity("学生甲 · 学生", false);
        List<EventRecord> events = await(graph.events.readApi().list(new EventFilter()));
        assertTrue("The first-install demonstration events must exist", !events.isEmpty());
        long eventId = events.get(0).id;
        scenario.onActivity(activity -> activity.open(Route.event(ScreenKey.EVENT_DETAIL, eventId)));
        waitForActivity("Detail panels were not attached", activity -> panelsReady(activity, eventId));
        assertDetailPanels(eventId);

        scenario.recreate();
        waitForActivity("Detail panels did not survive activity recreation", activity -> panelsReady(activity, eventId));
        assertDetailPanels(eventId);
    }

    @Test public void backgroundIdentityCallbackCanResumeRootNavigation() throws Exception {
        selectIdentity("学生甲 · 学生", false);
        scenario.moveToState(Lifecycle.State.CREATED);
        SessionSnapshot administrator = await(graph.platform.sessionApi().login("admin", "Admin123!"));
        assertNotNull(administrator.user);
        assertEquals(1, administrator.user.userId);
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();

        scenario.moveToState(Lifecycle.State.RESUMED);
        waitForActivity("Background identity change was not reflected on resume", activity -> {
            TextView identity = activity.findViewById(R.id.shell_account_name);
            return activity.hasWindowFocus() && adminVisible(activity)
                    && "管理员 · 管理员".contentEquals(identity.getText())
                    && activity.getSupportFragmentManager().findFragmentById(R.id.shell_screen) != null;
        });
        // Exercise the real listener after background recovery, avoiding API 37's cross-window touch loss.
        scenario.onActivity(activity -> assertTrue(activity.findViewById(R.id.shell_admin).performClick()));
        waitForActivity("Administrator navigation failed after a background session callback", activity ->
                activity.findViewById(com.example.campusevents.event.R.id.event_create) != null);
    }

    private static boolean adminVisible(MainActivity activity) {
        com.google.android.material.bottomnavigation.BottomNavigationView navigation =
                activity.findViewById(R.id.shell_navigation);
        return navigation.getMenu().findItem(R.id.shell_admin).isVisible();
    }

    private void selectIdentity(String label, boolean administrator) throws Exception {
        await(graph.platform.sessionApi().login(administrator ? "admin" : "student_a",
                administrator ? "Admin123!" : "Student123!"));
        waitForActivity("Authenticated account was not applied", activity -> {
            TextView account = activity.findViewById(R.id.shell_account_name);
            return label.contentEquals(account.getText())
                    && adminVisible(activity) == administrator;
        });
    }

    private void assertDetailPanels(long eventId) {
        scenario.onActivity(activity -> {
            Fragment detail = activity.getSupportFragmentManager().findFragmentById(R.id.shell_screen);
            assertTrue(detail instanceof DetailFragment);
            assertEquals(eventId, detail.requireArguments().getLong(RouteArgs.EVENT_ID));
            FragmentManager children = detail.getChildFragmentManager();
            assertEquals(4, children.getFragments().size());
            int[] slots = {R.id.shell_detail_content_slot, R.id.shell_detail_registration_slot,
                    R.id.shell_detail_engagement_slot, R.id.shell_detail_summary_slot};
            for (int slot : slots) {
                Fragment panel = children.findFragmentById(slot);
                assertNotNull(panel);
                assertTrue(panel.isAdded());
                assertEquals(eventId, panel.requireArguments().getLong(RouteArgs.EVENT_ID));
            }
        });
    }

    private static boolean panelsReady(MainActivity activity, long eventId) {
        Fragment detail = activity.getSupportFragmentManager().findFragmentById(R.id.shell_screen);
        if (!(detail instanceof DetailFragment) || detail.getArguments() == null
                || detail.getArguments().getLong(RouteArgs.EVENT_ID) != eventId) return false;
        FragmentManager children = detail.getChildFragmentManager();
        return children.findFragmentById(R.id.shell_detail_content_slot) != null
                && children.findFragmentById(R.id.shell_detail_registration_slot) != null
                && children.findFragmentById(R.id.shell_detail_engagement_slot) != null
                && children.findFragmentById(R.id.shell_detail_summary_slot) != null;
    }

    private static boolean containsText(View view, String expected) {
        if (view instanceof TextView && expected.contentEquals(((TextView) view).getText())) return true;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (containsText(group.getChildAt(i), expected)) return true;
            }
        }
        return false;
    }

    private void waitForActivity(String message, Predicate<MainActivity> condition) {
        long deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS;
        AtomicBoolean satisfied = new AtomicBoolean();
        do {
            scenario.onActivity(activity -> satisfied.set(condition.test(activity)));
            if (satisfied.get()) return;
            SystemClock.sleep(25);
        } while (SystemClock.elapsedRealtime() < deadline);
        AtomicReference<String> diagnostics = new AtomicReference<>();
        scenario.onActivity(activity -> {
            FragmentManager fragments = activity.getSupportFragmentManager();
            Fragment current = fragments.findFragmentById(R.id.shell_screen);
            TextView identity = activity.findViewById(R.id.shell_account_name);
            TextView status = activity.findViewById(R.id.shell_session_status);
            diagnostics.set("fragment=" + (current == null ? "null" : current.getClass().getName())
                    + ", fragmentResumed=" + (current != null && current.isResumed())
                    + ", stateSaved=" + fragments.isStateSaved()
                    + ", lifecycle=" + activity.getLifecycle().getCurrentState()
                    + ", status=" + status.getText()
                    + ", identity=" + identity.getText()
                    + ", administratorVisible=" + adminVisible(activity)
                    + ", windowFocus=" + activity.hasWindowFocus()
                    + ", createView=" + activity.findViewById(com.example.campusevents.event.R.id.event_create));
        });
        fail(message + " [" + diagnostics.get() + "]");
    }

    private static <T> T await(AsyncCall<T> call) throws Exception {
        ApiResult<T> value = awaitResult(call);
        assertTrue(value.code + " " + value.message, value.success);
        return value.data;
    }

    private static <T> ApiResult<T> awaitResult(AsyncCall<T> call) throws Exception {
        CountDownLatch completed = new CountDownLatch(1);
        AtomicReference<ApiResult<T>> result = new AtomicReference<>();
        call.enqueue(value -> {
            result.set(value);
            completed.countDown();
        });
        assertTrue("API callback did not arrive", completed.await(TIMEOUT_MS, TimeUnit.MILLISECONDS));
        return result.get();
    }
}

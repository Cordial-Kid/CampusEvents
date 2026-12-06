package com.example.campusevents;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.example.campusevents.bootstrap.AppGraph;
import com.example.campusevents.contract.common.*;
import com.example.campusevents.contract.event.*;
import com.example.campusevents.contract.registration.*;
import com.example.campusevents.platform.invalidation.ChangeTopic;
import com.example.campusevents.platform.ui.*;
import com.example.campusevents.registration.RegistrationModule;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Predicate;
import org.junit.*;
import org.junit.runner.RunWith;

/** Full production A/B/C/D graph. Only uniquely created test rows are removed. */
@RunWith(AndroidJUnit4.class)
public final class BrowseIntegrationTest {
    private AppGraph graph;
    private ActivityScenario<MainActivity> scenario;
    private RegistrationApi registrations;
    private Context context;
    private Long originalUser;
    private final List<Long> created = new ArrayList<>();
    private SharedPreferences preferences;
    private final Map<String, Set<String>> originalInterests = new HashMap<>();

    @Before public void setUp() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        graph = ((CampusApplication) context.getApplicationContext()).graph();
        com.example.campusevents.contract.session.UserSnapshot actor =
                await(graph.platform.sessionApi().current()).user;
        originalUser = actor == null ? null : actor.userId;
        preferences = context.getSharedPreferences("browse_interests", Context.MODE_PRIVATE);
        for (String key : Arrays.asList("2", "3")) {
            originalInterests.put(key, preferences.contains(key)
                    ? new HashSet<>(preferences.getStringSet(key, Collections.emptySet())) : null);
            assertTrue(preferences.edit().putStringSet(key, Collections.singleton("TECH")).commit());
        }
        registrations = new RegistrationModule(graph.platform.dataAccess(), graph.events.readPort()).api();
        scenario = ActivityScenario.launch(MainActivity.class);
        switchUser(1);
    }

    @After public void tearDown() throws Exception {
        if (scenario != null) scenario.close();
        if (graph == null) return;
        await(graph.platform.dataAccess().write(tx -> {
            for (long id : created) {
                String[] args = {Long.toString(id)};
                tx.db().execSQL("DELETE FROM reg_attendance WHERE registrationId IN "
                        + "(SELECT id FROM registrations WHERE eventId=?)", args);
                tx.db().delete("registrations", "eventId=?", args);
                tx.db().delete("favorites", "eventId=?", args);
                tx.db().delete("reminders", "eventId=?", args);
                tx.db().delete("events", "id=?", args);
            }
            tx.invalidate(ChangeTopic.EVENT_CONTENT, 0);
            return null;
        }));
        SharedPreferences.Editor editor = preferences.edit();
        for (Map.Entry<String, Set<String>> entry : originalInterests.entrySet()) {
            if (entry.getValue() == null) editor.remove(entry.getKey());
            else editor.putStringSet(entry.getKey(), entry.getValue());
        }
        assertTrue(editor.commit());
        if (originalUser != null) TestAccounts.restore(graph, originalUser);
        else {
            awaitResult(graph.platform.dataAccess().write(tx -> {
                tx.db().execSQL("UPDATE app_session SET currentUserId=NULL,epoch=epoch+1 WHERE singletonId=1");
                tx.invalidate(ChangeTopic.SESSION, 0);
                return null;
            }));
        }
    }

    @Test public void registrationRefreshIsolationAndRecommendationsUseRealPorts() throws Exception {
        EventRecord event = create("registration", 1, false);
        switchUser(2);
        list();
        search(event.title);
        waitFor("initial unregistered card", a -> card(a, event.title, "剩余 1 名", "我未报名"));
        waitFor("eligible recommendation", a -> recommended(a, event.title));

        await(registrations.register(event.id));
        waitFor("registration refresh", a -> card(a, event.title, "剩余 0 名", "我已报名"));
        waitFor("registered activity removed from recommendations", a -> !recommended(a, event.title));
        scenario.recreate();
        waitFor("registered status survives recreation", a -> card(a, event.title, "我已报名"));

        switchUser(3);
        list();
        search(event.title);
        waitFor("second student isolated and event full", a ->
                card(a, event.title, "剩余 0 名", "我未报名") && !recommended(a, event.title));
        ApiResult<RegistrationSummary> full = awaitResult(registrations.register(event.id));
        assertEquals(ResultCode.EVENT_FULL, full.code);

        switchUser(2);
        list();
        search(event.title);
        await(registrations.cancelRegistration(event.id));
        waitFor("cancel restores capacity and recommendation", a ->
                card(a, event.title, "剩余 1 名", "我的报名已取消") && recommended(a, event.title));
        scenario.moveToState(Lifecycle.State.CREATED);
        scenario.moveToState(Lifecycle.State.RESUMED);
        waitFor("return refresh", a -> card(a, event.title, "剩余 1 名"));
    }

    @Test public void editsDeadlineCancellationAndDetailRecoveryRefreshBrowse() throws Exception {
        EventRecord event = create("edited", 3, false);
        EventRecord closed = create("closed", 3, true);
        switchUser(2);
        list();
        search(closed.title);
        waitFor("deadline rejects recommendation", a -> card(a, closed.title, "报名已截止")
                && !recommended(a, closed.title));

        switchUser(1);
        EventInput changed = new EventInput(event.title + "-updated", "Updated description",
                "Updated room", event.startAt + 3600000L, event.endAt + 3600000L,
                event.registrationDeadline, 3, event.category, SourceType.MANUAL,
                "Verified integration source", "https://www.buaa.edu.cn/");
        EventRecord updated = await(graph.admin.update(event.id, event.version, changed));
        switchUser(2);
        list();
        search(updated.title);
        waitFor("edited list", a -> card(a, updated.title, "Updated room"));
        scenario.onActivity(a -> a.open(Route.event(ScreenKey.EVENT_DETAIL, event.id)));
        waitFor("detail", a -> content(a, "Updated description")
                && content(a, "Verified integration source"));
        scenario.recreate();
        waitFor("detail recreation", a -> content(a, updated.title)
                && content(a, "Updated room"));

        switchUser(1);
        await(graph.admin.cancel(event.id, updated.version));
        switchUser(2);
        list();
        search(updated.title);
        waitFor("cancelled activity removed from recommendation", a ->
                card(a, updated.title, "已取消") && !recommended(a, updated.title));
    }

    private EventRecord create(String label, int capacity, boolean closed) throws Exception {
        long now = System.currentTimeMillis();
        long start = now + TimeUnit.DAYS.toMillis(7);
        EventRecord event = await(graph.admin.create(new EventInput(
                "browse-integration-" + label + "-" + System.nanoTime(),
                "Integration description", "Integration room", start, start + 7200000L,
                closed ? now - 60000L : start - 3600000L, capacity, "TECH",
                SourceType.MANUAL, "Integration test", "")));
        created.add(event.id);
        return event;
    }

    private void switchUser(long userId) throws Exception {
        await(graph.platform.sessionApi().login(userId == 1 ? "admin" : userId == 2 ? "student_a" : "student_b", userId == 1 ? "Admin123!" : "Student123!"));
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }

    private void list() {
        scenario.onActivity(a -> a.findViewById(R.id.shell_events).performClick());
    }

    private void search(String title) {
        int id = com.example.campusevents.browse.R.id.browse_search;
        waitFor("search header", a -> a.findViewById(id) != null);
        scenario.onActivity(a -> ((TextView) a.findViewById(id)).setText(title));
    }

    @Test public void clearingEmptyStateResetsKeywordAndCategory() throws Exception {
        list();
        int emptyId = com.example.campusevents.browse.R.id.browse_empty_state;
        int searchId = com.example.campusevents.browse.R.id.browse_search;
        waitFor("search header", a -> a.findViewById(searchId) != null);
        scenario.onActivity(a -> a.findViewById(com.example.campusevents.browse.R.id.browse_filter_sport).performClick());
        search("missing-activity-" + System.nanoTime());
        waitFor("filtered empty state", a -> {
            View empty = a.findViewById(emptyId);
            return empty != null && empty.isShown() && matchingText(empty, "清除筛选"::equals);
        });
        scenario.onActivity(a -> a.findViewById(emptyId)
                .findViewById(com.example.campusevents.platform.R.id.campus_empty_action).performClick());
        waitFor("both filters cleared", a -> {
            TextView search = a.findViewById(searchId);
            android.widget.RadioGroup filters = a.findViewById(com.example.campusevents.browse.R.id.browse_category);
            return search != null && search.length() == 0 && filters != null
                    && filters.getCheckedRadioButtonId() == com.example.campusevents.browse.R.id.browse_filter_all;
        });
    }

    private static boolean card(MainActivity activity, String title, String... parts) {
        View root = activity.findViewById(com.example.campusevents.browse.R.id.browse_timeline);
        if (!(root instanceof ViewGroup)) return false;
        ViewGroup list = (ViewGroup) root;
        for (int i = 0; i < list.getChildCount(); i++) {
            View card = list.getChildAt(i).findViewById(com.example.campusevents.browse.R.id.browse_event_card);
            if (card != null && cardMatches(card, title, parts)) return true;
        }
        return false;
    }

    private static boolean recommended(MainActivity activity, String title) {
        View root = activity.findViewById(com.example.campusevents.browse.R.id.browse_recommendation_rows);
        return matchingCard(root, title, "当前可报名");
    }

    private static boolean matchingCard(View root, String title, String... parts) {
        if (!(root instanceof ViewGroup)) return false;
        ViewGroup list = (ViewGroup) root;
        for (int i = 0; i < list.getChildCount(); i++) {
            if (cardMatches(list.getChildAt(i), title, parts)) return true;
        }
        return false;
    }

    private static boolean cardMatches(View card, String title, String... parts) {
        TextView heading = card.findViewById(com.example.campusevents.platform.R.id.campus_row_title);
        return heading != null && title.contentEquals(heading.getText())
                && Arrays.stream(parts).allMatch(part -> matchingText(card, text -> text.contains(part)));
    }

    private static boolean content(MainActivity activity, String text) {
        return matchingText(activity.findViewById(com.example.campusevents.browse.R.id.browse_rows),
                value -> value.contains(text));
    }

    private static boolean matchingText(View view, Predicate<String> condition) {
        if (view == null) return false;
        if (view instanceof TextView && condition.test(((TextView) view).getText().toString())) return true;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (matchingText(group.getChildAt(i), condition)) return true;
            }
        }
        return false;
    }

    private void waitFor(String message, Predicate<MainActivity> condition) {
        long deadline = SystemClock.elapsedRealtime() + 15000L;
        AtomicBoolean pass = new AtomicBoolean();
        do {
            scenario.onActivity(a -> pass.set(condition.test(a)));
            if (pass.get()) return;
            SystemClock.sleep(50);
        } while (SystemClock.elapsedRealtime() < deadline);
        fail(message);
    }

    private static <T> T await(AsyncCall<T> call) throws Exception {
        ApiResult<T> result = awaitResult(call);
        assertTrue(result.code + " " + result.message, result.success);
        return result.data;
    }

    private static <T> ApiResult<T> awaitResult(AsyncCall<T> call) throws Exception {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<ApiResult<T>> result = new AtomicReference<>();
        call.enqueue(value -> { result.set(value); latch.countDown(); });
        assertTrue("Missing callback", latch.await(15, TimeUnit.SECONDS));
        return result.get();
    }
}

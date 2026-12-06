package com.example.campusevents;

import android.os.SystemClock;
import android.view.View;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.example.campusevents.bootstrap.AppGraph;
import com.example.campusevents.contract.common.*;
import com.example.campusevents.contract.session.UserSnapshot;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Predicate;
import org.junit.*;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;
import static androidx.test.espresso.Espresso.*;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.containsString;

/** Uses the real login/register screens and production account/session API. */
@RunWith(AndroidJUnit4.class)
public class AccountIntegrationTest {
    private AppGraph graph;
    private ActivityScenario<MainActivity> scenario;
    private Long originalUser;
    private long createdUser;
    @Before public void setUp() throws Exception {
        graph = ((CampusApplication) InstrumentationRegistry.getInstrumentation().getTargetContext().getApplicationContext()).graph();
        UserSnapshot before = await(graph.platform.sessionApi().current()).user;
        originalUser = before == null ? null : before.userId;
        await(graph.platform.sessionApi().logout());
        scenario = ActivityScenario.launch(MainActivity.class);
        waitFor(a -> a.findViewById(R.id.shell_identity).isEnabled());
    }

    @Test public void registerValidateLogoutAndLoginAgainThroughRealScreens() throws Exception {
        String username = "user_" + Long.toString(System.nanoTime(), 36);
        onView(withId(R.id.shell_identity)).perform(click());
        onView(withText(R.string.shell_register)).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog()).perform(click());
        onView(withId(R.id.shell_auth_username)).perform(replaceText(username));
        onView(withId(R.id.shell_auth_display)).perform(replaceText("新注册同学"));
        onView(withId(R.id.shell_auth_password)).perform(replaceText("NewStudent123!"));
        onView(withId(R.id.shell_auth_confirm)).perform(replaceText("Different123!"));
        androidx.test.espresso.Espresso.closeSoftKeyboard();
        onView(withId(R.id.shell_auth_submit)).perform(scrollTo(), click());
        onView(withId(R.id.shell_auth_status)).check(matches(withText(containsString("不一致"))));
        onView(withId(R.id.shell_auth_confirm)).perform(scrollTo(), replaceText("NewStudent123!"));
        androidx.test.espresso.Espresso.closeSoftKeyboard();
        onView(withId(R.id.shell_auth_submit)).perform(scrollTo(), click());
        waitFor(a -> "新注册同学 · 学生".contentEquals(((TextView) a.findViewById(R.id.shell_account_name)).getText()));
        createdUser = await(graph.platform.sessionApi().current()).user.userId;
        scenario.onActivity(a -> assertFalse(((com.google.android.material.bottomnavigation.BottomNavigationView) a.findViewById(R.id.shell_navigation))
                .getMenu().findItem(R.id.shell_admin).isVisible()));
        scenario.recreate();
        waitFor(a -> "新注册同学 · 学生".contentEquals(((TextView) a.findViewById(R.id.shell_account_name)).getText()));
        onView(withId(R.id.shell_identity)).perform(click());
        onView(withText(R.string.shell_logout)).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog()).perform(click());
        onView(withId(android.R.id.button1)).perform(click());
        waitFor(a -> getLoginText(a).contentEquals(((TextView) a.findViewById(R.id.shell_account_name)).getText()));
        onView(withId(R.id.shell_identity)).perform(click());
        onView(withText(R.string.shell_login)).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog()).perform(click());
        onView(withId(R.id.shell_auth_username)).perform(replaceText(username.toUpperCase(java.util.Locale.ROOT)));
        onView(withId(R.id.shell_auth_password)).perform(replaceText("Wrong123!"));
        androidx.test.espresso.Espresso.closeSoftKeyboard(); onView(withId(R.id.shell_auth_submit)).perform(scrollTo(), click());
        waitForAuthMessage("账号或密码错误");
        onView(withId(R.id.shell_auth_password)).perform(scrollTo(), replaceText("NewStudent123!"));
        androidx.test.espresso.Espresso.closeSoftKeyboard(); onView(withId(R.id.shell_auth_submit)).perform(scrollTo(), click());
        waitFor(a -> "新注册同学 · 学生".contentEquals(((TextView) a.findViewById(R.id.shell_account_name)).getText()));
        assertEquals(createdUser, await(graph.platform.sessionApi().current()).user.userId);
    }

    @After public void tearDown() throws Exception {
        if (scenario != null) scenario.close();
        if (graph == null) return;
        await(graph.platform.sessionApi().logout());
        if (originalUser != null) TestAccounts.restore(graph, originalUser);
        if (createdUser > 0) await(graph.platform.dataAccess().write(tx -> {
            tx.db().delete("accounts", "userId=?", new String[]{Long.toString(createdUser)});
            tx.db().delete("users", "id=?", new String[]{Long.toString(createdUser)});
            return null;
        }));
    }
    private String getLoginText(MainActivity activity) { return activity.getString(R.string.shell_login); }

    private void waitFor(Predicate<MainActivity> check) {
        long end = SystemClock.uptimeMillis() + 20000;
        while (SystemClock.uptimeMillis() < end) {
            AtomicBoolean ready = new AtomicBoolean(); scenario.onActivity(a -> ready.set(check.test(a)));
            if (ready.get()) return; SystemClock.sleep(50);
        }
        fail("Account screen did not reach the expected state");
    }
    private void waitForAuthMessage(String message) {
        long end = SystemClock.uptimeMillis() + 20000;
        while (SystemClock.uptimeMillis() < end) {
            try {
                onView(withId(R.id.shell_auth_status)).check(matches(withText(containsString(message))));
                return;
            } catch (AssertionError | androidx.test.espresso.NoMatchingViewException notReady) { SystemClock.sleep(50); }
        }
        fail("Authentication message did not appear: " + message);
    }
    private <T> T await(AsyncCall<T> call) throws Exception {
        AtomicReference<ApiResult<T>> result = new AtomicReference<>(); CountDownLatch done = new CountDownLatch(1);
        call.enqueue(r -> { result.set(r); done.countDown(); });
        assertTrue(done.await(20, TimeUnit.SECONDS)); assertTrue(result.get().message, result.get().success); return result.get().data;
    }
}

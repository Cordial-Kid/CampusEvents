package com.example.campusevents;

import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.view.View;
import android.widget.*;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.*;

import com.example.campusevents.bootstrap.AppGraph;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.example.campusevents.contract.common.*;
import com.example.campusevents.contract.session.*;
import com.example.campusevents.platform.invalidation.*;
import com.example.campusevents.platform.ui.*;

import java.util.*;

public final class MainActivity extends AppCompatActivity {
    private AppGraph graph;
    private SessionSnapshot session;
    private final List<CallHandle> calls = new ArrayList<>();
    private DataInvalidation.Subscription subscription;
    private boolean switching;
    private boolean checkingSession;
    private boolean resetRootAfterSession;
    private long sessionRequest;
    private long pendingEventId;
    private long pendingRecipient;
    private Route deferredRoute;
    private boolean deferredRoot;
    private long restoredEpoch = -1;
    private ScreenKey rootScreen = ScreenKey.EVENT_LIST;
    private BottomNavigationView navigation;

    @Override protected void onCreate(Bundle savedState) {
        graph = ((CampusApplication) getApplication()).graph();
        graph.navigator.bind(this);
        getSupportFragmentManager().setFragmentFactory(graph.ui.fragmentFactory());
        super.onCreate(savedState);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_main);
        boolean lightTheme = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                != Configuration.UI_MODE_NIGHT_YES;
        WindowInsetsControllerCompat systemBars = new WindowInsetsControllerCompat(
                getWindow(), findViewById(R.id.shell_main));
        systemBars.setAppearanceLightStatusBars(lightTheme);
        systemBars.setAppearanceLightNavigationBars(lightTheme);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.shell_main), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        findViewById(R.id.shell_main).addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            View content = findViewById(R.id.shell_content);
            int width = Math.min(r - l - v.getPaddingLeft() - v.getPaddingRight(), Math.round(720 * getResources().getDisplayMetrics().density));
            if (width > 0 && content.getLayoutParams().width != width) {
                content.getLayoutParams().width = width;
                content.requestLayout();
            }
        });
        navigation = findViewById(R.id.shell_navigation);
        findViewById(R.id.shell_identity).setEnabled(false);
        if (savedState != null) {
            rootScreen = ScreenKey.valueOf(savedState.getString("rootScreen", ScreenKey.EVENT_LIST.name()));
            restoredEpoch = savedState.getLong("screenEpoch", -1);
            pendingEventId = savedState.getLong("pendingEventId");
            pendingRecipient = savedState.getLong("pendingRecipient");
            String screen = savedState.getString("deferredScreen");
            if (screen != null) {
                ScreenKey key = ScreenKey.valueOf(screen);
                long id = savedState.getLong("deferredEventId");
                deferredRoute = id > 0 ? Route.event(key, id) : Route.to(key);
                deferredRoot = savedState.getBoolean("deferredRoot");
            }
        } else {
            captureNotification(getIntent());
        }
        navigation.setOnItemSelectedListener(item -> {
            ScreenKey target = ScreenKey.EVENT_LIST;
            int id = item.getItemId();
            if (id == R.id.shell_registrations) target = ScreenKey.MY_REGISTRATIONS;
            if (id == R.id.shell_favorites) target = ScreenKey.MY_FAVORITES;
            if (id == R.id.shell_admin) target = ScreenKey.ADMIN_LIST;
            if (rootScreen != target) root(target);
            return true;
        });
        findViewById(R.id.shell_back).setOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());
        getSupportFragmentManager().addOnBackStackChangedListener(() -> updateBackButton());
        updateBackButton();
        getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                requestLeave(() -> {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                    setEnabled(true);
                });
            }
        });
        subscription = graph.platform.invalidation().subscribe(change -> {
            if (change.topic == ChangeTopic.SESSION) {
                loadSession(true);
            }
        });
        findViewById(R.id.shell_identity).setOnClickListener(v -> openAccount());
        loadSession(false);
    }

    private void openAccount() {
        if (session == null || checkingSession || switching) return;
        requestLeave(() -> {
            boolean loggedIn = session.user != null;
            new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                    .setTitle(loggedIn ? accountLabel() : getString(R.string.shell_account_title))
                    .setItems(loggedIn
                            ? new CharSequence[]{getString(R.string.shell_logout)}
                            : new CharSequence[]{getString(R.string.shell_login), getString(R.string.shell_register)},
                            (dialog, choice) -> {
                                if (!loggedIn) {
                                    openAuth(choice == 1);
                                } else {
                                    new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                                            .setTitle(R.string.shell_logout_title).setMessage(R.string.shell_logout_message)
                                            .setNegativeButton(android.R.string.cancel, null)
                                            .setPositiveButton(R.string.shell_logout, (confirmation, which) -> logout())
                                            .show();
                                }
                            }).show();
        });
    }

    private void openAuth(boolean register) {
        startActivity(new Intent(this, com.example.campusevents.ui.AuthActivity.class)
                .putExtra(com.example.campusevents.ui.AuthActivity.REGISTER, register));
    }

    private void logout() {
        if (switching) return;
        switching = true;
        findViewById(R.id.shell_identity).setEnabled(false);
        calls.add(graph.session.logout().enqueue(result -> {
            switching = false;
            findViewById(R.id.shell_identity).setEnabled(true);
            if (!result.success) status(result.message);
        }));
    }

    private void loadSession(boolean switched) {
        resetRootAfterSession |= switched;
        checkingSession = true;
        long request = ++sessionRequest;
        calls.add(graph.session.current().enqueue(result -> {
            if (request != sessionRequest) {
                return;
            }
            checkingSession = false;
            if (!result.success) {
                status(result.message);
                return;
            }
            if (restoredEpoch >= 0 && restoredEpoch != result.data.epoch) {
                resetRootAfterSession = true;
            }
            restoredEpoch = -1;
            session = result.data;
            renderIdentity();
            if (resetRootAfterSession) {
                resetRootAfterSession = false;
                root(ScreenKey.EVENT_LIST);
            } else if (getSupportFragmentManager().findFragmentById(R.id.shell_screen) == null) {
                root(ScreenKey.EVENT_LIST);
            }
            openPendingNotification();
        }));
    }

    private String accountLabel() {
        return getString(R.string.shell_account, session.user.displayName,
                session.user.role == Role.ADMIN ? getString(R.string.shell_role_admin) : getString(R.string.shell_role_student));
    }

    private void renderIdentity() {
        boolean loggedIn = session.user != null;
        ((TextView) findViewById(R.id.shell_account_name)).setText(loggedIn ? accountLabel() : getString(R.string.shell_login));
        View account = findViewById(R.id.shell_identity);
        account.setEnabled(!switching);
        account.setContentDescription(loggedIn ? accountLabel() : getString(R.string.shell_account_title));
        navigation.getMenu().findItem(R.id.shell_admin).setVisible(loggedIn && session.user.role == Role.ADMIN);
        updateBackButton();
        status("");
    }

    private void updateBackButton() {
        int count = getSupportFragmentManager().getBackStackEntryCount();
        findViewById(R.id.shell_back).setVisibility(count > 0 ? View.VISIBLE : View.GONE);
        boolean topLevel = count == 0;
        navigation.setVisibility(topLevel ? View.VISIBLE : View.GONE);
        findViewById(R.id.shell_nav_line).setVisibility(topLevel ? View.VISIBLE : View.GONE);
        boolean guestDetail = !topLevel && session != null && session.user == null
                && ScreenKey.EVENT_DETAIL.name().equals(getSupportFragmentManager().getBackStackEntryAt(count - 1).getName());
        findViewById(R.id.shell_identity).setVisibility(topLevel || guestDetail ? View.VISIBLE : View.GONE);

        int title = R.string.shell_title;
        int selected = R.id.shell_events;
        if (topLevel) {
            if (rootScreen == ScreenKey.MY_REGISTRATIONS) {
                title = R.string.shell_registrations;
                selected = R.id.shell_registrations;
            } else if (rootScreen == ScreenKey.MY_FAVORITES) {
                title = R.string.shell_favorites;
                selected = R.id.shell_favorites;
            } else if (rootScreen == ScreenKey.ADMIN_LIST) {
                title = R.string.shell_admin;
                selected = R.id.shell_admin;
            }
            navigation.getMenu().findItem(selected).setChecked(true);
        } else {
            String destination = getSupportFragmentManager().getBackStackEntryAt(count - 1).getName();
            if (ScreenKey.ADMIN_CREATE.name().equals(destination)) title = R.string.shell_create_title;
            else if (ScreenKey.ADMIN_EDIT.name().equals(destination)) title = R.string.shell_edit_title;
            else title = R.string.shell_detail_title;
        }
        ((TextView) findViewById(R.id.shell_heading)).setText(title);
    }

    private void requestLeave(Runnable proceed) {
        androidx.fragment.app.Fragment current = getSupportFragmentManager().findFragmentById(R.id.shell_screen);
        if (current instanceof NavigationGuard) ((NavigationGuard) current).requestLeave(proceed);
        else proceed.run();
    }

    private void root(ScreenKey screen) {
        if (getSupportFragmentManager().isStateSaved()) {
            deferredRoute = Route.to(screen);
            deferredRoot = true;
            return;
        }
        rootScreen = screen;
        getSupportFragmentManager().popBackStackImmediate(
                null, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE);
        display(Route.to(screen), false);
        updateBackButton();
    }

    public void open(Route route) {
        if (route.screen == ScreenKey.EVENT_LIST) root(route.screen);
        else display(route, true);
    }

    private boolean display(Route route, boolean backStack) {
        if (getSupportFragmentManager().isStateSaved()) {
            deferredRoute = route;
            deferredRoot = !backStack;
            return false;
        }
        androidx.fragment.app.FragmentTransaction tx = getSupportFragmentManager().beginTransaction()
                .replace(R.id.shell_screen, graph.ui.createScreen(route));
        if (backStack) {
            tx.addToBackStack(route.screen.name());
        }
        tx.commit();
        return true;
    }

    private void status(String message) {
        TextView statusView = findViewById(R.id.shell_session_status);
        statusView.setText(message);
        statusView.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        captureNotification(intent);
        loadSession(false);
    }

    private void captureNotification(Intent intent) {
        if (intent == null) {
            return;
        }
        pendingEventId = intent.getLongExtra("eventId", 0);
        pendingRecipient = intent.getLongExtra("recipientUserId", 0);
        intent.removeExtra("eventId");
        intent.removeExtra("recipientUserId");
    }

    private void openPendingNotification() {
        if (pendingEventId <= 0 || session == null || switching || checkingSession) {
            return;
        }
        if (session.user == null || session.user.userId != pendingRecipient) {
            status(getString(R.string.shell_notification_login));
            return;
        }
        if (getSupportFragmentManager().isStateSaved()) {
            return;
        }
        if (display(Route.event(ScreenKey.EVENT_DETAIL, pendingEventId), true)) {
            pendingEventId = 0;
            pendingRecipient = 0;
        }
    }

    @Override protected void onPostResume() {
        super.onPostResume();
        Route route = deferredRoute;
        boolean replaceRoot = deferredRoot;
        deferredRoute = null;
        if (route != null) {
            if (replaceRoot) {
                root(route.screen);
            } else {
                display(route, true);
            }
        }
        openPendingNotification();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("rootScreen", rootScreen.name());
        state.putLong("pendingEventId", pendingEventId);
        state.putLong("pendingRecipient", pendingRecipient);
        state.putLong("screenEpoch", session == null ? -1 : session.epoch);
        if (deferredRoute != null) {
            state.putString("deferredScreen", deferredRoute.screen.name());
            state.putLong("deferredEventId", deferredRoute.args.eventId);
            state.putBoolean("deferredRoot", deferredRoot);
        }
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        if (subscription != null) {
            subscription.unsubscribe();
        }
        for (CallHandle call : calls) {
            call.cancelDelivery();
        }
        graph.navigator.unbind(this);
        super.onDestroy();
    }
}

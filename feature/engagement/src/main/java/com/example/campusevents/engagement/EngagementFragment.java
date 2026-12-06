package com.example.campusevents.engagement;

import android.Manifest;
import android.app.AlarmManager;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.ImageView;
import androidx.appcompat.app.AlertDialog;
import com.example.campusevents.platform.ui.CampusListRow;
import com.example.campusevents.platform.ui.CampusEmptyState;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;

import com.example.campusevents.contract.common.ApiResult;
import com.example.campusevents.contract.common.AsyncCall;
import com.example.campusevents.contract.common.ResultCode;
import com.example.campusevents.contract.engagement.DeliveryState;
import com.example.campusevents.contract.engagement.FavoriteApi;
import com.example.campusevents.contract.engagement.FavoriteItem;
import com.example.campusevents.contract.engagement.ReminderApi;
import com.example.campusevents.contract.engagement.ReminderStatus;
import com.example.campusevents.contract.engagement.ReminderView;
import com.example.campusevents.contract.event.EventStatus;
import com.example.campusevents.platform.invalidation.ChangeTopic;
import com.example.campusevents.platform.invalidation.DataInvalidation;
import com.example.campusevents.platform.ui.Navigator;
import com.example.campusevents.platform.ui.Route;
import com.example.campusevents.platform.ui.RouteArgs;
import com.example.campusevents.platform.ui.ScreenKey;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.function.Supplier;

public final class EngagementFragment extends Fragment {
    private static final int REQUEST_NOTIFICATION_PERMISSION = 4101;
    private static final TimeZone SHANGHAI = TimeZone.getTimeZone("Asia/Shanghai");

    private final FavoriteApi favorites;
    private final ReminderApi reminders;
    private final Supplier<AsyncCall<Void>> retryReconcile;
    private final DataInvalidation invalidation;
    private final Navigator navigator;

    private EngagementViewModel model;
    private DataInvalidation.Subscription subscription;
    private long eventId;
    private boolean systemStateInitialized;
    private boolean notificationPermission;
    private boolean exactAlarmPermission;
    private AlertDialog reminderDialog;

    public EngagementFragment(FavoriteApi favorites, ReminderApi reminders,
                              Supplier<AsyncCall<Void>> retryReconcile,
                              DataInvalidation invalidation, Navigator navigator) {
        super(R.layout.eng_content);
        this.favorites = favorites;
        this.reminders = reminders;
        this.retryReconcile = retryReconcile;
        this.invalidation = invalidation;
        this.navigator = navigator;
    }

    @Override public android.view.View onCreateView(android.view.LayoutInflater inflater, android.view.ViewGroup parent, Bundle state) {
        android.view.View content = super.onCreateView(inflater, parent, state);
        if (getArguments() != null && getArguments().getLong(com.example.campusevents.platform.ui.RouteArgs.EVENT_ID, 0) > 0) return content;
        android.widget.ScrollView scroll = new android.widget.ScrollView(requireContext());
        scroll.setFillViewport(true);
        scroll.addView(content, new android.widget.ScrollView.LayoutParams(-1, -2));
        return scroll;
    }

    @Override public void onViewCreated(View view, Bundle state) {
        super.onViewCreated(view, state);
        eventId = RouteArgs.fromBundle(getArguments()).eventId;
        model = new ViewModelProvider(this, new ViewModelProvider.Factory() {
            @Override public <T extends ViewModel> T create(Class<T> type) {
                return type.cast(new EngagementViewModel(favorites, reminders, retryReconcile));
            }
        }).get(EngagementViewModel.class);

        view.findViewById(R.id.eng_mine).setVisibility(eventId == 0 ? View.VISIBLE : View.GONE);
        view.findViewById(R.id.eng_detail).setVisibility(eventId > 0 ? View.VISIBLE : View.GONE);
        view.findViewById(R.id.eng_refresh).setOnClickListener(v -> model.load(eventId));
        if (eventId == 0) {
            CampusEmptyState.bind(view.findViewById(R.id.eng_empty_state),
                    com.example.campusevents.platform.R.drawable.campus_icon_bookmark,
                    R.string.eng_empty_title, R.string.eng_empty_message, R.string.eng_browse_events,
                    button -> navigator.open(Route.to(ScreenKey.EVENT_LIST)));
        }
        view.findViewById(R.id.eng_favorite).setOnClickListener(v -> model.setFavorite(eventId));
        view.findViewById(R.id.eng_reminder_action).setOnClickListener(v -> chooseReminder());
        view.findViewById(R.id.eng_reminder_retry).setOnClickListener(v -> model.retryReconcile(eventId));
        view.findViewById(R.id.eng_notification_permission).setOnClickListener(v -> requestNotificationPermission());
        view.findViewById(R.id.eng_exact_alarm_permission).setOnClickListener(v -> openExactAlarmSettings());

        model.changes.observe(getViewLifecycleOwner(), ignored -> render(view));
        subscription = invalidation.subscribe(change -> {
            if (change.topic == ChangeTopic.SESSION) {
                dismissReminderDialog();
                model.clearIdentity();
                model.load(eventId);
            } else if (change.topic == ChangeTopic.ENGAGEMENT
                    || change.topic == ChangeTopic.REMINDER_DELIVERY
                    || change.topic == ChangeTopic.EVENT_CONTENT) {
                model.load(eventId);
            }
        });
        systemStateInitialized = false;
        render(view);
    }

    @Override public void onResume() {
        super.onResume();
        if (model == null) return;
        boolean currentNotificationPermission = hasNotificationPermission();
        boolean currentExactAlarmPermission = hasExactAlarmPermission();
        boolean newlyAvailable = systemStateInitialized
                && ((!notificationPermission && currentNotificationPermission)
                || (!exactAlarmPermission && currentExactAlarmPermission));
        notificationPermission = currentNotificationPermission;
        exactAlarmPermission = currentExactAlarmPermission;
        systemStateInitialized = true;
        if (newlyAvailable) {
            model.retryReconcile(eventId);
        } else {
            model.load(eventId);
        }
    }

    @Override public void onDestroyView() {
        dismissReminderDialog();
        if (subscription != null) subscription.unsubscribe();
        subscription = null;
        if (model != null) model.cancelRequests();
        systemStateInitialized = false;
        super.onDestroyView();
    }

    private void render(View view) {
        TextView message = view.findViewById(R.id.eng_status);
        message.setText(model.message);
        message.setVisibility(model.message.isEmpty() ? View.GONE : View.VISIBLE);
        if (eventId == 0) {
            view.findViewById(R.id.eng_refresh).setVisibility(
                    model.mine != null && !model.mine.success ? View.VISIBLE : View.GONE);
            renderMine(view);
            return;
        }
        if (model.mine == null || model.reminder == null) {
            view.findViewById(R.id.eng_detail).setVisibility(View.GONE);
            return;
        }
        view.findViewById(R.id.eng_refresh).setVisibility(View.GONE);
        boolean allowed = model.mine.success || model.reminder.success;
        view.findViewById(R.id.eng_detail).setVisibility(allowed ? View.VISIBLE : View.GONE);
        if (!allowed) {
            if (model.reminder.code != ResultCode.NOT_LOGGED_IN && model.reminder.code != ResultCode.FORBIDDEN) {
                message.setText(failureMessage(model.reminder, false));
                message.setVisibility(View.VISIBLE);
                view.findViewById(R.id.eng_refresh).setVisibility(View.VISIBLE);
            }
            return;
        }
        view.findViewById(R.id.eng_refresh).setVisibility(View.GONE);

        View favorite = view.findViewById(R.id.eng_favorite);
        favorite.setVisibility(model.mine.success ? View.VISIBLE : View.GONE);
        favorite.setEnabled(!model.busy);
        ((TextView) view.findViewById(R.id.eng_favorite_label)).setText(model.favorite
                ? R.string.eng_favorite_chosen : R.string.eng_favorite_short);
        favorite.setContentDescription(getString(model.favorite ? R.string.eng_cancel_favorite : R.string.eng_add_favorite));
        ((ImageView) view.findViewById(R.id.eng_favorite_icon)).setImageResource(model.favorite
                ? com.example.campusevents.platform.R.drawable.campus_icon_heart_on
                : com.example.campusevents.platform.R.drawable.campus_icon_heart);

        ReminderView reminder = model.reminder.success ? model.reminder.data : null;
        boolean pending = reminder != null && reminder.configured && reminder.status == ReminderStatus.PENDING;
        View edit = view.findViewById(R.id.eng_reminder_action);
        edit.setVisibility(reminder == null ? View.GONE : View.VISIBLE);
        edit.setEnabled(!model.busy);
        ((TextView) view.findViewById(R.id.eng_reminder_label)).setText(pending
                ? R.string.eng_reminder_change : R.string.eng_reminder_set);
        TextView status = view.findViewById(R.id.eng_reminder_status);
        String text = reminder == null ? failureMessage(model.reminder, false) : reminderText(reminder);
        status.setText(text);
        status.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
        view.findViewById(R.id.eng_reminder_retry).setVisibility(pending && reminder.deliveryState == DeliveryState.FAILED
                ? View.VISIBLE : View.GONE);
        view.findViewById(R.id.eng_reminder_retry).setEnabled(!model.busy);
        boolean blocked = pending && reminder.deliveryState == DeliveryState.BLOCKED;
        view.findViewById(R.id.eng_notification_permission).setVisibility(blocked && !hasNotificationPermission()
                ? View.VISIBLE : View.GONE);
        view.findViewById(R.id.eng_exact_alarm_permission).setVisibility(blocked && hasNotificationPermission()
                && !hasExactAlarmPermission() ? View.VISIBLE : View.GONE);
    }

    private void renderMine(View view) {
        TextView status = view.findViewById(R.id.eng_mine_status);
        LinearLayout rows = view.findViewById(R.id.eng_rows);
        rows.removeAllViews();
        boolean empty = model.mine != null && model.mine.success && model.mine.data.isEmpty();
        view.findViewById(R.id.eng_empty_state).setVisibility(empty ? View.VISIBLE : View.GONE);
        status.setVisibility(empty ? View.GONE : View.VISIBLE);
        if (empty) return;
        if (model.mine == null) {
            status.setText(R.string.eng_loading);
        } else if (!model.mine.success) {
            status.setText(failureMessage(model.mine, true));
        } else {
            status.setText(getString(R.string.eng_favorites_count, model.mine.data.size()));
            for (FavoriteItem item : model.mine.data) {
                boolean cancelled = item.event.status == EventStatus.CANCELLED;
                CampusListRow.add(rows, item.event.title, "", cancelled ? getString(R.string.eng_event_cancelled) : "",
                        cancelled ? CampusListRow.Tone.WARNING : CampusListRow.Tone.NEUTRAL,
                        formatTime(item.event.startAt) + " · " + item.event.location, "",
                        row -> navigator.open(Route.event(ScreenKey.EVENT_DETAIL, item.event.id)));
            }
        }
    }

    private void chooseReminder() {
        if (model.busy || model.reminder == null || !model.reminder.success) return;
        ReminderView current = model.reminder.data;
        boolean pending = current.configured && current.status == ReminderStatus.PENDING;
        int[] minutes = {5, 15, 30, 60};
        CharSequence[] periods = {getString(R.string.eng_reminder_5), getString(R.string.eng_reminder_15),
                getString(R.string.eng_reminder_30), getString(R.string.eng_reminder_60)};
        int selected = -1;
        for (int i = 0; pending && i < minutes.length; i++) {
            if (minutes[i] == current.leadMinutes) selected = i;
        }
        AlertDialog.Builder editor = new AlertDialog.Builder(requireContext())
                .setTitle(R.string.eng_reminder_title)
                .setSingleChoiceItems(periods, selected, (dialog, which) -> {
                    dialog.dismiss();
                    model.setReminder(eventId, minutes[which]);
                })
                .setNegativeButton(R.string.eng_dialog_cancel, null);
        if (pending) editor.setNeutralButton(R.string.eng_reminder_disable, (dialog, which) -> model.disableReminder(eventId));
        dismissReminderDialog();
        reminderDialog = editor.show();
    }

    private void dismissReminderDialog() {
        if (reminderDialog != null) reminderDialog.dismiss();
        reminderDialog = null;
    }

    private String reminderText(ReminderView reminder) {
        if (!reminder.configured) return "";
        if (reminder.status == ReminderStatus.DISABLED) return getString(R.string.eng_reminder_status_disabled);
        if (reminder.status == ReminderStatus.EXPIRED) return getString(R.string.eng_reminder_status_expired);
        String time = formatTime(reminder.triggerAt);
        if (reminder.status == ReminderStatus.SENT) return getString(R.string.eng_reminder_sent_at, time);
        switch (reminder.deliveryState) {
            case SCHEDULED: return getString(R.string.eng_reminder_planned, time);
            case BLOCKED: return getString(R.string.eng_reminder_unavailable);
            case FAILED: return getString(R.string.eng_reminder_delivery_failed);
            default: return getString(R.string.eng_reminder_waiting, time);
        }
    }

    private String failureMessage(ApiResult<?> result, boolean mine) {
        switch (result.code) {
            case NOT_LOGGED_IN:
                return getString(mine ? R.string.eng_login_for_favorites : R.string.eng_login_for_engagement);
            case FORBIDDEN:
                return getString(R.string.eng_admin_forbidden);
            case MODULE_NOT_READY:
                return getString(R.string.eng_module_not_ready);
            case SESSION_CHANGED:
                return getString(R.string.eng_session_changed);
            case EVENT_CANCELLED:
                return getString(R.string.eng_event_cancelled_message);
            default:
                return result.message == null || result.message.isEmpty()
                        ? result.code.name() : result.message;
        }
    }

    private boolean hasNotificationPermission() {
        return runtimeNotificationPermission() && notificationsEnabled();
    }

    private boolean runtimeNotificationPermission() {
        return Build.VERSION.SDK_INT < 33
                || requireContext().checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
    }

    private boolean notificationsEnabled() {
        NotificationManager manager =
                (NotificationManager) requireContext().getSystemService(
                        android.content.Context.NOTIFICATION_SERVICE);
        if (manager == null || !manager.areNotificationsEnabled()) return false;
        if (Build.VERSION.SDK_INT < 26) return true;
        android.app.NotificationChannel channel = manager.getNotificationChannel(AndroidEngagementSystem.CHANNEL_ID);
        return channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    private boolean hasExactAlarmPermission() {
        if (Build.VERSION.SDK_INT < 31) return true;
        AlarmManager alarmManager = (AlarmManager) requireContext().getSystemService(AlarmManager.class);
        return alarmManager != null && alarmManager.canScheduleExactAlarms();
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 && !runtimeNotificationPermission()) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    REQUEST_NOTIFICATION_PERMISSION);
        } else if (!notificationsEnabled()) {
            NotificationManager manager = requireContext().getSystemService(NotificationManager.class);
            boolean appsBlocked = manager == null || !manager.areNotificationsEnabled();
            Intent intent = Build.VERSION.SDK_INT >= 26
                    ? new Intent(appsBlocked ? Settings.ACTION_APP_NOTIFICATION_SETTINGS
                            : Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, requireContext().getPackageName())
                            .putExtra(Settings.EXTRA_CHANNEL_ID, AndroidEngagementSystem.CHANNEL_ID)
                    : new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + requireContext().getPackageName()));
            try {
                startActivity(intent);
            } catch (ActivityNotFoundException failure) {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            }
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                                     int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_NOTIFICATION_PERMISSION && model != null) {
            if (grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                model.retryReconcile(eventId);
            } else {
                model.load(eventId);
            }
        }
    }

    private void openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT < 31) return;
        Intent intent = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                Uri.parse("package:" + requireContext().getPackageName()));
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException failure) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    private String formatTime(long millis) {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA);
        format.setTimeZone(SHANGHAI);
        return format.format(new Date(millis));
    }
}

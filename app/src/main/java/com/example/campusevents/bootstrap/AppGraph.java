package com.example.campusevents.bootstrap;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.net.Uri;

import com.example.campusevents.MainActivity;
import com.example.campusevents.platform.Platform;
import com.example.campusevents.platform.ui.*;
import com.example.campusevents.event.*;
import com.example.campusevents.event.ui.EventUiEntry;
import com.example.campusevents.browse.*;
import com.example.campusevents.registration.*;
import com.example.campusevents.engagement.*;
import com.example.campusevents.summary.SummaryModule;
import com.example.campusevents.summary.ui.SummaryUiEntry;
import com.example.campusevents.ui.ShellUiEntry;
import com.example.campusevents.contract.event.EventAdminApi;
import com.example.campusevents.contract.session.SessionApi;
import com.example.campusevents.R;
import com.example.campusevents.shared.OnlineCampus;
import com.example.campusevents.shared.SharedCampusActivity;

import java.util.Arrays;

/** Composition root. No feature receives this object. */
public final class AppGraph {
    public final Platform platform;
    public final UiRegistry ui = new UiRegistry();
    public final ShellNavigator navigator = new ShellNavigator();
    public final EventModule events;
    public final EventAdminApi admin;
    public final SessionApi session;
    public final OnlineCampus online;

    public AppGraph(Context context) {
        String origin = context.getString(R.string.campus_server_origin);
        java.util.List<com.example.campusevents.platform.db.SchemaContributor> schemas = Arrays.asList(
                EventModule.schema(), RegistrationModule.schema(), EngagementModule.schema(), SummaryModule.schema());
        platform = origin.isEmpty() ? new Platform(context, schemas)
                : new Platform(context, schemas, "campus_cache_" + java.util.UUID.nameUUIDFromBytes(
                        origin.getBytes(java.nio.charset.StandardCharsets.UTF_8)) + ".db");
        events = new EventModule(platform.dataAccess());
        RegistrationModule registrations = new RegistrationModule(platform.dataAccess(), events.readPort());
        EngagementModule engagement = new EngagementModule(context, platform.dataAccess(),
                events.readPort(), (eventId, userId) -> notification(context, eventId, userId));
        online = origin.isEmpty() ? null : new OnlineCampus(context, origin, platform, events.readApi());
        session = online == null ? platform.sessionApi() : online.session();
        admin = online == null ? events.createAdmin(registrations.eventPort(), engagement.eventPort()) : online.admin();
        BrowseModule browse = new BrowseModule(platform.dataAccess(), events.readPort(),
                registrations.readPort(), engagement.readPort());
        boolean developmentBuild = (context.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        if (!developmentBuild && (!browse.isReady() || !registrations.isReady() || !engagement.isReady())) {
            throw new IllegalStateException("Required feature implementations are still pending");
        }
        BrowseUiEntry browseUi = new BrowseUiEntry(online == null ? browse.api() : online.browse(), platform.invalidation(), navigator);
        SummaryModule summaries = new SummaryModule(platform.dataAccess(), events.readPort());
        SummaryUiEntry summaryUi = new SummaryUiEntry(summaries.api(), platform.invalidation());
        ui.register((FeatureUiEntry) summaryUi);
        ui.register((DetailPanelProvider) summaryUi);
        RegistrationUiEntry registrationUi = new RegistrationUiEntry(
                online == null ? registrations.api() : online.registration(),
                online == null ? registrations.attendanceApi() : online.attendance(), platform.invalidation(), navigator,
                online == null ? null : SharedCampusActivity::open);
        EngagementUiEntry engagementUi = new EngagementUiEntry(
                engagement.favoriteApi(), engagement.reminderApi(),
                engagement::requestReconcile, platform.invalidation(), navigator);
        ui.register((FeatureUiEntry) browseUi);
        ui.register((DetailPanelProvider) browseUi);
        ui.register((FeatureUiEntry) registrationUi);
        ui.register((DetailPanelProvider) registrationUi);
        ui.register((FeatureUiEntry) engagementUi);
        ui.register((DetailPanelProvider) engagementUi);
        ui.register(new EventUiEntry(online == null ? events.readApi() : online.reads(), admin, navigator,
                online != null && online.hasLegacyDatabase() ? online::importLocalEvents : null));
        ui.register(new ShellUiEntry(ui));
        ui.validateComplete();
        platform.registerEffectHandler(engagement.effectHandler());
        platform.start();
    }

    private PendingIntent notification(Context context, long eventId, long userId) {
        Intent intent = new Intent(context, MainActivity.class)
                .setAction("com.example.campusevents.EVENT_DETAIL")
                .setData(Uri.parse("campusevents://event/" + eventId + "/user/" + userId))
                .putExtra("eventId", eventId)
                .putExtra("recipientUserId", userId)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}

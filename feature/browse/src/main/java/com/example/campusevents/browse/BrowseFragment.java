package com.example.campusevents.browse;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.SpannableString;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.view.LayoutInflater;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.RadioGroup;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.ConcatAdapter;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import com.example.campusevents.contract.browse.BrowseTimeline;
import com.example.campusevents.contract.browse.EventBrowseApi;
import com.example.campusevents.contract.browse.EventView;
import com.example.campusevents.contract.common.ApiResult;
import com.example.campusevents.contract.common.ModuleValue;
import com.example.campusevents.contract.common.ResultCode;
import com.example.campusevents.contract.event.EventFilter;
import com.example.campusevents.contract.event.EventRecord;
import com.example.campusevents.contract.event.SourceType;
import com.example.campusevents.contract.registration.RegistrationSummary;
import com.example.campusevents.contract.registration.RegistrationStatus;
import com.example.campusevents.contract.session.Role;
import com.example.campusevents.platform.invalidation.ChangeTopic;
import com.example.campusevents.platform.invalidation.DataInvalidation;
import com.example.campusevents.platform.ui.Navigator;
import com.example.campusevents.platform.ui.CampusEmptyState;
import com.example.campusevents.platform.ui.CampusListRow;
import com.example.campusevents.platform.ui.Route;
import com.example.campusevents.platform.ui.RouteArgs;
import com.example.campusevents.platform.ui.ScreenKey;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class BrowseFragment extends Fragment {
    private static final String[] CATEGORIES = {"TECH", "SPORT", "ACADEMIC"};
    private static final String DATE = "yyyy-MM-dd";
    private static final String DATE_TIME = "yyyy-MM-dd HH:mm";
    private static final String TIME = "HH:mm";
    private static final String QUERY_STATE = "browse.query";
    private static final String CATEGORY_STATE = "browse.category";
    private static final String PREFERENCES = "browse_interests";

    private final EventBrowseApi api;
    private final DataInvalidation invalidation;
    private final Navigator navigator;
    private BrowseViewModel model;
    private DataInvalidation.Subscription subscription;
    private AlertDialog interestsDialog;
    private View timelineHeader;
    private long eventId;
    private String keyword = "";
    private int categoryIndex;
    private boolean recommendationsOpen;
    private boolean descriptionOpen;
    private final Runnable searchRequest = this::reload;
    private static final int[] FILTERS = {
            R.id.browse_filter_all, R.id.browse_filter_tech, R.id.browse_filter_sport, R.id.browse_filter_academic
    };

    public BrowseFragment(EventBrowseApi api, DataInvalidation invalidation, Navigator navigator) {
        super(R.layout.browse_content);
        this.api = api;
        this.invalidation = invalidation;
        this.navigator = navigator;
    }

    @Override public View onCreateView(LayoutInflater inflater, ViewGroup parent, Bundle state) {
        int layout = RouteArgs.fromBundle(getArguments()).eventId == 0 ? R.layout.browse_timeline : R.layout.browse_content;
        return inflater.inflate(layout, parent, false);
    }

    @Override public void onViewCreated(View view, Bundle state) {
        eventId = RouteArgs.fromBundle(getArguments()).eventId;
        if (state != null) descriptionOpen = state.getBoolean("browse.description");
        model = new ViewModelProvider(this, new ViewModelProvider.Factory() {
            @Override public <T extends ViewModel> T create(Class<T> type) {
                return type.cast(new BrowseViewModel(api));
            }
        }).get(BrowseViewModel.class);

        if (eventId == 0) {
            configureTimeline((SwipeRefreshLayout) view, state);
        } else {
            view.findViewById(R.id.browse_refresh).setOnClickListener(button -> reload());
            model.detail.observe(getViewLifecycleOwner(), result -> renderDetail(view, result));
        }
        subscription = invalidation.subscribe(change -> {
            if (change.topic == ChangeTopic.SESSION) {
                dismissInterests();
                model.resetState();
            }
            if (eventId == 0 || change.eventId == 0 || change.eventId == eventId
                    || change.topic == ChangeTopic.SESSION) {
                reload();
            }
        });
    }

    private void configureTimeline(SwipeRefreshLayout refresh, Bundle state) {
        RecyclerView list = refresh.findViewById(R.id.browse_timeline);
        // Inflating the header with this parent asks its LayoutManager for layout parameters.
        list.setLayoutManager(new LinearLayoutManager(requireContext()));
        View view = getLayoutInflater().inflate(R.layout.browse_content, list, false);
        timelineHeader = view;
        view.setPaddingRelative(0, view.getPaddingTop(), 0, 0);
        view.findViewById(R.id.browse_rows).setVisibility(View.GONE);
        BrowseTimelineAdapter activities = new BrowseTimelineAdapter((card, item, student) ->
                bindActivity(card, item, student, ""));
        activities.setStateRestorationPolicy(RecyclerView.Adapter.StateRestorationPolicy.PREVENT_WHEN_EMPTY);
        list.setItemAnimator(null);
        list.setAdapter(new ConcatAdapter(new TimelineHeaderAdapter(view), activities));

        Runnable manualRefresh = () -> {
            view.removeCallbacks(searchRequest);
            refresh.setRefreshing(true);
            reload();
        };
        refresh.setColorSchemeColors(ContextCompat.getColor(requireContext(), com.example.campusevents.platform.R.color.campus_action));
        refresh.setProgressBackgroundColorSchemeResource(com.example.campusevents.platform.R.color.campus_surface);
        refresh.setOnRefreshListener(manualRefresh::run);
        ViewCompat.addAccessibilityAction(list, getString(R.string.browse_refresh_events), (target, args) -> {
            manualRefresh.run();
            return true;
        });
        view.findViewById(R.id.browse_refresh).setOnClickListener(button -> manualRefresh.run());

        view.findViewById(R.id.browse_filters).setVisibility(View.VISIBLE);
        EditText search = view.findViewById(R.id.browse_search);
        View clear = view.findViewById(R.id.browse_clear);
        RadioGroup group = view.findViewById(R.id.browse_category);
        String[] labels = getResources().getStringArray(R.array.browse_category_filter);
        if (state != null) {
            keyword = state.getString(QUERY_STATE, "");
            categoryIndex = Math.max(0, Math.min(CATEGORIES.length, state.getInt(CATEGORY_STATE, 0)));
            recommendationsOpen = state.getBoolean("browse.recommendations");
        }
        for (int i = 0; i < FILTERS.length; i++) {
            TextView filter = view.findViewById(FILTERS[i]);
            filter.setText(i == 0 ? getString(R.string.browse_all) : labels[i]);
            if (i > 0) filter.setTextColor(categoryColor(CATEGORIES[i - 1]));
        }
        group.check(FILTERS[categoryIndex]);
        group.setOnCheckedChangeListener((selection, id) -> {
            for (int i = 0; i < FILTERS.length; i++) {
                if (FILTERS[i] == id) categoryIndex = i;
            }
            view.removeCallbacks(searchRequest);
            reload();
        });
        search.setText(keyword);
        clear.setVisibility(keyword.isEmpty() ? View.GONE : View.VISIBLE);
        clear.setOnClickListener(button -> search.setText(""));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                keyword = value.toString().trim();
                clear.setVisibility(value.length() == 0 ? View.GONE : View.VISIBLE);
                view.removeCallbacks(searchRequest);
                view.postDelayed(searchRequest, 230);
            }
            @Override public void afterTextChanged(Editable value) {}
        });
        search.setOnEditorActionListener((input, action, key) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            view.removeCallbacks(searchRequest);
            reload();
            InputMethodManager keyboard = requireContext().getSystemService(InputMethodManager.class);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(input.getWindowToken(), 0);
            input.clearFocus();
            return true;
        });
        view.findViewById(R.id.browse_recommendation_toggle).setOnClickListener(button -> {
            recommendationsOpen = !recommendationsOpen;
            showRecommendations(view);
        });
        model.timeline.observe(getViewLifecycleOwner(), result -> {
            if (result != null) refresh.setRefreshing(false);
            renderTimeline(view, activities, result, () -> {
                search.setText("");
                if (categoryIndex != 0) group.check(R.id.browse_filter_all);
                else {
                    view.removeCallbacks(searchRequest);
                    reload();
                }
            }, manualRefresh);
        });
    }

    @Override public void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(QUERY_STATE, keyword);
        outState.putInt(CATEGORY_STATE, categoryIndex);
        outState.putBoolean("browse.recommendations", recommendationsOpen);
        outState.putBoolean("browse.description", descriptionOpen);
    }

    @Override public void onResume() {
        super.onResume();
        if (model != null) {
            if (eventId > 0) model.resetState();
            reload();
        }
    }

    private void reload() {
        if (eventId > 0) {
            model.loadDetail(eventId);
        } else {
            String category = categoryIndex > 0 ? CATEGORIES[categoryIndex - 1] : null;
            model.loadTimeline(new EventFilter(null, null, category,
                    keyword.isEmpty() ? null : keyword, true));
        }
    }

    private void renderTimeline(View view, BrowseTimelineAdapter rows, ApiResult<BrowseTimeline> result,
                                Runnable clearFilters, Runnable refresh) {
        View recommendations = view.findViewById(R.id.browse_recommendations);
        recommendations.setVisibility(View.GONE);
        View empty = view.findViewById(R.id.browse_empty_state);
        empty.setVisibility(View.GONE);
        TextView status = view.findViewById(R.id.browse_status);
        if (!showResultStatus(view, status, result)) {
            rows.submitList(null);
            return;
        }

        BrowseTimeline timeline = result.data;
        boolean student = timeline.viewer != null && timeline.viewer.role == Role.STUDENT;
        if (student) {
            renderRecommendations(view, timeline);
        }
        if (timeline.events.isEmpty()) {
            boolean filtered = !keyword.isEmpty() || categoryIndex != 0;
            CampusEmptyState.bind(empty, filtered ? com.example.campusevents.platform.R.drawable.campus_icon_search
                            : com.example.campusevents.platform.R.drawable.campus_icon_grid,
                    filtered ? R.string.browse_empty : R.string.browse_empty_title,
                    filtered ? R.string.browse_empty_filtered_message : R.string.browse_empty_message,
                    filtered ? R.string.browse_clear_filters : R.string.browse_refresh_events,
                    button -> (filtered ? clearFilters : refresh).run());
            empty.setVisibility(View.VISIBLE);
        }
        rows.show(timeline.events, student);
    }

    private void renderDetail(View view, ApiResult<EventView> result) {
        LinearLayout rows = view.findViewById(R.id.browse_rows);
        rows.removeAllViews();
        if (!showResultStatus(view, view.findViewById(R.id.browse_status), result)) return;
        EventView item = result.data;
        EventRecord event = item.event;
        View header = getLayoutInflater().inflate(R.layout.browse_event_header, rows, false);
        ((TextView) header.findViewById(R.id.browse_header_title)).setText(event.title);
        String category = categoryLabel(event.category);
        SpannableString state = new SpannableString(category + " · " + statusLabel(item));
        state.setSpan(new ForegroundColorSpan(categoryColor(event.category)), 0, category.length(), 0);
        ((TextView) header.findViewById(R.id.browse_header_state)).setText(state);
        ((TextView) header.findViewById(R.id.browse_header_meta)).setText(getString(R.string.browse_header_time,
                BrowsePresentation.format(event.startAt, DATE_TIME), BrowsePresentation.format(event.endAt, endPattern(event)),
                event.location, BrowsePresentation.format(event.registrationDeadline, DATE_TIME)));
        TextView description = header.findViewById(R.id.browse_header_description);
        description.setText(event.description);
        description.setVisibility(event.description.trim().isEmpty() ? View.GONE : View.VISIBLE);
        TextView expand = header.findViewById(R.id.browse_header_more);
        description.setMaxLines(descriptionOpen ? Integer.MAX_VALUE : 2);
        expand.setText(descriptionOpen ? R.string.browse_collapse_description : R.string.browse_expand_description);
        int sourceType = event.sourceType == SourceType.OFFICIAL ? R.string.browse_source_official : R.string.browse_source_manual;
        ((TextView) header.findViewById(R.id.browse_header_source)).setText(getString(R.string.browse_source, event.sourceName, getString(sourceType)));
        Uri source = Uri.parse(event.sourceUrl);
        if (("https".equalsIgnoreCase(source.getScheme()) || "http".equalsIgnoreCase(source.getScheme())) && source.getHost() != null) {
            View link = header.findViewById(R.id.browse_header_link);
            link.setVisibility(View.VISIBLE);
            link.setOnClickListener(button -> openSource(source));
        }
        rows.addView(header);
        description.addOnLayoutChangeListener((v, left, top, right, bottom, ol, ot, or, ob) -> {
            int last = description.getLineCount() - 1;
            boolean clipped = last >= 0 && description.getLayout().getEllipsisCount(last) > 0;
            expand.setVisibility(descriptionOpen || clipped ? View.VISIBLE : View.GONE);
        });
        expand.setOnClickListener(button -> {
            descriptionOpen = !descriptionOpen;
            description.setMaxLines(descriptionOpen ? Integer.MAX_VALUE : 2);
            expand.setText(descriptionOpen ? R.string.browse_collapse_description : R.string.browse_expand_description);
        });
    }

    private boolean showResultStatus(View view, TextView status, ApiResult<?> result) {
        boolean loaded = result != null && result.success;
        status.setVisibility(loaded ? View.GONE : View.VISIBLE);
        view.findViewById(R.id.browse_refresh).setVisibility(result != null && !loaded ? View.VISIBLE : View.GONE);
        if (loaded) return true;
        if (result == null) status.setText(R.string.browse_loading);
        else if (result.code == ResultCode.SESSION_CHANGED) status.setText(R.string.browse_session_changed);
        else status.setText(result.message == null || result.message.isEmpty()
                    ? getString(R.string.browse_load_failed) : result.message);
        return false;
    }

    private String endPattern(EventRecord event) {
        return BrowsePresentation.format(event.startAt, DATE).equals(BrowsePresentation.format(event.endAt, DATE))
                ? TIME : DATE_TIME;
    }

    private String registrationLabel(EventView item, boolean student) {
        if (item.registration.state != ModuleValue.State.READY) {
            return getString(R.string.browse_registration_pending);
        }
        RegistrationSummary registration = item.registration.data;
        if (!student) {
            return getString(R.string.browse_registration_count, registration.activeCount,
                    registration.remainingCapacity);
        }
        int personal;
        switch (registration.myStatus) {
            case REGISTERED: personal = R.string.browse_registered; break;
            case CANCELLED: personal = R.string.browse_registration_cancelled; break;
            default: personal = R.string.browse_not_registered; break;
        }
        return getString(R.string.browse_registration, registration.activeCount,
                registration.remainingCapacity, getString(personal));
    }

    private String statusLabel(EventView item) {
        switch (BrowsePresentation.status(item)) {
            case CANCELLED: return getString(R.string.browse_cancelled);
            case ENDED: return getString(R.string.browse_ended);
            case STARTED: return getString(R.string.browse_started);
            case REGISTRATION_CLOSED: return getString(R.string.browse_registration_closed);
            default:
                if (item.registration.state != ModuleValue.State.READY) return getString(R.string.browse_upcoming);
                if (item.registration.data.myStatus == RegistrationStatus.REGISTERED) return getString(R.string.browse_registered);
                return getString(item.registration.data.remainingCapacity == 0 ? R.string.browse_full : R.string.browse_can_register);
        }
    }

    private String categoryLabel(String code) {
        String[] labels = getResources().getStringArray(R.array.browse_category_filter);
        for (int index = 0; index < CATEGORIES.length; index++) {
            if (CATEGORIES[index].equals(code)) return labels[index + 1];
        }
        return code;
    }

    private int categoryColor(String code) {
        int color = com.example.campusevents.platform.R.color.campus_action;
        if ("SPORT".equals(code)) color = R.color.browse_category_sport;
        else if ("ACADEMIC".equals(code)) color = R.color.browse_category_academic;
        return ContextCompat.getColor(requireContext(), color);
    }

    private void renderRecommendations(View view, BrowseTimeline timeline) {
        long userId = timeline.viewer.userId;
        Set<String> interests = readInterests(userId);
        view.findViewById(R.id.browse_recommendations).setVisibility(View.VISIBLE);
        showRecommendations(view);
        view.findViewById(R.id.browse_edit_interests)
                .setOnClickListener(button -> editInterests(userId, interests));
        LinearLayout recommendations = view.findViewById(R.id.browse_recommendation_rows);
        recommendations.removeAllViews();
        if (interests.isEmpty()) {
            addText(recommendations, getString(R.string.browse_interests_prompt));
            return;
        }
        List<EventView> matches = BrowsePresentation.recommend(timeline.events, interests);
        if (matches.isEmpty()) {
            boolean pending = timeline.events.stream().anyMatch(item ->
                    interests.contains(item.event.category)
                            && BrowsePresentation.status(item) == BrowsePresentation.Status.UPCOMING
                            && item.registration.state == ModuleValue.State.NOT_READY);
            addText(recommendations, getString(pending
                    ? R.string.browse_recommendations_pending : R.string.browse_recommendations_empty));
            return;
        }
        for (EventView item : matches) {
            addActivity(recommendations, item, true, getString(R.string.browse_recommendation_reason,
                    categoryLabel(item.event.category)));
        }
    }

    private void showRecommendations(View view) {
        view.findViewById(R.id.browse_recommendation_body).setVisibility(recommendationsOpen ? View.VISIBLE : View.GONE);
        TextView toggle = view.findViewById(R.id.browse_recommendation_toggle);
        toggle.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, recommendationsOpen
                ? com.example.campusevents.platform.R.drawable.campus_icon_clear
                : com.example.campusevents.platform.R.drawable.campus_icon_down, 0);
    }

    private void editInterests(long userId, Set<String> current) {
        Set<String> selected = new HashSet<>(current);
        String[] labels = new String[CATEGORIES.length];
        boolean[] checked = new boolean[CATEGORIES.length];
        for (int index = 0; index < CATEGORIES.length; index++) {
            labels[index] = categoryLabel(CATEGORIES[index]);
            checked[index] = selected.contains(CATEGORIES[index]);
        }
        dismissInterests();
        interestsDialog = new AlertDialog.Builder(requireContext())
                .setTitle(R.string.browse_edit_interests)
                .setMultiChoiceItems(labels, checked, (dialog, index, isChecked) -> {
                    if (isChecked) selected.add(CATEGORIES[index]);
                    else selected.remove(CATEGORIES[index]);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.browse_save, (dialog, which) -> {
                    preferences().edit().putStringSet(Long.toString(userId), selected).apply();
                    reload();
                })
                .show();
    }

    private Set<String> readInterests(long userId) {
        return new HashSet<>(preferences().getStringSet(Long.toString(userId), Collections.emptySet()));
    }

    private SharedPreferences preferences() {
        return requireContext().getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }

    private void dismissInterests() {
        if (interestsDialog != null) {
            interestsDialog.dismiss();
            interestsDialog = null;
        }
    }

    private void openSource(Uri source) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, source));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(requireContext(), R.string.browse_no_browser, Toast.LENGTH_SHORT).show();
        }
    }

    private void addText(LinearLayout container, String text) {
        TextView label = new TextView(requireContext());
        label.setTextAppearance(android.R.style.TextAppearance_Material_Body1);
        label.setText(text);
        int padding = Math.round(8 * getResources().getDisplayMetrics().density);
        label.setPadding(0, padding, 0, padding);
        container.addView(label);
    }

    private void addActivity(LinearLayout list, EventView item, boolean student, String recommendation) {
        View card = getLayoutInflater().inflate(com.example.campusevents.platform.R.layout.campus_list_row, list, false);
        bindActivity(card, item, student, recommendation);
        list.addView(card);
    }

    private void bindActivity(View card, EventView item, boolean student, String recommendation) {
        EventRecord event = item.event;
        boolean timeline = recommendation.isEmpty();
        String start = BrowsePresentation.format(event.startAt, timeline ? TIME : DATE_TIME);
        String end = BrowsePresentation.format(event.endAt, endPattern(event));
        int categoryColor = categoryColor(event.category);
        CampusListRow.Tone tone = BrowsePresentation.status(item) == BrowsePresentation.Status.CANCELLED
                ? CampusListRow.Tone.WARNING
                : item.registration.state == ModuleValue.State.READY && item.registration.data.canRegister
                    ? CampusListRow.Tone.POSITIVE : CampusListRow.Tone.NEUTRAL;
        CampusListRow.bind(card, event.title, categoryLabel(event.category), statusLabel(item), tone,
                timeline ? event.location : start + " – " + end + " · " + event.location,
                timeline ? registrationLabel(item, student) : recommendation,
                view -> navigator.open(Route.event(ScreenKey.EVENT_DETAIL, event.id)));
        ((TextView) card.findViewById(com.example.campusevents.platform.R.id.campus_row_category))
                .setTextColor(categoryColor);
        if (timeline) CampusListRow.setTime(card, start, end, categoryColor);
    }

    private static final class TimelineHeaderAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private final View header;

        TimelineHeaderAdapter(View header) { this.header = header; }

        @NonNull @Override public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new RecyclerView.ViewHolder(header) {};
        }

        @Override public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {}

        @Override public int getItemCount() { return 1; }
    }

    @Override public void onDestroyView() {
        if (timelineHeader != null) {
            timelineHeader.removeCallbacks(searchRequest);
            timelineHeader = null;
            RecyclerView list = requireView().findViewById(R.id.browse_timeline);
            list.setAdapter(null);
        }
        dismissInterests();
        if (subscription != null) {
            subscription.unsubscribe();
            subscription = null;
        }
        if (model != null) model.cancel();
        super.onDestroyView();
    }
}

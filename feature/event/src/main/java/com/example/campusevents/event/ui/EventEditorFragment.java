package com.example.campusevents.event.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.example.campusevents.contract.common.CallHandle;
import com.example.campusevents.contract.event.EventAdminApi;
import com.example.campusevents.contract.event.EventInput;
import com.example.campusevents.contract.event.EventReadApi;
import com.example.campusevents.contract.event.EventRecord;
import com.example.campusevents.contract.event.SourceType;
import com.example.campusevents.event.R;
import com.example.campusevents.platform.ui.Navigator;
import com.example.campusevents.platform.ui.RouteArgs;

import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

public final class EventEditorFragment extends Fragment implements com.example.campusevents.platform.ui.NavigationGuard {
    private static final String[] FIELD_KEYS = {"title", "description", "location", "category", "start", "end", "deadline", "capacity", "sourceName", "sourceUrl"};
    private static final int[] FIELD_IDS = {R.id.event_input_title, R.id.event_input_description,
            R.id.event_input_location, R.id.event_input_category, R.id.event_input_start, R.id.event_input_end,
            R.id.event_input_deadline, R.id.event_input_capacity, R.id.event_input_source_name, R.id.event_input_source_url};
    private final EventReadApi reads;
    private final EventAdminApi admin;
    private final Navigator navigator;
    private final SimpleDateFormat dateFormat;
    private EventEditorViewModel model;
    private TextView[] fields;
    private Spinner sourceType;
    private Spinner category;
    private final java.util.List<String> categoryCodes = new java.util.ArrayList<>(java.util.Arrays.asList("TECH", "SPORT", "ACADEMIC"));
    private Runnable afterSave;
    private boolean leaving;

    private Button save;
    private TextView status;
    private CallHandle loadCall;
    private long eventId;
    private AlertDialog activeDialog;

    public EventEditorFragment(EventReadApi reads, EventAdminApi admin, Navigator navigator) {
        this.reads = reads;
        this.admin = admin;
        this.navigator = navigator;
        dateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA);
        dateFormat.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));
        dateFormat.setLenient(false);
    }

    public static EventEditorFragment create(EventReadApi reads, EventAdminApi admin, Navigator navigator, long eventId) {
        EventEditorFragment fragment = new EventEditorFragment(reads, admin, navigator);
        Bundle args = new Bundle();
        args.putLong(RouteArgs.EVENT_ID, eventId);
        fragment.setArguments(args);
        return fragment;
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        eventId = getArguments() == null ? 0 : getArguments().getLong(RouteArgs.EVENT_ID, 0);
        model = new ViewModelProvider(this).get(EventEditorViewModel.class);
        if (state != null && model.draft == null) {
            model.draft = state.getBundle("eventDraft");
            model.baseline = state.getBundle("eventBaseline");
            model.expectedVersion = state.getLong("eventVersion");
            model.originalStart = state.getLong("eventOriginalStart");
            model.originalEnd = state.getLong("eventOriginalEnd");
            model.originalDeadline = state.getLong("eventOriginalDeadline");
        }
    }

    @Override public View onCreateView(LayoutInflater inflater, ViewGroup parent, Bundle state) {
        View view = inflater.inflate(R.layout.event_editor, parent, false);
        ((TextView) view.findViewById(R.id.event_editor_heading)).setText(eventId == 0 ? "新增活动" : "编辑活动");
        fields = new TextView[FIELD_IDS.length];
        for (int i = 0; i < fields.length; i++) fields[i] = view.findViewById(FIELD_IDS[i]);
        sourceType = view.findViewById(R.id.event_input_source_type);
        sourceType.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_dropdown_item, new String[]{"官方发布", "人工录入"}));
        category = view.findViewById(R.id.event_category_choice);
        configureCategory();
        for (int i = 4; i <= 6; i++) {
            final int index = i;
            fields[i].setOnClickListener(v -> chooseTime(index));
        }
        save = view.findViewById(R.id.event_save);
        status = view.findViewById(R.id.event_editor_status);
        save.setOnClickListener(v -> submit());
        Button reload = view.findViewById(R.id.event_reload);
        reload.setVisibility(eventId == 0 ? View.GONE : View.VISIBLE);
        reload.setOnClickListener(v -> activeDialog = new AlertDialog.Builder(requireContext()).setTitle("重新读取")
                .setMessage("重新读取会放弃当前尚未保存的编辑。")
                .setNegativeButton("返回", null).setPositiveButton("重新读取", (dialog, which) -> load()).show());
        if (model.draft != null) restoreDraft();
        else if (eventId == 0) initializeCreate();
        else load();
        model.onChanged = this::renderSaveState;
        return view;
    }

    @Override public void onViewCreated(View view, Bundle state) {
        getChildFragmentManager().setFragmentResultListener(EventSchedulePicker.RESULT, getViewLifecycleOwner(),
                (key, result) -> {
                    int index = result.getInt(EventSchedulePicker.FIELD);
                    if (index < 4 || index > 6 || fields == null) return;
                    fields[index].setText(format(result.getLong(EventSchedulePicker.TIME)));
                    fields[index].setError(null);
                    captureDraft();
                });
    }

    @Override public void onResume() {
        super.onResume();
        renderSaveState();
    }

    private void initializeCreate() {
        long start = System.currentTimeMillis() + 3L * 24 * 60 * 60 * 1000;
        fields[3].setText("TECH");
        fields[4].setText(format(start));
        fields[5].setText(format(start + 2 * 60 * 60 * 1000));
        fields[6].setText(format(start - 60 * 60 * 1000));
        fields[7].setText("20");
        fields[8].setText("管理员人工录入");
        sourceType.setSelection(SourceType.MANUAL.ordinal());
        captureDraft();
        model.baseline = new Bundle(model.draft);
    }

    private void load() {
        if (model.saving) return;
        if (loadCall != null) loadCall.cancelDelivery();
        model.saveResult = null;
        save.setEnabled(false);
        status.setText("正在读取活动…");
        loadCall = reads.get(eventId).enqueue(result -> {
            if (fields == null) return;
            if (!result.success) {
                status.setText(result.code + " · " + result.message);
                return;
            }
            EventRecord event = result.data;
            model.expectedVersion = event.version;
            model.originalStart = event.startAt;
            model.originalEnd = event.endAt;
            model.originalDeadline = event.registrationDeadline;
            String[] values = {event.title, event.description, event.location, event.category,
                    format(event.startAt), format(event.endAt), format(event.registrationDeadline),
                    Integer.toString(event.capacity), event.sourceName, event.sourceUrl};
            for (int i = 0; i < fields.length; i++) fields[i].setText(values[i]);
            selectCategory(event.category);
            sourceType.setSelection(event.sourceType.ordinal());
            captureDraft();
            model.baseline = new Bundle(model.draft);
            save.setEnabled(true);
            status.setText("正在编辑版本 " + event.version);
        });
    }

    private void submit() {
        if (model.saving) return;
        captureDraft();
        for (TextView field : fields) field.setError(null);
        for (int index : new int[]{0, 1, 2, 8}) {
            if (text(index).isEmpty()) { timeError(index, "此项为必填，请填写后保存"); fields[index].requestFocus(); return; }
        }
        int capacity;
        try {
            capacity = Integer.parseInt(text(7));
        } catch (NumberFormatException exception) {
            timeError(7, "请输入有效的名额整数");
            fields[7].requestFocus();
            return;
        }
        if (capacity <= 0) { timeError(7, "活动名额必须大于 0"); fields[7].requestFocus(); return; }
        long[] times = {model.originalStart, model.originalEnd, model.originalDeadline};
        for (int i = 0; i < times.length; i++) {
            try { times[i] = parseTime(text(i + 4), times[i]); }
            catch (IllegalArgumentException invalid) { timeError(i + 4, getString(R.string.event_time_required)); return; }
        }
        long start = times[0], end = times[1], deadline = times[2];
        if (start <= System.currentTimeMillis()) { timeError(4, "开始时间必须晚于当前时间"); return; }
        if (end <= start) { timeError(5, "结束时间必须晚于开始时间"); return; }
        if (deadline > start) { timeError(6, "报名截止时间不能晚于开始时间"); return; }
        EventInput input = new EventInput(text(0), text(1), text(2), start, end, deadline, capacity, text(3),
                SourceType.values()[sourceType.getSelectedItemPosition()], text(8), text(9));
        model.save(eventId == 0 ? admin.create(input) : admin.update(eventId, model.expectedVersion, input));
    }

    private void renderSaveState() {
        if (status == null) return;
        save.setEnabled(!model.saving && (eventId == 0 || model.expectedVersion > 0));
        for (TextView field : fields) field.setEnabled(!model.saving);
        sourceType.setEnabled(!model.saving);
        category.setEnabled(!model.saving);
        if (model.saving) status.setText("正在保存…");
        if (model.saveResult != null) {
            if (model.saveResult.success) {
                model.saveResult = null;
                leaving = true;
                if (afterSave != null) { Runnable next = afterSave; afterSave = null; next.run(); }
                else navigator.back();
            } else { afterSave = null; status.setText(model.saveResult.message); }
        }
    }

    private void configureCategory() {
        java.util.List<String> labels = new java.util.ArrayList<>(java.util.Arrays.asList("科技", "体育", "学术"));
        for (int i = 3; i < categoryCodes.size(); i++) labels.add("原分类：" + categoryCodes.get(i));
        category.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_dropdown_item, labels));
    }

    private void selectCategory(String code) {
        if (!categoryCodes.contains(code)) { categoryCodes.add(code); configureCategory(); }
        category.setSelection(categoryCodes.indexOf(code));
    }

    private void timeError(int index, String message) {
        fields[index].setError(message);
        status.setText(message);
        fields[index].requestRectangleOnScreen(new android.graphics.Rect(0, 0, fields[index].getWidth(), fields[index].getHeight()));
        afterSave = null;
    }

    private void chooseTime(int index) {
        androidx.fragment.app.FragmentManager dialogs = getChildFragmentManager();
        if (model.saving || (eventId > 0 && model.expectedVersion == 0) || dialogs.isStateSaved()
                || dialogs.findFragmentByTag(EventSchedulePicker.DATE_TAG) != null
                || dialogs.findFragmentByTag(EventSchedulePicker.CLOCK_TAG) != null) return;
        long initial;
        try { initial = parseTime(text(index), 0); }
        catch (IllegalArgumentException invalid) { initial = System.currentTimeMillis(); }
        int[] labels = {R.string.event_start_label, R.string.event_end_label, R.string.event_deadline_label};
        EventSchedulePicker.date(index, labels[index - 4], initial).showNow(dialogs, EventSchedulePicker.DATE_TAG);
    }

    @Override public void requestLeave(Runnable proceed) {
        if (leaving || fields == null) { proceed.run(); return; }
        if (model.saving) { status.setText("正在保存，请稍候"); return; }
        captureDraft();
        boolean dirty = false;
        if (model.baseline != null) {
            for (String key : FIELD_KEYS) dirty |= !java.util.Objects.equals(model.baseline.getString(key), model.draft.getString(key));
            dirty |= model.baseline.getInt("sourceType") != model.draft.getInt("sourceType");
        }
        if (!dirty) { proceed.run(); return; }
        if (activeDialog != null && activeDialog.isShowing()) return;
        activeDialog = new AlertDialog.Builder(requireContext()).setTitle("尚未保存的修改")
                .setMessage("保存活动后离开，还是放弃本次修改？继续编辑会保留当前草稿。")
                .setPositiveButton("保存并离开", (dialog, which) -> { afterSave = proceed; submit(); })
                .setNegativeButton("放弃修改", (dialog, which) -> { leaving = true; proceed.run(); })
                .setNeutralButton("继续编辑", (dialog, which) -> { }).show();
    }

    private String text(int index) { if (index == 3) return categoryCodes.get(category.getSelectedItemPosition()); return fields[index].getText().toString().trim(); }
    private String format(long timestamp) { return dateFormat.format(new Date(timestamp)); }

    private long parseTime(String value, long original) {
        // Preserve milliseconds for untouched fields, so a content edit does not reschedule reminders.
        if (original > 0 && value.equals(format(original))) return original;
        ParsePosition position = new ParsePosition(0);
        Date parsed = dateFormat.parse(value, position);
        if (parsed == null || position.getIndex() != value.length() || !format(parsed.getTime()).equals(value)) {
            throw new IllegalArgumentException("Invalid date format");
        }
        return parsed.getTime();
    }

    private void captureDraft() {
        if (fields == null) return;
        fields[3].setText(text(3));
        Bundle draft = new Bundle();
        for (int i = 0; i < fields.length; i++) draft.putString(FIELD_KEYS[i], fields[i].getText().toString());
        draft.putInt("sourceType", sourceType.getSelectedItemPosition());
        model.draft = draft;
    }

    private void restoreDraft() {
        for (int i = 0; i < fields.length; i++) fields[i].setText(model.draft.getString(FIELD_KEYS[i], ""));
        selectCategory(model.draft.getString("category", "TECH"));
        sourceType.setSelection(model.draft.getInt("sourceType", SourceType.MANUAL.ordinal()));
    }

    @Override public void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (eventId == 0 || model.expectedVersion > 0) captureDraft();
        state.putBundle("eventDraft", model.draft);
        state.putBundle("eventBaseline", model.baseline);
        state.putLong("eventVersion", model.expectedVersion);
        state.putLong("eventOriginalStart", model.originalStart);
        state.putLong("eventOriginalEnd", model.originalEnd);
        state.putLong("eventOriginalDeadline", model.originalDeadline);
    }

    @Override public void onDestroyView() {
        if (eventId == 0 || model.expectedVersion > 0) captureDraft();
        model.onChanged = null;
        if (loadCall != null) loadCall.cancelDelivery();
        if (activeDialog != null) activeDialog.dismiss();
        afterSave = null;
        activeDialog = null;
        fields = null;
        sourceType = null;
        status = null;
        save = null;
        super.onDestroyView();
    }
}

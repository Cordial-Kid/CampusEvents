package com.example.campusevents.summary.ui;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import com.example.campusevents.contract.summary.ActivitySummaryApi;
import com.example.campusevents.platform.invalidation.ChangeTopic;
import com.example.campusevents.platform.invalidation.DataInvalidation;
import com.example.campusevents.platform.ui.RouteArgs;
import com.example.campusevents.platform.ui.NavigationGuard;
import com.example.campusevents.summary.R;

public final class SummaryFragment extends Fragment implements NavigationGuard {
    private final ActivitySummaryApi api;
    private final DataInvalidation invalidation;
    private SummaryViewModel model;
    private DataInvalidation.Subscription subscription;
    private boolean binding;
    private boolean expanded;
    private long eventId;
    private AlertDialog confirmation;
    private final ActivityResultLauncher<Intent> picker = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null
                        && result.getData().getData() != null) {
                    model.importText(requireContext().getApplicationContext().getContentResolver(), result.getData().getData());
                } else model.pickerOwner = 0;
            });

    public SummaryFragment(ActivitySummaryApi api, DataInvalidation invalidation) {
        super(R.layout.summary_content);
        this.api = api;
        this.invalidation = invalidation;
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        eventId = requireArguments().getLong(RouteArgs.EVENT_ID);
        model = new ViewModelProvider(this, new ViewModelProvider.Factory() {
            @Override public <T extends ViewModel> T create(Class<T> type) {
                return type.cast(new SummaryViewModel(api));
            }
        }).get(SummaryViewModel.class);
        model.restore(state);
        if (state != null) expanded = state.getBoolean("summary.expanded");
        // Also observe while the document picker is open, so switching users invalidates its result.
        subscription = invalidation.subscribe(change -> {
            if (change.topic == ChangeTopic.SESSION) {
                dismissConfirmation();
                expanded = false;
                model.identityChanged(eventId);
            } else if (change.topic == ChangeTopic.SUMMARY && change.eventId == eventId && !model.busy) {
                model.load(eventId, false);
            }
        });
    }

    @Override public void onViewCreated(View view, Bundle state) {
        view.findViewById(R.id.summary_toggle).setOnClickListener(action -> {
            expanded = !expanded;
            render(view);
        });
        watch(view.findViewById(R.id.summary_notes), true);
        watch(view.findViewById(R.id.summary_result), false);
        view.findViewById(R.id.summary_import).setOnClickListener(v -> confirm(
                !model.notes.trim().isEmpty() || !model.summary.trim().isEmpty(), R.string.summary_replace_notes, this::chooseFile));
        view.findViewById(R.id.summary_generate).setOnClickListener(v -> confirm(
                !model.summary.trim().isEmpty(), R.string.summary_replace_result, () -> model.generate(eventId)));
        view.findViewById(R.id.summary_save).setOnClickListener(v -> model.save(eventId));
        view.findViewById(R.id.summary_reload).setOnClickListener(v -> confirm(
                model.dirty, R.string.summary_discard_draft, () -> model.load(eventId, true)));
        model.changes.observe(getViewLifecycleOwner(), ignored -> render(view));
    }

    @Override public void onResume() { super.onResume(); model.load(eventId, false); }

    private void chooseFile() {
        if (!model.ready || model.busy) return;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("text/*")
                .addCategory(Intent.CATEGORY_OPENABLE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        model.pickerOwner = model.owner;
        try { picker.launch(intent); }
        catch (ActivityNotFoundException failure) {
            model.pickerOwner = 0;
            model.status("未找到文件选择器，请直接粘贴笔记文字");
        }
    }

    private void confirm(boolean needed, int message, Runnable action) {
        if (!needed) { action.run(); return; }
        dismissConfirmation();
        confirmation = new AlertDialog.Builder(requireContext())
                .setTitle(R.string.summary_replace_title).setMessage(message)
                .setNegativeButton("保留当前内容", null)
                .setPositiveButton("继续", (dialog, which) -> action.run()).show();
    }

    private void watch(EditText input, boolean notes) {
        input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (binding) return;
                if (notes) model.editNotes(s.toString()); else model.editSummary(s.toString());
            }
            public void afterTextChanged(Editable text) {}
        });
    }

    private void render(View view) {
        TextView status = view.findViewById(R.id.summary_status);
        status.setText(model.message);
        status.setVisibility(expanded ? View.VISIBLE : View.GONE);
        TextView toggle = view.findViewById(R.id.summary_toggle);
        toggle.setText(model.dirty && !expanded ? R.string.summary_draft : R.string.summary_title);
        toggle.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, expanded
                ? com.example.campusevents.platform.R.drawable.campus_icon_clear
                : com.example.campusevents.platform.R.drawable.campus_icon_down, 0);
        boolean enabled = model.ready && !model.busy;
        view.findViewById(R.id.summary_form).setVisibility(model.ready && expanded ? View.VISIBLE : View.GONE);
        for (int id : new int[]{R.id.summary_notes, R.id.summary_result, R.id.summary_import}) {
            view.findViewById(id).setEnabled(enabled);
        }
        view.findViewById(R.id.summary_generate).setEnabled(enabled && !model.notes.trim().isEmpty());
        view.findViewById(R.id.summary_save).setEnabled(enabled && model.dirty
                && !model.notes.trim().isEmpty() && !model.summary.trim().isEmpty());
        TextView reload = view.findViewById(R.id.summary_reload);
        reload.setVisibility(model.dirty ? View.VISIBLE : View.GONE);
        reload.setText(model.version > 0 ? R.string.summary_reload_short : R.string.summary_clear_draft);
        view.findViewById(R.id.summary_reload).setEnabled(!model.busy);
        binding = true;
        update(view.findViewById(R.id.summary_notes), model.notes);
        update(view.findViewById(R.id.summary_result), model.summary);
        binding = false;
    }

    private void update(EditText input, String value) {
        if (!input.getText().toString().equals(value)) { input.setText(value); input.setSelection(input.length()); }
    }

    @Override public void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("summary.expanded", expanded);
        model.saveState(state);
    }

    @Override public void requestLeave(Runnable proceed) {
        if (model == null || !model.dirty) {
            proceed.run();
            return;
        }
        dismissConfirmation();
        confirmation = new AlertDialog.Builder(requireContext())
                .setTitle(R.string.summary_leave_title)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.summary_leave_discard, (dialog, which) -> proceed.run()).show();
    }

    private void dismissConfirmation() { if (confirmation != null) { confirmation.dismiss(); confirmation = null; } }
    @Override public void onDestroyView() {
        dismissConfirmation();
        model.cancelReads();
        super.onDestroyView();
    }
    @Override public void onDestroy() {
        if (subscription != null) subscription.unsubscribe();
        super.onDestroy();
    }
}

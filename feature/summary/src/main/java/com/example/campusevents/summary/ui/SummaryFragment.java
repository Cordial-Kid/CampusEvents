package com.example.campusevents.summary.ui;

import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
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
import com.example.campusevents.summary.NotePhotos;
import com.example.campusevents.summary.R;
import com.example.campusevents.summary.ui.SummaryViewModel.Screen;
import java.io.File;

public final class SummaryFragment extends Fragment implements NavigationGuard {
    private final ActivitySummaryApi api;
    private final DataInvalidation invalidation;
    private SummaryViewModel model;
    private DataInvalidation.Subscription subscription;
    private boolean binding;
    private boolean expanded;
    private long eventId;
    private AlertDialog confirmation;
    private final ActivityResultLauncher<Uri> camera = registerForActivityResult(
            new ActivityResultContracts.TakePicture() {
                @Override public Intent createIntent(Context context, Uri output) {
                    Intent intent = super.createIntent(context, output);
                    intent.setClipData(ClipData.newRawUri("summary photo", output));
                    return intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                }
            },
            saved -> model.captureFinished(appContext(), Boolean.TRUE.equals(saved)));
    private final ActivityResultLauncher<PickVisualMediaRequest> gallery = registerForActivityResult(
            new ActivityResultContracts.PickVisualMedia(), uri -> model.imagePicked(appContext().getContentResolver(), uri));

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
        // A role change also invalidates results from a camera or picker that is still open.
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
        EditText notes = view.findViewById(R.id.summary_notes);
        EditText result = view.findViewById(R.id.summary_result);
        view.findViewById(R.id.summary_toggle).setOnClickListener(action -> {
            expanded = !expanded;
            if (!expanded) {
                dismissKeyboard(notes);
                dismissKeyboard(result);
            }
            render(view);
        });
        watch(notes, true);
        watch(result, false);
        view.findViewById(R.id.summary_camera).setOnClickListener(v -> takePhoto());
        view.findViewById(R.id.summary_gallery).setOnClickListener(v -> choosePhoto());
        view.findViewById(R.id.summary_generate).setOnClickListener(v -> confirm(
                !model.summary.trim().isEmpty(), R.string.summary_replace_result, () -> {
                    dismissKeyboard(notes);
                    model.generate(eventId);
                }));
        view.findViewById(R.id.summary_view_result).setOnClickListener(v -> {
            dismissKeyboard(notes);
            model.show(Screen.PREVIEW);
        });
        view.findViewById(R.id.summary_back_to_notes).setOnClickListener(v -> {
            dismissKeyboard(result);
            model.show(Screen.NOTES);
        });
        view.findViewById(R.id.summary_edit_result).setOnClickListener(v -> {
            if (model.screen() == Screen.EDIT) {
                dismissKeyboard(result);
                model.show(Screen.PREVIEW);
            } else {
                model.show(Screen.EDIT);
                if (result.requestFocus()) {
                    InputMethodManager keyboard = requireContext().getSystemService(InputMethodManager.class);
                    if (keyboard != null) keyboard.showSoftInput(result, InputMethodManager.SHOW_IMPLICIT);
                }
            }
        });
        view.findViewById(R.id.summary_save).setOnClickListener(v -> model.save(eventId));
        view.findViewById(R.id.summary_reload).setOnClickListener(v -> confirm(
                model.dirty, R.string.summary_discard_draft, () -> model.load(eventId, true)));
        model.changes.observe(getViewLifecycleOwner(), ignored -> render(view));
    }

    @Override public void onResume() { super.onResume(); model.load(eventId, false); }

    private Context appContext() { return requireContext().getApplicationContext(); }

    /** The system camera writes into a private cache file; the app itself never holds CAMERA permission. */
    private void takePhoto() {
        File file = model.prepareCapture(appContext());
        if (file == null) return;
        try {
            camera.launch(NotePhotos.shareableUri(appContext(), file));
        } catch (ActivityNotFoundException | IllegalArgumentException | SecurityException failure) {
            model.pickerUnavailable("未找到可用的相机应用，请改从相册选择图片");
        }
    }

    /** Android photo picker: only the chosen image is shared, so no storage permission is needed. */
    private void choosePhoto() {
        if (!model.preparePicker()) return;
        try {
            gallery.launch(new PickVisualMediaRequest.Builder()
                    .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE).build());
        } catch (ActivityNotFoundException failure) {
            model.pickerUnavailable("未找到相册应用，请直接输入笔记");
        }
    }

    private void dismissKeyboard(EditText input) {
        if (!input.hasFocus()) return;
        InputMethodManager keyboard = requireContext().getSystemService(InputMethodManager.class);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(input.getWindowToken(), 0);
        input.clearFocus();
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
        status.setVisibility(expanded && !model.message.isEmpty() ? View.VISIBLE : View.GONE);
        TextView toggle = view.findViewById(R.id.summary_toggle);
        toggle.setText(model.dirty && !expanded ? R.string.summary_draft : R.string.summary_title);
        toggle.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, expanded
                ? R.drawable.summary_icon_up
                : com.example.campusevents.platform.R.drawable.campus_icon_down, 0);
        boolean enabled = model.ready && !model.busy;
        boolean showNotes = model.screen() == Screen.NOTES;
        boolean editing = model.screen() == Screen.EDIT;
        boolean hasSummary = !model.summary.trim().isEmpty();
        view.findViewById(R.id.summary_form).setVisibility(model.ready && expanded ? View.VISIBLE : View.GONE);
        view.findViewById(R.id.summary_notes_step).setVisibility(showNotes ? View.VISIBLE : View.GONE);
        view.findViewById(R.id.summary_review_step).setVisibility(showNotes ? View.GONE : View.VISIBLE);
        for (int id : new int[]{R.id.summary_notes, R.id.summary_camera, R.id.summary_gallery, R.id.summary_back_to_notes}) {
            view.findViewById(id).setEnabled(enabled);
        }
        view.findViewById(R.id.summary_generate).setEnabled(enabled && !model.notes.trim().isEmpty());
        View viewResult = view.findViewById(R.id.summary_view_result);
        viewResult.setVisibility(hasSummary ? View.VISIBLE : View.GONE);
        viewResult.setEnabled(enabled);
        TextView preview = view.findViewById(R.id.summary_preview);
        preview.setVisibility(editing ? View.GONE : View.VISIBLE);
        if (!model.summary.contentEquals(preview.getText())) preview.setText(model.summary);
        EditText result = view.findViewById(R.id.summary_result);
        result.setVisibility(editing ? View.VISIBLE : View.GONE);
        result.setEnabled(enabled && editing);
        TextView edit = view.findViewById(R.id.summary_edit_result);
        edit.setText(editing ? R.string.summary_done_editing : R.string.summary_edit_result);
        edit.setEnabled(enabled && (!editing || hasSummary));
        View save = view.findViewById(R.id.summary_save);
        save.setVisibility(!editing && model.dirty ? View.VISIBLE : View.GONE);
        save.setEnabled(enabled && hasSummary && !model.notes.trim().isEmpty());
        TextView reload = view.findViewById(R.id.summary_reload);
        reload.setVisibility(model.dirty ? View.VISIBLE : View.GONE);
        reload.setText(model.version > 0 ? R.string.summary_reload_short : R.string.summary_clear_draft);
        view.findViewById(R.id.summary_reload).setEnabled(!model.busy);
        binding = true;
        update(view.findViewById(R.id.summary_notes), model.notes);
        update(result, model.summary);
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

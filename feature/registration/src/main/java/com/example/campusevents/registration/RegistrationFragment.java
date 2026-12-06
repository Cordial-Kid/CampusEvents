package com.example.campusevents.registration;
import android.content.Context;
import android.os.Bundle;
import android.text.*;
import android.view.View;
import android.widget.*;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.*;
import com.example.campusevents.contract.common.*;
import com.example.campusevents.contract.registration.*;
import com.example.campusevents.platform.invalidation.*;
import com.example.campusevents.platform.ui.*;
import java.text.SimpleDateFormat;
import java.util.*;

public final class RegistrationFragment extends Fragment {
    private final RegistrationApi api;
    private final AttendanceApi attendanceApi;
    private final DataInvalidation invalidation;
    private final Navigator navigator;
    private final java.util.function.BiConsumer<Context, Long> checkIn;
    private RegistrationViewModel model;
    private DataInvalidation.Subscription subscription;
    private long eventId;
    private boolean binding;
    private boolean feedbackOpen;
    private androidx.appcompat.app.AlertDialog cancelDialog;
    public RegistrationFragment(RegistrationApi api,AttendanceApi attendanceApi,DataInvalidation invalidation,Navigator navigator) {
        this(api, attendanceApi, invalidation, navigator, null);
    }
    public RegistrationFragment(RegistrationApi api, AttendanceApi attendanceApi, DataInvalidation invalidation,
                                Navigator navigator, java.util.function.BiConsumer<Context, Long> checkIn) {
        super(R.layout.reg_content);this.api=api;this.attendanceApi=attendanceApi;this.invalidation=invalidation;this.navigator=navigator;this.checkIn=checkIn;
    }
    @Override public android.view.View onCreateView(android.view.LayoutInflater inflater, android.view.ViewGroup parent, Bundle state) {
        android.view.View content = super.onCreateView(inflater, parent, state);
        if (getArguments() != null && getArguments().getLong(com.example.campusevents.platform.ui.RouteArgs.EVENT_ID, 0) > 0) return content;
        android.widget.ScrollView scroll = new android.widget.ScrollView(requireContext());
        scroll.setFillViewport(true);
        scroll.addView(content, new android.widget.ScrollView.LayoutParams(-1, -2));
        return scroll;
    }

    @Override public void onViewCreated(View view,Bundle state) {
        eventId=RouteArgs.fromBundle(getArguments()).eventId;
        model=new ViewModelProvider(this,new ViewModelProvider.Factory() {
            @Override public <T extends ViewModel> T create(Class<T> type) {return type.cast(new RegistrationViewModel(api,attendanceApi));}
        }).get(RegistrationViewModel.class);
        if(state!=null && !model.draftLoaded) {
            model.draftOwner=state.getLong("reg.owner",0);model.draft=state.getString("reg.draft","");model.rating=state.getInt("reg.rating",5);model.draftLoaded=state.getBoolean("reg.draftLoaded");
        }
        if (state != null) feedbackOpen = state.getBoolean("reg.feedbackOpen");
        view.findViewById(R.id.reg_detail).setVisibility(eventId==0?View.GONE:View.VISIBLE);
        view.findViewById(R.id.reg_refresh).setOnClickListener(v -> model.load(eventId));
        if (eventId == 0) {
            CampusEmptyState.bind(view.findViewById(R.id.reg_empty_state),
                    com.example.campusevents.platform.R.drawable.campus_icon_ticket,
                    R.string.reg_empty_title, R.string.reg_empty_message, R.string.reg_browse_events,
                    button -> navigator.open(Route.to(ScreenKey.EVENT_LIST)));
        }
        view.findViewById(R.id.reg_register).setOnClickListener(v -> model.act(eventId,0));
        view.findViewById(R.id.reg_cancel).setOnClickListener(v -> cancelDialog = new androidx.appcompat.app.AlertDialog.Builder(requireContext())
                .setTitle(R.string.reg_confirm_cancel).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.reg_cancel_sign_up, (dialog, which) -> model.act(eventId,1)).show());
        view.findViewById(R.id.reg_feedback_toggle).setOnClickListener(v -> {
            feedbackOpen = !feedbackOpen;
            render(view);
        });
        view.findViewById(R.id.reg_checkin).setOnClickListener(v -> {
            if (checkIn == null) model.act(eventId, 2);
            else checkIn.accept(requireContext(), eventId);
        });
        view.findViewById(R.id.reg_submit).setOnClickListener(v -> model.act(eventId,3));
        EditText feedback=view.findViewById(R.id.reg_feedback);
        feedback.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            public void onTextChanged(CharSequence s,int start,int before,int count) {if(!binding) {model.draft=s.toString();model.draftLoaded=true;}}
            public void afterTextChanged(Editable e) {}
        });
        RatingBar rating=view.findViewById(R.id.reg_rating);
        rating.setOnRatingBarChangeListener((bar,value,fromUser) -> {if(fromUser) {model.rating=(int)value;model.draftLoaded=true;}});
        model.changes.observe(getViewLifecycleOwner(),ignored -> render(view));
        subscription=invalidation.subscribe(change -> {
            if (change.topic == ChangeTopic.SESSION) {
                feedbackOpen = false;
                dismissCancelDialog();
                model.clearIdentity();
            }
            if(change.topic==ChangeTopic.SESSION || change.topic==ChangeTopic.REGISTRATION || change.topic==ChangeTopic.EVENT_CONTENT) model.load(eventId);
        });
    }
    @Override public void onResume() {super.onResume();if(model!=null) model.resume(eventId);}
    @Override public void onDestroyView() {
        dismissCancelDialog();
        if(subscription!=null) subscription.unsubscribe();
        if(model!=null) model.cancelReads();super.onDestroyView();
    }
    private void dismissCancelDialog() {
        if (cancelDialog != null) cancelDialog.dismiss();
        cancelDialog = null;
    }

    @Override public void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("reg.feedbackOpen", feedbackOpen);
        if(model!=null) {state.putLong("reg.owner",model.draftOwner);state.putString("reg.draft",model.draft);state.putInt("reg.rating",model.rating);state.putBoolean("reg.draftLoaded",model.draftLoaded);}
    }
    private void render(View view) {
        TextView status = view.findViewById(R.id.reg_status);
        if (eventId == 0) {
            view.findViewById(R.id.reg_refresh).setVisibility(model.mine != null && !model.mine.success ? View.VISIBLE : View.GONE);
            renderMine(view, status);
            return;
        }
        status.setText(model.message);
        status.setVisibility(model.message.isEmpty() ? View.GONE : View.VISIBLE);
        RegistrationSummary summary = model.summary != null && model.summary.success ? model.summary.data : null;
        TextView headline = view.findViewById(R.id.reg_summary);
        if (summary == null) {
            headline.setText(model.summary == null ? "正在读取报名信息…" : model.summary.message);
        } else {
            headline.setText(summary.myStatus == RegistrationStatus.REGISTERED ? "已报名 · " + summary.activeCount + " 人参加"
                    : "已报名 " + summary.activeCount + " 人 · 剩余 " + summary.remainingCapacity + " 个名额");
        }

        AttendanceView attendance = model.attendance != null && model.attendance.success ? model.attendance.data : null;
        TextView note = view.findViewById(R.id.reg_attendance_status);
        String hint = summary == null ? "" : reason(summary.rejectionCode);
        if (summary != null && summary.myStatus == RegistrationStatus.REGISTERED) {
            hint = attendance == null ? "" : attendance.checkedInAt == null
                    ? attendance.message : "已签到 · " + time(attendance.checkedInAt);
        }
        if (summary != null && summary.canRegister) hint = "";
        note.setText(hint);
        note.setVisibility(hint.isEmpty() ? View.GONE : View.VISIBLE);
        boolean canCheckIn = attendance != null && attendance.canCheckIn;
        boolean canFeedback = attendance != null && attendance.canFeedback;
        action(view, R.id.reg_register, summary != null && summary.canRegister);
        action(view, R.id.reg_checkin, canCheckIn);
        action(view, R.id.reg_cancel, summary != null && summary.canCancel && !canCheckIn);
        action(view, R.id.reg_feedback_toggle, canFeedback);
        ((TextView) view.findViewById(R.id.reg_feedback_toggle)).setText(feedbackOpen ? R.string.reg_feedback_close
                : canFeedback && attendance.rating != null ? R.string.reg_feedback_edit : R.string.reg_feedback_open);
        view.findViewById(R.id.reg_feedback_form).setVisibility(canFeedback && feedbackOpen ? View.VISIBLE : View.GONE);
        EditText feedback = view.findViewById(R.id.reg_feedback);
        RatingBar rating = view.findViewById(R.id.reg_rating);
        feedback.setEnabled(!model.busy);
        rating.setEnabled(!model.busy);
        view.findViewById(R.id.reg_submit).setEnabled(!model.busy);
        binding = true;
        if (!feedback.getText().toString().equals(model.draft)) {
            feedback.setText(model.draft);
            feedback.setSelection(feedback.length());
        }
        rating.setRating(model.rating);
        binding = false;
    }

    private void action(View view, int id, boolean available) {
        View button = view.findViewById(id);
        button.setVisibility(available ? View.VISIBLE : View.GONE);
        button.setEnabled(available && !model.busy);
    }

    private void renderMine(View view, TextView status) {
        LinearLayout rows = view.findViewById(R.id.reg_rows);
        rows.removeAllViews();
        boolean empty = model.mine != null && model.mine.success && model.mine.data.isEmpty();
        view.findViewById(R.id.reg_empty_state).setVisibility(empty ? View.VISIBLE : View.GONE);
        status.setVisibility(empty ? View.GONE : View.VISIBLE);
        if (empty) return;
        if (model.mine == null) { status.setText("正在读取报名记录…"); return; }
        if (!model.mine.success) { status.setText(model.mine.message); return; }
        status.setText("共 " + model.mine.data.size() + " 条报名记录");
        for (RegistrationItem item : model.mine.data) {
            boolean active = item.status == RegistrationStatus.REGISTERED;
            CampusListRow.add(rows, item.event.title, "", status(item.status, item.cancelReason),
                    active ? CampusListRow.Tone.POSITIVE : CampusListRow.Tone.NEUTRAL,
                    time(item.event.startAt) + " · " + item.event.location, "报名于 " + time(item.registeredAt),
                    row -> navigator.open(Route.event(ScreenKey.EVENT_DETAIL, item.event.id)));
        }
    }

    private String time(long millis) {SimpleDateFormat format=new SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.CHINA);format.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));return format.format(new Date(millis));}
    private String status(RegistrationStatus status,CancelReason reason) {
        return status==RegistrationStatus.NONE?"未报名":status==RegistrationStatus.REGISTERED?"已报名":reason==CancelReason.EVENT_CANCELLED?"活动取消，报名已失效":"已取消报名";
    }
    private String reason(ResultCode code) {
        switch(code) {
            case OK:return "报名开放中";
            case NOT_LOGGED_IN:return "请登录学生账号后报名";
            case FORBIDDEN:return "管理员可查看人数，报名操作仅限学生";
            case EVENT_CANCELLED:return "活动已取消";
            case EVENT_STARTED:return "活动已开始，报名已关闭";
            case REGISTRATION_CLOSED:return "报名已截止，开始前仍可取消已有报名";
            case EVENT_FULL:return "名额已满";
            case ALREADY_REGISTERED:return "您已报名，请勿重复提交";
            default:return "当前无法报名";
        }
    }
}

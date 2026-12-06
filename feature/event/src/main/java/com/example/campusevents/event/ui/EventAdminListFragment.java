package com.example.campusevents.event.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import androidx.appcompat.widget.PopupMenu;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.example.campusevents.contract.common.CallHandle;
import com.example.campusevents.contract.event.EventAdminApi;
import com.example.campusevents.contract.event.EventFilter;
import com.example.campusevents.contract.event.EventReadApi;
import com.example.campusevents.contract.event.EventRecord;
import com.example.campusevents.contract.event.EventStatus;
import com.example.campusevents.event.R;
import com.example.campusevents.platform.ui.Navigator;
import com.example.campusevents.platform.ui.Route;
import com.example.campusevents.platform.ui.ScreenKey;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

public final class EventAdminListFragment extends Fragment {
    private final EventReadApi reads;
    private final EventAdminApi admin;
    private final Navigator navigator;
    private final java.util.function.Supplier<com.example.campusevents.contract.common.AsyncCall<Integer>> importLocal;
    private final List<CallHandle> calls = new ArrayList<>();
    private EventAdminViewModel model;
    private LinearLayout rows;
    private TextView status;
    private int requestSequence;
    private AlertDialog activeDialog;

    public EventAdminListFragment(EventReadApi reads, EventAdminApi admin, Navigator navigator) {
        this(reads, admin, navigator, null);
    }

    public EventAdminListFragment(EventReadApi reads, EventAdminApi admin, Navigator navigator,
                                  java.util.function.Supplier<com.example.campusevents.contract.common.AsyncCall<Integer>> importLocal) {
        this.reads = reads;
        this.admin = admin;
        this.navigator = navigator;
        this.importLocal = importLocal;
    }

    @Override public View onCreateView(LayoutInflater inflater, ViewGroup parent, Bundle savedState) {
        View view = inflater.inflate(R.layout.event_admin_list, parent, false);
        model = new ViewModelProvider(this).get(EventAdminViewModel.class);
        rows = view.findViewById(R.id.event_rows);
        status = view.findViewById(R.id.event_list_status);
        view.findViewById(R.id.event_create).setOnClickListener(v -> navigator.open(Route.to(ScreenKey.ADMIN_CREATE)));
        view.findViewById(R.id.event_refresh).setOnClickListener(v -> refresh());
        View importButton = view.findViewById(R.id.event_import_local);
        importButton.setVisibility(importLocal == null ? View.GONE : View.VISIBLE);
        if (importLocal != null) importButton.setOnClickListener(v -> confirmImport(importButton));
        render();
        return view;
    }

    @Override public void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        int sequence = ++requestSequence;
        status.setText("正在读取活动…");
        calls.add(reads.list(new EventFilter()).enqueue(result -> {
            if (rows == null || sequence != requestSequence) return;
            if (!result.success) {
                status.setText(result.message);
                return;
            }
            model.events = result.data;
            status.setText(model.events.isEmpty() ? "暂无活动，点击新增活动" : "共 " + model.events.size() + " 场活动");
            render();
        }));
    }

    private void render() {
        rows.removeAllViews();
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA);
        format.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));
        for (EventRecord event : model.events) {
            View row = getLayoutInflater().inflate(R.layout.event_admin_row, rows, false);
            ((TextView) row.findViewById(R.id.event_row_title)).setText(event.title);
            ((TextView) row.findViewById(R.id.event_row_description)).setText(
                    format.format(new Date(event.startAt)) + " · " + event.location
                    + "\n" + (event.status == EventStatus.CANCELLED ? "已取消" : "名额 " + event.capacity));
            row.findViewById(R.id.event_row_detail).setOnClickListener(v -> navigator.open(Route.event(ScreenKey.EVENT_DETAIL, event.id)));
            View menu = row.findViewById(R.id.event_row_menu);
            boolean editable = event.status == EventStatus.ACTIVE && event.startAt > System.currentTimeMillis();
            menu.setVisibility(editable ? View.VISIBLE : View.GONE);
            menu.setOnClickListener(anchor -> {
                PopupMenu actions = new PopupMenu(requireContext(), anchor);
                actions.getMenu().add(R.string.event_edit).setOnMenuItemClickListener(item -> {
                    navigator.open(Route.event(ScreenKey.ADMIN_EDIT, event.id));
                    return true;
                });
                actions.getMenu().add(R.string.event_cancel).setOnMenuItemClickListener(item -> {
                    confirmCancel(event);
                    return true;
                });
                actions.show();
            });
            rows.addView(row);
        }
    }

    private void confirmCancel(EventRecord event) {
        activeDialog = new AlertDialog.Builder(requireContext()).setTitle("取消活动")
                .setMessage("确认取消“" + event.title + "”？已有报名和提醒也会取消。")
                .setNegativeButton("返回", null)
                .setPositiveButton("确认取消", (dialog, which) -> {
                    status.setText("正在取消…");
                    calls.add(admin.cancel(event.id, event.version).enqueue(result -> {
                        if (status == null) return;
                        if (result.success) refresh();
                        else status.setText(result.message);
                    }));
                }).show();
    }

    private void confirmImport(View button) {
        activeDialog = new AlertDialog.Builder(requireContext()).setTitle(R.string.event_import_local)
                .setMessage(R.string.event_import_confirm).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.event_import_local, (dialog, which) -> {
                    button.setEnabled(false);
                    status.setText(R.string.event_import_working);
                    calls.add(importLocal.get().enqueue(result -> {
                        if (status == null) return;
                        button.setEnabled(true);
                        if (!result.success) { status.setText(result.message); return; }
                        android.widget.Toast.makeText(requireContext(), getString(R.string.event_import_done, result.data),
                                android.widget.Toast.LENGTH_SHORT).show();
                        refresh();
                    }));
                }).show();
    }

    @Override public void onDestroyView() {
        requestSequence++;
        for (CallHandle call : calls) call.cancelDelivery();
        calls.clear();
        if (activeDialog != null) activeDialog.dismiss();
        activeDialog = null;
        rows = null;
        status = null;
        super.onDestroyView();
    }
}

package com.example.campusevents.ui;

import android.os.Bundle;
import android.view.View;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentTransaction;
import com.example.campusevents.R;
import com.example.campusevents.CampusApplication;
import com.example.campusevents.contract.session.Role;
import com.example.campusevents.shared.OnlineCampus;
import com.example.campusevents.shared.SharedCampusActivity;
import com.example.campusevents.platform.ui.DetailSlot;
import com.example.campusevents.platform.ui.NavigationGuard;
import com.example.campusevents.platform.ui.RouteArgs;
import com.example.campusevents.platform.ui.UiRegistry;

public final class DetailFragment extends Fragment implements NavigationGuard {
    private final UiRegistry ui;
    public DetailFragment(UiRegistry ui) { super(R.layout.shell_detail); this.ui = ui; }

    @Override public void onViewCreated(View view, Bundle state) {
        long eventId = requireArguments().getLong(RouteArgs.EVENT_ID);
        if (eventId <= 0) throw new IllegalArgumentException("eventId must be positive");
        OnlineCampus online = ((CampusApplication) requireActivity().getApplication()).graph().online;
        if (online != null && online.viewer() != null && online.viewer().role == Role.ADMIN && OnlineCampus.isRemoteEvent(eventId)) {
            View action = view.findViewById(R.id.shell_attendance_admin);
            action.setVisibility(View.VISIBLE);
            action.setOnClickListener(button -> SharedCampusActivity.open(requireContext(), eventId));
        }
        int[] containers = {R.id.shell_detail_content_slot, R.id.shell_detail_registration_slot,
                R.id.shell_detail_engagement_slot, R.id.shell_detail_summary_slot};
        DetailSlot[] slots = {DetailSlot.CONTENT, DetailSlot.REGISTRATION, DetailSlot.ENGAGEMENT, DetailSlot.SUMMARY};
        FragmentTransaction transaction = getChildFragmentManager().beginTransaction();
        boolean added = false;
        for (int i = 0; i < containers.length; i++) {
            if (getChildFragmentManager().findFragmentById(containers[i]) == null) {
                transaction.replace(containers[i], ui.createPanel(slots[i], eventId));
                added = true;
            }
        }
        if (added) transaction.commit();
    }

    @Override public void requestLeave(Runnable proceed) {
        Fragment summary = getChildFragmentManager().findFragmentById(R.id.shell_detail_summary_slot);
        if (summary instanceof NavigationGuard) ((NavigationGuard) summary).requestLeave(proceed);
        else proceed.run();
    }
}

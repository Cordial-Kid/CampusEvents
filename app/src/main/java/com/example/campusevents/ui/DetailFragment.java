package com.example.campusevents.ui;
import android.os.Bundle;
import android.view.View;
import androidx.fragment.app.Fragment;
import com.example.campusevents.R;
import com.example.campusevents.platform.ui.*;
public final class DetailFragment extends Fragment {
    private final UiRegistry ui;
    public DetailFragment(UiRegistry ui) { super(R.layout.shell_detail); this.ui=ui; }
    @Override public void onViewCreated(View view, Bundle state) {
        long eventId = requireArguments().getLong(RouteArgs.EVENT_ID);
        if (eventId <= 0) throw new IllegalArgumentException("eventId must be positive");
        int[] containers = {R.id.shell_detail_content_slot, R.id.shell_detail_registration_slot,
                R.id.shell_detail_engagement_slot, R.id.shell_detail_summary_slot};
        DetailSlot[] slots = {DetailSlot.CONTENT, DetailSlot.REGISTRATION, DetailSlot.ENGAGEMENT, DetailSlot.SUMMARY};
        androidx.fragment.app.FragmentTransaction transaction = getChildFragmentManager().beginTransaction();
        boolean added = false;
        for (int i = 0; i < containers.length; i++) {
            // Older saved screens can have three restored panels; add only the new/missing one.
            if (getChildFragmentManager().findFragmentById(containers[i]) == null) {
                transaction.replace(containers[i], ui.createPanel(slots[i], eventId));
                added = true;
            }
        }
        if (added) transaction.commit();
    }
}

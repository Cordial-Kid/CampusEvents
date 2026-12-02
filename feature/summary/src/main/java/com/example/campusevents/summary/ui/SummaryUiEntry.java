package com.example.campusevents.summary.ui;

import android.os.Bundle;
import androidx.fragment.app.Fragment;
import com.example.campusevents.contract.summary.ActivitySummaryApi;
import com.example.campusevents.platform.invalidation.DataInvalidation;
import com.example.campusevents.platform.ui.*;
import java.util.Collections;
import java.util.Set;

public final class SummaryUiEntry implements FeatureUiEntry, DetailPanelProvider {
    private final ActivitySummaryApi api;
    private final DataInvalidation invalidation;

    public SummaryUiEntry(ActivitySummaryApi api, DataInvalidation invalidation) {
        this.api = api;
        this.invalidation = invalidation;
    }

    public Set<ScreenKey> screens() { return Collections.emptySet(); }
    public Fragment createScreen(ScreenKey key, RouteArgs args) { throw new IllegalArgumentException("Detail panel only"); }
    public Set<String> fragmentClassNames() { return Collections.singleton(SummaryFragment.class.getName()); }
    public Fragment instantiate(String name) {
        if (!SummaryFragment.class.getName().equals(name)) throw new IllegalArgumentException(name);
        return new SummaryFragment(api, invalidation);
    }
    public DetailSlot slot() { return DetailSlot.SUMMARY; }
    public Fragment createPanel(long eventId) {
        Fragment fragment = instantiate(SummaryFragment.class.getName());
        Bundle args = new Bundle();
        args.putLong(RouteArgs.EVENT_ID, eventId);
        fragment.setArguments(args);
        return fragment;
    }
}

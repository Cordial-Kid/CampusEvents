package com.example.campusevents.platform.ui;

/** Lets a screen resolve unsaved changes before the host navigates away. */
public interface NavigationGuard {
    void requestLeave(Runnable proceed);
}

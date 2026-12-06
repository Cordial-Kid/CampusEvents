package com.example.campusevents.platform.ui;

import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.core.view.ViewCompat;
import com.example.campusevents.platform.R;

public final class CampusEmptyState {
    private CampusEmptyState() {}

    public static void bind(View panel, int icon, int title, int message, int action,
                            View.OnClickListener click) {
        ((ImageView) panel.findViewById(R.id.campus_empty_icon)).setImageResource(icon);
        TextView heading = panel.findViewById(R.id.campus_empty_title);
        heading.setText(title);
        ViewCompat.setAccessibilityHeading(heading, true);
        ((TextView) panel.findViewById(R.id.campus_empty_message)).setText(message);
        TextView button = panel.findViewById(R.id.campus_empty_action);
        button.setText(action);
        button.setOnClickListener(click);
    }
}

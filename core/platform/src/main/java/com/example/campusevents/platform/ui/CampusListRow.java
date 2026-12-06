package com.example.campusevents.platform.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import com.example.campusevents.platform.R;

/** Shared presentation for an activity entry that opens in one tap. */
public final class CampusListRow {
    public enum Tone { NEUTRAL, POSITIVE, WARNING }
    private CampusListRow() {}

    public static void add(ViewGroup list, String title, String category, String state, Tone tone,
                           String meta, String note, View.OnClickListener click) {
        View row = LayoutInflater.from(list.getContext()).inflate(R.layout.campus_list_row, list, false);
        bind(row, title, category, state, tone, meta, note, click);
        list.addView(row);
    }

    public static void bind(View row, String title, String category, String state, Tone tone,
                            String meta, String note, View.OnClickListener click) {
        label(row, R.id.campus_row_title, title);
        label(row, R.id.campus_row_category, category);
        label(row, R.id.campus_row_meta, meta);
        label(row, R.id.campus_row_note, note);
        TextView badge = label(row, R.id.campus_row_state, state);
        badge.setBackgroundResource(tone == Tone.POSITIVE ? R.drawable.campus_state_green
                : tone == Tone.WARNING ? R.drawable.campus_state_warm : R.drawable.campus_state_blue);
        badge.setTextColor(ContextCompat.getColor(row.getContext(), tone == Tone.POSITIVE ? R.color.campus_green
                : tone == Tone.WARNING ? R.color.campus_warm : R.color.campus_action));
        row.findViewById(R.id.campus_row_labels).setVisibility(
                category.isEmpty() && state.isEmpty() ? View.GONE : View.VISIBLE);
        row.setOnClickListener(click);
        ViewCompat.setScreenReaderFocusable(row, true);
    }

    public static void setTime(View row, String start, String end, int color) {
        label(row, R.id.campus_row_start, start);
        label(row, R.id.campus_row_end, end);
        row.findViewById(R.id.campus_row_time).setVisibility(View.VISIBLE);
        View accent = row.findViewById(R.id.campus_row_accent);
        accent.setBackgroundColor(color);
        accent.setVisibility(View.VISIBLE);
    }

    private static TextView label(View row, int id, String content) {
        TextView view = row.findViewById(id);
        view.setText(content);
        view.setVisibility(content.isEmpty() ? View.GONE : View.VISIBLE);
        return view;
    }
}

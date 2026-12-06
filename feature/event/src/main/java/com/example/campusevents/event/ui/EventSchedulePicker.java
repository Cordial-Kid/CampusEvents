package com.example.campusevents.event.ui;

import android.app.DatePickerDialog;
import android.app.Dialog;
import android.os.Bundle;
import android.widget.TimePicker;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.DialogFragment;
import com.example.campusevents.event.R;
import java.util.Calendar;
import java.util.TimeZone;

public final class EventSchedulePicker extends DialogFragment {
    static final String RESULT = "event.schedule.result";
    static final String FIELD = "field";
    static final String TIME = "time";
    static final String DATE_TAG = "event.schedule.date";
    static final String CLOCK_TAG = "event.schedule.clock";
    private static final String CLOCK = "clock";
    private static final String LABEL = "label";

    static EventSchedulePicker date(int field, int label, long initial) {
        return create(field, label, initial, false);
    }

    private static EventSchedulePicker create(int field, int label, long timestamp, boolean clock) {
        EventSchedulePicker fragment = new EventSchedulePicker();
        Bundle arguments = new Bundle();
        arguments.putInt(FIELD, field);
        arguments.putInt(LABEL, label);
        arguments.putLong(TIME, timestamp);
        arguments.putBoolean(CLOCK, clock);
        fragment.setArguments(arguments);
        return fragment;
    }

    @NonNull @Override public Dialog onCreateDialog(Bundle state) {
        Bundle arguments = requireArguments();
        int field = arguments.getInt(FIELD);
        int label = arguments.getInt(LABEL);
        Calendar selected = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"));
        selected.setTimeInMillis(arguments.getLong(TIME));
        if (!arguments.getBoolean(CLOCK)) {
            DatePickerDialog dialog = new DatePickerDialog(requireContext(), (picker, year, month, day) -> {
                selected.set(Calendar.DAY_OF_MONTH, 1);
                selected.set(Calendar.YEAR, year);
                selected.set(Calendar.MONTH, month);
                selected.set(Calendar.DAY_OF_MONTH, day);
                create(field, label, selected.getTimeInMillis(), true).show(getParentFragmentManager(), CLOCK_TAG);
            }, selected.get(Calendar.YEAR), selected.get(Calendar.MONTH), selected.get(Calendar.DAY_OF_MONTH));
            dialog.setTitle(getString(R.string.event_select_date, getString(label)));
            return dialog;
        }
        TimePicker time = (TimePicker) requireActivity().getLayoutInflater().inflate(R.layout.event_clock_picker, null);
        time.setIs24HourView(true);
        time.setHour(selected.get(Calendar.HOUR_OF_DAY));
        time.setMinute(selected.get(Calendar.MINUTE));
        return new AlertDialog.Builder(requireContext())
                .setTitle(getString(R.string.event_select_clock, getString(label)))
                .setView(time)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    selected.set(Calendar.HOUR_OF_DAY, time.getHour());
                    selected.set(Calendar.MINUTE, time.getMinute());
                    selected.set(Calendar.SECOND, 0);
                    selected.set(Calendar.MILLISECOND, 0);
                    Bundle result = new Bundle();
                    result.putLong(TIME, selected.getTimeInMillis());
                    result.putInt(FIELD, field);
                    getParentFragmentManager().setFragmentResult(RESULT, result);
                })
                .create();
    }
}

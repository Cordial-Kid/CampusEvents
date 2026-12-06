package com.example.campusevents.browse;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.core.view.ViewCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;
import com.example.campusevents.contract.browse.EventView;
import com.example.campusevents.contract.event.EventRecord;
import com.example.campusevents.contract.registration.RegistrationSummary;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

final class BrowseTimelineAdapter extends ListAdapter<BrowseTimelineAdapter.Row, BrowseTimelineAdapter.Holder> {
    interface CardBinder {
        void bind(View card, EventView event, boolean student);
    }

    private final CardBinder binder;

    BrowseTimelineAdapter(CardBinder binder) {
        super(new DiffUtil.ItemCallback<Row>() {
            @Override public boolean areItemsTheSame(@NonNull Row first, @NonNull Row second) {
                return first.event.event.id == second.event.event.id;
            }

            @Override public boolean areContentsTheSame(@NonNull Row first, @NonNull Row second) {
                EventRecord oldEvent = first.event.event;
                EventRecord newEvent = second.event.event;
                return first.student == second.student && first.day.equals(second.day)
                        && oldEvent.title.equals(newEvent.title) && oldEvent.category.equals(newEvent.category)
                        && oldEvent.location.equals(newEvent.location)
                        && oldEvent.startAt == newEvent.startAt && oldEvent.endAt == newEvent.endAt
                        && BrowsePresentation.status(first.event).equals(BrowsePresentation.status(second.event))
                        && sameRegistration(first.event.registration.data, second.event.registration.data);
            }
        });
        this.binder = binder;
    }

    void show(List<EventView> events, boolean student) {
        List<Row> rows = new ArrayList<>(events.size());
        SimpleDateFormat formatter = BrowsePresentation.formatter("M月d日 EEEE");
        String previousDate = "";
        for (EventView event : events) {
            String date = formatter.format(new Date(event.event.startAt));
            rows.add(new Row(event, student, date.equals(previousDate) ? "" : date));
            previousDate = date;
        }
        submitList(rows);
    }

    private static boolean sameRegistration(RegistrationSummary first, RegistrationSummary second) {
        if (first == null || second == null) return first == null && second == null;
        return first.activeCount == second.activeCount && first.remainingCapacity == second.remainingCapacity
                && first.myStatus == second.myStatus && first.canRegister == second.canRegister;
    }

    @NonNull @Override public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View item = LayoutInflater.from(parent.getContext()).inflate(R.layout.browse_timeline_row, parent, false);
        return new Holder(item);
    }

    @Override public void onBindViewHolder(@NonNull Holder holder, int position) {
        Row row = getItem(position);
        holder.day.setText(row.day);
        holder.day.setVisibility(row.day.isEmpty() ? View.GONE : View.VISIBLE);
        binder.bind(holder.card, row.event, row.student);
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final TextView day;
        final View card;

        Holder(View item) {
            super(item);
            day = item.findViewById(R.id.browse_day);
            card = item.findViewById(R.id.browse_event_card);
            ViewCompat.setAccessibilityHeading(day, true);
        }
    }

    static final class Row {
        final EventView event;
        final boolean student;
        final String day;

        Row(EventView event, boolean student, String day) {
            this.event = event;
            this.student = student;
            this.day = day;
        }
    }
}

package com.example.campusevents.contract.summary;

/** One student's private notes for one event. Version 0 means not saved yet. */
public final class ActivityNote {
    public final long userId, eventId, version, updatedAt;
    public final String notes, summary;

    public ActivityNote(long userId, long eventId, String notes, String summary,
                        long version, long updatedAt) {
        this.userId = userId;
        this.eventId = eventId;
        this.notes = notes;
        this.summary = summary;
        this.version = version;
        this.updatedAt = updatedAt;
    }
}

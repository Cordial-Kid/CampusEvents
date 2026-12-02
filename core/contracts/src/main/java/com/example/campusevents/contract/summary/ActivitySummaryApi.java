package com.example.campusevents.contract.summary;

import com.example.campusevents.contract.common.AsyncCall;

public interface ActivitySummaryApi {
    int MAX_NOTES_LENGTH = 20000;
    int MAX_SUMMARY_LENGTH = 2000;
    AsyncCall<ActivityNote> get(long eventId);
    /** Generates a preview; does not overwrite saved data. */
    AsyncCall<String> generate(long eventId, String notes);
    AsyncCall<ActivityNote> save(long eventId, String notes, String summary, long expectedVersion);
}

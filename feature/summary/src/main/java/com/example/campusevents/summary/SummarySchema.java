package com.example.campusevents.summary;

import android.database.sqlite.SQLiteDatabase;
import com.example.campusevents.platform.db.SchemaContributor;

final class SummarySchema implements SchemaContributor {
    public String id() { return "summary"; }

    public void create(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE event_notes (userId INTEGER NOT NULL REFERENCES users(id),eventId INTEGER NOT NULL REFERENCES events(id),notes TEXT NOT NULL CHECK(length(trim(notes)) BETWEEN 1 AND 20000),summary TEXT NOT NULL CHECK(length(trim(summary)) BETWEEN 1 AND 2000),version INTEGER NOT NULL CHECK(version>0),updatedAt INTEGER NOT NULL,PRIMARY KEY(userId,eventId))");
    }

    public void migrate(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion == 3 && newVersion == 4) return;
        if (oldVersion == 1 && newVersion == 2) return;
        if (oldVersion == 2 && newVersion == 3) { create(db); return; }
        throw new IllegalStateException("Unsupported summary migration");
    }
}

package com.example.campusevents.platform.db;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import com.example.campusevents.platform.auth.PasswordHasher;

/** Credentials are platform-owned; existing user IDs and their business records remain stable. */
final class AccountSchema {
    private AccountSchema() {}
    static void create(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE accounts (userId INTEGER PRIMARY KEY REFERENCES users(id),username TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(username) BETWEEN 4 AND 24),passwordHash TEXT NOT NULL CHECK(length(passwordHash)>0))");
        try (Cursor users = db.rawQuery("SELECT id,role FROM users WHERE id IN (1,2,3)", null)) {
            while (users.moveToNext()) {
                long id = users.getLong(0);
                if (id == 1 && !"ADMIN".equals(users.getString(1))) continue;
                if (id != 1 && !"STUDENT".equals(users.getString(1))) continue;
                ContentValues account = new ContentValues();
                account.put("userId", id);
                account.put("username", id == 1 ? "admin" : id == 2 ? "student_a" : "student_b");
                account.put("passwordHash", PasswordHasher.hash(id == 1 ? "Admin123!" : "Student123!"));
                db.insertOrThrow("accounts", null, account);
            }
        }
    }
}

PRAGMA journal_mode = WAL;

CREATE TABLE IF NOT EXISTS users (
    id INTEGER PRIMARY KEY,
    username TEXT NOT NULL UNIQUE COLLATE NOCASE,
    name TEXT NOT NULL,
    role TEXT NOT NULL CHECK(role IN ('student', 'admin')),
    salt BLOB NOT NULL,
    password_hash BLOB NOT NULL
);

CREATE TABLE IF NOT EXISTS sessions (
    token_hash BLOB PRIMARY KEY,
    user_id INTEGER NOT NULL REFERENCES users(id),
    expires_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS events (
    id INTEGER PRIMARY KEY,
    title TEXT NOT NULL,
    location TEXT NOT NULL,
    description TEXT NOT NULL,
    category TEXT NOT NULL CHECK(category IN ('TECH', 'SPORT', 'ACADEMIC')),
    start_at INTEGER NOT NULL,
    end_at INTEGER NOT NULL CHECK(end_at > start_at),
    deadline INTEGER NOT NULL CHECK(deadline <= start_at),
    capacity INTEGER NOT NULL CHECK(capacity > 0),
    cancelled INTEGER NOT NULL DEFAULT 0 CHECK(cancelled IN (0, 1)),
    version INTEGER NOT NULL DEFAULT 1
);

CREATE TABLE IF NOT EXISTS registrations (
    event_id INTEGER NOT NULL REFERENCES events(id),
    student_id INTEGER NOT NULL REFERENCES users(id),
    PRIMARY KEY(event_id, student_id)
);

CREATE TABLE IF NOT EXISTS photo_checks (
    id INTEGER PRIMARY KEY,
    event_id INTEGER NOT NULL,
    student_id INTEGER NOT NULL,
    submitted_at INTEGER NOT NULL,
    image BLOB NOT NULL,
    state TEXT NOT NULL CHECK(state IN ('pending', 'approved', 'rejected', 'superseded')),
    reviewed_by INTEGER REFERENCES users(id),
    reviewed_at INTEGER,
    FOREIGN KEY(event_id, student_id) REFERENCES registrations(event_id, student_id)
);

CREATE UNIQUE INDEX IF NOT EXISTS one_pending_photo
    ON photo_checks(event_id, student_id) WHERE state = 'pending';

CREATE TABLE IF NOT EXISTS attendance (
    event_id INTEGER NOT NULL,
    student_id INTEGER NOT NULL,
    checked_at INTEGER NOT NULL,
    method TEXT NOT NULL CHECK(method IN ('photo', 'nfc')),
    PRIMARY KEY(event_id, student_id),
    FOREIGN KEY(event_id, student_id) REFERENCES registrations(event_id, student_id)
);

CREATE TABLE IF NOT EXISTS nfc_passes (
    event_id INTEGER PRIMARY KEY REFERENCES events(id),
    token_hash BLOB NOT NULL,
    expires_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS imported_events (
    fingerprint BLOB PRIMARY KEY,
    event_id INTEGER NOT NULL REFERENCES events(id)
);

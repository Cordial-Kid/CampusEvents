"""Portable SQLite checks against the production credentials DDL; device tests exercise the APIs."""
from pathlib import Path
import re
import sqlite3
import unittest

ROOT = Path(__file__).resolve().parents[1]
SOURCE = (ROOT / "core/platform/src/main/java/com/example/campusevents/platform/db/AccountSchema.java").read_text(encoding="utf-8")
DDL = re.search(r'db.execSQL\("(CREATE TABLE accounts [^"\n]+)"\)', SOURCE).group(1)

class AccountSchemaTest(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(":memory:")
        self.db.execute("PRAGMA foreign_keys=ON")
        self.db.executescript("CREATE TABLE users(id INTEGER PRIMARY KEY,displayName TEXT,role TEXT); INSERT INTO users VALUES(1,'管理员','ADMIN'),(2,'学生甲','STUDENT'); CREATE TABLE app_session(singletonId INTEGER PRIMARY KEY,currentUserId INTEGER REFERENCES users(id),epoch INTEGER); INSERT INTO app_session VALUES(1,2,7);")
        self.db.execute(DDL)

    def tearDown(self):
        self.db.close()

    def test_account_names_are_unique_case_insensitively(self):
        self.db.execute("INSERT INTO accounts VALUES(1,'Admin','hash1')")
        with self.assertRaises(sqlite3.IntegrityError):
            self.db.execute("INSERT INTO accounts VALUES(2,'ADMIN','hash2')")
        self.assertEqual((1,),self.db.execute("SELECT userId FROM accounts WHERE username='admin'").fetchone())

    def test_credentials_require_real_user_and_one_account_per_user(self):
        with self.assertRaises(sqlite3.IntegrityError):
            self.db.execute("INSERT INTO accounts VALUES(999,'invalid','hash')")
        self.db.execute("INSERT INTO accounts VALUES(2,'student_a','hash')")
        with self.assertRaises(sqlite3.IntegrityError):
            self.db.execute("INSERT INTO accounts VALUES(2,'student_b','hash')")

    def test_partial_registration_rolls_back(self):
        self.db.commit()
        with self.assertRaises(sqlite3.IntegrityError):
            with self.db:
                self.db.execute("INSERT INTO users VALUES(3,'新同学','STUDENT')")
                self.db.execute("INSERT INTO accounts VALUES(3,'short','')")
        self.assertEqual((2,),self.db.execute("SELECT count(*) FROM users").fetchone())

    def test_upgrade_preserves_business_records_and_resets_old_unauthenticated_session(self):
        self.db.executescript("CREATE TABLE registrations(userId INTEGER REFERENCES users(id),eventId INTEGER); INSERT INTO registrations VALUES(2,42); CREATE TABLE event_notes(userId INTEGER REFERENCES users(id),notes TEXT); INSERT INTO event_notes VALUES(2,'原活动笔记');")
        source=(ROOT / "core/platform/src/main/java/com/example/campusevents/platform/db/CampusDatabase.java").read_text(encoding='utf-8')
        reset=re.search(r'db.execSQL\("(UPDATE app_session SET currentUserId=NULL[^"\n]+)"\)',source).group(1)
        self.db.execute(reset)
        self.assertEqual((None,8),self.db.execute("SELECT currentUserId,epoch FROM app_session").fetchone())
        self.assertEqual([(2,42)],self.db.execute("SELECT * FROM registrations").fetchall())
        self.assertEqual([(2,'原活动笔记')],self.db.execute("SELECT * FROM event_notes").fetchall())
        self.assertEqual([],self.db.execute("PRAGMA foreign_key_check").fetchall())

if __name__ == '__main__':
    unittest.main(verbosity=2)

"""Check summary uniqueness, ownership constraints and v1/v2 data preservation using production DDL."""
from pathlib import Path
import re
import sqlite3
import unittest

ROOT = Path(__file__).resolve().parents[1]

def statements(path, variable):
    source = (ROOT / path).read_text(encoding="utf-8")
    return ["".join(re.findall(r'"([^"\n]*)"', body))
            for body in re.findall(rf'{variable}\.execSQL\((.*?)\);', source, re.S)
            if '"CREATE ' in body]

SUMMARY = statements("feature/summary/src/main/java/com/example/campusevents/summary/SummarySchema.java", "db")
EVENT = statements("feature/event/src/main/java/com/example/campusevents/event/data/EventSchema.java", "db")
REG = statements("feature/registration/src/main/java/com/example/campusevents/registration/RegistrationModule.java", "db")
ENG = statements("feature/engagement/src/main/java/com/example/campusevents/engagement/EngagementModule.java", "database")

class SummarySchemaTest(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(":memory:")
        self.db.execute("PRAGMA foreign_keys=ON")
        self.db.executescript("CREATE TABLE users(id INTEGER PRIMARY KEY); INSERT INTO users VALUES(1),(2),(3); CREATE TABLE events(id INTEGER PRIMARY KEY); INSERT INTO events VALUES(1),(2);")
        for sql in SUMMARY:
            self.db.execute(sql)

    def tearDown(self):
        self.db.close()

    def insert(self, user=2, event=1, notes="笔记", summary="摘要", version=1):
        self.db.execute("INSERT INTO event_notes VALUES(?,?,?,?,?,100)", (user, event, notes, summary, version))

    def test_separate_students_and_events_and_prevent_duplicates(self):
        self.insert()
        self.insert(user=3)
        self.insert(event=2)
        with self.assertRaises(sqlite3.IntegrityError):
            self.insert()
        self.assertEqual(3, self.db.execute("SELECT COUNT(*) FROM event_notes").fetchone()[0])

    def test_reject_missing_user_or_event(self):
        for user,event in [(999,1),(2,999)]:
            with self.assertRaises(sqlite3.IntegrityError):
                self.insert(user=user,event=event)

    def test_reject_blank_oversized_or_unversioned_notes(self):
        for notes,summary,version in [(" ","摘要",1),("笔记","",1),("字"*20001,"摘要",1),("笔记","字"*2001,1),("笔记","摘要",0)]:
            with self.assertRaises(sqlite3.IntegrityError):
                self.insert(notes=notes,summary=summary,version=version)

    def test_upgrade_preserves_all_existing_business_tables(self):
        for old_version in (1,2):
            with sqlite3.connect(":memory:") as db:
                db.execute("PRAGMA foreign_keys=ON")
                db.executescript("CREATE TABLE users(id INTEGER PRIMARY KEY); INSERT INTO users VALUES(1),(2); CREATE TABLE app_session(currentUserId INTEGER,epoch INTEGER); INSERT INTO app_session VALUES(2,7);")
                for sql in EVENT + sorted(REG,key=lambda sql: "reg_attendance" in sql) + ENG:
                    if old_version == 1 and "CREATE TABLE reg_attendance" in sql:
                        continue
                    db.execute(sql)
                db.execute("INSERT INTO events VALUES(1,'活动','说明','教室',200,300,100,10,'TECH','MANUAL','课程数据','','ACTIVE',1,0,0,1)")
                db.execute("INSERT INTO registrations(userId,eventId,status,cancelReason,registeredAt) VALUES(2,1,'REGISTERED','NONE',10)")
                db.execute("INSERT INTO favorites(userId,eventId,createdAt) VALUES(2,1,10)")
                db.execute("INSERT INTO reminders(userId,eventId,leadMinutes,triggerAt,status,scheduleId,createdAt,updatedAt) VALUES(2,1,5,100,'PENDING',1,10,10)")
                tables = ('events','registrations','favorites','reminders','app_session')
                before = {t:db.execute(f"SELECT * FROM {t}").fetchall() for t in tables}
                if old_version == 1:
                    db.execute(next(sql for sql in REG if sql.startswith('CREATE TABLE reg_attendance')))
                for sql in SUMMARY:
                    db.execute(sql)
                for table in tables:
                    self.assertEqual(before[table],db.execute(f"SELECT * FROM {table}").fetchall())
                db.execute("INSERT INTO event_notes VALUES(2,1,'活动笔记','可编辑摘要',1,100)")
                self.assertEqual([],db.execute("PRAGMA foreign_key_check").fetchall())

if __name__ == "__main__":
    unittest.main(verbosity=2)

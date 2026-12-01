"""Host checks for the production SQLite schema and localization contract."""
from pathlib import Path
import re
import sqlite3
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
SOURCE = (ROOT / 'app/src/main/java/com/naryo/debloater/BehaviorStore.kt').read_text()
SQL = re.findall(r'db\.execSQL\("([^"]+)"', SOURCE)

class BehaviorStorageTests(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(':memory:')
        for query in SQL:
            if query.startswith('CREATE '):
                self.db.execute(query)
        self.insert = next(q for q in SQL if 'retained) VALUES' in q)

    def test_repeated_samples_do_not_inflate_counts(self):
        row = ('com.example.app', 10001, 'android:camera', 1000, 0, 0, 0)
        for _ in range(20):
            self.db.execute(self.insert, row)
        self.assertEqual(self.db.execute('SELECT COUNT(*) FROM events').fetchone()[0], 1)

    def test_different_users_and_rejections_do_not_collapse(self):
        for uid, denied in [(10001, 0), (10001, 1), (110001, 0)]:
            self.db.execute(self.insert, ('com.example.app', uid, 'android:camera', 1000, 0, denied, 0))
        self.assertEqual(self.db.execute('SELECT COUNT(*) FROM events').fetchone()[0], 3)

    def test_retention_keeps_boundary_and_newer(self):
        for at in [999, 1000, 1001]:
            self.db.execute(self.insert, ('com.example.app', 10001, 'android:camera', at, 0, 0, 0))
        query = next(q for q in SQL if q.startswith('DELETE FROM events WHERE at'))
        self.db.execute(query, (1000,))
        self.assertEqual(self.db.execute('SELECT at FROM events ORDER BY at').fetchall(), [(1000,), (1001,)])

    def test_clear_package_preserves_other_packages(self):
        for pkg in ['com.example.a', 'com.example.b']:
            self.db.execute(self.insert, (pkg, 10001, 'android:camera', 1000, 0, 0, 0))
        self.db.execute('DELETE FROM events WHERE pkg=?', ('com.example.a',))
        self.assertEqual(self.db.execute('SELECT pkg FROM events').fetchall(), [('com.example.b',)])

    def test_live_replay_deduplicates_but_same_millisecond_events_are_distinct(self):
        query = next(q for q in SQL if 'eventKey,kind) VALUES' in q)
        row = ('com.example.app', 10001, 'android:camera', 1000, 0, 0, 0, 0, 'live', 'session:1', 'noted')
        self.db.execute(query, row)
        self.db.execute(query, row)
        self.db.execute(query, row[:9] + ('session:2', 'noted'))
        self.assertEqual(self.db.execute('SELECT COUNT(*) FROM events').fetchone()[0], 2)
        self.assertEqual(self.db.execute('SELECT SUM(stateKnown) FROM events').fetchone()[0], 0)

    def test_upgrade_preserves_existing_snapshots(self):
        old = sqlite3.connect(':memory:')
        old.execute('CREATE TABLE events(id INTEGER PRIMARY KEY, pkg TEXT NOT NULL, uid INTEGER NOT NULL, op TEXT NOT NULL, at INTEGER NOT NULL, background INTEGER NOT NULL, denied INTEGER NOT NULL, retained INTEGER NOT NULL, UNIQUE(pkg,uid,op,at,background,denied))')
        old.execute("INSERT INTO events VALUES(7,'com.example.app',10001,'android:camera',1000,1,0,1)")
        old.execute(next(q for q in SQL if q.startswith('ALTER TABLE')))
        old.execute(next(q for q in SQL if q.startswith('DROP INDEX')))
        for query in SQL:
            if query.startswith('CREATE '):
                old.execute(query)
        old.execute(next(q for q in SQL if q.startswith('INSERT INTO events(')))
        old.execute(next(q for q in SQL if q.startswith('DROP TABLE')))
        self.assertEqual(old.execute('SELECT id,background,retained,stateKnown,source FROM events').fetchone(), (7,1,1,1,'snapshot'))

    def test_management_and_monitoring_bind_distinct_sdk_tags(self):
        java = ROOT / 'app/src/main/java/com/naryo/debloater'
        management = (java / 'MainActivity.kt').read_text()
        monitoring = (java / 'BehaviorMonitorService.kt').read_text()
        self.assertIn('.tag(UserServiceIdentity.management(', management)
        self.assertIn('.tag(UserServiceIdentity.monitoring(', monitoring)
        self.assertNotIn('.tag(UserServiceIdentity.management(', monitoring)
        self.assertNotIn('.tag(UserServiceIdentity.monitoring(', management)

    def test_localized_keys_and_format_placeholders_match(self):
        def strings(folder):
            root = ET.parse(ROOT / 'app/src/main/res' / folder / 'strings.xml').getroot()
            rows = [(e.attrib['name'], e.text or '') for e in root]
            self.assertEqual(len(rows), len(dict(rows)))
            return dict(rows)
        english, chinese = strings('values'), strings('values-zh')
        self.assertEqual(english.keys(), chinese.keys())
        for key in english:
            if key.startswith('behavior_'):
                self.assertEqual(re.findall(r'%\d+\$[ds]', english[key]), re.findall(r'%\d+\$[ds]', chinese[key]), key)

if __name__ == '__main__':
    unittest.main()

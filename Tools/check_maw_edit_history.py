"""Run with python3 Tools/check_maw_edit_history.py. Uses only the standard library."""
import re
import sqlite3
import unittest
from pathlib import Path


JAVA = Path(__file__).resolve().parents[1] / 'TMessagesProj/src/main/java'
MAW = JAVA / 'com/exteragram/messenger/maw'


class HistoryTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.source = (MAW / 'MawEditHistory.java').read_text()
        # Exercise the same statements bound by Android, including placeholder order.
        cls.sql = {
            key: ''.join(re.findall(r'"([^"]*)"', value))
            for key, value in re.findall(
                r'private static final String (\w+) =\s*((?:"[^"]*"\s*\+\s*)*"[^"]*");',
                cls.source)
        }

    def setUp(self):
        self.db = sqlite3.connect(':memory:')
        self.addCleanup(self.db.close)
        self.db.execute('CREATE TABLE messages_v2(uid INTEGER, mid INTEGER, PRIMARY KEY(uid, mid))')
        self.db.execute('INSERT INTO messages_v2 VALUES(-42,7)')
        for key in ['CREATE_TABLE', 'CREATE_INDEX', 'CREATE_TRIGGER']:
            self.db.execute(self.sql[key])

    def record(self, text, owner=12345678901, peer=-42, mid=7, date=10):
        self.db.execute(self.sql['INSERT'], (owner, peer, mid, date, text))
        self.db.execute(self.sql['TRIM_MESSAGE'], (owner, peer, mid))
        self.db.execute(self.sql['TRIM_OWNER'], (owner,))

    def load(self, owner=12345678901, peer=-42, mid=7):
        return self.db.execute(self.sql['READ'], (owner, peer, mid)).fetchall()

    def test_same_second_revisions_and_unicode(self):
        values = ["привет!'📍", 'second', "привет!'📍"]
        for value in values:
            self.record(value)
            self.record(value)
        self.assertEqual(self.load(), [(10, text) for text in reversed(values)])

    def test_account_thread_and_clear_isolation(self):
        self.record('original')
        self.record('other chat', peer=42)
        self.record('other message', mid=8)
        self.record('other account', owner=2)
        self.assertEqual(self.load(), [(10, 'original')])
        self.db.execute(self.sql['CLEAR'], (12345678901,))
        self.assertEqual(self.load(), [])
        self.assertEqual(self.load(peer=42), [])
        self.assertEqual(self.load(mid=8), [])
        self.assertEqual(self.load(owner=2), [(10, 'other account')])

    def test_delete_purges_but_replace_keeps_history(self):
        self.record('original')
        self.record('unrelated', mid=8)
        self.db.execute('REPLACE INTO messages_v2 VALUES(-42,7)')
        self.assertEqual(self.load(), [(10, 'original')])
        self.db.execute('DELETE FROM messages_v2 WHERE uid=-42 AND mid=7')
        self.assertEqual(self.load(), [])
        self.assertEqual(self.load(mid=8), [(10, 'unrelated')])

    def test_bounded_retention(self):
        for i in range(20):
            self.record(str(i), date=i)
        self.assertEqual(self.load(), [(i, str(i)) for i in range(19, 4, -1)])
        self.record('other owner', owner=2)
        for i in range(1501):
            self.record(str(i), mid=100+i)
        self.assertEqual(self.load(), [])
        self.assertEqual(self.load(mid=100), [])
        self.assertEqual(self.load(mid=101), [(10, '1')])
        self.assertEqual(self.load(owner=2), [(10, 'other owner')])

    def test_history_is_not_global_or_collected_from_all_updates(self):
        self.assertNotIn('maw_edit_history.json', (MAW / 'MawAyuController.kt').read_text())
        controller = (JAVA / 'org/telegram/messenger/MessagesController.java').read_text()
        self.assertNotIn('MawAyuController.recordEdit', controller)
        self.assertIn('putEditedMessages(messagesRes', controller)
        for guard in ['ayu_edit_history', 'noforwards', 'ttl_period', 'ttl_seconds',
                      'TL_messageEntitySpoiler', 'DialogObject.isUserDialog', 'DialogObject.isChatDialog',
                      'noforwards_peer_enabled', 'noforwards_my_enabled', 'MawStreamer.active()']:
            self.assertIn(guard, self.source)


if __name__ == '__main__':
    unittest.main()

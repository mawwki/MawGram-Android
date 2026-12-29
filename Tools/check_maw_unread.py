"""Run with python3 Tools/check_maw_unread.py (requires a JDK)."""
import subprocess
import tempfile
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1] / 'TMessagesProj/src/main/java'
MAW = ROOT / 'com/exteragram/messenger/maw'
TG = ROOT / 'org/telegram'
# Small test doubles for Android storage and Telegram state. The class under test is
# compiled from the shipping source, without network, Android runtime or real accounts.
STUBS = {
    'android/content/SharedPreferences.java': """
package android.content;
import java.util.HashMap;
public class SharedPreferences {
    public final HashMap<String,Boolean> values = new HashMap<>();
    public boolean getBoolean(String key, boolean fallback) {return values.getOrDefault(key, fallback);}
    public HashMap<String,Boolean> getAll() {return new HashMap<>(values);}
    public Editor edit() {return new Editor();}
    public class Editor {
        public Editor putBoolean(String key, boolean value) {values.put(key,value);return this;}
        public Editor remove(String key) {values.remove(key);return this;}
        public void apply() {}
    }
}""",
    'org/telegram/messenger/UserConfig.java': """
package org.telegram.messenger;
public class UserConfig {
    public static UserConfig[] accounts = {new UserConfig(),new UserConfig()};
    public static UserConfig getInstance(int index) {return accounts[index];}
    public long id;
    public long getClientUserId() {return id;}
}""",
    'org/telegram/messenger/MessagesController.java': """
package org.telegram.messenger;
import android.content.SharedPreferences;
public class MessagesController {
    public static final SharedPreferences[] prefs = {new SharedPreferences(),new SharedPreferences()};
    public static SharedPreferences getMainSettings(int index) {return prefs[index];}
}""",
    'org/telegram/messenger/DialogObject.java': """
package org.telegram.messenger;
public class DialogObject {
    public static boolean isUserDialog(long did) {return did > 0 && (did & 0x6000000000000000L) == 0;}
    public static boolean isChatDialog(long did) {return did < 0;}
}""",
    'org/telegram/messenger/MessageObject.java': """
package org.telegram.messenger;
public class MessageObject {
    public static boolean isEphemeralMessageId(int id) {return (id & 0x70000000) == 0x60000000;}
}""",
    'UnreadTest.java': """
import com.exteragram.messenger.maw.MawKeepUnread;
import org.telegram.messenger.UserConfig;
public class UnreadTest {
    public static void main(String[] args) {
        UserConfig.getInstance(0).id = 10000000042L;
        UserConfig.getInstance(1).id = 123L;
        long did = 10000000000L;
        assert !MawKeepUnread.isEnabled(0, did);
        assert MawKeepUnread.setEnabled(0, did, true);
        assert MawKeepUnread.isEnabled(0, did);
        assert !MawKeepUnread.isEnabled(1, did);
        assert !MawKeepUnread.isEnabled(0, -did);
        assert !MawKeepUnread.blocks(0, did, 0x60000001);
        assert MawKeepUnread.blocks(0, did, 100);
        assert !MawKeepUnread.setEnabled(0, 0x4000000000000001L, true);
        assert !MawKeepUnread.setEnabled(0, 0x2000000000000001L, true);
        assert !MawKeepUnread.setEnabled(0, 0, true);
        assert !MawKeepUnread.setEnabled(0, 10000000042L, true);
        UserConfig.getInstance(0).id = 7;
        assert !MawKeepUnread.isEnabled(0, did);
        UserConfig.getInstance(0).id = 10000000042L;
        assert MawKeepUnread.isEnabled(0, did);
        MawKeepUnread.setEnabled(1, did, true);
        MawKeepUnread.setEnabled(0, did, false);
        assert !MawKeepUnread.isEnabled(0, did);
        assert MawKeepUnread.isEnabled(1, did);
        MawKeepUnread.setEnabled(0, -did, true);
        MawKeepUnread.clearAccount(0);
        assert !MawKeepUnread.isEnabled(0, -did);
        assert MawKeepUnread.isEnabled(1, did);
        UserConfig.getInstance(1).id = 0;
        assert !MawKeepUnread.isEnabled(1, did);
    }
}
"""
}


class KeepUnreadTest(unittest.TestCase):
    def test_account_persistence_and_exclusions(self):
        with tempfile.TemporaryDirectory() as folder:
            for name, text in STUBS.items():
                path = Path(folder) / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(text)
            subprocess.run(['javac', '-d', folder, MAW / 'MawKeepUnread.java', *STUBS], cwd=folder, check=True)
            subprocess.run(['java', '-ea', '-cp', folder, 'UnreadTest'], cwd=folder, check=True)

    def test_read_paths(self):
        controller = (TG / 'messenger/MessagesController.java').read_text()
        self.assertIn('MawKeepUnread.blocks(currentAccount, task.dialogId, task.maxId)', controller)
        self.assertIn('MawKeepUnread.clearAccount(currentAccount)', controller)
        self.assertIn('markDialogAsReadExplicitly(dialog)', (TG / 'ui/DialogsActivity.java').read_text())
        self.assertIn('markDialogAsReadExplicitly(dialog)', (TG / 'ui/ChatActivity.java').read_text())
        self.assertIn('onUserActionInChat(currentAccount, dialog_id)', (TG / 'ui/Components/ChatActivityEnterView.java').read_text())


if __name__ == '__main__':
    unittest.main()

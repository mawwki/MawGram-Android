package com.exteragram.messenger.maw;

import android.content.SharedPreferences;

import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.UserConfig;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Local per-dialog policy, keyed by both the account's owner and the Telegram dialog ID. */
public final class MawKeepUnread {
    private static final String PREFIX = "maw_keep_unread.";
    private static final Set<String> afterSend = ConcurrentHashMap.newKeySet();

    private MawKeepUnread() {}

    private static String ownerPrefix(int account) {
        return PREFIX + UserConfig.getInstance(account).getClientUserId() + ".";
    }

    private static String key(int account, long dialogId) {
        long ownerId = UserConfig.getInstance(account).getClientUserId();
        if (ownerId <= 0 || dialogId == ownerId ||
                !(DialogObject.isUserDialog(dialogId) || DialogObject.isChatDialog(dialogId))) {
            return null;
        }
        return PREFIX + ownerId + "." + dialogId;
    }

    public static boolean isEnabled(int account, long dialogId) {
        String key = key(account, dialogId);
        return key != null && MessagesController.getMainSettings(account).getBoolean(key, false);
    }

    public static boolean blocks(int account, long dialogId, int messageId) {
        return !MessageObject.isEphemeralMessageId(messageId) && isEnabled(account, dialogId);
    }

    public static boolean setEnabled(int account, long dialogId, boolean enabled) {
        String key = key(account, dialogId);
        if (key == null) {
            return false;
        }
        afterSend.remove(key);
        SharedPreferences.Editor editor = MessagesController.getMainSettings(account).edit();
        if (enabled) {
            editor.putBoolean(key, true);
        } else {
            editor.remove(key);
        }
        editor.apply();
        return true;
    }

    // A Ghost Read exception after sending must never reach a different account
    // or survive an explicit change to this dialog's read policy.
    static void allowAfterSend(int account, long dialogId) {
        if (!isEnabled(account, dialogId)) {
            afterSend.add(ownerPrefix(account) + dialogId);
        }
    }

    static boolean consumeAfterSend(int account, long dialogId) {
        return afterSend.remove(ownerPrefix(account) + dialogId);
    }

    public static void clearAccount(int account) {
        String prefix = ownerPrefix(account);
        afterSend.removeIf(key -> key.startsWith(prefix));
        SharedPreferences preferences = MessagesController.getMainSettings(account);
        SharedPreferences.Editor editor = preferences.edit();
        for (String key : preferences.getAll().keySet()) {
            if (key.startsWith(prefix)) {
                editor.remove(key);
            }
        }
        editor.apply();
    }
}

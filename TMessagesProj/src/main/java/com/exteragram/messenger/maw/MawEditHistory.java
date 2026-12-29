package com.exteragram.messenger.maw;

import org.telegram.SQLite.SQLiteCursor;
import org.telegram.SQLite.SQLiteDatabase;
import org.telegram.SQLite.SQLiteException;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;

/**
 * Local, opt-in text revisions. All database methods run on the account storage queue.
 * The archive lives in that account's cache database and is removed with it on logout.
 */
public final class MawEditHistory {
    private MawEditHistory() {}

    public static final class Entry {
        public final int date;
        public final String text;

        private Entry(int date, String text) {
            this.date = date;
            this.text = text;
        }
    }

    private static final String CREATE_TABLE = "CREATE TABLE IF NOT EXISTS maw_edit_history (" +
            "id INTEGER PRIMARY KEY, owner_id INTEGER NOT NULL, uid INTEGER NOT NULL, " +
            "mid INTEGER NOT NULL, date INTEGER NOT NULL, body TEXT NOT NULL)";
    private static final String CREATE_INDEX = "CREATE INDEX IF NOT EXISTS maw_history_idx " +
            "ON maw_edit_history(uid, mid, owner_id, id)";
    // SQLite's default recursive_triggers=OFF keeps the revisions on REPLACE INTO messages_v2.
    private static final String CREATE_TRIGGER = "CREATE TRIGGER IF NOT EXISTS maw_history_delete " +
            "AFTER DELETE ON messages_v2 BEGIN " +
            "DELETE FROM maw_edit_history WHERE uid = OLD.uid AND mid = OLD.mid; END";
    private static final String INSERT = "INSERT INTO maw_edit_history(owner_id, uid, mid, date, body) " +
            "SELECT ?1, ?2, ?3, ?4, ?5 WHERE ?5 IS NOT (SELECT body FROM maw_edit_history " +
            "WHERE owner_id = ?1 AND uid = ?2 AND mid = ?3 ORDER BY id DESC LIMIT 1)";
    private static final String TRIM_MESSAGE = "DELETE FROM maw_edit_history " +
            "WHERE owner_id = ?1 AND uid = ?2 AND mid = ?3 AND id <= (SELECT id FROM maw_edit_history " +
            "WHERE owner_id = ?1 AND uid = ?2 AND mid = ?3 ORDER BY id DESC LIMIT 1 OFFSET 15)";
    private static final String TRIM_OWNER = "DELETE FROM maw_edit_history WHERE owner_id = ?1 AND " +
            "id <= (SELECT id FROM maw_edit_history WHERE owner_id = ?1 ORDER BY id DESC LIMIT 1 OFFSET 1500)";
    private static final String READ = "SELECT date, body FROM maw_edit_history " +
            "WHERE owner_id = ? AND uid = ? AND mid = ? ORDER BY id DESC LIMIT 15";
    private static final String CLEAR = "DELETE FROM maw_edit_history WHERE owner_id = ?";

    public static boolean enabled() {
        return MawConfig.boolValue("ayu_edit_history");
    }

    private static boolean allowedMessage(TLRPC.Message message, long dialogId) {
        if (message == null || message.getClass() != TLRPC.TL_message.class || message.id <= 0 ||
                message.peer_id == null || message.action != null || MessageObject.isEphemeral(message) ||
                message.send_state != 0 || message.quick_reply_shortcut_id != 0 ||
                message.noforwards || message.ttl != 0 || message.ttl_period != 0 || message.expire_date != 0 ||
                message.destroyTime != 0 || message.destroyTimeMillis != 0 || !message.restriction_reason.isEmpty() ||
                MessageObject.getDialogId(message) != dialogId) {
            return false;
        }
        for (TLRPC.MessageEntity entity : message.entities) {
            if (entity instanceof TLRPC.TL_messageEntitySpoiler) {
                return false;
            }
        }
        TLRPC.MessageMedia media = message.media;
        return media == null || (media.ttl_seconds == 0 && !media.spoiler &&
                (media instanceof TLRPC.TL_messageMediaEmpty || media instanceof TLRPC.TL_messageMediaWebPage ||
                 media instanceof TLRPC.TL_messageMediaPhoto || media instanceof TLRPC.TL_messageMediaDocument));
    }

    // Consult raw Telegram flags even when another feature changes the forwarding menu.
    private static boolean allowedUser(TLRPC.UserFull user, long dialogId) {
        return user != null && user.id == dialogId && user.ttl_period == 0 &&
                !user.noforwards_peer_enabled && !user.noforwards_my_enabled;
    }

    private static boolean allowedChat(TLRPC.Chat chat, long dialogId) {
        return (chat instanceof TLRPC.TL_channel || chat instanceof TLRPC.TL_chat) &&
                chat.id == -dialogId && !chat.min && !chat.noforwards && !chat.left && !chat.kicked &&
                !chat.deactivated && !chat.restricted && chat.restriction_reason.isEmpty() && chat.migrated_to == null;
    }

    public static boolean canShow(MessageObject object, long ownerId, long dialogId, MessagesController controller) {
        if (!enabled() || ownerId <= 0 || MawStreamer.active() || object == null || object.deleted ||
                !allowedMessage(object.messageOwner, dialogId) || object.messageOwner.edit_date <= 0 ||
                object.isSponsored() || object.isSensitive() || object.isSecretMedia()) {
            return false;
        }
        if (DialogObject.isUserDialog(dialogId)) {
            return dialogId == ownerId || allowedUser(controller.getUserFull(dialogId), dialogId);
        }
        return DialogObject.isChatDialog(dialogId) && allowedChat(controller.getChat(-dialogId), dialogId);
    }

    private static boolean allowedPeer(SQLiteDatabase db, long ownerId, long dialogId) throws SQLiteException {
        if (ownerId <= 0 || !(DialogObject.isUserDialog(dialogId) || DialogObject.isChatDialog(dialogId))) {
            return false;
        }
        if (ownerId == dialogId) {
            return true;
        }
        boolean user = dialogId > 0;
        SQLiteCursor cursor = db.queryFinalized(user ? "SELECT info FROM user_settings WHERE uid = ?" :
                "SELECT data FROM chats WHERE uid = ?", Math.abs(dialogId));
        try {
            if (!cursor.next()) {
                return false;
            }
            return user ? allowedUser(cursor.tlObjectValue(0, TLRPC.UserFull::TLdeserialize, true), dialogId) :
                    allowedChat(cursor.tlObjectValue(0, TLRPC.Chat::TLdeserialize, true), dialogId);
        } finally {
            cursor.dispose();
        }
    }

    private static void execute(SQLiteDatabase db, String sql, Object... args) throws SQLiteException {
        SQLiteCursor cursor = db.queryFinalized(sql, args);
        try {
            cursor.next();
        } finally {
            cursor.dispose();
        }
    }

    public static void record(SQLiteDatabase db, long ownerId, long dialogId, TLRPC.Message previous, TLRPC.Message edited) {
        try {
            if (!enabled() || previous.id != edited.id || previous.date != edited.date ||
                    edited.edit_date <= 0 || edited.edit_date < previous.edit_date ||
                    previous.message == null || previous.message.isEmpty() || previous.message.equals(edited.message) ||
                    !allowedMessage(previous, dialogId) || !allowedMessage(edited, dialogId) ||
                    !allowedPeer(db, ownerId, dialogId)) {
                return;
            }
            execute(db, CREATE_TABLE);
            execute(db, CREATE_INDEX);
            execute(db, CREATE_TRIGGER);
            int date = previous.edit_date > 0 ? previous.edit_date : previous.date;
            execute(db, INSERT, ownerId, dialogId, previous.id, date, previous.message);
            execute(db, TRIM_MESSAGE, ownerId, dialogId, previous.id);
            execute(db, TRIM_OWNER, ownerId);
        } catch (Exception error) {
            // An optional archive must never interrupt Telegram's message update.
            FileLog.e("MawEditHistory write failed: " + error.getClass().getSimpleName());
        }
    }

    public static ArrayList<Entry> read(SQLiteDatabase db, long ownerId, long dialogId, int mid) {
        ArrayList<Entry> entries = new ArrayList<>();
        try {
            if (!enabled() || !db.tableExists("maw_edit_history") || !allowedPeer(db, ownerId, dialogId)) {
                return entries;
            }
            SQLiteCursor cursor = db.queryFinalized("SELECT data FROM messages_v2 " +
                    "WHERE uid = ? AND mid = ? AND ttl = 0 AND send_state = 0", dialogId, mid);
            try {
                if (!cursor.next() || !allowedMessage(cursor.tlObjectValue(0, TLRPC.Message::TLdeserialize, true), dialogId)) {
                    return entries;
                }
            } finally {
                cursor.dispose();
            }
            cursor = db.queryFinalized(READ, ownerId, dialogId, mid);
            try {
                while (cursor.next()) {
                    entries.add(new Entry(cursor.intValue(0), cursor.stringValue(1)));
                }
            } finally {
                cursor.dispose();
            }
            return entries;
        } catch (Exception error) {
            FileLog.e("MawEditHistory read failed: " + error.getClass().getSimpleName());
            return null;
        }
    }

    public static boolean clear(SQLiteDatabase db, long ownerId) {
        try {
            if (db.tableExists("maw_edit_history")) {
                execute(db, CLEAR, ownerId);
            }
            return true;
        } catch (Exception error) {
            FileLog.e("MawEditHistory clear failed: " + error.getClass().getSimpleName());
            return false;
        }
    }
}

package org.telegram.messenger;

import android.util.LongSparseArray;

import org.telegram.SQLite.SQLiteCursor;
import org.telegram.SQLite.SQLiteException;
import org.telegram.messenger.SmartCacheFiles.Entry;
import org.telegram.messenger.SmartCacheSource.Blob;
import org.telegram.tgnet.NativeByteBuffer;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Read-only join between Telegram's per-account file and message stores. */
final class SmartCacheIndex {
    private static final Object[] NONE = {};
    private static final String[] MESSAGE_TABLES = {"messages_v2", "messages_topics", "media_v4", "media_topics"};
    private static final int BATCH = 64;

    static final class Account {
        final long self;
        final SmartCacheSource paths, messages;
        final LongSparseArray<CacheByChatsController.KeepMediaException> exceptions;
        final int[] explicitRetention;
        final LongSparseArray<Integer> chatTypes = new LongSparseArray<>();

        Account(long self, SmartCacheSource paths, SmartCacheSource messages,
                LongSparseArray<CacheByChatsController.KeepMediaException> exceptions, int[] explicitRetention) {
            if (self <= 0) throw new IllegalArgumentException("Missing account identity");
            this.self = self;
            this.paths = paths;
            this.messages = messages;
            this.exceptions = exceptions;
            this.explicitRetention = explicitRetention;
        }

        void respectRetention(Entry file, long dialog) {
            CacheByChatsController.KeepMediaException override = exceptions.get(dialog);
            if (override != null) {
                retain(file, override.keepMedia);
            } else if (dialog > 0) {
                retain(file, explicitRetention[CacheByChatsController.KEEP_MEDIA_TYPE_USER]);
            } else {
                Integer type = chatTypes.get(dialog);
                if (type != null) retain(file, explicitRetention[type]);
                else {
                    retain(file, explicitRetention[CacheByChatsController.KEEP_MEDIA_TYPE_GROUP]);
                    retain(file, explicitRetention[CacheByChatsController.KEEP_MEDIA_TYPE_CHANNEL]);
                }
            }
        }

        private static void retain(Entry file, int setting) {
            if (setting == -1 || setting == CacheByChatsController.KEEP_MEDIA_DELETE) return;
            long seconds = CacheByChatsController.getDaysInSeconds(setting);
            if (seconds == Long.MAX_VALUE) file.blocked = true;
            else file.keepUntil = Math.max(file.keepUntil, file.lastUse + seconds);
        }
    }

    private static final class Owner {
        final String path;
        final long dialog;
        final int message, type;

        Owner(SQLiteCursor row) throws SQLiteException {
            path = row.stringValue(0);
            dialog = row.isNull(1) || row.isNull(2) || row.isNull(3) ? 0 : row.longValue(1);
            message = row.intValue(2);
            type = row.intValue(3);
        }
    }

    private static final class Mapping {
        final String path;
        final long documentId;
        final int type, flags;

        Mapping(SQLiteCursor row) throws SQLiteException {
            path = row.stringValue(0);
            documentId = row.isNull(1) ? 0 : row.longValue(1);
            type = row.isNull(2) ? -1 : row.intValue(2);
            flags = row.isNull(3) ? -1 : row.intValue(3);
        }

        boolean matches(Entry file, SmartCacheMedia protectedMedia) {
            return flags == 0 && documentId != 0
                    && (type == FileLoader.MEDIA_DIR_IMAGE || type == FileLoader.MEDIA_DIR_VIDEO
                        || type == FileLoader.MEDIA_DIR_DOCUMENT || type == FileLoader.MEDIA_DIR_CACHE)
                    && !protectedMedia.documents.contains(documentId) && !protectedMedia.photos.contains(documentId)
                    && (file.key.endsWith("_" + documentId) || file.key.startsWith(documentId + "_"));
        }
    }

    private static final class Reference {
        final long dialog;
        final int mid;
        final List<Entry> files = new ArrayList<>();
        boolean found;

        Reference(Owner owner) {
            dialog = owner.dialog;
            mid = owner.message;
        }
    }

    private final List<Account> accounts;
    private final SmartCacheMedia protectedMedia;
    private final Runnable check;
    private final Map<String, List<Entry>> byKey = new HashMap<>();
    private final Map<String, Entry> byPath = new HashMap<>();

    SmartCacheIndex(List<Account> accounts, SmartCacheMedia protectedMedia, Runnable check) {
        if (accounts.isEmpty()) throw new IllegalStateException("No active accounts");
        this.accounts = accounts;
        this.protectedMedia = protectedMedia;
        this.check = check;
    }

    void checkpoint() throws Exception {
        check.run();
        for (Account account : accounts) {
            account.paths.checkpoint();
            account.messages.checkpoint();
        }
        check.run();
    }

    void verify(List<Entry> files) throws Exception {
        checkpoint();
        for (Entry file : files) {
            byKey.computeIfAbsent(file.key, key -> new ArrayList<>()).add(file);
            byPath.put(file.path, file);
            byPath.put(file.canonical, file);
        }
        protectedMedia.restrictKeys(byKey.keySet());
        // Finish every account's exclusion set first. The last writer of paths_by_dialog_id
        // may be another chat, and one physical file can serve multiple signed-in accounts.
        for (Account account : accounts) collectProtected(account);
        for (Account account : accounts) {
            avatars(account);
            for (int start = 0; start < files.size(); start += BATCH) {
                inspectOwners(account, files.subList(start, Math.min(start + BATCH, files.size())));
            }
        }
        for (Entry file : files) {
            if (protectedMedia.containsKey(file.key)) file.blocked = true;
        }
        checkpoint();
    }

    private static NativeByteBuffer buffer(Blob row) throws Exception {
        NativeByteBuffer data = new NativeByteBuffer(row.data.length);
        data.writeBytes(row.data);
        data.rewind();
        return data;
    }

    private static TLRPC.Message readMessage(Blob row, long self) throws Exception {
        NativeByteBuffer data = buffer(row);
        try {
            TLRPC.Message message = TLRPC.Message.TLdeserialize(data, data.readInt32(true), true);
            if (message == null) throw new IllegalStateException("Missing Telegram message");
            message.readAttachPath(data, self);
            return message;
        } finally {
            data.reuse();
        }
    }

    private void collectProtected(Account account) throws Exception {
        SmartCacheSource.Visit<Blob> protect = row -> protectedMedia.message(readMessage(row, account.self), true);
        for (String table : new String[]{"messages_v2", "messages_topics", "scheduled_messages_v2"}) {
            account.messages.read("SELECT uid,mid,data FROM " + table + " WHERE uid=?",
                    new Object[]{account.self}, Blob::new, protect, check);
            account.messages.read("SELECT uid,mid,replydata FROM " + table + " WHERE uid=? AND replydata IS NOT NULL AND length(replydata)>0",
                    new Object[]{account.self}, Blob::new, protect, check);
        }
        // A pinned-message placeholder may not have been downloaded yet.
        account.messages.read("SELECT uid,mid,data FROM chat_pinned_v2 WHERE uid=? AND data IS NOT NULL AND length(data)>0",
                new Object[]{account.self}, Blob::new, protect, check);
        for (String table : new String[]{"media_v4", "media_topics"}) {
            account.messages.read("SELECT uid,mid,data FROM " + table + " WHERE uid=? OR type IN (?,?)",
                    new Object[]{account.self, MediaDataController.MEDIA_MUSIC, MediaDataController.MEDIA_AUDIO},
                    Blob::new, protect, check);
        }
        account.messages.read("SELECT uid,0,info FROM user_settings WHERE uid=? AND info IS NOT NULL",
                new Object[]{account.self}, Blob::new, row -> {
                    NativeByteBuffer data = buffer(row);
                    try {
                        TLRPC.UserFull user = TLRPC.UserFull.TLdeserialize(data, data.readInt32(true), true);
                        protectedMedia.document(user.saved_music);
                    } finally {
                        data.reuse();
                    }
                }, check);
        account.paths.read("SELECT path FROM paths_by_dialog_id WHERE dialog_id=? OR message_type IN (?,?)",
                new Object[]{account.self, MessageObject.TYPE_MUSIC, MessageObject.TYPE_VOICE},
                row -> row.stringValue(0), protectedMedia::path, check);
        account.paths.read("SELECT path FROM paths WHERE type=? OR flags!=0",
                new Object[]{FileLoader.MEDIA_DIR_AUDIO}, row -> row.stringValue(0), protectedMedia::path, check);
    }

    private void avatars(Account account) throws Exception {
        account.messages.read("SELECT uid,0,data FROM chats WHERE uid>0", NONE, Blob::new, row -> {
            NativeByteBuffer data = buffer(row);
            try {
                TLRPC.Chat chat = TLRPC.Chat.TLdeserialize(data, data.readInt32(true), true);
                if (chat == null || chat.id != row.uid) return;
                account.chatTypes.put(-row.uid, ChatObject.isChannel(chat) && !chat.megagroup
                        ? CacheByChatsController.KEEP_MEDIA_TYPE_CHANNEL : CacheByChatsController.KEEP_MEDIA_TYPE_GROUP);
                if (chat.photo == null) return;
                SmartCacheMedia photo = new SmartCacheMedia();
                photo.avatar(chat.photo);
                matchAvatar(account, -row.uid, photo);
            } finally {
                data.reuse();
            }
        }, check);
        account.messages.read("SELECT uid,0,data FROM dialog_photos WHERE uid<0 AND data IS NOT NULL", NONE, Blob::new, row -> {
            NativeByteBuffer data = buffer(row);
            try {
                int constructor = data.readInt32(true);
                if (constructor == TLRPC.TL_null.constructor) return;
                SmartCacheMedia photo = new SmartCacheMedia();
                photo.photo(TLRPC.Photo.TLdeserialize(data, constructor, true));
                matchAvatar(account, row.uid, photo);
            } finally {
                data.reuse();
            }
        }, check);
    }

    private void matchAvatar(Account account, long dialog, SmartCacheMedia photo) {
        for (String key : photo.keys) {
            List<Entry> matches = byKey.get(key);
            if (matches == null) continue;
            for (Entry file : matches) {
                if (photo.intersects(protectedMedia)) file.blocked = true;
                else if (file.path.endsWith(".jpg") || file.path.endsWith(".webp") || file.path.endsWith(".mp4")) {
                    file.verified = true;
                    account.respectRetention(file, dialog);
                }
            }
        }
    }

    private void inspectOwners(Account account, List<Entry> files) throws Exception {
        List<String> aliases = new ArrayList<>(files.size());
        for (Entry file : files) {
            aliases.add(file.path);
            if (!file.canonical.equals(file.path)) aliases.add(file.canonical);
        }
        String slots = String.join(",", Collections.nCopies(aliases.size(), "?"));
        Object[] paths = aliases.toArray();
        Map<String, Reference> owners = new HashMap<>();
        account.paths.read("SELECT path,dialog_id,message_id,message_type FROM paths_by_dialog_id WHERE path IN (" + slots + ")",
                paths, Owner::new, owner -> {
                    Entry file = byPath.get(owner.path);
                    if (owner.dialog == account.self || owner.message <= 0 || owner.type == MessageObject.TYPE_MUSIC
                            || owner.type == MessageObject.TYPE_VOICE || owner.type == MessageObject.TYPE_STORY
                            || owner.type == MessageObject.TYPE_STORY_MENTION || owner.dialog == 0
                            || DialogObject.isEncryptedDialog(owner.dialog) || DialogObject.isFolderDialogId(owner.dialog)) {
                        file.blocked = true;
                        return;
                    }
                    account.respectRetention(file, owner.dialog);
                    owners.computeIfAbsent(owner.dialog + ":" + owner.message, key -> new Reference(owner)).files.add(file);
                }, check);
        account.paths.read("SELECT path,document_id,type,flags FROM paths WHERE path IN (" + slots + ")",
                paths, Mapping::new, mapping -> {
                    Entry file = byPath.get(mapping.path);
                    if (!mapping.matches(file, protectedMedia)) file.blocked = true;
                }, check);

        // Require a live Telegram message with exactly this file identity. An extension,
        // attachPath or an old file-to-chat link alone is never enough.
        for (String table : MESSAGE_TABLES) {
            List<Object> args = new ArrayList<>();
            for (Reference ref : owners.values()) {
                if (ref.found) continue;
                args.add(ref.dialog);
                args.add(ref.mid);
            }
            if (args.isEmpty()) break;
            String pairs = String.join(",", Collections.nCopies(args.size() / 2, "(?,?)"));
            account.messages.read("WITH requested(uid,mid) AS (VALUES " + pairs +
                            ") SELECT m.uid,m.mid,m.data FROM requested r JOIN " + table + " m ON m.uid=r.uid AND m.mid=r.mid",
                    args.toArray(), Blob::new, row -> {
                        Reference ref = owners.get(row.uid + ":" + row.mid);
                        TLRPC.Message message = readMessage(row, account.self);
                        SmartCacheMedia media = new SmartCacheMedia();
                        media.message(message, false);
                        ref.found = true;
                        boolean unsafe = message.id != row.mid || media.audio || media.local || media.intersects(protectedMedia)
                                || message.peer_id == null || DialogObject.getPeerDialogId(message.peer_id) != row.uid;
                        for (Entry file : ref.files) {
                            if (unsafe || !media.keys.contains(file.key)) file.blocked = true;
                            else file.verified = true;
                        }
                    }, check);
        }
        for (Reference ref : owners.values()) {
            if (!ref.found) for (Entry file : ref.files) file.blocked = true;
        }
    }
}

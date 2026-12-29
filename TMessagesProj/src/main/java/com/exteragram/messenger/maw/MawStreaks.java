package com.exteragram.messenger.maw;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.LruCache;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import java.util.List;
import java.util.TimeZone;

/** Called from MessagesController's UI callbacks. No message text, message IDs or remote calls. */
public final class MawStreaks {
    private static final MawStreaks[] accounts = new MawStreaks[UserConfig.MAX_ACCOUNT_COUNT];
    private final LruCache<Long, MawStreakDays> cache = new LruCache<>(256);
    private final SharedPreferences prefs;
    private final long owner;
    private final int account;
    private boolean pending;

    private MawStreaks(int account, long owner) {
        this.account = account;
        this.owner = owner;
        prefs = preferences(account);
    }

    private static SharedPreferences preferences(int account) {
        return ApplicationLoader.applicationContext.getSharedPreferences("maw_dm_streaks_" + account, Context.MODE_PRIVATE);
    }

    public static void clear(int account) {
        accounts[account] = null;
        preferences(account).edit().clear().apply();
    }

    private static MawStreaks forUser(int account, long id) {
        if (!DialogObject.isUserDialog(id) || !MawConfig.boolValue("margy_streaks") || UserObject.isService(id)) return null;
        long owner = UserConfig.getInstance(account).getClientUserId();
        if (owner <= 0 || id == owner) return null;
        TLRPC.User user = MessagesController.getInstance(account).getUser(id);
        if (user == null || user.bot || user.deleted || user.self || user.support) return null;
        MawStreaks s = accounts[account];
        if (s == null || s.owner != owner) accounts[account] = s = new MawStreaks(account, owner);
        return s;
    }

    private String key(long id) { return owner + "_" + id; }

    private MawStreakDays get(long id) {
        MawStreakDays days = cache.get(id);
        if (days == null) {
            days = MawStreakDays.load(prefs.getString(key(id), null));
            cache.put(id, days);
        }
        return days;
    }

    public static String title(int account, long id, String name) {
        if (MawStreamer.active()) return name;
        MawStreaks s = forUser(account, id);
        if (s == null) return name;
        int n = s.get(id).count(MawStreakDays.day(System.currentTimeMillis(), TimeZone.getDefault()));
        return n == 0 ? name : name + "  🔥" + n;
    }

    private static boolean accept(MawStreakDays days, TLRPC.Message msg, int today, TimeZone zone) {
        if (!(msg instanceof TLRPC.TL_message) || msg.id <= 0 || msg.date <= 0 ||
                msg.send_state != MessageObject.MESSAGE_SEND_STATE_SENT || msg.action != null) return false;
        return days.add(today, MawStreakDays.day(msg.date * 1000L, zone), msg.out);
    }

    public static void received(int account, long id, List<MessageObject> batch, TLRPC.Message confirmed) {
        MawStreaks s = forUser(account, id);
        if (s == null) return;
        TimeZone zone = TimeZone.getDefault();
        int today = MawStreakDays.day(System.currentTimeMillis(), zone);
        MawStreakDays days = s.get(id);
        int before = days.count(today);
        boolean changed = accept(days, confirmed, today, zone);
        if (batch != null) {
            for (int i = 0; i < batch.size(); i++) {
                MessageObject item = batch.get(i);
                if (item != null && item.getDialogId() == id && !item.scheduled) {
                    changed |= accept(days, item.messageOwner, today, zone);
                }
            }
        }
        if (!changed) return;
        s.prefs.edit().putString(s.key(id), days.save()).apply();
        if (before != days.count(today) && !s.pending) {
            s.pending = true;
            AndroidUtilities.runOnUIThread(() -> {
                s.pending = false;
                if (accounts[s.account] == s) refresh(s.account);
            });
        }
    }

    public static void refresh(int account) {
        NotificationCenter.getInstance(account).postNotificationName(
            NotificationCenter.updateInterfaces, MessagesController.UPDATE_MASK_NAME);
    }
}

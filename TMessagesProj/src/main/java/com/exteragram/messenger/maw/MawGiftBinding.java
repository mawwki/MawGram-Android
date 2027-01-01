package com.exteragram.messenger.maw;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.UserConfig;

import java.util.ArrayList;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/** One visible name, including recycled cells. Only a drawn binding may start a public lookup. */
public final class MawGiftBinding implements View.OnAttachStateChangeListener, Runnable {
    private static final WeakHashMap<MawGiftBinding, Boolean> attached = new WeakHashMap<>();
    private static final ConcurrentHashMap<Key, Integer> wanted = new ConcurrentHashMap<>();
    private static final Rect visibleRect = new Rect(); // UI thread only.
    private final View host;
    private final Runnable changed;
    private Key key;
    private int size;
    private boolean requested, scheduled;
    private String tier;
    private Bitmap image;
    private Drawable badge, medal;
    private MawDeveloperBadges developer;
    private long peerId;


    public MawGiftBinding(View host, Runnable changed) {
        this.host = host;
        this.changed = changed;
        host.addOnAttachStateChangeListener(this);
    }

    private static final class Key {
        final int account;
        final long viewer, peer;

        Key(int account, long viewer, long peer) {
            this.account = account;
            this.viewer = viewer;
            this.peer = peer;
        }

        boolean matches(int slot, long owner, long userId) {
            return account == slot && viewer == owner && peer == userId;
        }

        @Override public int hashCode() {
            return (account * 31 + Long.hashCode(viewer)) * 31 + Long.hashCode(peer);
        }

        @Override public boolean equals(Object other) {
            return other instanceof Key k && matches(k.account, k.viewer, k.peer);
        }
    }

    public static boolean isRequested(int account, long viewer, long userId) {
        return !ApplicationLoader.mainInterfaceStopped && ApplicationLoader.isScreenOn &&
                wanted.containsKey(new Key(account, viewer, userId));
    }

    static void clearAccount(int account, long viewer) {
        for (MawGiftBinding target : new ArrayList<>(attached.keySet())) {
            if (target == null || target.key == null || target.key.account != account || target.key.viewer != viewer) continue;
            target.cancel();
            target.key = null;
            attached.remove(target);
            if (target.refresh()) target.changed.run();
        }
    }

    static void changed(int account, long viewer, long peer, String changedTier) {
        for (MawGiftBinding target : new ArrayList<>(attached.keySet())) {
            if (target == null || target.key == null) continue;
            if (target.key.matches(account, viewer, peer) || changedTier != null && changedTier.equals(target.tier)) {
                if (target.refresh()) target.changed.run();
            }
        }
    }

    /** Call during binding, before text measurement. Returns true if the reserved width or art changed. */
    public boolean bind(int account, long peer, int sizePx) {
        if (peer <= 0 || peer > 9_999_999_999_999L || sizePx <= 0) peer = 0;
        boolean rebind = peerId != peer || size != sizePx;
        if (rebind) {
            peerId = peer;
            size = sizePx;
            MawDevelopers.Member person = MawDevelopers.forUser(peer);
            int decoration = MawDevelopers.decorationForUser(peer);
            developer = person == null && decoration == 0 ? null : new MawDeveloperBadges(host, person, decoration, sizePx);
        }
        long viewer = account < 0 || account >= UserConfig.MAX_ACCOUNT_COUNT || peer == 0 ? 0
                : UserConfig.getInstance(account).getClientUserId();
        if (viewer == 0) {
            if (key != null) {
                cancel();
                key = null;
                attached.remove(this);
            }
        } else if (key == null || !key.matches(account, viewer, peer)) {
            cancel();
            key = new Key(account, viewer, peer);
            if (host.isAttachedToWindow()) attached.put(this, true);
            host.invalidate();
        }
        return refresh(rebind);
    }

    private boolean refresh() {
        return refresh(false);
    }

    private boolean refresh(boolean force) {
        MawSupporterGift gift = key == null ? null : MawGiftStore.INSTANCE.giftFor(key.peer, key.account);
        String value = gift == null ? null : gift.getTier();
        Bitmap bitmap = value == null ? null : MawGiftStore.artwork(value);
        if (!force && bitmap == image && (value == null ? tier == null : value.equals(tier))) return false;
        boolean hadIcon = badge != null;
        image = bitmap;
        tier = value;
        medal = bitmap == null ? null : new MawGiftBadgeDrawable(bitmap, size, value);
        badge = developer == null ? medal : developer.trailing(medal);
        return hadIcon || badge != null;
    }

    public Drawable drawable() { return badge; }
    public Drawable medal() { return medal; }
    public Drawable leading() { return developer == null ? null : developer.leading; }

    public int width() {
        return badge == null ? 0 : badge.getIntrinsicWidth() + AndroidUtilities.dp(3);
    }

    public int leadingWidth() {
        return leading() == null ? 0 : size + AndroidUtilities.dp(3);
    }

    public int totalWidth() { return width() + leadingWidth(); }

    public boolean hitsBadge(float x, float y) {
        return developer != null && developer.hit(x, y) != 0;
    }

    public boolean touch(android.view.MotionEvent event) {
        return developer != null && developer.touch(host, event);
    }

    public void origins(int leftX, int leftY, int rightX, int rightY) {
        if (developer != null) developer.origins(leftX, leftY, rightX, rightY);
    }

    public void describe(android.view.accessibility.AccessibilityNodeInfo info) {
        if (developer != null) developer.describe(info);
    }

    public boolean perform(int action) {
        return developer != null && developer.perform(host, action);
    }

    public void visible() {
        if (!scheduled && key != null && host.isAttachedToWindow() && host.hasWindowFocus()) {
            // Coalesce layout passes and skip rows which just flew through the viewport.
            scheduled = true;
            host.postDelayed(this, 110);
        }
    }

    @Override public void run() {
        scheduled = false;
        if (key == null || !host.isAttachedToWindow() || !host.hasWindowFocus() || !host.isShown() ||
                host.getWindowVisibility() != View.VISIBLE || host.getAlpha() <= 0 ||
                ApplicationLoader.mainInterfaceStopped || !ApplicationLoader.isScreenOn ||
                !host.getGlobalVisibleRect(visibleRect) ||
                UserConfig.getInstance(key.account).getClientUserId() != key.viewer) {
            cancel();
            return;
        }
        if (!requested) {
            wanted.merge(key, 1, Integer::sum);
            requested = true;
        }
        if (refresh()) changed.run();
        if (key == null) return;
        long delay = MawGiftStore.refreshVisible(key.account, key.peer);
        if (delay > 0) {
            scheduled = true;
            host.postDelayed(this, Math.max(delay, 500L));
        } else {
            cancel();
        }
    }

    private void cancel() {
        if (requested) {
            wanted.computeIfPresent(key, (k, count) -> count > 1 ? count - 1 : null);
            requested = false;
        }
        if (scheduled) host.removeCallbacks(this);
        scheduled = false;
    }

    @Override public void onViewAttachedToWindow(View view) {
        if (key == null) return;
        attached.put(this, true);
        if (refresh()) changed.run();
    }

    @Override public void onViewDetachedFromWindow(View view) {
        cancel();
        attached.remove(this);
    }
}

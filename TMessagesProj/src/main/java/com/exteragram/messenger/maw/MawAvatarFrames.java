package com.exteragram.messenger.maw;

import android.graphics.Rect;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.View;
import android.view.ViewParent;

import java.lang.ref.WeakReference;
import java.util.ArrayList;

/**
 * Shared, draw-driven clock for the avatar mask. Owners opt in again only when actually
 * drawn. A recycled row, an occluded tab or an empty list cannot keep a timer running.
 * All mutable state is confined to the main looper.
 */
public final class MawAvatarFrames implements Choreographer.FrameCallback {
    private static final MawAvatarFrames CLOCK = new MawAvatarFrames();
    private static final long MIN_INTERVAL_NS = 16_000_000L;
    private final ArrayList<View> pending = new ArrayList<>(24);
    private final ArrayList<WeakReference<View>> paused = new ArrayList<>();
    private final Rect visible = new Rect();
    private boolean posted;
    private boolean background;
    private long lastFrame;
    private volatile float angle;

    private MawAvatarFrames() {}

    public static float angle() {
        if (Looper.myLooper() == Looper.getMainLooper() && !CLOCK.background && !CLOCK.posted
                && (CLOCK.lastFrame == 0 || System.nanoTime() - CLOCK.lastFrame > 48_000_000L)) {
            CLOCK.sampleAngle(System.nanoTime());
        }
        return CLOCK.angle;
    }

    private void sampleAngle(long frameTimeNanos) {
        lastFrame = frameTimeNanos;
        angle = (SystemClock.uptimeMillis() % 12000L) / 12000f * 360f;
    }

    private boolean visible(View owner) {
        if (!owner.isAttachedToWindow() || owner.getWindowVisibility() != View.VISIBLE) return false;
        View view = owner;
        while (true) {
            if (view.getVisibility() != View.VISIBLE || view.getAlpha() <= 0f) return false;
            ViewParent parent = view.getParent();
            if (!(parent instanceof View)) break;
            view = (View) parent;
        }
        return owner.getGlobalVisibleRect(visible);
    }

    public static void request(View owner) {
        if (owner == null || Looper.myLooper() != Looper.getMainLooper() || CLOCK.background
                || !owner.isAttachedToWindow() || owner.getWindowVisibility() != View.VISIBLE) return;
        if (!CLOCK.pending.contains(owner)) CLOCK.pending.add(owner);
        if (!CLOCK.posted) {
            CLOCK.posted = true;
            Choreographer.getInstance().postFrameCallback(CLOCK);
        }
    }

    public static void forget(View owner) {
        if (owner == null || Looper.myLooper() != Looper.getMainLooper()) return;
        if (CLOCK.pending.remove(owner) && CLOCK.pending.isEmpty()) CLOCK.cancel();
    }

    public static void setBackground(boolean background) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            org.telegram.messenger.AndroidUtilities.runOnUIThread(() -> setBackground(background));
            return;
        }
        if (CLOCK.background == background) return;
        CLOCK.background = background;
        if (background) {
            for (int i = 0; i < CLOCK.pending.size(); i++) {
                CLOCK.paused.add(new WeakReference<>(CLOCK.pending.get(i)));
            }
            CLOCK.cancel();
        } else {
            // A retained display list may return to the foreground without another onDraw.
            for (int i = 0; i < CLOCK.paused.size(); i++) {
                View owner = CLOCK.paused.get(i).get();
                if (owner != null && owner.isAttachedToWindow()) owner.postInvalidateOnAnimation();
            }
            CLOCK.paused.clear();
        }
    }

    private void cancel() {
        if (posted) Choreographer.getInstance().removeFrameCallback(this);
        posted = false;
        pending.clear();
        lastFrame = 0;
    }

    @Override public void doFrame(long frameTimeNanos) {
        if (background || !MawGlass.avatarRotate() || MawGlass.avatarShape() == 0) {
            // Redraw once on disable so a retained display list does not freeze mid-turn.
            if (!background) {
                for (int i = 0; i < pending.size(); i++) pending.get(i).invalidate();
            }
            cancel();
            return;
        }
        if (frameTimeNanos - lastFrame < MIN_INTERVAL_NS) {
            Choreographer.getInstance().postFrameCallback(this);
            return;
        }
        sampleAngle(frameTimeNanos);
        posted = false;
        for (int i = pending.size() - 1; i >= 0; i--) {
            View owner = pending.remove(i);
            if (visible(owner)) owner.invalidate();
        }
    }
}

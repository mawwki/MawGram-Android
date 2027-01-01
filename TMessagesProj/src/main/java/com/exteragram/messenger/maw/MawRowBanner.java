package com.exteragram.messenger.maw;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

import org.telegram.messenger.DialogObject;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.SimpleTextView;
import org.telegram.ui.ActionBar.Theme;

/** Only an attached, visible user row requests a banner. Mask and text are local to this draw pass. */
public final class MawRowBanner implements View.OnAttachStateChangeListener, MawBannerStore.Target {
    private static final Rect visible = new Rect();

    public static void trimMemory(boolean severe) {
        MawBannerStore.trimMemory(severe);
    }

    private final View view;
    private final int account;
    private final Runnable start = this::request;
    private boolean scheduled, requested;
    private long owner, peer;
    private MawBannerStore.Key key;
    private Bitmap image;
    private BitmapShader shader;
    private final Matrix matrix = new Matrix();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final SimpleTextView name, status;
    private MawDialogSurface lastSurface;

    public MawRowBanner(View view, int account, SimpleTextView name, SimpleTextView status) {
        this.view = view;
        this.account = account;
        this.name = name;
        this.status = status;
        view.addOnAttachStateChangeListener(this);
    }

    public void member(Object user) {
        bind(user instanceof TLRPC.User && !((TLRPC.User) user).deleted ? ((TLRPC.User) user).id : 0);
    }

    public void bind(long id) {
        if (!DialogObject.isUserDialog(id) || UserObject.isService(id) || UserObject.isReplyUser(id)) id = 0;
        if (peer == id && (id == 0 || owner == UserConfig.getInstance(account).getClientUserId())) return;
        reset();
        peer = id;
        owner = id == 0 ? 0 : UserConfig.getInstance(account).getClientUserId();
        if (view.isAttachedToWindow()) attach();
    }

    @Override public boolean header() { return false; }

    @Override public boolean visible() {
        return view.isShown() && view.getWindowVisibility() == View.VISIBLE
                && view.getLocalVisibleRect(visible) && !MawStreamer.active();
    }

    private void reset() {
        view.removeCallbacks(start);
        scheduled = requested = false;
        MawBannerStore.detach(this);
        key = null;
        showBanner(null);
    }

    private void attach() {
        if (peer == 0 || owner <= 0) return;
        key = new MawBannerStore.Key(account, owner, peer);
        // The previous owner's pixels were cleared during bind. A warm hit can be
        // displayed before the first frame, even when a RecyclerView reattaches us.
        if (visible()) request();
        else scheduleIfNeeded();
    }

    private void scheduleIfNeeded() {
        if (!scheduled && !requested && key != null) scheduled = view.post(start);
    }

    @Override public void recheck(long delay) {
        view.removeCallbacks(start);
        scheduled = requested = false;
        if (delay > 0 && key != null && view.isAttachedToWindow()) {
            scheduled = view.postDelayed(start, delay);
        }
    }

    private void request() {
        scheduled = requested = false;
        if (key == null || !visible() || !key.active()) return;
        requested = true;
        MawBannerStore.bind(this, key);
    }

    @Override public void onViewAttachedToWindow(View view) { attach(); }
    @Override public void onViewDetachedFromWindow(View view) { reset(); }

    @Override public void showBanner(Bitmap next) {
        if (image == next) return;
        image = next;
        shader = next == null ? null : new BitmapShader(next, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        paint.setShader(shader);
        view.invalidate();
    }

    private boolean prepare(float left, float top, float width, float height, float alpha) {
        // RecyclerView can attach a prefetched row long before it first becomes visible.
        if (alpha > 0 && !requested) scheduleIfNeeded();
        if (image == null || width <= 0 || height <= 0 || alpha <= 0 || key == null || !key.active() || MawStreamer.active()) return false;
        float scale = Math.max(width / image.getWidth(), height / image.getHeight());
        matrix.setScale(scale, scale);
        matrix.postTranslate(left + (width - image.getWidth() * scale) * .5f, top + (height - image.getHeight() * scale) * .5f);
        shader.setLocalMatrix(matrix);
        paint.setAlpha(Math.round(255 * alpha));
        return true;
    }

    public MawDialogSurface drawCard(Canvas canvas, Theme.ResourcesProvider provider, boolean selected,
                                     RectF cardRect, float alpha) {
        if (!prepare(cardRect.left, cardRect.top, cardRect.width(), cardRect.height(), alpha)) return null;
        MawDialogSurface surface = MawDialogSurface.banner(provider, selected);
        surface.drawCard(canvas, cardRect, paint, alpha);
        return surface;
    }

    public MawDialogSurface draw(Canvas canvas, Theme.ResourcesProvider provider, boolean selected,
                                 float top, float height, float alpha) {
        int width = view.getWidth();
        if (!prepare(0, top, width, height, alpha)) return null;
        MawDialogSurface surface = MawDialogSurface.banner(provider, selected);
        surface.drawBanner(canvas, paint, width, top, height, alpha);
        return surface;
    }

    // The member labels keep their original theme colours outside this draw pass.
    private int originalName, originalStatus;
    public void beforeChildren(Canvas canvas, Theme.ResourcesProvider provider) {
        MawDialogSurface surface = draw(canvas, provider, view.isPressed() || view.isSelected(), 0, view.getHeight(), 1);
        if (surface != lastSurface) {
            name.invalidate();
            status.invalidate();
            lastSurface = surface;
        }
        if (surface != null) {
            originalName = name.getPaint().getColor();
            originalStatus = status.getPaint().getColor();
            name.getPaint().setColor(surface.ink(originalName));
            status.getPaint().setColor(surface.ink(originalStatus));
        }
    }

    public void afterChildren() {
        if (lastSurface == null) return;
        name.getPaint().setColor(originalName);
        status.getPaint().setColor(originalStatus);
    }
}

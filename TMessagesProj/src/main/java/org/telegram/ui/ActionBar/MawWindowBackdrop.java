package org.telegram.ui.ActionBar;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.os.Build;
import android.view.PixelCopy;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;

import com.exteragram.messenger.maw.AsyncRenderEngine;
import com.exteragram.messenger.maw.MawBackdropAnchor;
import com.exteragram.messenger.maw.MawGlass;
import com.exteragram.messenger.maw.MawFrameClock;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.Utilities;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.WeakHashMap;

/** A popup has a different window origin from the activity whose pixels it covers. */
final class MawWindowBackdrop implements ViewTreeObserver.OnDrawListener {
    private static final WeakHashMap<Window, WeakReference<MawWindowBackdrop>> active = new WeakHashMap<>();

    static MawWindowBackdrop attach(View owner) {
        Activity activity = AndroidUtilities.findActivity(owner.getContext());
        if (activity == null || activity.isDestroyed()) return null;
        Window window = activity.getWindow();
        View decor = window.peekDecorView();
        if (decor == null || !decor.isAttachedToWindow() || owner.getRootView() == decor) return null;
        WeakReference<MawWindowBackdrop> entry = active.get(window);
        MawWindowBackdrop backdrop = entry == null ? null : entry.get();
        if (backdrop == null) {
            backdrop = new MawWindowBackdrop(window, decor);
            active.put(window, new WeakReference<>(backdrop));
        }
        if (!backdrop.owners.contains(owner)) {
            backdrop.owners.add(owner);
            MawFrameClock.attachWindowBackdrop(decor, owner);
        }
        return backdrop;
    }

    private final Window window;
    private final View decor;
    private final ArrayList<View> owners = new ArrayList<>();
    private final AsyncRenderEngine.Frames<Bitmap> frames = new AsyncRenderEngine.Frames<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final int[] origin = new int[2];
    private final int[] location = new int[2];
    private final Matrix fromActivity = new Matrix();
    private final Matrix matrix = new Matrix();
    private final RectF sourceRect = new RectF();
    private final Runnable capture = this::capture;
    private Bitmap reading;
    private int width, height, strength;
    private long revision;
    private LiveSource live;

    private MawWindowBackdrop(Window window, View decor) {
        this.window = window;
        this.decor = decor;
        decor.getViewTreeObserver().addOnDrawListener(this);
        decor.post(capture);
    }

    void detach(View owner) {
        owners.remove(owner);
        MawFrameClock.detachWindowBackdrop(decor, owner);
        if (!owners.isEmpty()) return;
        WeakReference<MawWindowBackdrop> entry = active.get(window);
        if (entry != null && entry.get() == this) active.remove(window);
        if (decor.getViewTreeObserver().isAlive()) decor.getViewTreeObserver().removeOnDrawListener(this);
        decor.removeCallbacks(capture);
        clear();
        if (live != null) live.clear();
    }

    private void clear() {
        reading = null;
        frames.clear();
        // Recorded display lists may still sample these pixels during the exit animation.
        paint.setShader(null);
    }

    private boolean canCapture() {
        return !owners.isEmpty() && decor.isAttachedToWindow() && MawGlass.enabled() && MawGlass.blurStrength() > 0
                && (window.getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) == 0;
    }

    private boolean currentSize() {
        return width == decor.getWidth() && height == decor.getHeight() && strength == MawGlass.blurStrength();
    }

    private void invalidateOwners() {
        for (int i = 0; i < owners.size(); ++i) owners.get(i).invalidate();
    }

    @Override public void onDraw() {
        // The source is a different window. Invalidating a popup cannot schedule a capture loop.
        revision++;
        if (Build.VERSION.SDK_INT >= 31 && decor.isHardwareAccelerated()) {
            invalidateOwners();
            return;
        }
        decor.removeCallbacks(capture);
        decor.post(capture);
    }

    private void capture() {
        if (Build.VERSION.SDK_INT >= 31 && decor.isHardwareAccelerated()) return;
        if (!canCapture() || !currentSize()) {
            boolean hadImage = frames.getFront() != null;
            clear();
            if (hadImage) invalidateOwners();
            if (!canCapture()) return;
            width = decor.getWidth();
            height = decor.getHeight();
            strength = MawGlass.blurStrength();
        }
        if (reading != null || frames.getPending() || width <= 0 || height <= 0) return;
        long requested = revision;
        // One bounded source per activity, including menus split into several panels.
        float scale = Math.min(.25f, 256f / Math.max(width, height));
        int w = Math.max(1, Math.round(width * scale)), h = Math.max(1, Math.round(height * scale));
        int radius = Math.max(1, Math.round(strength * scale));
        Bitmap bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        if (Build.VERSION.SDK_INT >= 26) {
            reading = bitmap;
            try {
                PixelCopy.request(window, bitmap, result -> {
                    if (reading != bitmap) return;
                    reading = null;
                    if (result == PixelCopy.SUCCESS && canCapture() && currentSize()) {
                        blur(bitmap, radius, requested);
                    } else if (revision != requested) {
                        capture();
                    }
                }, decor.getHandler());
            } catch (IllegalArgumentException unavailable) {
                // The decor can outlive its Surface during a configuration change.
                reading = null;
            }
        } else {
            Canvas canvas = new Canvas(bitmap);
            canvas.scale(w / (float) width, h / (float) height);
            try {
                decor.draw(canvas);
                blur(bitmap, radius, requested);
            } catch (RuntimeException unsupported) {
                // A hardware-only child cannot draw into the software capture on API 24/25.
                clear();
            }
        }
    }

    private void blur(Bitmap bitmap, int radius, long requested) {
        frames.submitJava(() -> {
            Utilities.stackBlurBitmap(bitmap, radius);
            return bitmap;
        }, result -> {
            if (!canCapture() || !currentSize()) {
                clear();
            } else if (result != null) {
                paint.setShader(new BitmapShader(result, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
            }
            invalidateOwners();
            // Coalesce source draws during readback, keeping the last frame even if motion stops.
            if (requested != revision) capture();
        });
    }

    void draw(Canvas canvas, View owner, RectF rect, float radius, float alpha, boolean dark) {
        decor.getLocationOnScreen(origin);
        owner.getRootView().getLocationOnScreen(location);
        fromActivity.setTranslate(origin[0] - location[0], origin[1] - location[1]);
        fromActivity.postConcat(MawBackdropAnchor.INSTANCE.of(owner).getFromWindow());
        if (Build.VERSION.SDK_INT >= 31 && canvas.isHardwareAccelerated() && canCapture()) {
            if (live == null) live = new LiveSource();
            live.draw(canvas, rect, radius, alpha);
            return;
        }
        Bitmap image = canCapture() && currentSize() ? frames.getFront() : null;
        // SurfaceView punches a hole in a window capture. Supply the same wallpaper under that
        // hole and while the first copy is pending. Never size the wallpaper cache to a popup.
        if (image == null || MawGlass.studioBackground()) {
            if (fromActivity.invert(matrix)) {
                matrix.mapRect(sourceRect, rect);
                int save = canvas.save();
                canvas.concat(fromActivity);
                MawGlass.paintGlassBackdrop(canvas, decor, sourceRect, matrix.mapRadius(radius), alpha, dark);
                canvas.restoreToCount(save);
            }
        }
        if (image == null) return;
        matrix.setScale((float) decor.getWidth() / image.getWidth(), (float) decor.getHeight() / image.getHeight());
        matrix.postConcat(fromActivity);
        paint.getShader().setLocalMatrix(matrix);
        paint.setColorFilter(MawGlass.glassBackdropFilter(dark));
        paint.setAlpha(Math.round(255 * alpha));
        canvas.drawRoundRect(rect, radius, radius, paint);
    }

    /** The popup samples retained activity nodes from its very first draw. No
     * PixelCopy/CPU-blur handoff, and no bitmap representing an older Studio phase. */
    @androidx.annotation.RequiresApi(31)
    private final class LiveSource {
        final RenderNode node = new RenderNode("MawPopupWindowSource");
        final android.graphics.Path clip = new android.graphics.Path();
        final android.util.SparseArray<RenderNode> fades = new android.util.SparseArray<>();
        long recorded = -1;
        int sourceWidth, sourceHeight, blur;

        void clear() {
            node.discardDisplayList();
            for (int i = 0; i < fades.size(); i++) fades.valueAt(i).discardDisplayList();
        }

        RenderNode sample(float alpha) {
            int opacity = Math.max(0, Math.min(255, Math.round(alpha * 255)));
            if (opacity == 255) return node;
            RenderNode fade = fades.get(opacity);
            if (fade == null) {
                fade = new RenderNode("MawPopupFade");
                fade.setAlpha(opacity / 255f);
                fades.put(opacity, fade);
            }
            if (!fade.hasDisplayList() || fade.getWidth() != node.getWidth() || fade.getHeight() != node.getHeight()) {
                fade.setPosition(0, 0, node.getWidth(), node.getHeight());
                Canvas recording = fade.beginRecording();
                try { recording.drawRenderNode(node); } finally { fade.endRecording(); }
            }
            return fade;
        }

        void draw(Canvas canvas, RectF rect, float radius, float alpha) {
            int dw = decor.getWidth(), dh = decor.getHeight(), strength = MawGlass.blurStrength();
            if (dw <= 0 || dh <= 0) return;
            if (!node.hasDisplayList() || recorded != revision || sourceWidth != dw || sourceHeight != dh || blur != strength) {
                float scale = Math.min(.25f, 256f / Math.max(dw, dh));
                int w = Math.max(1, Math.round(dw * scale)), h = Math.max(1, Math.round(dh * scale));
                if (node.getWidth() != w || node.getHeight() != h || blur != strength || sourceWidth != dw || sourceHeight != dh) {
                    node.setPosition(0, 0, w, h);
                    float r = Math.max(.5f, strength * scale);
                    node.setRenderEffect(RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP));
                }
                Canvas recording = node.beginRecording();
                try {
                    recording.scale(w / (float) dw, h / (float) dh);
                    decor.draw(recording);
                } finally { node.endRecording(); }
                sourceWidth = dw; sourceHeight = dh; blur = strength; recorded = revision;
            }
            int save = canvas.save();
            clip.rewind(); clip.addRoundRect(rect, radius, radius, android.graphics.Path.Direction.CW);
            canvas.clipPath(clip);
            canvas.concat(fromActivity);
            canvas.scale(dw / (float) node.getWidth(), dh / (float) node.getHeight());
            canvas.drawRenderNode(sample(alpha));
            canvas.restoreToCount(save);
        }
    }
}

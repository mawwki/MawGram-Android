package com.exteragram.messenger.maw;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.Utilities;
import org.telegram.ui.Components.blur3.utils.BitmapChangeTracker;

import java.lang.ref.WeakReference;

/**
 * One UI-owned slot per consumer. Source identity, pixel generation and palette are
 * sampled before dispatch. Only the completed private copy may become a shader.
 */
public final class OffscreenBlurWorker {
    private final AsyncRenderEngine.Frames<Bitmap> frames = new AsyncRenderEngine.Frames<>();
    private final BitmapChangeTracker pixels = new BitmapChangeTracker();
    private WeakReference<Drawable> source;
    private int accent;
    private boolean dark;
    private boolean tint;
    private boolean service;
    private Runnable onReady;

    public void clear() {
        if (source == null) return;
        source = null;
        onReady = null;
        pixels.invalidate();
        frames.clear();
    }

    public Bitmap glass(Drawable drawable, boolean tint, int accent, boolean dark, Runnable ready) {
        return request(drawable, false, tint, accent, dark, ready);
    }

    public Bitmap service(BitmapDrawable drawable, Runnable ready) {
        return request(drawable, true, false, 0, false, ready);
    }

    private Bitmap request(Drawable drawable, boolean service, boolean tint, int accent, boolean dark, Runnable ready) {
        Bitmap bitmap = drawable instanceof BitmapDrawable ? ((BitmapDrawable) drawable).getBitmap() : null;
        if (drawable == null || drawable instanceof BitmapDrawable && (bitmap == null || bitmap.isRecycled())) {
            clear();
            return null;
        }
        if (source != null && source.get() == drawable && !pixels.isInvalidated(bitmap)
                && this.service == service && this.tint == tint && this.accent == accent && this.dark == dark) {
            // An owner may change before an identical request finishes.
            if (frames.getPending()) onReady = ready;
            return frames.getFront();
        }
        clear();
        source = new WeakReference<>(drawable);
        pixels.set(bitmap);
        this.service = service;
        this.tint = tint;
        this.accent = accent;
        this.dark = dark;
        onReady = ready;

        // Mutable UI drawables cannot cross threads. Take a bounded snapshot only on a cache miss.
        final Bitmap input;
        if (bitmap == null) {
            input = Bitmap.createBitmap(120, 160, Bitmap.Config.ARGB_8888);
            final Rect bounds = new Rect(drawable.getBounds());
            try {
                drawable.setBounds(0, 0, 120, 160);
                drawable.draw(new Canvas(input));
            } finally {
                drawable.setBounds(bounds);
            }
        } else {
            input = snapshot(bitmap, service ? 96 : 180, service ? 48 : 240);
        }
        frames.submitJava(() -> {
            final Bitmap software = softwareInput(input);
            if (software == null) return null;
            if (service) return serviceTexture(software);
            final float scale = Math.max(software.getWidth() / 90f, software.getHeight() / 120f);
            final Bitmap result = Utilities.stackBlurBitmapWithScaleFactor(software, scale);
            // Keep premultiplied RGBA semantics. Marking these pixels opaque
            // makes transparent wallpaper samples acquire a dark backing.
            result.setHasAlpha(software.hasAlpha());
            if (tint) MawGlass.tintBitmapInPlace(result, accent, dark);
            return result;
        }, result -> {
            final Runnable callback = onReady;
            onReady = null;
            if (result == null || bitmap != null && bitmap.isRecycled()) {
                clear();
                return;
            }
            // The owner requests its current source again on UI, rechecking the generation and palette.
            callback.run();
        });
        return null;
    }

    /** Immutable photos are borrowed read-only. Never hand a mutable drawable's pixels to a worker. */
    static Bitmap snapshot(Bitmap src, int maxWidth, int maxHeight) {
        if (!src.isMutable()) return src;
        final float scale = Math.min(1f, Math.min((float) maxWidth / src.getWidth(), (float) maxHeight / src.getHeight()));
        int w = Math.max(1, Math.round(src.getWidth() * scale));
        int h = Math.max(1, Math.round(src.getHeight() * scale));
        Bitmap copy = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        new Canvas(copy).drawBitmap(src, null, new Rect(0, 0, w, h), new Paint(Paint.FILTER_BITMAP_FLAG));
        return copy;
    }

    /** Read back hardware pixels only on the worker. A software Canvas cannot sample them. */
    static Bitmap softwareInput(Bitmap input) {
        if (input == null || input.isRecycled()) return null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && input.getConfig() == Bitmap.Config.HARDWARE) {
            return input.copy(Bitmap.Config.ARGB_8888, false);
        }
        return input;
    }

    private static Bitmap serviceTexture(Bitmap src) {
        int h = 24;
        int w = Math.max(1, (int) ((float) src.getWidth() / src.getHeight() * h));
        Bitmap result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        ColorMatrix matrix = new ColorMatrix();
        matrix.setSaturation(1.3f);
        AndroidUtilities.multiplyBrightnessColorMatrix(matrix, .94f);
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        paint.setColorFilter(new ColorMatrixColorFilter(matrix));
        new Canvas(result).drawBitmap(src, null, new Rect(0, 0, w, h), paint);
        Utilities.blurBitmap(result, 3);
        return result;
    }

    /** Radius is already in source pixels. Never mutate the sharp half of the texture pair. */
    static Bitmap blurBackdrop(Bitmap base, int radius) {
        if (radius <= 0) return base;
        // Downsample both axes equally. Independent minimum edges distort the
        // image on narrow windows. Keep at least two samples across the kernel.
        float scale = Math.max(.25f, Math.min(1f, 2f / radius));
        int w = Math.max(1, Math.round(base.getWidth() * scale));
        int h = Math.max(1, Math.round(base.getHeight() * scale));
        Bitmap sample = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        new Canvas(sample).drawBitmap(base, null, new Rect(0, 0, w, h), new Paint(Paint.FILTER_BITMAP_FLAG));
        // A triangular stack kernel has sigma ~= radius / sqrt(6), while
        // RenderEffect uses radius / sqrt(3). A single pass suffices.
        Utilities.stackBlurBitmap(sample, Math.max(1, Math.round(1.414214f * radius * scale)));
        return sample;
    }
}

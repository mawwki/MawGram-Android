package org.telegram.ui.Components.chat;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;

import com.exteragram.messenger.maw.MawGlass;
import com.exteragram.messenger.maw.OffscreenBlurWorker;

import org.telegram.messenger.Utilities;
import org.telegram.ui.ChatBackgroundDrawable;
import org.telegram.ui.Components.MotionBackgroundDrawable;
import org.telegram.ui.Components.SizeNotifierFrameLayout;
import org.telegram.ui.Components.blur3.utils.BitmapMemoizedMetadata;
import org.telegram.utils.glass.source.GlassSource;
import org.telegram.utils.glass.source.GlassSourceBitmap;
import org.telegram.utils.glass.source.GlassSourceColor;
import org.telegram.utils.glass.source.GlassSourceWrapped;

import java.lang.ref.WeakReference;

public class WallpaperBitmapProvider {

    private final GlassSourceColor sourceColor = new GlassSourceColor();
    private final GlassSourceBitmap sourceBitmap = new GlassSourceBitmap();
    private final LiveWallpaperSource liveWallpaper = new LiveWallpaperSource();

    private final OffscreenBlurWorker blur = new OffscreenBlurWorker();

    public GlassSource updateChatSource(Drawable drawable, SizeNotifierFrameLayout view) {
        if (!MawGlass.studioBackground()) return updateSourceFromBackgroundViewDrawable(drawable, view);
        blur.clear();
        Bitmap bitmap = MawGlass.studioGlass(view);
        GlassSource fallback;
        if (bitmap == null) {
            sourceColor.setColor(MawGlass.accentColor());
            fallback = sourceColor;
        } else {
            sourceBitmap.setBitmap(bitmap);
            fallback = sourceBitmap;
        }
        if (Build.VERSION.SDK_INT >= 31 && MawGlass.enabled() && MawGlass.unifiedBackground() && MawGlass.blurStrength() > 0) {
            liveWallpaper.bind(view, fallback);
            return liveWallpaper;
        }
        return fallback;
    }

    /** Native Telegram glass must retain the same live window node as Maw glass.
     * The bitmap is only a software/metadata fallback, never the animated input. */
    private static final class LiveWallpaperSource implements GlassSource {
        private WeakReference<SizeNotifierFrameLayout> owner = new WeakReference<>(null);
        private final RectF bounds = new RectF();
        private GlassSource fallback;

        void bind(SizeNotifierFrameLayout view, GlassSource source) {
            if (owner.get() != view) owner = new WeakReference<>(view);
            fallback = source;
        }

        @Override public void draw(Canvas canvas, float left, float top, float right, float bottom) {
            SizeNotifierFrameLayout view = owner.get();
            bounds.set(left, top, right, bottom);
            if (view != null && canvas.isHardwareAccelerated() &&
                    MawGlass.paintGlassBackdrop(canvas, view, bounds, 0, 1, MawGlass.isDarkTheme())) return;
            if (fallback != null) fallback.draw(canvas, left, top, right, bottom);
        }
    }

    public GlassSource updateSourceFromBackgroundViewDrawable(
        Drawable drawable, SizeNotifierFrameLayout owner
    ) {
        if (drawable instanceof ChatBackgroundDrawable) {
            drawable = ((ChatBackgroundDrawable) drawable).getDrawable(false);
        }
        if (drawable instanceof ColorDrawable) {
            blur.clear();
            final int color = ((ColorDrawable) drawable).getColor();
            sourceColor.setColor(color);
            return sourceColor;
        }

        if (drawable instanceof MotionBackgroundDrawable) {
            blur.clear();
            final MotionBackgroundDrawable motionDrawable = (MotionBackgroundDrawable) drawable;
            if (motionDrawable.getIntensity() < 0) {
                sourceColor.setColor(Color.BLACK);
                return sourceColor;
            }
            sourceBitmap.setBitmap(motionDrawable.getBitmap());
            return sourceBitmap;
        }

        boolean tint = MawGlass.enabled() && MawGlass.bgAccentTint();
        final WeakReference<SizeNotifierFrameLayout> ref = new WeakReference<>(owner);
        Bitmap bitmap = blur.glass(drawable, tint, tint ? MawGlass.accentColor() : 0, tint && MawGlass.isDarkTheme(), () -> {
            SizeNotifierFrameLayout view = ref.get();
            if (view != null) {
                // Re-evaluate the current drawable, bar brightness and glass shader together.
                view.onUpdateBackgroundDrawable(view.getBackgroundImage());
                view.invalidate();
            }
        });
        if (bitmap == null) {
            sourceColor.setColor(MawGlass.accentColor());
            return sourceColor;
        }
        sourceBitmap.setBitmap(bitmap);
        return sourceBitmap;
    }

    public int getNavigationBarColor(GlassSource source) {
        if (source instanceof LiveWallpaperSource) return getNavigationBarColor(((LiveWallpaperSource) source).fallback);
        if (source instanceof GlassSourceColor) {
            return ((GlassSourceColor) source).getColor();
        }

        if (source instanceof GlassSourceBitmap) {
            final Bitmap bitmap = ((GlassSourceBitmap) source).getBitmap();
            return navbarColorFromBitmap.get(bitmap);
        }

        if (source instanceof GlassSourceWrapped) {
            return getNavigationBarColor(((GlassSourceWrapped) source).getSource());
        }

        return 0;
    }

    public int getStatusBarColor(GlassSource source) {
        if (source instanceof LiveWallpaperSource) return getStatusBarColor(((LiveWallpaperSource) source).fallback);
        if (source instanceof GlassSourceColor) {
            return ((GlassSourceColor) source).getColor();
        }

        if (source instanceof GlassSourceBitmap) {
            final Bitmap bitmap = ((GlassSourceBitmap) source).getBitmap();
            return statusBarColorFromBitmap.get(bitmap);
        }

        if (source instanceof GlassSourceWrapped) {
            return getStatusBarColor(((GlassSourceWrapped) source).getSource());
        }

        return 0;
    }

    private final BitmapMemoizedMetadata<Integer> navbarColorFromBitmap = new BitmapMemoizedMetadata<>(WallpaperBitmapProvider::averageBottomColor);
    private final BitmapMemoizedMetadata<Integer> statusBarColorFromBitmap = new BitmapMemoizedMetadata<>(WallpaperBitmapProvider::averageTopColor);

    private static int averageTopColor(Bitmap bitmap) {
        if (bitmap == null || bitmap.isRecycled()) {
            return 0;
        }

        final int height = bitmap.getHeight();
        final int width = bitmap.getWidth();
        final int bottom = height / 10;
        return Utilities.averageBitmapColor(bitmap, 0, 0, width, bottom);
    }

    private static int averageBottomColor(Bitmap bitmap) {
        if (bitmap == null || bitmap.isRecycled()) {
            return 0;
        }

        final int height = bitmap.getHeight();
        final int width = bitmap.getWidth();
        final int top = height * 9 / 10;
        return Utilities.averageBitmapColor(bitmap, 0, top, width, height);
    }

}

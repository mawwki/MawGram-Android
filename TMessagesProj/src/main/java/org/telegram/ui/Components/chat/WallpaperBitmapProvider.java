package org.telegram.ui.Components.chat;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;

import com.exteragram.messenger.maw.MawGlass;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ChatBackgroundDrawable;
import org.telegram.ui.Components.MotionBackgroundDrawable;
import org.telegram.utils.glass.source.GlassSource;
import org.telegram.utils.glass.source.GlassSourceBitmap;
import org.telegram.utils.glass.source.GlassSourceColor;
import org.telegram.utils.glass.source.GlassSourceWrapped;
import org.telegram.ui.Components.blur3.utils.BitmapMemoizedMetadata;

public class WallpaperBitmapProvider {

    private final GlassSourceColor sourceColor = new GlassSourceColor();
    private final GlassSourceBitmap sourceBitmap = new GlassSourceBitmap();

    private static final Rect tmpRect = new Rect();

    public GlassSource updateChatSource(Drawable drawable, android.view.View view) {
        if (!MawGlass.studioBackground()) return updateSourceFromBackgroundViewDrawable(drawable);
        Bitmap bitmap = MawGlass.studioGlass(view);
        if (bitmap == null) {
            sourceColor.setColor(MawGlass.accentColor());
            return sourceColor;
        }
        sourceBitmap.setBitmap(bitmap);
        return sourceBitmap;
    }

    public GlassSource updateSourceFromBackgroundViewDrawable(
        Drawable drawable
    ) {
        if (drawable instanceof ColorDrawable) {
            final int color = ((ColorDrawable) drawable).getColor();
            sourceColor.setColor(color);
            return sourceColor;
        }

        if (drawable instanceof MotionBackgroundDrawable) {
            final MotionBackgroundDrawable motionDrawable = (MotionBackgroundDrawable) drawable;
            if (motionDrawable.getIntensity() < 0) {
                sourceColor.setColor(Color.BLACK);
                return sourceColor;
            }
            sourceBitmap.setBitmap(motionDrawable.getBitmap());
            return sourceBitmap;
        }

        if (drawable instanceof BitmapDrawable) {
            final Bitmap bitmap = blurredForGlass(((BitmapDrawable) drawable).getBitmap());
            sourceBitmap.setBitmap(bitmap);
            return sourceBitmap;
        }

        if (drawable instanceof ChatBackgroundDrawable) {
            ChatBackgroundDrawable chatDrawable = (ChatBackgroundDrawable) drawable;
            return updateSourceFromBackgroundViewDrawable(chatDrawable.getDrawable(false));
        }

        if (drawable != null) {
            Canvas canvas = sourceBitmap.beginRecording(120, 160);
            tmpRect.set(drawable.getBounds());
            drawable.setBounds(0, 0, 120, 160);
            drawable.draw(canvas);
            drawable.setBounds(tmpRect);
            sourceBitmap.endRecording();
            sourceBitmap.setBitmap(blurredForGlass(sourceBitmap.getBitmap()));
        }

        return sourceBitmap;
    }

    public int getNavigationBarColor(GlassSource source) {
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

    private BitmapMemoizedMetadata<Bitmap> blurredFromBitmap = new BitmapMemoizedMetadata<>(WallpaperBitmapProvider::blurBitmap);
    private int blurTintAccent = 0;
    private boolean blurTintDark = false;
    private final BitmapMemoizedMetadata<Integer> navbarColorFromBitmap = new BitmapMemoizedMetadata<>(WallpaperBitmapProvider::averageBottomColor);
    private final BitmapMemoizedMetadata<Integer> statusBarColorFromBitmap = new BitmapMemoizedMetadata<>(WallpaperBitmapProvider::averageTopColor);

    /**
     * Blurred wallpaper for the chat header / status bar glass. When the MawGram glass style recolours the
     * wallpaper to the accent (MawGlass.bgAccentTint), the small blurred copy is tinted the same way, so the header
     * and the system bar show the accent-tinted wallpaper instead of the stock one behind the tinted backdrop.
     */
    private Bitmap blurredForGlass(Bitmap src) {
        final boolean tint = MawGlass.enabled() && MawGlass.bgAccentTint();
        final int accent = tint ? MawGlass.accentColor() : 0;
        final boolean dark = tint && MawGlass.isDarkTheme();
        if (accent != blurTintAccent || dark != blurTintDark) {
            blurTintAccent = accent;
            blurTintDark = dark;
            blurredFromBitmap = new BitmapMemoizedMetadata<>(tint ? WallpaperBitmapProvider::blurAndTintBitmap : WallpaperBitmapProvider::blurBitmap);
        }
        return blurredFromBitmap.get(src);
    }

    private static Bitmap blurBitmap(Bitmap bitmap) {
        if (bitmap == null || bitmap.isRecycled()) {
            return null;
        }

        final float scale = Math.max(bitmap.getWidth() / 90f, bitmap.getHeight() / 120f);
        final Bitmap result = Utilities.stackBlurBitmapWithScaleFactor(bitmap, scale);
        result.setHasAlpha(false);
        return result;
    }

    private static Bitmap blurAndTintBitmap(Bitmap bitmap) {
        final Bitmap result = blurBitmap(bitmap);
        if (result != null) {
            MawGlass.tintBitmapInPlace(result, MawGlass.accentColor(), MawGlass.isDarkTheme());
        }
        return result;
    }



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

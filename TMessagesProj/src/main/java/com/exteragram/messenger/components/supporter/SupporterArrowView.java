/*

 This is the source code of exteraGram for Android.

 We do not and cannot prevent the use of our code,
 but be respectful and credit the original author.

 Copyright @exteraGram, 2022-2026

 Licensed under the GNU GPL v. 3 or later, with the additional terms
 in ADDITIONAL_TERMS.md at the root of the repository.

*/

package com.exteragram.messenger.components.supporter;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AnimatedEmojiDrawable;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.Premium.StarParticlesView;

public class SupporterArrowView extends FrameLayout {

    public final MawLogoView iconView;
    private final Theme.ResourcesProvider resourcesProvider;
    private BadgeIconView badgeView;
    private boolean iconHidden;
    public final int color1, color2;

    public SupporterArrowView(Context context, Theme.ResourcesProvider resourcesProvider) {
        super(context);
        this.resourcesProvider = resourcesProvider;
        setClipChildren(false);

        final int particlesCount = switch (SharedConfig.getDevicePerformanceClass()) {
            case SharedConfig.PERFORMANCE_CLASS_HIGH -> 90;
            case SharedConfig.PERFORMANCE_CLASS_AVERAGE -> 50;
            default -> 25;
        };
        StarParticlesView particlesView = new StarParticlesView(context, particlesCount) {
            @Override
            protected void configure() {
                super.configure();
                drawable.useGradient = false;
                drawable.useBlur = false;
                drawable.forceMaxAlpha = true;
                drawable.checkBounds = true;
                drawable.colorKey = Theme.key_featuredStickers_addButton;
                drawable.resourcesProvider = resourcesProvider;
                drawable.init();
            }
        };
        addView(particlesView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 190, Gravity.CENTER));

        final int accentColor = Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider);
        color1 = shiftColor(accentColor, -10f, .75f, 1.15f);
        color2 = shiftColor(accentColor, 18f, .6f, 1.1f);
        iconView = createIcon(context, resourcesProvider, color1, color2, ColorUtils.blendARGB(accentColor, Theme.getColor(Theme.key_dialogBackground, resourcesProvider), 0.5f));
        iconView.setStarParticlesView(particlesView);
        addView(iconView, LayoutHelper.createFrame(160, 160, Gravity.CENTER));
    }

    public static MawLogoView createIcon(Context context, Theme.ResourcesProvider resourcesProvider, int color1, int color2, int edgeColor) {
        return new MawLogoView(context, color1, color2);
    }

    public static void setNumber(MawLogoView iconView, String number) {
        iconView.setNumber(number);
    }

    public void setBadge(int account, long documentId) {
        if (badgeView == null) {
            removeView(iconView);
            badgeView = new BadgeIconView(getContext());
            addView(badgeView, LayoutHelper.createFrame(130, 130, Gravity.CENTER));
        }
        badgeView.set(account, documentId, Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider));
    }

    public void setNumber(String number) {
        setNumber(iconView, number);
    }

    public View getIconView() {
        return badgeView != null ? badgeView : iconView;
    }

    public boolean hasBadge() {
        return badgeView != null;
    }

    public void setIconHidden(boolean hidden) {
        if (iconHidden != hidden) {
            iconHidden = hidden;
            invalidate();
        }
    }

    @Override
    protected boolean drawChild(Canvas canvas, View child, long drawingTime) {
        if (child == getIconView() && iconHidden) {
            return true;
        }
        return super.drawChild(canvas, child, drawingTime);
    }

    static int shiftColor(int color, float hueShift, float saturationScale, float valueScale) {
        final float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[0] = (hsv[0] + hueShift + 360f) % 360f;
        hsv[1] = Math.min(1f, hsv[1] * saturationScale);
        hsv[2] = Math.min(1f, hsv[2] * valueScale);
        return Color.HSVToColor(Color.alpha(color), hsv);
    }

    /**
     * The supporter mark: the MawGram "M" logo with the same accent gradient the old 3D arrow used.
     * Replaces exteraGram's 3D arrow so the app never shows the exteraGram logo.
     */
    public static class MawLogoView extends View {

        private final Paint logoPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint numberPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path logoPath = buildLogoPath();
        private String number;
        private float animScale = 1f;
        private float animRotation = 0f;
        private ValueAnimator enterAnimator;

        MawLogoView(Context context, int color1, int color2) {
            super(context);
            // The canvas already scales the 24-unit logo path and its shader together.
            logoPaint.setShader(new LinearGradient(0f, 5.58f, 0f, 18.15f, color1, color2, Shader.TileMode.CLAMP));
            numberPaint.setTypeface(Typeface.DEFAULT_BOLD);
            numberPaint.setTextAlign(Paint.Align.CENTER);
            numberPaint.setColor(Color.argb(170, 0, 0, 0));
        }

        private static Path buildLogoPath() {
            Path p = new Path();
            p.moveTo(3.2f, 17.8f);
            p.cubicTo(2.5f, 17.3f, 2.3f, 16.4f, 2.7f, 15.6f);
            p.lineTo(7.6f, 6.8f);
            p.cubicTo(8.3f, 5.5f, 10.0f, 5.2f, 11.1f, 6.1f);
            p.lineTo(12.0f, 6.9f);
            p.lineTo(12.9f, 6.1f);
            p.cubicTo(14.0f, 5.2f, 15.7f, 5.5f, 16.4f, 6.8f);
            p.lineTo(21.3f, 15.6f);
            p.cubicTo(21.7f, 16.4f, 21.5f, 17.3f, 20.8f, 17.8f);
            p.cubicTo(20.0f, 18.4f, 18.9f, 18.2f, 18.3f, 17.4f);
            p.lineTo(14.8f, 12.1f);
            p.lineTo(12.9f, 13.7f);
            p.cubicTo(12.4f, 14.2f, 11.6f, 14.2f, 11.1f, 13.7f);
            p.lineTo(9.2f, 12.1f);
            p.lineTo(5.7f, 17.4f);
            p.cubicTo(5.1f, 18.2f, 4.0f, 18.4f, 3.2f, 17.8f);
            p.close();
            return p;
        }

        public void setNumber(String number) {
            this.number = number;
            invalidate();
        }

        public void setStarParticlesView(StarParticlesView particlesView) {
            // particles are owned by the caller and animated separately
        }

        public void startEnterAnimation(int rotation, long delay) {
            if (enterAnimator != null) {
                enterAnimator.cancel();
            }
            animScale = 0.55f;
            animRotation = rotation;
            setAlpha(0f);
            enterAnimator = ValueAnimator.ofFloat(0f, 1f);
            enterAnimator.setDuration(460);
            enterAnimator.setStartDelay(Math.max(0L, delay));
            enterAnimator.setInterpolator(new DecelerateInterpolator(1.6f));
            enterAnimator.addUpdateListener(a -> {
                float t = (float) a.getAnimatedValue();
                animScale = 0.55f + 0.45f * t;
                animRotation = rotation * (1f - t);
                setAlpha(Math.min(1f, t * 1.4f));
                invalidate();
            });
            enterAnimator.start();
        }

        @Override
        protected void onDetachedFromWindow() {
            if (enterAnimator != null) {
                enterAnimator.cancel();
                enterAnimator = null;
                animScale = 1f;
                animRotation = 0f;
                setAlpha(1f);
            }
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final float w = getWidth();
            final float h = getHeight();
            if (w <= 0f || h <= 0f) return;

            // logo path viewport is 24 x 24 (logo spans x 2.5..21.5, y 5.58..18.15)
            final float size = Math.min(w, h);
            final float scale = size * 0.78f / 24f;
            final float cx = w / 2f;
            final float cy = h / 2f;

            canvas.save();
            canvas.translate(cx, cy);
            canvas.rotate(animRotation);
            canvas.scale(animScale, animScale);
            canvas.translate(-cx, -cy);
            canvas.save();
            canvas.translate(cx - 12f * scale, cy - 11.85f * scale);
            canvas.scale(scale, scale);
            canvas.drawPath(logoPath, logoPaint);
            canvas.restore();
            if (number != null && !number.isEmpty()) {
                numberPaint.setTextSize(size * 0.115f);
                canvas.drawText(number, cx, cy + 5.9f * scale, numberPaint);
            }
            canvas.restore();
        }
    }

    private static class BadgeIconView extends View {

        private AnimatedEmojiDrawable drawable;
        private PorterDuffColorFilter colorFilter;

        BadgeIconView(Context context) {
            super(context);
        }

        void set(int account, long documentId, int color) {
            if (drawable != null && isAttachedToWindow()) {
                drawable.removeView(this);
            }
            drawable = AnimatedEmojiDrawable.make(account, AnimatedEmojiDrawable.CACHE_TYPE_ALERT_PREVIEW_LARGE_140, documentId);
            colorFilter = new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN);
            if (isAttachedToWindow()) {
                drawable.addView(this);
            }
            invalidate();
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (drawable != null) {
                drawable.addView(this);
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            if (drawable != null) {
                drawable.removeView(this);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (drawable != null) {
                drawable.setBounds(0, 0, getWidth(), getHeight());
                final boolean tint = drawable.canOverrideColor();
                if (tint) {
                    drawable.setColorFilter(colorFilter);
                }
                drawable.draw(canvas);
                if (tint) {
                    drawable.setColorFilter(null);
                }
            }
        }
    }
}

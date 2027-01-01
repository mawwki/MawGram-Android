package org.telegram.utils.glass.source;

import android.graphics.Canvas;
import android.graphics.RectF;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RenderNode;
import android.os.Build;
import androidx.annotation.RequiresApi;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory;
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable;
import org.telegram.utils.glass.fade.GlassFadeBlurredDrawable;

import me.vkryl.core.reference.ReferenceList;

/**
 * One source going over to another by alpha, e.g. a menu growing out of a glass button into frosted glass.
 * Its drawables record it into their display lists: they are recorded again as the progress changes.
 */
public final class GlassSourceCrossfade implements GlassSource, BlurredBackgroundDrawableViewFactory.DrawableOwner, GlassFadeBlurredDrawable.GlassFadeDownsampledSource {
    private final GlassSource from;
    private final GlassSource to;
    private final ReferenceList<BlurredBackgroundDrawable> drawables = new ReferenceList<>();
    private float progress;
    private final GlassSourceCrossfade controller;
    private final Paint additive = new Paint();
    private final HardwareMix hardwareMix;

    private GlassSourceCrossfade(GlassSourceCrossfade owner) {
        from = owner.from;
        to = owner.to;
        controller = owner.controller;
        additive.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.ADD));
        hardwareMix = Build.VERSION.SDK_INT >= 29 ? new HardwareMix() : null;
    }

    @Override
    public GlassSource forDrawable() {
        return new GlassSourceCrossfade(this);
    }

    public GlassSourceCrossfade(@NonNull GlassSource from, @NonNull GlassSource to) {
        this.from = from;
        this.to = to;
        controller = this;
        additive.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.ADD));
        hardwareMix = Build.VERSION.SDK_INT >= 29 ? new HardwareMix() : null;
    }

    /** 0 is the first source, 1 the second one. */
    public void setProgress(float progress) {
        progress = Math.max(0f, Math.min(1f, progress));
        if (controller.progress != progress) {
            controller.progress = progress;
            for (BlurredBackgroundDrawable drawable : controller.drawables) {
                drawable.updateColors();
                drawable.invalidateSelf();
            }
        }
    }

    public float getProgress() {
        return controller.progress;
    }

    @Override
    public boolean hasNoContent() {
        final float progress = getProgress();
        // the visible part is one of them (or both, by alpha): the glass is empty only when both are
        if (progress <= 0f) {
            return from.hasNoContent();
        }
        if (progress >= 1f) {
            return to.hasNoContent();
        }
        return from.hasNoContent() && to.hasNoContent();
    }

    @Override
    public void draw(@NonNull Canvas canvas, float left, float top, float right, float bottom) {
        final float progress = getProgress();
        if (progress <= 0f) {
            from.draw(canvas, left, top, right, bottom);
        } else if (progress >= 1f) {
            to.draw(canvas, left, top, right, bottom);
        } else {
            mix(canvas, left, top, right, bottom, null, 1, 0, 0, progress);
        }
    }

    /* Downsampled, for the lens: the finer of the two, the other one is on its grid */

    @Nullable
    private static GlassFadeBlurredDrawable.GlassFadeDownsampledSource downsampled(GlassSource source) {
        if (source instanceof GlassFadeBlurredDrawable.GlassFadeDownsampledSource) {
            final GlassFadeBlurredDrawable.GlassFadeDownsampledSource d = (GlassFadeBlurredDrawable.GlassFadeDownsampledSource) source;
            return d.isDownsampledSourceSupported() ? d : null;
        }
        return null;
    }

    @Override
    public boolean isDownsampledSourceSupported() {
        return downsampled(from) != null && downsampled(to) != null;
    }

    private GlassFadeBlurredDrawable.GlassFadeDownsampledSource finer() {
        final GlassFadeBlurredDrawable.GlassFadeDownsampledSource a = downsampled(from), b = downsampled(to);
        return a.getDownsample() <= b.getDownsample() ? a : b;
    }

    @Override
    public int getDownsample() {
        return finer().getDownsample();
    }

    @Override
    public int getDownsampleOffsetX() {
        return finer().getDownsampleOffsetX();
    }

    @Override
    public int getDownsampleOffsetY() {
        return finer().getDownsampleOffsetY();
    }

    @Override
    public void drawDownsampled(@NonNull Canvas canvas, @NonNull RectF boundsRelativeRoot, int targetDownsample, float targetOriginX, float targetOriginY) {
        final float progress = getProgress();
        if (progress <= 0f) {
            downsampled(from).drawDownsampled(canvas, boundsRelativeRoot, targetDownsample, targetOriginX, targetOriginY);
        } else if (progress >= 1f) {
            downsampled(to).drawDownsampled(canvas, boundsRelativeRoot, targetDownsample, targetOriginX, targetOriginY);
        } else {
            // Retain the same guard pixels used by the lens' downsampled inputs.
            mix(canvas,
                (float) Math.floor((boundsRelativeRoot.left - targetOriginX) / targetDownsample) - 2,
                (float) Math.floor((boundsRelativeRoot.top - targetOriginY) / targetDownsample) - 2,
                (float) Math.ceil((boundsRelativeRoot.right - targetOriginX) / targetDownsample) + 2,
                (float) Math.ceil((boundsRelativeRoot.bottom - targetOriginY) / targetDownsample) + 2,
                boundsRelativeRoot, targetDownsample, targetOriginX, targetOriginY, progress);
        }
    }

    private void drawInput(GlassSource source, Canvas canvas, float left, float top, float right, float bottom,
                           RectF bounds, int sample, float originX, float originY) {
        if (bounds == null) {
            source.draw(canvas, left, top, right, bottom);
        } else {
            downsampled(source).drawDownsampled(canvas, bounds, sample, originX, originY);
        }
    }

    /** Premultiplied linear interpolation, including alpha. SRC_OVER cannot crossfade translucent captures:
     * keeping the first capture underneath changes opacity and drops it abruptly at progress=1. */
    private void mix(Canvas canvas, float left, float top, float right, float bottom,
                     RectF bounds, int sample, float originX, float originY, float progress) {
        if (Build.VERSION.SDK_INT >= 29 && canvas.isHardwareAccelerated()) {
            hardwareMix.draw(canvas, left, top, right, bottom, bounds, sample, originX, originY, progress);
            return;
        }
        // Software / pre-29: isolate the additive pair from the existing destination. Paints are reused.
        final int save = canvas.saveLayer(left, top, right, bottom, null);
        canvas.saveLayerAlpha(left, top, right, bottom, Math.round(255 * (1f - progress)));
        drawInput(from, canvas, left, top, right, bottom, bounds, sample, originX, originY);
        canvas.restore();
        additive.setAlpha(Math.round(255 * progress));
        canvas.saveLayer(left, top, right, bottom, additive);
        drawInput(to, canvas, left, top, right, bottom, bounds, sample, originX, originY);
        canvas.restore();
        canvas.restoreToCount(save);
    }

    /** Retained nodes per drawable, never shared mutable composition between two menu consumers.
     * Only the short crossfade uses them; an open menu draws its live capture directly. */
    @RequiresApi(29)
    private final class HardwareMix {
        private final RenderNode first = new RenderNode("GlassMixFrom");
        private final RenderNode second = new RenderNode("GlassMixTo");
        private final RenderNode composite = new RenderNode("GlassMix");

        HardwareMix() {
            first.setUseCompositingLayer(true, null);
            second.setUseCompositingLayer(true, additive);
            composite.setUseCompositingLayer(true, null);
        }

        void draw(Canvas canvas, float left, float top, float right, float bottom,
                  RectF bounds, int sample, float originX, float originY, float progress) {
            final int x = (int) Math.floor(left), y = (int) Math.floor(top);
            final int width = Math.max(1, (int) Math.ceil(right) - x);
            final int height = Math.max(1, (int) Math.ceil(bottom) - y);
            first.setPosition(0, 0, width, height);
            second.setPosition(0, 0, width, height);
            composite.setPosition(0, 0, width, height);
            first.setAlpha(1f - progress);
            second.setAlpha(progress);
            Canvas c = first.beginRecording();
            c.translate(-x, -y);
            drawInput(from, c, left, top, right, bottom, bounds, sample, originX, originY);
            first.endRecording();
            c = second.beginRecording();
            c.translate(-x, -y);
            drawInput(to, c, left, top, right, bottom, bounds, sample, originX, originY);
            second.endRecording();
            c = composite.beginRecording();
            c.drawRenderNode(first);
            c.drawRenderNode(second);
            composite.endRecording();
            canvas.save();
            canvas.translate(x, y);
            canvas.drawRenderNode(composite);
            canvas.restore();
        }
    }

    @Override
    public BlurredBackgroundDrawable createDrawable() {
        final BlurredBackgroundDrawable drawable = new BlurredBackgroundDrawable(this);
        attachDrawable(drawable);
        return drawable;
    }

    @Override
    public void attachDrawable(BlurredBackgroundDrawable drawable) {
        controller.drawables.add(drawable);
    }
}

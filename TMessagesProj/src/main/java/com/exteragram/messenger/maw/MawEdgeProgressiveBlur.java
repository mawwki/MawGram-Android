package com.exteragram.messenger.maw;

import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.RecordingCanvas;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.os.Build;

import androidx.annotation.RequiresApi;

import org.telegram.messenger.AndroidUtilities;

/**
 * MawGram: progressive (non-uniform) blur for a strip at the bottom edge of a list.
 *
 * The caller records the strip content into {@link #beginSourceRecording(int, int, int)} (canvas is
 * already translated so the strip top maps to y = 0), then draws sharp content above the strip and
 * calls {@link #draw(Canvas, int)} inside a layer for the strip itself.
 *
 * Blur strength grows towards the bottom edge in three non-linear steps (light -> medium -> strong),
 * and {@link #setAnimation(float, float)} lets the caller breathe the blur strength / reach over time.
 */
@RequiresApi(Build.VERSION_CODES.S)
public final class MawEdgeProgressiveBlur {

    private static final int LEVELS = 3;
    // band boundaries as fractions of the strip height (top -> bottom); non-uniform on purpose:
    // the first part stays sharp, then blur ramps up faster and faster towards the edge
    private static final float[] LEVEL_FROM = { 0.32f, 0.56f, 0.78f };
    private static final float[] LEVEL_TO = { 0.66f, 0.86f, 1.00f };
    private static final float[] LEVEL_SIGMA_DP = { 1.6f, 3.2f, 6.0f };
    private static final float[] LEVEL_SHIFT_WEIGHT = { 0.55f, 0.85f, 1.0f };

    private final RenderNode sourceNode = new RenderNode("maw-edge-source");
    private final RenderNode[] levelNodes = new RenderNode[LEVELS];
    private final int[] downsamples = new int[LEVELS];
    private final Matrix matrix = new Matrix();

    private int width = -1, height = -1;
    private float sigmaScale = 1f;
    private float shift = 0f;
    private float appliedSigmaScale = Float.NaN;
    private float appliedShift = Float.NaN;

    public MawEdgeProgressiveBlur() {
        for (int i = 0; i < LEVELS; i++) {
            levelNodes[i] = new RenderNode("maw-edge-level-" + i);
        }
    }

    public boolean hasLayout(int w, int h) {
        return width == w && height == h;
    }

    public RecordingCanvas beginSourceRecording(int w, int h, int stripTop) {
        if (width != w || height != h) {
            width = w;
            height = h;
            sourceNode.setPosition(0, 0, w, h);
            for (int i = 0; i < LEVELS; i++) {
                final int ds = Math.max(1, Math.min(4, Math.round(AndroidUtilities.dpf2(LEVEL_SIGMA_DP[i]) / 3f)));
                downsamples[i] = ds;
                final int lw = (int) Math.ceil(w / (float) ds);
                final int lh = (int) Math.ceil(h / (float) ds);
                final RenderNode node = levelNodes[i];
                node.setPosition(0, 0, lw, lh);
                node.setPivotX(0f);
                node.setPivotY(0f);
                node.setScaleX(ds);
                node.setScaleY(ds);
                node.setTranslationX(0f);
                node.setTranslationY(0f);
                final RecordingCanvas lc = node.beginRecording();
                lc.scale(1f / ds, 1f / ds);
                lc.drawRenderNode(sourceNode);
                node.endRecording();
            }
            appliedSigmaScale = Float.NaN;
            appliedShift = Float.NaN;
        }
        final RecordingCanvas rc = sourceNode.beginRecording();
        rc.translate(0, -stripTop);
        return rc;
    }

    public void endSourceRecording() {
        sourceNode.endRecording();
    }

    /** @param sigmaScale blur strength multiplier (e.g. 0.7 .. 1.3), @param shift mask reach shift in strip-height fractions */
    public void setAnimation(float sigmaScale, float shift) {
        this.sigmaScale = sigmaScale;
        this.shift = shift;
        applyEffects();
    }

    private void applyEffects() {
        if (width <= 0 || height <= 0) {
            return;
        }
        if (Math.abs(sigmaScale - appliedSigmaScale) < 0.004f && Math.abs(shift - appliedShift) < 0.002f) {
            return;
        }
        appliedSigmaScale = sigmaScale;
        appliedShift = shift;
        for (int i = 0; i < LEVELS; i++) {
            final int ds = downsamples[i];
            final float sigma = AndroidUtilities.dpf2(LEVEL_SIGMA_DP[i]) * sigmaScale / ds;
            final float radius = Math.max(0.01f, (sigma - 0.5f) / 0.57735f);
            final float bandShift = shift * LEVEL_SHIFT_WEIGHT[i];
            float from = (LEVEL_FROM[i] + bandShift) * height;
            float to = (LEVEL_TO[i] + bandShift) * height;
            from = Math.max(0f, Math.min(height - 1f, from));
            to = Math.max(from + 1f, Math.min(height, to));
            final LinearGradient mask = new LinearGradient(0f, from, 0f, to, Color.TRANSPARENT, Color.WHITE, Shader.TileMode.CLAMP);
            matrix.reset();
            matrix.setScale(1f / ds, 1f / ds);
            mask.setLocalMatrix(matrix);
            levelNodes[i].setRenderEffect(RenderEffect.createBlendModeEffect(
                    RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.MIRROR),
                    RenderEffect.createShaderEffect(mask),
                    BlendMode.DST_IN));
        }
    }

    public void draw(Canvas canvas, int stripTop) {
        if (width <= 0 || height <= 0) {
            return;
        }
        applyEffects();
        canvas.save();
        canvas.translate(0, stripTop);
        canvas.clipRect(0, 0, width, height);
        canvas.drawRenderNode(sourceNode);
        for (int i = 0; i < LEVELS; i++) {
            final float bandShift = shift * LEVEL_SHIFT_WEIGHT[i];
            final int start = (int) Math.max(0f, (LEVEL_FROM[i] + bandShift) * height - 2f);
            if (start >= height) {
                continue;
            }
            canvas.save();
            canvas.clipRect(0, start, width, height);
            canvas.drawRenderNode(levelNodes[i]);
            canvas.restore();
        }
        canvas.restore();
    }

    public void discard() {
        sourceNode.discardDisplayList();
        for (int i = 0; i < LEVELS; i++) {
            levelNodes[i].discardDisplayList();
        }
        width = -1;
        height = -1;
    }
}

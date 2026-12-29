package org.telegram.ui.Gifts;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Camera;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import androidx.core.graphics.ColorUtils;

import com.exteragram.messenger.maw.MawGiftStore;
import com.exteragram.messenger.maw.MawKomaru;
import com.exteragram.messenger.maw.MawMotion;
import org.telegram.messenger.AndroidUtilities;

/** Interactive supporter artwork. All geometry and shaders use local, density-independent coordinates. */
public final class MawGiftMedallion extends View {
    private static final double[] ANGLE = {-.52, .48, 2.62, -2.48};
    private static final float[] DIST = {99, 102, 100, 98};
    private static final float[] SIZE = {8, 6, 7.5f, 6.5f};
    private static final float[] SPEED = {1.3f, 1.7f, 1.1f, 1.9f};
    private static final float[] PHASE = {.2f, 1.4f, 2.7f, 3.8f};
    private final Camera camera = new Camera();
    private final Matrix projection = new Matrix(), shift = new Matrix();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF artwork = new RectF(-75.5f, -75.5f, 75.5f, 75.5f);
    private final Path star = new Path(), clip = new Path();
    private final LinearGradient ring, sheen;
    private final RadialGradient atmosphere, interior, glare;
    private final String key;
    private final int starTint;
    private float tiltX, tiltY, targetX, targetY;
    private long lastFrame, started;
    private boolean animating;

    public MawGiftMedallion(Context context, String key, int surface) {
        super(context);
        this.key = key;
        final MawKomaru tier = MawKomaru.of(key);
        starTint = ColorUtils.calculateLuminance(surface) < .42 ? 0xFFFFFF
                : ColorUtils.blendARGB(tier.glow, 0xFF000000, .38f) & 0xFFFFFF;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        star.moveTo(0, -1);
        star.quadTo(.084f, -.084f, 1, 0);
        star.quadTo(.084f, .084f, 0, 1);
        star.quadTo(-.084f, .084f, -1, 0);
        star.quadTo(-.084f, -.084f, 0, -1);
        star.close();
        clip.addCircle(0, 0, 77.5f, Path.Direction.CW);
        camera.setLocation(0, 0, -14);
        atmosphere = new RadialGradient(0, 0, 116, new int[]{
                ColorUtils.setAlphaComponent(tier.glow, 82), ColorUtils.setAlphaComponent(tier.glow, 24),
                tier.glow & 0xFFFFFF}, new float[]{0, .55f, 1}, Shader.TileMode.CLAMP);
        ring = new LinearGradient(-82, -82, 82, 82, new int[]{
                ColorUtils.blendARGB(tier.accent, 0xFFFFFFFF, .65f), tier.accent,
                ColorUtils.blendARGB(tier.glow, 0xFF000000, .26f)}, new float[]{0, .45f, 1}, Shader.TileMode.CLAMP);
        interior = new RadialGradient(0, -12.4f, 86.8f, tier.medal, new float[]{0, .65f, 1}, Shader.TileMode.CLAMP);
        sheen = new LinearGradient(-42, -77.5f, 42, 77.5f,
                new int[]{0x00FFFFFF, 0x30FFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP);
        glare = new RadialGradient(0, 0, 86.8f, 0x34FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP);
    }

    private void playIfVisible() {
        animating = isAttachedToWindow() && isShown() && getWindowVisibility() == VISIBLE && hasWindowFocus()
                && MawMotion.enabled() && !MawMotion.systemReducedMotion();
        lastFrame = 0;
        if (!animating) tiltX = tiltY = targetX = targetY = 0;
        invalidate();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        started = SystemClock.uptimeMillis();
        playIfVisible();
    }

    @Override protected void onDetachedFromWindow() {
        animating = false;
        super.onDetachedFromWindow();
    }

    @Override protected void onVisibilityChanged(View view, int visibility) {
        super.onVisibilityChanged(view, visibility);
        playIfVisible();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        playIfVisible();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        playIfVisible();
    }

    private float unit() {
        return Math.min(AndroidUtilities.density, Math.min(getWidth() / 232f, getHeight() / 202f));
    }

    private void tilt(MotionEvent event) {
        float scale = 16 / Math.max(1, 100 * unit());
        targetY = Math.max(-16, Math.min(16, (event.getX() - getWidth() * .5f) * scale));
        targetX = Math.max(-16, Math.min(16, (getHeight() * .52f - event.getY()) * scale));
    }

    @Override public boolean onHoverEvent(MotionEvent event) {
        if (!animating) return super.onHoverEvent(event);
        if (event.getActionMasked() == MotionEvent.ACTION_HOVER_EXIT) targetX = targetY = 0;
        else tilt(event);
        return true;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!animating) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (Math.hypot(event.getX() - getWidth() * .5, event.getY() - getHeight() * .52) > 90 * unit()) return false;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                tilt(event);
                break;
            case MotionEvent.ACTION_MOVE:
                tilt(event);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                targetX = targetY = 0;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                if (event.getActionMasked() == MotionEvent.ACTION_UP) performClick();
                break;
        }
        return true;
    }

    @Override public boolean performClick() {
        super.performClick();
        return true;
    }

    @Override protected void onDraw(Canvas canvas) {
        long now = SystemClock.uptimeMillis();
        double phase = animating ? (now - started) * .022 / 16 : 0;
        if (animating) {
            float step = lastFrame == 0 ? .14f : 1 - (float) Math.pow(.86, (now - lastFrame) / 16f);
            tiltX += (targetX - tiltX) * step;
            tiltY += (targetY - tiltY) * step;
            lastFrame = now;
        }
        canvas.save();
        canvas.translate(getWidth() / 2f, getHeight() * .52f);
        canvas.scale(unit(), unit());
        canvas.save();
        canvas.translate(tiltY * .45f, -tiltX * .45f);
        paint.setShader(atmosphere);
        paint.setAlpha((int) (211 + 44 * Math.sin(1.4 * phase)));
        canvas.drawCircle(0, 0, 116, paint);
        canvas.restore();
        paint.setShader(null);
        for (int i = 0; i < ANGLE.length; i++) {
            double distance = DIST[i] + 3 * Math.sin(phase * SPEED[i] + PHASE[i]);
            double twinkle = .45 + .55 * Math.sin(phase * SPEED[i] * 1.5 + PHASE[i]);
            float side = SIZE[i] * (float) (.7 + .3 * twinkle);
            canvas.save();
            canvas.translate((float) (Math.cos(ANGLE[i]) * distance - tiltY * .65),
                    (float) (Math.sin(ANGLE[i]) * distance + tiltX * .65));
            canvas.scale(side, side);
            paint.setColor(starTint | ((int) (100 + 135 * twinkle) << 24));
            canvas.drawPath(star, paint);
            canvas.restore();
        }
        camera.save();
        camera.rotateX(tiltX);
        camera.rotateY(tiltY);
        camera.getMatrix(projection);
        camera.restore();
        canvas.concat(projection);
        paint.setColor(0xFFFFFFFF);
        paint.setShader(ring);
        canvas.drawCircle(0, 0, 82, paint);
        paint.setShader(interior);
        canvas.drawCircle(0, 0, 77.5f, paint);
        paint.setShader(null);
        canvas.save();
        canvas.clipPath(clip);
        final Bitmap image = MawGiftStore.artwork(key);
        if (image != null) canvas.drawBitmap(image, null, artwork, paint);
        if (animating) {
            shift.setTranslate((float) (-77.5 + 155 * (phase * .2 % 2.4 - .7)), 0);
            sheen.setLocalMatrix(shift);
            paint.setShader(sheen);
            canvas.drawRect(-78, -78, 78, 78, paint);
        }
        shift.setTranslate(tiltY * 3.2f, -tiltX * 3.2f - 14);
        glare.setLocalMatrix(shift);
        paint.setShader(glare);
        canvas.drawRect(-78, -78, 78, 78, paint);
        canvas.restore();
        paint.setShader(null);
        paint.setColor(0x56FFFFFF);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1);
        canvas.drawCircle(0, 0, 77, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.restore();
        if (animating) postInvalidateOnAnimation();
    }
}

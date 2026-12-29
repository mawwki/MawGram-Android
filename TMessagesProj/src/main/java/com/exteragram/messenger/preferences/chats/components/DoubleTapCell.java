/*

 This is the source code of exteraGram for Android.

 We do not and cannot prevent the use of our code,
 but be respectful and credit the original author.

 Copyright @exteraGram, 2022-2026

 Licensed under the GNU GPL v. 3 or later, with the additional terms
 in ADDITIONAL_TERMS.md at the root of the repository.

*/

package com.exteragram.messenger.preferences.chats.components;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.HapticFeedbackConstants;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.exteragram.messenger.ExteraConfig;
import com.exteragram.messenger.utils.chats.DoubleTapUtils;
import com.exteragram.messenger.preferences.components.CustomPreferenceCell;
import com.exteragram.messenger.preferences.components.PreviewColors;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.ActionBar.MessageDrawable;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.Easings;
import org.telegram.ui.Components.LayoutHelper;

public class DoubleTapCell extends LinearLayout implements CustomPreferenceCell {

    private static final int WAVE_MS = 700;
    private static final int ICON_MS = 250;
    private static final int TOTAL_MS = 230 + 2 * WAVE_MS;
    private final Rect bubbleBounds = new Rect();
    private final Paint bubblePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Drawable[] icons = new Drawable[2];
    private final boolean[] iconSwapped = new boolean[2];
    private final boolean[] hapticSent = new boolean[2];
    private int iconColor;
    private PorterDuffColorFilter iconFilter;
    private final RectF rect = new RectF();
    private final Paint outlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint circlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final MessageDrawable[] messages = new MessageDrawable[]{
            new MessageDrawable(MessageDrawable.TYPE_TEXT, false, false),
            new MessageDrawable(MessageDrawable.TYPE_TEXT, true, false)
    };
    private final ValueAnimator[] animator = new ValueAnimator[2];
    private final float[] circleSizeProgress = new float[4];
    private final float[] iconChangingProgress = new float[2];
    private final float[] circleProgress = new float[4];
    private final int[] actionIcon = new int[2];

    private final FrameLayout preview;

    public DoubleTapCell(Context context) {
        super(context);
        setWillNotDraw(false);
        setOrientation(VERTICAL);
        setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        setPadding(AndroidUtilities.dp(13), 0, AndroidUtilities.dp(13), AndroidUtilities.dp(10));

        outlinePaint.setStyle(Paint.Style.STROKE);
        outlinePaint.setStrokeWidth(AndroidUtilities.dp(1f) / 2f);
        outlinePaint.setColor(PreviewColors.getOutlineColor());

        circlePaint.setStyle(Paint.Style.STROKE);
        preview = new FrameLayout(context) {
            @Override
            protected void onDraw(@NonNull Canvas canvas) {
                int tint = Theme.getColor(Theme.key_chats_menuItemIcon);
                if (iconFilter == null || tint != iconColor) {
                    iconColor = tint;
                    iconFilter = new PorterDuffColorFilter(tint, PorterDuff.Mode.MULTIPLY);
                }
                bubblePaint.setColor(PreviewColors.getBackgroundColor());
                int mockColor = PreviewColors.getMockColor(true);
                int save = canvas.save();
                float stroke = outlinePaint.getStrokeWidth() / 2;

                for (int i = 0; i < 2; i++) {
                    if (i == 0) {
                        rect.set(stroke + AndroidUtilities.dp(8), stroke + AndroidUtilities.dp(10), getMeasuredWidth() / 2f - AndroidUtilities.dp(8) - stroke, AndroidUtilities.dp(75) - stroke);
                    } else {
                        canvas.translate(0, AndroidUtilities.dp(80));
                        rect.set(stroke + getMeasuredWidth() / 2f + AndroidUtilities.dp(8), stroke + AndroidUtilities.dp(5), getMeasuredWidth() - AndroidUtilities.dp(8) - stroke, AndroidUtilities.dp(70) - stroke);
                    }
                    rect.round(bubbleBounds);
                    messages[i].setBounds(bubbleBounds);
                    messages[i].draw(canvas, bubblePaint);
                    messages[i].draw(canvas, outlinePaint);

                    float cx = (i == 0 ? 1 : 3) * getMeasuredWidth() / 4f;
                    float cy = getMeasuredHeight() / 4f + AndroidUtilities.dpf2(i == 0 ? 3f : -2f);
                    for (int j = 0; j < 2; j++) {
                        int index = i + 2 * j;
                        float progress = circleProgress[index];
                        if (progress <= 0f) continue;
                        circlePaint.setColor(ColorUtils.blendARGB(0x00, mockColor, progress));
                        circlePaint.setStrokeWidth(AndroidUtilities.dp(1.5f) * progress * progress);
                        canvas.drawCircle(cx, cy, AndroidUtilities.dp(25 - 6 * j) * circleSizeProgress[index], circlePaint);
                    }

                    Drawable icon = icons[i];
                    if (icon == null || iconChangingProgress[i] <= 0f) continue;
                    int radius = AndroidUtilities.dp(12) + AndroidUtilities.dp(4 - 4 * iconChangingProgress[i]);
                    icon.setBounds((int) cx - radius, (int) cy - radius, (int) cx + radius, (int) cy + radius);
                    icon.setColorFilter(iconFilter);
                    icon.setAlpha(Math.round(255 * iconChangingProgress[i]));
                    icon.draw(canvas);
                }
                canvas.restoreToCount(save);
            }
        };
        preview.setWillNotDraw(false);
        addView(preview, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        updateIcons(0, false);
    }

    private void bindIcon(int side) {
        int id = DoubleTapUtils.getDoubleTapActionIcon(side == 0
                ? ExteraConfig.getDoubleTapAction() : ExteraConfig.getDoubleTapActionOutOwner(), side == 1);
        if (id != actionIcon[side] || icons[side] == null) {
            actionIcon[side] = id;
            Drawable icon = ContextCompat.getDrawable(getContext(), id);
            icons[side] = icon == null ? null : icon.mutate();
        }
    }

    private static float ease(float t) {
        return t <= 0f ? 0f : t >= 1f ? 1f : Easings.easeInOutQuad.getInterpolation(t);
    }

    // Each bubble owns a single timeline. Restarting one cannot replace the other bubble's waves.
    private ValueAnimator timeline(int side) {
        ValueAnimator timeline = ValueAnimator.ofFloat(0f, TOTAL_MS).setDuration(TOTAL_MS);
        timeline.setInterpolator(null);
        timeline.addUpdateListener(animation -> {
            float elapsed = (float) animation.getAnimatedValue();
            for (int wave = 0; wave < 2; wave++) {
                int index = side + 2 * wave;
                circleSizeProgress[index] = ease((elapsed - wave * 60f) / 1300f);
                float t = (elapsed - 150f - wave * 80f) / WAVE_MS;
                circleProgress[index] = t <= 1f ? ease(t) : 1f - ease(t - 1f);
            }
            if (elapsed >= ICON_MS && !iconSwapped[side]) {
                iconSwapped[side] = true;
                bindIcon(side);
            }
            iconChangingProgress[side] = elapsed < ICON_MS
                    ? 1f - ease(elapsed / ICON_MS) : ease(elapsed / ICON_MS - 1f);
            if (elapsed >= 2 * ICON_MS && !hapticSent[side]) {
                hapticSent[side] = true;
                if (isShown()) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            }
            preview.invalidate();
        });
        return timeline;
    }

    public void updateIcons(int inv, boolean animate) {
        for (int side = 0; side < 2; side++) {
            if (side == 0 && inv == 2 || side == 1 && inv == 1) continue;
            if (animator[side] != null) animator[side].cancel();
            circleSizeProgress[side] = circleSizeProgress[side + 2] = 0f;
            circleProgress[side] = circleProgress[side + 2] = 0f;
            iconChangingProgress[side] = 1f;
            if (animate && isAttachedToWindow() && isShown()) {
                iconSwapped[side] = hapticSent[side] = false;
                if (animator[side] == null) animator[side] = timeline(side);
                animator[side].start();
            } else {
                bindIcon(side);
            }
        }
        preview.invalidate();
    }

    @Override
    protected void onDetachedFromWindow() {
        updateIcons(0, false);
        super.onDetachedFromWindow();
    }

    @Override
    public void invalidate() {
        super.invalidate();
        if (preview != null) preview.invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawLine(0, getMeasuredHeight() - 1, getMeasuredWidth(), getMeasuredHeight() - 1, Theme.dividerPaint);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(AndroidUtilities.dp(170), MeasureSpec.EXACTLY));
    }

    @Override
    public boolean isSameCell(@Nullable Object object) {
        if (this == object) return true;
        if (!(object instanceof DoubleTapCell other)) return false;
        return java.util.Arrays.equals(actionIcon, other.actionIcon);
    }
}
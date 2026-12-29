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
import android.graphics.Path;
import android.graphics.RectF;
import android.text.TextPaint;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import com.exteragram.messenger.ExteraConfig;
import com.exteragram.messenger.preferences.components.CustomPreferenceCell;
import com.exteragram.messenger.preferences.components.PreviewBackgroundDrawable;
import com.exteragram.messenger.preferences.components.PreviewColors;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.Easings;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.ScaleStateListAnimator;

public class StickerShapeCell extends LinearLayout implements CustomPreferenceCell {

    private final StickerShape[] stickerShape = new StickerShape[3];

    public StickerShapeCell(Context context) {
        super(context);
        setOrientation(HORIZONTAL);
        setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        setPadding(AndroidUtilities.dp(13), AndroidUtilities.dp(10), AndroidUtilities.dp(13), 0);

        for (int a = 0; a < 3; a++) {
            boolean rounded = a == 1;
            boolean roundedAsMsg = a == 2;
            stickerShape[a] = new StickerShape(context, rounded, roundedAsMsg);
            ScaleStateListAnimator.apply(stickerShape[a], 0.03f, 1.5f);
            addView(stickerShape[a], LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, 0.5f, 8, 0, 8, 0));
            int finalA = a;
            stickerShape[a].setOnClickListener(v -> {
                for (int b = 0; b < 3; b++) {
                    stickerShape[b].setSelected(v == stickerShape[b], true);
                }
                ExteraConfig.setStickerShape(finalA);
                updateStickerPreview();
            });
        }
    }

    @Override
    public void invalidate() {
        super.invalidate();
        for (int a = 0; a < 3; a++) {
            stickerShape[a].invalidate();
        }
    }

    protected void updateStickerPreview() {
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(AndroidUtilities.dp(130), MeasureSpec.EXACTLY));
    }

    @Override
    public boolean isSameCell(@Nullable Object object) {
        if (this == object) return true;
        if (!(object instanceof StickerShapeCell other)) return false;
        return stickerShape == other.stickerShape;
    }

    private static class StickerShape extends FrameLayout {

        private final boolean isRounded;
        private final boolean isRoundedAsMsg;
        private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final Path messageShape = new Path();
        private final float[] radii = new float[8];
        private final Paint mockPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private ValueAnimator selectionAnimator;
        private float targetProgress;
        private final PreviewBackgroundDrawable backgroundDrawable = new PreviewBackgroundDrawable(10);
        private float progress;

        public StickerShape(Context context, boolean rounded, boolean roundedAsMsg) {
            super(context);
            setWillNotDraw(false);

            isRounded = rounded;
            isRoundedAsMsg = roundedAsMsg;

            textPaint.setTextSize(AndroidUtilities.dp(13));

            setSelected(!isRounded && !isRoundedAsMsg && ExteraConfig.getStickerShape() == 0 || isRounded && ExteraConfig.getStickerShape() == 1 || isRoundedAsMsg && ExteraConfig.getStickerShape() == 2, false);
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            backgroundDrawable.setBounds(0, 0, getMeasuredWidth(), AndroidUtilities.dp(80));
            backgroundDrawable.draw(canvas);

            String text = isRounded ? LocaleController.getString(R.string.StickerShapeRounded) : isRoundedAsMsg ? LocaleController.getString(R.string.StickerShapeRoundedMsg) : LocaleController.getString(R.string.Default);
            int width = (int) Math.ceil(textPaint.measureText(text));

            canvas.drawText(text, (getMeasuredWidth() - width) >> 1, AndroidUtilities.dp(102), textPaint);

            rect.set(AndroidUtilities.dp(10), AndroidUtilities.dp(10), getMeasuredWidth() - AndroidUtilities.dp(10), AndroidUtilities.dp(70));
            mockPaint.setColor(PreviewColors.getMockColor(false));
            if (!isRounded && !isRoundedAsMsg) {
                canvas.drawRoundRect(rect, AndroidUtilities.dp(0), AndroidUtilities.dp(0), mockPaint);
            } else if (isRounded) {
                canvas.drawRoundRect(rect, AndroidUtilities.dp(6), AndroidUtilities.dp(6), mockPaint);
            } else {
                int rad = AndroidUtilities.dp(SharedConfig.bubbleRadius);
                java.util.Arrays.fill(radii, 0, 6, rad);
                radii[6] = radii[7] = rad / 3;
                messageShape.rewind();
                messageShape.addRoundRect(rect, radii, Path.Direction.CW);
                canvas.drawPath(messageShape, mockPaint);
            }
        }

        private void setProgress(float progress) {
            this.progress = progress;

            textPaint.setColor(ColorUtils.blendARGB(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText), Theme.getColor(Theme.key_windowBackgroundWhiteValueText), progress));
            textPaint.setTypeface(progress >= 0.5f ? AndroidUtilities.bold() : AndroidUtilities.regular());
            backgroundDrawable.setSelectionProgress(progress);
            invalidate();
        }

        private void setSelected(boolean selected, boolean animate) {
            float to = selected ? 1 : 0;
            targetProgress = to;
            if (selectionAnimator != null) selectionAnimator.cancel();
            if (animate && isAttachedToWindow() && to != progress) {
                if (selectionAnimator == null) {
                    selectionAnimator = new ValueAnimator();
                    selectionAnimator.setDuration(250);
                    selectionAnimator.setInterpolator(Easings.easeInOutQuad);
                    selectionAnimator.addUpdateListener(animation -> setProgress((Float) animation.getAnimatedValue()));
                }
                selectionAnimator.setFloatValues(progress, to);
                selectionAnimator.start();
            } else {
                setProgress(to);
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            if (selectionAnimator != null && selectionAnimator.isStarted()) {
                selectionAnimator.cancel();
                setProgress(targetProgress);
            }
            super.onDetachedFromWindow();
        }
    }
}

package org.telegram.ui.Gifts;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.exteragram.messenger.maw.MawControlBadges;
import com.exteragram.messenger.maw.MawGiftTierDrawable;
import com.exteragram.messenger.maw.MawGiftTiers;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalRecyclerView;

/**
 * Gift card for a MawGram gift issued through the second API (MawGram Control).
 *
 * Shown as a separate gift in the profile's "Gifts" tab next to real Telegram gifts:
 * a themed card with a tier-coloured medal, the gift title and its tier / message.
 * Tapping it opens the gift details (see ProfileGiftsContainer).
 */
public class MawGiftCell extends FrameLayout {

    public final static int HEIGHT_DP = 176;

    private final GiftArtView artView;
    private final TextView titleView;
    private final TextView subtitleView;
    private final TextView messageView;

    public MawGiftCell(Context context, Theme.ResourcesProvider resourcesProvider) {
        super(context);

        ScaleStateListAnimator.apply(this, .04f, 1.5f);

        final FrameLayout card = new FrameLayout(context);
        final GiftSheet.CardBackground background = new GiftSheet.CardBackground(card, resourcesProvider, true);
        background.setRoundRadius(dp(14));
        card.setBackground(background);
        addView(card, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.FILL));

        artView = new GiftArtView(context);
        card.addView(artView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 96, Gravity.TOP, 10, 10, 10, 0));

        titleView = new TextView(context);
        titleView.setGravity(Gravity.CENTER);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        titleView.setTypeface(AndroidUtilities.bold());
        ThemeBind.textColor(titleView, Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
        card.addView(titleView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP, 6, 112, 6, 0));

        subtitleView = new TextView(context);
        subtitleView.setGravity(Gravity.CENTER);
        subtitleView.setSingleLine(true);
        subtitleView.setEllipsize(TextUtils.TruncateAt.END);
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        ThemeBind.textColor(subtitleView, Theme.key_windowBackgroundWhiteGrayText, resourcesProvider);
        card.addView(subtitleView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP, 8, 130, 8, 0));

        messageView = new TextView(context);
        messageView.setGravity(Gravity.CENTER);
        messageView.setSingleLine(true);
        messageView.setEllipsize(TextUtils.TruncateAt.END);
        messageView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
        ThemeBind.textColor(messageView, Theme.key_windowBackgroundWhiteGrayText, resourcesProvider);
        card.addView(messageView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP, 8, 146, 8, 0));
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int w = MeasureSpec.getSize(widthMeasureSpec);
        final int h = dp(HEIGHT_DP);
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)
        );
    }

    public void set(MawControlBadges.Badge badge) {
        if (badge == null) return;
        final String tier = badge.getTier();
        final String message = badge.getMessage();
        artView.set(tier);
        titleView.setText("Подарок");
        final String label = MawGiftTiers.shortTitle(tier);
        subtitleView.setText(label);
        if (TextUtils.isEmpty(message)) {
            messageView.setVisibility(GONE);
        } else {
            messageView.setVisibility(VISIBLE);
            messageView.setText(message);
        }
        setContentDescription(
            "Подарок MawGram, " + MawGiftTiers.title(tier) + (TextUtils.isEmpty(message) ? "" : ", " + message)
        );
    }

    /** Tier-coloured rounded panel with the gift medal. */
    private static class GiftArtView extends View {

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private Drawable medal;
        private int startColor = 0xFFF2F4F8;
        private int endColor = 0xFF9AA4B5;
        private int ribbonColor = 0xFF6E788A;

        GiftArtView(Context context) {
            super(context);
            textPaint.setColor(0xCCFFFFFF);
            textPaint.setTextSize(dp(10));
            textPaint.setTypeface(AndroidUtilities.bold());
            textPaint.setTextAlign(Paint.Align.CENTER);
        }

        void set(String tier) {
            startColor = MawGiftTiers.colorStart(tier);
            endColor = MawGiftTiers.colorEnd(tier);
            ribbonColor = MawGiftTiers.ribbon(tier);
            medal = new MawGiftTierDrawable(tier == null ? "silver" : tier, dp(68));
            invalidate();
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            final float w = getWidth();
            final float h = getHeight();
            if (w <= 0 || h <= 0) return;
            final float r = dp(12);
            rect.set(0, 0, w, h);

            paint.setShader(new LinearGradient(0, 0, w, h, startColor, endColor, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(rect, r, r, paint);
            paint.setShader(null);

            // Soft glow behind the medal.
            paint.setColor(0x33FFFFFF);
            canvas.drawCircle(w / 2f, h / 2f - dp(4), Math.min(w, h) * 0.36f, paint);
            // Thin highlight along the top edge.
            paint.setColor(0x40FFFFFF);
            rect.set(dp(10), dp(5), w - dp(10), dp(6));
            canvas.drawRoundRect(rect, dp(1), dp(1), paint);

            if (medal != null) {
                final int size = dp(68);
                final int left = (int) ((w - size) / 2f);
                final int top = (int) ((h - size) / 2f - dp(6));
                medal.setBounds(left, top, left + size, top + size);
                medal.draw(canvas);
            }

            // Small brand caption.
            canvas.drawText("MawGram", w / 2f, h - dp(9), textPaint);

            // Sparkles.
            paint.setColor(0xCCFFFFFF);
            canvas.drawCircle(w * 0.16f, h * 0.26f, dp(1.6f), paint);
            canvas.drawCircle(w * 0.83f, h * 0.32f, dp(1.2f), paint);
            canvas.drawCircle(w * 0.76f, h * 0.72f, dp(1.5f), paint);
        }
    }

    public static class Factory extends UItem.UItemFactory<MawGiftCell> {
        static {
            setup(new Factory());
        }

        @Override
        public MawGiftCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
            return new MawGiftCell(context, resourcesProvider);
        }

        @Override
        public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
            if (view instanceof MawGiftCell && item.object instanceof MawControlBadges.Badge) {
                ((MawGiftCell) view).set((MawControlBadges.Badge) item.object);
            }
        }

        @Override
        public boolean equals(UItem a, UItem b) {
            if (a.object instanceof MawControlBadges.Badge && b.object instanceof MawControlBadges.Badge) {
                final MawControlBadges.Badge ag = (MawControlBadges.Badge) a.object;
                final MawControlBadges.Badge bg = (MawControlBadges.Badge) b.object;
                return TextUtils.equals(ag.getTier(), bg.getTier())
                    && TextUtils.equals(ag.getMessage(), bg.getMessage())
                    && TextUtils.equals(ag.getIssuedAt(), bg.getIssuedAt());
            }
            return false;
        }

        public static UItem asMawGift(MawControlBadges.Badge badge) {
            final UItem item = UItem.ofFactory(Factory.class).setSpanCount(1);
            item.object = badge;
            return item;
        }
    }
}

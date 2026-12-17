package org.telegram.ui.Gifts;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;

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

import java.nio.ByteBuffer;

/**
 * Gift card for a MawGram gift issued through the second API (MawGram Control).
 *
 * Shown as a separate gift in the profile's "Gifts" tab next to real Telegram gifts.
 * Everything visual is server-driven: the catalog provides the tier name, accent colours
 * and the art/animation URLs (see MawControlBadges / GET /v1/client/gifts/catalog); the
 * PNG art (and animation, when the tier has one) is downloaded from the same API through
 * the proxy-only client. Local vector medal is only a placeholder until art arrives.
 */
public class MawGiftCell extends FrameLayout {

    public final static int HEIGHT_DP = 176;

    private final GiftArtView artView;
    private final TextView titleView;
    private final TextView subtitleView;
    private final TextView messageView;

    private MawControlBadges.Badge lastBadge;
    private final Runnable mediaListener = () -> {
        if (lastBadge != null) {
            set(lastBadge);
        }
    };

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
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        MawControlBadges.addListener(mediaListener);
        if (lastBadge != null) {
            artView.set(lastBadge.getTier());
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        MawControlBadges.removeListener(mediaListener);
        artView.stopAnimation();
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
        lastBadge = badge;
        final String tier = badge.getTier();
        final String message = badge.getMessage();
        final String name = MawControlBadges.giftName(tier);
        artView.set(tier);
        titleView.setText(name);
        String sub = "Подарок MawGram";
        if (badge.getNumber() > 0) {
            sub += " · №" + badge.getNumber();
        }
        subtitleView.setText(sub);
        if (TextUtils.isEmpty(message)) {
            messageView.setVisibility(GONE);
        } else {
            messageView.setVisibility(VISIBLE);
            messageView.setText(message);
        }
        setContentDescription(
            name + (badge.getNumber() > 0 ? " №" + badge.getNumber() : "")
                + (TextUtils.isEmpty(message) ? "" : ", " + message)
        );
    }

    /** Tier-coloured rounded panel with the server-provided gift art (or a local placeholder). */
    private static class GiftArtView extends View {

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final Rect srcRect = new Rect();
        private final Rect dstRect = new Rect();
        private Drawable medal;
        private Bitmap bitmap;
        private Drawable animDrawable;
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
            final String t = tier == null ? "silver" : tier;
            startColor = MawControlBadges.giftColor(t, false);
            endColor = MawControlBadges.giftColor(t, true);
            ribbonColor = MawGiftTiers.ribbon(t);
            medal = new MawGiftTierDrawable(t, dp(68));
            MawControlBadges.ensureGiftMedia(t);
            bitmap = null;
            animDrawable = null;

            final byte[] anim = MawControlBadges.giftAnimation(t);
            if (anim != null && anim.length > 0 && Build.VERSION.SDK_INT >= 28) {
                Drawable d = decodeAnimation(anim);
                if (d != null) {
                    animDrawable = d;
                    startAnimation();
                }
            }
            if (animDrawable == null) {
                final byte[] img = MawControlBadges.giftImage(t);
                if (img != null && img.length > 0) {
                    try {
                        bitmap = BitmapFactory.decodeByteArray(img, 0, img.length);
                    } catch (Throwable ignored) {
                        bitmap = null;
                    }
                }
            }
            invalidate();
        }

        @RequiresApi(28)
        private static Drawable decodeAnimation(byte[] bytes) {
            try {
                final ImageDecoder.Source source = ImageDecoder.createSource(ByteBuffer.wrap(bytes));
                final Drawable d = ImageDecoder.decodeDrawable(source);
                if (d instanceof AnimatedImageDrawable) {
                    ((AnimatedImageDrawable) d).setRepeatCount(AnimatedImageDrawable.REPEAT_INFINITE);
                    return d;
                }
                return d;
            } catch (Throwable t) {
                return null;
            }
        }

        private void startAnimation() {
            if (animDrawable instanceof android.graphics.drawable.Animatable) {
                try {
                    ((android.graphics.drawable.Animatable) animDrawable).start();
                } catch (Throwable ignored) {
                }
            }
        }

        void stopAnimation() {
            if (animDrawable instanceof android.graphics.drawable.Animatable) {
                try {
                    ((android.graphics.drawable.Animatable) animDrawable).stop();
                } catch (Throwable ignored) {
                }
            }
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

            // Soft glow behind the art.
            paint.setColor(0x33FFFFFF);
            canvas.drawCircle(w / 2f, h / 2f - dp(2), Math.min(w, h) * 0.36f, paint);
            // Thin highlight along the top edge.
            paint.setColor(0x40FFFFFF);
            rect.set(dp(10), dp(5), w - dp(10), dp(6));
            canvas.drawRoundRect(rect, dp(1), dp(1), paint);

            if (animDrawable != null) {
                final int size = (int) (h * 0.84f);
                final int left = (int) ((w - size) / 2f);
                final int top = (int) ((h - size) / 2f - dp(3));
                animDrawable.setBounds(left, top, left + size, top + size);
                animDrawable.draw(canvas);
                startAnimation();
            } else if (bitmap != null) {
                final float size = h * 0.84f;
                final float left = (w - size) / 2f;
                final float top = (h - size) / 2f - dp(3);
                dstRect.set((int) left, (int) top, (int) (left + size), (int) (top + size));
                srcRect.set(0, 0, bitmap.getWidth(), bitmap.getHeight());
                canvas.drawBitmap(bitmap, srcRect, dstRect, null);
            } else {
                // Local placeholder until the server art is downloaded.
                if (medal != null) {
                    final int size = dp(68);
                    final int left = (int) ((w - size) / 2f);
                    final int top = (int) ((h - size) / 2f - dp(6));
                    medal.setBounds(left, top, left + size, top + size);
                    medal.draw(canvas);
                }
                paint.setColor(0xCCFFFFFF);
                canvas.drawCircle(w * 0.16f, h * 0.26f, dp(1.6f), paint);
                canvas.drawCircle(w * 0.83f, h * 0.32f, dp(1.2f), paint);
                canvas.drawCircle(w * 0.76f, h * 0.72f, dp(1.5f), paint);
            }

            // Small brand caption.
            canvas.drawText("MawGram", w / 2f, h - dp(9), textPaint);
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
                    && TextUtils.equals(ag.getIssuedAt(), bg.getIssuedAt())
                    && ag.getNumber() == bg.getNumber();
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

package org.telegram.ui.Gifts;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.Animatable;
import android.widget.ImageView;
import android.widget.LinearLayout;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserObject;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import java.util.Locale;
import static org.telegram.messenger.LocaleController.getString;
import com.exteragram.messenger.maw.MawGiftApi;
import com.exteragram.messenger.maw.MawMotion;
import com.exteragram.messenger.maw.MawProfileGift;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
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

/** Control gifts stay in the regular grid; Desktop supporter gifts use a dedicated full row. */
public class MawGiftCell extends FrameLayout {

    public final static int HEIGHT_DP = 176;

    private final GiftArtView artView;
    private final TextView titleView;
    private final TextView subtitleView;
    private final TextView messageView;

    private MawProfileGift lastBadge;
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
            artView.set(lastBadge);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        MawControlBadges.removeListener(mediaListener);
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

    private static String serial(MawProfileGift gift) {
        return gift.getNumber() > 0 ? String.format(Locale.US, " · #%04d", gift.getNumber()) : "";
    }

    public void set(MawProfileGift gift) {
        lastBadge = gift;
        artView.set(gift);
        titleView.setText(MawControlBadges.giftName(gift.getTier()));
        subtitleView.setText(getString(R.string.MawGiftTitle) + serial(gift));
        messageView.setVisibility(TextUtils.isEmpty(gift.getMessage()) ? GONE : VISIBLE);
        messageView.setText(gift.getMessage());
        setContentDescription(MawControlBadges.giftName(gift.getTier()) + serial(gift) + " " + gift.getMessage());
    }

    private static String peerName(int account, long id) {
        final TLRPC.User user = MessagesController.getInstance(account).getUser(id);
        return user == null ? Long.toString(id) : UserObject.getUserName(user);
    }

    public static void showDetails(Context context, int account, MawProfileGift gift, Theme.ResourcesProvider provider) {
        if (gift.getSupporter() != null) {
            MawSupporterGiftDialog.show(context, account, gift.getSupporter(), provider);
            return;
        }
        final LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(22), 0, dp(22), dp(8));
        final GiftArtView art = new GiftArtView(context);
        art.set(gift);
        content.addView(art, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 174));
        final TextView name = new TextView(context);
        name.setText(MawControlBadges.giftName(gift.getTier()) + serial(gift));
        name.setGravity(Gravity.CENTER);
        name.setTypeface(AndroidUtilities.bold());
        name.setTextSize(17);
        ThemeBind.textColor(name, Theme.key_dialogTextBlack, provider);
        content.addView(name, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 14, 0, 10));

        final String date = gift.getControlDate();
        final StringBuilder text = new StringBuilder(gift.getMessage());
        if (text.length() > 0) text.append("\n\n");
        text.append(LocaleController.formatString(R.string.MawGiftRecipient, peerName(account, gift.getRecipientId())));
        if (!date.isEmpty()) {
            final int t = date.indexOf('T');
            text.append("\n").append(LocaleController.formatString(R.string.MawGiftDate, t > 0 ? date.substring(0, t) : date));
        }
        final TextView details = new TextView(context);
        details.setText(text);
        details.setTextSize(15);
        details.setGravity(Gravity.CENTER);
        details.setTextIsSelectable(true);
        ThemeBind.textColor(details, Theme.key_dialogTextBlack, provider);
        content.addView(details, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        new AlertDialog.Builder(context, provider)
            .setTitle(getString(R.string.MawGiftTitle))
            .setView(content).setPositiveButton(getString(R.string.Done), null).show();
    }

    private static final class GiftArtView extends ImageView {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private int[] colors;
        private LinearGradient background;
        private int generation;
        private boolean animate;
        private int mediaVersion = -1;
        private String tier;

        GiftArtView(Context context) {
            super(context);
            setScaleType(ScaleType.FIT_CENTER);
            setPadding(dp(6), dp(6), dp(6), dp(6));
        }

        void set(MawProfileGift gift) {
            final String t = gift.getTier();
            final int version = MawControlBadges.mediaVersion();
            if (t.equals(tier) && mediaVersion == version) return;
            tier = t;
            mediaVersion = version;
            final int token = ++generation;
            if (getDrawable() instanceof Animatable old) old.stop();
            colors = new int[]{MawControlBadges.giftColor(t, false), MawControlBadges.giftColor(t, true)};
            updateGradients();
            MawControlBadges.ensureGiftMedia(t);
            setImageDrawable(new MawGiftTierDrawable(t, dp(68)));
            final byte[] animation = MawControlBadges.giftAnimation(t);
            final byte[] image = MawControlBadges.giftImage(t);
            if (animation == null && image == null) return;
            Utilities.globalQueue.postRunnable(() -> {
                final Drawable decoded = animation != null && Build.VERSION.SDK_INT >= 28 ? decodeAnimation(animation) : null;
                final Bitmap bitmap = decoded == null && image != null
                    ? MawGiftApi.INSTANCE.decodeBoundedBitmap(image, 160) : null;
                AndroidUtilities.runOnUIThread(() -> {
                    if (generation != token) return;
                    if (decoded != null) setImageDrawable(decoded);
                    else if (bitmap != null) setImageBitmap(bitmap);
                    updatePlayback();
                });
            });
        }

        @RequiresApi(28)
        private static Drawable decodeAnimation(byte[] bytes) {
            try {
                return ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(bytes)), (decoder, info, source) -> {
                    int size = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                    if (size <= 0 || size > MawGiftApi.MAX_IMAGE_DIM) throw new IllegalArgumentException();
                    decoder.setTargetSampleSize(Math.max(1, (size + 383) / 384));
                });
            } catch (Exception ignored) {
                return null;
            }
        }

        private void updatePlayback() {
            animate = isAttachedToWindow() && isShown() && hasWindowFocus() && getWindowVisibility() == VISIBLE
                && MawMotion.enabled() && !MawMotion.systemReducedMotion();
            if (getDrawable() instanceof Animatable) {
                Animatable animation = (Animatable) getDrawable();
                if (animate) animation.start();
                else animation.stop();
            }
            if (animate) invalidate();
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            updatePlayback();
        }

        @Override protected void onVisibilityChanged(@NonNull View changedView, int visibility) {
            super.onVisibilityChanged(changedView, visibility);
            updatePlayback();
        }

        @Override protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            updatePlayback();
        }

        @Override public void onWindowFocusChanged(boolean focused) {
            super.onWindowFocusChanged(focused);
            updatePlayback();
        }

        @Override protected void onDetachedFromWindow() {
            animate = false;
            if (getDrawable() instanceof Animatable) ((Animatable) getDrawable()).stop();
            super.onDetachedFromWindow();
        }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            super.onSizeChanged(w, h, oldW, oldH);
            rect.set(0, 0, w, h);
            updateGradients();
        }

        private void updateGradients() {
            background = null;
            if (colors == null || rect.isEmpty()) return;
            final float w = rect.width(), h = rect.height();
            background = new LinearGradient(0, 0, w, h, colors, null, Shader.TileMode.CLAMP);
        }

        @Override protected void onDraw(@NonNull Canvas canvas) {
            if (background == null) return;
            final int r = dp(14);
            paint.setShader(background);
            canvas.drawRoundRect(rect, r, r, paint);
            super.onDraw(canvas);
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
            if (view instanceof MawGiftCell && item.object instanceof MawProfileGift) {
                ((MawGiftCell) view).set((MawProfileGift) item.object);
            }
        }

        @Override
        public boolean equals(UItem a, UItem b) {
            return a.object instanceof MawProfileGift && a.object.equals(b.object);
        }

        public static UItem asMawGift(MawProfileGift badge) {
            if (badge.getSupporter() != null) return MawSupporterGiftCard.Factory.asCard(badge);
            final UItem item = UItem.ofFactory(Factory.class).setSpanCount(1);
            item.object = badge;
            return item;
        }
    }
}

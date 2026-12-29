package org.telegram.ui.Gifts;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;
import com.exteragram.messenger.maw.MawKomaru;
import com.exteragram.messenger.maw.MawStreamer;
import com.exteragram.messenger.maw.MawSupporterGift;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ContactsController;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;

import java.lang.ref.WeakReference;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public final class MawSupporterGiftDialog {
    private static final int MATCH = LayoutHelper.MATCH_PARENT, WRAP = LayoutHelper.WRAP_CONTENT;

    private static TextView text(Context context, CharSequence content, int size, int color, boolean bold) {
        TextView view = new TextView(context);
        view.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size);
        view.setGravity(Gravity.CENTER);
        view.setTextColor(color);
        if (bold) view.setTypeface(AndroidUtilities.bold());
        view.setText(content);
        return view;
    }

    public static AlertDialog show(Context context, int account, MawSupporterGift gift, Theme.ResourcesProvider provider) {
        final String number = String.format(Locale.US, "#%04d", gift.getNumber());
        final MawKomaru palette = MawKomaru.of(gift.getTier());
        final int ink = Theme.getColor(Theme.key_dialogTextBlack, provider);
        final int surface = Theme.getColor(Theme.key_dialogBackground, provider);
        final LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(new MawGiftMedallion(context, gift.getTier(), surface), LayoutHelper.createLinear(MATCH, 202));
        content.addView(text(context, getString(palette.title), 19, ink, true), LayoutHelper.createLinear(MATCH, WRAP, 12, 0, 12, 3));
        int accent = palette.accent;
        final int opaqueSurface = ColorUtils.setAlphaComponent(surface, 255);
        for (int i = 0; i < 8 && ColorUtils.calculateContrast(accent, opaqueSurface) < 4.5; i++) {
            accent = ColorUtils.blendARGB(accent, ink, .23f);
        }
        content.addView(text(context, LocaleController.formatString(R.string.MawGiftCollectible, number),
                12, accent, true), LayoutHelper.createLinear(MATCH, WRAP, 8, 0, 8, 0));
        final TextView message = text(context,
                TextUtils.isEmpty(gift.getMessage()) ? getString(R.string.MawGiftThanks) : gift.getMessage(), 16, ink, false);
        message.setTextIsSelectable(true);
        content.addView(message, LayoutHelper.createLinear(MATCH, WRAP, 22, 20, 22, 14));

        final LinearLayout info = new LinearLayout(context);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(dp(14), dp(8), dp(14), dp(8));
        info.setBackground(Theme.createRoundRectDrawable(dp(16), ColorUtils.setAlphaComponent(ink, 16)));
        content.addView(info, LayoutHelper.createLinear(MATCH, WRAP, 18, 0, 18, 10));
        setPeer(row(info, R.string.MawGiftSenderLabel, ink), account, gift.getIssuerId());
        setPeer(row(info, R.string.MawGiftRecipientLabel, ink), account, gift.getRecipientId());
        if (gift.getIssuedAt() > 0) {
            row(info, R.string.MawGiftIssuedLabel, ink).setText(new SimpleDateFormat("dd.MM.yyyy · HH:mm",
                    Locale.US).format(new Date(gift.getIssuedAt() * 1000L)));
        }
        row(info, R.string.MawGiftNumberLabel, ink).setText(number);
        return new AlertDialog.Builder(context, provider)
                .setTitle(getString(R.string.MawGiftTitle))
                .setView(content).setPositiveButton(getString(R.string.Done), null).show();
    }

    private static TextView row(LinearLayout info, int key, int ink) {
        Context context = info.getContext();
        if (info.getChildCount() > 0) {
            View divider = new View(context);
            divider.setBackgroundColor(ColorUtils.setAlphaComponent(ink, 16));
            info.addView(divider, new LinearLayout.LayoutParams(MATCH, Math.max(1, dp(.5f))));
        }
        LinearLayout line = new LinearLayout(context);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setMinimumHeight(dp(34));
        line.setLayoutDirection(LocaleController.isRTL ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        TextView label = text(context, getString(key), 13, ColorUtils.setAlphaComponent(ink, 175), false);
        label.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        TextView value = text(context, "", 13, ink, true);
        value.setSingleLine();
        value.setEllipsize(TextUtils.TruncateAt.END);
        value.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        if (android.os.Build.VERSION.SDK_INT >= 26 && key == R.string.MawGiftIssuedLabel) {
            value.setAutoSizeTextTypeUniformWithConfiguration(9, 13, 1, TypedValue.COMPLEX_UNIT_DIP);
        }
        line.addView(label, new LinearLayout.LayoutParams(0, WRAP, .42f));
        line.addView(value, new LinearLayout.LayoutParams(0, dp(33), .58f));
        info.addView(line, LayoutHelper.createLinear(MATCH, WRAP));
        return value;
    }

    private static String name(TLRPC.User user, long id) {
        if (user != null && !UserObject.isDeleted(user)) {
            String name = ContactsController.formatName(user.first_name, user.last_name).trim();
            if (!TextUtils.isEmpty(name)) return AndroidUtilities.removeRTL(name);
            String username = UserObject.getPublicUsername(user);
            if (!TextUtils.isEmpty(username)) return "@" + username;
        }
        return "ID " + id;
    }

    private static boolean hide(int account, long id) {
        return MawStreamer.active() && (MawStreamer.forPeer(id, MawStreamer.ChatType.PRIVATE).getName()
                || id == UserConfig.getInstance(account).getClientUserId() && MawStreamer.hideSelfName());
    }

    private static void setPeer(TextView label, int account, long id) {
        if (id == 0 || hide(account, id)) {
            label.setText(id == 0 ? getString(R.string.MawGiftTeam) : MawStreamer.placeholderName());
            return;
        }
        TLRPC.User peer = MessagesController.getInstance(account).getUser(id);
        label.setText(name(peer, id));
        if (peer != null) return;
        final long owner = UserConfig.getInstance(account).getClientUserId();
        final WeakReference<TextView> target = new WeakReference<>(label);
        final MessagesStorage storage = MessagesStorage.getInstance(account);
        storage.getStorageQueue().postRunnable(() -> {
            final TLRPC.User loaded = storage.getUser(id);
            if (loaded == null) return;
            AndroidUtilities.runOnUIThread(() -> {
                final TextView view = target.get();
                if (view != null && view.isAttachedToWindow() && owner == UserConfig.getInstance(account).getClientUserId()) {
                    view.setText(hide(account, id) ? MawStreamer.placeholderName() : name(loaded, id));
                }
            });
        });
    }

    private MawSupporterGiftDialog() {}
}

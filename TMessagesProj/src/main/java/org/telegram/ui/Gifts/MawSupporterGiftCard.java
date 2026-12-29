package org.telegram.ui.Gifts;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

import com.exteragram.messenger.maw.MawGiftStore;
import com.exteragram.messenger.maw.MawKomaru;
import com.exteragram.messenger.maw.MawMotion;
import com.exteragram.messenger.maw.MawProfileGift;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalRecyclerView;

import java.util.Locale;

/** Desktop's supporter card is a separate row above the ordinary gift grid. */
public final class MawSupporterGiftCard extends View {
    private static final String HEADING = "MAWGRAM SUPPORTER GIFT";
    private static final String TITLE = "MawGram Supporter Gift";
    private static final float[] STARS = {.52f, .19f, .61f, .76f, .84f, .31f};
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final TextPaint caps = label(11, true, .08f);
    private final TextPaint title = label(21, true, 0);
    private final TextPaint note = label(13, false, 0);
    private final TextPaint serialPaint = label(16, true, 0);
    private final TextPaint tierPaint = label(10, true, .09f);
    private final RectF card = new RectF(), icon = new RectF(), art = new RectF(), pill = new RectF();
    private final Matrix matrix = new Matrix();
    private final Path clip = new Path();
    private LinearGradient base, scrim, sheen;
    private RadialGradient halo;
    private float unit, textX, band;
    private String serial, message, noteText;
    private MawProfileGift gift;
    private MawKomaru tier;
    private boolean animating;
    private long start;

    public MawSupporterGiftCard(Context context) {
        super(context);
        ScaleStateListAnimator.apply(this, .025f, 1.5f);
        serialPaint.setTextAlign(Paint.Align.CENTER);
        tierPaint.setTextAlign(Paint.Align.CENTER);
        note.setColor(0xECFFFFFF);
        tierPaint.setColor(0xDEFFFFFF);
        serialPaint.setColor(0xFFFFF8E0);
    }

    private static TextPaint label(int size, boolean bold, float spacing) {
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        p.setColor(0xFFFFFFFF);
        if (bold) p.setTypeface(AndroidUtilities.bold());
        p.setLetterSpacing(spacing);
        p.setTextSize(size);
        return p;
    }

    public void set(MawProfileGift value) {
        if (value.equals(gift)) {
            invalidate();
            return;
        }
        gift = value;
        tier = MawKomaru.of(value.getTier());
        serial = String.format(Locale.US, "#%04d", value.getNumber());
        message = TextUtils.isEmpty(value.getMessage()) ? getString(R.string.MawGiftKomaruNote) : value.getMessage();
        setContentDescription(getString(tier.title) + " · " + serial + ". " + message);
        prepare();
        invalidate();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), resolveSize(dp(130), heightSpec));
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        prepare();
    }

    private static void fit(TextPaint paint, String value, float size, float room) {
        paint.setTextSize(size);
        float width = paint.measureText(value);
        if (width > room) paint.setTextSize(size * room / width);
    }

    private void prepare() {
        if (gift == null || getWidth() <= dp(8) || getHeight() <= dp(12)) return;
        unit = Math.min(AndroidUtilities.density, Math.min((getWidth() - dp(8)) / 310f, (getHeight() - dp(12)) / 118f));
        float w = (getWidth() - dp(8)) / unit;
        float scale = Math.min(1f, w / 460f);
        card.set(1, 1, w - 1, 117);
        clip.rewind();
        clip.addRoundRect(card, 22, 22, Path.Direction.CW);
        float edge = scale * 17, side = Math.max(48, 62 * scale);
        icon.set(edge, 59 - side / 2, edge + side, 59 + side / 2);
        art.set(icon);
        art.inset(3, 3);
        textX = icon.right + 15 * scale;
        float right = w - edge, width = Math.max(54, 68 * scale);
        pill.set(right - width, 26, right, 59);
        float room = pill.left - textX - 9 * scale;
        fit(caps, HEADING, Math.max(9, 11 * scale), room);
        fit(title, TITLE, 21 * scale, room);
        fit(serialPaint, serial, Math.max(13, 16 * scale), width - 9);
        fit(tierPaint, tier.name(), 10, width);
        note.setTextSize(Math.max(12, 13 * scale));
        noteText = TextUtils.ellipsize(message, note, room, TextUtils.TruncateAt.END).toString();
        base = new LinearGradient(0, 0, w, 118, tier.card, new float[]{0, .52f, 1}, Shader.TileMode.CLAMP);
        halo = new RadialGradient(w * .72f, 12, w * .7f, 0x2EFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP);
        scrim = new LinearGradient(textX - 18, 0, w, 0,
                new int[]{0x00070914, 0x76070914, 0x9C070914, 0xA8070914},
                new float[]{0, .28f, .7f, 1}, Shader.TileMode.CLAMP);
        band = Math.max(110, w * .46f);
        sheen = new LinearGradient(0, 0, band, 118,
                new int[]{0x00FFFFFF, 0x16FFCF8C, 0x3AFFFFFF, 0x1896E0FF, 0x00FFFFFF},
                new float[]{0, .28f, .5f, .72f, 1}, Shader.TileMode.CLAMP);
    }

    private void updatePlayback() {
        animating = isAttachedToWindow() && isShown() && hasWindowFocus() && getWindowVisibility() == VISIBLE
                && MawMotion.enabled() && !MawMotion.systemReducedMotion();
        if (animating) invalidate();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        start = SystemClock.uptimeMillis();
        updatePlayback();
    }

    @Override protected void onDetachedFromWindow() {
        animating = false;
        super.onDetachedFromWindow();
    }

    @Override protected void onVisibilityChanged(View view, int visibility) {
        super.onVisibilityChanged(view, visibility);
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

    private void fill(Canvas canvas, Shader shader) {
        paint.setColor(0xFFFFFFFF);
        paint.setShader(shader);
        canvas.drawRect(card, paint);
        paint.setShader(null);
    }

    private static float baseline(Paint paint, float center) {
        return center - (paint.ascent() + paint.descent()) * .5f;
    }

    @Override protected void onDraw(Canvas canvas) {
        if (base == null || unit <= 0) return;
        canvas.save();
        canvas.translate(dp(4), (getHeight() - 118 * unit) / 2);
        canvas.scale(unit, unit);
        canvas.save();
        canvas.clipPath(clip);
        final float w = card.right + 1;
        fill(canvas, base);
        fill(canvas, halo);
        paint.setColor(0x1EFFFFFF);
        canvas.drawCircle(w - 54, 22, 56, paint);
        paint.setColor(0x16FFFFFF);
        canvas.drawCircle(w - 6, 120, 78, paint);
        fill(canvas, scrim);
        final float phase = animating ? (SystemClock.uptimeMillis() - start) % 4200 / 4200f : 0;
        if (animating) {
            matrix.setTranslate(-band + (w + 2 * band) * phase, 0);
            sheen.setLocalMatrix(matrix);
            fill(canvas, sheen);
            postInvalidateDelayed(40);
        }
        for (int i = 0; i < STARS.length; i += 2) {
            paint.setColor(0x00FFFFFF | ((99 + (int) (36 * Math.sin(phase * 2 * Math.PI + i * 1.05))) << 24));
            canvas.drawCircle(w * STARS[i], 118 * STARS[i + 1], 1.8f, paint);
        }
        if (isHovered() || isPressed()) canvas.drawColor(isPressed() ? 0x16FFFFFF : 0x0EFFFFFF);
        canvas.restore();
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.2f);
        paint.setColor(isHovered() ? 0x60FFFFFF : 0x3AFFFFFF);
        canvas.drawPath(clip, paint);
        paint.setColor(0x30FFFFFF);
        canvas.drawRoundRect(icon, 19, 19, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x1EFFFFFF);
        canvas.drawRoundRect(icon, 19, 19, paint);
        final Bitmap artwork = MawGiftStore.artwork(gift.getTier());
        paint.setColor(0xFFFFFFFF);
        if (artwork != null) canvas.drawBitmap(artwork, null, art, paint);
        canvas.drawText(HEADING, textX, baseline(caps, 21), caps);
        title.setColor(0x60000000);
        canvas.drawText(TITLE, textX, baseline(title, 51), title);
        title.setColor(0xFFFFFFFF);
        canvas.drawText(TITLE, textX, baseline(title, 50), title);
        canvas.drawText(noteText, textX, baseline(note, 83), note);
        paint.setColor(0xA8080A16);
        canvas.drawRoundRect(pill, 16.5f, 16.5f, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(0xCCFFEBBE);
        canvas.drawRoundRect(pill, 16.5f, 16.5f, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawText(serial, pill.centerX(), baseline(serialPaint, pill.centerY()), serialPaint);
        canvas.drawText(tier.name(), pill.centerX(), baseline(tierPaint, 79), tierPaint);
        canvas.restore();
    }

    public static class Factory extends UItem.UItemFactory<MawSupporterGiftCard> {
        static { setup(new Factory()); }

        @Override public MawSupporterGiftCard createView(Context context, RecyclerListView list, int account,
                int guid, Theme.ResourcesProvider provider) {
            return new MawSupporterGiftCard(context);
        }

        @Override public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter,
                UniversalRecyclerView list) {
            ((MawSupporterGiftCard) view).set((MawProfileGift) item.object);
        }

        @Override public boolean equals(UItem a, UItem b) {
            return a.object instanceof MawProfileGift && a.object.equals(b.object);
        }

        static UItem asCard(MawProfileGift gift) {
            final UItem item = UItem.ofFactory(Factory.class);
            item.object = gift;
            return item;
        }
    }
}

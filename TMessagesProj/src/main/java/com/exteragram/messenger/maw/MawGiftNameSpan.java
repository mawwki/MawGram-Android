package com.exteragram.messenger.maw;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.ReplacementSpan;

/** Layout-only adornment for author lines. Does not change messages or Telegram entities. */
public final class MawGiftNameSpan extends ReplacementSpan {
    private final Drawable icons;
    private final int width;
    private final boolean before;

    private MawGiftNameSpan(MawGiftBinding target, boolean before) {
        this.before = before;
        icons = before ? target.leading() : target.drawable();
        width = before ? target.leadingWidth() : target.width();
    }

    public static CharSequence fit(CharSequence name, TextPaint paint, int available, MawGiftBinding target) {
        int extra = target == null ? 0 : target.totalWidth();
        if (extra == 0 || TextUtils.isEmpty(name) || available < extra) {
            return TextUtils.ellipsize(name, paint, Math.max(0, available), TextUtils.TruncateAt.END);
        }
        CharSequence label = TextUtils.ellipsize(name, paint, available - extra, TextUtils.TruncateAt.END);
        return append(new SpannableStringBuilder(label), target);
    }

    public static SpannableStringBuilder append(SpannableStringBuilder name, MawGiftBinding target) {
        if (target == null || target.drawable() == null) return name;
        int at = name.length();
        name.append('\u200A');
        mark(name, at, target);
        prepend(name, 0, target);
        return name;
    }

    public static void mark(SpannableStringBuilder name, int at, MawGiftBinding target) {
        name.setSpan(new MawGiftNameSpan(target, false), at, at + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    public static void prepend(SpannableStringBuilder name, int at, MawGiftBinding target) {
        if (target == null || target.leading() == null) return;
        name.insert(at, "\u200A");
        name.setSpan(new MawGiftNameSpan(target, true), at, at + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    @Override public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
        return width;
    }

    @Override public void draw(Canvas canvas, CharSequence text, int start, int end, float x,
            int top, int y, int bottom, Paint paint) {
        int left = Math.round(x) + (before ? 0 : width - icons.getIntrinsicWidth());
        int inset = (bottom + top - icons.getIntrinsicHeight()) / 2;
        icons.setBounds(left, inset, left + icons.getIntrinsicWidth(), inset + icons.getIntrinsicHeight());
        icons.setAlpha(paint.getAlpha());
        icons.draw(canvas);
    }
}

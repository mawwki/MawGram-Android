package com.exteragram.messenger.maw;

import android.text.Spannable;
import android.text.Spanned;
import android.text.Editable;
import android.text.SpannableStringBuilder;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Shader;
import android.os.SystemClock;
import android.text.SpannableString;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.MetricAffectingSpan;
import android.text.style.ClickableSpan;
import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.Emoji;
import org.telegram.ui.Components.AlertsCreator;
import org.telegram.ui.Components.AnimatedEmojiSpan;
import org.telegram.ui.Components.URLSpanReplacement;

import org.telegram.messenger.BuildVars;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;

/** Bridge between Telegram entities and the desktop MargeletMarkup text format. */
public final class MawMargy {
    public static final int GRADIENT = MargyMarkup.GRADIENT;

    public static CharSequence encode(CharSequence text, ArrayList<TLRPC.MessageEntity> entities) {
        if (BuildVars.IS_LITE_VERSION || TextUtils.indexOf(text, '[') < 0 || !MawConfig.boolValue("margy_markup")) return text;
        ArrayList<TLRPC.MessageEntity> syntaxUrls = new ArrayList<>();
        MargyMarkup.Encoded result = MargyMarkup.encode(text, (start, end) -> {
            for (TLRPC.MessageEntity entity : entities) {
                int left = entity.offset, right = left + entity.length;
                if (left >= end || right <= start) continue;
                // Linkify sometimes creates a URL entity inside a typed [button=...] tag.
                // Never remove native TextUrl entities or links outside the syntax.
                if (entity instanceof TLRPC.TL_messageEntityUrl && left >= start + 8 && right < end &&
                        TextUtils.indexOf(text, "[button=", start, end) == start) {
                    syntaxUrls.add(entity);
                    continue;
                }
                if (left > start || right < end || entity instanceof TLRPC.TL_messageEntityCode ||
                        entity instanceof TLRPC.TL_messageEntityPre || entity instanceof TLRPC.TL_messageEntityUrl ||
                        entity instanceof TLRPC.TL_messageEntityTextUrl || entity instanceof TLRPC.TL_messageEntityTonAddress) {
                    return true;
                }
            }
            return false;
        });
        if (result == null || result.text.length() > 4096) return text;
        for (TLRPC.MessageEntity entity : entities) {
            if (entity.offset < 0 || entity.length <= 0 || entity.offset > text.length() - entity.length) return text;
        }
        for (TLRPC.MessageEntity entity : entities) {
            int end = result.offsets[entity.offset + entity.length];
            entity.offset = result.offsets[entity.offset];
            entity.length = end - entity.offset;
        }
        for (TLRPC.MessageEntity entity : syntaxUrls) {
            if (entity.length == 0) entities.remove(entity);
        }
        return result.text;
    }

    public static CharSequence render(CharSequence text) {
        if (BuildVars.IS_LITE_VERSION || text == null || TextUtils.indexOf(text, MargyMarkup.OPEN) < 0) return text;
        Spannable out = text instanceof Spannable ? (Spannable) text : new SpannableString(text);
        for (Effect span : out.getSpans(0, out.length(), Effect.class)) out.removeSpan(span);
        for (Button span : out.getSpans(0, out.length(), Button.class)) out.removeSpan(span);
        for (DocumentEmoji span : out.getSpans(0, out.length(), DocumentEmoji.class)) out.removeSpan(span);
        if (!MawConfig.boolValue("margy_markup")) return text;
        ArrayList<MargyMarkup.Run> runs = MargyMarkup.decode(text);
        if (runs == null) return text;
        for (MargyMarkup.Run run : runs) {
            if (run.kind == 2) {
                out.setSpan(colorEffect(run.value), run.start, run.end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (run.kind == 3) {
                if (MargyMarkup.validLink(run.payload) &&
                        out.getSpans(run.start, run.end, ClickableSpan.class).length == 0) {
                    out.setSpan(new Button(run.payload, run.value), run.start, run.end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            } else if (run.kind == 4) {
                if (MargyMarkup.validDocument(run.payload) && run.end - run.start <= 32 &&
                        Emoji.isValidEmoji(text.subSequence(run.start, run.end).toString()) &&
                        out.getSpans(run.start, run.end, AnimatedEmojiSpan.class).length == 0) {
                    out.setSpan(new DocumentEmoji(Long.parseLong(run.payload)), run.start, run.end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            } else {
                out.setSpan(new Effect(run.kind, run.value, run.percent), run.start, run.end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return out;
    }

    private static final class DocumentEmoji extends AnimatedEmojiSpan {
        DocumentEmoji(long documentId) { super(documentId, null); }
    }

    // Telegram's text URL handler shows the actual destination before opening it.
    // No browser or intent is invoked while parsing/rendering a message.
    private static final class Button extends URLSpanReplacement {
        private static final int[] COLORS = {
            0x4E9CF5, 0x34C759, 0xF0932B, 0xE74C3C, 0x9B59B6, 0x16A085, 0xE84393,
            0x7F8C8D, 0x2C3E50, 0xD4AC0D, 0x00B8D9, 0x6C5CE7, 0x8DD1B0, 0xB7A8E0
        };
        private final int color;
        Button(String url, int value) {
            super(url);
            color = COLORS[Math.min(value, COLORS.length - 1)];
        }
        @Override public void onClick(View widget) {
            AlertsCreator.showOpenUrlAlert(widget.getContext(), getURL(), true, false, true, true, 0L, null, null);
        }
        @Override public void updateDrawState(TextPaint paint) {
            super.updateDrawState(paint);
            paint.bgColor = 0x40000000 | color;
            paint.setUnderlineText(true);
        }
    }

    public static boolean active() {
        return !BuildVars.IS_LITE_VERSION && MawConfig.boolValue("margy_markup");
    }

    private static class Effect extends MetricAffectingSpan {
        final int kind, value, percent;
        final String header;
        Effect(int kind, int value, int percent) {
            this(kind, value, percent, MargyMarkup.header(kind, value, percent));
        }
        Effect(int kind, int value, int percent, String header) {
            this.kind = kind;
            this.value = value;
            this.percent = percent;
            this.header = header;
        }
        Effect copy() { return kind == 2 ? colorEffect(value) : new Effect(kind, value, percent, header); }

        @Override public void updateMeasureState(TextPaint paint) {
            if (kind == 0) paint.setTextSize(Math.max(1f, paint.getTextSize() *
                    (percent > 0 ? percent / 100f : .6f + 1.4f * Math.min(value, 13) / 13f)));
            if (kind == 5) paint.setFakeBoldText(true);
        }

        @Override public void updateDrawState(TextPaint paint) {
            updateMeasureState(paint);
            if (kind == 1) paint.setAlpha(Math.round(paint.getAlpha() * (.75f - .04f * Math.min(value, 13))));
            if (kind == 3) {
                paint.bgColor = 0x404e9cf5;
                paint.setUnderlineText(true);
            }
            if (kind == 5) {
                paint.setStyle(android.graphics.Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(1f, paint.getTextSize() * .045f));
            }
        }
    }

    private static Effect colorEffect(int value) {
        return value == GRADIENT ? new Gradient() : new Rainbow(value);
    }

    private static final class Gradient extends Effect {
        private static final int[] COLORS = {0xff218bf5, 0xff9262ef, 0xffe34494};
        private LinearGradient shader;
        private float width;

        Gradient() { super(2, GRADIENT, 0); }

        @Override public void updateDrawState(TextPaint paint) {
            float w = Math.max(1f, paint.getTextSize() * 4.25f);
            if (shader == null || w != width) {
                width = w;
                shader = new LinearGradient(0, 0, w, 0, COLORS, null, Shader.TileMode.MIRROR);
            }
            paint.setShader(shader);
        }
    }

    private static final class Rainbow extends Effect {
        private static final int[] COLORS = {0xffff4040,0xffff8c17,0xffffde24,0xff28cc62,
                0xff20d8ee,0xff4871ff,0xffb344ff,0xffff4040};
        private final Matrix matrix = new Matrix();
        private LinearGradient spectrum;
        private float width;
        Rainbow(int value) { super(2, value, 0); }
        @Override public void updateDrawState(TextPaint paint) {
            float w = Math.max(1f, paint.getTextSize() * 4.25f);
            if (spectrum == null || w != width) {
                width = w;
                spectrum = new LinearGradient(0, 0, w, 0, COLORS, null, Shader.TileMode.REPEAT);
            }
            float t = MawMotion.systemReducedMotion() ? 0 : SystemClock.uptimeMillis() % 3400L / 3400f;
            matrix.setTranslate(-width * t, 0);
            spectrum.setLocalMatrix(matrix);
            paint.setShader(spectrum);
        }
    }

    public static boolean animated(CharSequence text) {
        return text instanceof Spanned && ((Spanned)text).nextSpanTransition(-1, text.length(), Rainbow.class) < text.length();
    }

    public static void frame(View view, CharSequence text, CharSequence caption) {
        if ((!animated(text) && !animated(caption)) || !view.isShown() || !view.hasWindowFocus() || view.getAlpha() <= 0f
                || view.getWindowVisibility() != View.VISIBLE || MawMotion.systemReducedMotion()) return;
        view.postInvalidateOnAnimation();
    }

    private static void add(Spannable text, Effect effect, int start, int end) {
        if (start < end) text.setSpan(effect, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private static void remove(Spannable text, int start, int end, int kind) {
        for (Effect old : text.getSpans(start, end, Effect.class)) {
            if (kind >= 0 && old.kind != kind) continue;
            int left = text.getSpanStart(old), right = text.getSpanEnd(old);
            text.removeSpan(old);
            add(text, old.copy(), left, start);
            add(text, old.copy(), end, right);
        }
    }

    public static void style(Editable text, int start, int end, int kind, int value) {
        if (text == null || start < 0 || end <= start || end > text.length()) return;
        remove(text, start, end, kind);
        if (kind < 0) return;
        Effect span = kind == 2 ? colorEffect(value) : kind == 0 ?
                new Effect(0, MargyMarkup.nearest(value), value) : new Effect(kind, value, 0);
        add(text, span, start, end);
    }

    public static int percentage(Spanned text, int start, int end) {
        for (Effect span : text.getSpans(start, end, Effect.class)) {
            if (span.kind == 0) return span.percent > 0 ? span.percent : 60 + Math.round(span.value * 140f / 13);
        }
        return 100;
    }

    // Serialize a copy, keeping the live composer free of markers. At crossing
    // ranges close and reopen only the necessary inner spans to ensure nesting.
    public static CharSequence snapshot(CharSequence text) {
        if (!(text instanceof Spanned) || !active()) return text;
        Spanned src = (Spanned) text;
        Effect[] all = src.getSpans(0, src.length(), Effect.class);
        if (all.length == 0 || all.length > 64) return text;
        // Decoding visits inner runs first. Android otherwise preserves their
        // insertion order, flipping equal ranges on each draft save. Open the
        // longest range first at each boundary, with a stable tie-breaker.
        java.util.Arrays.sort(all, (a, b) -> {
            int end = Integer.compare(src.getSpanEnd(b), src.getSpanEnd(a));
            return end != 0 ? end : Integer.compare(a.kind, b.kind);
        });
        SpannableStringBuilder out = new SpannableStringBuilder(src);
        for (Effect span : all) out.removeSpan(span);
        java.util.TreeSet<Integer> bounds = new java.util.TreeSet<>();
        for (Effect span : all) {
            bounds.add(src.getSpanStart(span));
            bounds.add(src.getSpanEnd(span));
        }
        ArrayList<Effect> open = new ArrayList<>();
        int delta = 0, count = 0;
        for (int pos : bounds) {
            ArrayList<Effect> next = new ArrayList<>();
            for (Effect span : open) if (src.getSpanEnd(span) > pos) next.add(span);
            for (Effect span : all) if (src.getSpanStart(span) == pos && src.getSpanEnd(span) > pos) next.add(span);
            int same = 0;
            while (same < open.size() && same < next.size() && open.get(same) == next.get(same)) same++;
            StringBuilder insert = new StringBuilder();
            for (int i = same; i < open.size(); i++) insert.append(MargyMarkup.CLOSE);
            for (int i = same; i < next.size(); i++) {
                if (++count > 64) return text;
                insert.append(next.get(i).header);
            }
            if (out.length() + insert.length() > 4096) return text;
            out.insert(pos + delta, insert);
            delta += insert.length();
            open = next;
        }
        return out;
    }

    public static boolean hasMarkers(CharSequence text) {
        return text != null && TextUtils.indexOf(text, MargyMarkup.OPEN) >= 0
                && TextUtils.indexOf(text, MargyMarkup.CLOSE) >= 0;
    }

    public static CharSequence restore(CharSequence source) {
        if (!hasMarkers(source) || !active()) return source;
        SpannableStringBuilder out = new SpannableStringBuilder(source);
        restoreInto(out);
        return out;
    }

    // This also handles editing an already sent message and pasting part of a
    // formatted message into a field which contains other effects.
    private static void restoreInto(Editable out) {
        ArrayList<MargyMarkup.Run> runs = MargyMarkup.decode(out);
        if (runs == null || runs.isEmpty()) return;
        java.util.TreeMap<Integer,Integer> markers = new java.util.TreeMap<>();
        for (MargyMarkup.Run run : runs) {
            String header = out.subSequence(run.marker, run.start).toString();
            remove(out, run.start, run.end, run.kind);
            for (Button button : out.getSpans(run.start, run.end, Button.class)) out.removeSpan(button);
            for (DocumentEmoji emoji : out.getSpans(run.start, run.end, DocumentEmoji.class)) out.removeSpan(emoji);
            Effect span = run.kind == 2 ? colorEffect(run.value) : new Effect(run.kind, run.value, run.percent, header);
            add(out, span, run.start, run.end);
            markers.put(run.marker, run.start);
            markers.put(run.end, run.end + 1);
        }
        for (int start : markers.descendingKeySet()) out.delete(start, markers.get(start));
    }

    // Parse complete typed or pasted tags. Replace just the delimiters so
    // Telegram bold/link/emoji spans and the user's caret survive the conversion.
    public static void typed(Editable field) {
        if (!active()) return;
        if (hasMarkers(field)) restoreInto(field);
        if (TextUtils.indexOf(field, '[') < 0 || TextUtils.indexOf(field, "[/") < 0) return;
        MargyMarkup.Encoded wire = MargyMarkup.encode(field, (s, e) -> {
            for (org.telegram.ui.Components.TextStyleSpan span : field.getSpans(s, e, org.telegram.ui.Components.TextStyleSpan.class))
                if ((span.getStyleFlags() & org.telegram.ui.Components.TextStyleSpan.FLAG_STYLE_MONO) != 0) return true;
            return false;
        });
        if (wire == null || wire.text.length() > 4096) return;
        ArrayList<MargyMarkup.Run> runs = MargyMarkup.decode(wire.text);
        if (runs == null || runs.isEmpty()) return;
        // Only edit delimiters in the actual field. Editable adjusts the caret,
        // existing typefaces, composing ranges and link offsets in place.
        int[] map = wire.offsets;
        int[] visible = new int[wire.text.length() + 1];
        int pos = 0;
        ArrayList<int[]> delimiters = new ArrayList<>();
        for (int i = 0; i < field.length();) {
            visible[map[i]] = pos;
            int end = i + 1;
            while (end < field.length() && map[end] == map[i]) ++end;
            if (end > i + 1) delimiters.add(new int[]{i, end});
            else ++pos;
            i = end;
        }
        visible[wire.text.length()] = pos;
        for (int i = delimiters.size() - 1; i >= 0; --i) {
            int[] pair = delimiters.get(i);
            field.delete(pair[0], pair[1]);
        }
        for (MargyMarkup.Run run : runs) {
            int left = visible[run.start], right = visible[run.end];
            if (left >= right || right > field.length()) continue;
            remove(field, left, right, run.kind);
            add(field, run.kind == 2 ? colorEffect(run.value) : new Effect(run.kind, run.value, run.percent,
                    wire.text.substring(run.marker, run.start)), left, right);
        }
    }

    private MawMargy() {}
}

package com.exteragram.messenger.maw;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** MargeletMarkup uses little-endian base-3 digits, with offsets in UTF-16 code units. */
final class MargyMarkup {
    static final char OPEN = '\u2060', CLOSE = '\u2061', ZERO = '\u2062';
    private static final Pattern TAG = Pattern.compile("\\[(/?)(small|big|dim|rainbow|gradient|outline|size|button|emoji)(?:=([^\\]\\s]{1,242}))?\\]");
    // MargyGram treats all values of the colour effect as a rainbow. Value zero
    // remains the animated rainbow, MawGram also offers a static gradient.
    static final int GRADIENT = 1;
    private static final int LIMIT = 64;
    private static final int MAX_DEPTH = 8;

    interface Guard { boolean protectedRange(int start, int end); }

    static final class Encoded {
        final String text;
        final int[] offsets;
        Encoded(String text, int[] offsets) {
            this.text = text;
            this.offsets = offsets;
        }
    }

    private static class Tag {
        String name, replacement;
        int start, end, kind;
    }

    static Encoded encode(CharSequence source, Guard guard) {
        Matcher matcher = TAG.matcher(source);
        ArrayList<Tag> tags = new ArrayList<>();
        ArrayList<Tag> stack = new ArrayList<>();
        while (matcher.find()) {
            if (guard.protectedRange(matcher.start(), matcher.end())) continue;
            if (tags.size() >= 2 * LIMIT) return null;
            Tag tag = new Tag();
            tag.name = matcher.group(2);
            tag.start = matcher.start();
            tag.end = matcher.end();
            String number = matcher.group(3);
            if (!matcher.group(1).isEmpty()) {
                if (stack.isEmpty() || number != null) return null;
                Tag open = stack.remove(stack.size() - 1);
                if (!open.name.equals(tag.name) || open.end == tag.start) return null;
                tag.replacement = String.valueOf(CLOSE);
            } else {
                if (stack.size() == MAX_DEPTH) return null;
                int percent = 0;
                if ("size".equals(tag.name) && number != null && number.matches("[0-9]{1,3}%")) {
                    percent = Integer.parseInt(number.substring(0, number.length() - 1));
                    if (percent < 1 || percent > 200) return null;
                    number = Integer.toString(nearest(percent));
                }
                boolean sized = "size".equals(tag.name) || "dim".equals(tag.name);
                boolean hasPayload = "button".equals(tag.name) || "emoji".equals(tag.name);
                if (sized && number != null && !number.matches("[0-9]{1,2}")) return null;
                if (!sized && !hasPayload && number != null) return null;
                if (!"dim".equals(tag.name) && (sized || hasPayload) && number == null) return null;
                String payload = null;
                int value = 0;
                switch (tag.name) {
                    case "big": value = 9; break;
                    case "small": value = 2; break;
                    case "size": value = Integer.parseInt(number); if (value > 13) return null; break;
                    case "dim": tag.kind = 1; value = number == null ? 8 : Integer.parseInt(number); if (value > 13) return null; break;
                    case "button": tag.kind = 3; payload = normalizeLink(number); break;
                    case "emoji": tag.kind = 4; payload = validDocument(number) ? number : null; break;
                    case "rainbow": tag.kind = 2; break;
                    case "gradient": tag.kind = 2; value = GRADIENT; break;
                    case "outline": tag.kind = 5; break;
                }
                for (Tag outer : stack) if (outer.kind == tag.kind) return null;
                StringBuilder marker = new StringBuilder().append(OPEN)
                        .append(trits(tag.kind, 2)).append(trits(value, 3));
                if (hasPayload) {
                    if (payload == null) return null;
                    byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
                    if (bytes.length > 242) return null;
                    marker.append(trits(bytes.length, 5));
                    for (byte b : bytes) marker.append(trits(b & 255, 6));
                }
                if (percent > 0) marker.append(precision(percent));
                tag.replacement = marker.toString();
                stack.add(tag);
            }
            tags.add(tag);
        }
        if (!stack.isEmpty() || tags.isEmpty()) return null;
        int[] offsets = new int[source.length() + 1];
        StringBuilder result = new StringBuilder(source.length());
        int pos = 0;
        for (Tag tag : tags) {
            while (pos < tag.start) {
                offsets[pos] = result.length();
                result.append(source.charAt(pos++));
            }
            while (pos < tag.end) offsets[pos++] = result.length();
            result.append(tag.replacement);
        }
        while (pos < source.length()) {
            offsets[pos] = result.length();
            result.append(source.charAt(pos++));
        }
        offsets[pos] = result.length();
        return new Encoded(result.toString(), offsets);
    }

    static boolean validDocument(String payload) {
        if (payload == null || !payload.matches("[1-9][0-9]{0,18}")) return false;
        try {
            return Long.parseLong(payload) > 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static String normalizeLink(String input) {
        String lower = input.toLowerCase(Locale.ROOT);
        if (lower.startsWith("t.me/") || lower.startsWith("telegram.me/")) input = "https://" + input;
        else if (input.matches("@?[A-Za-z0-9_]{1,32}")) input = "https://t.me/" + input.replace("@", "");
        return validLink(input) ? input : null;
    }

    static boolean validLink(String input) {
        if (input == null || input.length() > 242) return false;
        for (int i = 0; i < input.length(); i++) {
            if (Character.isISOControl(input.charAt(i)) || Character.getType(input.charAt(i)) == Character.FORMAT) return false;
        }
        try {
            URI uri = URI.create(input);
            return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && uri.getRawUserInfo() == null && uri.getPort() <= 65535;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    // Keep a standard 14-level size header. Older clients see the nearest
    // size and ignore the extra zero-width digits inside the formatted run.
    static int nearest(int percent) {
        return Math.max(0, Math.min(13, Math.round((percent - 60) * 13 / 140f)));
    }

    private static String precision(int percent) {
        return trits(25, 3) + trits(percent, 5);
    }

    static String header(int kind, int value, int percent) {
        return OPEN + trits(kind, 2) + trits(value, 3) + (percent > 0 ? precision(percent) : "");
    }

    private static String trits(int n, int count) {
        StringBuilder b = new StringBuilder(count);
        while (count-- > 0) {
            b.append((char) (ZERO + n % 3));
            n /= 3;
        }
        return b.toString();
    }

    static final class Run {
        int kind, value, start, end, percent, marker;
        String payload;
    }

    private static int read(CharSequence s, int pos, int length) {
        if (pos + length > s.length()) return -1;
        int result = 0;
        for (int i = pos + length - 1; i >= pos; --i) {
            int digit = s.charAt(i) - ZERO;
            if (digit < 0 || digit > 2) return -1;
            result = result * 3 + digit;
        }
        return result;
    }

    // Keep zero-width markers in the backing text so Telegram entities and selections
    // continue to use their original offsets. Payloads remain inert until explicitly rendered.
    static ArrayList<Run> decode(CharSequence text) {
        ArrayList<Run> stack = new ArrayList<>(), runs = new ArrayList<>();
        for (int i = 0; i < text.length(); ++i) {
            if (text.charAt(i) == OPEN) {
                if (stack.size() >= MAX_DEPTH || stack.size() + runs.size() >= LIMIT) return null;
                Run r = new Run();
                r.kind = read(text, i + 1, 2);
                r.value = read(text, i + 3, 3);
                if (r.kind < 0 || r.kind > 5 || r.value < 0) continue;
                for (Run outer : stack) if (outer.kind == r.kind) return null;
                r.marker = i;
                r.start = i + 6;
                if (r.kind == 0 && read(text, r.start, 3) == 25) {
                    int percent = read(text, r.start + 3, 5);
                    if (percent >= 1 && percent <= 200 && r.value == nearest(percent)) {
                        r.percent = percent;
                        r.start += 8;
                    }
                }
                if (r.kind == 3 || r.kind == 4) {
                    int length = read(text, r.start, 5);
                    if (length < 0) return null;
                    r.start += 5;
                    byte[] payload = new byte[length];
                    for (int b = 0; b < length; b++, r.start += 6) {
                        int value = read(text, r.start, 6);
                        if (value < 0 || value > 255) return null;
                        payload[b] = (byte) value;
                    }
                    String decoded = new String(payload, StandardCharsets.UTF_8);
                    if (Arrays.equals(payload, decoded.getBytes(StandardCharsets.UTF_8))) {
                        r.payload = decoded;
                    }
                }
                stack.add(r);
                i = r.start - 1;
            } else if (text.charAt(i) == CLOSE && !stack.isEmpty()) {
                Run run = stack.remove(stack.size() - 1);
                run.end = i;
                if (run.end > run.start) runs.add(run);
            }
        }
        return stack.isEmpty() ? runs : null;
    }

    private MargyMarkup() {}
}

package com.exteragram.messenger.maw;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;

/** Read just the selected user's public badge metadata. Never interpret links or markup. */
final class MawBadges {
    static final int MAX_BYTES = 1024 * 1024;
    private static final int MAX_BADGES = 24;

    static final class Badge {
        final String source, title, about;
        final int color;

        Badge(String source, String title, String about, int rgb) {
            this.source = source;
            this.title = title;
            this.about = about;
            this.color = rgb | 0xff000000;
        }
    }

    private static JsonElement read(byte[] data) throws IOException {
        if (data.length == 0 || data.length > MAX_BYTES) throw new IOException();
        try (JsonReader reader = new JsonReader(new InputStreamReader(
                new ByteArrayInputStream(data), StandardCharsets.UTF_8))) {
            reader.setStrictness(Strictness.STRICT);
            reader.setNestingLimit(12);
            JsonElement value = JsonParser.parseReader(reader);
            if (reader.peek() != JsonToken.END_DOCUMENT) throw new IOException();
            return value;
        }
    }

    private static String field(JsonObject item, String key) {
        JsonElement part = item.get(key);
        if (part == null || !part.isJsonPrimitive()) return "";
        String value = part.getAsString();
        return value.length() > 1024 ? "" : value;
    }

    private static String text(JsonObject item, String key, boolean ru, int limit) {
        String value = ru ? field(item, key + "_ru") : "";
        if (value.isEmpty()) value = field(item, key);
        if (value.isEmpty()) value = field(item, key + "_ru");
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < value.length() && out.length() < limit;) {
            int cp = value.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.getType(cp) == Character.FORMAT || Character.getType(cp) == Character.SURROGATE) continue;
            out.appendCodePoint(Character.isISOControl(cp) || Character.isWhitespace(cp) ? ' ' : cp);
        }
        return out.toString().trim();
    }

    private static int color(String raw, boolean hex) {
        try {
            return (int) Long.parseLong(raw.startsWith("#") ? raw.substring(1) : raw, hex ? 16 : 10);
        } catch (NumberFormatException ignored) {
            return 0x8dd1b0;
        }
    }

    private static ArrayList<String> ids(JsonObject item, String key) throws IOException {
        ArrayList<String> result = new ArrayList<>();
        if (!item.has(key)) return result;
        JsonArray ids = item.getAsJsonArray(key);
        if (ids.size() > 256) throw new IOException();
        for (JsonElement id : ids) result.add(id.getAsString());
        return result;
    }

    static ArrayList<Badge> parse(long peer, boolean ru, byte[] margy, byte[] other) throws IOException {
        if (peer <= 0) throw new IOException();
        String uid = Long.toString(peer);
        LinkedHashMap<String, Badge> badges = new LinkedHashMap<>();
        HashSet<String> hidden = new HashSet<>();
        ArrayList<String> order = new ArrayList<>();
        for (JsonElement entry : read(margy).getAsJsonArray()) {
            if (!entry.isJsonObject()) continue;
            JsonObject item = entry.getAsJsonObject();
            if (item.has("prefs")) {
                if (uid.equals(field(item, "prefs"))) {
                    hidden.addAll(ids(item, "hidden"));
                    order = ids(item, "order");
                }
                continue;
            }
            if (!uid.equals(field(item, "peer")) || badges.size() >= MAX_BADGES) continue;
            String id = field(item, "id");
            if (id.isEmpty()) id = "supporter".equals(field(item, "kind")) ? "supporter" :
                    field(item, "title").toLowerCase(Locale.ROOT).replace(' ', '_');
            String title = text(item, "title", ru, 64);
            if (id.isEmpty() || title.isEmpty() || badges.containsKey(id)) continue;
            badges.put(id, new Badge("MargyGram", title, text(item, "about", ru, 240), color(field(item, "color"), true)));
        }
        for (String id : hidden) badges.remove(id);
        ArrayList<Badge> result = new ArrayList<>();
        for (String id : order) {
            Badge badge = badges.remove(id);
            if (badge != null) result.add(badge);
        }
        result.addAll(badges.values());
        if (other == null) return result;
        JsonObject users = read(other).getAsJsonObject().getAsJsonObject("users");
        if (users == null) throw new IOException();
        if (!users.has(uid)) return result;
        JsonArray list = users.getAsJsonObject(uid).getAsJsonArray("badges");
        if (list == null) return result;
        for (int i = 0; i < list.size() && result.size() < MAX_BADGES; i++) {
            if (!list.get(i).isJsonObject()) continue;
            JsonObject item = list.get(i).getAsJsonObject();
            String id = field(item, "id");
            if (hidden.contains("og_" + (id.isEmpty() ? i : id))) continue;
            String title = text(item, "label", false, 64);
            if (title.isEmpty()) title = text(item, "title", false, 64);
            if (!title.isEmpty()) result.add(new Badge("OtherGram", title, text(item, "description", false, 240),
                    color(field(item, "color"), false)));
        }
        return result;
    }

    private MawBadges() {}
}

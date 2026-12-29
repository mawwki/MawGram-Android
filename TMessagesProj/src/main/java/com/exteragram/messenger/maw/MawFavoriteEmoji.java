package com.exteragram.messenger.maw;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** A presentation layer over Telegram recents. Never insert favorites into use counts. */
public final class MawFavoriteEmoji {
    private MawFavoriteEmoji() {}

    private static LinkedHashSet<String> decode(String saved) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        if (!saved.isEmpty()) {
            for (String code : saved.split(",")) {
                if (!code.isEmpty()) result.add(code);
            }
        }
        return result;
    }

    public static boolean contains(String saved, String code) {
        return decode(saved).contains(code);
    }

    public static String toggle(String saved, String code) {
        if (code == null || code.isEmpty() || code.contains(",")) return saved;
        LinkedHashSet<String> favorites = decode(saved);
        if (!favorites.remove(code)) favorites.add(code);
        StringBuilder result = new StringBuilder();
        for (String item : favorites) {
            if (result.length() != 0) result.append(',');
            result.append(item);
        }
        return result.toString();
    }

    public static ArrayList<String> merge(String saved, List<String> recent, boolean animated) {
        LinkedHashSet<String> combined = decode(saved);
        combined.addAll(recent);
        ArrayList<String> visible = new ArrayList<>(combined.size());
        for (String code : combined) {
            if (animated || !code.startsWith("animated_")) visible.add(code);
        }
        return visible;
    }
}

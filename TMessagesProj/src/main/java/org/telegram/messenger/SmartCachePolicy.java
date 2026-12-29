package org.telegram.messenger;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** File names filter candidates only. Deletion additionally requires positive database evidence. */
final class SmartCachePolicy {
    private static final long HOUR = 3600;
    private static final Pattern MANAGED = Pattern.compile(
            "(-?[0-9]{1,19}_(?:-?[0-9]{1,19}|[sb]))(?:(?:\\.(?:jpg|jpeg|png|webp|gif|tgs|mp4|m4v|mkv|webm|mov|avi|heic|avif|pdf|zip|rar|7z|docx?|xlsx?|pptx?|bin))?(?:\\.(?:part|temp))?|_64\\.(?:pt|preload))");
    private static final Pattern AUDIO = Pattern.compile(
            "\\.(?:aac|ac3|aif|aiff|alac|amr|ape|caf|dts|flac|m4a|m4b|m4p|mid|midi|mka|mp2|mp3|oga|ogg|opus|wav|wave|wma|wv)(?:\\.|$)");

    static boolean audioName(String name) {
        return name != null && AUDIO.matcher(name.toLowerCase(Locale.ROOT)).find();
    }

    static String key(String name) {
        if (name == null || name.length() > 72 || name.startsWith("-2147483648_")) return null;
        Matcher match = MANAGED.matcher(name.toLowerCase(Locale.ROOT));
        return match.matches() ? match.group(1) : null;
    }

    // Unlike key(), this also recognizes protected files with unknown or audio extensions.
    static String stem(String name) {
        int dot = name.indexOf('.');
        String id = dot < 0 ? name : name.substring(0, dot);
        return id.endsWith("_64") && id.indexOf('_') != id.lastIndexOf('_')
                ? id.substring(0, id.length() - 3) : id;
    }

    static class Item {
        final String path;
        final long lastUse, bytes;
        long keepUntil;
        boolean verified, blocked;

        Item(String path, long lastUse, long bytes) {
            this.path = path;
            this.lastUse = lastUse;
            this.bytes = bytes;
        }
    }

    interface Delete {
        boolean remove(Item item) throws Exception;
    }

    /** Times are epoch seconds. The quota covers only verified, disposable copies. */
    static long clean(Collection<? extends Item> files, long now, int days, long limit, Delete delete) throws Exception {
        ArrayList<Item> candidates = new ArrayList<>();
        long total = 0;
        for (Item file : files) {
            if (!file.verified || file.blocked || file.lastUse < 316000000 || file.lastUse > now || file.bytes < 0) continue;
            total = Math.addExact(total, file.bytes);
            // Reserve the last hour even under quota pressure. A user may have just opened a file.
            if (now - file.lastUse >= HOUR && file.keepUntil <= now) candidates.add(file);
        }
        candidates.sort(Comparator.comparingLong((Item file) -> file.lastUse).thenComparing(file -> file.path));
        long freed = 0;
        for (Item file : candidates) {
            if (now - file.lastUse < days * 24 * HOUR && total <= limit) break;
            if (delete.remove(file)) {
                freed += file.bytes;
                total -= file.bytes;
            }
        }
        return freed;
    }
}

package org.telegram.messenger;

import java.util.ArrayList;
import java.util.Arrays;

public final class SmartCachePolicyTest {
    private static final long HOUR = 3600, NOW = 1800000000;
    private static SmartCachePolicy.Item item(int number, int ageHours, long size, boolean verified, boolean blocked) {
        SmartCachePolicy.Item f = new SmartCachePolicy.Item("/cache/4_" + number + ".mp4", NOW - ageHours * HOUR, size);
        f.verified = verified;
        f.blocked = blocked;
        return f;
    }

    public static void main(String[] args) throws Exception {
        for (String name : Arrays.asList("a.jpg","11_22.mp3","11_22.flac.part","1_4.OPUS", "1_3.ogg",
                "1_3.wav", "1_3.M4A","audio.ogg.part","cache4.db","../4_25.jpg","1_2.enc",
                "random.part",".nomedia", "1_1.apk","1_4.db","-2147483648_1.jpg","4_9.mp4.enc")) {
            assert SmartCachePolicy.key(name) == null : name;
        }
        for (String name : Arrays.asList("4_25.mp4","4_25","4_25.jpg","4_25.webp","4_25.temp",
                "4_25.mp4.part", "4_25.tgs","4_25.webm","4_25.gif","4_25_64.pt")) {
            assert "4_25".equals(SmartCachePolicy.key(name)) : name;
        }
        assert "93845_s".equals(SmartCachePolicy.key("93845_s.jpg"));
        assert "-2345_1".equals(SmartCachePolicy.key("-2345_1.jpg"));
        RemoteList test = new RemoteList();
        SmartCachePolicy.Item saved = item(1, 600, 8000, true, true);
        SmartCachePolicy.Item unknown = item(2, 500, 9000, false, false);
        SmartCachePolicy.Item fresh = item(3, 0, 100, true, false);
        SmartCachePolicy.Item old = item(4, 90, 50, true, false);
        SmartCachePolicy.Item recent = item(5, 24, 60, true, false);
        SmartCachePolicy.Item oldest = item(6, 120, 240, true, false);
        SmartCachePolicy.Item warm = item(7, 4, 20, true, false);
        SmartCachePolicy.Item forever = item(8, 720, 160, true, true);
        test.addAll(Arrays.asList(saved, unknown, fresh, old, recent, oldest, warm, forever));
        test.run(1000);
        assert test.names.equals(Arrays.asList(oldest.path,old.path));
        assert test.bytes == 290;
        test.run(120);
        assert test.names.equals(Arrays.asList(oldest.path,old.path,recent.path));
        assert test.bytes == 350;
        test.fail = oldest.path;
        test.run(120);
        assert test.names.equals(Arrays.asList(oldest.path,old.path,recent.path,warm.path));
        assert test.bytes == 130;
        old.keepUntil = NOW + 3600;
        test.run(1);
        assert !test.names.contains(old.path);
        System.out.println("SmartCachePolicyTest OK: protected, unknown, expiry, LRU, reserve, transfer suffixes, failed delete accounting");
    }

    private static final class RemoteList extends ArrayList<SmartCachePolicy.Item> {
        final ArrayList<String> names = new ArrayList<>();
        long bytes;
        String fail;
        void run(long limit) throws Exception {
            names.clear();
            bytes = SmartCachePolicy.clean(this, NOW, 3, limit, f -> {
                names.add(f.path);
                return !f.path.equals(fail);
            });
        }
    }
}

package com.exteragram.messenger.maw;

import java.nio.charset.StandardCharsets;

public class MawBadgesTest {
    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    public static void main(String[] args) throws Exception {
        byte[] catalog = bytes("[" +
                "{\"peer\":9000000001,\"id\":\"a\",\"title\":\"Alpha\",\"color\":\"#123456\"}," +
                "{\"peer\":9000000001,\"id\":\"a\",\"title\":\"duplicate\"}," +
                "{\"peer\":9000000001,\"id\":\"b\",\"title\":\"Beta\",\"title_ru\":\"Бета\",\"about\":\"x\\ny\"}," +
                "{\"peer\":9000000001,\"kind\":\"supporter\",\"title\":\"hidden\"}," +
                "{\"peer\":9000000002,\"title\":\"unrelated\"}," +
                "{\"prefs\":9000000001,\"hidden\":[\"supporter\",\"og_y\"],\"order\":[\"b\",\"a\"]}]");
        byte[] other = bytes("{\"users\":{\"9000000001\":{\"badges\":[" +
                "{\"id\":\"x\",\"label\":\"Other\",\"description\":\"safe\\u202e\",\"color\":255}," +
                "{\"id\":\"y\",\"label\":\"hidden\"}]}}}");
        var rows = MawBadges.parse(9000000001L, true, catalog, other);
        assert rows.size() == 3;
        assert rows.get(0).title.equals("Бета") && rows.get(0).about.equals("x y");
        assert rows.get(1).title.equals("Alpha") && rows.get(1).color == 0xff123456;
        assert rows.get(2).source.equals("OtherGram") && rows.get(2).about.equals("safe") && rows.get(2).color == 0xff0000ff;
        var local = MawBadges.parse(9000000001L, false, catalog, null);
        assert local.size() == 2 && local.get(0).title.equals("Beta");
        assert MawBadges.parse(10, false, catalog, other).isEmpty();
        for (byte[] invalid : new byte[][]{new byte[MawBadges.MAX_BYTES + 1], bytes("[] []"),
                bytes("[".repeat(15) + "]".repeat(15)), bytes("{}")}) {
            try {
                MawBadges.parse(1, false, invalid, null);
                throw new AssertionError("accepted invalid catalog");
            } catch (Exception expected) {}
        }
        System.out.println("Badge privacy, order, deduplication, localization and JSON limits passed.");
    }
}

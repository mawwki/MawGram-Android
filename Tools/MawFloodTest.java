package com.exteragram.messenger.maw;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class MawFloodTest {
    private record Entry(int id, long sender, int date, boolean eligible) {}
    private static final MawFlood<Entry> rows = new MawFlood<>() {
        protected int id(Entry e) { return e.id(); }
        protected long sender(Entry e) { return e.sender(); }
        protected int date(Entry e) { return e.date(); }
        protected boolean eligible(Entry e) { return e.eligible(); }
    };
    public static void main(String[] args) {
        assert !MawFlood.shortText(null);
        assert !MawFlood.shortText("   ");
        assert MawFlood.shortText("  testing  one  ");
        assert !MawFlood.shortText("one two three");
        assert MawFlood.shortText("12345678901234567890");
        assert !MawFlood.shortText("123456789012345678901");
        Entry a = new Entry(1, 9, 100, true), b = new Entry(2, 9, 200, true);
        Entry c = new Entry(3, 9, 500, true), d = new Entry(4, 9, 800, true);
        List<Entry> four = Arrays.asList(d, c, b, a);
        assert !rows.rebuild(Arrays.asList(c, b, a), 0);
        assert rows.rebuild(four, 0);
        assert rows.row(0) == -1 && rows.row(1) == -1 && rows.row(2) == 3 && rows.row(3) == 0;
        assert rows.row(-1) == 0 && rows.row(4) == 0;
        assert rows.toggle(2, true);
        assert rows.rebuild(four, 0) && rows.row(2) == 0 && rows.expanded(0);
        assert rows.toggle(0, false);
        assert rows.rebuild(four, 0);
        assert rows.rebuild(four, 3) && rows.expanded(1) && rows.row(2) == 0;
        assert rows.toggle(1, false);
        for (Entry split : Arrays.asList(new Entry(5, 9, 801, true), new Entry(5, 8, 800, true),
                new Entry(5, 9, 800, false), new Entry(5, 9, 200, true))) {
            assert rows.rebuild(four, 0);
            assert rows.rebuild(Arrays.asList(split, c, b, a), 0);
            assert rows.row(2) == 0;
        }
        assert rows.rebuild(four, 0) && rows.rebuild(Collections.emptyList(), 0);
        assert rows.row(2) == 0 && !rows.toggle(2, true);
        System.out.println("MawFlood text, sender, eligibility, time gaps, expansion, navigation and reset passed");
    }
}

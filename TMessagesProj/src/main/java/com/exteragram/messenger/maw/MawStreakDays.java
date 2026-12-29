package com.exteragram.messenger.maw;

import java.util.TimeZone;

/** Two bits per local calendar day. Keep the run length beyond the editable 22-day window. */
public final class MawStreakDays {
    private static final int WINDOW = 22;
    private static final long MASK = (1L << (2 * WINDOW)) - 1;
    private int last;
    private int older;
    private long bits;

    public static int day(long ms, TimeZone zone) {
        return (int) Math.floorDiv(ms + zone.getOffset(ms), 86_400_000L);
    }

    public boolean add(int today, int day, boolean outgoing) {
        if (day < today - WINDOW + 1 || day > today || day <= 0) return false;
        if (day > last) {
            if (day - last > WINDOW) {
                bits = older = 0;
            } else {
                for (int i = last; i < day; i++) {
                    older = (bits >>> (2 * WINDOW - 2)) == 3 ? older + 1 : 0;
                    bits = (bits << 2) & MASK;
                }
            }
            last = day;
        }
        long flag = (outgoing ? 1L : 2L) << ((last - day) * 2);
        if ((bits & flag) != 0) return false;
        bits |= flag;
        return true;
    }

    public int count(int today) {
        if (last > today || last < today - 1) return 0;
        int skip = (bits & 3) == 3 ? 0 : 1;
        if (last - skip < today - 1) return 0;
        int i = skip;
        while (i < WINDOW && ((bits >>> (2 * i)) & 3) == 3) i++;
        int days = i - skip + (i == WINDOW ? older : 0);
        return days < 3 ? 0 : days;
    }

    public String save() {
        return last + ":" + bits + ":" + older;
    }

    public static MawStreakDays load(String value) {
        MawStreakDays state = new MawStreakDays();
        if (value != null) {
            String[] parts = value.split(":");
            if (parts.length == 3) {
                try {
                    state.last = Integer.parseInt(parts[0]);
                    state.bits = Long.parseLong(parts[1]) & MASK;
                    state.older = Integer.parseInt(parts[2]);
                    if (state.last < 0 || state.older < 0 || state.older > state.last) return new MawStreakDays();
                } catch (NumberFormatException invalid) {
                    return new MawStreakDays();
                }
            }
        }
        return state;
    }
}

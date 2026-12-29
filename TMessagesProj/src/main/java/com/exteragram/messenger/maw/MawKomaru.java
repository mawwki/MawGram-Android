package com.exteragram.messenger.maw;

import org.telegram.messenger.R;

/** Shared palette for a supporter's medal, miniature and full-width profile card. */
public enum MawKomaru {
    SILVER(R.string.MawGiftSilver, 0xFFD0DCF2, 0xFF98ACD2,
            0xF0525C72, 0xF8202634, 0xEEE4ECFA,
            new int[]{0xFF23293E, 0xFF485674, 0xFF7E8EAC},
            new int[]{0xFF8E9CB6, 0xFF4E5870, 0xFF262C3E}),
    GOLD(R.string.MawGiftGold, 0xFFFFD66E, 0xFFF6B238,
            0xF0623E10, 0xF8241406, 0xF0FFE080,
            new int[]{0xFF401E68, 0xFF943C3E, 0xFFC6792A},
            new int[]{0xFFAC7A2A, 0xFF623E12, 0xFF301C0A}),
    DIAMOND(R.string.MawGiftDiamond, 0xFF80E4FF, 0xFF38C6F4,
            0xF01C5E8E, 0xF80C1E3A, 0xF5B4F4FF,
            new int[]{0xFF201C5E, 0xFF126084, 0xFF2AA8B2},
            new int[]{0xFF58B2E0, 0xFF225C92, 0xFF102A4E});

    public final int title, accent, glow, badgeStart, badgeEnd, rim;
    public final int[] card, medal;

    MawKomaru(int title, int accent, int glow, int badgeStart, int badgeEnd, int rim, int[] card, int[] medal) {
        this.title = title;
        this.accent = accent;
        this.glow = glow;
        this.badgeStart = badgeStart;
        this.badgeEnd = badgeEnd;
        this.rim = rim;
        this.card = card;
        this.medal = medal;
    }

    public static MawKomaru of(String key) {
        if ("gold".equals(key)) return GOLD;
        if ("diamond".equals(key)) return DIAMOND;
        return SILVER;
    }
}

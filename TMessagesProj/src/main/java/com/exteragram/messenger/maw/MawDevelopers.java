package com.exteragram.messenger.maw;

import org.telegram.messenger.R;

/**
 * Local, public MawGram credits. Each row adds a platform on the left and a MawGram
 * check on the right. The optional last resource plays the dog sound.
 * These entries never grant API access, Telegram verification or moderation privileges.
 */
public final class MawDevelopers {
    enum Platform { ANDROID, WINDOWS }

    private static final Member[] PEOPLE = {
            new Member(5592511182L, Platform.WINDOWS),
            new Member(1312687739L, Platform.ANDROID),
            new Member(8366342187L, Platform.ANDROID, R.drawable.maw_update_dog)
    };

    static final class Member {
        final long id;
        final Platform platform;
        final int decoration;

        Member(long id, Platform platform) {
            this(id, platform, 0);
        }

        Member(long id, Platform platform, int decoration) {
            if (id <= 0 || id > 9_999_999_999_999L || platform == null) {
                throw new IllegalArgumentException("Invalid MawGram developer");
            }
            this.id = id;
            this.platform = platform;
            this.decoration = decoration;
        }
    }

    // A personal decoration is independent of the public developer credits.
    static int decorationForUser(long id) {
        if (id == 1250802128L) return R.drawable.maw_update_dog;
        Member person = forUser(id);
        return person == null ? 0 : person.decoration;
    }

    private MawDevelopers() {}

    // The roster is tiny. Comparing longs avoids boxing a user ID for each new list row.
    static Member forUser(long id) {
        if (id > 0) {
            for (Member person : PEOPLE) {
                if (person.id == id) return person;
            }
        }
        return null;
    }
}

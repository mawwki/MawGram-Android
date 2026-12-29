package com.exteragram.messenger.maw;

import java.util.Arrays;
import java.util.Collections;

public final class MawFavoriteEmojiTest {
    public static void main(String[] args) {
        String first = MawFavoriteEmoji.toggle("", "👩🏽‍💻");
        String both = MawFavoriteEmoji.toggle(first, "animated_123");
        assert MawFavoriteEmoji.merge(both, Arrays.asList("👩🏽‍💻", "🚀", "animated_123"), true)
                .equals(Arrays.asList("👩🏽‍💻", "animated_123", "🚀"));
        assert MawFavoriteEmoji.merge(both, Arrays.asList("animated_400", "🚀"), false)
                .equals(Arrays.asList("👩🏽‍💻", "🚀"));
        assert MawFavoriteEmoji.merge(both, Collections.emptyList(), false).size() == 1;
        assert MawFavoriteEmoji.toggle(both, "animated_123").equals(first);
        assert MawFavoriteEmoji.toggle(first, "👩🏽‍💻").isEmpty();
        assert MawFavoriteEmoji.toggle(first, "a,b").equals(first);
        assert MawFavoriteEmoji.merge(",,", Collections.emptyList(), true).isEmpty();
        System.out.println("Favorite emoji checks passed");
    }
}

package org.telegram.messenger;

import java.nio.charset.StandardCharsets;

/** Reassembles local build inputs. Obfuscation limits plain-text exposure, not runtime access. */
final class BuildInput {
    private BuildInput() {}

    static String decode(int... words) {
        byte[] bytes = new byte[words.length];
        for (int i = 0; i < words.length; i++) {
            bytes[i] = (byte) (words[i] ^ (words[i] >>> 8));
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }
}

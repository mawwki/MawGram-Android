package com.exteragram.messenger.maw

import org.telegram.messenger.UserConfig
import org.telegram.tgnet.TLRPC
import java.text.Normalizer

/**
 * 1:1 port of Telegram/SourceFiles/extera/exd_radar.h & exd_radar.cpp.
 * Keyword Radar with Cyrillic/Latin/leet homoglyph skeleton normalization,
 * automatic self-name/username matching, and custom keyword list.
 */
object MawRadar {

    private fun skeleton(ch: Char): Char = when (ch.code) {
        0x0430 -> 'a'
        0x0435, 0x0451 -> 'e'
        0x043E -> 'o'
        0x0440 -> 'p'
        0x0441 -> 'c'
        0x0443 -> 'y'
        0x0445 -> 'x'
        0x043A -> 'k'
        0x043C -> 'm'
        0x0442 -> 't'
        0x043D -> 'h'
        0x0432 -> 'b'
        0x0456 -> 'i'
        0x0458 -> 'j'
        0x0455 -> 's'
        '0'.code -> 'o'
        '1'.code -> 'l'
        '3'.code -> 'e'
        '@'.code -> 'a'
        else -> ch
    }

    @JvmStatic
    fun normalize(text: String): String {
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFKD)
        val sb = StringBuilder(decomposed.length)
        for (ch in decomposed) {
            val type = Character.getType(ch)
            if (type == Character.NON_SPACING_MARK.toInt() ||
                type == Character.COMBINING_SPACING_MARK.toInt() ||
                type == Character.ENCLOSING_MARK.toInt()
            ) {
                continue
            }
            if (!ch.isLetterOrDigit() && ch != '@') continue
            sb.append(skeleton(ch.lowercaseChar()))
        }
        return sb.toString()
    }

    private fun customWords(): List<String> {
        val raw = MawConfig.stringValue("exd_radar_words")
        if (raw.isBlank()) return emptyList()
        return raw.split(Regex("[,;\\n]"))
            .map { normalize(it) }
            .filter { it.length >= 3 }
    }

    private fun selfNames(account: Int): List<String> {
        if (!MawConfig.boolValue("exd_radar_name")) return emptyList()
        val self: TLRPC.User = UserConfig.getInstance(account).currentUser ?: return emptyList()
        val raw = mutableListOf<String>()
        self.first_name?.let { raw.add(it) }
        self.last_name?.let { raw.add(it) }
        self.username?.let { raw.add(it) }
        val full = listOfNotNull(self.first_name, self.last_name).joinToString(" ")
        if (full.isNotBlank()) raw.add(full)
        return raw.map { normalize(it) }.filter { it.length >= 3 }.distinct()
    }

    @JvmStatic
    @JvmOverloads
    fun matches(text: String?, isOutgoing: Boolean, isSelfChat: Boolean, account: Int = UserConfig.selectedAccount): Boolean {
        if (!MawConfig.boolValue("exd_keyword_radar") || isOutgoing || isSelfChat || text.isNullOrBlank()) {
            return false
        }
        val norm = normalize(text)
        for (w in customWords()) {
            if (norm.contains(w)) return true
        }
        val names = selfNames(account)
        if (names.isEmpty()) return false
        for (n in names) {
            if (norm.contains(n)) return true
        }
        val tokens = text.split(Regex("""[\s,.!?;:()\[\]{}"'«»]+"""))
            .map { normalize(it) }
            .filter { it.length >= 4 }
        for (token in tokens) {
            for (name in names) {
                if (name.length >= 4 &&
                    (name.startsWith(token) || token.startsWith(name)) &&
                    token.length * 5 >= name.length * 3
                ) {
                    return true
                }
            }
        }
        return false
    }
}

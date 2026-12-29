package com.exteragram.messenger.plugins

import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Read one small, complete Python source file. Never unpack, import or execute it. */
internal object MawPluginReview {
    const val LIMIT = 7200

    fun source(snapshot: File, hash: String): String? {
        if (!snapshot.extension.equals("plugin", ignoreCase = true) || snapshot.length() !in 1L..LIMIT.toLong()) return null
        return try {
            val buffer = ByteArray(LIMIT + 1)
            var count = 0
            snapshot.inputStream().use { input ->
                while (count <= LIMIT) {
                    val n = input.read(buffer, count, buffer.size - count)
                    if (n < 0) break
                    if (n == 0) return null
                    count += n
                }
            }
            if (count !in 1..LIMIT) return null
            val bytes = buffer.copyOf(count)
            val actual = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            if (!actual.equals(hash, ignoreCase = true)) return null
            val text = bytes.decodeToString(throwOnInvalidSequence = true)
            text.takeUnless { it.isBlank() || it.any { c ->
                (c.isISOControl() && c !in "\r\n\t") || c in '\u202a'..'\u202e' || c in '\u2066'..'\u2069'
            } }
        } catch (_: IOException) {
            null
        }
    }
}

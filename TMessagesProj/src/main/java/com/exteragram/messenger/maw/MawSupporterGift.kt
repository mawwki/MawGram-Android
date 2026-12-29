package com.exteragram.messenger.maw

import org.json.JSONObject
import java.util.Locale

/** Public Komaru metadata, independent of Telegram Stars and the Control catalog. */
data class MawSupporterGift(
    val number: Int,
    val recipientId: Long,
    val issuerId: Long,
    val tier: String,
    val message: String,
    val issuedAt: Long,
    val revision: Int
) {
    fun toJson(): String = JSONObject()
        .put("number", number).put("recipient_id", recipientId).put("issuer_id", issuerId)
        .put("tier", tier).put("message", message).put("issued_at", issuedAt)
        .put("status", "active").put("revision", revision).toString()

    companion object {
        private val ids = 1L..9_999_999_999_999L
        private val tiers = setOf("silver", "gold", "diamond")
        private val controls = Regex("[\\p{Cc}\\u202A-\\u202E\\u2066-\\u2069]")

        private fun JSONObject.integer(key: String, default: Long = -1L): Long =
            if (!has(key)) default else opt(key)?.toString()?.toLongOrNull() ?: -1L

        fun parse(item: JSONObject, userId: Long): MawSupporterGift? {
            if (userId !in ids || item.integer("recipient_id") != userId) return null
            val number = item.integer("number")
            val issuer = item.integer("issuer_id", 0)
            val issued = item.integer("issued_at", 0)
            val revision = item.integer("revision", 0)
            if (number !in 1L..Int.MAX_VALUE || issuer !in 0..ids.last ||
                revision !in 0L..Int.MAX_VALUE || issued !in 0L..253402300799L) return null
            // Desktop responses use art_key and omit status. Explicit revocations must win.
            if (item.has("status") && !item.optString("status").equals("active", true)) return null
            val tier = item.optString("art_key", "").ifBlank { item.optString("tier", "") }
                .trim().lowercase(Locale.US)
            if (tier !in tiers) return null
            val text = (item.opt("message") as? String).orEmpty()
                .replace(controls, " ").trim().take(200).trimEnd { it.isHighSurrogate() }
            return MawSupporterGift(number.toInt(), userId, issuer, tier, text, issued, revision.toInt())
        }

        /** Null means confirmed absence. Invalid responses throw so they cannot erase the last good cache. */
        fun select(root: JSONObject, userId: Long): MawSupporterGift? {
            require(userId in ids && (!root.has("ok") || root.opt("ok") == true))
            require(root.integer("recipient_id", userId) == userId)
            val items = root.getJSONArray("gifts")
            var best: MawSupporterGift? = null
            var revoked = false
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                if (item.integer("recipient_id") != userId) continue
                if (item.optString("status").equals("revoked", true)) revoked = true
                val candidate = parse(item, userId) ?: continue
                if (best == null || candidate.number < best.number) best = candidate
            }
            require(best != null || revoked || items.length() == 0)
            return best
        }
    }
}

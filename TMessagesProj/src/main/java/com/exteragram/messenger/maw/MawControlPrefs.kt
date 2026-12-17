package com.exteragram.messenger.maw

import android.content.Context
import org.telegram.messenger.ApplicationLoader
import java.util.UUID

/**
 * Private state for the second API server (MawGram Control).
 *
 * Nothing here is exported or synced: the stable installation id is generated locally and
 * device tokens are kept separate per Telegram account. Connection settings and the client key
 * come only from BuildConfig (ignored API_KEYS), never from user-editable preferences.
 */
object MawControlPrefs {

    private const val PREFS_NAME = "mawcontrol_prefs"
    private const val KEY_DEVICE_ID = "device_id"
    private const val KEY_CLIENT_KEY_PREFIX = "client_key_"
    private const val KEY_DEVICE_TOKEN_PREFIX = "device_token_"
    private const val KEY_LAST_BAN_ID_PREFIX = "last_ban_id_"
    private const val KEY_BADGE_PREFIX = "badge_"
    private const val KEY_GIFT_CATALOG = "gift_catalog_json"

    private fun get(): android.content.SharedPreferences? {
        val ctx: Context = ApplicationLoader.applicationContext ?: return null
        return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    /** Stable installation id; empty when private storage is unavailable (fail-closed). */
    fun deviceId(): String {
        val prefs = get() ?: return ""
        val existing = prefs.getString(KEY_DEVICE_ID, "").orEmpty().trim()
        if (existing.length in 4..128) return existing
        val generated = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_DEVICE_ID, generated).apply()
        return generated
    }

    /** Per-phone client key issued by /v1/auth/register. */
    fun clientKey(account: Int): String =
        get()?.getString(KEY_CLIENT_KEY_PREFIX + account, "")?.trim().orEmpty()

    fun setClientKey(account: Int, key: String) {
        get()?.edit()?.putString(KEY_CLIENT_KEY_PREFIX + account, key.trim())?.apply()
    }

    fun clearClientKey(account: Int) {
        get()?.edit()?.remove(KEY_CLIENT_KEY_PREFIX + account)?.apply()
    }

    fun deviceToken(account: Int): String =
        get()?.getString(KEY_DEVICE_TOKEN_PREFIX + account, "")?.trim().orEmpty()

    fun setDeviceToken(account: Int, token: String) {
        get()?.edit()?.putString(KEY_DEVICE_TOKEN_PREFIX + account, token.trim())?.apply()
    }

    fun clearDeviceToken(account: Int) {
        get()?.edit()?.remove(KEY_DEVICE_TOKEN_PREFIX + account)?.apply()
    }

    fun lastBanId(account: Int): Long =
        get()?.getLong(KEY_LAST_BAN_ID_PREFIX + account, 0L) ?: 0L

    fun setLastBanId(account: Int, id: Long) {
        get()?.edit()?.putLong(KEY_LAST_BAN_ID_PREFIX + account, id)?.apply()
    }

    /** Cached public badges (gift tier + banned flag) of a Telegram user id. */
    fun badgeJson(userId: Long): String =
        get()?.getString(KEY_BADGE_PREFIX + userId, "")?.trim().orEmpty()

    fun setBadgeJson(userId: Long, json: String) {
        get()?.edit()?.putString(KEY_BADGE_PREFIX + userId, json)?.apply()
    }

    /** Cached server gift catalog (validated JSON array of catalog entries). */
    fun giftCatalogJson(): String =
        get()?.getString(KEY_GIFT_CATALOG, "")?.trim().orEmpty()

    fun setGiftCatalogJson(json: String) {
        get()?.edit()?.putString(KEY_GIFT_CATALOG, json)?.apply()
    }
}

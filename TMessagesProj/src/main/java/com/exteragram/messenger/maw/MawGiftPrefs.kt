package com.exteragram.messenger.maw

import android.content.Context
import android.content.SharedPreferences
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.BuildConfig

/**
 * Fixed MawGift connection settings plus private small caches.
 *
 * The MawGift API is a single official service: proxy and issuer token come only from
 * BuildConfig (ignored API_KEYS), never from user-editable preferences and never from
 * MawConfig, which can be exported or synced.
 */
object MawGiftPrefs {

    private const val PREFS_NAME = "mawgift_prefs"

    const val PROXY_TYPE_HTTP = 0
    const val PROXY_TYPE_SOCKS5 = 1

    private const val KEY_TIERS_JSON = "tiers_json"
    private const val KEY_TIERS_FETCHED_AT = "tiers_fetched_at"
    private const val KEY_LAST_MOD_REV_PREFIX = "mod_last_rev_"
    private const val KEY_GIFT_PREFIX = "gift_"
    private const val KEY_ASSET_ETAG_PREFIX = "asset_etag_"
    private const val KEY_ASSET_URL_PREFIX = "asset_url_"
    private const val KEY_ASSET_CHECKED_AT_PREFIX = "asset_checked_"

    fun get(): SharedPreferences? {
        val ctx: Context = ApplicationLoader.applicationContext ?: return null
        return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun proxyType(): Int = when (BuildConfig.MAWGIFT_PROXY_TYPE.trim().uppercase()) {
        "SOCKS5", "SOCKS" -> PROXY_TYPE_SOCKS5
        else -> PROXY_TYPE_HTTP
    }

    fun proxyHost(): String = BuildConfig.MAWGIFT_PROXY_HOST.trim()

    fun proxyPort(): Int = BuildConfig.MAWGIFT_PROXY_PORT

    fun proxyUser(): String = BuildConfig.MAWGIFT_PROXY_USER.trim()

    fun proxyPass(): String = BuildConfig.MAWGIFT_PROXY_PASS

    /** Required for private API operations. Public recipient lookups also support the Desktop endpoint. */
    fun isProxyConfigured(): Boolean {
        val host = proxyHost()
        val port = proxyPort()
        return host.isNotEmpty() && port in 1..65535 && !host.contains(' ') && !host.contains('/')
    }

    fun tiersJson(): String = get()?.getString(KEY_TIERS_JSON, "")?.trim().orEmpty()

    fun setTiersJson(json: String) {
        get()?.edit()?.putString(KEY_TIERS_JSON, json)?.apply()
    }

    fun tiersFetchedAt(): Long = get()?.getLong(KEY_TIERS_FETCHED_AT, 0L) ?: 0L

    fun setTiersFetchedAt(ms: Long) {
        get()?.edit()?.putLong(KEY_TIERS_FETCHED_AT, ms)?.apply()
    }

    fun lastModerationRevision(userId: Long): Int =
        get()?.getInt(KEY_LAST_MOD_REV_PREFIX + userId, -1) ?: -1

    fun setLastModerationRevision(userId: Long, revision: Int) {
        get()?.edit()?.putInt(KEY_LAST_MOD_REV_PREFIX + userId, revision)?.apply()
    }

    fun giftJson(viewer: Long, userId: Long): String {
        val prefs = get() ?: return ""
        val key = "${KEY_GIFT_PREFIX}${viewer}_$userId"
        // Migrate the old public, recipient-only record on first access.
        val legacy = KEY_GIFT_PREFIX + userId
        val json = prefs.getString(key, null) ?: prefs.getString(legacy, null) ?: return ""
        if (prefs.contains(legacy)) prefs.edit().putString(key, json).remove(legacy).apply()
        return json
    }

    fun setGiftJson(viewer: Long, userId: Long, json: String?) {
        get()?.edit()?.putString("${KEY_GIFT_PREFIX}${viewer}_$userId", json)?.apply()
    }

    /** Called only on the public cache queue so logout never enumerates preferences on the UI thread. */
    fun clearViewer(viewer: Long) {
        if (viewer <= 0) return
        val prefs = get() ?: return
        val prefix = "${KEY_GIFT_PREFIX}${viewer}_"
        val editor = prefs.edit()
        for (key in prefs.all.keys) if (key.startsWith(prefix)) editor.remove(key)
        editor.remove("desktop_$viewer").apply()
    }

    fun assetEtag(key: String): String = get()?.getString(KEY_ASSET_ETAG_PREFIX + key, "")?.trim().orEmpty()

    fun setAssetEtag(key: String, etag: String) {
        get()?.edit()?.putString(KEY_ASSET_ETAG_PREFIX + key, etag)?.apply()
    }

    /** Source URL the cached asset for [key] was downloaded from (detects server URL changes). */
    fun assetUrl(key: String): String = get()?.getString(KEY_ASSET_URL_PREFIX + key, "")?.trim().orEmpty()

    fun setAssetUrl(key: String, url: String) {
        get()?.edit()?.putString(KEY_ASSET_URL_PREFIX + key, url)?.apply()
    }

    fun assetCheckedAt(key: String): Long = get()?.getLong(KEY_ASSET_CHECKED_AT_PREFIX + key, 0L) ?: 0L

    fun setAssetCheckedAt(key: String, ms: Long) {
        get()?.edit()?.putLong(KEY_ASSET_CHECKED_AT_PREFIX + key, ms)?.apply()
    }
}

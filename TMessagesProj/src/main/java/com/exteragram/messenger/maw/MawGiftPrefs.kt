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
    private const val KEY_LAST_MOD_REV_PREFIX = "mod_last_rev_"
    private const val KEY_GIFT_PREFIX = "gift_"
    private const val KEY_ASSET_ETAG_PREFIX = "asset_etag_"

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

    fun token(): String = BuildConfig.MAWGIFT_TOKEN.trim()

    /** Fail-closed: without a valid build-time proxy the API is completely disabled. */
    fun isProxyConfigured(): Boolean {
        val host = proxyHost()
        val port = proxyPort()
        return host.isNotEmpty() && port in 1..65535 && !host.contains(' ') && !host.contains('/')
    }

    fun tiersJson(): String = get()?.getString(KEY_TIERS_JSON, "")?.trim().orEmpty()

    fun setTiersJson(json: String) {
        get()?.edit()?.putString(KEY_TIERS_JSON, json)?.apply()
    }

    fun lastModerationRevision(userId: Long): Int =
        get()?.getInt(KEY_LAST_MOD_REV_PREFIX + userId, -1) ?: -1

    fun setLastModerationRevision(userId: Long, revision: Int) {
        get()?.edit()?.putInt(KEY_LAST_MOD_REV_PREFIX + userId, revision)?.apply()
    }

    fun giftJson(userId: Long): String = get()?.getString(KEY_GIFT_PREFIX + userId, "")?.trim().orEmpty()

    fun setGiftJson(userId: Long, json: String) {
        get()?.edit()?.putString(KEY_GIFT_PREFIX + userId, json)?.apply()
    }

    fun assetEtag(key: String): String = get()?.getString(KEY_ASSET_ETAG_PREFIX + key, "")?.trim().orEmpty()

    fun setAssetEtag(key: String, etag: String) {
        get()?.edit()?.putString(KEY_ASSET_ETAG_PREFIX + key, etag)?.apply()
    }
}

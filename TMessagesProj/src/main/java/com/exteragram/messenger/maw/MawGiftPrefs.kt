package com.exteragram.messenger.maw

import android.content.Context
import android.content.SharedPreferences
import org.telegram.messenger.ApplicationLoader

/**
 * Private storage for MawGift API settings and small caches.
 * Deliberately kept out of [MawConfig]: the config is exported/synced and must never contain
 * the issuer token or proxy credentials.
 */
object MawGiftPrefs {

    private const val PREFS_NAME = "mawgift_prefs"

    const val PROXY_TYPE_HTTP = 0
    const val PROXY_TYPE_SOCKS5 = 1

    private const val KEY_PROXY_TYPE = "proxy_type"
    private const val KEY_PROXY_HOST = "proxy_host"
    private const val KEY_PROXY_PORT = "proxy_port"
    private const val KEY_PROXY_USER = "proxy_user"
    private const val KEY_PROXY_PASS = "proxy_pass"
    private const val KEY_TOKEN = "token"
    private const val KEY_TIERS_JSON = "tiers_json"
    private const val KEY_LAST_MOD_REV_PREFIX = "mod_last_rev_"
    private const val KEY_GIFT_PREFIX = "gift_"
    private const val KEY_ASSET_ETAG_PREFIX = "asset_etag_"

    fun get(): SharedPreferences? {
        val ctx: Context = ApplicationLoader.applicationContext ?: return null
        return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun proxyType(): Int = (get()?.getInt(KEY_PROXY_TYPE, PROXY_TYPE_HTTP) ?: PROXY_TYPE_HTTP).coerceIn(0, 1)

    fun proxyHost(): String = get()?.getString(KEY_PROXY_HOST, "")?.trim().orEmpty()

    fun proxyPort(): Int = get()?.getInt(KEY_PROXY_PORT, 0) ?: 0

    fun proxyUser(): String = get()?.getString(KEY_PROXY_USER, "")?.trim().orEmpty()

    fun proxyPass(): String = get()?.getString(KEY_PROXY_PASS, "").orEmpty()

    fun setProxyType(type: Int) {
        get()?.edit()?.putInt(KEY_PROXY_TYPE, type.coerceIn(0, 1))?.apply()
    }

    fun setProxyHost(host: String) {
        get()?.edit()?.putString(KEY_PROXY_HOST, host.trim())?.apply()
    }

    fun setProxyPort(port: Int) {
        get()?.edit()?.putInt(KEY_PROXY_PORT, port.coerceIn(0, 65535))?.apply()
    }

    fun setProxyUser(user: String) {
        get()?.edit()?.putString(KEY_PROXY_USER, user.trim())?.apply()
    }

    fun setProxyPass(pass: String) {
        get()?.edit()?.putString(KEY_PROXY_PASS, pass)?.apply()
    }

    fun clearProxy() {
        get()?.edit()
            ?.remove(KEY_PROXY_HOST)
            ?.remove(KEY_PROXY_PORT)
            ?.remove(KEY_PROXY_USER)
            ?.remove(KEY_PROXY_PASS)
            ?.apply()
    }

    /** Fail-closed: without a valid proxy host/port the API is completely disabled. */
    fun isProxyConfigured(): Boolean {
        val host = proxyHost()
        val port = proxyPort()
        return host.isNotEmpty() && port in 1..65535 && !host.contains(' ') && !host.contains('/')
    }

    fun token(): String = get()?.getString(KEY_TOKEN, "")?.trim().orEmpty()

    fun setToken(token: String) {
        get()?.edit()?.putString(KEY_TOKEN, token.trim())?.apply()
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

package com.exteragram.messenger.maw

import android.graphics.drawable.Drawable
import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.UserConfig
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Cache and background loader for per-user badges served by the second API
 * (MawGram Control): the active MawGram gift tier and the "banned" flag.
 *
 * Any user's badges are looked up by Telegram user id via
 * GET /v1/client/badges/{account_id}; responses are strictly validated
 * (tier whitelist, bounded text) and cached in private prefs. Networking goes
 * only through [MawControlApi] (proxy-only, fail-closed).
 */
object MawControlBadges {

    private const val RETRY_MS = 60_000L
    private val TIERS = setOf("silver", "gold", "diamond")

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "MawControlBadges").apply { isDaemon = true }
    }

    data class Badge(val tier: String?, val message: String, val banned: Boolean, val issuedAt: String = "")

    private val cache = ConcurrentHashMap<Long, Badge>()
    private val loaded = ConcurrentHashMap.newKeySet<Long>()
    private val attemptAt = ConcurrentHashMap<Long, Long>()
    private val loading = ConcurrentHashMap.newKeySet<Long>()

    @JvmStatic
    fun isBanned(userId: Long): Boolean {
        if (userId !in 1L..9_999_999_999_999L) return false
        ensure(userId)
        return badge(userId)?.banned == true
    }

    @JvmStatic
    fun giftTier(userId: Long): String? {
        if (userId !in 1L..9_999_999_999_999L) return null
        ensure(userId)
        return badge(userId)?.tier
    }

    /** Active second-API gift of the user (tier + message + issued_at), or null. */
    @JvmStatic
    fun gift(userId: Long): Badge? {
        if (userId !in 1L..9_999_999_999_999L) return null
        ensure(userId)
        val b = badge(userId) ?: return null
        return if (b.tier != null) b else null
    }

    @JvmStatic
    fun hasGift(userId: Long): Boolean = gift(userId) != null

    fun giftMessage(userId: Long): String = badge(userId)?.message.orEmpty()

    /** Gift badge drawable for the user's active second-API gift, or null. */
    @JvmStatic
    fun giftDrawable(account: Int, userId: Long, sizePx: Int): Drawable? {
        val tier = giftTier(userId) ?: return null
        return MawGiftTierDrawable(tier, sizePx)
    }

    /** Red crossed-out circle badge for a banned account. */
    @JvmStatic
    fun bannedDrawable(sizePx: Int): Drawable = MawProhibitionDrawable(sizePx)

    private fun badge(userId: Long): Badge? {
        cache[userId]?.let { return it }
        if (loaded.contains(userId)) return null
        val json = MawControlPrefs.badgeJson(userId)
        var parsed: Badge? = null
        if (json.isNotEmpty()) {
            try {
                val o = JSONObject(json)
                val t = MawControlApi.sanitizeText(o.optString("tier", ""), 16).lowercase(Locale.US)
                val tier = if (t in TIERS) t else null
                val message = MawControlApi.sanitizeText(o.optString("message", ""), 200)
                val issuedAt = MawControlApi.sanitizeText(o.optString("issued_at", ""), 32)
                parsed = Badge(tier, message, o.optBoolean("banned", false), issuedAt)
            } catch (_: Throwable) {
            }
        }
        loaded.add(userId)
        if (parsed != null) cache[userId] = parsed
        return parsed
    }

    private fun credentials(): Pair<String, String>? {
        val selected = UserConfig.selectedAccount
        val order = ArrayList<Int>()
        if (selected in 0 until UserConfig.MAX_ACCOUNT_COUNT) order.add(selected)
        for (i in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            if (i != selected) order.add(i)
        }
        for (idx in order) {
            val key = MawControlPrefs.clientKey(idx)
            val token = MawControlPrefs.deviceToken(idx)
            if (key.isNotEmpty() && token.isNotEmpty()) return key to token
        }
        return null
    }

    private fun ensure(userId: Long) {
        if (!MawControlApi.isNetworkEnabled()) return
        val now = System.currentTimeMillis()
        val last = attemptAt[userId] ?: 0L
        if (last != 0L && now - last < RETRY_MS) return
        attemptAt[userId] = now
        if (!loading.add(userId)) return
        executor.execute {
            try {
                val creds = credentials()
                if (creds == null) {
                    // Not registered/logged in yet: retry as soon as credentials appear.
                    attemptAt.remove(userId)
                    return@execute
                }
                val resp = MawControlApi.fetchBadges(creds.first, creds.second, userId)
                if (!resp.ok || resp.badge == null) {
                    if (resp.code == 401) attemptAt.remove(userId)
                    return@execute
                }
                val info = resp.badge!!
                val b = Badge(info.tier, info.message, info.banned, info.issuedAt)
                cache[userId] = b
                loaded.add(userId)
                val json = JSONObject().apply {
                    if (b.tier != null) put("tier", b.tier)
                    if (b.message.isNotEmpty()) put("message", b.message)
                    if (b.issuedAt.isNotEmpty()) put("issued_at", b.issuedAt)
                    put("banned", b.banned)
                }.toString()
                MawControlPrefs.setBadgeJson(userId, json)
                notifyUi()
            } catch (t: Throwable) {
                FileLog.e("MawControlBadges ensure failed", t)
            } finally {
                loading.remove(userId)
            }
        }
    }

    private fun notifyUi() {
        AndroidUtilities.runOnUIThread {
            try {
                val acc = UserConfig.selectedAccount
                NotificationCenter.getInstance(acc).postNotificationName(
                    NotificationCenter.updateInterfaces,
                    MessagesController.UPDATE_MASK_EMOJI_STATUS or MessagesController.UPDATE_MASK_NAME
                )
            } catch (t: Throwable) {
                FileLog.e("MawControlBadges notifyUi", t)
            }
        }
    }
}

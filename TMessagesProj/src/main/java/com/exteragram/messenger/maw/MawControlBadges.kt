package com.exteragram.messenger.maw

import android.graphics.Color
import android.graphics.drawable.Drawable
import org.json.JSONArray
import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.UserConfig
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Cache and background loader for per-user badges served by the second API
 * (MawGram Control): the active MawGram gift tier and the "banned" flag.
 *
 * Any user's badges are looked up by Telegram user id via
 * GET /v1/client/badges/{account_id}; responses are strictly validated
 * (tier whitelist, bounded text) and cached in private prefs. Networking goes
 * only through [MawControlApi] (direct connection, fail-closed).
 *
 * The gift catalog (name, accent colours, art/animation URLs) is also served by the
 * second API and cached in private prefs; catalog art bytes are fetched on demand and
 * kept in memory only. UI listeners are notified on the main thread whenever badges,
 * catalog or art change.
 */
object MawControlBadges {

    private const val RETRY_MS = 60_000L
    private const val MEDIA_RETRY_MS = 60_000L
    private const val CATALOG_RETRY_MS = 60_000L
    private const val CATALOG_TTL_MS = 6 * 60 * 60 * 1000L
    private const val MEDIA_TTL_MS = 6 * 60 * 60 * 1000L
    private val TIERS = setOf("silver", "gold", "diamond")

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "MawControlBadges").apply { isDaemon = true }
    }

    data class Badge(
        val tier: String?,
        val message: String,
        val banned: Boolean,
        val issuedAt: String = "",
        val number: Int = 0,
        val artKey: String = "",
        val status: String = "active"
    )

    private val cache = ConcurrentHashMap<Long, Badge>()
    private val loaded = ConcurrentHashMap.newKeySet<Long>()
    private val attemptAt = ConcurrentHashMap<Long, Long>()
    private val loading = ConcurrentHashMap.newKeySet<Long>()

    // --- Server-driven gift catalog + art ---
    @Volatile
    private var catalog: List<MawControlApi.GiftTierInfo> = emptyList()
    @Volatile
    private var catalogLoaded = false
    private val catalogLock = Any()
    private val catalogAttemptAt = AtomicLong(0L)
    private val catalogLoading = AtomicBoolean(false)
    private val artCache = ConcurrentHashMap<String, ByteArray>()
    private val animCache = ConcurrentHashMap<String, ByteArray>()
    private val artSource = ConcurrentHashMap<String, String>()
    private val animSource = ConcurrentHashMap<String, String>()
    private val artCheckedAt = ConcurrentHashMap<String, Long>()
    private val animCheckedAt = ConcurrentHashMap<String, Long>()
    private val artLoading = ConcurrentHashMap.newKeySet<String>()
    private val animLoading = ConcurrentHashMap.newKeySet<String>()
    private val mediaAttemptAt = ConcurrentHashMap<String, Long>()

    private val listeners = CopyOnWriteArrayList<Runnable>()
    private val mediaVersionCounter = java.util.concurrent.atomic.AtomicInteger(0)

    /** Registers a main-thread callback fired when badges / catalog / gift art change. */
    @JvmStatic
    fun addListener(listener: Runnable) {
        if (!listeners.contains(listener)) listeners.add(listener)
    }

    @JvmStatic
    fun removeListener(listener: Runnable) {
        listeners.remove(listener)
    }

    /** Increases whenever gift catalog or art changes (useful to force adapter rebinds). */
    @JvmStatic
    fun mediaVersion(): Int = mediaVersionCounter.get()

    @JvmStatic
    fun isBanned(userId: Long): Boolean {
        if (userId !in 1L..9_999_999_999_999L) return false
        ensure(userId)
        return badge(userId)?.banned == true
    }

    @JvmStatic
    fun giftTier(userId: Long): String? {
        if (userId !in 1L..9_999_999_999_999L) return null
        return gift(userId)?.tier
    }

    /** Active second-API gift of the user (tier + message + issued_at), or null. */
    @JvmStatic
    fun gift(userId: Long): Badge? {
        if (userId !in 1L..9_999_999_999_999L) return null
        ensure(userId)
        val b = badge(userId) ?: return null
        return b.takeIf { it.tier != null && it.status == "active" }
    }

    @JvmStatic
    fun hasGift(userId: Long): Boolean = gift(userId) != null

    fun giftMessage(userId: Long): String = gift(userId)?.message.orEmpty()

    /** Forces a fresh badge lookup for the user (bypasses the retry window), e.g. when a profile opens. */
    @JvmStatic
    fun refresh(userId: Long) {
        if (userId !in 1L..9_999_999_999_999L) return
        attemptAt.remove(userId)
        ensure(userId)
    }

    /** Gift badge drawable for the user's active second-API gift, or null. */
    @JvmStatic
    fun giftDrawable(account: Int, userId: Long, sizePx: Int): Drawable? {
        val tier = giftTier(userId) ?: return null
        return MawGiftTierDrawable(tier, sizePx)
    }

    /** Red crossed-out circle badge for a banned account. */
    @JvmStatic
    fun bannedDrawable(sizePx: Int): Drawable = MawProhibitionDrawable(sizePx)

    // --- Catalog / art accessors (server-driven) ---

    /** Loads the cached catalog from prefs once; network refresh happens in [ensureCatalog]. */
    private fun loadCatalogFromPrefsOnce() {
        if (catalogLoaded) return
        synchronized(catalogLock) {
            if (catalogLoaded) return
            val json = MawControlPrefs.giftCatalogJson()
            if (json.isNotEmpty()) {
                try {
                    catalog = MawControlApi.parseCatalogItems(JSONArray(json))
                } catch (_: Throwable) {
                    catalog = emptyList()
                }
            }
            catalogLoaded = true
        }
    }

    /** Makes sure the server gift catalog is loaded and periodically refreshed. */
    @JvmStatic
    fun ensureCatalog() {
        if (!MawControlApi.isNetworkEnabled()) return
        loadCatalogFromPrefsOnce()
        val now = System.currentTimeMillis()
        val last = catalogAttemptAt.get()
        val window = if (catalog.isEmpty()) CATALOG_RETRY_MS else CATALOG_TTL_MS
        if (last != 0L && now - last < window) return
        if (!catalogLoading.compareAndSet(false, true)) return
        catalogAttemptAt.set(now)
        executor.execute {
            try {
                val creds = credentials()
                if (creds == null) {
                    catalogAttemptAt.set(0L)
                    return@execute
                }
                val resp = MawControlApi.fetchGiftCatalog(creds.first, creds.second)
                if (resp.code == 401) catalogAttemptAt.set(0L)
                if (resp.ok && resp.items.isNotEmpty()) {
                    catalog = resp.items
                    catalogLoaded = true
                    MawControlPrefs.setGiftCatalogJson(MawControlApi.serializeCatalog(resp.items))
                    bumpMediaAndNotify()
                }
            } catch (t: Throwable) {
                FileLog.e("MawControlBadges catalog failed", t)
            } finally {
                catalogLoading.set(false)
            }
        }
    }

    /** Catalog entry for a tier (key, name, colours, asset URLs), or null if unknown/not loaded yet. */
    @JvmStatic
    fun catalogEntry(tier: String?): MawControlApi.GiftTierInfo? {
        val t = tier?.lowercase(Locale.US) ?: return null
        if (t !in TIERS) return null
        ensureCatalog()
        return catalog.firstOrNull { it.key == t }
    }

    /** Server-provided gift name with a local fallback until the catalog is loaded. */
    @JvmStatic
    fun giftName(tier: String?): String {
        val entry = catalogEntry(tier)
        if (entry != null && entry.name.isNotEmpty()) return entry.name
        return MawGiftTiers.title(tier)
    }

    /** Server-provided accent colour (soft = gradient end) with a local fallback. */
    @JvmStatic
    fun giftColor(tier: String?, soft: Boolean): Int {
        val entry = catalogEntry(tier)
        val hex = if (soft) entry?.accentSoft else entry?.accent
        if (!hex.isNullOrEmpty()) {
            try {
                return Color.parseColor(hex)
            } catch (_: Throwable) {
            }
        }
        return if (soft) MawGiftTiers.colorEnd(tier) else MawGiftTiers.colorStart(tier)
    }

    /** Cached PNG art bytes of the tier (null until loaded). */
    @JvmStatic
    fun giftImage(tier: String?): ByteArray? {
        val t = tier?.lowercase(Locale.US) ?: return null
        return if (t in TIERS) artCache[t] else null
    }

    /** Cached animation bytes of the tier (null when the tier has no animation or it is not loaded). */
    @JvmStatic
    fun giftAnimation(tier: String?): ByteArray? {
        val t = tier?.lowercase(Locale.US) ?: return null
        return if (t in TIERS) animCache[t] else null
    }

    /** Starts background downloads of the catalog art/animation for the tier if needed. */
    @JvmStatic
    fun ensureGiftMedia(tier: String?) {
        val t = tier?.lowercase(Locale.US) ?: return
        if (t !in TIERS) return
        if (!MawControlApi.isNetworkEnabled()) return
        val entry = catalogEntry(t) ?: return
        val now = System.currentTimeMillis()
        if (entry.imageUrl.isNotEmpty()) {
            val cached = artCache.containsKey(t)
            val urlChanged = artSource[t] != null && artSource[t] != entry.imageUrl
            val stale = (artCheckedAt[t] ?: 0L).let { it != 0L && now - it > MEDIA_TTL_MS }
            if (!cached || urlChanged || stale) {
                scheduleMedia("a:$t", entry.imageUrl, artCache, artSource, artCheckedAt, artLoading, now, force = urlChanged)
            }
        }
        val animUrl = entry.animationUrl
        if (animUrl != null && animUrl.isNotEmpty()) {
            val cached = animCache.containsKey(t)
            val urlChanged = animSource[t] != null && animSource[t] != animUrl
            val stale = (animCheckedAt[t] ?: 0L).let { it != 0L && now - it > MEDIA_TTL_MS }
            if (!cached || urlChanged || stale) {
                scheduleMedia("m:$t", animUrl, animCache, animSource, animCheckedAt, animLoading, now, force = urlChanged)
            }
        }
    }

    private fun scheduleMedia(
        key: String,
        url: String,
        cache: ConcurrentHashMap<String, ByteArray>,
        source: ConcurrentHashMap<String, String>,
        checkedAt: ConcurrentHashMap<String, Long>,
        loadingSet: MutableSet<String>,
        now: Long,
        force: Boolean
    ) {
        val tier = key.substring(2)
        val last = mediaAttemptAt[key] ?: 0L
        if (!force && last != 0L && now - last < MEDIA_RETRY_MS) return
        if (!loadingSet.add(key)) return
        mediaAttemptAt[key] = now
        executor.execute {
            try {
                val bytes = MawControlApi.fetchAsset(url)
                if (bytes != null && bytes.isNotEmpty()) {
                    cache[tier] = bytes
                    source[tier] = url
                    checkedAt[tier] = System.currentTimeMillis()
                    mediaAttemptAt.remove(key)
                    bumpMediaAndNotify()
                }
            } catch (t: Throwable) {
                FileLog.e("MawControlBadges media failed", t)
            } finally {
                loadingSet.remove(key)
            }
        }
    }

    private fun bumpMediaAndNotify() {
        mediaVersionCounter.incrementAndGet()
        notifyUi()
    }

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
                val number = o.optInt("number", 0).coerceIn(0, 9_999_999)
                val ak = MawControlApi.sanitizeText(o.optString("art_key", ""), 32).lowercase(Locale.US)
                val artKey = if (ak in TIERS) ak else (tier ?: "")
                val st = MawControlApi.sanitizeText(o.optString("status", ""), 16).lowercase(Locale.US)
                val status = if (st == "active" || st == "revoked") st else "active"
                parsed = Badge(tier, message, o.optBoolean("banned", false), issuedAt, number, artKey, status)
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
                val artKey = info.artKey.ifEmpty { info.tier ?: "" }
                val b = Badge(info.tier, info.message, info.banned, info.issuedAt, info.number, artKey, info.status)
                cache[userId] = b
                loaded.add(userId)
                val json = JSONObject().apply {
                    if (b.tier != null) put("tier", b.tier)
                    if (b.message.isNotEmpty()) put("message", b.message)
                    if (b.issuedAt.isNotEmpty()) put("issued_at", b.issuedAt)
                    if (b.number > 0) put("number", b.number)
                    if (b.artKey.isNotEmpty()) put("art_key", b.artKey)
                    put("status", b.status)
                    put("banned", b.banned)
                }.toString()
                MawControlPrefs.setBadgeJson(userId, json)
                notifyUi()
                if (b.tier != null && b.status == "active") {
                    ensureCatalog()
                    ensureGiftMedia(b.tier)
                }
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
                for (listener in listeners) {
                    try {
                        listener.run()
                    } catch (t: Throwable) {
                        FileLog.e("MawControlBadges listener", t)
                    }
                }
            } catch (t: Throwable) {
                FileLog.e("MawControlBadges listeners", t)
            }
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

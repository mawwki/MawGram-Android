package com.exteragram.messenger.maw

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Drawable
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.BuildConfig
import org.telegram.messenger.FileLog
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.UserConfig
import org.telegram.messenger.R
import android.os.SystemClock
import android.util.LruCache
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Cache and background loader for MawGift tiers, public gifts and tier artwork.
 * Only open profiles and attached, visible names request public Desktop metadata.
 */
object MawGiftStore {

    private const val GIFT_RETRY_MS = 10_000L
    private const val ASSET_RETRY_MS = 60_000L
    private const val ASSET_CHECK_MS = 10 * 60 * 1000L
    private const val TIERS_TTL_MS = 10 * 60 * 1000L
    private const val ASSET_DIR = "mawgift_assets"

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "MawGiftStore").apply { isDaemon = true }
    }

    @Volatile
    private var tiersCache: List<MawGiftApi.Tier>? = null
    private val tiersLoading = AtomicBoolean(false)

    private data class Key(val account: Int, val viewer: Long, val user: Long)
    private data class Entry(val gift: MawSupporterGift?, val etag: String?, val checked: Long, val retry: Long = 0)
    private val entries = LruCache<Key, Entry>(512)
    // Worker pools are bounded independently so scrolling cannot delay an open profile.
    // A profile can overtake a lookup queued by a row which has since disappeared.
    // Access to these fields is guarded by pending. Both queues may carry the same
    // task, but only the first worker can claim it.
    private class Lookup(var profile: Boolean) {
        var queued: Runnable? = null
        var claimed = false
    }
    private val pending = HashMap<Key, Lookup>()
    private val profileExecutor = Executors.newFixedThreadPool(2)
    private val badgeExecutor = Executors.newFixedThreadPool(4)
    private val diskExecutor = Executors.newSingleThreadExecutor()
    private val localArtwork = ConcurrentHashMap<String, Bitmap>()

    private val bitmaps = ConcurrentHashMap<String, Bitmap>()
    private val assetAttemptAt = ConcurrentHashMap<String, Long>()
    private val assetLoading = ConcurrentHashMap.newKeySet<String>()

    private val modEtag = ConcurrentHashMap<Long, String>()

    // --- Tiers ---

    fun cachedTiers(): List<MawGiftApi.Tier> {
        tiersCache?.let { return it }
        val parsed = MawGiftApi.parseTiersJson(MawGiftPrefs.tiersJson())
        if (parsed.isNotEmpty()) {
            tiersCache = parsed
            return parsed
        }
        return emptyList()
    }

    fun ensureTiers(force: Boolean = false, onDone: ((List<MawGiftApi.Tier>) -> Unit)? = null) {
        val existing = cachedTiers()
        if (!force && existing.isNotEmpty()) {
            onDone?.invoke(existing)
            return
        }
        if (!MawGiftApi.isNetworkEnabled()) {
            onDone?.invoke(existing)
            return
        }
        if (!tiersLoading.compareAndSet(false, true)) {
            if (onDone != null) {
                executor.execute {
                    val t = loadTiersBlocking()
                    AndroidUtilities.runOnUIThread { onDone(t) }
                }
            }
            return
        }
        executor.execute {
            val t = loadTiersBlocking()
            tiersLoading.set(false)
            if (onDone != null) AndroidUtilities.runOnUIThread { onDone(t) }
        }
    }

    private fun loadTiersBlocking(): List<MawGiftApi.Tier> {
        val resp = MawGiftApi.fetchTiers()
        if (resp.ok && resp.tiers != null && resp.tiers.isNotEmpty()) {
            tiersCache = resp.tiers
            try {
                // persist the validated tier structure (only whitelisted fields)
                val root = org.json.JSONObject()
                val arr2 = org.json.JSONArray()
                for (t in resp.tiers) {
                    arr2.put(org.json.JSONObject().apply {
                        put("id", t.id)
                        put("order", t.order)
                        put("name", org.json.JSONObject().apply {
                            put("ru", t.nameRu)
                            put("en", t.nameEn)
                        })
                        put("colors", org.json.JSONObject().apply {
                            put("accent", t.accent)
                            put("accent_soft", t.accentSoft)
                        })
                        put("asset_key", t.assetKey)
                        put("asset_url", t.assetUrl)
                    })
                }
                root.put("tiers", arr2)
                MawGiftPrefs.setTiersJson(root.toString())
                MawGiftPrefs.setTiersFetchedAt(System.currentTimeMillis())
            } catch (t: Throwable) {
                FileLog.e("MawGiftStore: cannot persist tiers", t)
            }
            return resp.tiers
        }
        return cachedTiers()
    }

    private fun tiersStale(): Boolean {
        val fetchedAt = MawGiftPrefs.tiersFetchedAt()
        return fetchedAt <= 0L || System.currentTimeMillis() - fetchedAt > TIERS_TTL_MS
    }

    // --- Gifts ---

    fun giftFor(userId: Long, account: Int): MawSupporterGift? {
        if (BuildConfig.MAWGIFT_DISABLED || userId <= 0 || account !in 0 until UserConfig.MAX_ACCOUNT_COUNT) return null
        val viewer = UserConfig.getInstance(account).getClientUserId()
        if (viewer <= 0) return null
        return entries.get(Key(account, viewer, userId))?.gift
    }

    @JvmStatic
    fun ensureGift(account: Int, userId: Long) {
        request(account, userId, false)
    }

    @JvmStatic
    fun refreshProfile(account: Int, userId: Long) {
        request(account, userId, true)
    }

    @JvmStatic
    fun refreshVisible(account: Int, userId: Long): Long = request(account, userId, false)

    private fun Key.isCurrent() = viewer == UserConfig.getInstance(account).getClientUserId()

    // Publication and logout share one ordering. A late result cannot reinsert
    // an entry after its lookup was cancelled, even if the account slot is reused.
    private fun publish(key: Key, lookup: Lookup, entry: Entry, persist: Boolean = false): Boolean {
        if (!key.isCurrent()) return false
        synchronized(pending) {
            if (pending[key] !== lookup) return false
            entries.put(key, entry)
            if (persist) diskExecutor.execute {
                MawGiftPrefs.setGiftJson(key.viewer, key.user, entry.gift?.toJson())
            }
        }
        return true
    }

    @JvmStatic
    fun clearAccount(account: Int, viewer: Long) {
        if (viewer <= 0 || account !in 0 until UserConfig.MAX_ACCOUNT_COUNT) return
        synchronized(pending) {
            val iterator = pending.keys.iterator()
            while (iterator.hasNext()) {
                val key = iterator.next()
                if (key.account == account && key.viewer == viewer) iterator.remove()
            }
            for (key in entries.snapshot().keys) {
                if (key.account == account && key.viewer == viewer) entries.remove(key)
            }
            diskExecutor.execute { MawGiftPrefs.clearViewer(viewer) }
        }
        modEtag.remove(viewer)
        AndroidUtilities.runOnUIThread { MawGiftBinding.clearAccount(account, viewer) }
    }

    /** Returns the minimum delay until a visible row needs another lookup. */
    private fun request(account: Int, userId: Long, profile: Boolean): Long {
        if (BuildConfig.MAWGIFT_DISABLED || userId !in 1L..9_999_999_999_999L ||
            account !in 0 until UserConfig.MAX_ACCOUNT_COUNT) return 0
        val viewer = UserConfig.getInstance(account).getClientUserId()
        if (viewer <= 0) return 0
        val key = Key(account, viewer, userId)
        val previous = entries.get(key)
        if (previous != null) {
            val now = SystemClock.elapsedRealtime()
            if (previous.retry > now) return previous.retry - now
            val ttl = when {
                profile -> 5_000L
                previous.gift == null -> 180_000L
                else -> 30_000L
            }
            if (previous.checked != 0L && previous.checked + ttl > now) return previous.checked + ttl - now
        }
        val lookup = synchronized(pending) {
            val active = pending[key]
            if (active != null) {
                if (profile && !active.profile) {
                    active.profile = true
                    if (!active.claimed) active.queued?.let { profileExecutor.execute(it) }
                }
                return 2_000L
            }
            Lookup(profile).also { pending[key] = it }
        }
        // Disk work is not queued behind slow network calls, even after a cold launch.
        diskExecutor.execute {
            var dispatched = false
            var cached = previous?.gift
            try {
                if (!key.isCurrent()) return@execute
                if (previous == null) {
                    val json = MawGiftPrefs.giftJson(viewer, userId)
                    cached = if (json.isBlank()) null else runCatching {
                        MawSupporterGift.parse(org.json.JSONObject(json), userId)
                    }.getOrNull()
                    cached?.let { loadArtwork(it.tier) }
                    if (!key.isCurrent()) return@execute
                    if (!publish(key, lookup, Entry(cached, null, 0L))) return@execute
                    if (cached != null) notifyGiftChanged(key)
                }
                val desktop = MawGiftApi.allowsDesktopLookup()
                if (!desktop && !MawGiftApi.isNetworkEnabled()) return@execute
                synchronized(pending) {
                    if (!lookup.profile && !MawGiftBinding.isRequested(account, viewer, userId)) {
                        pending.remove(key, lookup)
                        return@execute
                    }
                }
                if (!ApplicationLoader.isNetworkOnlineFast()) {
                    publish(key, lookup, Entry(cached, previous?.etag, 0L, SystemClock.elapsedRealtime() + GIFT_RETRY_MS))
                    return@execute
                }
                val local = cached
                val task = Runnable fetch@{
                    val current = key.isCurrent()
                    synchronized(pending) {
                        if (pending[key] !== lookup || lookup.claimed) return@fetch
                        lookup.claimed = true
                        lookup.queued = null
                        if (!current || ApplicationLoader.mainInterfaceStopped || !ApplicationLoader.isScreenOn ||
                            !lookup.profile && !MawGiftBinding.isRequested(account, viewer, userId)) {
                            pending.remove(key, lookup)
                            return@fetch
                        }
                    }
                    try {
                        val response = MawGiftApi.fetchGift(userId, previous?.etag, desktop)
                        if (!key.isCurrent()) return@fetch
                        val now = SystemClock.elapsedRealtime()
                        if (response.code == 304) {
                            publish(key, lookup, Entry(local, previous?.etag, now))
                        } else if (!response.ok) {
                            publish(key, lookup, Entry(local, previous?.etag, 0L, now + GIFT_RETRY_MS))
                        } else {
                            val gift = response.gift
                            if (gift != null) loadArtwork(gift.tier)
                            if (!publish(key, lookup, Entry(gift, response.etag, now), local != gift)) return@fetch
                            if (local != gift) notifyGiftChanged(key)
                            if (gift != null && !desktop) {
                                executor.execute {
                                    if (tiersStale()) loadTiersBlocking()
                                    if (loadAssetBlocking(gift.tier)) notifyGiftChanged(key, gift.tier)
                                }
                            }
                        }
                    } catch (e: Exception) {
                        publish(key, lookup, Entry(local, previous?.etag, 0L, SystemClock.elapsedRealtime() + GIFT_RETRY_MS))
                        FileLog.e("MawGiftStore: public lookup failed (${e.javaClass.simpleName})")
                    } finally {
                        synchronized(pending) { pending.remove(key, lookup) }
                    }
                }
                synchronized(pending) {
                    if (pending[key] !== lookup) return@execute
                    lookup.queued = task
                    (if (lookup.profile) profileExecutor else badgeExecutor).execute(task)
                    dispatched = true
                }
            } catch (e: Exception) {
                FileLog.e("MawGiftStore: cache read failed (${e.javaClass.simpleName})")
            } finally {
                if (!dispatched) synchronized(pending) { pending.remove(key, lookup) }
            }
        }
        return 2_000L
    }

    // Same bundled artwork as desktop (Telegram/Resources/art/komaru_*.png).
    @Synchronized
    private fun loadArtwork(tier: String) {
        if (localArtwork.containsKey(tier)) return
        if (MawGiftApi.isNetworkEnabled() && !bitmaps.containsKey(tier)) loadBitmapFromDisk(tier)
        val resId = when (tier) {
            "diamond" -> R.drawable.maw_komaru_diamond
            "gold" -> R.drawable.maw_komaru_gold
            else -> R.drawable.maw_komaru_silver
        }
        BitmapFactory.decodeResource(ApplicationLoader.applicationContext.resources, resId)?.let {
            localArtwork[tier] = it
        }
    }

    @JvmStatic
    fun artwork(tier: String): Bitmap? = bitmaps[tier] ?: localArtwork[tier]

    // --- Assets ---

    private fun assetFile(tierId: String): File? {
        val ctx: Context = ApplicationLoader.applicationContext ?: return null
        val dir = File(ctx.filesDir, ASSET_DIR)
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "$tierId.png")
    }

    private fun loadBitmapFromDisk(tierId: String): Bitmap? {
        return try {
            val f = assetFile(tierId) ?: return null
            if (!f.exists() || f.length() <= 0 || f.length() > MawGiftApi.MAX_IMAGE_BYTES) return null
            val bytes = f.readBytes()
            val bmp = MawGiftApi.decodeBoundedBitmap(bytes, 128)
            if (bmp != null) bitmaps[tierId] = bmp
            bmp
        } catch (_: Throwable) {
            null
        }
    }

    private fun assetUrlForTier(tierId: String): String {
        return cachedTiers().firstOrNull { it.id == tierId }?.assetUrl.orEmpty()
    }

    private fun loadAssetBlocking(tierId: String, force: Boolean = false): Boolean {
        val url = assetUrlForTier(tierId)
        if (url.isEmpty()) return false
        val cachedUrl = MawGiftPrefs.assetUrl(tierId)
        var urlChanged = false
        if (cachedUrl.isNotEmpty() && cachedUrl != url) {
            // The server moved this tier's artwork to another URL: drop the cached image.
            urlChanged = true
            bitmaps.remove(tierId)
            try {
                assetFile(tierId)?.delete()
            } catch (_: Throwable) {
            }
            MawGiftPrefs.setAssetEtag(tierId, "")
            MawGiftPrefs.setAssetCheckedAt(tierId, 0L)
            MawGiftPrefs.setAssetUrl(tierId, url)
        } else if (cachedUrl.isEmpty()) {
            MawGiftPrefs.setAssetUrl(tierId, url)
        }
        val now = System.currentTimeMillis()
        if (!force) {
            if (bitmaps.containsKey(tierId) || loadBitmapFromDisk(tierId) != null) {
                // The image is on disk: revalidate with If-None-Match once in a while so a
                // replacement picture served by the API is picked up without reinstalling.
                val checked = MawGiftPrefs.assetCheckedAt(tierId)
                if (checked == 0L) {
                    // First run after the update: remember the existing disk copy, revalidate later.
                    MawGiftPrefs.setAssetCheckedAt(tierId, now)
                    return false
                }
                if (now - checked < ASSET_CHECK_MS) return false
            }
        } else {
            bitmaps.remove(tierId)
        }
        if (!MawGiftApi.isNetworkEnabled()) return false
        val last = assetAttemptAt[tierId] ?: 0L
        if (!force && !urlChanged && last != 0L && now - last < ASSET_RETRY_MS) return false
        assetAttemptAt[tierId] = now
        if (!assetLoading.add(tierId)) return false
        try {
            val etag = MawGiftPrefs.assetEtag(tierId)
            val resp = MawGiftApi.fetchAssetBytes(url, etag)
            if (resp.code == 304) {
                MawGiftPrefs.setAssetCheckedAt(tierId, now)
                return false
            }
            if (resp.code == 200 && resp.bytes != null) {
                val bmp = MawGiftApi.decodeBoundedBitmap(resp.bytes, 128) ?: return false
                bitmaps[tierId] = bmp
                if (!resp.etag.isNullOrEmpty()) MawGiftPrefs.setAssetEtag(tierId, resp.etag)
                MawGiftPrefs.setAssetCheckedAt(tierId, now)
                try {
                    val f = assetFile(tierId)
                    if (f != null) {
                        val tmp = File(f.parentFile, "$tierId.tmp")
                        tmp.writeBytes(resp.bytes)
                        if (!tmp.renameTo(f)) {
                            f.writeBytes(resp.bytes)
                            tmp.delete()
                        }
                    }
                } catch (_: Throwable) {
                }
                return true
            }
        } catch (_: Throwable) {
        } finally {
            assetLoading.remove(tierId)
        }
        return false
    }

    /** Badge drawable for the user's active gift, or null if there is no gift / artwork is not ready yet. */
    @JvmStatic
    fun badgeDrawable(account: Int, userId: Long, sizePx: Int): Drawable? {
        val gift = giftFor(userId, account) ?: return null
        val bmp = artwork(gift.tier) ?: return null
        return MawGiftBadgeDrawable(bmp, sizePx, gift.tier)
    }

    // --- Moderation etags ---

    fun moderationEtag(userId: Long): String? = modEtag[userId]

    fun setModerationEtag(userId: Long, etag: String?) {
        if (!etag.isNullOrEmpty()) modEtag[userId] = etag else modEtag.remove(userId)
    }

    // --- UI notifications ---

    private fun notifyGiftChanged(key: Key, artworkTier: String? = null) {
        AndroidUtilities.runOnUIThread {
            if (!key.isCurrent()) return@runOnUIThread
            MawGiftBinding.changed(key.account, key.viewer, key.user, artworkTier)
            NotificationCenter.getInstance(key.account).postNotificationName(
                NotificationCenter.mawSupporterGiftChanged, key.user
            )
        }
    }

    fun submit(task: () -> Unit) {
        executor.execute {
            try {
                task()
            } catch (t: Throwable) {
                FileLog.e("MawGiftStore task failed", t)
            }
        }
    }
}

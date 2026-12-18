package com.exteragram.messenger.maw

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Drawable
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.BuildConfig
import org.telegram.messenger.FileLog
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Cache and background loader for MawGift tiers, public gifts and tier artwork.
 * All network access goes through [MawGiftApi] (proxy-only, fail-closed).
 */
object MawGiftStore {

    private const val GIFT_RETRY_MS = 60_000L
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

    private val giftCache = ConcurrentHashMap<Long, MawGiftApi.Gift>()
    private val giftLoaded = ConcurrentHashMap.newKeySet<Long>()
    private val giftEtag = ConcurrentHashMap<Long, String>()
    private val giftAttemptAt = ConcurrentHashMap<Long, Long>()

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

    fun giftFor(userId: Long): MawGiftApi.Gift? {
        if (BuildConfig.MAWGIFT_DISABLED) return null
        giftCache[userId]?.let { return it }
        if (giftLoaded.contains(userId)) return null
        val json = MawGiftPrefs.giftJson(userId)
        if (json.isNotEmpty()) {
            try {
                val g = MawGiftApi.parseGiftObject(org.json.JSONObject(json))
                if (g != null && g.recipientId == userId) {
                    giftCache[userId] = g
                    giftLoaded.add(userId)
                    return g
                }
            } catch (_: Throwable) {
            }
        }
        giftLoaded.add(userId)
        return null
    }

    @JvmStatic
    fun ensureGift(account: Int, userId: Long) {
        if (userId !in 1L..9_999_999_999_999L) return
        if (!MawGiftApi.isNetworkEnabled()) return
        val now = System.currentTimeMillis()
        val last = giftAttemptAt[userId] ?: 0L
        if (now - last < GIFT_RETRY_MS) return
        if (!giftAttemptAt.replace(userId, last, now)) {
            val cur = giftAttemptAt[userId] ?: 0L
            if (now - cur < GIFT_RETRY_MS) return
            giftAttemptAt[userId] = now
        }
        executor.execute {
            try {
                if (cachedTiers().isEmpty() || tiersStale()) loadTiersBlocking()
                val etag = giftEtag[userId]
                val resp = MawGiftApi.fetchGift(userId, etag)
                if (resp.code == 304) {
                    // Gift itself is unchanged, but the tier artwork may have been replaced
                    // on the server: revalidate the cached image with If-None-Match.
                    val cachedTier = giftFor(userId)?.tier
                    if (cachedTier != null && loadAssetBlocking(cachedTier)) notifyUi(account)
                    return@execute
                }
                if (resp.ok) {
                    if (!resp.etag.isNullOrEmpty()) giftEtag[userId] = resp.etag!!
                    val g = resp.gift
                    if (g != null) {
                        giftCache[userId] = g
                        MawGiftPrefs.setGiftJson(userId, MawGiftApi.giftToJson(g))
                        loadAssetBlocking(g.tier)
                    } else {
                        giftCache.remove(userId)
                        MawGiftPrefs.setGiftJson(userId, "")
                    }
                    giftLoaded.add(userId)
                    notifyUi(account)
                }
            } catch (t: Throwable) {
                FileLog.e("MawGiftStore.ensureGift failed", t)
            }
        }
    }

    @JvmStatic
    fun putGift(account: Int, gift: MawGiftApi.Gift) {
        giftCache[gift.recipientId] = gift
        giftLoaded.add(gift.recipientId)
        MawGiftPrefs.setGiftJson(gift.recipientId, MawGiftApi.giftToJson(gift))
        executor.execute {
            loadAssetBlocking(gift.tier)
            notifyUi(account)
        }
    }

    fun clearGift(account: Int, userId: Long) {
        giftCache.remove(userId)
        MawGiftPrefs.setGiftJson(userId, "")
        giftLoaded.add(userId)
        notifyUi(account)
    }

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
            if (bitmaps.containsKey(tierId)) return false
            if (loadBitmapFromDisk(tierId) != null) {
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
                if (!resp.etag.isNullOrEmpty()) MawGiftPrefs.setAssetEtag(tierId, resp.etag!!)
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
        ensureGift(account, userId)
        val gift = giftFor(userId) ?: return null
        val bmp = bitmaps[gift.tier] ?: loadBitmapFromDisk(gift.tier) ?: run {
            if (MawGiftApi.isNetworkEnabled()) {
                executor.execute {
                    loadAssetBlocking(gift.tier)
                    if (bitmaps.containsKey(gift.tier)) notifyUi(account)
                }
            }
            null
        } ?: return null
        return MawGiftBadgeDrawable(bmp, sizePx)
    }

    // --- Moderation etags ---

    fun moderationEtag(userId: Long): String? = modEtag[userId]

    fun setModerationEtag(userId: Long, etag: String?) {
        if (!etag.isNullOrEmpty()) modEtag[userId] = etag else modEtag.remove(userId)
    }

    // --- UI notifications ---

    fun notifyUi(account: Int) {
        AndroidUtilities.runOnUIThread {
            try {
                val acc = if (account in 0 until UserConfig.MAX_ACCOUNT_COUNT) account else UserConfig.selectedAccount
                NotificationCenter.getInstance(acc).postNotificationName(
                    NotificationCenter.updateInterfaces,
                    MessagesController.UPDATE_MASK_EMOJI_STATUS or MessagesController.UPDATE_MASK_NAME
                )
            } catch (t: Throwable) {
                FileLog.e("MawGiftStore notifyUi", t)
            }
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

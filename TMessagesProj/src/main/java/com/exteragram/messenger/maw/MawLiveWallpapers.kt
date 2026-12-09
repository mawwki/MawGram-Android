package com.exteragram.messenger.maw

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.Utilities
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * 1:1 port of Telegram/SourceFiles/extera/maw_live_wallpapers.h & maw_live_wallpapers.cpp.
 * Exact 21 verified 720p MP4 live video wallpapers from Mixkit CDN with thumbnail & video caching.
 */
object MawLiveWallpapers {

    data class VideoItem(val index: Int, val name: String, val tag: String, val id: String) {
        val thumbUrl: String get() = "https://assets.mixkit.co/videos/$id/$id-thumb-720-0.jpg"
        val videoUrl: String get() = "https://assets.mixkit.co/videos/$id/$id-720.mp4"
    }

    const val COUNT = 21

    @JvmField
    val ITEMS: List<VideoItem> = listOf(
        VideoItem(1, "Неон I", "Неон", "35327"),
        VideoItem(2, "Неон II", "Неон", "18151"),
        VideoItem(3, "Неон III", "Неон", "35644"),
        VideoItem(4, "Неон IV", "Неон", "35338"),
        VideoItem(5, "Космос I", "Космос", "18791"),
        VideoItem(6, "Космос II", "Космос", "29351"),
        VideoItem(7, "Космос III", "Космос", "45020"),
        VideoItem(8, "Космос IV", "Космос", "14185"),
        VideoItem(9, "Абстракт I", "Абстракт", "31497"),
        VideoItem(10, "Абстракт II", "Абстракт", "31562"),
        VideoItem(11, "Абстракт III", "Абстракт", "14165"),
        VideoItem(12, "Ночной дождь I", "Дождь", "25375"),
        VideoItem(13, "Ночной дождь II", "Дождь", "6890"),
        VideoItem(14, "Ночной город", "Ночь", "30605"),
        VideoItem(15, "Ночные огни", "Ночь", "48525"),
        VideoItem(16, "Океан I", "Океан", "15209"),
        VideoItem(17, "Океан II", "Океан", "15169"),
        VideoItem(18, "Волны", "Океан", "44974"),
        VideoItem(19, "Прибой", "Океан", "9294"),
        VideoItem(20, "Зимний снег", "Зима", "28844"),
        VideoItem(21, "Огонь и искры", "Огонь", "45676")
    )

    private val thumbMemCache = ConcurrentHashMap<Int, Bitmap>()
    private val thumbLoading = ConcurrentHashMap.newKeySet<Int>()
    private val videoWaiters = ConcurrentHashMap<Int, MutableList<(String?) -> Unit>>()

    private fun cacheDir(): File {
        val base = ApplicationLoader.applicationContext?.cacheDir ?: File("/data/local/tmp")
        return File(base, "maw_video_wallpapers").apply { mkdirs() }
    }

    @JvmStatic
    fun name(index: Int): String = if (index in 1..COUNT) ITEMS[index - 1].name else "Без видео-обоев"

    @JvmStatic
    fun tag(index: Int): String = if (index in 1..COUNT) ITEMS[index - 1].tag else "Выкл"

    @JvmStatic
    fun getCachedVideoPath(index: Int): String? {
        if (index !in 1..COUNT) return null
        val f = File(cacheDir(), "video_${ITEMS[index - 1].id}.mp4")
        return if (f.exists() && f.length() > 50_000L) f.absolutePath else null
    }

    @JvmStatic
    fun getThumbnail(index: Int, onReady: Runnable?): Bitmap? {
        if (index !in 1..COUNT) return null
        thumbMemCache[index]?.let { if (!it.isRecycled) return it }

        val item = ITEMS[index - 1]
        val cacheFile = File(cacheDir(), "thumb_${item.id}.jpg")
        if (cacheFile.exists() && cacheFile.length() > 1000L) {
            val bmp = BitmapFactory.decodeFile(cacheFile.absolutePath)
            if (bmp != null) {
                thumbMemCache[index] = bmp
                return bmp
            }
        }
        if (!thumbLoading.add(index)) return null

        Utilities.globalQueue.postRunnable {
            try {
                val conn = (URL(item.thumbUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 20_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "Mozilla/5.0 MawGram/0.6.9")
                }
                if (conn.responseCode == 200) {
                    val bytes = conn.inputStream.use { it.readBytes() }
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    if (bmp != null) {
                        cacheFile.writeBytes(bytes)
                        thumbMemCache[index] = bmp
                        if (onReady != null) AndroidUtilities.runOnUIThread(onReady)
                    }
                }
                conn.disconnect()
            } catch (e: Throwable) {
                FileLog.e("MawLiveWallpapers thumb error #$index", e)
            } finally {
                thumbLoading.remove(index)
            }
        }
        return null
    }

    @JvmStatic
    fun downloadVideo(index: Int, onDone: (String?) -> Unit) {
        if (index !in 1..COUNT) {
            AndroidUtilities.runOnUIThread { onDone(null) }
            return
        }
        getCachedVideoPath(index)?.let { cached ->
            AndroidUtilities.runOnUIThread { onDone(cached) }
            return
        }

        var alreadyRunning = false
        synchronized(videoWaiters) {
            val list = videoWaiters.getOrPut(index) { mutableListOf() }
            alreadyRunning = list.isNotEmpty()
            list.add(onDone)
        }
        if (alreadyRunning) return

        val item = ITEMS[index - 1]
        val target = File(cacheDir(), "video_${item.id}.mp4")
        val tmp = File(cacheDir(), "video_${item.id}.mp4.tmp")

        Utilities.globalQueue.postRunnable {
            var resultPath: String? = null
            try {
                val conn = (URL(item.videoUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "Mozilla/5.0 MawGram/0.6.9")
                }
                if (conn.responseCode == 200) {
                    conn.inputStream.use { input ->
                        FileOutputStream(tmp).use { out ->
                            input.copyTo(out, 32 * 1024)
                        }
                    }
                    if (tmp.length() > 50_000L && (tmp.renameTo(target) || tmp.copyTo(target, true).exists())) {
                        tmp.delete()
                        resultPath = target.absolutePath
                    } else {
                        tmp.delete()
                    }
                }
                conn.disconnect()
            } catch (e: Throwable) {
                tmp.delete()
                FileLog.e("MawLiveWallpapers video download error #$index", e)
            }

            val callbacks = synchronized(videoWaiters) {
                videoWaiters.remove(index) ?: emptyList()
            }
            AndroidUtilities.runOnUIThread {
                for (cb in callbacks) cb(resultPath)
            }
        }
    }
}

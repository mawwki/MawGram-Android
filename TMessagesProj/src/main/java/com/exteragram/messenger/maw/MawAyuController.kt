package com.exteragram.messenger.maw

import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.Utilities
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 1:1 port of AyuGram / Ghost Mode / Deleted Messages / Edit History / Bypass Protection / TTL Saver.
 * Zero-allocation hot-path lookups + Android 11-16 MediaStore Scoped Storage support for TTL Saver.
 */
object MawAyuController {

    data class EditEntry(val text: String, val editDate: Int)

    // Packed (dialogId, msgId) sets — zero String allocation on ChatMessageCell.onDraw()!
    private val channelDeleted = ConcurrentHashMap<Long, MutableSet<Int>>()
    private val privateDeleted = ConcurrentHashMap.newKeySet<Int>() // TL_updateDeleteMessages (dialogId == 0)
    private val editHistory = ConcurrentHashMap<String, MutableList<EditEntry>>()

    @Volatile
    private var loaded = false

    @Volatile
    private var loading = false

    private fun storeFile(name: String): File? {
        val ctx = ApplicationLoader.applicationContext ?: return null
        return File(ctx.filesDir, name)
    }

    @JvmStatic
    fun initAsync() {
        if (loaded || loading) return
        loading = true
        Utilities.globalQueue.postRunnable {
            try {
                storeFile("maw_deleted_msgs.json")?.takeIf { it.exists() }?.let { f ->
                    val arr = JSONArray(f.readText(Charsets.UTF_8))
                    for (i in 0 until arr.length()) {
                        val s = arr.optString(i)
                        val sep = s.indexOf(':')
                        if (sep > 0) {
                            val did = s.substring(0, sep).toLongOrNull() ?: continue
                            val mid = s.substring(sep + 1).toIntOrNull() ?: continue
                            if (did == 0L) privateDeleted.add(mid)
                            else channelDeleted.getOrPut(did) { ConcurrentHashMap.newKeySet() }.add(mid)
                        }
                    }
                }
            } catch (e: Throwable) {
                FileLog.e("MawAyuController load deleted error", e)
            }
            try {
                storeFile("maw_edit_history.json")?.takeIf { it.exists() }?.let { f ->
                    val obj = JSONObject(f.readText(Charsets.UTF_8))
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val arr = obj.optJSONArray(k) ?: continue
                        val list = mutableListOf<EditEntry>()
                        for (i in 0 until arr.length()) {
                            val item = arr.optJSONObject(i) ?: continue
                            list.add(EditEntry(item.optString("t"), item.optInt("d")))
                        }
                        if (list.isNotEmpty()) editHistory[k] = list
                    }
                }
            } catch (e: Throwable) {
                FileLog.e("MawAyuController load edit history error", e)
            }
            loaded = true
            loading = false
        }
    }

    // --- Ghost Mode ---

    @JvmStatic
    fun shouldBlockRead(dialogId: Long): Boolean {
        if (!MawConfig.ghostRead()) return false
        if (MawConfig.consumeGhostRead(dialogId)) return false
        return true
    }

    @JvmStatic
    fun onUserActionInChat(dialogId: Long) {
        if (MawConfig.ghostRead() && MawConfig.ghostReadAfterAction()) {
            MawConfig.allowGhostRead(dialogId)
        }
    }

    @JvmStatic fun shouldBlockStoryRead(): Boolean = MawConfig.ghostStories()
    @JvmStatic fun shouldBlockOnline(): Boolean = MawConfig.ghostOnline()
    @JvmStatic fun shouldForceOffline(): Boolean = MawConfig.ghostOffline()
    @JvmStatic fun shouldBlockTyping(): Boolean = MawConfig.ghostTyping()
    @JvmStatic fun shouldBypassProtection(): Boolean = MawConfig.boolValue("ayu_bypass_protection")

    // --- Deleted Messages Preservation (works in BOTH channels AND private/basic-group chats!) ---

    @JvmStatic
    fun shouldKeepDeleted(dialogId: Long): Boolean {
        return MawConfig.saveDeleted() || MawConfig.keepLocallyFor(dialogId)
    }

    @JvmStatic
    fun markMessageDeleted(dialogId: Long, msgId: Int) {
        if (!loaded) initAsync()
        val added = if (dialogId == 0L) {
            privateDeleted.add(msgId)
        } else {
            channelDeleted.getOrPut(dialogId) { ConcurrentHashMap.newKeySet() }.add(msgId)
        }
        if (added) persistDeletedAsync()
    }

    @JvmStatic
    fun isMessageDeleted(dialogId: Long, msgId: Int): Boolean {
        if (!loaded) {
            initAsync()
            return false
        }
        val chanSet = channelDeleted[dialogId]
        if (chanSet != null && chanSet.contains(msgId)) return true
        // Private chats & basic groups receive TL_updateDeleteMessages with dialogId == 0
        return privateDeleted.contains(msgId)
    }

    @JvmStatic
    fun deletedMarkPrefix(): String = when (MawConfig.intValue("deleted_mark").coerceIn(0, 3)) {
        1 -> "deleted"
        2 -> "🗑"
        3 -> "×"
        else -> ""
    }

    @JvmStatic
    fun isTranslucentDeleted(): Boolean = MawConfig.boolValue("translucent_deleted")

    private fun persistDeletedAsync() {
        Utilities.globalQueue.postRunnable {
            try {
                val f = storeFile("maw_deleted_msgs.json") ?: return@postRunnable
                val arr = JSONArray()
                var count = 0
                for (mid in privateDeleted) {
                    if (++count > 4000) break
                    arr.put("0:$mid")
                }
                for ((did, set) in channelDeleted) {
                    for (mid in set) {
                        if (++count > 8000) break
                        arr.put("$did:$mid")
                    }
                }
                val tmp = File(f.parentFile, "maw_deleted_msgs.json.tmp")
                tmp.writeText(arr.toString(), Charsets.UTF_8)
                if (!tmp.renameTo(f)) {
                    f.writeText(arr.toString(), Charsets.UTF_8)
                    tmp.delete()
                }
            } catch (_: Throwable) {
            }
        }
    }

    // --- Edit History ---

    @JvmStatic
    fun recordEdit(dialogId: Long, msgId: Int, text: String?, editDate: Int) {
        if (!MawConfig.boolValue("ayu_edit_history") || text.isNullOrEmpty()) return
        if (!loaded) initAsync()
        val key = "$dialogId:$msgId"
        val list = editHistory.getOrPut(key) { mutableListOf() }
        synchronized(list) {
            if (list.lastOrNull()?.text == text) return
            list.add(EditEntry(text, editDate))
            if (list.size > 15) list.removeAt(0)
        }
        persistEditsAsync()
    }

    @JvmStatic
    fun getEditHistory(dialogId: Long, msgId: Int): List<EditEntry> {
        if (!loaded) initAsync()
        return editHistory["$dialogId:$msgId"]?.toList() ?: emptyList()
    }

    private fun persistEditsAsync() {
        Utilities.globalQueue.postRunnable {
            try {
                val f = storeFile("maw_edit_history.json") ?: return@postRunnable
                val obj = JSONObject()
                var total = 0
                for ((k, list) in editHistory) {
                    if (++total > 1500) break
                    val arr = JSONArray()
                    synchronized(list) {
                        for (e in list) arr.put(JSONObject().put("t", e.text).put("d", e.editDate))
                    }
                    obj.put(k, arr)
                }
                val tmp = File(f.parentFile, "maw_edit_history.json.tmp")
                tmp.writeText(obj.toString(), Charsets.UTF_8)
                if (!tmp.renameTo(f)) {
                    f.writeText(obj.toString(), Charsets.UTF_8)
                    tmp.delete()
                }
            } catch (_: Throwable) {
            }
        }
    }

    // --- TTL / View Once Saver (Android 10-16 MediaStore Scoped Storage compatible!) ---

    @JvmStatic
    fun ttlSaverEnabled(): Boolean = MawConfig.boolValue("exd_save_ttl")

    @JvmStatic
    fun saveTtlMedia(sourceFile: File?, peerName: String, msgId: Int, date: Int, ext: String): File? {
        if (!ttlSaverEnabled() || sourceFile == null || !sourceFile.exists()) return null
        val safeName = peerName.replace(Regex("""[\\/:*?"<>|]"""), "_").take(40).ifEmpty { "peer" }
        val cleanExt = ext.trimStart('.').lowercase().ifEmpty { "jpg" }
        val fileName = "${safeName}_${msgId}_${date}.$cleanExt"
        return try {
            val ctx = ApplicationLoader.applicationContext
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && ctx != null) {
                val mime = if (cleanExt == "mp4") "video/mp4" else "image/jpeg"
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/MawGram/View Once")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = ctx.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    resolver.openOutputStream(uri)?.use { out ->
                        sourceFile.inputStream().use { inp -> inp.copyTo(out, 32 * 1024) }
                    }
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    return File(fileName)
                }
            }
            val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val folder = File(downloads, "MawGram/View Once").apply { mkdirs() }
            val dst = File(folder, fileName)
            if (!dst.exists()) sourceFile.copyTo(dst, overwrite = false)
            dst
        } catch (e: Throwable) {
            FileLog.e("MawAyuController saveTtlMedia error", e)
            null
        }
    }
}

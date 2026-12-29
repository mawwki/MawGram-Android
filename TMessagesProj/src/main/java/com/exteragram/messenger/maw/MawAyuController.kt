package com.exteragram.messenger.maw

import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.AtomicFile
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.DialogObject
import org.telegram.messenger.FileLog
import org.telegram.messenger.MessageObject
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import java.io.File
import java.io.FileNotFoundException

object MawAyuController {

    @Volatile
    private var deleted = MawDeletedMarkers()

    private var loadStarted = false

    // The old global JSON did not identify the owner. Never import it into a signed-in account.
    private fun markerFile(): AtomicFile = AtomicFile(
        File(ApplicationLoader.applicationContext.noBackupFilesDir, "maw_deleted_marks_v2")
    )

    @JvmStatic
    @Synchronized
    fun initAsync() {
        if (loadStarted) return
        loadStarted = true
        Utilities.globalQueue.postRunnable {
            try {
                deleted = markerFile().openRead().use { MawDeletedMarkers.readFrom(it) }
            } catch (_: FileNotFoundException) {
                // No markers yet.
            } catch (e: Exception) {
                FileLog.e("MawGram marker load failed", e)
            }
        }
    }

    // --- Ghost Mode ---

    @JvmStatic
    fun shouldBlockRead(currentAccount: Int, dialogId: Long): Boolean {
        return MawConfig.ghostRead() && !MawKeepUnread.consumeAfterSend(currentAccount, dialogId)
    }

    @JvmStatic
    fun onUserActionInChat(currentAccount: Int, dialogId: Long) {
        if (MawConfig.ghostRead() && MawConfig.ghostReadAfterAction()) {
            MawKeepUnread.allowAfterSend(currentAccount, dialogId)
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
    fun markMessagesDeleted(currentAccount: Int, ownerId: Long, channelDialogId: Long, messageIds: List<Int?>) {
        if (ownerId <= 0 || messageIds.isEmpty()) return
        initAsync()
        val ids = messageIds.toList()
        Utilities.globalQueue.postRunnable {
            if (UserConfig.getInstance(currentAccount).getClientUserId() != ownerId) return@postRunnable
            var changed = false
            for (mid in ids) {
                if (mid != null && !MessageObject.isEphemeralMessageId(mid) && deleted.add(ownerId, channelDialogId, mid)) {
                    changed = true
                }
            }
            if (changed) persistDeleted()
        }
    }

    @JvmStatic
    fun clearDeletedMarkers(ownerId: Long) {
        if (ownerId <= 0) return
        initAsync()
        Utilities.globalQueue.postRunnable {
            if (deleted.removeOwner(ownerId)) persistDeleted()
        }
    }

    @JvmStatic
    fun isMessageDeleted(message: MessageObject): Boolean {
        val peer = message.messageOwner?.peer_id ?: return false
        val dialogId = message.dialogId
        if (message.scheduled || message.isEphemeral || message.isQuickReply || message.isSponsored ||
            message.eventId != 0L || message.isSecret || message.isSecretMedia ||
            !DialogObject.isUserDialog(dialogId) && !DialogObject.isChatDialog(dialogId)) return false
        if (peer.channel_id == 0L && !(peer.chat_id > 0 && dialogId == -peer.chat_id ||
                    peer.user_id > 0 && dialogId > 0)) return false
        val ownerId = UserConfig.getInstance(message.currentAccount).getClientUserId()
        return deleted.contains(ownerId, dialogId, peer.channel_id, message.id)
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

    // All loads, mutations and writes run in order on globalQueue, once per update batch.
    private fun persistDeleted() {
        try {
            val file = markerFile()
            val output = file.startWrite()
            try {
                deleted.writeTo(output)
                file.finishWrite(output)
            } catch (e: Exception) {
                file.failWrite(output)
                throw e
            }
        } catch (e: Exception) {
            FileLog.e("MawGram marker save failed", e)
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

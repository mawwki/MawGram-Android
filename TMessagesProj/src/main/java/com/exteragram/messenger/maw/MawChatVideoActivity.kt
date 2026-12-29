package com.exteragram.messenger.maw

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.view.View
import android.widget.Toast
import com.exteragram.messenger.preferences.BasePreferencesActivity
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.DialogObject
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import java.io.File

/** Local chat appearance. No shared wallpaper RPC and no preset downloads. */
class MawChatVideoActivity(account: Int, private val dialogId: Long) : BasePreferencesActivity() {
    internal companion object {
        private const val PICK = 5338
        private const val GLOBAL = -1
        private const val FILE = -2

        val preferences by lazy {
            ApplicationLoader.applicationContext.getSharedPreferences("maw_chat_video", Context.MODE_PRIVATE)
        }

        fun profile(account: Int, dialogId: Long): MawChatVideoProfiles? {
            if (account !in 0 until UserConfig.MAX_ACCOUNT_COUNT ||
                !(DialogObject.isUserDialog(dialogId) || DialogObject.isChatDialog(dialogId))) return null
            val key = MawChatVideoProfiles.key(UserConfig.getInstance(account).clientUserId, dialogId) ?: return null
            return MawChatVideoProfiles(File(ApplicationLoader.applicationContext.filesDir, "maw_chat_videos"), key)
        }

        fun resolve(profile: MawChatVideoProfiles): String? =
            profile.resolve(preferences.getString(profile.key, null), MawLiveWallpapers::getCachedVideoPath)

        private fun isVideo(file: File): Boolean {
            val media = MediaMetadataRetriever()
            return try {
                media.setDataSource(file.absolutePath)
                val width = media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
                val height = media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
                width != null && width > 0 && height != null && height > 0
            } finally {
                media.release()
            }
        }
    }

    private val target = profile(account, dialogId)
    private var importing = false
    private var awaitingResult = false

    init {
        setCurrentAccount(account)
    }

    override fun onFragmentCreate() = target != null && super.onFragmentCreate()

    override fun getTitle() = getString(R.string.MawChatVideo)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        val profile = target ?: return
        val saved = preferences.getString(profile.key, null)?.takeIf { resolve(profile) != null }
        items.add(UItem.asRadio(GLOBAL, getString(R.string.MawChatVideoGlobal)).setChecked(saved == null))
        items.add(UItem.asRadio(FILE, getString(if (importing) R.string.MawChatVideoImport else R.string.MawChatVideoPick))
            .setChecked(profile.ownedFile(saved) != null))
        items.add(UItem.asShadow(getString(R.string.MawChatVideoInfo)))
        val cached = MawLiveWallpapers.ITEMS.filter { MawLiveWallpapers.getCachedVideoPath(it.index) != null }
        if (cached.isEmpty()) {
            items.add(UItem.asShadow(getString(R.string.MawChatVideoEmpty)))
        } else {
            items.add(UItem.asHeader(getString(R.string.MawChatVideoPresets)))
            for (preset in cached) {
                items.add(UItem.asRadio(preset.index, preset.name).setChecked(saved == preset.index.toString()))
            }
            items.add(UItem.asShadow())
        }
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (importing || awaitingResult) return
        when (item.id) {
            GLOBAL -> applySelection(null)
            FILE -> pickVideo()
            in 1..MawLiveWallpapers.COUNT -> applySelection(item.id.toString())
        }
    }

    private fun pickVideo() {
        awaitingResult = true
        for (action in listOf(Intent.ACTION_OPEN_DOCUMENT, Intent.ACTION_GET_CONTENT)) {
            val request = Intent(action).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "video/*"
                putExtra(Intent.EXTRA_LOCAL_ONLY, true)
            }
            try {
                startActivityForResult(request, PICK)
                return
            } catch (_: Exception) {
                // Some Android builds have only a gallery content picker.
            }
        }
        awaitingResult = false
        showError()
    }

    override fun onActivityResultFragment(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResultFragment(requestCode, resultCode, data)
        if (requestCode != PICK || !awaitingResult) return
        awaitingResult = false
        if (resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return showError()
        val profile = target ?: return
        if (uri.scheme != "content") return showError()
        importing = true
        listView.adapter?.update(false)
        Utilities.globalQueue.postRunnable {
            val copied = try {
                importVideo(profile, uri)
            } catch (_: Exception) {
                null
            }
            AndroidUtilities.runOnUIThread {
                importing = false
                if (isFinished || isFinishing || parentActivity == null || profile.key != profile(currentAccount, dialogId)?.key) {
                    if (copied != null) Utilities.globalQueue.postRunnable { copied.delete() }
                } else if (copied == null) {
                    listView.adapter?.update(false)
                    showError()
                } else {
                    applySelection(copied.name)
                }
            }
        }
    }

    private fun importVideo(profile: MawChatVideoProfiles, uri: Uri): File? {
        if (AndroidUtilities.isInternalUri(uri)) return null
        val resolver = ApplicationLoader.applicationContext.contentResolver
        return resolver.openInputStream(uri)?.use { profile.importVideo(it, ::isVideo) }
    }

    private fun applySelection(value: String?) {
        val selected = target ?: return
        if (selected.key != profile(currentAccount, dialogId)?.key) return
        if (value != null && selected.resolve(value, MawLiveWallpapers::getCachedVideoPath) == null) {
            showError()
            return
        }
        val previous = preferences.getString(selected.key, null)
        if (value != previous) {
            preferences.edit().putString(selected.key, value).apply()
            selected.ownedFile(previous)?.let { old -> Utilities.globalQueue.postRunnable { old.delete() } }
        }
        finishFragment()
    }

    private fun showError() {
        Toast.makeText(ApplicationLoader.applicationContext, getString(R.string.MawChatVideoError), Toast.LENGTH_LONG).show()
    }
}

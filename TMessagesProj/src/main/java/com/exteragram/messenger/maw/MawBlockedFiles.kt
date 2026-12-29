package com.exteragram.messenger.maw

import android.content.Context
import org.telegram.messenger.ApplicationLoader

/** Installation is device-wide, as is the deny list. Do not import it from a preset. */
object MawBlockedFiles {
    private const val KEY = "sha256"
    private val prefs by lazy {
        ApplicationLoader.applicationContext.getSharedPreferences("maw_guard_files", Context.MODE_PRIVATE)
    }

    fun hashes(): Set<String> = prefs.getStringSet(KEY, null).orEmpty()

    @Synchronized
    fun setBlocked(hash: String, blocked: Boolean) {
        if (!hash.matches(Regex("[0-9a-f]{64}"))) return
        val old = hashes()
        prefs.edit().putStringSet(KEY, if (blocked) old + hash else old - hash).apply()
    }
}

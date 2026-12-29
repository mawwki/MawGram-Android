package com.exteragram.messenger.maw.ui

import android.widget.Toast
import com.exteragram.messenger.maw.MawConfigBackup
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.ui.ActionBar.BaseFragment
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

// A slow document provider must not block Telegram's network, image, or global queues.
// Preserve the order of explicit actions and release the worker after the transfer.
private val backupWorker = ThreadPoolExecutor(
    0, 1, 30L, TimeUnit.SECONDS, LinkedBlockingQueue()
) { job -> Thread(job, "MawBackup") }

internal fun <T> BaseFragment.backupTask(
    work: () -> T?,
    complete: (T?) -> Unit
) {
    val view = fragmentView
    backupWorker.execute {
        val value = try {
            work()
        } catch (e: Exception) {
            FileLog.e("MawGram backup operation failed", e)
            null
        }
        AndroidUtilities.runOnUIThread {
            if (!isFinished && fragmentView === view && parentActivity != null) complete(value)
        }
    }
}

internal fun BaseFragment.importBackup(
    success: String, error: String, read: () -> MawConfigBackup.PreparedImport?
) {
    val view = fragmentView
    backupWorker.execute {
        val prepared = try {
            read()
        } catch (e: Exception) {
            FileLog.e("MawGram backup read failed", e)
            null
        }
        AndroidUtilities.runOnUIThread {
            // The user has already confirmed the transfer. Apply even if they backed out,
            // but never update a detached or replaced view.
            val applied = prepared?.applyToDevice() == true
            if (!isFinished && fragmentView === view) {
                parentActivity?.let { Toast.makeText(it, if (applied) success else error, Toast.LENGTH_SHORT).show() }
            }
        }
    }
}

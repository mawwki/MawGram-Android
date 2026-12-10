package com.exteragram.messenger.maw

import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import org.json.JSONArray
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.BuildConfig
import org.telegram.messenger.FileLog
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.AlertDialog
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * 1:1 port of MawGram GitHub Releases Updater (extera_update.cpp + exd_update_box.cpp).
 * Queries https://api.github.com/repos/mawwki/MawGram/releases, verifies SHA-256 checksums,
 * downloads APK with live progress, and installs via Android PackageInstaller.
 */
object MawUpdater {

    private const val RELEASES_API = "https://api.github.com/repos/mawwki/MawGram-Android/releases"
    private const val DEFAULT_APP_TAG = "v1.0.0"

    data class ReleaseInfo(
        val tag: String,
        val notes: String,
        val apkUrl: String?,
        val sha256Url: String?,
        val expectedSha256: String?,
        val prerelease: Boolean,
        val newer: Boolean
    )

    @JvmStatic
    fun currentTag(): String {
        val saved = MawConfig.stringValue("maw_installed_tag").trim()
        return saved.ifEmpty { DEFAULT_APP_TAG }
    }

    @JvmStatic
    fun checkNow(onResult: (ReleaseInfo?, String?) -> Unit) {
        Utilities.globalQueue.postRunnable {
            try {
                val conn = (URL(RELEASES_API).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 20_000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "MawGram-Android/${BuildConfig.VERSION_NAME}")
                }
                if (conn.responseCode != 200) {
                    val code = conn.responseCode
                    conn.disconnect()
                    AndroidUtilities.runOnUIThread { onResult(null, "HTTP $code") }
                    return@postRunnable
                }
                val body = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                conn.disconnect()

                val allowBeta = MawConfig.boolValue("exd_update_beta")
                val releases = JSONArray(body)
                var picked: ReleaseInfo? = null
                for (i in 0 until releases.length()) {
                    val rel = releases.optJSONObject(i) ?: continue
                    if (rel.optBoolean("draft")) continue
                    val pre = rel.optBoolean("prerelease")
                    if (pre && !allowBeta) continue

                    val tag = rel.optString("tag_name")
                    val notes = formatNotes(rel.optString("body"))
                    var apkUrl: String? = null
                    var shaUrl: String? = null
                    val assets = rel.optJSONArray("assets")
                    if (assets != null) {
                        for (j in 0 until assets.length()) {
                            val a = assets.optJSONObject(j) ?: continue
                            val name = a.optString("name").lowercase()
                            val url = a.optString("browser_download_url")
                            if (name.endsWith(".apk")) {
                                if (apkUrl == null || name.contains("arm64") || name.contains("mawgram")) {
                                    apkUrl = url
                                }
                            } else if (name.endsWith(".sha256") || name.contains("sha256")) {
                                shaUrl = url
                            }
                        }
                    }
                    val newer = isNewerTag(tag, currentTag())
                    picked = ReleaseInfo(tag, notes, apkUrl, shaUrl, null, pre, newer)
                    break
                }
                AndroidUtilities.runOnUIThread { onResult(picked, null) }
            } catch (e: Throwable) {
                FileLog.e("MawUpdater check error", e)
                AndroidUtilities.runOnUIThread { onResult(null, e.message ?: "Network error") }
            }
        }
    }

    @JvmStatic
    fun downloadAndVerify(
        release: ReleaseInfo,
        onProgress: (Float) -> Unit,
        onDone: (File?, String?) -> Unit
    ) {
        val url = release.apkUrl
        if (url.isNullOrEmpty()) {
            AndroidUtilities.runOnUIThread { onDone(null, "В релизе нет APK-файла") }
            return
        }
        Utilities.globalQueue.postRunnable {
            try {
                var expectedHash = release.expectedSha256?.lowercase()?.trim()
                if (expectedHash.isNullOrEmpty() && !release.sha256Url.isNullOrEmpty()) {
                    try {
                        val c = URL(release.sha256Url).openConnection() as HttpURLConnection
                        c.connectTimeout = 10_000
                        c.readTimeout = 10_000
                        if (c.responseCode == 200) {
                            val txt = c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                            val match = Regex("""\b[0-9a-fA-F]{64}\b""").find(txt)
                            expectedHash = match?.value?.lowercase()
                        }
                        c.disconnect()
                    } catch (_: Throwable) {
                    }
                }

                val ctx = ApplicationLoader.applicationContext
                val dir = File(ctx.cacheDir, "maw_updates").apply { mkdirs() }
                val outFile = File(dir, "MawGram-${release.tag}.apk")
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    instanceFollowRedirects = true
                }
                val total = conn.contentLengthLong.coerceAtLeast(1L)
                val digest = MessageDigest.getInstance("SHA-256")
                var readTotal = 0L
                conn.inputStream.use { input ->
                    FileOutputStream(outFile).use { output ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            readTotal += n
                            val pct = (readTotal.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                            AndroidUtilities.runOnUIThread { onProgress(pct) }
                        }
                    }
                }
                conn.disconnect()

                val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
                if (expectedHash.isNullOrEmpty()) {
                    // never install an APK we cannot verify: a release without a checksum must not reach PackageInstaller
                    outFile.delete()
                    AndroidUtilities.runOnUIThread { onDone(null, "В релизе нет SHA-256, установка отменена") }
                    return@postRunnable
                }
                if (actualHash != expectedHash) {
                    outFile.delete()
                    AndroidUtilities.runOnUIThread { onDone(null, "Ошибка проверки SHA-256!") }
                    return@postRunnable
                }
                MawConfig.setString("maw_installed_tag", release.tag)
                AndroidUtilities.runOnUIThread { onDone(outFile, null) }
            } catch (e: Throwable) {
                FileLog.e("MawUpdater download error", e)
                AndroidUtilities.runOnUIThread { onDone(null, e.message ?: "Download failed") }
            }
        }
    }

    @JvmStatic
    fun installApk(activity: Activity, apkFile: File) {
        Utilities.globalQueue.postRunnable {
            try {
                val installer = activity.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                val sessionId = installer.createSession(params)
                installer.openSession(sessionId).use { session ->
                    session.openWrite(apkFile.name, 0, apkFile.length()).use { out ->
                        FileInputStream(apkFile).use { input ->
                            input.copyTo(out, 64 * 1024)
                        }
                        session.fsync(out)
                    }
                    val intent = Intent(activity, activity.javaClass).setAction("com.mawwki.mawgram.INSTALL_RESULT")
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                    val pending = PendingIntent.getActivity(activity, sessionId, intent, flags)
                    session.commit(pending.intentSender)
                }
            } catch (e: Throwable) {
                FileLog.e("MawUpdater installApk error", e)
            }
        }
    }

    @JvmStatic
    fun showUpdateDialog(activity: Activity) {
        val checking = AlertDialog.Builder(activity)
            .setTitle("Обновления MawGram")
            .setMessage("Проверяем GitHub Releases (${currentTag()})...")
            .create()
        checking.show()

        checkNow { rel, err ->
            try { checking.dismiss() } catch (_: Throwable) {}
            if (err != null || rel == null) {
                AlertDialog.Builder(activity)
                    .setTitle("Обновления MawGram")
                    .setMessage(if (err != null) "Ошибка проверки: $err" else "Релизы не найдены")
                    .setPositiveButton("OK", null)
                    .show()
                return@checkNow
            }
            val title = if (rel.newer) "Доступно обновление ${rel.tag}" else "Установлена актуальная версия (${rel.tag})"
            val builder = AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(rel.notes.ifEmpty { "Обновление MawGram ${rel.tag}" })
                .setNegativeButton("Закрыть", null)
            if (rel.apkUrl != null) {
                builder.setPositiveButton("Скачать и установить") { _, _ ->
                    val prog = AlertDialog.Builder(activity)
                        .setTitle("Загрузка ${rel.tag}")
                        .setMessage("0%")
                        .create()
                    prog.show()
                    downloadAndVerify(rel, { p ->
                        prog.setMessage("Загрузка: ${(p * 100).toInt()}% (с проверкой SHA-256)")
                    }) { file, dlErr ->
                        try { prog.dismiss() } catch (_: Throwable) {}
                        if (file != null) {
                            installApk(activity, file)
                        } else {
                            AlertDialog.Builder(activity)
                                .setTitle("Ошибка обновления")
                                .setMessage(dlErr ?: "Не удалось скачать APK")
                                .setPositiveButton("OK", null)
                                .show()
                        }
                    }
                }
            }
            builder.show()
        }
    }

    private fun isNewerTag(remote: String, local: String): Boolean {
        val r = remote.trimStart('v', 'V').split('.').mapNotNull { it.filter(Char::isDigit).toIntOrNull() }
        val l = local.trimStart('v', 'V').split('.').mapNotNull { it.filter(Char::isDigit).toIntOrNull() }
        val len = maxOf(r.size, l.size)
        for (i in 0 until len) {
            val rv = r.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (rv != lv) return rv > lv
        }
        return false
    }

    private fun formatNotes(markdown: String): String {
        return markdown.lines()
            .map { line ->
                var t = line.trim().replace("**", "").replace("__", "")
                while (t.startsWith("#")) t = t.substring(1)
                t = t.trim()
                if (t.startsWith("- ") || t.startsWith("* ")) "• " + t.substring(2).trim() else t
            }
            .joinToString("\n")
            .trim()
    }
}

package com.exteragram.messenger.maw

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import org.json.JSONObject
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.BuildConfig
import org.telegram.messenger.FileLog
import org.telegram.ui.Components.ForegroundDetector
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Saving and restoring MawGram configs ("сохранение конфигов").
 *
 * The live config is already written to `mawgram_config.json` by [MawConfig] (debounced after every change).
 * This object adds the missing pieces:
 *  - an explicit flush when the app goes to the background (so a pending 1 s debounce is never lost);
 *  - full snapshots of the config + presets in `filesDir/maw_configs/` (kept as a small rolling history);
 *  - export/import of the snapshot text (plain JSON envelope or the PC-compatible qz_base64_v1 string);
 *  - sharing a snapshot file through the app's FileProvider.
 *
 * Snapshot envelope:
 *   { "format": "mawgram-backup", "version": 1, "created": <millis>, "app": "<version>",
 *     "settings": { ...all config keys... }, "presets": { ...exd_presets.json... } }
 */
object MawConfigBackup {

    const val FORMAT = "mawgram-backup"
    const val VERSION = 1

    private const val DIR_NAME = "maw_configs"
    private const val FILE_PREFIX = "mawgram_backup_"
    private const val FILE_SUFFIX = ".json"
    const val MAX_BACKUPS = 10
    const val MAX_IMPORT_BYTES = 2 * 1024 * 1024

    @Volatile private var attached = false

    // ---------------------------------------------------------------- files

    private fun backupDir(): File? {
        val ctx = ApplicationLoader.applicationContext ?: return null
        val dir = File(ctx.filesDir, DIR_NAME)
        if (!dir.exists() && !dir.mkdirs()) return null
        return dir
    }

    @JvmStatic
    fun listBackups(): List<File> {
        val dir = backupDir() ?: return emptyList()
        val files = dir.listFiles { f -> f.isFile && f.name.startsWith(FILE_PREFIX) && f.name.endsWith(FILE_SUFFIX) }
        return (files ?: emptyArray<File>()).sortedByDescending { it.lastModified() }
    }

    @JvmStatic
    fun latestBackup(): File? = listBackups().firstOrNull()

    @JvmStatic
    fun deleteBackup(file: File): Boolean {
        return try {
            file.delete()
        } catch (_: Throwable) {
            false
        }
    }

    // ---------------------------------------------------------------- snapshot content

    /**
     * Builds the snapshot envelope for the current config + presets.
     * Device-local keys (ws_proxy*, fast_start*, maw_installed_tag, exd_sync_* ...) are excluded for the same reason
     * [MawSettingsSync] excludes them from PC sync: they describe this device/runtime, not user preferences.
     * Secrets are deliberately excluded: a snapshot can be shared to any app.
     */
    @JvmStatic
    fun exportEnvelope(): JSONObject {
        val root = JSONObject()
        root.put("format", FORMAT)
        root.put("version", VERSION)
        root.put("created", System.currentTimeMillis())
        root.put("app", BuildConfig.VERSION_NAME)
        root.put("settings", MawSettingsSync.currentFilteredSettings(false))
        root.put("presets", MawSettingsSync.readPresets())
        return root
    }

    @JvmStatic
    fun exportText(pretty: Boolean = true): String {
        val env = exportEnvelope()
        return if (pretty) env.toString(2) else env.toString()
    }

    /**
     * Writes a new snapshot into `filesDir/maw_configs/` and prunes the oldest ones beyond [MAX_BACKUPS].
     * Flushes the config first so the snapshot contains the very latest values.
     */
    @JvmStatic
    fun createBackup(): File? {
        val dir = backupDir() ?: return null
        try {
            MawConfig.saveNow()
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            var file = File(dir, "$FILE_PREFIX$stamp$FILE_SUFFIX")
            if (file.exists()) {
                file = File(dir, "${FILE_PREFIX}${stamp}_${System.currentTimeMillis() % 1000}$FILE_SUFFIX")
            }
            file.writeText(exportText(pretty = true), Charsets.UTF_8)
            pruneOld(dir)
            return file
        } catch (e: Throwable) {
            FileLog.e("MawConfigBackup: createBackup failed", e)
            return null
        }
    }

    private fun pruneOld(dir: File) {
        try {
            val all = dir.listFiles { f -> f.isFile && f.name.startsWith(FILE_PREFIX) && f.name.endsWith(FILE_SUFFIX) }
                ?.sortedByDescending { it.lastModified() } ?: return
            for (i in MAX_BACKUPS until all.size) {
                all[i].delete()
            }
        } catch (_: Throwable) {
        }
    }

    /** Restores a snapshot file. Returns true when the snapshot was applied. */
    @JvmStatic
    fun restore(file: File): Boolean {
        if (!file.exists()) return false
        if (file.length() > MAX_IMPORT_BYTES) return false
        return try {
            // A restore is a replacement, not a merge: keys that did not exist when the snapshot was taken
            // must fall back to their defaults.
            importText(file.readText(Charsets.UTF_8), replace = true)
        } catch (e: Throwable) {
            FileLog.e("MawConfigBackup: restore failed", e)
            false
        }
    }

    @JvmStatic
    fun restoreLatest(): Boolean = latestBackup()?.let { restore(it) } ?: false

    /**
     * Imports a snapshot text. Accepts:
     *  - the snapshot envelope `{ "format": "mawgram-backup", "settings": {...}, "presets": {...} }`,
     *  - the PC sync envelope `{ "v": 1, "settings": {...} }`,
     *  - a plain config JSON `{ "key": value, ... }`,
     *  - or a qz_base64_v1 string (the format used by PC MawGram sync).
     *
     * Unknown keys are ignored by [MawConfig.importJsonObject], types are coerced to the defaults' types.
     */
    @JvmStatic
    @JvmOverloads
    fun importText(text: String, replace: Boolean = false): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        if (trimmed.length > MAX_IMPORT_BYTES * 2) return false
        val jsonText = if (trimmed.startsWith("{")) {
            trimmed
        } else {
            val decoded = MawSettingsSync.decodeQzBase64V1(trimmed) ?: return false
            if (decoded.size > MAX_IMPORT_BYTES) return false
            String(decoded, Charsets.UTF_8)
        }
        if (jsonText.length > MAX_IMPORT_BYTES) return false
        return try {
            val root = JSONObject(jsonText)
            val settings = root.optJSONObject("settings") ?: root
            val filtered = JSONObject()
            val keys = settings.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (!MawSettingsSync.isLocalKey(k)) {
                    filtered.put(k, settings.opt(k))
                }
            }
            if (replace) {
                MawConfig.reset()
            }
            MawConfig.importJsonObject(filtered)
            root.optJSONObject("presets")?.let { MawSettingsSync.writePresets(it) }
            MawConfig.saveNow()
            MawGlass.notifyStyleChanged()
            true
        } catch (e: Throwable) {
            FileLog.e("MawConfigBackup: import failed", e)
            false
        }
    }

    @JvmStatic
    fun importFromUri(context: Context, uri: Uri): Boolean {
        return try {
            val text = context.contentResolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) break
                    total += read
                    if (total > MAX_IMPORT_BYTES) return@use null
                    out.write(buf, 0, read)
                }
                out.toByteArray().toString(Charsets.UTF_8)
            } ?: return false
            importText(text)
        } catch (e: Throwable) {
            FileLog.e("MawConfigBackup: importFromUri failed", e)
            false
        }
    }

    // ---------------------------------------------------------------- sharing

    /**
     * Writes the current snapshot to the shared cache and starts a chooser so the user can send the JSON
     * somewhere (file manager, cloud, PC). Returns the shareable file or null when it could not be created.
     */
    @JvmStatic
    fun shareCurrent(activity: Activity): File? {
        val ctx = activity.applicationContext ?: return null
        return try {
            MawConfig.saveNow()
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val dir = File(ctx.cacheDir, "maw_configs").apply { mkdirs() }
            val file = File(dir, "MawGram-config-$stamp.json")
            file.writeText(exportText(pretty = true), Charsets.UTF_8)
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.provider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "MawGram config backup")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(intent, "Поделиться конфигом MawGram").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(chooser)
            file
        } catch (e: Throwable) {
            FileLog.e("MawConfigBackup: shareCurrent failed", e)
            null
        }
    }

    @JvmStatic
    fun shareBackup(activity: Activity, file: File): Boolean {
        val ctx = activity.applicationContext ?: return false
        return try {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.provider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivity(Intent.createChooser(intent, "Поделиться резервной копией"))
            true
        } catch (e: Throwable) {
            FileLog.e("MawConfigBackup: shareBackup failed", e)
            false
        }
    }

    // ---------------------------------------------------------------- background flush

    /**
     * Called once from [ApplicationLoader]. Flushes the config to disk whenever the app goes to the background,
     * so the 1 s debounce in [MawConfig] cannot lose a change if the process is killed right after.
     */
    @JvmStatic
    fun attach() {
        if (attached) return
        attached = true
        try {
            val detector = ForegroundDetector.getInstance() ?: return
            detector.addListener(object : ForegroundDetector.Listener {
                override fun onBecameForeground() {
                }

                override fun onBecameBackground() {
                    try {
                        MawConfig.saveNow()
                    } catch (t: Throwable) {
                        FileLog.e("MawConfigBackup: flush on background failed", t)
                    }
                }
            })
        } catch (t: Throwable) {
            FileLog.e("MawConfigBackup: cannot attach foreground listener", t)
        }
    }
}

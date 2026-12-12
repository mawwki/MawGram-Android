package com.exteragram.messenger.maw

import android.util.Base64
import org.json.JSONObject
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * 1:1 PC-compatible Settings Sync (Telegram/SourceFiles/extera/exd_settings_sync.cpp).
 *
 * Uses the exact same qz_base64_v1 wire format as Qt's qCompress(..., 9).toBase64():
 *   [4-byte big-endian uncompressed length] + [zlib deflate stream] -> Base64
 * And the exact same key exclusion rules (IsLocalKey, IsSecretKey) and chunk size (3000)
 * so backups exported on PC MawGram restore 1:1 on Android MawGram and vice-versa!
 */
object MawSettingsSync {

    const val BOT_USERNAME = "MawGram_bot"
    const val COUNT_KEY = "exd_settings"
    const val CHUNK_PREFIX = "exd_settings_"
    const val UPDATED_KEY = "exd_settings_updated"
    const val ENCODING_KEY = "exd_settings_encoding"
    const val ENCODING_V1 = "qz_base64_v1"
    const val CHUNK_SIZE = 3000

    private val SECRET_PARTS = arrayOf("token", "secret", "password", "api_key", "apikey", "_key")

    @JvmStatic
    fun isLocalKey(key: String): Boolean {
        return key.startsWith("exd_sync_") ||
            key.startsWith("ws_proxy") ||
            key.startsWith("fast_start") ||
            key == "maw_installed_tag" ||
            key == "install_conf" ||
            key == "md3_intro_shown" ||
            key.startsWith("migrated_")
    }

    @JvmStatic
    fun isSecretKey(key: String): Boolean {
        val lower = key.lowercase()
        return SECRET_PARTS.any { lower.contains(it) }
    }

    private fun presetsFile(): File? {
        val ctx = ApplicationLoader.applicationContext ?: return null
        return File(ctx.filesDir, "exd_presets.json")
    }

    @JvmStatic
    fun readPresets(): JSONObject {
        val f = presetsFile() ?: return JSONObject()
        if (!f.exists()) return JSONObject()
        return try {
            JSONObject(f.readText(Charsets.UTF_8))
        } catch (_: Throwable) {
            JSONObject()
        }
    }

    @JvmStatic
    fun writePresets(obj: JSONObject) {
        val f = presetsFile() ?: return
        try {
            f.writeText(obj.toString(), Charsets.UTF_8)
        } catch (e: Throwable) {
            FileLog.e("MawSettingsSync writePresets error", e)
        }
    }

    @JvmStatic
    fun currentFilteredSettings(includeSecrets: Boolean): JSONObject {
        val raw = MawConfig.exportJsonObject()
        val out = JSONObject()
        val keys = raw.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (!isLocalKey(k) && (includeSecrets || !isSecretKey(k))) {
                out.put(k, raw.opt(k))
            }
        }
        return out
    }

    /**
     * Exact Qt qCompress(bytes, 9).toBase64() encoder (4-byte BE length + zlib deflate -> Base64).
     */
    @JvmStatic
    fun encodeQzBase64V1(plainUtf8: ByteArray): String {
        val deflater = Deflater(9)
        deflater.setInput(plainUtf8)
        deflater.finish()
        val out = ByteArrayOutputStream(plainUtf8.size + 16)
        val header = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(plainUtf8.size).array()
        out.write(header)
        val buf = ByteArray(4096)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            if (n > 0) out.write(buf, 0, n)
        }
        deflater.end()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    /**
     * Exact Qt qUncompress(QByteArray::fromBase64(b64)) decoder.
     */
    @JvmStatic
    fun decodeQzBase64V1(encoded: String): ByteArray? {
        return try {
            val raw = Base64.decode(encoded.trim(), Base64.DEFAULT)
            if (raw.size < 6) return null
            val expectedSize = ByteBuffer.wrap(raw, 0, 4).order(ByteOrder.BIG_ENDIAN).int
            if (expectedSize < 0 || expectedSize > 8 * 1024 * 1024) return null
            val inflater = Inflater()
            inflater.setInput(raw, 4, raw.size - 4)
            val out = ByteArrayOutputStream(expectedSize)
            val buf = ByteArray(4096)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n == 0 && inflater.needsInput()) break
                if (n > 0) out.write(buf, 0, n)
            }
            inflater.end()
            out.toByteArray()
        } catch (e: Throwable) {
            FileLog.e("MawSettingsSync decodeQzBase64V1 error", e)
            null
        }
    }

    @JvmStatic
    fun exportSyncEnvelopeBase64(includeSecrets: Boolean = MawConfig.boolValue("exd_sync_keys")): String {
        val envelope = JSONObject()
            .put("v", 1)
            .put("settings", currentFilteredSettings(includeSecrets))
            .put("presets", readPresets())
        return encodeQzBase64V1(envelope.toString().toByteArray(Charsets.UTF_8))
    }

    @JvmStatic
    fun importSyncEnvelope(encodedOrJson: String): Boolean {
        val trimmed = encodedOrJson.trim()
        val jsonText = if (trimmed.startsWith("{")) {
            trimmed
        } else {
            val decoded = decodeQzBase64V1(trimmed) ?: return false
            String(decoded, Charsets.UTF_8)
        }
        return try {
            val root = JSONObject(jsonText)
            val settingsObj = root.optJSONObject("settings") ?: root
            val filtered = JSONObject()
            val keys = settingsObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (!isLocalKey(k)) {
                    filtered.put(k, settingsObj.opt(k))
                }
            }
            MawConfig.importJsonObject(filtered)
            root.optJSONObject("presets")?.let { writePresets(it) }
            MawConfig.setInt("exd_sync_date", (System.currentTimeMillis() / 1000L).toInt())
            MawGlass.notifyStyleChanged()
            true
        } catch (e: Throwable) {
            FileLog.e("MawSettingsSync import error", e)
            false
        }
    }

    @JvmStatic
    fun savePreset(name: String) {
        if (name.isBlank()) return
        val all = readPresets()
        all.put(name.trim(), currentFilteredSettings(false))
        writePresets(all)
    }

    @JvmStatic
    fun applyPreset(name: String): Boolean {
        val all = readPresets()
        val obj = all.optJSONObject(name) ?: return false
        MawConfig.importJsonObject(obj)
        MawGlass.notifyStyleChanged()
        return true
    }

    @JvmStatic
    fun deletePreset(name: String) {
        val all = readPresets()
        all.remove(name)
        writePresets(all)
    }

    @JvmStatic
    fun listPresets(): List<String> {
        val all = readPresets()
        val out = mutableListOf<String>()
        val it = all.keys()
        while (it.hasNext()) out.add(it.next())
        return out.sorted()
    }
}

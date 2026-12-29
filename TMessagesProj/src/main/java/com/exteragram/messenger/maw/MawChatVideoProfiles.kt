package com.exteragram.messenger.maw

import java.io.File
import java.io.IOException
import java.io.InputStream

/** A selection can reference a preset or a file copied for this owner and dialog only. */
internal class MawChatVideoProfiles(private val directory: File, val key: String) {
    private val prefix = "${key}_"

    companion object {
        const val MAX_BYTES = 120L * 1024 * 1024

        fun key(ownerId: Long, dialogId: Long): String? =
            if (ownerId > 0 && dialogId != 0L) "$ownerId.$dialogId" else null
    }

    fun ownedFile(value: String?): File? {
        if (value == null || !value.startsWith(prefix) || !value.endsWith(".mp4")) return null
        val suffix = value.substring(prefix.length, value.length - 4)
        if (suffix.isEmpty() || !suffix.all { it in '0'..'9' || it == '-' }) return null
        return File(directory, value)
    }

    fun resolve(value: String?, cachedPreset: (Int) -> String?): String? {
        val file = ownedFile(value)
        if (file != null) return file.takeIf { it.isFile && it.length() in 1..MAX_BYTES }?.absolutePath
        val preset = value?.toIntOrNull()?.takeIf { it > 0 } ?: return null
        return cachedPreset(preset)
    }

    /** Unique name keeps the previous video intact until the new file passes validation. */
    fun importVideo(input: InputStream, validate: (File) -> Boolean): File {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create wallpaper directory")
        val file = File.createTempFile(prefix, ".mp4", directory)
        var valid = false
        try {
            file.outputStream().buffered().use { output ->
                var total = 0L
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_BYTES) throw IOException("Video too large")
                    output.write(buffer, 0, read)
                }
            }
            if (file.length() == 0L || !validate(file)) throw IOException("Unsupported video")
            valid = true
            return file
        } finally {
            if (!valid) file.delete()
        }
    }
}

package com.exteragram.messenger.maw

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.SoundPool
import android.os.SystemClock
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.R

/**
 * 1:1 port of Telegram/SourceFiles/extera/maw_bass_sounds.h & maw_bass_sounds.cpp.
 * Plays the exact 6 original MawGram bass MP3 samples via low-latency SoundPool
 * using USAGE_MEDIA so Android OEM ROMs never silently mute them when system Touch Sounds are off,
 * with automatic MediaPlayer fallback if a sample has not finished decoding yet.
 */
object MawBassSounds {

    enum class Sound(val index: Int, val configKey: String, val rawResId: Int, val throttleMs: Long, val relativeGain: Float) {
        SCROLL(0, "maw_bass_sound_scroll", R.raw.maw_bass_scroll, 85L, 0.55f),
        CLICK(1, "maw_bass_sound_click", R.raw.maw_bass_click, 50L, 0.80f),
        SEND(2, "maw_bass_sound_send", R.raw.maw_bass_send, 120L, 1.00f),
        SWITCH(3, "maw_bass_sound_switch", R.raw.maw_bass_switch, 110L, 1.00f),
        OPEN(4, "maw_bass_sound_open", R.raw.maw_bass_open, 120L, 0.88f),
        BACK(5, "maw_bass_sound_back", R.raw.maw_bass_back, 95L, 0.80f)
    }

    private var soundPool: SoundPool? = null
    private val sampleIds = IntArray(Sound.entries.size)
    private val loaded = BooleanArray(Sound.entries.size)
    private val lastPlayedAt = LongArray(Sound.entries.size)

    @Volatile
    private var initialized = false

    @JvmStatic
    fun init() {
        if (initialized) return
        val ctx: Context = ApplicationLoader.applicationContext ?: return
        synchronized(this) {
            if (initialized) return
            try {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                val sp = SoundPool.Builder()
                    .setMaxStreams(6)
                    .setAudioAttributes(attrs)
                    .build()
                sp.setOnLoadCompleteListener { _, sampleId, status ->
                    if (status == 0) {
                        for (s in Sound.entries) {
                            if (sampleIds[s.index] == sampleId) {
                                loaded[s.index] = true
                                break
                            }
                        }
                    }
                }
                for (s in Sound.entries) {
                    sampleIds[s.index] = sp.load(ctx, s.rawResId, 1)
                }
                soundPool = sp
                initialized = true
            } catch (e: Throwable) {
                FileLog.e("MawBassSounds init error", e)
            }
        }
    }

    @JvmStatic
    fun shutdown() {
        synchronized(this) {
            try {
                soundPool?.release()
            } catch (_: Throwable) {
            }
            soundPool = null
            initialized = false
            loaded.fill(false)
            sampleIds.fill(0)
        }
    }

    @JvmStatic
    fun isEnabled(): Boolean = MawConfig.boolValue("maw_bass_sounds")

    @JvmStatic
    fun play(sound: Sound) {
        if (!isEnabled() || !MawConfig.boolValue(sound.configKey)) return
        playInternal(sound, force = false)
    }

    /** Plays even if master switch is currently off (used for previewing in settings). */
    @JvmStatic
    fun preview(sound: Sound) {
        playInternal(sound, force = true)
    }

    private fun playInternal(sound: Sound, force: Boolean) {
        if (!initialized) init()
        val idx = sound.index

        val pct = MawConfig.intValue("maw_bass_volume").coerceIn(0, 100)
        if (pct <= 0 && !force) return
        val effectivePct = if (pct <= 0) 75 else pct
        val vol = ((effectivePct / 100f) * sound.relativeGain).coerceIn(0.05f, 1.0f)

        val now = SystemClock.uptimeMillis()
        if (!force && lastPlayedAt[idx] > 0L && (now - lastPlayedAt[idx]) < sound.throttleMs) {
            return
        }
        lastPlayedAt[idx] = now

        val sp = soundPool
        if (sp != null && loaded[idx] && sampleIds[idx] != 0) {
            try {
                val streamId = sp.play(sampleIds[idx], vol, vol, 1, 0, 1.0f)
                if (streamId != 0) return
            } catch (_: Throwable) {
            }
        }

        // Fallback via MediaPlayer if SoundPool sample hasn't finished decoding or OEM SoundPool dropped MP3
        playFallbackMediaPlayer(sound, vol)
    }

    private fun playFallbackMediaPlayer(sound: Sound, vol: Float) {
        val ctx = ApplicationLoader.applicationContext ?: return
        try {
            val mp = MediaPlayer.create(ctx, sound.rawResId) ?: return
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            mp.setVolume(vol, vol)
            mp.setOnCompletionListener { player ->
                try { player.release() } catch (_: Throwable) {}
            }
            mp.setOnErrorListener { player, _, _ ->
                try { player.release() } catch (_: Throwable) {}
                true
            }
            mp.start()
        } catch (_: Throwable) {
        }
    }
}

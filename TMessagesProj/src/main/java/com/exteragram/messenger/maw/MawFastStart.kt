package com.exteragram.messenger.maw

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.ui.Components.ForegroundDetector

/**
 * Warm start ("fast start"): keeps the app process alive after the user leaves, so that the next launch does not
 * have to run application startup again.
 *
 * Why this is the right lever for this app: cold start is dominated by ART verifying and loading 11 dex files
 * (81.6 MB of bytecode, 576 957 method references, minification off). That work is per **process** - it is not
 * per Activity and not per launch. If the process is still alive, none of it repeats: `ApplicationLoader.onCreate`
 * does not run, the dex is already mapped, the theme tables and [MawConfig] are already in memory. Measured on
 * this kind of app the difference between cold and warm start is several hundred milliseconds.
 *
 * Android has no API for the iOS "suspend the process and keep its memory" model, so the closest honest
 * equivalent is: hold the process out of the "cached" oom slot (the first one the system reaps), and give the
 * heavy allocations back when the system asks for them. Both halves matter - a fat cached process is killed
 * before a lean one, which would defeat the point of staying warm.
 *
 * Off by default: it trades a little idle memory for launch time.
 */
object MawFastStart {

    /**
     * How long the process is kept warm after the last Activity goes away. Long enough to cover "closed the app,
     * came back an hour later"; after that the launch is a normal cold one, which is what would have happened
     * anyway without the feature.
     */
    private const val HOLD_MS = 6 * 60 * 60 * 1000L

    @Volatile private var attached = false

    private val handler = Handler(Looper.getMainLooper())
    private val stopRunnable = Runnable { stopService("hold expired") }

    // ---------------------------------------------------------------- public state

    @JvmStatic
    fun isEnabled(): Boolean = MawConfig.boolValue("fast_start")

    @JvmStatic
    fun isServiceRunning(): Boolean = MawFastStartService.running

    /** True when the app is exempt from battery optimisation, i.e. a plain service is enough to stay warm. */
    @JvmStatic
    fun isBatteryExempt(context: Context): Boolean {
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
            pm.isIgnoringBatteryOptimizations(context.packageName)
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * A foreground service is the only way to survive in the background once the app is subject to the Android 8
     * background execution limits. Being on the battery optimisation whitelist lifts those limits, so the
     * notification is only needed when the app is not exempt.
     */
    @JvmStatic
    fun needsForeground(context: Context): Boolean = !isBatteryExempt(context)

    /** How long the current process has been alive - i.e. how warm it actually is. */
    @JvmStatic
    fun processAgeMs(): Long {
        return try {
            if (Build.VERSION.SDK_INT >= 24) {
                SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()
            } else {
                0L
            }
        } catch (_: Throwable) {
            0L
        }
    }

    // ---------------------------------------------------------------- wiring

    /**
     * Called once from [ApplicationLoader] right after [MawConfig] is loaded. Registers the foreground listener
     * that starts the service while the app is still in the foreground - since Android 8 a background app is not
     * allowed to start a service at all, so the moment to do it is when the user is still looking at the app.
     */
    @JvmStatic
    fun attach() {
        if (attached) return
        attached = true

        MawConfig.addListener { key ->
            if (key == "fast_start") {
                AndroidUtilities.runOnUIThread { syncState() }
            }
        }

        val detector = ForegroundDetector.getInstance() ?: return
        detector.addListener(object : ForegroundDetector.Listener {
            override fun onBecameForeground() {
                handler.removeCallbacks(stopRunnable)
                if (isEnabled()) {
                    // We dropped the backdrop bitmaps in the background, so rebuild them now, while the first
                    // frame is still being inflated - otherwise the start would be fast but the glass would
                    // arrive late, which reads as a visual bug rather than as speed
                    if (MawConfig.boolValue("fast_start_trim")) {
                        try {
                            MawGlass.prewarmBackdrop()
                        } catch (t: Throwable) {
                            FileLog.e("MawFastStart: prewarm on foreground failed", t)
                        }
                    }
                    ensureService()
                }
            }

            override fun onBecameBackground() {
                if (!isEnabled()) {
                    stopService("disabled")
                    return
                }
                // Give back the backdrop bitmaps while nothing is drawn. Two full-screen ARGB slices are several
                // megabytes each and a lean process is what actually survives in the cached slot.
                if (MawConfig.boolValue("fast_start_trim")) {
                    try {
                        MawGlass.trimMemory()
                    } catch (t: Throwable) {
                        FileLog.e("MawFastStart: trimMemory on background failed", t)
                    }
                }
                handler.removeCallbacks(stopRunnable)
                handler.postDelayed(stopRunnable, HOLD_MS)
            }
        })
    }

    /** Applies the current setting to the running service. Safe to call from the UI thread. */
    @JvmStatic
    fun syncState() {
        if (!attached) return
        if (isEnabled()) ensureService() else stopService("disabled")
    }

    /** Stops and starts the service, so that a change of the foreground requirement takes effect. */
    @JvmStatic
    fun restart() {
        stopService("restart")
        if (isEnabled()) {
            AndroidUtilities.runOnUIThread({ ensureService() }, 250)
        }
    }

    /**
     * Called from [MawFastStartService]. Hands memory back under pressure and gives up the warm state when the
     * system is about to take the process anyway - staying alive by force is not the goal, staying cheap is.
     */
    @Suppress("DEPRECATION")
    @JvmStatic
    fun onTrimMemory(level: Int) {
        if (!isEnabled()) return
        when (level) {
            ComponentCallbacks2.TRIM_MEMORY_COMPLETE,
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> {
                try {
                    MawGlass.trimMemory()
                } catch (t: Throwable) {
                    FileLog.e("MawFastStart: trimMemory under pressure failed", t)
                }
            }
        }
    }

    // ---------------------------------------------------------------- service control

    private fun ensureService() {
        val ctx = ApplicationLoader.applicationContext ?: return
        val intent = Intent(ctx, MawFastStartService::class.java)
        val needForeground = needsForeground(ctx)
        if (MawFastStartService.running && MawFastStartService.foreground && !needForeground) {
            // Exemption was granted while the service was already running as a foreground one. Restarting it as a
            // plain service takes away the notification the user no longer has to see.
            try {
                ctx.stopService(intent)
            } catch (t: Throwable) {
                FileLog.e("MawFastStart: cannot stop the service for demotion", t)
            }
            handler.postDelayed({ startService(ctx, intent, false) }, 250)
            return
        }
        startService(ctx, intent, needForeground)
    }

    private fun startService(ctx: Context, intent: Intent, needForeground: Boolean) {
        try {
            if (needForeground && Build.VERSION.SDK_INT >= 26) {
                ctx.startForegroundService(intent)
            } else {
                ctx.startService(intent)
            }
        } catch (t: Throwable) {
            // A background start on Android 8+ throws; nothing to recover, the app simply stays cold
            FileLog.e("MawFastStart: cannot start the service", t)
        }
    }

    private fun stopService(reason: String) {
        handler.removeCallbacks(stopRunnable)
        val ctx = ApplicationLoader.applicationContext ?: return
        try {
            ctx.stopService(Intent(ctx, MawFastStartService::class.java))
        } catch (t: Throwable) {
            FileLog.e("MawFastStart: cannot stop the service ($reason)", t)
        }
    }
}

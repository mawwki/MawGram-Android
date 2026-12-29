package com.exteragram.messenger.maw

import android.view.Window

/** Android equivalents of maw_optimization.cpp profiles. The OS manages memory pressure. */
internal object MawPerformance {
    fun apply(index: Int, window: Window?) {
        require(index in 0..3)
        val rich = index == 0
        val lowPower = index >= 2
        val turbo = index == 3
        with(MawConfig) {
            setBool("maw_opt_static_md3e", lowPower)
            setBool("maw_glass_unified_bg", !turbo)
            setInt("maw_glass_blur", intArrayOf(24, 16, 8, 0)[index])
            setBool("maw_anim_enabled", !turbo)
            setInt("maw_anim_intensity", intArrayOf(2, 1, 1, 0)[index])
            setInt("maw_anim_fps", intArrayOf(144, 120, 30, 30)[index])
            setBool("maw_anim_hover", !lowPower)
            setBool("maw_anim_messages", !lowPower)
            setBool("maw_motion_blur", !lowPower)
            setBool("maw_typing_anim", !turbo)
            setBool("maw_typing_smooth_caret", rich)
            setBool("maw_video_bg_pause_inactive", true)
            if (!rich) {
                setBool("maw_avatar_rotate", false)
                setBool("cats_enabled", false)
            }
            if (lowPower) setBool("maw_bass_sounds", false)
            if (turbo) {
                setBool("maw_glass", false)
                setBool("maw_video_bg_enabled", false)
                setBool("maw_anim_splash", false)
            }
        }
        MawMotion.applyPreferredRefreshRate(window)
        if (rich) MawGlass.setStyleMode(MawGlass.STYLE_GLASS_MD3E) else {
            MawGlass.invalidateCache()
            MawGlass.syncMd3Palette()
            MawGlass.notifyStyleChanged()
        }
    }
}

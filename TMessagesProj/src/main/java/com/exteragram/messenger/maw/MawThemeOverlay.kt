package com.exteragram.messenger.maw

import android.util.SparseIntArray
import com.exteragram.messenger.maw.style.StyleSelection

/** Publish both theme tables and their owner in one reference, never four independent volatile fields. */
object MawThemeOverlay {
    private const val NO_OVERRIDE = 0x00000001
    private data class Tables(val selection: StyleSelection, val light: SparseIntArray, val dark: SparseIntArray)
    @Volatile private var cached: Tables? = null

    @JvmStatic fun invalidateCache() { cached = null }

    private fun tables(): Tables {
        val selection = MawGlass.styleSelection()
        cached?.takeIf { it.selection === selection }?.let { return it }
        synchronized(this) {
            cached?.takeIf { it.selection === selection }?.let { return it }
            return Tables(selection, selection.engine.colors(selection.settings, false),
                selection.engine.colors(selection.settings, true)).also { cached = it }
        }
    }

    @JvmStatic fun resolveColorOrSentinel(key: Int, dark: Boolean): Int {
        val tables = tables()
        return (if (dark) tables.dark else tables.light).get(key, NO_OVERRIDE)
    }
    @JvmStatic fun isSentinel(color: Int): Boolean = color == NO_OVERRIDE
}

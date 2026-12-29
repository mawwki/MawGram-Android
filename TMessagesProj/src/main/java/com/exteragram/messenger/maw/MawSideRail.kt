package com.exteragram.messenger.maw

import org.telegram.messenger.BuildVars
import org.telegram.messenger.R

/**
 * 1:1 port of Telegram/SourceFiles/extera/maw_side_rail.h & maw_side_rail.cpp
 * adapted for Android mobile bottom navigation & tablet side rail.
 */
object MawSideRail {

    data class ItemDef(val id: String, val label: Int, val icon: Int)

    @JvmField
    val ALL_ITEMS: List<ItemDef> = listOf(
        ItemDef("chats", R.string.MainTabsChats, R.drawable.msg_discussion),
        ItemDef("contacts", R.string.Contacts, R.drawable.msg_contacts),
        ItemDef("calls", R.string.Calls, R.drawable.msg_calls),
        ItemDef("saved", R.string.SavedMessages, R.drawable.msg_saved),
        ItemDef("settings", R.string.MawPreferences, R.drawable.ic_mawgram_settings),
        ItemDef("search", R.string.Search, R.drawable.msg_search),
        ItemDef("archive", R.string.ArchivedChats, R.drawable.msg_archive),
        ItemDef("plugins", R.string.MawPlugins, R.drawable.msg_plugins),
        ItemDef("ghost", R.string.MawRailGhost, R.drawable.msg_stories_stealth),
        ItemDef("ai", R.string.MawAiChat, R.drawable.maw_ic_sparkles),
        ItemDef("night", R.string.Theme, R.drawable.msg_theme)
    ).filterNot { it.id == "plugins" && BuildVars.IS_LITE_VERSION }

    @JvmStatic
    fun findItem(id: String): ItemDef? = ALL_ITEMS.firstOrNull { it.id == id }

    @JvmStatic
    fun activeIds(): MutableList<String> {
        val raw = MawConfig.stringValue("maw_rail_items")
        val out = mutableListOf<String>()
        for (part in raw.split(',')) {
            val id = part.trim()
            if (id.isNotEmpty() && findItem(id) != null && !out.contains(id)) {
                out.add(id)
            }
        }
        return out
    }

    @JvmStatic
    fun bottomIds(): MutableList<String> {
        val raw = MawConfig.stringValue("maw_rail_bottom_items")
        val out = mutableListOf<String>()
        for (part in raw.split(',')) {
            val id = part.trim()
            if (id.isNotEmpty() && findItem(id) != null && !out.contains(id)) {
                out.add(id)
            }
        }
        return out
    }

    @JvmStatic
    fun saveActiveIds(ids: List<String>) {
        MawConfig.setString("maw_rail_items", ids.joinToString(","))
    }

    @JvmStatic
    fun saveBottomIds(ids: List<String>) {
        MawConfig.setString("maw_rail_bottom_items", ids.joinToString(","))
    }

    @JvmStatic
    fun toggleId(id: String, enabled: Boolean) {
        val ids = activeIds()
        if (enabled && !ids.contains(id)) {
            ids.add(id)
            saveActiveIds(ids)
        } else if (!enabled && ids.remove(id)) {
            saveActiveIds(ids)
        }
    }

    @JvmStatic
    fun moveItem(id: String, delta: Int) {
        val ids = activeIds()
        val idx = ids.indexOf(id)
        if (idx < 0) return
        val target = (idx + delta).coerceIn(0, ids.lastIndex)
        if (target != idx) {
            val tmp = ids[idx]
            ids[idx] = ids[target]
            ids[target] = tmp
            saveActiveIds(ids)
        }
    }

    /** 0 = top/bottom bar standard, 1 = bottom dock, 2 = hidden */
    @JvmStatic
    fun navPosition(): Int = MawConfig.intValue("maw_rail_nav_pos").coerceIn(0, 2)

    @JvmStatic
    fun showMenuButton(): Boolean = MawConfig.boolValue("maw_rail_show_menu")

    @JvmStatic
    fun showThemeToggle(): Boolean = MawConfig.boolValue("maw_rail_show_theme")

    @JvmStatic
    fun showEditButton(): Boolean = MawConfig.boolValue("maw_rail_show_edit")

    @JvmStatic
    fun compact(): Boolean = MawConfig.boolValue("maw_rail_compact")

    @JvmStatic
    fun itemHeightDp(): Int = if (compact()) 42 else 52
}

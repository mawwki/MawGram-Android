package com.exteragram.messenger.maw

/**
 * 1:1 port of Telegram/SourceFiles/extera/maw_side_rail.h & maw_side_rail.cpp
 * adapted for Android mobile bottom navigation & tablet side rail.
 */
object MawSideRail {

    data class ItemDef(val id: String, val title: String)

    @JvmField
    val ALL_ITEMS: List<ItemDef> = listOf(
        ItemDef("chats", "Все чаты"),
        ItemDef("contacts", "Контакты"),
        ItemDef("calls", "Звонки"),
        ItemDef("saved", "Избранное"),
        ItemDef("settings", "Настройки"),
        ItemDef("search", "Поиск"),
        ItemDef("archive", "Архив"),
        ItemDef("plugins", "Плагины"),
        ItemDef("ghost", "Режим призрака"),
        ItemDef("ai", "Чат с ИИ"),
        ItemDef("night", "Ночной режим")
    )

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

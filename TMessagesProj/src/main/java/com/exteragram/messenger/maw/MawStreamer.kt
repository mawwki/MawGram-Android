package com.exteragram.messenger.maw

/**
 * 1:1 port of Telegram/SourceFiles/extera/extera_streamer.h & extera_streamer.cpp.
 * Privacy shield for streaming/screen sharing with per-category (Private/Bot/Group/Channel)
 * hide rules, per-peer shown/hidden exceptions, phone/username/ID masking, and presets.
 */
object MawStreamer {

    enum class ChatType { PRIVATE, BOT, GROUP, CHANNEL }
    enum class ExceptionState { NONE, SHOWN, HIDDEN }

    data class ChatHide(val avatar: Boolean, val name: Boolean, val text: Boolean) {
        val any: Boolean get() = avatar || name || text
        val all: Boolean get() = avatar && name && text
    }

    @JvmStatic
    fun active(): Boolean = MawConfig.boolValue("streamer_mode")

    @JvmStatic
    fun setActive(enabled: Boolean) {
        MawConfig.setBool("streamer_mode", enabled)
        MawGlass.notifyStyleChanged()
    }

    @JvmStatic
    fun fullMode(): Boolean = active() && MawConfig.boolValue("streamer_full")

    @JvmStatic
    fun hideSelfName(): Boolean = active() && MawConfig.boolValue("streamer_name")

    @JvmStatic
    fun hideSelfAvatar(): Boolean = active() && MawConfig.boolValue("streamer_avatar")

    @JvmStatic
    fun hideSelfProfile(): Boolean = active() && MawConfig.boolValue("streamer_profile")

    @JvmStatic
    fun notificationsMuted(): Boolean = active() && MawConfig.boolValue("streamer_notifications_off")

    @JvmStatic
    fun placeholderName(): String = "Hidden"

    @JvmStatic
    fun exceptionFor(peerId: Long): ExceptionState {
        val idStr = peerId.toString()
        val shown = MawConfig.stringValue("streamer_shown").split(',').map { it.trim() }
        if (shown.contains(idStr)) return ExceptionState.SHOWN
        val hidden = MawConfig.stringValue("streamer_hidden").split(',').map { it.trim() }
        if (hidden.contains(idStr)) return ExceptionState.HIDDEN
        return ExceptionState.NONE
    }

    @JvmStatic
    fun setException(peerId: Long, state: ExceptionState) {
        val idStr = peerId.toString()
        val shown = MawConfig.stringValue("streamer_shown").split(',').map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
        val hidden = MawConfig.stringValue("streamer_hidden").split(',').map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
        shown.remove(idStr)
        hidden.remove(idStr)
        when (state) {
            ExceptionState.SHOWN -> shown.add(idStr)
            ExceptionState.HIDDEN -> hidden.add(idStr)
            ExceptionState.NONE -> {}
        }
        MawConfig.setString("streamer_shown", shown.joinToString(","))
        MawConfig.setString("streamer_hidden", hidden.joinToString(","))
    }

    @JvmStatic
    fun forPeer(peerId: Long, type: ChatType): ChatHide {
        if (!active()) return ChatHide(false, false, false)
        return when (exceptionFor(peerId)) {
            ExceptionState.SHOWN -> ChatHide(false, false, false)
            ExceptionState.HIDDEN -> ChatHide(true, true, true)
            ExceptionState.NONE -> {
                if (fullMode()) {
                    ChatHide(true, true, true)
                } else {
                    val prefix = when (type) {
                        ChatType.PRIVATE -> "streamer_private"
                        ChatType.BOT -> "streamer_bots"
                        ChatType.GROUP -> "streamer_groups"
                        ChatType.CHANNEL -> "streamer_channels"
                    }
                    ChatHide(
                        avatar = MawConfig.boolValue("${prefix}_avatar"),
                        name = MawConfig.boolValue("${prefix}_name"),
                        text = MawConfig.boolValue("${prefix}_text")
                    )
                }
            }
        }
    }

    @JvmStatic
    fun maskPhone(formatted: String): String {
        if (!active() && !MawConfig.boolValue("hide_phone")) return formatted
        val mode = if (active()) MawConfig.intValue("streamer_phone") else MawConfig.intValue("hide_phone_mode")
        return when (mode) {
            0 -> "Unknown"
            1 -> "••••••••••"
            else -> formatted
        }
    }

    @JvmStatic
    fun maskId(id: String): String {
        if (!active()) return id
        return when (MawConfig.intValue("streamer_id")) {
            0 -> if (id.length > 4) "${id.take(2)}••••${id.takeLast(2)}" else "••••"
            1 -> "••••••••"
            else -> id
        }
    }

    @JvmStatic
    fun maskUsername(username: String): String {
        if (!active()) return username
        return when (MawConfig.intValue("streamer_username")) {
            0 -> "@••••••"
            1 -> ""
            else -> username
        }
    }
}

package com.exteragram.messenger.maw

import org.json.JSONObject

internal data class MawQuickChat(val id: Long, val activity: Long, val unread: Int)

/** Telegram's main list puts its own pins first. Quick chats have a separate pin order. */
internal class MawQuickChatOrder {
    data class Snapshot(val bar: List<MawQuickChat>, val picker: List<MawQuickChat>)

    // Telegram timestamps have second precision. Break ties by arrival on this account.
    private val arrivals = HashMap<Long, Long>()
    private var sequence = 0L

    fun onMessage(id: Long) {
        arrivals[id] = ++sequence
    }

    fun snapshot(dialogs: List<MawQuickChat>, pins: List<Long>): Snapshot {
        val byId = dialogs.associateBy { it.id }
        arrivals.keys.retainAll(byId.keys)
        val recent = byId.values.sortedWith(
            compareByDescending<MawQuickChat> { it.activity }.thenByDescending { arrivals[it.id] ?: 0L }
        )
        if (pins.isEmpty()) return Snapshot(recent, recent)

        val pinned = pins.toCollection(LinkedHashSet())
        val bar = pinned.mapNotNullTo(ArrayList(recent.size), byId::get)
        recent.filterTo(bar) { it.id !in pinned }
        return Snapshot(bar, recent)
    }
}

/** Keep one backup-compatible config key, with a separate list per Telegram user ID. */
internal class MawQuickChatPins(raw: String, legacyOwner: Long) {
    private val accounts = if (raw.startsWith("{")) {
        runCatching { JSONObject(raw) }.getOrNull() ?: JSONObject()
    } else JSONObject()

    val migrated = raw.isNotBlank() && !raw.startsWith("{") && legacyOwner != 0L

    init {
        if (migrated) write(legacyOwner, parse(raw))
    }

    private fun parse(value: String) = value.split(',')
        .mapNotNull { it.trim().toLongOrNull() }
        .filter { it != 0L }
        .distinct()
        .toMutableList()

    fun read(owner: Long) = parse(accounts.optString(owner.toString(), ""))

    fun write(owner: Long, peers: List<Long>) {
        if (peers.isEmpty()) accounts.remove(owner.toString())
        else accounts.put(owner.toString(), peers.joinToString(","))
    }

    override fun toString() = if (accounts.length() == 0) "" else accounts.toString()
}

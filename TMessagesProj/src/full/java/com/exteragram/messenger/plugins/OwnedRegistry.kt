package com.exteragram.messenger.plugins

/** Owner and local ID form one key. Readers see a complete immutable registration list. */
internal class OwnedRegistry<T> {
    data class Key(val owner: String, val id: String)
    private val entries = LinkedHashMap<Key, T>()
    @Volatile private var published: List<T> = emptyList()

    @Synchronized fun put(owner: String, id: String, value: T): T? {
        val previous = entries.put(Key(owner, id), value)
        published = entries.values.toList()
        return previous
    }

    @Synchronized fun remove(owner: String, id: String): T? {
        val previous = entries.remove(Key(owner, id)) ?: return null
        published = entries.values.toList()
        return previous
    }

    @Synchronized fun removeOwner(owner: String): List<T> {
        val removed = entries.filterKeys { it.owner == owner }.values.toList()
        entries.keys.removeAll { it.owner == owner }
        published = entries.values.toList()
        return removed
    }

    fun snapshot(): List<T> = published
}

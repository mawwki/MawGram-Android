package com.exteragram.messenger.plugins

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

fun main() {
    val registry = OwnedRegistry<String>()
    check(registry.put("one", "button", "first") == null)
    check(registry.put("two", "button", "second") == null)
    check(registry.snapshot().toSet() == setOf("first", "second"))
    check(registry.remove("intruder", "button") == null)
    val held = registry.snapshot()
    check(registry.put("one", "button", "replacement") == "first")
    check(held == listOf("first", "second"))
    check(registry.removeOwner("one") == listOf("replacement"))
    check(registry.snapshot() == listOf("second"))
    val pool = Executors.newFixedThreadPool(4)
    val gate = CountDownLatch(1)
    val jobs = (0..3).map { owner -> pool.submit {
        gate.await()
        repeat(2000) { i ->
            registry.put("owner$owner", "slot${i % 20}", "$owner-$i")
            if (i % 3 == 0) registry.remove("owner$owner", "slot${(i + 1) % 20}")
            if (i % 17 == 0) registry.removeOwner("owner$owner")
            check(registry.snapshot().contains("second"))
        }
    } }
    gate.countDown()
    jobs.forEach { it.get() }
    pool.shutdown()
    check(registry.remove("two", "button") == "second")
    println("Owned menu registry: duplicate IDs, replacement, owner removal, immutable snapshots and 8000 concurrent registrations passed")
}

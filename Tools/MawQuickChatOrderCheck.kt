// Standalone JVM regression checks. Pass org.json:json on the classpath as JSON_JAR.
// kotlinc -cp "$JSON_JAR" TMessagesProj/src/main/java/com/exteragram/messenger/maw/MawQuickChatOrder.kt Tools/MawQuickChatOrderCheck.kt -d /tmp/quick-check.jar
// kotlin -cp "$JSON_JAR:/tmp/quick-check.jar" com.exteragram.messenger.maw.MawQuickChatOrderCheckKt
package com.exteragram.messenger.maw

fun main() {
    testAccountPins()
    val order = MawQuickChatOrder()
    val rows = (1L..100L).map { MawQuickChat(it, it, 0) }
    val pins = listOf(3L, 1L)
    val (bar, picker) = order.snapshot(rows, pins)
    check(picker.size == 100) { "Expected every loaded chat, saw ${picker.size}" }
    check(picker.first().id == 100L)
    check(bar.take(4).map { it.id } == listOf(3L, 1L, 100L, 99L))
    check(bar.size == 100 && bar.toSet().size == 100)
    val later = rows + listOf(MawQuickChat(-303L, 100, 1), MawQuickChat(101L, 100, 2))
    order.onMessage(-303)
    order.onMessage(101)
    check(order.snapshot(later, pins).bar[2].id == 101L)
    order.onMessage(-303)
    check(order.snapshot(later, pins).picker.first().id == -303L)
    val refreshed = later.map { if (it.id == 2L) it.copy(activity = 105L, unread = 3) else it }
    check(order.snapshot(refreshed, pins).bar[2].unread == 3)
    check(order.snapshot(refreshed, listOf(1L, 3L)).bar.first().id == 1L)
    check(order.snapshot(rows, listOf(-303L)).bar.size == rows.size)
    check(order.snapshot(emptyList(), pins).bar.isEmpty())
    check(order.snapshot(rows + rows, pins).bar.size == 100)
    println("Quick chat order checks passed")
}

fun testAccountPins() {
    val migration = MawQuickChatPins("4,-5,0,-5,xx,8,4611686018427387905", 44)
    check(migration.migrated)
    check(migration.read(44) == listOf(4L, -5L, 8L, 4611686018427387905L))
    check(migration.read(55).isEmpty())
    migration.write(55, listOf(-5L, 9L))
    val restored = MawQuickChatPins(migration.toString(), 55)
    check(!restored.migrated)
    check(restored.read(44) == migration.read(44))
    check(restored.read(55) == listOf(-5L, 9L))
    restored.write(44, emptyList())
    check(restored.read(44).isEmpty())
    check(restored.read(55) == listOf(-5L, 9L))
    check(MawQuickChatPins(restored.toString(), 44).read(44).isEmpty())
    check(MawQuickChatPins("4,3,2", 0).read(0).isEmpty())
    println("Quick chat account migration checks passed")
}

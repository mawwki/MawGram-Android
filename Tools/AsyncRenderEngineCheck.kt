package com.exteragram.messenger.maw

import java.lang.ref.WeakReference
import java.util.ArrayDeque
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Hold both queues still during trim. Even a discarded callback can pin an entire Activity. */
private fun checkCancelledFrames() {
    val main = ArrayDeque<Runnable>()
    val worker = ArrayDeque<Runnable>()
    val refs = mutableListOf<Pair<String, WeakReference<*>>>()
    fun cancel(rendered: Boolean) {
        val owner = Any()
        val input = IntArray(32_768)
        val slot = AsyncRenderEngine.Frames<IntArray>(main::addLast, worker::addLast)
        refs.add("owner" to WeakReference(owner))
        refs.add("input" to WeakReference(input))
        slot.submitJava({
            input.copyOf().also { refs.add("result" to WeakReference(it)) }
        }) { error("cancelled frame delivered to $owner") }
        if (rendered) worker.removeLast().run()
        slot.clear()
    }
    repeat(8) {
        cancel(false)
        cancel(true)
    }
    val probe = WeakReference(Any())
    System.gc()
    check(probe.get() == null) { "run this JVM check with explicit GC enabled" }
    val retained = refs.filter { it.second.get() != null }.groupingBy { it.first }.eachCount()
    check(retained.isEmpty()) { "clear() retained frame references in stalled queues: $retained" }
    while (worker.isNotEmpty()) worker.removeFirst().run()
    while (main.isNotEmpty()) main.removeFirst().run()
    println("Cancelled frames released inputs, results and owners before queue drain")
}

/** JVM tests driven by a deterministic main queue and a real two-thread producer pool. */
fun main() {
    checkCancelledFrames()
    val main = ArrayDeque<Runnable>()
    val gpu = ArrayDeque<Runnable>()
    val frames = AsyncRenderEngine.Frames<Int>(main::addLast, gpu::addLast)
    val rendered = mutableListOf<Int>()
    val presented = mutableListOf<Int?>()
    fun submit(accent: Int) = frames.submit({
        rendered.add(accent)
        accent
    }) {
        check(it == frames.front)
        presented.add(it)
    }
    for (accent in listOf(1, 2, 3)) submit(accent)
    check(frames.pending && frames.front == null && gpu.size == 1)
    gpu.removeFirst().run()
    check(frames.front == null && presented.isEmpty() && gpu.isEmpty())
    main.removeFirst().run()
    check(frames.pending && frames.front == 1 && gpu.size == 1)
    gpu.removeFirst().run()
    check(frames.front == 1)
    main.removeFirst().run()
    check(!frames.pending && frames.front == 3)
    check(rendered == listOf(1, 3) && presented == listOf(1, 3))
    println("Paused wallpaper, three updates before first swap, presented=$presented")

    frames.submit({ null }) { check(it == null && frames.front == 3) }
    gpu.removeFirst().run()
    main.removeFirst().run()
    check(frames.front == 3 && !frames.pending)
    submit(4)
    gpu.removeFirst().run()
    submit(5)
    frames.clear()
    check(!frames.pending && frames.front == null)
    submit(6)
    gpu.removeFirst().run()
    main.removeFirst().run()
    check(frames.pending && frames.front == null)
    main.removeFirst().run()
    check(frames.front == 6 && presented == listOf(1, 3, 6) && !frames.pending)
    submit(7)
    frames.clear()
    gpu.removeFirst().run()
    check(rendered == listOf(1, 3, 4, 6) && main.isEmpty())

    val pool = Executors.newFixedThreadPool(2)
    val owner = Thread.currentThread()
    val output = LinkedBlockingQueue<Runnable>()
    val first = AsyncRenderEngine.Frames<IntArray>(output::put, pool::execute)
    val second = AsyncRenderEngine.Frames<IntArray>(output::put, pool::execute)
    val started = CountDownLatch(2)
    val release = CountDownLatch(1)
    val failure = AtomicBoolean()
    try {
        for ((id, slot) in listOf(first, second).withIndex()) {
            slot.submit({
                check(Thread.currentThread() !== owner)
                val pixels = IntArray(16_384)
                pixels.fill(id + 1, 0, 8192)
                started.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                pixels.fill(id + 1, 8192)
                pixels
            }) {
                check(Thread.currentThread() === owner)
                check(it === slot.front && it!!.all { pixel -> pixel == id + 1 })
            }
        }
        check(started.await(5, TimeUnit.SECONDS))
        check(first.front == null && second.front == null && output.isEmpty())
        release.countDown()
        repeat(2) { checkNotNull(output.poll(5, TimeUnit.SECONDS)).run() }
        val previous = checkNotNull(first.front)
        first.submit({ IntArray(20) { 9 } }) { failure.set(true) }
        val late = checkNotNull(output.poll(5, TimeUnit.SECONDS))
        first.clear()
        late.run()
        check(!failure.get() && first.front == null && previous.all { it == 1 })
        check(second.front!!.all { it == 2 })

        // Race an actual render with a surface replacement. The completed
        // cancelled pixels must never enter the UI queue, even transiently.
        val rendering = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val slot = AsyncRenderEngine.Frames<IntArray>(output::put) { job ->
            pool.execute {
                try { job.run() } finally { finished.countDown() }
            }
        }
        slot.submit({
            rendering.countDown()
            check(proceed.await(5, TimeUnit.SECONDS))
            IntArray(16_384)
        }) { failure.set(true) }
        check(rendering.await(5, TimeUnit.SECONDS))
        slot.clear()
        proceed.countDown()
        check(finished.await(5, TimeUnit.SECONDS))
        check(output.isEmpty() && !failure.get() && !slot.pending && slot.front == null)
        slot.submit({ intArrayOf(42) }) { check(it === slot.front) }
        checkNotNull(output.poll(5, TimeUnit.SECONDS)).run()
        check(slot.front?.single() == 42)
    } finally {
        release.countDown()
        pool.shutdownNow()
    }
    println("Front published on owner only after all pixels were written, isolated owners, stale callbacks discarded")
}

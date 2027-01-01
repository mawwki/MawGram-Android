package com.exteragram.messenger.maw

import android.os.Handler
import android.os.Looper
import android.os.Process
import java.util.concurrent.Callable
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.function.Consumer

/** Shared offscreen workers. EGL producers supply their own context-affine dispatcher. */
internal object AsyncRenderEngine {
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val workerId = AtomicInteger()
    private val workers by lazy {
        ThreadPoolExecutor(2, 2, 30L, TimeUnit.SECONDS, LinkedBlockingQueue()) { job ->
            Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
                job.run()
            }, "MawOffscreen-${workerId.incrementAndGet()}")
        }.apply { allowCoreThreadTimeOut(true) }
    }

    @JvmStatic fun execute(task: Runnable) = workers.execute(task)

    /**
     * One completed front and one worker-owned back per producer. Only the immutable result
     * crosses threads. A previously presented bitmap can still belong to a HWUI display list,
     * so it must never be returned to the worker for in-place updates.
     *
     * Submit and clear on the UI thread. [render] work uses immutable inputs sampled on
     * the caller's Choreographer tick. At most one additional request waits behind a slow
     * producer. Replacing it keeps the last palette/size change even when motion is paused.
     */
    class Frames<T : Any> internal constructor(
        private val publish: (Runnable) -> Unit,
        private val dispatch: (Runnable) -> Unit
    ) {
        @JvmOverloads constructor(dispatch: (Runnable) -> Unit = AsyncRenderEngine::execute) :
            this({ main.post(it) }, dispatch)

        // Queues may outlive the view. Both the worker and UI task keep only this
        // request, so clear() releases the owner, captured inputs and pending pixels.
        private class Request<T : Any>(
            @Volatile private var owner: Frames<T>?,
            @Volatile private var render: (() -> T?)?,
            var present: ((T?) -> Unit)?
        ) : Runnable {
            @Volatile var back: T? = null

            override fun run() {
                val task = render ?: return
                render = null
                back = try {
                    task()
                } catch (_: Exception) {
                    null
                } catch (_: OutOfMemoryError) {
                    null
                }
                // clear() may have run during rendering, before back was written.
                val slot = owner
                if (slot == null) back = null
                else slot.publish(Runnable { owner?.complete(this) })
            }

            fun discard() {
                owner = null
                render = null
                present = null
                back = null
            }
        }
        private val shown = AtomicReference<T?>()
        private val producing = AtomicReference<Request<T>?>()
        private var queued: Request<T>? = null

        val front: T? get() = shown.get()
        val pending: Boolean get() = producing.get() != null

        fun submit(render: () -> T?, present: (T?) -> Unit) {
            val request = Request(this, render, present)
            if (pending) queued = request else start(request)
        }

        fun submitJava(render: Callable<T?>, present: Consumer<T?>) =
            submit(render::call, present::accept)

        private fun start(request: Request<T>) {
            producing.set(request)
            dispatch(request)
        }

        private fun complete(request: Request<T>) {
            // A surface destruction, trim, or replacement can race an already posted frame.
            if (!producing.compareAndSet(request, null)) return
            val back = request.back
            val present = request.present
            request.discard()
            if (back != null) shown.set(back)
            queued?.let {
                queued = null
                start(it)
            }
            present?.invoke(back)
        }

        fun clear() {
            queued = null
            producing.getAndSet(null)?.discard()
            shown.set(null)
        }
    }
}

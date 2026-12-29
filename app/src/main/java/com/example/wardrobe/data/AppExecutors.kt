package com.example.wardrobe.data

import android.os.Handler
import android.os.Looper
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

object AppExecutors {
    internal val storage = Executors.newSingleThreadExecutor { Thread(it, "wardrobe-storage") }
    val images = Executors.newFixedThreadPool(2) { Thread(it, "wardrobe-import") }
    internal const val PHOTO_PARALLELISM = 2
    internal val photoDecode = Executors.newFixedThreadPool(PHOTO_PARALLELISM) { Thread(it, "wardrobe-photo") }
    // Cache writes are optional. A fast fling must not retain an unbounded queue of bitmaps.
    internal val thumbnailWrites = ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(3), ThreadFactory { Thread(it, "wardrobe-thumbnail-cache") },
        ThreadPoolExecutor.DiscardOldestPolicy())
    val compute = Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors().coerceIn(2, 4)) {
        Thread(it, "wardrobe-compute")
    }
    private val handler = Handler(Looper.getMainLooper())
    val main = Executor { handler.post(it) }
}

// Called from the main thread. A cancelled calculation may already have posted its result.
class LatestTask<T> {
    private var version = 0L
    private var running: Future<*>? = null

    fun submit(work: () -> T, deliver: (T) -> Unit) {
        cancel()
        val request = version
        running = AppExecutors.compute.submit {
            val result = work()
            AppExecutors.main.execute {
                if (version == request) {
                    running = null
                    deliver(result)
                }
            }
        }
    }

    fun cancel() {
        version++
        running?.let {
            it.cancel(true)
            if (it is Runnable) (AppExecutors.compute as? ThreadPoolExecutor)?.remove(it)
        }
        running = null
    }
}

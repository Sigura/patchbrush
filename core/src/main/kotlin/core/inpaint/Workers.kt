package core.inpaint

import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicIntegerArray

/** Runs image rows on the calling thread plus `threads - 1` helpers. */
internal class Workers(private val threads: Int, private val minParallelTargets: Int = 2048) : Closeable {
    private val pool = if (threads > 1) {
        Executors.newFixedThreadPool(threads - 1) { Thread(it, "inpaint").apply { isDaemon = true } }
    } else {
        null
    }

    @Volatile
    private var failed = false

    /** Calls `body` for rows 0 until `rows`; rows start in order. Little work stays on the calling thread. */
    fun forEachRow(rows: Int, targets: Int, body: (Int) -> Unit) {
        if (pool == null || targets < minParallelTargets) {
            for (row in 0 until rows) body(row)
            return
        }
        val next = AtomicInteger()
        val job = Runnable {
            try {
                while (!failed) {
                    val row = next.getAndIncrement()
                    if (row >= rows) break
                    body(row)
                }
            } catch (e: Throwable) {
                failed = true
                throw e
            }
        }
        val helpers = List(threads - 1) { pool.submit(job) }
        try {
            job.run()
        } finally {
            helpers.forEach { it.get() }
        }
    }

    /** Waits until `row` has finished `column`; returns how many columns it has finished. */
    fun awaitAbove(finished: AtomicIntegerArray, row: Int, column: Int): Int {
        while (true) {
            val done = finished.get(row)
            if (done > column) return done
            check(!failed) { "Another worker failed" }
            Thread.yield()
        }
    }

    override fun close() {
        pool?.shutdown()
    }
}

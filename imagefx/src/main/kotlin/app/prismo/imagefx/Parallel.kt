package app.prismo.imagefx

import java.util.concurrent.ForkJoinPool
import java.util.concurrent.ForkJoinTask
import java.util.concurrent.RecursiveAction
import kotlin.math.max

/**
 * Splits per-row work across the CPU cores. Rows are independent in every
 * effect that uses this, so the result is identical to a single-threaded run.
 */
object Parallel {

    private val pool = ForkJoinPool(max(1, Runtime.getRuntime().availableProcessors()))

    /** Below this many pixels of work the threading overhead costs more than it saves. */
    private const val MIN_PIXELS = 1 shl 15

    /**
     * Calls [body] with disjoint `[start, end)` ranges that together cover `0 until count`.
     * [costPerItem] is roughly how many pixels one item touches (the row width for rows).
     */
    fun ranges(count: Int, costPerItem: Int, body: (start: Int, end: Int) -> Unit) {
        if (count <= 0) return
        val threads = pool.parallelism
        if (threads <= 1 || count < 2 || count.toLong() * costPerItem < MIN_PIXELS) {
            body(0, count)
            return
        }
        // A few chunks per core, so a slow core doesn't hold everyone up.
        val chunk = max(1, (count + threads * 4 - 1) / (threads * 4))
        val task = Split(0, count, chunk, body)
        if (ForkJoinTask.getPool() === pool) task.invoke() else pool.invoke(task)
    }

    /** Runs [body] for bands of rows of an image of the given size. */
    fun rows(width: Int, height: Int, body: (y0: Int, y1: Int) -> Unit) = ranges(height, width, body)

    /** Fills a new `width * height` pixel array in parallel; [pixel] gets the flat index. */
    inline fun pixels(width: Int, height: Int, crossinline pixel: (i: Int) -> Int): IntArray {
        val out = IntArray(width * height)
        rows(width, height) { y0, y1 ->
            for (i in y0 * width until y1 * width) out[i] = pixel(i)
        }
        return out
    }

    private class Split(
        val start: Int,
        val end: Int,
        val chunk: Int,
        val body: (Int, Int) -> Unit,
    ) : RecursiveAction() {
        override fun compute() {
            if (end - start <= chunk) {
                body(start, end)
                return
            }
            val mid = start + (end - start) / 2
            invokeAll(Split(start, mid, chunk, body), Split(mid, end, chunk, body))
        }
    }
}

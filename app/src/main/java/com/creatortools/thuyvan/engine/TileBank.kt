package com.creatortools.thuyvan.engine

import com.creatortools.thuyvan.PhotoSampler
import com.creatortools.thuyvan.engine.K.NP
import com.creatortools.thuyvan.engine.K.S

/**
 * Ngân hàng ô ảnh thật 48×48 (planar R|G|B, uint8), vòng tròn: luôn được nạp thêm ô mới nên không bị học thuộc một tập cố định.
 * Mỗi lần lấy lật/xoay ngẫu nhiên (8 phép đối xứng) như bản HTML.
 */
class TileBank(private val sampler: PhotoSampler, private val cap: Int = 3000) {
    private val pb = 3 * NP
    private val ring = ByteArray(cap * pb)
    @Volatile var count = 0; private set
    private var pos = 0
    @Volatile private var alive = true
    private var thread: Thread? = null

    fun start() {
        alive = true
        thread = Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            var first = true
            while (alive) {
                try {
                    val b = sampler.nextBatch(if (first) 128 else 32)
                    val k = b.size / pb
                    if (k > 0) { push(b, k); first = false }
                    // đủ đầy thì nạp chậm lại cho đỡ tranh CPU với việc huấn luyện
                    Thread.sleep(if (k == 0) 8000L else if (count < 600) 300L else 2500L)
                } catch (e: InterruptedException) { return@Thread } catch (e: Throwable) { try { Thread.sleep(5000) } catch (_: InterruptedException) { return@Thread } }
            }
        }, "tv-bank").also { it.isDaemon = true; it.start() }
    }

    fun stop() { alive = false; thread?.interrupt(); thread = null }

    @Synchronized private fun push(b: ByteArray, k: Int) {
        for (i in 0 until k) {
            System.arraycopy(b, i * pb, ring, pos * pb, pb)
            pos = (pos + 1) % cap; if (count < cap) count++
        }
    }

    fun take(h: FloatArray, frac: Float, rng: Rng): Boolean {
        val n = count
        if (n == 0 || rng.f() >= frac) return false
        val o = rng.int(n) * pb; val g = rng.int(8); val M = S - 1
        for (c in 0 until 3) {
            val co = o + c * NP; val ho = c * NP
            for (y in 0 until S) for (x in 0 until S) {
                val sy: Int; val sx: Int
                when (g) {
                    0 -> { sy = y; sx = x }
                    1 -> { sy = y; sx = M - x }
                    2 -> { sy = M - y; sx = x }
                    3 -> { sy = M - y; sx = M - x }
                    4 -> { sy = x; sx = y }
                    5 -> { sy = x; sx = M - y }
                    6 -> { sy = M - x; sx = y }
                    else -> { sy = M - x; sx = M - y }
                }
                h[ho + y * S + x] = (ring[co + sy * S + sx].toInt() and 255).toFloat()
            }
        }
        return true
    }
}

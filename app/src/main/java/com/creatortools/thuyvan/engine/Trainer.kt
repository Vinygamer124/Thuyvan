package com.creatortools.thuyvan.engine

import android.content.Context
import com.creatortools.thuyvan.PhotoSampler
import com.creatortools.thuyvan.Prefs
import com.creatortools.thuyvan.engine.K.NACT
import com.creatortools.thuyvan.engine.K.NC
import com.creatortools.thuyvan.engine.K.NPAR
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.*

data class TrainState(
    val running: Boolean = false,
    val steps: Long = 0,
    val loss: Float = 0f,
    val meanAcc: Float = 0f,
    val fp: Float? = null,
    val fn: Float? = null,
    val speed: Int = 0,
    val acc: FloatArray = FloatArray(NC),
    val zPos: Float = Float.NaN,
    val zNeg: Float = Float.NaN,
    val lr: Float = 0f,
    val gradNorm: Float = 0f,
    val skipped: Int = 0,
    val bank: Int = 0,
    val threads: Int = 0,
    val loaded: Boolean = false,
)

/** Điểm vào duy nhất của engine: giữ mô hình, chạy vòng huấn luyện trên luồng riêng, phát trạng thái cho UI/dịch vụ. */
object TrainerHost {
    lateinit var app: Context; private set
    val model = Model()
    lateinit var sampler: PhotoSampler; private set
    private val _state = MutableStateFlow(TrainState())
    val state: StateFlow<TrainState> = _state.asStateFlow()
    private val file get() = File(app.filesDir, "model.bin")

    @Volatile private var running = false
    private var loop: Thread? = null
    private var bank: TileBank? = null
    /** Gọi khi qua mốc mỗi 10.000 bước (để dịch vụ bắn thông báo). */
    @Volatile var onMilestone: ((Long) -> Unit)? = null

    fun init(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext
        sampler = PhotoSampler(app)
        val ok = model.load(file)
        if (!ok) model.init()
        else if (!model.motionSeeded) { model.initMotionFromStd(); model.motionSeeded = true }   // khởi động ấm đầu dò mờ chuyển động từ đầu dò thường đã học
        publish(false, 0, 0f, 0f, 0f, 0)
        _state.value = _state.value.copy(loaded = ok)
    }

    val isRunning get() = running

    @Synchronized fun start() {
        if (running) return
        running = true
        if (Prefs.useReal) { bank = TileBank(sampler).also { it.start() } }
        loop = Thread({ runLoop() }, "tv-train").also { it.start() }
    }

    @Synchronized fun stop(save: Boolean = true) {
        if (!running) return
        running = false
        val t = loop; loop = null
        try { t?.join(8000) } catch (_: InterruptedException) { }
        bank?.stop(); bank = null
        if (save) saveNow()
        _state.value = _state.value.copy(running = false)
    }

    fun saveNow() { try { synchronized(model) { model.save(file) } } catch (_: Exception) { } }

    fun resetModel() {
        if (running) stop(true)
        synchronized(model) { model.init(); STK.fill(0); SREF.fill(-1f); gnE = 0f; plateauMul = 1f; lossRef = Float.MAX_VALUE; refStep = 0L }
        saveNow(); publish(false, 0, 0f, 0f, 0f, 0)
    }

    // ================= vòng huấn luyện =================
    private val CW = FloatArray(NC) { 1f }
    private val STK = IntArray(NC); private val SREF = FloatArray(NC) { -1f }; private val SSTEP = LongArray(NC)
    private var gnE = 0f
    private var skipN = 0
    private val PGOOD = FloatArray(NPAR); private var pgInit = false
    private var lastLr = 0f; private var lastGn = 0f
    private var plateauMul = 1f; private var lossRef = Float.MAX_VALUE; private var refStep = 0L

    private fun runLoop() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_LESS_FAVORABLE)
        val nW = Prefs.threads
        val per = Prefs.perWorker
        val pool = Executors.newFixedThreadPool(nW) { r -> Thread(r, "tv-w").also { it.priority = Thread.NORM_PRIORITY - 1 } }
        val workers = Array(nW) { Worker(System.nanoTime() + it * 7919L) }
        val rng = Rng()
        val bn = nW * per
        val plan = IntArray(bn)
        var t0 = System.nanoTime(); var cnt = 0
        var lastSave = System.currentTimeMillis()
        var lastMile = model.steps / 10000
        try {
            while (running) {
                val m = model
                m.normPat()
                for (i in 0 until bn) plan[i] = pickCat(rng)
                val realFrac = if (Prefs.useReal) Prefs.realFrac / 100f else 0f
                val fs = ArrayList<Future<*>>(nW)
                for (w in 0 until nW) {
                    val slice = plan.copyOfRange(w * per, (w + 1) * per)
                    val wk = workers[w]; val bk = bank
                    fs.add(pool.submit { wk.run(m, slice, bk, realFrac) })
                }
                for (f in fs) f.get()
                // gộp
                val G = workers[0].G
                for (w in 1 until nW) { val g = workers[w].G; for (i in 0 until NPAR) G[i] += g[i] }
                val sc = FloatArray(NC); val sn = FloatArray(NC); val zm = FloatArray(NC); val zn = FloatArray(NC); val ps = FloatArray(4 * NC)
                val zs = DoubleArray(4); var sl = 0.0
                for (wk in workers) {
                    for (c in 0 until NC) { sc[c] += wk.SC[c]; sn[c] += wk.SN[c]; zm[c] += wk.ZCM[c]; zn[c] += wk.ZCN[c] }
                    for (i in 0 until 4 * NC) ps[i] += wk.PSX[i]
                    for (i in 0 until 4) zs[i] += wk.zst[i]
                    sl += wk.loss
                }
                synchronized(m) {
                    if (zs[1] > 0) { val v = (zs[0] / zs[1]).toFloat(); m.zEp = if (m.zEp.isNaN()) v else m.zEp * .97f + .03f * v }
                    if (zs[3] > 0) { val v = (zs[2] / zs[3]).toFloat(); m.zEn = if (m.zEn.isNaN()) v else m.zEn * .97f + .03f * v }
                    mergeStats(m, bn, sc, sn, sl.toFloat(), zm, zn)
                    mergeRates(m, ps)
                    adam(m, G, bn)
                }
                cnt += bn
                val now = System.nanoTime()
                if (now - t0 >= 1_000_000_000L) {
                    val sp = (cnt * 1e9 / (now - t0)).toInt(); cnt = 0; t0 = now
                    publish(true, sp, m.zEp, m.zEn, lastLr, nW)
                    if (System.currentTimeMillis() - lastSave > 60_000L) { saveNow(); lastSave = System.currentTimeMillis() }
                }
                val mile = m.steps / 10000
                if (mile > lastMile) { lastMile = mile; onMilestone?.invoke(mile * 10000) }
            }
        } catch (e: Throwable) {
            running = false
        } finally {
            pool.shutdownNow()
        }
    }

    private fun pickCat(rng: Rng): Int {
        var s = 0f; for (c in 0 until NACT) s += CW[c]
        var r = rng.f() * s
        for (c in 0 until NACT) { r -= CW[c]; if (r < 0) return c }
        return NACT - 1
    }

    private fun stallCheck(m: Model, c: Int) {
        if (c == 11 || c >= NC) return
        if (SREF[c] < 0) { SREF[c] = m.acc[c]; SSTEP[c] = m.steps; return }
        if (m.steps - SSTEP[c] < 100) return
        val gain = m.acc[c] - SREF[c]
        if (m.acc[c] < .85f && gain < .02f) STK[c] = min(3, STK[c] + 1) else if (gain >= .03f) STK[c] = 0
        SREF[c] = m.acc[c]; SSTEP[c] = m.steps
    }

    private fun mergeStats(m: Model, bn: Int, sc: FloatArray, sn: FloatArray, sl: Float, zm: FloatArray, zn: FloatArray) {
        for (c in 0 until NC) {
            if (sn[c] > 0) { val d = .99.pow(sn[c].toDouble()).toFloat(); m.acc[c] = m.acc[c] * d + (1 - d) * sc[c] / sn[c] }
            if (zn[c] > 0) { val d = .99.pow(zn[c].toDouble()).toFloat(); m.zmis[c] = m.zmis[c] * d + (1 - d) * zm[c] / zn[c] }
            if (c >= NACT) continue
            val ms = max(0f, 1 - m.acc[c])
            val hm = if (m.PHn[c] > 30 && c != 11) max(0f, 1 - m.PHr[c]) else 0f
            val w = max(ms, hm)
            stallCheck(m, c)
            val focus = .3f + 8f * w * w + 3f * hm * hm + 1.5f * m.zmis[c]
            // SỬA: bản HTML ghim nhóm “kẹt” ở trọng số cố định 0,5 (thấp hơn rất nhiều so với nhóm khó nhưng chưa kẹt) nên nhóm khó nhất lại bị bỏ đói.
            // Ở đây chỉ giảm còn 60% công thức bình thường, sàn 0,5.
            CW[c] = if (c != 11) (if (STK[c] >= 2) focus * 1.2f else focus) else .5f + 2f * ms + 1.5f * m.zmis[c]
            if (c == 13) CW[c] *= 2f   // 24 đầu dò mờ chuyển động (8 hướng × 3 mức dài) chia nhau mẫu của nhóm này
        }
        m.lossE = m.lossE * .98f + .02f * sl / bn / 2f
    }

    private fun mergeRates(m: Model, ps: FloatArray) {
        for (c in 0 until NC) {
            var n = ps[NC + c]
            if (n > 0) { val d = .99.pow(n.toDouble()).toFloat(); m.PHr[c] = m.PHr[c] * d + (1 - d) * ps[c] / n; m.PHn[c] = min(1e6f, m.PHn[c] + n) }
            n = ps[3 * NC + c]
            if (n > 0) { val d = .99.pow(n.toDouble()).toFloat(); m.NRr[c] = m.NRr[c] * d + (1 - d) * ps[2 * NC + c] / n; m.NRn[c] = min(1e6f, m.NRn[c] + n) }
        }
        // cân bằng mất dấu / báo nhầm: báo nhầm đã thấp mà mất dấu còn cao thì dồn gradient về phía mẫu dương
        var sh = 0f; var ah = 0; var sn = 0f; var an = 0
        for (c in 1 until NACT) { if (m.PHn[c] > 30) { sh += m.PHr[c]; ah++ }; if (m.NRn[c] > 30) { sn += m.NRr[c]; an++ } }
        if (ah > 0 && an > 0) {
            val tgt = ((1 - sh / ah) / ((1 - sn / an) + .03f)).coerceIn(1f, 3f)
            m.posW = m.posW * .98f + .02f * tgt
        }
    }

    /**
     * Adam. SỬA so với bản HTML: lr = .004/(1+bước/6000) giảm quá nhanh (còn 1/6 ở bước 30.000, 1/11 ở bước 60.000) trong khi mô hình
     * còn chưa hội tụ ở các nhóm khó → độ chính xác gần như đứng yên. Ở đây: khởi động 200 bước, giảm chậm 1/(1+bước/40000), sàn 40%.
     */
    private fun adam(m: Model, G: FloatArray, bn: Int) {
        val P = m.P
        if (!pgInit) { System.arraycopy(P, 0, PGOOD, 0, NPAR); pgInit = true }
        val inv = 1f / bn
        var q = 0.0; var fin = true
        for (i in 0 until NPAR) { val g = G[i]; if (!g.isFinite()) { fin = false; break }; q += g.toDouble() * g }
        if (!fin) { skipN++; return }
        val gn = (sqrt(q) * inv).toFloat(); lastGn = gn
        var sc = 1f
        if (gnE > 0 && gn > 8 * gnE) sc = 8 * gnE / gn
        gnE = if (gnE > 0) .98f * gnE + .02f * min(gn, 8 * gnE) else gn
        val t = m.steps + 1
        val b1 = .9f; val b2 = .999f
        val c1 = 1 - b1.toDouble().pow(t.toDouble()).toFloat(); val c2 = 1 - b2.toDouble().pow(t.toDouble()).toFloat()
        val base = Prefs.lrMilli * .001f
        val warm = min(1f, t / 200f)
        // giảm lr khi loss đứng yên: mỗi 5.000 bước, nếu loss không tốt hơn mốc ≥ 1% thì lr × 0,8 (sàn 0,4); có cải thiện thì nhích lên lại
        if (t - refStep >= 5000) {
            var ma = 0f; for (c in 0 until K.NACT) ma += m.acc[c]; ma /= K.NACT
            if (lossRef != Float.MAX_VALUE) plateauMul = if (ma < lossRef + .004f) max(.7f, plateauMul * .9f) else min(1f, plateauMul * 1.15f)
            lossRef = if (lossRef == Float.MAX_VALUE) ma else max(lossRef, ma); refStep = t
        }
        val lr = base * warm * max(.5f, 1f / (1f + t / 40000f)) * plateauMul
        lastLr = lr
        // pattern (0..D) và θ bị đóng băng như HTML mặc định (PFRZ=1); huấn luyện đầu dò thường [D, OFT) và đầu dò mờ chuyển động [NPAR0, NPAR)
        for (seg in 0..1) {
            val lo = if (seg == 0) K.D else K.NPAR0; val hi = if (seg == 0) K.OFT else K.NPAR
            val M1 = m.M1; val M2 = m.M2
            for (i in lo until hi) {
                val g = G[i] * inv * sc
                M1[i] = b1 * M1[i] + (1 - b1) * g; M2[i] = b2 * M2[i] + (1 - b2) * g * g
                P[i] -= lr * (M1[i] / c1) / (sqrt(M2[i] / c2) + 1e-8f)
                // AdamW: co trọng số tách khỏi gradient (không co độ chệch) → chống quá khớp vào vài kiểu tấn công, giữ biên z ổn định
                if (i < K.OBD || (i >= K.NPAR0 && i < K.OBM)) P[i] -= lr * 0.01f * P[i]
            }
        }
        var ok = true
        for (seg in 0..1) {
            val lo = if (seg == 0) K.D else K.NPAR0; val hi = if (seg == 0) K.OFT else K.NPAR
            for (i in lo until hi) if (!P[i].isFinite()) { ok = false; break }
        }
        if (!ok) { System.arraycopy(PGOOD, 0, P, 0, NPAR); m.M1.fill(0f); m.M2.fill(0f); skipN++ }
        else if (t % 50 == 0L) System.arraycopy(P, 0, PGOOD, 0, NPAR)
        m.steps = t
    }

    private fun publish(run: Boolean, speed: Int, zp: Float, zn: Float, lr: Float, nW: Int) {
        val m = model
        var s = 0f; for (c in 0 until NACT) s += m.acc[c]
        var sh = 0f; var ah = 0; var sn = 0f; var an = 0; var tot = 0f
        for (c in 0 until NACT) {
            tot += m.PHn[c] + m.NRn[c]
            if (c > 0 && m.PHn[c] > 0) { sh += m.PHr[c]; ah++ }
            if (m.NRn[c] > 0) { sn += m.NRr[c]; an++ }
        }
        val fp: Float?; val fn: Float?
        if (ah > 0 && an > 0 && tot >= 150) { fp = 1 - sn / an; fn = 1 - sh / ah } else { fp = null; fn = null }
        _state.value = TrainState(
            running = run, steps = m.steps, loss = m.lossE, meanAcc = s / NACT, fp = fp, fn = fn, speed = speed,
            acc = m.acc.copyOf(), zPos = zp, zNeg = zn, lr = lr, gradNorm = lastGn, skipped = skipN,
            bank = bank?.count ?: 0, threads = nW, loaded = _state.value.loaded
        )
    }
}

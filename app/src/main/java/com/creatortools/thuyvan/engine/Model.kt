package com.creatortools.thuyvan.engine

import com.creatortools.thuyvan.engine.K.D
import com.creatortools.thuyvan.engine.K.DF
import com.creatortools.thuyvan.engine.K.NC
import com.creatortools.thuyvan.engine.K.NH
import com.creatortools.thuyvan.engine.K.NMH
import com.creatortools.thuyvan.engine.K.NPAR
import java.io.*
import kotlin.math.sqrt

/**
 * P = [p_raw (3×16×16) | W0 W1 W2 (mỗi bộ DF) | B0 B1 B2 | θ (4) | M0…M23 (đầu dò mờ chuyển động) | BM (24)]
 * Bản này huấn luyện p (đóng băng như HTML mặc định, PFRZ=1), W0..W2, B0..B2; nhánh mờ chuyển động giữ nguyên giá trị khởi tạo.
 */
class Model {
    val P = FloatArray(NPAR)
    val M1 = FloatArray(NPAR)
    val M2 = FloatArray(NPAR)

    @Volatile var steps = 0L
    @Volatile var lossE = 0.7f
    val acc = FloatArray(NC) { .5f }
    /** tỉ lệ dò đúng (dương) / bác bỏ đúng (âm) theo nhóm, EMA theo số mẫu */
    val PHr = FloatArray(NC) { .5f }; val PHn = FloatArray(NC)
    val NRr = FloatArray(NC) { .5f }; val NRn = FloatArray(NC)
    val zmis = FloatArray(NC) { .3f }
    var zEp = Float.NaN; var zEn = Float.NaN
    /** trọng số mẫu dương: tự tăng (1..3) khi mất dấu cao hơn báo nhầm */
    @Volatile var posW = 1f

    val pat = FloatArray(D)
    var patRms = 1f
    /** đầu dò mờ chuyển động đã được khởi tạo từ đầu dò thường đã huấn luyện (mô hình giai đoạn 1–2 chưa có cờ này) */
    @Volatile var motionSeeded = false

    fun W(h: Int, off: Int = 0) = D + h * DF + off
    fun bd(h: Int) = K.OBD + h
    /** đầu dò mờ chuyển động thứ i = hướng·ML + mức dài */
    fun mW(i: Int) = K.NPAR0 + i * DF
    fun mb(i: Int) = K.OBM + i

    fun init(rng: Rng = Rng()) {
        P.fill(0f); M1.fill(0f); M2.fill(0f)
        for (i in 0 until D) P[i] = rng.randn()
        for (h in 0 until NH) for (i in 0 until DF) P[W(h) + i] = rng.randn() * .02f
        P[K.OFT] = .5f; P[K.OFT + 1] = .5f; P[K.OFT + 2] = 0f; P[K.OFT + 3] = 0f
        initMotionFromStd(); motionSeeded = true
        steps = 0; lossE = .7f; posW = 1f
        acc.fill(.5f); resetMeasures()
        normPat()
    }

    fun initMotionFromStd() {
        for (i in 0 until NMH) {
            val h = K.MHRi[i % K.ML]
            System.arraycopy(P, W(h), P, K.NPAR0 + i * DF, DF)
            P[K.OBM + i] = P[bd(h)]
        }
    }

    fun resetMeasures() {
        for (c in 0 until NC) { PHr[c] = acc[c]; NRr[c] = acc[c]; PHn[c] = 0f; NRn[c] = 0f }
    }

    fun normPat() {
        var q = 0.0
        for (i in 0 until D) q += P[i] * P[i]
        patRms = (sqrt(q / D) + 1e-6).toFloat()
        for (i in 0 until D) pat[i] = P[i] / patRms
    }

    // ---------- lưu / nạp (nhị phân, ghi nguyên tử) ----------
    fun save(f: File) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        DataOutputStream(BufferedOutputStream(FileOutputStream(tmp), 1 shl 16)).use { o ->
            o.writeInt(MAGIC); o.writeInt(NPAR); o.writeInt(NC)
            o.writeLong(steps); o.writeFloat(lossE)
            for (v in P) o.writeFloat(v)
            for (v in M1) o.writeFloat(v)
            for (v in M2) o.writeFloat(v)
            for (a in arrayOf(acc, PHr, PHn, NRr, NRn, zmis)) for (v in a) o.writeFloat(v)
            o.writeInt(if (motionSeeded) 1 else 0)
        }
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    fun load(f: File): Boolean {
        if (!f.exists()) return false
        return try {
            DataInputStream(BufferedInputStream(FileInputStream(f), 1 shl 16)).use { i ->
                if (i.readInt() != MAGIC || i.readInt() != NPAR) return false
                val nc = i.readInt(); if (nc < 1 || nc > NC) return false   // file cũ ít nhóm hơn: nhóm mới giữ giá trị khởi tạo
                steps = i.readLong(); lossE = i.readFloat()
                for (k in P.indices) P[k] = i.readFloat()
                for (k in M1.indices) M1[k] = i.readFloat()
                for (k in M2.indices) M2[k] = i.readFloat()
                for (a in arrayOf(acc, PHr, PHn, NRr, NRn, zmis)) for (k in 0 until nc) a[k] = i.readFloat()
                // cờ cuối file (file cũ chưa có → false)
                motionSeeded = try { i.readInt() == 1 } catch (e: EOFException) { false }
            }
            if (P.any { !it.isFinite() }) return false
            normPat(); true
        } catch (e: Exception) { false }
    }

    companion object { const val MAGIC = 0x54565731 }   // "TVW1"
}

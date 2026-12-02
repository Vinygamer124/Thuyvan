package com.creatortools.thuyvan.engine

import com.creatortools.thuyvan.engine.K.AL
import com.creatortools.thuyvan.engine.K.D
import com.creatortools.thuyvan.engine.K.DF
import com.creatortools.thuyvan.engine.K.HR
import com.creatortools.thuyvan.engine.K.MD
import com.creatortools.thuyvan.engine.K.MHRi
import com.creatortools.thuyvan.engine.K.ML
import com.creatortools.thuyvan.engine.K.MMAX
import com.creatortools.thuyvan.engine.K.NH
import com.creatortools.thuyvan.engine.K.NP
import com.creatortools.thuyvan.engine.K.S
import com.creatortools.thuyvan.engine.K.T
import com.creatortools.thuyvan.engine.K.TT
import kotlin.math.*

/**
 * Dò và nhúng trên ảnh thật (tab Kiểm tra). Làm việc trên bản SAO của tham số nên không tranh chấp với luồng huấn luyện.
 *
 * Dò: lấy tối đa 64 ô 48×48 phân bố đều (gốc ô là bội của 16 nên pha lưới 16 px chung cho cả ảnh), gấp phần dư của từng ô như lúc huấn luyện,
 * lấy TRUNG BÌNH các bản gấp rồi chấm điểm mọi độ lệch lưới 16×16 → z của đỉnh. Ba đầu dò thường (mức mờ) đều được thử.
 * Nhánh mờ chuyển động: chỉ chạy khi z thường dưới ngưỡng VÀ ảnh có tính định hướng (tensor cấu trúc gradient); hướng ước lượng từ chính ảnh nhận được,
 * chỉ thử 2 ô hướng kề quanh hướng đó × 3 mức chiều dài (6 đầu dò), dùng lại các bản gấp đã tính, ngưỡng z riêng.
 */
class Detector(P0: FloatArray) {
    class Result(
        val branch: Int,            // 0 = không thấy, 1 = đầu dò thường, 2 = nhánh mờ chuyển động
        val z: Float,               // z cao nhất của nhánh quyết định (hoặc nhánh thường nếu không thấy)
        val zStd: Float, val zMot: Float,   // NaN nếu nhánh không chạy
        val headStd: Int, val headMot: Int, // đầu dò thắng (mờ chuyển động: hướng*ML + mức dài)
        val prob: Float,            // σ(điểm + bias) của đầu dò thắng — chỉ để tham khảo
        val tiles: Int, val coh: Float, val angleDeg: Float, val directional: Boolean,
        val shiftX: Int, val shiftY: Int,
    ) { val found get() = branch != 0 }

    private val P = P0.copyOf()
    private val pat = FloatArray(D)
    private val dsp = Dsp()
    private val tile = FloatArray(3 * NP); private val hostQ = FloatArray(3 * NP)
    private val mh = FloatArray(NP); private val vP = FloatArray(NP)
    private val yT = FloatArray(NP); private val mrT = FloatArray(NP); private val mT = FloatArray(NP)
    private val zs = FloatArray(256); private val zg = FloatArray(256)

    init {
        var q = 0.0
        for (i in 0 until D) q += P[i] * P[i]
        val rms = (sqrt(q / D) + 1e-6).toFloat()
        for (i in 0 until D) pat[i] = P[i] / rms
    }

    /** px: ARGB, w×h. Lỗi nếu ảnh nhỏ hơn 48 px. */
    fun detect(px: IntArray, w: Int, h: Int, zDet: Float, zDetM: Float): Result {
        require(w >= S && h >= S) { "ảnh nhỏ hơn 48 px" }
        val nx = w / S; val ny = h / S; val total = nx * ny
        val nT = min(total, 64)
        val sums = Array(NH) { FloatArray(DF) }
        val xo = FloatArray(DF)
        var jxx = 0.0; var jyy = 0.0; var jxy = 0.0
        for (t in 0 until nT) {
            val idx = (t.toLong() * total / nT).toInt()
            val tx = (idx % nx) * S; val ty = (idx / nx) * S
            load(px, w, h, tx, ty, tile)
            dsp.detPrep(tile, mh, vP, P)
            for (hd in 0 until NH) {
                dsp.foldHead(tile, S, S, 0, 0, HR[hd], xo, mh, vP)
                val s = sums[hd]; for (i in 0 until DF) s[i] += xo[i]
            }
            // tensor cấu trúc gradient trên độ sáng (đối xứng, không nội suy nên không lệch theo góc)
            dsp.luma(tile, yT)
            for (y in 1 until S - 1) for (x in 1 until S - 1) {
                val gx = (yT[y * S + x + 1] - yT[y * S + x - 1]) * .5f; val gy = (yT[(y + 1) * S + x] - yT[(y - 1) * S + x]) * .5f
                jxx += gx * gx; jyy += gy * gy; jxy += gx * gy
            }
        }
        val inv = 1f / nT
        for (hd in 0 until NH) { val s = sums[hd]; for (i in 0 until DF) s[i] *= inv }

        // ---- đầu dò thường: thử cả 3 mức mờ ----
        var zStd = Float.NEGATIVE_INFINITY; var hStd = 0; var pStd = 0f; var sxS = 0; var syS = 0
        for (hd in 0 until NH) {
            val wo = D + hd * DF
            zScan(sums[hd], P, wo, zs)
            var k = 0; for (i in 1 until 256) if (zs[i] > zs[k]) k = i
            val z = zGrad(zs, k, zg)
            if (z.isFinite() && z > zStd) { zStd = z; hStd = hd; pStd = sigm(zs[k] + P[K.OBD + hd]); sxS = k and 15; syS = k shr 4 }
        }

        // ---- ước lượng hướng ----
        val tr = jxx + jyy
        var coh = 0f; var theta = 0f
        if (tr > 1e-6) {
            val d = sqrt((jxx - jyy) * (jxx - jyy) + 4 * jxy * jxy)
            coh = (d / tr).toFloat()
            val phi = .5 * atan2(2 * jxy, jxx - jyy)                 // hướng gradient mạnh nhất (vuông góc với hướng mờ)
            var th = phi + PI / 2
            while (th < 0) th += PI; while (th >= PI) th -= PI
            theta = th.toFloat()
        }
        val directional = coh >= K.ANISO

        if (zStd >= zDet || !directional) {
            return Result(if (zStd >= zDet) 1 else 0, zStd, zStd, Float.NaN, hStd, -1, pStd, nT, coh, Math.toDegrees(theta.toDouble()).toFloat(), directional, sxS, syS)
        }

        // ---- nhánh mờ chuyển động: 2 ô hướng kề × 3 mức dài ----
        val x = theta / K.MDIR
        val dLo = floor(x).toInt().mod(MD); val dHi = (dLo + 1) % MD
        var zMot = Float.NEGATIVE_INFINITY; var hMot = -1; var pMot = 0f; var sxM = 0; var syM = 0
        for (dd in intArrayOf(dLo, dHi)) for (l in 0 until ML) {
            val i = dd * ML + l
            zScan(sums[MHRi[l]], P, K.NPAR0 + i * DF, zs)
            var k = 0; for (j in 1 until 256) if (zs[j] > zs[k]) k = j
            val z = zGrad(zs, k, zg)
            if (z.isFinite() && z > zMot) { zMot = z; hMot = i; pMot = sigm(zs[k] + P[K.OBM + i]); sxM = k and 15; syM = k shr 4 }
        }
        val deg = Math.toDegrees(theta.toDouble()).toFloat()
        return if (zMot >= zDetM) Result(2, zMot, zStd, zMot, hStd, hMot, pMot, nT, coh, deg, true, sxM, syM)
        else Result(0, max(zStd, zMot), zStd, zMot, hStd, hMot, pStd, nT, coh, deg, true, sxS, syS)
    }

    /** Nhúng thích nghi trên toàn ảnh theo từng ô 48×48 (gốc ô là bội của 16 → pha lưới chung). Ô ở mép đệm bằng cách lặp biên, chỉ ghi phần nằm trong ảnh. */
    fun embed(px: IntArray, w: Int, h: Int, strength: Float = 1f, progress: ((Float) -> Unit)? = null): IntArray {
        require(w >= S && h >= S) { "ảnh nhỏ hơn 48 px" }
        val out = px.copyOf()
        val nx = (w + S - 1) / S; val ny = (h + S - 1) / S
        for (ty in 0 until ny) {
            for (tx in 0 until nx) {
                val x0 = tx * S; val y0 = ty * S
                load(px, w, h, x0, y0, hostQ)
                for (i in 0 until 3 * NP) hostQ[i] = jr(hostQ[i])
                dsp.luma(hostQ, yT)
                val nu = dsp.maskMap(yT, mrT, vP, P)
                for (i in 0 until NP) { val v = mrT[i] / nu; mT[i] = if (v > MMAX) MMAX else v }
                for (ly in 0 until S) {
                    val gy = y0 + ly; if (gy >= h) break
                    for (lx in 0 until S) {
                        val gx = x0 + lx; if (gx >= w) break
                        val p = ly * S + lx; val u = (ly and 15) * T + (lx and 15); val e = AL * strength * mT[p]
                        val a = px[gy * w + gx] ushr 24
                        val r = jr(clamp255(hostQ[p] + e * pat[u])).toInt()
                        val g = jr(clamp255(hostQ[NP + p] + e * pat[TT + u])).toInt()
                        val b = jr(clamp255(hostQ[2 * NP + p] + e * pat[2 * TT + u])).toInt()
                        out[gy * w + gx] = (a shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }
            }
            progress?.invoke((ty + 1f) / ny)
        }
        return out
    }

    /** Nạp ô 48×48 tại (x0,y0) vào dạng planar float (lặp biên nếu ra ngoài; alpha đặt lên nền trắng như lúc lấy mẫu huấn luyện). */
    private fun load(px: IntArray, w: Int, h: Int, x0: Int, y0: Int, dst: FloatArray) {
        for (ly in 0 until S) {
            val gy = min(h - 1, y0 + ly)
            for (lx in 0 until S) {
                val gx = min(w - 1, x0 + lx)
                val p = px[gy * w + gx]; val a = p ushr 24
                var r = (p shr 16) and 255; var g = (p shr 8) and 255; var b = p and 255
                if (a < 255) { r = (r * a + 255 * (255 - a)) / 255; g = (g * a + 255 * (255 - a)) / 255; b = (b * a + 255 * (255 - a)) / 255 }
                val i = ly * S + lx
                dst[i] = r.toFloat(); dst[NP + i] = g.toFloat(); dst[2 * NP + i] = b.toFloat()
            }
        }
    }
}

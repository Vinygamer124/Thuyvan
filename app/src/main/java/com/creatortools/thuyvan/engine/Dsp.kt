package com.creatortools.thuyvan.engine

import com.creatortools.thuyvan.engine.K.AL
import com.creatortools.thuyvan.engine.K.D
import com.creatortools.thuyvan.engine.K.MMAX
import com.creatortools.thuyvan.engine.K.NB
import com.creatortools.thuyvan.engine.K.NP
import com.creatortools.thuyvan.engine.K.S
import com.creatortools.thuyvan.engine.K.T
import com.creatortools.thuyvan.engine.K.TT
import kotlin.math.*

/** Lọc hộp phân tách được (kẹp biên), đúng như boxPlane của bản HTML. Cộng dồn bằng Double để không trôi. */
fun boxPlane(src: FloatArray, so: Int, w: Int, h: Int, rad: Int, dst: FloatArray, dof: Int, tmp: FloatArray) {
    val n = 2 * rad + 1
    for (y in 0 until h) {
        val r = so + y * w
        var s = 0.0
        for (d in -rad..rad) s += src[r + min(w - 1, max(0, d))]
        for (x in 0 until w) {
            tmp[y * w + x] = (s / n).toFloat()
            s += src[r + min(w - 1, x + rad + 1)] - src[r + max(0, x - rad)]
        }
    }
    for (x in 0 until w) {
        var s = 0.0
        for (d in -rad..rad) s += tmp[min(h - 1, max(0, d)) * w + x]
        for (y in 0 until h) {
            dst[dof + y * w + x] = (s / n).toFloat()
            s += tmp[min(h - 1, y + rad + 1) * w + x] - tmp[max(0, y - rad) * w + x]
        }
    }
}

fun clamp255(v: Float): Float = if (v < 0f) 0f else if (v > 255f) 255f else v
/** Math.round của JS (làm tròn nửa lên). */
fun jr(v: Float): Float = floor(v + .5f)

/** Bản đồ cường độ + bộ dò (gấp phần dư thông cao). Mỗi luồng một đối tượng vì dùng bộ nhớ đệm riêng. */
class Dsp {
    private val t = FloatArray(NP); private val a = FloatArray(NP); private val b = FloatArray(NP)
    private val c = FloatArray(NP); private val L = FloatArray(NP)
    private val dY = FloatArray(NP); private val dMr = FloatArray(NP)
    private val hp = FloatArray(NP); private val tm = FloatArray(NP); private val gw = FloatArray(NP)

    fun luma(J: FloatArray, Y: FloatArray) {
        for (i in 0 until NP) Y[i] = .299f * J[i] + .587f * J[NP + i] + .114f * J[2 * NP + i]
    }

    /** trả ν; mraw = exp(θ·φ), V = độ “dễ thấy”; θ nằm ở P[OFT..OFT+3] */
    fun maskMap(Y: FloatArray, mraw: FloatArray, V: FloatArray, P: FloatArray): Float {
        val w = S; val h = S; val N = NP
        for (i in 0 until N) b[i] = Y[i] * Y[i]
        boxPlane(Y, 0, w, h, 2, a, 0, t); boxPlane(b, 0, w, h, 2, c, 0, t)
        for (i in 0 until N) b[i] = sqrt(max(0f, c[i] - a[i] * a[i]))
        boxPlane(Y, 0, w, h, 1, c, 0, t); boxPlane(Y, 0, w, h, 3, L, 0, t)
        val t0 = P[K.OFT]; val t1 = P[K.OFT + 1]; val t2 = P[K.OFT + 2]; val t3 = P[K.OFT + 3]
        var s2 = 0.0
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x; val sd = b[i]
            val gx = c[y * w + min(w - 1, x + 1)] - c[y * w + max(0, x - 1)]
            val gy = c[min(h - 1, y + 1) * w + x] - c[max(0, y - 1) * w + x]
            val g = sqrt(gx * gx + gy * gy) / 2f
            val f1 = ln(1f + sd / 3f) - 1f; val f2 = ln(1f + g / 3f) - 1f
            val l = (L[i] - 128f) / 128f; val f3 = l; val f4 = l * l - .33f
            var e = t0 * f1 + t1 * f2 + t2 * f3 + t3 * f4
            e = if (e > 3f) 3f else if (e < -3f) -3f else e
            val mr = exp(e); val v = 1f / (1f + sd / 6f)
            mraw[i] = mr; V[i] = v; s2 += (mr * mr * v).toDouble()
        }
        return (sqrt(s2 / N) + 1e-6).toFloat()
    }

    /** m̂ ước lượng từ chính ảnh nhận được → mh (đã chặn MMAX), V (độ dễ thấy). */
    fun detPrep(J: FloatArray, mh: FloatArray, V: FloatArray, P: FloatArray) {
        luma(J, dY)
        val nu = maskMap(dY, dMr, V, P)
        for (i in 0 until NP) { val v = dMr[i] / nu; mh[i] = if (v > MMAX) MMAX else v }
    }

    /** Gấp phần dư thông cao có trọng số m̂ vào ô 16×16 (2 khối), chuẩn hoá để tín hiệu kỳ vọng = mst·pattern. */
    fun foldHead(J: FloatArray, rw: Int, rh: Int, ox: Int, oy: Int, hr: Int, xo: FloatArray, mh: FloatArray, V: FloatArray): Float {
        val w = S; val N = NP
        xo.fill(0f)
        var den = 0.0; var den2 = 0.0
        for (y in 0 until rh) for (x in 0 until rw) {
            val i = y * w + x; val m = mh[i]; val q = .75f * (1f / V[i] - 1f); val g = 1f / (1f + q * q)
            gw[i] = g; den += (m * m).toDouble(); den2 += (m * m * g).toDouble()
        }
        val dn = (den / TT + 1e-6).toFloat(); val dn2 = (den2 / TT + 1e-6).toFloat()
        for (c in 0 until 3) {
            boxPlane(J, c * N, w, S, hr, hp, 0, tm)
            for (y in 0 until rh) for (x in 0 until rw) {
                val i = y * w + x; val m = mh[i]; val r = J[c * N + i] - hp[i]
                val o = c * TT + ((y + oy) and 15) * T + ((x + ox) and 15)
                xo[o] += r * m
                val cl = AL * (1f + 2f * m)
                xo[D + o] += r / (1f + abs(r) / cl) * m * gw[i]
            }
        }
        val inv = 1f / (AL * dn); val inv2 = 1f / (AL * dn2)
        for (i in 0 until D) { xo[i] *= inv; xo[D + i] *= inv2 }
        return dn
    }
}

// ============ điểm số ở mọi độ lệch lưới + z-margin ============

/** score(dy,dx) = Σ W[(v+dy),(u+dx)]·xo[v,u] — vòng u tách làm 2 đoạn liên tục để khỏi dùng `and 15` từng phần tử. */
fun zScan(xo: FloatArray, Wd: FloatArray, wo: Int, out: FloatArray) {
    for (dy in 0 until 16) for (dx in 0 until 16) {
        var s = 0f
        val n1 = 16 - dx
        for (b in 0 until NB) {
            val o = b * D
            for (c in 0 until 3) for (v in 0 until 16) {
                val ro = o + c * 256 + v * 16; val rj = wo + o + c * 256 + ((v + dy) and 15) * 16
                for (u in 0 until n1) s += Wd[rj + u + dx] * xo[ro + u]
                for (u in n1 until 16) s += Wd[rj + u + dx - 16] * xo[ro + u]
            }
        }
        out[dy * 16 + dx] = s
    }
}

/** z của đỉnh k so với phần còn lại (bỏ ô 3×3 quanh đỉnh) và dz/ds_i. */
fun zGrad(sc: FloatArray, k: Int, gz: FloatArray): Float {
    val ky = k shr 4; val kx = k and 15
    var n = 0; var m = 0.0; var q = 0.0
    for (dy in 0 until 16) for (dx in 0 until 16) {
        val a = min((dy - ky + 16) and 15, (ky - dy + 16) and 15); val b = min((dx - kx + 16) and 15, (kx - dx + 16) and 15)
        val i = dy * 16 + dx
        if (a <= 1 && b <= 1) { gz[i] = 0f; continue }
        n++; val v = sc[i].toDouble(); m += v; q += v * v
    }
    m /= n
    val sd = sqrt(max(1e-12, q / n - m * m)); val z = (sc[k] - m) / sd
    for (dy in 0 until 16) for (dx in 0 until 16) {
        val a = min((dy - ky + 16) and 15, (ky - dy + 16) and 15); val b = min((dx - kx + 16) and 15, (kx - dx + 16) and 15)
        val i = dy * 16 + dx
        if (!(a <= 1 && b <= 1)) gz[i] = (-(1 + z * (sc[i] - m) / sd) / (n * sd)).toFloat()
    }
    gz[k] = (1 / sd).toFloat()
    return z.toFloat()
}

/** Đẩy gradient z về trọng số (gW tại gwo) — pattern/θ đóng băng nên không cần gradient theo xo. */
fun zBack(xo: FloatArray, gW: FloatArray, gwo: Int, gz: FloatArray, dz: Float) {
    for (k in 0 until 256) {
        val g = gz[k] * dz; if (g == 0f) continue
        val dy = k shr 4; val dx = k and 15; val n1 = 16 - dx
        for (b in 0 until NB) {
            val o = b * D
            for (c in 0 until 3) for (v in 0 until 16) {
                val ro = o + c * 256 + v * 16; val rj = gwo + o + c * 256 + ((v + dy) and 15) * 16
                for (u in 0 until n1) gW[rj + u + dx] += g * xo[ro + u]
                for (u in n1 until 16) gW[rj + u + dx - 16] += g * xo[ro + u]
            }
        }
    }
}

fun sigm(z: Float): Float = (1.0 / (1.0 + exp(-z.toDouble()))).toFloat()

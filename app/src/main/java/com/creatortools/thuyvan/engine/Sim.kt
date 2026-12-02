package com.creatortools.thuyvan.engine

import com.creatortools.thuyvan.engine.K.NP
import com.creatortools.thuyvan.engine.K.S
import kotlin.math.*

/** Thông số một lần tấn công (nhóm 0..22), như đối tượng q của bản HTML. Nhóm 12..22 dùng thêm danh sách phép (opK…) và mảng vá (pX…). */
class Q {
    var a = 0; var sg = 0f; var qs = 0f; var gam = 1f
    val bC = FloatArray(3); val gC = FloatArray(3) { 1f }
    val cm = Array(3) { FloatArray(3) }
    var f8 = false; var rx = 0; var ry = 0; var rw = 0; var rh = 0
    var rs = 0; var jq = 0f; var sub = false
    var wp = false; var th = 0f; var sc = 1f

    // ---- nhóm 12..22 ----
    /** đầu dò ép chọn (−1 = theo a như nhóm 0..11) */
    var hd = -1
    /** mức mờ ước lượng cộng dồn → chọn đầu dò */
    var bl = 0f
    var mph = 0f; var mdp = 0f
    /** mờ chuyển động của lượt này (chiều dài px, góc rad ∈ [0,π)); mbL = 0 → không có */
    var mbL = 0f; var mbA = 0f
    var nOp = 0
    val opK = IntArray(MAXOP); val opA = FloatArray(MAXOP); val opB = FloatArray(MAXOP); val opC = FloatArray(MAXOP)
    var nP = 0
    val pX = IntArray(8); val pY = IntArray(8); val pW = IntArray(8); val pH = IntArray(8)
    val pM = IntArray(8); val pSX = IntArray(8); val pSY = IntArray(8); val pCol = FloatArray(24)

    fun reset() {
        a = 0; sg = 0f; qs = 0f; gam = 1f; bC.fill(0f); gC.fill(1f); f8 = false; rx = 0; ry = 0; rw = 0; rh = 0; rs = 0; jq = 0f; sub = false; wp = false; th = 0f; sc = 1f
        hd = -1; bl = 0f; mph = 0f; mdp = 0f; mbL = 0f; mbA = 0f; nOp = 0; nP = 0
    }

    companion object { const val MAXOP = 8 }
}

/** Mô phỏng tấn công + máy sinh ảnh nền. Mỗi luồng một đối tượng. */
class Sim(private val rng: Rng) {
    /** nhóm 12..22 */
    val ext = Ext(this, rng)
    private val bt = FloatArray(NP)
    private val nzA = FloatArray(NP); private val nzB = FloatArray(NP)
    private val jY = FloatArray(NP); private val jCb = FloatArray(NP); private val jCr = FloatArray(NP)
    private val rsP = FloatArray(3 * NP); private val rsS = FloatArray(3 * NP); private val rsT = FloatArray(NP)
    private val wpT = FloatArray(3 * NP); private val wpP = FloatArray(3 * NP); private val wpB = FloatArray(NP)
    private val jb = FloatArray(64); private val jt = FloatArray(64)

    // ---------------- JPEG ----------------
    private fun dctQ(pl: FloatArray, w: Int, h: Int, qt: IntArray, sc: Float) {
        var by = 0
        while (by + 8 <= h) {
            var bx = 0
            while (bx + 8 <= w) {
                for (y in 0 until 8) for (x in 0 until 8) jb[y * 8 + x] = pl[(by + y) * w + bx + x] - 128f
                for (y in 0 until 8) for (u in 0 until 8) { var s = 0f; for (x in 0 until 8) s += jb[y * 8 + x] * DCM[u * 8 + x]; jt[y * 8 + u] = s }
                for (v in 0 until 8) for (u in 0 until 8) {
                    var s = 0f; for (y in 0 until 8) s += jt[y * 8 + u] * DCM[v * 8 + y]
                    val q = max(1f, jr((qt[v * 8 + u] * sc + 50f) / 100f))
                    jb[v * 8 + u] = jr(s / q) * q
                }
                for (v in 0 until 8) for (x in 0 until 8) { var s = 0f; for (u in 0 until 8) s += jb[v * 8 + u] * DCM[u * 8 + x]; jt[v * 8 + x] = s }
                for (y in 0 until 8) for (x in 0 until 8) { var s = 0f; for (v in 0 until 8) s += jt[v * 8 + x] * DCM[v * 8 + y]; pl[(by + y) * w + bx + x] = s + 128f }
                bx += 8
            }
            by += 8
        }
    }

    fun jpegSim(cur: FloatArray, qual: Float, sub: Boolean) {
        val N = NP; val sc = if (qual < 50f) 5000f / qual else 200f - 2f * qual
        for (i in 0 until N) {
            val r = cur[i]; val g = cur[N + i]; val b = cur[2 * N + i]
            jY[i] = .299f * r + .587f * g + .114f * b
            jCb[i] = -.168736f * r - .331264f * g + .5f * b + 128f
            jCr[i] = .5f * r - .418688f * g - .081312f * b + 128f
        }
        if (sub) for (p in arrayOf(jCb, jCr)) {
            var y = 0
            while (y < S) { var x = 0
                while (x < S) { val i = y * S + x; val m = (p[i] + p[i + 1] + p[i + S] + p[i + S + 1]) / 4f; p[i] = m; p[i + 1] = m; p[i + S] = m; p[i + S + 1] = m; x += 2 }
                y += 2 }
        }
        dctQ(jY, S, S, LQ, sc); dctQ(jCb, S, S, CQ, sc); dctQ(jCr, S, S, CQ, sc)
        for (i in 0 until N) {
            val y = jY[i]; val cb = jCb[i] - 128f; val cr = jCr[i] - 128f
            cur[i] = clamp255(jr(y + 1.402f * cr)); cur[N + i] = clamp255(jr(y - .344136f * cb - .714136f * cr)); cur[2 * N + i] = clamp255(jr(y + 1.772f * cb))
        }
    }

    // ---------------- giảm / phóng ----------------
    fun resampleSim(src: FloatArray, dst: FloatArray, n: Int) {
        val k = S.toFloat() / n; val rad = max(0, jr((k - 1f) / 2f).toInt())
        for (c in 0 until 3) boxPlane(src, c * NP, S, S, rad, rsP, c * NP, rsT)
        for (c in 0 until 3) {
            val o = c * NP
            for (y in 0 until n) for (x in 0 until n) {
                val fx = (x + .5f) * k - .5f; val fy = (y + .5f) * k - .5f
                val x0 = max(0, min(S - 2, floor(fx).toInt())); val y0 = max(0, min(S - 2, floor(fy).toInt()))
                val tx = max(0f, min(1f, fx - x0)); val ty = max(0f, min(1f, fy - y0))
                rsS[c * n * n + y * n + x] = (rsP[o + y0 * S + x0] * (1 - tx) + rsP[o + y0 * S + x0 + 1] * tx) * (1 - ty) +
                    (rsP[o + (y0 + 1) * S + x0] * (1 - tx) + rsP[o + (y0 + 1) * S + x0 + 1] * tx) * ty
            }
            val o2 = c * n * n
            for (y in 0 until S) for (x in 0 until S) {
                val fx = (x + .5f) / k - .5f; val fy = (y + .5f) / k - .5f
                val x0 = max(0, min(n - 2, floor(fx).toInt())); val y0 = max(0, min(n - 2, floor(fy).toInt()))
                val tx = max(0f, min(1f, fx - x0)); val ty = max(0f, min(1f, fy - y0))
                dst[c * NP + y * S + x] = (rsS[o2 + y0 * n + x0] * (1 - tx) + rsS[o2 + y0 * n + x0 + 1] * tx) * (1 - ty) +
                    (rsS[o2 + (y0 + 1) * n + x0] * (1 - tx) + rsS[o2 + (y0 + 1) * n + x0 + 1] * tx) * ty
            }
        }
    }

    // ---------------- xoay + thu phóng ----------------
    private fun warpPass(src: FloatArray, dst: FloatArray, th: Float, sc: Float) {
        val ct = cos(th); val st = sin(th); val c0 = (S - 1) / 2f
        for (y in 0 until S) for (x in 0 until S) {
            val dx = x - c0; val dy = y - c0
            val fx = c0 + (ct * dx - st * dy) / sc; val fy = c0 + (st * dx + ct * dy) / sc
            val x0 = max(0, min(S - 2, floor(fx).toInt())); val y0 = max(0, min(S - 2, floor(fy).toInt()))
            val tx = max(0f, min(1f, fx - x0)); val ty = max(0f, min(1f, fy - y0))
            for (c in 0 until 3) {
                val o = c * NP + y0 * S + x0
                dst[c * NP + y * S + x] = (src[o] * (1 - tx) + src[o + 1] * tx) * (1 - ty) + (src[o + S] * (1 - tx) + src[o + S + 1] * tx) * ty
            }
        }
    }

    private fun warpRound(src: FloatArray, dst: FloatArray, th: Float, sc: Float) {
        var s0 = src
        if (sc < 1f) { val rad = jr((1f / sc - 1f) / 2f).toInt(); if (rad > 0) { for (c in 0 until 3) boxPlane(src, c * NP, S, S, rad, wpP, c * NP, wpB); s0 = wpP } }
        warpPass(s0, wpT, th, sc); warpPass(wpT, dst, -th, 1f / sc)
    }

    /** màu → gamma → (xoay | thu | mờ) → nhiễu/lượng tử → JPEG → che. Trả về mảng kết quả (bufA hoặc bufB). */
    fun attack(src: FloatArray, bufA: FloatArray, bufB: FloatArray, q: Q): FloatArray {
        for (p in 0 until NP) {
            val v0 = src[p]; val v1 = src[NP + p]; val v2 = src[2 * NP + p]
            for (c in 0 until 3) {
                var v = clamp255(q.cm[c][0] * v0 + q.cm[c][1] * v1 + q.cm[c][2] * v2 + q.bC[c])
                if (q.gam != 1f) v = 255f * (v / 255f).pow(q.gam)
                bufA[c * NP + p] = v
            }
        }
        var cur = bufA
        if (q.wp) { warpRound(bufA, bufB, q.th, q.sc); cur = bufB }
        else if (q.rs != 0) { resampleSim(bufA, bufB, q.rs); cur = bufB }
        else if (q.a != 0) { for (c in 0 until 3) boxPlane(bufA, c * NP, S, S, q.a, bufB, c * NP, bt); cur = bufB }
        // nhóm 12..22: các phép bổ sung (upscale, mờ chuyển động, khử nhiễu, vá, méo, làm nét, moiré, xoay một chiều, codec)
        if (q.nOp > 0) {
            var oth = if (cur === bufA) bufB else bufA
            for (i in 0 until q.nOp) {
                val r = ext.apply(i, q, cur, oth)
                if (r !== cur) { oth = cur; cur = r }
            }
        }
        if (q.sg != 0f || q.qs != 0f) for (i in 0 until 3 * NP) {
            var v = cur[i]
            if (q.sg != 0f) v += rng.tri() * q.sg
            if (q.qs != 0f) v = jr(v / q.qs) * q.qs
            cur[i] = clamp255(v)
        }
        if (q.jq != 0f) jpegSim(cur, q.jq, q.sub)
        if (q.f8) for (c in 0 until 3) for (y in q.ry until q.ry + q.rh) for (x in q.rx until q.rx + q.rw) cur[c * NP + y * S + x] = 128f
        return cur
    }

    // ---------------- ảnh nền tổng hợp ----------------
    /** h: ảnh liên tục (chưa làm tròn); hostQ nhận bản đã làm tròn. */
    fun genHost(h: FloatArray, hostQ: FloatArray) {
        for (c in 0 until 3) {
            val base = 40f + rng.f() * 175f; val o = c * NP
            val ns = Array(3) { floatArrayOf(rng.f() * 45f, rng.f() * .18f, rng.f() * .18f, rng.f() * 6.28f) }
            for (y in 0 until S) for (x in 0 until S) { var v = base; for (q in ns) v += q[0] * sin(q[1] * x + q[2] * y + q[3]); h[o + y * S + x] = v }
        }
        val nr = rng.int(4)
        for (r in 0 until nr) {
            val x0 = rng.int(S); val y0 = rng.int(S); val w = 6 + rng.int(24); val hh = 6 + rng.int(24)
            for (c in 0 until 3) {
                val col = rng.f() * 255f
                for (y in y0 until min(S, y0 + hh)) for (x in x0 until min(S, x0 + w)) { val i = c * NP + y * S + x; h[i] = col * .5f + h[i] * .5f }
            }
        }
        val q = rng.f().pow(2) * 35f; val tr = rng.int(3)
        if (q > .5f) for (c in 0 until 3) {
            for (i in 0 until NP) nzA[i] = rng.tri() * q
            var src = nzA
            if (tr != 0) { boxPlane(nzA, 0, S, S, tr, nzB, 0, bt); src = nzB }
            val sc = if (tr != 0) 1f + tr else 1f
            for (i in 0 until NP) h[c * NP + i] += src[i] * sc
        }
        for (i in 0 until 3 * NP) hostQ[i] = jr(clamp255(h[i]))
    }

    /** ảnh âm tính khó (sọc, caro, ô lặp 16 px, điểm ảnh to, văn bản…) — dễ gây báo nhầm. */
    fun genNegHost(h: FloatArray) {
        val type = rng.int(9); val TWO = 6.2832f
        fun base() = 40f + rng.f() * 175f
        val pr3 = intArrayOf(6, 10, 12, 20, 24, 28)
        if (type == 0 || type == 5) {
            val ang = if (rng.f() < .4f) 0f else if (rng.f() < .5f) 1.5708f else rng.f() * 3.1416f
            val ca = cos(ang); val sa = sin(ang); val p1 = pr3[rng.int(6)]; val p2 = pr3[rng.int(6)]
            for (c in 0 until 3) {
                val b = base(); val amp = 20f + rng.f() * 60f; val ph = rng.f() * TWO; val ph2 = rng.f() * TWO
                for (y in 0 until S) for (x in 0 until S)
                    h[c * NP + y * S + x] = if (type == 0) b + amp * sin((x * ca + y * sa) * TWO / p1 + ph) else b + amp * sin(x * TWO / p1 + ph) * sin(y * TWO / p2 + ph2)
            }
        } else if (type == 1) {
            val p = intArrayOf(3, 5, 6, 10, 12)[rng.int(5)]; val line = rng.f() < .4f
            for (c in 0 until 3) {
                val c1 = base(); val c2 = base()
                for (y in 0 until S) for (x in 0 until S)
                    h[c * NP + y * S + x] = if (line) (if (x % p == 0 || y % p == 0) c1 else c2) else (if (((x / p) + (y / p)) and 1 != 0) c1 else c2)
            }
        } else if (type == 2) {
            val tile = Array(3) { val b = base(); FloatArray(256) { b + (rng.f() - .5f) * 100f } }
            for (c in 0 until 3) for (y in 0 until S) for (x in 0 until S) h[c * NP + y * S + x] = tile[c][(y % 16) * 16 + (x % 16)]
        } else if (type == 3) {
            val lr0 = intArrayOf(8, 12, 16)[rng.int(3)]; val k = S / lr0
            val lr = FloatArray(3 * lr0 * lr0) { rng.f() * 255f }
            for (c in 0 until 3) for (y in 0 until S) for (x in 0 until S) h[c * NP + y * S + x] = lr[c * lr0 * lr0 + (y / k) * lr0 + (x / k)]
        } else if (type == 4) {
            for (c in 0 until 3) {
                val b = base(); val gx = (rng.f() - .5f) * 3f; val gy = (rng.f() - .5f) * 3f
                var by = 0
                while (by < S) { var bx = 0
                    while (bx < S) { val dc = (rng.f() - .5f) * 30f
                        for (y in 0 until 8) for (x in 0 until 8) h[c * NP + (by + y) * S + bx + x] = b + gx * (bx + 4) + gy * (by + 4) + dc
                        bx += 8 }
                    by += 8 }
            }
        } else if (type == 6) {
            for (i in 0 until 3 * NP) h[i] = 235f
            val n = 40 + rng.int(60)
            for (k in 0 until n) {
                val w = 2 + rng.int(5); val hh = 1 + rng.int(2); val x0 = rng.int(S - w); val y0 = rng.int(S - hh); val v = rng.f() * 70f
                for (c in 0 until 3) for (y in 0 until hh) for (x in 0 until w) h[c * NP + (y0 + y) * S + x0 + x] = v
            }
        } else if (type == 7) {
            val sg = 25f + rng.f() * 50f; val b = base()
            for (i in 0 until 3 * NP) h[i] = b + rng.tri() * sg
        } else {
            for (c in 0 until 3) { val b = base(); for (i in 0 until NP) h[c * NP + i] = b }
            val nr = 3 + rng.int(6)
            for (r in 0 until nr) {
                val x0 = rng.int(S); val y0 = rng.int(S); val w = 6 + rng.int(30); val hh = 6 + rng.int(30)
                for (c in 0 until 3) { val col = rng.f() * 255f; for (y in y0 until min(S, y0 + hh)) for (x in x0 until min(S, x0 + w)) h[c * NP + y * S + x] = col }
            }
        }
        val ns = if (rng.f() < .5f) 0f else rng.f() * 4f
        for (i in 0 until 3 * NP) { var v = h[i]; if (ns != 0f) v += rng.tri() * ns; h[i] = jr(clamp255(v)) }
    }

    companion object {
        val DCM = FloatArray(64).also { m -> for (u in 0 until 8) for (x in 0 until 8) m[u * 8 + x] = ((if (u == 0) sqrt(1.0 / 8) else sqrt(2.0 / 8)) * cos((2 * x + 1) * u * Math.PI / 16)).toFloat() }
        val LQ = intArrayOf(16,11,10,16,24,40,51,61,12,12,14,19,26,58,60,55,14,13,16,24,40,57,69,56,14,17,22,29,51,87,80,62,18,22,37,56,68,109,103,77,24,35,55,64,81,104,113,92,49,64,78,87,103,121,120,101,72,92,95,98,112,100,103,99)
        val CQ = IntArray(64) { 99 }.also {
            val head = intArrayOf(17,18,24,47,99,99,99,99,18,21,26,66,99,99,99,99,24,26,56,99,99,99,99,99,47,66,99,99,99,99,99,99)
            for (i in head.indices) it[i] = head[i]
        }
    }
}

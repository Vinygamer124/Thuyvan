package com.creatortools.thuyvan.engine

import com.creatortools.thuyvan.engine.K.NP
import com.creatortools.thuyvan.engine.K.S
import kotlin.math.*

/** Mã phép biến đổi của nhóm 12..22 (lưu trong Q.opK). */
object Op {
    const val UP = 1       // upscale model thường: thu nhỏ rồi phóng + làm nét
    const val MB = 2       // mờ chuyển động (nhân đường thẳng)
    const val DN = 3       // khử nhiễu / làm mịn kiểu AI (song phương + trộn mờ)
    const val PATCH = 4    // vẽ đè / dán vá / che nhiều mảnh
    const val LENS = 5     // méo ống kính (xuyên tâm k1,k2)
    const val SHARP = 6    // làm nét (unsharp), quá tay khi amount lớn
    const val MOIRE = 7    // sọc moiré nhân vào độ sáng
    const val WARP = 8     // xoay + thu phóng MỘT chiều (chụp lại màn hình)
    const val CODEC = 9    // WebP (khối 4×4) / AVIF (khối 8–16, lọc CDEF nhẹ)
    const val VIGN = 10    // bộ lọc ảnh: tối góc + tương phản + ngả màu
    const val REGBLUR = 11 // mờ theo vùng (xoá phông / làm mờ chủ thể)
    const val OVERLAY = 12 // logo / chữ / khung bán trong suốt đè lên
    const val POSTER = 13  // giảm bảng màu + dither (GIF, sticker)
    const val IMPULSE = 14 // nhiễu muối tiêu + hạt phim
    const val CHROMA = 15  // lệch kênh màu (quang sai màu)
    const val LIGHT = 16   // rò sáng / sương mù theo dải
}

/**
 * Mô phỏng tấn công nhóm 12..22 + bộ dựng thông số (build). Mỗi luồng một đối tượng (có bộ nhớ đệm riêng).
 * Thông số lấy ngẫu nhiên MỘT LẦN trong Q nên mẫu dương và mẫu âm chịu cùng một tấn công (chỉ phần "nhiễu kết cấu" lấy lại).
 */
class Ext(private val sim: Sim, private val rng: Rng) {
    private val tA = FloatArray(3 * NP); private val tB = FloatArray(NP); private val tC = FloatArray(NP)
    private val lum = FloatArray(NP)
    private val kb = FloatArray(256); private val kt = FloatArray(256)
    private val yP = FloatArray(NP); private val cbP = FloatArray(NP); private val crP = FloatArray(NP)
    private val sw = FloatArray(25)

    init {
        for (dy in -2..2) for (dx in -2..2) sw[(dy + 2) * 5 + dx + 2] = exp(-(dx * dx + dy * dy) / (2f * 1.4f * 1.4f))
    }

    // =====================================================================
    //  Áp dụng
    // =====================================================================

    /** Chạy phép thứ i của q trên cur (kết quả có thể nằm ở cur hoặc oth — trả về mảng chứa kết quả). */
    fun apply(i: Int, q: Q, cur: FloatArray, oth: FloatArray): FloatArray {
        val a = q.opA[i]; val b = q.opB[i]; val c = q.opC[i]
        return when (q.opK[i]) {
            Op.UP -> { sim.resampleSim(cur, oth, a.toInt()); unsharp(oth, b, 1); oth }
            Op.MB -> { motion(cur, oth, a, b); oth }
            Op.DN -> denoise(cur, oth, a)
            Op.PATCH -> { patches(cur, q); cur }
            Op.LENS -> { lens(cur, oth, a, b); oth }
            Op.SHARP -> { unsharp(cur, a, b.toInt()); if (a > 2.2f) unsharp(cur, a * .5f, b.toInt()); cur }
            Op.MOIRE -> { moire(cur, q, a, b, c); cur }
            Op.WARP -> { warp(cur, oth, a, b); oth }
            Op.CODEC -> { codec(cur, a.toInt(), b, c.toInt()); cur }
            Op.VIGN -> { vignette(cur, a, b, c); cur }
            Op.REGBLUR -> { regBlur(cur, a, b, c); cur }
            Op.OVERLAY -> { overlay(cur, a, b, c); cur }
            Op.POSTER -> { poster(cur, a.toInt(), b); cur }
            Op.IMPULSE -> { impulse(cur, a, b); cur }
            Op.CHROMA -> { chroma(cur, oth, a, b, c); oth }
            Op.LIGHT -> { light(cur, a, b, c); cur }
            else -> cur
        }
    }

    private fun bil3(src: FloatArray, dst: FloatArray, p: Int, fx: Float, fy: Float) {
        val x0 = min(S - 2, fx.toInt()); val y0 = min(S - 2, fy.toInt())
        val tx = fx - x0; val ty = fy - y0; val o = y0 * S + x0
        for (c in 0 until 3) {
            val bb = c * NP + o
            dst[c * NP + p] = (src[bb] * (1 - tx) + src[bb + 1] * tx) * (1 - ty) + (src[bb + S] * (1 - tx) + src[bb + S + 1] * tx) * ty
        }
    }

    private fun unsharp(p: FloatArray, amt: Float, rad: Int) {
        for (c in 0 until 3) boxPlane(p, c * NP, S, S, rad, tA, c * NP, tB)
        for (i in 0 until 3 * NP) p[i] = clamp255(p[i] + amt * (p[i] - tA[i]))
    }

    private fun motion(src: FloatArray, dst: FloatArray, len: Float, ang: Float) {
        val ca = cos(ang); val sa = sin(ang)
        val n = max(3, ceil(len).toInt() + 1); val inv = 1f / n; val mx = S - 1f
        for (y in 0 until S) for (x in 0 until S) {
            var r = 0f; var g = 0f; var bl = 0f
            for (k in 0 until n) {
                val t = (k / (n - 1f) - .5f) * len
                val fx = min(mx, max(0f, x + t * ca)); val fy = min(mx, max(0f, y + t * sa))
                val x0 = min(S - 2, fx.toInt()); val y0 = min(S - 2, fy.toInt())
                val tx = fx - x0; val ty = fy - y0; val o = y0 * S + x0
                val w00 = (1 - tx) * (1 - ty); val w10 = tx * (1 - ty); val w01 = (1 - tx) * ty; val w11 = tx * ty
                r += src[o] * w00 + src[o + 1] * w10 + src[o + S] * w01 + src[o + S + 1] * w11
                g += src[NP + o] * w00 + src[NP + o + 1] * w10 + src[NP + o + S] * w01 + src[NP + o + S + 1] * w11
                bl += src[2 * NP + o] * w00 + src[2 * NP + o + 1] * w10 + src[2 * NP + o + S] * w01 + src[2 * NP + o + S + 1] * w11
            }
            val p = y * S + x
            dst[p] = r * inv; dst[NP + p] = g * inv; dst[2 * NP + p] = bl * inv
        }
    }

    /** Song phương 5×5 theo độ sáng (1–2 lượt) rồi trộn thêm một phần lọc hộp — giống bộ khử nhiễu AI làm phẳng kết cấu mịn. */
    private fun denoise(cur: FloatArray, oth: FloatArray, st: Float): FloatArray {
        val sr = 8f + 45f * st; val inv = 1f / (2f * sr * sr)
        var s = cur; var d = oth
        val passes = if (st > .65f) 2 else 1
        for (ps in 0 until passes) {
            for (i in 0 until NP) lum[i] = .299f * s[i] + .587f * s[NP + i] + .114f * s[2 * NP + i]
            for (y in 0 until S) for (x in 0 until S) {
                val ci = y * S + x; val yc = lum[ci]
                var ws = 0f; var r = 0f; var g = 0f; var b = 0f
                for (dy in -2..2) {
                    val yy = min(S - 1, max(0, y + dy))
                    for (dx in -2..2) {
                        val xx = min(S - 1, max(0, x + dx)); val j = yy * S + xx
                        val df = lum[j] - yc; val w = sw[(dy + 2) * 5 + dx + 2] * exp(-df * df * inv)
                        ws += w; r += w * s[j]; g += w * s[NP + j]; b += w * s[2 * NP + j]
                    }
                }
                d[ci] = r / ws; d[NP + ci] = g / ws; d[2 * NP + ci] = b / ws
            }
            val t = s; s = d; d = t
        }
        val mix = .35f * st
        if (mix > .01f) {
            for (c in 0 until 3) boxPlane(s, c * NP, S, S, 1, tA, c * NP, tB)
            for (i in 0 until 3 * NP) s[i] += mix * (tA[i] - s[i])
        }
        return s
    }

    private fun lens(src: FloatArray, dst: FloatArray, k1: Float, k2: Float) {
        val c0 = (S - 1) / 2f; val mx = S - 1f
        for (y in 0 until S) for (x in 0 until S) {
            val dx = (x - c0) / c0; val dy = (y - c0) / c0; val r2 = dx * dx + dy * dy
            val f = 1f + k1 * r2 + k2 * r2 * r2
            val fx = min(mx, max(0f, c0 + dx * f * c0)); val fy = min(mx, max(0f, c0 + dy * f * c0))
            bil3(src, dst, y * S + x, fx, fy)
        }
    }

    private fun warp(src: FloatArray, dst: FloatArray, th: Float, sc: Float) {
        val ct = cos(th); val st = sin(th); val c0 = (S - 1) / 2f; val mx = S - 1f
        for (y in 0 until S) for (x in 0 until S) {
            val dx = x - c0; val dy = y - c0
            val fx = min(mx, max(0f, c0 + (ct * dx - st * dy) / sc)); val fy = min(mx, max(0f, c0 + (st * dx + ct * dy) / sc))
            bil3(src, dst, y * S + x, fx, fy)
        }
    }

    private fun moire(p: FloatArray, q: Q, fq: Float, amp: Float, ang: Float) {
        val ca = cos(ang); val sa = sin(ang); val w = 6.2832f * fq
        for (c in 0 until 3) {
            val ph = q.mph + c * q.mdp
            for (y in 0 until S) for (x in 0 until S) {
                val u = x * ca + y * sa; val v = -x * sa + y * ca
                val pt = (sin(w * u + ph) + .6f * sin(w * 1.31f * v + ph * .7f)) / 1.6f
                val i = c * NP + y * S + x
                p[i] = clamp255(p[i] * (1f + amp * pt))
            }
        }
    }

    // ---------------- các phép mới (nhóm 23..34) ----------------
    private val BAY = floatArrayOf(0f, 8f, 2f, 10f, 12f, 4f, 14f, 6f, 3f, 11f, 1f, 9f, 15f, 7f, 13f, 5f)

    private fun vignette(p: FloatArray, amt: Float, con: Float, tint: Float) {
        val c0 = (S - 1) / 2f
        for (y in 0 until S) for (x in 0 until S) {
            val dx = (x - c0) / c0; val dy = (y - c0) / c0
            val m = 1f - amt * (dx * dx + dy * dy) * .5f
            val i = y * S + x
            for (c in 0 until 3) {
                var v = p[c * NP + i] * m
                v = 128f + (v - 128f) * (1f + con)
                if (c == 0) v += tint else if (c == 2) v -= tint
                p[c * NP + i] = clamp255(v)
            }
        }
    }

    /** pa = x·100+y, pb = w·100+h; rad < 0 → làm mờ phần NGOÀI hình chữ nhật (kiểu xoá phông). */
    private fun regBlur(p: FloatArray, pa: Float, pb: Float, rad: Float) {
        val x0 = (pa / 100f).toInt(); val y0 = (pa % 100f).toInt()
        val w = (pb / 100f).toInt(); val h = (pb % 100f).toInt()
        val r = abs(rad).toInt().coerceIn(1, 4); val outside = rad < 0f
        for (c in 0 until 3) boxPlane(p, c * NP, S, S, r, tA, c * NP, tB)
        for (y in 0 until S) for (x in 0 until S) {
            val inside = x >= x0 && x < x0 + w && y >= y0 && y < y0 + h
            if (inside != outside) for (c in 0 until 3) p[c * NP + y * S + x] = tA[c * NP + y * S + x]
        }
    }

    /** cc = màu (phần nguyên) + độ đục (phần lẻ). Vị trí chẵn → chữ (ô 2×2 xen kẽ), lẻ → khối đặc. */
    private fun overlay(p: FloatArray, pa: Float, pb: Float, cc: Float) {
        val x0 = (pa / 100f).toInt(); val y0 = (pa % 100f).toInt()
        val w = (pb / 100f).toInt(); val h = (pb % 100f).toInt()
        val col = floor(cc); val al = cc - col; val text = ((x0 + y0) and 1) == 0
        for (y in y0 until min(S, y0 + h)) for (x in x0 until min(S, x0 + w)) {
            if (text && (((x shr 1) + (y shr 1)) and 1) != 0) continue
            for (c in 0 until 3) { val i = c * NP + y * S + x; p[i] = p[i] * (1f - al) + col * al }
        }
    }

    private fun poster(p: FloatArray, lv: Int, dith: Float) {
        val st = 255f / (max(2, lv) - 1f)
        for (c in 0 until 3) for (y in 0 until S) for (x in 0 until S) {
            val i = c * NP + y * S + x
            val t = (BAY[(y and 3) * 4 + (x and 3)] / 16f - .5f) * dith
            p[i] = clamp255(jr(p[i] / st + t) * st)
        }
    }

    private fun impulse(p: FloatArray, prob: Float, grain: Float) {
        if (grain > 0f) for (i in 0 until 3 * NP) p[i] = clamp255(p[i] + rng.tri() * grain * (.5f + p[i] / 255f))
        val n = (prob * NP).toInt()
        for (k in 0 until n) {
            val pos = rng.int(NP); val v = if (rng.f() < .5f) 0f else 255f
            for (c in 0 until 3) p[c * NP + pos] = v
        }
    }

    private fun chroma(src: FloatArray, dst: FloatArray, dx: Float, dy: Float, rel: Float) {
        val mx = S - 1f
        for (c in 0 until 3) {
            val sx = if (c == 0) dx else if (c == 2) -dx * rel else 0f
            val sy = if (c == 0) dy else if (c == 2) -dy * rel else 0f
            val o = c * NP
            for (y in 0 until S) for (x in 0 until S) {
                val fx = min(mx, max(0f, x + sx)); val fy = min(mx, max(0f, y + sy))
                val x0 = min(S - 2, fx.toInt()); val y0 = min(S - 2, fy.toInt())
                val tx = fx - x0; val ty = fy - y0; val b = o + y0 * S + x0
                dst[o + y * S + x] = (src[b] * (1 - tx) + src[b + 1] * tx) * (1 - ty) + (src[b + S] * (1 - tx) + src[b + S + 1] * tx) * ty
            }
        }
    }

    private fun light(p: FloatArray, ang: Float, str: Float, haze: Float) {
        val ca = cos(ang); val sa = sin(ang); val c0 = (S - 1) / 2f
        for (y in 0 until S) for (x in 0 until S) {
            val t = (((x - c0) * ca + (y - c0) * sa) / S + .5f).coerceIn(0f, 1f)
            val add = str * 110f * t * t
            for (c in 0 until 3) { val i = c * NP + y * S + x; p[i] = clamp255(p[i] * (1f - haze) + 190f * haze + add) }
        }
    }

    // ---------------- vá / vẽ đè / che ----------------
    private fun patches(p: FloatArray, q: Q) {
        for (k in 0 until q.nP) {
            val x0 = q.pX[k]; val y0 = q.pY[k]; val w = q.pW[k]; val h = q.pH[k]
            when (q.pM[k]) {
                0 -> diffuse(p, x0, y0, w, h)
                1 -> {
                    val sx = q.pSX[k]; val sy = q.pSY[k]
                    for (c in 0 until 3) {
                        val o = c * NP
                        for (y in 0 until h) for (x in 0 until w) tB[y * w + x] = p[o + (sy + y) * S + sx + x]
                        for (y in 0 until h) for (x in 0 until w) p[o + (y0 + y) * S + x0 + x] = tB[y * w + x]
                    }
                }
                2 -> for (c in 0 until 3) { val o = c * NP; val v = q.pCol[k * 3 + c]
                    for (y in y0 until y0 + h) for (x in x0 until x0 + w) p[o + y * S + x] = v }
                3 -> for (c in 0 until 3) { val o = c * NP; val v = q.pCol[k * 3 + c]
                    for (y in y0 until y0 + h) for (x in x0 until x0 + w) p[o + y * S + x] = clamp255(v + rng.tri() * 25f) }
                else -> stroke(p, x0, y0, w, h, q.pSX[k], q.pCol, k * 3)
            }
        }
    }

    private fun diffuse(p: FloatArray, x0: Int, y0: Int, w: Int, h: Int) {
        for (c in 0 until 3) {
            val o = c * NP
            var s = 0f; var n = 0
            for (y in y0 - 1..y0 + h) for (x in x0 - 1..x0 + w) {
                if (x < 0 || y < 0 || x >= S || y >= S) continue
                if (y >= y0 && y < y0 + h && x >= x0 && x < x0 + w) continue
                s += p[o + y * S + x]; n++
            }
            val m = if (n > 0) s / n else 128f
            for (y in y0 until y0 + h) for (x in x0 until x0 + w) p[o + y * S + x] = m
            for (it in 0 until 14) for (y in y0 until y0 + h) for (x in x0 until x0 + w) {
                val l = p[o + y * S + max(0, x - 1)]; val r = p[o + y * S + min(S - 1, x + 1)]
                val u = p[o + max(0, y - 1) * S + x]; val d = p[o + min(S - 1, y + 1) * S + x]
                p[o + y * S + x] = (l + r + u + d) * .25f
            }
        }
    }

    private fun stroke(p: FloatArray, xa: Int, ya: Int, xb: Int, yb: Int, wd: Int, col: FloatArray, co: Int) {
        val n = max(abs(xb - xa), abs(yb - ya)) + 1
        for (i in 0..n) {
            val t = i / n.toFloat()
            val cx = (xa + (xb - xa) * t).toInt(); val cy = (ya + (yb - ya) * t).toInt()
            for (dy in -wd..wd) for (dx in -wd..wd) {
                val xx = cx + dx; val yy = cy + dy
                if (xx < 0 || yy < 0 || xx >= S || yy >= S) continue
                for (c in 0 until 3) p[c * NP + yy * S + xx] = col[co + c]
            }
        }
    }

    // ---------------- codec WebP / AVIF ----------------
    private fun chromaSub(p: FloatArray) {
        var y = 0
        while (y < S) {
            var x = 0
            while (x < S) {
                val i = y * S + x; val m = (p[i] + p[i + 1] + p[i + S] + p[i + S + 1]) / 4f
                p[i] = m; p[i + 1] = m; p[i + S] = m; p[i + S + 1] = m
                x += 2
            }
            y += 2
        }
    }

    /** DCT n×n (n = 4, 8, 16) với bước lượng tử = base·(1 + slope·(u+v)); hệ số DC lượng tử mịn hơn. */
    private fun blockQuant(pl: FloatArray, n: Int, base: Float, slope: Float) {
        val M = dcm(n)
        var by = 0
        while (by + n <= S) {
            var bx = 0
            while (bx + n <= S) {
                for (y in 0 until n) for (x in 0 until n) kb[y * n + x] = pl[(by + y) * S + bx + x] - 128f
                for (y in 0 until n) for (u in 0 until n) { var s = 0f; for (x in 0 until n) s += kb[y * n + x] * M[u * n + x]; kt[y * n + u] = s }
                for (v in 0 until n) for (u in 0 until n) {
                    var s = 0f; for (y in 0 until n) s += kt[y * n + u] * M[v * n + y]
                    val st = if (u == 0 && v == 0) base * .6f else base * (1f + slope * (u + v))
                    kb[v * n + u] = jr(s / st) * st
                }
                for (v in 0 until n) for (x in 0 until n) { var s = 0f; for (u in 0 until n) s += kb[v * n + u] * M[u * n + x]; kt[v * n + x] = s }
                for (y in 0 until n) for (x in 0 until n) { var s = 0f; for (v in 0 until n) s += kt[v * n + x] * M[v * n + y]; pl[(by + y) * S + bx + x] = s + 128f }
                bx += n
            }
            by += n
        }
    }

    private fun deblock(p: FloatArray, n: Int, thr: Float) {
        var x = n
        while (x < S) {
            for (y in 0 until S) {
                val a = p[y * S + x - 1]; val b = p[y * S + x]
                if (abs(a - b) < thr) { val d = (b - a) * .25f; p[y * S + x - 1] = a + d; p[y * S + x] = b - d }
            }
            x += n
        }
        var y = n
        while (y < S) {
            for (xx in 0 until S) {
                val a = p[(y - 1) * S + xx]; val b = p[y * S + xx]
                if (abs(a - b) < thr) { val d = (b - a) * .25f; p[(y - 1) * S + xx] = a + d; p[y * S + xx] = b - d }
            }
            y += n
        }
    }

    /** kind 0 = WebP (4×4, lượng tử dốc, deblock), kind 1 = AVIF (8×8 hoặc 16×16, lượng tử phẳng hơn, deblock + CDEF nhẹ). Chroma luôn 4:2:0. */
    private fun codec(cur: FloatArray, kind: Int, qual: Float, n: Int) {
        for (i in 0 until NP) {
            val r = cur[i]; val g = cur[NP + i]; val b = cur[2 * NP + i]
            yP[i] = .299f * r + .587f * g + .114f * b
            cbP[i] = -.168736f * r - .331264f * g + .5f * b + 128f
            crP[i] = .5f * r - .418688f * g - .081312f * b + 128f
        }
        chromaSub(cbP); chromaSub(crP)
        val base = if (kind == 0) 2.2f + (100f - qual) * .22f else 3f + (100f - qual) * .3f
        val slope = if (kind == 0) .25f else .12f
        blockQuant(yP, n, base, slope); blockQuant(cbP, n, base * 1.6f, slope); blockQuant(crP, n, base * 1.6f, slope)
        deblock(yP, n, base * 2f)
        if (kind == 1) {
            boxPlane(yP, 0, S, S, 1, tC, 0, tB)
            for (i in 0 until NP) yP[i] += .3f * (tC[i] - yP[i])
        }
        for (i in 0 until NP) {
            val y = yP[i]; val cb = cbP[i] - 128f; val cr = crP[i] - 128f
            cur[i] = clamp255(jr(y + 1.402f * cr)); cur[NP + i] = clamp255(jr(y - .344136f * cb - .714136f * cr)); cur[2 * NP + i] = clamp255(jr(y + 1.772f * cb))
        }
    }

    // =====================================================================
    //  Dựng thông số (nhóm 12..22)
    // =====================================================================

    private fun add(q: Q, k: Int, a: Float, b: Float = 0f, c: Float = 0f) {
        if (q.nOp >= Q.MAXOP) return
        q.opK[q.nOp] = k; q.opA[q.nOp] = a; q.opB[q.nOp] = b; q.opC[q.nOp] = c; q.nOp++
    }

    private fun addJpeg(q: Q) {
        if (q.jq != 0f) return
        q.jq = 35f + rng.f() * 60f; q.sub = rng.f() < .5f
        q.bl += if (q.jq < 50f) .5f else .2f
    }

    private fun addUp(q: Q, s: Float) {
        val n = (40f - 24f * s).toInt().coerceIn(16, 40)
        q.bl += max(0f, S.toFloat() / n - 1f) * 1.3f
        add(q, Op.UP, n.toFloat(), .4f + 1.4f * rng.f())
    }

    private fun addMotion(q: Q, s: Float) {
        val len = 3f + 13f * s
        val ang = rng.f() * 3.14159f
        q.bl += len / 5f
        if (q.mbL == 0f) { q.mbL = len; q.mbA = ang }
        add(q, Op.MB, len, ang)
    }

    private fun addDenoise(q: Q, st: Float) {
        q.bl += .6f + .9f * st
        add(q, Op.DN, st)
    }

    private fun addLens(q: Q, s: Float) {
        val m = .04f + .10f * s
        q.bl += .5f
        add(q, Op.LENS, (rng.f() - .5f) * 2f * m, (rng.f() - .5f) * .08f * s)
    }

    private fun addSharp(q: Q, s: Float) {
        add(q, Op.SHARP, 1.2f + 2.8f * s, (1 + rng.int(2)).toFloat())
    }

    private fun addCodec(q: Q, s: Float) {
        val kind = rng.int(2)
        val qual = 85f - 60f * s
        val n = if (kind == 0) 4 else if (rng.f() < .5f) 8 else 16
        q.bl += if (kind == 0) .5f + .4f * s else .9f + .6f * s
        add(q, Op.CODEC, kind.toFloat(), qual, n.toFloat())
    }

    private fun addMoire(q: Q, s: Float) {
        q.mph = rng.f() * 6.2832f; q.mdp = (rng.f() - .5f) * 1.2f
        q.bl += .4f
        add(q, Op.MOIRE, .08f + .32f * rng.f(), .03f + .09f * s, rng.f() * 3.1416f)
    }

    /** Một nhóm vá: occ = che nhiều mảnh (nhóm 21), ngược lại vẽ đè / dán vá (nhóm 15). Mỗi Q chỉ có một phép PATCH. */
    private fun addPatch(q: Q, s: Float, occ: Boolean) {
        if (q.nP > 0) return
        val cnt = min(8, if (occ) 3 + (s * 4.99f).toInt() else 1 + (s * 2.99f).toInt())
        for (k in 0 until cnt) {
            val w: Int; val h: Int
            if (occ) { w = 4 + rng.int(8); h = 4 + rng.int(8) } else { w = 6 + rng.int(15); h = 6 + rng.int(15) }
            q.pX[k] = rng.int(S - w + 1); q.pY[k] = rng.int(S - h + 1); q.pW[k] = w; q.pH[k] = h
            val m = if (occ) (if (rng.f() < .7f) 2 else 3) else {
                val r = rng.f(); if (r < .3f) 0 else if (r < .6f) 1 else if (r < .75f) 2 else if (r < .85f) 3 else 4
            }
            q.pM[k] = m
            if (m == 1) { q.pSX[k] = rng.int(S - w + 1); q.pSY[k] = rng.int(S - h + 1) }
            if (m == 4) { q.pX[k] = rng.int(S); q.pY[k] = rng.int(S); q.pW[k] = rng.int(S); q.pH[k] = rng.int(S); q.pSX[k] = 1 + rng.int(2) }
            val gray = if (rng.f() < .4f) floatArrayOf(0f, 128f, 255f)[rng.int(3)] else -1f
            for (c in 0 until 3) q.pCol[k * 3 + c] = if (gray >= 0f) gray else rng.f() * 255f
        }
        q.nP = cnt
        add(q, Op.PATCH, 0f)
    }

    private fun hueMat(phi: Float, perm: Int): Array<FloatArray> {
        val c = cos(phi); val s = sin(phi); val k = s * .57735027f; val o = (1f - c) / 3f
        val r = arrayOf(
            floatArrayOf(c + o, o - k, o + k),
            floatArrayOf(o + k, c + o, o - k),
            floatArrayOf(o - k, o + k, c + o)
        )
        val pm = PERM[perm]
        val m = Array(3) { FloatArray(3) }
        for (i in 0 until 3) for (mm in 0 until 3) m[i][pm[mm]] = r[i][mm]   // M = R·P
        return m
    }

    private fun mulCm(q: Q, h: Array<FloatArray>) {
        val t = Array(3) { FloatArray(3) }
        for (c in 0 until 3) for (j in 0 until 3) { var s = 0f; for (m in 0 until 3) s += h[c][m] * q.cm[m][j]; t[c][j] = s }
        for (c in 0 until 3) for (j in 0 until 3) q.cm[c][j] = t[c][j]
    }

    private fun addHue(q: Q) {
        val r = rng.f()
        val phi = if (r < .4f) 0f else rng.f() * 6.2832f
        val perm = if (r < .4f || r > .8f) 1 + rng.int(5) else 0
        mulCm(q, hueMat(phi, perm))
    }

    /** Chụp màn hình: xoay ≤6° + thu phóng ±10%, mờ nhẹ, moiré, gamma, JPEG. */
    private fun screenshot(q: Q) {
        add(q, Op.WARP, (rng.f() - .5f) * 2f * (6f * PI.toFloat() / 180f), .9f + rng.f() * .2f)
        q.bl += .5f
        if (rng.f() < .5f) { q.a = 1; q.bl += 1f }
        addMoire(q, rng.f())
        if (rng.f() < .4f) q.gam = .8f + rng.f() * .5f
        if (rng.f() < .5f) q.sg = rng.f() * 3f
        if (rng.f() < .7f) addJpeg(q)
    }

    // ---- bộ dựng cho các phép mới ----
    /** cường độ có giáo trình: một nửa số mẫu lấy toàn dải, nửa còn lại bị chặn bởi độ khó d (tăng theo độ chính xác của nhóm). */
    private fun sv(d: Float) = if (rng.f() < .5f) rng.f() else rng.f() * d

    private fun addVign(q: Q, s: Float) {
        add(q, Op.VIGN, .25f + .6f * s, -.15f + .55f * rng.f() * (.4f + .6f * s), (rng.f() - .5f) * 24f * s)
    }
    private fun addLight(q: Q, s: Float) { add(q, Op.LIGHT, rng.f() * 6.2832f, .1f + .5f * s, rng.f() * .3f * s) }
    private fun addRegBlur(q: Q, s: Float) {
        val w = 14 + rng.int(22); val h = 14 + rng.int(22)
        val x0 = rng.int(S - w + 1); val y0 = rng.int(S - h + 1)
        val r = (1 + (s * 3.4f).toInt()).toFloat()
        q.bl += .4f + .3f * r
        add(q, Op.REGBLUR, (x0 * 100 + y0).toFloat(), (w * 100 + h).toFloat(), if (rng.f() < .5f) -r else r)
    }
    private fun addOverlay(q: Q, s: Float) {
        val cnt = 1 + rng.int(3)
        for (k in 0 until cnt) {
            val w = 8 + rng.int(26); val h = 4 + rng.int(14)
            val x0 = rng.int(S - w + 1); val y0 = rng.int(S - h + 1)
            val col = if (rng.f() < .6f) (if (rng.f() < .5f) 255 else 0) else rng.int(256)
            val al = min(.95f, .15f + .6f * rng.f() * (.4f + .6f * s))
            add(q, Op.OVERLAY, (x0 * 100 + y0).toFloat(), (w * 100 + h).toFloat(), col + al)
        }
    }
    private fun addPoster(q: Q, s: Float) {
        q.bl += .3f
        add(q, Op.POSTER, (32 - 28 * s).toInt().coerceIn(4, 32).toFloat(), .3f + .7f * rng.f())
    }
    private fun addImpulse(q: Q, s: Float) { add(q, Op.IMPULSE, .002f + .03f * s * rng.f(), rng.f() * 7f * s) }
    private fun addChroma(q: Q, s: Float) {
        val m = .5f + 2f * s
        q.bl += .3f
        add(q, Op.CHROMA, (rng.f() - .5f) * 2f * m, (rng.f() - .5f) * 2f * m, .5f + rng.f())
    }
    private fun addLocal(q: Q, s: Float) { add(q, Op.SHARP, .5f + 1f * s, (4 + rng.int(4)).toFloat()) }

    /** Tổ hợp tự tạo từ kho 22 loại. d ∈ [0.2,1] là độ khó (tự tăng khi nhóm giải tốt); base = số phép tối thiểu; hard = thêm phép. */
    private fun combo(q: Q, d: Float, base: Int, hard: Boolean) {
        var m = base + rng.int(2)
        if (d > .6f && rng.f() < .5f) m++
        if (d > .85f && rng.f() < .4f) m++
        if (hard && rng.f() < .5f) m++
        var used = 0; var done = 0; var guard = 0
        while (done < m && guard < 80) {
            guard++
            val k = rng.int(22)
            if ((used and (1 shl k)) != 0) continue
            used = used or (1 shl k); done++
            val s = (.25f + .75f * rng.f()) * d
            when (k) {
                0 -> addUp(q, s)
                1 -> addMotion(q, s)
                2 -> addDenoise(q, .3f + .7f * s)
                3 -> addPatch(q, s, false)
                4 -> addLens(q, s)
                5 -> addHue(q)
                6 -> addCodec(q, s)
                7 -> addSharp(q, s)
                8 -> addMoire(q, s)
                9 -> addJpeg(q)
                10 -> { q.sg = rng.f() * (1.5f + 6f * s); if (rng.f() < .5f) q.qs = 1f + rng.f() * 3f }
                11 -> if (q.gam == 1f) q.gam = .6f + rng.f() * .9f
                12 -> if (!q.wp && q.rs == 0 && q.a == 0) {
                    val r = rng.f()
                    if (r < .4f) { q.a = 1 + rng.int(2); q.bl += q.a }
                    else if (r < .7f) { q.rs = intArrayOf(36, 24, 16)[rng.int(3)]; q.bl += max(0f, S.toFloat() / q.rs - 1f) * 1.3f }
                    else { q.wp = true; q.th = (rng.f() - .5f) * .28f; q.sc = .7f + rng.f() * .6f; q.bl += if (q.sc < .8f) 1f else .5f }
                }
                14 -> addVign(q, s)
                15 -> addLight(q, s)
                16 -> addRegBlur(q, s)
                17 -> addOverlay(q, s)
                18 -> addPoster(q, s)
                19 -> addImpulse(q, s)
                20 -> addChroma(q, s)
                21 -> addLocal(q, s)
                else -> addPatch(q, s, true)
            }
        }
    }

    /** Dựng thông số cho nhóm 12..34 vào q (đã reset). d = độ khó/giáo trình của nhóm (22, 23..34). */
    fun build(q: Q, cat: Int, d: Float) {
        when (cat) {
            12 -> { addUp(q, rng.f()); if (rng.f() < .3f) addJpeg(q) }
            13 -> { addMotion(q, .25f + .75f * rng.f()); if (rng.f() < .3f) q.sg = rng.f() * 2.5f; if (rng.f() < .35f) addJpeg(q) }
            14 -> { addDenoise(q, .3f + .7f * rng.f()); if (rng.f() < .3f) addJpeg(q) }
            15 -> { addPatch(q, rng.f(), false); if (rng.f() < .3f) addJpeg(q) }
            16 -> { addLens(q, rng.f()); if (rng.f() < .3f) addJpeg(q) }
            17 -> { addHue(q); if (rng.f() < .25f) addJpeg(q) }
            18 -> addCodec(q, rng.f())
            19 -> screenshot(q)
            20 -> { addSharp(q, rng.f()); if (rng.f() < .4f) addJpeg(q) }
            21 -> addPatch(q, rng.f(), true)
            22 -> combo(q, d, 2, false)
            23 -> { addVign(q, sv(d)); if (rng.f() < .5f) addLight(q, sv(d) * .6f); if (rng.f() < .4f) addHue(q); if (rng.f() < .4f) q.gam = .75f + rng.f() * .6f; if (rng.f() < .5f) addJpeg(q) }
            24 -> { addOverlay(q, sv(d)); if (rng.f() < .3f) addJpeg(q) }
            25 -> { addRegBlur(q, sv(d)); if (rng.f() < .3f) addJpeg(q) }
            26 -> { addCodec(q, sv(d)); addUp(q, .3f + .5f * sv(d)); addCodec(q, sv(d)); addJpeg(q) }                 // chuỗi nén lặp kiểu ứng dụng nhắn tin
            27 -> { addPoster(q, sv(d)); if (rng.f() < .3f) addHue(q) }
            28 -> { addImpulse(q, sv(d)); if (rng.f() < .4f) addJpeg(q) }
            29 -> { addChroma(q, sv(d)); if (rng.f() < .3f) addLens(q, sv(d)); if (rng.f() < .3f) addJpeg(q) }
            30 -> { addLight(q, sv(d)); if (rng.f() < .4f) q.gam = .7f + rng.f() * .7f; if (rng.f() < .4f) addJpeg(q) }
            31 -> { addUp(q, .6f + .4f * sv(d)); addSharp(q, sv(d)); addCodec(q, sv(d)); if (rng.f() < .5f) addSharp(q, sv(d)) }   // ảnh thu nhỏ / xem trước
            32 -> { addLocal(q, sv(d)); if (rng.f() < .4f) q.gam = .7f + rng.f() * .7f; if (rng.f() < .4f) addJpeg(q) }
            33 -> combo(q, 1f, 4, true)
            else -> combo(q, d, 3, true)
        }
        // đầu dò theo mức mờ ước lượng (như hd = min(2, a) ở nhóm 0..11)
        q.hd = if (q.bl < .7f) 0 else if (q.bl < 1.8f) 1 else 2
    }

    companion object {
        val PERM = arrayOf(intArrayOf(0, 1, 2), intArrayOf(0, 2, 1), intArrayOf(1, 0, 2), intArrayOf(1, 2, 0), intArrayOf(2, 0, 1), intArrayOf(2, 1, 0))
        private fun mk(n: Int) = FloatArray(n * n).also { m ->
            for (u in 0 until n) for (x in 0 until n) m[u * n + x] = ((if (u == 0) sqrt(1.0 / n) else sqrt(2.0 / n)) * cos((2 * x + 1) * u * Math.PI / (2 * n))).toFloat()
        }
        private val DC4 = mk(4); private val DC16 = mk(16)
        fun dcm(n: Int): FloatArray = when (n) { 4 -> DC4; 16 -> DC16; else -> Sim.DCM }
    }
}

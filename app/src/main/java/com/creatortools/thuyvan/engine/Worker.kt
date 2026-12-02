package com.creatortools.thuyvan.engine

import com.creatortools.thuyvan.engine.K.AL
import com.creatortools.thuyvan.engine.K.D
import com.creatortools.thuyvan.engine.K.DF
import com.creatortools.thuyvan.engine.K.HR
import com.creatortools.thuyvan.engine.K.MMAX
import com.creatortools.thuyvan.engine.K.NB
import com.creatortools.thuyvan.engine.K.NC
import com.creatortools.thuyvan.engine.K.NH
import com.creatortools.thuyvan.engine.K.NP
import com.creatortools.thuyvan.engine.K.S
import com.creatortools.thuyvan.engine.K.T
import com.creatortools.thuyvan.engine.K.TT
import com.creatortools.thuyvan.engine.K.ZN
import com.creatortools.thuyvan.engine.K.ZOK
import com.creatortools.thuyvan.engine.K.ZP
import com.creatortools.thuyvan.engine.K.ZW
import kotlin.math.*

/**
 * Một luồng huấn luyện: tính gradient cho một phần của batch vào G riêng (không chạm tham số dùng chung),
 * luồng chính cộng các G rồi chạy Adam. Port từ gradStep() của bản HTML cho nhóm 0..11, pattern/θ đóng băng (PFRZ=1).
 */
class Worker(seed: Long) {
    val rng = Rng(seed)
    private val sim = Sim(rng)
    private val dsp = Dsp()
    val G = FloatArray(K.NPAR)

    // thống kê của lượt này
    val SC = FloatArray(NC); val SN = FloatArray(NC)
    val ZCM = FloatArray(NC); val ZCN = FloatArray(NC)
    val PSX = FloatArray(4 * NC)
    val zst = DoubleArray(4)
    var loss = 0.0
    var badN = 0

    private val hostA = FloatArray(3 * NP); private val hostQ = FloatArray(3 * NP)
    private val hostN = FloatArray(3 * NP); private val wmA = FloatArray(3 * NP); private val wmF = FloatArray(3 * NP)
    private val a1 = FloatArray(3 * NP); private val b1 = FloatArray(3 * NP)
    private val a2 = FloatArray(3 * NP); private val b2 = FloatArray(3 * NP)
    private val yT = FloatArray(NP); private val mrT = FloatArray(NP); private val vT = FloatArray(NP); private val mT = FloatArray(NP)
    private val mh = FloatArray(NP); private val vP = FloatArray(NP); private val mhC = FloatArray(NP); private val vC = FloatArray(NP)
    private val xoP = FloatArray(DF); private val xoC = FloatArray(DF)
    private val zs = FloatArray(256); private val zg = FloatArray(256)
    private val pat2 = FloatArray(D)
    private val q = Q()
    private val lw = floatArrayOf(.299f, .587f, .114f)

    fun run(m: Model, plan: IntArray, bank: TileBank?, realFrac: Float) {
        G.fill(0f); SC.fill(0f); SN.fill(0f); ZCM.fill(0f); ZCN.fill(0f); PSX.fill(0f); zst.fill(0.0); loss = 0.0
        val P = m.P; val pat = m.pat
        // nhóm 22 tự tạo–tự giải: độ khó tự tăng theo độ chính xác hiện tại của chính nhóm này
        val d22 = (.2f + .8f * m.acc[22]).coerceIn(.2f, 1f)
        for (item in plan) {
            val cat = item; val negFocus = cat == 11
            // nhóm 11 (chống dương tính giả): 25% mờ chuyển động (vệt mờ có cấu trúc gây báo nhầm), 35% tấn công 0..10, 40% tấn công 12..22
            val catP = if (negFocus) { val r = rng.f(); if (r < .25f) 13 else if (r < .6f) rng.int(11) else 12 + rng.int(K.NACT - 12) } else cat
            if (bank != null && bank.take(hostA, realFrac, rng)) System.arraycopy(hostA, 0, hostQ, 0, 3 * NP) else sim.genHost(hostA, hostQ)
            val ox = rng.int(16); val oy = rng.int(16); val mst = .6f + rng.f() * .9f

            // ---- dựng thông số tấn công ----
            q.reset()
            var a = 0; var nt = 3; var sat = 1f
            val f6 = catP == 6 || (catP == 5 && rng.f() < .3f)
            val f7 = catP == 7 || (catP == 5 && rng.f() < .3f)
            val f8 = catP == 8 || (catP == 5 && rng.f() < .25f)
            if (catP == 1) nt = 2
            if (catP == 5) nt = if (rng.f() < .55f) 2 else 3
            if (catP == 2 || catP == 5) {
                val gg = .6f + rng.f() * .8f
                for (c in 0 until 3) { q.gC[c] = gg * (.85f + rng.f() * .3f); q.bC[c] = (rng.f() - .5f) * 60f }
            }
            if (f6) q.gam = .6f + rng.f() * .9f
            if (f7) sat = if (catP == 7) rng.f() * .9f else rng.f() * .7f
            for (c in 0 until 3) for (j in 0 until 3) q.cm[c][j] = ((if (c == j) sat else 0f) + (1f - sat) * lw[j]) * q.gC[c]
            if (catP == 3) {
                if (rng.f() < .5f) a = 1 + (if (rng.f() < .5f) 1 else 0)
                else { val r = rng.f(); q.rs = if (r < .3f) 36 else if (r < .6f) 24 else if (r < .8f) 16 else 12; a = if (q.rs >= 24) 1 else 2 }
            }
            if (catP == 5) { val r = rng.f(); a = if (r < .45f) 0 else if (r < .85f) 1 else 2 }
            if (catP == 9) {
                if (rng.f() < .5f) { a = 2 + (if (rng.f() < .35f) 1 else 0); q.qs = if (rng.f() < .5f) 0f else 1f + rng.f() * 3f }
                else { a = if (rng.f() < .5f) 0 else 1; q.qs = 6f + rng.f() * 10f }
            }
            if (catP == 4 && rng.f() < .6f) { q.jq = 25f + rng.f() * 65f; q.sub = rng.f() < .5f }
            if (catP == 5 && rng.f() < .5f) { q.jq = 40f + rng.f() * 50f; q.sub = rng.f() < .5f }
            if (catP == 5 && a == 0 && rng.f() < .3f) { q.rs = if (rng.f() < .5f) 36 else 24; a = 1 }
            if (catP == 10) {
                q.wp = true; q.th = (rng.f() - .5f) * (16f * PI.toFloat() / 180f); q.sc = .5f + rng.f() * 1.2f
                a = if (q.sc < .7f) 2 else 1
                if (rng.f() < .4f) { q.jq = 45f + rng.f() * 50f; q.sub = rng.f() < .5f }
            }
            if (catP == 5 && a == 0 && q.rs == 0 && rng.f() < .2f) { q.wp = true; q.th = (rng.f() - .5f) * .2f; q.sc = .7f + rng.f() * .6f; a = 1 }
            if (catP == 4 || catP == 5) {
                q.sg = rng.f() * (if (catP == 4) 9f else 3.5f)
                q.qs = if (rng.f() < (if (catP == 4) .6f else .45f)) 1f + rng.f() * (if (catP == 4) 5f else 3.5f) else 0f
            }
            if (f8) {
                q.f8 = true
                q.rw = 16 + (rng.f() * S * .5f).toInt(); q.rh = 16 + (rng.f() * S * .5f).toInt()
                q.rx = (rng.f() * (S - q.rw)).toInt(); q.ry = (rng.f() * (S - q.rh)).toInt()
            }
            if (catP >= 12) sim.ext.build(q, catP, if (catP >= 23) (.25f + .75f * m.acc[catP]).coerceIn(.25f, 1f) else d22) else q.a = a
            val hd = if (q.hd >= 0) q.hd else min(NH - 1, a); var hr = HR[hd]; val R = 16 * nt
            var wo = m.W(hd); var bi = m.bd(hd)
            if (q.mbL > 0f) {
                // nhánh mờ chuyển động: đầu dò riêng theo (hướng, mức dài). Hướng lấy từ tham số thật (lúc dò sẽ ước lượng từ ảnh nhận được),
                // 35% lệch sang ô kề để đầu dò chịu được sai số ước lượng.
                var dBin = ((q.mbA / K.MDIR) + .5f).toInt() % K.MD
                if (rng.f() < .35f) dBin = (dBin + (if (rng.f() < .5f) 1 else K.MD - 1)) % K.MD
                val lBin = K.mLenBin(q.mbL)
                val mi = dBin * K.ML + lBin
                wo = m.mW(mi); bi = m.mb(mi); hr = HR[K.MHRi[lBin]]
            }

            // ---- nhúng thích nghi: e = AL·mst·m(x)·p(ô) ----
            dsp.luma(hostQ, yT)
            val nu = dsp.maskMap(yT, mrT, vT, P)
            for (i in 0 until NP) { val v = mrT[i] / nu; mT[i] = if (v > MMAX) MMAX else v }
            for (y in 0 until S) for (x in 0 until S) {
                val p = y * S + x; val u = ((y + oy) and 15) * T + ((x + ox) and 15); val e = AL * mst * mT[p]
                for (c in 0 until 3) wmA[c * NP + p] = jr(clamp255(hostQ[c * NP + p] + e * pat[c * TT + u]))
            }
            val curW = sim.attack(wmA, a1, b1, q)

            // ---- mẫu dương ----
            dsp.detPrep(curW, mh, vP, P)
            dsp.foldHead(curW, R, R, ox, oy, hr, xoP, mh, vP)
            var dx: Int; var dy: Int
            if (rng.f() < .5f) { dx = rng.int(5) - 2; dy = rng.int(5) - 2 } else { dx = rng.int(16); dy = rng.int(16) }
            if (dx == 0 && dy == 0) dx = 1
            var s1 = P[bi]; var s2 = P[bi]
            for (b in 0 until NB) for (c in 0 until 3) for (v in 0 until T) {
                val ri = b * D + c * TT + v * T; val rj = b * D + c * TT + ((v + dy) and 15) * T
                for (u in 0 until T) { val xv = xoP[ri + u]; s1 += P[wo + ri + u] * xv; s2 += P[wo + rj + ((u + dx) and 15)] * xv }
            }
            if (!s1.isFinite() || !s2.isFinite()) { badN++; SN[cat]++; continue }
            PSX[cat] += if (s1 > 0f) 1f else 0f; PSX[NC + cat] += 1f
            val p1 = sigm(s1); val p2 = sigm(s2)
            // khai thác mẫu khó: cặp dương/âm-lệch đã tách xa (biên > 3) chỉ còn 35% gradient → dồn sức cho mẫu sát ngưỡng
            val easyP = s1 > 3f && s2 < -3f
            val wP = (if (easyP) .35f else 1f) * (if (s1 <= 0f) m.posW else 1f + .4f * (m.posW - 1f))   // mẫu mất dấu nặng hơn
            val wS = if (easyP) .35f else 1f
            loss += -ln(p1 + 1e-9) - ln(1 - p2 + 1e-9)
            G[bi] += wP * (p1 - 1f) + wS * p2
            for (b in 0 until NB) for (c in 0 until 3) for (v in 0 until T) {
                val ri = b * D + c * TT + v * T; val rj = b * D + c * TT + ((v + dy) and 15) * T
                for (u in 0 until T) { val xv = xoP[ri + u]; G[wo + ri + u] += wP * (p1 - 1f) * xv; G[wo + rj + ((u + dx) and 15)] += wS * p2 * xv }
            }
            // z-margin dương: đỉnh đúng lưới phải cao hơn ZP độ lệch chuẩn so với 247 độ lệch còn lại
            zScan(xoP, P, wo, zs)
            val zp = zGrad(zs, 0, zg)
            if (zp.isFinite()) {
                zst[0] += zp; zst[1] += 1.0; ZCN[cat] += 1f; if (zp < ZOK) ZCM[cat] += 1f
                zBack(xoP, G, wo, zg, -ZW * sigm(ZP - zp) * (1f + .5f * (m.posW - 1f)))
            }

            // ---- mẫu âm: ảnh sạch cùng nội dung, ảnh âm tính khó, hoặc ảnh mang mẫu tín hiệu lạ ----
            var negSrc = hostQ
            if (rng.f() < (if (negFocus) 1f else .08f)) {
                if (negFocus && rng.f() < .4f) {
                    var q2 = 0f
                    for (i in 0 until D) { pat2[i] = rng.randn(); q2 += pat2[i] * pat2[i] }
                    val r2 = sqrt(q2 / D)
                    for (y in 0 until S) for (x in 0 until S) {
                        val p = y * S + x; val u = ((y + oy) and 15) * T + ((x + ox) and 15); val e = AL * mst * mT[p]
                        for (c in 0 until 3) wmF[c * NP + p] = jr(clamp255(hostQ[c * NP + p] + e * pat2[c * TT + u] / r2))
                    }
                    negSrc = wmF
                } else { sim.genNegHost(hostN); negSrc = hostN }
            }
            val curC = sim.attack(negSrc, a2, b2, q)
            dsp.detPrep(curC, mhC, vC, P)
            dsp.foldHead(curC, R, R, ox, oy, hr, xoC, mhC, vC)
            var s0 = P[bi]
            for (i in 0 until DF) s0 += P[wo + i] * xoC[i]
            if (!s0.isFinite()) { badN++; SN[cat]++; continue }
            PSX[2 * NC + cat] += if (s0 < 0f) 1f else 0f; PSX[3 * NC + cat] += 1f
            val p0 = sigm(s0)
            val wN = if (s0 < -3f) .35f else 1f
            loss += -ln(1 - p0 + 1e-9)
            G[bi] += wN * p0
            for (i in 0 until DF) G[wo + i] += wN * p0 * xoC[i]
            // z-margin âm: đỉnh cao nhất của ảnh thường phải thấp hơn ZN
            zScan(xoC, P, wo, zs)
            var kk = 0; for (i in 1 until 256) if (zs[i] > zs[kk]) kk = i
            val zn = zGrad(zs, kk, zg)
            if (zn.isFinite()) { zst[2] += zn; zst[3] += 1.0; zBack(xoC, G, wo, zg, ZW * sigm(zn - ZN)) }

            val okA = if (negFocus) (if (s0 < 0f) 1f else 0f)
            else ((if (s1 > 0f) 1f else 0f) + (if (s2 < 0f) 1f else 0f) + (if (s0 < 0f) 1f else 0f)) / 3f
            SC[cat] += okA; SN[cat] += 1f
        }
    }
}

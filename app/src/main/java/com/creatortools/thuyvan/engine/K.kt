package com.creatortools.thuyvan.engine

/** Hằng số mô hình — giữ đúng bố cục tham số của bản HTML (NPAR0 + nhánh mờ chuyển động). */
object K {
    const val T = 16
    const val TT = 256
    const val D = 768              // 3 × 16 × 16
    const val S = 48
    const val NP = S * S
    const val NH = 3
    const val NF = 4
    const val NB = 2
    const val DF = NB * D
    val HR = intArrayOf(2, 3, 4)
    const val AL = 2.2f
    const val MMAX = 5f

    const val NC = 35              // số nhóm tấn công (file mô hình cũ 23 nhóm vẫn nạp được)
    const val NACT = 35            // nhóm đang huấn luyện: 0..34

    const val MD = 8
    const val ML = 3
    const val NMH = MD * ML
    val MHRi = intArrayOf(1, 1, 2)
    /** độ rộng một ô hướng của nhánh mờ chuyển động (rad): hướng d ↔ góc d·π/MD, d = 0..MD−1 */
    val MDIR = (Math.PI / MD).toFloat()
    /** ô chiều dài mờ chuyển động: < 7 px → 0, < 11 px → 1, còn lại → 2 */
    fun mLenBin(len: Float): Int = if (len < 7f) 0 else if (len < 11f) 1 else 2

    const val OBD = D + NH * DF
    const val OFT = OBD + NH
    const val NPAR0 = OFT + NF
    const val OBM = NPAR0 + NMH * DF
    const val NPAR = OBM + NMH

    // z-margin
    const val ZW = 2f
    const val ZP = 12f
    const val ZN = 2f
    const val ZOK = 5.5f
    // ngưỡng dò mặc định (tab Kiểm tra): đầu dò thường, và nhánh mờ chuyển động (cao hơn: nhiều đầu dò hơn + vệt mờ có cấu trúc dễ báo nhầm)
    const val ZDET = 5.5f
    const val ZDETM = 6.5f
    /** độ kết dính tối thiểu của tensor gradient để coi ảnh là mờ có hướng */
    const val ANISO = .22f

    val CATS = arrayOf(
        "Sạch", "Crop nhỏ", "Chỉnh màu", "Giảm phân giải", "Nhiễu + nén", "Tổ hợp",
        "Gamma / tông màu", "Giảm bão hoà / xám", "Che một phần", "Mờ mạnh + giảm bit",
        "Xoay / chụp lại", "Chống dương tính giả",
        "Upscale model thường / làm nét", "Mờ chuyển động mạnh", "Khử nhiễu / làm mịn kiểu AI",
        "Vẽ đè / dán vá (inpaint)", "Méo ống kính", "Đổi hue / hoán kênh màu", "Codec WebP / AVIF",
        "Chụp màn hình + moiré + xoay", "Làm nét quá tay", "Che nhiều mảnh", "Tự tạo tổ hợp",
        "Bộ lọc ảnh (tối góc, tương phản)", "Logo / chữ bán trong suốt đè", "Xoá phông (mờ theo vùng)", "Nén lặp nhiều lần (nhắn tin)",
        "Giảm bảng màu + dither", "Nhiễu muối tiêu + hạt phim", "Lệch kênh màu", "Rò sáng / sương mù",
        "Ảnh thu nhỏ / xem trước", "Tương phản cục bộ (HDR)", "Tổ hợp cực khó", "Tổ hợp mở rộng tự thích nghi"
    )
}

/** Bộ sinh số ngẫu nhiên nhanh, mỗi luồng một bộ (xorshift128+). */
class Rng(seed: Long = System.nanoTime()) {
    private var s0 = seed xor 0x9E3779B97F4A7C15uL.toLong()
    private var s1 = (seed * 6364136223846793005L) xor 0x2545F4914F6CDD1DL
    init { repeat(8) { nextLong() } }
    fun nextLong(): Long {
        var x = s0; val y = s1
        s0 = y; x = x xor (x shl 23)
        s1 = x xor y xor (x ushr 17) xor (y ushr 26)
        return s1 + y
    }
    /** [0,1) */
    fun f(): Float = ((nextLong() ushr 40).toInt()) * (1f / 16777216f)
    fun d(): Double = (nextLong() ushr 11) * (1.0 / 9007199254740992.0)
    fun int(n: Int): Int = (f() * n).toInt().coerceAtMost(n - 1)
    fun range(a: Float, b: Float): Float = a + (b - a) * f()
    fun randn(): Float = (kotlin.math.sqrt(-2.0 * kotlin.math.ln(d() + 1e-12)) * kotlin.math.cos(6.2832 * d())).toFloat()
    /** tổng 3 số ngẫu nhiên → xấp xỉ chuẩn, như bản HTML: (r+r+r−1.5)·2 */
    fun tri(): Float = (f() + f() + f() - 1.5f) * 2f
}

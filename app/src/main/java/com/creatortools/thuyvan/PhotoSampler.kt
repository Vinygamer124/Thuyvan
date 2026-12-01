package com.creatortools.thuyvan

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.util.Random
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Quyền đọc ảnh theo từng phiên bản Android. */
object MediaAccess {
    fun state(c: Context): String {
        fun ok(p: String) = ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED
        return when {
            Build.VERSION.SDK_INT >= 34 ->
                if (ok(Manifest.permission.READ_MEDIA_IMAGES)) "granted"
                else if (ok(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)) "partial" else "denied"
            Build.VERSION.SDK_INT >= 33 -> if (ok(Manifest.permission.READ_MEDIA_IMAGES)) "granted" else "denied"
            else -> if (ok(Manifest.permission.READ_EXTERNAL_STORAGE)) "granted" else "denied"
        }
    }

    fun permissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }
}

/**
 * Lấy mẫu huấn luyện từ thư viện ảnh: chọn ngẫu nhiên ảnh, giải mã (thu về tối đa 2560px như lúc nhúng trong trang),
 * rồi cắt các ô 48×48 điểm ảnh ở độ phân giải gốc, xuất dạng planar R|G|B uint8 (6912 byte/ô) — đúng bố cục `RB` trong HTML.
 */
class PhotoSampler(private val app: Context) {
    data class Album(val id: String, val name: String, val count: Int)

    companion object {
        const val S = 48
        const val NP = S * S
        const val PB = 3 * NP
        const val MAX_SIDE = 2560
        const val PER_PHOTO = 20
        private const val REINDEX_MS = 10 * 60_000L
        private val OK_MIME = setOf("image/jpeg", "image/png", "image/webp", "image/heic", "image/heif")
    }

    private val resolver = app.contentResolver
    private val rnd = Random()
    @Volatile private var ids = LongArray(0)
    @Volatile private var lastIndex = 0L
    private val photosUsed = AtomicLong(0)
    private val patchesMade = AtomicLong(0)
    private val failures = AtomicLong(0)

    fun invalidate() { lastIndex = 0L }

    private fun baseUri() = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

    private fun pathColumn(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.MediaColumns.RELATIVE_PATH else MediaStore.MediaColumns.DATA

    /** Dựng lại danh sách id ảnh (mới nhất trước), bỏ ảnh nhúng của chính app để không nhiễm mẫu "sạch". */
    @Synchronized
    private fun reindex(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && ids.isNotEmpty() && now - lastIndex < REINDEX_MS) return
        if (MediaAccess.state(app) == "denied") { ids = LongArray(0); return }
        val sel = Prefs.albums
        val out = ArrayList<Long>(4096)
        val proj = arrayOf(
            MediaStore.Images.Media._ID, MediaStore.Images.Media.BUCKET_ID, MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.WIDTH, MediaStore.Images.Media.HEIGHT, pathColumn()
        )
        try {
            resolver.query(baseUri(), proj, null, null, "${MediaStore.Images.Media.DATE_ADDED} DESC")?.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val iB = c.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_ID)
                val iM = c.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)
                val iN = c.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val iW = c.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH)
                val iH = c.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)
                val iP = c.getColumnIndexOrThrow(pathColumn())
                while (c.moveToNext()) {
                    val mime = c.getString(iM) ?: continue
                    if (mime !in OK_MIME) continue
                    val name = c.getString(iN) ?: ""
                    if (name.startsWith("thuy-van-", ignoreCase = true)) continue          // ảnh đã nhúng bởi app
                    val path = c.getString(iP) ?: ""
                    if (path.contains(FileSaver.DIR)) continue                               // thư mục lưu của app
                    val w = c.getInt(iW); val h = c.getInt(iH)
                    if (w > 0 && h > 0 && min(w, h) < 200) continue
                    if (sel.isNotEmpty() && c.getString(iB) !in sel) continue
                    out.add(c.getLong(iId))
                }
            }
        } catch (e: Exception) { /* thiếu quyền giữa chừng... để trống, lần sau thử lại */ }
        ids = out.toLongArray()
        lastIndex = now
    }

    fun albums(): List<Album> {
        if (MediaAccess.state(app) == "denied") return emptyList()
        val map = LinkedHashMap<String, Pair<String, Int>>()
        try {
            resolver.query(
                baseUri(), arrayOf(MediaStore.Images.Media.BUCKET_ID, MediaStore.Images.Media.BUCKET_DISPLAY_NAME), null, null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val nm = c.getString(1) ?: "(không tên)"
                    val cur = map[id]
                    map[id] = if (cur == null) nm to 1 else cur.first to (cur.second + 1)
                }
            }
        } catch (_: Exception) { }
        return map.map { Album(it.key, it.value.first, it.value.second) }.sortedByDescending { it.count }
    }

    fun statsJson(): String = JSONObject()
        .put("library", ids.size).put("used", patchesMade.get()).put("photos", photosUsed.get())
        .put("albums", Prefs.albums.size).put("perm", MediaAccess.state(app)).put("fails", failures.get())
        .toString()

    private fun pickId(list: LongArray): Long {
        // 30% lấy từ 300 ảnh mới nhất (ảnh mới chụp được học sớm), còn lại đồng đều toàn thư viện
        val idx = if (rnd.nextFloat() < 0.3f) rnd.nextInt(min(300, list.size)) else rnd.nextInt(list.size)
        return list[idx]
    }

    /** Giải mã ảnh: thu về tối đa 2560px cạnh dài, không phóng to, sRGB. */
    private fun decode(id: Long): Bitmap? {
        val uri = ContentUris.withAppendedId(baseUri(), id)
        return try {
            val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, b) }
            val w = b.outWidth; val h = b.outHeight
            if (w <= 0 || h <= 0 || min(w, h) < 200) return null
            var sample = 1
            while (max(w, h) / (sample * 2) >= MAX_SIDE) sample *= 2
            val o = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
            }
            var bmp = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) } ?: return null
            val ms = max(bmp.width, bmp.height)
            if (ms > MAX_SIDE) {
                val k = MAX_SIDE.toFloat() / ms
                val nb = Bitmap.createScaledBitmap(bmp, max(S, (bmp.width * k).roundToInt()), max(S, (bmp.height * k).roundToInt()), true)
                if (nb !== bmp) bmp.recycle()
                bmp = nb
            }
            bmp
        } catch (t: Throwable) { failures.incrementAndGet(); null }          // gồm cả OutOfMemoryError: bỏ qua ảnh này
    }

    /** Cắt tối đa [want] ô 48×48 từ [bmp] ghi vào [out] tại ô thứ [slot]; trả về số ô đã tạo. */
    private fun cropsInto(bmp: Bitmap, out: ByteArray, slot: Int, want: Int): Int {
        val w = bmp.width; val h = bmp.height
        if (w < S || h < S) return 0
        val px = IntArray(NP); val tmp = ByteArray(PB)
        var made = 0; var attempts = 0
        while (made < want && attempts < want * 4) {
            attempts++
            val x = rnd.nextInt(w - S + 1); val y = rnd.nextInt(h - S + 1)
            bmp.getPixels(px, 0, S, x, y, S, S)
            var sum = 0.0; var sq = 0.0
            for (i in 0 until NP) {
                val p = px[i]; val a = p ushr 24
                var r = (p shr 16) and 255; var g = (p shr 8) and 255; var bl = p and 255
                if (a < 255) {                                    // ảnh có kênh alpha: đặt lên nền trắng như trang làm
                    r = (r * a + 255 * (255 - a)) / 255; g = (g * a + 255 * (255 - a)) / 255; bl = (bl * a + 255 * (255 - a)) / 255
                }
                tmp[i] = r.toByte(); tmp[NP + i] = g.toByte(); tmp[2 * NP + i] = bl.toByte()
                val l = 0.299 * r + 0.587 * g + 0.114 * bl
                sum += l; sq += l * l
            }
            val mean = sum / NP
            val sd = sqrt(max(0.0, sq / NP - mean * mean))
            // giữ cả vùng phẳng (20%) lẫn vùng nhiều chi tiết, tránh nền toàn trời/tường
            if (sd < 2.0 && rnd.nextFloat() > 0.2f) continue
            System.arraycopy(tmp, 0, out, (slot + made) * PB, PB)
            made++
        }
        return made
    }

    /** Trả về tối đa [n] ô (n×6912 byte); rỗng nếu chưa có quyền / không có ảnh. */
    @Synchronized
    fun nextBatch(n: Int): ByteArray {
        if (MediaAccess.state(app) == "denied") return ByteArray(0)
        reindex(false)
        val list = ids
        if (list.isEmpty()) return ByteArray(0)
        val out = ByteArray(n * PB)
        var got = 0; var tries = 0
        val maxTries = n / 8 + 12
        while (got < n && tries < maxTries) {
            tries++
            val bmp = decode(pickId(list)) ?: continue
            photosUsed.incrementAndGet()
            try { got += cropsInto(bmp, out, got, min(PER_PHOTO, n - got)) } finally { bmp.recycle() }
        }
        patchesMade.addAndGet(got.toLong())
        return if (got == n) out else out.copyOf(got * PB)
    }
}

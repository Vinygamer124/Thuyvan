package com.creatortools.thuyvan.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.creatortools.thuyvan.FileSaver
import com.creatortools.thuyvan.Prefs
import com.creatortools.thuyvan.engine.Detector
import com.creatortools.thuyvan.engine.K
import com.creatortools.thuyvan.engine.TrainerHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

private const val MAX_SIDE = 2560

/** Ảnh đã giải mã: ARGB w×h (thu về ≤ 2560 px cạnh dài như lúc lấy mẫu huấn luyện, không phóng to, sRGB). */
private class Img(val px: IntArray, val w: Int, val h: Int)

private fun decode(ctx: Context, uri: Uri): Img? {
    val r = ctx.contentResolver
    val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    r.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, b) }
    if (b.outWidth <= 0 || b.outHeight <= 0) return null
    var sample = 1
    while (max(b.outWidth, b.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
    val o = BitmapFactory.Options().apply {
        inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888
        inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
    }
    var bmp = r.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) } ?: return null
    val ms = max(bmp.width, bmp.height)
    if (ms > MAX_SIDE) {
        val k = MAX_SIDE.toFloat() / ms
        val nb = Bitmap.createScaledBitmap(bmp, max(48, (bmp.width * k).roundToInt()), max(48, (bmp.height * k).roundToInt()), true)
        if (nb !== bmp) bmp.recycle()
        bmp = nb
    }
    val px = IntArray(bmp.width * bmp.height)
    bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
    val img = Img(px, bmp.width, bmp.height)
    bmp.recycle()
    return img
}

private fun displayName(ctx: Context, uri: Uri): String = try {
    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    } ?: "anh"
} catch (_: Exception) { "anh" }

private fun z1(v: Float) = if (v.isNaN() || v.isInfinite()) "—" else String.format(Locale.US, "%.1f", v)

@Composable
fun CheckScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var uri by remember { mutableStateOf<Uri?>(null) }
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<String?>(null) }
    var res by remember { mutableStateOf<Detector.Result?>(null) }
    var dims by remember { mutableStateOf("") }
    val st by TrainerHost.state.collectAsStateWithLifecycle()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u ->
        if (u != null) { uri = u; name = displayName(ctx, u); res = null; info = null; dims = "" }
    }

    /** Bản sao tham số tại thời điểm bấm — huấn luyện vẫn chạy bình thường bên cạnh. */
    fun snapshot(): Detector = synchronized(TrainerHost.model) { Detector(TrainerHost.model.P) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ElevatedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Kiểm tra ảnh", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Dò dấu của mô hình đang huấn luyện trên ảnh bất kỳ, hoặc nhúng dấu vào ảnh rồi lưu (JPG chất lượng 95) để thử chịu tấn công bằng app khác.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(onClick = { picker.launch("image/*") }, enabled = !busy) { Text(if (uri == null) "Chọn ảnh" else "Đổi ảnh") }
                if (uri != null) Text("$name${if (dims.isNotEmpty()) " · $dims" else ""}", style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = uri != null && !busy, onClick = {
                        val u = uri ?: return@Button
                        busy = true; info = null; res = null
                        scope.launch {
                            try {
                                val out = withContext(Dispatchers.Default) {
                                    val img = decode(ctx, u) ?: error("không giải mã được ảnh")
                                    if (img.w < 48 || img.h < 48) error("ảnh nhỏ hơn 48 px")
                                    Triple(snapshot().detect(img.px, img.w, img.h, Prefs.zDet / 10f, Prefs.zDetM / 10f), img.w, img.h)
                                }
                                res = out.first; dims = "${out.second}×${out.third}"
                            } catch (e: Throwable) { info = "Lỗi: ${e.message ?: e.javaClass.simpleName}" }
                            busy = false
                        }
                    }) { Text("Dò dấu") }
                    FilledTonalButton(enabled = uri != null && !busy, onClick = {
                        val u = uri ?: return@FilledTonalButton
                        busy = true; info = "Đang nhúng…"; res = null
                        scope.launch {
                            try {
                                val msg = withContext(Dispatchers.Default) {
                                    val img = decode(ctx, u) ?: error("không giải mã được ảnh")
                                    if (img.w < 48 || img.h < 48) error("ảnh nhỏ hơn 48 px")
                                    val out = snapshot().embed(img.px, img.w, img.h)
                                    val bmp = Bitmap.createBitmap(out, img.w, img.h, Bitmap.Config.ARGB_8888)
                                    val bos = ByteArrayOutputStream()
                                    bmp.compress(Bitmap.CompressFormat.JPEG, 95, bos); bmp.recycle()
                                    val base = name.substringBeforeLast('.').ifBlank { "anh" }
                                    "Đã lưu: " + FileSaver.save(ctx, "thuy-van-$base.jpg", "image/jpeg", bos.toByteArray())
                                }
                                info = msg
                            } catch (e: Throwable) { info = "Lỗi: ${e.message ?: e.javaClass.simpleName}" }
                            busy = false
                        }
                    }) { Text("Nhúng & lưu") }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                info?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }

        res?.let { r ->
            val head = when (r.branch) {
                1 -> "Có dấu"
                2 -> "Có dấu (nhánh mờ chuyển động)"
                else -> "Không thấy dấu"
            }
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(head, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    Text("z = ${z1(r.z)}  (lệch lưới ${r.shiftX},${r.shiftY} · xác suất đầu dò ${String.format(Locale.US, "%.0f", r.prob * 100)}%)", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
                    Text("đầu dò thường: z ${z1(r.zStd)} (ngưỡng ${z1(Prefs.zDet / 10f)}, đầu dò mức mờ ${r.headStd})", style = MaterialTheme.typography.bodySmall)
                    if (r.directional) {
                        val m = if (r.zMot.isNaN()) "không chạy (z thường đã đủ)" else "z ${z1(r.zMot)} (ngưỡng ${z1(Prefs.zDetM / 10f)}" +
                            (if (r.headMot >= 0) ", hướng ${r.headMot / K.ML}, mức dài ${r.headMot % K.ML})" else ")")
                        Text("ảnh mờ có hướng ≈ ${String.format(Locale.US, "%.0f", r.angleDeg)}° (độ kết dính ${String.format(Locale.US, "%.2f", r.coh)}) · nhánh mờ chuyển động: $m", style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text("không thấy mờ có hướng (độ kết dính ${String.format(Locale.US, "%.2f", r.coh)} < ${String.format(Locale.US, "%.2f", K.ANISO)}) · nhánh mờ chuyển động không chạy", style = MaterialTheme.typography.bodySmall)
                    }
                    Text("đã gấp ${r.tiles} ô 48×48 · mô hình ${st.steps} bước", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

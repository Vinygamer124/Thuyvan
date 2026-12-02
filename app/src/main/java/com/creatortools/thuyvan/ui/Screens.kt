@file:OptIn(ExperimentalMaterial3Api::class)

package com.creatortools.thuyvan.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.creatortools.thuyvan.*
import com.creatortools.thuyvan.engine.K
import com.creatortools.thuyvan.engine.TrainerHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.util.Locale

private val nf = NumberFormat.getIntegerInstance(Locale("vi", "VN"))
private fun pct(v: Float) = "${Math.round(v * 100)}%"
private fun pct1(v: Float) = String.format(Locale("vi", "VN"), "%.1f%%", v * 100)

@Composable
fun AppRoot(onStart: () -> Unit, onStop: () -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    val titles = listOf("Huấn luyện", "Nhóm tấn công", "Kiểm tra", "Cài đặt")
    val glyph = listOf("▶", "≡", "◎", "⚙")
    Scaffold(
        topBar = { CenterAlignedTopAppBar(title = { Text("Thủy Vân Học Máy") }) },
        bottomBar = {
            NavigationBar {
                titles.forEachIndexed { i, t ->
                    NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Text(glyph[i], fontSize = 18.sp) }, label = { Text(t) })
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> TrainScreen(onStart, onStop)
                1 -> GroupsScreen()
                2 -> CheckScreen()
                else -> SettingsScreen()
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun TrainScreen(onStart: () -> Unit, onStop: () -> Unit) {
    val st by TrainerHost.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var perm by remember { mutableStateOf(MediaAccess.state(ctx)) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        TrainerHost.sampler.invalidate(); perm = MediaAccess.state(ctx)
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ElevatedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AssistChip(onClick = {}, label = { Text(if (st.running) "Đang chạy ngầm" else "Đang dừng") })
                    Spacer(Modifier.weight(1f))
                    if (st.running) Text("${st.speed} mẫu/giây", style = MaterialTheme.typography.labelLarge)
                }
                Row(Modifier.fillMaxWidth()) {
                    Stat("bước", nf.format(st.steps), Modifier.weight(1f))
                    Stat("chính xác TB", pct(st.meanAcc), Modifier.weight(1f))
                    Stat("loss", String.format(Locale.US, "%.3f", st.loss), Modifier.weight(1f))
                }
                LinearProgressIndicator(progress = { st.meanAcc.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth()) {
                    Stat("báo nhầm", st.fp?.let { pct1(it) } ?: "—", Modifier.weight(1f))
                    Stat("mất dấu", st.fn?.let { pct1(it) } ?: "—", Modifier.weight(1f))
                    Stat("ô ảnh thật", if (Prefs.useReal) nf.format(st.bank) else "tắt", Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (st.running) FilledTonalButton(onClick = onStop) { Text("Dừng") } else Button(onClick = onStart) { Text("Bắt đầu huấn luyện") }
                }
            }
        }

        if (Prefs.useReal && perm == "denied") {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Chưa cho phép đọc ảnh — đang huấn luyện bằng ảnh tổng hợp.", style = MaterialTheme.typography.bodyMedium)
                    FilledTonalButton(onClick = { permLauncher.launch(MediaAccess.permissions()) }) { Text("Cho phép đọc thư viện ảnh") }
                }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Chẩn đoán", style = MaterialTheme.typography.titleSmall)
                val z = { v: Float -> if (v.isNaN()) "—" else String.format(Locale.US, "%.1f", v) }
                Text("z dương ${z(st.zPos)} · z âm ${z(st.zNeg)}  (mục tiêu: dương ≥ 5,5, âm < 2)", style = MaterialTheme.typography.bodySmall)
                Text("lr ${String.format(Locale.US, "%.5f", st.lr)} · |g| ${String.format(Locale.US, "%.3f", st.gradNorm)} · ${st.threads} luồng · bỏ qua ${st.skipped} bước lỗi", style = MaterialTheme.typography.bodySmall)
                Text(if (st.loaded) "Đã nạp mô hình đã lưu." else "Mô hình mới.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun GroupsScreen() {
    val st by TrainerHost.state.collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items((0 until K.NC).toList()) { c ->
            val active = c < K.NACT
            val a = st.acc.getOrElse(c) { 0f }.coerceIn(0f, 1f)
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth()) {
                    Text(K.CATS[c], Modifier.weight(1f), color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
                    Text(if (active) pct(a) else "—", fontFamily = FontFamily.Monospace, color = if (active) accColor(a) else MaterialTheme.colorScheme.outline, fontSize = 13.sp)
                }
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(progress = { if (active) a else 0f }, modifier = Modifier.fillMaxWidth(), color = if (active) accColor(a) else MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

@Composable
private fun accColor(a: Float): Color = when {
    a >= .9f -> Color(0xFF58B368)
    a >= .75f -> Color(0xFFD4A24C)
    else -> Color(0xFFD9694A)
}

@Composable
private fun SettingRow(title: String, sub: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SliderRow(title: String, value: Int, range: IntRange, suffix: String = "", onChange: (Int) -> Unit) {
    var v by remember(value) { mutableFloatStateOf(value.toFloat()) }
    Column(Modifier.fillMaxWidth()) {
        Text("$title: ${v.toInt()}$suffix")
        Slider(value = v, onValueChange = { v = it }, onValueChangeFinished = { onChange(v.toInt()) },
            valueRange = range.first.toFloat()..range.last.toFloat(), steps = (range.last - range.first - 1).coerceAtLeast(0))
    }
}

@Composable
private fun SettingsScreen() {
    val ctx = LocalContext.current
    var useReal by remember { mutableStateOf(Prefs.useReal) }
    var onlyCh by remember { mutableStateOf(Prefs.onlyCharging) }
    var autoCh by remember { mutableStateOf(Prefs.autoCharge) }
    var autoSt by remember { mutableStateOf(Prefs.autoStart) }
    var albumsDlg by remember { mutableStateOf(false) }
    var resetDlg by remember { mutableStateOf(false) }
    val running by TrainerHost.state.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Dữ liệu huấn luyện", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        SettingRow("Dùng ảnh trong máy", "Cắt ô 48×48 ngẫu nhiên từ thư viện ảnh làm nền (ảnh do app nhúng tự bị bỏ qua).", useReal) { useReal = it; Prefs.useReal = it }
        SliderRow("Tỉ lệ ảnh thật", Prefs.realFrac, 0..100, "%") { Prefs.realFrac = it }
        OutlinedButton(onClick = { albumsDlg = true }) { Text(if (Prefs.albums.isEmpty()) "Chọn album (đang: tất cả)" else "Chọn album (đã chọn ${Prefs.albums.size})") }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))

        Text("Chạy ngầm", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        SettingRow("Chỉ huấn luyện khi đang sạc", "Tự dừng khi rút sạc hoặc pin yếu.", onlyCh) { onlyCh = it; Prefs.onlyCharging = it }
        SettingRow("Tự chạy khi cắm sạc", "Kiểm tra mỗi 15 phút khi đang sạc.", autoCh) { autoCh = it; Prefs.autoCharge = it; Scheduler.apply(ctx) }
        SettingRow("Tự chạy khi mở app", null, autoSt) { autoSt = it; Prefs.autoStart = it }
        OutlinedButton(onClick = {
            try { ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))) }
            catch (_: Exception) { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }) { Text("Miễn tối ưu pin cho app") }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))

        Text("Hiệu năng (áp dụng ở lần bắt đầu kế tiếp)", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        SliderRow("Số luồng", Prefs.threads, 1..8) { Prefs.threads = it }
        SliderRow("Mẫu mỗi luồng / bước", Prefs.perWorker, 2..32) { Prefs.perWorker = it }
        SliderRow("Tốc độ học nền (×0,001)", Prefs.lrMilli, 1..12) { Prefs.lrMilli = it }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))

        Text("Ngưỡng dò (tab Kiểm tra, ×0,1)", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        SliderRow("Ngưỡng z đầu dò thường", Prefs.zDet, 30..120) { Prefs.zDet = it }
        SliderRow("Ngưỡng z nhánh mờ chuyển động", Prefs.zDetM, 30..150) { Prefs.zDetM = it }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))

        Text("Mô hình", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        OutlinedButton(onClick = { resetDlg = true }, enabled = !running.running,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Đặt lại mô hình về ban đầu") }
    }

    if (resetDlg) AlertDialog(
        onDismissRequest = { resetDlg = false },
        title = { Text("Đặt lại mô hình?") }, text = { Text("Toàn bộ tiến độ huấn luyện hiện tại sẽ mất.") },
        confirmButton = { TextButton(onClick = { resetDlg = false; TrainerHost.resetModel() }) { Text("Đặt lại") } },
        dismissButton = { TextButton(onClick = { resetDlg = false }) { Text("Huỷ") } }
    )
    if (albumsDlg) AlbumDialog { albumsDlg = false }
}

@Composable
private fun AlbumDialog(onClose: () -> Unit) {
    var list by remember { mutableStateOf<List<PhotoSampler.Album>?>(null) }
    var sel by remember { mutableStateOf(Prefs.albums) }
    LaunchedEffect(Unit) { list = withContext(Dispatchers.IO) { TrainerHost.sampler.albums() } }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Chọn album") },
        text = {
            val l = list
            if (l == null) CircularProgressIndicator()
            else if (l.isEmpty()) Text("Không có album (chưa cấp quyền đọc ảnh?).")
            else LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(l) { a ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = a.id in sel, onCheckedChange = { on -> sel = if (on) sel + a.id else sel - a.id })
                        Text("${a.name} (${a.count})")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { Prefs.albums = sel; TrainerHost.sampler.invalidate(); onClose() }) { Text("Xong") } },
        dismissButton = { TextButton(onClick = { sel = emptySet() }) { Text("Chọn tất cả") } }
    )
}

package com.creatortools.thuyvan

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Locale

/**
 * Dịch vụ chạy ngầm (foreground, có thông báo + nút Dừng). Bản thân việc huấn luyện vẫn chạy trong trang HTML
 * (WebView dùng chung, xem EngineHost); dịch vụ giữ tiến trình sống, giữ CPU thức và hiển thị tiến độ.
 */
class TrainingService : Service() {
    companion object {
        const val ACTION_STOP = "com.creatortools.thuyvan.STOP"
        const val EXTRA_CHARGE = "charge_session"
        private const val NOTIF_ID = 1001
        private const val WAKE_MS = 15 * 60_000L

        @Volatile var running = false
        @Volatile var stopping = false
        @Volatile private var current: TrainingService? = null

        fun start(ctx: Context, chargeSession: Boolean = false) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, TrainingService::class.java).putExtra(EXTRA_CHARGE, chargeSession))
        }

        /** Dừng do người dùng (nút trong trang). */
        fun stop(ctx: Context) {
            Prefs.lastManualStop = System.currentTimeMillis()
            ctx.stopService(Intent(ctx, TrainingService::class.java))
        }

        fun onProgress(json: String) { current?.handleProgress(json) }
    }

    private var wake: PowerManager.WakeLock? = null
    private var since = 0L
    private var stopOnUnplug = false
    private var receiverOn = false
    private var finished = false
    private val nf = NumberFormat.getIntegerInstance(Locale("vi", "VN"))

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_POWER_DISCONNECTED -> if (stopOnUnplug) end("Đã tạm dừng vì rút sạc. Tiến độ đã được lưu.")
                Intent.ACTION_BATTERY_LOW -> end("Đã tạm dừng vì pin yếu. Tiến độ đã được lưu.")
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Prefs.lastManualStop = System.currentTimeMillis()
            end(null)
            return START_NOT_STICKY
        }
        if (intent == null && !Prefs.bgWanted) { stopSelf(); return START_NOT_STICKY }   // hệ thống khởi động lại sau khi bị giết

        current = this
        if (since == 0L) since = System.currentTimeMillis()
        try {
            goForeground(Notifs.progress(this, "Huấn luyện thủy vân", "Đang khởi động…", null, null, since))
        } catch (e: Exception) {            // Android 12+ có thể từ chối khi hệ thống tự khởi động lại dịch vụ ở nền
            Prefs.bgWanted = false
            Notifs.promptStart(this)
            stopSelf()
            return START_NOT_STICKY
        }
        if (running) return START_STICKY

        stopOnUnplug = intent?.getBooleanExtra(EXTRA_CHARGE, false) == true || Prefs.onlyCharging
        if (stopOnUnplug && !isCharging()) {
            end("Chưa cắm sạc nên không chạy (đang bật “Chỉ huấn luyện khi đang sạc”).")
            return START_NOT_STICKY
        }
        running = true; stopping = false; finished = false
        Prefs.bgWanted = true
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ctwm:train").apply {
            setReferenceCounted(false); acquire(WAKE_MS)                 // tự hết hạn nếu trang ngừng báo tiến độ
        }
        val f = IntentFilter().apply { addAction(Intent.ACTION_POWER_DISCONNECTED); addAction(Intent.ACTION_BATTERY_LOW) }
        ContextCompat.registerReceiver(this, receiver, f, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverOn = true
        EngineHost.eval("window.__ctBg&&window.__ctBg.start()")
        return START_STICKY
    }

    private fun goForeground(n: android.app.Notification) {
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIF_ID, n)
    }

    private fun isCharging(): Boolean {
        val st = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        return st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
    }

    private fun pct(v: Double) = Math.round(v * 100).toInt()
    private fun pct1(v: Double) = String.format(Locale("vi", "VN"), "%.1f%%", v * 100)

    fun handleProgress(json: String) {
        if (!running || stopping) return
        try {
            wake?.acquire(WAKE_MS)
            val o = JSONObject(json)
            if (!o.optBoolean("running", true)) return
            val steps = o.optLong("steps"); val ma = o.optDouble("ma", 0.0); val speed = o.optInt("speed")
            val text = "Bước ${nf.format(steps)} · chính xác TB ${pct(ma)}% · $speed mẫu/giây"
            val parts = ArrayList<String>()
            parts.add(text)
            if (!o.isNull("fp") && !o.isNull("fn")) parts.add("Báo nhầm ${pct1(o.getDouble("fp"))} · mất dấu ${pct1(o.getDouble("fn"))}")
            val realN = o.optInt("real"); val frac = o.optInt("frac")
            parts.add(if (realN > 0 && frac > 0) "Ảnh thật: $frac% · $realN ô trong ngân hàng" else "Đang dùng ảnh tổng hợp")
            val n = Notifs.progress(this, "Đang huấn luyện thủy vân", text, parts.joinToString("\n"), pct(ma), since)
            getSystemService(android.app.NotificationManager::class.java).notify(NOTIF_ID, n)
        } catch (_: Exception) { }
    }

    /** Kết thúc phiên: lưu mô hình, nhả khoá, gỡ thông báo. [reason] != null thì báo cho người dùng. */
    private fun end(reason: String?) {
        if (finished) return
        finished = true; stopping = true; running = false
        Prefs.bgWanted = false
        EngineHost.eval("window.__ctBg&&window.__ctBg.stop()")
        reason?.let { Notifs.event(this, "Huấn luyện đã dừng", it) }
        cleanup()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun cleanup() {
        if (receiverOn) { try { unregisterReceiver(receiver) } catch (_: Exception) { }; receiverOn = false }
        wake?.let { if (it.isHeld) it.release() }; wake = null
    }

    override fun onDestroy() {
        if (!finished) {            // bị dừng bằng stopService(): vẫn lưu mô hình
            finished = true; running = false; Prefs.bgWanted = false
            EngineHost.eval("window.__ctBg&&window.__ctBg.stop()")
            cleanup()
        }
        running = false; stopping = false
        if (current === this) current = null
        super.onDestroy()
    }
}

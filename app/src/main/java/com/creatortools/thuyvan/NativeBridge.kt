package com.creatortools.thuyvan

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.util.Base64
import android.webkit.JavascriptInterface
import org.json.JSONObject
import java.io.File

/** Đối tượng `window.Android` trong trang HTML. Mọi hàm được gọi từ luồng riêng của WebView. */
class NativeBridge(private val app: Application) {
    private val allowedKeys = setOf("ctWM4", "ctWM4a", "ctWM4z", "ctWMw", "ctWMzw", "ctWMfz", "ctWMpw")
    private fun backupFile(key: String) = File(File(app.filesDir, "backup").apply { mkdirs() }, "$key.txt")

    @JavascriptInterface fun isNative(): Boolean = true
    @JavascriptInterface fun version(): String = BuildConfig.VERSION_NAME
    @JavascriptInterface fun pageReady() = EngineHost.onPageReady()

    // ----- cài đặt -----
    @JavascriptInterface fun getSettings(): String = Prefs.settingsJson()
    @JavascriptInterface fun setSetting(key: String, value: String) {
        if (!Prefs.set(key, value)) return
        if (key == "autoCharge") Scheduler.apply(app)
        if (key == "useReal" || key == "albums") EngineHost.sampler.invalidate()
    }

    // ----- ảnh -----
    @JavascriptInterface fun photoPermission(): String = MediaAccess.state(app)
    @JavascriptInterface fun requestPhotoPermission() = EngineHost.runOnMain { EngineHost.ui?.requestPhotoPermission() }
    @JavascriptInterface fun pickAlbums() = EngineHost.runOnMain { EngineHost.ui?.pickAlbums() }
    @JavascriptInterface fun bankStats(): String = EngineHost.sampler.statsJson()

    // ----- chạy ngầm -----
    @JavascriptInterface fun isBackground(): Boolean = TrainingService.running
    @JavascriptInterface fun startBackground() = EngineHost.runOnMain {
        EngineHost.ui?.requestNotifPermission()
        try { TrainingService.start(app) } catch (e: Exception) { Notifs.event(app, "Không bật được chạy ngầm", e.message ?: "Hệ thống từ chối") }
    }
    @JavascriptInterface fun stopBackground() = TrainingService.stop(app)
    @JavascriptInterface fun trainState(running: Boolean) {
        EngineHost.jsTraining = running
        // người dùng tự bấm tạm dừng trong trang → không còn gì để chạy ngầm
        if (!running && TrainingService.running && !TrainingService.stopping) TrainingService.stop(app)
    }
    @JavascriptInterface fun progress(json: String) {
        try { EngineHost.jsTraining = JSONObject(json).optBoolean("running", false) } catch (_: Exception) { }
        TrainingService.onProgress(json)
    }
    @JavascriptInterface fun milestone(text: String) = Notifs.event(app, "Huấn luyện thủy vân", text)

    @JavascriptInterface fun isIgnoringBattery(): Boolean =
        app.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(app.packageName)
    @JavascriptInterface fun requestIgnoreBattery() = EngineHost.runOnMain {
        val a = EngineHost.ui?.host ?: return@runOnMain
        try {
            a.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${app.packageName}")))
        } catch (e: Exception) {
            try { a.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (_: Exception) { }
        }
    }

    // ----- file -----
    /** @return "OK:<đường dẫn>" hoặc "ERR:<lý do>" */
    @JavascriptInterface fun saveFile(name: String, mime: String, b64: String): String = try {
        "OK:" + FileSaver.save(app, name, mime, Base64.decode(b64, Base64.DEFAULT))
    } catch (e: Throwable) { "ERR:" + (e.message ?: e.javaClass.simpleName) }

    /** Sao lưu mô hình ra bộ nhớ app; value rỗng = xoá. */
    @JavascriptInterface fun persist(key: String, value: String) {
        if (key !in allowedKeys) return
        try {
            val f = backupFile(key)
            if (value.isEmpty()) { f.delete(); return }
            val tmp = File(f.parentFile, "$key.tmp")
            tmp.writeText(value)
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        } catch (_: Exception) { }
    }
    @JavascriptInterface fun restore(key: String): String =
        if (key !in allowedKeys) "" else try { backupFile(key).takeIf { it.exists() }?.readText() ?: "" } catch (_: Exception) { "" }
}

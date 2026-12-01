package com.creatortools.thuyvan

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class MainActivity : ComponentActivity(), UiHooks {
    private lateinit var container: FrameLayout
    private var fileCb: ValueCallback<Array<Uri>>? = null
    private var started = false

    override val host: Activity get() = this

    private val fileLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        fileCb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(r.resultCode, r.data))
        fileCb = null
    }
    private val photoLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        EngineHost.sampler.invalidate()
        EngineHost.eval("window.__ctRB&&window.__ctRB.reload();window.__ctUI&&window.__ctUI.refresh()")
        if (MediaAccess.state(this) == "denied") askOpenSettings()
    }
    private val notifLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        container = FrameLayout(this).apply { setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.bg)) }
        setContentView(container)
        WindowInsetsControllerCompat(window, container).isAppearanceLightStatusBars = false
        ViewCompat.setOnApplyWindowInsetsListener(container) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            WindowInsetsCompat.CONSUMED
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                maybeGoBackground()
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        })
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        if (i?.getBooleanExtra("autostart", false) == true) {
            i.removeExtra("autostart")
            requestNotifPermission()
            try { TrainingService.start(this) } catch (_: Exception) { }
        }
    }

    override fun onStart() {
        super.onStart()
        EngineHost.ui = this
        EngineHost.attach(this, container)
        started = true
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        maybeGoBackground()
    }

    /** Đang huấn luyện mà thoát app → chuyển sang chạy ngầm (nếu người dùng bật). */
    private fun maybeGoBackground() {
        if (Prefs.autoBg && EngineHost.jsTraining && !TrainingService.running) {
            try { TrainingService.start(this) } catch (_: Exception) { }
        }
    }

    override fun onStop() {
        EngineHost.detach(container, keepRunning = TrainingService.running)
        if (EngineHost.ui === this) EngineHost.ui = null
        started = false
        super.onStop()
    }

    // ----- UiHooks -----
    override fun reattach() { if (started) EngineHost.attach(this, container) }

    override fun showFileChooser(cb: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean {
        fileCb?.onReceiveValue(null)
        fileCb = cb
        return try { fileLauncher.launch(params.createIntent()); true } catch (e: Exception) { fileCb = null; cb.onReceiveValue(null); false }
    }

    override fun requestPhotoPermission() {
        if (MediaAccess.state(this) == "granted") return
        photoLauncher.launch(MediaAccess.permissions())
    }

    override fun requestNotifPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun askOpenSettings() {
        AlertDialog.Builder(this)
            .setMessage("App chưa có quyền đọc ảnh. Mở Cài đặt → Quyền → Ảnh và video để cấp.")
            .setPositiveButton("Mở Cài đặt") { _, _ ->
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
            .setNegativeButton("Để sau", null).show()
    }

    override fun pickAlbums() {
        if (MediaAccess.state(this) == "denied") { requestPhotoPermission(); return }
        Thread {
            val list = EngineHost.sampler.albums()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (list.isEmpty()) { Toast.makeText(this, "Không thấy album nào", Toast.LENGTH_SHORT).show(); return@runOnUiThread }
                val sel = Prefs.albums
                val checked = BooleanArray(list.size) { sel.isEmpty() || list[it].id in sel }
                AlertDialog.Builder(this)
                    .setTitle("Album dùng để huấn luyện")
                    .setMultiChoiceItems(list.map { "${it.name} (${it.count})" }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
                    .setPositiveButton("Lưu") { _, _ ->
                        val ids = list.filterIndexed { i, _ -> checked[i] }.map { it.id }.toSet()
                        Prefs.albums = if (ids.size == list.size || ids.isEmpty()) emptySet() else ids
                        EngineHost.sampler.invalidate()
                        EngineHost.eval("window.__ctRB&&window.__ctRB.reload();window.__ctUI&&window.__ctUI.refresh()")
                    }
                    .setNeutralButton("Tất cả") { _, _ ->
                        Prefs.albums = emptySet(); EngineHost.sampler.invalidate()
                        EngineHost.eval("window.__ctRB&&window.__ctRB.reload();window.__ctUI&&window.__ctUI.refresh()")
                    }
                    .setNegativeButton("Hủy", null).show()
            }
        }.start()
    }
}

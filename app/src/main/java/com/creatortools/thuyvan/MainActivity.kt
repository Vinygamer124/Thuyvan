package com.creatortools.thuyvan

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.ContextCompat
import com.creatortools.thuyvan.ui.AppRoot
import com.creatortools.thuyvan.ui.ThuyVanTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }.launch(Manifest.permission.POST_NOTIFICATIONS)

        if ((Prefs.autoStart && savedInstanceState == null) || intent?.getBooleanExtra("autostart", false) == true) startTraining()
        setContent { ThuyVanTheme { AppRoot(onStart = { startTraining() }, onStop = { TrainingService.stop(this) }) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra("autostart", false)) startTraining()
    }

    private fun startTraining() {
        if (!TrainingService.running) try { TrainingService.start(this) } catch (_: Exception) { }
    }
}

package com.creatortools.thuyvan

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/** Chạy định kỳ khi đang sạc: nếu bật "Tự chạy khi cắm sạc" thì bật dịch vụ huấn luyện ngầm. */
class ChargeWorker(ctx: Context, p: WorkerParameters) : Worker(ctx, p) {
    override fun doWork(): Result {
        if (!Prefs.autoCharge || TrainingService.running) return Result.success()
        // người dùng vừa bấm Dừng trong 6 giờ qua → tôn trọng, không tự chạy lại
        if (System.currentTimeMillis() - Prefs.lastManualStop < 6 * 3600_000L) return Result.success()
        try {
            TrainingService.start(applicationContext, chargeSession = true)
        } catch (e: Exception) {
            // Android 12+ có thể chặn bật dịch vụ nền khi app chưa được miễn tối ưu pin → nhắc người dùng chạm để chạy
            Notifs.promptStart(applicationContext)
        }
        return Result.success()
    }
}

object Scheduler {
    fun apply(ctx: Context) {
        val wm = WorkManager.getInstance(ctx)
        if (Prefs.autoCharge) {
            val c = Constraints.Builder().setRequiresCharging(true).setRequiresBatteryNotLow(true).build()
            val req = PeriodicWorkRequestBuilder<ChargeWorker>(15, TimeUnit.MINUTES).setConstraints(c).build()
            wm.enqueueUniquePeriodicWork("auto_charge", ExistingPeriodicWorkPolicy.UPDATE, req)
        } else {
            wm.cancelUniqueWork("auto_charge")
        }
    }
}

package com.creatortools.thuyvan

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import java.util.concurrent.atomic.AtomicInteger

object Notifs {
    const val CH_PROGRESS = "progress"
    const val CH_EVENTS = "events"
    private val nextId = AtomicInteger(2000)

    fun createChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_PROGRESS, ctx.getString(R.string.ch_progress), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_EVENTS, ctx.getString(R.string.ch_events), NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    private fun openApp(ctx: Context, autostart: Boolean): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("autostart", autostart)
        }
        return PendingIntent.getActivity(ctx, if (autostart) 11 else 10, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    /** Thông báo thường trực của dịch vụ chạy ngầm. */
    fun progress(ctx: Context, title: String, text: String, big: String?, pct: Int?, since: Long): Notification {
        val stop = PendingIntent.getService(
            ctx, 12, Intent(ctx, TrainingService::class.java).setAction(TrainingService.ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(ctx, CH_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_train)
            .setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(big ?: text))
            .setContentIntent(openApp(ctx, false))
            .addAction(0, "Dừng", stop)
            .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(true).setWhen(since).setUsesChronometer(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .apply { if (pct != null) setProgress(100, pct.coerceIn(0, 100), false) }
            .build()
    }

    /** Thông báo sự kiện (mốc 10.000 bước, tự dừng vì rút sạc...). */
    fun event(ctx: Context, title: String, text: String) {
        val n = NotificationCompat.Builder(ctx, CH_EVENTS)
            .setSmallIcon(R.drawable.ic_stat_train).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openApp(ctx, false)).setAutoCancel(true).build()
        try { ctx.getSystemService(NotificationManager::class.java).notify(nextId.incrementAndGet(), n) } catch (_: Exception) { }
    }

    /** Khi hệ thống không cho tự chạy nền: nhắc người dùng bấm để bắt đầu. */
    fun promptStart(ctx: Context) {
        val n = NotificationCompat.Builder(ctx, CH_EVENTS)
            .setSmallIcon(R.drawable.ic_stat_train).setContentTitle("Đang sạc — huấn luyện thêm?")
            .setContentText("Chạm để bắt đầu huấn luyện ngầm bằng ảnh trong máy.")
            .setContentIntent(openApp(ctx, true)).setAutoCancel(true).build()
        try { ctx.getSystemService(NotificationManager::class.java).notify(1999, n) } catch (_: Exception) { }
    }
}

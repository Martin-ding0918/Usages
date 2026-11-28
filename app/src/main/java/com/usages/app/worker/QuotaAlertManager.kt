package com.usages.app.worker

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.usages.app.core.model.AccountConfig
import com.usages.app.core.model.AppSettings
import com.usages.app.core.model.ProviderQuotaSnapshot

object QuotaAlertManager {

    const val CHANNEL_LOW_QUOTA = "usages_low_quota"
    const val CHANNEL_RESET_REMINDER = "usages_reset_reminder"

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val lowQuotaChannel = NotificationChannel(
            CHANNEL_LOW_QUOTA,
            "低余量预警",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "当 AI 订阅窗口用量达到预警阈值时提醒（每周期仅提醒一次）"
        }
        val resetChannel = NotificationChannel(
            CHANNEL_RESET_REMINDER,
            "额度已重置提醒",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "当耗尽或低余量的 AI 订阅额度到达重置时间时提醒"
        }
        manager.createNotificationChannel(lowQuotaChannel)
        manager.createNotificationChannel(resetChannel)
    }

    fun evaluateAndNotify(
        context: Context,
        account: AccountConfig,
        snapshot: ProviderQuotaSnapshot,
        settings: AppSettings,
        lastNotifiedResetEpochMs: Long?,
        onMarkedNotified: (Long) -> Unit
    ) {
        val peakWindow = snapshot.windows.maxByOrNull { it.usedPercent } ?: return
        val resetKey = peakWindow.resetAtEpochMs ?: (snapshot.updatedAtEpochMs / 3_600_000L)

        if (settings.enableLowQuotaAlert &&
            peakWindow.usedPercent >= settings.lowQuotaAlertThresholdPercent &&
            lastNotifiedResetEpochMs != resetKey
        ) {
            postNotification(
                context = context,
                channelId = CHANNEL_LOW_QUOTA,
                notificationId = account.accountId.hashCode(),
                title = "${account.label} 额度预警",
                text = "${peakWindow.label} 已使用 ${peakWindow.usedPercent.toInt()}%"
            )
            onMarkedNotified(resetKey)
        }

        if (settings.enableResetReminder &&
            peakWindow.usedPercent >= settings.lowQuotaAlertThresholdPercent &&
            peakWindow.resetAtEpochMs != null &&
            peakWindow.resetAtEpochMs > System.currentTimeMillis()
        ) {
            scheduleResetAlarm(
                context = context,
                accountId = account.accountId,
                accountLabel = account.label,
                windowLabel = peakWindow.label,
                triggerAtMs = peakWindow.resetAtEpochMs + 60_000L
            )
        }
    }

    private fun scheduleResetAlarm(
        context: Context,
        accountId: String,
        accountLabel: String,
        windowLabel: String,
        triggerAtMs: Long
    ) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, QuotaResetAlarmReceiver::class.java).apply {
            putExtra("account_label", accountLabel)
            putExtra("window_label", windowLabel)
            putExtra("notif_id", ("reset_$accountId").hashCode())
        }
        val pi = PendingIntent.getBroadcast(
            context,
            ("reset_$accountId").hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        // Use non-exact inexact-idle alarm to avoid SCHEDULE_EXACT_ALARM permission requirement
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
    }

    fun postNotification(
        context: Context,
        channelId: String,
        notificationId: Int,
        title: String,
        text: String
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        ensureChannels(context)
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(notificationId, notification)
    }
}

class QuotaResetAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val label = intent.getStringExtra("account_label") ?: "AI 订阅"
        val window = intent.getStringExtra("window_label") ?: "配额窗口"
        val notifId = intent.getIntExtra("notif_id", 1001)
        QuotaAlertManager.postNotification(
            context = context,
            channelId = QuotaAlertManager.CHANNEL_RESET_REMINDER,
            notificationId = notifId,
            title = "$label 额度已重置",
            text = "$window 已刷新回血，可以继续使用"
        )
        QuotaSyncWorker.enqueueOneTime(context, force = true)
    }
}

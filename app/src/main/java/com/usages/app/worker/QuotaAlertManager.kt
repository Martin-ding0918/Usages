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
import com.usages.app.MainActivity
import com.usages.app.R
import com.usages.app.core.model.AccountConfig
import com.usages.app.core.model.AppSettings
import com.usages.app.core.model.ProviderQuotaSnapshot

object QuotaAlertManager {

    const val CHANNEL_LOW_QUOTA = "usages_low_quota"
    const val CHANNEL_RESET_REMINDER = "usages_reset_reminder"

    private const val PREFS_ALARMS = "usages_alarm_registry"

    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val lowQuotaChannel = NotificationChannel(
            CHANNEL_LOW_QUOTA,
            "低余量预警",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "当 AI 订阅窗口用量达到预警阈值时提醒（每周期每窗口仅提醒一次）"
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
        notifiedWindows: Map<String, Long>,
        onNotifiedWindowsUpdated: (Map<String, Long>) -> Unit
    ) {
        if (snapshot.windows.isEmpty()) return
        val now = System.currentTimeMillis()
        val updatedNotified = notifiedWindows.toMutableMap()
        var changed = false

        snapshot.windows.forEach { window ->
            val resetKey = window.resetAtEpochMs ?: (snapshot.updatedAtEpochMs / 3_600_000L)
            val isAboveThreshold = window.usedPercent >= settings.lowQuotaAlertThresholdPercent

            if (settings.enableLowQuotaAlert &&
                isAboveThreshold &&
                updatedNotified[window.label] != resetKey
            ) {
                val remaining = (100f - window.usedPercent).coerceIn(0f, 100f).toInt()
                postNotification(
                    context = context,
                    channelId = CHANNEL_LOW_QUOTA,
                    notificationId = ("low_${account.accountId}_${window.label}").hashCode(),
                    title = "${account.label} 额度预警",
                    text = "${window.label} 已使用 ${window.usedPercent.toInt()}%（剩余 $remaining%）"
                )
                updatedNotified[window.label] = resetKey
                changed = true
            }

            if (settings.enableResetReminder &&
                isAboveThreshold &&
                window.resetAtEpochMs != null &&
                window.resetAtEpochMs > now
            ) {
                scheduleResetAlarm(
                    context = context,
                    accountId = account.accountId,
                    accountLabel = account.label,
                    windowLabel = window.label,
                    triggerAtMs = window.resetAtEpochMs + 60_000L
                )
            }
        }

        if (changed) {
            onNotifiedWindowsUpdated(updatedNotified)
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
        val requestCode = ("reset_${accountId}_$windowLabel").hashCode()
        val intent = Intent(context, QuotaResetAlarmReceiver::class.java).apply {
            putExtra("account_label", accountLabel)
            putExtra("window_label", windowLabel)
            putExtra("notif_id", requestCode)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        // Use non-exact inexact-idle alarm to avoid SCHEDULE_EXACT_ALARM permission requirement
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
        rememberAlarmCode(context, accountId, requestCode)
    }

    fun cancelAccountAlarms(context: Context, accountId: String) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val prefs = context.getSharedPreferences(PREFS_ALARMS, Context.MODE_PRIVATE)
        val key = "alarms_$accountId"
        val codes = prefs.getStringSet(key, emptySet()).orEmpty()
            .mapNotNull { it.toIntOrNull() }
            .toMutableSet()
        // Also cancel legacy v1 alarm request code
        codes += ("reset_$accountId").hashCode()

        codes.forEach { requestCode ->
            val intent = Intent(context, QuotaResetAlarmReceiver::class.java)
            val pi = PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (pi != null) {
                alarmManager.cancel(pi)
                pi.cancel()
            }
        }
        prefs.edit().remove(key).apply()
    }

    private fun rememberAlarmCode(context: Context, accountId: String, requestCode: Int) {
        val prefs = context.getSharedPreferences(PREFS_ALARMS, Context.MODE_PRIVATE)
        val key = "alarms_$accountId"
        val existing = prefs.getStringSet(key, emptySet()).orEmpty().toMutableSet()
        if (existing.add(requestCode.toString())) {
            prefs.edit().putStringSet(key, existing).apply()
        }
    }

    fun sendTestNotification(context: Context): Boolean {
        if (!hasNotificationPermission(context)) return false
        postNotification(
            context = context,
            channelId = CHANNEL_LOW_QUOTA,
            notificationId = 9001,
            title = "Usages 通知正常",
            text = "低余量预警与额度重置提醒已准备就绪"
        )
        return true
    }

    fun postNotification(
        context: Context,
        channelId: String,
        notificationId: Int,
        title: String,
        text: String
    ) {
        if (!hasNotificationPermission(context)) return
        ensureChannels(context)

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_usages)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(contentIntent)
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

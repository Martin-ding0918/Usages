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
import com.usages.app.core.database.AccountWithQuota
import com.usages.app.core.model.AccountConfig
import com.usages.app.core.model.AppSettings
import com.usages.app.core.model.ProviderQuotaSnapshot
import com.usages.app.core.util.QuotaFormatters
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
private data class PersistedResetAlarm(
    val accountId: String,
    val accountLabel: String,
    val windowLabel: String,
    val triggerAtMs: Long
)

object QuotaAlertManager {

    const val CHANNEL_LOW_QUOTA = "usages_low_quota"
    const val CHANNEL_RESET_REMINDER = "usages_reset_reminder"
    const val CHANNEL_STATUS_BRIEF = "usages_status_brief"

    private const val PREFS_ALARMS = "usages_alarm_registry"
    private const val ALARM_META_PREFIX = "alarm_meta_"
    private const val STATUS_BRIEF_NOTIF_ID = 9002
    private val json = Json { ignoreUnknownKeys = true }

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
            description = "当 AI 订阅窗口用量达到预警阈值或余额不足时提醒（每周期仅提醒一次）"
        }
        val resetChannel = NotificationChannel(
            CHANNEL_RESET_REMINDER,
            "额度已重置提醒",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "当耗尽或低余量的 AI 订阅额度到达重置时间时提醒"
        }
        val briefChannel = NotificationChannel(
            CHANNEL_STATUS_BRIEF,
            "通知栏额度简报",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "低优先级静默常驻通知，下拉状态栏随时查看主力账号余量与余额"
            setShowBadge(false)
        }
        manager.createNotificationChannel(lowQuotaChannel)
        manager.createNotificationChannel(resetChannel)
        manager.createNotificationChannel(briefChannel)
    }

    suspend fun evaluateAndNotify(
        context: Context,
        account: AccountConfig,
        snapshot: ProviderQuotaSnapshot,
        settings: AppSettings,
        notifiedWindows: Map<String, Long>,
        onNotifiedWindowsUpdated: suspend (Map<String, Long>) -> Unit
    ) {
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

        // Credit-only providers (e.g. DeepSeek): alert once per day when unavailable or depleted
        val credits = snapshot.credits
        if (snapshot.windows.isEmpty() && credits != null && settings.enableLowQuotaAlert) {
            val isDepleted = !credits.isAvailable || credits.remainingAmount <= 0.0
            val dayKey = now / 86_400_000L
            if (isDepleted && updatedNotified["_balance"] != dayKey) {
                val balText = QuotaFormatters.formatCreditAmount(credits.remainingAmount, credits.currency)
                postNotification(
                    context = context,
                    channelId = CHANNEL_LOW_QUOTA,
                    notificationId = ("low_${account.accountId}_balance").hashCode(),
                    title = "${account.label} 余额不足",
                    text = "当前余额 $balText，API 调用可能受限，请及时充值"
                )
                updatedNotified["_balance"] = dayKey
                changed = true
            }
        }

        if (changed) {
            onNotifiedWindowsUpdated(updatedNotified)
        }
    }

    fun updatePersistentStatusBrief(
        context: Context,
        accounts: List<AccountWithQuota>,
        enabled: Boolean
    ) {
        val manager = NotificationManagerCompat.from(context)
        if (!enabled || accounts.isEmpty() || !hasNotificationPermission(context)) {
            manager.cancel(STATUS_BRIEF_NOTIF_ID)
            return
        }
        ensureChannels(context)

        val nowMs = System.currentTimeMillis()
        val lines = accounts.take(4).map { item ->
            val snap = item.snapshot
            val primaryWindow = snap?.windows?.let { QuotaFormatters.selectHighlightWindows(it, 1).firstOrNull() }
            val credits = snap?.credits
            when {
                primaryWindow != null -> {
                    val rem = (100f - primaryWindow.usedPercent).coerceIn(0f, 100f).toInt()
                    val cd = primaryWindow.resetAtEpochMs?.let {
                        " (${QuotaFormatters.formatResetCountdown(it, nowMs = nowMs, compact = true)})"
                    }.orEmpty()
                    "${item.account.label}: 剩 $rem%$cd"
                }
                credits != null -> {
                    val bal = QuotaFormatters.formatCreditAmount(credits.remainingAmount, credits.currency)
                    "${item.account.label}: $bal"
                }
                else -> "${item.account.label}: 待刷新"
            }
        }

        val latestUpdated = accounts.mapNotNull { it.updatedAtEpochMs }.maxOrNull()
        val freshness = latestUpdated?.let { QuotaFormatters.formatCompactAgo(it, nowMs) } ?: "未刷新"
        val title = "AI 额度简报 · $freshness"
        val summaryLine = lines.firstOrNull().orEmpty()
        val bigText = lines.joinToString("\n")

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            10,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val refreshIntent = Intent(context, QuotaQuickRefreshReceiver::class.java)
        val refreshPi = PendingIntent.getBroadcast(
            context,
            11,
            refreshIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_STATUS_BRIEF)
            .setSmallIcon(R.drawable.ic_stat_usages)
            .setContentTitle(title)
            .setContentText(summaryLine)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setContentIntent(contentIntent)
            .addAction(0, "立即刷新", refreshPi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        manager.notify(STATUS_BRIEF_NOTIF_ID, notification)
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
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
        rememberAlarmCode(
            context = context,
            accountId = accountId,
            requestCode = requestCode,
            meta = PersistedResetAlarm(
                accountId = accountId,
                accountLabel = accountLabel,
                windowLabel = windowLabel,
                triggerAtMs = triggerAtMs
            )
        )
    }

    fun reschedulePersistedAlarms(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_ALARMS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val editor = prefs.edit()
        var dirty = false
        for ((key, value) in prefs.all) {
            if (!key.startsWith(ALARM_META_PREFIX)) continue
            val raw = value as? String ?: continue
            val meta = runCatching { json.decodeFromString<PersistedResetAlarm>(raw) }.getOrNull()
            if (meta == null || meta.triggerAtMs <= now) {
                editor.remove(key)
                dirty = true
            } else {
                scheduleResetAlarm(
                    context = context,
                    accountId = meta.accountId,
                    accountLabel = meta.accountLabel,
                    windowLabel = meta.windowLabel,
                    triggerAtMs = meta.triggerAtMs
                )
            }
        }
        if (dirty) editor.apply()
    }

    fun cancelAccountAlarms(context: Context, accountId: String) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val prefs = context.getSharedPreferences(PREFS_ALARMS, Context.MODE_PRIVATE)
        val key = "alarms_$accountId"
        val codes = prefs.getStringSet(key, emptySet()).orEmpty()
            .mapNotNull { it.toIntOrNull() }
            .toMutableSet()
        codes += ("reset_$accountId").hashCode()

        val editor = prefs.edit().remove(key)
        codes.forEach { requestCode ->
            editor.remove("$ALARM_META_PREFIX$requestCode")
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
        editor.apply()
    }

    private fun rememberAlarmCode(
        context: Context,
        accountId: String,
        requestCode: Int,
        meta: PersistedResetAlarm
    ) {
        val prefs = context.getSharedPreferences(PREFS_ALARMS, Context.MODE_PRIVATE)
        val key = "alarms_$accountId"
        val existing = prefs.getStringSet(key, emptySet()).orEmpty().toMutableSet()
        existing.add(requestCode.toString())
        prefs.edit()
            .putStringSet(key, existing)
            .putString("$ALARM_META_PREFIX$requestCode", json.encodeToString(meta))
            .apply()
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

class QuotaQuickRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        QuotaSyncWorker.enqueueOneTime(context, force = true)
    }
}

class QuotaBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            QuotaAlertManager.reschedulePersistedAlarms(context)
        }
    }
}

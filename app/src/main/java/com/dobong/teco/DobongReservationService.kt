package com.dobong.teco

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class DobongReservationService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private val preWarmRunning = AtomicBoolean(false)
    private val batchRunning = AtomicBoolean(false)
    private val httpClient = DobongHttpClient()
    private val serviceExecutor: ExecutorService = ThreadPoolExecutor(
        1, 2, 30L, TimeUnit.SECONDS, LinkedBlockingQueue(8)
    ).apply { allowCoreThreadTimeOut(true) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureTlsInstalled(this)
        createNotificationChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundSafe(createServiceNotification())

        when (intent?.action) {
            ACTION_EXECUTE_SCHEDULED_BATCH -> {
                executeScheduledBatchInBackground()
                return START_NOT_STICKY
            }
            ACTION_PREWARM_BATCH -> {
                executePreWarmInBackground()
                return START_NOT_STICKY
            }
        }

        val prefs = getPrefs(this)
        val isScheduled = prefs.getBoolean(KEY_IS_SCHEDULED, false)
        val targetTs = prefs.getLong(KEY_TARGET_TIMESTAMP, 0L)
        val remainMs = targetTs - System.currentTimeMillis()
        if (!isScheduled || (targetTs > 0L && remainMs > FGS_PREARM_WINDOW_MS)) {
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        releaseWakeLock()
        preWarmRunning.set(false)
        batchRunning.set(false)
        serviceExecutor.shutdownNow()
        super.onDestroy()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onTimeout(startId: Int) {
        AndroidRuntimePolicy.recordPolicyError(
            getPrefs(this),
            "Android 포그라운드 서비스 제한 시간(onTimeout) 도달로 대기가 중지되었습니다. 지정 시각에는 알람으로 재기동됩니다."
        )
        releaseWakeLock()
        stopForegroundCompat()
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        AndroidRuntimePolicy.recordPolicyError(
            getPrefs(this),
            "Android 15 dataSync 한도(onTimeout, type=$fgsType)로 서비스가 중지되었습니다."
        )
        releaseWakeLock()
        stopForegroundCompat()
        stopSelf()
    }

    private fun startForegroundSafe(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundCompat() {
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(
                SERVICE_CHANNEL_ID,
                "도봉 테코 백그라운드 예약 엔진",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "오픈 정각 알람 대기 및 자동 예약을 실행합니다."
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                ALERT_CHANNEL_ID,
                "도봉 테코 예약 결과 알림",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "예약 성공·실패 및 6시간 결제 안내 알림"
                enableVibration(true)
                enableLights(true)
                lightColor = Color.WHITE
            }
        )
    }

    private fun createServiceNotification(): Notification {
        val prefs = getPrefs(this)
        val isScheduled = prefs.getBoolean(KEY_IS_SCHEDULED, false)
        val isDryRun = prefs.getBoolean(KEY_SCHEDULE_DRY_RUN, true)
        val targetTime = prefs.getLong(KEY_TARGET_TIMESTAMP, 0L)
        val modeTag = if (isDryRun) "테스트(DRY-RUN)" else "실전(LIVE)"

        val contentText = if (isScheduled && targetTime > System.currentTimeMillis()) {
            "[${KstClock.formatHms(targetTime)} · $modeTag] 정밀 대기 중"
        } else {
            "백그라운드 예약 엔진 가동 중 ($modeTag)"
        }

        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, SERVICE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_dobong)
            .setContentTitle("도봉 테코 예약 엔진")
            .setContentText(contentText)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setColor(Color.parseColor("#171717"))
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    private fun acquireWakeLock(timeoutMs: Long = 120_000L) {
        runCatching {
            if (wakeLock?.isHeld == true) return
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DobongTeco::BatchWakeLock").apply {
                setReferenceCounted(false)
                acquire(timeoutMs)
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            wakeLock?.let { if (it.isHeld) it.release() }
            wakeLock = null
        }
    }

    private fun executePreWarmInBackground() {
        if (!preWarmRunning.compareAndSet(false, true)) return
        val submitted = runCatching {
            serviceExecutor.execute {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                val wl = runCatching {
                    pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DobongTeco::PreWarmLock").apply {
                        setReferenceCounted(false)
                        acquire(35_000L)
                    }
                }.getOrNull()
                try {
                    val prefs = getPrefs(this)
                    if (!prefs.getBoolean(KEY_IS_SCHEDULED, false)) return@execute
                    val snapshotRawTarget = prefs.getLong(KEY_RAW_TARGET_TIMESTAMP, 0L)
                    val tasksJson = prefs.getString(KEY_TASKS_JSON, "[]") ?: "[]"
                    val accountsJson = prefs.getString(KEY_REGISTERED_ACCOUNTS_JSON, "[]") ?: "[]"
                    val endpointRepo = PrefsServerEndpointRepository(prefs)
                    val endpoints = endpointRepo.load()

                    val ping = httpClient.calibrateServerClock(endpoints)
                    if (ping.success && ping.serverDateEpochMs > 0L) {
                        endpointRepo.updateClockSkew(ping.clockSkewMs, ping.clockUncertaintyMs, ping.syncedAt)
                    }

                    val runner = ReservationBatchRunner(httpClient, CredentialVault.create(this))
                    val summary = runner.preWarmSessionsAndSync(tasksJson, accountsJson, endpointRepo.load())
                    val summaryJson = summary.toJson().toString()
                    prefs.edit().putString(KEY_LAST_PREWARM_SYNC_JSON, summaryJson).apply()
                    MainActivity.notifyPreWarmSyncCompleted(summaryJson)

                    // Recalibrate T-0 fire alarm if clock skew tightened
                    val updatedEp = endpointRepo.load()
                    if (prefs.getBoolean(KEY_IS_SCHEDULED, false) &&
                        snapshotRawTarget > 0L &&
                        prefs.getLong(KEY_RAW_TARGET_TIMESTAMP, 0L) == snapshotRawTarget &&
                        updatedEp.clockSyncEnabled
                    ) {
                        val recalibrated = updatedEp.adjustTargetForClockSkew(snapshotRawTarget)
                        val prevTarget = prefs.getLong(KEY_TARGET_TIMESTAMP, 0L)
                        if (recalibrated > System.currentTimeMillis() + 500L &&
                            kotlin.math.abs(recalibrated - prevTarget) >= 100L
                        ) {
                            prefs.edit().putLong(KEY_TARGET_TIMESTAMP, recalibrated).apply()
                            registerExactAlarm(this, recalibrated, ACTION_EXECUTE_ALARM, EXEC_REQ_CODE)
                            MainActivity.notifyScheduledTargetRecalibrated(recalibrated)
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    preWarmRunning.set(false)
                    runCatching { if (wl?.isHeld == true) wl.release() }
                    stopServiceIfIdle(this)
                }
            }
        }
        if (submitted.isFailure) preWarmRunning.set(false)
    }

    private fun executeScheduledBatchInBackground() {
        val prefs = getPrefs(this)
        val targetTs = prefs.getLong(KEY_TARGET_TIMESTAMP, 0L)
        if (!claimExecution(prefs, targetTs, "BACKGROUND")) {
            stopServiceIfIdle(this)
            return
        }
        if (!batchRunning.compareAndSet(false, true)) return

        val submitted = runCatching {
            serviceExecutor.execute {
                acquireWakeLock(150_000L)
                val runId = "bg_${System.currentTimeMillis()}"
                val tasksJson = prefs.getString(KEY_TASKS_JSON, "[]") ?: "[]"
                val retryCount = prefs.getInt(KEY_RETRY_COUNT, 6).coerceIn(1, 20)
                val isDryRun = prefs.getBoolean(KEY_SCHEDULE_DRY_RUN, true)
                val swarmCfg = AgentSwarmConfig.fromJson(prefs.getString(KEY_SWARM_CONFIG_JSON, ""))
                val webhookUrl = prefs.getString(KEY_DISCORD_WEBHOOK_URL, "") ?: ""
                val journalStore = ExecutionJournal.PrefsJournalStore(prefs)
                try {
                    ExecutionJournal.beginRun(journalStore, runId, "BACKGROUND", tasksJson, isDryRun)
                    val endpointRepo = PrefsServerEndpointRepository(prefs)
                    val runner = ReservationBatchRunner(httpClient, CredentialVault.create(this))
                    val out = runner.runBatch(
                        tasksJson = tasksJson,
                        retryCount = retryCount,
                        initialEndpoints = endpointRepo.load(),
                        agentConfig = swarmCfg,
                        isDryRun = isDryRun
                    )
                    ExecutionJournal.finishRun(journalStore, runId)
                    prefs.edit()
                        .putBoolean(KEY_IS_SCHEDULED, false)
                        .putLong(KEY_TARGET_TIMESTAMP, 0L)
                        .putLong(KEY_RAW_TARGET_TIMESTAMP, 0L)
                        .putString(KEY_LAST_EXECUTION_REPORT_JSON, out.reportJson)
                        .apply()

                    val title = if (isDryRun) {
                        "도봉 테코 드라이런 완료 (${out.successCount}/${out.totalTargets})"
                    } else if (out.successCount > 0) {
                        "예약 신청 완료! 6시간 내 결제 (${out.successCount}/${out.totalTargets})"
                    } else {
                        "도봉 테코 예약 미성공 (${out.successCount}/${out.totalTargets})"
                    }
                    val bodyText = if (isDryRun) {
                        "테스트 모드로 실제 예약은 전송되지 않았습니다."
                    } else if (out.successCount > 0) {
                        "마이페이지에서 결제대기 내역을 확인하고 6시간 이내 결제하세요."
                    } else {
                        "실행 센터에서 실패 사유 및 로그를 확인하세요."
                    }
                    postResultNotification(title, bodyText, out.reportJson)
                    if (webhookUrl.isNotBlank()) {
                        httpClient.sendDiscordWebhook(webhookUrl, "**$title**\n$bodyText")
                    }
                    MainActivity.notifyScheduledBatchCompleted(out.reportJson)
                } catch (e: Exception) {
                    ExecutionJournal.finishRun(journalStore, runId)
                    val errReport = JSONObject().apply {
                        put("isDryRun", isDryRun)
                        put("formattedTime", KstClock.formatTimestamp())
                        put("totalTargets", 0)
                        put("successCount", 0)
                        put("failCount", 1)
                        put("error", "백그라운드 실행 오류: ${e.message ?: e.javaClass.simpleName}")
                        put("items", JSONArray())
                    }.toString()
                    prefs.edit()
                        .putBoolean(KEY_IS_SCHEDULED, false)
                        .putString(KEY_LAST_EXECUTION_REPORT_JSON, errReport)
                        .apply()
                    postResultNotification("도봉 테코 예약 실행 오류", e.message ?: "오류 발생", errReport)
                } finally {
                    batchRunning.set(false)
                    releaseWakeLock()
                    stopForegroundCompat()
                    stopSelf()
                }
            }
        }
        if (submitted.isFailure) batchRunning.set(false)
    }

    private fun postResultNotification(title: String, body: String, reportJson: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_REPORT_JSON, reportJson)
        }
        val pi = PendingIntent.getActivity(
            this, (System.currentTimeMillis() and 0x7FFF).toInt(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_dobong)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        runCatching { NotificationManagerCompat.from(this).notify(ALERT_NOTIF_ID, notif) }
    }

    companion object {
        const val PREFS_NAME = "dobong_teco_prefs"
        const val SERVICE_CHANNEL_ID = "dobong_teco_service"
        const val ALERT_CHANNEL_ID = "dobong_teco_alerts"
        const val NOTIFICATION_ID = 4101
        const val ALERT_NOTIF_ID = 4102
        const val EXEC_REQ_CODE = 5101
        const val PREWARM_REQ_CODE = 5102

        const val ACTION_EXECUTE_SCHEDULED_BATCH = "com.dobong.teco.ACTION_EXECUTE_SCHEDULED_BATCH"
        const val ACTION_PREWARM_BATCH = "com.dobong.teco.ACTION_PREWARM_BATCH"
        const val ACTION_EXECUTE_ALARM = DobongAlarmReceiver.ACTION_EXECUTE_ALARM
        const val ACTION_PREWARM_ALARM = DobongAlarmReceiver.ACTION_PREWARM_ALARM
        const val EXTRA_REPORT_JSON = "extra_report_json"

        const val KEY_IS_SCHEDULED = "key_is_scheduled"
        const val KEY_TARGET_TIMESTAMP = "key_target_timestamp"
        const val KEY_RAW_TARGET_TIMESTAMP = "key_raw_target_timestamp"
        const val KEY_TASKS_JSON = "key_tasks_json"
        const val KEY_REGISTERED_ACCOUNTS_JSON = "key_registered_accounts_json"
        const val KEY_RETRY_COUNT = "key_retry_count"
        const val KEY_SCHEDULE_DRY_RUN = "key_schedule_dry_run"
        const val KEY_SWARM_CONFIG_JSON = "key_swarm_config_json"
        const val KEY_DISCORD_WEBHOOK_URL = "key_discord_webhook_url"
        const val KEY_LAST_EXECUTION_REPORT_JSON = "key_last_exec_report_json"
        const val KEY_LAST_PREWARM_SYNC_JSON = "key_last_prewarm_sync_json"
        const val KEY_LAST_CLAIMED_TARGET = "key_last_claimed_target"

        const val PREWARM_LEAD_MS = 35_000L
        const val FGS_PREARM_WINDOW_MS = 60_000L

        private val CLAIM_LOCK = Any()

        fun getPrefs(context: Context): SharedPreferences =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        fun ensureTlsInstalled(context: Context) {
            runCatching {
                context.resources.openRawResource(R.raw.geotrust_g5_ca1).use { stream ->
                    DobongTlsFactory.installFromStream(stream)
                }
            }
        }

        fun claimExecution(prefs: SharedPreferences, targetTimestamp: Long, source: String): Boolean {
            synchronized(CLAIM_LOCK) {
                val claimed = prefs.getLong(KEY_LAST_CLAIMED_TARGET, -1L)
                if (targetTimestamp > 0L && claimed == targetTimestamp) return false
                prefs.edit()
                    .putLong(KEY_LAST_CLAIMED_TARGET, targetTimestamp)
                    .putBoolean(KEY_IS_SCHEDULED, false)
                    .apply()
                AndroidRuntimePolicy.recordAlarmMode(prefs, "CLAIMED_$source")
                return true
            }
        }

        fun schedule(
            context: Context,
            rawTargetTimestamp: Long,
            tasksJson: String,
            retryCount: Int,
            isDryRun: Boolean
        ): Long {
            val prefs = getPrefs(context)
            val ep = PrefsServerEndpointRepository(prefs).load()
            val adjustedTarget = ep.adjustTargetForClockSkew(rawTargetTimestamp)
            prefs.edit()
                .putBoolean(KEY_IS_SCHEDULED, true)
                .putLong(KEY_RAW_TARGET_TIMESTAMP, rawTargetTimestamp)
                .putLong(KEY_TARGET_TIMESTAMP, adjustedTarget)
                .putLong(KEY_LAST_CLAIMED_TARGET, -1L)
                .putString(KEY_TASKS_JSON, tasksJson)
                .putInt(KEY_RETRY_COUNT, retryCount.coerceIn(1, 20))
                .putBoolean(KEY_SCHEDULE_DRY_RUN, isDryRun)
                .commit()

            registerExactAlarm(context, adjustedTarget, ACTION_EXECUTE_ALARM, EXEC_REQ_CODE)
            val prewarmAt = adjustedTarget - PREWARM_LEAD_MS
            if (prewarmAt > System.currentTimeMillis() + 5_000L) {
                registerExactAlarm(context, prewarmAt, ACTION_PREWARM_ALARM, PREWARM_REQ_CODE)
            }
            return adjustedTarget
        }

        fun cancelSchedule(context: Context) {
            val prefs = getPrefs(context)
            prefs.edit()
                .putBoolean(KEY_IS_SCHEDULED, false)
                .putLong(KEY_TARGET_TIMESTAMP, 0L)
                .putLong(KEY_RAW_TARGET_TIMESTAMP, 0L)
                .commit()
            cancelAlarm(context, ACTION_EXECUTE_ALARM, EXEC_REQ_CODE)
            cancelAlarm(context, ACTION_PREWARM_ALARM, PREWARM_REQ_CODE)
            stopServiceIfIdle(context)
        }

        fun registerExactAlarm(context: Context, triggerAtMs: Long, action: String, reqCode: Int) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val prefs = getPrefs(context)
            val intent = Intent(context, DobongAlarmReceiver::class.java).apply { this.action = action }
            val pi = PendingIntent.getBroadcast(
                context, reqCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val showPi = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            try {
                if (action == ACTION_EXECUTE_ALARM &&
                    (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms())
                ) {
                    am.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAtMs, showPi), pi)
                    AndroidRuntimePolicy.recordAlarmMode(prefs, "ALARM_CLOCK")
                } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
                    AndroidRuntimePolicy.recordAlarmMode(prefs, "EXACT_IDLE")
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
                    AndroidRuntimePolicy.recordAlarmMode(prefs, "INEXACT_FALLBACK", "정확한 알람 권한 미허용")
                }
            } catch (e: SecurityException) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
                AndroidRuntimePolicy.recordAlarmMode(prefs, "INEXACT_FALLBACK", e.message ?: "SecurityException")
            }
        }

        private fun cancelAlarm(context: Context, action: String, reqCode: Int) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = PendingIntent.getBroadcast(
                context, reqCode, Intent(context, DobongAlarmReceiver::class.java).apply { this.action = action },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            am.cancel(pi)
        }

        fun restoreScheduleOnBoot(context: Context) {
            val prefs = getPrefs(context)
            if (!prefs.getBoolean(KEY_IS_SCHEDULED, false)) return
            val targetTs = prefs.getLong(KEY_TARGET_TIMESTAMP, 0L)
            val now = System.currentTimeMillis()
            if (targetTs <= now + 500L) {
                prefs.edit().putBoolean(KEY_IS_SCHEDULED, false).apply()
                return
            }
            registerExactAlarm(context, targetTs, ACTION_EXECUTE_ALARM, EXEC_REQ_CODE)
            val prewarmAt = targetTs - PREWARM_LEAD_MS
            if (prewarmAt > now + 5_000L) {
                registerExactAlarm(context, prewarmAt, ACTION_PREWARM_ALARM, PREWARM_REQ_CODE)
            }
        }

        fun recordPolicyBlockedSchedule(context: Context, detail: String) {
            val prefs = getPrefs(context)
            val report = JSONObject().apply {
                put("isDryRun", prefs.getBoolean(KEY_SCHEDULE_DRY_RUN, true))
                put("formattedTime", KstClock.formatTimestamp())
                put("totalTargets", 0)
                put("successCount", 0)
                put("failCount", 1)
                put("error", detail)
                put("items", JSONArray())
            }.toString()
            prefs.edit()
                .putBoolean(KEY_IS_SCHEDULED, false)
                .putString(KEY_LAST_EXECUTION_REPORT_JSON, report)
                .apply()
        }

        fun stopServiceIfIdle(context: Context) {
            val prefs = getPrefs(context)
            val isScheduled = prefs.getBoolean(KEY_IS_SCHEDULED, false)
            val targetTs = prefs.getLong(KEY_TARGET_TIMESTAMP, 0L)
            if (!isScheduled || (targetTs - System.currentTimeMillis() > FGS_PREARM_WINDOW_MS)) {
                runCatching { context.stopService(Intent(context, DobongReservationService::class.java)) }
            }
        }
    }
}

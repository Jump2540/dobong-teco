package com.dobong.teco

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager

class DobongAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val needsWakeLock = action == ACTION_EXECUTE_ALARM || action == ACTION_PREWARM_ALARM
        var wakeLock: PowerManager.WakeLock? = null
        try {
            if (needsWakeLock) {
                val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DobongTeco::AlarmReceiverLock").apply {
                    setReferenceCounted(false)
                    acquire(30_000L)
                }
            }
            when (action) {
                ACTION_EXECUTE_ALARM -> dispatchServiceAction(context, DobongReservationService.ACTION_EXECUTE_SCHEDULED_BATCH)
                ACTION_PREWARM_ALARM -> dispatchServiceAction(context, DobongReservationService.ACTION_PREWARM_BATCH)
                Intent.ACTION_BOOT_COMPLETED,
                Intent.ACTION_MY_PACKAGE_REPLACED,
                AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
                Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED -> DobongReservationService.restoreScheduleOnBoot(context)
            }
        } finally {
            runCatching { if (wakeLock?.isHeld == true) wakeLock.release() }
        }
    }

    private fun dispatchServiceAction(context: Context, serviceAction: String) {
        val intent = Intent(context, DobongReservationService::class.java).apply { action = serviceAction }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        } catch (e: Exception) {
            val prefs = DobongReservationService.getPrefs(context)
            val err = "OS 백그라운드 실행 제한 (${e.javaClass.simpleName}: ${e.message ?: "제한됨"})"
            AndroidRuntimePolicy.recordPolicyError(prefs, err)
            if (serviceAction == DobongReservationService.ACTION_EXECUTE_SCHEDULED_BATCH) {
                DobongReservationService.recordPolicyBlockedSchedule(context, err)
            }
        }
    }

    companion object {
        const val ACTION_EXECUTE_ALARM = "com.dobong.teco.ACTION_EXECUTE_ALARM"
        const val ACTION_PREWARM_ALARM = "com.dobong.teco.ACTION_PREWARM_ALARM"
    }
}

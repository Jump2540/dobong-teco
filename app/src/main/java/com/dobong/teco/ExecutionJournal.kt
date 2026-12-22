package com.dobong.teco

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Korea Standard Time (Asia/Seoul) utilities invariant across device timezones.
 */
object KstClock {
    val ZONE: TimeZone = TimeZone.getTimeZone("Asia/Seoul")

    fun normalizeDateYmd(rawDate: String): String {
        val digits = rawDate.trim().replace(Regex("[^0-9]"), "")
        return if (digits.length == 8) {
            "${digits.substring(0, 4)}-${digits.substring(4, 6)}-${digits.substring(6, 8)}"
        } else rawDate.trim()
    }

    fun compactYmd(rawDate: String): String = normalizeDateYmd(rawDate).replace("-", "")

    fun todayYmd(nowMs: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = ZONE }.format(Date(nowMs))

    fun yearMonth(rawDate: String): String = normalizeDateYmd(rawDate).take(7)

    fun formatTimestamp(nowMs: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyy.MM.dd HH:mm:ss", Locale.KOREA).apply { timeZone = ZONE }.format(Date(nowMs))

    fun formatHms(nowMs: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("HH:mm:ss", Locale.KOREA).apply { timeZone = ZONE }.format(Date(nowMs))

    fun formatIsoKst(nowMs: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = ZONE }.format(Date(nowMs))

    fun parseYmdToKstMidnightMs(rawDate: String): Long? {
        val clean = normalizeDateYmd(rawDate)
        val m = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$").find(clean) ?: return null
        val y = m.groupValues[1].toIntOrNull() ?: return null
        val mo = (m.groupValues[2].toIntOrNull() ?: return null) - 1
        val d = m.groupValues[3].toIntOrNull() ?: return null
        if (mo !in 0..11 || d !in 1..31) return null
        val cal = Calendar.getInstance(ZONE).apply {
            isLenient = false
            set(y, mo, d, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return runCatching { cal.timeInMillis }.getOrNull()
    }

    fun isWeekendKst(rawDate: String): Boolean {
        val mid = parseYmdToKstMidnightMs(rawDate) ?: return false
        val cal = Calendar.getInstance(ZONE).apply { timeInMillis = mid }
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        return dow == Calendar.SATURDAY || dow == Calendar.SUNDAY
    }

    fun daysBetweenKst(targetYmd: String, nowMs: Long = System.currentTimeMillis()): Long? {
        val targetMid = parseYmdToKstMidnightMs(targetYmd) ?: return null
        val todayMid = parseYmdToKstMidnightMs(todayYmd(nowMs)) ?: return null
        return (targetMid - todayMid) / 86_400_000L
    }

    fun nextOpenWindowMs(openDay: Int = 23, openHour: Int = 9, openMinute: Int = 0, nowMs: Long = System.currentTimeMillis()): Long {
        val cal = Calendar.getInstance(ZONE).apply { timeInMillis = nowMs }
        val candidate = Calendar.getInstance(ZONE).apply {
            set(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), openDay.coerceIn(1, 28), openHour, openMinute, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (candidate.timeInMillis <= nowMs) {
            candidate.add(Calendar.MONTH, 1)
            candidate.set(Calendar.DAY_OF_MONTH, openDay.coerceIn(1, 28))
            candidate.set(Calendar.HOUR_OF_DAY, openHour)
            candidate.set(Calendar.MINUTE, openMinute)
            candidate.set(Calendar.SECOND, 0)
            candidate.set(Calendar.MILLISECOND, 0)
        }
        return candidate.timeInMillis
    }
}

/**
 * Enforces verified Dobong Facilities Management Corporation reservation rules across
 * immediate, dry-run, and background scheduled execution.
 */
object DobongBookingRuleGuard {

    data class ValidationResult(
        val valid: Boolean,
        val cId: String,
        val normalizedDate: String,
        val courtName: String,
        val startHour: Int,
        val endHour: Int,
        val warnings: List<String> = emptyList(),
        val blockReason: String = ""
    ) {
        val hours: Int get() = (endHour - startHour).coerceAtLeast(0)
    }

    fun validateTaskForExecution(
        rawCId: String,
        rawDate: String,
        rawCourtName: String,
        startHour: Int,
        endHour: Int,
        allowSameDay: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): ValidationResult {
        val cId = rawCId.trim().ifBlank { "05" }
        val fac = DobongFacilities.byId(cId)
        val normDate = KstClock.normalizeDateYmd(rawDate)
        val courtName = rawCourtName.trim()
        val warnings = mutableListOf<String>()

        if (normDate.isBlank()) {
            return ValidationResult(false, cId, normDate, courtName, startHour, endHour, warnings, "예약 날짜 누락")
        }
        val diffDays = KstClock.daysBetweenKst(normDate, nowMs)
            ?: return ValidationResult(false, cId, normDate, courtName, startHour, endHour, warnings, "잘못된 날짜 형식 ($rawDate)")
        if (diffDays < 0L) {
            return ValidationResult(false, cId, normDate, courtName, startHour, endHour, warnings, "지난 이용일($normDate) — 실행 차단")
        }
        if (!allowSameDay && diffDays == 0L) {
            return ValidationResult(false, cId, normDate, courtName, startHour, endHour, warnings, "도봉 시설은 당일 온라인 예약이 불가합니다 ($normDate)")
        }
        if (courtName.isBlank()) {
            return ValidationResult(false, cId, normDate, courtName, startHour, endHour, warnings, "코트/장소 미선택")
        }
        if (startHour < 6 || endHour > 22 || endHour <= startHour) {
            return ValidationResult(false, cId, normDate, courtName, startHour, endHour, warnings, "운영시간(06~22시) 외 시간대 (${startHour}시~${endHour}시)")
        }
        val span = endHour - startHour
        if (span > fac.maxHours) {
            return ValidationResult(false, cId, normDate, courtName, startHour, endHour, warnings, "1회 최대 연속 ${fac.maxHours}시간 초과 (${span}시간)")
        }
        val courtCatalog = DobongFacilities.courtByName(cId, courtName)
        val minHours = courtCatalog?.minHours ?: fac.minHoursDefault
        if (span < minHours) {
            return ValidationResult(false, cId, normDate, courtName, startHour, endHour, warnings, "${courtName}은(는) 최소 ${minHours}시간 이상 연속 예약해야 합니다")
        }

        // Darakwon indoor tennis specific rules
        if (cId == "05" && courtName.startsWith("실내코트")) {
            val isWeekend = KstClock.isWeekendKst(normDate)
            if (!isWeekend && 12 in startHour until endHour) {
                return ValidationResult(false, cId, normDate, courtName, startHour, endHour, warnings, "실내코트 평일 12:00~13:00은 클리닝타임으로 예약 불가합니다")
            }
            if (isWeekend && endHour > 21) {
                return ValidationResult(false, cId, normDate, courtName, startHour, endHour, warnings, "실내코트 주말은 21:00 마감입니다")
            }
        }
        if (cId == "05" && courtName == "다락원축구장") {
            warnings += "축구장은 팀 회원 전용일 수 있으며 최소 2시간 선택이 필요합니다."
        }
        return ValidationResult(true, cId, normDate, courtName, startHour, endHour, warnings, "")
    }
}

/**
 * Durable crash/force-kill journal persisted synchronously before network transmission starts.
 */
object ExecutionJournal {
    const val KEY_ACTIVE_JOURNAL_JSON = "key_active_exec_journal_json"

    interface JournalStore {
        fun getString(key: String): String?
        fun putStringCommit(key: String, value: String)
        fun removeCommit(key: String)
    }

    class PrefsJournalStore(private val prefs: SharedPreferences) : JournalStore {
        override fun getString(key: String): String? = prefs.getString(key, null)
        override fun putStringCommit(key: String, value: String) {
            prefs.edit().putString(key, value).commit()
        }
        override fun removeCommit(key: String) {
            prefs.edit().remove(key).commit()
        }
    }

    private val JOURNAL_LOCK = Any()

    fun beginRun(
        store: JournalStore,
        runId: String,
        source: String,
        tasksJson: String,
        isDryRun: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (isDryRun) return
        val input = runCatching { JSONArray(tasksJson) }.getOrNull() ?: JSONArray()
        val summaryItems = JSONArray()
        for (i in 0 until input.length()) {
            val t = input.optJSONObject(i) ?: continue
            summaryItems.put(JSONObject().apply {
                put("id", t.optString("id", ""))
                put("accountId", t.optString("accountId", ""))
                put("userId", t.optString("userId", ""))
                put("name", t.optString("name", ""))
                put("cId", t.optString("cId", "05"))
                put("date", t.optString("date", ""))
                put("court", t.optString("court", ""))
                put("startHour", t.optInt("startHour", 6))
                put("endHour", t.optInt("endHour", 8))
            })
        }
        val payload = JSONObject().apply {
            put("runId", runId)
            put("source", source)
            put("phase", "RUNNING")
            put("startedAtMs", nowMs)
            put("startedAt", KstClock.formatTimestamp(nowMs))
            put("items", summaryItems)
        }.toString()
        synchronized(JOURNAL_LOCK) {
            store.putStringCommit(KEY_ACTIVE_JOURNAL_JSON, payload)
        }
    }

    fun updatePhase(store: JournalStore, runId: String, phase: String, nowMs: Long = System.currentTimeMillis()) {
        synchronized(JOURNAL_LOCK) {
            val raw = store.getString(KEY_ACTIVE_JOURNAL_JSON) ?: return
            val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return
            if (obj.optString("runId", "") != runId) return
            obj.put("phase", phase)
            obj.put("updatedAtMs", nowMs)
            store.putStringCommit(KEY_ACTIVE_JOURNAL_JSON, obj.toString())
        }
    }

    fun finishRun(store: JournalStore, runId: String) {
        synchronized(JOURNAL_LOCK) {
            val raw = store.getString(KEY_ACTIVE_JOURNAL_JSON) ?: return
            val obj = runCatching { JSONObject(raw) }.getOrNull()
            if (obj == null || obj.optString("runId", "") == runId) {
                store.removeCommit(KEY_ACTIVE_JOURNAL_JSON)
            }
        }
    }

    fun consumeInterruptedRecoveryReport(store: JournalStore, nowMs: Long = System.currentTimeMillis()): String? {
        synchronized(JOURNAL_LOCK) {
            val raw = store.getString(KEY_ACTIVE_JOURNAL_JSON) ?: return null
            store.removeCommit(KEY_ACTIVE_JOURNAL_JSON)
            val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null
            val items = obj.optJSONArray("items") ?: JSONArray()
            if (items.length() == 0) return null

            val reportItems = JSONArray()
            for (i in 0 until items.length()) {
                val it = items.optJSONObject(i) ?: continue
                val sh = it.optInt("startHour", 6)
                val eh = it.optInt("endHour", 8)
                reportItems.put(JSONObject().apply {
                    put("id", it.optString("id", ""))
                    put("accountId", it.optString("accountId", ""))
                    put("userId", it.optString("userId", ""))
                    put("name", it.optString("name", ""))
                    put("cId", it.optString("cId", "05"))
                    put("date", it.optString("date", ""))
                    put("court", it.optString("court", ""))
                    put("timeLabel", "%02d:00~%02d:00".format(sh, eh))
                    put("status", "RECOVERY_NEEDED")
                    put("serverVerified", "RECOVERY_NEEDED")
                    put("executionState", "RECOVERY_NEEDED")
                    put("responseMsg", "실행 도중 앱 종료 감지 — 중복 예약을 막기 위해 자동 재전송하지 않았습니다. 마이페이지 확인 필요")
                })
            }
            return JSONObject().apply {
                put("runId", obj.optString("runId", ""))
                put("source", obj.optString("source", ""))
                put("isDryRun", false)
                put("needsRecovery", true)
                put("recoveredFromCrash", true)
                put("executedAt", obj.optString("startedAt", ""))
                put("formattedTime", KstClock.formatTimestamp(nowMs))
                put("totalTargets", reportItems.length())
                put("successCount", 0)
                put("failCount", reportItems.length())
                put("confirmedCount", 0)
                put("recoveredCount", 0)
                put("unconfirmedCount", 0)
                put("error", "이전 실전 실행(${obj.optString("startedAt", "직전")}) 중 프로세스가 종료되었습니다. 마이페이지 예약 내역을 먼저 확인하세요.")
                put("items", reportItems)
            }.toString()
        }
    }
}

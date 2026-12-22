package com.dobong.teco

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DobongRuleGuardAndJournalTest {

    private class MemJournalStore : ExecutionJournal.JournalStore {
        private val map = mutableMapOf<String, String>()
        override fun getString(key: String): String? = map[key]
        override fun putStringCommit(key: String, value: String) { map[key] = value }
        override fun removeCommit(key: String) { map.remove(key) }
    }

    @Test
    fun enforcesDobongBookingRules() {
        val nowMs = KstClock.parseYmdToKstMidnightMs("2026-12-23")!! + 1_000L

        // Past and same-day blocked
        assertFalse(DobongBookingRuleGuard.validateTaskForExecution("05", "2026-12-22", "실외코트4", 19, 21, nowMs = nowMs).valid)
        assertFalse(DobongBookingRuleGuard.validateTaskForExecution("05", "2026-12-23", "실외코트4", 19, 21, nowMs = nowMs).valid)

        // Indoor weekday cleaning time 12:00~13:00 blocked (2026-12-24 is Thursday)
        assertFalse(DobongBookingRuleGuard.validateTaskForExecution("05", "2026-12-24", "실내코트1", 12, 13, nowMs = nowMs).valid)
        assertTrue(DobongBookingRuleGuard.validateTaskForExecution("05", "2026-12-24", "실외코트4", 12, 13, nowMs = nowMs).valid)

        // Indoor weekend 21:00 close (2026-12-26 is Saturday)
        assertFalse(DobongBookingRuleGuard.validateTaskForExecution("05", "2026-12-26", "실내코트2", 20, 22, nowMs = nowMs).valid)
        assertTrue(DobongBookingRuleGuard.validateTaskForExecution("05", "2026-12-26", "실내코트2", 19, 21, nowMs = nowMs).valid)

        // Max 4h contiguous
        assertFalse(DobongBookingRuleGuard.validateTaskForExecution("05", "2026-12-24", "실외코트4", 14, 19, nowMs = nowMs).valid)
        assertTrue(DobongBookingRuleGuard.validateTaskForExecution("05", "2026-12-24", "실외코트4", 14, 18, nowMs = nowMs).valid)

        // Soccer min 2h, c_id=02 min 2h, c_id=12 min 3h
        assertFalse(DobongBookingRuleGuard.validateTaskForExecution("05", "2026-12-24", "다락원축구장", 18, 19, nowMs = nowMs).valid)
        assertTrue(DobongBookingRuleGuard.validateTaskForExecution("05", "2026-12-24", "다락원축구장", 18, 20, nowMs = nowMs).valid)
        assertFalse(DobongBookingRuleGuard.validateTaskForExecution("02", "2026-12-24", "실내체육관", 10, 11, nowMs = nowMs).valid)
        assertFalse(DobongBookingRuleGuard.validateTaskForExecution("12", "2026-12-24", "체육관", 10, 12, nowMs = nowMs).valid)
        assertTrue(DobongBookingRuleGuard.validateTaskForExecution("12", "2026-12-24", "체육관", 10, 13, nowMs = nowMs).valid)
    }

    @Test
    fun executionJournalSkipsDryRunAndRecoversLiveCrash() {
        val store = MemJournalStore()
        val tasks = """[{"id":"t1","accountId":"acc1","cId":"05","date":"2026-12-30","court":"실외코트4","startHour":19,"endHour":21}]"""

        ExecutionJournal.beginRun(store, "dry1", "FOREGROUND", tasks, isDryRun = true)
        assertNull(ExecutionJournal.consumeInterruptedRecoveryReport(store))

        ExecutionJournal.beginRun(store, "live1", "BACKGROUND", tasks, isDryRun = false)
        val raw = ExecutionJournal.consumeInterruptedRecoveryReport(store)
        assertNotNull(raw)
        val obj = JSONObject(raw!!)
        assertTrue(obj.getBoolean("needsRecovery"))
        assertEquals("RECOVERY_NEEDED", obj.getJSONArray("items").getJSONObject(0).getString("status"))
        // Consumed once
        assertNull(ExecutionJournal.consumeInterruptedRecoveryReport(store))
    }
}

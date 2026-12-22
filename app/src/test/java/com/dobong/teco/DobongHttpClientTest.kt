package com.dobong.teco

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DobongHttpClientTest {

    @Test
    fun loginAndVerifySessionIntegrityAndMemberFields() {
        LocalTestHttpServer().use { srv ->
            val client = DobongHttpClient()
            val ep = srv.endpointConfig()

            val bad = client.login(ep, "tester", "wrong")
            assertFalse(bad.success)
            assertTrue("expected server alert message, got: ${bad.message}", bad.message.contains("확인하시기"))

            val ok = client.login(ep, "tester", "pass1234")
            assertTrue(ok.success)
            assertEquals(srv.validPhpSessId, ok.phpsessid)
            assertEquals("23", ok.openStartDay)
            assertEquals("tester", ok.memberFields["member_id"])
            assertEquals("M00123", ok.memberFields["member_code"])
        }
    }

    @Test
    fun calibrateClockReadsHttpsDateHeader() {
        LocalTestHttpServer().use { srv ->
            val client = DobongHttpClient()
            val ping = client.calibrateServerClock(srv.endpointConfig(), samples = 2)
            assertTrue(ping.success)
            assertTrue(ping.serverDateEpochMs > 0L)
            assertTrue(ping.rttMs >= 1L)
        }
    }

    @Test
    fun fetchCalendarAndBomStrippedSlotParsing() {
        LocalTestHttpServer().use { srv ->
            val client = DobongHttpClient()
            val ep = srv.endpointConfig()

            val cal = client.fetchCalendarState(ep, "05", "2026-12")
            assertTrue(cal.success)
            assertEquals("202612230900", cal.rentStart)
            assertEquals(1, cal.days.size)

            val slots = client.fetchDaySlotAvailability(ep, "05", "2026-12-30")
            assertTrue(slots.success)
            assertEquals(128, slots.totalCount)
            val indoor1 = slots.courts["실내코트1"]!!
            assertTrue(indoor1.slots[12]!!.isCleaning)
            assertFalse(indoor1.slots[12]!!.available)
            assertFalse(indoor1.slots[19]!!.available)

            val indoor2 = slots.courts["실내코트2"]!!
            assertTrue(indoor2.slots[19]!!.available)
            assertEquals(12500, indoor2.slots[19]!!.unitPrice)

            // Match prioritizes court order
            val matched = client.matchSlots(slots, listOf("실내코트1", "실내코트2"), 19, 21)
            assertNotNull(matched)
            assertEquals("실내코트2", matched!!.court.name)
            assertEquals(25000, matched.totalPriceWon)

            assertNull(client.matchSlots(slots, listOf("실내코트1"), 19, 21))
        }
    }

    @Test
    fun sendReservationDryRunSkipsPostAndLiveHandlesRstateCodes() {
        LocalTestHttpServer().use { srv ->
            val client = DobongHttpClient()
            val ep = srv.endpointConfig()
            val slots = client.fetchDaySlotAvailability(ep, "05", "2026-12-30")
            val match = client.matchSlots(slots, listOf("실외코트4"), 19, 21)!!

            // DRY-RUN never sends POST
            val dry = client.sendReservation(ep, "05", "2026-12-30", slots, match, mapOf("member_id" to "tester"), srv.validPhpSessId, isDryRun = true)
            assertTrue(dry.success)
            assertTrue(dry.isDryRun)
            assertEquals(0, srv.procHitCount.get())

            // rstate == 4444 -> final success with exact #in_join fields
            srv.procResponsesQueue = mutableListOf("""{"rstate":"4444"}""")
            val liveOk = client.sendReservation(ep, "05", "2026-12-30", slots, match, mapOf("member_id" to "tester", "member_code" to "M00123"), srv.validPhpSessId, isDryRun = false)
            assertTrue(liveOk.success)
            assertEquals("4444", liveOk.rstate)
            val sentBody = srv.receivedProcBodies.last()
            assertTrue(sentBody.contains("select_cnt=128"))
            assertTrue(sentBody.contains("select_cnt_02203901=48"))
            assertTrue(sentBody.contains("r_place_code=022"))
            assertTrue(sentBody.contains("r_event_code=039"))
            assertTrue(sentBody.contains("sports_stime_02203901_1=19"))
            assertTrue(sentBody.contains("ct_chk%5B%5D=0%2C02203901"))

            // rstate == 4 -> MUST NOT be treated as final success!
            srv.procHitCount.set(0)
            srv.procResponsesQueue = mutableListOf("""{"rstate":"4","rent_no":"R999"}""")
            val step2 = client.sendReservation(ep, "05", "2026-12-30", slots, match, emptyMap(), srv.validPhpSessId, isDryRun = false)
            assertFalse(step2.success)
            assertTrue(step2.isStep2Required)
            assertEquals("R999", step2.rentNo)

            // rstate == 1 -> session expired
            srv.procHitCount.set(0)
            srv.procResponsesQueue = mutableListOf("""{"rstate":"1"}""")
            val exp = client.sendReservation(ep, "05", "2026-12-30", slots, match, emptyMap(), srv.validPhpSessId, isDryRun = false)
            assertFalse(exp.success)
            assertTrue(exp.isSessionExpired)

            // rstate == 2 -> monthly quota
            srv.procHitCount.set(0)
            srv.procResponsesQueue = mutableListOf("""{"rstate":"2"}""")
            val quota = client.sendReservation(ep, "05", "2026-12-30", slots, match, emptyMap(), srv.validPhpSessId, isDryRun = false)
            assertFalse(quota.success)
            assertTrue(quota.isQuotaExhausted)

            // rstate == 3 -> transient retryable
            srv.procHitCount.set(0)
            srv.procResponsesQueue = mutableListOf("""{"rstate":"3"}""")
            val transient = client.sendReservation(ep, "05", "2026-12-30", slots, match, emptyMap(), srv.validPhpSessId, isDryRun = false)
            assertFalse(transient.success)
            assertTrue(transient.isTransientRetry)
        }
    }

    @Test
    fun fetchReservationsAndVerifyBookingOnServer() {
        LocalTestHttpServer().use { srv ->
            val client = DobongHttpClient()
            val ep = srv.endpointConfig()

            val res = client.fetchReservations(ep, srv.validPhpSessId)
            assertTrue(res.success)
            assertEquals(1, res.items.size)
            assertEquals("R202612300001", res.items[0].receiptNo)
            assertEquals("결제대기", res.items[0].status)

            val vr = client.verifyBookingOnServer(ep, srv.validPhpSessId, "2026-12-30", "실외코트4", 19, 21)
            assertEquals("CONFIRMED", vr.state)
            assertEquals("R202612300001", vr.receiptNo)

            srv.includeBookedRowInMypage = false
            val notFound = client.verifyBookingOnServer(ep, srv.validPhpSessId, "2026-12-30", "실외코트4", 19, 21)
            assertEquals("NOT_FOUND", notFound.state)
        }
    }
}

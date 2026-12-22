package com.dobong.teco

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class ParallelAgentCoordinatorTest {

    private class MemoryVaultStore : VaultStore {
        private val map = mutableMapOf<String, String>()
        override fun getString(key: String): String? = map[key]
        override fun putString(key: String, value: String) { map[key] = value }
        override fun remove(key: String) { map.remove(key) }
        override fun keys(): Set<String> = map.keys.toSet()
    }

    private class TestCipher : SecretCipher {
        override fun encrypt(plainText: String): String =
            "test:" + Base64.getEncoder().encodeToString(plainText.toByteArray(Charsets.UTF_8))
        override fun decrypt(cipherPayload: String): String =
            String(Base64.getDecoder().decode(cipherPayload.removePrefix("test:")), Charsets.UTF_8)
    }

    private fun makeVaultWithUser(srv: LocalTestHttpServer, withSession: Boolean = true): CredentialVault {
        val vault = CredentialVault(MemoryVaultStore(), TestCipher())
        vault.saveCredentials(
            accountId = "acc1",
            userId = "tester",
            userPw = "pass1234",
            phpsessid = if (withSession) srv.validPhpSessId else "",
            memberFieldsJson = """{"member_id":"tester","member_code":"M00123"}"""
        )
        return vault
    }

    @Test
    fun swarmTransientRetryAndAutoReloginThenConfirm() {
        LocalTestHttpServer().use { srv ->
            srv.bookedCourt = "실외코트4"
            srv.procResponsesQueue = mutableListOf(
                """{"rstate":"1"}""", // triggers auto re-login
                """{"rstate":"3"}""", // transient retry
                """{"rstate":"4444"}"""
            )
            val vault = makeVaultWithUser(srv, withSession = true)
            val runner = ReservationBatchRunner(DobongHttpClient(), vault, sleeper = {})
            val tasks = JSONArray().put(
                JSONObject().apply {
                    put("id", "t1")
                    put("accountId", "acc1")
                    put("userId", "tester")
                    put("name", "본인")
                    put("cId", "05")
                    put("date", "2026-12-30")
                    put("court", "실외코트4")
                    put("startHour", 19)
                    put("endHour", 21)
                    put("fallbackPolicy", ParallelAgentCoordinator.FALLBACK_STRICT_ONLY)
                }
            ).toString()

            val out = runner.runBatch(tasks, retryCount = 4, initialEndpoints = srv.endpointConfig(), agentConfig = AgentSwarmConfig(agentCount = 1), isDryRun = false)
            assertEquals(1, out.successCount)
            assertEquals(1, out.confirmedCount)
            assertTrue(srv.loginHitCount.get() >= 1)
            val report = JSONObject(out.reportJson)
            assertEquals("CONFIRMED", report.getJSONArray("items").getJSONObject(0).getString("serverVerified"))
        }
    }

    @Test
    fun swarmStep2StopsImmediatelyAndFallbackSelectsIndoor2() {
        LocalTestHttpServer().use { srv ->
            // Test fallback from closed 실내코트1 to open 실내코트2 in DRY_RUN
            val vault = makeVaultWithUser(srv, withSession = true)
            val runner = ReservationBatchRunner(DobongHttpClient(), vault, sleeper = {})
            val dryTasks = JSONArray().put(
                JSONObject().apply {
                    put("id", "t_fb")
                    put("accountId", "acc1")
                    put("cId", "05")
                    put("date", "2026-12-30")
                    put("court", "실내코트1")
                    put("startHour", 19)
                    put("endHour", 21)
                    put("fallbackPolicy", ParallelAgentCoordinator.FALLBACK_SAME_TIME_OTHER_COURT)
                }
            ).toString()
            val dryOut = runner.runBatch(dryTasks, retryCount = 2, initialEndpoints = srv.endpointConfig(), isDryRun = true)
            assertEquals(1, dryOut.successCount)
            assertEquals(0, srv.procHitCount.get())
            val dryItem = JSONObject(dryOut.reportJson).getJSONArray("items").getJSONObject(0)
            assertTrue(dryItem.getString("matchedLabel").contains("실내코트2"))

            // Step-2 (rstate=4) must stop immediately without blind retry
            srv.procHitCount.set(0)
            srv.procResponsesQueue = mutableListOf("""{"rstate":"4","rent_no":"R77"}""")
            val step2Out = runner.runBatch(dryTasks, retryCount = 5, initialEndpoints = srv.endpointConfig(), isDryRun = false)
            assertEquals(0, step2Out.successCount)
            assertEquals(1, srv.procHitCount.get())
            assertEquals("STEP2_REQUIRED", JSONObject(step2Out.reportJson).getJSONArray("items").getJSONObject(0).getString("serverVerified"))
        }
    }

    @Test
    fun preWarmDetectsMonthlyQuotaWarning() {
        LocalTestHttpServer().use { srv ->
            val vault = makeVaultWithUser(srv, withSession = true)
            val runner = ReservationBatchRunner(DobongHttpClient(), vault, sleeper = {})
            // 1 active booking on server + 4 tasks in same month = 5 > 4
            val arr = JSONArray()
            for (i in 1..4) {
                arr.put(JSONObject().apply {
                    put("id", "q$i")
                    put("accountId", "acc1")
                    put("userId", "tester")
                    put("name", "본인")
                    put("cId", "05")
                    put("date", "2026-12-${24 + i}")
                })
            }
            val summary = runner.preWarmSessionsAndSync(arr.toString(), "[]", srv.endpointConfig())
            assertEquals(1, summary.totalAccounts)
            assertEquals(1, summary.conflictWarnings.size)
            assertTrue(summary.conflictWarnings[0].message.contains("월 4회"))
        }
    }
}

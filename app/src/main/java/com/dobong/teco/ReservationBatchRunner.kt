package com.dobong.teco

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class PreWarmConflictWarning(
    val accountId: String,
    val userId: String,
    val name: String,
    val yearMonth: String,
    val existingCount: Int,
    val requestedCount: Int,
    val message: String
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("accountId", accountId)
        put("userId", userId)
        put("name", name)
        put("yearMonth", yearMonth)
        put("existingCount", existingCount)
        put("requestedCount", requestedCount)
        put("message", message)
    }
}

data class PreWarmSyncSummary(
    val updatedEndpoints: ServerEndpointConfig,
    val syncedAtEpochMs: Long,
    val totalAccounts: Int,
    val targetCount: Int,
    val validCount: Int,
    val refreshedCount: Int,
    val expiredCount: Int,
    val decryptErrorCount: Int,
    val networkErrorCount: Int,
    val missingCount: Int,
    val items: List<PreWarmSessionOutcome>,
    val conflictWarnings: List<PreWarmConflictWarning>
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("syncedAtEpochMs", syncedAtEpochMs)
        put("totalAccounts", totalAccounts)
        put("targetCount", targetCount)
        put("validCount", validCount)
        put("refreshedCount", refreshedCount)
        put("expiredCount", expiredCount)
        put("decryptErrorCount", decryptErrorCount)
        put("networkErrorCount", networkErrorCount)
        put("missingCount", missingCount)
        put("items", JSONArray().apply { items.forEach { put(it.toJson()) } })
        put("conflictWarnings", JSONArray().apply { conflictWarnings.forEach { put(it.toJson()) } })
    }
}

class ReservationBatchRunner(
    private val httpClient: DobongHttpClient,
    private val vault: CredentialVault,
    private val sleeper: (Long) -> Unit = DEFAULT_BATCH_SLEEPER,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    data class BatchRunOutput(
        val reportJson: String,
        val updatedEndpoints: ServerEndpointConfig,
        val totalTargets: Int,
        val successCount: Int,
        val failCount: Int,
        val confirmedCount: Int = 0,
        val unconfirmedCount: Int = 0
    )

    private val coordinator = ParallelAgentCoordinator(httpClient, vault, sleeper, clock)

    fun runBatch(
        tasksJson: String,
        retryCount: Int,
        initialEndpoints: ServerEndpointConfig,
        agentConfig: AgentSwarmConfig = AgentSwarmConfig(),
        isDryRun: Boolean = true,
        cancelFlag: AtomicBoolean = AtomicBoolean(false),
        onProgress: (AgentSwarmSnapshot) -> Unit = {}
    ): BatchRunOutput = coordinator.execute(
        tasksJson = tasksJson,
        retryCount = retryCount,
        endpoints = initialEndpoints,
        rawConfig = agentConfig,
        isDryRun = isDryRun,
        cancelFlag = cancelFlag,
        onProgress = onProgress
    )

    fun preWarmSessionsAndSync(
        tasksJson: String,
        allAccountsJson: String = "[]",
        initialEndpoints: ServerEndpointConfig,
        syncReservations: Boolean = true,
        timeoutSeconds: Long = 14L
    ): PreWarmSyncSummary {
        httpClient.warmUpConnection(initialEndpoints)
        val tasksArr = runCatching { JSONArray(tasksJson) }.getOrNull() ?: JSONArray()
        val accountsArr = runCatching { JSONArray(allAccountsJson) }.getOrNull() ?: JSONArray()

        data class Candidate(val accountId: String, val userId: String, val name: String, var isTarget: Boolean)
        val map = linkedMapOf<String, Candidate>()
        for (i in 0 until tasksArr.length()) {
            val t = tasksArr.optJSONObject(i) ?: continue
            val aid = t.optString("accountId", "")
            if (aid.isBlank()) continue
            val key = CredentialVault.normalizeAccountId(aid)
            map[key] = Candidate(aid, t.optString("userId", ""), t.optString("name", ""), true)
        }
        for (i in 0 until accountsArr.length()) {
            val a = accountsArr.optJSONObject(i) ?: continue
            val aid = a.optString("id", "")
            if (aid.isBlank()) continue
            val key = CredentialVault.normalizeAccountId(aid)
            val prev = map[key]
            if (prev == null) {
                map[key] = Candidate(aid, a.optString("userId", ""), a.optString("name", ""), false)
            } else if (prev.userId.isBlank()) {
                map[key] = prev.copy(userId = a.optString("userId", ""), name = prev.name.ifBlank { a.optString("name", "") })
            }
        }

        val candidates = map.values.toList()
        val nowMs = clock()
        val outcomes = if (candidates.isEmpty()) {
            emptyList()
        } else {
            val pool = Executors.newFixedThreadPool(candidates.size.coerceIn(1, 6))
            try {
                val futures = pool.invokeAll(
                    candidates.map { c ->
                        Callable {
                            httpClient.verifyRefreshAndSyncSession(
                                endpoints = initialEndpoints,
                                vault = vault,
                                accountId = c.accountId,
                                fallbackUserId = c.userId,
                                displayName = c.name,
                                isTarget = c.isTarget,
                                nowMs = nowMs,
                                syncReservations = syncReservations
                            )
                        }
                    },
                    timeoutSeconds.coerceAtLeast(3L),
                    TimeUnit.SECONDS
                )
                candidates.mapIndexed { idx, c ->
                    runCatching { futures[idx].get() }.getOrElse { ex ->
                        PreWarmSessionOutcome(c.accountId, c.userId, c.name, c.isTarget, "NETWORK_ERROR", ex.message ?: "사전 점검 시간 초과")
                    }
                }
            } finally {
                pool.shutdownNow()
            }
        }

        // Check monthly 4-booking quota conflicts per account
        val warnings = mutableListOf<PreWarmConflictWarning>()
        val targetCountByAccMonth = mutableMapOf<Pair<String, String>, Int>()
        for (i in 0 until tasksArr.length()) {
            val t = tasksArr.optJSONObject(i) ?: continue
            val aid = CredentialVault.normalizeAccountId(t.optString("accountId", ""))
            val ym = KstClock.yearMonth(t.optString("date", ""))
            if (aid.isNotBlank() && ym.length == 7) {
                targetCountByAccMonth[aid to ym] = (targetCountByAccMonth[aid to ym] ?: 0) + 1
            }
        }
        outcomes.forEach { o ->
            val keyAid = CredentialVault.normalizeAccountId(o.accountId)
            targetCountByAccMonth.filterKeys { it.first == keyAid }.forEach { (pair, reqCnt) ->
                val total = o.activeMonthBookings + reqCnt
                if (total > 4) {
                    warnings += PreWarmConflictWarning(
                        accountId = o.accountId,
                        userId = o.userId,
                        name = o.name,
                        yearMonth = pair.second,
                        existingCount = o.activeMonthBookings,
                        requestedCount = reqCnt,
                        message = "${o.name.ifBlank { o.userId }}: ${pair.second} 기존 ${o.activeMonthBookings}건 + 작업 ${reqCnt}건 = ${total}건 (월 4회 한도 초과 주의)"
                    )
                }
            }
        }

        return PreWarmSyncSummary(
            updatedEndpoints = initialEndpoints,
            syncedAtEpochMs = nowMs,
            totalAccounts = outcomes.size,
            targetCount = outcomes.count { it.isTarget },
            validCount = outcomes.count { it.status == "VALID" },
            refreshedCount = outcomes.count { it.status == "REFRESHED" },
            expiredCount = outcomes.count { it.status == "EXPIRED" },
            decryptErrorCount = outcomes.count { it.status == "DECRYPT_ERROR" },
            networkErrorCount = outcomes.count { it.status == "NETWORK_ERROR" },
            missingCount = outcomes.count { it.status == "MISSING" },
            items = outcomes,
            conflictWarnings = warnings
        )
    }
}

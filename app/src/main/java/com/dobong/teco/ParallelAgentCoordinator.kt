package com.dobong.teco

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal val DEFAULT_BATCH_SLEEPER: (Long) -> Unit = { ms -> Thread.sleep(ms) }

data class AgentSwarmConfig(
    val agentCount: Int = 1,
    val staggerMs: Long = 40L,
    val enableScout: Boolean = true,
    val retryIntervalMs: Long = 450L,
    val watchIntervalSec: Int = 20,
    val useDiscount: Boolean = false
) {
    fun normalized(): AgentSwarmConfig = copy(
        agentCount = agentCount.coerceIn(1, 4),
        staggerMs = staggerMs.coerceIn(0L, 250L),
        retryIntervalMs = retryIntervalMs.coerceIn(150L, 3_000L),
        watchIntervalSec = watchIntervalSec.coerceIn(5, 120)
    )

    fun toJson(): JSONObject = JSONObject().apply {
        val n = normalized()
        put("agentCount", n.agentCount)
        put("staggerMs", n.staggerMs)
        put("enableScout", n.enableScout)
        put("retryIntervalMs", n.retryIntervalMs)
        put("watchIntervalSec", n.watchIntervalSec)
        put("useDiscount", n.useDiscount)
    }

    companion object {
        fun fromJson(raw: String?): AgentSwarmConfig {
            if (raw.isNullOrBlank()) return AgentSwarmConfig()
            val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return AgentSwarmConfig()
            return AgentSwarmConfig(
                agentCount = obj.optInt("agentCount", 1),
                staggerMs = obj.optLong("staggerMs", 40L),
                enableScout = obj.optBoolean("enableScout", true),
                retryIntervalMs = obj.optLong("retryIntervalMs", 450L),
                watchIntervalSec = obj.optInt("watchIntervalSec", 20),
                useDiscount = obj.optBoolean("useDiscount", false)
            ).normalized()
        }
    }
}

data class AgentWorkerSnapshot(
    val agentId: String,
    val role: String,
    val accountName: String,
    val court: String,
    val timeSlot: String,
    val status: String, // WAITING | SCOUTING | STRIKING | VERIFYING | WON | STOPPED | FAILED
    val message: String,
    val latencyMs: Long = 0L,
    val staggerMs: Long = 0L,
    val attempts: Int = 0
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("agentId", agentId)
        put("role", role)
        put("accountName", accountName)
        put("court", court)
        put("timeSlot", timeSlot)
        put("status", status)
        put("message", message)
        put("latencyMs", latencyMs)
        put("staggerMs", staggerMs)
        put("attempts", attempts)
    }
}

data class AgentSwarmSnapshot(
    val phase: String,
    val activeWorkers: Int,
    val completedTasks: Int,
    val totalTasks: Int,
    val agentCount: Int,
    val workers: List<AgentWorkerSnapshot>
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("phase", phase)
        put("activeWorkers", activeWorkers)
        put("completedTasks", completedTasks)
        put("totalTasks", totalTasks)
        put("agentCount", agentCount)
        put("workers", JSONArray().apply { workers.forEach { put(it.toJson()) } })
    }
}

/**
 * Coordinates Scout (shared live availability fetch), staggered Strikers (atomic winner gate),
 * and Verifier (/mypage/rlist.php post-booking check) for Dobong reservations.
 */
internal class ParallelAgentCoordinator(
    private val httpClient: DobongHttpClient,
    private val vault: CredentialVault,
    private val sleeper: (Long) -> Unit = DEFAULT_BATCH_SLEEPER,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {

    class TaskState(
        val id: String,
        val accountId: String,
        val userId: String,
        val name: String,
        val cId: String,
        val date: String,
        val mode: String, // open_snipe | watch
        val primaryCourt: String,
        val fallbackCourts: List<String>,
        val allowAnyIndoor: Boolean,
        val allowAnyOutdoor: Boolean,
        val startHour: Int,
        val endHour: Int,
        val altRanges: List<Pair<Int, Int>>,
        val fallbackPolicy: String,
        val blocked: Boolean = false,
        val blockedReason: String = "",
        val needsRecovery: Boolean = false,
        val recoveryReason: String = "",
        val winnerClaimed: AtomicBoolean = AtomicBoolean(false),
        val attempts: AtomicInteger = AtomicInteger(0),
        @Volatile var completed: Boolean = false,
        @Volatile var succeeded: Boolean = false,
        @Volatile var permanentStop: Boolean = false,
        @Volatile var matchedLabel: String = "",
        @Volatile var totalPriceWon: Int = 0,
        @Volatile var receiptNo: String = "",
        @Volatile var serverVerified: String = "NONE",
        @Volatile var winningAgent: String = "",
        @Volatile var lastResult: ReservationSendResult? = null
    ) {
        fun candidateCourts(): List<String> {
            val out = LinkedHashSet<String>()
            if (primaryCourt.isNotBlank()) out.add(primaryCourt)
            when (fallbackPolicy) {
                FALLBACK_STRICT_ONLY -> Unit
                FALLBACK_CUSTOM -> out.addAll(fallbackCourts)
                FALLBACK_ANY_INDOOR -> {
                    out.addAll(fallbackCourts)
                    DobongFacilities.byId(cId).courts.filter { it.group == "indoor" }.forEach { out.add(it.name) }
                }
                FALLBACK_ANY_OUTDOOR -> {
                    out.addAll(fallbackCourts)
                    DobongFacilities.byId(cId).courts.filter { it.group == "outdoor" }.forEach { out.add(it.name) }
                }
                else -> { // SAME_TIME_OTHER_COURT
                    out.addAll(fallbackCourts)
                    val targetGroup = DobongFacilities.courtByName(cId, primaryCourt)?.group
                    if (allowAnyIndoor || targetGroup == "indoor") {
                        DobongFacilities.byId(cId).courts.filter { it.group == "indoor" }.forEach { out.add(it.name) }
                    }
                    if (allowAnyOutdoor || targetGroup == "outdoor") {
                        DobongFacilities.byId(cId).courts.filter { it.group == "outdoor" }.forEach { out.add(it.name) }
                    }
                }
            }
            if (fallbackPolicy != FALLBACK_STRICT_ONLY) {
                if (allowAnyIndoor) DobongFacilities.byId(cId).courts.filter { it.group == "indoor" }.forEach { out.add(it.name) }
                if (allowAnyOutdoor) DobongFacilities.byId(cId).courts.filter { it.group == "outdoor" }.forEach { out.add(it.name) }
            }
            return out.toList()
        }

        fun candidateRanges(): List<Pair<Int, Int>> = buildList {
            add(startHour to endHour)
            altRanges.forEach { if (it != (startHour to endHour)) add(it) }
        }
    }

    fun execute(
        tasksJson: String,
        retryCount: Int,
        endpoints: ServerEndpointConfig,
        rawConfig: AgentSwarmConfig,
        isDryRun: Boolean,
        cancelFlag: AtomicBoolean = AtomicBoolean(false),
        onProgress: (AgentSwarmSnapshot) -> Unit = {}
    ): ReservationBatchRunner.BatchRunOutput {
        val config = rawConfig.normalized()
        val arr = runCatching { JSONArray(tasksJson) }.getOrNull() ?: JSONArray()
        val maxAttempts = retryCount.coerceIn(1, 20)
        val nowMs = clock()
        val nowFmt = KstClock.formatTimestamp(nowMs)

        val states = mutableListOf<TaskState>()
        val seenAccountDateSlots = mutableSetOf<String>()

        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            val id = t.optString("id", "task_$i")
            val accId = t.optString("accountId", "").ifBlank { "default" }
            val uid = t.optString("userId", "")
            val name = t.optString("name", uid.ifBlank { accId })
            val cId = t.optString("cId", "05").ifBlank { "05" }
            val dateRaw = t.optString("date", "")
            val mode = t.optString("mode", "open_snipe").ifBlank { "open_snipe" }
            val court = t.optString("court", "실내코트1").ifBlank { "실내코트1" }
            val sh = t.optInt("startHour", 6)
            val eh = t.optInt("endHour", (sh + 2).coerceAtMost(22))
            val allowIndoor = t.optBoolean("allowAnyIndoor", false)
            val allowOutdoor = t.optBoolean("allowAnyOutdoor", false)
            val fbPolicy = t.optString("fallbackPolicy", FALLBACK_SAME_TIME_OTHER_COURT)
            val fbCourts = buildList {
                val fb = t.optJSONArray("fallbackCourts")
                if (fb != null) {
                    for (k in 0 until fb.length()) {
                        val s = fb.optString(k, "").trim()
                        if (s.isNotBlank()) add(s)
                    }
                }
            }
            val altRanges = buildList {
                val ar = t.optJSONArray("altRanges")
                if (ar != null) {
                    for (k in 0 until minOf(ar.length(), 4)) {
                        val o = ar.optJSONObject(k) ?: continue
                        val ash = o.optInt("startHour", -1)
                        val aeh = o.optInt("endHour", -1)
                        if (ash in 6..21 && aeh in (ash + 1)..22 && (aeh - ash) <= 4) add(ash to aeh)
                    }
                }
            }

            val rule = DobongBookingRuleGuard.validateTaskForExecution(cId, dateRaw, court, sh, eh, nowMs = nowMs)
            val vaultStatus = runCatching { vault.getStatus(accId) }.getOrNull()

            var blocked = false
            var blockedReason = ""
            var needsRecovery = false
            var recoveryReason = ""

            if (vaultStatus != null && vaultStatus.decryptError) {
                needsRecovery = true
                recoveryReason = vaultStatus.decryptErrorDetail.ifBlank { "Vault 복호화 실패 — 재로그인 필요" }
            } else if (!rule.valid) {
                blocked = true
                blockedReason = rule.blockReason
            } else {
                val dupKey = "${CredentialVault.normalizeAccountId(accId)}|${rule.normalizedDate}|${rule.courtName}|$sh-$eh"
                if (!seenAccountDateSlots.add(dupKey)) {
                    blocked = true
                    blockedReason = "동일 계정·날짜·코트·시간 배치 내 중복 차단"
                }
            }

            states.add(
                TaskState(
                    id = id,
                    accountId = accId,
                    userId = uid,
                    name = name,
                    cId = rule.cId,
                    date = rule.normalizedDate.ifBlank { dateRaw },
                    mode = mode,
                    primaryCourt = rule.courtName.ifBlank { court },
                    fallbackCourts = fbCourts,
                    allowAnyIndoor = allowIndoor,
                    allowAnyOutdoor = allowOutdoor,
                    startHour = sh,
                    endHour = eh,
                    altRanges = altRanges,
                    fallbackPolicy = fbPolicy,
                    blocked = blocked,
                    blockedReason = blockedReason,
                    needsRecovery = needsRecovery,
                    recoveryReason = recoveryReason,
                    permanentStop = blocked || needsRecovery
                )
            )
        }

        val workers = ConcurrentHashMap<String, AgentWorkerSnapshot>()
        fun emitProgress(phase: String) {
            val completed = states.count { it.completed || it.permanentStop }
            val active = workers.values.count { it.status == "SCOUTING" || it.status == "STRIKING" || it.status == "VERIFYING" }
            onProgress(AgentSwarmSnapshot(phase, active, completed, states.size, config.agentCount, workers.values.toList()))
        }

        val activeStates = states.filter { !it.permanentStop }
        if (config.enableScout && activeStates.isNotEmpty()) {
            workers["scout_0"] = AgentWorkerSnapshot("scout_0", "정찰 에이전트", "전체 대상", "전 코트", "06~22", "WAITING", "대기 중")
        }
        activeStates.forEach { st ->
            for (w in 0 until config.agentCount) {
                val id = "${st.id}_s${w + 1}"
                workers[id] = AgentWorkerSnapshot(
                    agentId = id,
                    role = "타격 워커 #${w + 1}",
                    accountName = st.name,
                    court = st.primaryCourt,
                    timeSlot = "%02d~%02d".format(st.startHour, st.endHour),
                    status = "WAITING",
                    message = "대기 중",
                    staggerMs = w * config.staggerMs
                )
            }
        }
        emitProgress("INIT")

        // Ensure sessions are ready for active tasks (skipped if dry-run has no creds, since public slots are readable)
        val availCache = ConcurrentHashMap<String, AvailableSlotsResult>()
        val poolSize = (activeStates.size * config.agentCount + 2).coerceIn(2, 16)
        val pool = Executors.newFixedThreadPool(poolSize)

        try {
            for (round in 1..maxAttempts) {
                if (cancelFlag.get()) break
                val pending = activeStates.filter { !it.completed && !it.permanentStop }
                if (pending.isEmpty()) break

                // 1. Scout phase: fetch unique (cId, date) slot matrices in parallel
                val uniquePairs = pending.map { it.cId to it.date }.distinct()
                workers["scout_0"] = AgentWorkerSnapshot(
                    "scout_0", "정찰 에이전트", "${uniquePairs.size}개 날짜", "전 코트", "R$round",
                    "SCOUTING", "실시간 잔여석 정찰 중..."
                )
                emitProgress("SCOUT")

                val scoutTasks = uniquePairs.map { (cId, date) ->
                    Callable {
                        val firstAcc = pending.firstOrNull { it.cId == cId && it.date == date }
                        val php = firstAcc?.let { vault.getCredentials(it.accountId)?.phpsessid }.orEmpty()
                        val res = httpClient.fetchDaySlotAvailability(
                            endpoints = endpoints,
                            cId = cId,
                            dateStr = date,
                            openStartDay = DobongFacilities.byId(cId).openStartDay,
                            phpsessid = php
                        )
                        availCache["$cId|$date"] = res
                        res
                    }
                }
                val scoutResults = pool.invokeAll(scoutTasks, 12L, TimeUnit.SECONDS)
                val scoutRtt = scoutResults.mapNotNull { runCatching { it.get().rttMs }.getOrNull() }.maxOrNull() ?: 0L
                val scoutOkCount = scoutResults.count { runCatching { it.get().success }.getOrDefault(false) }
                workers["scout_0"] = AgentWorkerSnapshot(
                    "scout_0", "정찰 에이전트", "${uniquePairs.size}개 날짜", "전 코트", "R$round",
                    if (scoutOkCount == uniquePairs.size) "WON" else "FAILED",
                    "정찰 완료 ($scoutOkCount/${uniquePairs.size} 성공)",
                    latencyMs = scoutRtt,
                    attempts = round
                )
                emitProgress("STRIKE")

                // 2. Striker phase: staggered concurrent attempts per task
                val roundCallables = mutableListOf<Callable<Unit>>()
                for (st in pending) {
                    val avail = availCache["${st.cId}|${st.date}"]
                    if (avail == null || !avail.success) {
                        st.lastResult = ReservationSendResult(
                            success = false,
                            isDryRun = isDryRun,
                            responseMsg = avail?.message ?: "잔여석 조회 실패"
                        )
                        continue
                    }

                    // Match best candidate range & court
                    var chosen: MatchedSlotBundle? = null
                    for ((sh, eh) in st.candidateRanges()) {
                        val m = httpClient.matchSlots(avail, st.candidateCourts(), sh, eh)
                        if (m != null) {
                            chosen = m
                            break
                        }
                    }
                    if (chosen == null) {
                        val dayDesc = if (avail.rstate == "9") "미오픈/잠김(rstate=9)" else "조건에 맞는 빈 슬롯 없음"
                        st.lastResult = ReservationSendResult(
                            success = false,
                            isDryRun = isDryRun,
                            responseMsg = "[$dayDesc] ${st.date} ${st.primaryCourt} %02d~%02d".format(st.startHour, st.endHour)
                        )
                        workers["${st.id}_s1"]?.let { prev ->
                            workers[prev.agentId] = prev.copy(status = "WAITING", message = dayDesc, attempts = round)
                        }
                        continue
                    }

                    val targetMatch = chosen
                    val workerCount = if (isDryRun) 1 else config.agentCount
                    for (w in 0 until workerCount) {
                        val wId = "${st.id}_s${w + 1}"
                        val delay = w * config.staggerMs
                        roundCallables.add(Callable {
                            if (cancelFlag.get() || st.winnerClaimed.get() || st.permanentStop) return@Callable
                            if (delay > 0L) runCatching { sleeper(delay) }
                            if (cancelFlag.get() || st.winnerClaimed.get() || st.permanentStop) return@Callable

                            val attemptNo = st.attempts.incrementAndGet()
                            workers[wId] = AgentWorkerSnapshot(
                                wId, "타격 워커 #${w + 1}", st.name, targetMatch.court.name,
                                "%02d~%02d".format(targetMatch.startHour, targetMatch.endHour),
                                "STRIKING", if (isDryRun) "드라이런 페이로드 검증 중..." else "직통 POST 전송 중...",
                                staggerMs = delay, attempts = attemptNo
                            )

                            val creds = vault.getCredentials(st.accountId)
                            var php = creds?.phpsessid.orEmpty()
                            val memberFields = parseMemberFields(creds?.memberFieldsJson)

                            // Auto-login on demand if LIVE and session is blank
                            if (!isDryRun && php.isBlank() && creds != null && creds.userPw.isNotBlank() && creds.userId.isNotBlank()) {
                                val lr = httpClient.login(endpoints, creds.userId, creds.userPw, st.cId)
                                if (lr.success) {
                                    php = lr.phpsessid
                                    vault.updateSession(st.accountId, php, lr.memberFieldsJson())
                                }
                            }

                            var sendRes = httpClient.sendReservation(
                                endpoints = endpoints,
                                cId = st.cId,
                                dateStr = st.date,
                                avail = avail,
                                match = targetMatch,
                                memberFields = memberFields,
                                phpsessid = php,
                                isDryRun = isDryRun,
                                useDiscount = config.useDiscount
                            )

                            // One-shot auto re-login if rstate == '1' (expired session) during LIVE
                            if (!isDryRun && sendRes.isSessionExpired && creds != null && creds.userPw.isNotBlank() && creds.userId.isNotBlank()) {
                                val lr = httpClient.login(endpoints, creds.userId, creds.userPw, st.cId)
                                if (lr.success) {
                                    php = lr.phpsessid
                                    vault.updateSession(st.accountId, php, lr.memberFieldsJson())
                                    sendRes = httpClient.sendReservation(
                                        endpoints = endpoints,
                                        cId = st.cId,
                                        dateStr = st.date,
                                        avail = avail,
                                        match = targetMatch,
                                        memberFields = lr.memberFields,
                                        phpsessid = php,
                                        isDryRun = false,
                                        useDiscount = config.useDiscount
                                    )
                                }
                            }

                            st.lastResult = sendRes
                            when {
                                sendRes.success -> {
                                    if (st.winnerClaimed.compareAndSet(false, true)) {
                                        st.completed = true
                                        st.succeeded = true
                                        st.matchedLabel = targetMatch.label
                                        st.totalPriceWon = targetMatch.totalPriceWon
                                        st.winningAgent = wId
                                        if (!isDryRun) {
                                            workers[wId] = AgentWorkerSnapshot(
                                                wId, "타격 워커 #${w + 1}", st.name, targetMatch.court.name,
                                                "%02d~%02d".format(targetMatch.startHour, targetMatch.endHour),
                                                "VERIFYING", "마이페이지 실서버 검증 중...", sendRes.rttMs, delay, attemptNo
                                            )
                                            val vr = httpClient.verifyBookingOnServer(
                                                endpoints, php, st.date, targetMatch.court.name,
                                                targetMatch.startHour, targetMatch.endHour
                                            )
                                            st.serverVerified = vr.state
                                            st.receiptNo = vr.receiptNo
                                        } else {
                                            st.serverVerified = "DRY_RUN_OK"
                                        }
                                        workers[wId] = AgentWorkerSnapshot(
                                            wId, "타격 워커 #${w + 1}", st.name, targetMatch.court.name,
                                            "%02d~%02d".format(targetMatch.startHour, targetMatch.endHour),
                                            "WON", sendRes.responseMsg, sendRes.rttMs, delay, attemptNo
                                        )
                                    } else {
                                        workers[wId] = AgentWorkerSnapshot(
                                            wId, "타격 워커 #${w + 1}", st.name, targetMatch.court.name,
                                            "%02d~%02d".format(targetMatch.startHour, targetMatch.endHour),
                                            "STOPPED", "선점 완료로 중복 중단", sendRes.rttMs, delay, attemptNo
                                        )
                                    }
                                }
                                sendRes.isStep2Required || sendRes.isQuotaExhausted || sendRes.isAmbiguous -> {
                                    st.permanentStop = true
                                    st.serverVerified = if (sendRes.isStep2Required) "STEP2_REQUIRED" else if (sendRes.isAmbiguous) "UNCONFIRMED" else "STOPPED"
                                    workers[wId] = AgentWorkerSnapshot(
                                        wId, "타격 워커 #${w + 1}", st.name, targetMatch.court.name,
                                        "%02d~%02d".format(targetMatch.startHour, targetMatch.endHour),
                                        "FAILED", sendRes.responseMsg, sendRes.rttMs, delay, attemptNo
                                    )
                                }
                                else -> {
                                    workers[wId] = AgentWorkerSnapshot(
                                        wId, "타격 워커 #${w + 1}", st.name, targetMatch.court.name,
                                        "%02d~%02d".format(targetMatch.startHour, targetMatch.endHour),
                                        if (sendRes.isTransientRetry) "WAITING" else "FAILED",
                                        sendRes.responseMsg, sendRes.rttMs, delay, attemptNo
                                    )
                                }
                            }
                        })
                    }
                }

                if (roundCallables.isNotEmpty()) {
                    pool.invokeAll(roundCallables, 20L, TimeUnit.SECONDS)
                }
                emitProgress("ROUND_$round")

                val stillRemaining = activeStates.any { !it.completed && !it.permanentStop }
                if (!stillRemaining || round >= maxAttempts || cancelFlag.get()) break
                runCatching { sleeper(config.retryIntervalMs) }
            }
        } finally {
            pool.shutdownNow()
        }

        val itemsArr = JSONArray()
        var successCount = 0
        var failCount = 0
        var confirmedCount = 0
        var unconfirmedCount = 0

        for (st in states) {
            val statusStr = when {
                st.needsRecovery -> "RECOVERY_NEEDED"
                st.blocked -> "BLOCKED"
                st.succeeded && isDryRun -> "DRY_RUN_OK"
                st.succeeded -> "SUCCESS"
                else -> "FAILED"
            }
            if (st.succeeded) successCount++ else failCount++
            if (!isDryRun && st.serverVerified == "CONFIRMED") confirmedCount++
            if (!isDryRun && st.serverVerified == "UNCONFIRMED") unconfirmedCount++

            itemsArr.put(JSONObject().apply {
                put("id", st.id)
                put("accountId", st.accountId)
                put("userId", st.userId)
                put("name", st.name)
                put("cId", st.cId)
                put("facilityName", DobongFacilities.byId(st.cId).name)
                put("date", st.date)
                put("court", st.primaryCourt)
                put("matchedLabel", st.matchedLabel.ifBlank { "${st.primaryCourt} (%02d:00~%02d:00)".format(st.startHour, st.endHour) })
                put("timeLabel", "%02d:00~%02d:00".format(st.startHour, st.endHour))
                put("status", statusStr)
                put("isDryRun", isDryRun)
                put("attempts", st.attempts.get())
                put("totalPriceWon", st.totalPriceWon)
                put("receiptNo", st.receiptNo)
                put("serverVerified", st.serverVerified)
                put("winningAgent", st.winningAgent)
                put("rstate", st.lastResult?.rstate ?: "")
                put("rttMs", st.lastResult?.rttMs ?: 0L)
                put("payloadPreview", st.lastResult?.payloadPreview ?: "")
                put(
                    "responseMsg",
                    when {
                        st.needsRecovery -> st.recoveryReason
                        st.blocked -> st.blockedReason
                        else -> st.lastResult?.responseMsg ?: "미실행/조건 미충족"
                    }
                )
            })
        }

        emitProgress("DONE")
        val report = JSONObject().apply {
            put("isDryRun", isDryRun)
            put("executedAt", nowFmt)
            put("formattedTime", nowFmt)
            put("totalTargets", states.size)
            put("successCount", successCount)
            put("failCount", failCount)
            put("confirmedCount", confirmedCount)
            put("unconfirmedCount", unconfirmedCount)
            put("cancelled", cancelFlag.get())
            put("agentCount", config.agentCount)
            put("items", itemsArr)
        }.toString()

        return ReservationBatchRunner.BatchRunOutput(
            reportJson = report,
            updatedEndpoints = endpoints,
            totalTargets = states.size,
            successCount = successCount,
            failCount = failCount,
            confirmedCount = confirmedCount,
            unconfirmedCount = unconfirmedCount
        )
    }

    private fun parseMemberFields(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        obj.keys().forEach { k -> out[k] = obj.optString(k, "") }
        return out
    }

    companion object {
        const val FALLBACK_SAME_TIME_OTHER_COURT = "SAME_TIME_OTHER_COURT"
        const val FALLBACK_ANY_INDOOR = "ANY_OPEN_INDOOR"
        const val FALLBACK_ANY_OUTDOOR = "ANY_OPEN_OUTDOOR"
        const val FALLBACK_CUSTOM = "CUSTOM_FALLBACKS"
        const val FALLBACK_STRICT_ONLY = "STRICT_ONLY"
    }
}

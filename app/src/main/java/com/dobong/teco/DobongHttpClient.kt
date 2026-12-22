package com.dobong.teco

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

data class PingResult(
    val success: Boolean,
    val rttMs: Long,
    val statusCode: Int,
    val message: String,
    val serverDateEpochMs: Long = 0L,
    val clockSkewMs: Long = 0L,
    val clockUncertaintyMs: Long = 500L,
    val serverTimeKst: String = "",
    val syncedAt: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("success", success)
        put("rttMs", rttMs)
        put("statusCode", statusCode)
        put("message", message)
        put("serverDateEpochMs", serverDateEpochMs)
        put("clockSkewMs", clockSkewMs)
        put("clockUncertaintyMs", clockUncertaintyMs)
        put("serverTimeKst", serverTimeKst)
        put("syncedAt", syncedAt)
    }
}

data class LoginResult(
    val success: Boolean,
    val phpsessid: String = "",
    val openStartDay: String = "23",
    val memberFields: Map<String, String> = emptyMap(),
    val message: String = "",
    val isNetworkError: Boolean = false
) {
    fun memberFieldsJson(): String = JSONObject().apply {
        memberFields.forEach { (k, v) -> put(k, v) }
    }.toString()

    fun toJson(): JSONObject = JSONObject().apply {
        put("success", success)
        put("hasSession", phpsessid.isNotBlank())
        put("openStartDay", openStartDay)
        put("memberId", memberFields["member_id"] ?: "")
        put("message", message)
        put("isNetworkError", isNetworkError)
    }
}

data class SessionIntegrityResult(
    val state: String, // OK | EXPIRED | NETWORK_ERROR
    val message: String,
    val openStartDay: String = "23",
    val memberFields: Map<String, String> = emptyMap(),
    val rttMs: Long = 0L
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("state", state)
        put("valid", state == "OK")
        put("message", message)
        put("openStartDay", openStartDay)
        put("rttMs", rttMs)
    }
}

data class CalendarDayState(
    val date: String,
    val rstate: String,
    val rentStart: String,
    val reserveCnt: Int,
    val tCnt: Int,
    val hCnt: Int
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("date", date)
        put("rstate", rstate)
        put("rentStart", rentStart)
        put("reserveCnt", reserveCnt)
        put("tCnt", tCnt)
        put("hCnt", hCnt)
    }
}

data class CalendarMonthResult(
    val success: Boolean,
    val cId: String,
    val yearMonth: String,
    val rentStart: String = "",
    val days: List<CalendarDayState> = emptyList(),
    val message: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("success", success)
        put("cId", cId)
        put("yearMonth", yearMonth)
        put("rentStart", rentStart)
        put("message", message)
        put("days", JSONArray().apply { days.forEach { put(it.toJson()) } })
    }
}

data class SlotAvailabilityItem(
    val hour: Int,
    val endHour: Int,
    val available: Boolean,
    val isCleaning: Boolean,
    val checkboxId: String,
    val ctChkValue: String,
    val unitPrice: Int,
    val fields: Map<String, String>,
    val extraFields: Map<String, String>
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("hour", hour)
        put("endHour", endHour)
        put("available", available)
        put("isCleaning", isCleaning)
        put("checkboxId", checkboxId)
        put("ctChkValue", ctChkValue)
        put("unitPrice", unitPrice)
    }
}

data class CourtAvailability(
    val name: String,
    val tcode: String,
    val placeCode: String,
    val eventCode: String,
    val playCode: String,
    val sum: String,
    val slots: Map<Int, SlotAvailabilityItem>
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name)
        put("tcode", tcode)
        put("placeCode", placeCode)
        put("eventCode", eventCode)
        put("playCode", playCode)
        put("sum", sum)
        put("slots", JSONArray().apply {
            slots.keys.sorted().forEach { h -> put(slots[h]!!.toJson()) }
        })
    }
}

data class AvailableSlotsResult(
    val success: Boolean,
    val cId: String,
    val date: String,
    val rstate: String = "",
    val dayStatus: String = "",
    val totalCount: Int = 0,
    val courts: Map<String, CourtAvailability> = emptyMap(),
    val rttMs: Long = 0L,
    val message: String = "",
    val isNetworkError: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("success", success)
        put("cId", cId)
        put("date", date)
        put("rstate", rstate)
        put("dayStatus", dayStatus)
        put("totalCount", totalCount)
        put("rttMs", rttMs)
        put("message", message)
        put("isNetworkError", isNetworkError)
        put("courts", JSONArray().apply { courts.values.forEach { put(it.toJson()) } })
    }
}

data class MatchedSlotBundle(
    val court: CourtAvailability,
    val startHour: Int,
    val endHour: Int,
    val slots: List<SlotAvailabilityItem>
) {
    val label: String get() = "${court.name} (%02d:00~%02d:00)".format(startHour, endHour)
    val totalPriceWon: Int get() = slots.sumOf { it.unitPrice }
}

data class ReservationSendResult(
    val success: Boolean,
    val isDryRun: Boolean = false,
    val isStep2Required: Boolean = false,
    val isSessionExpired: Boolean = false,
    val isQuotaExhausted: Boolean = false,
    val isTransientRetry: Boolean = false,
    val isAmbiguous: Boolean = false,
    val rstate: String = "",
    val rentNo: String = "",
    val totalPriceWon: Int = 0,
    val payloadPreview: String = "",
    val responseMsg: String = "",
    val rttMs: Long = 0L,
    val httpCode: Int = 0
)

data class ReservationRecord(
    val receiptNo: String,
    val status: String,
    val statusClass: String,
    val appliedDate: String,
    val facilityName: String,
    val courtName: String,
    val useDate: String,
    val useTime: String,
    val detailUrl: String,
    val source: String
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("receiptNo", receiptNo)
        put("status", status)
        put("statusClass", statusClass)
        put("appliedDate", appliedDate)
        put("facilityName", facilityName)
        put("courtName", courtName)
        put("useDate", useDate)
        put("useTime", useTime)
        put("detailUrl", detailUrl)
        put("source", source)
    }
}

data class ReservationsFetchResult(
    val success: Boolean,
    val items: List<ReservationRecord> = emptyList(),
    val activeMonthCount: Int = 0,
    val isSessionExpired: Boolean = false,
    val message: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("success", success)
        put("activeMonthCount", activeMonthCount)
        put("isSessionExpired", isSessionExpired)
        put("message", message)
        put("items", JSONArray().apply { items.forEach { put(it.toJson()) } })
    }
}

data class BookingVerificationResult(
    val state: String, // CONFIRMED | NOT_FOUND | ERROR
    val receiptNo: String = "",
    val status: String = "",
    val message: String = ""
)

data class PreWarmSessionOutcome(
    val accountId: String,
    val userId: String,
    val name: String,
    val isTarget: Boolean,
    val status: String, // VALID | REFRESHED | EXPIRED | DECRYPT_ERROR | NETWORK_ERROR | MISSING
    val message: String,
    val activeMonthBookings: Int = 0,
    val reservations: List<ReservationRecord> = emptyList()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("accountId", accountId)
        put("userId", userId)
        put("name", name)
        put("isTarget", isTarget)
        put("status", status)
        put("message", message)
        put("activeMonthBookings", activeMonthBookings)
        put("reservations", JSONArray().apply { reservations.forEach { put(it.toJson()) } })
    }
}

/**
 * Pure Kotlin HTTP client strictly matched to Dobong Facilities Management Corporation
 * (`yeyak.dobongsiseol.or.kr` & `www.dobongsiseol.or.kr`) verified protocol.
 */
class DobongHttpClient(
    private val connectTimeoutMs: Int = 7_000,
    private val readTimeoutMs: Int = 9_000
) {

    fun warmUpConnection(endpoints: ServerEndpointConfig) {
        runCatching {
            val conn = openConn(endpoints.rentIndexUrl("05"), "HEAD", endpoints, followRedirects = true)
            try {
                conn.connectTimeout = 4_000
                conn.readTimeout = 4_000
                conn.responseCode
            } finally {
                conn.disconnect()
            }
        }
    }

    fun calibrateServerClock(
        endpoints: ServerEndpointConfig,
        samples: Int = 3
    ): PingResult {
        val url = endpoints.rentIndexUrl("05")
        val skewCandidates = mutableListOf<Triple<Long, Long, Long>>() // skew, rtt, serverDateMs
        var lastErr = ""
        var lastCode = 0

        for (i in 0 until samples.coerceIn(1, 5)) {
            val t0 = System.currentTimeMillis()
            val nano0 = System.nanoTime()
            try {
                val conn = openConn(url, "HEAD", endpoints, followRedirects = false)
                try {
                    conn.setRequestProperty("Cache-Control", "no-cache")
                    conn.connectTimeout = 5_000
                    conn.readTimeout = 5_000
                    val code = conn.responseCode
                    lastCode = code
                    val rttMs = ((System.nanoTime() - nano0) / 1_000_000L).coerceAtLeast(1L)
                    val dateHdr = conn.getHeaderField("Date")
                    if (!dateHdr.isNullOrBlank()) {
                        val parsedMs = parseHttpDateMs(dateHdr)
                        if (parsedMs > 0L) {
                            val localMid = t0 + (rttMs / 2L)
                            // HTTP Date has 1-second resolution; add 500ms expected center bias unless sample edge shifts
                            val skewMs = (parsedMs + 500L) - localMid
                            skewCandidates.add(Triple(skewMs, rttMs, parsedMs))
                        }
                    }
                } finally {
                    conn.disconnect()
                }
            } catch (e: Exception) {
                lastErr = e.message ?: e.javaClass.simpleName
            }
        }

        if (skewCandidates.isEmpty()) {
            return PingResult(
                success = false,
                rttMs = 0L,
                statusCode = lastCode,
                message = if (lastErr.isNotBlank()) "시계 동기화 실패: $lastErr" else "서버 Date 헤더 없음"
            )
        }

        val best = skewCandidates.minByOrNull { it.second }!!
        val uncertaintyMs = (best.second / 2L + 500L).coerceAtMost(2_000L)
        val serverKst = KstClock.formatTimestamp(best.third)
        val nowKst = KstClock.formatTimestamp()
        return PingResult(
            success = true,
            rttMs = best.second,
            statusCode = lastCode,
            message = "시계 보정 완료 (RTT ${best.second}ms · 편차 %+.2fs)".format(best.first / 1000.0),
            serverDateEpochMs = best.third,
            clockSkewMs = best.first,
            clockUncertaintyMs = uncertaintyMs,
            serverTimeKst = serverKst,
            syncedAt = nowKst
        )
    }

    fun login(
        endpoints: ServerEndpointConfig,
        userId: String,
        userPw: String,
        cId: String = "05"
    ): LoginResult {
        val cleanId = userId.trim()
        if (cleanId.isBlank() || userPw.isBlank()) {
            return LoginResult(false, message = "아이디와 비밀번호를 모두 입력하세요.")
        }
        val returl = "${endpoints.yeyakBaseUrl.removePrefix("https://").removePrefix("http://")}/rent/index.php?c_id=$cId"
        val loginPageUrl = "${endpoints.ssoLoginUrl()}?returl=${URLEncoder.encode(returl, "UTF-8")}"
        val ssoCharset = "EUC-KR"
        val body = buildFormEncoded(
            listOf(
                "returl" to returl,
                "user_id" to cleanId,
                "user_pass" to userPw
            ),
            charsetName = ssoCharset
        )

        var currentPhp = ""
        val candidateSessions = LinkedHashSet<String>()
        fun recordCookies(conn: java.net.HttpURLConnection) {
            val found = extractPhpSessIdsInWireOrder(conn)
            if (found.isNotEmpty()) {
                currentPhp = found.last()
                // Prefer newest cookie first while preserving fallback order
                found.asReversed().forEach { candidateSessions.add(it) }
            }
        }

        try {
            // Step 1: Pre-GET sso_login.php to obtain the initial PHPSESSID required by the server.
            // Without an initial cookie, sso_login.php replies with an empty alert('') and rejects login.
            val initConn = openConn(loginPageUrl, "GET", endpoints, followRedirects = false)
            try {
                initConn.setRequestProperty("Cache-Control", "no-cache")
                initConn.setRequestProperty("Referer", endpoints.rentIndexUrl(cId))
                initConn.responseCode
                recordCookies(initConn)
            } finally {
                initConn.disconnect()
            }

            // Step 2: POST credentials with exact Referer, Cookie, and EUC-KR encoding.
            val postConn = openConn(endpoints.ssoLoginUrl(), "POST", endpoints, followRedirects = false)
            var respCode = 0
            var respBody = ""
            var locationHeader = ""
            try {
                postConn.doOutput = true
                postConn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                postConn.setRequestProperty("Origin", endpoints.ssoBaseUrl)
                postConn.setRequestProperty("Referer", loginPageUrl)
                postConn.setRequestProperty("Cache-Control", "no-cache")
                if (currentPhp.isNotBlank()) {
                    postConn.setRequestProperty("Cookie", "PHPSESSID=$currentPhp")
                }
                postConn.outputStream.use { it.write(body.toByteArray(java.nio.charset.Charset.forName(ssoCharset))) }

                respCode = postConn.responseCode
                recordCookies(postConn)
                locationHeader = postConn.getHeaderField("Location").orEmpty()
                respBody = readBody(postConn)
            } finally {
                postConn.disconnect()
            }

            // Check server alert(...) message emitted by sso_login.php (often HTTP 200 EUC-KR <script>)
            val alertMsg = extractJsAlertMessage(respBody)
            if (alertMsg.isNotBlank() && isLoginFailureAlert(alertMsg)) {
                return LoginResult(false, message = "로그인 실패: $alertMsg")
            }

            // Step 3: Follow HTTP 3xx Location, JS location.href/replace, or meta refresh redirects (up to 4 hops)
            // so any SSO handshake endpoint on yeyak.dobongsiseol.or.kr completes and updates PHPSESSID.
            var nextUrl = resolveRedirectCandidate(locationHeader, respBody, endpoints)
            var hops = 0
            while (nextUrl.isNotBlank() && hops < 4) {
                hops++
                val normalized = nextUrl.lowercase()
                if (normalized.contains("/contents/sso_login.php")) {
                    // Redirected right back to login page -> credentials rejected or session dropped
                    val reason = if (alertMsg.isNotBlank()) alertMsg else "아이디/비밀번호 불일치 또는 세션 거부 (HTTP $respCode)"
                    return LoginResult(false, message = "로그인 실패: $reason")
                }
                val hopConn = openConn(nextUrl, "GET", endpoints, followRedirects = false)
                try {
                    hopConn.setRequestProperty("Referer", endpoints.ssoLoginUrl())
                    hopConn.setRequestProperty("Cache-Control", "no-cache")
                    if (currentPhp.isNotBlank()) {
                        hopConn.setRequestProperty("Cookie", "PHPSESSID=$currentPhp")
                    }
                    hopConn.responseCode
                    recordCookies(hopConn)
                    val hopLoc = hopConn.getHeaderField("Location").orEmpty()
                    val hopBody = readBody(hopConn)
                    // If this hop already landed on logged-in rent/index.php, validate immediately
                    if (hopBody.contains("reservation_form") && isLoggedInHtml(hopBody) && currentPhp.isNotBlank()) {
                        return LoginResult(
                            success = true,
                            phpsessid = currentPhp,
                            openStartDay = parseOpenStartDay(hopBody, DobongFacilities.byId(cId).openStartDay),
                            memberFields = parseBaseFormFields(hopBody),
                            message = "SSO 로그인 성공 (${parseBaseFormFields(hopBody)["member_id"].orEmpty().ifBlank { cleanId }})"
                        )
                    }
                    nextUrl = resolveRedirectCandidate(hopLoc, hopBody, endpoints)
                } finally {
                    hopConn.disconnect()
                }
            }

            if (candidateSessions.isEmpty()) {
                return LoginResult(
                    false,
                    message = if (alertMsg.isNotBlank()) "로그인 실패: $alertMsg" else "로그인 세션(PHPSESSID) 발급 실패 (HTTP $respCode)"
                )
            }

            // Step 4: Verify session integrity on yeyak (try newest PHPSESSID first, then any fallback issued in same handshake)
            var lastCheck: SessionIntegrityResult? = null
            for (cand in candidateSessions) {
                val check = verifySessionIntegrity(endpoints, cand, cId)
                lastCheck = check
                if (check.state == "OK") {
                    return LoginResult(
                        success = true,
                        phpsessid = cand,
                        openStartDay = check.openStartDay,
                        memberFields = check.memberFields,
                        message = "SSO 로그인 성공 (${check.memberFields["member_id"].orEmpty().ifBlank { cleanId }})"
                    )
                }
            }
            if (lastCheck?.state == "NETWORK_ERROR") {
                return LoginResult(
                    success = false,
                    phpsessid = currentPhp,
                    message = "로그인 후 세션 검증 통신 오류: ${lastCheck.message}",
                    isNetworkError = true
                )
            }
            val detail = alertMsg.ifBlank { "아이디 또는 비밀번호가 올바르지 않습니다. (HTTP $respCode, 쿠키 ${candidateSessions.size}개 확인)" }
            return LoginResult(false, message = detail)
        } catch (e: Exception) {
            return LoginResult(
                success = false,
                message = "로그인 통신 오류: ${e.message ?: e.javaClass.simpleName}",
                isNetworkError = true
            )
        }
    }

    fun verifySessionIntegrity(
        endpoints: ServerEndpointConfig,
        phpsessid: String,
        cId: String = "05"
    ): SessionIntegrityResult {
        if (phpsessid.isBlank()) {
            return SessionIntegrityResult("EXPIRED", "저장된 세션 없음")
        }
        val t0 = System.nanoTime()
        return try {
            val conn = openConn(endpoints.rentIndexUrl(cId), "GET", endpoints, followRedirects = true)
            try {
                conn.setRequestProperty("Cookie", "PHPSESSID=$phpsessid")
                conn.setRequestProperty("Cache-Control", "no-cache")
                val code = conn.responseCode
                val rttMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
                if (code !in 200..299) {
                    return SessionIntegrityResult("NETWORK_ERROR", "HTTP $code", rttMs = rttMs)
                }
                val html = readBody(conn)
                val loggedIn = isLoggedInHtml(html)
                if (!loggedIn) {
                    return SessionIntegrityResult("EXPIRED", "세션 만료 (재로그인 필요)", rttMs = rttMs)
                }
                val baseFields = parseBaseFormFields(html)
                val openStartDay = parseOpenStartDay(html, DobongFacilities.byId(cId).openStartDay)
                SessionIntegrityResult(
                    state = "OK",
                    message = "세션 정상 (${rttMs}ms)",
                    openStartDay = openStartDay,
                    memberFields = baseFields,
                    rttMs = rttMs
                )
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            val rttMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
            SessionIntegrityResult("NETWORK_ERROR", e.message ?: e.javaClass.simpleName, rttMs = rttMs)
        }
    }

    fun fetchCalendarState(
        endpoints: ServerEndpointConfig,
        cId: String,
        yearMonth: String,
        phpsessid: String = ""
    ): CalendarMonthResult {
        val cleanYm = yearMonth.trim().replace(Regex("[^0-9]"), "").take(6)
        if (cleanYm.length != 6) {
            return CalendarMonthResult(false, cId, yearMonth, message = "잘못된 연월 형식 ($yearMonth)")
        }
        val y = cleanYm.substring(0, 4).toIntOrNull() ?: return CalendarMonthResult(false, cId, yearMonth, message = "잘못된 연도")
        val m = cleanYm.substring(4, 6).toIntOrNull() ?: return CalendarMonthResult(false, cId, yearMonth, message = "잘못된 월")
        val cal = java.util.Calendar.getInstance(KstClock.ZONE).apply {
            set(y, m - 1, 1, 0, 0, 0)
        }
        val lastDay = cal.getActualMaximum(java.util.Calendar.DAY_OF_MONTH)
        val firstDate = "%04d%02d01".format(y, m)
        val lastDate = "%04d%02d%02d".format(y, m, lastDay)
        val body = buildFormEncoded(
            listOf(
                "c_id" to cId,
                "date" to firstDate,
                "lastdate" to lastDate
            )
        )
        return try {
            val conn = openConn(endpoints.calendarStateUrl(), "POST", endpoints, followRedirects = true)
            try {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                conn.setRequestProperty("X-Requested-With", "XMLHttpRequest")
                conn.setRequestProperty("Origin", endpoints.yeyakBaseUrl)
                conn.setRequestProperty("Referer", endpoints.rentIndexUrl(cId))
                if (phpsessid.isNotBlank()) conn.setRequestProperty("Cookie", "PHPSESSID=$phpsessid")
                conn.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }

                val code = conn.responseCode
                val raw = HttpCharsetDecoder.stripLeadingBom(readBody(conn))
                if (code !in 200..299) {
                    return CalendarMonthResult(false, cId, "$y-%02d".format(m), message = "HTTP $code")
                }
                val obj = JSONObject(raw)
                val list = mutableListOf<CalendarDayState>()
                var rentStart = ""
                obj.keys().forEach { key ->
                    val dayObj = obj.optJSONObject(key) ?: return@forEach
                    val rs = dayObj.optString("rent_start", "")
                    if (rs.isNotBlank() && rentStart.isBlank()) rentStart = rs
                    list.add(
                        CalendarDayState(
                            date = dayObj.optString("rday2", key),
                            rstate = dayObj.optString("rstate", ""),
                            rentStart = rs,
                            reserveCnt = dayObj.optString("reserve_cnt", "0").toIntOrNull() ?: 0,
                            tCnt = dayObj.optString("t_cnt", "0").toIntOrNull() ?: 0,
                            hCnt = dayObj.optString("h_cnt", "0").toIntOrNull() ?: 0
                        )
                    )
                }
                list.sortBy { it.date }
                CalendarMonthResult(true, cId, "$y-%02d".format(m), rentStart, list, "달력 ${list.size}일 조회 완료")
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            CalendarMonthResult(false, cId, "$y-%02d".format(m), message = "달력 조회 오류: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    fun fetchDaySlotAvailability(
        endpoints: ServerEndpointConfig,
        cId: String,
        dateStr: String,
        openStartDay: String = "",
        phpsessid: String = ""
    ): AvailableSlotsResult {
        val normDate = KstClock.normalizeDateYmd(dateStr)
        val rdate = KstClock.compactYmd(normDate)
        val resolvedOpenDay = openStartDay.ifBlank { DobongFacilities.byId(cId).openStartDay }
        val body = buildFormEncoded(
            listOf(
                "c_id" to cId,
                "rdate" to rdate,
                "rent_open_start_day" to resolvedOpenDay
            )
        )
        val t0 = System.nanoTime()
        return try {
            val conn = openConn(endpoints.daySlotListUrl(), "POST", endpoints, followRedirects = true)
            try {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                conn.setRequestProperty("X-Requested-With", "XMLHttpRequest")
                conn.setRequestProperty("Origin", endpoints.yeyakBaseUrl)
                conn.setRequestProperty("Referer", endpoints.rentIndexUrl(cId))
                conn.setRequestProperty("Cache-Control", "no-cache")
                if (phpsessid.isNotBlank()) conn.setRequestProperty("Cookie", "PHPSESSID=$phpsessid")
                conn.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }

                val code = conn.responseCode
                val rttMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
                val raw = HttpCharsetDecoder.stripLeadingBom(readBody(conn))
                if (code !in 200..299) {
                    return AvailableSlotsResult(false, cId, normDate, rttMs = rttMs, message = "HTTP $code", isNetworkError = code >= 500)
                }
                parseDayListJson(raw, cId, normDate, rttMs)
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            val rttMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
            AvailableSlotsResult(
                success = false,
                cId = cId,
                date = normDate,
                rttMs = rttMs,
                message = "슬롯 조회 통신 오류: ${e.message ?: e.javaClass.simpleName}",
                isNetworkError = true
            )
        }
    }

    fun matchSlots(
        avail: AvailableSlotsResult,
        courtPriority: List<String>,
        startHour: Int,
        endHour: Int
    ): MatchedSlotBundle? {
        if (!avail.success || startHour < 6 || endHour > 22 || endHour <= startHour) return null
        val span = endHour - startHour
        if (span > 4) return null
        for (courtName in courtPriority) {
            val court = avail.courts[courtName] ?: continue
            val matched = mutableListOf<SlotAvailabilityItem>()
            var ok = true
            for (h in startHour until endHour) {
                val s = court.slots[h]
                if (s == null || !s.available || s.ctChkValue.isBlank()) {
                    ok = false
                    break
                }
                matched.add(s)
            }
            if (ok) {
                return MatchedSlotBundle(court, startHour, endHour, matched)
            }
        }
        return null
    }

    fun buildReservationFormBody(
        cId: String,
        dateStr: String,
        avail: AvailableSlotsResult,
        match: MatchedSlotBundle,
        memberFields: Map<String, String>
    ): String {
        val normDate = KstClock.normalizeDateYmd(dateStr)
        val y = normDate.substring(0, 4)
        val m = normDate.substring(5, 7)
        val d = normDate.substring(8, 10)
        val pairs = ArrayList<Pair<String, String>>(48)
        val base = LinkedHashMap<String, String>()
        base["c_id"] = cId
        base["rturl"] = "yeyak.dobongsiseol.or.kr/rent/index.php?c_id=$cId"
        base["rent_cnt"] = ""
        base["member_id"] = ""
        base["member_code"] = ""
        base["start_date"] = "$y$m$d"
        base["r_place_code"] = ""
        base["r_event_code"] = ""
        base["r_play_code"] = ""
        base["man_age"] = ""
        base["discount_name"] = ""
        base["member_discount_code"] = ""
        base["group_code"] = ""
        base["select_cnt"] = ""
        base["year"] = y
        base["month"] = m
        base["rev_day"] = d

        // Merge parsed #reservation_form hidden fields (member_id, member_code, man_age, etc.)
        memberFields.forEach { (k, v) ->
            if (k.isNotBlank() && k != "ct_chk[]" && !SLOT_ARRAY_FIELDS.contains(k)) {
                base[k] = v
            }
        }
        // Always pin request-specific court/date values last
        base["c_id"] = cId
        base["rturl"] = "yeyak.dobongsiseol.or.kr/rent/index.php?c_id=$cId"
        base["start_date"] = "$y$m$d"
        base["year"] = y
        base["month"] = m
        base["rev_day"] = d
        base["r_place_code"] = match.court.placeCode
        base["r_event_code"] = match.court.eventCode
        base["r_play_code"] = match.court.playCode
        base["select_cnt"] = avail.totalCount.takeIf { it > 0 }?.toString() ?: "128"
        if (match.court.sum.isNotBlank()) {
            base["select_cnt_${match.court.tcode}"] = match.court.sum
        }
        base.forEach { (k, v) -> pairs.add(k to v) }

        val sorted = match.slots.sortedBy { it.hour }
        for (slot in sorted) {
            for (field in SLOT_ARRAY_FIELDS) {
                pairs.add(field to (slot.fields[field] ?: ""))
            }
            slot.extraFields.forEach { (k, v) ->
                pairs.add(k to v)
            }
        }
        for (slot in sorted) {
            pairs.add("ct_chk[]" to slot.ctChkValue)
        }
        return buildFormEncoded(pairs)
    }

    fun sendReservation(
        endpoints: ServerEndpointConfig,
        cId: String,
        dateStr: String,
        avail: AvailableSlotsResult,
        match: MatchedSlotBundle,
        memberFields: Map<String, String>,
        phpsessid: String,
        isDryRun: Boolean = true,
        useDiscount: Boolean = false
    ): ReservationSendResult {
        val formBody = buildReservationFormBody(cId, dateStr, avail, match, memberFields)
        val totalWon = match.totalPriceWon
        val slotSummary = match.slots.sortedBy { it.hour }
            .joinToString(", ") { "${it.ctChkValue}(%02d~%02d,%d원)".format(it.hour, it.endHour, it.unitPrice) }
        val preview = "place=${match.court.placeCode} event=${match.court.eventCode} play=${match.court.playCode} | $slotSummary"

        if (isDryRun) {
            return ReservationSendResult(
                success = true,
                isDryRun = true,
                totalPriceWon = totalWon,
                payloadPreview = preview,
                responseMsg = "[테스트 OK · 실제예약 안됨] ${match.label} · %,d원 | $preview".format(totalWon)
            )
        }

        if (phpsessid.isBlank()) {
            return ReservationSendResult(
                success = false,
                isSessionExpired = true,
                payloadPreview = preview,
                responseMsg = "로그인 세션(PHPSESSID) 없음 — 재로그인 필요"
            )
        }

        val t0 = System.nanoTime()
        return try {
            val conn = openConn(endpoints.reservationProcUrl(useDiscount), "POST", endpoints, followRedirects = false)
            try {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                conn.setRequestProperty("X-Requested-With", "XMLHttpRequest")
                conn.setRequestProperty("Origin", endpoints.yeyakBaseUrl)
                conn.setRequestProperty("Referer", endpoints.rentIndexUrl(cId))
                conn.setRequestProperty("Cookie", "PHPSESSID=$phpsessid")
                conn.setRequestProperty("Cache-Control", "no-cache")
                conn.outputStream.use { it.write(formBody.toByteArray(StandardCharsets.UTF_8)) }

                val code = conn.responseCode
                val rttMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
                val raw = HttpCharsetDecoder.stripLeadingBom(readBody(conn))
                if (code !in 200..299) {
                    return ReservationSendResult(
                        success = false,
                        isAmbiguous = code >= 500,
                        totalPriceWon = totalWon,
                        payloadPreview = preview,
                        responseMsg = "HTTP $code 오류 (${rttMs}ms): ${raw.take(160)}",
                        rttMs = rttMs,
                        httpCode = code
                    )
                }
                parseReservationProcResponse(raw, match.label, totalWon, preview, rttMs, code)
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            val rttMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
            ReservationSendResult(
                success = false,
                isAmbiguous = true,
                totalPriceWon = totalWon,
                payloadPreview = preview,
                responseMsg = "전송 중 응답 유실/타임아웃 — 중복 방지 확인 필요 (${e.javaClass.simpleName}: ${e.message})",
                rttMs = rttMs
            )
        }
    }

    fun fetchReservations(
        endpoints: ServerEndpointConfig,
        phpsessid: String,
        includeHistory: Boolean = true
    ): ReservationsFetchResult {
        if (phpsessid.isBlank()) {
            return ReservationsFetchResult(false, isSessionExpired = true, message = "로그인 세션 없음")
        }
        val listRes = fetchMypageTable(endpoints, endpoints.mypageListUrl(), phpsessid, "active")
        if (!listRes.success) return listRes
        val combined = listRes.items.toMutableList()
        if (includeHistory) {
            val hist = fetchMypageTable(endpoints, endpoints.mypageHistoryUrl(), phpsessid, "history")
            if (hist.success) {
                val seen = combined.map { it.receiptNo }.toMutableSet()
                hist.items.forEach { rec ->
                    if (rec.receiptNo.isBlank() || seen.add(rec.receiptNo)) {
                        combined.add(rec)
                    }
                }
            }
        }
        val currentYm = KstClock.yearMonth(KstClock.todayYmd())
        val activeMonthCount = combined.count { rec ->
            rec.source == "active" &&
                !rec.status.contains("취소") &&
                !rec.status.contains("경과") &&
                (rec.useDate.startsWith(currentYm) || rec.appliedDate.startsWith(currentYm))
        }
        return ReservationsFetchResult(
            success = true,
            items = combined,
            activeMonthCount = activeMonthCount,
            message = "예약 내역 ${combined.size}건 조회 완료"
        )
    }

    private fun fetchMypageTable(
        endpoints: ServerEndpointConfig,
        url: String,
        phpsessid: String,
        source: String
    ): ReservationsFetchResult {
        return try {
            val conn = openConn(url, "GET", endpoints, followRedirects = true)
            try {
                conn.setRequestProperty("Cookie", "PHPSESSID=$phpsessid")
                conn.setRequestProperty("Cache-Control", "no-cache")
                val code = conn.responseCode
                val html = readBody(conn)
                if (code !in 200..299) {
                    return ReservationsFetchResult(false, message = "마이페이지 HTTP $code")
                }
                if (html.contains("로그인 후") && !html.contains("sso_logout.php")) {
                    return ReservationsFetchResult(false, isSessionExpired = true, message = "세션 만료 — 재로그인 필요")
                }
                val rows = parseMypageRows(html, endpoints.yeyakBaseUrl, source)
                ReservationsFetchResult(true, items = rows, message = "${rows.size}건")
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            ReservationsFetchResult(false, message = "마이페이지 조회 오류: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    fun verifyBookingOnServer(
        endpoints: ServerEndpointConfig,
        phpsessid: String,
        dateStr: String,
        courtName: String,
        startHour: Int,
        endHour: Int
    ): BookingVerificationResult {
        val fetched = fetchReservations(endpoints, phpsessid, includeHistory = false)
        if (!fetched.success) {
            return BookingVerificationResult("ERROR", message = fetched.message)
        }
        val normDate = KstClock.normalizeDateYmd(dateStr)
        val startHm = "%02d:00".format(startHour)
        val endHm = "%02d:00".format(endHour)
        val matched = fetched.items.firstOrNull { rec ->
            rec.useDate.contains(normDate) &&
                rec.courtName.replace(" ", "").contains(courtName.replace(" ", "")) &&
                rec.useTime.contains(startHm) &&
                rec.useTime.contains(endHm) &&
                !rec.status.contains("취소") &&
                !rec.status.contains("경과")
        }
        return if (matched != null) {
            BookingVerificationResult(
                state = "CONFIRMED",
                receiptNo = matched.receiptNo,
                status = matched.status,
                message = "실서버 확인 완료 (${matched.receiptNo} · ${matched.status})"
            )
        } else {
            BookingVerificationResult("NOT_FOUND", message = "마이페이지 대기 목록에서 미확인")
        }
    }

    fun verifyRefreshAndSyncSession(
        endpoints: ServerEndpointConfig,
        vault: CredentialVault,
        accountId: String,
        fallbackUserId: String,
        displayName: String,
        isTarget: Boolean,
        nowMs: Long = System.currentTimeMillis(),
        maxSessionAgeMs: Long = 15 * 60_000L,
        syncReservations: Boolean = true
    ): PreWarmSessionOutcome {
        val status = vault.getStatus(accountId)
        if (status.decryptError) {
            return PreWarmSessionOutcome(accountId, fallbackUserId, displayName, isTarget, "DECRYPT_ERROR", status.decryptErrorDetail)
        }
        val creds = vault.getCredentials(accountId)
            ?: return PreWarmSessionOutcome(accountId, fallbackUserId, displayName, isTarget, "MISSING", "저장된 자격 증명 없음")

        val uid = creds.userId.ifBlank { fallbackUserId }
        var php = creds.phpsessid
        var outcomeStatus = "VALID"
        var msg = "세션 유지됨"

        val needRefresh = php.isBlank() ||
            creds.updatedAt <= 0L ||
            (nowMs - creds.updatedAt) >= maxSessionAgeMs

        if (!needRefresh) {
            val check = verifySessionIntegrity(endpoints, php)
            when (check.state) {
                "OK" -> {
                    vault.updateSession(accountId, php, check.memberFields.takeIf { it.isNotEmpty() }?.let { JSONObject(it).toString() })
                    msg = check.message
                }
                "NETWORK_ERROR" -> {
                    return PreWarmSessionOutcome(accountId, uid, displayName, isTarget, "NETWORK_ERROR", check.message)
                }
                else -> {
                    php = ""
                }
            }
        }

        if (php.isBlank() || needRefresh) {
            if (creds.userPw.isNotBlank() && uid.isNotBlank()) {
                val loginRes = login(endpoints, uid, creds.userPw)
                if (loginRes.success) {
                    php = loginRes.phpsessid
                    vault.updateSession(accountId, php, loginRes.memberFieldsJson())
                    outcomeStatus = "REFRESHED"
                    msg = loginRes.message
                } else if (loginRes.isNetworkError) {
                    return PreWarmSessionOutcome(accountId, uid, displayName, isTarget, "NETWORK_ERROR", loginRes.message)
                } else {
                    vault.clearSession(accountId)
                    return PreWarmSessionOutcome(accountId, uid, displayName, isTarget, "EXPIRED", loginRes.message)
                }
            } else if (php.isBlank()) {
                return PreWarmSessionOutcome(accountId, uid, displayName, isTarget, "EXPIRED", "세션 만료 및 저장 비밀번호 없음")
            }
        }

        if (!syncReservations) {
            return PreWarmSessionOutcome(accountId, uid, displayName, isTarget, outcomeStatus, msg)
        }
        val rsv = fetchReservations(endpoints, php, includeHistory = false)
        return if (rsv.success) {
            PreWarmSessionOutcome(
                accountId = accountId,
                userId = uid,
                name = displayName,
                isTarget = isTarget,
                status = outcomeStatus,
                message = "$msg · 결제대기/진행 ${rsv.activeMonthCount}건",
                activeMonthBookings = rsv.activeMonthCount,
                reservations = rsv.items
            )
        } else {
            PreWarmSessionOutcome(accountId, uid, displayName, isTarget, outcomeStatus, "$msg (내역 동기화 생략)")
        }
    }

    fun sendDiscordWebhook(webhookUrl: String, message: String): Pair<Boolean, String> {
        if (!ServerEndpointConfig.isAllowedDiscordWebhook(webhookUrl)) {
            return false to "허용된 Discord HTTPS 웹훅 URL이 아닙니다."
        }
        return try {
            val conn = (URL(webhookUrl.trim()).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 6_000
                readTimeout = 6_000
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("User-Agent", "DobongTeco/1.0")
            }
            try {
                val payload = JSONObject().put("content", message.take(1900)).toString()
                conn.outputStream.use { it.write(payload.toByteArray(StandardCharsets.UTF_8)) }
                val code = conn.responseCode
                if (code in 200..299) true to "전송 완료 (HTTP $code)" else false to "HTTP $code"
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            false to (e.message ?: e.javaClass.simpleName)
        }
    }

    private fun openConn(
        rawUrl: String,
        method: String,
        endpoints: ServerEndpointConfig,
        followRedirects: Boolean
    ): HttpURLConnection {
        val safeUrl = ServerEndpointConfig.validateDobongUrl(rawUrl, endpoints.allowLoopbackHttp)
        val conn = (URL(safeUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            instanceFollowRedirects = followRedirects
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            useCaches = false
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json, text/html, */*;q=0.8")
            setRequestProperty("Accept-Language", "ko-KR,ko;q=0.9")
            setRequestProperty("Connection", "keep-alive")
        }
        if (conn is javax.net.ssl.HttpsURLConnection) {
            DobongTlsFactory.applyIfApplicable(conn)
        }
        return conn
    }

    private fun readBody(conn: HttpURLConnection): String {
        val stream: InputStream? = runCatching {
            if (conn.responseCode >= 400) conn.errorStream else conn.inputStream
        }.getOrNull()
        if (stream == null) return ""
        return stream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
                if (out.size() > 2 * 1024 * 1024) break
            }
            HttpCharsetDecoder.decode(out.toByteArray(), conn.contentType)
        }
    }

    /**
     * Reads Set-Cookie headers in exact HTTP wire order via getHeaderFieldKey(i)/getHeaderField(i).
     * JDK HttpURLConnection.headerFields reverses duplicate header values, which previously caused
     * Dobong SSO logins to keep the stale first PHPSESSID instead of the newest authenticated one.
     */
    private fun extractPhpSessIdsInWireOrder(conn: java.net.HttpURLConnection): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (true) {
            val k = conn.getHeaderFieldKey(i)
            val v = conn.getHeaderField(i)
            if (k == null && v == null) {
                if (i == 0) {
                    // Index 0 may be the HTTP status line with null key
                    i++
                    continue
                }
                break
            }
            if (k != null && k.equals("Set-Cookie", ignoreCase = true) && v != null) {
                val m = Regex("(?:^|;\\s*)PHPSESSID=([^;\\s]+)").find(v)
                val sess = m?.groupValues?.getOrNull(1).orEmpty()
                if (sess.isNotBlank() && sess != "deleted") {
                    out.add(sess)
                }
            }
            i++
        }
        return out
    }

    private fun resolveRedirectCandidate(
        locationHeader: String,
        body: String,
        endpoints: ServerEndpointConfig
    ): String {
        val rawCandidate = locationHeader.trim().ifBlank {
            extractJsRedirectUrl(body)
        }
        if (rawCandidate.isBlank()) return ""
        val absUrl = when {
            rawCandidate.startsWith("http://") || rawCandidate.startsWith("https://") -> rawCandidate
            rawCandidate.startsWith("//") -> "https:$rawCandidate"
            rawCandidate.startsWith("/") -> "${endpoints.ssoBaseUrl.trimEnd('/')}$rawCandidate"
            else -> "${endpoints.ssoBaseUrl.trimEnd('/')}/contents/$rawCandidate"
        }
        return runCatching {
            ServerEndpointConfig.validateDobongUrl(absUrl, endpoints.allowLoopbackHttp)
        }.getOrDefault("")
    }

    companion object {
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        val SLOT_ARRAY_FIELDS = listOf(
            "start_time[]",
            "end_time[]",
            "sales_code[]",
            "gijun_inwon[]",
            "vat_yn[]",
            "use_time[]",
            "unit_price[]"
        )

        val RSTATE_MESSAGES: Map<String, String> = mapOf(
            "1" to "로그인이 필요합니다 (세션 만료)",
            "2" to "월 예약 가능 횟수(4회)를 초과했습니다",
            "3" to "다른 사용자가 처리 중입니다 (재시도 가능)",
            "33" to "동시 요청 처리 중입니다 (재시도 가능)",
            "4" to "1단계 접수 — 추가 세부정보 입력 필요 (reserv_info.php)",
            "4444" to "예약 신청이 접수되었습니다. 6시간 이내 마이페이지에서 결제하세요.",
            "5" to "올바른 시간을 선택하세요",
            "6" to "전송 데이터가 누락되었습니다",
            "7" to "날짜를 다시 선택하세요",
            "10" to "일일 예약 가능 횟수를 초과했습니다",
            "888" to "휴관일 또는 예약 불가일입니다",
            "999" to "예약 제한 대상입니다",
            "9999" to "예약 제한 기간입니다",
            "99998" to "최대 예약 가능 시간을 초과했습니다",
            "99999" to "잘못된 접근입니다"
        )

        fun buildFormEncoded(
            pairs: List<Pair<String, String>>,
            charsetName: String = "UTF-8"
        ): String =
            pairs.joinToString("&") { (k, v) ->
                "${URLEncoder.encode(k, charsetName)}=${URLEncoder.encode(v, charsetName)}"
            }

        fun extractJsAlertMessage(html: String): String =
            Regex("""alert\s*\(\s*['"]([^'"]*)['"]\s*\)""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)?.trim().orEmpty()

        fun isLoginFailureAlert(alertMsg: String): Boolean =
            listOf("일치", "확인하", "존재하지", "틀", "오류", "잘못", "제한", "차단", "비밀번호", "아이디")
                .any { alertMsg.contains(it) }

        fun extractJsRedirectUrl(html: String): String {
            val patterns = listOf(
                Regex("""(?:window\.|document\.)?location(?:\.href)?\s*=\s*['"]([^'"]+)['"]""", RegexOption.IGNORE_CASE),
                Regex("""location\.replace\s*\(\s*['"]([^'"]+)['"]\s*\)""", RegexOption.IGNORE_CASE),
                Regex("""<meta[^>]+http-equiv\s*=\s*['"]refresh['"][^>]+url\s*=\s*['"]?([^'">\s]+)""", RegexOption.IGNORE_CASE)
            )
            for (p in patterns) {
                val found = p.find(html)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                if (found.isNotBlank()) return found
            }
            return ""
        }

        fun isLoggedInHtml(html: String): Boolean {
            if (html.contains("sso_logout.php")) return true
            return html.contains("로그아웃") && !html.contains("로그인 후")
        }

        fun parseOpenStartDay(html: String, fallback: String = "23"): String {
            val m = Regex(
                """<input[^>]*id=["']Rent_Open_Start_Day["'][^>]*value=["'](\d+)["']""",
                RegexOption.IGNORE_CASE
            ).find(html)
                ?: Regex(
                    """<input[^>]*value=["'](\d+)["'][^>]*id=["']Rent_Open_Start_Day["']""",
                    RegexOption.IGNORE_CASE
                ).find(html)
            return m?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() } ?: fallback
        }

        fun parseBaseFormFields(html: String): Map<String, String> {
            val formMatch = Regex(
                """<form[^>]*id=["']reservation_form["'][^>]*>(.*?)</form>""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
            ).find(html) ?: return emptyMap()
            val out = LinkedHashMap<String, String>()
            val inputRegex = Regex("""<input\b[^>]*>""", RegexOption.IGNORE_CASE)
            inputRegex.findAll(formMatch.groupValues[1]).forEach { m ->
                val tag = m.value
                val type = extractAttr(tag, "type")?.lowercase() ?: ""
                if (type != "hidden") return@forEach
                val name = extractAttr(tag, "name") ?: return@forEach
                if (name == "ct_chk[]" || SLOT_ARRAY_FIELDS.contains(name)) return@forEach
                out[name] = extractAttr(tag, "value") ?: ""
            }
            return out
        }

        fun parseDayListJson(
            rawJson: String,
            cId: String,
            normDate: String,
            rttMs: Long = 0L
        ): AvailableSlotsResult {
            val clean = HttpCharsetDecoder.stripLeadingBom(rawJson).trim()
            val obj = runCatching { JSONObject(clean) }.getOrElse { ex ->
                return AvailableSlotsResult(false, cId, normDate, rttMs = rttMs, message = "JSON 파싱 실패: ${ex.message}")
            }
            val rstate = obj.optString("rstate", "")
            val totalCount = obj.optString("total_count", "0").toIntOrNull() ?: 0
            if (rstate == "9") {
                return AvailableSlotsResult(true, cId, normDate, rstate, "미오픈/잠김", totalCount, emptyMap(), rttMs, "아직 예약 오픈 전이거나 잠긴 날짜입니다.")
            }
            val playNameRaw = obj.optString("play_name", "")
            if (playNameRaw.isBlank()) {
                return AvailableSlotsResult(true, cId, normDate, rstate, "데이터 없음", totalCount, emptyMap(), rttMs, "조회된 코트 데이터 없음")
            }
            val courtsArr = runCatching { JSONArray(playNameRaw) }.getOrElse { ex ->
                return AvailableSlotsResult(false, cId, normDate, rstate, rttMs = rttMs, message = "코트 목록 파싱 실패: ${ex.message}")
            }
            val courtsMap = LinkedHashMap<String, CourtAvailability>()
            var anyOpen = false

            for (i in 0 until courtsArr.length()) {
                val cObj = courtsArr.optJSONObject(i) ?: continue
                val courtName = cObj.optString("play_name", "").trim()
                val tcode = cObj.optString("tcode", "").trim()
                if (courtName.isBlank()) continue
                val htmlx = cObj.optString("htmlx", "")
                val slotsMap = parseCourtHtmlx(htmlx)
                if (slotsMap.values.any { it.available }) anyOpen = true
                courtsMap[courtName] = CourtAvailability(
                    name = courtName,
                    tcode = tcode,
                    placeCode = cObj.optString("place_code", tcode.take(3)),
                    eventCode = cObj.optString("event_code", if (tcode.length >= 6) tcode.substring(3, 6) else ""),
                    playCode = cObj.optString("play_code", if (tcode.length >= 8) tcode.substring(6, 8) else ""),
                    sum = cObj.optString("sum", ""),
                    slots = slotsMap
                )
            }

            return AvailableSlotsResult(
                success = true,
                cId = cId,
                date = normDate,
                rstate = rstate,
                dayStatus = if (anyOpen) "예약가능" else "마감/미오픈",
                totalCount = totalCount,
                courts = courtsMap,
                rttMs = rttMs,
                message = "코트 ${courtsMap.size}개 조회 (${rttMs}ms)"
            )
        }

        private fun parseCourtHtmlx(htmlx: String): Map<Int, SlotAvailabilityItem> {
            val out = LinkedHashMap<Int, SlotAvailabilityItem>()
            val ulRegex = Regex("""<ul\b[^>]*>(.*?)</ul>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            val inputRegex = Regex("""<input\b[^>]*>""", RegexOption.IGNORE_CASE)

            ulRegex.findAll(htmlx).forEach { ulMatch ->
                val ulInner = ulMatch.groupValues[1]
                val inputs = inputRegex.findAll(ulInner).map { it.value }.toList()
                val chkTag = inputs.firstOrNull { extractAttr(it, "name") == "ct_chk[]" } ?: return@forEach

                val isCleaning = ulInner.contains("cc_red", ignoreCase = true) || ulInner.contains("클리닝타임")
                val chkType = extractAttr(chkTag, "type")?.lowercase() ?: ""
                val isDisabled = Regex("""\bdisabled\b""", RegexOption.IGNORE_CASE).containsMatchIn(chkTag)
                val isOpen = chkType == "checkbox" && !isDisabled && !isCleaning

                val fields = LinkedHashMap<String, String>()
                val extraFields = LinkedHashMap<String, String>()
                for (tag in inputs) {
                    val name = extractAttr(tag, "name") ?: continue
                    if (name == "ct_chk[]") continue
                    val value = extractAttr(tag, "value") ?: ""
                    val type = extractAttr(tag, "type")?.lowercase() ?: ""
                    if (SLOT_ARRAY_FIELDS.contains(name)) {
                        fields[name] = value
                    } else if (type == "hidden" && name != "tval") {
                        extraFields[name] = value
                    }
                }

                // Determine hour from start_time[] or visible label ("06:00 ~ 07:00")
                val startRaw = fields["start_time[]"] ?: ""
                val hour = startRaw.take(2).toIntOrNull()
                    ?: Regex("""(\d{2}):00\s*~\s*(\d{2}):00""").find(ulInner)?.groupValues?.getOrNull(1)?.toIntOrNull()
                    ?: return@forEach
                val price = (fields["unit_price[]"] ?: "0").replace(Regex("[^0-9]"), "").toIntOrNull() ?: 0

                out[hour] = SlotAvailabilityItem(
                    hour = hour,
                    endHour = hour + 1,
                    available = isOpen,
                    isCleaning = isCleaning,
                    checkboxId = extractAttr(chkTag, "id") ?: "",
                    ctChkValue = extractAttr(chkTag, "value") ?: "",
                    unitPrice = price,
                    fields = fields,
                    extraFields = extraFields
                )
            }
            return out
        }

        fun parseReservationProcResponse(
            rawBody: String,
            label: String,
            totalWon: Int,
            preview: String,
            rttMs: Long,
            httpCode: Int
        ): ReservationSendResult {
            val clean = HttpCharsetDecoder.stripLeadingBom(rawBody).trim()
            val obj = runCatching { JSONObject(clean) }.getOrNull()
            if (obj == null) {
                return ReservationSendResult(
                    success = false,
                    isAmbiguous = true,
                    totalPriceWon = totalWon,
                    payloadPreview = preview,
                    responseMsg = "비정상 응답(${rttMs}ms): ${clean.take(180)}",
                    rttMs = rttMs,
                    httpCode = httpCode
                )
            }
            val rs = obj.optString("rstate", "").trim()
            val rentNo = obj.optString("rent_no", "").trim()
            val desc = RSTATE_MESSAGES[rs] ?: obj.optString("error", "rstate=$rs").ifBlank { "rstate=$rs" }

            return when (rs) {
                "4444" -> ReservationSendResult(
                    success = true,
                    rstate = rs,
                    rentNo = rentNo,
                    totalPriceWon = totalWon,
                    payloadPreview = preview,
                    responseMsg = "[LIVE 예약 성공 ${rttMs}ms] $label | $desc",
                    rttMs = rttMs,
                    httpCode = httpCode
                )
                "4" -> ReservationSendResult(
                    success = false,
                    isStep2Required = true,
                    rstate = rs,
                    rentNo = rentNo,
                    totalPriceWon = totalWon,
                    payloadPreview = preview,
                    responseMsg = "[1단계 접수 · 세부정보 입력 필요 ${rttMs}ms] $desc (rent_no=$rentNo)",
                    rttMs = rttMs,
                    httpCode = httpCode
                )
                "1" -> ReservationSendResult(
                    success = false,
                    isSessionExpired = true,
                    rstate = rs,
                    payloadPreview = preview,
                    responseMsg = "[세션 만료 ${rttMs}ms] $desc",
                    rttMs = rttMs,
                    httpCode = httpCode
                )
                "2", "10" -> ReservationSendResult(
                    success = false,
                    isQuotaExhausted = true,
                    rstate = rs,
                    payloadPreview = preview,
                    responseMsg = "[예약 한도 초과 ${rttMs}ms] $desc",
                    rttMs = rttMs,
                    httpCode = httpCode
                )
                "3", "33" -> ReservationSendResult(
                    success = false,
                    isTransientRetry = true,
                    rstate = rs,
                    payloadPreview = preview,
                    responseMsg = "[일시 경합 ${rttMs}ms] $desc",
                    rttMs = rttMs,
                    httpCode = httpCode
                )
                else -> ReservationSendResult(
                    success = false,
                    rstate = rs,
                    rentNo = rentNo,
                    payloadPreview = preview,
                    responseMsg = "[실패 rstate=$rs · ${rttMs}ms] $desc",
                    rttMs = rttMs,
                    httpCode = httpCode
                )
            }
        }

        fun parseMypageRows(html: String, baseUrl: String, source: String): List<ReservationRecord> {
            val tableMatch = Regex(
                """<div[^>]*class=["'][^"']*tableR[^"']*["'][^>]*>.*?<table[^>]*>(.*?)</table>""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
            ).find(html) ?: return emptyList()
            val trRegex = Regex("""<tr\b[^>]*>(.*?)</tr>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            val tdRegex = Regex("""<td\b([^>]*)>(.*?)</td>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

            val records = mutableListOf<ReservationRecord>()
            trRegex.findAll(tableMatch.groupValues[1]).forEach { trMatch ->
                val tds = tdRegex.findAll(trMatch.groupValues[1]).toList()
                if (tds.size < 7) return@forEach
                val receiptNo = stripTags(tds[0].groupValues[2])
                if (receiptNo.isBlank() || receiptNo.contains("접수번호")) return@forEach
                val statusHtml = tds[1].groupValues[2]
                val status = stripTags(statusHtml)
                val statusClass = Regex("""class=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                    .find(statusHtml)?.groupValues?.getOrNull(1) ?: ""
                val appliedDate = stripTags(tds[2].groupValues[2])
                val facilityName = stripTags(tds[3].groupValues[2])
                val courtName = stripTags(tds[4].groupValues[2])
                val useDate = stripTags(tds[5].groupValues[2])
                val useTime = stripTags(tds[6].groupValues[2])
                val detailHref = if (tds.size >= 8) {
                    Regex("""href=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                        .find(tds[7].groupValues[2])?.groupValues?.getOrNull(1) ?: ""
                } else ""
                val fullDetailUrl = when {
                    detailHref.startsWith("http") -> detailHref
                    detailHref.startsWith("/") -> "${baseUrl.trimEnd('/')}$detailHref"
                    detailHref.isNotBlank() -> "${baseUrl.trimEnd('/')}/mypage/$detailHref"
                    else -> "${baseUrl.trimEnd('/')}/mypage/rlist.php"
                }
                records.add(
                    ReservationRecord(
                        receiptNo = receiptNo,
                        status = status,
                        statusClass = statusClass,
                        appliedDate = appliedDate,
                        facilityName = facilityName,
                        courtName = courtName,
                        useDate = useDate,
                        useTime = useTime,
                        detailUrl = fullDetailUrl,
                        source = source
                    )
                )
            }
            return records
        }

        private fun stripTags(html: String): String =
            html.replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("""<[^>]+>"""), " ")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace(Regex("""\s+"""), " ")
                .trim()

        internal fun extractAttr(tag: String, attrName: String): String? {
            val pattern = Regex(
                """\b${Regex.escape(attrName)}\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+))""",
                RegexOption.IGNORE_CASE
            )
            val m = pattern.find(tag) ?: return null
            return m.groupValues[1].ifEmpty {
                m.groupValues[2].ifEmpty { m.groupValues[3] }
            }
        }

        internal fun parseHttpDateMs(dateHdr: String): Long {
            val formats = listOf(
                "EEE, dd MMM yyyy HH:mm:ss zzz",
                "EEEE, dd-MMM-yy HH:mm:ss zzz",
                "EEE MMM d HH:mm:ss yyyy"
            )
            for (fmt in formats) {
                val parsed = runCatching {
                    SimpleDateFormat(fmt, Locale.US).apply {
                        timeZone = TimeZone.getTimeZone("GMT")
                    }.parse(dateHdr.trim())?.time
                }.getOrNull()
                if (parsed != null && parsed > 0L) return parsed
            }
            return 0L
        }
    }
}

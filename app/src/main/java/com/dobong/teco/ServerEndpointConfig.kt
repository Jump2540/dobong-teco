package com.dobong.teco

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import kotlin.math.abs

data class CourtCatalogItem(
    val name: String,
    val tcode: String,
    val group: String,
    val minHours: Int = 1,
    val weekdayRate: Int = 0,
    val peakRate: Int = 0
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name)
        put("tcode", tcode)
        put("group", group)
        put("minHours", minHours)
        put("weekdayRate", weekdayRate)
        put("peakRate", peakRate)
    }
}

data class FacilityInfo(
    val cId: String,
    val name: String,
    val openStartDay: String,
    val openTimeHm: String,
    val minHoursDefault: Int,
    val maxHours: Int = 4,
    val courts: List<CourtCatalogItem>
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("cId", cId)
        put("name", name)
        put("openStartDay", openStartDay)
        put("openTimeHm", openTimeHm)
        put("minHoursDefault", minHoursDefault)
        put("maxHours", maxHours)
        put("courts", JSONArray().apply { courts.forEach { put(it.toJson()) } })
    }
}

/**
 * Live-verified Dobong Facilities Management Corporation catalog.
 */
object DobongFacilities {
    val ALL: List<FacilityInfo> = listOf(
        FacilityInfo(
            cId = "05",
            name = "다락원체육공원",
            openStartDay = "23",
            openTimeHm = "0900",
            minHoursDefault = 1,
            maxHours = 4,
            courts = listOf(
                CourtCatalogItem("실내코트1", "01903901", "indoor", 1, 12500, 16250),
                CourtCatalogItem("실내코트2", "01903902", "indoor", 1, 12500, 16250),
                CourtCatalogItem("실내코트3", "01903903", "indoor", 1, 12500, 16250),
                CourtCatalogItem("실외코트4", "02203901", "outdoor", 1, 4000, 5200),
                CourtCatalogItem("실외코트5", "02203902", "outdoor", 1, 4000, 5200),
                CourtCatalogItem("실외코트6", "02203903", "outdoor", 1, 4000, 5200),
                CourtCatalogItem("실외코트7", "02203904", "outdoor", 1, 4000, 5200),
                CourtCatalogItem("실외코트8", "02203905", "outdoor", 1, 4000, 5200),
                CourtCatalogItem("다락원축구장", "02100801", "soccer", 2, 0, 0)
            )
        ),
        FacilityInfo(
            cId = "01",
            name = "창동문화체육센터",
            openStartDay = "16",
            openTimeHm = "1000",
            minHoursDefault = 1,
            maxHours = 4,
            courts = listOf(
                CourtCatalogItem("G.X 스튜디오", "02605201", "studio", 1),
                CourtCatalogItem("풋살구장", "02505301", "futsal", 2),
                CourtCatalogItem("스크린1", "02805901", "screen", 1),
                CourtCatalogItem("스크린2", "02805902", "screen", 1),
                CourtCatalogItem("스크린3", "02805903", "screen", 1)
            )
        ),
        FacilityInfo(
            cId = "02",
            name = "도봉동 실내스포츠센터",
            openStartDay = "23",
            openTimeHm = "1000",
            minHoursDefault = 2,
            maxHours = 4,
            courts = listOf(
                CourtCatalogItem("실내체육관", "00603001", "gym", 2)
            )
        ),
        FacilityInfo(
            cId = "07",
            name = "창골운동장",
            openStartDay = "16",
            openTimeHm = "1600",
            minHoursDefault = 2,
            maxHours = 4,
            courts = listOf(
                CourtCatalogItem("창골축구장", "02300801", "soccer", 2),
                CourtCatalogItem("창골풋살구장", "02400801", "futsal", 2)
            )
        ),
        FacilityInfo(
            cId = "11",
            name = "도봉동 실내스포츠센터 별관",
            openStartDay = "10",
            openTimeHm = "0900",
            minHoursDefault = 1,
            maxHours = 4,
            courts = emptyList()
        ),
        FacilityInfo(
            cId = "12",
            name = "쌍문종합체육센터",
            openStartDay = "22",
            openTimeHm = "1000",
            minHoursDefault = 3,
            maxHours = 4,
            courts = emptyList()
        )
    )

    fun byId(cId: String): FacilityInfo = ALL.firstOrNull { it.cId == cId.trim() } ?: ALL.first()

    fun courtByName(cId: String, name: String): CourtCatalogItem? =
        byId(cId).courts.firstOrNull { it.name == name.trim() }

    fun toJsonArray(): JSONArray = JSONArray().apply { ALL.forEach { put(it.toJson()) } }
}

/**
 * Strictly pinned HTTPS endpoint configuration for Dobong Facilities reservation and SSO hosts.
 * Loopback HTTP is only permitted when explicitly enabled in JVM unit tests.
 */
data class ServerEndpointConfig(
    val yeyakBaseUrl: String = DEFAULT_YEYAK_BASE_URL,
    val ssoBaseUrl: String = DEFAULT_SSO_BASE_URL,
    val clockSkewMs: Long = 0L,
    val clockSyncEnabled: Boolean = true,
    val clockUncertaintyMs: Long = 500L,
    val lastSyncedAt: String = "",
    val lastSyncedEpochMs: Long = 0L,
    val allowLoopbackHttp: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("yeyakBaseUrl", yeyakBaseUrl)
        put("ssoBaseUrl", ssoBaseUrl)
        put("clockSkewMs", clockSkewMs)
        put("clockSyncEnabled", clockSyncEnabled)
        put("clockUncertaintyMs", clockUncertaintyMs)
        put("lastSyncedAt", lastSyncedAt)
        put("lastSyncedEpochMs", lastSyncedEpochMs)
    }

    fun rentIndexUrl(cId: String = "05"): String =
        "${yeyakBaseUrl.trimEnd('/')}/rent/index.php?c_id=${cId.trim().ifBlank { "05" }}"

    fun calendarStateUrl(): String =
        "${yeyakBaseUrl.trimEnd('/')}/rent/ajax.rent.day.state.new_re_202607.php"

    fun daySlotListUrl(): String =
        "${yeyakBaseUrl.trimEnd('/')}/rent/ajax.day.rent.list_re_202607.php"

    fun reservationProcUrl(useDiscount: Boolean = false): String =
        "${yeyakBaseUrl.trimEnd('/')}/rent/ajax.reservation_proc_new.php?sales=${if (useDiscount) "2" else "1"}"

    fun ssoLoginUrl(): String =
        "${ssoBaseUrl.trimEnd('/')}/contents/sso_login.php"

    fun mypageListUrl(): String =
        "${yeyakBaseUrl.trimEnd('/')}/mypage/rlist.php"

    fun mypageHistoryUrl(): String =
        "${yeyakBaseUrl.trimEnd('/')}/mypage/rhistory.php"

    fun mypageRefundUrl(): String =
        "${yeyakBaseUrl.trimEnd('/')}/mypage/rrefundlist.php"

    fun adjustTargetForClockSkew(serverTargetMs: Long): Long {
        if (!clockSyncEnabled) return serverTargetMs
        val absSkew = abs(clockSkewMs)
        if (absSkew < MIN_APPLY_SKEW_MS || absSkew > MAX_APPLY_SKEW_MS) return serverTargetMs
        return serverTargetMs - clockSkewMs
    }

    fun estimateRawTargetFromAdjusted(adjustedTargetMs: Long): Long {
        if (!clockSyncEnabled) return adjustedTargetMs
        val absSkew = abs(clockSkewMs)
        if (absSkew < MIN_APPLY_SKEW_MS || absSkew > MAX_APPLY_SKEW_MS) return adjustedTargetMs
        return adjustedTargetMs + clockSkewMs
    }

    companion object {
        const val DEFAULT_YEYAK_BASE_URL = "https://yeyak.dobongsiseol.or.kr"
        const val DEFAULT_SSO_BASE_URL = "https://www.dobongsiseol.or.kr"
        const val MIN_APPLY_SKEW_MS = 100L
        const val MAX_APPLY_SKEW_MS = 60_000L

        private val ALLOWED_HOSTS = setOf(
            "yeyak.dobongsiseol.or.kr",
            "www.dobongsiseol.or.kr"
        )

        fun isLoopbackHost(host: String?): Boolean {
            val h = host?.lowercase() ?: return false
            return h == "127.0.0.1" || h == "localhost" || h == "::1" || h == "[::1]"
        }

        fun validateDobongUrl(rawUrl: String, allowLoopbackHttp: Boolean = false): String {
            val trimmed = rawUrl.trim().trimEnd('/')
            require(trimmed.isNotEmpty() && !trimmed.any { it.isWhitespace() || it.isISOControl() }) {
                "유효하지 않은 URL입니다."
            }
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase() ?: ""
            val host = uri.host?.lowercase() ?: throw IllegalArgumentException("호스트가 없습니다: $rawUrl")
            require(uri.rawUserInfo == null) { "URL에 인증 정보를 포함할 수 없습니다." }

            if (scheme == "https" && ALLOWED_HOSTS.contains(host)) {
                return trimmed
            }
            if (allowLoopbackHttp && (scheme == "http" || scheme == "https") && isLoopbackHost(host)) {
                return trimmed
            }
            throw IllegalArgumentException("허용되지 않는 도메인 또는 스킴입니다: $rawUrl")
        }

        fun isAllowedDiscordWebhook(rawUrl: String): Boolean {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return false
            return runCatching {
                val uri = URI(trimmed)
                val host = uri.host?.lowercase() ?: return@runCatching false
                uri.scheme?.lowercase() == "https" &&
                    uri.rawUserInfo == null &&
                    (host == "discord.com" || host == "discordapp.com") &&
                    (uri.path ?: "").startsWith("/api/webhooks/")
            }.getOrDefault(false)
        }
    }
}

interface ServerEndpointRepository {
    fun load(): ServerEndpointConfig
    fun save(config: ServerEndpointConfig)
    fun updateClockSkew(clockSkewMs: Long, uncertaintyMs: Long, syncedAt: String, epochMs: Long = System.currentTimeMillis())
    fun setClockSyncEnabled(enabled: Boolean)
}

class PrefsServerEndpointRepository(
    private val prefs: SharedPreferences
) : ServerEndpointRepository {

    override fun load(): ServerEndpointConfig = ServerEndpointConfig(
        yeyakBaseUrl = ServerEndpointConfig.DEFAULT_YEYAK_BASE_URL,
        ssoBaseUrl = ServerEndpointConfig.DEFAULT_SSO_BASE_URL,
        clockSkewMs = prefs.getLong(KEY_CLOCK_SKEW_MS, 0L),
        clockSyncEnabled = prefs.getBoolean(KEY_CLOCK_SYNC_ENABLED, true),
        clockUncertaintyMs = prefs.getLong(KEY_CLOCK_UNCERTAINTY_MS, 500L),
        lastSyncedAt = prefs.getString(KEY_LAST_SYNCED_AT, "") ?: "",
        lastSyncedEpochMs = prefs.getLong(KEY_LAST_SYNCED_EPOCH_MS, 0L),
        allowLoopbackHttp = false
    )

    override fun save(config: ServerEndpointConfig) {
        prefs.edit()
            .putLong(KEY_CLOCK_SKEW_MS, config.clockSkewMs)
            .putBoolean(KEY_CLOCK_SYNC_ENABLED, config.clockSyncEnabled)
            .putLong(KEY_CLOCK_UNCERTAINTY_MS, config.clockUncertaintyMs)
            .putString(KEY_LAST_SYNCED_AT, config.lastSyncedAt)
            .putLong(KEY_LAST_SYNCED_EPOCH_MS, config.lastSyncedEpochMs)
            .commit()
    }

    override fun updateClockSkew(clockSkewMs: Long, uncertaintyMs: Long, syncedAt: String, epochMs: Long) {
        prefs.edit()
            .putLong(KEY_CLOCK_SKEW_MS, clockSkewMs)
            .putLong(KEY_CLOCK_UNCERTAINTY_MS, uncertaintyMs)
            .putString(KEY_LAST_SYNCED_AT, syncedAt)
            .putLong(KEY_LAST_SYNCED_EPOCH_MS, epochMs)
            .commit()
    }

    override fun setClockSyncEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CLOCK_SYNC_ENABLED, enabled).commit()
    }

    companion object {
        const val KEY_CLOCK_SKEW_MS = "key_clock_skew_ms"
        const val KEY_CLOCK_SYNC_ENABLED = "key_clock_sync_enabled"
        const val KEY_CLOCK_UNCERTAINTY_MS = "key_clock_uncertainty_ms"
        const val KEY_LAST_SYNCED_AT = "key_last_synced_at"
        const val KEY_LAST_SYNCED_EPOCH_MS = "key_last_synced_epoch_ms"
    }
}

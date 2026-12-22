package com.dobong.teco

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pure JDK ServerSocket loopback HTTP mock server (no com.sun.* dependency)
 * reproducing verified Dobong Facilities SSO, calendar, slot matrix, proc, and mypage responses.
 */
class LocalTestHttpServer : AutoCloseable {

    private val serverSocket = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
    private val running = AtomicBoolean(true)
    private val pool = Executors.newCachedThreadPool()

    val port: Int get() = serverSocket.localPort
    val baseUrl: String get() = "http://127.0.0.1:$port"

    val receivedProcBodies = CopyOnWriteArrayList<String>()
    val procHitCount = AtomicInteger(0)
    val loginHitCount = AtomicInteger(0)
    @Volatile var procResponsesQueue = mutableListOf("""{"rstate":"4444"}""")
    @Volatile var dayListRstate: String = "1"
    @Volatile var simulateExpiredSessionOnce: Boolean = false
    @Volatile var includeBookedRowInMypage: Boolean = true
    @Volatile var bookedDate: String = "2026-12-30"
    @Volatile var bookedCourt: String = "실외코트4"
    @Volatile var bookedTime: String = "19:00 ~ 21:00"
    @Volatile var validPhpSessId: String = "mock_sess_abc123456"

    init {
        pool.execute {
            while (running.get()) {
                val sock = runCatching { serverSocket.accept() }.getOrNull() ?: break
                pool.execute { handleClient(sock) }
            }
        }
    }

    fun endpointConfig(): ServerEndpointConfig = ServerEndpointConfig(
        yeyakBaseUrl = baseUrl,
        ssoBaseUrl = baseUrl,
        allowLoopbackHttp = true
    )

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 5_000
            val input = BufferedInputStream(sock.getInputStream())
            val reqLine = readAsciiLine(input) ?: return
            val parts = reqLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase(Locale.US)
            val pathOnly = parts[1].substringBefore('?')

            val headers = LinkedHashMap<String, String>()
            while (true) {
                val line = readAsciiLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase(Locale.US)] = line.substring(colon + 1).trim()
                }
            }
            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            val bodyBytes = if (contentLength > 0) {
                val buf = ByteArray(contentLength)
                var read = 0
                while (read < contentLength) {
                    val n = input.read(buf, read, contentLength - read)
                    if (n <= 0) break
                    read += n
                }
                buf.copyOf(read)
            } else ByteArray(0)
            val body = String(bodyBytes, StandardCharsets.UTF_8)
            val cookie = headers["cookie"] ?: ""

            val out = sock.getOutputStream()
            when (pathOnly) {
                "/contents/sso_login.php" -> {
                    if (method == "GET") {
                        // Mirror live server: emit TWO Set-Cookie headers (stale first, active second)
                        writeResponse(
                            out, 200, "OK", "text/html",
                            "<html><head><meta http-equiv=\"Content-Type\" content=\"text/html; charset=euc-kr\" /></head><body><form name=\"login\" method=\"POST\"></form></body></html>".toByteArray(java.nio.charset.Charset.forName("MS949")),
                            listOf(
                                "Set-Cookie: PHPSESSID=init_stale_111; path=/; HttpOnly",
                                "Set-Cookie: PHPSESSID=init_active_222; path=/; HttpOnly"
                            )
                        )
                        return
                    }
                    loginHitCount.incrementAndGet()
                    if (!cookie.contains("PHPSESSID=init_active_222")) {
                        // Mirror live server behavior: empty alert('') when initial active cookie missing
                        writeResponse(
                            out, 200, "OK", "text/html",
                            "<script>alert('');</script><script>location.href='$baseUrl/contents/sso_login.php'</script>".toByteArray(java.nio.charset.Charset.forName("MS949")),
                            listOf("Set-Cookie: PHPSESSID=bad_no_init; path=/; HttpOnly")
                        )
                        return
                    }
                    val params = parseForm(body)
                    if (params["user_id"] == "tester" && params["user_pass"] == "pass1234") {
                        // Mirror live server: duplicate Set-Cookie (stale first, valid last) + JS redirect
                        writeResponse(
                            out, 200, "OK", "text/html",
                            "<script>location.href='$baseUrl/rent/index.php?c_id=05'</script>".toByteArray(java.nio.charset.Charset.forName("MS949")),
                            listOf(
                                "Set-Cookie: PHPSESSID=post_stale_000; path=/; HttpOnly",
                                "Set-Cookie: PHPSESSID=$validPhpSessId; path=/; HttpOnly"
                            )
                        )
                    } else {
                        writeResponse(
                            out, 200, "OK", "text/html",
                            "<script>alert('아이디와 비밀번호를 확인하시기 바랍니다.');</script><script>location.href='$baseUrl/contents/sso_login.php'</script>".toByteArray(java.nio.charset.Charset.forName("MS949")),
                            listOf("Set-Cookie: PHPSESSID=bad_cred; path=/; HttpOnly")
                        )
                    }
                }
                "/rent/index.php" -> {
                    val dateHdr = "Date: ${httpDateNow()}"
                    if (method == "HEAD") {
                        writeResponse(out, 200, "OK", "text/html; charset=UTF-8", ByteArray(0), listOf(dateHdr))
                        return
                    }
                    val loggedIn = cookie.contains("PHPSESSID=$validPhpSessId") && !simulateExpiredSessionOnce
                    if (simulateExpiredSessionOnce) simulateExpiredSessionOnce = false
                    val html = if (loggedIn) {
                        """
                        <html><body>
                        <a href="sso_logout.php">로그아웃</a>
                        <input type="hidden" name="Rent_Open_Start_Day" id="Rent_Open_Start_Day" value="23">
                        <form id="reservation_form">
                          <input type="hidden" id="c_id" name="c_id" value="05" />
                          <input type="hidden" id="member_id" name="member_id" value="tester" />
                          <input type="hidden" id="member_code" name="member_code" value="M00123" />
                          <input type="hidden" id="man_age" name="man_age" value="30" />
                          <input type="hidden" id="group_code" name="group_code" value="G01" />
                        </form>
                        </body></html>
                        """.trimIndent()
                    } else {
                        "<html><body>로그인 후 이용해주세요.</body></html>"
                    }
                    writeResponse(out, 200, "OK", "text/html; charset=UTF-8", html.toByteArray(StandardCharsets.UTF_8), listOf(dateHdr))
                }
                "/rent/ajax.rent.day.state.new_re_202607.php" -> {
                    writeBomJson(out, """{"2026-12-24":{"error":"날짜조회","rday2":"2026-12-24","rstate":"52","rent_start":"202612230900","reserve_cnt":"3","t_cnt":"0","h_cnt":"0"}}""")
                }
                "/rent/ajax.day.rent.list_re_202607.php" -> {
                    if (dayListRstate == "9") {
                        writeBomJson(out, """{"error":"","play_name":"","total_count":"0","rstate":"9"}""")
                        return
                    }
                    val indoor1Html = buildCourtHtml("01903901", listOf(12 to "clean", 19 to "closed", 20 to "closed"), 12500, "03901000007")
                    val indoor2Html = buildCourtHtml("01903902", listOf(12 to "clean", 19 to "open", 20 to "open"), 12500, "03901000007")
                    val outdoor4Html = buildCourtHtml("02203901", listOf(19 to "open", 20 to "open"), 4000, "03901000009")
                    val outdoor5Html = buildCourtHtml("02203902", listOf(19 to "open", 20 to "open"), 4000, "03901000009")
                    val arrJson = """[
                        {"play_name":"실내코트1","tcode":"01903901","place_code":"019","event_code":"039","play_code":"01","sum":"16","htmlx":${JSONObject.quote(indoor1Html)}},
                        {"play_name":"실내코트2","tcode":"01903902","place_code":"019","event_code":"039","play_code":"02","sum":"32","htmlx":${JSONObject.quote(indoor2Html)}},
                        {"play_name":"실외코트4","tcode":"02203901","place_code":"022","event_code":"039","play_code":"01","sum":"48","htmlx":${JSONObject.quote(outdoor4Html)}},
                        {"play_name":"실외코트5","tcode":"02203902","place_code":"022","event_code":"039","play_code":"02","sum":"64","htmlx":${JSONObject.quote(outdoor5Html)}}
                    ]"""
                    writeBomJson(out, """{"error":"","play_name":${JSONObject.quote(arrJson)},"p_count":"0","total_count":"128","rstate":"1"}""")
                }
                "/rent/ajax.reservation_proc_new.php" -> {
                    receivedProcBodies.add(body)
                    val idx = procHitCount.getAndIncrement()
                    val resp = synchronized(procResponsesQueue) {
                        if (idx < procResponsesQueue.size) procResponsesQueue[idx] else procResponsesQueue.last()
                    }
                    if (resp == "__HTTP_500__") {
                        writeText(out, 500, "text/plain; charset=UTF-8", "Internal Server Error")
                    } else {
                        writeBomJson(out, resp)
                    }
                }
                "/mypage/rlist.php" -> {
                    if (!cookie.contains("PHPSESSID=$validPhpSessId")) {
                        writeText(out, 200, "text/html; charset=UTF-8", "<html><body>로그인 후 이용해주세요.</body></html>")
                        return
                    }
                    val row = if (includeBookedRowInMypage) {
                        """<tr>
                          <td>R202612300001</td>
                          <td><span class="rb">결제대기</span></td>
                          <td>2026-12-23</td>
                          <td>다락원체육공원</td>
                          <td>테니스실외코트<br>$bookedCourt</td>
                          <td>$bookedDate (수)</td>
                          <td>$bookedTime</td>
                          <td class="smallT"><a href="rdetail.php?no=1">상세보기</a></td>
                        </tr>"""
                    } else ""
                    val html = """<html><body><a href="sso_logout.php">로그아웃</a>
                        <div class="tableR"><table>
                          <tr><th>접수번호</th><th>상태</th><th>접수일자</th><th>예약시설</th><th>예약장소</th><th>이용일자</th><th>이용시간</th><th>상세보기</th></tr>
                          $row
                        </table></div></body></html>"""
                    writeText(out, 200, "text/html; charset=UTF-8", html)
                }
                "/mypage/rhistory.php" -> {
                    writeText(out, 200, "text/html; charset=UTF-8", """<html><body><a href="sso_logout.php">로그아웃</a><div class="tableR"><table></table></div></body></html>""")
                }
                else -> writeText(out, 404, "text/plain; charset=UTF-8", "Not Found")
            }
            out.flush()
        }
    }

    private fun readAsciiLine(input: BufferedInputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) return if (buf.size() == 0) null else buf.toString("US-ASCII")
            if (b == '\n'.code) break
            if (b != '\r'.code) buf.write(b)
        }
        return buf.toString("US-ASCII")
    }

    private fun writeBomJson(out: java.io.OutputStream, json: String) {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        writeResponse(out, 200, "OK", "application/json; charset=UTF-8", bom + json.toByteArray(StandardCharsets.UTF_8))
    }

    private fun writeText(out: java.io.OutputStream, code: Int, contentType: String, body: String) {
        writeResponse(out, code, if (code == 200) "OK" else "ERR", contentType, body.toByteArray(StandardCharsets.UTF_8))
    }

    private fun writeResponse(
        out: java.io.OutputStream,
        code: Int,
        reason: String,
        contentType: String,
        body: ByteArray,
        extraHeaders: List<String> = emptyList()
    ) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 $code $reason\r\n")
        sb.append("Content-Type: $contentType\r\n")
        sb.append("Content-Length: ${body.size}\r\n")
        sb.append("Connection: close\r\n")
        extraHeaders.forEach { sb.append(it).append("\r\n") }
        sb.append("\r\n")
        out.write(sb.toString().toByteArray(StandardCharsets.US_ASCII))
        if (body.isNotEmpty()) out.write(body)
    }

    private fun buildCourtHtml(tcode: String, hours: List<Pair<Int, String>>, price: Int, salesCode: String): String {
        val sb = StringBuilder("<ul><li class='choice'>선택</li><li class='time'>시간</li></ul>")
        hours.forEachIndexed { i, (h, status) ->
            val idx = i + 1
            val sStr = "%02d".format(h)
            val eStr = "%02d".format(h + 1)
            when (status) {
                "clean" -> sb.append("<ul><li><input type='hidden' name='ct_chk[]' id='select_${tcode}_$idx' value='$i,$tcode' disabled=''></li><li class='cc_red'>$sStr:00 ~ $eStr:00<br><span>클리닝타임</span></li></ul>")
                "closed" -> sb.append("<ul><li><input type='hidden' name='ct_chk[]' id='select_${tcode}_$idx' value='$i,$tcode' disabled=''></li><li>$sStr:00 ~ $eStr:00</li></ul>")
                else -> sb.append(
                    "<ul><li class='check_box'><input type='checkbox' name='ct_chk[]' id='select_${tcode}_$idx' value='$i,$tcode' /></li>" +
                        "<li class='chk_t'>$sStr:00 ~ $eStr:00</li>" +
                        "<input type='hidden' name='start_time[]' value='${sStr}00' />" +
                        "<input type='hidden' name='end_time[]' value='${eStr}00' />" +
                        "<input type='hidden' name='sales_code[]' value='$salesCode' />" +
                        "<input type='hidden' name='gijun_inwon[]' value='0' />" +
                        "<input type='hidden' name='vat_yn[]' value='N' />" +
                        "<input type='hidden' name='use_time[]' value='1' />" +
                        "<input type='hidden' name='unit_price[]' value='$price' />" +
                        "<input type='hidden' name='sports_stime_${tcode}_$idx' value='$sStr' />" +
                        "<input type='hidden' name='sports_etime_${tcode}_$idx' value='$eStr' />" +
                        "<input type='hidden' name='sports_s_${tcode}_$idx' value='${sStr}00' /></ul>"
                )
            }
        }
        return sb.toString()
    }

    private fun parseForm(raw: String): Map<String, String> =
        raw.split("&").mapNotNull { kv ->
            val idx = kv.indexOf('=')
            if (idx <= 0) null else URLDecoder.decode(kv.substring(0, idx), "UTF-8") to URLDecoder.decode(kv.substring(idx + 1), "UTF-8")
        }.toMap()

    private fun httpDateNow(): String =
        SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("GMT")
        }.format(Date())

    override fun close() {
        running.set(false)
        runCatching { serverSocket.close() }
        pool.shutdownNow()
    }
}

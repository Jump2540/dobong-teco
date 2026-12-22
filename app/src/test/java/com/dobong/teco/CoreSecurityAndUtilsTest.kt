package com.dobong.teco

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.Charset
import java.util.Base64

class CoreSecurityAndUtilsTest {

    private class MemVaultStore : VaultStore {
        private val map = mutableMapOf<String, String>()
        override fun getString(key: String): String? = map[key]
        override fun putString(key: String, value: String) { map[key] = value }
        override fun remove(key: String) { map.remove(key) }
        override fun keys(): Set<String> = map.keys.toSet()
    }

    private class SimpleCipher : SecretCipher {
        override fun encrypt(plainText: String): String =
            "v1:" + Base64.getEncoder().encodeToString(plainText.toByteArray(Charsets.UTF_8))
        override fun decrypt(cipherPayload: String): String =
            String(Base64.getDecoder().decode(cipherPayload.removePrefix("v1:")), Charsets.UTF_8)
    }

    @Test
    fun credentialVaultRoundTripMaskingAndCorruptionRecovery() {
        val store = MemVaultStore()
        val vault = CredentialVault(store, SimpleCipher())
        vault.saveCredentials("Acc-1", userId = "alice", userPw = "secret", phpsessid = "1234567890abcdef", memberFieldsJson = """{"member_id":"alice"}""")

        val st = vault.getStatus("Acc-1")
        assertTrue(st.hasPassword)
        assertTrue(st.hasSession)
        assertTrue(st.hasMemberFields)
        assertEquals("1234...cdef", st.maskedSession)

        store.putString(CredentialVault.keyFor("Acc-2"), "corrupted_payload")
        val bad = vault.getStatus("Acc-2")
        assertTrue(bad.decryptError)
        assertTrue(vault.resetCorruptAccount("Acc-2"))
        assertFalse(vault.getStatus("Acc-2").decryptError)
    }

    @Test
    fun endpointConfigPinsDobongHostsAndAdjustsClockSkew() {
        assertEquals("https://yeyak.dobongsiseol.or.kr", ServerEndpointConfig.validateDobongUrl("https://yeyak.dobongsiseol.or.kr/"))
        assertTrue(runCatching { ServerEndpointConfig.validateDobongUrl("https://evil.example.com") }.isFailure)
        assertTrue(runCatching { ServerEndpointConfig.validateDobongUrl("http://yeyak.dobongsiseol.or.kr") }.isFailure)
        assertTrue(runCatching { ServerEndpointConfig.validateDobongUrl("http://127.0.0.1:8080", allowLoopbackHttp = false) }.isFailure)
        assertEquals("http://127.0.0.1:8080", ServerEndpointConfig.validateDobongUrl("http://127.0.0.1:8080", allowLoopbackHttp = true))

        assertTrue(ServerEndpointConfig.isAllowedDiscordWebhook("https://discord.com/api/webhooks/123/abc"))
        assertFalse(ServerEndpointConfig.isAllowedDiscordWebhook("https://evil.com/api/webhooks/123/abc"))

        val ep = ServerEndpointConfig(clockSkewMs = 350L, clockSyncEnabled = true)
        assertEquals(9650L, ep.adjustTargetForClockSkew(10_000L))
        assertEquals(10_000L, ep.estimateRawTargetFromAdjusted(9650L))
    }

    @Test
    fun charsetDecoderHandlesBomUtf8AndMs949() {
        val bomUtf8 = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + """{"ok":true}""".toByteArray(Charsets.UTF_8)
        assertEquals("""{"ok":true}""", HttpCharsetDecoder.decode(bomUtf8))

        val ms949 = "도봉테니스".toByteArray(Charset.forName("MS949"))
        assertEquals("도봉테니스", HttpCharsetDecoder.decode(ms949))
    }

    @Test
    fun fileSafetyAndJsBridgeSerializerPreventInjection() {
        val safe = FileSafety.sanitizeFileName("../../evil/backup?.json", ".json")
        assertFalse(safe.contains(".."))
        assertFalse(safe.contains("/"))
        assertTrue(safe.endsWith(".json"))

        val tmp = File(System.getProperty("java.io.tmpdir"), "dobong_teco_fs_test").apply { mkdirs() }
        val resolved = FileSafety.resolveWithinDirectory(tmp, "../../escape.json", ".json")
        assertTrue(resolved.canonicalPath.startsWith(tmp.canonicalPath))

        val call = JsBridgeSerializer.buildCall("onBatchReport", """{"msg":"</script>\u2028hi"}""")
        assertTrue(call.contains("<\\/script>"))
        assertTrue(call.contains("\\u2028"))
    }

    @Test
    fun runtimePolicyClassification() {
        val opt = AndroidRuntimePolicy.classifyPolicyStatus(35, "15", "Google", "google", "Pixel 9", true, true, true, false, false, false, 10, "ALARM_CLOCK", "")
        assertEquals("OPTIMAL", opt.executionTier)

        val deg = AndroidRuntimePolicy.classifyPolicyStatus(35, "15", "Samsung", "samsung", "SM-S928N", false, true, true, false, false, false, 20, "ALARM_CLOCK", "")
        assertEquals("DEGRADED", deg.executionTier)
        assertTrue(deg.oemGuideTitle.contains("삼성"))

        val blk = AndroidRuntimePolicy.classifyPolicyStatus(35, "15", "Google", "google", "Pixel 9", true, true, true, false, false, true, 45, "", "")
        assertEquals("BLOCKED", blk.executionTier)
    }
}

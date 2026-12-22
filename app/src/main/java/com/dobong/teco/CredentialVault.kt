package com.dobong.teco

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class AccountSecrets(
    val userId: String,
    val userPw: String,
    val phpsessid: String,
    val memberFieldsJson: String = "{}",
    val updatedAt: Long = 0L
)

data class AccountSecretStatus(
    val hasPassword: Boolean,
    val hasSession: Boolean,
    val hasMemberFields: Boolean,
    val maskedSession: String,
    val updatedAtMs: Long = 0L,
    val decryptError: Boolean = false,
    val decryptErrorDetail: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("hasPassword", hasPassword)
        put("hasSession", hasSession)
        put("hasMemberFields", hasMemberFields)
        put("maskedSession", maskedSession)
        put("updatedAtMs", updatedAtMs)
        put("decryptError", decryptError)
        put("recoveryRequired", decryptError)
        put("errorMessage", decryptErrorDetail)
    }
}

private data class DecryptRecordResult(
    val secrets: AccountSecrets?,
    val corruptPayloadPresent: Boolean = false,
    val errorDetail: String = ""
)

interface SecretCipher {
    fun encrypt(plainText: String): String
    fun decrypt(cipherPayload: String): String
}

interface VaultStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
    fun keys(): Set<String>
}

class SharedPrefsVaultStore(private val prefs: SharedPreferences) : VaultStore {
    override fun getString(key: String): String? = prefs.getString(key, null)
    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).commit()
    }
    override fun remove(key: String) {
        prefs.edit().remove(key).commit()
    }
    override fun keys(): Set<String> = prefs.all.keys.toSet()
}

class AndroidKeystoreSecretCipher(
    private val alias: String = KEY_ALIAS
) : SecretCipher {

    @Volatile
    private var cachedKey: SecretKey? = null

    private fun getOrCreateKey(): SecretKey {
        cachedKey?.let { return it }
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(alias, null) as? SecretKey
        if (existing != null) {
            cachedKey = existing
            return existing
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey().also { cachedKey = it }
    }

    override fun encrypt(plainText: String): String {
        return try {
            encryptWithKey(getOrCreateKey(), plainText)
        } catch (firstError: Exception) {
            if (!isRecoverableKeystoreError(firstError)) throw firstError
            deleteAliasQuietly()
            encryptWithKey(getOrCreateKey(), plainText)
        }
    }

    private fun encryptWithKey(secretKey: SecretKey, plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
        val combined = ByteArray(iv.size + encrypted.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(encrypted, 0, combined, iv.size, encrypted.size)
        return PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun deleteAliasQuietly() {
        cachedKey = null
        runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (ks.containsAlias(alias)) ks.deleteEntry(alias)
        }
    }

    private fun isRecoverableKeystoreError(t: Throwable): Boolean =
        t is java.security.UnrecoverableKeyException ||
            t is java.security.InvalidKeyException ||
            t is java.security.KeyStoreException ||
            t.javaClass.name.contains("KeyPermanentlyInvalidatedException")

    override fun decrypt(cipherPayload: String): String {
        require(cipherPayload.startsWith(PREFIX)) { "Invalid vault payload header" }
        val combined = Base64.decode(cipherPayload.removePrefix(PREFIX), Base64.NO_WRAP)
        require(combined.size > GCM_IV_LENGTH) { "Corrupted vault payload" }
        val iv = combined.copyOfRange(0, GCM_IV_LENGTH)
        val ciphertext = combined.copyOfRange(GCM_IV_LENGTH, combined.size)
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
        } catch (e: Exception) {
            if (isRecoverableKeystoreError(e)) cachedKey = null
            throw e
        }
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "com.dobong.teco.vault.aes256"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val PREFIX = "v1:"
        private const val GCM_IV_LENGTH = 12
        private const val GCM_TAG_BITS = 128
    }
}

/**
 * Hardware-backed encrypted credential vault keeping passwords, PHPSESSID cookies,
 * and parsed #reservation_form member metadata strictly out of WebView localStorage.
 */
class CredentialVault(
    private val store: VaultStore,
    private val cipher: SecretCipher
) {
    private val statusCache = ConcurrentHashMap<String, Pair<String?, AccountSecretStatus>>()

    fun saveCredentials(
        accountId: String,
        userId: String? = null,
        userPw: String? = null,
        phpsessid: String? = null,
        memberFieldsJson: String? = null
    ) {
        val canonicalId = normalizeAccountId(accountId)
        if (canonicalId.isBlank()) return
        synchronized(VAULT_LOCK) {
            val existing = getCredentialsLocked(canonicalId)
            val nextUserId = if (!userId.isNullOrBlank()) userId.trim() else (existing?.userId ?: "")
            val nextPw = if (!userPw.isNullOrBlank()) userPw else (existing?.userPw ?: "")
            val nextPhp = if (phpsessid != null) phpsessid.trim() else (existing?.phpsessid ?: "")
            val nextMember = if (!memberFieldsJson.isNullOrBlank()) {
                memberFieldsJson.trim()
            } else {
                existing?.memberFieldsJson ?: "{}"
            }
            val nowMs = System.currentTimeMillis()
            val json = JSONObject().apply {
                put("userId", nextUserId)
                put("userPw", nextPw)
                put("phpsessid", nextPhp)
                put("memberFieldsJson", nextMember)
                put("updatedAt", nowMs)
            }
            val encrypted = cipher.encrypt(json.toString())
            store.putString(keyFor(canonicalId), encrypted)
            statusCache[canonicalId] = encrypted to AccountSecretStatus(
                hasPassword = nextPw.isNotBlank(),
                hasSession = nextPhp.isNotBlank(),
                hasMemberFields = hasMeaningfulMemberFields(nextMember),
                maskedSession = maskToken(nextPhp),
                updatedAtMs = nowMs
            )
        }
    }

    fun updateSession(accountId: String, phpsessid: String, memberFieldsJson: String? = null) {
        saveCredentials(
            accountId = accountId,
            phpsessid = phpsessid.trim(),
            memberFieldsJson = memberFieldsJson
        )
    }

    fun clearSession(accountId: String) {
        saveCredentials(accountId = accountId, phpsessid = "", memberFieldsJson = "{}")
    }

    fun getCredentials(accountId: String): AccountSecrets? {
        val canonicalId = normalizeAccountId(accountId)
        if (canonicalId.isBlank()) return null
        return synchronized(VAULT_LOCK) { getCredentialsLocked(canonicalId) }
    }

    private fun getCredentialsLocked(canonicalId: String): AccountSecrets? {
        val res = decryptRecordWithStatus(keyFor(canonicalId))
        if (res.corruptPayloadPresent && res.secrets == null) {
            val raw = store.getString(keyFor(canonicalId))
            statusCache[canonicalId] = raw to AccountSecretStatus(
                hasPassword = false,
                hasSession = false,
                hasMemberFields = false,
                maskedSession = "",
                decryptError = true,
                decryptErrorDetail = res.errorDetail
            )
        }
        return res.secrets
    }

    private fun decryptRecordWithStatus(storageKey: String): DecryptRecordResult {
        val encoded = store.getString(storageKey) ?: return DecryptRecordResult(null)
        return try {
            val obj = JSONObject(cipher.decrypt(encoded))
            DecryptRecordResult(
                AccountSecrets(
                    userId = obj.optString("userId", ""),
                    userPw = obj.optString("userPw", ""),
                    phpsessid = obj.optString("phpsessid", ""),
                    memberFieldsJson = obj.optString("memberFieldsJson", "{}"),
                    updatedAt = obj.optLong("updatedAt", 0L)
                )
            )
        } catch (e: Exception) {
            DecryptRecordResult(
                secrets = null,
                corruptPayloadPresent = true,
                errorDetail = "Keystore 복호화 오류 (${e.javaClass.simpleName}) — 재로그인 필요"
            )
        }
    }

    fun getStatus(accountId: String): AccountSecretStatus {
        val canonicalId = normalizeAccountId(accountId)
        if (canonicalId.isBlank()) return AccountSecretStatus(false, false, false, "")
        return synchronized(VAULT_LOCK) {
            val raw = store.getString(keyFor(canonicalId))
            val cached = statusCache[canonicalId]
            if (cached != null && cached.first == raw) {
                return@synchronized cached.second
            }
            val res = decryptRecordWithStatus(keyFor(canonicalId))
            val status = if (res.secrets != null) {
                AccountSecretStatus(
                    hasPassword = res.secrets.userPw.isNotBlank(),
                    hasSession = res.secrets.phpsessid.isNotBlank(),
                    hasMemberFields = hasMeaningfulMemberFields(res.secrets.memberFieldsJson),
                    maskedSession = maskToken(res.secrets.phpsessid),
                    updatedAtMs = res.secrets.updatedAt
                )
            } else if (res.corruptPayloadPresent) {
                AccountSecretStatus(
                    hasPassword = false,
                    hasSession = false,
                    hasMemberFields = false,
                    maskedSession = "",
                    decryptError = true,
                    decryptErrorDetail = res.errorDetail
                )
            } else {
                AccountSecretStatus(false, false, false, "")
            }
            statusCache[canonicalId] = raw to status
            status
        }
    }

    fun deleteCredentials(accountId: String): Boolean {
        val canonicalId = normalizeAccountId(accountId)
        if (canonicalId.isBlank()) return false
        synchronized(VAULT_LOCK) {
            store.remove(keyFor(canonicalId))
            statusCache.remove(canonicalId)
        }
        return true
    }

    fun resetCorruptAccount(accountId: String): Boolean = deleteCredentials(accountId)

    private fun hasMeaningfulMemberFields(jsonStr: String): Boolean {
        val obj = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return false
        return obj.optString("member_id", "").isNotBlank() ||
            obj.optString("member_code", "").isNotBlank()
    }

    companion object {
        private const val PREFS_NAME = "dobong_teco_secure_vault"
        private const val KEY_PREFIX = "acct_"
        private val VAULT_LOCK = Any()

        fun create(context: Context): CredentialVault {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return CredentialVault(SharedPrefsVaultStore(prefs), AndroidKeystoreSecretCipher())
        }

        fun keyFor(accountId: String): String = "$KEY_PREFIX${normalizeAccountId(accountId)}"

        fun normalizeAccountId(raw: String): String =
            raw.trim().lowercase().replace(Regex("[^a-z0-9_.-]"), "_").take(64)

        fun maskToken(token: String): String {
            val clean = token.trim()
            if (clean.isEmpty()) return ""
            if (clean.length <= 8) return "${clean.take(2)}***${clean.takeLast(2)}"
            return "${clean.take(4)}...${clean.takeLast(4)}"
        }
    }
}

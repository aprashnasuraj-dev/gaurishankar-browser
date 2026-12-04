package com.gaurishankar.browser.security

/** No custom cipher implementations live here; Android adapters use Keystore-backed authenticated encryption. */
enum class DataSensitivity { PUBLIC, USER_CONTENT, SENSITIVE }

data class RetentionPolicy(
    val maxAgeMs: Long?,
    val maxEntries: Int?,
    val pinnedItemsExempt: Boolean = true,
) {
    init {
        require(maxAgeMs == null || maxAgeMs >= 0)
        require(maxEntries == null || maxEntries >= 0)
    }
}

data class EncryptedPayload(
    val algorithm: String,
    val keyAlias: String,
    val nonce: ByteArray,
    val ciphertext: ByteArray,
    val associatedData: ByteArray = byteArrayOf(),
)

interface KeyProvider {
    fun getOrCreateKeyAlias(purpose: String): String
    fun deleteKey(alias: String): Boolean
}

interface AuthenticatedEncryption {
    fun encrypt(keyAlias: String, plaintext: ByteArray, associatedData: ByteArray = byteArrayOf()): EncryptedPayload
    fun decrypt(payload: EncryptedPayload): ByteArray
}

/**
 * Conservative diagnostic/export redaction. Field names are normalized before matching so common
 * header, JSON and form naming conventions cannot bypass the credential filter.
 */
object RedactionPolicy {
    private val exactCredentialKeys = setOf(
        "authorization", "proxy_authorization", "cookie", "set_cookie",
        "password", "passwd", "passphrase", "pin", "otp", "one_time_password",
        "token", "access_token", "refresh_token", "id_token",
        "client_secret", "api_key", "apikey", "x_api_key",
        "session_id", "sessionid", "auth", "credential", "credentials",
    )

    private val sensitiveSuffixes = listOf(
        "_password", "_passwd", "_passphrase", "_secret", "_token",
        "_cookie", "_authorization", "_api_key", "_session_id",
    )

    fun shouldRedact(fieldName: String): Boolean {
        val normalized = normalize(fieldName)
        if (normalized in exactCredentialKeys) return true
        return sensitiveSuffixes.any(normalized::endsWith)
    }

    fun redactMap(input: Map<String, String>): Map<String, String> =
        input.mapValues { (key, value) -> if (shouldRedact(key)) "[REDACTED]" else value }

    private fun normalize(fieldName: String): String =
        fieldName.trim().lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
}

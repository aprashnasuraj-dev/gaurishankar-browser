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

object RedactionPolicy {
    private val credentialKeys = setOf(
        "authorization", "proxy-authorization", "cookie", "set-cookie", "password", "passwd",
        "token", "access_token", "refresh_token", "client_secret", "otp", "one_time_password"
    )

    fun shouldRedact(fieldName: String): Boolean = fieldName.trim().lowercase() in credentialKeys

    fun redactMap(input: Map<String, String>): Map<String, String> =
        input.mapValues { (key, value) -> if (shouldRedact(key)) "[REDACTED]" else value }
}

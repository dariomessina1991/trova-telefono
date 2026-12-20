package com.trovatelefono.crypto

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Credenziali di un proprietario: un segreto casuale di 32 byte.
 *
 * Dal segreto si ricavano:
 *  - [groupId], l'identificativo pubblico (non indovinabile) del gruppo sul backend;
 *  - una chiave AES-256 con cui tutti i dati sono cifrati end-to-end, così il backend
 *    vede solo testo cifrato.
 */
class GroupCrypto(val secret: ByteArray) {
    init {
        require(secret.size == SECRET_SIZE) { "Il segreto deve essere di $SECRET_SIZE byte" }
    }

    val groupId: String = hex(sha256("trovatelefono-group".toByteArray() + secret)).take(32)
    private val key = SecretKeySpec(sha256("trovatelefono-key".toByteArray() + secret), "AES")

    /** Cifra [plain] e restituisce `base64(nonce || testo cifrato || tag)`. */
    fun encrypt(plain: String): String = Base64.getEncoder().encodeToString(seal(key, plain.toByteArray()))

    /** Decifra; lancia un'eccezione se il dato è stato alterato o la chiave è sbagliata. */
    fun decrypt(blob: String): String = String(open(key, Base64.getDecoder().decode(blob)))

    fun secretBase64(): String = Base64.getEncoder().encodeToString(secret)

    companion object {
        const val SECRET_SIZE = 32
        private const val NONCE_SIZE = 12
        private val random = SecureRandom()

        fun newOwner(): GroupCrypto = GroupCrypto(ByteArray(SECRET_SIZE).also { random.nextBytes(it) })

        fun fromBase64(s: String): GroupCrypto = GroupCrypto(Base64.getDecoder().decode(s))

        fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

        fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }

        fun seal(key: SecretKeySpec, plain: ByteArray): ByteArray {
            val nonce = ByteArray(NONCE_SIZE).also { random.nextBytes(it) }
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce))
            return nonce + c.doFinal(plain)
        }

        fun open(key: SecretKeySpec, data: ByteArray): ByteArray {
            require(data.size > NONCE_SIZE) { "Dato troppo corto" }
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, NONCE_SIZE))
            return c.doFinal(data, NONCE_SIZE, data.size - NONCE_SIZE)
        }
    }
}

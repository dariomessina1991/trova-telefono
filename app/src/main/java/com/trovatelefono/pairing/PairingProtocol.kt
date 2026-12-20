package com.trovatelefono.pairing

import com.trovatelefono.crypto.GroupCrypto
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.AEADBadTagException
import javax.crypto.KeyAgreement
import javax.crypto.spec.SecretKeySpec

/**
 * Protocollo di registrazione fra un dispositivo già registrato ("host") e uno nuovo
 * ("joiner"), sulla stessa rete locale.
 *
 * 1. Entrambi inviano una chiave pubblica EC P-256 effimera.
 * 2. La chiave di sessione è SHA-256(ECDH || PIN || chiavi pubbliche): il PIN a 6 cifre,
 *    mostrato sullo schermo dell'host e digitato sul nuovo dispositivo, garantisce che
 *    chi si collega abbia davvero visto l'host (vicinanza fisica) e blocca chi si mette
 *    in mezzo sulla rete senza conoscerlo.
 * 3. Il joiner invia, cifrati, il proprio id e nome: se il PIN è sbagliato l'host non
 *    riesce a decifrarli e chiude.
 * 4. L'host invia, cifrato, il [Payload] con le credenziali del proprietario.
 */
object PairingProtocol {
    private const val MAGIC = 0x54524f56 // "TROV"
    private const val VERSION = 1
    private const val MAX_MESSAGE = 16 * 1024

    class WrongPinException : IOException("PIN errato")

    /** Dati che l'host consegna al nuovo dispositivo (JSON, cifrato in transito). */
    data class Joiner(val deviceId: String, val deviceName: String)

    fun newPin(random: SecureRandom = SecureRandom()): String = "%06d".format(random.nextInt(1_000_000))

    /** Lato host. Restituisce i dati del dispositivo che si è registrato. */
    fun runHost(input: DataInputStream, output: DataOutputStream, pin: String, payloadJson: String): Joiner {
        val kp = keyPair()
        writeHello(output, kp.public)
        val peer = readHello(input)
        val key = sessionKey(kp, peer, pin, kp.public, peer)

        val joinerJson = try {
            String(GroupCrypto.open(key, readFrame(input)))
        } catch (e: AEADBadTagException) {
            throw WrongPinException()
        }
        writeFrame(output, GroupCrypto.seal(key, payloadJson.toByteArray()))
        val parts = joinerJson.split('\n', limit = 2)
        return Joiner(parts[0], parts.getOrElse(1) { "" })
    }

    /** Lato nuovo dispositivo. Restituisce il payload JSON ricevuto dall'host. */
    fun runJoiner(input: DataInputStream, output: DataOutputStream, pin: String, me: Joiner): String {
        val kp = keyPair()
        val peer = readHello(input)
        writeHello(output, kp.public)
        val key = sessionKey(kp, peer, pin, peer, kp.public)

        writeFrame(output, GroupCrypto.seal(key, "${me.deviceId}\n${me.deviceName}".toByteArray()))
        val reply = try {
            readFrame(input)
        } catch (e: IOException) {
            // L'host chiude la connessione quando il PIN non corrisponde.
            throw WrongPinException()
        }
        return try {
            String(GroupCrypto.open(key, reply))
        } catch (e: AEADBadTagException) {
            throw WrongPinException()
        }
    }

    private fun keyPair() = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()

    private fun sessionKey(
        kp: java.security.KeyPair, peer: PublicKey, pin: String, hostPub: PublicKey, joinerPub: PublicKey,
    ): SecretKeySpec {
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(kp.private)
        ka.doPhase(peer, true)
        val shared = ka.generateSecret()
        val material = "trovatelefono-pair".toByteArray() + shared + pin.toByteArray() +
            hostPub.encoded + joinerPub.encoded
        return SecretKeySpec(GroupCrypto.sha256(material), "AES")
    }

    private fun writeHello(out: DataOutputStream, pub: PublicKey) {
        out.writeInt(MAGIC)
        out.writeInt(VERSION)
        writeFrame(out, pub.encoded)
    }

    private fun readHello(input: DataInputStream): PublicKey {
        if (input.readInt() != MAGIC) throw IOException("Non è un dispositivo Trova Telefono")
        val v = input.readInt()
        if (v != VERSION) throw IOException("Versione dell'app diversa ($v): aggiorna entrambi i dispositivi")
        return KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(readFrame(input)))
    }

    private fun writeFrame(out: DataOutputStream, data: ByteArray) {
        out.writeInt(data.size)
        out.write(data)
        out.flush()
    }

    private fun readFrame(input: DataInputStream): ByteArray {
        val n = input.readInt()
        if (n <= 0 || n > MAX_MESSAGE) throw IOException("Messaggio non valido")
        return ByteArray(n).also { input.readFully(it) }
    }
}

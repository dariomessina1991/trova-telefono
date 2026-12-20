package com.trovatelefono.pairing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class PairingProtocolTest {
    private class Ends {
        val hostOut = PipedOutputStream()
        val joinerIn = PipedInputStream(hostOut, 65536)
        val joinerOut = PipedOutputStream()
        val hostIn = PipedInputStream(joinerOut, 65536)
    }

    private fun run(hostPin: String, joinerPin: String): Pair<Result<PairingProtocol.Joiner>, Result<String>> {
        val e = Ends()
        val hostResult = AtomicReference<Result<PairingProtocol.Joiner>>()
        val t = thread {
            hostResult.set(runCatching {
                PairingProtocol.runHost(DataInputStream(e.hostIn), DataOutputStream(e.hostOut), hostPin, """{"secret":"abc"}""")
            })
            e.hostOut.close() // come la chiusura del socket
        }
        val joinerResult = runCatching {
            PairingProtocol.runJoiner(DataInputStream(e.joinerIn), DataOutputStream(e.joinerOut), joinerPin,
                PairingProtocol.Joiner("id123", "Pixel di prova"))
        }
        e.joinerOut.close()
        t.join(10_000)
        return hostResult.get() to joinerResult
    }

    @Test
    fun pinGiustoConsegnaLeCredenziali() {
        val (host, joiner) = run("123456", "123456")
        assertEquals("""{"secret":"abc"}""", joiner.getOrThrow())
        assertEquals(PairingProtocol.Joiner("id123", "Pixel di prova"), host.getOrThrow())
    }

    @Test
    fun pinSbagliatoNonConsegnaNulla() {
        val (host, joiner) = run("123456", "654321")
        assertTrue(host.exceptionOrNull() is PairingProtocol.WrongPinException)
        assertTrue(joiner.exceptionOrNull() is PairingProtocol.WrongPinException)
    }

    @Test
    fun pinSempreDiSeiCifre() {
        repeat(100) { assertTrue(PairingProtocol.newPin().matches(Regex("\\d{6}"))) }
    }
}

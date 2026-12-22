package com.trovatelefono.crypto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class GroupCryptoTest {
    @Test
    fun cifraEDecifra() {
        val g = GroupCrypto.newOwner()
        val blob = g.encrypt("ciao mondo")
        assertNotEquals("ciao mondo", blob)
        assertEquals("ciao mondo", g.decrypt(blob))
    }

    @Test
    fun stessoSegretoStessoGruppo() {
        val a = GroupCrypto.newOwner()
        val b = GroupCrypto.fromBase64(a.secretBase64())
        assertEquals(a.groupId, b.groupId)
        assertEquals("x", b.decrypt(a.encrypt("x")))
        assertEquals(32, a.groupId.length)
    }

    @Test
    fun altroProprietarioNonLegge() {
        val a = GroupCrypto.newOwner()
        val b = GroupCrypto.newOwner()
        assertNotEquals(a.groupId, b.groupId)
        assertThrows(Exception::class.java) { b.decrypt(a.encrypt("segreto")) }
    }
}

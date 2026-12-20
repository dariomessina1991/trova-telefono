package com.trovatelefono.backend

import org.junit.Assert.assertEquals
import org.junit.Test

class ModelsTest {
    @Test
    fun statoAndataERitorno() {
        val s = DeviceState("id", "Pixel", 45.1, 9.2, 12f, LocationSource.GPS, 1000L, 80, true, "Wi-Fi", true, null, 2000L)
        assertEquals(s, DeviceState.fromJson(s.toJson()))
    }

    @Test
    fun statoSenzaPosizione() {
        val s = DeviceState("id", "Tablet", null, null, null, LocationSource.NONE, null, null, false, null, false, null, 5L)
        assertEquals(s, DeviceState.fromJson(s.toJson()))
    }

    @Test
    fun comando() {
        val c = Command(CommandType.RING, "a", "Telefono", 123L)
        assertEquals(c, Command.fromJson(c.toJson()))
    }
}

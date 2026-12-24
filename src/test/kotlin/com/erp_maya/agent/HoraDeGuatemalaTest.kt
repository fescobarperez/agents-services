package com.erp_maya.agent

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone

/** El servidor corre en UTC; TINO tiene que contar los días de Guatemala. */
class HoraDeGuatemalaTest {

    private val original = TimeZone.getDefault()

    @AfterEach
    fun restaurar() = TimeZone.setDefault(original)

    @Test
    fun `una cotizacion que vence hoy sigue vigente en la noche`() {
        // 23 de diciembre, 22:30 en Guatemala.
        val noche = Instant.parse("2026-12-24T04:30:00Z")
        val vence = LocalDate.of(2026, 12, 23)
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        assertTrue(vence.isBefore(LocalDate.ofInstant(noche, ZoneId.systemDefault())))

        usarHoraDeGuatemala()

        assertEquals("America/Guatemala", ZoneId.systemDefault().id)
        assertFalse(vence.isBefore(LocalDate.ofInstant(noche, ZoneId.systemDefault())))
    }
}

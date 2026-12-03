package com.erp_maya.agent.personal

import com.erp_maya.agent.erp.client.ErpConfiguration
import com.erp_maya.agent.erp.client.ErpHttpClientProvider
import com.erp_maya.agent.erp.client.ErpStaffService
import com.erp_maya.agent.erp.client.Personal
import io.micronaut.http.HttpResponse
import io.micronaut.http.HttpStatus
import io.micronaut.http.client.exceptions.HttpClientResponseException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.Instant

/** Reconocer al personal por su numero: lo que pregunta al ERP y cuanto lo recuerda. */
class ErpStaffServiceTest {

    private var reloj: Instant = Instant.parse("2026-12-01T15:00:00Z")
    private val preguntas = mutableListOf<String>()
    private val respuestas = mutableMapOf<String, () -> Personal>()

    private val config = ErpConfiguration().apply { serviceKey = "llave" }

    // El cliente HTTP no se usa: `solicitar` esta reemplazado.
    private val servicio = object : ErpStaffService(config, ErpHttpClientProvider(config)) {
        override fun ahora(): Instant = reloj
        override fun solicitar(tenantId: Long, digitos: String): Personal {
            preguntas += "$tenantId:$digitos"
            return (respuestas[digitos] ?: { throw HttpClientResponseException("no", HttpResponse.status<Any>(HttpStatus.NOT_FOUND)) })()
        }
    }

    @Test
    fun `reconoce al usuario y lo recuerda hasta poco antes de que venza su token`() {
        respuestas["50255551234"] = { Personal(7, "Ana López", "Médico", "tok", vigencia = 900) }
        assertEquals(7L, servicio.identificar(1, "+502 5555-1234")?.userId)
        assertEquals(7L, servicio.identificar(1, "50255551234")?.userId)
        assertEquals(1, preguntas.size, "la segunda vez no pregunta")
        reloj = reloj.plusSeconds(841)
        servicio.identificar(1, "50255551234")
        assertEquals(2, preguntas.size, "cerca de vencer, pregunta otra vez")
    }

    @Test
    fun `un numero que no es del personal se recuerda unos minutos`() {
        assertNull(servicio.identificar(1, "50299998888"))
        assertNull(servicio.identificar(1, "50299998888"))
        assertEquals(1, preguntas.size)
        reloj = reloj.plusSeconds(ErpStaffService.NO_SEGUNDOS + 1)
        servicio.identificar(1, "50299998888")
        assertEquals(2, preguntas.size)
    }

    @Test
    fun `si el ERP falla se atiende como cliente y no se recuerda`() {
        respuestas["50211112222"] = { throw HttpClientResponseException("caido", HttpResponse.status<Any>(HttpStatus.BAD_GATEWAY)) }
        assertNull(servicio.identificar(1, "50211112222"))
        assertNull(servicio.identificar(1, "50211112222"))
        assertEquals(2, preguntas.size)
    }

    @Test
    fun `cada empresa por separado y sin llave no pregunta`() {
        respuestas["50255551234"] = { Personal(7, "Ana", null, "tok") }
        servicio.identificar(1, "50255551234")
        servicio.identificar(2, "50255551234")
        assertEquals(listOf("1:50255551234", "2:50255551234"), preguntas)
        val sinLlave = object : ErpStaffService(ErpConfiguration(), ErpHttpClientProvider(ErpConfiguration())) {
            override fun solicitar(tenantId: Long, digitos: String): Personal = error("no debio preguntar")
        }
        assertNull(sinLlave.identificar(1, "50255551234"))
        assertNull(servicio.identificar(1, "123"), "un numero corto ni se pregunta")
    }
}

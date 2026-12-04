package com.erp_maya.agent.channel.planner

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Buscar en el catalogo del planificador por lo que pide el visitante (planner.js hace lo mismo al escribir). */
class PlannerBusquedaTest {

    private data class P(val nombre: String, val categoria: String?, val descripcion: String? = null)

    private val colonial = P("Pérgola Corredor Colonial", "Pérgolas y Terrazas", "Corredor techado con vigas de madera.")
    private val aluminio = P("Pérgola Moderna", "Pérgolas y Terrazas", "Estructura de aluminio con techo de policarbonato.")
    private val deck = P("Deck de Madera", "Pisos exteriores", "Tablones de pino tratado.")
    private val mesa = P("Mesa de comedor", "Muebles", "Madera maciza.")
    private val todos = listOf(colonial, aluminio, deck, mesa)

    private fun buscar(texto: String) =
        PlannerBusqueda.buscar(texto, todos) { PlannerBusqueda.Campos(it.nombre, it.categoria, it.descripcion) }

    @Test
    fun `sin tildes ni mayusculas y por el comienzo de la palabra`() {
        assertEquals(listOf(colonial, aluminio), buscar("pergola"))
        assertEquals(listOf(colonial, aluminio), buscar("PÉRG"), "mientras escribe ya encuentra")
        assertEquals(listOf(colonial, aluminio), buscar("pérgolas"), "el plural encuentra el singular")
        assertEquals(listOf(deck), buscar("decks"))
        assertTrue(buscar("deckzz").isEmpty(), "solo «s» o «es» cuentan como plural")
    }

    @Test
    fun `gana el que cumple mas palabras y primero el que las tiene en el nombre`() {
        assertEquals(listOf(aluminio), buscar("pérgola de aluminio"))
        // «madera» esta en el nombre del deck y en la descripcion de la mesa y la pergola colonial.
        assertEquals(listOf(deck, colonial, mesa), buscar("madera"))
        assertEquals(listOf(colonial), buscar("pérgolas de madera"))
    }

    @Test
    fun `las palabras vacias no buscan y sin nada que buscar no hay resultado`() {
        assertEquals(listOf("pergolas"), PlannerBusqueda.terminos("¿Qué pérgolas tienen para mí?"))
        assertEquals(listOf("deck"), PlannerBusqueda.terminos("¿Qué otros tipos de deck hay?"))
        assertTrue(buscar("¿qué tienen?").isEmpty())
        assertTrue(buscar("").isEmpty())
        assertTrue(buscar("cocina").isEmpty(), "nada coincide")
    }
}

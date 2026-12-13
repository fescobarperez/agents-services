package com.erp_maya.agent.channel.planner

import com.erp_maya.agent.channel.planner.PlannerFixtures.q
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.time.Instant

/** El WhatsApp al asesor: el diseño ya escrito, sin crear cotizacion. */
class PlannerContactoTest {

    private fun widget(lang: String = "es") = PlannerWidget(
        channelId = 1, tenantId = 7, publicKey = "pk_x", active = true, allowedOrigins = emptyList(), name = "MV",
        title = null, accentColor = null, lang = lang, locale = "es-GT",
        projectTypes = listOf(ProjectType("pergola", "Pérgola", 501)),
        fitThresholdPct = q("90"), retentionDays = 7, maxOptions = 10, contactWhatsapp = "50212345678",
    )

    private val sesion = PlannerSessionRow("ps_AbCdEfGhIjKlMnOpQrStUvWxYz012345", 1, 7, q("20000"), "pergola",
        mapOf("uso" to "Patio trasero"), "B", Instant.now(), Instant.now())

    private fun opcion(letra: String, total: String?, render: Long? = null) = PlannerOptionRow(
        letra, null, "pergola", "Pérgola · Dos aguas, Teja", null, OptionSpec(501),
        listOf(PlannerDetail("medidas", "Medidas", "4 × 3 × 2.4 m", PlannerDetail.SIZE), PlannerDetail("cubierta", "Cubierta", "Teja")),
        if (total == null) "review" else "priced", total?.let { q(it) }, null, null, emptyList(), q("20000"),
        renderStatus = render?.let { "ready" }, renderMediaId = render?.let { "wm_$it" }, renderJobId = render,
    )

    @Test
    fun `el mensaje lleva las marcas que dejo sobre la imagen`() {
        val b = opcion("B", "24800.00", render = 9)
        val t = PlannerContacto.mensaje(widget(), sesion, listOf(b), b, null, null, "GTQ", marcas = "1) abajo al centro: la isla toda en madera")
        assertTrue(t.contains("Notas: uso: Patio trasero\nMarcas en la imagen: 1) abajo al centro: la isla toda en madera\n"), t)
        assertTrue(PlannerContacto.mensaje(widget("en"), sesion, listOf(b), b, null, null, "GTQ", marcas = "1) x").contains("Marks on the image: 1) x"))
        assertFalse(PlannerContacto.mensaje(widget(), sesion, listOf(b), b, null, null, "GTQ").contains("Marcas"))
    }

    @Test
    fun `con render va lo esencial y el enlace a la pagina donde el asesor ve el detalle`() {
        val a = opcion("A", "16400.00", render = 3)
        val b = opcion("B", "24800.00", render = 9)
        val t = PlannerContacto.mensaje(widget(), sesion, listOf(a, b), b, "https://s.gt/v1/planner/d/Abc123XyZ9", "B", "GTQ", marcas = "1) x")
        assertEquals(
            """
            Hola, armé este proyecto en el planificador de su página y quiero hablar con un asesor.

            Proyecto: Pérgola
            Opción elegida: B — Q 24,800 (se pasa por Q 4,800)
            Presupuesto: Q 20,000
            Detalle y render: https://s.gt/v1/planner/d/Abc123XyZ9

            Ref. ABCDEFGH
            """.trimIndent(),
            t,
        )
        assertFalse(t.contains(sesion.id), "la sesion completa es una llave: no va en el mensaje")
        // El render de otra opción: se dice de cuál es.
        val otra = PlannerContacto.mensaje(widget(), sesion, listOf(a, b), b, "https://s.gt/v1/planner/d/Abc123XyZ9", "A", "GTQ")
        assertTrue(otra.contains("Detalle y render (A): https://s.gt/v1/planner/d/Abc123XyZ9"), otra)
        assertTrue(PlannerContacto.mensaje(widget("en"), sesion, listOf(b), b, "u", "B", "GTQ").contains("Details and render: u"))
    }

    @Test
    fun `sin render el detalle va en el mensaje`() {
        val a = opcion("A", "16400.00")
        val b = opcion("B", "24800.00")
        val t = PlannerContacto.mensaje(widget(), sesion, listOf(a, b), b, null, null, "GTQ")
        assertTrue(t.startsWith("Hola, armé este proyecto en el planificador"), t)
        assertTrue(t.contains("Presupuesto: Q 20,000"), t)
        assertTrue(t.contains("Proyecto: Pérgola"), t)
        assertTrue(t.contains("Opción elegida: B · Pérgola · Dos aguas, Teja — Q 24,800 (se pasa por Q 4,800)"), t)
        assertTrue(t.contains("Detalles: Medidas: 4 × 3 × 2.4 m; Cubierta: Teja"), t)
        assertTrue(t.contains("Notas: uso: Patio trasero"), t)
        assertTrue(t.contains("Otras opciones que vi: A · Q 16,400"), t)
        assertTrue(t.contains("Los precios son estimados del planificador."), t)
        assertTrue(t.contains("Ref. ABCDEFGH"), t)
        assertFalse(t.contains("Detalle y render"), t)
        assertFalse(t.contains(sesion.id), "la sesion completa es una llave: no va en el mensaje")
    }

    @Test
    fun `con el producto elegido y sin propuesta ya puede pasar con un asesor`() {
        // Un producto del catálogo (p7): no es un tipo fijo, su nombre llega aparte.
        val solo = sesion.copy(projectType = "p7", activeLetter = null)
        val t = PlannerContacto.mensaje(widget(), solo, emptyList(), null, null, null, "GTQ", "Cocina de Finca")
        assertTrue(t.startsWith("Hola, me interesa este proyecto del planificador"), t)
        assertTrue(t.contains("Proyecto: Cocina de Finca"), t)
        assertTrue(t.contains("Presupuesto: Q 20,000"), t)
        assertTrue(t.contains("Notas: uso: Patio trasero"), t)
        assertFalse(t.contains("Opción elegida"), t)
        assertFalse(t.contains("Otras opciones"), t)
        assertTrue(t.contains("Ref. ABCDEFGH"), t)
    }

    @Test
    fun `sin render ni presupuesto no inventa nada`() {
        val sin = sesion.copy(budget = null, notes = emptyMap())
        val t = PlannerContacto.mensaje(widget(), sin, listOf(opcion("A", null)), opcion("A", null), null, null, "GTQ")
        assertTrue(t.contains("Opción elegida: A · Pérgola · Dos aguas, Teja — precio por confirmar"), t)
        assertFalse(t.contains("Presupuesto"), t)
        assertFalse(t.contains("Render"), t)
        assertFalse(t.contains("Otras opciones"), t)
        assertFalse(t.contains("Notas"), t)
    }

    @Test
    fun `en ingles para un planificador en ingles`() {
        val t = PlannerContacto.mensaje(widget("en"), sesion, listOf(opcion("A", "16400.00")), opcion("A", "16400.00"), null, null, "GTQ")
        assertTrue(t.startsWith("Hi, I put together this project"), t)
        assertTrue(t.contains("Chosen option: A"), t)
        assertTrue(t.contains("(fits my budget)"), t)
    }

    @Test
    fun `el enlace de WhatsApp lleva el numero y el texto codificado`() {
        val e = PlannerContacto.enlace("50212345678", "Hola, Q 20,000\nRef. ABC")
        assertTrue(e.startsWith("https://wa.me/50212345678?text="), e)
        assertFalse(e.contains("+"), "los espacios van como %20, no como +")
        assertEquals("Hola, Q 20,000\nRef. ABC", URLDecoder.decode(e.substringAfter("text="), StandardCharsets.UTF_8))
    }

    @Test
    fun `el ultimo render es el de la cola mas nueva`() {
        val r = PlannerContacto.ultimoRender(listOf(opcion("A", "1.00", render = 9), opcion("B", "1.00", render = 4), opcion("C", "1.00")))
        assertEquals("A", r?.letter)
        assertNull(PlannerContacto.ultimoRender(listOf(opcion("A", "1.00"))))
    }

    @Test
    fun `un mensaje muy largo se recorta`() {
        val largo = sesion.copy(notes = (1..60).associate { "nota$it" to "x".repeat(40) })
        val t = PlannerContacto.mensaje(widget(), largo, listOf(opcion("A", "1.00")), opcion("A", "1.00"), null, null, "GTQ")
        assertEquals(PlannerContacto.MAX_TEXTO, t.length)
        assertTrue(t.endsWith("…"))
    }
}

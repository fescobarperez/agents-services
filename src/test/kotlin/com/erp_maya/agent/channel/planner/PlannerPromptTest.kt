package com.erp_maya.agent.channel.planner

import com.erp_maya.agent.channel.planner.PlannerFixtures.pergola
import com.erp_maya.agent.channel.planner.PlannerFixtures.q
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

/** Lo que el agente del planificador ve en cada turno y como se leen sus respuestas rapidas. */
class PlannerPromptTest {

    private val w = PlannerWidget(
        channelId = 1, tenantId = 7, publicKey = "pk_x", active = true, allowedOrigins = emptyList(), name = "MV",
        title = null, accentColor = null, lang = "es", locale = "es-GT",
        projectTypes = listOf(ProjectType("pergola", "Pérgola", 501), ProjectType("deck", "Deck", 502)),
        fitThresholdPct = q("90"), retentionDays = 7, maxOptions = 10,
    )

    private fun sesion(budget: String?, activa: String? = null, notas: Map<String, String> = emptyMap()) =
        PlannerSessionRow("ps_x", 1, 7, budget?.let { q(it) }, "pergola", notas, activa, Instant.now(), Instant.now())

    private val variantes = listOf(
        PlannerVariant(mapOf("luces" to "sin"), "Iluminación: Sin luces", q("21300.00")),
        PlannerVariant(mapOf("cubierta" to "policarbonato"), "Cubierta: Policarbonato", q("19900.00")),
    )

    private fun opcion(letra: String, total: String?, padre: String? = null) = PlannerOptionRow(
        letra, padre, "pergola", "Pérgola · Dos aguas, Teja", "Luces LED · 4 × 3 × 2.4 m",
        OptionSpec(501, 77, mapOf("ancho" to q("4")), mapOf("techo" to "dos_aguas", "cubierta" to "teja")),
        listOf(PlannerDetail("medidas", "Medidas", "4 × 3 × 2.4 m", PlannerDetail.SIZE), PlannerDetail("techo", "Techo", "Dos aguas")),
        if (total == null) "review" else "priced", total?.let { q(it) }, null, null, variantes, q("20000"),
    )

    @Test
    fun `el agente ve las marcas vigentes y sabe que son cambios para la propuesta nueva`() {
        val marcas = PlannerMarks("wm_b", "B", "wm_c", listOf(PlannerMark(1, "la cubierta en madera", listOf(listOf(0.5, 0.1)))))
        val conRender = opcion("B", "24800.00", "A").copy(renderStatus = PlannerService.RENDER_LISTO, renderMediaId = "wm_b")
        val t = PlannerPrompt.texto(w, sesion("20000", "B").copy(marks = marcas), listOf(opcion("A", "16400.00"), conRender), pergola(), "GTQ", rendersMax = 3)
        assertTrue(t.contains("- Marcas que dibujo con el lapiz sobre el render de la propuesta B (el siguiente render de esa propuesta, " +
            "o de una que salga de ella, las aplica): 1) arriba al centro: la cubierta en madera."), t)
        assertTrue(t.contains("13. Puede marcar con un lapiz"), t)
        // Ya salio otro render de B: esas marcas ya no estan en pantalla.
        val otro = PlannerPrompt.texto(w, sesion("20000", "B").copy(marks = marcas),
            listOf(conRender.copy(renderMediaId = "wm_nuevo")), pergola(), "GTQ", rendersMax = 3)
        assertFalse(otro.contains("Marcas que dibujo"), otro)
        // Sin renders no hay lapiz.
        assertFalse(PlannerPrompt.texto(w, sesion("20000"), emptyList(), pergola(), "GTQ").contains("13. "))
    }

    @Test
    fun `con un producto con foto sabe que el render parte de ella, sus marcas y cuando volvio a la original`() {
        val cocina = ProjectType("p504", "Cocina Bambú", 504, "Unidad", imageVersion = 9)
        val deCocina = { letra: String, padre: String?, pedidos: List<String>? ->
            opcion(letra, null, padre).copy(projectType = "p504", spec = OptionSpec(504, requests = pedidos), details = emptyList())
        }
        val marcas = PlannerMarks("wm_copia", null, "wm_c", listOf(PlannerMark(1, "estos trastes no", listOf(listOf(0.5, 0.1)))),
            product = "p504", image = "/pk_x/products/504/image?v=9")
        val sesion = sesion(null).copy(projectType = "p504", marks = marcas)
        val t = PlannerPrompt.texto(w, sesion, emptyList(), null, "GTQ", rendersMax = 3, tipoActivo = cocina)
        assertTrue(t.contains("el render parte de la foto del catalogo de su producto (o de su ultima imagen, si ya tiene) y cambia solo lo que pida"), t)
        assertTrue(t.contains("- Marcas que dibujo con el lapiz sobre la foto del catalogo de su producto (el render que parta de esa foto las aplica): " +
            "1) arriba al centro: estos trastes no."), t)
        assertTrue(t.contains("Si aun no tiene propuesta, crea la primera con esos cambios"), t)
        assertTrue(t.contains("si no ha pedido ningun cambio saldra casi igual"), t)
        assertFalse(t.contains("Volvio a ver el producto"), t)

        // Toco otra vez el producto: la activa es la original y las de antes siguen ahi.
        val opciones = listOf(deCocina("A", null, listOf("quitar los platos")), deCocina("B", null, null))
        val volvio = PlannerPrompt.texto(w, sesion.copy(activeLetter = "B", marks = null), opciones, null, "GTQ", rendersMax = 3, tipoActivo = cocina)
        assertTrue(volvio.contains("- Volvio a ver el producto como esta en el catalogo: la activa va sin los cambios de las otras"), volvio)
        assertTrue(volvio.contains("(lo que llevaba es la A: si la quiere de vuelta, planificador.activar con esa letra)"), volvio)
        // Se le dice la que tenia en pantalla, no una cualquiera; si no se sabe cual era, la mas reciente.
        val tres = listOf(deCocina("A", null, null), deCocina("B", "A", listOf("sin platos")), deCocina("C", "B", listOf("sin platos", "sin copas")))
        val deVuelta = { antes: String? ->
            PlannerPrompt.texto(w, sesion.copy(activeLetter = "A", marks = null, beforeOriginal = antes), tres, null, "GTQ", rendersMax = 3, tipoActivo = cocina)
        }
        assertTrue(deVuelta("B").contains("lo que llevaba es la B:"), deVuelta("B"))
        assertTrue(deVuelta("C").contains("lo que llevaba es la C:"), deVuelta("C"))
        assertTrue(deVuelta(null).contains("lo que llevaba es la C:"), deVuelta(null))
        val conCambios = PlannerPrompt.texto(w, sesion.copy(activeLetter = "A", marks = null), opciones, null, "GTQ", rendersMax = 3, tipoActivo = cocina)
        assertFalse(conCambios.contains("Volvio a ver el producto"), conCambios)

        // Un tipo fijo no tiene foto del catalogo: como siempre.
        val fijo = PlannerPrompt.texto(w, sesion("20000"), emptyList(), pergola(), "GTQ", rendersMax = 3)
        assertTrue(fijo.contains("Sin foto de su espacio (puede subirla para que el render salga sobre ella)"), fijo)
        assertFalse(fijo.contains("saldra casi igual"), fijo)
    }

    @Test
    fun `el agente ve el presupuesto, las opciones con su semaforo y los codes`() {
        val t = PlannerPrompt.texto(w, sesion("20000", "B", mapOf("uso" to "Patio trasero")),
            listOf(opcion("A", "16400.00"), opcion("B", "24800.00", "A")), pergola(), "GTQ")
        assertTrue(t.contains("Presupuesto: Q 20,000"), t)
        assertTrue(t.contains("Pérgola (pergola)"), t)
        assertTrue(t.contains("Notas: uso=Patio trasero"), t)
        assertTrue(t.contains("activa: B"), t)
        assertTrue(t.contains("A · Pérgola · Dos aguas, Teja — Q 16,400 · encaja, sobran Q 3,600"), t)
        assertTrue(t.contains("B · Pérgola · Dos aguas, Teja (desde A) — Q 24,800 · se pasa por Q 4,800 · sugerencia: Cubierta: Policarbonato = Q 19,900"), t)
        assertTrue(t.contains("codes: ancho=4, techo=dos_aguas, cubierta=teja"), t)
        assertTrue(t.contains("techo (Techo, obligatoria): una_agua=Una agua [por defecto], dos_aguas=Dos aguas"), t)
        assertTrue(t.contains("ancho (Ancho, m, min 1, max 8, por defecto 4)"), t)
        assertTrue(t.contains("Paquetes: premium=Premium"), t)
        assertTrue(t.contains("planificador.opcion"), "explica como usar las herramientas")
        assertTrue(t.contains("planificador.producto"), "marca el producto aunque falten medidas")
        assertTrue(t.contains("No prometas plazos de entrega"), "los plazos y pagos los confirma un asesor")
        assertTrue(t.contains("Trata al visitante de «tú»"), "un solo trato, como la pantalla")
    }

    @Test
    fun `plazos y pagos los confirma un asesor y el boton solo se nombra cuando ya esta en pantalla`() {
        val conWa = w.copy(contactWhatsapp = "+50255555555")
        val sinProducto = PlannerPrompt.texto(conWa, sesion(null).copy(projectType = null), emptyList(), null, "GTQ")
        val regla = sinProducto.lines().first { it.startsWith("11.") }
        assertFalse(regla.contains("(boton «Contactar"), regla)
        assertTrue(regla.contains("aparece cuando elija un producto"), regla)

        val conProducto = PlannerPrompt.texto(conWa, sesion(null), emptyList(), null, "GTQ")
        assertTrue(conProducto.lines().first { it.startsWith("11.") }.contains("(boton «Contactar a un asesor de ventas»)"))

        val sinWa = PlannerPrompt.texto(w, sesion(null), emptyList(), null, "GTQ").lines().first { it.startsWith("11.") }
        assertFalse(sinWa.contains("boton"), sinWa)
        // Las medidas que no caben en la propuesta se anotan con una clave que el widget reconoce.
        assertTrue(sinProducto.contains("anotalas con clave medidas"))
    }

    @Test
    fun `sin presupuesto ni opciones lo dice y no inventa semaforo`() {
        val t = PlannerPrompt.texto(w, sesion(null), emptyList(), null, "GTQ")
        assertTrue(t.contains("Presupuesto: aun no lo indica"), t)
        assertTrue(t.contains("Opciones: ninguna todavia."), t)
        assertFalse(t.contains("Plantilla del tipo activo"), t)
    }

    @Test
    fun `un precio por confirmar se dice asi`() {
        val l = PlannerPrompt.linea(opcion("A", null), q("20000"), q("90"), "GTQ")
        assertTrue(l.contains("— por confirmar · precio por confirmar (lo confirma un asesor)"), l)
    }

    @Test
    fun `con un cambio pedido el estado aclara que el total no lo incluye`() {
        val base = opcion("B", "16400.00", "A")
        val conCambio = base.copy(details = base.details + PlannerDetail("pedido", "Cambio pedido (precio por confirmar)", "techo de policarbonato", PlannerDetail.REQUEST))
        val l = PlannerPrompt.linea(conCambio, q("20000"), q("90"), "GTQ")
        assertTrue(l.contains("encaja, sobran Q 3,600 (sin el cambio pedido, que confirma un asesor)"), l)
        assertFalse(PlannerPrompt.linea(base, q("20000"), q("90"), "GTQ").contains("sin el cambio pedido"))
    }

    @Test
    fun `las reglas que Tino rompio en las pruebas estan en el prompt`() {
        val t = PlannerPrompt.texto(w, sesion("60000"), emptyList(), pergola(), "GTQ")
        // Con precio por confirmar no dice si entra ni inventa el motivo.
        assertTrue(t.contains("Si el precio esta por confirmar, no digas si entra o se pasa del presupuesto ni des un motivo"), t)
        // Las medidas no van como cambio pedido ni se ofrecen elecciones que la plantilla no tiene.
        assertTrue(t.contains("Las medidas van siempre en medidas (ancho, profundidad…) o cantidad, nunca en cambios"), t)
        assertTrue(t.contains("No ofrezcas elegir algo que la plantilla no tiene"), t)
        assertTrue(t.contains("si pide solo un deck, un deck y no un «deck con pérgola»"), t)
        assertTrue(t.contains("nunca mas de tres"), t)
    }

    @Test
    fun `montos con simbolo y centavos solo si los hay`() {
        assertEquals("Q 16,400", PlannerPrompt.dinero(q("16400.00"), "GTQ"))
        assertEquals("Q 1,250.50", PlannerPrompt.dinero(q("1250.5"), "GTQ"))
        assertEquals("USD 99", PlannerPrompt.dinero(q("99"), "USD"))
    }

    @Test
    fun `el monto que dice el modelo se lee con la coma de miles`() {
        assertEquals(q("25000"), PlannerTools.monto("Q 25,000"))
        assertEquals(q("25000"), PlannerTools.monto(25000))
        assertEquals(q("1250.50"), PlannerTools.monto("1,250.50"))
        assertNull(PlannerTools.monto("mucho"))
    }

    @Test
    fun `medidas y elecciones del modelo se leen como pares`() {
        assertEquals(mapOf("ancho" to "4", "profundidad" to "3,5"), PlannerTools.pares("Ancho=4; profundidad = 3,5"))
        assertEquals(mapOf("techo" to "dos_aguas"), PlannerTools.pares("techo=dos_aguas;;=x;luces="))
        assertTrue(PlannerTools.pares(null).isEmpty())
    }

    @Test
    fun `las respuestas rapidas se leen igual en memoria que releidas del JSON`() {
        val enMemoria = mapOf("items" to listOf(
            mapOf("label" to "Teja", "text" to null, "change" to mapOf("cubierta" to "teja")),
            mapOf("label" to "Sí, para el patio", "text" to "Sí, para el patio", "change" to null),
            mapOf("label" to "", "text" to "x"),
            "basura",
        ))
        val r = PlannerTools.respuestas(enMemoria)
        assertEquals(2, r.size)
        assertEquals(mapOf("cubierta" to "teja"), r[0].change)
        assertNull(r[1].change)
        assertEquals("Sí, para el patio", r[1].text)
        assertTrue(PlannerTools.respuestas(emptyMap()).isEmpty())
    }

    @Test
    fun `con un producto de la lista el agente ve su ficha, su unidad y las categorias`() {
        val producto = ProjectType("p501", "Pérgola Corredor Colonial", 501, "m²",
            "Corredor techado con vigas de madera.\n\nMateriales: Pino tratado 6×6, teja")
        val t = PlannerPrompt.texto(w.copy(projectTypes = emptyList(), categoryIds = listOf(21)),
            sesion("15000").copy(projectType = "p501"), emptyList(), null, "GTQ",
            tipoActivo = producto, categorias = listOf(PlannerCategoryView(21, "Pérgolas y Terrazas")))
        assertTrue(t.contains("Proyecto elegido: Pérgola Corredor Colonial (p501), se vende por m²"), t)
        assertTrue(t.contains("Categorias (elige producto de la lista o con planificador.productos): Pérgolas y Terrazas (21)"), t)
        assertTrue(t.contains("De que se trata (ficha del producto): Corredor techado con vigas de madera. Materiales: Pino tratado 6×6, teja"), t)
        assertTrue(t.contains("Si el producto se vende por m², pide el largo y el fondo"), t)
        assertFalse(t.contains("Tipos fijos"), t)
    }

    @Test
    fun `solo si puede poner el catalogo en pantalla se le dice cuando usarlo`() {
        val conCategorias = w.copy(categoryIds = listOf(21))
        val categorias = listOf(PlannerCategoryView(21, "Pérgolas y Terrazas"))
        val con = PlannerPrompt.texto(conCategorias, sesion(null), emptyList(), null, "GTQ", categorias = categorias, catalogoEnPantalla = true)
        assertTrue(con.contains("muestraselos con planificador.catalogo"), con)
        assertTrue(con.contains("Si no pregunta por opciones, no lo abras"), con)
        val sin = PlannerPrompt.texto(conCategorias, sesion(null), emptyList(), null, "GTQ", categorias = categorias, catalogoEnPantalla = false)
        assertFalse(sin.contains("planificador.catalogo"), sin)
        val sinCategorias = PlannerPrompt.texto(w, sesion(null), emptyList(), null, "GTQ", catalogoEnPantalla = true)
        assertFalse(sinCategorias.contains("planificador.catalogo"), sinCategorias)
    }
}

package com.erp_maya.agent.channel.planner

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** La página del enlace corto del render: vista previa para WhatsApp y nada que se pueda inyectar. */
class PlannerCompartidoTest {

    private val datos = PlannerCompartido.Datos(
        titulo = "Cocina Contemporánea en Madera",
        opcion = "B · Cocina en madera con ventanal e isla al centro",
        precio = "Precio por confirmar",
        sitio = "maderavivagt.com",
        acento = "#8B6549",
        lang = "es",
        letra = "B",
    )

    @Test
    fun `lleva las etiquetas de la vista previa con la miniatura absoluta`() {
        val html = PlannerCompartido.pagina(datos, "https://s.gt/v1/planner/d/Abc123XyZ9", "https://s.gt/v1/planner/d/Abc123XyZ9/imagen.jpg",
            "https://s.gt/v1/planner/pk_x/media/wm_1", "https://corvex.gt")
        assertTrue(html.contains("<meta property=\"og:image\" content=\"https://s.gt/v1/planner/d/Abc123XyZ9/imagen.jpg\">"), html)
        assertTrue(html.contains("<meta property=\"og:title\" content=\"Cocina Contemporánea en Madera\">"), html)
        // Breve: WhatsApp corta la descripción; el detalle está en la página.
        assertTrue(html.contains("<meta property=\"og:description\" content=\"Opción B · Precio por confirmar. " +
            "Diseño armado en el planificador de maderavivagt.com.\">"), html)
        assertTrue(html.contains("<title>Cocina Contemporánea en Madera · maderavivagt.com</title>"), html)
        assertTrue(html.contains("href=\"https://s.gt/v1/planner/pk_x/media/wm_1\""), "el render completo, a un clic")
        assertTrue(html.contains("<a href=\"https://corvex.gt\""), html)
        assertTrue(html.contains("noindex,nofollow"))
    }

    @Test
    fun `es la vista del asesor con todo el detalle`() {
        val completo = datos.copy(
            precio = "Q 24,800", semaforo = PlannerBudget.OVER, exceso = "Q 4,800", presupuesto = "Q 20,000",
            detalles = listOf("Medidas" to "4 × 3 m", "Cambio pedido" to "isla al centro", "Cambio pedido" to "ventanal a la izquierda"),
            notas = listOf(PlannerCompartido.etiqueta("uso_del_espacio") to "Casa de campo"),
            marcas = listOf("Arriba al centro: la cubierta en madera"),
            otras = listOf("A · Dos aguas — Q 16,400"),
            referencia = "VGFQ28EQ",
        )
        val html = PlannerCompartido.pagina(completo, "u", "m", "o")
        assertTrue(html.contains("<span class=\"monto\">Q 24,800</span><span class=\"chip pasa\">Se pasa de su presupuesto por Q 4,800</span>"), html)
        assertTrue(html.contains("Presupuesto del cliente: <b>Q 20,000</b>"), html)
        // Los cambios pedidos van juntos, uno por renglón.
        assertTrue(html.contains("<dt>Medidas</dt><dd>4 × 3 m</dd><dt>Cambio pedido</dt><dd><ul><li>isla al centro</li><li>ventanal a la izquierda</li></ul></dd>"), html)
        assertTrue(html.contains("<h2>Notas de la conversación</h2><dl><dt>Uso del espacio</dt><dd>Casa de campo</dd></dl>"), html)
        assertTrue(html.contains("<ol><li>Arriba al centro: la cubierta en madera</li></ol>"), html)
        assertTrue(html.contains("<h2>Otras opciones que vio</h2><ul><li>A · Dos aguas — Q 16,400</li></ul>"), html)
        assertTrue(html.contains("Ref. VGFQ28EQ"), html)
        // La vista previa de WhatsApp no lleva nada de eso.
        assertFalse(Regex("og:description\" content=\"[^\"]*20,000").containsMatchIn(html), html)
        // Sin datos, no hay bloques vacíos.
        val solo = PlannerCompartido.pagina(datos, "u", "m", "o")
        assertFalse(solo.contains("class=\"info\""), solo)
        assertFalse(solo.contains("class=\"chip"), solo)
    }

    @Test
    fun `con la foto de su espacio la muestra para compararla con el render`() {
        val foto = "https://s.gt/v1/planner/pk_x/media/wm_foto"
        val html = PlannerCompartido.pagina(datos, "u", "m", "o", null, foto)
        assertTrue(html.contains("<section class=\"foto\"><a href=\"$foto\" target=\"_blank\" rel=\"noopener\">" +
            "<img src=\"$foto\" alt=\"Foto del espacio del cliente\" loading=\"lazy\"></a>"), html)
        assertTrue(html.contains("<h2>Foto del espacio del cliente</h2><p>El render se hizo sobre esta foto que subió el cliente.</p>"), html)
        assertTrue(html.contains(">Ver la foto en tamaño completo</a>"), html)
        // La vista previa de WhatsApp sigue siendo el render.
        assertTrue(html.contains("<meta property=\"og:image\" content=\"m\">"), html)
        assertFalse(PlannerCompartido.pagina(datos, "u", "m", "o").contains("class=\"foto\""), "sin foto no hay sección")
        assertTrue(PlannerCompartido.pagina(datos.copy(lang = "en"), "u", "m", "o", null, foto).contains("<h2>Customer&#39;s photo of the space</h2>"))
    }

    @Test
    fun `si salio de la foto del catalogo lo dice, no la llama foto de su espacio`() {
        val html = PlannerCompartido.pagina(datos, "u", "m", "o", null, "https://s.gt/f", delCatalogo = true)
        assertTrue(html.contains("alt=\"Foto del catálogo que eligió\""), html)
        assertTrue(html.contains("<h2>Foto del catálogo que eligió</h2><p>El render parte de esta foto del producto"), html)
        assertFalse(html.contains("espacio del cliente"), html)
        assertTrue(PlannerCompartido.pagina(datos.copy(lang = "en"), "u", "m", "o", null, "f", delCatalogo = true).contains("<h2>Catalog photo they chose</h2>"))
    }

    @Test
    fun `escapa lo que viene del diseño y no acepta un color que no sea hexadecimal`() {
        val malo = datos.copy(titulo = "Deck \"<script>alert(1)</script>", opcion = "A · it's", acento = "red;}body{display:none",
            notas = listOf("<b>" to "<img src=x onerror=alert(1)>"), otras = listOf("<script>"))
        val html = PlannerCompartido.pagina(malo, "u", "m", "o")
        assertFalse(html.contains("<script>"), html)
        assertFalse(html.contains("<img src=x"), html)
        assertTrue(html.contains("<dt>&lt;b&gt;</dt>"), html)
        assertTrue(html.contains("Deck &quot;&lt;script&gt;alert(1)&lt;/script&gt;"), html)
        assertTrue(html.contains("A · it&#39;s"), html)
        assertFalse(html.contains("display:none"), html)
        assertTrue(html.contains("#8B6549"), "sin color válido, el de siempre")
    }

    @Test
    fun `sin diseño dice que ya no esta disponible y no arma vista previa`() {
        val html = PlannerCompartido.noDisponible("es")
        assertTrue(html.contains("Este diseño ya no está disponible"), html)
        assertFalse(html.contains("og:"), html)
        assertTrue(PlannerCompartido.noDisponible("en").contains("This design is no longer available"))
    }

    @Test
    fun `el sitio es el dominio del planificador, sin www ni localhost`() {
        assertEquals("maderavivagt.com", PlannerCompartido.sitio(listOf("https://www.maderavivagt.com", "https://maderavivagt.com")))
        assertEquals("maderavivagt.com", PlannerCompartido.sitio(listOf("http://localhost:3000", "https://maderavivagt.com")))
        assertNull(PlannerCompartido.sitio(listOf("http://localhost:3000")))
        assertNull(PlannerCompartido.sitio(emptyList()))
    }
}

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
    )

    @Test
    fun `lleva las etiquetas de la vista previa con la miniatura absoluta`() {
        val html = PlannerCompartido.pagina(datos, "https://s.gt/v1/planner/d/Abc123XyZ9", "https://s.gt/v1/planner/d/Abc123XyZ9/imagen.jpg",
            "https://s.gt/v1/planner/pk_x/media/wm_1", "https://corvex.gt")
        assertTrue(html.contains("<meta property=\"og:image\" content=\"https://s.gt/v1/planner/d/Abc123XyZ9/imagen.jpg\">"), html)
        assertTrue(html.contains("<meta property=\"og:title\" content=\"Cocina Contemporánea en Madera\">"), html)
        assertTrue(html.contains("<meta property=\"og:description\" content=\"B · Cocina en madera con ventanal e isla al centro · Precio por confirmar. " +
            "Diseño armado en el planificador de maderavivagt.com.\">"), html)
        assertTrue(html.contains("<title>Cocina Contemporánea en Madera · maderavivagt.com</title>"), html)
        assertTrue(html.contains("href=\"https://s.gt/v1/planner/pk_x/media/wm_1\""), "el render completo, a un clic")
        assertTrue(html.contains("<a href=\"https://corvex.gt\""), html)
        assertTrue(html.contains("noindex,nofollow"))
    }

    @Test
    fun `escapa lo que viene del diseño y no acepta un color que no sea hexadecimal`() {
        val malo = datos.copy(titulo = "Deck \"<script>alert(1)</script>", opcion = "A · it's", acento = "red;}body{display:none")
        val html = PlannerCompartido.pagina(malo, "u", "m", "o")
        assertFalse(html.contains("<script>"), html)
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

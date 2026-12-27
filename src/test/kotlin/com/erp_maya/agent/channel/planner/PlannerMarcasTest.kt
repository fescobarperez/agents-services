package com.erp_maya.agent.channel.planner

import com.erp_maya.agent.channel.planner.PlannerFixtures.q
import com.erp_maya.agent.channel.web.WebException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.time.Instant

/** Las marcas que el visitante dibuja sobre la imagen: validarlas, ubicarlas, a qué render van y cómo se dibujan. */
class PlannerMarcasTest {

    private fun marca(comentario: String?, vararg puntos: Pair<Double, Double>) =
        PlannerMarkIn(puntos.map { listOf(it.first, it.second) }, comentario)

    private fun opcion(letra: String, padre: String? = null, render: String? = null) = PlannerOptionRow(
        letra, padre, "pergola", "Pérgola", null, OptionSpec(501), emptyList(), "priced", q("1000"), null, null, emptyList(), null,
        renderStatus = render?.let { PlannerService.RENDER_LISTO }, renderMediaId = render,
    )

    private fun sesion(marcas: PlannerMarks?, foto: String? = null) =
        PlannerSessionRow("ps_x", 1, 7, null, "pergola", emptyMap(), "A", Instant.now(), Instant.now(), photoMediaId = foto, marks = marcas)

    private fun marcas(letra: String?, media: String) =
        PlannerMarks(media, letra, "wm_compuesta", listOf(PlannerMark(1, "la isla toda en madera", listOf(listOf(0.5, 0.8)))))

    @Test
    fun `normaliza las marcas, numeradas en orden, dentro de la imagen y sin repetidos`() {
        val m = PlannerMarcas.normalizar(listOf(
            marca("  la isla   toda en madera ", 0.4 to 0.7, 0.4 to 0.7, 0.6 to 0.9),
            marca("quitar la ventana", -0.2 to 1.5),
        ))
        assertEquals(listOf(1, 2), m.map { it.n })
        assertEquals("la isla toda en madera", m[0].comment)
        assertEquals(listOf(listOf(0.4, 0.7), listOf(0.6, 0.9)), m[0].points, "sin el punto repetido")
        assertEquals(listOf(listOf(0.0, 1.0)), m[1].points, "lo de fuera queda en el borde")
    }

    @Test
    fun `cada marca lleva lo que cambiaria y un trazo, y hay un tope`() {
        assertEquals("MARK_COMMENT", assertThrows(WebException::class.java) {
            PlannerMarcas.normalizar(listOf(marca("bien", 0.1 to 0.1), marca("   ", 0.2 to 0.2)))
        }.code)
        assertEquals("MARK_POINTS", assertThrows(WebException::class.java) {
            PlannerMarcas.normalizar(listOf(PlannerMarkIn(listOf(listOf(Double.NaN, 0.1), listOf(0.3)), "algo")))
        }.code)
        assertEquals("TOO_LONG", assertThrows(WebException::class.java) {
            PlannerMarcas.normalizar(listOf(marca("x".repeat(PlannerMarcas.LARGO_COMENTARIO + 1), 0.1 to 0.1)))
        }.code)
        assertEquals("TOO_MANY", assertThrows(WebException::class.java) {
            PlannerMarcas.normalizar((0..PlannerMarcas.MAX_MARCAS).map { marca("cambio $it", 0.1 to 0.1) })
        }.code)
        // Un trazo larguisimo se recorta repartido, con su inicio y su fin.
        val largo = (0 until 1000).map { (it / 1000.0) to 0.5 }.toTypedArray()
        val m = PlannerMarcas.normalizar(listOf(marca("borde", *largo))).single()
        assertEquals(PlannerMarcas.MAX_PUNTOS, m.points.size)
        assertEquals(listOf(0.0, 0.5), m.points.first())
        assertEquals(listOf(0.999, 0.5), m.points.last())
    }

    @Test
    fun `dice donde esta cada marca por el centro de su trazo`() {
        fun z(vararg p: Pair<Double, Double>) = PlannerMarcas.zona(p.map { listOf(it.first, it.second) })
        assertEquals("arriba a la izquierda", z(0.1 to 0.1, 0.2 to 0.2))
        assertEquals("abajo al centro", z(0.4 to 0.8, 0.6 to 0.9))
        assertEquals("a la derecha", z(0.8 to 0.5))
        assertEquals("al centro", z(0.5 to 0.5))
        assertEquals("en casi toda la imagen", z(0.05 to 0.05, 0.95 to 0.95))
        assertEquals("bottom right", PlannerMarcas.zona(listOf(listOf(0.9, 0.9)), "en"))
        assertEquals("in the center", PlannerMarcas.zona(listOf(listOf(0.5, 0.5)), "en"))
        val lista = PlannerMarcas.lista(listOf(
            PlannerMark(1, "la isla toda en madera", listOf(listOf(0.5, 0.8))),
            PlannerMark(2, "quitar la ventana", listOf(listOf(0.8, 0.2))),
        ))
        assertEquals("1) abajo al centro: la isla toda en madera; 2) arriba a la derecha: quitar la ventana", lista)
    }

    @Test
    fun `una marca puede ir en varios lugares, con un solo comentario y un solo numero`() {
        fun linea(vararg p: Pair<Double, Double>) = p.map { listOf(it.first, it.second) }
        val m = PlannerMarcas.normalizar(listOf(
            PlannerMarkIn(linea(0.33 to 0.05, 0.34 to 0.3), "agrega lámparas colgantes", listOf(linea(0.6 to 0.05, 0.6 to 0.3), linea(0.9 to 0.1), emptyList())),
            marca("la isla más grande hasta acá", 0.78 to 0.6, 0.93 to 0.9),
        ))
        assertEquals(listOf(1, 2), m.map { it.n })
        assertEquals(3, PlannerMarcas.trazos(m[0]).size, "sin el trazo vacío")
        assertNull(m[1].more, "una línea sola queda como siempre")
        assertEquals("1) en 3 lugares (arriba al centro y arriba a la derecha): agrega lámparas colgantes; 2) abajo a la derecha: la isla más grande hasta acá",
            PlannerMarcas.lista(m))
        assertEquals("in 3 places (top center and top right)", PlannerMarcas.donde(m[0], "en"))
        assertEquals("en 2 lugares (arriba al centro)", PlannerMarcas.donde(m[0].copy(more = m[0].more!!.take(1))), "la zona, una vez")
        // Si el primer trazo no trae puntos, vale el siguiente.
        assertEquals(linea(0.5 to 0.5), PlannerMarcas.normalizar(listOf(PlannerMarkIn(emptyList(), "x", listOf(linea(0.5 to 0.5))))).single().points)
        assertEquals("TOO_MANY", assertThrows(WebException::class.java) {
            PlannerMarcas.normalizar(listOf(PlannerMarkIn(linea(0.1 to 0.1), "x", List(PlannerMarcas.MAX_TRAZOS) { linea(0.2 to 0.2) })))
        }.code)
    }

    @Test
    fun `las de un render van a esa propuesta y a las que salen de ella, las de la foto a todas`() {
        val opciones = listOf(opcion("A", render = "wm_a"), opcion("B", "A", render = "wm_b"), opcion("C", "B"), opcion("D"))
        val delRender = marcas("B", "wm_b")
        assertTrue(PlannerMarcas.aplica(delRender, opciones[1], opciones), "la propuesta marcada")
        assertTrue(PlannerMarcas.aplica(delRender, opciones[2], opciones), "la que Tino armo desde ella")
        assertFalse(PlannerMarcas.aplica(delRender, opciones[0], opciones), "la de antes no")
        assertFalse(PlannerMarcas.aplica(delRender, opciones[3], opciones), "otra desde cero no")
        assertTrue(PlannerMarcas.aplica(marcas(null, "wm_foto"), opciones[3], opciones))
        // Desde la marcada, pero de otro producto: su imagen es otra.
        val otro = opcion("E", "B").copy(projectType = "deck")
        assertFalse(PlannerMarcas.aplica(delRender, otro, opciones + otro))
    }

    @Test
    fun `las de la foto del catalogo van al render que parte de esa foto`() {
        val m = marcas(null, "wm_copia").copy(product = "pergola", image = "/pk/products/501/image?v=3")
        val limpia = opcion("A")
        val desde = opcion("B", "A")
        assertTrue(PlannerMarcas.aplica(m, limpia, listOf(limpia, desde)))
        assertTrue(PlannerMarcas.aplica(m, desde, listOf(limpia, desde)), "la que Tino armo con esos cambios")
        // A ya tiene su imagen: la siguiente parte de ella, no de la foto del catalogo.
        val conImagen = opcion("A", render = "wm_a")
        assertFalse(PlannerMarcas.aplica(m, conImagen, listOf(conImagen, desde)))
        assertFalse(PlannerMarcas.aplica(m, desde, listOf(conImagen, desde)))
        val deck = opcion("C").copy(projectType = "deck")
        assertFalse(PlannerMarcas.aplica(m, deck, listOf(deck)), "la foto es de otro producto")

        // Vigentes mientras ese sea su producto y no suba la foto de su espacio (tomaria su lugar en pantalla).
        assertEquals("wm_copia", PlannerMarcas.vigentes(sesion(m), emptyList())?.media, "ni siquiera hace falta una propuesta")
        assertNull(PlannerMarcas.vigentes(sesion(m, foto = "wm_foto"), emptyList()))
        assertNull(PlannerMarcas.vigentes(sesion(m).copy(projectType = "deck"), emptyList()))
    }

    @Test
    fun `solo valen mientras la imagen marcada siga en pantalla`() {
        val opciones = listOf(opcion("A", render = "wm_a"))
        assertEquals("wm_a", PlannerMarcas.vigentes(sesion(marcas("A", "wm_a")), opciones)?.media)
        assertNull(PlannerMarcas.vigentes(sesion(marcas("A", "wm_viejo")), opciones), "ya hay otro render de esa propuesta")
        assertNull(PlannerMarcas.vigentes(sesion(marcas("Z", "wm_a")), opciones))
        assertEquals("wm_foto", PlannerMarcas.vigentes(sesion(marcas(null, "wm_foto"), foto = "wm_foto"), opciones)?.media)
        assertNull(PlannerMarcas.vigentes(sesion(marcas(null, "wm_foto"), foto = "wm_otra"), opciones), "cambio la foto")
        assertNull(PlannerMarcas.vigentes(sesion(null), opciones))
    }

    @Test
    fun `dibuja cada trazo en rojo y su numero, sobre la imagen que vio`() {
        val img = BufferedImage(400, 300, BufferedImage.TYPE_INT_RGB).apply {
            createGraphics().apply { color = Color(120, 90, 60); fillRect(0, 0, 400, 300); dispose() }
        }
        PlannerMarcas.dibujar(img, listOf(PlannerMark(1, "x", listOf(listOf(0.2, 0.5), listOf(0.8, 0.5)))))
        val enLaLinea = Color(img.getRGB(200, 150))
        assertTrue(enLaLinea.red > 200 && enLaLinea.green < 90, "rojo sobre el trazo: $enLaLinea")
        assertEquals(Color(120, 90, 60), Color(img.getRGB(200, 20)), "lejos del trazo, la imagen intacta")
        // El numero va en un circulo rojo al inicio del trazo.
        val inicio = Color(img.getRGB(80 - 9, 150))
        assertTrue(inicio.red > 200, "circulo del numero: $inicio")

        // Con varios trazos, cada uno se dibuja con su numero.
        PlannerMarcas.dibujar(img, listOf(PlannerMark(1, "x", listOf(listOf(0.2, 0.2), listOf(0.8, 0.2)), listOf(listOf(listOf(0.2, 0.8), listOf(0.8, 0.8))))))
        for (y in listOf(60, 240)) assertTrue(Color(img.getRGB(200, y)).let { it.red > 200 && it.green < 90 }, "trazo en y=$y")
        assertTrue(Color(img.getRGB(80 - 9, 240)).red > 200, "el segundo tambien lleva su circulo")
    }
}

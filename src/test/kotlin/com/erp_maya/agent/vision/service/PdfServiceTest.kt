package com.erp_maya.agent.vision.service

import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.encryption.AccessPermission
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

/** Un PDF pasa a paginas en imagen mas su texto, sin disco ni red. */
class PdfServiceTest {

    private val servicio = PdfService(ImagenService())

    companion object {
        /** Un PDF de [paginas] paginas tamaño carta con las lineas dadas en cada una. */
        fun pdf(paginas: Int = 1, lineas: List<String> = factura(), clave: String? = null): ByteArray =
            PDDocument().use { doc ->
                val fuente = PDType1Font(Standard14Fonts.FontName.HELVETICA)
                repeat(paginas) { p ->
                    val pagina = PDPage(PDRectangle.LETTER)
                    doc.addPage(pagina)
                    PDPageContentStream(doc, pagina).use { cs ->
                        cs.beginText()
                        cs.setFont(fuente, 11f)
                        cs.newLineAtOffset(50f, 740f)
                        (lineas + "Pagina ${p + 1}").forEach { l ->
                            cs.showText(l)
                            cs.newLineAtOffset(0f, -16f)
                        }
                        cs.endText()
                    }
                }
                clave?.let { doc.protect(StandardProtectionPolicy("dueño", it, AccessPermission()).apply { encryptionKeyLength = 128 }) }
                ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
            }

        fun factura() = listOf(
            "DISTRIBUIDORA EL SOL, S.A.   NIT 1234567-8",
            "FACTURA ELECTRONICA  Serie A1B2  Numero 998877",
            "Autorizacion 3F2A9C10-1B2C-4D5E-8F90-ABCDEF123456",
            "CEM-425  Cemento gris 42.5 kg   20   88.00   1760.00",
            "TOTAL Q 1760.00",
        )
    }

    @Test
    fun `reconoce un PDF por sus bytes`() {
        assertTrue(PdfService.esPdf(pdf()))
        assertTrue(PdfService.esPdf("%PDF-".toByteArray()))
        assertTrue(PdfService.esPdf("\r\n%PDF-1.4".toByteArray()))
        assertFalse(PdfService.esPdf("%PD".toByteArray()))
        assertFalse(PdfService.esPdf(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())))
        assertFalse(PdfService.esPdf(("x".repeat(1100) + "%PDF-1.4").toByteArray()))
    }

    @Test
    fun `una factura electronica pasa con su pagina dibujada y su texto`() {
        val r = servicio.preparar(pdf())

        assertEquals(1, r.totalPaginas)
        assertEquals(1, r.paginas.size)
        val pagina = r.paginas.single()
        assertEquals("image/jpeg", pagina.mimeType)
        val img = ImageIO.read(ByteArrayInputStream(pagina.bytes))
        // Carta (612×792 pt) con el lado mayor en 2000 px, sin pasar de 200 dpi (2200 px).
        assertEquals(ImagenService.LADO_DOCUMENTO, maxOf(img.width, img.height))
        val texto = r.texto
        assertNotNull(texto)
        texto!!
        assertTrue(texto.contains("NIT 1234567-8"), texto)
        assertTrue(texto.contains("3F2A9C10-1B2C-4D5E-8F90-ABCDEF123456"), texto)
    }

    @Test
    fun `de un PDF largo lee las primeras paginas y dice cuantas tiene`() {
        val r = servicio.preparar(pdf(paginas = 6))
        assertEquals(6, r.totalPaginas)
        assertEquals(PdfService.MAX_PAGINAS, r.paginas.size)
        assertTrue(r.texto!!.contains("Pagina 4"))
        assertFalse(r.texto!!.contains("Pagina 5"), "el texto es el de las paginas que se leen")
    }

    @Test
    fun `un PDF escaneado no trae texto`() {
        val r = servicio.preparar(pdf(lineas = emptyList()))
        assertEquals(1, r.paginas.size)
        assertNull(r.texto)
    }

    @Test
    fun `con contraseña o dañado se rechaza con un mensaje claro`() {
        val conClave = assertThrows(PdfNoSoportadoException::class.java) { servicio.preparar(pdf(clave = "secreta")) }
        assertTrue(conClave.message!!.contains("contraseña"), conClave.message)

        val roto = "%PDF-1.7\nesto no es un pdf".toByteArray()
        assertThrows(PdfNoSoportadoException::class.java) { servicio.preparar(roto) }
        assertThrows(PdfNoSoportadoException::class.java) { servicio.preparar("hola".toByteArray()) }
    }

    @Test
    fun `el texto se limpia y se recorta`() {
        val crudo = "Distribuidora El Sol      NIT 1234567-8\n\n\n\nCemento gris 42.5 kg      20      1760.00   \n"
        assertEquals("Distribuidora El Sol  NIT 1234567-8\n\nCemento gris 42.5 kg  20  1760.00", PdfService.limpiarTexto(crudo))
        // Cuatro signos sueltos de un escaneado no son texto.
        assertNull(PdfService.limpiarTexto(" . , \n -- 1 "))
        val largo = PdfService.limpiarTexto("palabra ".repeat(3000))!!
        assertTrue(largo.length <= PdfService.MAX_TEXTO + 30)
        assertTrue(largo.endsWith("[…texto recortado]"))
    }
}

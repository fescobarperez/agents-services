package com.erp_maya.agent.vision.service

import com.erp_maya.agent.model.domain.ImagenParaModelo
import jakarta.inject.Singleton
import org.apache.pdfbox.Loader
import org.apache.pdfbox.io.MemoryUsageSetting
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException
import org.apache.pdfbox.rendering.ImageType
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import java.awt.image.BufferedImage

/** El PDF esta dañado, tiene contraseña o no tiene paginas. */
class PdfNoSoportadoException(mensaje: String, causa: Throwable? = null) : RuntimeException(mensaje, causa)

/**
 * Un PDF listo para el modelo de vision: sus primeras paginas como imagen (lo
 * que el modelo ve) y, si el PDF trae texto, ese texto para copiar numeros y
 * NIT exactos. Una factura electronica (FEL) casi siempre lo trae; un PDF
 * escaneado no.
 */
data class PdfParaModelo(
    val paginas: List<ImagenParaModelo>,
    val texto: String?,
    val totalPaginas: Int,
)

/**
 * Abre un PDF en memoria y lo deja listo para leerlo. Nada se escribe a
 * disco. Solo las primeras [MAX_PAGINAS] paginas: una factura no pasa de ahi,
 * y cada pagina es una imagen mas que paga el modelo.
 */
@Singleton
open class PdfService(private val imagenes: ImagenService) {

    open fun preparar(bytes: ByteArray): PdfParaModelo {
        if (bytes.size > MAX_BYTES) throw PdfNoSoportadoException("El PDF pesa mas de ${MAX_BYTES / 1_048_576} MB")
        if (!esPdf(bytes)) throw PdfNoSoportadoException("El archivo no es un PDF")
        val documento = try {
            Loader.loadPDF(bytes, "", null, null, MemoryUsageSetting.setupMainMemoryOnly(MAX_MEMORIA).streamCache)
        } catch (e: InvalidPasswordException) {
            throw PdfNoSoportadoException("El PDF tiene contraseña", e)
        } catch (e: Exception) {
            throw PdfNoSoportadoException("El PDF esta dañado o no se pudo abrir", e)
        }
        return documento.use { doc ->
            val total = doc.numberOfPages
            if (total == 0) throw PdfNoSoportadoException("El PDF no tiene paginas")
            val n = minOf(total, MAX_PAGINAS)
            // Una foto escaneada a 600 dpi dentro del PDF se dibuja submuestreada:
            // a este tamaño no se nota y ahorra memoria.
            val dibujante = PDFRenderer(doc).apply { isSubsamplingAllowed = true }
            val paginas = try {
                (0 until n).map { i -> imagenes.desdeImagen(dibujar(doc, dibujante, i)) }
            } catch (e: PdfNoSoportadoException) {
                throw e
            } catch (e: Exception) {
                throw PdfNoSoportadoException("No se pudieron dibujar las paginas del PDF", e)
            }
            PdfParaModelo(paginas, texto(doc, n), total)
        }
    }

    /** La pagina con su lado mayor en [ImagenService.LADO_DOCUMENTO] px, sin pasar de [DPI_MAXIMO]. */
    private fun dibujar(doc: PDDocument, dibujante: PDFRenderer, indice: Int): BufferedImage {
        val caja = doc.getPage(indice).cropBox
        val lado = maxOf(caja.width, caja.height)
        if (lado <= 0f) throw PdfNoSoportadoException("La pagina ${indice + 1} del PDF no tiene tamaño")
        val escala = minOf(ImagenService.LADO_DOCUMENTO / lado, DPI_MAXIMO / PUNTOS_POR_PULGADA)
        return dibujante.renderImage(indice, escala, ImageType.RGB)
    }

    /** El texto de las paginas leidas, en el orden en que se ve; null si casi no trae (escaneado). */
    private fun texto(doc: PDDocument, paginas: Int): String? {
        val crudo = runCatching {
            PDFTextStripper().apply {
                sortByPosition = true
                startPage = 1
                endPage = paginas
            }.getText(doc)
        }.getOrNull() ?: return null
        return limpiarTexto(crudo)
    }

    companion object {
        /** El mismo tope con que el ERP acepta un adjunto. */
        const val MAX_BYTES = 5L * 1024 * 1024

        const val MAX_PAGINAS = 4

        /** Mas que esto no ayuda a leer una factura y engorda la imagen. */
        const val DPI_MAXIMO = 200f

        /** Lo que se le pasa al modelo del texto del PDF. */
        const val MAX_TEXTO = 12_000

        /** Menos letras que esto es ruido de un escaneado, no texto. */
        const val MIN_TEXTO = 40

        private const val PUNTOS_POR_PULGADA = 72f
        private const val MAX_MEMORIA = 64L * 1024 * 1024

        /** «%PDF-» al inicio; la norma lo admite dentro del primer KB. */
        fun esPdf(b: ByteArray): Boolean {
            val firma = "%PDF-".toByteArray(Charsets.US_ASCII)
            val limite = minOf(b.size - firma.size, 1024)
            for (i in 0..limite) {
                if (firma.indices.all { j -> b[i + j] == firma[j] }) return true
            }
            return false
        }

        /**
         * Sin lineas vacias repetidas ni espacios de relleno: las columnas quedan
         * separadas por dos espacios, que es lo que el modelo necesita para
         * distinguirlas.
         */
        internal fun limpiarTexto(crudo: String): String? {
            val lineas = crudo.lines()
                .map { it.replace(Regex("[ \\t\\u00A0]{2,}"), "  ").trimEnd() }
                .fold(mutableListOf<String>()) { acc, l ->
                    if (l.isNotBlank() || acc.lastOrNull()?.isNotBlank() == true) acc += l
                    acc
                }
            val texto = lineas.joinToString("\n").trim()
            if (texto.count { it.isLetterOrDigit() } < MIN_TEXTO) return null
            return if (texto.length <= MAX_TEXTO) texto else texto.take(MAX_TEXTO) + "\n[…texto recortado]"
        }
    }
}

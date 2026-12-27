package com.erp_maya.agent.vision.service

import com.erp_maya.agent.model.domain.ImagenParaModelo
import jakarta.inject.Singleton
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

/** La foto no es JPEG, PNG ni WebP, o no se pudo abrir. */
class ImagenNoSoportadaException(mensaje: String) : RuntimeException(mensaje)

/**
 * Deja una foto lista para el modelo: valida el formato por su contenido (no
 * por lo que diga Meta) y la reduce para controlar el costo en tokens.
 *
 * Todo en memoria. Nada de esto se escribe a disco ni a la base.
 */
@Singleton
open class ImagenService {

    open fun preparar(bytes: ByteArray): ImagenParaModelo = preparar(bytes, LADO_MAXIMO)

    /**
     * Un documento (una factura): mas resolucion que una foto, porque hay que
     * leer letra chica y numeros, no solo ver que muestra.
     */
    open fun prepararDocumento(bytes: ByteArray): ImagenParaModelo = preparar(bytes, LADO_DOCUMENTO)

    /**
     * Miniatura liviana para la vista previa de un enlace (WhatsApp no la
     * muestra si la imagen pesa mucho). WebP se devuelve tal cual.
     */
    open fun miniatura(bytes: ByteArray): ImagenParaModelo = preparar(bytes, LADO_MINIATURA, BYTES_MINIATURA)

    /**
     * La imagen abierta y reducida (lado mayor `ladoMaximo`), en RGB, para
     * dibujar encima: las marcas del visitante sobre su render, su foto o la del
     * catalogo (el ERP guarda las de los productos en WebP; lo lee imageio-webp).
     */
    open fun lienzo(bytes: ByteArray, ladoMaximo: Int = LADO_MAXIMO): BufferedImage {
        if (bytes.size > MAX_BYTES) throw ImagenNoSoportadaException("La foto pesa mas de ${MAX_BYTES / 1_048_576} MB")
        if (formato(bytes) == null) throw ImagenNoSoportadaException("Formato de imagen no soportado")
        val original = runCatching { ImageIO.read(ByteArrayInputStream(bytes)) }.getOrNull()
            ?: throw ImagenNoSoportadaException("No se pudo abrir la imagen")
        return escalar(original, minOf(1.0, ladoMaximo.toDouble() / maxOf(original.width, original.height)))
    }

    /** Una imagen ya dibujada (la pagina de un PDF) como JPEG para el modelo. */
    open fun desdeImagen(imagen: BufferedImage): ImagenParaModelo = ImagenParaModelo(jpeg(imagen), "image/jpeg")

    private fun preparar(bytes: ByteArray, ladoMaximo: Int, sinRecomprimir: Int = BYTES_SIN_RECOMPRIMIR): ImagenParaModelo {
        if (bytes.size > MAX_BYTES) throw ImagenNoSoportadaException("La foto pesa mas de ${MAX_BYTES / 1_048_576} MB")
        return when (formato(bytes)) {
            Formato.JPEG -> reducir(bytes, "image/jpeg", ladoMaximo, sinRecomprimir)
            Formato.PNG -> reducir(bytes, "image/png", ladoMaximo, sinRecomprimir)
            // Se manda tal cual (el limite de tamaño ya se reviso): los proveedores lo aceptan.
            Formato.WEBP -> ImagenParaModelo(bytes, "image/webp")
            null -> throw ImagenNoSoportadaException("Formato de imagen no soportado")
        }
    }

    private fun reducir(bytes: ByteArray, mimeOriginal: String, ladoMaximo: Int, sinRecomprimir: Int): ImagenParaModelo {
        val original = runCatching { ImageIO.read(ByteArrayInputStream(bytes)) }.getOrNull()
            ?: throw ImagenNoSoportadaException("No se pudo abrir la imagen")
        val lado = maxOf(original.width, original.height)
        // Ya chica y liviana: se manda como llego.
        if (lado <= ladoMaximo && bytes.size <= sinRecomprimir) return ImagenParaModelo(bytes, mimeOriginal)

        return ImagenParaModelo(jpeg(escalar(original, minOf(1.0, ladoMaximo.toDouble() / lado))), "image/jpeg")
    }

    private fun escalar(original: BufferedImage, escala: Double): BufferedImage {
        val ancho = maxOf(1, (original.width * escala).toInt())
        val alto = maxOf(1, (original.height * escala).toInt())
        // A RGB con fondo blanco: un PNG con transparencia a JPEG quedaria negro.
        val destino = BufferedImage(ancho, alto, BufferedImage.TYPE_INT_RGB)
        val g = destino.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            g.color = Color.WHITE
            g.fillRect(0, 0, ancho, alto)
            g.drawImage(original, 0, 0, ancho, alto, null)
        } finally {
            g.dispose()
        }
        return destino
    }

    private fun jpeg(imagen: BufferedImage): ByteArray {
        val escritor = ImageIO.getImageWritersByFormatName("jpeg").next()
        val salida = ByteArrayOutputStream()
        ImageIO.createImageOutputStream(salida).use { flujo ->
            escritor.output = flujo
            val param = escritor.defaultWriteParam.apply {
                compressionMode = ImageWriteParam.MODE_EXPLICIT
                compressionQuality = CALIDAD_JPEG
            }
            escritor.write(null, IIOImage(imagen, null, null), param)
        }
        escritor.dispose()
        return salida.toByteArray()
    }

    internal enum class Formato { JPEG, PNG, WEBP }

    companion object {
        /** El mismo tope de WhatsApp para imagenes. */
        const val MAX_BYTES = 5L * 1024 * 1024

        /** Lado mayor con que llega al modelo: suficiente para leerla, barato en tokens. */
        const val LADO_MAXIMO = 1024

        /** Lado mayor de la miniatura de un enlace: nitida en el chat y de unos 100 KB. */
        const val LADO_MINIATURA = 800

        /** Lado mayor de un documento: lo justo para leer una factura impresa. */
        const val LADO_DOCUMENTO = 2000

        private const val BYTES_SIN_RECOMPRIMIR = 1_000_000
        /** WhatsApp no muestra vistas previas con imagenes pesadas: arriba de esto se recomprime. */
        private const val BYTES_MINIATURA = 250_000
        private const val CALIDAD_JPEG = 0.85f

        /** Por los primeros bytes del archivo, no por el mime que declaren. */
        internal fun formato(b: ByteArray): Formato? = when {
            b.size >= 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() && b[2] == 0xFF.toByte() -> Formato.JPEG
            b.size >= 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() &&
                b[3] == 'G'.code.toByte() -> Formato.PNG
            b.size >= 12 && String(b, 0, 4, Charsets.US_ASCII) == "RIFF" &&
                String(b, 8, 4, Charsets.US_ASCII) == "WEBP" -> Formato.WEBP
            else -> null
        }
    }
}

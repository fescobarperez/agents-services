package com.erp_maya.agent.channel.planner

import com.erp_maya.agent.channel.web.WebException
import io.micronaut.core.annotation.Nullable
import io.micronaut.serde.annotation.Serdeable
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Una marca: el trazo (puntos x,y de 0 a 1 sobre la imagen) y lo que cambiaría ahí. */
@Serdeable
data class PlannerMark(val n: Int, val comment: String, val points: List<List<Double>>)

/**
 * Las marcas vigentes de la sesión, sobre una imagen: el render de una opción
 * (`letter`) o la foto de su espacio (`letter` null). `composite` es esa imagen
 * ya marcada (web_media), la que recibe el modelo para ubicar cada cambio;
 * `job`, el render que las está aplicando.
 */
@Serdeable
data class PlannerMarks(
    val media: String,
    @Nullable val letter: String? = null,
    val composite: String,
    val items: List<PlannerMark>,
    @Nullable val job: Long? = null,
)

/**
 * Las marcas que el visitante dibuja con el lápiz sobre la imagen del
 * planificador. Sin IO: validar lo que manda el widget, decir dónde está cada
 * marca («abajo a la izquierda»), saber a qué render se aplican y dibujarlas
 * sobre la imagen para el modelo.
 *
 * Las de un render se aplican al siguiente render de esa propuesta o de una
 * que salga de ella (Tino crea la propuesta nueva con los cambios) y se
 * consumen cuando ese render sale. Las de la foto de su espacio dicen dónde va
 * o qué cambiar en el lugar: valen para todos los renders sobre esa foto.
 */
object PlannerMarcas {

    const val MAX_MARCAS = 8
    const val MAX_PUNTOS = 400
    const val LARGO_COMENTARIO = 200

    /** Valida y limpia las marcas del widget: numeradas en orden, con trazo y comentario. */
    fun normalizar(entrada: List<PlannerMarkIn>): List<PlannerMark> {
        if (entrada.size > MAX_MARCAS) throw WebException(400, "TOO_MANY", "Máximo $MAX_MARCAS marcas por imagen")
        return entrada.mapIndexed { i, m ->
            val comentario = m.comment?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
            if (comentario.isEmpty()) throw WebException(400, "MARK_COMMENT", "Escribe qué cambiarías en la marca ${i + 1}")
            if (comentario.length > LARGO_COMENTARIO) throw WebException(400, "TOO_LONG", "Máximo $LARGO_COMENTARIO caracteres por marca")
            val puntos = trazo(m.points.orEmpty())
            if (puntos.isEmpty()) throw WebException(400, "MARK_POINTS", "La marca ${i + 1} no tiene trazo")
            PlannerMark(i + 1, comentario, puntos)
        }
    }

    /** Solo pares finitos, dentro de la imagen, sin repetidos seguidos y a lo mas [MAX_PUNTOS] (repartidos). */
    private fun trazo(crudo: List<List<Double>>): List<List<Double>> {
        val limpios = crudo.asSequence()
            .filter { it.size == 2 && it.all { v -> v.isFinite() } }
            .map { listOf(fijo(it[0]), fijo(it[1])) }
            .fold(mutableListOf<List<Double>>()) { acc, p -> if (acc.lastOrNull() != p) acc += p; acc }
        if (limpios.size <= MAX_PUNTOS) return limpios
        val paso = (limpios.size - 1).toDouble() / (MAX_PUNTOS - 1)
        return (0 until MAX_PUNTOS).map { limpios[Math.round(it * paso).toInt()] }
    }

    private fun fijo(v: Double): Double = BigDecimal(v.coerceIn(0.0, 1.0)).setScale(4, RoundingMode.HALF_UP).toDouble()

    /** Donde esta la marca en la imagen, por el centro de su trazo: «abajo a la izquierda», «al centro»… */
    fun zona(puntos: List<List<Double>>, lang: String = "es"): String {
        val en = lang == "en"
        val xs = puntos.map { it[0] }
        val ys = puntos.map { it[1] }
        if (xs.isEmpty()) return if (en) "in the image" else "en la imagen"
        if (xs.max() - xs.min() > 0.6 && ys.max() - ys.min() > 0.6) return if (en) "across most of the image" else "en casi toda la imagen"
        val cx = (xs.min() + xs.max()) / 2
        val cy = (ys.min() + ys.max()) / 2
        val h = when { cx < 1.0 / 3 -> 0; cx > 2.0 / 3 -> 2; else -> 1 }
        val v = when { cy < 1.0 / 3 -> 0; cy > 2.0 / 3 -> 2; else -> 1 }
        return if (en) {
            val hs = listOf("left", "center", "right")[h]
            when { v == 1 && h == 1 -> "in the center"; v == 1 -> "on the $hs"; else -> listOf("top", "", "bottom")[v] + " " + hs }
        } else {
            val hs = listOf("a la izquierda", "al centro", "a la derecha")[h]
            when { v == 1 && h == 1 -> "al centro"; v == 1 -> hs; else -> listOf("arriba", "", "abajo")[v] + " " + hs }
        }
    }

    /** «1) abajo al centro: la isla toda en madera; 2) arriba a la derecha: quitar la ventana». */
    fun lista(items: List<PlannerMark>, lang: String = "es"): String =
        items.joinToString("; ") { "${it.n}) ${zona(it.points, lang)}: ${it.comment}" }

    /**
     * Las marcas de la sesion si siguen sobre una imagen que esta en pantalla:
     * la foto de su espacio que tiene ahora, o el render vigente de su opcion.
     */
    fun vigentes(s: PlannerSessionRow, opciones: List<PlannerOptionRow>): PlannerMarks? {
        val m = s.marks ?: return null
        val sigue = if (m.letter == null) m.media == s.photoMediaId
        else opciones.any { it.letter == m.letter && it.renderMediaId == m.media }
        return m.takeIf { sigue }
    }

    /**
     * ¿El render de esta opcion aplica las marcas? Las de la foto, siempre; las
     * de un render, si es la opcion marcada o una que salio de ella.
     */
    fun aplica(m: PlannerMarks, o: PlannerOptionRow, opciones: List<PlannerOptionRow>): Boolean {
        val marcada = m.letter ?: return true
        var actual: PlannerOptionRow? = o
        var vueltas = 0
        while (actual != null && vueltas++ <= PlannerSessionRepository.MAX_LETRAS) {
            if (actual.letter == marcada) return true
            val padre = actual.parentLetter ?: return false
            actual = opciones.firstOrNull { it.letter == padre }
        }
        return false
    }

    /**
     * Dibuja las marcas sobre la imagen (la misma que vio el visitante): cada
     * trazo en rojo con borde blanco y su numero en un circulo al inicio, como
     * en el widget. Modifica `img`.
     */
    fun dibujar(img: BufferedImage, items: List<PlannerMark>) {
        val w = img.width.toDouble()
        val h = img.height.toDouble()
        val diagonal = hypot(w, h)
        val grosor = max(3.0, diagonal * 0.006).toFloat()
        val radio = max(11.0, diagonal * 0.018)
        val g = img.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
            items.forEach { m ->
                val puntos = m.points.map { it[0] * w to it[1] * h }
                val forma = if (puntos.size == 1) {
                    val (x, y) = puntos[0]
                    Ellipse2D.Double(x - grosor * 2, y - grosor * 2, grosor * 4.0, grosor * 4.0)
                } else {
                    Path2D.Double().apply {
                        moveTo(puntos[0].first, puntos[0].second)
                        puntos.drop(1).forEach { (x, y) -> lineTo(x, y) }
                    }
                }
                g.stroke = BasicStroke(grosor + max(2f, grosor * 0.7f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                g.color = Color.WHITE
                g.draw(forma)
                g.stroke = BasicStroke(grosor, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                g.color = ROJO
                g.draw(forma)
            }
            // Los numeros encima de todos los trazos: que ninguno quede tapado.
            items.forEach { m ->
                val cx = min(max(m.points[0][0] * w, radio + 1), w - radio - 1)
                val cy = min(max(m.points[0][1] * h, radio + 1), h - radio - 1)
                val circulo = Ellipse2D.Double(cx - radio, cy - radio, radio * 2, radio * 2)
                g.color = ROJO
                g.fill(circulo)
                g.stroke = BasicStroke(max(2f, (radio * 0.16).toFloat()))
                g.color = Color.WHITE
                g.draw(circulo)
                g.font = Font(Font.SANS_SERIF, Font.BOLD, (radio * 1.2).toInt().coerceAtLeast(10))
                val texto = m.n.toString()
                val fm = g.fontMetrics
                g.drawString(texto, (cx - fm.stringWidth(texto) / 2.0).toFloat(), (cy + (fm.ascent - fm.descent) / 2.0).toFloat())
            }
        } finally {
            g.dispose()
        }
    }

    /** El rojo de las marcas (el mismo del widget): se distingue sobre madera, piedra y vegetacion. */
    private val ROJO = Color(255, 45, 85)
}

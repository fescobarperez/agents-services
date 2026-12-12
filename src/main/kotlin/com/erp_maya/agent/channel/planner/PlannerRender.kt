package com.erp_maya.agent.channel.planner

import com.erp_maya.agent.erp.domain.ProductTemplate

/**
 * Instrucciones para el modelo de imagenes del render de una opcion.
 *
 * Se arman SOLO desde la opcion: lo que se ve es lo que se cotiza. Con
 * plantilla, cada eleccion aporta su `renderText` (lo que la empresa escribio
 * para dibujarla); sin el, su etiqueta. Con foto del espacio se edita la foto
 * real; sin ella se genera una escena neutra con lo cotizado al centro. Con
 * marcas del visitante, el modelo recibe ademas la imagen marcada y lo que
 * cambia en cada marca; si marco un render, se edita ese render.
 */
object PlannerRender {

    fun instrucciones(
        tipo: ProjectType,
        o: PlannerOptionRow,
        plantilla: ProductTemplate?,
        notas: Map<String, String>,
        conFoto: Boolean,
        /** La base es el render que marco (no la foto de su espacio). */
        sobreRender: Boolean = false,
        /** Sus marcas: van como segunda imagen (la misma, marcada) con lo de cada una. */
        marcas: List<PlannerMark> = emptyList(),
    ): String = buildString {
        if (sobreRender) {
            append("Edita esta imagen del proyecto del cliente para aplicar los cambios que marcó. Resultado fotorrealista; ")
            append("conserva igual todo lo que no marcó: encuadre, espacio, luz y el resto del proyecto.\n")
        } else if (conFoto) {
            append("Edita esta foto real del espacio del cliente para mostrar cómo quedaría su proyecto. Resultado fotorrealista, ")
            append("con la misma luz, perspectiva y escala de la foto.\n")
        } else {
            append("Genera una imagen fotorrealista del proyecto terminado, en un espacio residencial sencillo y bien iluminado, ")
            append("con el proyecto como protagonista y vista de tres cuartos.\n")
        }
        append("Qué mostrar: ").append(plantilla?.productName ?: tipo.label).append(".\n")
        if (plantilla == null) ficha(tipo.description)?.let { append("Cómo es (ficha del producto): ").append(it).append("\n") }
        elecciones(o, plantilla).takeIf { it.isNotEmpty() }?.let { append("Diseño: ").append(it.joinToString("; ")).append(".\n") }
        o.spec.pedidos().takeIf { it.isNotEmpty() }?.let { append("Cambios que pidió el cliente (mandan sobre lo anterior; muéstralos así): ").append(it.joinToString("; ")).append(".\n") }
        o.details.firstOrNull { it.kind == PlannerDetail.SIZE }?.let { append("Medidas aproximadas (ancho × fondo × alto): ").append(it.value).append(".\n") }
        o.details.filter { it.kind == PlannerDetail.PARAM }.takeIf { it.isNotEmpty() }?.let { ps ->
            append(ps.joinToString("; ") { "${it.label}: ${it.value}" }).append(".\n")
        }
        o.details.firstOrNull { it.kind == PlannerDetail.QUANTITY }?.let { append(it.label).append(": ").append(it.value).append(".\n") }
        notas.takeIf { it.isNotEmpty() }?.let { append("Contexto del cliente: ").append(it.entries.joinToString("; ") { e -> "${e.key}: ${e.value}" }).append(".\n") }
        if (marcas.isNotEmpty()) {
            append("Recibes dos imágenes: la primera es la que editas; la segunda es la misma con marcas rojas numeradas que dibujó el cliente, ")
            append("solo para ubicar cada cambio. Aplica en la primera lo que pide cada marca, en esa zona: ")
            append(PlannerMarcas.lista(marcas)).append(".\n")
            append("El resultado es la primera imagen editada, sin las marcas, los números ni los trazos de la segunda.\n")
        } else if (conFoto) {
            append("Si el cliente dibujó marcas en la foto, coloca el proyecto en esa zona y borra las marcas.\n")
        }
        val conMarcas = marcas.isNotEmpty()
        append("Reglas: muestra SOLO lo descrito").append(if (conMarcas) " y lo que piden las marcas" else "")
        append(". No agregues muebles, cojines, plantas, alfombras, lámparas, decoración ni personas")
        append(if (conMarcas) " que no pidan" else "")
        append(
            when {
                conFoto && conMarcas -> ". Fuera de lo marcado, no cambies la casa, las ventanas, el jardín ni lo que ya existe."
                conFoto -> ". No cambies la casa, las ventanas, el jardín ni lo que ya existe."
                else -> "."
            },
        )
        append(" Sin textos, logotipos ni marcas de agua.")
    }

    /**
     * De la descripcion del producto, lo que se dibuja: el primer parrafo (que
     * es) y las lineas de materiales y estilo. Sin beneficios ni precios.
     */
    fun ficha(descripcion: String?): String? {
        val texto = descripcion?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val lineas = texto.lines().map { it.trim() }
        val extra = lineas.filter { it.startsWith("Materiales:", true) || it.startsWith("Estilo:", true) }
        return (listOf(texto.substringBefore("\n\n").replace(Regex("\\s+"), " ")) + extra)
            .distinct().joinToString(" ").take(LARGO_FICHA)
    }

    private const val LARGO_FICHA = 500

    /** Cada eleccion vigente: su renderText si la empresa lo escribio; si no, «Opcion: Eleccion». */
    fun elecciones(o: PlannerOptionRow, plantilla: ProductTemplate?): List<String> {
        if (plantilla == null) return emptyList()
        return plantilla.options.mapNotNull { op ->
            val codigo = PlannerSpecs.eleccion(o.spec, plantilla, op) ?: return@mapNotNull null
            val c = op.choices.firstOrNull { it.code == codigo } ?: return@mapNotNull null
            c.renderText?.trim()?.takeIf { it.isNotEmpty() } ?: "${op.label}: ${c.label}"
        }
    }
}

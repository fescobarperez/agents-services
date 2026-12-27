package com.erp_maya.agent.channel.planner

import com.erp_maya.agent.erp.domain.ProductTemplate
import com.erp_maya.agent.erp.domain.TemplateOption

/**
 * Instrucciones para el modelo de imagenes del render de una opcion.
 *
 * Se arman SOLO desde la opcion: lo que se ve es lo que se cotiza. Dependen de
 * la imagen de la que parte ([BaseRender]):
 *  - la foto del catalogo o su ultima imagen: se editan. Le gustaron asi, de
 *    modo que solo se pide lo que cambia y todo lo demas se conserva;
 *  - la foto de su espacio: se edita esa foto real para poner ahi el proyecto,
 *    con la imagen del diseño que eligio de referencia si la hay;
 *  - ninguna: una escena neutra con lo cotizado al centro.
 * Con plantilla, cada eleccion aporta su `renderText` (lo que la empresa
 * escribio para dibujarla); sin el, su etiqueta. Con marcas del visitante, el
 * modelo recibe ademas la imagen marcada y lo que cambia en cada marca.
 */
object PlannerRender {

    fun instrucciones(
        tipo: ProjectType,
        o: PlannerOptionRow,
        plantilla: ProductTemplate?,
        notas: Map<String, String>,
        base: BaseRender,
        /** Con [BaseRender.RENDER]: la propuesta de esa imagen. Lo que ya trae no se vuelve a pedir. */
        previa: PlannerOptionRow? = null,
        /** Sus marcas: van como segunda imagen (la misma, marcada) con lo de cada una. */
        marcas: List<PlannerMark> = emptyList(),
        /** Con [BaseRender.ESPACIO]: la ultima imagen que recibe es el diseño que eligio. */
        conDiseno: Boolean = false,
    ): String = when (base) {
        BaseRender.CATALOGO, BaseRender.RENDER -> editar(tipo, o, plantilla, base, previa, marcas)
        BaseRender.ESPACIO, BaseRender.CERO -> componer(tipo, o, plantilla, notas, base == BaseRender.ESPACIO, marcas, conDiseno)
    }

    /** Sobre una imagen que ya le gusto (la del catalogo o la ultima suya): solo lo que cambia. */
    private fun editar(
        tipo: ProjectType,
        o: PlannerOptionRow,
        plantilla: ProductTemplate?,
        base: BaseRender,
        previa: PlannerOptionRow?,
        marcas: List<PlannerMark>,
    ): String = buildString {
        val conMarcas = marcas.isNotEmpty()
        val cambios = cambios(o, plantilla, previa)
        val medidas = medidas(o)
        val antes = previa?.let(::medidas)
        val otraMedida = previa != null && medidas != null && medidas != antes
        val imagen = if (base == BaseRender.CATALOGO) "esta foto del catálogo, el proyecto que eligió el cliente," else "esta imagen del proyecto del cliente"
        if (conMarcas || cambios.isNotEmpty() || otraMedida) {
            append("Edita ").append(imagen).append(" para aplicar los cambios que ").append(if (conMarcas) "marcó" else "pidió")
            append(". Resultado fotorrealista; conserva igual todo lo que no ")
            append(when { conMarcas && cambios.isNotEmpty() -> "marcó ni pidió"; conMarcas -> "marcó"; else -> "pidió" })
            append(": encuadre, espacio, luz, materiales, colores y el resto del proyecto.\n")
        } else {
            append("Edita ").append(imagen).append(" sin cambiarle nada: le gustó así. Resultado fotorrealista, con el mismo encuadre, espacio, luz, ")
            append("materiales y colores, y cada objeto en su lugar.\n")
        }
        append("Qué muestra: ").append(plantilla?.productName ?: tipo.label).append(".\n")
        if (cambios.isNotEmpty()) append("Cambios que pidió el cliente (aplica solo estos): ").append(cambios.joinToString("; ")).append(".\n")
        previa?.spec?.pedidos()?.takeIf { it.isNotEmpty() }?.let {
            append("Cambios de antes, que la imagen ya trae (consérvalos, salvo que los de ahora digan otra cosa): ").append(it.joinToString("; ")).append(".\n")
        }
        if (otraMedida) {
            append("Cambió las medidas (ancho × fondo × alto): ").append(antes?.let { "de $it a $medidas" } ?: medidas).append("; ajusta las proporciones del proyecto.\n")
        } else if (base == BaseRender.CATALOGO && medidas != null) {
            append("Medidas de su proyecto (ancho × fondo × alto): ").append(medidas).append(", solo como referencia de proporción; no cambies el encuadre ni el espacio.\n")
        }
        imagenes(marcas, conDiseno = false)
        append("Reglas: no agregues, quites ni muevas nada que no se pida; donde quites algo, completa con lo que habría detrás.")
        if (conMarcas) {
            append(" Fuera de lo marcado").append(if (cambios.isNotEmpty()) " y de esos cambios" else "")
            append(", no cambies la casa, las ventanas, el jardín ni lo que ya existe.")
        }
        append(" Sin textos, logotipos ni marcas de agua.")
    }

    /** El proyecto terminado: en la foto real de su espacio o en una escena neutra. */
    private fun componer(
        tipo: ProjectType,
        o: PlannerOptionRow,
        plantilla: ProductTemplate?,
        notas: Map<String, String>,
        conFoto: Boolean,
        marcas: List<PlannerMark>,
        conDiseno: Boolean,
    ): String = buildString {
        val conMarcas = marcas.isNotEmpty()
        val pedidos = o.spec.pedidos()
        if (conFoto) {
            append("Edita esta foto real del espacio del cliente para mostrar cómo quedaría su proyecto. Resultado fotorrealista, ")
            append("con la misma luz, perspectiva y escala de la foto.\n")
        } else {
            append("Genera una imagen fotorrealista del proyecto terminado, en un espacio residencial sencillo y bien iluminado, ")
            append("con el proyecto como protagonista y vista de tres cuartos.\n")
        }
        append("Qué mostrar: ").append(plantilla?.productName ?: tipo.label).append(".\n")
        if (plantilla == null) ficha(tipo.description)?.let { append("Cómo es (ficha del producto): ").append(it).append("\n") }
        elecciones(o, plantilla).takeIf { it.isNotEmpty() }?.let { append("Diseño: ").append(it.joinToString("; ")).append(".\n") }
        if (pedidos.isNotEmpty()) append("Cambios que pidió el cliente (mandan sobre lo anterior; muéstralos así): ").append(pedidos.joinToString("; ")).append(".\n")
        medidas(o)?.let { append("Medidas aproximadas (ancho × fondo × alto): ").append(it).append(".\n") }
        o.details.filter { it.kind == PlannerDetail.PARAM }.takeIf { it.isNotEmpty() }?.let { ps ->
            append(ps.joinToString("; ") { "${it.label}: ${it.value}" }).append(".\n")
        }
        o.details.firstOrNull { it.kind == PlannerDetail.QUANTITY }?.let { append(it.label).append(": ").append(it.value).append(".\n") }
        notas.takeIf { it.isNotEmpty() }?.let { append("Contexto del cliente: ").append(it.entries.joinToString("; ") { e -> "${e.key}: ${e.value}" }).append(".\n") }
        imagenes(marcas, conDiseno)
        if (conFoto && !conMarcas) append("Si el cliente dibujó marcas en la foto, coloca el proyecto en esa zona y borra las marcas.\n")
        append("Reglas: muestra SOLO lo descrito")
        if (conDiseno) append(", el diseño que eligió")
        if (conMarcas) append(" y lo que piden las marcas")
        append(". No agregues muebles, cojines, plantas, alfombras, lámparas, decoración ni personas")
        append(when { conMarcas -> " que no pidan"; pedidos.isNotEmpty() -> " que no haya pedido"; else -> "" })
        if (conFoto) {
            append(if (conMarcas) ". Fuera de lo marcado, no cambies" else ". No cambies").append(" la casa, las ventanas, el jardín ni lo que ya existe")
            if (conDiseno) append(", salvo lo que el proyecto reemplaza")
        }
        append(". Sin textos, logotipos ni marcas de agua.")
    }

    /** Que es cada imagen que recibe, cuando va mas de una. */
    private fun StringBuilder.imagenes(marcas: List<PlannerMark>, conDiseno: Boolean) {
        val conMarcas = marcas.isNotEmpty()
        if (!conMarcas && !conDiseno) return
        append(if (conMarcas && conDiseno) "Recibes tres imágenes" else "Recibes dos imágenes").append(": la primera es la que editas")
        if (conMarcas) append("; la segunda es la misma con marcas rojas numeradas que dibujó el cliente, solo para ubicar cada cambio")
        if (conDiseno) append("; la ").append(if (conMarcas) "tercera" else "segunda").append(" es el diseño que eligió el cliente")
        append(".\n")
        if (conMarcas) {
            append("Aplica en la primera lo que pide cada marca, en esa zona: ").append(PlannerMarcas.lista(marcas)).append(".\n")
            if (marcas.any { !it.more.isNullOrEmpty() }) {
                append("Los trazos con el mismo número son un solo pedido: aplícalo en cada uno de esos lugares.\n")
            }
            append("El resultado es la primera imagen editada, sin las marcas, los números ni los trazos de la segunda.\n")
        }
        if (conDiseno) {
            append("Pon ese mismo diseño en el espacio de la primera: sus formas, materiales, colores y detalles, a la escala y en la perspectiva de la foto. ")
            append("De la imagen del diseño no copies el lugar, el fondo ni la luz.\n")
        }
    }

    /**
     * Lo que esta propuesta cambia respecto de la imagen de la que parte: sus
     * elecciones, los datos de la plantilla y lo que pidio. Sin `previa` la
     * imagen es la del catalogo, que muestra el producto con todo por defecto.
     */
    fun cambios(o: PlannerOptionRow, plantilla: ProductTemplate?, previa: PlannerOptionRow?): List<String> {
        val antes = previa?.spec ?: OptionSpec(o.spec.productId)
        val elegidas = plantilla?.options.orEmpty().mapNotNull { op ->
            val codigo = PlannerSpecs.eleccion(o.spec, plantilla!!, op)
            if (codigo == null || codigo == PlannerSpecs.eleccion(antes, plantilla, op)) null else comoSeDibuja(op, codigo)
        }
        val datos = plantilla?.params.orEmpty().filter { it.code !in PlannerSpecs.MEDIDAS }.mapNotNull { p ->
            val valor = o.spec.params[p.code] ?: return@mapNotNull null
            val anterior = antes.params[p.code] ?: p.defaultValue
            if (anterior != null && anterior.compareTo(valor) == 0) null
            else "${p.label}: ${valor.stripTrailingZeros().toPlainString()}${p.unit?.let { " $it" }.orEmpty()}"
        }
        return elegidas + datos + o.spec.pedidos().filter { x -> antes.pedidos().none { it.equals(x, ignoreCase = true) } }
    }

    private fun medidas(o: PlannerOptionRow): String? = o.details.firstOrNull { it.kind == PlannerDetail.SIZE }?.value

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

    /** Cada eleccion vigente, como se dibuja. */
    fun elecciones(o: PlannerOptionRow, plantilla: ProductTemplate?): List<String> {
        if (plantilla == null) return emptyList()
        return plantilla.options.mapNotNull { op -> PlannerSpecs.eleccion(o.spec, plantilla, op)?.let { comoSeDibuja(op, it) } }
    }

    /** El renderText de una eleccion si la empresa lo escribio; si no, «Opcion: Eleccion». */
    private fun comoSeDibuja(op: TemplateOption, codigo: String): String? {
        val c = op.choices.firstOrNull { it.code == codigo } ?: return null
        return c.renderText?.trim()?.takeIf { it.isNotEmpty() } ?: "${op.label}: ${c.label}"
    }
}

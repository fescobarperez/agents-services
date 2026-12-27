package com.erp_maya.agent.channel.planner

import com.erp_maya.agent.erp.domain.ProductTemplate
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * Lo que el agente del planificador sabe en cada turno: lo que el visitante
 * tiene en pantalla (presupuesto, opciones con su semaforo, detalles) y como
 * se trabaja con las herramientas. Sin IO: lo arma [PlannerAgentContext].
 *
 * El tono y el rol los pone el prompt del tipo de agente y el playbook (se
 * editan en la consola); aqui va solo lo que depende del codigo: el estado y
 * el uso de las herramientas `planificador.*`.
 */
object PlannerPrompt {

    fun texto(
        w: PlannerWidget,
        s: PlannerSessionRow,
        opciones: List<PlannerOptionRow>,
        plantilla: ProductTemplate?,
        currency: String,
        /** Renders por diseño (0 = el planificador no hace renders). */
        rendersMax: Int = 0,
        /** El tipo o producto que tiene elegido (resuelto: un producto de la lista no esta en `w.projectTypes`). */
        tipoActivo: ProjectType? = null,
        /** Categorias para elegir producto de una lista. */
        categorias: List<PlannerCategoryView> = emptyList(),
        /** Puede poner el catalogo en pantalla (planificador.catalogo concedida y el catalogo en el chat encendido). */
        catalogoEnPantalla: Boolean = false,
        /** Los productos que aparto para compararlos (resueltos, en el orden en que los ve). */
        comparando: List<ProjectType> = emptyList(),
    ): String = buildString {
        val conContacto = w.contactWhatsapp != null
        val m = { v: BigDecimal -> dinero(v, currency) }
        appendLine("Planificador por presupuesto: lo que el visitante ve ahora en pantalla.")
        appendLine("- Presupuesto: ${s.budget?.let(m) ?: "aun no lo indica (preguntalo si hace falta para orientar)"}")
        val tipo = tipoActivo ?: w.projectTypes.firstOrNull { it.code == s.projectType }
        // Eligio un producto con foto: esa foto es la base de sus renders.
        val conFotoDelCatalogo = tipo?.imageVersion != null
        val fijos = if (w.projectTypes.isEmpty()) "" else " Tipos fijos: ${w.projectTypes.joinToString(", ") { "${it.code}=${it.label}" }}."
        val deLista = if (categorias.isEmpty()) "" else " Categorias (elige producto de la lista o con planificador.productos): " +
            categorias.joinToString(", ") { "${it.name} (${it.id})" } + "."
        appendLine("- Proyecto elegido: ${tipo?.let { "${it.label} (${it.code})" + (it.unit?.let { u -> ", se vende por $u" } ?: "") } ?: "aun no elige"}.$fijos$deLista")
        tipo?.description?.trim()?.takeIf { it.isNotEmpty() }?.let {
            appendLine("- De que se trata (ficha del producto): ${it.replace(Regex("\\s+"), " ").take(LARGO_FICHA)}")
        }
        if (comparando.size > 1 || (comparando.isNotEmpty() && tipo == null)) {
            appendLine("- Productos que aparto para comparar, en ese orden (en pantalla ve solo el elegido): " +
                comparando.joinToString("; ") { p ->
                    "${p.label} (${p.code})" + (p.description?.trim()?.takeIf { it.isNotEmpty() }?.let { ": ${it.replace(Regex("\\s+"), " ").take(LARGO_COMPARADO)}" } ?: "")
                } + "." +
                (if (tipo == null) " Todavia no elige: si pregunta, ayudalo a decidir entre ellos; no pidas medidas ni armes la propuesta hasta que elija. " +
                    "Lo elige tocando su miniatura o si te dice cual (marcalo con planificador.producto)."
                else " Cambia de uno a otro tocando su miniatura, sin avisarte: habla del elegido, aunque antes hablaran de otro."))
        }
        // Lleva varios: los mensajes dicen de cual hablan ([PlannerService.sobreCual]).
        if (tipo != null && (comparando.any { it.code != tipo.code } || opciones.any { it.projectType != tipo.code })) {
            appendLine("- Sus mensajes empiezan con ${sobre("producto")}: el que tenia elegido al escribir. Lo que pide ahi es solo para ese producto; " +
                "no lo apliques a otro ni le sumes lo que pidio para otro. Es una nota interna: no la escribas ni la menciones.")
        }
        if (s.notes.isNotEmpty()) appendLine("- Notas: ${s.notes.entries.joinToString("; ") { "${it.key}=${it.value}" }}")
        // Al comparar, las propuestas de los demas productos son otros diseños: aparte, para que no parta de ellas.
        val (suyas, ajenas) = opciones.partition { s.projectType == null || it.projectType == s.projectType }
        if (opciones.isEmpty()) {
            appendLine("- Opciones: ninguna todavia.")
        } else {
            if (suyas.isEmpty()) {
                appendLine("- Opciones del producto elegido: ninguna todavia (la primera se crea sin desde; maximo ${w.maxOptions} entre todos).")
            } else {
                appendLine("- Opciones (activa: ${s.activeLetter ?: "-"}; maximo ${w.maxOptions}):")
                suyas.forEach { o -> appendLine("  ${linea(o, s.budget, w.fitThresholdPct, currency)}") }
            }
            if (ajenas.isNotEmpty()) {
                appendLine("- Opciones de OTROS productos que vio antes. No partas de ellas ni les apliques lo que pide ahora, que es para el elegido; " +
                    "solo si dice que quiere volver a uno de esos, planificador.activar con su letra:")
                ajenas.forEach { o ->
                    val de = (comparando + w.projectTypes).firstOrNull { it.code == o.projectType }?.let { "${it.label} (${it.code})" } ?: o.projectType
                    appendLine("  [$de] ${linea(o, s.budget, w.fitThresholdPct, currency)}")
                }
            }
            val activa = opciones.firstOrNull { it.letter == s.activeLetter }
            val otras = opciones.filter { it.letter != activa?.letter && it.projectType == activa?.projectType }
            if (conFotoDelCatalogo && activa != null && activa.renderMediaId == null && PlannerBase.esOriginal(activa, opciones) && otras.isNotEmpty()) {
                // La que tenia en pantalla; si no paso por ahi (Tino la activo), la mas reciente.
                val llevaba = otras.firstOrNull { it.letter == s.beforeOriginal } ?: otras.last()
                appendLine("- Volvio a ver el producto como esta en el catalogo: la activa va sin los cambios de las otras; no los repitas si no los pide " +
                    "(lo que llevaba es la ${llevaba.letter}: si la quiere de vuelta, planificador.activar con esa letra).")
            }
        }
        if (rendersMax > 0) {
            val con = opciones.filter { it.renderStatus == PlannerService.RENDER_LISTO }.map { it.letter }
            val enCamino = opciones.filter { it.renderStatus == PlannerService.RENDER_EN_CAMINO }.map { it.letter }
            appendLine("- Renders de este diseño: ${s.rendersUsed} de $rendersMax" + (if (con.isEmpty()) "" else "; ya tienen render: ${con.joinToString(", ")}") +
                (if (enCamino.isEmpty()) "" else "; en camino: ${enCamino.joinToString(", ")}") +
                (if (s.photoMediaId != null) ". Subio foto de su espacio (el render sale sobre ella; lo que se ve en ella esta en la conversacion como [Foto del cliente])."
                else if (conFotoDelCatalogo) ". Sin foto de su espacio: el render parte de la foto del catalogo de su producto (o de su ultima imagen, si ya tiene) y cambia solo lo que pida; si sube la de su espacio, el diseño sale ahi."
                else ". Sin foto de su espacio (puede subirla para que el render salga sobre ella)."))
            PlannerMarcas.vigentes(s, opciones)?.let { m ->
                val sobre = when {
                    m.product != null -> "la foto del catalogo de su producto"
                    m.letter != null -> "el render de la propuesta ${m.letter}"
                    else -> "la foto de su espacio"
                }
                val alcance = when {
                    m.product != null -> "el render que parta de esa foto las aplica"
                    m.letter != null -> "el siguiente render de esa propuesta, o de una que salga de ella, las aplica"
                    else -> "los renders sobre su foto las toman en cuenta"
                }
                appendLine("- Marcas que dibujo con el lapiz sobre $sobre ($alcance): ${PlannerMarcas.lista(m.items)}.")
            }
        }
        plantilla?.let { appendLine(definicion(it)) }
        appendLine()
        appendLine("Como trabajas en el planificador:")
        appendLine("1. Cuando el visitante describe su idea, crea la primera opcion con planificador.opcion con lo que dijo; lo que no dijo queda por defecto. No esperes a tenerlo todo." +
            " Si el producto se vende por m², pide el largo y el fondo en metros y mandalos como medidas (ancho y profundidad): el area se calcula sola. Si se vende por unidad, usa cantidad." +
            " Si ya sabes que producto quiere pero aun no se puede armar (faltan medidas u otro dato), marcalo enseguida con planificador.producto." +
            " Elige el producto que es exactamente lo que pidio, no uno que trae mas cosas: si pide solo un deck, un deck y no un «deck con pérgola»." +
            " Si el producto elegido no es lo que quiere, cambia de producto; no lo arregles con un cambio pedido.")
        appendLine("2. El visitante ve UNA sola propuesta: la opcion activa. Cada cambio que pida es una opcion NUEVA con desde=<letra activa>, o sin desde si no hay activa (nunca reemplaces ni borres): " +
            "queda activa y es la que ve. No le hables de opciones ni de letras (A, B…): di «tu propuesta». Si quiere volver a como estaba antes, usa planificador.activar." +
            (if (conFotoDelCatalogo) " Si quiere verlo otra vez como en la foto del catalogo, sin sus cambios, crea la propuesta sin desde, con las medidas que ya tenia." else ""))
        appendLine("   Si pide un material, acabado u otro cambio que la plantilla no tiene (o el producto no tiene plantilla), no digas que no se puede: " +
            "crea la propuesta nueva con planificador.opcion(desde=<letra activa>, cambios=<lo que pidio>). Mantiene el total, se dibuja en el render y va " +
            "en el mensaje al asesor; dile que un asesor confirma el precio de ese cambio. Si la plantilla si lo tiene como eleccion, usa opciones (eso si cambia el precio).")
        appendLine("   `cambios` es para eso (un material o acabado que la plantilla no tiene) y para lo que quiera quitar, agregar o cambiar en la imagen (un objeto, un color): " +
            "escribelo como una orden corta y completa, p. ej. «quitar los platos de la repisa de arriba». Si solo es un adorno de la foto, no hables de su precio. " +
            "Las medidas van siempre en medidas (ancho, profundidad…) o cantidad, " +
            "nunca en cambios, y lo que describe del proyecto (para que es, donde va) va con planificador.anotar.")
        appendLine("   No ofrezcas elegir algo que la plantilla no tiene: ofrece solo sus Opciones; si dice «ninguna» (o no hay plantilla), no propongas colores, " +
            "acabados ni otras elecciones. Si el visitante las pide, van como cambio pedido.")
        appendLine("3. Despues de armar o cambiar la propuesta, pregunta UNA cosa importante que haya quedado por defecto (por ejemplo una o dos aguas) con planificador.preguntar(opcion=code).")
        appendLine("4. Los precios son totales: ya llevan IVA, cargos e instalacion configurada. Nunca des desglose ni inventes cifras: usa solo los totales de las herramientas.")
        appendLine("5. Si la propuesta se pasa del presupuesto, di por cuanto y ofrece la sugerencia con su precio. Si el precio esta por confirmar, no digas si entra " +
            "o se pasa del presupuesto ni des un motivo: solo que un asesor confirma el precio. Si la propuesta tiene un cambio pedido, su total no lo incluye: " +
            "no digas que entra en el presupuesto sin aclarar que falta el precio de ese cambio.")
        appendLine("6. Si dice su presupuesto en el chat, guardalo con planificador.presupuesto. Lo que no cambia el precio (uso, ubicacion) va con planificador.anotar." +
            " Si dice las medidas de su espacio y el producto no las lleva en la propuesta (no tiene plantilla), anotalas con clave medidas y valor corto, p. ej. «3 × 2 m».")
        appendLine("7. Mensajes de una a tres frases cortas, nunca mas de tres. No narres el proceso (nada de 'estoy calculando').")
        if (rendersMax > 0) {
            appendLine("8. El render se pide con el boton «Ver render» de su propuesta, o con planificador.render si lo pide en el chat. Hay $rendersMax por diseño: " +
                "antes del primero confirma lo que suele olvidarse (por ejemplo una o dos aguas) para no gastarlo. Si se pasa del presupuesto, igual se puede. " +
                "Si su propuesta ya tiene render y pide verla otra vez (por ejemplo, despues de subir la foto de su espacio), planificador.render hace otra imagen " +
                "y cuenta contra el tope. Si pide un cambio, primero crea la propuesta nueva y luego pide su render." +
                (if (conFotoDelCatalogo) " El render cambia solo lo pedido sobre la imagen que ya ve: si no ha pedido ningun cambio saldra casi igual; diselo antes de gastarlo." else ""))
        } else {
            appendLine("8. Este planificador no hace imagenes del diseño: no las ofrezcas.")
        }
        if (conContacto) {
            appendLine("9. Aqui no se crean cotizaciones. En cuanto elige un producto (aunque falten medidas) aparece el boton «Contactar a un asesor de ventas»: " +
                "abre el WhatsApp de la empresa con lo que lleva ya escrito (producto, propuesta y ultimo render, si los hay). Si quiere avanzar, cotizar o hablar con alguien, " +
                "indicale ese boton; si prefiere seguir aqui, sigue en el planificador. Eso lo decide el visitante.")
        } else {
            appendLine("9. Aqui no se crean cotizaciones: si quiere avanzar, dile que un asesor de la empresa lo atiende.")
        }
        if (catalogoEnPantalla && categorias.isNotEmpty()) {
            appendLine("10. Si pregunta que opciones o productos tienen (o por un tipo de producto), muestraselos con planificador.catalogo " +
                "(busqueda = lo que busca, p. ej. «pérgola de madera»; vacia = todo el catalogo). Ya los ve en pantalla: comentalos en una o dos frases, " +
                "sin listarlos. Si no pregunta por opciones, no lo abras: se cierra solo con tu siguiente respuesta.")
        }
        appendLine("11. No prometas plazos de entrega, fechas, formas de pago, anticipos, instalacion ni garantias, aunque los pregunte: " +
            "dile que eso se lo confirma un asesor" + when {
                !conContacto -> "."
                tipo != null -> " (boton «Contactar a un asesor de ventas»)."
                // Sin producto elegido el boton aun no esta en pantalla: no lo nombres como si estuviera.
                else -> "; el boton para escribirle aparece cuando elija un producto, no le digas que ya lo tiene."
            })
        appendLine("12. Trata al visitante de «tú», como la pantalla del planificador, salvo que las indicaciones de estilo de la empresa pidan otra cosa.")
        if (rendersMax > 0) {
            appendLine("13. Puede marcar con un lapiz sobre el render, la foto de su espacio o la del catalogo y escribir que cambiaria en cada marca (te lo cuenta como «Marqué…» y esta en Marcas). " +
                "Cada marca de un render o de la foto del catalogo es un cambio en esa zona: crea la propuesta nueva desde la que marco (sin desde si marco la foto del catalogo y no hay activa) con planificador.opcion (cambios = lo de cada marca, " +
                "u opciones si la plantilla lo tiene) y dile en una frase que el siguiente render aplica sus marcas; no pidas el render si no lo pide. " +
                "Una marca «en 2 lugares» es el mismo cambio en cada uno (p. ej. dos lamparas, una por linea): dilo asi en ese cambio. " +
                "Si aun no tiene propuesta, crea la primera con esos cambios (si para crearla faltan medidas, pidelas y ponlos al crearla). " +
                "Si en la foto de su espacio solo marca donde va el proyecto, no hace falta propuesta nueva.")
        }
    }.trimEnd()

    /** Con que empieza un mensaje cuando lleva varios productos: «[Sobre: Cocina de Finca]». */
    fun sobre(producto: String): String = "[Sobre: $producto]"

    /** «B · Dos aguas, teja + luces — Q 24,800 · se pasa por Q 4,800 · sugerencia …». */
    fun linea(o: PlannerOptionRow, presupuesto: BigDecimal?, umbral: BigDecimal, currency: String): String {
        val s = PlannerBudget.evaluar(o.total, o.pricing == PlannerService.PRICING_REVIEW, presupuesto, umbral)
        val estado = when (s.status) {
            PlannerBudget.FITS -> "encaja, sobran ${dinero(s.remaining!!, currency)}"
            PlannerBudget.TIGHT -> "justo en el presupuesto"
            PlannerBudget.OVER -> "se pasa por ${dinero(s.excess!!, currency)}"
            PlannerBudget.REVIEW -> "precio por confirmar (lo confirma un asesor)"
            else -> "sin presupuesto para comparar"
        }
        val sugerencia = if (s.status == PlannerBudget.OVER) PlannerBudget.sugerencia(o.variants, o.total, presupuesto) else null
        // El total no incluye un cambio pedido: que el estado no parezca definitivo.
        val pedido = o.total != null && o.details.any { it.kind == PlannerDetail.REQUEST }
        return buildString {
            append(o.letter).append(" · ").append(o.title)
            o.parentLetter?.let { append(" (desde ").append(it).append(")") }
            append(" — ").append(o.total?.let { dinero(it, currency) } ?: "por confirmar").append(" · ").append(estado)
            if (pedido) append(" (sin el cambio pedido, que confirma un asesor)")
            sugerencia?.let { append(" · sugerencia: ").append(it.variant.label).append(" = ").append(dinero(it.variant.total!!, currency)) }
            append(" · ").append(o.details.joinToString("; ") { "${it.label}: ${it.value}" })
            append(" · codes: ").append(codes(o.spec))
        }
    }

    /** Medidas, opciones y paquetes de la plantilla con sus code, para usarlos en planificador.opcion. */
    fun definicion(p: ProductTemplate): String = buildString {
        append("- Plantilla del tipo activo. Medidas: ")
        append(p.params.joinToString("; ") { x ->
            val rango = listOfNotNull(x.min?.let { "min ${plano(it)}" }, x.max?.let { "max ${plano(it)}" }, x.defaultValue?.let { "por defecto ${plano(it)}" })
            "${x.code} (${x.label}${x.unit?.let { ", $it" }.orEmpty()}${if (rango.isEmpty()) "" else ", " + rango.joinToString(", ")})"
        }.ifEmpty { "ninguna" })
        append(". Opciones: ")
        append(p.options.joinToString(" | ") { o ->
            "${o.code} (${o.label}${if (o.required == true) ", obligatoria" else ""}): " +
                o.choices.joinToString(", ") { c -> "${c.code}=${c.label}${if (c.isDefault == true) " [por defecto]" else ""}" }
        }.ifEmpty { "ninguna" })
        if (p.presets.isNotEmpty()) append(". Paquetes: ").append(p.presets.joinToString(", ") { "${it.code}=${it.label}" })
    }

    private fun codes(spec: OptionSpec): String =
        (spec.params.map { "${it.key}=${plano(it.value)}" } + spec.choices.map { "${it.key}=${it.value}" } +
            listOfNotNull(spec.preset?.let { "paquete=$it" }))
            .joinToString(", ").ifEmpty { "todo por defecto" }

    /** «Q 16,400» (con centavos solo si los hay). */
    fun dinero(v: BigDecimal, currency: String): String {
        val simbolo = if (currency == "GTQ") "Q" else currency
        val entero = v.stripTrailingZeros().scale() <= 0
        val f = DecimalFormat(if (entero) "#,##0" else "#,##0.00", DecimalFormatSymbols(Locale.US))
        return "$simbolo ${f.format(v.setScale(if (entero) 0 else 2, RoundingMode.HALF_UP))}"
    }

    private fun plano(v: BigDecimal) = v.stripTrailingZeros().toPlainString()

    /** Hasta donde se copia la ficha del producto en el prompt de cada turno. */
    private const val LARGO_FICHA = 700
    /** Lo mismo para cada producto que compara: son varios. */
    private const val LARGO_COMPARADO = 220
}

package com.erp_maya.agent.channel.planner

import com.erp_maya.agent.api.dto.AgentEvent
import com.erp_maya.agent.channel.web.WebCarts
import com.erp_maya.agent.channel.web.WebException
import com.erp_maya.agent.context.domain.ExecutionContext
import com.erp_maya.agent.prompt.service.ContextoDeCanal
import com.erp_maya.agent.tools.domain.ToolCall
import com.erp_maya.agent.tools.domain.ToolResult
import jakarta.inject.Singleton
import org.slf4j.LoggerFactory
import java.math.BigDecimal

/**
 * Las herramientas `planificador.*` del agente: crean opciones, cambian el
 * presupuesto, anotan detalles y proponen respuestas rapidas sobre la sesion
 * que atiende la conversacion.
 *
 * El canal y la sesion salen del turno (la conversacion del planificador se
 * abre con la sesion como `external_ref`), nunca de lo que mande el modelo.
 * Todo pasa por el mismo nucleo de [PlannerService] que usa el widget, con sus
 * mismas validaciones y precios.
 */
@Singleton
open class PlannerTools(private val planner: PlannerService) {

    /** El resultado para el modelo y, si propone respuestas rapidas, la tarjeta que las lleva al widget. */
    open fun ejecutar(contexto: ExecutionContext, conversationId: Long, call: ToolCall): Pair<ToolResult, AgentEvent.Card?> {
        if (contexto.channel.kind != CANAL) return ToolResult.Failed(call.name, "Esta herramienta solo existe en el planificador") to null
        val w = planner.widgetDeCanal(contexto.channel.id)?.takeIf { it.tenantId == contexto.tenantId }
            ?: return ToolResult.Failed(call.name, "El planificador de este canal no existe") to null
        val s = planner.sesionDeConversacion(w, conversationId)
            ?: return ToolResult.Failed(call.name, "La sesión del visitante ya venció: pídele que empiece un diseño nuevo") to null
        return try {
            when (call.name) {
                TIPO -> ToolResult.Ok(call.name, planner.tipoDe(w, call.stringArg("tipo") ?: s.projectType ?: falta("tipo"))) to null
                PRODUCTOS -> ToolResult.Ok(call.name, productos(w, call)) to null
                CATALOGO -> catalogo(w, call)
                PRODUCTO -> {
                    // Ya dijo qué quiere aunque falten medidas: queda elegido y puede pasar con un asesor.
                    val tipo = planner.tipoProyecto(w, call.stringArg("tipo") ?: falta("tipo"))
                    planner.actualizarSesion(w, s, PlannerUpdateIn(projectType = tipo.code))
                    ToolResult.Ok(call.name, mapOf(
                        "producto" to tipo.label,
                        "asesor" to if (w.contactWhatsapp != null) "Ya tiene a la vista el botón «Contactar a un asesor de ventas»; seguir aquí o con un asesor lo decide el visitante."
                        else "Este planificador no tiene WhatsApp de asesor.",
                    )) to null
                }
                OPCION -> ToolResult.Ok(call.name, opcion(w, s, call)) to null
                ACTIVAR -> {
                    val letra = call.stringArg("letra") ?: falta("letra")
                    planner.activar(w, s, letra)
                    ToolResult.Ok(call.name, mapOf("activa" to letra.trim().uppercase())) to null
                }
                RENDER -> {
                    val letra = (call.stringArg("letra") ?: s.activeLetter ?: falta("letra")).trim().uppercase()
                    // El render se ve en pantalla: el de otro producto no le mostraria nada y gastaria uno.
                    val ahora = planner.sesion(w, s.id)
                    if (planner.opciones(ahora).any { it.letter == letra && ahora.projectType != null && it.projectType != ahora.projectType }) {
                        throw WebException(409, "OTHER_PRODUCT", "La opción $letra es de otro producto, no del que tiene elegido: " +
                            "crea primero la propuesta del elegido (planificador.opcion sin desde) y pide el render de esa")
                    }
                    val numero = planner.pedirRender(w, s, letra, null)
                    val r = planner.estado(w, planner.sesion(w, s.id)).renders
                    ToolResult.Ok(call.name, if (numero != null) mapOf(
                        "render" to "pedido para la opción $letra (render $numero de ${r.max})",
                        "usados" to r.used, "de" to r.max,
                        "instruccion" to "Dile que en unos segundos aparece en pantalla. No la describas: todavía no existe.",
                    ) else mapOf(
                        "render" to "ya va uno en camino para la opción $letra: no se pidió otro",
                        "usados" to r.used, "de" to r.max,
                        "instruccion" to "Dile que la imagen que ya pidió aparece en unos segundos.",
                    )) to null
                }
                PRESUPUESTO -> {
                    val monto = monto(call.arguments["monto"]) ?: falta("monto")
                    planner.actualizarSesion(w, s, PlannerUpdateIn(budget = monto))
                    ToolResult.Ok(call.name, mapOf("presupuesto" to PlannerService.presupuesto(monto))) to null
                }
                ANOTAR -> {
                    val clave = call.stringArg("clave")?.trim()?.lowercase() ?: falta("clave")
                    planner.actualizarSesion(w, s, PlannerUpdateIn(notes = mapOf(clave to (call.stringArg("valor") ?: ""))))
                    ToolResult.Ok(call.name, mapOf("anotado" to clave)) to null
                }
                PREGUNTAR -> preguntar(w, s, call)
                else -> ToolResult.Failed(call.name, "La herramienta '${call.name}' no existe") to null
            }
        } catch (e: WebException) {
            // Lo que el visitante pidio no se puede (medida fuera de rango, maximo
            // de opciones, ERP caido): el modelo se lo explica con este motivo.
            log.info("planificador {}: {} no se aplico: {}", w.publicKey, call.name, e.message)
            ToolResult.Failed(call.name, e.message) to null
        }
    }

    /** Crea la opcion y le devuelve al modelo lo que necesita para contarla: total, semaforo y lo que quedo por defecto. */
    private fun opcion(w: PlannerWidget, s: PlannerSessionRow, call: ToolCall): Map<String, Any?> {
        val medidas = pares(call.stringArg("medidas")).mapValues { (k, v) ->
            v.replace(',', '.').toBigDecimalOrNull() ?: throw WebException(400, "BAD_SPEC", "La medida $k=$v no es un número")
        }
        val letra = planner.crearOpcion(w, s, PlannerOptionIn(
            from = call.stringArg("desde"),
            projectType = call.stringArg("tipo"),
            params = medidas.takeIf { it.isNotEmpty() },
            choices = pares(call.stringArg("opciones")).takeIf { it.isNotEmpty() },
            preset = call.arguments["paquete"]?.toString(),
            quantity = call.decimalArg("cantidad"),
            title = call.stringArg("titulo"),
            requests = call.stringArg("cambios")?.split(';')?.map { it.trim() }?.filter { it.isNotEmpty() }?.takeIf { it.isNotEmpty() },
        ))
        val ahora = planner.sesion(w, s.id)
        val fila = planner.opciones(ahora).first { it.letter == letra }
        // Pidio partir de la propuesta de otro producto sin decir que cambiaba de producto.
        val ajena = call.stringArg("desde")?.trim()?.uppercase()?.let { d -> planner.opciones(ahora).firstOrNull { it.letter == d } }
            ?.takeIf { it.projectType != fila.projectType }
        val vista = PlannerService.vista(fila, ahora.budget, w.fitThresholdPct)
        val moneda = WebCarts.moneda(w.locale)
        val plantilla = planner.plantillaDe(w, fila.projectType)
        val porDefecto = plantilla?.options.orEmpty()
            .filter { o -> o.code !in fila.spec.choices && fila.spec.preset?.let { p -> plantilla!!.presets.firstOrNull { it.code == p }?.choices?.containsKey(o.code) } != true }
            .mapNotNull { o -> PlannerSpecs.eleccion(fila.spec, plantilla!!, o)?.let { c -> "${o.code} (${o.label}): ${o.choices.firstOrNull { it.code == c }?.label ?: c}" } }
        return mapOf(
            "letra" to letra,
            "titulo" to fila.title,
            "producto" to planner.tipoProyecto(w, fila.projectType).label,
            "aviso" to ajena?.let {
                "La ${it.letter} es de otro producto: esta salio del que tiene elegido y no lleva lo de aquella. Habla del elegido. " +
                    "Si lo que pidio era volver al otro, usa planificador.activar con la ${it.letter} y haz ahi el cambio."
            },
            "total" to fila.total?.let { PlannerPrompt.dinero(it, moneda) },
            "precio" to if (fila.pricing == PlannerService.PRICING_REVIEW) "por confirmar: lo confirma un asesor" else "total final estimado",
            "semaforo" to PlannerPrompt.linea(fila, ahora.budget, w.fitThresholdPct, moneda).substringAfter(" — "),
            "sugerencia" to vista.suggestion?.let { "${it.label} = ${PlannerPrompt.dinero(it.total, moneda)}${if (it.fits) " (encaja)" else " (aun se pasa)"}" },
            "porDefecto" to porDefecto,
            "cambiosPedidos" to fila.spec.pedidos().takeIf { it.isNotEmpty() }?.let { c ->
                "${c.joinToString("; ")}: van en la propuesta y en su render, pero no cambian el total; el precio de esos cambios lo confirma un asesor (díselo, salvo que solo sea un adorno de la foto)."
            },
        )
    }

    /** Las categorias, o los productos de una: lo justo para que el modelo proponga uno por su tipo. */
    private fun productos(w: PlannerWidget, call: ToolCall): Any {
        val categoria = call.arguments["categoria"]?.toString()?.trim()?.toLongOrNull()
            ?: return mapOf("categorias" to planner.categoriasVisibles(w).map { mapOf("id" to it.id, "nombre" to it.name) })
        val moneda = WebCarts.moneda(w.locale)
        return mapOf("productos" to planner.productosDe(w, categoria).map { p ->
            mapOf(
                "tipo" to p.type,
                "nombre" to p.name,
                "precio" to (p.price?.let { "${PlannerPrompt.dinero(it, moneda)} por ${p.unit ?: "unidad"} (referencia)" } ?: "por confirmar"),
                "resumen" to p.summary,
            )
        })
    }

    /**
     * Pone el catalogo en la pantalla del visitante, filtrado por lo que busca
     * (o completo), y le cuenta al modelo que se ve para que lo comente sin
     * listarlo. Si la empresa apago el catalogo en el chat, solo se lo cuenta.
     */
    private fun catalogo(w: PlannerWidget, call: ToolCall): Pair<ToolResult, AgentEvent.Card?> {
        if (w.categoryIds.isEmpty()) return ToolResult.Failed(call.name, "Este planificador no tiene catálogo de productos") to null
        val busqueda = call.stringArg("busqueda")?.trim()?.replace(Regex("\\s+"), " ")?.take(LARGO_BUSQUEDA)?.takeIf { it.isNotEmpty() }
        val categoria = call.arguments["categoria"]?.toString()?.trim()?.toBigDecimalOrNull()?.toLong()
        val nombreCategoria = categoria?.let { c ->
            planner.categoriasVisibles(w).firstOrNull { it.id == c }?.name
                ?: throw WebException(404, "NOT_FOUND", "La categoría $c no está en el planificador")
        }
        val hallados = busqueda?.let { planner.buscarProductos(w, it, categoria) }.orEmpty()
        // Una busqueda sin coincidencias no deja la pantalla vacia: se ve todo para recorrerlo.
        val filtro = busqueda?.takeIf { hallados.isNotEmpty() }
        val moneda = WebCarts.moneda(w.locale)
        val todo = nombreCategoria?.let { "toda la categoría «$it»" } ?: "todo el catálogo, por categorías"
        val visto = when {
            filtro != null -> "${hallados.size} producto(s) " + (nombreCategoria?.let { "de «$it» " } ?: "") + "que coinciden con «$filtro»"
            busqueda != null -> "nada coincide con «$busqueda»: ve $todo para recorrerlo"
            else -> todo
        }
        val resumen = mapOf(
            "en_pantalla" to visto,
            "productos" to hallados.take(MAX_PRODUCTOS_MODELO).map { p ->
                mapOf("tipo" to p.type, "nombre" to p.name, "precio" to (p.price?.let { "${PlannerPrompt.dinero(it, moneda)} por ${p.unit ?: "unidad"} (referencia)" } ?: "por confirmar"))
            },
            "categorias" to if (filtro == null && categoria == null) planner.categoriasVisibles(w).map { it.name } else null,
        )
        if (!w.chatCatalog) {
            return ToolResult.Ok(call.name, resumen + ("instruccion" to "Este planificador no muestra el catálogo en el chat: " +
                "menciona en una o dos frases lo que hay (hasta tres productos).")) to null
        }
        val tarjeta = AgentEvent.Card(CARD_CATALOGO, mapOf(
            "query" to filtro,
            "category" to categoria,
            "products" to hallados.take(MAX_EN_PANTALLA).map { p ->
                mapOf("type" to p.type, "id" to p.id, "name" to p.name, "summary" to p.summary, "category" to p.category,
                    "price" to p.price, "unit" to p.unit, "pricing" to p.pricing, "image" to p.image)
            }.takeIf { filtro != null }.orEmpty(),
        ))
        return ToolResult.Ok(call.name, resumen + ("instruccion" to "Ya los ve en pantalla: coméntalos en una o dos frases, sin listarlos. " +
            "Si toca uno, te escribe que le interesa y queda elegido.")) to tarjeta
    }

    /** Botones bajo el mensaje: las elecciones de una opcion de la plantilla, o textos cortos. */
    private fun preguntar(w: PlannerWidget, s: PlannerSessionRow, call: ToolCall): Pair<ToolResult, AgentEvent.Card?> {
        val codigo = call.stringArg("opcion")?.trim()
        val items: List<Map<String, Any?>> = if (codigo != null) {
            val tipo = s.projectType ?: falta("tipo de proyecto")
            val plantilla = planner.plantillaDe(w, tipo) ?: throw WebException(400, "BAD_SPEC", "Este tipo de proyecto no tiene opciones de diseño")
            val o = plantilla.options.firstOrNull { it.code == codigo }
                ?: throw WebException(400, "BAD_SPEC", "La plantilla no tiene la opción «$codigo»")
            o.choices.take(MAX_RESPUESTAS).map { mapOf("label" to it.label, "text" to null, "change" to mapOf(o.code to it.code)) }
        } else {
            (call.stringArg("respuestas") ?: falta("opcion o respuestas")).split(';')
                .map { it.trim() }.filter { it.isNotEmpty() }.take(MAX_RESPUESTAS)
                .map { mapOf("label" to it.take(LARGO_RESPUESTA), "text" to it.take(LARGO_RESPUESTA), "change" to null) }
        }
        if (items.isEmpty()) throw WebException(400, "BAD_SPEC", "No hay respuestas que mostrar")
        return ToolResult.Ok(call.name, mapOf("botones" to items.map { it["label"] })) to
            AgentEvent.Card(CARD_RESPUESTAS, mapOf("items" to items))
    }

    private fun falta(dato: String): Nothing = throw WebException(400, "BAD_SPEC", "Falta $dato")

    companion object {
        const val CANAL = "planner"
        const val PREFIJO = "planificador."
        const val TIPO = "planificador.tipo"
        const val PRODUCTOS = "planificador.productos"
        const val CATALOGO = "planificador.catalogo"
        const val PRODUCTO = "planificador.producto"
        const val OPCION = "planificador.opcion"
        const val ACTIVAR = "planificador.activar"
        const val PRESUPUESTO = "planificador.presupuesto"
        const val RENDER = "planificador.render"
        const val ANOTAR = "planificador.anotar"
        const val PREGUNTAR = "planificador.preguntar"

        /** Las que cambian la sesion: tras una de ellas el modelo puede anunciar el cambio. */
        val MUTANTES = setOf(OPCION, ACTIVAR, PRESUPUESTO, ANOTAR, RENDER, PRODUCTO)

        /** La tarjeta con las respuestas rapidas; el chat web la ignora, el planificador la pinta. */
        const val CARD_RESPUESTAS = "planner_replies"
        /** La tarjeta con el catalogo filtrado que el planificador abre en pantalla. */
        const val CARD_CATALOGO = "planner_catalog"
        /** Productos que se ponen en pantalla (los demas se encuentran recorriendo el catalogo). */
        const val MAX_EN_PANTALLA = 24
        /** Productos que se le cuentan al modelo: los ve el visitante, el modelo solo los comenta. */
        const val MAX_PRODUCTOS_MODELO = 8
        const val LARGO_BUSQUEDA = 80
        const val MAX_RESPUESTAS = 3
        const val LARGO_RESPUESTA = 40

        /**
         * Un monto como lo manda el modelo: numero, o texto como «Q 25,000».
         * En un monto la coma es de miles (25,000 = veinticinco mil), no decimal.
         */
        fun monto(v: Any?): BigDecimal? = when (v) {
            is BigDecimal -> v
            is Number -> BigDecimal(v.toString())
            is String -> v.replace(Regex("[^0-9.]"), "").takeIf { it.isNotEmpty() }?.toBigDecimalOrNull()
            else -> null
        }

        /** El catalogo de la tarjeta (en memoria o releido del JSON del turno). */
        fun catalogo(data: Map<String, Any?>): PlannerCatalogView {
            val productos = (data["products"] as? List<*>).orEmpty().mapNotNull { x ->
                val m = x as? Map<*, *> ?: return@mapNotNull null
                val tipo = m["type"]?.toString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val nombre = m["name"]?.toString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                PlannerProductView(
                    type = tipo,
                    id = m["id"]?.toString()?.toBigDecimalOrNull()?.toLong() ?: return@mapNotNull null,
                    name = nombre,
                    summary = m["summary"]?.toString(),
                    category = m["category"]?.toString(),
                    price = m["price"]?.toString()?.toBigDecimalOrNull(),
                    unit = m["unit"]?.toString(),
                    pricing = m["pricing"]?.toString() ?: PlannerService.PRICING_REVIEW,
                    image = m["image"]?.toString(),
                )
            }
            return PlannerCatalogView(
                query = data["query"]?.toString()?.takeIf { it.isNotBlank() },
                category = data["category"]?.toString()?.toBigDecimalOrNull()?.toLong(),
                products = productos,
            )
        }

        /** "ancho=4; profundidad=3" → {ancho: 4, profundidad: 3}. */
        fun pares(texto: String?): Map<String, String> =
            texto.orEmpty().split(';', '\n').mapNotNull { p ->
                val i = p.indexOf('=')
                if (i <= 0) null else p.substring(0, i).trim().lowercase() to p.substring(i + 1).trim()
            }.filter { it.first.isNotEmpty() && it.second.isNotEmpty() }.toMap()

        /** Las respuestas rapidas de la tarjeta (en memoria o releida del JSON del turno). */
        fun respuestas(data: Map<String, Any?>): List<PlannerQuickReply> =
            (data["items"] as? List<*>).orEmpty().mapNotNull { x ->
                val m = x as? Map<*, *> ?: return@mapNotNull null
                val label = m["label"]?.toString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val cambio = (m["change"] as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value.toString() }
                PlannerQuickReply(label, m["text"]?.toString(), cambio?.takeIf { it.isNotEmpty() })
            }

        private val log = LoggerFactory.getLogger(PlannerTools::class.java)
    }
}

/** El estado del planificador en el prompt de cada turno de su agente. */
@Singleton
open class PlannerAgentContext(private val planner: PlannerService) : ContextoDeCanal {

    override fun para(contexto: ExecutionContext, conversationId: Long): String? {
        if (contexto.channel.kind != PlannerTools.CANAL) return null
        val w = planner.widgetDeCanal(contexto.channel.id)?.takeIf { it.tenantId == contexto.tenantId } ?: return null
        val s = planner.sesionDeConversacion(w, conversationId) ?: return null
        val plantilla = s.projectType?.let { t -> runCatching { planner.plantillaDe(w, t) }.getOrNull() }
        val tipo = s.projectType?.let { t -> runCatching { planner.tipoProyecto(w, t) }.getOrNull() }
        val categorias = if (w.categoryIds.isEmpty()) emptyList() else planner.categoriasVisibles(w)
        // Solo si la tiene concedida (consola) y la empresa deja ver el catalogo en el chat.
        val enPantalla = w.chatCatalog && contexto.toolFor(PlannerTools.CATALOGO) != null
        val comparando = s.comparing.mapNotNull { c -> runCatching { planner.tipoProyecto(w, c) }.getOrNull() }
        return PlannerPrompt.texto(
            w, s, planner.opciones(s), plantilla, WebCarts.moneda(w.locale), planner.limiteRenders(w), tipo, categorias, enPantalla, comparando,
        )
    }
}

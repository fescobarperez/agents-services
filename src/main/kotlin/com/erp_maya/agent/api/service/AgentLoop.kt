package com.erp_maya.agent.api.service

import com.erp_maya.agent.cita.CitaService
import com.erp_maya.agent.channel.planner.PlannerTools
import com.erp_maya.agent.api.dto.AgentEvent
import com.erp_maya.agent.compra.CompraBorrador
import com.erp_maya.agent.compra.CompraTools
import com.erp_maya.agent.escritura.EscrituraTools
import com.erp_maya.agent.escritura.Escrituras
import com.erp_maya.agent.prompt.domain.EscrituraPendiente
import com.erp_maya.agent.context.domain.ExecutionContext
import com.erp_maya.agent.erp.domain.ErpException
import com.erp_maya.agent.prompt.domain.QuoteDraft
import com.erp_maya.agent.erp.domain.Dimensions
import com.erp_maya.agent.quote.DraftStep
import com.erp_maya.agent.quote.QuoteDecisionService
import com.erp_maya.agent.quote.AdjuntoDiseno
import com.erp_maya.agent.quote.DisenoService
import com.erp_maya.agent.quote.QuoteDraftService
import com.erp_maya.agent.quote.RenderService
import com.erp_maya.agent.model.domain.ModelPrompt
import com.erp_maya.agent.model.domain.ModelUsage
import com.erp_maya.agent.model.domain.PromptMessage
import com.erp_maya.agent.model.domain.Role
import com.erp_maya.agent.model.service.ModelRouter
import com.erp_maya.agent.playbook.domain.Playbook
import com.erp_maya.agent.prompt.domain.FotoCliente
import com.erp_maya.agent.prompt.domain.SessionState
import com.erp_maya.agent.tools.domain.PendingWrite
import com.erp_maya.agent.tools.domain.ToolCall
import com.erp_maya.agent.tools.domain.ToolResult
import com.erp_maya.agent.tools.service.ToolCatalog
import com.erp_maya.agent.tools.service.ToolExecutor
import com.erp_maya.agent.tools.service.WriteContext
import com.erp_maya.agent.tools.service.WriteGate
import io.micronaut.serde.ObjectMapper
import jakarta.inject.Singleton
import org.slf4j.LoggerFactory
import java.math.BigDecimal

/** Lo que dejo el bucle tras hablar con el modelo y ejecutar herramientas. */
data class LoopOutcome(
    val text: String,
    val usage: ModelUsage,
    val toolsCalled: List<String>,
    val modelName: String,
    val modelId: Long,
    val fallbackUsed: Boolean,
    val latencyMs: Int,
    val pendingWrite: PendingWrite?,
    /** Si viene informado, el turno no se resolvio y pasa a una persona. */
    val escalation: String? = null,
    /** Tarjetas para el panel, construidas con los datos del ERP. */
    val cards: List<AgentEvent.Card> = emptyList(),
    /** Cotizacion en curso tras este turno; se persiste en el estado. */
    val borrador: QuoteDraft? = null,
    /** Archivos para el cliente (PDF de la cotizacion), en orden. */
    val documents: List<AgentEvent.Document> = emptyList(),
    /** Compra en revision tras este turno (leida de una factura); se persiste en el estado. */
    val compra: CompraBorrador? = null,
    /** Escritura propuesta que espera el boton Confirmar; se persiste en el estado. */
    val escritura: EscrituraPendiente? = null,
)

/**
 * El bucle modelo ↔ herramientas.
 *
 * El modelo pide herramientas, se ejecutan, se le devuelve el resultado y
 * vuelve a decidir. Se repite hasta `max_tool_loops`, que es un tope y no una
 * sugerencia: sin el, un modelo que se confunde puede pedir la misma consulta
 * indefinidamente y gastar el presupuesto de la empresa en una tarde.
 */
@Singleton
open class AgentLoop(
    private val router: ModelRouter,
    private val catalogo: ToolCatalog,
    private val ejecutor: ToolExecutor,
    private val gate: WriteGate,
    private val json: ObjectMapper,
    private val cotizaciones: QuoteDraftService,
    private val decisiones: QuoteDecisionService,
    private val disenos: DisenoService,
    private val renders: RenderService,
    private val adjuntos: AdjuntoDiseno,
    private val citas: CitaService,
    private val planificador: PlannerTools,
    private val compras: CompraTools,
    private val escrituras: EscrituraTools,
) {

    open fun run(
        contexto: ExecutionContext,
        conversationId: Long,
        prompt: ModelPrompt,
        estado: SessionState,
        confirmado: Boolean,
        idempotencyKey: String,
        /** Numero de quien escribe, si el canal lo da (WhatsApp). */
        telefono: String? = null,
        /** Como vende el agente para esta empresa: datos requeridos, limites, cierre. */
        playbook: Playbook = Playbook(),
        /** El mensaje aprueba algo que vio ("me gusta", "asi esta bien"); mas amplio que `confirmado`. */
        aprobacion: Boolean = confirmado,
        /** El turno en curso: la lectura de una factura se audita con el. */
        turnId: Long? = null,
    ): LoopOutcome {
        val esquemas = catalogo.schemasFor(contexto)
        val mensajes = prompt.messages.toMutableList()
        val ejecutadas = mutableListOf<String>()
        // Por plantilla: si el modelo busca dos veces, el panel muestra la ultima.
        val tarjetas = linkedMapOf<String, AgentEvent.Card>()
        // Por url: si el modelo pide enviar dos veces, el PDF sale una sola.
        val documentos = linkedMapOf<String, AgentEvent.Document>()

        var uso = ModelUsage()
        var pendiente = estado.pendingWrite
        var borrador = estado.borrador
        var compra = estado.compra
        var escritura = estado.escritura
        var latencia = 0
        var ultimoModelo = contexto.model
        var huboRespaldo = false
        // Si alguna herramienta de cotizacion cambio algo en este turno. Sin
        // eso, el modelo no puede anunciar un cambio (ver afirmaCambio).
        var huboCambio = false
        var revisado = false

        // +1 porque la ultima vuelta es la que redacta la respuesta ya con los
        // resultados en mano; si no, el tope se gastaria antes de contestar.
        repeat(contexto.agent.maxToolLoops + 1) { vuelta ->
            val salida = router.complete(contexto, ModelPrompt(mensajes), esquemas)
            uso += salida.completion.usage
            latencia += salida.latencyMs
            ultimoModelo = salida.model
            huboRespaldo = huboRespaldo || salida.fallbackUsed

            if (!salida.completion.pideHerramientas) {
                val texto = salida.completion.text.orEmpty()
                // El modelo dijo "actualicé / registré / agregué…" sin haber
                // ejecutado ninguna herramienta que lo hiciera: el cliente se
                // quedaria creyendo algo que no paso. Se le devuelve UNA vez
                // para que use la herramienta o corrija lo que dijo.
                if (!huboCambio && !revisado && afirmaCambio(texto)) {
                    revisado = true
                    log.warn("conversation={} el modelo anuncio un cambio sin herramienta; se le pide corregir", conversationId)
                    if (vuelta == contexto.agent.maxToolLoops) {
                        return LoopOutcome(
                            text = sinResolver(contexto, playbook), usage = uso, toolsCalled = ejecutadas,
                            modelName = ultimoModelo.modelName, modelId = ultimoModelo.id,
                            fallbackUsed = huboRespaldo, latencyMs = latencia, pendingWrite = pendiente,
                            escalation = "CAMBIO_NO_EJECUTADO", cards = tarjetas.values.toList(), borrador = borrador,
                            compra = compra,
                            escritura = escritura,
                        )
                    }
                    mensajes += PromptMessage(role = Role.ASSISTANT, content = texto)
                    mensajes += PromptMessage(role = Role.USER, content = CORRECCION_SIN_HERRAMIENTA)
                    return@repeat
                }
                return LoopOutcome(
                    text = texto,
                    usage = uso,
                    toolsCalled = ejecutadas,
                    modelName = ultimoModelo.modelName,
                    modelId = ultimoModelo.id,
                    fallbackUsed = huboRespaldo,
                    latencyMs = latencia,
                    pendingWrite = pendiente,
                    cards = tarjetas.values.toList(),
                    borrador = borrador,
                    documents = documentos.values.toList(),
                    compra = compra,
                    escritura = escritura,
                )
            }

            // Se reenvia la peticion del propio modelo: sin ella, en la vuelta
            // siguiente no reconoce sus resultados y vuelve a pedir lo mismo.
            mensajes += PromptMessage(
                role = Role.ASSISTANT,
                content = salida.completion.text,
                toolCalls = salida.completion.toolCalls,
            )

            for (invocacion in salida.completion.toolCalls) {
                val call = ToolCall(invocacion.name, invocacion.arguments).let { c ->
                    // En WhatsApp el numero de quien escribe ya se conoce: el prospecto
                    // lo lleva aunque el modelo no lo haya pedido.
                    if (c.name == ToolCatalog.CONTACTO && telefono != null && c.stringArg("telefono") == null) {
                        c.copy(arguments = c.arguments + ("telefono" to telefono))
                    } else {
                        c
                    }
                }
                // Sin datos personales: nombre, telefono, NIT, correo y lo que el cliente dijo con sus palabras.
                log.info("conversation={} herramienta {} args={}", conversationId, call.name, ArgumentosEnLog.de(call.arguments))
                val resultado = if (call.name == ToolCatalog.STICKER) {
                    // No toca ningun sistema: deja la expresion en el turno y
                    // el canal decide como pintarla. Una por turno.
                    expresar(contexto, call, tarjetas)
                } else if (call.name.startsWith(CitaService.PREFIJO)) {
                    // Agenda de Stackline Salud: el paciente es quien escribe
                    // (su numero en WhatsApp), no el cliente del borrador.
                    citas.ejecutar(contexto, conversationId, call, telefono)
                } else if (call.name.startsWith(PlannerTools.PREFIJO)) {
                    // Planificador por presupuesto: trabajan sobre la sesion del
                    // visitante (la de esta conversacion), no sobre el borrador.
                    val (r, tarjeta) = planificador.ejecutar(contexto, conversationId, call)
                    tarjeta?.let { tarjetas[it.card] = it }
                    r
                } else if (call.name.startsWith(CompraTools.PREFIJO)) {
                    // La compra en revision vive en el estado del hilo, como el
                    // borrador de cotizacion; el registro pasa por la compuerta.
                    val paso = compras.ejecutar(
                        contexto, conversationId, turnId, call, compra, estado.adjuntos,
                        WriteContext(estado.turn, pendiente, confirmado),
                    )
                    compra = paso.compra
                    paso.tarjeta?.let { tarjetas[it.card] = it }
                    paso.resultado
                } else if (Escrituras.es(call.name)) {
                    // El modelo solo la propone: deja la tarjeta con Confirmar y
                    // Cancelar. La ejecuta el boton, sin el modelo.
                    val p = escrituras.proponer(contexto, conversationId, call, estado.turn, escritura, estado.enEspera)
                    escritura = p.pendiente
                    p.tarjeta?.let { tarjetas[it.card] = it }
                    p.resultado
                } else if (call.name.startsWith(PREFIJO_BORRADOR)) {
                    // El borrador vive en el estado del hilo: estas herramientas
                    // lo leen y lo reescriben, por eso no pasan por ToolExecutor.
                    val paso = ejecutarBorrador(contexto, conversationId, call, borrador, telefono, playbook, confirmado, estado.fotos, aprobacion)
                    paso.second?.let { p ->
                        // Si el cliente ya aprobo un diseño y ahora hay cotizacion, se guarda ahi.
                        borrador = adjuntos.adjuntarSiCorresponde(contexto, conversationId, p.borrador)
                        p.tarjetas.forEach { tarjetas[it.card] = it }
                        p.documentos.forEach { documentos[it.url] = it }
                    }
                    paso.first
                } else {
                    ejecutor.execute(
                        contexto = contexto,
                        conversationId = conversationId,
                        call = call,
                        turno = WriteContext(estado.turn, pendiente, confirmado),
                        idempotencyKey = idempotencyKey,
                    )
                }
                ejecutadas += invocacion.name

                if (resultado is ToolResult.Escalate) {
                    // La compuerta dijo que no. No se le devuelve al modelo
                    // para que lo intente de otra forma: se corta el turno.
                    log.warn(
                        "turno escalado tenant={} conversation={} tool={} motivo={}",
                        contexto.tenantId, conversationId, invocacion.name, resultado.reason,
                    )
                    return LoopOutcome(
                        // Al cliente se le dice que lo atiende una persona; a
                        // quien usa el asistente del ERP, por que no se hizo.
                        text = if (interno(contexto, playbook)) "No pude completar la operación: ${resultado.message}."
                        else MENSAJE_ESCALAMIENTO,
                        usage = uso,
                        toolsCalled = ejecutadas,
                        modelName = ultimoModelo.modelName,
                        modelId = ultimoModelo.id,
                        fallbackUsed = huboRespaldo,
                        latencyMs = latencia,
                        pendingWrite = pendiente,
                        cards = tarjetas.values.toList(),
                        borrador = borrador,
                        escalation = "${resultado.reason}: ${resultado.message}",
                        compra = compra,
                        escritura = escritura,
                    )
                }

                if (resultado is ToolResult.Ok && call.name in MUTANTES) huboCambio = true
                pendiente = recordarPreview(resultado, call, estado, pendiente)
                // Una escritura hecha consume su previsualizacion: repetirla pide otra.
                if (resultado is ToolResult.Ok && pendiente?.tool == call.name) pendiente = null
                if (resultado is ToolResult.Ok) {
                    PanelCards.desde(resultado)?.let { tarjetas[it.card] = it }
                }
                mensajes += PromptMessage(
                    role = Role.TOOL,
                    content = serializar(resultado),
                    toolCallId = invocacion.id,
                )
            }

            if (vuelta == contexto.agent.maxToolLoops) {
                log.warn(
                    "se agotaron las {} vueltas de herramientas en la conversacion {}",
                    contexto.agent.maxToolLoops, conversationId,
                )
            }
        }

        // Se agoto el tope sin que el modelo redactara nada.
        return LoopOutcome(
            text = sinResolver(contexto, playbook),
            usage = uso,
            toolsCalled = ejecutadas,
            modelName = ultimoModelo.modelName,
            modelId = ultimoModelo.id,
            fallbackUsed = huboRespaldo,
            latencyMs = latencia,
            pendingWrite = pendiente,
            escalation = "TOOL_LOOP_EXHAUSTED",
            cards = tarjetas.values.toList(),
            borrador = borrador,
            compra = compra,
            escritura = escritura,
        )
    }

    /** El aviso cuando no se logra resolver: el del playbook, o el de su canal (el planificador tiene el suyo). */
    private fun sinResolver(contexto: ExecutionContext, playbook: Playbook): String =
        playbook.mensajes.sinResolver?.trim()?.takeIf { it.isNotEmpty() }
            ?: if (contexto.channel.kind.equals(PlannerTools.CANAL, ignoreCase = true)) MENSAJE_SIN_RESOLVER_PLANIFICADOR else MENSAJE_SIN_RESOLVER

    /** Lo usa el personal de la empresa (asistente del ERP o audiencia de vendedor), no un cliente. */
    private fun interno(contexto: ExecutionContext, playbook: Playbook): Boolean =
        contexto.channel.kind == CANAL_ERP || playbook.audiencia(contexto.channel.kind) == Playbook.AUDIENCIA_VENDEDOR

    /**
     * Herramientas del borrador de cotizacion. Devuelve el resultado para el
     * modelo y, si salio bien, el paso con el borrador nuevo y sus tarjetas.
     */
    private fun ejecutarBorrador(
        contexto: ExecutionContext,
        conversationId: Long,
        call: ToolCall,
        actual: QuoteDraft?,
        telefono: String?,
        playbook: Playbook,
        confirmado: Boolean,
        fotos: List<FotoCliente> = emptyList(),
        aprobacion: Boolean = confirmado,
    ): Pair<ToolResult, DraftStep?> {
        // Concedida al agente y disponible en este canal (enviar es solo WhatsApp).
        if (catalogo.availableFor(contexto).none { it.name == call.name }) {
            return ToolResult.Failed(call.name, "El agente no tiene disponible '${call.name}' en este canal") to null
        }
        val ref = "cnv_%08d".format(conversationId)
        return try {
            val paso = when (call.name) {
                "cotizacion.cliente" -> cotizaciones.fijarCliente(
                    contexto, conversationId, ref, actual,
                    call.longArg("customerId") ?: throw IllegalArgumentException("Falta customerId"),
                )
                "cotizacion.cliente_nuevo" -> cotizaciones.clienteNuevo(
                    contexto, conversationId, ref, actual,
                    nombre = call.stringArg("nombre") ?: throw IllegalArgumentException("Falta nombre"),
                    nit = call.stringArg("nit"),
                    // WhatsApp: el numero de la conversacion manda. Web: el que dio el visitante.
                    telefono = telefono ?: call.stringArg("telefono")?.trim()?.takeIf { it.isNotEmpty() },
                )
                "cotizacion.diseno" -> disenos.actualizar(
                    actual,
                    tipo = call.stringArg("tipo"),
                    descripcion = call.stringArg("descripcion"),
                    material = call.stringArg("material"),
                    acabado = call.stringArg("acabado"),
                    medidas = Dimensions.de(call.decimalArg("alto"), call.decimalArg("ancho"), call.decimalArg("profundidad")),
                    origenMedidas = call.stringArg("origen_medidas"),
                    detalles = call.stringArg("detalles"),
                )
                // Como en enviar: la confirmacion sale del mensaje del cliente.
                "cotizacion.confirmar_medidas" -> disenos.confirmarMedidas(actual, confirmado)
                "cotizacion.producto_nuevo" -> disenos.productoNuevo(
                    contexto, conversationId, actual, playbook,
                    nombre = call.stringArg("nombre") ?: throw IllegalArgumentException("Falta nombre"),
                    categoria = call.stringArg("categoria"),
                )
                ToolCatalog.APROBAR_DISENO -> adjuntos.aprobar(
                    contexto, conversationId, actual,
                    confirmado = if (playbook.confirmaciones.disenoFlexible) aprobacion else confirmado,
                    medidasAparte = playbook.confirmaciones.medidasAparte,
                )
                ToolCatalog.RENDER -> renders.solicitar(
                    contexto, conversationId, actual, playbook, fotos, telefono,
                    fotoNumero = call.longArg("foto")?.toInt(),
                    ajuste = call.stringArg("ajuste"),
                )
                "cotizacion.plantilla" -> cotizaciones.plantilla(
                    contexto, conversationId, actual,
                    call.longArg("productId") ?: throw IllegalArgumentException("Falta productId"),
                )
                "cotizacion.agregar_plantilla" -> cotizaciones.agregarPlantilla(
                    contexto, conversationId, ref, actual,
                    productId = call.longArg("productId") ?: throw IllegalArgumentException("Falta productId"),
                    params = pares(call.stringArg("medidas")).mapValues { (k, v) ->
                        v.replace(',', '.').toBigDecimalOrNull()
                            ?: throw IllegalArgumentException("La medida '$k' debe ser un número (p. ej. ancho=3.5)")
                    },
                    choices = pares(call.stringArg("opciones")),
                    preset = call.stringArg("paquete"),
                    cantidad = call.decimalArg("cantidad") ?: BigDecimal.ONE,
                    playbook = playbook,
                )
                "cotizacion.agregar" -> cotizaciones.agregar(
                    contexto, conversationId, ref, actual,
                    productId = call.longArg("productId") ?: throw IllegalArgumentException("Falta productId"),
                    sku = null,
                    // Sin cantidad se rechaza: caer en 1 escondia el error y
                    // la cotizacion salia con una cantidad que nadie pidio.
                    cantidad = call.decimalArg("quantity")
                        ?: throw IllegalArgumentException("Falta quantity: indica la cantidad exacta que pidio el cliente"),
                    playbook = playbook,
                    medidas = Dimensions.de(call.decimalArg("alto"), call.decimalArg("ancho"), call.decimalArg("profundidad"))
                        .also { DisenoService.validarAgregar(actual, it, playbook) },
                )
                // `confirmado` sale del mensaje del cliente en este turno, no
                // de lo que diga el modelo.
                ToolCatalog.ENVIAR -> cotizaciones.enviar(contexto, conversationId, actual, playbook, confirmado)
                "cotizacion.dato" -> cotizaciones.dato(
                    actual,
                    clave = call.stringArg("clave") ?: throw IllegalArgumentException("Falta clave"),
                    valor = call.stringArg("valor") ?: throw IllegalArgumentException("Falta valor"),
                    playbook = playbook,
                )
                "cotizacion.nueva" -> cotizaciones.nueva(actual)
                "cotizacion.listar" -> cotizaciones.listar(contexto, conversationId, actual)
                "cotizacion.reabrir" -> cotizaciones.reabrir(
                    contexto, conversationId, actual,
                    quoteId = call.longArg("quoteId") ?: throw IllegalArgumentException("Falta quoteId (de cotizacion.listar)"),
                    playbook = playbook,
                )
                "cotizacion.solicitudes" -> cotizaciones.solicitudes(
                    contexto, conversationId, actual,
                    quoteId = call.longArg("quoteId") ?: throw IllegalArgumentException("Falta quoteId (de cotizacion.listar)"),
                )
                "cotizacion.consultar" -> cotizaciones.consultar(
                    contexto, conversationId, ref, actual,
                    quoteId = call.longArg("quoteId") ?: throw IllegalArgumentException("Falta quoteId"),
                    solicitudId = call.longArg("solicitudId")
                        ?: throw IllegalArgumentException("Falta solicitudId (de cotizacion.solicitudes)"),
                    pregunta = call.stringArg("pregunta") ?: throw IllegalArgumentException("Falta la pregunta"),
                    tipo = call.stringArg("tipo"),
                )
                "cotizacion.solicitar_cambio" -> cotizaciones.solicitarCambio(
                    contexto, conversationId, ref, actual,
                    quoteId = call.longArg("quoteId") ?: throw IllegalArgumentException("Falta quoteId (de cotizacion.listar)"),
                    tipo = call.stringArg("tipo") ?: throw IllegalArgumentException("Falta tipo"),
                    productId = call.longArg("productId"),
                    cantidad = call.decimalArg("cantidad"),
                    descuento = call.decimalArg("descuento"),
                    detalle = call.stringArg("detalle"),
                )
                // Aprobar o rechazar por texto: la confirmacion sale del
                // mensaje del cliente, igual que en cotizacion.enviar.
                "cotizacion.aprobar" -> decisiones.aprobarPorTexto(
                    contexto, conversationId, actual,
                    quoteId = call.longArg("quoteId") ?: throw IllegalArgumentException("Falta quoteId (de cotizacion.listar)"),
                    confirmado = confirmado,
                )
                "cotizacion.rechazar" -> decisiones.rechazarPorTexto(
                    contexto, conversationId, actual,
                    quoteId = call.longArg("quoteId") ?: throw IllegalArgumentException("Falta quoteId (de cotizacion.listar)"),
                    motivo = call.stringArg("motivo"),
                    nota = call.stringArg("nota"),
                    confirmado = confirmado,
                )
                "cotizacion.motivo_rechazo" -> decisiones.motivoRechazo(
                    contexto, conversationId, actual,
                    quoteId = call.longArg("quoteId") ?: throw IllegalArgumentException("Falta quoteId"),
                    motivo = call.stringArg("motivo"),
                    nota = call.stringArg("nota"),
                )
                "cotizacion.cantidad" -> cotizaciones.editarLinea(
                    contexto, conversationId, actual,
                    call.longArg("lineId"),
                    call.decimalArg("quantity") ?: throw IllegalArgumentException("Falta quantity"),
                    productId = call.longArg("productId"),
                )
                else -> throw IllegalArgumentException("La herramienta '${call.name}' no existe")
            }
            val datos = if (playbook.limites.soloTotal && playbook.audiencia(contexto.channel.kind) != Playbook.AUDIENCIA_VENDEDOR) {
                sinPreciosDeLinea(paso.datos)
            } else paso.datos
            ToolResult.Ok(call.name, datos + ("mensaje" to paso.mensaje)) to paso
        } catch (e: ErpException) {
            log.warn("la herramienta {} fallo: {}", call.name, e.message)
            ToolResult.Failed(call.name, e.message ?: "El ERP no respondio") to null
        } catch (e: IllegalArgumentException) {
            ToolResult.Failed(call.name, e.message ?: "Parametros invalidos") to null
        }
    }

    private fun expresar(
        contexto: ExecutionContext,
        call: ToolCall,
        tarjetas: MutableMap<String, AgentEvent.Card>,
    ): ToolResult {
        if (catalogo.availableFor(contexto).none { it.name == ToolCatalog.STICKER }) {
            return ToolResult.Failed(call.name, "Este canal no admite stickers")
        }
        val momento = call.stringArg("momento")?.trim()?.lowercase()
        if (momento !in ToolCatalog.MOMENTOS_STICKER) {
            return ToolResult.Failed(call.name, "momento debe ser uno de ${ToolCatalog.MOMENTOS_STICKER}")
        }
        if (tarjetas.containsKey(PanelCards.EXPRESSION)) {
            return ToolResult.Failed(call.name, "Ya hay un sticker en este turno")
        }
        tarjetas[PanelCards.EXPRESSION] = PanelCards.expresion(momento!!)
        return ToolResult.Ok(call.name, mapOf("enviado" to momento))
    }

    /**
     * Una previsualizacion exitosa deja anotado el total y la huella de los
     * argumentos. Es lo que la compuerta exigira en el turno siguiente para
     * dejar emitir.
     */
    private fun recordarPreview(
        resultado: ToolResult,
        call: ToolCall,
        estado: SessionState,
        actual: PendingWrite?,
    ): PendingWrite? {
        if (resultado !is ToolResult.Ok) return actual
        // La escritura equivalente a lo mostrado: la que declara el resultado
        // (borradores que viven en el estado) o, si no, la que el catalogo dice
        // que se previsualiza con esta herramienta, con los mismos argumentos
        // menos el monto: es lo que se comparara al ejecutarla.
        val equivalente = resultado.vistaPrevia
            ?: catalogo.writeForPreview(call.name)?.let { ToolCall(it.name, call.arguments) }
            ?: return actual
        val spec = catalogo.byName(equivalente.name)?.write ?: return actual
        val total = montoDe(resultado.data, spec.amountKey) ?: return actual
        return gate.previsualizado(actual, equivalente, total, estado.turn)
    }

    @Suppress("UNCHECKED_CAST")
    private fun montoDe(data: Any?, clave: String): BigDecimal? = runCatching {
        val mapa = json.readValue(json.writeValueAsString(data), Map::class.java) as? Map<String, Any?>
            ?: return@runCatching null
        when (val t = mapa[clave]) {
            is BigDecimal -> t
            is Number -> BigDecimal(t.toString())
            is String -> t.toBigDecimalOrNull()
            else -> null
        }
    }.getOrNull()

    private fun serializar(resultado: ToolResult): String = when (resultado) {
        is ToolResult.Ok -> runCatching { json.writeValueAsString(resultado.data) }
            .getOrElse { """{"ok":true}""" }
        is ToolResult.Failed -> """{"error":${comillas(resultado.message)}}"""
        is ToolResult.Escalate -> """{"error":${comillas(resultado.message)}}"""
    }

    private fun comillas(s: String) = '"' + s.replace("\\", "\\\\").replace("\"", "\\\"") + '"'

    companion object {
        const val PREFIJO_BORRADOR = "cotizacion."
        private const val CANAL_ERP = "erp"

        /** 'ancho=3; largo=4.5' → mapa. Claves en minusculas; lo vacio se ignora. */
        fun pares(texto: String?): Map<String, String> =
            texto.orEmpty().split(';', '\n').mapNotNull { parte ->
                val i = parte.indexOf('=')
                if (i <= 0) null else parte.substring(0, i).trim().lowercase() to parte.substring(i + 1).trim()
            }.filter { it.first.isNotEmpty() && it.second.isNotEmpty() }.toMap()

        const val MENSAJE_ESCALAMIENTO =
            "Voy a pasar esta solicitud con un compañero del equipo para confirmarla. En un momento le escriben."
        /**
         * "Solo total": el modelo recibe las lineas sin precio unitario ni
         * total de linea; el total de la cotizacion se queda (es lo unico que
         * puede decir).
         */
        @Suppress("UNCHECKED_CAST")
        fun sinPreciosDeLinea(datos: Map<String, Any?>): Map<String, Any?> {
            val lineas = datos["lineas"] as? List<Map<String, Any?>> ?: return datos - QuoteDraftService.EN_ESPERA
            return datos + mapOf(
                "lineas" to lineas.map { it - setOf("precio_unitario", "total_linea") },
                "importante" to "Da al cliente solo el total de la cotización, como estimado que confirma un asesor. " +
                    "No menciones precios de catálogo ni por línea.",
            )
        }

        /** Herramientas que cambian algo: solo tras una de ellas se puede anunciar un cambio. */
        val MUTANTES = setOf(
            "cotizacion.agregar", "cotizacion.cantidad", "cotizacion.cliente", "cotizacion.cliente_nuevo",
            "cotizacion.dato", "cotizacion.nueva", "cotizacion.enviar", "cotizacion.reabrir",
            "cotizacion.solicitar_cambio", "cotizacion.consultar", "cotizaciones.issue",
            "cotizacion.diseno", "cotizacion.confirmar_medidas", "cotizacion.producto_nuevo", "cotizacion.render", "cotizacion.aprobar_diseno",
            "cotizacion.aprobar", "cotizacion.rechazar", "cotizacion.motivo_rechazo",
            "insumos.consumo",
            CompraTools.AJUSTAR, CompraTools.REGISTRAR,
        ) + CitaService.MUTANTES + PlannerTools.MUTANTES

        /** Verbos con los que el modelo anuncia que hizo algo. */
        private val AFIRMA = Regex(
            // Solo la primera persona del pasado (con tilde): "¿quieres que cambie?"
            // no es un anuncio; "cambié" si.
            "(actualicé|agregué|añadí|registré|cambié|modifiqué|quité|eliminé|apliqué|reabrí|anoté|" +
                "creé (la|tu|una) cotización|te envié)",
            RegexOption.IGNORE_CASE,
        )

        /**
         * "¡Listo!" al empezar, o "quedó/quedaron actualizado/confirmadas…": el
         * cliente lo lee como hecho aunque no haya verbo en primera persona.
         */
        private val AFIRMA_HECHO = Regex(
            "^\\W*listo\\b|(qued[oó]|quedaron|quedan) (actualizad|registrad|agregad|cambiad|confirmad|guardad)|" +
                "\\b(confirmad[ao]s?|actualizad[ao]s?|registrad[ao]s?)[.!]",
            setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE),
        )

        fun afirmaCambio(texto: String): Boolean = AFIRMA.containsMatchIn(texto) || AFIRMA_HECHO.containsMatchIn(texto)

        const val CORRECCION_SIN_HERRAMIENTA =
            "[Control del sistema] Tu respuesta dice que hiciste un cambio, pero en este turno no ejecutaste " +
                "ninguna herramienta: no se cambio nada. Si el cliente pidio un cambio, ejecuta ahora la " +
                "herramienta que corresponde (revisa el bloque de cotizacion en curso). Si no aplica, responde de " +
                "nuevo sin afirmar cambios. No menciones este aviso."

        const val MENSAJE_SIN_RESOLVER =
            "No logré completar la consulta. Un compañero del equipo le va a dar seguimiento."

        /** En el planificador la visita es anónima: nadie le va a escribir. Que lo intente de otra forma. */
        const val MENSAJE_SIN_RESOLVER_PLANIFICADOR =
            "No pude terminar de responder eso. ¿Me lo dices de otra forma?"

        private val log = LoggerFactory.getLogger(AgentLoop::class.java)
    }
}

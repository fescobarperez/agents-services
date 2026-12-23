package com.erp_maya.agent.api.service

import com.erp_maya.agent.api.dto.AgentEvent
import com.erp_maya.agent.api.dto.InputImage
import com.erp_maya.agent.api.dto.TokenUsage
import com.erp_maya.agent.api.dto.TurnRequest
import com.erp_maya.agent.api.dto.TurnResponse
import com.erp_maya.agent.api.dto.TurnState
import com.erp_maya.agent.api.security.CallerCredentials
import com.erp_maya.agent.compra.CompraTools
import com.erp_maya.agent.escritura.EscrituraTools
import com.erp_maya.agent.context.domain.Capabilities
import com.erp_maya.agent.context.domain.ExecutionContext
import com.erp_maya.agent.context.service.ExecutionContextResolver
import com.erp_maya.agent.erp.client.ErpStaffService
import com.erp_maya.agent.erp.client.ErpUserToken
import com.erp_maya.agent.erp.client.Personal
import com.erp_maya.agent.personal.PersonalActual
import com.erp_maya.agent.conversation.domain.AgentTurn
import com.erp_maya.agent.conversation.domain.Direction
import com.erp_maya.agent.conversation.domain.TurnInProgressException
import com.erp_maya.agent.conversation.domain.TurnStatus
import com.erp_maya.agent.conversation.service.ConversationService
import com.erp_maya.agent.model.repository.AgentRunRepository
import com.erp_maya.agent.playbook.domain.Playbook
import com.erp_maya.agent.playbook.service.PlaybookService
import com.erp_maya.agent.tools.service.ConfirmationDetector
import com.erp_maya.agent.prompt.domain.AdjuntoChat
import com.erp_maya.agent.prompt.domain.FotoCliente
import com.erp_maya.agent.prompt.domain.SessionState
import com.erp_maya.agent.prompt.service.ContextoDeCanal
import com.erp_maya.agent.prompt.service.PromptBuilder
import com.erp_maya.agent.summary.service.ConversationSummarizer
import com.erp_maya.agent.quote.PanelActionService
import com.erp_maya.agent.quote.QuoteDraftService
import com.erp_maya.agent.usage.AiQuotaService
import com.erp_maya.agent.vision.service.LectorImagenes
import io.micronaut.serde.ObjectMapper
import jakarta.inject.Singleton
import org.slf4j.LoggerFactory

/**
 * Orquesta un turno: credencial → contexto → conversacion → prompt → modelo.
 *
 * No es transaccional a proposito. Cada paso persiste por su cuenta para que
 * un fallo a mitad no borre el rastro de que el turno existio.
 */
@Singleton
open class AgentTurnService(
    private val resolver: ExecutionContextResolver,
    private val conversaciones: ConversationService,
    private val promptBuilder: PromptBuilder,
    private val loop: AgentLoop,
    private val confirmaciones: ConfirmationDetector,
    private val corridas: AgentRunRepository,
    private val resumidor: ConversationSummarizer,
    private val json: ObjectMapper,
    private val acciones: PanelActionService,
    private val borradores: QuoteDraftService,
    private val playbooks: PlaybookService,
    private val lector: LectorImagenes,
    private val cuota: AiQuotaService,
    /** Lo que cada canal agrega al prompt (p. ej. el estado del planificador). */
    private val contextosDeCanal: List<ContextoDeCanal>,
    /** Reconoce al personal que escribe por WhatsApp (fase 4b). */
    private val personal: ErpStaffService,
    /** Compras desde la foto de una factura: sus botones del panel. */
    private val compras: CompraTools,
    /** Escrituras propuestas por TINO: sus botones Confirmar y Cancelar. */
    private val escrituras: EscrituraTools,
) {

    /**
     * @param entrantesRegistrados wamids que ya quedaron en `messages` al
     * llegar por la cola de WhatsApp. Si viene vacio —el widget del ERP o un
     * tercero que llaman al endpoint—, el entrante se registra aqui.
     */
    open fun handle(
        request: TurnRequest,
        caller: CallerCredentials,
        entrantesRegistrados: List<String> = emptyList(),
    ): TurnResponse {
        // La empresa sale de la credencial si la trae; si no, de la cuenta del
        // canal. En ningun caso del cuerpo de la peticion.
        val base = resolver.resolve(request.conversationRef.account, caller.tenantId)

        // Personal por WhatsApp: si el canal tiene agente del personal y el ERP
        // reconoce el numero, lo atiende ese agente con el token de ESE usuario.
        val delPersonal = personalDe(request, base)
            ?: return atender(request, base, entrantesRegistrados)
        val (contexto, quien) = delPersonal
        log.info("turno del personal tenant={} usuario={} agente={}", contexto.tenantId, quien.userId, contexto.agent.code)
        return PersonalActual.con(quien) {
            ErpUserToken.con(quien.token) { atender(request, contexto, entrantesRegistrados) }
        }
    }

    /**
     * El agente del personal y quien escribe, si aplica: solo en WhatsApp, solo
     * si la empresa le asigno al canal un agente del personal en la consola y
     * solo si el ERP reconoce el numero como un usuario que lo acepto.
     */
    private fun personalDe(request: TurnRequest, base: ExecutionContext): Pair<ExecutionContext, Personal>? {
        if (base.channel.kind != CANAL_WHATSAPP && !base.channel.accountRef.startsWith("wa:")) return null
        val equipo = resolver.resolvePersonal(request.conversationRef.account, base.tenantId).orElse(null) ?: return null
        val quien = personal.identificar(base.tenantId, request.conversationRef.externalId) ?: return null
        return equipo to quien
    }

    private fun atender(
        request: TurnRequest,
        contexto: ExecutionContext,
        entrantesRegistrados: List<String>,
    ): TurnResponse {
        val conversacion = conversaciones.abrirConversacion(contexto, request.conversationRef.externalId)
        val turno = conversaciones.abrirTurno(conversacion.id, request.idempotencyKey)

        // Solo ejecuta quien gano el INSERT de la llave de idempotencia.
        if (!turno.claimedHere) return reenviar(turno)

        conversaciones.enEjecucion(turno.id)
        if (entrantesRegistrados.isEmpty()) {
            // Para el widget del ERP la idempotency_key es un id que genera el
            // cliente e identifica el mensaje entrante.
            conversaciones.registrarEntrante(
                conversacion.id, turno.id, request.idempotencyKey,
                // Una accion del panel no trae texto: se guarda descrita para
                // que el historial (y el modelo en turnos siguientes) la vea.
                request.input.text?.takeIf { it.isNotBlank() } ?: when {
                    request.input.esAccion && CompraTools.esAccion(request.input.actionId) -> compras.describir(request.input)
                    request.input.esAccion && EscrituraTools.esAccion(request.input.actionId) -> escrituras.describir(request.input)
                    request.input.esAccion -> acciones.describir(request.input)
                    request.input.conImagenes -> marcaAdjunto(request.input.images.orEmpty())
                    else -> acciones.describir(request.input)
                },
            )
        } else {
            // WhatsApp: los mensajes ya se guardaron al llegar, uno por wamid.
            // Aqui solo se les asigna el turno que los atiende.
            conversaciones.enlazarEntrantes(conversacion.id, turno.id, entrantesRegistrados)
        }

        return try {
            if (request.input.esAccion) {
                // Los botones del panel no llaman al modelo: no gastan mensajes de IA.
                ejecutarAccion(request, contexto, conversacion.id, turno.id)
            } else if (cuota.agotado(contexto.tenantId, conversacion.id)) {
                limiteAlcanzado(contexto, conversacion.id, turno.id)
            } else {
                ejecutar(request, contexto, conversacion.id, turno.id)
            }
        } catch (e: Exception) {
            conversaciones.fallar(turno.id, TurnStatus.FAILED, e.message ?: e.javaClass.simpleName)
            throw e
        }
    }

    private fun ejecutar(
        request: TurnRequest,
        contexto: ExecutionContext,
        conversationId: Long,
        turnId: Long,
    ): TurnResponse {
        val capacidades = capacidadesEfectivas(request, contexto)

        // El resumen se refresca ANTES de armar el prompt: asi el turno actual
        // ya lo aprovecha y, sobre todo, se reescribe mientras los mensajes
        // viejos siguen dentro de la ventana en vez de despues de perderlos.
        val resumido = resumidor.refrescarSiHaceFalta(conversationId, leerEstado(conversationId), turnId)
        // WhatsApp: quien escribe se identifica por su numero (el external_id
        // de la conversacion). Va antes del prompt para que el modelo ya sepa
        // con quien habla y no le pregunte.
        val telefono = request.conversationRef.externalId.takeIf { contexto.channel.kind == CANAL_WHATSAPP }
        val identificado = if (telefono == null) resumido
        else resumido.copy(borrador = borradores.identificarPorTelefono(contexto, conversationId, resumido.borrador, telefono))

        val playbook = playbooks.para(contexto)

        // Fotos: se leen ANTES del bucle y llegan al modelo como texto. En el
        // historial la marca de cada foto se cambia por su lectura; la imagen
        // no se guarda en ningun lado.
        // Solo WhatsApp (media id de Meta), el chat web y el planificador
        // (web_media, ya validada por el canal: la foto del espacio de la
        // sesion) mandan fotos: un llamante externo no puede pedir que se
        // baje media con nuestro token.
        val fotosDelCanal = request.input.images?.takeIf {
            it.isNotEmpty() && (contexto.channel.kind == CANAL_WHATSAPP || contexto.channel.kind == CANAL_WEB ||
                (contexto.channel.kind == CANAL_PLANNER && it.all { f -> f.source == InputImage.SOURCE_WEB }))
        }
        val lectura = fotosDelCanal?.let { fotos ->
            lector.leer(contexto, playbook, fotos, request.input.text).also { r ->
                r.lecturas.forEach { l ->
                    l.messageId?.let { conversaciones.guardarLecturaFoto(conversationId, it, LectorImagenes.MARCA_FOTO, l.texto) }
                }
                r.corrida?.let { c ->
                    corridas.record(
                        turnId = turnId,
                        conversationId = conversationId,
                        agentId = contexto.agent.id,
                        modelId = c.model.id,
                        promptVersionId = contexto.prompt.id,
                        usage = c.completion.usage,
                        toolsCalledJson = json.writeValueAsString(listOf(HERRAMIENTA_LECTURA)),
                        latencyMs = c.latencyMs,
                        fallbackUsed = c.fallbackUsed,
                        tenantAgentId = contexto.tenantAgent?.id,
                        kind = AgentRunRepository.KIND_VISION,
                    )
                }
            }
        }
        // Chat del ERP: el archivo (imagen o PDF) se guardo en el ERP y llega
        // por su id. No se lee aqui ni lo ve el modelo: se recuerda y lo usa la
        // herramienta que aplique (p. ej. compras.leer_factura). Solo el canal
        // interno, cuyo token es el del usuario que lo subio.
        val adjuntosDelChat = request.input.images
            ?.filter { it.source == InputImage.SOURCE_ERP && it.ref.isNotBlank() }
            ?.takeIf { it.isNotEmpty() && contexto.channel.kind == CANAL_ERP }
        val adjuntos = recordarAdjuntos(identificado.adjuntos, adjuntosDelChat)
        val notaAdjuntos = adjuntosDelChat?.let { nuevos ->
            val numerados = nuevos.mapNotNull { n ->
                adjuntos.indexOfFirst { it.ref == n.ref }.takeIf { it >= 0 }?.let { (it + 1) to esPdf(n.mimeType) }
            }
            notaAdjuntos(numerados)
        }
        val entrante = listOfNotNull(request.input.text?.takeIf { it.isNotBlank() }, lectura?.notaParaModelo, notaAdjuntos)
            .joinToString("\n\n")
            .ifBlank { null }

        // Si la cotizacion en curso ya no es del agente (enviada, movida por un
        // vendedor, vencida por inactividad) se cierra ANTES de que el modelo
        // la vea: lo que pida el cliente va en una nueva y no se mezcla.
        val estado = identificado.copy(
            borrador = borradores.revisarVigencia(contexto, conversationId, identificado.borrador, playbook),
            // Las fotos de este turno, con su lectura, para poder hacer un render sobre ellas.
            fotos = recordarFotos(identificado.fotos, fotosDelCanal, lectura),
            adjuntos = adjuntos,
        )

        // La ventana excluye los entrantes de ESTE turno para no duplicarlos:
        // van aparte, al final, como el disparador. Se filtra por turno y no
        // por texto: una rafaga agrupada llega como varios mensajes y un solo
        // texto unido, y comparar textos dejaria pasar los individuales.
        val recientes = conversaciones.recientes(conversationId, PromptBuilder.VENTANA + LIMITE_RAFAGA)
            .filterNot { it.turnId == turnId && it.direction == Direction.IN }

        // Lo que el cliente tiene en pantalla y el historial no cuenta. Un fallo
        // aqui no tumba el turno: el modelo responde sin ese bloque.
        val delCanal = contextosDeCanal.firstNotNullOfOrNull { c ->
            runCatching { c.para(contexto, conversationId) }
                .onFailure { log.warn("no se pudo armar el contexto del canal {}: {}", contexto.channel.kind, it.message) }
                .getOrNull()
        }
        val prompt = promptBuilder.build(contexto, estado, recientes, entrante, playbook, delCanal)

        // La confirmacion se decide aqui y se le pasa a la compuerta ya
        // resuelta: interpretar un "si" a partir de texto libre no es algo que
        // deba improvisar el codigo que autoriza una emision.
        val confirmado = confirmaciones.isConfirmation(request.input.text)
        val aprobacion = confirmado || confirmaciones.isApproval(request.input.text)

        val salida = loop.run(
            contexto = contexto,
            conversationId = conversationId,
            prompt = prompt,
            estado = estado,
            confirmado = confirmado,
            idempotencyKey = request.idempotencyKey,
            telefono = telefono,
            playbook = playbook,
            aprobacion = aprobacion,
            turnId = turnId,
        )

        // Se audita SIEMPRE, con el modelo que de verdad respondio y no con el
        // que decia la configuracion: si entro el respaldo, eso es lo que hay
        // que poder ver despues.
        corridas.record(
            turnId = turnId,
            conversationId = conversationId,
            agentId = contexto.agent.id,
            modelId = salida.modelId,
            promptVersionId = contexto.prompt.id,
            usage = salida.usage,
            toolsCalledJson = salida.toolsCalled.takeIf { it.isNotEmpty() }
                ?.let { json.writeValueAsString(it) },
            latencyMs = salida.latencyMs,
            fallbackUsed = salida.fallbackUsed,
            tenantAgentId = contexto.tenantAgent?.id,
        )

        val texto = recortar(salida.text, capacidades.maxChars)

        val respuesta = TurnResponse(
            conversationId = idConversacion(conversationId),
            turnId = AgentTurn.publicId(turnId),
            // El texto primero y despues las tarjetas: el canal las pinta en ese orden.
            // Los documentos al final: el texto los presenta y luego llegan.
            events = listOf(AgentEvent.Text(texto)) + salida.cards + salida.documents,
            state = TurnState(summaryVersion = estado.summaryVersion),
            usage = TokenUsage(
                input = salida.usage.input,
                cached = salida.usage.cached,
                output = salida.usage.output,
            ),
        )

        conversaciones.registrarSaliente(conversationId, turnId, texto)
        // El pendiente de escritura se persiste con el estado: la compuerta lo
        // exigira en el turno siguiente y tiene que sobrevivir a un reinicio.
        conversaciones.guardarEstado(
            conversationId,
            json.writeValueAsString(
                estado.copy(
                    turn = estado.turn + 1,
                    pendingWrite = salida.pendingWrite,
                    borrador = salida.borrador,
                    compra = salida.compra,
                    escritura = salida.escritura,
                ),
            ),
        )
        conversaciones.completar(
            turnId,
            json.writeValueAsString(respuesta),
        )
        if (salida.escalation != null) {
            conversaciones.fallar(turnId, TurnStatus.ESCALATED, salida.escalation)
        }

        log.info(
            "turno tenant={} conversation={} turn={} modelo={} fallback={} tools={} tokens={}/{} {}ms{}",
            contexto.tenantId, respuesta.conversationId, respuesta.turnId,
            salida.modelName, salida.fallbackUsed, salida.toolsCalled,
            salida.usage.input, salida.usage.output, salida.latencyMs,
            salida.escalation?.let { " ESCALADO: $it" } ?: "",
        )
        return respuesta
    }

    /**
     * La empresa agoto los mensajes de IA de su plan este mes: se responde un
     * aviso fijo sin llamar al modelo (no cuesta) y el turno queda escalado,
     * asi que tampoco cuenta como mensaje. Al cliente se le dice que lo atiende
     * un asesor; a quien usa el asistente del ERP, el motivo.
     */
    private fun limiteAlcanzado(contexto: ExecutionContext, conversationId: Long, turnId: Long): TurnResponse {
        val estado = leerEstado(conversationId)
        val playbook = playbooks.para(contexto)
        val interno = contexto.channel.kind == CANAL_ERP || playbook.audiencia(contexto.channel.kind) == Playbook.AUDIENCIA_VENDEDOR
        val texto = if (interno) AVISO_LIMITE_INTERNO else playbook.mensajes.limiteIa
        val respuesta = TurnResponse(
            conversationId = idConversacion(conversationId),
            turnId = AgentTurn.publicId(turnId),
            events = listOf(AgentEvent.Text(texto)),
            state = TurnState(summaryVersion = estado.summaryVersion),
        )
        conversaciones.registrarSaliente(conversationId, turnId, texto)
        conversaciones.completar(turnId, json.writeValueAsString(respuesta))
        conversaciones.fallar(turnId, TurnStatus.ESCALATED, ESCALADO_LIMITE)
        log.info("turno tenant={} conversation={} turn={} sin modelo: limite de IA del plan", contexto.tenantId, respuesta.conversationId, respuesta.turnId)
        return respuesta
    }

    /**
     * Misma llave, misma respuesta. Si el primer turno sigue corriendo no se
     * espera ni se ejecuta de nuevo: ejecutar dos veces significa cobrar los
     * tokens dos veces y, si el turno emite una cotizacion, emitirla dos veces.
     */
    private fun reenviar(turno: AgentTurn): TurnResponse {
        val guardada = turno.response
        if (turno.status != TurnStatus.DONE || guardada == null) {
            throw TurnInProgressException(AgentTurn.publicId(turno.id))
        }
        log.info("turno {} reenviado desde la respuesta guardada", AgentTurn.publicId(turno.id))
        return requireNotNull(json.readValue(guardada, TurnResponse::class.java)) {
            "La respuesta guardada del turno ${turno.id} no se pudo releer"
        }
    }

    /**
     * Un boton del panel. Se resuelve sin el modelo: la intencion ya es
     * exacta (este SKU, esta linea) y pasarla por el modelo solo añadiria
     * latencia, costo y la posibilidad de que la reinterprete.
     */
    private fun ejecutarAccion(
        request: TurnRequest,
        contexto: ExecutionContext,
        conversationId: Long,
        turnId: Long,
    ): TurnResponse {
        val estado = leerEstado(conversationId)
        if (CompraTools.esAccion(request.input.actionId)) {
            return ejecutarAccionCompra(request, contexto, conversationId, turnId, estado)
        }
        if (EscrituraTools.esAccion(request.input.actionId)) {
            return ejecutarAccionEscritura(request, contexto, conversationId, turnId, estado)
        }
        val paso = acciones.ejecutar(contexto, conversationId, idConversacion(conversationId), estado.borrador, request.input)

        val respuesta = TurnResponse(
            conversationId = idConversacion(conversationId),
            turnId = AgentTurn.publicId(turnId),
            events = listOf(AgentEvent.Text(paso.mensaje)) + paso.tarjetas +
                listOfNotNull(paso.opciones.takeIf { it.isNotEmpty() }?.let { AgentEvent.Choices(it) }),
            state = TurnState(summaryVersion = estado.summaryVersion),
        )
        conversaciones.registrarSaliente(conversationId, turnId, paso.mensaje)
        conversaciones.guardarEstado(
            conversationId,
            json.writeValueAsString(estado.copy(turn = estado.turn + 1, borrador = paso.borrador)),
        )
        conversaciones.completar(turnId, json.writeValueAsString(respuesta))
        log.info(
            "accion tenant={} conversation={} turn={} accion={}",
            contexto.tenantId, respuesta.conversationId, respuesta.turnId, request.input.actionId,
        )
        return respuesta
    }

    /**
     * Un boton del panel de la compra en revision (corregir, registrar,
     * descartar). Tampoco pasa por el modelo; el registro si pasa por la
     * compuerta, con el pulsar del boton como confirmacion explicita.
     */
    private fun ejecutarAccionCompra(
        request: TurnRequest,
        contexto: ExecutionContext,
        conversationId: Long,
        turnId: Long,
        estado: SessionState,
    ): TurnResponse {
        val paso = compras.accion(contexto, conversationId, estado, request.input)
        val respuesta = TurnResponse(
            conversationId = idConversacion(conversationId),
            turnId = AgentTurn.publicId(turnId),
            events = listOf(AgentEvent.Text(paso.mensaje)) + paso.tarjetas,
            state = TurnState(summaryVersion = estado.summaryVersion),
        )
        conversaciones.registrarSaliente(conversationId, turnId, paso.mensaje)
        conversaciones.guardarEstado(
            conversationId,
            json.writeValueAsString(estado.copy(turn = estado.turn + 1, compra = paso.compra, pendingWrite = paso.pendiente)),
        )
        conversaciones.completar(turnId, json.writeValueAsString(respuesta))
        log.info(
            "accion tenant={} conversation={} turn={} accion={}",
            contexto.tenantId, respuesta.conversationId, respuesta.turnId, request.input.actionId,
        )
        return respuesta
    }

    /**
     * Confirmar o Cancelar en la tarjeta de una escritura propuesta. Sin el
     * modelo: pulsar Confirmar es la confirmacion; la compuerta revisa lo demas.
     */
    private fun ejecutarAccionEscritura(
        request: TurnRequest,
        contexto: ExecutionContext,
        conversationId: Long,
        turnId: Long,
        estado: SessionState,
    ): TurnResponse {
        val paso = escrituras.accion(contexto, conversationId, estado, request.input)
        val respuesta = TurnResponse(
            conversationId = idConversacion(conversationId),
            turnId = AgentTurn.publicId(turnId),
            events = listOf(AgentEvent.Text(paso.mensaje)) + paso.tarjetas,
            state = TurnState(summaryVersion = estado.summaryVersion),
        )
        conversaciones.registrarSaliente(conversationId, turnId, paso.mensaje)
        conversaciones.guardarEstado(
            conversationId,
            json.writeValueAsString(estado.copy(turn = estado.turn + 1, escritura = paso.pendiente, enEspera = paso.enEspera)),
        )
        conversaciones.completar(turnId, json.writeValueAsString(respuesta))
        log.info(
            "accion tenant={} conversation={} turn={} accion={}",
            contexto.tenantId, respuesta.conversationId, respuesta.turnId, request.input.actionId,
        )
        return respuesta
    }

    /** Los adjuntos nuevos al final; solo los ultimos [AdjuntoChat.MAXIMO]. */
    private fun recordarAdjuntos(antes: List<AdjuntoChat>, nuevos: List<InputImage>?): List<AdjuntoChat> {
        if (nuevos.isNullOrEmpty()) return antes
        val ahora = System.currentTimeMillis()
        val agregados = nuevos.map { AdjuntoChat(ref = it.ref, mimeType = it.mimeType, recibidaMs = ahora) }
        return (antes.filterNot { a -> agregados.any { it.ref == a.ref } } + agregados).takeLast(AdjuntoChat.MAXIMO)
    }

    /**
     * Lo que el modelo sabe de un archivo adjunto (imagen o PDF): que existe,
     * de que tipo es y su numero. No lo ve; si ninguna de sus herramientas lo
     * lee, tiene que decirlo en vez de inventar lo que contiene.
     */
    private fun notaAdjuntos(numerados: List<Pair<Int, Boolean>>): String? {
        if (numerados.isEmpty()) return null
        fun tipo(pdf: Boolean) = if (pdf) "un PDF" else "una imagen"
        if (numerados.size == 1) {
            val (n, pdf) = numerados[0]
            return "[El usuario adjuntó ${tipo(pdf)} (adjunto #$n). No lo ves: solo una herramienta que lea archivos " +
                "adjuntos puede usarlo; si no tienes una que aplique, dile que no puedes revisarlo.]"
        }
        val lista = numerados.joinToString(", ") { (n, pdf) -> "#$n ${if (pdf) "PDF" else "imagen"}" }
        return "[El usuario adjuntó ${numerados.size} archivos (adjuntos $lista). No los ves: solo una herramienta que lea " +
            "archivos adjuntos puede usarlos; si no tienes una que aplique, dile que no puedes revisarlos.]"
    }

    private fun esPdf(mimeType: String?) = mimeType?.trim()?.lowercase() == MIME_PDF

    /** Como queda en el historial un mensaje sin texto: «[PDF adjunto]» si solo trae PDF. */
    private fun marcaAdjunto(archivos: List<InputImage>): String =
        if (archivos.isNotEmpty() && archivos.all { esPdf(it.mimeType) }) MARCA_PDF else MARCA_ADJUNTO

    /** Las fotos nuevas al final; solo las ultimas [FotoCliente.MAXIMO]. */
    private fun recordarFotos(
        antes: List<FotoCliente>,
        nuevas: List<InputImage>?,
        lectura: LectorImagenes.Resultado?,
    ): List<FotoCliente> {
        if (nuevas.isNullOrEmpty()) return antes
        val ahora = System.currentTimeMillis()
        // En la web varias fotos llegan en un mismo mensaje: su lectura se
        // toma por posicion entre las de ese mensaje.
        val vistas = mutableMapOf<String?, Int>()
        val agregadas = nuevas.map { f ->
            val i = vistas.merge(f.messageId, 1, Int::plus)!! - 1
            FotoCliente(
                mediaId = f.ref,
                mimeType = f.mimeType,
                messageId = f.messageId,
                lectura = lectura?.lecturas?.filter { it.messageId == f.messageId }?.getOrNull(i)?.texto?.take(600),
                recibidaMs = ahora,
            )
        }
        return (antes + agregadas).distinctBy { it.mediaId }.takeLast(FotoCliente.MAXIMO)
    }

    /** Un estado ilegible no puede tumbar el turno: se arranca de cero. */
    private fun leerEstado(conversationId: Long): SessionState =
        runCatching {
            json.readValue(conversaciones.leerEstado(conversationId), SessionState::class.java)
        }.getOrNull() ?: SessionState()

    /**
     * Lo que el canal declara en el turno gana sobre lo configurado: la version
     * de la app del cliente cambia mas rapido que la fila en `channels`.
     */
    private fun capacidadesEfectivas(request: TurnRequest, contexto: ExecutionContext): Capabilities =
        request.capabilities?.let {
            Capabilities(it.buttons, it.markdown, it.maxChars, it.streaming)
        } ?: contexto.channel.capabilities

    private fun idConversacion(id: Long) = "cnv_%08d".format(id)

    private fun recortar(texto: String, maximo: Int) =
        if (texto.length <= maximo) texto else texto.take(maximo - 1) + "…"

    private companion object {
        private val log = LoggerFactory.getLogger(AgentTurnService::class.java)

        /** Margen de lectura para que una rafaga no le quite lugar a la ventana. */
        const val LIMITE_RAFAGA = 10

        const val CANAL_WHATSAPP = "whatsapp"
        const val CANAL_WEB = "web"
        const val CANAL_ERP = "erp"
        /** El planificador por presupuesto (PlannerTools.CANAL). */
        const val CANAL_PLANNER = "planner"
        const val ESCALADO_LIMITE = "AI_LIMIT"
        const val AVISO_LIMITE_INTERNO =
            "La empresa ya usó los mensajes de IA de su plan este mes. Para seguir usando el asistente, contacta a Stackline."

        /** Como queda en el historial un mensaje que solo trae una imagen adjunta. */
        const val MARCA_ADJUNTO = "[Imagen adjunta]"

        /** Lo mismo cuando lo adjunto es un PDF (una factura electronica). */
        const val MARCA_PDF = "[PDF adjunto]"

        private const val MIME_PDF = "application/pdf"

        /** Como queda la lectura de fotos en `agent_runs.tools_called`. */
        const val HERRAMIENTA_LECTURA = "vision.lectura"
    }
}

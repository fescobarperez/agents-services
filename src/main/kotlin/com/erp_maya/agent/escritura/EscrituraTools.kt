package com.erp_maya.agent.escritura

import com.erp_maya.agent.api.dto.AgentEvent
import com.erp_maya.agent.api.dto.TurnInput
import com.erp_maya.agent.context.domain.ExecutionContext
import com.erp_maya.agent.erp.client.ErpClient
import com.erp_maya.agent.erp.domain.ErpAuthCreate
import com.erp_maya.agent.erp.domain.ErpAuthEvaluate
import com.erp_maya.agent.erp.domain.ErpAuthorization
import com.erp_maya.agent.erp.domain.ErpException
import com.erp_maya.agent.prompt.domain.EscrituraPendiente
import com.erp_maya.agent.prompt.domain.SessionState
import com.erp_maya.agent.tools.domain.PendingWrite
import com.erp_maya.agent.tools.domain.ToolCall
import com.erp_maya.agent.tools.domain.ToolResult
import com.erp_maya.agent.tools.service.GateDecision
import com.erp_maya.agent.tools.service.WriteContext
import com.erp_maya.agent.tools.service.WriteGate
import io.micronaut.serde.ObjectMapper
import jakarta.inject.Singleton
import org.slf4j.LoggerFactory
import java.math.BigDecimal
import java.math.RoundingMode
import java.security.SecureRandom

/** La llamada del modelo: lo que se le responde, la tarjeta y el pendiente que queda. */
data class PropuestaEscritura(
    val resultado: ToolResult,
    val pendiente: EscrituraPendiente?,
    val tarjeta: AgentEvent.Card? = null,
)

/** Un boton de la tarjeta: lo que se le dice al usuario y como queda todo. */
data class AccionEscritura(
    val mensaje: String,
    val pendiente: EscrituraPendiente?,
    val tarjetas: List<AgentEvent.Card> = emptyList(),
    /** Las que esperan autorizacion, tal como quedan despues del boton. */
    val enEspera: List<EscrituraPendiente> = emptyList(),
)

/**
 * Las escrituras de [Escrituras], en dos tiempos:
 *
 *  1. [proponer] (lo llama el modelo): valida, busca los nombres en el ERP con
 *     el token de quien opera, revisa el tope y deja la tarjeta con
 *     Confirmar/Cancelar. No escribe nada.
 *  2. [accion] (el boton, sin el modelo): Confirmar pasa por la compuerta y
 *     ejecuta exactamente lo que la tarjeta mostro; Cancelar lo descarta.
 *
 * Si el monto pasa el tope de TINO (o una regla de la empresa), la tarjeta no
 * ofrece Confirmar sino «Pedir autorizacion»: queda una solicitud en la bandeja
 * del ERP (tipo `tino_operation`) y, cuando un superior la aprueba, el mismo
 * usuario la registra desde la tarjeta. TINO no aprueba ni pide credenciales
 * de nadie: solo pregunta al motor de autorizaciones y respeta lo que diga.
 *
 * El modelo nunca ejecuta: ni un «sí» escrito ni una segunda llamada suya
 * registran nada. Lo que hace TINO queda en la bitacora del ERP como «vía
 * TINO» con la herramienta y la conversacion (X-Agent-Tool, X-Conversation-Id).
 */
@Singleton
open class EscrituraTools(
    private val erp: ErpClient,
    private val json: ObjectMapper,
    private val gate: WriteGate,
) {

    open fun proponer(
        contexto: ExecutionContext,
        conversationId: Long,
        call: ToolCall,
        turno: Int,
        actual: EscrituraPendiente?,
        enEspera: List<EscrituraPendiente> = emptyList(),
    ): PropuestaEscritura {
        val esc = Escrituras.porNombre[call.name]
            ?: return PropuestaEscritura(ToolResult.Failed(call.name, "No es una escritura"), actual)
        fun fallo(mensaje: String) = PropuestaEscritura(ToolResult.Failed(call.name, mensaje), actual)

        if (contexto.channel.kind !in CANALES_CON_PANEL) {
            return fallo(
                "Esta operación se confirma con un botón que solo existe en el panel de TINO dentro de Stackline. " +
                    "Dile al usuario que la haga desde ahí.",
            )
        }
        val limpios = try {
            esc.limpiar(call)
        } catch (e: IllegalArgumentException) {
            return fallo("Datos incompletos o inválidos: ${e.message}. Corrígelos y vuelve a proponerla.")
        }

        // Ya se pidio autorizacion para exactamente esto: se vuelve a mostrar esa tarjeta, no otra solicitud.
        val argumentos = json.writeValueAsString(limpios)
        enEspera.firstOrNull { it.tool == esc.nombre && it.argumentos == argumentos }
            ?.let { return yaPedida(contexto, conversationId, call, it, actual) }

        // El tope se revisa ya: mostrar una tarjeta que la compuerta va a rechazar solo hace perder el tiempo.
        val total = esc.total(limpios)
        var tope: BigDecimal? = null
        var porcentaje: BigDecimal? = null
        var nivel: String? = null
        if (esc.monto != null) {
            val grant = contexto.toolFor(esc.nombre)
                ?: return fallo("No tienes concedida esta operación.")
            tope = grant.maxAmount
                ?: return fallo(
                    "Para esta operación no hay un tope configurado en la consola de Stackline, y sin tope TINO no la registra. " +
                        "Dile al usuario que la registre en pantalla o que pida configurar el tope.",
                )
            porcentaje = porcentajeDelTope(total, tope)
            // El consumidor nunca decide si hace falta autorizacion: le pregunta al motor del ERP.
            val evaluacion = try {
                erp.evaluarAutorizacion(
                    contexto.tenantId, conversationId,
                    ErpAuthEvaluate(TIPO_AUTORIZACION, amount = total, currency = MONEDA, percent = porcentaje),
                )
            } catch (e: ErpException) {
                log.warn("no se pudo evaluar la autorizacion tenant={} tool={}: {}", contexto.tenantId, esc.nombre, e.message)
                null
            }
            when {
                evaluacion?.required == true -> nivel = evaluacion.levelName ?: "superior"
                total > tope -> return fallo(
                    "${esc.titulo}: ${Escritura.quetzales(total)} supera el tope de " +
                        "${Escritura.quetzales(tope)} que tiene TINO para esto" +
                        (if (evaluacion == null) " y la empresa no tiene configurada la autorización de operaciones de TINO" else "") +
                        ". Debe registrarlo el usuario en pantalla.",
                )
            }
        }

        val filas = try {
            filas(contexto.tenantId, conversationId, esc, limpios)
        } catch (e: ErpException) {
            return fallo(e.message ?: "El ERP no respondió.")
        }

        val id = nuevoId()
        val datos: Map<String, Any?> = linkedMapOf(
            "tool" to esc.nombre,
            "title" to esc.titulo,
            "fields" to filas.campos.map { mapOf("label" to it.etiqueta, "value" to it.valor) },
            "lines" to filas.lineas.map { mapOf("label" to it.etiqueta, "value" to it.valor) },
            "total" to esc.monto?.let { Escritura.quetzales(total) },
            "note" to esc.despues,
        )
        val requiere = nivel != null
        val pendiente = EscrituraPendiente(
            id = id,
            tool = esc.nombre,
            argumentos = argumentos,
            total = total,
            turno = turno,
            titulo = esc.titulo,
            tarjeta = json.writeValueAsString(datos),
            requiereAutorizacion = requiere,
            nivel = nivel,
            porcentaje = porcentaje,
        )
        val detalle = filas.campos.associate { it.etiqueta to it.valor } +
            if (filas.lineas.isNotEmpty()) mapOf("Productos" to filas.lineas.joinToString("; ") { "${it.etiqueta} × ${it.valor}" }) else emptyMap()
        log.info(
            "escritura propuesta tenant={} conversation={} tool={} id={} autorizacion={}",
            contexto.tenantId, conversationId, esc.nombre, id, nivel ?: "no",
        )
        val nota = if (requiere) {
            "NO está registrado y TINO no puede registrarlo solo: " +
                (if (tope != null && total > tope) "supera su tope de ${Escritura.quetzales(tope)}" else "una regla de la empresa lo pide") +
                " y necesita autorización de un $nivel. El usuario ve una tarjeta con estos datos y el botón «Pedir autorización»: " +
                "si la pide, un $nivel la aprueba en Autorizaciones y después el usuario la registra desde la misma tarjeta. " +
                "No digas que ya se pidió ni que se registró."
        } else {
            "NO está registrado. El usuario ve una tarjeta con estos datos y los botones Confirmar y " +
                "Cancelar: pídele que la revise y pulse Confirmar. No digas que ya se hizo."
        }
        return PropuestaEscritura(
            resultado = ToolResult.Ok(
                call.name,
                linkedMapOf(
                    "estado" to if (requiere) "requiere_autorizacion" else "esperando_confirmacion",
                    "operacion" to esc.titulo,
                    "detalle" to detalle,
                    "nota" to nota,
                ),
            ),
            pendiente = pendiente,
            tarjeta = AgentEvent.Card(
                CARD,
                linkedMapOf<String, Any?>("id" to id, "status" to if (requiere) NECESITA_AUTORIZACION else PENDIENTE)
                    .apply { putAll(datos) }
                    .apply { if (requiere) put("authorization", linkedMapOf("level" to nivel, "limit" to tope?.let { Escritura.quetzales(it) })) },
            ),
        )
    }

    /** La misma operacion ya espera autorizacion: se vuelve a pintar su tarjeta con el estado del ERP. */
    private fun yaPedida(
        contexto: ExecutionContext,
        conversationId: Long,
        call: ToolCall,
        q: EscrituraPendiente,
        actual: EscrituraPendiente?,
    ): PropuestaEscritura {
        val solicitud = q.autorizacionId
        val erpEstado = solicitud?.let {
            runCatching { erp.verAutorizacion(contexto.tenantId, conversationId, it) }.getOrNull()
        }
        val estado = erpEstado?.status ?: "pending"
        val nota = when (estado) {
            "approved" -> "Ya la aprobaron (solicitud #$solicitud). NO está registrada: el usuario tiene que pulsar Registrar en la tarjeta."
            "rejected" -> "La rechazaron (solicitud #$solicitud)${rechazo(erpEstado)}. No se puede registrar así."
            "cancelled" -> "La solicitud #$solicitud se canceló. No se registró nada."
            else -> "Sigue esperando a que un ${q.nivel ?: "superior"} la apruebe en Autorizaciones (solicitud #$solicitud). No está registrada."
        }
        return PropuestaEscritura(
            resultado = ToolResult.Ok(
                call.name,
                linkedMapOf("estado" to "autorizacion_$estado", "operacion" to q.titulo, "nota" to nota),
            ),
            pendiente = actual,
            tarjeta = AgentEvent.Card(
                CARD,
                linkedMapOf<String, Any?>("id" to q.id, "status" to EN_ESPERA)
                    .apply { putAll(datosDe(q)) }
                    .apply { put("authorization", autorizacion(q, estado)) },
            ),
        )
    }

    /**
     * Los botones de la tarjeta. No pasan por el modelo: la intencion ya es exacta.
     *
     *  - Sobre la tarjeta propuesta: Confirmar, Cancelar o, si pasa el tope,
     *    Pedir autorizacion.
     *  - Sobre una que espera autorizacion: Registrar (si el superior ya la
     *    aprobo) o Cancelar (retira la solicitud de la bandeja).
     */
    open fun accion(contexto: ExecutionContext, conversationId: Long, estado: SessionState, input: TurnInput): AccionEscritura {
        val p = estado.escritura
        val id = input.payload?.get("id")?.toString()
        if (id != null && p != null && p.id == id) return sobrePropuesta(contexto, conversationId, estado, input, p)
        val q = estado.enEspera.firstOrNull { it.id == id }
        if (q != null) return sobreEnEspera(contexto, conversationId, estado, input, q)
        return AccionEscritura(
            "Esa operación ya no está pendiente: se canceló, ya se hizo o la reemplazó otra. Pídemela de nuevo si hace falta.",
            p,
            listOfNotNull(id?.let { estadoTarjeta(it, VENCIDA) }),
            estado.enEspera,
        )
    }

    private fun sobrePropuesta(
        contexto: ExecutionContext,
        conversationId: Long,
        estado: SessionState,
        input: TurnInput,
        p: EscrituraPendiente,
    ): AccionEscritura {
        val espera = estado.enEspera
        when (input.actionId) {
            ACCION_CANCELAR -> {
                log.info("escritura cancelada tenant={} conversation={} tool={} id={}", contexto.tenantId, conversationId, p.tool, p.id)
                return AccionEscritura("Listo, no registré nada.", null, listOf(estadoTarjeta(p.id, CANCELADA)), espera)
            }
            ACCION_SOLICITAR -> return solicitar(contexto, conversationId, estado, p)
        }
        if (p.requiereAutorizacion) {
            val mensaje = "Esta operación supera lo que TINO puede registrar solo: primero pide la autorización con el botón de la tarjeta."
            return AccionEscritura(mensaje, p, listOf(estadoTarjeta(p.id, NECESITA_AUTORIZACION, mensaje)), espera)
        }
        val (mensaje, tarjeta) = ejecutar(contexto, conversationId, estado, p, autorizacion = null)
        return AccionEscritura(mensaje, null, listOf(tarjeta), espera)
    }

    /** Deja la solicitud en la bandeja del ERP; la tarjeta pasa a esperar. */
    private fun solicitar(contexto: ExecutionContext, conversationId: Long, estado: SessionState, p: EscrituraPendiente): AccionEscritura {
        val espera = estado.enEspera
        if (!p.requiereAutorizacion) {
            val mensaje = "Esta operación no necesita autorización: pulsa Confirmar."
            return AccionEscritura(mensaje, p, listOf(estadoTarjeta(p.id, PENDIENTE, mensaje)), espera)
        }
        fun fallo(motivo: String) =
            AccionEscritura("No pedí la autorización: $motivo", null, listOf(estadoTarjeta(p.id, FALLIDA, motivo)), espera)

        val esc = Escrituras.porNombre[p.tool] ?: return fallo("la operación ya no existe.")
        if (contexto.toolFor(p.tool) == null) return fallo("TINO ya no tiene concedida esta operación.")
        val call = try {
            llamada(esc, p)
        } catch (e: IllegalArgumentException) {
            return fallo(e.message ?: "datos inválidos.")
        }
        val datos = datosDe(p)
        val carga = json.writeValueAsString(
            linkedMapOf(
                "origen" to "tino",
                "herramienta" to p.tool,
                "titulo" to p.titulo,
                "detalle" to ((datos["fields"] as? List<*>).orEmpty() + (datos["lines"] as? List<*>).orEmpty()),
                "total" to datos["total"],
                "conversacion" to conversationId,
                "tarjeta" to p.id,
                "huella" to gate.hashDe(call),
            ),
        )
        val solicitud = try {
            erp.pedirAutorizacion(
                contexto.tenantId, conversationId,
                ErpAuthCreate(TIPO_AUTORIZACION, amount = p.total, currency = MONEDA, percent = p.porcentaje, payload = carga, reference = "TINO-${p.id}"),
                p.tool,
            )
        } catch (e: ErpException) {
            return fallo(e.message ?: "el ERP no respondió.")
        }
        val nivel = p.nivel ?: "superior"
        val q = p.copy(autorizacionId = solicitud.id, nivel = nivel)
        var nueva = espera + q
        // Las mas viejas salen y se retiran de la bandeja: nadie las va a registrar.
        while (nueva.size > EscrituraPendiente.MAXIMO_EN_ESPERA) {
            val vieja = nueva.first()
            nueva = nueva.drop(1)
            retirar(contexto, conversationId, vieja)
        }
        log.info(
            "autorizacion pedida tenant={} conversation={} tool={} id={} solicitud={}",
            contexto.tenantId, conversationId, p.tool, p.id, solicitud.id,
        )
        val mensaje = "Pedí la autorización a un $nivel (solicitud #${solicitud.id}). Cuando la apruebe en Autorizaciones, pulsa Registrar en esta tarjeta."
        return AccionEscritura(
            mensaje,
            null,
            listOf(estadoTarjeta(p.id, EN_ESPERA, mensaje, autorizacion = autorizacion(q, solicitud.status))),
            nueva,
        )
    }

    private fun sobreEnEspera(
        contexto: ExecutionContext,
        conversationId: Long,
        estado: SessionState,
        input: TurnInput,
        q: EscrituraPendiente,
    ): AccionEscritura {
        val p = estado.escritura
        val sinEsta = estado.enEspera.filter { it.id != q.id }
        val solicitud = q.autorizacionId
            ?: return AccionEscritura("Esa operación ya no está pendiente.", p, listOf(estadoTarjeta(q.id, VENCIDA)), sinEsta)

        if (input.actionId == ACCION_CANCELAR) {
            retirar(contexto, conversationId, q)
            log.info("autorizacion retirada tenant={} conversation={} solicitud={}", contexto.tenantId, conversationId, solicitud)
            val mensaje = "Retiré la solicitud #$solicitud. No registré nada."
            return AccionEscritura(mensaje, p, listOf(estadoTarjeta(q.id, CANCELADA, mensaje)), sinEsta)
        }
        if (input.actionId != ACCION_CONFIRMAR) {
            val mensaje = "La autorización ya se pidió (solicitud #$solicitud)."
            return AccionEscritura(mensaje, p, listOf(estadoTarjeta(q.id, EN_ESPERA, mensaje, autorizacion = autorizacion(q, "pending"))), estado.enEspera)
        }

        val a: ErpAuthorization? = try {
            erp.verAutorizacion(contexto.tenantId, conversationId, solicitud)
        } catch (e: ErpException) {
            val mensaje = "No pude consultar la solicitud #$solicitud: ${e.message ?: "el ERP no respondió"}. Intenta de nuevo en un momento."
            return AccionEscritura(mensaje, p, listOf(estadoTarjeta(q.id, EN_ESPERA, mensaje, autorizacion = autorizacion(q, "pending"))), estado.enEspera)
        }
        return when (a?.status) {
            null -> {
                val mensaje = "La solicitud #$solicitud ya no existe. No registré nada."
                AccionEscritura(mensaje, p, listOf(estadoTarjeta(q.id, FALLIDA, mensaje)), sinEsta)
            }
            "pending" -> {
                val mensaje = "Todavía no la aprueban: la solicitud #$solicitud espera a un ${q.nivel ?: "superior"} en Autorizaciones."
                AccionEscritura(mensaje, p, listOf(estadoTarjeta(q.id, EN_ESPERA, mensaje, autorizacion = autorizacion(q, "pending"))), estado.enEspera)
            }
            "rejected" -> {
                val mensaje = "No se registró: la solicitud #$solicitud fue rechazada${rechazo(a)}."
                AccionEscritura(mensaje, p, listOf(estadoTarjeta(q.id, FALLIDA, mensaje, autorizacion = autorizacion(q, "rejected"))), sinEsta)
            }
            "approved" -> {
                // Se consume aqui, salga bien o mal: una aprobacion no se usa dos veces.
                val motivo = noCorresponde(q, a)
                if (motivo != null) {
                    log.warn("autorizacion no corresponde tenant={} solicitud={}: {}", contexto.tenantId, solicitud, motivo)
                    val mensaje = "No se registró: la autorización #$solicitud no corresponde a esta operación ($motivo)."
                    AccionEscritura(mensaje, p, listOf(estadoTarjeta(q.id, FALLIDA, mensaje)), sinEsta)
                } else {
                    val (mensaje, tarjeta) = ejecutar(contexto, conversationId, estado, q, autorizacion = solicitud)
                    AccionEscritura(mensaje, p, listOf(tarjeta), sinEsta)
                }
            }
            else -> {
                val mensaje = "La solicitud #$solicitud se canceló. No registré nada."
                AccionEscritura(mensaje, p, listOf(estadoTarjeta(q.id, CANCELADA, mensaje)), sinEsta)
            }
        }
    }

    /**
     * Pasa por la compuerta y registra exactamente lo que mostro la tarjeta.
     * Con [autorizacion] la compuerta no exige el tope (lo levanto un superior),
     * pero si todo lo demas.
     */
    private fun ejecutar(
        contexto: ExecutionContext,
        conversationId: Long,
        estado: SessionState,
        p: EscrituraPendiente,
        autorizacion: Long?,
    ): Pair<String, AgentEvent.Card> {
        val esc = Escrituras.porNombre[p.tool]
            ?: return "Esa operación ya no existe." to estadoTarjeta(p.id, FALLIDA, "La operación ya no existe.")
        return try {
            val call = llamada(esc, p)
            // Pulsar el boton es la confirmacion explicita; lo demas lo sigue
            // exigiendo la compuerta: que siga concedida, que la tarjeta sea de
            // un turno anterior y que el monto quepa en el tope de ahora.
            val previo = PendingWrite(p.tool, p.total, p.turno, gate.hashDe(call))
            val turno = WriteContext(estado.turn, previo, confirmed = true, authorized = autorizacion != null)
            when (val v = gate.evaluate(contexto, call, turno)) {
                is GateDecision.Escalate -> {
                    log.warn("escritura bloqueada tenant={} conversation={} tool={} motivo={}", contexto.tenantId, conversationId, p.tool, v.reason)
                    val motivo = motivo(v)
                    return "No se registró: $motivo" to estadoTarjeta(p.id, FALLIDA, motivo)
                }
                GateDecision.Allow -> Unit
            }
            val crudo = erp.escribir(
                contexto.tenantId, conversationId, esc.metodo, esc.ruta, esc.cuerpo(call.arguments),
                herramienta = esc.nombre, idempotencyKey = "tino-${p.id}", autorizacion = autorizacion,
            ) ?: throw ErpException("El ERP no encontró la operación en ${esc.ruta}")
            val ref = referencia(crudo)
            log.info(
                "escritura hecha tenant={} conversation={} tool={} id={} ref={} autorizacion={}",
                contexto.tenantId, conversationId, p.tool, p.id, ref, autorizacion,
            )
            val mensaje = esc.hecho + (ref?.let { " ($it)" } ?: "") + "." + (esc.despues?.let { " $it" } ?: "")
            mensaje to estadoTarjeta(p.id, HECHA, mensaje, ref)
        } catch (e: ErpException) {
            // No se reintenta solo: el ERP no reconoce la llave de idempotencia
            // y repetir a ciegas podria registrarlo dos veces.
            val motivo = e.message ?: "El ERP no respondió."
            log.warn("escritura fallida tenant={} conversation={} tool={} id={}: {}", contexto.tenantId, conversationId, p.tool, p.id, motivo)
            "No se registró: $motivo" to estadoTarjeta(p.id, FALLIDA, motivo)
        } catch (e: IllegalArgumentException) {
            val motivo = e.message ?: "Datos inválidos."
            "No se registró: $motivo" to estadoTarjeta(p.id, FALLIDA, motivo)
        }
    }

    /** Los argumentos guardados, limpiados otra vez: lo que se ejecuta es lo que se valida ahora. */
    private fun llamada(esc: Escritura, p: EscrituraPendiente): ToolCall {
        @Suppress("UNCHECKED_CAST")
        val guardados = json.readValue(p.argumentos, Map::class.java) as Map<String, Any?>
        return ToolCall(esc.nombre, esc.limpiar(ToolCall(esc.nombre, guardados)))
    }

    /**
     * Por que una aprobacion del ERP no sirve para esta tarjeta, o null si
     * corresponde: el tipo, el monto y la huella de los datos tienen que ser
     * los que se pidieron.
     */
    private fun noCorresponde(q: EscrituraPendiente, a: ErpAuthorization): String? {
        if (a.type != null && a.type != TIPO_AUTORIZACION) return "es de otro tipo"
        if (a.amount == null || a.amount.compareTo(q.total) != 0) return "el monto no coincide"
        val esc = Escrituras.porNombre[q.tool] ?: return "la operación ya no existe"
        val huella = runCatching { gate.hashDe(llamada(esc, q)) }.getOrNull() ?: return "los datos ya no son válidos"
        val carga = a.payload?.let { leerMapa(it) } ?: return "no trae los datos de la operación"
        if (carga["huella"]?.toString() != huella || carga["tarjeta"]?.toString() != q.id) return "los datos no coinciden"
        return null
    }

    /** Retira la solicitud de la bandeja; si ya la resolvieron, no hay nada que retirar. */
    private fun retirar(contexto: ExecutionContext, conversationId: Long, q: EscrituraPendiente) {
        val solicitud = q.autorizacionId ?: return
        try {
            erp.cancelarAutorizacion(contexto.tenantId, conversationId, solicitud, q.tool)
        } catch (e: ErpException) {
            log.info("no se retiro la solicitud {}: {}", solicitud, e.message)
        }
    }

    private fun rechazo(a: ErpAuthorization?): String {
        val paso = a?.steps?.lastOrNull { it.decision == "rejected" } ?: return ""
        return listOfNotNull(
            paso.approverName?.let { " por $it" },
            paso.comment?.takeIf { it.isNotBlank() }?.let { ": $it" },
        ).joinToString("")
    }

    /** Como queda el boton en el historial. */
    fun describir(input: TurnInput): String = when (input.actionId) {
        ACCION_CONFIRMAR -> "[Panel] Confirmar (registrar) la operación propuesta"
        ACCION_CANCELAR -> "[Panel] Cancelar la operación propuesta"
        ACCION_SOLICITAR -> "[Panel] Pedir autorización para la operación propuesta"
        else -> "[Panel] ${input.actionId}"
    }

    // ── Tarjeta ───────────────────────────────────────────────────────────

    private data class Fila(val etiqueta: String, val valor: String)
    private data class Filas(val campos: List<Fila>, val lineas: List<Fila>)

    /** Los datos tal como los vera el usuario: nombres en vez de ids, montos con su moneda. */
    private fun filas(tenantId: Long, conversationId: Long, esc: Escritura, limpios: Map<String, Any?>): Filas {
        val campos = mutableListOf<Fila>()
        val lineas = mutableListOf<Fila>()
        for (c in esc.campos) {
            val v = limpios[c.nombre] ?: continue
            when (c.dato) {
                Dato.LINEAS -> (v as List<*>).forEach { l ->
                    val m = l as Map<*, *>
                    val prod = m[Escritura.PRODUCTO] as Long
                    lineas += Fila(nombre(tenantId, conversationId, Dato.PRODUCTO, prod), Escritura.cantidad(m[Escritura.CANTIDAD] as BigDecimal))
                }
                Dato.MONTO -> campos += Fila(c.etiqueta, Escritura.quetzales(v as BigDecimal))
                Dato.DIVISA -> campos += Fila(c.etiqueta, Escritura.dinero(v as BigDecimal))
                Dato.CANTIDAD -> campos += Fila(
                    c.etiqueta,
                    (v as BigDecimal).let { (if (it.signum() > 0) "+" else "") + Escritura.cantidad(it) },
                )
                Dato.TEXTO -> campos += Fila(c.etiqueta, v.toString().replaceFirstChar { it.uppercase() })
                Dato.FECHA, Dato.ID -> campos += Fila(c.etiqueta, if (c.dato == Dato.ID) "#$v" else v.toString())
                else -> campos += Fila(c.etiqueta, nombre(tenantId, conversationId, c.dato, v as Long))
            }
        }
        return Filas(campos, lineas)
    }

    /** El nombre de un registro del ERP; si no existe se le dice al modelo. */
    private fun nombre(tenantId: Long, conversationId: Long, dato: Dato, id: Long): String {
        val ruta = dato.ruta?.replace("{id}", id.toString()) ?: return "#$id"
        val crudo = erp.leer(tenantId, conversationId, ruta, emptyMap())
            ?: throw ErpException("No existe ${ENTIDAD[dato] ?: "el registro"} con id $id. Búscalo de nuevo y usa el id que devuelva.")
        val m = leerMapa(crudo) ?: return "#$id"
        fun s(k: String) = m[k]?.toString()?.takeIf { it.isNotBlank() }
        return when (dato) {
            Dato.CLIENTE -> listOfNotNull(s("name"), s("nit")?.let { "NIT $it" }).joinToString(" · ")
            Dato.PRODUCTO -> listOfNotNull(s("name"), s("sku")?.let { "($it)" }).joinToString(" ")
            Dato.CUENTA_BANCARIA -> listOfNotNull(s("bankName"), s("alias") ?: s("accountNumber")).joinToString(" · ")
            Dato.VENTA -> s("docNumber") ?: "#$id"
            else -> s("name")
        }.takeUnless { it.isNullOrBlank() } ?: "#$id"
    }

    private fun leerMapa(crudo: String): Map<*, *>? = runCatching {
        crudo.trim().takeIf { it.startsWith("{") }?.let { json.readValue(it, Map::class.java) as Map<*, *> }
    }.getOrNull()

    /** El numero del documento que respondio el ERP: recibo, traslado o, si no, su id. */
    private fun referencia(crudo: String): String? {
        val m = leerMapa(crudo) ?: return null
        REFERENCIAS.forEach { k -> m[k]?.toString()?.takeIf { it.isNotBlank() }?.let { return it } }
        return m["id"]?.let { "#$it" }
    }

    private fun estadoTarjeta(
        id: String,
        estado: String,
        mensaje: String? = null,
        referencia: String? = null,
        autorizacion: Map<String, Any?>? = null,
    ) = AgentEvent.Card(
        CARD,
        linkedMapOf<String, Any?>("id" to id, "status" to estado, "message" to mensaje, "reference" to referencia)
            .apply { autorizacion?.let { put("authorization", it) } },
    )

    /** Lo que la tarjeta muestra de la solicitud: el panel consulta su estado en el ERP con este id. */
    private fun autorizacion(q: EscrituraPendiente, estado: String?): Map<String, Any?> =
        linkedMapOf("id" to q.autorizacionId, "level" to q.nivel, "status" to (estado ?: "pending"))

    /** La tarjeta tal como se mostro, para volver a pintarla. */
    private fun datosDe(p: EscrituraPendiente): Map<String, Any?> {
        val guardada = p.tarjeta?.let { leerMapa(it) }
        @Suppress("UNCHECKED_CAST")
        return (guardada as? Map<String, Any?>) ?: linkedMapOf("tool" to p.tool, "title" to p.titulo)
    }

    private fun porcentajeDelTope(total: BigDecimal, tope: BigDecimal): BigDecimal {
        if (tope.signum() <= 0) return PORCENTAJE_MAXIMO
        return total.multiply(CIEN).divide(tope, 3, RoundingMode.HALF_UP).min(PORCENTAJE_MAXIMO)
    }

    private fun motivo(v: GateDecision.Escalate): String = when (v.reason) {
        GateDecision.Reason.NOT_GRANTED -> "TINO ya no tiene concedida esta operación."
        GateDecision.Reason.OVER_LIMIT -> "el monto supera el tope que tiene TINO para esto."
        GateDecision.Reason.NO_LIMIT_SET -> "no hay un tope configurado para esta operación."
        else -> v.message
    }

    private fun nuevoId(): String = ByteArray(6).also { ALEATORIO.nextBytes(it) }.joinToString("") { "%02x".format(it) }

    companion object {
        private val log = LoggerFactory.getLogger(EscrituraTools::class.java)
        private val ALEATORIO = SecureRandom()

        /** Tarjeta de confirmacion; su `status` dice en que va. */
        const val CARD = "write_confirm"
        const val PENDIENTE = "pending"
        /** Pasa el tope: ofrece «Pedir autorizacion» en vez de Confirmar. */
        const val NECESITA_AUTORIZACION = "needs_auth"
        /** Pedida: espera a que un superior la apruebe en la bandeja del ERP. */
        const val EN_ESPERA = "awaiting_auth"
        const val HECHA = "done"
        const val CANCELADA = "cancelled"
        const val FALLIDA = "failed"
        const val VENCIDA = "expired"

        const val ACCION_CONFIRMAR = "escritura_confirmar"
        const val ACCION_CANCELAR = "escritura_cancelar"
        const val ACCION_SOLICITAR = "escritura_solicitar"
        val ACCIONES = setOf(ACCION_CONFIRMAR, ACCION_CANCELAR, ACCION_SOLICITAR)

        /** Tipo del motor de autorizaciones del ERP (migracion 113). */
        const val TIPO_AUTORIZACION = "tino_operation"
        const val MONEDA = "GTQ"
        private val CIEN = BigDecimal(100)
        /** authorization_requests.percent es NUMERIC(6,3). */
        private val PORCENTAJE_MAXIMO = BigDecimal("999.999")

        fun esAccion(actionId: String?): Boolean = actionId in ACCIONES

        /** Donde se pinta la tarjeta con sus botones. En WhatsApp aun no hay como confirmar. */
        val CANALES_CON_PANEL = setOf("erp")

        private val REFERENCIAS = listOf("receiptNumber", "docNumber", "number", "code")
        private val ENTIDAD = mapOf(
            Dato.CLIENTE to "el cliente", Dato.PROVEEDOR to "el proveedor", Dato.PRODUCTO to "el producto",
            Dato.SUCURSAL to "la sucursal", Dato.CUENTA_BANCARIA to "la cuenta bancaria", Dato.VENTA to "la venta",
        )
    }
}

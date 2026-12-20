package com.erp_maya.agent.escritura

import com.erp_maya.agent.api.dto.AgentEvent
import com.erp_maya.agent.api.dto.TurnInput
import com.erp_maya.agent.context.domain.ExecutionContext
import com.erp_maya.agent.erp.client.ErpClient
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

        // El tope se revisa ya: mostrar una tarjeta que la compuerta va a rechazar solo hace perder el tiempo.
        val total = esc.total(limpios)
        if (esc.monto != null) {
            val grant = contexto.toolFor(esc.nombre)
                ?: return fallo("No tienes concedida esta operación.")
            val tope = grant.maxAmount
                ?: return fallo(
                    "Para esta operación no hay un tope configurado en la consola de Stackline, y sin tope TINO no la registra. " +
                        "Dile al usuario que la registre en pantalla o que pida configurar el tope.",
                )
            if (total > tope) {
                return fallo(
                    "${esc.titulo}: ${Escritura.quetzales(total)} supera el tope de " +
                        "${Escritura.quetzales(tope)} que tiene TINO para esto. Debe registrarlo el usuario en pantalla.",
                )
            }
        }

        val filas = try {
            filas(contexto.tenantId, conversationId, esc, limpios)
        } catch (e: ErpException) {
            return fallo(e.message ?: "El ERP no respondió.")
        }

        val pendiente = EscrituraPendiente(
            id = nuevoId(),
            tool = esc.nombre,
            argumentos = json.writeValueAsString(limpios),
            total = total,
            turno = turno,
            titulo = esc.titulo,
        )
        val detalle = filas.campos.associate { it.etiqueta to it.valor } +
            if (filas.lineas.isNotEmpty()) mapOf("Productos" to filas.lineas.joinToString("; ") { "${it.etiqueta} × ${it.valor}" }) else emptyMap()
        log.info("escritura propuesta tenant={} conversation={} tool={} id={}", contexto.tenantId, conversationId, esc.nombre, pendiente.id)
        return PropuestaEscritura(
            resultado = ToolResult.Ok(
                call.name,
                linkedMapOf(
                    "estado" to "esperando_confirmacion",
                    "operacion" to esc.titulo,
                    "detalle" to detalle,
                    "nota" to "NO está registrado. El usuario ve una tarjeta con estos datos y los botones Confirmar y " +
                        "Cancelar: pídele que la revise y pulse Confirmar. No digas que ya se hizo.",
                ),
            ),
            pendiente = pendiente,
            tarjeta = AgentEvent.Card(
                CARD,
                linkedMapOf(
                    "id" to pendiente.id,
                    "tool" to esc.nombre,
                    "title" to esc.titulo,
                    "status" to PENDIENTE,
                    "fields" to filas.campos.map { mapOf("label" to it.etiqueta, "value" to it.valor) },
                    "lines" to filas.lineas.map { mapOf("label" to it.etiqueta, "value" to it.valor) },
                    "total" to esc.monto?.let { Escritura.quetzales(total) },
                    "note" to esc.despues,
                ),
            ),
        )
    }

    /** Confirmar o Cancelar. No pasa por el modelo: la intencion ya es exacta. */
    open fun accion(contexto: ExecutionContext, conversationId: Long, estado: SessionState, input: TurnInput): AccionEscritura {
        val p = estado.escritura
        val id = input.payload?.get("id")?.toString()
        if (p == null || id == null || p.id != id) {
            return AccionEscritura(
                "Esa operación ya no está pendiente: se canceló, ya se hizo o la reemplazó otra. Pídemela de nuevo si hace falta.",
                p,
                listOfNotNull(id?.let { estadoTarjeta(it, VENCIDA) }),
            )
        }
        if (input.actionId == ACCION_CANCELAR) {
            log.info("escritura cancelada tenant={} conversation={} tool={} id={}", contexto.tenantId, conversationId, p.tool, p.id)
            return AccionEscritura("Listo, no registré nada.", null, listOf(estadoTarjeta(p.id, CANCELADA)))
        }

        val esc = Escrituras.porNombre[p.tool]
            ?: return AccionEscritura("Esa operación ya no existe.", null, listOf(estadoTarjeta(p.id, FALLIDA, "La operación ya no existe.")))
        return try {
            @Suppress("UNCHECKED_CAST")
            val guardados = json.readValue(p.argumentos, Map::class.java) as Map<String, Any?>
            val limpios = esc.limpiar(ToolCall(esc.nombre, guardados))
            val call = ToolCall(esc.nombre, limpios)
            // Pulsar Confirmar es la confirmacion explicita; lo demas lo sigue
            // exigiendo la compuerta: que siga concedida, que la tarjeta sea de
            // un turno anterior y que el monto quepa en el tope de ahora.
            val previo = PendingWrite(p.tool, p.total, p.turno, gate.hashDe(call))
            when (val v = gate.evaluate(contexto, call, WriteContext(estado.turn, previo, confirmed = true))) {
                is GateDecision.Escalate -> {
                    log.warn("escritura bloqueada tenant={} conversation={} tool={} motivo={}", contexto.tenantId, conversationId, p.tool, v.reason)
                    val motivo = motivo(v)
                    return AccionEscritura("No se registró: $motivo", null, listOf(estadoTarjeta(p.id, FALLIDA, motivo)))
                }
                GateDecision.Allow -> Unit
            }
            val crudo = erp.escribir(
                contexto.tenantId, conversationId, esc.metodo, esc.ruta, esc.cuerpo(limpios),
                herramienta = esc.nombre, idempotencyKey = "tino-${p.id}",
            ) ?: throw ErpException("El ERP no encontró la operación en ${esc.ruta}")
            val ref = referencia(crudo)
            log.info("escritura hecha tenant={} conversation={} tool={} id={} ref={}", contexto.tenantId, conversationId, p.tool, p.id, ref)
            val mensaje = esc.hecho + (ref?.let { " ($it)" } ?: "") + "." + (esc.despues?.let { " $it" } ?: "")
            AccionEscritura(mensaje, null, listOf(estadoTarjeta(p.id, HECHA, mensaje, ref)))
        } catch (e: ErpException) {
            // No se reintenta solo: el ERP no reconoce la llave de idempotencia
            // y repetir a ciegas podria registrarlo dos veces.
            val motivo = e.message ?: "El ERP no respondió."
            log.warn("escritura fallida tenant={} conversation={} tool={} id={}: {}", contexto.tenantId, conversationId, p.tool, p.id, motivo)
            AccionEscritura("No se registró: $motivo", null, listOf(estadoTarjeta(p.id, FALLIDA, motivo)))
        } catch (e: IllegalArgumentException) {
            val motivo = e.message ?: "Datos inválidos."
            AccionEscritura("No se registró: $motivo", null, listOf(estadoTarjeta(p.id, FALLIDA, motivo)))
        }
    }

    /** Como queda el boton en el historial. */
    fun describir(input: TurnInput): String = when (input.actionId) {
        ACCION_CONFIRMAR -> "[Panel] Confirmar la operación propuesta"
        ACCION_CANCELAR -> "[Panel] Cancelar la operación propuesta"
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

    private fun estadoTarjeta(id: String, estado: String, mensaje: String? = null, referencia: String? = null) =
        AgentEvent.Card(CARD, linkedMapOf("id" to id, "status" to estado, "message" to mensaje, "reference" to referencia))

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
        const val HECHA = "done"
        const val CANCELADA = "cancelled"
        const val FALLIDA = "failed"
        const val VENCIDA = "expired"

        const val ACCION_CONFIRMAR = "escritura_confirmar"
        const val ACCION_CANCELAR = "escritura_cancelar"
        val ACCIONES = setOf(ACCION_CONFIRMAR, ACCION_CANCELAR)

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

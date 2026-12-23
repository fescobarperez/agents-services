package com.erp_maya.agent.tools.service

import com.erp_maya.agent.context.domain.ExecutionContext
import com.erp_maya.agent.context.domain.ToolMode
import com.erp_maya.agent.tools.domain.PendingWrite
import com.erp_maya.agent.tools.domain.ToolCall
import jakarta.inject.Singleton
import java.math.BigDecimal
import java.security.MessageDigest

/** Veredicto de la compuerta. Solo [Allow] deja pasar. */
sealed interface GateDecision {
    data object Allow : GateDecision

    /** No se ejecuta y la conversacion pasa a una persona. */
    data class Escalate(val reason: Reason, val message: String) : GateDecision

    enum class Reason {
        NOT_GRANTED,
        NO_PREVIEW,
        PREVIEW_SAME_TURN,
        TOTAL_CHANGED,
        ARGS_CHANGED,
        NOT_CONFIRMED,
        OVER_LIMIT,
        NO_LIMIT_SET,
    }
}

/**
 * Lo que la compuerta necesita saber del turno para decidir.
 *
 * `confirmed` no lo interpreta la compuerta: se lo dan ya resuelto. Adivinar
 * un "si" a partir de texto libre es justo donde una compuerta de seguridad no
 * debe improvisar.
 */
data class WriteContext(
    val currentTurn: Int,
    val pending: PendingWrite?,
    val confirmed: Boolean,
    /**
     * Un superior aprobo en el ERP exactamente esta operacion (motor de
     * autorizaciones). Lo verifica quien llama contra la solicitud del ERP:
     * mismo monto, misma huella. Solo levanta el tope; lo demas se exige igual.
     */
    val authorized: Boolean = false,
)

/**
 * Compuerta obligatoria antes de cualquier herramienta de escritura.
 *
 * Son cuatro condiciones y se exigen TODAS. Cada una tapa una forma distinta
 * de emitir un documento que el cliente nunca acepto:
 *
 *  1. el agente tiene concedida la herramienta;
 *  2. hubo un preview, en un turno anterior, con el mismo monto y los mismos
 *     argumentos;
 *  3. el cliente confirmo de forma explicita;
 *  4. el monto cabe en el tope, y existe un tope.
 *
 * Es generica: cada escritura declara en el catalogo su previsualizacion y su
 * monto ([com.erp_maya.agent.tools.domain.WriteSpec]); el modo, la
 * autoaprobacion y el tope salen del permiso que se concedio en la consola.
 * Una herramienta que el catalogo declara de escritura pasa siempre por aqui,
 * aunque se haya concedido como lectura.
 *
 * Falla cerrado: ante cualquier duda escala en vez de ejecutar. Una emision de
 * mas cuesta una nota de credito y la confianza del cliente; un escalamiento
 * de mas cuesta un minuto de una persona.
 */
@Singleton
class WriteGate(private val catalogo: ToolCatalog = ToolCatalog()) {

    fun evaluate(contexto: ExecutionContext, call: ToolCall, turno: WriteContext): GateDecision {
        val grant = contexto.toolFor(call.name)
            ?: return escalar(GateDecision.Reason.NOT_GRANTED, "El agente no tiene concedida '${call.name}'")

        val definicion = catalogo.byName(call.name)
        // Las lecturas no pasan por aqui; si llegan, se dejan pasar sin mas.
        if (grant.mode != ToolMode.WRITE && definicion?.mode != ToolMode.WRITE) return GateDecision.Allow

        // Una escritura sin previsualizacion declarada no se puede proteger.
        val spec = definicion?.write
            ?: return escalar(GateDecision.Reason.NO_PREVIEW, "'${call.name}' no declara como se previsualiza")

        // 1. Tiene que haber un preview previo para esta misma herramienta.
        val pendiente = turno.pending
        val total = if (spec.amountInCall) {
            call.decimalArg(spec.amountKey)
                ?: return escalar(GateDecision.Reason.NO_PREVIEW, "La escritura no declara ${spec.amountKey}")
        } else {
            pendiente?.total
                ?: return escalar(GateDecision.Reason.NO_PREVIEW, "No se mostro la previsualizacion antes de registrar")
        }

        pendiente
            ?: return escalar(GateDecision.Reason.NO_PREVIEW, "No se mostro la previsualizacion antes de emitir")
        if (pendiente.tool != call.name) {
            return escalar(GateDecision.Reason.NO_PREVIEW, "La previsualizacion era de otra operacion")
        }

        // 2. En un turno ANTERIOR. Mostrar y emitir en el mismo turno no deja
        //    al cliente ninguna oportunidad real de decir que no.
        if (pendiente.previewTurn >= turno.currentTurn) {
            return escalar(
                GateDecision.Reason.PREVIEW_SAME_TURN,
                "La previsualizacion y la emision ocurren en el mismo turno",
            )
        }

        // 3. Con el mismo total y los mismos argumentos. Si algo cambio tras
        //    mostrarlo, lo confirmado ya no es lo que se va a emitir.
        if (pendiente.total.compareTo(total) != 0) {
            return escalar(
                GateDecision.Reason.TOTAL_CHANGED,
                "El total cambio despues de mostrarlo: ${pendiente.total} vs $total",
            )
        }
        if (pendiente.argsHash != hashDe(call)) {
            return escalar(GateDecision.Reason.ARGS_CHANGED, "Los datos cambiaron despues de la previsualizacion")
        }

        // 4. Confirmacion explicita.
        if (!turno.confirmed && !grant.autoApprove) {
            return escalar(GateDecision.Reason.NOT_CONFIRMED, "El cliente no confirmo la operacion")
        }

        // Lo que no mueve dinero no tiene monto que topar.
        if (spec.withoutAmount) return GateDecision.Allow

        // Sobre el tope, pero un superior lo autorizo en el ERP.
        if (turno.authorized) return GateDecision.Allow

        // 5. El monto cabe en el tope. Sin tope definido NO se ejecuta: que
        //    nadie lo haya configurado no es permiso ilimitado.
        val tope = (if (spec.companyLimit) contexto.limitFor(grant) else grant.maxAmount)
            ?: return escalar(
                GateDecision.Reason.NO_LIMIT_SET,
                "No hay tope configurado para '${call.name}' ni para la empresa",
            )
        if (total > tope) {
            return escalar(GateDecision.Reason.OVER_LIMIT, "El total $total supera el tope $tope")
        }

        return GateDecision.Allow
    }

    /**
     * Huella de los argumentos que definen la operacion, sin el monto —que se
     * compara aparte— para que el mensaje del rechazo pueda ser especifico.
     * Canonica: el orden de las claves y la forma de los numeros (2 o 2.0) no
     * cambian la operacion.
     */
    fun hashDe(call: ToolCall): String {
        val monto = catalogo.byName(call.name)?.write?.amountKey ?: "total"
        val normalizado = canonico(call.arguments.filterKeys { it != monto })
        val digest = MessageDigest.getInstance("SHA-256").digest(normalizado.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    private fun canonico(v: Any?): String = when (v) {
        null -> "null"
        is Map<*, *> -> v.entries.sortedBy { it.key.toString() }.joinToString(",", "{", "}") { "${it.key}=${canonico(it.value)}" }
        is Iterable<*> -> v.joinToString(",", "[", "]") { canonico(it) }
        is Number -> runCatching { BigDecimal(v.toString()).stripTrailingZeros().toPlainString() }.getOrElse { v.toString() }
        else -> v.toString()
    }

    /** Crea el pendiente que la compuerta exigira en el turno siguiente. */
    fun pendingFrom(tool: String, total: BigDecimal, turno: Int, call: ToolCall) =
        PendingWrite(tool = tool, total = total, previewTurn = turno, argsHash = hashDe(call))

    /**
     * El pendiente tras mostrar `equivalente` (la escritura tal como se
     * ejecutaria) con ese total. Volver a mostrar exactamente lo mismo —el
     * modelo suele hacerlo al oir el «si»— no borra que el usuario ya lo vio en
     * un turno anterior; si algo cambio, cuenta como nuevo y hay que mostrarlo
     * otra vez.
     */
    fun previsualizado(actual: PendingWrite?, equivalente: ToolCall, total: BigDecimal, turno: Int): PendingWrite {
        val nuevo = pendingFrom(equivalente.name, total, turno, equivalente)
        if (actual != null && actual.tool == nuevo.tool && actual.argsHash == nuevo.argsHash &&
            actual.total.compareTo(nuevo.total) == 0
        ) return actual
        return nuevo
    }

    private fun escalar(reason: GateDecision.Reason, mensaje: String) = GateDecision.Escalate(reason, mensaje)
}

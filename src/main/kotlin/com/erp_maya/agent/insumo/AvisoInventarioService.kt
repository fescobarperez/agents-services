package com.erp_maya.agent.insumo

import com.erp_maya.agent.channel.whatsapp.client.WhatsAppCloudClient
import com.erp_maya.agent.channel.whatsapp.service.WhatsAppOutbound
import com.erp_maya.agent.cita.CanalRepository
import com.erp_maya.agent.cita.CitaRules
import com.erp_maya.agent.cita.RecordatorioResponse
import com.erp_maya.agent.context.domain.AgentUnavailableException
import com.erp_maya.agent.context.domain.ExecutionContext
import com.erp_maya.agent.context.service.ExecutionContextResolver
import com.erp_maya.agent.conversation.service.ConversationService
import com.erp_maya.agent.playbook.domain.PlantillaAvisoInventario
import com.erp_maya.agent.playbook.service.PlaybookService
import com.fasterxml.jackson.annotation.JsonProperty
import io.micronaut.core.annotation.Nullable
import io.micronaut.http.HttpStatus
import io.micronaut.http.exceptions.HttpStatusException
import io.micronaut.serde.annotation.Serdeable
import jakarta.inject.Singleton
import org.slf4j.LoggerFactory
import java.time.Duration
import java.time.Instant

/**
 * POST /v1/notifications/inventory: el resumen diario de alertas de
 * inventario que el ERP manda a un usuario del personal (fase 4b).
 * `notification_id` es «inv-{empresa}-{usuario}-{dia}»: uno por dia.
 */
@Serdeable
data class AvisoInventarioRequest(
    @JsonProperty("notification_id") val notificationId: String,
    @JsonProperty("tenant_id") val tenantId: Long,
    val kind: String,
    val payload: AvisoInventarioPayload,
)

/** Armado por el ERP: textos en español y la fecha en hora de Guatemala. */
@Serdeable
data class AvisoInventarioPayload(
    val userId: Long,
    val userName: String,
    val phone: String,
    @Nullable val companyName: String? = null,
    val date: String,
    val summary: String,
    val details: List<String> = emptyList(),
    val total: Int = 0,
    @Nullable val link: String? = null,
)

/**
 * Entrega el resumen de alertas de inventario por el WhatsApp de la empresa.
 *
 * Igual que el recordatorio de cita: dentro de las 24 h desde el ultimo
 * mensaje de esa persona sale como texto; fuera, Meta solo acepta la
 * plantilla aprobada del playbook, y sin ella se contesta 409 para que el ERP
 * lo deje como fallido.
 *
 * Los textos salen del playbook del agente del personal del canal (si la
 * empresa le asigno uno) y el mensaje queda en el hilo: si la persona
 * contesta, TINO la reconoce por su numero y sabe de que se le hablo.
 */
@Singleton
open class AvisoInventarioService(
    private val canales: CanalRepository,
    private val resolver: ExecutionContextResolver,
    private val conversaciones: ConversationService,
    private val playbooks: PlaybookService,
    private val cliente: WhatsAppCloudClient,
) {

    open fun entregar(n: AvisoInventarioRequest): RecordatorioResponse {
        if (n.kind != KIND) {
            throw HttpStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "tipo de aviso desconocido: ${n.kind}")
        }
        val llave = "erp-aviso-inventario-${n.notificationId}"
        if (conversaciones.yaRegistrado(llave)) return RecordatorioResponse(true, "ya entregado")

        val p = n.payload
        val waId = CitaRules.waId(p.phone)
            ?: throw HttpStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "telefono invalido para WhatsApp")
        val cuenta = canales.whatsappDe(n.tenantId)
            ?: throw HttpStatusException(HttpStatus.CONFLICT, "la empresa ${n.tenantId} no tiene un WhatsApp conectado")
        val contexto = contexto(cuenta, n.tenantId)
        val conversacion = conversaciones.abrirConversacion(contexto, waId)
        val m = playbooks.para(contexto).mensajes.avisoInventario
        val texto = CitaRules.llenar(m.texto, valores(p))
        val phoneNumberId = cuenta.removePrefix(PREFIJO_CUENTA)

        val ultimo = conversaciones.destino(conversacion.id)?.lastInboundAt
        val dentroDeVentana = ultimo != null && ultimo.isAfter(Instant.now().minus(VENTANA))
        val via = if (dentroDeVentana) {
            cliente.send(phoneNumberId, waId, WhatsAppOutbound.Text(texto))
            "texto"
        } else {
            val plantilla = plantilla(m, p)
                ?: throw HttpStatusException(HttpStatus.CONFLICT, "fuera de la ventana de 24 h y sin plantilla aprobada")
            cliente.send(phoneNumberId, waId, plantilla)
            "plantilla"
        }
        conversaciones.registrarAviso(conversacion.id, llave, texto)
        log.info("aviso de inventario {} entregado al usuario {} ({})", n.notificationId, p.userId, via)
        return RecordatorioResponse(true, via = via)
    }

    /** El agente del personal del canal, si lo hay; si no, el de siempre (sus textos). */
    private fun contexto(cuenta: String, tenantId: Long): ExecutionContext = try {
        resolver.resolvePersonal(cuenta, tenantId).orElse(null) ?: resolver.resolve(cuenta, tenantId)
    } catch (e: AgentUnavailableException) {
        throw HttpStatusException(HttpStatus.CONFLICT, "sin agente para el WhatsApp de la empresa: ${e.reason}")
    }

    companion object {
        const val KIND = "aviso_inventario"
        private const val PREFIJO_CUENTA = "wa:"
        private val VENTANA: Duration = Duration.ofHours(24)
        private val log = LoggerFactory.getLogger(AvisoInventarioService::class.java)

        /** Los valores del texto: el detalle una alerta por linea; el enlace con su frase, si hay. */
        fun valores(p: AvisoInventarioPayload): Map<String, String?> = mapOf(
            "nombre" to CitaRules.primerNombre(p.userName),
            "clinica" to p.companyName,
            "fecha" to p.date,
            "resumen" to p.summary,
            "detalle" to p.details.joinToString("\n") { "• $it" },
            "enlace" to p.link?.let { "Revísalo en el ERP: $it\n\n" },
        )

        /**
         * La plantilla de Meta con sus variables en orden. Meta no acepta
         * saltos de linea en las variables: el detalle va separado por «; » y
         * el enlace solo, sin su frase.
         */
        fun plantilla(m: PlantillaAvisoInventario, p: AvisoInventarioPayload): WhatsAppOutbound.Template? {
            val t = m.plantilla ?: return null
            val v = valores(p) + mapOf("detalle" to p.details.joinToString("; "), "enlace" to p.link)
            return WhatsAppOutbound.Template(name = t.nombre, language = t.idioma, variables = t.variables.map { v[it].orEmpty() })
        }
    }
}

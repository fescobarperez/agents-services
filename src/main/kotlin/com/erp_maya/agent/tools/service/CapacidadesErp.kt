package com.erp_maya.agent.tools.service

import com.erp_maya.agent.erp.client.ErpClient
import com.erp_maya.agent.erp.client.ErpUserToken
import com.erp_maya.agent.erp.domain.ErpCapabilities
import com.erp_maya.agent.erp.domain.ErpException
import io.micronaut.context.annotation.Value
import jakarta.inject.Singleton
import org.slf4j.LoggerFactory
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * Lo que puede quien opera el turno según el ERP: sus permisos, los módulos
 * del plan y el modo en que se aplican (GET /api/auth/capabilities).
 *
 * Se pide con el mismo token con el que se va a operar: el del usuario (widget
 * del ERP, personal por WhatsApp) o el del asistente de la empresa (clientes).
 * Se guarda un rato por token, porque un turno consulta varias veces qué
 * herramientas hay y un cambio de rol tampoco se nota antes en el ERP: el
 * token lleva los permisos de cuando se emitió.
 *
 * Si el ERP no responde o es una versión sin este endpoint, devuelve null y no
 * se filtra: el ERP sigue negando con 403 lo que no corresponde.
 */
@Singleton
open class CapacidadesErp(
    private val erp: ErpClient,
    @param:Value("\${erp.capabilities-ttl-seconds:60}") private val vigenciaSegundos: Long,
) {
    private data class Guardada(val valor: ErpCapabilities?, val hasta: Instant)

    private val cache = ConcurrentHashMap<String, Guardada>()

    open fun actuales(tenantId: Long): ErpCapabilities? {
        val llave = llave(tenantId, ErpUserToken.get())
        val ahora = ahora()
        cache[llave]?.takeIf { it.hasta.isAfter(ahora) }?.let { return it.valor }
        val valor = try {
            erp.capabilities(tenantId)
        } catch (e: ErpException) {
            log.warn("no se pudieron leer las capacidades del ERP (empresa {}): {}", tenantId, e.message)
            null
        }
        if (cache.size >= MAXIMO) cache.entries.removeIf { !it.value.hasta.isAfter(ahora) }
        val dura = if (valor == null) Duration.ofSeconds(REINTENTO_SEGUNDOS) else Duration.ofSeconds(vigenciaSegundos)
        cache[llave] = Guardada(valor, ahora.plus(dura))
        return valor
    }

    protected open fun ahora(): Instant = Instant.now()

    companion object {
        private val log = LoggerFactory.getLogger(CapacidadesErp::class.java)
        /** Tras un fallo se vuelve a intentar pronto, sin pedirlo en cada herramienta. */
        const val REINTENTO_SEGUNDOS = 10L
        private const val MAXIMO = 500

        /** Por token, sin guardar el token: su huella. Sin usuario, el asistente de la empresa. */
        internal fun llave(tenantId: Long, token: String?): String {
            if (token.isNullOrBlank()) return "asistente:$tenantId"
            val huella = MessageDigest.getInstance("SHA-256").digest(token.toByteArray())
                .joinToString("") { "%02x".format(it) }
            return "$tenantId:$huella"
        }
    }
}

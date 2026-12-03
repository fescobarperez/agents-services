package com.erp_maya.agent.erp.client

import io.micronaut.core.annotation.Nullable
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpStatus
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.serde.annotation.Serdeable
import jakarta.inject.Singleton
import org.slf4j.LoggerFactory
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/** Cuerpo de POST /api/internal/staff-token del ERP. */
@Serdeable
data class StaffTokenRequest(val companyId: Long, val phone: String)

/** Respuesta del ERP: token corto del usuario reconocido y quien es. */
@Serdeable
data class StaffTokenResponse(
    val token: String,
    val expiresIn: Long,
    val userId: Long,
    val name: String,
    @Nullable val roleName: String? = null,
)

/** Alguien del personal de la empresa que escribe por WhatsApp, con su token del ERP. */
data class Personal(
    val userId: Long,
    val nombre: String,
    @Nullable val rol: String?,
    val token: String,
    /** Segundos de vigencia del token. */
    val vigencia: Long = 900,
)

/**
 * ¿Quien escribe al WhatsApp de la empresa es del personal? (fase 4b).
 *
 * Se le pregunta al ERP con la llave de servicio. Si el numero es de un
 * usuario que acepto que TINO lo atienda por WhatsApp, el ERP devuelve un
 * token corto DE ESE USUARIO: con el, las herramientas consultan el ERP con
 * sus permisos, igual que en el widget. Si no, o si el ERP no contesta, se
 * atiende como cliente: falla cerrado hacia lo de siempre.
 *
 * Se recuerda un rato para no preguntar en cada mensaje: el «si» hasta poco
 * antes de que venza el token; el «no» unos minutos.
 */
@Singleton
open class ErpStaffService(
    private val config: ErpConfiguration,
    private val clientProvider: ErpHttpClientProvider,
) {

    private data class Recuerdo(val personal: Personal?, val vence: Instant)

    private val cache = ConcurrentHashMap<String, Recuerdo>()

    open fun identificar(tenantId: Long, telefono: String): Personal? {
        val digitos = telefono.filter(Char::isDigit)
        if (digitos.length < 8 || !config.hasServiceKey()) return null
        val llave = "$tenantId:$digitos"
        cache[llave]?.let { if (ahora().isBefore(it.vence)) return it.personal }

        val personal = try {
            solicitar(tenantId, digitos)
        } catch (e: HttpClientResponseException) {
            if (e.status != HttpStatus.NOT_FOUND) {
                log.warn("el ERP no pudo decir si {} es personal de la empresa {}: {}", "***", tenantId, e.status.code)
                return null
            }
            null
        } catch (e: Exception) {
            log.warn("el ERP no pudo decir si el numero es personal de la empresa {}: {}", tenantId, e.javaClass.simpleName)
            return null
        }
        val vence = if (personal == null) ahora().plusSeconds(NO_SEGUNDOS)
        else ahora().plusSeconds((personal.vigencia - MARGEN_SEGUNDOS).coerceAtLeast(30))
        cache[llave] = Recuerdo(personal, vence)
        return personal
    }

    /** Lo olvida (p. ej. si el ERP rechazo su token): la proxima vez se pregunta de nuevo. */
    open fun olvidar(tenantId: Long, telefono: String) {
        cache.remove("$tenantId:${telefono.filter(Char::isDigit)}")
    }

    protected open fun ahora(): Instant = Instant.now()

    protected open fun solicitar(tenantId: Long, digitos: String): Personal {
        val r = clientProvider.client().toBlocking().retrieve(
            HttpRequest.POST("${config.baseUrl.trimEnd('/')}$RUTA", StaffTokenRequest(tenantId, digitos))
                .header(ErpTokenService.CABECERA_LLAVE, config.serviceKey!!),
            StaffTokenResponse::class.java,
        )
        return Personal(r.userId, r.name, r.roleName, r.token, r.expiresIn)
    }

    companion object {
        const val RUTA = "/api/internal/staff-token"
        const val NO_SEGUNDOS = 600L
        const val MARGEN_SEGUNDOS = 60L
        private val log = LoggerFactory.getLogger(ErpStaffService::class.java)
    }
}

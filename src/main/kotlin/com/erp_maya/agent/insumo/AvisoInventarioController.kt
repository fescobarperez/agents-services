package com.erp_maya.agent.insumo

import com.erp_maya.agent.api.security.ApiKeyAuthenticator
import com.erp_maya.agent.cita.RecordatorioResponse
import io.micronaut.http.HttpStatus
import io.micronaut.http.MediaType
import io.micronaut.http.annotation.Body
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Header
import io.micronaut.http.annotation.Post
import io.micronaut.http.exceptions.HttpStatusException
import io.micronaut.scheduling.TaskExecutors
import io.micronaut.scheduling.annotation.ExecuteOn

/** Avisos de inventario que manda el ERP (fase 4b): el resumen diario al personal. */
@Controller("/v1/notifications")
open class AvisoInventarioController(
    private val authenticator: ApiKeyAuthenticator,
    private val service: AvisoInventarioService,
) {

    @Post("/inventory", consumes = [MediaType.APPLICATION_JSON], produces = [MediaType.APPLICATION_JSON])
    // Habla con Meta y con la base con clientes bloqueantes.
    @ExecuteOn(TaskExecutors.BLOCKING)
    open fun inventory(
        @Header("X-Api-Key") apiKey: String?,
        @Body request: AvisoInventarioRequest,
    ): RecordatorioResponse {
        val caller = authenticator.authenticate(apiKey)
            ?: throw HttpStatusException(HttpStatus.UNAUTHORIZED, "Credencial invalida o ausente")
        if (!caller.allows(SCOPE)) {
            throw HttpStatusException(HttpStatus.FORBIDDEN, "El cliente ${caller.clientId} no puede enviar avisos")
        }
        return service.entregar(request)
    }

    private companion object {
        const val SCOPE = "notificaciones.write"
    }
}

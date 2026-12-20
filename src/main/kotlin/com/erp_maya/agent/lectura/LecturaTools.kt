package com.erp_maya.agent.lectura

import com.erp_maya.agent.erp.client.ErpClient
import com.erp_maya.agent.erp.domain.ErpException
import com.erp_maya.agent.tools.domain.ToolCall
import io.micronaut.serde.ObjectMapper
import jakarta.inject.Singleton

/**
 * Ejecuta las lecturas de [Lecturas]: arma la ruta y la consulta con los
 * argumentos del modelo, pide el JSON al ERP con el token de quien opera y
 * se lo entrega recortado ([RecorteLectura]).
 *
 * Aqui solo se sabe ejecutarlas. Quien las tiene concedidas se decide en la
 * consola, y lo que el token puede leer lo decide el ERP: si responde 403, el
 * mensaje claro llega al modelo como cualquier otro error de herramienta.
 */
@Singleton
open class LecturaTools(
    private val erp: ErpClient,
    private val json: ObjectMapper,
) {

    open fun ejecutar(tenantId: Long, conversationId: Long, call: ToolCall): Any? {
        val lectura = Lecturas.porNombre(call.name)
            ?: throw ErpException("La herramienta '${call.name}' no es una lectura")
        val crudo = erp.leer(tenantId, conversationId, lectura.rutaPara(call), lectura.consultaPara(call))
            ?: return NO_EXISTE
        return RecorteLectura.recortar(interpretar(crudo), lectura.lista, lectura.limite(call), lectura.recientesPor)
    }

    /** El JSON del ERP como mapas y listas, que es lo que sabe recortar. */
    private fun interpretar(crudo: String): Any? {
        val texto = crudo.trim()
        if (texto.isEmpty()) return null
        return try {
            when (texto.first()) {
                '{' -> json.readValue(texto, Map::class.java)
                // Serde no lee una lista sin tipo en la raiz, pero si dentro de un objeto.
                '[' -> (json.readValue("{\"v\":$texto}", Map::class.java) as Map<*, *>)["v"]
                else -> texto
            }
        } catch (e: Exception) {
            throw ErpException("La respuesta del ERP no se pudo leer: ${e.message.orEmpty().take(200)}", e)
        }
    }

    private companion object {
        val NO_EXISTE = mapOf("encontrado" to false, "nota" to "El ERP no tiene ese registro. Revisa el id con la lista correspondiente.")
    }
}

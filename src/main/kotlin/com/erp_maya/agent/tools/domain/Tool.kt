package com.erp_maya.agent.tools.domain

import com.erp_maya.agent.context.domain.ToolMode
import io.micronaut.core.annotation.Nullable
import io.micronaut.serde.annotation.Serdeable
import java.math.BigDecimal

/**
 * Una herramienta tal como la ve el modelo.
 *
 * Es la capa de abstraccion MCP: el esquema vive aqui y maya-erp-services
 * queda detras. El agente nunca ve una URL del ERP ni un nombre de endpoint,
 * solo `productos.search` y sus parametros.
 */
@Serdeable
data class ToolDefinition(
    val name: String,
    val mode: ToolMode,
    val description: String,
    val parameters: List<ToolParameter> = emptyList(),
    /** Solo en las de escritura: como se previsualiza y que monto la mide (ver [WriteSpec]). */
    @Nullable val write: WriteSpec? = null,
    /** Lo que el ERP le exige a quien la usa (ver [ToolRequirement]); null = nada. */
    @Nullable val requires: ToolRequirement? = null,
)

/**
 * Lo que el ERP le pide a quien usa una herramienta: el modulo del plan (si
 * sus rutas lo exigen) y los permisos del rol que bastan, cualquiera de la
 * lista. Es el espejo de las reglas del ERP (`ModuleCatalog` y
 * `PermissionCatalog`): sirve para no ofrecerle al modelo lo que el ERP
 * negaria. Si alguna vez no coinciden, manda el ERP, que responde 403 con un
 * mensaje claro.
 */
@Serdeable
data class ToolRequirement(
    @Nullable val module: String? = null,
    val anyOf: List<String> = emptyList(),
)

/**
 * Como se protege una herramienta de escritura en la compuerta (`WriteGate`).
 *
 * Cada escritura declara su previsualizacion y el monto que la mide. Asi la
 * misma compuerta sirve para cualquier escritura sin casos especiales: hubo
 * una previsualizacion en un turno anterior con los mismos argumentos, el
 * usuario confirmo (o el permiso se autoaprueba) y el monto cabe en el tope
 * que se configuro en la consola.
 */
@Serdeable
data class WriteSpec(
    /** La herramienta de lectura que la previsualiza; su resultado trae el monto en `amountKey`. */
    val previewTool: String,
    /** Donde viene el monto: en el resultado del preview y, si `amountInCall`, tambien en la llamada. */
    val amountKey: String,
    /** La llamada repite el monto que se mostro (cotizaciones: `total`) y debe coincidir. */
    val amountInCall: Boolean = false,
    /** Ademas del tope del permiso aplica el tope de cotizacion de la empresa. */
    val companyLimit: Boolean = false,
    /**
     * No mueve dinero (un ajuste de inventario, un traslado): no hay monto que
     * comparar con un tope. Lo demas de la compuerta se exige igual.
     */
    val withoutAmount: Boolean = false,
)

@Serdeable
data class ToolParameter(
    val name: String,
    val type: String,
    val required: Boolean,
    val description: String,
)

/** Una invocacion concreta pedida por el modelo. */
data class ToolCall(
    val name: String,
    val arguments: Map<String, Any?>,
) {
    fun longArg(clave: String): Long? = when (val v = arguments[clave]) {
        is Number -> v.toLong()
        is String -> v.toLongOrNull()
        else -> null
    }

    fun stringArg(clave: String): String? = arguments[clave]?.toString()?.takeIf { it.isNotBlank() }

    fun decimalArg(clave: String): BigDecimal? = when (val v = arguments[clave]) {
        is BigDecimal -> v
        is Number -> BigDecimal(v.toString())
        is String -> v.toBigDecimalOrNull()
            ?: NUMERO.find(v)?.value?.replace(',', '.')?.toBigDecimalOrNull()
        else -> null
    }

    private companion object {
        /** El primer numero de un texto como "25 unidades" o "2,5 m". */
        val NUMERO = Regex("\\d+([.,]\\d+)?")
    }
}

sealed interface ToolResult {
    /**
     * @param vistaPrevia la escritura que equivale a lo que este resultado le
     * mostro al usuario, si es una previsualizacion. Hace falta cuando lo que se
     * escribe vive en el estado de la conversacion (un borrador) y no en los
     * argumentos de la llamada: la compuerta compara contra esta llamada. Sin
     * ella vale la regla de siempre (`WriteSpec.previewTool` con los mismos
     * argumentos).
     */
    data class Ok(val name: String, val data: Any?, val vistaPrevia: ToolCall? = null) : ToolResult
    data class Failed(val name: String, val message: String) : ToolResult
    /** No se ejecuto y hay que pasarle la conversacion a una persona. */
    data class Escalate(val name: String, val reason: String, val message: String) : ToolResult
}

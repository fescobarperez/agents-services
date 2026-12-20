package com.erp_maya.agent.erp.domain

import com.erp_maya.agent.tools.domain.ToolRequirement
import io.micronaut.core.annotation.Nullable
import io.micronaut.serde.annotation.Serdeable

/**
 * GET /api/auth/capabilities del ERP: lo que puede quien opera el turno (el
 * usuario del ERP, el personal por WhatsApp o el asistente con clientes).
 *
 * @param permissions ya expandidos al formato "clave|acción"; con todos, viene
 * la lista completa y `allPermissions`.
 * @param modules los módulos del plan de la empresa.
 * @param permissionsMode audit: el ERP solo anota lo que el rol no permite;
 * enforce: lo niega.
 */
@Serdeable
data class ErpCapabilities(
    @Nullable val userId: Long? = null,
    @Nullable val roleName: String? = null,
    val kind: String = "user",
    val allPermissions: Boolean = false,
    val permissions: List<String> = emptyList(),
    val modules: List<String> = emptyList(),
    val permissionsMode: String = "audit",
) {
    /** El asistente con clientes (token de servicio), no una persona de la empresa. */
    fun esAsistente(): Boolean = kind == KIND_ASISTENTE

    /** El plan incluye el módulo (el ERP siempre lo exige). */
    fun tieneModulo(r: ToolRequirement?): Boolean = r?.module == null || r.module in modules

    fun tienePermiso(r: ToolRequirement?): Boolean =
        r == null || r.anyOf.isEmpty() || allPermissions || r.anyOf.any { it in permissions }

    /**
     * Si el ERP la dejaría pasar. Los permisos solo cuentan en «aplicar»: en
     * «auditar» el ERP la deja pasar y la anota, y TINO no se adelanta.
     */
    fun permite(r: ToolRequirement?): Boolean =
        tieneModulo(r) && (!permissionsMode.equals(MODO_APLICAR, ignoreCase = true) || tienePermiso(r))

    companion object {
        const val KIND_ASISTENTE = "service"
        const val MODO_APLICAR = "enforce"
    }
}

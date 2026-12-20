package com.erp_maya.agent.admin

/**
 * Validación de las herramientas que un canal no ofrece (consola), sin base de
 * datos. Solo nombres que el código sabe ejecutar o comodines `prefijo.*` que
 * cubran alguno: una exclusión mal escrita no excluiría nada y nadie lo notaría.
 */
object ChannelToolRules {

    const val MAXIMO = 100
    val AUDIENCIAS = setOf(TenantAdminRepository.AUDIENCIA_CLIENTE, TenantAdminRepository.AUDIENCIA_PERSONAL)

    /** La lista en forma canónica (sin repetidos, ordenada), o anota el error en `f`. */
    fun normalizar(crudo: Any?, conocidas: Collection<String>, f: MutableMap<String, String>): List<String> {
        if (crudo == null) return emptyList()
        if (crudo !is List<*>) {
            f["tools"] = "Debe ser una lista de herramientas"
            return emptyList()
        }
        val nombres = crudo.mapNotNull { it?.toString()?.trim()?.takeIf { n -> n.isNotEmpty() } }.distinct().sorted()
        if (nombres.size > MAXIMO) {
            f["tools"] = "Como máximo $MAXIMO herramientas"
            return emptyList()
        }
        val desconocidas = nombres.filterNot { existe(it, conocidas) }
        if (desconocidas.isNotEmpty()) {
            f["tools"] = "No existe: ${desconocidas.joinToString(", ")}"
            return emptyList()
        }
        return nombres
    }

    fun audiencia(cruda: Any?, f: MutableMap<String, String>): String {
        val a = cruda?.toString()?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: TenantAdminRepository.AUDIENCIA_CLIENTE
        if (a !in AUDIENCIAS) f["audience"] = "Debe ser ${AUDIENCIAS.joinToString(" o ")}"
        return a
    }

    private fun existe(nombre: String, conocidas: Collection<String>): Boolean =
        if (nombre.endsWith(".*")) conocidas.any { it.startsWith(nombre.dropLast(1)) } else nombre in conocidas
}

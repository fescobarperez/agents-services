package com.erp_maya.agent.personal

import com.erp_maya.agent.context.domain.ExecutionContext
import com.erp_maya.agent.erp.client.Personal
import com.erp_maya.agent.prompt.service.ContextoDeCanal
import jakarta.inject.Singleton

/**
 * Quien del personal escribe en el turno en curso (fase 4b): lo pone
 * AgentTurnService mientras atiende a alguien que el ERP reconocio por su
 * numero, y lo quita al terminar. Vive en el hilo del turno, como el token
 * del usuario del ERP.
 */
object PersonalActual {
    private val actual = ThreadLocal<Personal?>()

    fun get(): Personal? = actual.get()

    fun <T> con(personal: Personal, bloque: () -> T): T {
        actual.set(personal)
        try {
            return bloque()
        } finally {
            actual.remove()
        }
    }
}

/**
 * Le dice al modelo con quien habla cuando escribe alguien del personal: su
 * nombre y su rol. Asi no lo trata como cliente ni le pide sus datos. Lo que
 * puede consultar lo deciden sus permisos en el ERP, no este texto.
 */
@Singleton
class PersonalContexto : ContextoDeCanal {
    override fun para(contexto: ExecutionContext, conversationId: Long): String? {
        val p = PersonalActual.get() ?: return null
        return "Quien escribe es ${p.nombre}" + (p.rol?.let { " ($it)" } ?: "") +
            ", del personal de la empresa, por WhatsApp. No es un cliente: atiendelo como colega. " +
            "Las herramientas consultan el ERP con sus permisos; si algo no lo deja ver, diselo."
    }
}

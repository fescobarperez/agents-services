package com.erp_maya.agent.insumo

import com.erp_maya.agent.cita.CitaRules
import com.erp_maya.agent.playbook.domain.PlantillaAvisoInventario
import com.erp_maya.agent.playbook.domain.PlantillaMeta
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** El resumen de alertas de inventario por WhatsApp: el texto y la plantilla de Meta. */
class AvisoInventarioServiceTest {

    private val payload = AvisoInventarioPayload(
        userId = 7, userName = "Ana María López", phone = "5555-1234", companyName = "Clínica Sonrisas",
        date = "martes 1 de diciembre", summary = "2 lotes vencidos y 1 insumo bajo el mínimo",
        details = listOf("Vacuna (lote A1): venció hace 5 días · Central · Bodega", "Guantes: quedan 1 (mínimo 10) · Central · Consultorio 1"),
        total = 3, link = "https://erp.ejemplo.gt/inventory?tab=alertas",
    )

    @Test
    fun `el texto por defecto saluda, resume, detalla y enlaza`() {
        val texto = CitaRules.llenar(PlantillaAvisoInventario().texto, AvisoInventarioService.valores(payload))
        assertTrue(texto.startsWith("Hola Ana, este es el resumen de inventario de Clínica Sonrisas para hoy, martes 1 de diciembre: " +
            "2 lotes vencidos y 1 insumo bajo el mínimo."))
        assertTrue(texto.contains("• Vacuna (lote A1): venció hace 5 días · Central · Bodega\n• Guantes"))
        assertTrue(texto.contains("Revísalo en el ERP: https://erp.ejemplo.gt/inventory?tab=alertas"))
        assertTrue(texto.endsWith("pregúntame aquí por las existencias, los lotes o qué reponer."))
    }

    @Test
    fun `sin enlace configurado no queda la frase colgando`() {
        val texto = CitaRules.llenar(PlantillaAvisoInventario().texto, AvisoInventarioService.valores(payload.copy(link = null)))
        assertFalse(texto.contains("Revísalo"))
        assertFalse(texto.contains("{enlace}"))
    }

    @Test
    fun `sin plantilla aprobada no hay como escribir fuera de la ventana`() {
        assertNull(AvisoInventarioService.plantilla(PlantillaAvisoInventario(), payload))
    }

    @Test
    fun `la plantilla lleva sus variables en orden y sin saltos de linea`() {
        val m = PlantillaAvisoInventario(plantilla = PlantillaMeta("aviso_inventario", "es",
            listOf("nombre", "clinica", "resumen", "detalle", "enlace"), botones = false))
        val t = AvisoInventarioService.plantilla(m, payload)!!
        assertEquals("aviso_inventario", t.name)
        assertEquals(listOf("Ana", "Clínica Sonrisas", "2 lotes vencidos y 1 insumo bajo el mínimo",
            "Vacuna (lote A1): venció hace 5 días · Central · Bodega; Guantes: quedan 1 (mínimo 10) · Central · Consultorio 1",
            "https://erp.ejemplo.gt/inventory?tab=alertas"), t.variables)
        assertTrue(t.variables.none { it.contains('\n') })
        assertEquals(emptyList<String>(), t.respuestas)
    }
}

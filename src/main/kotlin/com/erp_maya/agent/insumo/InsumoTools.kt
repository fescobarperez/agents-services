package com.erp_maya.agent.insumo

import com.erp_maya.agent.cita.CitaRules
import com.erp_maya.agent.erp.client.ErpClient
import com.erp_maya.agent.erp.domain.ErpException
import com.erp_maya.agent.erp.domain.ErpForbiddenException
import com.erp_maya.agent.tools.domain.ToolCall
import jakarta.inject.Singleton
import java.time.LocalDate

/**
 * Las herramientas `insumos.*`: consultas de inventario para el personal de
 * la clinica (existencias por lote, por vencer, trazabilidad de un lote y que
 * reponer). Solo leen.
 *
 * Como toda herramienta de TINO, aqui solo se saben ejecutar: que agente las
 * usa, en que canal y con que controles se concede en la consola. Lo que el
 * token puede ver lo decide el ERP (los pacientes de un lote piden
 * `clinical_record`); si no lo entrega, se dice y no se inventa.
 */
@Singleton
open class InsumoTools(private val erp: ErpClient) {

    /** Hoy en la clinica; se puede fijar en las pruebas. */
    protected open fun hoy(): LocalDate = LocalDate.now(CitaRules.GUATEMALA)

    open fun ejecutar(tenantId: Long, conversationId: Long, call: ToolCall): Any = when (call.name) {
        STOCK -> stock(tenantId, conversationId, call)
        POR_VENCER -> porVencer(tenantId, conversationId, call)
        TRAZABILIDAD -> trazabilidad(tenantId, conversationId, call)
        SUGERIR_COMPRA -> sugerirCompra(tenantId, conversationId, call)
        CONSUMO_PREVIEW -> InsumoRules.preview(
            erp.suppliesPreview(tenantId, conversationId, cita(tenantId, conversationId, call), insumos(call)), CitaRules.GUATEMALA,
        )
        CONSUMO -> InsumoRules.hecho(
            erp.suppliesAdd(tenantId, conversationId, cita(tenantId, conversationId, call), insumos(call)),
        )
        else -> throw ErpException("La herramienta '${call.name}' no tiene implementacion")
    }

    private fun stock(t: Long, c: Long, call: ToolCall): InsumoStock {
        val productId = call.longArg("productId")
        if (productId != null) {
            val lineas = erp.stockLines(t, c, productId)
            val nombre = lineas.firstOrNull()?.productName
                ?: erp.getProduct(t, c, productId)?.name
                ?: throw ErpException("No hay un producto con id $productId")
            return InsumoStock(hoy().toString(), listOf(InsumoRules.existencia(productId, nombre, null, lineas, hoy())))
        }
        val query = call.stringArg("query")?.trim()
        if (query.isNullOrEmpty()) throw ErpException("Indica el insumo: su nombre o SKU (query) o su productId")
        val encontrados = erp.searchProducts(t, c, query, InsumoRules.MAX_PRODUCTOS + 3)
            .filter { it.madeToOrder != true }
            .take(InsumoRules.MAX_PRODUCTOS)
        if (encontrados.isEmpty()) {
            return InsumoStock(hoy().toString(), emptyList(), "No hay productos que coincidan con «$query». Prueba con otra palabra o con el SKU.")
        }
        return InsumoStock(hoy().toString(), encontrados.map { p -> InsumoRules.existencia(p.id, p.name, p.sku, erp.stockLines(t, c, p.id), hoy()) })
    }

    private fun porVencer(t: Long, c: Long, call: ToolCall): LotesPorVencer {
        val query = call.stringArg("query")?.trim()?.takeIf { it.isNotEmpty() }
        val dias = InsumoRules.dias(call.longArg("dias"))
        return if (dias == null) {
            InsumoRules.desdeAlertas(erp.stockAlerts(t, c), query, hoy())
        } else {
            InsumoRules.desdeLotes(erp.lotsExpiring(t, c, dias, query), dias, hoy())
        }
    }

    private fun trazabilidad(t: Long, c: Long, call: ToolCall): Trazabilidad {
        val codigo = call.stringArg("lote")?.trim()
        if (codigo.isNullOrEmpty()) throw ErpException("Indica el codigo del lote")
        val lotes = erp.findLots(t, c, codigo, call.longArg("productId"))
        if (lotes.isEmpty()) throw ErpException("No hay un lote con el codigo «$codigo». Revisa el codigo en la caja o el frasco.")
        return Trazabilidad(hoy().toString(), lotes.take(InsumoRules.MAX_LOTES).map { lote ->
            val movimientos = erp.lotMovements(t, c, lote.lotId)
            val (pacientes, nota) = try {
                erp.lotPatients(t, c, lote.lotId) to null
            } catch (e: ErpForbiddenException) {
                null to InsumoRules.SIN_PERMISO_PACIENTES
            }
            InsumoRules.traza(lote, movimientos, pacientes, nota)
        })
    }

    private fun sugerirCompra(t: Long, c: Long, call: ToolCall): SugerenciaCompra {
        val dias = InsumoRules.dias(call.longArg("dias"))
        val filas = erp.reorderSuggestions(t, c, dias)
        return InsumoRules.sugerencia(filas, filas.firstOrNull()?.days ?: dias ?: DIAS_CONSUMO, call.stringArg("query"))
    }

    private fun insumos(call: ToolCall) = InsumoRules.items(call.arguments["insumos"]).also {
        if (it.isEmpty()) throw ErpException("Indica los insumos: una lista con productId y cantidad (los productId salen de insumos.stock)")
    }

    /**
     * La cita: la que se indica o, por el nombre del paciente, su unica cita
     * atendida de hoy. Si hay varias, se listan para que el usuario elija.
     */
    private fun cita(t: Long, c: Long, call: ToolCall): Long {
        call.longArg("citaId")?.let { return it }
        val paciente = call.stringArg("paciente")?.trim()
            ?: throw ErpException("Indica la cita: su citaId o el nombre del paciente")
        val dia = hoy()
        val desde = dia.atStartOfDay(CitaRules.GUATEMALA).toInstant().toString()
        val hasta = dia.plusDays(1).atStartOfDay(CitaRules.GUATEMALA).toInstant().toString()
        val candidatas = erp.saludAppointments(t, c, null, desde, hasta)
            .filter { it.status in InsumoRules.ATENDIDAS && InsumoRules.coincideNombre(it.patientName, paciente) }
        return when (candidatas.size) {
            0 -> throw ErpException("No hay una cita atendida hoy de «$paciente». Revisa el nombre o usa el citaId.")
            1 -> candidatas.single().id
            else -> throw ErpException(
                "Hay ${candidatas.size} citas de hoy que coinciden con «$paciente»: " +
                    candidatas.joinToString("; ") { "citaId ${it.id} (${InsumoRules.hora(it.startsAt, CitaRules.GUATEMALA) ?: "?"}, ${it.patientName}, ${it.typeName})" } +
                    ". Pregunta cual y usa su citaId.",
            )
        }
    }

    companion object {
        const val PREFIJO = "insumos."
        const val STOCK = "insumos.stock"
        const val POR_VENCER = "insumos.por_vencer"
        const val TRAZABILIDAD = "insumos.trazabilidad"
        const val SUGERIR_COMPRA = "insumos.sugerir_compra"
        const val CONSUMO_PREVIEW = "insumos.consumo_preview"
        const val CONSUMO = "insumos.consumo"

        /** Ventana de consumo cuando el ERP no dice otra (la suya por defecto). */
        private const val DIAS_CONSUMO = 30
    }
}

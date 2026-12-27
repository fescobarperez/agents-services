package com.erp_maya.agent.insumo

import com.erp_maya.agent.erp.client.ErpClient
import com.erp_maya.agent.erp.domain.CompanyInfo
import com.erp_maya.agent.erp.domain.CustomerSummary
import com.erp_maya.agent.erp.domain.ErpBatchItem
import com.erp_maya.agent.erp.domain.ErpBatchPreview
import com.erp_maya.agent.erp.domain.ErpException
import com.erp_maya.agent.erp.domain.ErpForbiddenException
import com.erp_maya.agent.erp.domain.ErpLotBalance
import com.erp_maya.agent.erp.domain.ErpLotInfo
import com.erp_maya.agent.erp.domain.ErpLotMovement
import com.erp_maya.agent.erp.domain.ErpLotPatient
import com.erp_maya.agent.erp.domain.ErpPreviewItem
import com.erp_maya.agent.erp.domain.ErpPreviewLot
import com.erp_maya.agent.erp.domain.ErpReorderRow
import com.erp_maya.agent.erp.domain.ErpStockAlert
import com.erp_maya.agent.erp.domain.ErpStockLine
import com.erp_maya.agent.erp.domain.ErpSuppliesList
import com.erp_maya.agent.erp.domain.ErpSuppliesListItem
import com.erp_maya.agent.erp.domain.SaludAppointment
import com.erp_maya.agent.erp.domain.IssuedQuote
import com.erp_maya.agent.erp.domain.ProductSummary
import com.erp_maya.agent.erp.domain.QuoteLineRequest
import com.erp_maya.agent.erp.domain.QuotePreview
import com.erp_maya.agent.erp.domain.StockInfo
import com.erp_maya.agent.tools.domain.ToolCall
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/** Las herramientas insumos.* contra un ERP de mentira: que piden, que devuelven y que no inventan. */
class InsumoToolsTest {

    private fun q(v: String) = BigDecimal(v)

    /** ERP de mentira: solo lo que usan las herramientas de insumos. */
    private open class ErpFalso : ErpClient {
        var pacientesProhibidos = false
        var diasPedidos: Int? = -1
        var consultaLotes: String? = null

        override fun searchProducts(tenantId: Long, conversationId: Long, query: String, limit: Int) = listOf(
            ProductSummary(5, "JER-5", "Jeringa 5 ml"),
            ProductSummary(9, "PER-1", "Pergola", madeToOrder = true),
        )

        override fun stockLines(tenantId: Long, conversationId: Long, productId: Long) = listOf(
            ErpStockLine(5, "JER-5", "Jeringa 5 ml", "Central", "Consultorio 1", BigDecimal("10"), BigDecimal("10"), "L2", "2027-05-01"),
            ErpStockLine(5, "JER-5", "Jeringa 5 ml", "Central", null, BigDecimal("4"), BigDecimal.ZERO, "L1", "2026-11-01", expired = true),
            ErpStockLine(5, "JER-5", "Jeringa 5 ml", "Central", null, BigDecimal("3"), BigDecimal.ZERO, "L3", "2027-01-01", lotStatus = "cuarentena"),
            ErpStockLine(5, "JER-5", "Jeringa 5 ml", "Norte", null, BigDecimal.ZERO, BigDecimal.ZERO, "L4", "2027-02-01"),
        )

        override fun stockAlerts(tenantId: Long, conversationId: Long) = listOf(
            ErpStockAlert("below_min", 5, "JER-5", "Jeringa 5 ml", quantity = BigDecimal("2")),
            ErpStockAlert("attention", 7, "VAC-1", "Vacuna influenza", lotCode = "V9", expiry = "2027-02-01", daysLeft = 60, quantity = BigDecimal("6")),
            ErpStockAlert("expired", 5, "JER-5", "Jeringa 5 ml", branchName = "Central", lotCode = "L1", expiry = "2026-11-01", daysLeft = -30, quantity = BigDecimal("4")),
        )

        override fun lotsExpiring(tenantId: Long, conversationId: Long, days: Int, query: String?): List<ErpLotBalance> {
            diasPedidos = days
            consultaLotes = query
            return listOf(ErpLotBalance(3, 5, "JER-5", "Jeringa 5 ml", code = "L1", expiry = "2026-11-01", daysLeft = -30,
                expired = true, branchName = "Central", quantity = BigDecimal("4")))
        }

        override fun findLots(tenantId: Long, conversationId: Long, code: String, productId: Long?) =
            if (code == "L1") listOf(ErpLotInfo(3, 5, "JER-5", "Jeringa 5 ml", "u", "L1", "2026-11-01", -30, "activo", true, BigDecimal("4")))
            else emptyList()

        override fun lotMovements(tenantId: Long, conversationId: Long, lotId: Long) = listOf(
            ErpLotMovement("clinical_consumption", BigDecimal("-2"), "salud_appointment", "CITA-15", "2026-10-20T15:00:00Z", "Central", "Consultorio 1"),
            ErpLotMovement("reception", BigDecimal("6"), "purchase_order", "OC-000012", "2026-10-01T14:00:00Z", "Central", null),
        )

        override fun lotPatients(tenantId: Long, conversationId: Long, lotId: Long): List<ErpLotPatient> {
            if (pacientesProhibidos) throw ErpForbiddenException("El usuario no tiene permiso para /api/salud/lots/3/patients")
            return listOf(ErpLotPatient(15, "2026-10-20T15:00:00Z", "Ana Lopez", "EXP-000015", "Dra. Ruiz", BigDecimal("2")))
        }

        override fun reorderSuggestions(tenantId: Long, conversationId: Long, days: Int?): List<ErpReorderRow> {
            diasPedidos = days
            return listOf(ErpReorderRow("below_min", 5, "JER-5", "Jeringa 5 ml", "u", "Central", "Consultorio 1",
                BigDecimal("2"), BigDecimal("10"), BigDecimal("20"), BigDecimal("18"), BigDecimal("30"), days ?: 30, BigDecimal("2.0")))
        }

        var citaPreview: Long? = null
        var agregado: Pair<Long, List<ErpBatchItem>>? = null
        var rangoCitas: Pair<String, String>? = null

        override fun saludAppointments(tenantId: Long, conversationId: Long, patientId: Long?, from: String, to: String): List<SaludAppointment> {
            rangoCitas = from to to
            fun cita(id: Long, nombre: String, estado: String, hora: String) = SaludAppointment(
                id = id, patientId = id, patientName = nombre, professionalId = 1, professionalName = "Dra. Ruiz",
                typeId = 1, typeName = "Consulta", startsAt = "2026-12-01T$hora:00Z", endsAt = "2026-12-01T$hora:30Z", status = estado,
            )
            return listOf(
                cita(15, "Ana López", "en_atencion", "16"),
                cita(16, "Ana Lucía Pérez", "completada", "17"),
                cita(17, "Ana López", "cancelada", "18"),
                cita(18, "Bruno Díaz", "confirmada", "19"),
            )
        }

        override fun suppliesPreview(tenantId: Long, conversationId: Long, appointmentId: Long, items: List<ErpBatchItem>): ErpBatchPreview {
            citaPreview = appointmentId
            return ErpBatchPreview(appointmentId, "2026-12-01T16:00:00Z", "Ana López", "Consulta", "Central", "Consultorio 1",
                listOf(ErpPreviewItem(5, "JER-5", "Jeringa 5 ml", "u", items.single().quantity, BigDecimal.ZERO, BigDecimal("10"), false,
                    listOf(ErpPreviewLot("L2", "2027-05-01", items.single().quantity)), BigDecimal("5"), BigDecimal("10.00"),
                    BigDecimal("2.5"), BigDecimal("5.00"))),
                BigDecimal("10.00"), BigDecimal("5.00"))
        }

        override fun suppliesAdd(tenantId: Long, conversationId: Long, appointmentId: Long, items: List<ErpBatchItem>): ErpSuppliesList {
            agregado = appointmentId to items
            return ErpSuppliesList(appointmentId, "pendiente", listOf(ErpSuppliesListItem("Jeringa 5 ml", BigDecimal("2.000"), "u")), BigDecimal("10.00"))
        }

        override fun getStock(tenantId: Long, conversationId: Long, productId: Long): StockInfo? = null
        override fun findCustomerByPhone(tenantId: Long, conversationId: Long, phone: String): CustomerSummary? = null
        override fun previewQuote(tenantId: Long, conversationId: Long, customerId: Long?, lines: List<QuoteLineRequest>): QuotePreview =
            throw UnsupportedOperationException()
        override fun issueQuote(
            tenantId: Long, conversationId: Long, customerId: Long?, lines: List<QuoteLineRequest>,
            expectedTotal: BigDecimal, idempotencyKey: String,
        ): IssuedQuote = throw UnsupportedOperationException()
        override fun getCompany(tenantId: Long, conversationId: Long): CompanyInfo? = null
    }

    private val erp = ErpFalso()
    private val tools = object : InsumoTools(erp) {
        override fun hoy(): java.time.LocalDate = java.time.LocalDate.of(2026, 12, 1)
    }
    private fun llamar(nombre: String, vararg args: Pair<String, Any?>) = tools.ejecutar(1, 99, ToolCall(nombre, mapOf(*args)))

    @Test
    fun `stock por nombre separa lo disponible de lo vencido o en cuarentena`() {
        val r = llamar(InsumoTools.STOCK, "query" to "jeringa") as InsumoStock
        assertEquals(1, r.productos.size, "lo que se fabrica bajo pedido no es un insumo")
        val p = r.productos.single()
        assertEquals(0, q("10").compareTo(p.disponible))
        assertEquals(0, q("7").compareTo(p.noDisponible))
        assertEquals(listOf("disponible", "vencido", "cuarentena"), p.lugares.map { it.estado })
        assertEquals("Consultorio 1", p.lugares.first().ubicacion)
        assertEquals("Bodega", p.lugares[1].ubicacion)
        assertTrue(p.lugares.none { it.lote == "L4" }, "los lugares sin existencia no se listan")
        assertEquals("2026-12-01", r.hoy)
        assertEquals(-30L, p.lugares[1].venceEnDias, "el vencido dice hace cuantos dias")
        assertEquals(151L, p.lugares[0].venceEnDias)
    }

    @Test
    fun `stock sin nada que buscar pide el insumo`() {
        assertThrows(ErpException::class.java) { llamar(InsumoTools.STOCK) }
    }

    @Test
    fun `por vencer sin dias usa las alertas de la clinica`() {
        val r = llamar(InsumoTools.POR_VENCER) as LotesPorVencer
        assertTrue(r.criterio.contains("configuracion"))
        assertEquals(listOf("vencido", "atencion"), r.lotes.map { it.estado }, "lo vencido primero; el minimo no es vencimiento")
        assertEquals("Bodega", r.lotes.first().ubicacion)
        val filtrado = llamar(InsumoTools.POR_VENCER, "query" to "vacuna") as LotesPorVencer
        assertEquals(listOf("V9"), filtrado.lotes.map { it.lote })
    }

    @Test
    fun `por vencer con dias pregunta al ERP por esos dias`() {
        val r = llamar(InsumoTools.POR_VENCER, "dias" to 30, "query" to "jer") as LotesPorVencer
        assertEquals(30, erp.diasPedidos)
        assertEquals("jer", erp.consultaLotes)
        assertEquals("vencido", r.lotes.single().estado)
        llamar(InsumoTools.POR_VENCER, "dias" to 5000)
        assertEquals(365, erp.diasPedidos, "tope de un año")
    }

    @Test
    fun `trazabilidad con pacientes cuando el ERP los entrega`() {
        val r = llamar(InsumoTools.TRAZABILIDAD, "lote" to "L1") as Trazabilidad
        val l = r.lotes.single()
        assertEquals("vencido", l.estado)
        assertEquals(listOf("recepcion de compra"), l.entradas.map { it.tipo })
        assertEquals("uso en cita", l.salidas.single().tipo)
        assertEquals("cita 15", l.salidas.single().documento)
        assertEquals(0, q("2").compareTo(l.salidas.single().cantidad), "la salida se dice en positivo")
        assertEquals("Ana Lopez", l.pacientes!!.single().paciente)
        assertEquals("2026-10-20", l.pacientes?.single()?.fecha)
        assertNull(l.pacientesNota)
    }

    @Test
    fun `trazabilidad sin permiso de expediente no muestra pacientes y lo dice`() {
        erp.pacientesProhibidos = true
        val l = (llamar(InsumoTools.TRAZABILIDAD, "lote" to "L1") as Trazabilidad).lotes.single()
        assertNull(l.pacientes)
        assertEquals(InsumoRules.SIN_PERMISO_PACIENTES, l.pacientesNota)
        assertEquals(1, l.salidas.size, "el movimiento si se ve: es inventario")
    }

    @Test
    fun `trazabilidad de un lote que no existe falla con un mensaje claro`() {
        val e = assertThrows(ErpException::class.java) { llamar(InsumoTools.TRAZABILIDAD, "lote" to "ZZ") }
        assertTrue(e.message!!.contains("ZZ"))
    }

    @Test
    fun `sugerir compra pasa los dias y nombra el estado`() {
        val r = llamar(InsumoTools.SUGERIR_COMPRA, "dias" to 15) as SugerenciaCompra
        assertEquals(15, erp.diasPedidos)
        assertEquals(15, r.dias)
        val i = r.insumos.single()
        assertEquals("bajo_minimo", i.estado)
        assertEquals(0, q("18").compareTo(i.pedir))
        llamar(InsumoTools.SUGERIR_COMPRA)
        assertNull(erp.diasPedidos, "sin dias, el ERP usa su ventana por defecto")
        val nada = llamar(InsumoTools.SUGERIR_COMPRA, "query" to "gasa") as SugerenciaCompra
        assertEquals(0, nada.total)
    }

    @Test
    fun `quitar tildes y mayusculas al filtrar`() {
        assertTrue(InsumoRules.coincide("Solución salina", "solucion"))
        assertTrue(InsumoRules.coincide("Jeringa", null))
        assertTrue(!InsumoRules.coincide(null, "x"))
        assertEquals("2026-12-01", InsumoRules.fecha("2026-12-01T15:00:00Z"))
        assertEquals("traslado", InsumoRules.tipoMovimiento("transfer"))
        assertEquals("devuelto de un proyecto", InsumoRules.tipoMovimiento("project_return"))
        assertEquals("otro_tipo", InsumoRules.tipoMovimiento("otro_tipo"))
    }

    @Test
    fun `la previsualizacion del consumo encuentra la cita de hoy por el paciente y trae el costo`() {
        val r = llamar(InsumoTools.CONSUMO_PREVIEW, "paciente" to "ana lopez", "insumos" to listOf(mapOf("productId" to 5, "cantidad" to 2))) as ConsumoPreview
        assertEquals(15L, erp.citaPreview, "la cancelada no cuenta; «Ana Lucía Pérez» no es «ana lopez»")
        assertEquals(0, q("5.00").compareTo(r.costo), "el costo es el monto que mide la escritura")
        assertEquals("10:00", r.hora, "hora de Guatemala")
        assertEquals(listOf("Lote L2 (vence 2027-05-01): 2"), r.insumos.single().lotes)
        assertEquals("Central · Consultorio 1", r.lugar)
        assertTrue(r.siguiente.contains("mismos argumentos"))
        // Busca en el dia de hoy de Guatemala (06:00 UTC a 06:00 UTC).
        assertEquals("2026-12-01T06:00:00Z" to "2026-12-02T06:00:00Z", erp.rangoCitas)
    }

    @Test
    fun `si varias citas de hoy coinciden pide elegir y no inventa`() {
        val e = assertThrows(ErpException::class.java) {
            llamar(InsumoTools.CONSUMO_PREVIEW, "paciente" to "ana", "insumos" to listOf(mapOf("productId" to 5, "cantidad" to 1)))
        }
        assertTrue(e.message!!.contains("citaId 15") && e.message!!.contains("citaId 16"))
        assertNull(erp.citaPreview)
    }

    @Test
    fun `sin insumos o sin cita no se llama al ERP`() {
        assertThrows(ErpException::class.java) { llamar(InsumoTools.CONSUMO_PREVIEW, "citaId" to 15, "insumos" to emptyList<Any>()) }
        assertThrows(ErpException::class.java) { llamar(InsumoTools.CONSUMO, "insumos" to listOf(mapOf("productId" to 5, "cantidad" to 1))) }
        assertNull(erp.agregado)
    }

    @Test
    fun `el consumo agrega a la lista y dice que no la cerro`() {
        val r = llamar(InsumoTools.CONSUMO, "citaId" to 15, "insumos" to listOf(mapOf("productId" to "5", "quantity" to "2,5"))) as ConsumoHecho
        assertEquals(15L to listOf(ErpBatchItem(5, BigDecimal("2.5"))), erp.agregado)
        assertEquals("pendiente", r.estadoLista)
        assertEquals(listOf("Jeringa 5 ml: 2 u"), r.enLista)
        assertTrue(r.nota.contains("cierre"))
    }
}

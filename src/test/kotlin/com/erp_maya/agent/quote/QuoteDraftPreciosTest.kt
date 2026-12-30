package com.erp_maya.agent.quote

import com.erp_maya.agent.context.domain.AgentRef
import com.erp_maya.agent.context.domain.Capabilities
import com.erp_maya.agent.context.domain.ChannelRef
import com.erp_maya.agent.context.domain.ExecutionContext
import com.erp_maya.agent.context.domain.ModelRef
import com.erp_maya.agent.context.domain.PromptRef
import com.erp_maya.agent.context.domain.TenantPolicy
import com.erp_maya.agent.api.service.AgentLoop
import com.erp_maya.agent.erp.client.ErpClient
import com.erp_maya.agent.erp.domain.ErpException
import com.erp_maya.agent.erp.domain.CompanyInfo
import com.erp_maya.agent.erp.domain.CustomerSummary
import com.erp_maya.agent.erp.domain.Dimensions
import com.erp_maya.agent.erp.domain.ErpPreviewLine
import com.erp_maya.agent.erp.domain.ErpPreviewPrice
import com.erp_maya.agent.erp.domain.ErpPreviewPrices
import com.erp_maya.agent.erp.domain.ErpQuote
import com.erp_maya.agent.erp.domain.ErpQuoteItem
import com.erp_maya.agent.erp.domain.IssuedQuote
import com.erp_maya.agent.erp.domain.ProductSummary
import com.erp_maya.agent.erp.domain.QuoteLineRequest
import com.erp_maya.agent.erp.domain.QuoteLineWrite
import com.erp_maya.agent.erp.domain.QuotePreview
import com.erp_maya.agent.erp.domain.StockInfo
import com.erp_maya.agent.prompt.domain.QuoteDraft
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/**
 * El precio de cada linea lo pone el ERP: conoce la lista del cliente y el
 * precio por volumen. El del catalogo es el publico, y mandarlo haria que la
 * cotizacion y la caja dieran precios distintos.
 */
class QuoteDraftPreciosTest {

    private class Erp(var cotizacion: ErpQuote) : ErpClient {
        var lineas = emptyList<QuoteLineWrite>()
        var previa: ErpPreviewPrices? = null

        /** El precio publico es 6.50; desde 100, 5.20. */
        override fun previewClientPrices(tenantId: Long, conversationId: Long, lines: List<ErpPreviewLine>): ErpPreviewPrices? =
            previa ?: ErpPreviewPrices(lines = lines.map {
                val precio = if (it.quantity >= d("100")) d("5.20") else d("6.50")
                ErpPreviewPrice(it.key, precio, precio.multiply(it.quantity))
            }, pricesIncludeTax = true)

        override fun getProduct(tenantId: Long, conversationId: Long, productId: Long) =
            ProductSummary(productId, "P-$productId", "Clavo $productId", d("6.50"), "Libra")
        override fun getCustomer(tenantId: Long, conversationId: Long, customerId: Long) = CustomerSummary(customerId, "Constructora")
        override fun getQuote(tenantId: Long, conversationId: Long, quoteId: Long) = cotizacion
        override fun createProspectQuote(
            tenantId: Long, conversationId: Long, customer: CustomerSummary, lines: List<QuoteLineWrite>, channel: String, conversationRef: String,
        ): ErpQuote { lineas = lines; return cotizacion }
        override fun updateQuoteLines(tenantId: Long, conversationId: Long, quote: ErpQuote, lines: List<QuoteLineWrite>): ErpQuote {
            lineas = lines
            return cotizacion
        }

        override fun searchProducts(tenantId: Long, conversationId: Long, query: String, limit: Int): List<ProductSummary> = error("no aplica")
        override fun getStock(tenantId: Long, conversationId: Long, productId: Long): StockInfo? = error("no aplica")
        override fun findCustomerByPhone(tenantId: Long, conversationId: Long, phone: String): CustomerSummary? = error("no aplica")
        override fun previewQuote(tenantId: Long, conversationId: Long, customerId: Long?, lines: List<QuoteLineRequest>): QuotePreview = error("no aplica")
        override fun issueQuote(tenantId: Long, conversationId: Long, customerId: Long?, lines: List<QuoteLineRequest>, expectedTotal: BigDecimal, idempotencyKey: String): IssuedQuote = error("no aplica")
        override fun getCompany(tenantId: Long, conversationId: Long): CompanyInfo? = error("no aplica")
    }

    private val erp = Erp(ErpQuote(id = 9, docNumber = "COT-000009", status = "abierta", total = d("100"), items = listOf(
        ErpQuoteItem(1, productId = 5, productName = "Clavo 5", quantity = d("10"), unitPrice = d("5.85"), discount = d("2")),
        ErpQuoteItem(2, productId = 6, productName = "Clavo 6", quantity = d("3"), unitPrice = d("4.00")),
    )))
    private val servicio = QuoteDraftService(erp)
    private val abierta = QuoteDraft(customerId = 7, customerName = "Constructora", quoteId = 9, quoteNumber = "COT-000009")

    @Test
    fun `una cotizacion nueva va sin precios`() {
        servicio.agregar(contexto, 1, "wa:1", QuoteDraft(customerId = 7), 5, null, d("12"))
        assertNull(erp.lineas.single().unitPrice)
        assertEquals(d("12"), erp.lineas.single().quantity)
    }

    @Test
    fun `al agregar solo se pide precio para lo que cambia`() {
        servicio.agregar(contexto, 1, "wa:1", abierta, 5, null, d("90"))
        assertEquals(listOf(d("100"), d("3")), erp.lineas.map { it.quantity })
        assertEquals(listOf(null, d("4.00")), erp.lineas.map { it.unitPrice })
        assertEquals(d("2"), erp.lineas[0].discount, "el descuento que tenia se queda")

        servicio.agregar(contexto, 1, "wa:1", abierta, 8, null, d("1"))
        assertEquals(listOf(d("5.85"), d("4.00"), null), erp.lineas.map { it.unitPrice })
    }

    @Test
    fun `al cambiar una cantidad el ERP vuelve a poner el precio de esa linea`() {
        servicio.editarLinea(contexto, 1, abierta, 2, d("50"))
        assertEquals(listOf(d("5.85"), null), erp.lineas.map { it.unitPrice })
        servicio.editarLinea(contexto, 1, abierta, 1, d("10.000"))
        assertEquals(listOf(d("5.85"), d("4.00")), erp.lineas.map { it.unitPrice }, "la misma cantidad no cambia nada")
        servicio.editarLinea(contexto, 1, abierta, 1, BigDecimal.ZERO)
        assertEquals(listOf(d("4.00")), erp.lineas.map { it.unitPrice })
    }

    /** Las lineas en espera como las recibe el modelo: cantidad, precio e importe. */
    private fun enEspera(paso: DraftStep) = (paso.datos[QuoteDraftService.EN_ESPERA] as List<*>).map {
        (it as Map<*, *>).let { l -> listOf(l["cantidad"], l["precio_unitario"], l["total_linea"]) }
    }

    @Test
    fun `sin cliente aun, el modelo recibe el precio de la cantidad pedida`() {
        val paso = servicio.agregar(contexto, 1, "wa:1", null, 5, null, d("100"))
        assertEquals(listOf(listOf("100", "Q 5.20", "Q 520.00")), enEspera(paso))
        assertEquals(true, paso.datos["precios_incluyen_iva"])
        assertTrue(QuoteDraftService.EN_ESPERA !in AgentLoop.sinPreciosDeLinea(paso.datos), "con «solo total» el modelo no ve precios")
    }

    @Test
    fun `una linea en espera cambia de cantidad por su producto`() {
        val siete = servicio.agregar(contexto, 1, "wa:1", null, 5, null, d("7")).borrador
        val dos = servicio.agregar(contexto, 1, "wa:1", siete, 6, null, d("2")).borrador

        val cien = servicio.editarLinea(contexto, 1, dos, null, d("100"), productId = 5)
        assertEquals(listOf(d("100"), d("2")), cien.borrador!!.pendientes.map { it.quantity })
        assertEquals(listOf("100", "Q 5.20", "Q 520.00"), enEspera(cien).first())

        val sin = servicio.editarLinea(contexto, 1, cien.borrador, null, BigDecimal.ZERO, productId = 5)
        assertEquals(listOf(6L), sin.borrador!!.pendientes.map { it.productId })
        assertThrows(ErpException::class.java) { servicio.editarLinea(contexto, 1, sin.borrador, null, d("3"), productId = 5) }
        assertThrows(ErpException::class.java) { servicio.editarLinea(contexto, 1, QuoteDraft(), null, d("3"), productId = 5) }
    }

    @Test
    fun `si el producto espera en varias medidas no se adivina cual cambia`() {
        val estandar = servicio.agregar(contexto, 1, "wa:1", null, 5, null, d("1")).borrador
        val dos = servicio.agregar(contexto, 1, "wa:1", estandar, 5, null, d("1"), medidas = Dimensions(height = d("2"))).borrador
        assertEquals(2, dos!!.pendientes.size)
        assertThrows(ErpException::class.java) { servicio.editarLinea(contexto, 1, dos, null, d("3"), productId = 5) }
    }

    @Test
    fun `sin vista previa del ERP la linea se anota sin precio`() {
        erp.previa = ErpPreviewPrices()
        assertEquals(listOf(listOf("7", null, null)), enEspera(servicio.agregar(contexto, 1, "wa:1", null, 5, null, d("7"))))
    }

    @Test
    fun `en una cotizacion creada la linea tambien se encuentra por su producto`() {
        servicio.editarLinea(contexto, 1, abierta, null, d("50"), productId = 6)
        assertEquals(listOf(d("10"), d("50")), erp.lineas.map { it.quantity })
        assertThrows(ErpException::class.java) { servicio.editarLinea(contexto, 1, abierta, null, d("50"), productId = 99) }
    }

    private val contexto = ExecutionContext(
        tenantId = 1,
        channel = ChannelRef(1, "whatsapp", "wa:x", Capabilities()),
        agent = AgentRef(1, "ventas", d("0.2"), 5, 30000),
        model = ModelRef(1, "openai", "gpt-4o", 128000, true, true),
        fallbackModel = null,
        prompt = PromptRef(1, 1, "..."),
        tools = emptyList(),
        policy = TenantPolicy(1, true, null, null, null, "es-GT"),
    )

    private companion object {
        fun d(v: String) = BigDecimal(v)
    }
}

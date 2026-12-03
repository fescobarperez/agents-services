package com.erp_maya.agent.compra

import com.erp_maya.agent.api.dto.TurnInput
import com.erp_maya.agent.context.domain.AgentRef
import com.erp_maya.agent.context.domain.Capabilities
import com.erp_maya.agent.context.domain.ChannelRef
import com.erp_maya.agent.context.domain.ExecutionContext
import com.erp_maya.agent.context.domain.ModelRef
import com.erp_maya.agent.context.domain.PromptRef
import com.erp_maya.agent.context.domain.TenantPolicy
import com.erp_maya.agent.context.domain.ToolGrant
import com.erp_maya.agent.context.domain.ToolMode
import com.erp_maya.agent.erp.client.ErpClient
import com.erp_maya.agent.erp.domain.CompanyInfo
import com.erp_maya.agent.erp.domain.CustomerSummary
import com.erp_maya.agent.erp.domain.ErpBranchView
import com.erp_maya.agent.erp.domain.ErpPurchaseLineView
import com.erp_maya.agent.erp.domain.ErpPurchasePreview
import com.erp_maya.agent.erp.domain.ErpPurchaseRegistered
import com.erp_maya.agent.erp.domain.ErpPurchaseRequest
import com.erp_maya.agent.erp.domain.ErpPurchaseSupplierView
import com.erp_maya.agent.erp.domain.ErpSupplier
import com.erp_maya.agent.erp.domain.IssuedQuote
import com.erp_maya.agent.erp.domain.ProductSummary
import com.erp_maya.agent.erp.domain.QuoteLineRequest
import com.erp_maya.agent.erp.domain.QuotePreview
import com.erp_maya.agent.erp.domain.StockInfo
import com.erp_maya.agent.model.domain.ModelCompletion
import com.erp_maya.agent.model.domain.ModelUsage
import com.erp_maya.agent.model.repository.AgentRunRepository
import com.erp_maya.agent.model.service.ModelRouter
import com.erp_maya.agent.model.service.RoutedCompletion
import com.erp_maya.agent.prompt.domain.AdjuntoChat
import com.erp_maya.agent.prompt.domain.SessionState
import com.erp_maya.agent.tools.domain.ToolCall
import com.erp_maya.agent.tools.domain.ToolResult
import com.erp_maya.agent.tools.service.GateDecision
import com.erp_maya.agent.tools.service.WriteContext
import com.erp_maya.agent.tools.service.WriteGate
import com.erp_maya.agent.vision.service.ImagenService
import com.erp_maya.agent.vision.service.PdfService
import io.micronaut.data.jdbc.runtime.JdbcOperations
import io.micronaut.serde.ObjectMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import java.math.BigDecimal

/**
 * Las herramientas compras.* contra un ERP y un lector de mentira: que la
 * lectura deje la compra en revision, que el registro pase por la compuerta
 * y que nada llegue al ERP sin haberse mostrado y confirmado.
 */
class CompraToolsTest {

    private fun q(v: String) = BigDecimal(v)

    /** ERP de mentira: solo lo que usan las compras. */
    private class ErpFalso : ErpClient {
        var imagen: ByteArray? = byteArrayOf(1, 2, 3)
        val registros = mutableListOf<ErpPurchaseRequest>()
        val previas = mutableListOf<ErpPurchaseRequest>()

        override fun attachment(tenantId: Long, conversationId: Long, attachmentId: Long) = imagen

        override fun searchSuppliers(tenantId: Long, conversationId: Long, query: String, limit: Int) =
            if (query.contains("sol", ignoreCase = true)) listOf(ErpSupplier(7, "Distribuidora El Sol", "12345678")) else emptyList()

        override fun productsBySupplier(tenantId: Long, conversationId: Long, supplierId: Long) =
            if (supplierId == 7L) listOf(ProductSummary(5, "JER-5", "Jeringa 5 ml")) else emptyList()

        override fun searchProducts(tenantId: Long, conversationId: Long, query: String, limit: Int) =
            listOf(ProductSummary(9, "PER-1", "Pergola de madera"))

        override fun purchasePreview(tenantId: Long, conversationId: Long, request: ErpPurchaseRequest): ErpPurchasePreview {
            previas += request
            val proveedor = when {
                request.supplier.id != null -> ErpPurchaseSupplierView(request.supplier.id, "Distribuidora El Sol", "12345678", "existing")
                request.supplier.nit == "1234567-8" -> ErpPurchaseSupplierView(7, "Distribuidora El Sol", "12345678", "existing")
                else -> ErpPurchaseSupplierView(null, request.supplier.name, request.supplier.nit, "new")
            }
            val lineas = request.lines.mapIndexed { i, l ->
                val accion = when {
                    l.skip == true -> "skip"
                    l.productId != null -> "existing"
                    l.newProduct != null -> "new"
                    else -> "missing"
                }
                val total = l.lineTotal ?: l.quantity.multiply(l.unitPrice ?: BigDecimal.ZERO)
                ErpPurchaseLineView(
                    index = i, productId = l.productId, productName = l.newProduct?.name ?: l.productId?.let { "Producto $it" },
                    action = accion, description = l.description, quantity = l.quantity, unitPrice = l.unitPrice ?: BigDecimal.ZERO,
                    lineTotal = total, problems = if (accion == "missing") listOf("Elige el producto") else emptyList(),
                )
            }
            val errores = lineas.filter { it.action == "missing" }.map { "Falta elegir el producto del renglon ${it.index + 1}." }
            val total = lineas.filter { it.action != "skip" }.fold(BigDecimal.ZERO) { a, l -> a + l.lineTotal }
            return ErpPurchasePreview(
                supplier = proveedor, docNumber = request.docNumber, invoiceDate = request.invoiceDate,
                branch = ErpBranchView(3, "Central"), branches = listOf(ErpBranchView(3, "Central")),
                lines = lineas, linesTotal = total, subtotal = total, total = total, inventoryCost = total,
                errors = errores, ready = errores.isEmpty(),
            )
        }

        override fun purchaseRegister(tenantId: Long, conversationId: Long, request: ErpPurchaseRequest): ErpPurchaseRegistered {
            registros += request
            return ErpPurchaseRegistered(
                invoiceId = 100, docNumber = request.docNumber ?: "?", supplierId = 7, supplierName = "Distribuidora El Sol",
                purchaseOrderId = 50, purchaseOrderNumber = "OC-000050",
                createdProductIds = request.lines.filter { it.newProduct != null }.map { 900L },
                receivedLines = request.lines.count { it.skip != true }, total = BigDecimal("105.00"),
            )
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

    private val json = ObjectMapper.getDefault()

    /** Lector de mentira: devuelve la factura programada sin llamar a ningun modelo. */
    private inner class LectorFalso : LectorFacturas(ModelRouter(emptyList()), ImagenService(), PdfService(ImagenService()), json) {
        var factura: FacturaLeida = factura()
        override fun leer(contexto: ExecutionContext, bytes: ByteArray, nota: String?) = LectorFacturas.Lectura(
            factura,
            RoutedCompletion(ModelCompletion("{}", ModelUsage()), contexto.model, false, 5),
        )
    }

    /** Cuenta las lecturas auditadas sin base de datos. */
    private class CorridasFalsas : AgentRunRepository(
        Proxy.newProxyInstance(JdbcOperations::class.java.classLoader, arrayOf(JdbcOperations::class.java)) { _, _, _ ->
            throw UnsupportedOperationException()
        } as JdbcOperations,
    ) {
        val tipos = mutableListOf<String>()
        override fun record(
            turnId: Long?, conversationId: Long, agentId: Long, modelId: Long, promptVersionId: Long, usage: ModelUsage,
            toolsCalledJson: String?, latencyMs: Int, fallbackUsed: Boolean, tenantAgentId: Long?, kind: String,
        ) {
            tipos += kind
        }
    }

    private fun factura() = FacturaLeida(
        esFactura = true,
        proveedor = FacturaProveedor("Distribuidora El Sol, S.A.", "1234567-8"),
        documento = FacturaDocumento(serie = "A1", numero = "77", fecha = "2026-11-20"),
        lineas = listOf(
            FacturaLinea(codigo = "JER-5", descripcion = "Jeringa 5 ml", cantidad = q("10"), precioUnitario = q("2.50"), total = q("25.00")),
            FacturaLinea(descripcion = "Guantes de nitrilo talla M", cantidad = q("1"), precioUnitario = q("80.00"), total = q("80.00")),
        ),
        impuestos = listOf(FacturaImpuesto(tipo = "IVA", tasa = q("12"), monto = q("11.25"))),
        total = q("105.00"),
    )

    private val erp = ErpFalso()
    private val lector = LectorFalso()
    private val corridas = CorridasFalsas()
    private val gate = WriteGate()
    private val compras = CompraTools(erp, lector, gate, corridas, json)
    private val adjuntos = listOf(AdjuntoChat("41"), AdjuntoChat("42"))

    private fun contexto(tope: String? = "5000", autoApprove: Boolean = false) = ExecutionContext(
        tenantId = 1,
        channel = ChannelRef(1, "erp", "erp:1", Capabilities()),
        agent = AgentRef(1, "asistente", BigDecimal("0.2"), 5, 30000),
        model = ModelRef(1, "openai", "gpt-4o", 128000, true, true, supportsVision = true),
        fallbackModel = null,
        prompt = PromptRef(1, 1, "..."),
        tools = listOf(
            ToolGrant("compras.leer_factura", ToolMode.READ, false, null),
            ToolGrant("compras.ajustar", ToolMode.READ, false, null),
            ToolGrant("compras.registrar", ToolMode.WRITE, autoApprove, tope?.let(::BigDecimal)),
        ),
        policy = TenantPolicy(1, true, null, null, null, "es-GT"),
    )

    private fun leer(turno: Int = 3, ctx: ExecutionContext = contexto()): CompraPaso =
        compras.ejecutar(ctx, 10, 77, ToolCall(CompraTools.LEER, emptyMap()), null, adjuntos, WriteContext(turno, null, false))

    /** Lo que el bucle anota tras una vista previa: la escritura equivalente con el total del ERP. */
    private fun pendienteDe(paso: CompraPaso, turno: Int) =
        gate.previsualizado(null, (paso.resultado as ToolResult.Ok).vistaPrevia!!, paso.previo!!.total, turno)

    @Test
    fun `leer deja la compra en revision con proveedor y productos reconocidos`() {
        val paso = leer()

        val ok = assertInstanceOf(ToolResult.Ok::class.java, paso.resultado)
        assertEquals(CompraTools.REGISTRAR, ok.vistaPrevia?.name)
        assertNotNull(paso.compra)
        val b = paso.compra!!
        assertEquals(42L, b.adjuntoId, "sin numero se lee el ultimo adjunto")
        assertEquals(7L, b.proveedor.id, "el proveedor se reconoce por su NIT")
        assertEquals(5L, b.lineas[0].productoId, "el codigo del proveedor coincide con el SKU")
        assertEquals("Guantes de nitrilo talla M", b.lineas[1].nuevo, "lo que no existe se propone crear")
        assertTrue(b.listo)
        assertEquals(CompraCards.CARD, paso.tarjeta?.card)
        assertEquals(listOf(AgentRunRepository.KIND_VISION), corridas.tipos, "la lectura se audita como vision")
        assertTrue(erp.registros.isEmpty())
    }

    @Test
    fun `sin adjuntos o con un documento personal no se lee nada`() {
        val sin = compras.ejecutar(contexto(), 10, 77, ToolCall(CompraTools.LEER, emptyMap()), null, emptyList(), WriteContext(1, null, false))
        assertInstanceOf(ToolResult.Failed::class.java, sin.resultado)

        lector.factura = FacturaLeida(documentoPersonal = true)
        val personal = leer()
        val f = assertInstanceOf(ToolResult.Failed::class.java, personal.resultado)
        assertTrue(f.message.contains("documento personal"))
        assertNull(personal.compra)
        assertTrue(erp.previas.isEmpty(), "un documento personal no llega al ERP")
    }

    @Test
    fun `registrar en el mismo turno de la vista previa no llega al ERP`() {
        val paso = leer(turno = 3)
        val r = compras.ejecutar(
            contexto(), 10, 77, ToolCall(CompraTools.REGISTRAR, emptyMap()), paso.compra, adjuntos,
            WriteContext(3, pendienteDe(paso, 3), confirmed = true),
        )
        val e = assertInstanceOf(ToolResult.Escalate::class.java, r.resultado)
        assertEquals(GateDecision.Reason.PREVIEW_SAME_TURN.name, e.reason)
        assertTrue(erp.registros.isEmpty())
    }

    @Test
    fun `con su si en el turno siguiente se registra una sola vez`() {
        val paso = leer(turno = 3)
        val r = compras.ejecutar(
            contexto(), 10, 78, ToolCall(CompraTools.REGISTRAR, emptyMap()), paso.compra, adjuntos,
            WriteContext(4, pendienteDe(paso, 3), confirmed = true),
        )
        assertInstanceOf(ToolResult.Ok::class.java, r.resultado)
        assertEquals(1, erp.registros.size)
        assertEquals("A1-77", erp.registros[0].docNumber)
        assertEquals(42L, erp.registros[0].attachmentId)
        assertEquals("OC-000050", r.compra?.registrada?.ordenCompra)

        // Ya registrada: otra llamada no la vuelve a mandar.
        val otra = compras.ejecutar(
            contexto(), 10, 79, ToolCall(CompraTools.REGISTRAR, emptyMap()), r.compra, adjuntos,
            WriteContext(5, pendienteDe(paso, 3), confirmed = true),
        )
        assertInstanceOf(ToolResult.Failed::class.java, otra.resultado)
        assertEquals(1, erp.registros.size)
    }

    @Test
    fun `sin confirmacion, sin tope o con cambios despues de mostrarla no se registra`() {
        val paso = leer(turno = 3)
        val pendiente = pendienteDe(paso, 3)
        fun registrar(ctx: ExecutionContext, compra: CompraBorrador?, confirmado: Boolean) = compras.ejecutar(
            ctx, 10, 78, ToolCall(CompraTools.REGISTRAR, emptyMap()), compra, adjuntos, WriteContext(4, pendiente, confirmado),
        ).resultado

        assertEquals(GateDecision.Reason.NOT_CONFIRMED.name, (registrar(contexto(), paso.compra, false) as ToolResult.Escalate).reason)
        assertEquals(GateDecision.Reason.NO_LIMIT_SET.name, (registrar(contexto(tope = null), paso.compra, true) as ToolResult.Escalate).reason)
        assertEquals(GateDecision.Reason.OVER_LIMIT.name, (registrar(contexto(tope = "100"), paso.compra, true) as ToolResult.Escalate).reason)

        // Se cambio la compra sin volver a mostrarla: lo confirmado ya no es lo que se registraria.
        val cambiada = paso.compra!!.copy(documento = "A1-78")
        assertEquals(GateDecision.Reason.ARGS_CHANGED.name, (registrar(contexto(), cambiada, true) as ToolResult.Escalate).reason)
        assertTrue(erp.registros.isEmpty())
    }

    @Test
    fun `ajustar corrige un renglon y vuelve a mostrar la vista previa`() {
        val paso = leer()
        val r = compras.ejecutar(
            contexto(), 10, 78,
            ToolCall(CompraTools.AJUSTAR, mapOf("linea" to 2, "omitir" to true)),
            paso.compra, adjuntos, WriteContext(4, null, false),
        )
        val ok = assertInstanceOf(ToolResult.Ok::class.java, r.resultado)
        assertNotNull(ok.vistaPrevia)
        assertTrue(r.compra!!.lineas[1].omitir)
        assertEquals(paso.compra!!.version + 1, r.compra!!.version)
        assertEquals(0, q("25.00").compareTo(r.previo!!.total), "el renglon omitido no suma")
    }

    @Test
    fun `los botones del panel corrigen, registran y descartan`() {
        val paso = leer(turno = 3)
        val estado = SessionState(turn = 4, compra = paso.compra, pendingWrite = pendienteDe(paso, 3))

        // Corregir desde el panel: el pendiente se renueva con lo que ahora se ve.
        val editar = compras.accion(
            contexto(), 10, estado,
            TurnInput("action", actionId = CompraTools.ACCION_EDITAR, payload = mapOf(
                "version" to paso.compra!!.version,
                "doc_number" to "A1-0077",
                "lines" to listOf(mapOf("index" to 1, "product_id" to 9, "product_name" to "Guantes nitrilo M")),
            )),
        )
        assertEquals("A1-0077", editar.compra?.documento)
        assertEquals(9L, editar.compra?.lineas?.get(1)?.productoId)
        assertEquals(4, editar.pendiente?.previewTurn)

        // Pulsar «Registrar» en el turno siguiente es la confirmacion explicita.
        val tras = estado.copy(turn = 5, compra = editar.compra, pendingWrite = editar.pendiente)
        val registrar = compras.accion(contexto(), 10, tras, TurnInput("action", actionId = CompraTools.ACCION_REGISTRAR, payload = mapOf("version" to editar.compra!!.version)))
        assertNotNull(registrar.compra?.registrada, registrar.mensaje)
        assertNull(registrar.pendiente)
        assertEquals(1, erp.registros.size)
        assertEquals(9L, erp.registros[0].lines[1].productId)

        // Descartar: no queda compra ni escritura pendiente.
        val descartar = compras.accion(contexto(), 10, estado, TurnInput("action", actionId = CompraTools.ACCION_DESCARTAR))
        assertNull(descartar.compra)
        assertNull(descartar.pendiente)
        assertEquals("discarded", descartar.tarjetas.single().data["status"])
    }

    @Test
    fun `una version vieja del panel no pisa la compra`() {
        val paso = leer(turno = 3)
        val estado = SessionState(turn = 4, compra = paso.compra, pendingWrite = pendienteDe(paso, 3))
        val r = compras.accion(
            contexto(), 10, estado,
            TurnInput("action", actionId = CompraTools.ACCION_REGISTRAR, payload = mapOf("version" to 99)),
        )
        assertNull(r.compra?.registrada)
        assertTrue(erp.registros.isEmpty())
        assertTrue(r.mensaje.contains("cambió"))
    }
}

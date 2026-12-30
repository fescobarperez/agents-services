package com.erp_maya.agent.erp.client

import com.erp_maya.agent.erp.domain.ErpAuthCreate
import com.erp_maya.agent.erp.domain.ErpAuthEvaluate
import com.erp_maya.agent.erp.domain.ErpAuthEvaluation
import com.erp_maya.agent.erp.domain.ErpAuthorization
import com.erp_maya.agent.erp.domain.ErpPurchasePreview
import com.erp_maya.agent.erp.domain.ErpPurchaseRegistered
import com.erp_maya.agent.erp.domain.ErpPurchaseRequest
import com.erp_maya.agent.erp.domain.ErpSupplier
import com.erp_maya.agent.erp.domain.AiLimit
import com.erp_maya.agent.erp.domain.CatalogCategory
import com.erp_maya.agent.erp.domain.CatalogProduct
import com.erp_maya.agent.erp.domain.ProductImageData
import com.erp_maya.agent.erp.domain.ProductTemplate
import com.erp_maya.agent.erp.domain.TemplateItemWrite
import com.erp_maya.agent.erp.domain.CompanyInfo
import com.erp_maya.agent.erp.domain.CustomerSummary
import com.erp_maya.agent.erp.domain.LeadAck
import com.erp_maya.agent.erp.domain.LeadWrite
import com.erp_maya.agent.erp.domain.ErpQuote
import com.erp_maya.agent.erp.domain.ErpClientPrices
import com.erp_maya.agent.erp.domain.ErpPreviewLine
import com.erp_maya.agent.erp.domain.ErpPreviewPrices
import com.erp_maya.agent.erp.domain.ErpPreviewRequest
import com.erp_maya.agent.erp.domain.ErpPreviewBatch
import com.erp_maya.agent.erp.domain.ErpPreviewBatchRequest
import com.erp_maya.agent.erp.domain.ErpPreviewScenario
import com.erp_maya.agent.erp.domain.ErpScenarioPrices
import com.erp_maya.agent.erp.domain.ErpChangeRequest
import com.erp_maya.agent.erp.domain.ChangeRequestWrite
import com.erp_maya.agent.erp.domain.ErpQuoteSummary
import com.erp_maya.agent.erp.domain.QuoteLineWrite
import com.erp_maya.agent.erp.domain.ErpException
import com.erp_maya.agent.erp.domain.IssuedQuote
import com.erp_maya.agent.erp.domain.Dimensions
import com.erp_maya.agent.erp.domain.ProductProposal
import com.erp_maya.agent.erp.domain.QuoteDesignAck
import com.erp_maya.agent.erp.domain.QuoteDesignWrite
import com.erp_maya.agent.erp.domain.ProductSummary
import com.erp_maya.agent.erp.domain.VolumePrice
import com.erp_maya.agent.erp.domain.QuoteLineRequest
import com.erp_maya.agent.erp.domain.QuotePreview
import com.erp_maya.agent.erp.domain.StockInfo
import com.erp_maya.agent.erp.domain.ErpForbiddenException
import com.erp_maya.agent.erp.domain.ErpCapabilities
import com.erp_maya.agent.erp.domain.ErpBatchItem
import com.erp_maya.agent.erp.domain.ErpBatchPreview
import com.erp_maya.agent.erp.domain.ErpBatchRequest
import com.erp_maya.agent.erp.domain.ErpLotBalance
import com.erp_maya.agent.erp.domain.ErpSuppliesList
import com.erp_maya.agent.erp.domain.ErpLotInfo
import com.erp_maya.agent.erp.domain.ErpLotMovement
import com.erp_maya.agent.erp.domain.ErpLotPatient
import com.erp_maya.agent.erp.domain.ErpReorderRow
import com.erp_maya.agent.erp.domain.ErpStockAlert
import com.erp_maya.agent.erp.domain.ErpStockAlerts
import com.erp_maya.agent.erp.domain.ErpStockLine
import com.erp_maya.agent.erp.domain.SaludAppointment
import com.erp_maya.agent.erp.domain.SaludAppointmentType
import com.erp_maya.agent.erp.domain.SaludAppointmentWrite
import com.erp_maya.agent.erp.domain.SaludAvailability
import com.erp_maya.agent.erp.domain.SaludCandidate
import com.erp_maya.agent.erp.domain.SaludFeedbackResult
import com.erp_maya.agent.erp.domain.SaludFeedbackWrite
import com.erp_maya.agent.erp.domain.SaludPatientCreate
import com.erp_maya.agent.erp.domain.SaludPatientDetail
import com.erp_maya.agent.erp.domain.SaludPatientFromClient
import com.erp_maya.agent.erp.domain.SaludProfessional
import com.erp_maya.agent.erp.domain.SaludRescheduleWrite
import com.erp_maya.agent.erp.domain.SaludStatusWrite
import io.micronaut.core.annotation.Nullable
import io.micronaut.core.type.Argument
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpStatus
import io.micronaut.http.MediaType
import io.micronaut.http.MutableHttpRequest
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.http.uri.UriBuilder
import io.micronaut.serde.annotation.Serdeable
import jakarta.inject.Singleton
import org.slf4j.LoggerFactory
import java.math.BigDecimal
import java.time.LocalDate

/** Pagina de Micronaut Data tal como la serializa el ERP; solo interesa el contenido. */
@Serdeable
data class ErpPage<T>(val content: List<T> = emptyList())

/** Producto como lo devuelve GET /api/products. Solo lo que el agente usa: sin costos. */
@Serdeable
data class ErpProduct(
    val id: Long,
    val sku: String,
    val name: String,
    @Nullable val price: BigDecimal? = null,
    @Nullable val unit: String? = null,
    @Nullable val status: String? = null,
    @Nullable val height: BigDecimal? = null,
    @Nullable val width: BigDecimal? = null,
    @Nullable val depth: BigDecimal? = null,
    @Nullable val dimensionUnit: String? = null,
    @Nullable val tracksStock: Boolean? = null,
    @Nullable val itemType: String? = null,
    @Nullable val reviewStatus: String? = null,
    @Nullable val categoryId: Long? = null,
    @Nullable val categoryName: String? = null,
    @Nullable val description: String? = null,
    /** Version de la foto (null = sin foto): va en ?v= de GET /api/products/{id}/image. */
    @Nullable val imageVersion: Long? = null,
    val volumePrices: List<VolumePrice> = emptyList(),
) {
    fun catalogo() = CatalogProduct(
        id = id, sku = sku, name = name, price = price, unit = unit, categoryId = categoryId,
        categoryName = categoryName, description = description, imageVersion = imageVersion,
        status = status, itemType = itemType,
    )

    fun resumen() = ProductSummary(
        id = id, sku = sku, name = name, unitPrice = price, unit = unit,
        dimensions = Dimensions.de(height, width, depth), dimensionUnit = dimensionUnit,
        // Sin control de existencias (o servicio): se hace bajo pedido.
        madeToOrder = (tracksStock == false || itemType.equals("service", ignoreCase = true)).takeIf { it },
        pendingReview = (reviewStatus == "pending").takeIf { it },
        volumePrices = volumePrices,
    )
}

/** Fila de existencias de GET /api/stock: un producto en una sucursal/lote. */
@Serdeable
data class ErpStockRow(
    val productId: Long,
    @Nullable val branchName: String? = null,
    @Nullable val quantity: BigDecimal? = null,
    /** Sin lotes vencidos, en cuarentena ni retirados; nulo en un ERP anterior a los lotes. */
    @Nullable val available: BigDecimal? = null,
)

/** POST /api/clients (ClientDtos.Request del ERP). */
@Serdeable
data class CreateCustomerBody(
    val name: String,
    @Nullable val nit: String?,
    @Nullable val phone: String?,
    // client_type rige impuestos y precios en el ERP: no se adivina desde el
    // chat. Sin valor, el ERP aplica su default ('CF').
    val status: String = "active",
)

/** POST /api/quotes (QuoteDtos.Request del ERP). */
@Serdeable
data class CreateQuoteBody(
    val partyType: String,
    val clientId: Long,
    @Nullable val clientName: String?,
    @Nullable val clientNit: String?,
    @Nullable val clientEmail: String?,
    @Nullable val validUntil: String?,
    val createdBy: String,
    val items: List<CreateQuoteItem>,
    val origin: String,
    val channel: String,
    val conversationRef: String,
)

@Serdeable
data class CreateQuoteItem(
    @Nullable val productId: Long?,
    @Nullable val itemName: String?,
    @Nullable val uom: String?,
    val quantity: BigDecimal,
    @Nullable val unitPrice: BigDecimal?,
    @Nullable val discount: BigDecimal?,
    @Nullable val dimensions: Dimensions? = null,
)

/** POST /api/quotes/{id}/client-approve | client-reject (QuoteDtos.ClientDecisionRequest). */
@Serdeable
data class ClientDecisionBody(val version: Int, @Nullable val reasonCode: String?, @Nullable val note: String?, val actor: String)

@Serdeable
data class ClientReasonBody(@Nullable val reasonCode: String?, @Nullable val note: String?)

/** Quien hace la operacion en el ERP (bitacora). */
@Serdeable
data class ActorBody(val actor: String)

/** El cuerpo de error del ERP (ApiError). */
@Serdeable
data class ErpApiError(
    @Nullable val message: String? = null,
    /** En los 403: PERMISSION_DENIED, PERMISSION_UNMAPPED o MODULE_NOT_ENABLED. */
    @Nullable val code: String? = null,
)

/** POST /api/quotes/{id}/notes (QuoteDtos.NoteRequest del ERP). */
@Serdeable
data class NoteBody(val note: String, @Nullable val actor: String?)

/** PUT /api/quotes/{id} (QuoteDtos.UpdateRequest del ERP). */
@Serdeable
data class UpdateQuoteBody(
    val validUntil: String,
    @Nullable val notes: String?,
    @Nullable val profitCalcType: String?,
    @Nullable val profitValue: BigDecimal?,
    val items: List<UpdateQuoteItem>,
    /** null = el ERP conserva la que tenga. */
    @Nullable val deliveryAddress: String? = null,
)

@Serdeable
data class UpdateQuoteItem(
    @Nullable val id: Long?,
    @Nullable val description: String?,
    val quantity: BigDecimal,
    @Nullable val unitPrice: BigDecimal?,
    @Nullable val discount: BigDecimal?,
    @Nullable val productId: Long?,
    @Nullable val uom: String?,
    @Nullable val dimensions: Dimensions? = null,
)

@Serdeable
data class PreviewRequest(val customerId: Long?, val lines: List<QuoteLineRequest>)

@Serdeable
data class IssueRequest(val customerId: Long?, val lines: List<QuoteLineRequest>, val expectedTotal: BigDecimal)

/**
 * Implementacion HTTP de [ErpClient].
 *
 * TODO(rutas por validar): ninguna de las rutas de abajo esta confirmada
 * contra maya-erp-services. Estan aisladas aqui justamente para que ajustarlas
 * sea tocar este archivo y nada mas.
 */
@Singleton
open class ErpHttpClient(
    private val provider: ErpHttpClientProvider,
    private val tokens: ErpTokenService,
    private val config: ErpConfiguration,
) : ErpClient {

    override fun searchProducts(
        tenantId: Long,
        conversationId: Long,
        query: String,
        limit: Int,
    ): List<ProductSummary> {
        // Validada: ProductController → Page<ProductResponse>.
        val uri = UriBuilder.of("/api/products")
            .queryParam("search", query)
            .queryParam("size", limit)
            .build()
        return pagina(HttpRequest.GET<Any>(uri), tenantId, conversationId, ErpProduct::class.java)
            .map { it.resumen() }
    }

    override fun getStock(tenantId: Long, conversationId: Long, productId: Long): StockInfo? {
        // Validada: StockController → List<StockRow>, una fila por sucursal/lote.
        val uri = UriBuilder.of("/api/stock").queryParam("productId", productId).build()
        val filas = lista(HttpRequest.GET<Any>(uri), tenantId, conversationId, ErpStockRow::class.java)
        // Lo disponible, no la cantidad: un lote vencido o en cuarentena no se ofrece.
        val total = filas.fold(BigDecimal.ZERO) { acc, f -> acc + (f.available ?: f.quantity ?: BigDecimal.ZERO) }
        val sucursales = filas.filter { (it.available ?: it.quantity ?: BigDecimal.ZERO).signum() > 0 }
            .mapNotNull { it.branchName }.distinct()
        return StockInfo(productId, total, sucursales.singleOrNull())
    }

    // ── Inventario e insumos ─────────────────────────────────────────────

    override fun stockLines(tenantId: Long, conversationId: Long, productId: Long): List<ErpStockLine> {
        val uri = UriBuilder.of("/api/stock").queryParam("productId", productId).build().toString()
        return lista(HttpRequest.GET<Any>(uri), tenantId, conversationId, ErpStockLine::class.java)
    }

    override fun lotsExpiring(tenantId: Long, conversationId: Long, days: Int, query: String?): List<ErpLotBalance> {
        val uri = UriBuilder.of("/api/stock/lots").queryParam("days", days)
            .let { b -> if (!query.isNullOrBlank()) b.queryParam("q", query.trim()) else b }
            .build().toString()
        return lista(HttpRequest.GET<Any>(uri), tenantId, conversationId, ErpLotBalance::class.java)
    }

    override fun stockAlerts(tenantId: Long, conversationId: Long): List<ErpStockAlert> =
        uno(HttpRequest.GET<Any>("/api/stock/alerts"), tenantId, conversationId, ErpStockAlerts::class.java)?.items.orEmpty()

    override fun findLots(tenantId: Long, conversationId: Long, code: String, productId: Long?): List<ErpLotInfo> {
        val uri = UriBuilder.of("/api/stock/lots/find").queryParam("code", code.trim())
            .let { b -> if (productId != null) b.queryParam("productId", productId) else b }
            .build().toString()
        return lista(HttpRequest.GET<Any>(uri), tenantId, conversationId, ErpLotInfo::class.java)
    }

    override fun lotMovements(tenantId: Long, conversationId: Long, lotId: Long): List<ErpLotMovement> =
        lista(HttpRequest.GET<Any>("/api/stock/lots/$lotId/movements"), tenantId, conversationId, ErpLotMovement::class.java)

    override fun lotPatients(tenantId: Long, conversationId: Long, lotId: Long): List<ErpLotPatient> =
        lista(HttpRequest.GET<Any>("$SALUD/lots/$lotId/patients"), tenantId, conversationId, ErpLotPatient::class.java)

    override fun suppliesPreview(tenantId: Long, conversationId: Long, appointmentId: Long, items: List<ErpBatchItem>): ErpBatchPreview =
        uno(HttpRequest.POST("$SALUD/appointments/$appointmentId/supplies/preview", ErpBatchRequest(items)),
            tenantId, conversationId, ErpBatchPreview::class.java)
            ?: throw ErpException("No hay una cita con id $appointmentId")

    override fun suppliesAdd(tenantId: Long, conversationId: Long, appointmentId: Long, items: List<ErpBatchItem>): ErpSuppliesList =
        uno(HttpRequest.POST("$SALUD/appointments/$appointmentId/supplies/batch", ErpBatchRequest(items)),
            tenantId, conversationId, ErpSuppliesList::class.java)
            ?: throw ErpException("No hay una cita con id $appointmentId")

    override fun reorderSuggestions(tenantId: Long, conversationId: Long, days: Int?): List<ErpReorderRow> {
        val uri = UriBuilder.of("/api/stock/reorder")
            .let { b -> if (days != null) b.queryParam("days", days) else b }
            .build().toString()
        return lista(HttpRequest.GET<Any>(uri), tenantId, conversationId, ErpReorderRow::class.java)
    }

    override fun findCustomerByPhone(tenantId: Long, conversationId: Long, phone: String): CustomerSummary? {
        // GET /api/clients/by-phone/{digitos}: el ERP compara solo digitos y
        // por el final, y devuelve 404 si no hay uno (o si hay varios).
        val digitos = phone.filter(Char::isDigit)
        if (digitos.length < 8) return null
        return uno(HttpRequest.GET<Any>("/api/clients/by-phone/$digitos"), tenantId, conversationId, CustomerSummary::class.java)
    }

    override fun createCustomer(tenantId: Long, conversationId: Long, name: String, nit: String?, phone: String?): CustomerSummary {
        val cuerpo = CreateCustomerBody(name = name, nit = nit, phone = phone)
        return uno(HttpRequest.POST("/api/clients", cuerpo), tenantId, conversationId, CustomerSummary::class.java)
            ?: throw ErpException("El ERP no devolvio el cliente creado")
    }

    override fun createLead(tenantId: Long, conversationId: Long, lead: LeadWrite): LeadAck =
        uno(HttpRequest.POST("/api/leads", lead), tenantId, conversationId, LeadAck::class.java)
            ?: throw ErpException("El ERP no devolvio el prospecto registrado")

    override fun previewQuote(
        tenantId: Long,
        conversationId: Long,
        customerId: Long?,
        lines: List<QuoteLineRequest>,
    ): QuotePreview {
        // TODO(ruta por validar): POST /api/quotes/preview
        val req = HttpRequest.POST("/api/quotes/preview", PreviewRequest(customerId, lines))
        return uno(req, tenantId, conversationId, QuotePreview::class.java)
            ?: throw ErpException("El ERP no devolvio previsualizacion de la cotizacion")
    }

    override fun issueQuote(
        tenantId: Long,
        conversationId: Long,
        customerId: Long?,
        lines: List<QuoteLineRequest>,
        expectedTotal: BigDecimal,
        idempotencyKey: String,
    ): IssuedQuote {
        // TODO(ruta por validar): POST /api/quotes
        val req = HttpRequest.POST("/api/quotes", IssueRequest(customerId, lines, expectedTotal))
            // La llave viaja tambien al ERP: que este servicio no repita la
            // operacion no impide que un reintento de red la duplique alla.
            .header(CABECERA_IDEMPOTENCIA, idempotencyKey)
        return uno(req, tenantId, conversationId, IssuedQuote::class.java)
            ?: throw ErpException("El ERP no devolvio la cotizacion emitida")
    }

    override fun getCompany(tenantId: Long, conversationId: Long): CompanyInfo? {
        // Validada: CompanyController → {id, name, nit, plan, status}.
        return uno(HttpRequest.GET<Any>("/api/company"), tenantId, conversationId, CompanyInfo::class.java)
    }

    // ── plantillas de calculo (TemplateController del ERP) ──

    override fun templateByProduct(tenantId: Long, conversationId: Long, productId: Long): ProductTemplate? =
        // 404 si el producto no tiene plantilla activa → null.
        uno(HttpRequest.GET<Any>("/api/product-templates/by-product/$productId"), tenantId, conversationId, ProductTemplate::class.java)

    override fun addTemplateItem(tenantId: Long, conversationId: Long, quoteId: Long, item: TemplateItemWrite): ErpQuote =
        uno(HttpRequest.POST("/api/quotes/$quoteId/template-items", item), tenantId, conversationId, ErpQuote::class.java)
            ?: throw ErpException("El ERP no devolvió la cotización")

    override fun recalcTemplateItem(tenantId: Long, conversationId: Long, quoteId: Long, itemId: Long, item: TemplateItemWrite): ErpQuote =
        uno(HttpRequest.PUT("/api/quotes/$quoteId/template-items/$itemId", item), tenantId, conversationId, ErpQuote::class.java)
            ?: throw ErpException("El ERP no devolvió la cotización")

    override fun aiLimit(tenantId: Long, conversationId: Long): AiLimit? =
        // AiLimitController del ERP: lo que el plan de la empresa permite por mes.
        uno(HttpRequest.GET<Any>("/api/company/ai-limit"), tenantId, conversationId, AiLimit::class.java)

    override fun capabilities(tenantId: Long): ErpCapabilities? =
        // CapabilitiesController del ERP; un ERP anterior responde 404 → null (no se filtra).
        uno(HttpRequest.GET<Any>("/api/auth/capabilities"), tenantId, SIN_CONVERSACION, ErpCapabilities::class.java)

    override fun leer(tenantId: Long, conversationId: Long, ruta: String, consulta: Map<String, String>): String? {
        require(ruta.startsWith("/api/")) { "Ruta de lectura fuera de la API: $ruta" }
        val uri = consulta.entries.fold(UriBuilder.of(ruta)) { b, (k, v) -> b.queryParam(k, v) }.build().toString()
        return uno(HttpRequest.GET<Any>(uri), tenantId, conversationId, String::class.java)
    }

    override fun escribir(
        tenantId: Long,
        conversationId: Long,
        metodo: String,
        ruta: String,
        cuerpo: Map<String, Any?>,
        herramienta: String,
        idempotencyKey: String,
        autorizacion: Long?,
    ): String? {
        require(ruta.startsWith("/api/")) { "Ruta de escritura fuera de la API: $ruta" }
        val req = when (metodo.uppercase()) {
            "POST" -> HttpRequest.POST(ruta, cuerpo)
            "PUT" -> HttpRequest.PUT(ruta, cuerpo)
            "PATCH" -> HttpRequest.PATCH(ruta, cuerpo)
            else -> throw ErpException("Metodo de escritura no admitido: $metodo")
        }
            .header(CABECERA_IDEMPOTENCIA, idempotencyKey)
            // La bitacora del ERP anota con que herramienta lo hizo TINO.
            .header(CABECERA_HERRAMIENTA, herramienta)
        // Y, si hizo falta, que superior lo autorizo.
        autorizacion?.let { req.header(CABECERA_AUTORIZACION, it.toString()) }
        return uno(req, tenantId, conversationId, String::class.java)
    }

    override fun evaluarAutorizacion(tenantId: Long, conversationId: Long, consulta: ErpAuthEvaluate): ErpAuthEvaluation =
        uno(HttpRequest.POST("/api/authorizations/evaluate", consulta), tenantId, conversationId, ErpAuthEvaluation::class.java)
            ?: throw ErpException("El ERP no tiene configuradas las autorizaciones de ${consulta.type}")

    override fun pedirAutorizacion(tenantId: Long, conversationId: Long, solicitud: ErpAuthCreate, herramienta: String): ErpAuthorization =
        uno(
            HttpRequest.POST("/api/authorizations", solicitud).header(CABECERA_HERRAMIENTA, herramienta),
            tenantId, conversationId, ErpAuthorization::class.java,
        ) ?: throw ErpException("El ERP no tiene configuradas las autorizaciones de ${solicitud.type}")

    override fun verAutorizacion(tenantId: Long, conversationId: Long, id: Long): ErpAuthorization? =
        uno(HttpRequest.GET<Any>("/api/authorizations/$id"), tenantId, conversationId, ErpAuthorization::class.java)

    override fun cancelarAutorizacion(tenantId: Long, conversationId: Long, id: Long, herramienta: String): ErpAuthorization =
        uno(
            HttpRequest.POST("/api/authorizations/$id/cancel", emptyMap<String, Any>()).header(CABECERA_HERRAMIENTA, herramienta),
            tenantId, conversationId, ErpAuthorization::class.java,
        ) ?: throw ErpException("La solicitud de autorización $id ya no existe")

    // ── borrador de cotizacion (validado contra QuoteController/ClientController) ──

    /**
     * Busca clientes tolerando como escribe la gente.
     *
     * `GET /api/clients?search=` solo compara el NOMBRE como subcadena exacta,
     * asi que: (1) cualquier palabra con forma de NIT se prueba en
     * `/api/clients/by-nit/{nit}`, con y sin guion antes del verificador;
     * (2) el resto se busca por la palabra mas larga y se filtra a los que
     * contienen TODAS las palabras, en cualquier orden y sin tildes
     * ("fernando escobar" encuentra "ESCOBAR PÉREZ, Fernando").
     */
    override fun searchCustomers(tenantId: Long, conversationId: Long, query: String, limit: Int): List<CustomerSummary> {
        val palabras = query.trim().split(Regex("[\\s,;]+")).filter { it.isNotBlank() }
        val nits = palabras.filter(::pareceNit)
        val nombre = palabras.filterNot(::pareceNit).filter { it.length >= 2 }

        val porNit = nits.asSequence()
            .flatMap { variantesNit(it).asSequence() }
            .distinct()
            .firstNotNullOfOrNull { nit ->
                uno(
                    HttpRequest.GET<Any>(UriBuilder.of("/api/clients/by-nit").path(nit).build()),
                    tenantId, conversationId, CustomerSummary::class.java,
                )
            }

        val porNombre = if (porNit != null || nombre.isEmpty()) emptyList() else {
            val ancla = nombre.maxBy { it.length }
            val uri = UriBuilder.of("/api/clients").queryParam("search", ancla).queryParam("size", 50).build()
            val claves = nombre.map(::normalizar)
            pagina(HttpRequest.GET<Any>(uri), tenantId, conversationId, CustomerSummary::class.java)
                .filter { c -> normalizar(c.name).let { n -> claves.all { n.contains(it) } } }
                .take(limit)
        }

        val resultado = listOfNotNull(porNit) + porNombre
        // Sin datos del cliente en el log: solo como se busco y cuanto salio.
        log.info(
            "clientes.buscar nits={} palabras={} por_nit={} encontrados={}",
            nits.size, nombre.size, porNit != null, resultado.size,
        )
        return resultado
    }

    /** Digitos (con a lo sumo un guion y K final) y al menos 6: 1234567-8, 12345678, 1234567K. */
    private fun pareceNit(t: String): Boolean {
        val limpio = t.replace("-", "")
        return limpio.length in 6..15 &&
            limpio.dropLast(1).all(Char::isDigit) &&
            (limpio.last().isDigit() || limpio.last().equals('K', ignoreCase = true))
    }

    private fun variantesNit(t: String): List<String> {
        val limpio = t.replace("-", "").uppercase()
        return listOf(t, limpio, limpio.dropLast(1) + "-" + limpio.last()).distinct()
    }

    private fun normalizar(t: String): String =
        java.text.Normalizer.normalize(t.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")

    override fun getCustomer(tenantId: Long, conversationId: Long, customerId: Long): CustomerSummary? =
        uno(HttpRequest.GET<Any>("/api/clients/$customerId"), tenantId, conversationId, CustomerSummary::class.java)

    override fun getProduct(tenantId: Long, conversationId: Long, productId: Long): ProductSummary? =
        uno(HttpRequest.GET<Any>("/api/products/$productId"), tenantId, conversationId, ErpProduct::class.java)
            ?.resumen()

    override fun categories(tenantId: Long, conversationId: Long): List<CatalogCategory> =
        // CategoryController → List<CategoryResponse> {id, name, icon, parentId}.
        lista(HttpRequest.GET<Any>("/api/categories"), tenantId, conversationId, CatalogCategory::class.java)

    override fun productsInCategory(tenantId: Long, conversationId: Long, categoryId: Long, limit: Int): List<CatalogProduct> {
        // ProductController con categoryId: la categoria y sus subcategorias; solo vendibles.
        val uri = UriBuilder.of("/api/products")
            .queryParam("categoryId", categoryId)
            .queryParam("itemType", "sellable")
            .queryParam("size", limit)
            .build()
        return pagina(HttpRequest.GET<Any>(uri), tenantId, conversationId, ErpProduct::class.java).map { it.catalogo() }
    }

    override fun productImage(tenantId: Long, conversationId: Long, productId: Long, thumb: Boolean): ProductImageData? {
        // ProductImageController: bytes con su Content-Type; 404 si no tiene foto.
        val ruta = "/api/products/$productId/image" + if (thumb) "?size=thumb" else ""
        val r = ejecutar(HttpRequest.GET<Any>(ruta), tenantId, conversationId, MediaType.ALL_TYPE) { decorado ->
            provider.client().toBlocking().exchange(decorado, ByteArray::class.java)
        } ?: return null
        val bytes = r.body() ?: return null
        return ProductImageData(r.contentType.map { it.toString() }.orElse("image/jpeg"), bytes)
    }

    override fun proposeProduct(tenantId: Long, conversationId: Long, propuesta: ProductProposal): ProductSummary =
        uno(HttpRequest.POST("/api/products/proposals", propuesta), tenantId, conversationId, ErpProduct::class.java)
            ?.resumen()
            ?: throw ErpException("El ERP no devolvio el producto propuesto")

    override fun saveQuoteDesign(tenantId: Long, conversationId: Long, quoteId: Long, diseno: QuoteDesignWrite): QuoteDesignAck =
        uno(HttpRequest.PUT("/api/quotes/$quoteId/design", diseno), tenantId, conversationId, QuoteDesignAck::class.java)
            ?: throw ErpException("La cotizacion $quoteId no existe en el ERP")

    override fun createProspectQuote(
        tenantId: Long,
        conversationId: Long,
        customer: CustomerSummary,
        lines: List<QuoteLineWrite>,
        channel: String,
        conversationRef: String,
    ): ErpQuote {
        val cuerpo = CreateQuoteBody(
            partyType = "client",
            clientId = customer.id,
            clientName = customer.name,
            clientNit = customer.nit,
            clientEmail = customer.email,
            // Sin fecha: el ERP aplica la vigencia de la empresa (quotes.validity_days).
            validUntil = null,
            createdBy = CREADO_POR,
            items = lines.map { CreateQuoteItem(it.productId, it.description, it.uom, it.quantity, it.unitPrice, it.discount, it.dimensions) },
            // Con origin=agente el ERP la crea como 'prospecto'.
            origin = "agente",
            channel = channel,
            conversationRef = conversationRef,
        )
        return uno(HttpRequest.POST("/api/quotes", cuerpo), tenantId, conversationId, ErpQuote::class.java)
            ?: throw ErpException("El ERP no devolvio la cotizacion creada")
    }

    override fun getQuote(tenantId: Long, conversationId: Long, quoteId: Long): ErpQuote? =
        uno(HttpRequest.GET<Any>("/api/quotes/$quoteId"), tenantId, conversationId, ErpQuote::class.java)

    override fun getClientPrices(tenantId: Long, conversationId: Long, quoteId: Long): ErpClientPrices? =
        uno(HttpRequest.GET<Any>("/api/quotes/$quoteId/client-prices"), tenantId, conversationId, ErpClientPrices::class.java)

    override fun previewClientPrices(tenantId: Long, conversationId: Long, lines: List<ErpPreviewLine>): ErpPreviewPrices? =
        uno(HttpRequest.POST("/api/quotes/client-prices/preview", ErpPreviewRequest(lines)), tenantId, conversationId, ErpPreviewPrices::class.java)

    override fun previewClientPricesBatch(tenantId: Long, conversationId: Long, scenarios: List<ErpPreviewScenario>): List<ErpScenarioPrices> =
        uno(
            HttpRequest.POST("/api/quotes/client-prices/preview/batch", ErpPreviewBatchRequest(scenarios)),
            tenantId, conversationId, ErpPreviewBatch::class.java,
        )?.scenarios ?: throw ErpException("El ERP no devolvió la vista previa de precios")

    override fun finalizeQuote(tenantId: Long, conversationId: Long, quoteId: Long): ErpQuote =
        uno(HttpRequest.POST("/api/quotes/$quoteId/finalize", ActorBody(CREADO_POR)), tenantId, conversationId, ErpQuote::class.java)
            ?: throw ErpException("La cotizacion $quoteId no existe en el ERP")

    override fun reopenQuote(tenantId: Long, conversationId: Long, quoteId: Long): ErpQuote =
        uno(HttpRequest.POST("/api/quotes/$quoteId/reopen", ActorBody(CREADO_POR)), tenantId, conversationId, ErpQuote::class.java)
            ?: throw ErpException("La cotizacion $quoteId no existe en el ERP")

    override fun quotesByClient(tenantId: Long, conversationId: Long, clientId: Long): List<ErpQuoteSummary> =
        lista(HttpRequest.GET<Any>("/api/quotes/by-client/$clientId?limit=10"), tenantId, conversationId, ErpQuoteSummary::class.java)

    override fun createChangeRequest(
        tenantId: Long,
        conversationId: Long,
        quoteId: Long,
        request: ChangeRequestWrite,
    ): ErpChangeRequest =
        uno(HttpRequest.POST("/api/quotes/$quoteId/change-requests", request), tenantId, conversationId, ErpChangeRequest::class.java)
            ?: throw ErpException("La cotizacion $quoteId no existe en el ERP")

    override fun listChangeRequests(tenantId: Long, conversationId: Long, quoteId: Long): List<ErpChangeRequest> =
        lista(HttpRequest.GET<Any>("/api/quotes/$quoteId/change-requests"), tenantId, conversationId, ErpChangeRequest::class.java)

    override fun clientApprove(tenantId: Long, conversationId: Long, quoteId: Long, version: Int): ErpQuote =
        uno(HttpRequest.POST("/api/quotes/$quoteId/client-approve", ClientDecisionBody(version, null, null, ACTOR_CLIENTE)),
            tenantId, conversationId, ErpQuote::class.java)
            ?: throw ErpException("La cotizacion $quoteId no existe en el ERP")

    override fun clientReject(
        tenantId: Long,
        conversationId: Long,
        quoteId: Long,
        version: Int,
        reasonCode: String?,
        note: String?,
    ): ErpQuote =
        uno(HttpRequest.POST("/api/quotes/$quoteId/client-reject", ClientDecisionBody(version, reasonCode, note, ACTOR_CLIENTE)),
            tenantId, conversationId, ErpQuote::class.java)
            ?: throw ErpException("La cotizacion $quoteId no existe en el ERP")

    override fun clientReason(tenantId: Long, conversationId: Long, quoteId: Long, reasonCode: String?, note: String?): ErpQuote =
        uno(HttpRequest.POST("/api/quotes/$quoteId/client-reason", ClientReasonBody(reasonCode, note)),
            tenantId, conversationId, ErpQuote::class.java)
            ?: throw ErpException("La cotizacion $quoteId no existe en el ERP")

    override fun getQuotePdf(tenantId: Long, conversationId: Long, quoteId: Long): ByteArray? =
        // GET /api/quotes/{id}/pdf: el mismo PDF que el ERP adjunta al correo.
        ejecutar(HttpRequest.GET<Any>("/api/quotes/$quoteId/pdf"), tenantId, conversationId, PDF) { decorado ->
            provider.client().toBlocking().retrieve(decorado, ByteArray::class.java)
        }

    override fun addQuoteNote(tenantId: Long, conversationId: Long, quoteId: Long, note: String) {
        val req = HttpRequest.POST("/api/quotes/$quoteId/notes", NoteBody(note, CREADO_POR))
        ejecutar(req, tenantId, conversationId) { decorado ->
            // 204 sin cuerpo: se pide String solo para fijar el tipo de respuesta.
            provider.client().toBlocking().exchange(decorado, String::class.java)
        }
            ?: throw ErpException("La cotizacion $quoteId no existe en el ERP")
    }

    override fun updateQuoteLines(tenantId: Long, conversationId: Long, quote: ErpQuote, lines: List<QuoteLineWrite>): ErpQuote {
        val cuerpo = UpdateQuoteBody(
            // El PUT exige vigencia; se conserva la que tenga.
            validUntil = quote.validUntil ?: LocalDate.now().plusDays(VIGENCIA_DIAS).toString(),
            notes = quote.notes,
            profitCalcType = quote.profitCalcType,
            profitValue = quote.profitValue,
            items = lines.map { UpdateQuoteItem(it.id, it.description, it.quantity, it.unitPrice, it.discount, it.productId, it.uom, it.dimensions) },
            deliveryAddress = quote.deliveryAddress,
        )
        return uno(HttpRequest.PUT("/api/quotes/${quote.id}", cuerpo), tenantId, conversationId, ErpQuote::class.java)
            ?: throw ErpException("El ERP no devolvio la cotizacion actualizada")
    }

    // ── plomeria ────────────────────────────────────────────────────────────

    // ── Stackline Salud (agenda) ─────────────────────────────────────────

    override fun saludTypes(tenantId: Long, conversationId: Long): List<SaludAppointmentType> =
        lista(HttpRequest.GET<Any>("$SALUD/appointment-types"), tenantId, conversationId, SaludAppointmentType::class.java)

    override fun saludProfessionals(tenantId: Long, conversationId: Long): List<SaludProfessional> =
        lista(HttpRequest.GET<Any>("$SALUD/professionals"), tenantId, conversationId, SaludProfessional::class.java)

    override fun saludAvailability(
        tenantId: Long, conversationId: Long, professionalId: Long, date: String, typeId: Long,
    ): SaludAvailability? {
        val uri = UriBuilder.of("$SALUD/availability")
            .queryParam("professionalId", professionalId)
            .queryParam("date", date)
            .queryParam("typeId", typeId)
            .build().toString()
        return uno(HttpRequest.GET<Any>(uri), tenantId, conversationId, SaludAvailability::class.java)
    }

    override fun saludAppointments(
        tenantId: Long, conversationId: Long, patientId: Long?, from: String, to: String,
    ): List<SaludAppointment> {
        val uri = UriBuilder.of("$SALUD/appointments")
            .queryParam("from", from)
            .queryParam("to", to)
            .let { b -> if (patientId != null) b.queryParam("patientId", patientId) else b }
            .build().toString()
        return lista(HttpRequest.GET<Any>(uri), tenantId, conversationId, SaludAppointment::class.java)
    }

    override fun saludAppointment(tenantId: Long, conversationId: Long, appointmentId: Long): SaludAppointment? =
        uno(HttpRequest.GET<Any>("$SALUD/appointments/$appointmentId"), tenantId, conversationId, SaludAppointment::class.java)

    override fun saludCreateAppointment(tenantId: Long, conversationId: Long, cita: SaludAppointmentWrite): SaludAppointment =
        uno(HttpRequest.POST("$SALUD/appointments", cita), tenantId, conversationId, SaludAppointment::class.java)
            ?: throw ErpException("El ERP no devolvio la cita creada")

    override fun saludReschedule(
        tenantId: Long, conversationId: Long, appointmentId: Long, cambio: SaludRescheduleWrite,
    ): SaludAppointment =
        uno(HttpRequest.PUT("$SALUD/appointments/$appointmentId/schedule", cambio), tenantId, conversationId, SaludAppointment::class.java)
            ?: throw ErpException("No existe la cita $appointmentId")

    override fun saludChangeStatus(
        tenantId: Long, conversationId: Long, appointmentId: Long, cambio: SaludStatusWrite,
    ): SaludAppointment =
        uno(HttpRequest.POST("$SALUD/appointments/$appointmentId/status", cambio), tenantId, conversationId, SaludAppointment::class.java)
            ?: throw ErpException("No existe la cita $appointmentId")

    override fun saludFollowUpFeedback(
        tenantId: Long, conversationId: Long, followUpId: Long, respuesta: SaludFeedbackWrite,
    ): SaludFeedbackResult =
        uno(HttpRequest.POST("$SALUD/follow-ups/$followUpId/feedback", respuesta), tenantId, conversationId, SaludFeedbackResult::class.java)
            ?: throw ErpException("No existe el control $followUpId")

    override fun saludCandidates(tenantId: Long, conversationId: Long, query: String): List<SaludCandidate> {
        val uri = UriBuilder.of("$SALUD/patients/candidates").queryParam("q", query).build().toString()
        return lista(HttpRequest.GET<Any>(uri), tenantId, conversationId, SaludCandidate::class.java)
    }

    override fun saludCreatePatient(tenantId: Long, conversationId: Long, alta: SaludPatientCreate): SaludPatientDetail =
        uno(HttpRequest.POST("$SALUD/patients", alta), tenantId, conversationId, SaludPatientDetail::class.java)
            ?: throw ErpException("El ERP no devolvio el paciente creado")

    override fun saludPatientFromClient(
        tenantId: Long, conversationId: Long, clientId: Long, alta: SaludPatientFromClient,
    ): SaludPatientDetail =
        uno(HttpRequest.POST("$SALUD/patients/from-client/$clientId", alta), tenantId, conversationId, SaludPatientDetail::class.java)
            ?: throw ErpException("No existe el cliente $clientId")

    override fun attachment(tenantId: Long, conversationId: Long, attachmentId: Long): ByteArray? {
        // AgentAttachmentController: bytes con su Content-Type; 404 si no existe o vencio.
        val r = ejecutar(HttpRequest.GET<Any>("/api/agent/attachments/$attachmentId"), tenantId, conversationId, MediaType.ALL_TYPE) { decorado ->
            provider.client().toBlocking().exchange(decorado, ByteArray::class.java)
        } ?: return null
        return r.body()
    }

    override fun searchSuppliers(tenantId: Long, conversationId: Long, query: String, limit: Int): List<ErpSupplier> {
        // SupplierController → Page<SupplierDtos.Response>; busca por nombre.
        val uri = UriBuilder.of("/api/suppliers").queryParam("search", query).queryParam("size", limit).build()
        return pagina(HttpRequest.GET<Any>(uri), tenantId, conversationId, ErpSupplier::class.java)
    }

    override fun productsBySupplier(tenantId: Long, conversationId: Long, supplierId: Long): List<ProductSummary> =
        // ProductController → List<ProductResponse> de los productos con ese proveedor.
        lista(HttpRequest.GET<Any>("/api/products/by-supplier/$supplierId"), tenantId, conversationId, ErpProduct::class.java)
            .map { it.resumen() }

    override fun purchasePreview(tenantId: Long, conversationId: Long, request: ErpPurchaseRequest): ErpPurchasePreview =
        uno(HttpRequest.POST("/api/purchase-invoices/register/preview", request), tenantId, conversationId, ErpPurchasePreview::class.java)
            ?: throw ErpException("El ERP no devolvio la vista previa de la compra")

    override fun purchaseRegister(tenantId: Long, conversationId: Long, request: ErpPurchaseRequest): ErpPurchaseRegistered =
        uno(HttpRequest.POST("/api/purchase-invoices/register", request), tenantId, conversationId, ErpPurchaseRegistered::class.java)
            ?: throw ErpException("El ERP no devolvio la compra registrada")

    /**
     * Toda peticion lleva empresa y conversacion, aunque la URL ya las
     * implicara: es lo que permite al ERP auditar en nombre de quien actuo el
     * agente, y lo que hace evidente en el codigo si alguna llamada se fuera
     * sin empresa.
     */
    private fun <T : Any> decorar(
        req: MutableHttpRequest<T>,
        tenantId: Long,
        conversationId: Long,
        acepta: MediaType = MediaType.APPLICATION_JSON_TYPE,
    ) = req
        .header(CABECERA_TENANT, tenantId.toString())
        .header(CABECERA_CONVERSACION, conversationId.toString())
        .header("X-Agent-Service", "agents-services")
        // Con usuario (widget del ERP) se consulta como el; si no, con el token
        // de servicio de ESA empresa.
        .bearerAuth(ErpUserToken.get() ?: tokens.currentToken(tenantId))
        .contentType(MediaType.APPLICATION_JSON)
        .accept(acepta)

    private fun <T : Any, R : Any> uno(req: MutableHttpRequest<T>, tenantId: Long, conversationId: Long, tipo: Class<R>): R? =
        ejecutar(req, tenantId, conversationId) { decorado ->
            provider.client().toBlocking().retrieve(decorado, tipo)
        }

    private fun <T : Any, R : Any> pagina(
        req: MutableHttpRequest<T>,
        tenantId: Long,
        conversationId: Long,
        tipo: Class<R>,
    ): List<R> =
        ejecutar(req, tenantId, conversationId) { decorado ->
            provider.client().toBlocking().retrieve(decorado, Argument.of(ErpPage::class.java, tipo))
        }?.content.orEmpty().filterIsInstance(tipo)

    private fun <T : Any, R : Any> lista(
        req: MutableHttpRequest<T>,
        tenantId: Long,
        conversationId: Long,
        tipo: Class<R>,
    ): List<R> =
        ejecutar(req, tenantId, conversationId) { decorado ->
            provider.client().toBlocking().retrieve(decorado, Argument.listOf(tipo))
        } ?: emptyList()

    private fun <T : Any, R : Any> ejecutar(
        req: MutableHttpRequest<T>,
        tenantId: Long,
        conversationId: Long,
        acepta: MediaType = MediaType.APPLICATION_JSON_TYPE,
        llamada: (MutableHttpRequest<T>) -> R,
    ): R? {
        return try {
            llamada(decorar(req, tenantId, conversationId, acepta))
        } catch (e: HttpClientResponseException) {
            when (e.status) {
                HttpStatus.NOT_FOUND -> null
                // Sin permiso o sin el modulo en el plan: el mensaje del ERP ya
                // dice que falta; el modelo lo recibe para explicarlo, no para reintentar.
                HttpStatus.FORBIDDEN -> throw prohibido(e, req.path, ErpUserToken.get() != null)
                HttpStatus.UNAUTHORIZED -> if (ErpUserToken.get() != null) {
                    // Con el token del usuario no hay nada que renovar: vencio su sesion.
                    throw ErpException("La sesion del usuario en el ERP vencio", e)
                } else {
                    // Un 401 casi siempre es el token vencido antes de tiempo.
                    // Se descarta y se reintenta UNA vez; si vuelve a fallar es
                    // credencial mala y repetir no arregla nada.
                    tokens.invalidate(tenantId)
                    log.warn("el ERP devolvio 401; se renueva el token y se reintenta una vez")
                    try {
                        llamada(decorar(req, tenantId, conversationId, acepta))
                    } catch (segundo: HttpClientResponseException) {
                        throw ErpException("El ERP rechazo la credencial del servicio", segundo)
                    }
                }
                // Regla de negocio del ERP (409): su mensaje explica el motivo y
                // le sirve al modelo para decirselo al cliente.
                HttpStatus.CONFLICT, HttpStatus.BAD_REQUEST -> throw ErpException(
                    e.response.getBody(ErpApiError::class.java).orElse(null)?.message
                        ?: "El ERP rechazo la operacion en ${req.path}",
                    e,
                )
                else -> throw ErpException("El ERP respondio ${e.status.code} en ${req.path}", e)
            }
        } catch (e: ErpException) {
            // Ya trae un mensaje claro (p. ej. falta de credencial): no se envuelve.
            throw e
        } catch (e: Exception) {
            // La causa va en el mensaje: sin ella, "no se pudo hablar" no
            // distingue un ERP caido de una respuesta que no se pudo leer.
            throw ErpException(
                "No se pudo hablar con el ERP en ${req.path}: ${e.javaClass.simpleName} ${e.message.orEmpty().take(300)}",
                e,
            )
        }
    }

    private fun prohibido(e: HttpClientResponseException, ruta: String, conUsuario: Boolean): ErpForbiddenException {
        val cuerpo = runCatching { e.response.getBody(ErpApiError::class.java).orElse(null) }.getOrNull()
        log.info("el ERP nego {} ({}, {}): {}", ruta, cuerpo?.code ?: "403", if (conUsuario) "usuario" else "asistente", cuerpo?.message)
        return ErpForbiddenException(mensajeProhibido(cuerpo?.code, cuerpo?.message, conUsuario), e, cuerpo?.code)
    }

    companion object {
        /** Llamadas que no son de una conversacion (las capacidades del turno). */
        const val SIN_CONVERSACION = 0L
        const val CABECERA_TENANT = "X-Tenant-Id"
        const val CABECERA_CONVERSACION = "X-Conversation-Id"
        const val CABECERA_HERRAMIENTA = "X-Agent-Tool"
        const val CABECERA_AUTORIZACION = "X-Agent-Authorization"
        const val CABECERA_IDEMPOTENCIA = "Idempotency-Key"
        /** Vigencia por defecto de un prospecto; el vendedor la ajusta al revisar. */
        const val VIGENCIA_DIAS = 15L
        const val CREADO_POR = "Asistente Tino"
        const val ACTOR_CLIENTE = "Cliente (WhatsApp, vía Tino)"
        const val SALUD = "/api/salud"
        private val PDF = MediaType("application/pdf")
        private val log = LoggerFactory.getLogger(ErpHttpClient::class.java)

        const val MODULO_NO_INCLUIDO = "MODULE_NOT_ENABLED"

        /**
         * Lo que el modelo recibe cuando el ERP responde 403. Con usuario, el
         * mensaje del ERP ya le habla a esa persona («No tienes permiso para…
         * Pídeselo al administrador»). Con el asistente al otro lado hay un
         * cliente: no le toca pedir permisos, sino que lo atienda un asesor.
         */
        fun mensajeProhibido(code: String?, mensaje: String?, conUsuario: Boolean): String {
            val plan = code == MODULO_NO_INCLUIDO
            if (conUsuario) {
                val delErp = mensaje?.trim()?.takeIf { it.isNotEmpty() }
                    ?: if (plan) "El plan de tu empresa no incluye este modulo." else "Tu rol no tiene permiso para esto."
                return "$delErp No lo reintentes ni busques otra forma: explicaselo asi."
            }
            return if (plan) {
                "El plan de la empresa no incluye esta funcion. No lo reintentes: dile al cliente que un asesor lo atendera."
            } else {
                "La empresa no le dio permiso al asistente para esto. No lo reintentes: dile al cliente que un asesor lo atendera."
            }
        }
    }
}

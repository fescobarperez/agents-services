package com.erp_maya.agent.erp.domain

import io.micronaut.core.annotation.Nullable
import io.micronaut.serde.annotation.Serdeable
import java.math.BigDecimal

/**
 * Registro de una factura de compra en el ERP
 * (`POST /api/purchase-invoices/register[/preview]`). El mismo cuerpo para la
 * vista previa y para el registro.
 */
@Serdeable
data class ErpPurchaseRequest(
    val supplier: ErpPurchaseSupplierRef,
    @Nullable val docNumber: String? = null,
    @Nullable val felAuthorization: String? = null,
    @Nullable val invoiceDate: String? = null,
    @Nullable val dueDate: String? = null,
    @Nullable val branchId: Long? = null,
    @Nullable val pricesIncludeTax: Boolean? = null,
    val lines: List<ErpPurchaseLine>,
    @Nullable val taxes: List<ErpPurchaseTax>? = null,
    @Nullable val total: BigDecimal? = null,
    @Nullable val attachmentId: Long? = null,
    @Nullable val notes: String? = null,
)

@Serdeable
data class ErpPurchaseSupplierRef(
    @Nullable val id: Long? = null,
    @Nullable val name: String? = null,
    @Nullable val nit: String? = null,
)

@Serdeable
data class ErpPurchaseNewProduct(val name: String, @Nullable val unit: String? = null, @Nullable val categoryId: Long? = null)

@Serdeable
data class ErpPurchaseLine(
    @Nullable val productId: Long? = null,
    @Nullable val newProduct: ErpPurchaseNewProduct? = null,
    @Nullable val skip: Boolean? = null,
    @Nullable val description: String? = null,
    @Nullable val supplierCode: String? = null,
    val quantity: BigDecimal,
    @Nullable val unitPrice: BigDecimal? = null,
    @Nullable val discount: BigDecimal? = null,
    @Nullable val lineTotal: BigDecimal? = null,
    @Nullable val lot: String? = null,
    @Nullable val expiry: String? = null,
)

@Serdeable
data class ErpPurchaseTax(
    val code: String,
    @Nullable val name: String? = null,
    @Nullable val rate: BigDecimal? = null,
    @Nullable val base: BigDecimal? = null,
    val amount: BigDecimal,
)

@Serdeable
data class ErpPurchasePreview(
    val supplier: ErpPurchaseSupplierView,
    @Nullable val docNumber: String? = null,
    @Nullable val felAuthorization: String? = null,
    @Nullable val invoiceDate: String? = null,
    @Nullable val dueDate: String? = null,
    @Nullable val branch: ErpBranchView? = null,
    val branches: List<ErpBranchView> = emptyList(),
    val pricesIncludeTax: Boolean = true,
    val costIncludesTax: Boolean = false,
    val lines: List<ErpPurchaseLineView> = emptyList(),
    val taxes: List<ErpPurchaseTaxView> = emptyList(),
    val linesTotal: BigDecimal = BigDecimal.ZERO,
    val subtotal: BigDecimal = BigDecimal.ZERO,
    val taxTotal: BigDecimal = BigDecimal.ZERO,
    val total: BigDecimal = BigDecimal.ZERO,
    val inventoryCost: BigDecimal = BigDecimal.ZERO,
    @Nullable val duplicateInvoiceId: Long? = null,
    @Nullable val attachmentId: Long? = null,
    val errors: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val ready: Boolean = false,
)

@Serdeable
data class ErpPurchaseSupplierView(
    @Nullable val id: Long? = null,
    @Nullable val name: String? = null,
    @Nullable val nit: String? = null,
    val status: String = "missing",
    @Nullable val paymentTerms: String? = null,
)

@Serdeable
data class ErpBranchView(val id: Long, val name: String)

@Serdeable
data class ErpPurchaseLineView(
    val index: Int,
    @Nullable val productId: Long? = null,
    @Nullable val productName: String? = null,
    @Nullable val productSku: String? = null,
    @Nullable val unit: String? = null,
    val action: String = "missing",
    @Nullable val description: String? = null,
    @Nullable val supplierCode: String? = null,
    val quantity: BigDecimal = BigDecimal.ZERO,
    val unitPrice: BigDecimal = BigDecimal.ZERO,
    @Nullable val discount: BigDecimal? = null,
    val lineTotal: BigDecimal = BigDecimal.ZERO,
    @Nullable val unitCost: BigDecimal? = null,
    val lotControl: String = "none",
    @Nullable val lot: String? = null,
    @Nullable val expiry: String? = null,
    val problems: List<String> = emptyList(),
)

@Serdeable
data class ErpPurchaseTaxView(
    val code: String,
    @Nullable val name: String? = null,
    @Nullable val rate: BigDecimal? = null,
    @Nullable val base: BigDecimal? = null,
    val amount: BigDecimal = BigDecimal.ZERO,
    val recoverable: Boolean = false,
)

@Serdeable
data class ErpPurchaseRegistered(
    val invoiceId: Long,
    val docNumber: String,
    val supplierId: Long,
    val supplierName: String,
    val supplierCreated: Boolean = false,
    @Nullable val purchaseOrderId: Long? = null,
    @Nullable val purchaseOrderNumber: String? = null,
    val createdProductIds: List<Long> = emptyList(),
    val receivedLines: Int = 0,
    val subtotal: BigDecimal = BigDecimal.ZERO,
    val taxTotal: BigDecimal = BigDecimal.ZERO,
    val total: BigDecimal = BigDecimal.ZERO,
)

/** Proveedor del ERP (`GET /api/suppliers`). */
@Serdeable
data class ErpSupplier(
    val id: Long,
    val name: String,
    @Nullable val nit: String? = null,
    @Nullable val paymentTerms: String? = null,
)

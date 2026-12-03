package com.erp_maya.agent.compra

import com.erp_maya.agent.api.dto.AgentEvent
import com.erp_maya.agent.api.service.PanelCards
import com.erp_maya.agent.erp.domain.ErpPurchasePreview
import com.erp_maya.agent.erp.domain.ErpPurchaseRegistered

/**
 * La compra en el panel de trabajo. Como las demas tarjetas, sale de los
 * DATOS del ERP (su vista previa), no del texto del modelo.
 *
 * A diferencia de las de cotizacion, el panel la edita: por eso trae, ademas
 * de las etiquetas ya formateadas, los valores crudos y la `version` que debe
 * devolver con los cambios.
 */
object CompraCards {

    const val CARD = "purchase_preview"

    fun previo(b: CompraBorrador, p: ErpPurchasePreview) = AgentEvent.Card(
        card = CARD,
        data = mapOf(
            "status" to "draft",
            "version" to b.version,
            "ready" to p.ready,
            "attachment_id" to b.adjuntoId,
            "supplier" to mapOf(
                "id" to p.supplier.id,
                "name" to p.supplier.name,
                "nit" to p.supplier.nit,
                "status" to p.supplier.status,
            ),
            "doc_number" to p.docNumber,
            "fel_authorization" to p.felAuthorization,
            "invoice_date" to p.invoiceDate,
            "due_date" to p.dueDate,
            "branch_id" to p.branch?.id,
            "branches" to p.branches.map { mapOf("id" to it.id, "name" to it.name) },
            "prices_include_tax" to p.pricesIncludeTax,
            "cost_includes_tax" to p.costIncludesTax,
            "lines" to p.lines.map { l ->
                val linea = b.lineas.getOrNull(l.index)
                mapOf(
                    "index" to l.index,
                    "description" to l.description,
                    "code" to l.supplierCode,
                    "qty" to l.quantity,
                    "qty_label" to PanelCards.cantidad(l.quantity),
                    "unit" to (l.unit ?: linea?.unidad),
                    "unit_price" to l.unitPrice,
                    "unit_price_label" to PanelCards.monto(l.unitPrice),
                    "line_total" to l.lineTotal,
                    "line_total_label" to PanelCards.monto(l.lineTotal),
                    "unit_cost_label" to l.unitCost?.let(PanelCards::monto),
                    "action" to l.action,
                    "product_id" to l.productId,
                    "product_name" to l.productName,
                    "product_sku" to l.productSku,
                    "match" to linea?.coincidencia,
                    "candidates" to linea?.candidatos.orEmpty().map { c -> mapOf("id" to c.id, "name" to c.nombre, "sku" to c.sku) },
                    "lot_control" to l.lotControl,
                    "lot" to l.lot,
                    "expiry" to l.expiry,
                    "problems" to l.problems,
                )
            },
            "taxes" to p.taxes.map { t ->
                mapOf(
                    "code" to t.code,
                    "name" to (t.name ?: t.code),
                    "rate" to t.rate,
                    "amount_label" to PanelCards.monto(t.amount),
                    "recoverable" to t.recoverable,
                )
            },
            "lines_total_label" to PanelCards.monto(p.linesTotal),
            "subtotal_label" to PanelCards.monto(p.subtotal),
            "tax_total_label" to PanelCards.monto(p.taxTotal),
            "total" to p.total,
            "total_label" to PanelCards.monto(p.total),
            "inventory_cost_label" to PanelCards.monto(p.inventoryCost),
            "duplicate_invoice_id" to p.duplicateInvoiceId,
            "errors" to p.errors,
            "warnings" to p.warnings,
            "read_quality" to b.legible,
            "read_notes" to b.notasLectura,
        ),
    )

    fun registrada(b: CompraBorrador, r: ErpPurchaseRegistered) = AgentEvent.Card(
        card = CARD,
        data = mapOf(
            "status" to "registered",
            "version" to b.version,
            "invoice_id" to r.invoiceId,
            "doc_number" to r.docNumber,
            "supplier" to mapOf("id" to r.supplierId, "name" to r.supplierName, "created" to r.supplierCreated),
            "purchase_order_id" to r.purchaseOrderId,
            "purchase_order_number" to r.purchaseOrderNumber,
            "created_products" to r.createdProductIds.size,
            "received_lines" to r.receivedLines,
            "subtotal_label" to PanelCards.monto(r.subtotal),
            "tax_total_label" to PanelCards.monto(r.taxTotal),
            "total_label" to PanelCards.monto(r.total),
        ),
    )

    fun descartada() = AgentEvent.Card(card = CARD, data = mapOf("status" to "discarded"))
}

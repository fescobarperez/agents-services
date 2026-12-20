package com.erp_maya.agent.erp.domain

import io.micronaut.core.annotation.Nullable
import io.micronaut.serde.annotation.Serdeable
import java.math.BigDecimal

/*
 * Inventario e insumos tal como los expone el ERP (/api/stock y
 * /api/salud/lots), para las herramientas `insumos.*`. Solo lectura. Las
 * fechas viajan como texto ISO (AAAA-MM-DD o instantes).
 *
 * Que es «disponible», que lote vence, los dias de anticipacion y cuanto
 * reponer lo decide el ERP; aqui solo se leen.
 */

/** GET /api/stock?productId=: una fila por sucursal, ubicacion y lote. */
@Serdeable
data class ErpStockLine(
    val productId: Long,
    @Nullable val sku: String? = null,
    @Nullable val productName: String? = null,
    @Nullable val branchName: String? = null,
    @Nullable val locationName: String? = null,
    @Nullable val quantity: BigDecimal? = null,
    /** Lo que se puede usar: sin lotes vencidos, en cuarentena ni retirados. */
    @Nullable val available: BigDecimal? = null,
    @Nullable val batch: String? = null,
    @Nullable val expiry: String? = null,
    @Nullable val lotId: Long? = null,
    @Nullable val lotStatus: String? = null,
    val expired: Boolean = false,
)

/** GET /api/stock/lots: saldo de un lote en una sucursal y ubicacion. */
@Serdeable
data class ErpLotBalance(
    val lotId: Long,
    val productId: Long,
    @Nullable val sku: String? = null,
    @Nullable val productName: String? = null,
    @Nullable val unit: String? = null,
    @Nullable val code: String? = null,
    @Nullable val expiry: String? = null,
    @Nullable val daysLeft: Long? = null,
    @Nullable val status: String? = null,
    val expired: Boolean = false,
    @Nullable val branchName: String? = null,
    @Nullable val locationName: String? = null,
    val quantity: BigDecimal = BigDecimal.ZERO,
)

/** Un aviso del centro de alertas de inventario (GET /api/stock/alerts). */
@Serdeable
data class ErpStockAlert(
    /** expired · expiring · attention · below_min · reorder. */
    val type: String,
    val productId: Long,
    @Nullable val sku: String? = null,
    @Nullable val productName: String? = null,
    @Nullable val unit: String? = null,
    @Nullable val branchName: String? = null,
    @Nullable val locationName: String? = null,
    @Nullable val lotCode: String? = null,
    @Nullable val expiry: String? = null,
    @Nullable val daysLeft: Long? = null,
    val quantity: BigDecimal = BigDecimal.ZERO,
)

@Serdeable
data class ErpStockAlerts(val items: List<ErpStockAlert> = emptyList())

/** GET /api/stock/lots/find: un lote por su codigo, con lo que queda en total. */
@Serdeable
data class ErpLotInfo(
    val lotId: Long,
    val productId: Long,
    @Nullable val sku: String? = null,
    @Nullable val productName: String? = null,
    @Nullable val unit: String? = null,
    val code: String,
    @Nullable val expiry: String? = null,
    @Nullable val daysLeft: Long? = null,
    @Nullable val status: String? = null,
    val expired: Boolean = false,
    val quantity: BigDecimal = BigDecimal.ZERO,
)

/** GET /api/stock/lots/{id}/movements: una entrada o salida del lote. */
@Serdeable
data class ErpLotMovement(
    val movementType: String,
    val quantity: BigDecimal,
    @Nullable val refType: String? = null,
    @Nullable val refId: String? = null,
    @Nullable val createdAt: String? = null,
    @Nullable val branchName: String? = null,
    @Nullable val locationName: String? = null,
)

/** GET /api/salud/lots/{id}/patients: a quien se le aplico el lote (pide clinical_record). */
@Serdeable
data class ErpLotPatient(
    val appointmentId: Long,
    val startsAt: String,
    val patientName: String,
    @Nullable val recordNumber: String? = null,
    @Nullable val professionalName: String? = null,
    val quantity: BigDecimal,
)

/** GET /api/stock/reorder: que reponer, cuanto y a que ritmo se esta usando. */
@Serdeable
data class ErpReorderRow(
    /** below_min · reorder. */
    val type: String,
    val productId: Long,
    @Nullable val sku: String? = null,
    @Nullable val productName: String? = null,
    @Nullable val unit: String? = null,
    @Nullable val branchName: String? = null,
    @Nullable val locationName: String? = null,
    val available: BigDecimal = BigDecimal.ZERO,
    @Nullable val minQty: BigDecimal? = null,
    @Nullable val reorderQty: BigDecimal? = null,
    val suggested: BigDecimal = BigDecimal.ZERO,
    val consumption: BigDecimal = BigDecimal.ZERO,
    val days: Int = 30,
    @Nullable val coverageDays: BigDecimal? = null,
)

/** Un insumo para la lista de la cita (POST .../supplies/preview y .../supplies/batch). */
@Serdeable
data class ErpBatchItem(val productId: Long, val quantity: BigDecimal)

@Serdeable
data class ErpBatchRequest(val items: List<ErpBatchItem>)

@Serdeable
data class ErpPreviewLot(@Nullable val code: String? = null, @Nullable val expiry: String? = null, val quantity: BigDecimal)

@Serdeable
data class ErpPreviewItem(
    val productId: Long,
    @Nullable val sku: String? = null,
    val productName: String,
    @Nullable val unit: String? = null,
    val quantity: BigDecimal,
    val alreadyListed: BigDecimal = BigDecimal.ZERO,
    val available: BigDecimal = BigDecimal.ZERO,
    val shortage: Boolean = false,
    val lots: List<ErpPreviewLot> = emptyList(),
    val unitPrice: BigDecimal = BigDecimal.ZERO,
    val total: BigDecimal = BigDecimal.ZERO,
    val unitCost: BigDecimal = BigDecimal.ZERO,
    val cost: BigDecimal = BigDecimal.ZERO,
)

/** Lo que se agregaria a la lista de insumos de la cita, sin guardar nada. */
@Serdeable
data class ErpBatchPreview(
    val appointmentId: Long,
    @Nullable val startsAt: String? = null,
    val patientName: String,
    @Nullable val typeName: String? = null,
    @Nullable val branchName: String? = null,
    @Nullable val locationName: String? = null,
    val items: List<ErpPreviewItem> = emptyList(),
    val total: BigDecimal = BigDecimal.ZERO,
    val cost: BigDecimal = BigDecimal.ZERO,
    val warnings: List<String> = emptyList(),
)

/** La lista de insumos de la cita despues de agregar (lo que el modelo necesita). */
@Serdeable
data class ErpSuppliesList(
    val appointmentId: Long,
    val status: String,
    val items: List<ErpSuppliesListItem> = emptyList(),
    val total: BigDecimal = BigDecimal.ZERO,
)

@Serdeable
data class ErpSuppliesListItem(val productName: String, val quantity: BigDecimal, @Nullable val unit: String? = null)

/**
 * El ERP dijo 403: el token (del usuario o del servicio) no tiene ese permiso,
 * o el plan de la empresa no incluye el modulo.
 *
 * @param code el del ERP: PERMISSION_DENIED, PERMISSION_UNMAPPED o MODULE_NOT_ENABLED.
 */
class ErpForbiddenException(mensaje: String, causa: Throwable? = null, val code: String? = null) : ErpException(mensaje, causa)

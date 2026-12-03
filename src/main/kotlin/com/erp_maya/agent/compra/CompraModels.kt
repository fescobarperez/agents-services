package com.erp_maya.agent.compra

import com.fasterxml.jackson.annotation.JsonProperty
import io.micronaut.core.annotation.Nullable
import io.micronaut.serde.annotation.Serdeable
import java.math.BigDecimal

/**
 * La compra que se esta revisando en la conversacion: lo que se leyo de la
 * factura y lo que el usuario corrigio. Vive en el estado del hilo
 * (`SessionState.compra`); el ERP no sabe nada de ella hasta que se registra.
 *
 * Cada cambio sube la `version`: el panel la manda con sus ediciones para no
 * pisar un cambio que no vio.
 */
@Serdeable
data class CompraBorrador(
    val version: Int = 1,
    /** La imagen de la factura en el ERP (agent_attachments). */
    @Nullable val adjuntoId: Long? = null,
    val proveedor: CompraProveedor = CompraProveedor(),
    /** Serie-numero, como se registra. */
    @Nullable val documento: String? = null,
    @Nullable val autorizacion: String? = null,
    /** AAAA-MM-DD. */
    @Nullable val fecha: String? = null,
    @Nullable val vencimiento: String? = null,
    @Nullable val sucursalId: Long? = null,
    /** Los precios impresos incluyen los impuestos; null = que lo deduzca el ERP. */
    @Nullable val preciosConImpuesto: Boolean? = null,
    val lineas: List<CompraLinea> = emptyList(),
    val impuestos: List<CompraImpuesto> = emptyList(),
    /** Total impreso en la factura. */
    @Nullable val total: BigDecimal? = null,
    @Nullable val moneda: String? = null,
    /** Lo que el lector no pudo leer bien o vio raro. */
    @Nullable val notasLectura: String? = null,
    @Nullable val legible: String? = null,
    /** De la ultima vista previa del ERP: si se puede registrar y por que no. */
    val listo: Boolean = false,
    val errores: List<String> = emptyList(),
    @Nullable val totalPrevio: BigDecimal? = null,
    /** Ya se registro: ya no se cambia ni se vuelve a registrar. */
    @Nullable val registrada: CompraRegistrada? = null,
)

@Serdeable
data class CompraRegistrada(
    val facturaId: Long,
    val documento: String,
    val proveedor: String,
    @Nullable val ordenCompra: String? = null,
    val productosNuevos: Int = 0,
    val total: BigDecimal,
)

@Serdeable
data class CompraProveedor(
    @Nullable val id: Long? = null,
    @Nullable val nombre: String? = null,
    @Nullable val nit: String? = null,
)

/**
 * Un renglon. Su producto es uno de tres: existente (`productoId`), nuevo
 * (`nuevo` con el nombre con que se creara) u omitido. Sin ninguno, falta
 * decidir y no se puede registrar.
 */
@Serdeable
data class CompraLinea(
    @Nullable val descripcion: String? = null,
    @Nullable val codigo: String? = null,
    val cantidad: BigDecimal = BigDecimal.ONE,
    @Nullable val unidad: String? = null,
    @Nullable val precioUnitario: BigDecimal? = null,
    @Nullable val descuento: BigDecimal? = null,
    @Nullable val importe: BigDecimal? = null,
    @Nullable val lote: String? = null,
    @Nullable val vence: String? = null,
    @Nullable val productoId: Long? = null,
    @Nullable val productoNombre: String? = null,
    @Nullable val nuevo: String? = null,
    val omitir: Boolean = false,
    /** Productos parecidos cuando no hubo uno claro, para que el usuario elija. */
    val candidatos: List<CompraCandidato> = emptyList(),
    /** Como se eligio el producto: proveedor, codigo, nombre o usuario. */
    @Nullable val coincidencia: String? = null,
)

@Serdeable
data class CompraCandidato(val id: Long, val nombre: String, @Nullable val sku: String? = null)

@Serdeable
data class CompraImpuesto(
    val codigo: String,
    @Nullable val nombre: String? = null,
    @Nullable val tasa: BigDecimal? = null,
    @Nullable val base: BigDecimal? = null,
    val monto: BigDecimal,
)

// ── Lo que devuelve el modelo de vision al leer la factura ──────────────────

@Serdeable
data class FacturaLeida(
    @JsonProperty("es_factura") @Nullable val esFactura: Boolean? = null,
    @JsonProperty("documento_personal") @Nullable val documentoPersonal: Boolean? = null,
    @Nullable val proveedor: FacturaProveedor? = null,
    @Nullable val documento: FacturaDocumento? = null,
    @Nullable val lineas: List<FacturaLinea>? = null,
    @Nullable val impuestos: List<FacturaImpuesto>? = null,
    @JsonProperty("precios_incluyen_impuestos") @Nullable val preciosIncluyenImpuestos: Boolean? = null,
    @Nullable val subtotal: BigDecimal? = null,
    @Nullable val total: BigDecimal? = null,
    @Nullable val legible: String? = null,
    @Nullable val notas: String? = null,
)

@Serdeable
data class FacturaProveedor(
    @Nullable val nombre: String? = null,
    @Nullable val nit: String? = null,
)

@Serdeable
data class FacturaDocumento(
    @Nullable val serie: String? = null,
    @Nullable val numero: String? = null,
    @Nullable val autorizacion: String? = null,
    @Nullable val fecha: String? = null,
    @Nullable val vencimiento: String? = null,
    @Nullable val moneda: String? = null,
)

@Serdeable
data class FacturaLinea(
    @Nullable val codigo: String? = null,
    @Nullable val descripcion: String? = null,
    @Nullable val cantidad: BigDecimal? = null,
    @Nullable val unidad: String? = null,
    @JsonProperty("precio_unitario") @Nullable val precioUnitario: BigDecimal? = null,
    @Nullable val descuento: BigDecimal? = null,
    @Nullable val total: BigDecimal? = null,
    @Nullable val lote: String? = null,
    @Nullable val vence: String? = null,
)

@Serdeable
data class FacturaImpuesto(
    @Nullable val tipo: String? = null,
    @Nullable val nombre: String? = null,
    @Nullable val tasa: BigDecimal? = null,
    @Nullable val base: BigDecimal? = null,
    @Nullable val monto: BigDecimal? = null,
)

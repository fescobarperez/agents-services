package com.erp_maya.agent.insumo

import com.erp_maya.agent.erp.domain.ErpBatchItem
import com.erp_maya.agent.erp.domain.ErpBatchPreview
import com.erp_maya.agent.erp.domain.ErpLotBalance
import com.erp_maya.agent.erp.domain.ErpLotInfo
import com.erp_maya.agent.erp.domain.ErpLotMovement
import com.erp_maya.agent.erp.domain.ErpLotPatient
import com.erp_maya.agent.erp.domain.ErpReorderRow
import com.erp_maya.agent.erp.domain.ErpStockAlert
import com.erp_maya.agent.erp.domain.ErpStockLine
import com.erp_maya.agent.erp.domain.ErpSuppliesList
import io.micronaut.core.annotation.Nullable
import io.micronaut.serde.annotation.Serdeable
import java.math.BigDecimal
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/*
 * Lo que las herramientas `insumos.*` le devuelven al modelo, armado a
 * partir de lo que dice el ERP. Sin red ni base de datos, para probarlo solo.
 *
 * Aqui no se decide nada de negocio: que es disponible, los dias de aviso,
 * cuanto reponer y quien ve pacientes lo resuelve el ERP. Esto solo ordena,
 * recorta y nombra en español para que el modelo conteste sin otra vuelta.
 */

// ── insumos.stock ────────────────────────────────────────────────────────

@Serdeable
data class InsumoLugar(
    val sucursal: String,
    val ubicacion: String,
    @Nullable val lote: String? = null,
    @Nullable val vence: String? = null,
    /** Dias para vencer, contados desde `hoy`; negativo = ya vencio. */
    @Nullable val venceEnDias: Long? = null,
    val cantidad: BigDecimal,
    /** disponible · vencido · cuarentena · retirado. */
    val estado: String,
)

@Serdeable
data class InsumoExistencia(
    val productId: Long,
    val nombre: String,
    @Nullable val sku: String? = null,
    /** Lo que se puede usar o vender. */
    val disponible: BigDecimal,
    /** Lo que hay pero no se puede usar: vencido, en cuarentena o retirado. */
    val noDisponible: BigDecimal,
    val lugares: List<InsumoLugar>,
)

@Serdeable
data class InsumoStock(
    /** La fecha de hoy en la clinica: con ella se leen los vencimientos. */
    val hoy: String,
    val productos: List<InsumoExistencia>,
    @Nullable val nota: String? = null,
)

// ── insumos.por_vencer ───────────────────────────────────────────────────

@Serdeable
data class LoteAviso(
    val producto: String,
    @Nullable val sku: String? = null,
    @Nullable val lote: String? = null,
    @Nullable val vence: String? = null,
    /** Dias para vencer; negativo = ya vencio. */
    @Nullable val dias: Long? = null,
    val cantidad: BigDecimal,
    val sucursal: String,
    val ubicacion: String,
    /** vencido · vence_pronto · atencion. */
    val estado: String,
)

@Serdeable
data class LotesPorVencer(
    val hoy: String,
    /** De donde salen los dias: la configuracion de alertas de la clinica o los que se pidieron. */
    val criterio: String,
    val total: Int,
    val lotes: List<LoteAviso>,
    @Nullable val nota: String? = null,
)

// ── insumos.trazabilidad ─────────────────────────────────────────────────

@Serdeable
data class TrazaMovimiento(
    @Nullable val fecha: String? = null,
    val tipo: String,
    val cantidad: BigDecimal,
    val sucursal: String,
    val ubicacion: String,
    @Nullable val documento: String? = null,
)

@Serdeable
data class TrazaPaciente(
    val fecha: String,
    val paciente: String,
    @Nullable val expediente: String? = null,
    @Nullable val profesional: String? = null,
    val cantidad: BigDecimal,
)

@Serdeable
data class TrazaLote(
    val lote: String,
    val producto: String,
    @Nullable val sku: String? = null,
    @Nullable val vence: String? = null,
    @Nullable val venceEnDias: Long? = null,
    /** activo · cuarentena · retirado · vencido. */
    val estado: String,
    /** Lo que queda del lote, en todas las sucursales. */
    val queda: BigDecimal,
    val entradas: List<TrazaMovimiento>,
    val salidas: List<TrazaMovimiento>,
    /** Nulo cuando el token no puede ver pacientes (ver `pacientesNota`). */
    @Nullable val pacientes: List<TrazaPaciente>? = null,
    @Nullable val pacientesNota: String? = null,
    @Nullable val nota: String? = null,
)

@Serdeable
data class Trazabilidad(val hoy: String, val lotes: List<TrazaLote>)

// ── insumos.sugerir_compra ───────────────────────────────────────────────

@Serdeable
data class Reponer(
    val producto: String,
    @Nullable val sku: String? = null,
    @Nullable val unidad: String? = null,
    val sucursal: String,
    val ubicacion: String,
    val disponible: BigDecimal,
    @Nullable val minimo: BigDecimal? = null,
    @Nullable val reorden: BigDecimal? = null,
    /** Cuanto pedir para volver al punto de reorden (o al minimo). */
    val pedir: BigDecimal,
    /** Lo que se uso en los ultimos `dias` dias ahi. */
    val consumo: BigDecimal,
    /** Para cuantos dias alcanza lo disponible a ese ritmo; nulo si no se uso. */
    @Nullable val alcanzaDias: BigDecimal? = null,
    /** bajo_minimo · reorden. */
    val estado: String,
)

@Serdeable
data class SugerenciaCompra(val dias: Int, val total: Int, val insumos: List<Reponer>, @Nullable val nota: String? = null)

// ── insumos.consumo_preview / insumos.consumo ───────────────────────────

@Serdeable
data class ConsumoLinea(
    val productId: Long,
    val producto: String,
    val cantidad: BigDecimal,
    @Nullable val unidad: String? = null,
    /** De que lotes saldria al cerrar la lista: «L1 (vence 2026-12-11): 2». */
    val lotes: List<String>,
    val disponible: BigDecimal,
    /** Lo que ya estaba en la lista de ese insumo (se suma). */
    val yaEnLista: BigDecimal,
    val alcanza: Boolean,
    val precio: BigDecimal,
    val total: BigDecimal,
    val costo: BigDecimal,
)

/** La previsualizacion: `costo` es el monto que la compuerta compara con el tope. */
@Serdeable
data class ConsumoPreview(
    val citaId: Long,
    val paciente: String,
    @Nullable val tipo: String? = null,
    @Nullable val hora: String? = null,
    val lugar: String,
    val insumos: List<ConsumoLinea>,
    /** Lo que se cobrara por estos insumos al facturar. */
    val total: BigDecimal,
    /** Costo al promedio: lo que mide la escritura. */
    val costo: BigDecimal,
    val avisos: List<String>,
    val siguiente: String,
)

@Serdeable
data class ConsumoHecho(
    val citaId: Long,
    /** pendiente: la lista sigue abierta; la existencia sale cuando se cierre en el ERP. */
    val estadoLista: String,
    val enLista: List<String>,
    val total: BigDecimal,
    val nota: String,
)

object InsumoRules {

    const val MAX_PRODUCTOS = 5
    const val MAX_FILAS = 30
    const val MAX_MOVIMIENTOS = 15
    const val MAX_LOTES = 3
    const val DIAS_MAX = 365

    const val SIN_SUCURSAL = "Todas las sucursales"
    const val BODEGA = "Bodega"
    const val SIN_PERMISO_PACIENTES =
        "Sin permiso para ver pacientes: el usuario o el servicio no tiene acceso al expediente clinico."

    /** Tipos de movimiento del kardex del ERP, dichos en español. */
    private val TIPOS = mapOf(
        "reception" to "recepcion de compra",
        "adjustment" to "ajuste",
        "transfer" to "traslado",
        "sale" to "venta",
        "sale_void" to "anulacion de venta",
        "return" to "devolucion",
        "project_consumption" to "consumo en proyecto",
        "project_return" to "devuelto de un proyecto",
        "expiry_writeoff" to "baja por vencimiento",
        "relocation" to "reacomodo entre bodega y consultorio",
        "clinical_consumption" to "uso en cita",
        "clinical_return" to "devuelto al reabrir la cita",
    )

    fun tipoMovimiento(tipo: String): String = TIPOS[tipo] ?: tipo

    /** «2026-12-01T15:00:00Z» → «2026-12-01». */
    fun fecha(iso: String?): String? = iso?.takeIf { it.length >= 10 }?.substring(0, 10) ?: iso

    fun dias(d: Long?): Int? = d?.coerceIn(1, DIAS_MAX.toLong())?.toInt()

    /** Dias de `hoy` a una fecha ISO; nulo si no hay fecha o no se entiende. */
    fun diasHasta(iso: String?, hoy: LocalDate): Long? =
        fecha(iso)?.let { runCatching { ChronoUnit.DAYS.between(hoy, LocalDate.parse(it)) }.getOrNull() }

    /** Compara sin mayusculas ni tildes. */
    fun coincide(texto: String?, filtro: String?): Boolean {
        if (filtro.isNullOrBlank()) return true
        if (texto == null) return false
        return plano(texto).contains(plano(filtro.trim()))
    }

    private fun plano(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()

    // ── insumos.stock ────────────────────────────────────────────────────

    /** En que estado esta una fila de existencia: solo «disponible» se puede usar. */
    fun estado(l: ErpStockLine): String = when {
        l.expired -> "vencido"
        l.lotStatus != null && l.lotStatus != "activo" -> l.lotStatus
        else -> "disponible"
    }

    fun existencia(productId: Long, nombre: String, sku: String?, lineas: List<ErpStockLine>, hoy: LocalDate): InsumoExistencia {
        val conAlgo = lineas.filter { (it.quantity ?: BigDecimal.ZERO).signum() > 0 }
        val lugares = conAlgo.map { l ->
            val est = estado(l)
            InsumoLugar(
                sucursal = l.branchName ?: SIN_SUCURSAL,
                ubicacion = l.locationName ?: BODEGA,
                lote = l.batch?.takeIf { it.isNotBlank() },
                vence = fecha(l.expiry),
                venceEnDias = diasHasta(l.expiry, hoy),
                cantidad = l.quantity ?: BigDecimal.ZERO,
                estado = est,
            )
        }.sortedWith(compareBy<InsumoLugar>({ it.estado != "disponible" }, { it.vence ?: "9999" }, { it.sucursal }, { it.ubicacion }))
        val disponible = conAlgo.fold(BigDecimal.ZERO) { acc, l -> acc + (l.available ?: if (estado(l) == "disponible") l.quantity ?: BigDecimal.ZERO else BigDecimal.ZERO) }
        val total = conAlgo.fold(BigDecimal.ZERO) { acc, l -> acc + (l.quantity ?: BigDecimal.ZERO) }
        return InsumoExistencia(productId, lineas.firstOrNull()?.productName ?: nombre, lineas.firstOrNull()?.sku ?: sku,
            disponible, (total - disponible).max(BigDecimal.ZERO), lugares)
    }

    // ── insumos.por_vencer ───────────────────────────────────────────────

    private fun estadoVencimiento(dias: Long?, tipo: String? = null): String = when {
        tipo == "expired" || (dias != null && dias < 0) -> "vencido"
        tipo == "attention" -> "atencion"
        else -> "vence_pronto"
    }

    /** Sin dias: los avisos de vencimiento del centro de alertas (con los dias que configuro la clinica). */
    fun desdeAlertas(alertas: List<ErpStockAlert>, filtro: String?, hoy: LocalDate): LotesPorVencer {
        val lotes = alertas
            .filter { it.type == "expired" || it.type == "expiring" || it.type == "attention" }
            .filter { coincide(it.productName, filtro) || coincide(it.sku, filtro) || coincide(it.lotCode, filtro) }
            .sortedWith(compareBy<ErpStockAlert, Long?>(nullsLast()) { it.daysLeft }.thenBy { it.productName })
            .map {
                LoteAviso(it.productName ?: "Producto ${it.productId}", it.sku, it.lotCode, fecha(it.expiry), it.daysLeft,
                    it.quantity, it.branchName ?: SIN_SUCURSAL, it.locationName ?: BODEGA, estadoVencimiento(it.daysLeft, it.type))
            }
        return recortar(hoy, "configuracion de alertas de la clinica (dias por producto o generales)", lotes)
    }

    /** Con dias: los lotes con existencia que vencen en esos dias o menos, incluidos los vencidos. */
    fun desdeLotes(lotes: List<ErpLotBalance>, dias: Int, hoy: LocalDate): LotesPorVencer {
        val filas = lotes
            .filter { it.quantity.signum() > 0 }
            .sortedWith(compareBy<ErpLotBalance, Long?>(nullsLast()) { it.daysLeft }.thenBy { it.productName })
            .map {
                LoteAviso(it.productName ?: "Producto ${it.productId}", it.sku, it.code, fecha(it.expiry), it.daysLeft,
                    it.quantity, it.branchName ?: SIN_SUCURSAL, it.locationName ?: BODEGA,
                    if (it.expired) "vencido" else estadoVencimiento(it.daysLeft))
            }
        return recortar(hoy, "vencen en $dias dias o menos (incluye los vencidos)", filas)
    }

    private fun recortar(hoy: LocalDate, criterio: String, filas: List<LoteAviso>): LotesPorVencer =
        LotesPorVencer(hoy.toString(), criterio, filas.size, filas.take(MAX_FILAS),
            if (filas.size > MAX_FILAS) "Se muestran los $MAX_FILAS mas urgentes de ${filas.size}." else null)

    // ── insumos.trazabilidad ─────────────────────────────────────────────

    private fun documento(m: ErpLotMovement): String? = when {
        m.refId.isNullOrBlank() -> null
        m.refType == "salud_appointment" -> "cita ${m.refId.removePrefix("CITA-")}"
        else -> m.refId
    }

    private fun movimiento(m: ErpLotMovement) = TrazaMovimiento(
        fecha = fecha(m.createdAt), tipo = tipoMovimiento(m.movementType), cantidad = m.quantity.abs(),
        sucursal = m.branchName ?: SIN_SUCURSAL, ubicacion = m.locationName ?: BODEGA, documento = documento(m),
    )

    /**
     * La traza de un lote. `pacientes` nulo = el ERP no los entrego (sin
     * permiso); se dice en `pacientesNota` para que el modelo no invente.
     */
    fun traza(lote: ErpLotInfo, movimientos: List<ErpLotMovement>, pacientes: List<ErpLotPatient>?, pacientesNota: String?): TrazaLote {
        val entradas = movimientos.filter { it.quantity.signum() > 0 }
        val salidas = movimientos.filter { it.quantity.signum() < 0 }
        val cortes = listOfNotNull(
            if (entradas.size > MAX_MOVIMIENTOS) "${entradas.size} entradas" else null,
            if (salidas.size > MAX_MOVIMIENTOS) "${salidas.size} salidas" else null,
        )
        return TrazaLote(
            lote = lote.code,
            producto = lote.productName ?: "Producto ${lote.productId}",
            sku = lote.sku,
            vence = fecha(lote.expiry),
            venceEnDias = lote.daysLeft,
            estado = if (lote.expired) "vencido" else lote.status ?: "activo",
            queda = lote.quantity,
            entradas = entradas.take(MAX_MOVIMIENTOS).map(::movimiento),
            salidas = salidas.take(MAX_MOVIMIENTOS).map(::movimiento),
            pacientes = pacientes?.map {
                TrazaPaciente(fecha(it.startsAt) ?: it.startsAt, it.patientName, it.recordNumber, it.professionalName, it.quantity)
            },
            pacientesNota = pacientesNota,
            nota = if (cortes.isEmpty()) null else "Hay ${cortes.joinToString(" y ")}: se muestran las $MAX_MOVIMIENTOS mas recientes de cada una.",
        )
    }

    // ── insumos.consumo ──────────────────────────────────────────────────

    /** Citas en las que ya se pueden registrar insumos. */
    val ATENDIDAS = setOf("en_sala", "en_atencion", "completada")

    const val SIGUIENTE =
        "Muestra esto y pide confirmacion. Si el usuario confirma, llama insumos.consumo con EXACTAMENTE los mismos argumentos."

    /** Todas las palabras de lo buscado estan en el nombre (sin mayusculas ni tildes). */
    fun coincideNombre(nombre: String?, buscado: String): Boolean {
        val palabras = plano(buscado).split(Regex("\\s+")).filter { it.isNotBlank() }
        if (palabras.isEmpty() || nombre == null) return false
        val n = plano(nombre)
        return palabras.all { n.contains(it) }
    }

    /** Lo que mando el modelo en `insumos`: productId y cantidad (acepta `quantity`). */
    @Suppress("UNCHECKED_CAST")
    fun items(crudo: Any?): List<ErpBatchItem> {
        val filas = crudo as? List<Any?> ?: return emptyList()
        return filas.mapNotNull { f ->
            val m = f as? Map<String, Any?> ?: return@mapNotNull null
            val id = when (val v = m["productId"]) { is Number -> v.toLong(); is String -> v.toLongOrNull(); else -> null }
            val q = when (val v = m["cantidad"] ?: m["quantity"]) {
                is Number -> BigDecimal(v.toString()); is String -> v.replace(',', '.').toBigDecimalOrNull(); else -> null
            }
            if (id == null || q == null) null else ErpBatchItem(id, q)
        }
    }

    private val HORA = DateTimeFormatter.ofPattern("HH:mm")

    fun hora(iso: String?, zona: ZoneId): String? =
        iso?.let { runCatching { Instant.parse(it).atZone(zona).toLocalTime().format(HORA) }.getOrNull() }

    fun preview(p: ErpBatchPreview, zona: ZoneId): ConsumoPreview = ConsumoPreview(
        citaId = p.appointmentId,
        paciente = p.patientName,
        tipo = p.typeName,
        hora = hora(p.startsAt, zona),
        lugar = listOfNotNull(p.branchName, p.locationName ?: BODEGA).joinToString(" · "),
        insumos = p.items.map { i ->
            ConsumoLinea(
                productId = i.productId, producto = i.productName, cantidad = i.quantity, unidad = i.unit,
                lotes = i.lots.map { l ->
                    (l.code?.let { c -> "Lote $c" + (l.expiry?.let { " (vence ${fecha(it)})" } ?: "") } ?: "Sin lote") + ": ${l.quantity.stripTrailingZeros().toPlainString()}"
                },
                disponible = i.available, yaEnLista = i.alreadyListed, alcanza = !i.shortage,
                precio = i.unitPrice, total = i.total, costo = i.cost,
            )
        },
        total = p.total,
        costo = p.cost,
        avisos = p.warnings,
        siguiente = SIGUIENTE,
    )

    fun hecho(l: ErpSuppliesList): ConsumoHecho = ConsumoHecho(
        citaId = l.appointmentId,
        estadoLista = l.status,
        enLista = l.items.map { "${it.productName}: ${it.quantity.stripTrailingZeros().toPlainString()}${it.unit?.let { u -> " $u" } ?: ""}" },
        total = l.total,
        nota = "Quedo en la lista de insumos de la cita. La existencia sale cuando alguien la cierre en el ERP; cada insumo se cobra al facturar.",
    )

    // ── insumos.sugerir_compra ───────────────────────────────────────────

    fun sugerencia(filas: List<ErpReorderRow>, dias: Int, filtro: String?): SugerenciaCompra {
        val todas = filas
            .filter { coincide(it.productName, filtro) || coincide(it.sku, filtro) }
            .map {
                Reponer(
                    producto = it.productName ?: "Producto ${it.productId}", sku = it.sku, unidad = it.unit,
                    sucursal = it.branchName ?: SIN_SUCURSAL, ubicacion = it.locationName ?: if (it.branchName == null) "-" else BODEGA,
                    disponible = it.available, minimo = it.minQty, reorden = it.reorderQty, pedir = it.suggested,
                    consumo = it.consumption, alcanzaDias = it.coverageDays,
                    estado = if (it.type == "below_min") "bajo_minimo" else "reorden",
                )
            }
        return SugerenciaCompra(dias, todas.size, todas.take(MAX_FILAS),
            if (todas.size > MAX_FILAS) "Se muestran los $MAX_FILAS mas urgentes de ${todas.size}." else null)
    }
}

package com.erp_maya.agent.compra

import com.erp_maya.agent.erp.domain.ErpPurchaseLine
import com.erp_maya.agent.erp.domain.ErpPurchaseNewProduct
import com.erp_maya.agent.erp.domain.ErpPurchasePreview
import com.erp_maya.agent.erp.domain.ErpPurchaseRequest
import com.erp_maya.agent.erp.domain.ErpPurchaseSupplierRef
import com.erp_maya.agent.erp.domain.ErpPurchaseTax
import com.erp_maya.agent.erp.domain.ProductSummary
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.Normalizer
import java.time.LocalDate

/** Un cambio a la compra en revision: del modelo (compras.ajustar) o del panel. */
data class AjusteCompra(
    val proveedorId: Long? = null,
    val proveedorNombre: String? = null,
    val proveedorNit: String? = null,
    val documento: String? = null,
    val autorizacion: String? = null,
    val fecha: String? = null,
    val vencimiento: String? = null,
    val sucursalId: Long? = null,
    val total: BigDecimal? = null,
    val lineas: List<AjusteLinea> = emptyList(),
)

/** `indice` empieza en 0. */
data class AjusteLinea(
    val indice: Int,
    val productoId: Long? = null,
    val productoNombre: String? = null,
    val nuevo: String? = null,
    val omitir: Boolean? = null,
    val cantidad: BigDecimal? = null,
    val precioUnitario: BigDecimal? = null,
    val importe: BigDecimal? = null,
    val lote: String? = null,
    val vence: String? = null,
)

/**
 * Las reglas de la compra en revision, sin red ni base: pasar la lectura de
 * la factura a un borrador, reconocer los productos, aplicar cambios y armar
 * lo que se manda al ERP.
 */
object CompraRules {

    /** Con al menos este puntaje un producto del mismo proveedor se toma solo. */
    const val UMBRAL_PROVEEDOR = 0.5
    /** Con al menos este puntaje un producto del catalogo se toma solo. */
    const val UMBRAL_CATALOGO = 0.7
    /** Cuanto tiene que sacarle el mejor al segundo para no ser ambiguo. */
    const val MARGEN = 0.12
    /** Desde aqui un producto se ofrece como candidato. */
    const val UMBRAL_CANDIDATO = 0.3
    const val MAX_CANDIDATOS = 3
    const val MAX_LINEAS = 60

    // ── De la lectura al borrador ─────────────────────────────────────────

    fun desdeLectura(f: FacturaLeida, adjuntoId: Long?): CompraBorrador {
        val doc = f.documento
        val lineas = f.lineas.orEmpty()
            .filter { !it.descripcion.isNullOrBlank() || it.total != null }
            .take(MAX_LINEAS)
            .map { l ->
                CompraLinea(
                    descripcion = texto(l.descripcion, 300),
                    codigo = texto(l.codigo, 60),
                    cantidad = l.cantidad?.takeIf { it.signum() > 0 } ?: BigDecimal.ONE,
                    unidad = texto(l.unidad, 30),
                    precioUnitario = l.precioUnitario,
                    descuento = l.descuento?.takeIf { it.signum() > 0 },
                    importe = l.total,
                    lote = texto(l.lote, 40),
                    vence = fechaIso(l.vence),
                )
            }
        val impuestos = f.impuestos.orEmpty()
            .filter { it.monto != null }
            .map { i ->
                CompraImpuesto(
                    codigo = codigoImpuesto(i.tipo ?: i.nombre),
                    nombre = texto(i.nombre ?: i.tipo, 80),
                    tasa = i.tasa,
                    base = i.base,
                    monto = i.monto!!,
                )
            }
        return CompraBorrador(
            adjuntoId = adjuntoId,
            proveedor = CompraProveedor(nombre = texto(f.proveedor?.nombre, 200), nit = texto(f.proveedor?.nit, 30)),
            documento = documento(doc?.serie, doc?.numero),
            autorizacion = texto(doc?.autorizacion, 80),
            fecha = fechaIso(doc?.fecha),
            vencimiento = fechaIso(doc?.vencimiento),
            preciosConImpuesto = f.preciosIncluyenImpuestos,
            lineas = lineas,
            impuestos = impuestos,
            total = f.total,
            moneda = texto(doc?.moneda, 10),
            notasLectura = texto(f.notas, 500),
            legible = texto(f.legible, 10),
        )
    }

    /** «A1B2» y «123» → «A1B2-123». */
    fun documento(serie: String?, numero: String?): String? =
        listOfNotNull(texto(serie, 30), texto(numero, 30)).joinToString("-").takeIf { it.isNotBlank() }

    /** IVA, IDP, timbre… a un codigo corto y estable. */
    fun codigoImpuesto(t: String?): String {
        val n = normalizar(t.orEmpty())
        return when {
            n.contains("iva") || n.contains("valor agregado") -> "IVA"
            n.contains("idp") || n.contains("petroleo") || n.contains("combustible") -> "IDP"
            n.contains("timbre") -> "TIMBRE"
            n.contains("turismo") || n.contains("inguat") -> "INGUAT"
            n.isBlank() -> "OTRO"
            else -> n.uppercase().replace(' ', '_').take(20)
        }
    }

    private val FECHA_DMA = Regex("^(\\d{1,2})[/.-](\\d{1,2})[/.-](\\d{4})$")
    private val FECHA_AMD = Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})")

    /** «2026-12-01», «01/12/2026» o «1-12-2026» → «2026-12-01»; lo demas, null. */
    fun fechaIso(t: String?): String? {
        val s = t?.trim().orEmpty()
        if (s.isEmpty()) return null
        val (a, m, d) = FECHA_AMD.find(s)?.destructured?.let { (a, m, d) -> Triple(a, m, d) }
            ?: FECHA_DMA.find(s)?.destructured?.let { (d, m, a) -> Triple(a, m, d) }
            ?: return null
        return runCatching { LocalDate.of(a.toInt(), m.toInt(), d.toInt()).toString() }.getOrNull()
    }

    // ── Reconocer productos ───────────────────────────────────────────────

    private val PALABRAS_VACIAS = setOf(
        "de", "del", "la", "el", "los", "las", "para", "con", "sin", "por", "en", "y", "x", "un", "una", "al",
    )

    fun normalizar(t: String): String =
        Normalizer.normalize(t.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("(\\d),(\\d)"), "$1.$2")
            .replace(Regex("(\\d)([a-z])"), "$1 $2")
            .replace(Regex("([a-z])(\\d)"), "$1 $2")
            .replace(Regex("[^a-z0-9. ]"), " ")
            .replace(Regex("(?<!\\d)\\.|\\.(?!\\d)"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    fun palabras(t: String?): Set<String> =
        normalizar(t.orEmpty()).split(' ').filter { it.isNotBlank() && it !in PALABRAS_VACIAS }.toSet()

    /** 0 a 1: que tanto se parecen la descripcion de la factura y el producto. */
    fun puntaje(linea: CompraLinea, p: ProductSummary): Double {
        val codigo = linea.codigo?.let(::normalizar)?.replace(" ", "")
        if (!codigo.isNullOrBlank() && codigo == normalizar(p.sku).replace(" ", "")) return 1.0
        val a = palabras(linea.descripcion)
        val b = palabras(p.name)
        if (a.isEmpty() || b.isEmpty()) return 0.0
        return 2.0 * a.intersect(b).size / (a.size + b.size)
    }

    /** Que buscar en el catalogo para un renglon: su codigo y su palabra mas significativa. */
    fun consultas(linea: CompraLinea): List<String> {
        val porCodigo = linea.codigo?.trim()?.takeIf { it.length >= 3 }
        val palabra = palabras(linea.descripcion)
            .filter { w -> w.length >= 4 && w.any(Char::isLetter) }
            .maxByOrNull { it.length }
        return listOfNotNull(porCodigo, palabra).distinct()
    }

    /**
     * Elige el producto del renglon. Primero entre los que ya surte el
     * proveedor, despues en todo el catalogo. Si nada se parece, propone
     * crearlo; si hay parecidos pero ninguno claro, deja los candidatos para
     * que el usuario decida (crear uno que ya existia duplicaria el producto).
     */
    fun elegir(linea: CompraLinea, delProveedor: List<ProductSummary>, delCatalogo: List<ProductSummary>): CompraLinea {
        // Lo que ya decidio el usuario no se toca.
        if (linea.coincidencia == COINCIDE_USUARIO || linea.omitir) return linea
        fun ranking(lista: List<ProductSummary>) =
            lista.distinctBy { it.id }.map { it to puntaje(linea, it) }.sortedByDescending { it.second }

        val prov = ranking(delProveedor)
        val cat = ranking(delCatalogo + delProveedor)
        fun claro(r: List<Pair<ProductSummary, Double>>, umbral: Double): ProductSummary? {
            val (mejor, p1) = r.firstOrNull() ?: return null
            val p2 = r.getOrNull(1)?.second ?: 0.0
            return mejor.takeIf { p1 >= umbral && (p1 >= 1.0 || p1 - p2 >= MARGEN) }
        }
        claro(prov, UMBRAL_PROVEEDOR)?.let { return conProducto(linea, it, if (prov.first().second >= 1.0) COINCIDE_CODIGO else COINCIDE_PROVEEDOR) }
        claro(cat, UMBRAL_CATALOGO)?.let { return conProducto(linea, it, if (cat.first().second >= 1.0) COINCIDE_CODIGO else COINCIDE_NOMBRE) }

        val candidatos = cat.filter { it.second >= UMBRAL_CANDIDATO }.take(MAX_CANDIDATOS)
            .map { (p, _) -> CompraCandidato(p.id, p.name, p.sku) }
        return if (candidatos.isEmpty()) {
            linea.copy(productoId = null, productoNombre = null, nuevo = nombreNuevo(linea), candidatos = emptyList(), coincidencia = null)
        } else {
            linea.copy(productoId = null, productoNombre = null, nuevo = null, candidatos = candidatos, coincidencia = null)
        }
    }

    private fun conProducto(linea: CompraLinea, p: ProductSummary, como: String) =
        linea.copy(productoId = p.id, productoNombre = p.name, nuevo = null, candidatos = emptyList(), coincidencia = como)

    /** El nombre con que se crearia: la descripcion de la factura, con mayuscula inicial. */
    fun nombreNuevo(linea: CompraLinea): String? {
        val d = linea.descripcion?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val base = if (d == d.uppercase()) d.lowercase() else d
        return base.replaceFirstChar { it.uppercase() }.take(200)
    }

    const val COINCIDE_USUARIO = "usuario"
    const val COINCIDE_CODIGO = "codigo"
    const val COINCIDE_PROVEEDOR = "proveedor"
    const val COINCIDE_NOMBRE = "nombre"

    // ── Cambios ───────────────────────────────────────────────────────────

    fun aplicar(b: CompraBorrador, a: AjusteCompra): CompraBorrador {
        val proveedor = when {
            a.proveedorId != null -> CompraProveedor(a.proveedorId, texto(a.proveedorNombre, 200), texto(a.proveedorNit, 30))
            a.proveedorNombre != null || a.proveedorNit != null -> CompraProveedor(
                id = null,
                nombre = texto(a.proveedorNombre, 200) ?: b.proveedor.nombre,
                nit = texto(a.proveedorNit, 30) ?: b.proveedor.nit,
            )
            else -> b.proveedor
        }
        val lineas = b.lineas.toMutableList()
        for (c in a.lineas) {
            if (c.indice !in lineas.indices) throw IllegalArgumentException("No hay un renglon ${c.indice + 1}: la factura tiene ${lineas.size}.")
            lineas[c.indice] = aplicarLinea(lineas[c.indice], c)
        }
        return b.copy(
            version = b.version + 1,
            proveedor = proveedor,
            documento = a.documento?.let { texto(it, 60) } ?: b.documento,
            autorizacion = a.autorizacion?.let { texto(it, 80) } ?: b.autorizacion,
            fecha = a.fecha?.let { fechaIso(it) ?: throw IllegalArgumentException("La fecha «$it» no es valida (AAAA-MM-DD).") } ?: b.fecha,
            vencimiento = a.vencimiento?.let { fechaIso(it) ?: throw IllegalArgumentException("El vencimiento «$it» no es valido (AAAA-MM-DD).") } ?: b.vencimiento,
            sucursalId = a.sucursalId ?: b.sucursalId,
            total = a.total ?: b.total,
            lineas = lineas,
        )
    }

    private fun aplicarLinea(l: CompraLinea, c: AjusteLinea): CompraLinea {
        var r = l
        when {
            c.productoId != null -> r = r.copy(
                productoId = c.productoId, productoNombre = texto(c.productoNombre, 200), nuevo = null,
                omitir = false, candidatos = emptyList(), coincidencia = COINCIDE_USUARIO,
            )
            c.nuevo != null -> r = r.copy(
                productoId = null, productoNombre = null,
                nuevo = texto(c.nuevo, 200) ?: throw IllegalArgumentException("Falta el nombre del producto nuevo."),
                omitir = false, coincidencia = COINCIDE_USUARIO,
            )
        }
        c.omitir?.let { r = r.copy(omitir = it, coincidencia = COINCIDE_USUARIO) }
        if (c.cantidad != null || c.precioUnitario != null || c.importe != null) {
            val cantidad = c.cantidad ?: r.cantidad
            if (cantidad.signum() <= 0) throw IllegalArgumentException("La cantidad debe ser mayor que cero.")
            // Sin precio impreso se deduce del importe, para que cambiar la cantidad no deje el renglon en cero.
            val precio = c.precioUnitario ?: r.precioUnitario
                ?: r.importe?.takeIf { r.cantidad.signum() > 0 }?.divide(r.cantidad, 4, RoundingMode.HALF_UP)
            r = r.copy(
                cantidad = cantidad,
                precioUnitario = precio,
                importe = c.importe ?: if (c.cantidad != null || c.precioUnitario != null) null else r.importe,
            )
        }
        c.lote?.let { r = r.copy(lote = texto(it, 40)) }
        c.vence?.let { v -> r = r.copy(vence = if (v.isBlank()) null else fechaIso(v) ?: throw IllegalArgumentException("El vencimiento del lote «$v» no es valido.")) }
        return r
    }

    /** Lo que dijo el ERP en la vista previa, para recordarlo en el estado. */
    fun conPrevio(b: CompraBorrador, p: ErpPurchasePreview): CompraBorrador = b.copy(
        listo = p.ready,
        errores = p.errors,
        totalPrevio = p.total,
        // El ERP reconocio el proveedor por su NIT: se fija para las siguientes vistas.
        proveedor = if (b.proveedor.id == null && p.supplier.status == "existing" && p.supplier.id != null) {
            b.proveedor.copy(id = p.supplier.id, nombre = p.supplier.name ?: b.proveedor.nombre)
        } else b.proveedor,
        sucursalId = b.sucursalId ?: p.branch?.id,
    )

    // ── Hacia el ERP y hacia la compuerta ─────────────────────────────────

    fun peticion(b: CompraBorrador): ErpPurchaseRequest = ErpPurchaseRequest(
        supplier = ErpPurchaseSupplierRef(b.proveedor.id, b.proveedor.nombre, b.proveedor.nit),
        docNumber = b.documento,
        felAuthorization = b.autorizacion,
        invoiceDate = b.fecha,
        dueDate = b.vencimiento,
        branchId = b.sucursalId,
        pricesIncludeTax = b.preciosConImpuesto,
        lines = b.lineas.map { l ->
            ErpPurchaseLine(
                productId = l.productoId.takeIf { !l.omitir },
                newProduct = l.nuevo?.takeIf { !l.omitir && l.productoId == null }?.let { ErpPurchaseNewProduct(it, l.unidad) },
                skip = l.omitir.takeIf { it },
                description = l.descripcion,
                supplierCode = l.codigo,
                quantity = l.cantidad,
                unitPrice = l.precioUnitario,
                discount = l.descuento,
                lineTotal = l.importe,
                lot = l.lote,
                expiry = l.vence,
            )
        },
        taxes = b.impuestos.map { ErpPurchaseTax(it.codigo, it.nombre, it.tasa, it.base, it.monto) },
        total = b.total,
        attachmentId = b.adjuntoId,
    )

    /**
     * La escritura tal como se ejecutaria, como argumentos de
     * `compras.registrar`: lo que la compuerta compara entre la vista previa
     * y el registro. Cualquier cambio a la compra despues de mostrarla cambia
     * esta huella. El total impreso va como `total_factura`: el `total` lo
     * mide la compuerta aparte.
     */
    fun escritura(b: CompraBorrador): Map<String, Any?> {
        val p = peticion(b)
        return mapOf(
            "proveedor" to mapOf("id" to p.supplier.id, "nombre" to p.supplier.name, "nit" to p.supplier.nit),
            "documento" to p.docNumber,
            "autorizacion" to p.felAuthorization,
            "fecha" to p.invoiceDate,
            "vencimiento" to p.dueDate,
            "sucursal" to p.branchId,
            "precios_con_impuesto" to p.pricesIncludeTax,
            "renglones" to p.lines.map { l ->
                mapOf(
                    "producto" to l.productId, "nuevo" to l.newProduct?.name, "unidad" to l.newProduct?.unit,
                    "omitir" to l.skip, "cantidad" to l.quantity, "precio" to l.unitPrice, "descuento" to l.discount,
                    "importe" to l.lineTotal, "lote" to l.lot, "vence" to l.expiry,
                )
            },
            "impuestos" to p.taxes.orEmpty().map { mapOf("codigo" to it.code, "tasa" to it.rate, "base" to it.base, "monto" to it.amount) },
            "total_factura" to p.total,
            "adjunto" to p.attachmentId,
        )
    }

    // ── Para el modelo ────────────────────────────────────────────────────

    /** El resultado de leer o ajustar, para el modelo. `total` es el que mide la compuerta. */
    fun resumen(b: CompraBorrador, p: ErpPurchasePreview): Map<String, Any?> = linkedMapOf(
        "estado" to if (p.ready) "lista para registrar" else "falta corregir",
        "proveedor" to proveedorTexto(p.supplier.name, p.supplier.nit, p.supplier.status),
        "documento" to p.docNumber,
        "fecha" to p.invoiceDate,
        "vence" to p.dueDate,
        "sucursal" to p.branch?.name,
        "renglones" to p.lines.map { l ->
            val linea = b.lineas.getOrNull(l.index)
            linkedMapOf(
                "n" to l.index + 1,
                "factura" to l.description,
                "cantidad" to l.quantity,
                "importe" to l.lineTotal,
                "producto" to productoTexto(l.action, l.productName, l.productId, linea),
                "problemas" to l.problems.takeIf { it.isNotEmpty() },
            ).filterValues { it != null }
        },
        "impuestos" to p.taxes.map { "${it.code} ${it.amount.toPlainString()}" },
        "total" to p.total,
        "costo_inventario" to p.inventoryCost,
        "errores" to p.errors.takeIf { it.isNotEmpty() },
        "avisos" to p.warnings.takeIf { it.isNotEmpty() },
        "lectura" to listOfNotNull(b.legible?.let { "legibilidad $it" }, b.notasLectura).joinToString(". ").ifBlank { null },
        "siguiente" to if (p.ready) {
            "Ya esta en el panel. Resume proveedor, renglones dudosos y total, y pregunta si la registras. " +
                "Solo con su si en el siguiente mensaje usa compras.registrar."
        } else {
            "Ya esta en el panel. Dile que falta corregir (errores) y ayudalo con compras.ajustar; no la registres aun."
        },
    ).filterValues { it != null }

    private fun proveedorTexto(nombre: String?, nit: String?, estado: String) = buildString {
        append(nombre ?: "(sin nombre)")
        nit?.let { append(" NIT ").append(it) }
        append(
            when (estado) {
                "existing" -> " (ya registrado)"
                "new" -> " (nuevo: se creara al registrar)"
                else -> " (falta elegirlo)"
            },
        )
    }

    private fun productoTexto(accion: String, nombre: String?, id: Long?, linea: CompraLinea?): String = when (accion) {
        "existing" -> "$nombre (id $id)"
        "new" -> "NUEVO: $nombre"
        "skip" -> "OMITIDO (no entra a bodega)"
        else -> "SIN DECIDIR" + (linea?.candidatos?.takeIf { it.isNotEmpty() }
            ?.joinToString("; ", prefix = ": ¿es ") { "${it.nombre} (id ${it.id})" }?.plus("? o crearlo nuevo") ?: "")
    }

    /** El bloque del prompt con la compra en revision, para los turnos siguientes. */
    fun bloquePrompt(b: CompraBorrador): String = buildString {
        b.registrada?.let { r ->
            append("Compra ya registrada en este hilo: factura ${r.documento} de ${r.proveedor}, total Q ${r.total.toPlainString()}")
            r.ordenCompra?.let { append(", ingreso ").append(it) }
            append(". No la registres de nuevo; si mandan otra factura, leela con compras.leer_factura.")
            return@buildString
        }
        append("Compra en revision (leida de una factura; se ve en el panel). ")
        append(if (b.listo) "Lista para registrar si el usuario confirma." else "Falta corregir antes de registrar.")
        append("\nProveedor: ").append(b.proveedor.nombre ?: "(sin nombre)")
        b.proveedor.nit?.let { append(" NIT ").append(it) }
        append(if (b.proveedor.id != null) " (id ${b.proveedor.id})" else " (nuevo)")
        append(". Documento: ").append(b.documento ?: "(falta)")
        b.fecha?.let { append(". Fecha: ").append(it) }
        b.totalPrevio?.let { append(". Total: Q ").append(it.toPlainString()) }
        append("\nRenglones:")
        b.lineas.forEachIndexed { i, l ->
            append("\n").append(i + 1).append(") ").append(l.descripcion ?: "(sin descripcion)")
            append(" x").append(l.cantidad.stripTrailingZeros().toPlainString())
            append(" → ").append(
                when {
                    l.omitir -> "omitido"
                    l.productoId != null -> "${l.productoNombre ?: "producto"} (id ${l.productoId})"
                    l.nuevo != null -> "nuevo «${l.nuevo}»"
                    else -> "sin decidir" + (l.candidatos.takeIf { it.isNotEmpty() }
                        ?.joinToString(", ", prefix = " (candidatos: ", postfix = ")") { "${it.nombre} id ${it.id}" } ?: "")
                },
            )
        }
        if (b.errores.isNotEmpty()) append("\nFalta: ").append(b.errores.joinToString(" "))
        append("\nCorrige con compras.ajustar (renglon = numero de la lista). Registra con compras.registrar solo tras su confirmacion.")
    }

    private fun texto(t: String?, max: Int): String? = t?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() }?.take(max)
}

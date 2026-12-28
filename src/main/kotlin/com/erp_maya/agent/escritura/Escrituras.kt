package com.erp_maya.agent.escritura

import com.erp_maya.agent.context.domain.ToolMode
import com.erp_maya.agent.tools.domain.ToolCall
import com.erp_maya.agent.tools.domain.ToolDefinition
import com.erp_maya.agent.tools.domain.ToolParameter
import com.erp_maya.agent.tools.domain.ToolRequirement
import com.erp_maya.agent.tools.domain.WriteSpec
import java.math.BigDecimal
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.util.Locale

/**
 * Que es un argumento: como se valida, como se muestra en la tarjeta y, si es
 * el id de algo, donde se busca su nombre (`ruta`, con `{id}`).
 */
enum class Dato(val ruta: String? = null) {
    CLIENTE("/api/clients/{id}"),
    PROVEEDOR("/api/suppliers/{id}"),
    PRODUCTO("/api/products/{id}"),
    SUCURSAL("/api/branches/{id}"),
    CUENTA_BANCARIA("/api/bank-accounts/{id}"),
    VENTA("/api/sales/{id}"),
    /** Id de algo que el ERP no deja consultar suelto: se muestra el numero. */
    ID,
    /** Dinero, mayor que cero: lo mide el tope. */
    MONTO,
    /** Lo mismo en la moneda de una cuenta bancaria que no es en quetzales: no lo mide el tope. */
    DIVISA,
    /** Unidades; puede ser negativa (un ajuste que resta). */
    CANTIDAD,
    TEXTO,
    /** AAAA-MM-DD. */
    FECHA,
    /** Productos con cantidad: `[{producto_id, cantidad}]`. */
    LINEAS,
}

/**
 * @param erp     campo en el cuerpo que recibe el ERP.
 * @param opciones valores admitidos (en minusculas); vacia = texto libre.
 */
data class CampoEscritura(
    val nombre: String,
    val dato: Dato,
    val requerido: Boolean,
    val descripcion: String,
    val etiqueta: String,
    val erp: String,
    val opciones: List<String> = emptyList(),
) {
    fun parametro(): ToolParameter = ToolParameter(
        nombre,
        when (dato) {
            Dato.MONTO, Dato.DIVISA, Dato.CANTIDAD -> "number"
            Dato.TEXTO, Dato.FECHA -> "string"
            Dato.LINEAS -> "array"
            else -> "integer"
        },
        requerido,
        descripcion + if (opciones.isNotEmpty()) " Una de: ${opciones.joinToString(", ")}." else "",
    )
}

/**
 * Una escritura del ERP que TINO puede proponer. El modelo NO la ejecuta: su
 * llamada valida los datos, busca los nombres y deja una tarjeta con
 * Confirmar/Cancelar; solo el boton Confirmar la ejecuta, y antes pasa por la
 * misma compuerta que toda escritura (concedida, en un turno anterior, sin
 * cambios, dentro del tope).
 *
 * Como toda herramienta, existir aqui no la concede: se activa por tipo de
 * agente y por empresa en la consola, con su tope si mueve dinero.
 */
data class Escritura(
    val nombre: String,
    /** Encabezado de la tarjeta: «Registrar cobro». */
    val titulo: String,
    val descripcion: String,
    val metodo: String,
    val ruta: String,
    val campos: List<CampoEscritura>,
    /** Espejo de `ModuleCatalog` y `PermissionCatalog` del ERP para esta ruta. */
    val requisito: ToolRequirement,
    /** El campo con el dinero, que mide el tope; null si no mueve dinero. */
    val monto: String? = null,
    /** Como se anuncia hecha: «Cobro registrado». */
    val hecho: String,
    /** Lo que conviene saber despues, si algo. */
    val despues: String? = null,
    /** Reglas entre campos, con los argumentos ya limpios: el motivo si no procede. */
    val validar: (Map<String, Any?>) -> String? = { null },
) {
    fun definicion(): ToolDefinition = ToolDefinition(
        name = nombre,
        mode = ToolMode.WRITE,
        description = "$descripcion NO la ejecuta: muestra al usuario una tarjeta con los datos y los botones " +
            "Confirmar y Cancelar, y solo se registra si el pulsa Confirmar.",
        parameters = campos.map { it.parametro() },
        requires = requisito,
        // La tarjeta es la previsualizacion; ninguna herramienta la previsualiza
        // por separado, asi que se nombra una que no existe.
        write = WriteSpec(previewTool = nombre + SUFIJO_TARJETA, amountKey = monto ?: "", withoutAmount = monto == null),
    )

    /**
     * Los argumentos validados y normalizados (ids como Long, montos como
     * BigDecimal, opciones en minusculas). Es lo que se guarda y se ejecuta.
     * @throws IllegalArgumentException con lo que falta o esta mal, para el modelo.
     */
    fun limpiar(call: ToolCall): Map<String, Any?> {
        val errores = mutableListOf<String>()
        val limpios = LinkedHashMap<String, Any?>()
        for (c in campos) {
            val crudo = call.arguments[c.nombre]
            val vacio = crudo == null || (crudo is String && crudo.isBlank()) || (crudo is Collection<*> && crudo.isEmpty())
            if (vacio) {
                if (c.requerido) errores += "falta '${c.nombre}' (${c.descripcion})"
                continue
            }
            runCatching { normalizar(c, crudo!!) }
                .onSuccess { limpios[c.nombre] = it }
                .onFailure { errores += "'${c.nombre}': ${it.message}" }
        }
        if (errores.isEmpty()) validar(limpios)?.let { errores += it }
        if (errores.isNotEmpty()) throw IllegalArgumentException(errores.joinToString("; "))
        return limpios
    }

    /** El cuerpo que recibe el ERP, a partir de los argumentos limpios. */
    fun cuerpo(limpios: Map<String, Any?>): Map<String, Any?> {
        val cuerpo = LinkedHashMap<String, Any?>()
        for (c in campos) {
            val v = limpios[c.nombre] ?: continue
            cuerpo[c.erp] = if (c.dato == Dato.LINEAS) {
                (v as List<*>).map { l ->
                    val m = l as Map<*, *>
                    mapOf("productId" to m[PRODUCTO], "quantity" to m[CANTIDAD])
                }
            } else {
                v
            }
        }
        return cuerpo
    }

    /** El monto que mide el tope; cero si no mueve dinero. */
    fun total(limpios: Map<String, Any?>): BigDecimal =
        monto?.let { limpios[it] as? BigDecimal } ?: BigDecimal.ZERO

    private fun normalizar(c: CampoEscritura, v: Any): Any = when (c.dato) {
        Dato.MONTO, Dato.DIVISA -> decimal(v).also { require(it.signum() > 0) { "debe ser mayor que cero" } }
        Dato.CANTIDAD -> decimal(v).also { require(it.signum() != 0) { "no puede ser cero" } }
        Dato.TEXTO -> v.toString().trim().let { t ->
            if (c.opciones.isEmpty()) {
                t.take(MAX_TEXTO)
            } else {
                val o = sinTildes(t.lowercase())
                require(o in c.opciones) { "'$t' no es una opcion; usa una de: ${c.opciones.joinToString(", ")}" }
                o
            }
        }
        Dato.FECHA -> runCatching { LocalDate.parse(v.toString().trim().take(10)) }
            .getOrElse { throw IllegalArgumentException("usa el formato AAAA-MM-DD") }.toString()
        Dato.LINEAS -> lineas(v)
        else -> entero(v)
    }

    private fun lineas(v: Any): List<Map<String, Any>> {
        val lista = v as? List<*> ?: throw IllegalArgumentException("debe ser una lista de {producto_id, cantidad}")
        require(lista.isNotEmpty()) { "no trae productos" }
        require(lista.size <= MAX_LINEAS) { "son mas de $MAX_LINEAS productos" }
        return lista.mapIndexed { i, l ->
            val m = l as? Map<*, *> ?: throw IllegalArgumentException("la linea ${i + 1} no es {producto_id, cantidad}")
            val id = (m[PRODUCTO] ?: m["productId"] ?: m["producto"])
                ?: throw IllegalArgumentException("la linea ${i + 1} no trae producto_id")
            val cantidad = (m[CANTIDAD] ?: m["quantity"])
                ?: throw IllegalArgumentException("la linea ${i + 1} no trae cantidad")
            val q = decimal(cantidad)
            require(q.signum() > 0) { "la cantidad de la linea ${i + 1} debe ser mayor que cero" }
            linkedMapOf(PRODUCTO to entero(id), CANTIDAD to q)
        }
    }

    companion object {
        const val SUFIJO_TARJETA = "#tarjeta"
        const val PRODUCTO = "producto_id"
        const val CANTIDAD = "cantidad"
        const val MAX_TEXTO = 300
        const val MAX_LINEAS = 50

        fun decimal(v: Any): BigDecimal = when (v) {
            is BigDecimal -> v
            is Number -> BigDecimal(v.toString())
            else -> v.toString().trim().replace(",", "").removePrefix("Q").trim().toBigDecimalOrNull()
                ?: throw IllegalArgumentException("'$v' no es un numero")
        }.stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }

        fun entero(v: Any): Long = when (v) {
            is Number -> v.toLong().takeIf { BigDecimal(v.toString()).stripTrailingZeros().scale() <= 0 }
            else -> v.toString().trim().toLongOrNull()
        }?.takeIf { it > 0 } ?: throw IllegalArgumentException("'$v' no es un id valido")

        private fun sinTildes(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}"), "")

        fun quetzales(v: BigDecimal): String = "Q " + dinero(v)

        fun dinero(v: BigDecimal): String =
            DecimalFormat("#,##0.00", DecimalFormatSymbols(Locale.US)).format(v)

        fun cantidad(v: BigDecimal): String =
            DecimalFormat("#,##0.###", DecimalFormatSymbols(Locale.US)).format(v)
    }
}

/**
 * Las escrituras que TINO puede proponer (fase 3). Las que exigen autorizacion
 * de un superior (descuentos, sobrecostos) o un documento fiscal llegan
 * despues, con su propio flujo.
 */
object Escrituras {

    private fun req(modulo: String?, vararg permisos: String) = ToolRequirement(modulo, permisos.toList())

    private val FORMAS_COBRO = listOf("efectivo", "tarjeta", "transferencia", "deposito", "cheque")
    private val CON_BANCO = setOf("transferencia", "deposito")

    /** El cheque a un proveedor lo gira la empresa: tambien sale de una cuenta bancaria. */
    private val PAGO_CON_BANCO = CON_BANCO + "cheque"

    /** Los motivos de un ajuste que entiende el ERP; con «inicial» la partida va contra el patrimonio, no contra mermas. */
    private val TIPOS_AJUSTE = listOf("merma", "dano", "vencimiento", "conteo", "consumo", "inicial", "devolucion", "otro")

    private fun referencia() = CampoEscritura(
        "referencia", Dato.TEXTO, false, "No. de boleta, transferencia, cheque o voucher, si lo hay.", "Referencia", "reference",
    )

    private fun notas() = CampoEscritura("notas", Dato.TEXTO, false, "Comentario para el registro.", "Notas", "notes")

    val TODAS: List<Escritura> = listOf(
        Escritura(
            nombre = "cxc.registrar_cobro",
            titulo = "Registrar cobro",
            descripcion = "Propone registrar un cobro (abono) de un cliente en Cuentas por Cobrar; el ERP emite el recibo.",
            metodo = "POST",
            ruta = "/api/payments",
            campos = listOf(
                CampoEscritura("cliente_id", Dato.CLIENTE, true, "Id del cliente que paga (de clientes.buscar).", "Cliente", "clientId"),
                CampoEscritura("monto", Dato.MONTO, true, "Monto cobrado, en quetzales.", "Monto", "amount"),
                CampoEscritura("metodo", Dato.TEXTO, true, "Forma de pago.", "Forma de pago", "method", FORMAS_COBRO),
                CampoEscritura(
                    "cuenta_bancaria_id", Dato.CUENTA_BANCARIA, false,
                    "Id de la cuenta bancaria a la que entro el dinero (de bancos.cuentas); obligatoria con transferencia o deposito.",
                    "Cuenta", "bankAccountId",
                ),
                CampoEscritura(
                    "monto_en_cuenta", Dato.DIVISA, false,
                    "Solo si la cuenta bancaria no esta en quetzales: cuanto entro en la moneda de esa cuenta. Preguntalo; no lo calcules.",
                    "En la moneda de la cuenta", "bankAmount",
                ),
                CampoEscritura("venta_id", Dato.VENTA, false, "Id de la venta o factura que abona, si aplica (de ventas.listar).", "Factura", "saleId"),
                referencia(),
                notas(),
                CampoEscritura("fecha", Dato.FECHA, false, "Fecha del cobro (AAAA-MM-DD); hoy si no se indica.", "Fecha", "paymentDate"),
            ),
            requisito = req(null, "cxc|crear", "clients|editar", "projects|editar", "quotes|editar"),
            monto = "monto",
            hecho = "Cobro registrado",
            validar = { a ->
                if (a["metodo"] in CON_BANCO && a["cuenta_bancaria_id"] == null) {
                    "un cobro por ${a["metodo"]} necesita cuenta_bancaria_id (consultala con bancos.cuentas)"
                } else {
                    null
                }
            },
        ),
        Escritura(
            nombre = "cxp.registrar_pago",
            titulo = "Registrar pago a proveedor",
            descripcion = "Propone registrar un pago a un proveedor en Cuentas por Pagar, opcionalmente contra una factura de compra.",
            metodo = "POST",
            ruta = "/api/supplier-payments",
            campos = listOf(
                CampoEscritura("proveedor_id", Dato.PROVEEDOR, true, "Id del proveedor (de proveedores.buscar).", "Proveedor", "supplierId"),
                CampoEscritura("monto", Dato.MONTO, true, "Monto pagado, en quetzales.", "Monto", "amount"),
                CampoEscritura("metodo", Dato.TEXTO, true, "Forma de pago.", "Forma de pago", "method", FORMAS_COBRO),
                CampoEscritura(
                    "cuenta_bancaria_id", Dato.CUENTA_BANCARIA, false,
                    "Id de la cuenta bancaria de la que salio el dinero (de bancos.cuentas); obligatoria con transferencia, deposito o cheque.",
                    "Cuenta", "bankAccountId",
                ),
                CampoEscritura(
                    "monto_en_cuenta", Dato.DIVISA, false,
                    "Solo si la cuenta bancaria no esta en quetzales: cuanto salio en la moneda de esa cuenta. Preguntalo; no lo calcules.",
                    "En la moneda de la cuenta", "bankAmount",
                ),
                CampoEscritura(
                    "factura_compra_id", Dato.ID, false, "Id de la factura de compra que paga, si aplica (de compras.facturas).",
                    "Factura de compra", "purchaseInvoiceId",
                ),
                referencia(),
                notas(),
                CampoEscritura("fecha", Dato.FECHA, false, "Fecha del pago (AAAA-MM-DD); hoy si no se indica.", "Fecha", "paymentDate"),
            ),
            requisito = req("purchases", "cxp|crear"),
            monto = "monto",
            hecho = "Pago a proveedor registrado",
            validar = { a ->
                if (a["metodo"] in PAGO_CON_BANCO && a["cuenta_bancaria_id"] == null) {
                    "un pago por ${a["metodo"]} necesita cuenta_bancaria_id (consultala con bancos.cuentas)"
                } else {
                    null
                }
            },
        ),
        Escritura(
            nombre = "inventario.ajustar",
            titulo = "Ajustar inventario",
            descripcion = "Propone un ajuste de existencias de un producto en una sucursal: suma (positivo) o resta (negativo) unidades, con su motivo.",
            metodo = "POST",
            ruta = "/api/stock/adjustments",
            campos = listOf(
                CampoEscritura("producto_id", Dato.PRODUCTO, true, "Id del producto (de productos.search).", "Producto", "productId"),
                CampoEscritura("sucursal_id", Dato.SUCURSAL, true, "Id de la sucursal (de sucursales.listar).", "Sucursal", "branchId"),
                CampoEscritura("cantidad", Dato.CANTIDAD, true, "Unidades a sumar (positivo) o a restar (negativo).", "Ajuste", "quantity"),
                CampoEscritura("motivo", Dato.TEXTO, true, "Por que se ajusta: merma, daño, conteo, etc.", "Motivo", "note"),
                CampoEscritura(
                    "tipo", Dato.TEXTO, false,
                    "Clase de ajuste, para contabilidad. Usa inicial solo cuando se carga la existencia con la que arranca un producto.",
                    "Tipo", "reason", TIPOS_AJUSTE,
                ),
            ),
            requisito = req(null, "inventory|crear"),
            hecho = "Ajuste de inventario registrado",
        ),
        Escritura(
            nombre = "transferencias.crear",
            titulo = "Crear traslado",
            descripcion = "Propone un traslado de mercaderia de una sucursal a otra. Queda en borrador: se despacha y se recibe en Transferencias.",
            metodo = "POST",
            ruta = "/api/transfers",
            campos = listOf(
                CampoEscritura("origen_id", Dato.SUCURSAL, true, "Id de la sucursal de donde sale (de sucursales.listar).", "Sale de", "fromBranchId"),
                CampoEscritura("destino_id", Dato.SUCURSAL, true, "Id de la sucursal a donde llega.", "Llega a", "toBranchId"),
                CampoEscritura(
                    "lineas", Dato.LINEAS, true,
                    "Productos y cantidades, p. ej. [{producto_id: 5, cantidad: 10}] (ids de productos.search).",
                    "Productos", "items",
                ),
                CampoEscritura("transportista", Dato.TEXTO, false, "Quien lo lleva, si se sabe.", "Transportista", "transporter"),
                CampoEscritura("fecha", Dato.FECHA, false, "Fecha del traslado (AAAA-MM-DD); hoy si no se indica.", "Fecha", "transferDate"),
            ),
            requisito = req("inventory_plus", "transfers|crear"),
            hecho = "Traslado creado",
            despues = "Queda en borrador: se despacha y se recibe desde Transferencias.",
            validar = { a ->
                if (a["origen_id"] != null && a["origen_id"] == a["destino_id"]) "el origen y el destino son la misma sucursal" else null
            },
        ),
    )

    val porNombre: Map<String, Escritura> = TODAS.associateBy { it.nombre }

    fun es(nombre: String): Boolean = nombre in porNombre
}

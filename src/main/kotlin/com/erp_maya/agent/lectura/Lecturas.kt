package com.erp_maya.agent.lectura

import com.erp_maya.agent.context.domain.ToolMode
import com.erp_maya.agent.erp.domain.ErpException
import com.erp_maya.agent.tools.domain.ToolCall
import com.erp_maya.agent.tools.domain.ToolDefinition
import com.erp_maya.agent.tools.domain.ToolParameter
import com.erp_maya.agent.tools.domain.ToolRequirement
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Una lectura del ERP que TINO puede ofrecer: un GET que el ERP ya protege
 * (plan con `ModuleFilter`, rol con `PermissionFilter`), su descripcion para
 * el modelo y lo que pide, para no ofrecerla a quien el ERP se la negaria.
 *
 * Como toda herramienta, existir en el catalogo no la concede: se activa por
 * tipo de agente y por empresa en la consola.
 */
data class Lectura(
    val nombre: String,
    val descripcion: String,
    /** Ruta del ERP; `{param}` se reemplaza por el argumento del mismo nombre. */
    val ruta: String,
    val parametros: List<ParametroLectura> = emptyList(),
    /** Espejo de `ModuleCatalog` y `PermissionCatalog` del ERP; null = cualquiera con sesion. */
    val requisito: ToolRequirement? = null,
    /** Devuelve varios registros: acepta `limite` y la respuesta se recorta a `items`. */
    val lista: Boolean = false,
    /**
     * Para las listas que el ERP no entrega de la mas reciente a la mas vieja:
     * el campo por el que se ordenan, de mayor a menor, antes de recortar.
     */
    val recientesPor: String? = null,
) {
    fun definicion(): ToolDefinition = ToolDefinition(
        name = nombre,
        mode = ToolMode.READ,
        description = descripcion,
        parameters = parametros.map { ToolParameter(it.nombre, it.tipo, it.requerido, it.descripcion) } +
            if (lista) listOf(ToolParameter(LIMITE, "integer", false, "Cuantos traer, por defecto $LIMITE_DEFECTO (maximo $LIMITE_MAXIMO)")) else emptyList(),
        requires = requisito,
    )

    /** La ruta con sus `{param}` ya puestos. Un id falta o no es numero: se le dice al modelo. */
    fun rutaPara(call: ToolCall): String = EN_RUTA.replace(ruta) { m ->
        val nombre = m.groupValues[1]
        val p = parametros.firstOrNull { it.nombre == nombre }
        val valor = if (p?.tipo == "integer") {
            call.longArg(nombre)?.toString()
        } else {
            call.stringArg(nombre)?.trim()
        } ?: throw ErpException("Falta el parametro '$nombre'${p?.let { ": ${it.descripcion}" } ?: ""}")
        URLEncoder.encode(valor, StandardCharsets.UTF_8)
    }

    /** Los parametros que van en la consulta, con el nombre que usa el ERP. */
    fun consultaPara(call: ToolCall): Map<String, String> {
        val consulta = LinkedHashMap<String, String>()
        parametros.filter { it.erp != null }.forEach { p ->
            val valor = if (p.tipo == "integer") call.longArg(p.nombre)?.toString() else call.stringArg(p.nombre)?.trim()
            when {
                valor != null -> consulta[p.erp!!] = valor
                p.requerido -> throw ErpException("Falta el parametro '${p.nombre}': ${p.descripcion}")
            }
        }
        if (lista) {
            // Las listas paginadas del ERP ya vienen de la mas reciente a la mas
            // vieja; a las que no paginan estos parametros no les estorban.
            consulta["page"] = "0"
            consulta["size"] = limite(call).toString()
        }
        return consulta
    }

    fun limite(call: ToolCall): Int =
        (call.longArg(LIMITE) ?: LIMITE_DEFECTO.toLong()).toInt().coerceIn(1, LIMITE_MAXIMO)

    companion object {
        const val LIMITE = "limite"
        const val LIMITE_DEFECTO = 15
        const val LIMITE_MAXIMO = 50
        private val EN_RUTA = Regex("\\{(\\w+)}")
    }
}

/**
 * @param erp nombre del parametro en la consulta del ERP; null si va en la ruta.
 */
data class ParametroLectura(
    val nombre: String,
    val tipo: String,
    val requerido: Boolean,
    val descripcion: String,
    val erp: String? = null,
)

/**
 * Las lecturas de todos los modulos (fase 2). Mismos verbos en todos:
 * `.resumen` para totales, `.listar` para lo mas reciente, `.buscar` cuando
 * hay texto que buscar y `.ver` para el detalle de uno.
 *
 * Quedan fuera a proposito planilla, documentos FEL y expediente clinico:
 * son datos sensibles y van con su propia opcion por empresa (fase 4).
 */
object Lecturas {

    private fun req(modulo: String?, vararg permisos: String) = ToolRequirement(modulo, permisos.toList())
    private fun id(nombre: String, de: String) = ParametroLectura(nombre, "integer", true, "Id $de")
    private fun dias(defecto: String) =
        ParametroLectura("dias", "integer", false, "Cuantos dias hacia atras ($defecto si no se indica)", erp = "days")
    private fun periodo() = ParametroLectura(
        "periodoId", "integer", false,
        "Id del periodo contable (de contabilidad.periodos); sin el, el periodo actual", erp = "periodId",
    )

    // Espejo de las reglas del ERP (PermissionCatalog): quien puede leer cada recurso.
    private val VER_VENTAS = arrayOf(
        "pos|ver", "billing|ver", "returns|ver", "cash|ver", "reports|ver",
        "cxc|ver", "clients|ver", "projects|ver", "quotes|ver",
    )
    private val VER_CAJA = arrayOf("cash|ver", "pos|ver", "salud_billing|ver", "billing|ver", "reports|ver")
    private val VER_PROYECTOS = arrayOf("projects|ver", "quotes|ver", "reports|ver", "purchases|ver")
    private val VER_CONTABLE = arrayOf(
        "accounting|ver", "postingtemplates|ver", "costcenters|ver", "presupuestos|ver",
        "ledger|ver", "financials|ver", "banks|ver", "bankrec|ver",
    )
    private val VER_ESTADOS = arrayOf("financials|ver", "accounting|ver")
    private val VER_BANCOS = arrayOf("banks|ver", "bankrec|ver", "cxc|ver", "cxp|ver")

    val TODAS: List<Lectura> = listOf(
        // ── General ──
        Lectura(
            "tablero.resumen",
            "Indicadores del negocio de los ultimos dias: ventas, tickets, productos mas vendidos y alertas, " +
                "como en el Dashboard. Usala para \"como vamos\" o \"como estuvo la semana\".",
            "/api/dashboard", listOf(dias("7")),
        ),
        Lectura(
            "sucursales.listar", "Las sucursales de la empresa con su id, nombre y direccion.",
            "/api/branches", lista = true,
        ),

        // ── Operacion ──
        Lectura(
            "ventas.resumen",
            "Totales de ventas de los ultimos dias: monto, cantidad, ticket promedio y su desglose por dia, " +
                "forma de pago o producto segun lo que entregue el ERP.",
            "/api/reports/sales", listOf(dias("30")), req(null, "reports|ver"),
        ),
        Lectura(
            "ventas.listar", "Las ventas mas recientes con su numero, fecha, cliente, total, forma de pago y estado.",
            "/api/sales", requisito = req(null, *VER_VENTAS), lista = true,
        ),
        Lectura(
            "ventas.ver", "El detalle de una venta: lineas, pagos, cliente, estado y su documento FEL si lo tiene.",
            "/api/sales/{ventaId}", listOf(id("ventaId", "de la venta (de ventas.listar)")), req(null, *VER_VENTAS),
        ),
        Lectura(
            "caja.listar",
            "Las cajas (turnos de caja) con su cajero, apertura, cierre y montos. Filtra por estado: open (abiertas) o closed (cerradas).",
            "/api/cash-registers",
            listOf(ParametroLectura("estado", "string", false, "open o closed; sin el, todas", erp = "status")),
            req("pos", *VER_CAJA), lista = true,
            // El ERP las lista sin orden; las demas listas ya vienen de la mas reciente.
            recientesPor = "openedAt",
        ),
        Lectura(
            "caja.ver", "El detalle de una caja: ventas, ingresos y egresos, el corte y la diferencia.",
            "/api/cash-registers/{cajaId}/detail", listOf(id("cajaId", "de la caja (de caja.listar)")), req("pos", *VER_CAJA),
        ),
        Lectura(
            "devoluciones.listar", "Las notas de credito (devoluciones) mas recientes con su venta, motivo y monto.",
            "/api/credit-notes", requisito = req("pos", "returns|ver", "billing|ver"), lista = true,
        ),

        // ── Inventario ──
        Lectura(
            "inventario.movimientos", "Entradas y salidas de un producto (ventas, compras, ajustes, traslados) con fecha y cantidad.",
            "/api/stock/movements",
            listOf(ParametroLectura("productId", "integer", true, "Id del producto (de productos.search)", erp = "productId")),
            lista = true,
        ),
        Lectura(
            "inventario.alertas", "Avisos de inventario: productos bajo el minimo, agotados y lotes por vencer o vencidos.",
            "/api/stock/alerts",
        ),
        Lectura(
            "inventario.reponer", "Sugerencia de compra: que productos reponer y cuanto, segun lo vendido en los ultimos dias.",
            "/api/stock/reorder", listOf(dias("30")),
        ),
        Lectura(
            "transferencias.listar", "Los traslados de mercaderia entre sucursales con su estado.",
            "/api/transfers", requisito = req("inventory_plus", "transfers|ver", "inventory|ver"), lista = true,
        ),
        Lectura(
            "conteos.listar", "Los conteos fisicos de inventario con su estado y diferencias.",
            "/api/stock-counts", requisito = req("inventory_plus", "stockcount|ver", "inventory|ver"), lista = true,
        ),
        Lectura(
            "proveedores.buscar", "Busca proveedores por nombre o NIT. Devuelve id, nombre, NIT y contacto.",
            "/api/suppliers",
            listOf(ParametroLectura("texto", "string", false, "Nombre o NIT; sin el, los primeros", erp = "search")),
            lista = true,
        ),
        Lectura(
            "compras.ordenes", "Las ordenes de compra mas recientes con proveedor, total y estado.",
            "/api/purchase-orders", requisito = req("purchases", "purchases|ver", "cxp|ver", "projects|ver", "inventory|ver"), lista = true,
        ),
        Lectura(
            "compras.facturas", "Las facturas de proveedor mas recientes con su total, saldo y vencimiento.",
            "/api/purchase-invoices", requisito = req("purchases", "purchases|ver", "cxp|ver"), lista = true,
        ),
        Lectura(
            "cxp.pagos", "Los pagos a proveedores mas recientes con su factura, monto y forma de pago.",
            "/api/supplier-payments", requisito = req("purchases", "cxp|ver", "purchases|ver"), lista = true,
        ),

        // ── Analisis ──
        Lectura(
            "proyectos.listar", "Los proyectos mas recientes con cliente, estado, monto y avance.",
            "/api/projects", requisito = req("quotes", *VER_PROYECTOS), lista = true,
        ),
        Lectura(
            "proyectos.ver", "El detalle de un proyecto: cotizacion, cobros, compras y materiales.",
            "/api/projects/{proyectoId}", listOf(id("proyectoId", "del proyecto (de proyectos.listar)")), req("quotes", *VER_PROYECTOS),
        ),
        Lectura(
            "proyectos.rentabilidad", "Ranking de proyectos por ganancia: ingreso, costo y margen.",
            "/api/reports/project-profitability",
            listOf(
                ParametroLectura("orden", "string", false, "amount (quetzales, por defecto) o percent (margen %)", erp = "orderBy"),
                ParametroLectura("estados", "string", false, "Estados separados por coma, o all", erp = "status"),
                ParametroLectura("cuantos", "integer", false, "Cuantos proyectos en el ranking", erp = "limit"),
            ),
            req(null, "reports|ver", "projects|ver"),
        ),
        Lectura(
            "promociones.listar", "Las promociones con su vigencia, condiciones y descuento.",
            "/api/promotions", requisito = req("commercial"), lista = true,
        ),

        // ── CRM ──
        Lectura(
            "cxc.antiguedad", "Cuentas por cobrar por antiguedad: cuanto debe cada cliente y desde hace cuanto (al dia, 30, 60, 90+).",
            "/api/receivables/aging", requisito = req("commercial", "cxc|ver", "clients|ver", "reports|ver"),
        ),
        Lectura(
            "cxc.pagos", "Los cobros recibidos mas recientes, de todos o de un cliente.",
            "/api/payments",
            listOf(ParametroLectura("clienteId", "integer", false, "Id del cliente (de clientes.buscar)", erp = "clientId")),
            req(null, "cxc|ver", "clients|ver", "projects|ver", "quotes|ver", "billing|ver", "pos|ver"), lista = true,
        ),
        Lectura(
            "fidelizacion.cuentas", "Las cuentas de puntos de los clientes con su saldo.",
            "/api/loyalty/accounts", requisito = req("commercial", "loyalty|ver", "clients|ver", "pos|ver"), lista = true,
        ),

        // ── Contabilidad ──
        Lectura(
            "contabilidad.periodos", "Los periodos contables con su id, fechas y si estan abiertos o cerrados.",
            "/api/accounting-periods", requisito = req("accounting", *VER_CONTABLE, "payroll|ver", "fixedassets|ver"), lista = true,
        ),
        Lectura(
            "contabilidad.cuentas", "El catalogo de cuentas contables con su id, codigo, nombre y tipo.",
            "/api/accounts", requisito = req("accounting", *VER_CONTABLE, "cxc|ver", "cxp|ver", "payroll|ver", "fixedassets|ver"),
            lista = true,
        ),
        Lectura(
            "contabilidad.estado_resultados", "Estado de resultados de un periodo: ingresos, costos, gastos y utilidad.",
            "/api/accounting/income-statement", listOf(periodo()), req("accounting", *VER_ESTADOS),
        ),
        Lectura(
            "contabilidad.balance_general", "Balance general de un periodo: activo, pasivo y patrimonio.",
            "/api/accounting/balance-sheet", listOf(periodo()), req("accounting", *VER_ESTADOS),
        ),
        Lectura(
            "contabilidad.balance_comprobacion", "Balance de comprobacion de un periodo: saldos deudores y acreedores por cuenta.",
            "/api/accounting/trial-balance", listOf(periodo()), req("accounting", "financials|ver", "ledger|ver", "accounting|ver"),
        ),
        Lectura(
            "contabilidad.mayor", "El mayor de una cuenta en un periodo: sus movimientos y saldo.",
            "/api/accounting/ledger/account/{cuentaId}",
            listOf(id("cuentaId", "de la cuenta (de contabilidad.cuentas)"), periodo()),
            req("accounting", "ledger|ver", "financials|ver", "accounting|ver"),
        ),
        Lectura(
            "contabilidad.partidas", "Las partidas contables mas recientes con fecha, concepto y total.",
            "/api/journal-entries", requisito = req("accounting", "accounting|ver", "ledger|ver", "financials|ver", "bankrec|ver"),
            lista = true,
        ),
        Lectura(
            "contabilidad.partida", "El detalle de una partida contable: sus lineas al debe y al haber.",
            "/api/journal-entries/{partidaId}", listOf(id("partidaId", "de la partida (de contabilidad.partidas)")),
            req("accounting", "accounting|ver", "ledger|ver", "financials|ver", "bankrec|ver"),
        ),
        Lectura(
            "bancos.cuentas", "Las cuentas bancarias de la empresa con su banco y saldo.",
            "/api/bank-accounts", requisito = req("accounting", *VER_BANCOS), lista = true,
        ),
        Lectura(
            "bancos.movimientos", "Los movimientos de una cuenta bancaria: depositos, cheques y transferencias.",
            "/api/bank-accounts/{cuentaBancariaId}/movements",
            listOf(id("cuentaBancariaId", "de la cuenta bancaria (de bancos.cuentas)")), req("accounting", *VER_BANCOS), lista = true,
        ),
        Lectura(
            "presupuestos.listar", "Los presupuestos con su periodo, monto y ejecucion.",
            "/api/budgets", requisito = req("accounting", "presupuestos|ver", "accounting|ver"), lista = true,
        ),
        Lectura(
            "activos.listar", "Los activos fijos con su valor, depreciacion acumulada y valor en libros.",
            "/api/fixed-assets", requisito = req("accounting", "fixedassets|ver"), lista = true,
        ),

        // ── Administracion ──
        Lectura(
            "auditoria.buscar", "La bitacora de auditoria: quien hizo que y cuando, de todo o de un modulo.",
            "/api/audit-log",
            listOf(ParametroLectura("modulo", "string", false, "Modulo (p. ej. ventas, inventario); sin el, todo", erp = "module")),
            req(null, "audit|ver"), lista = true,
        ),
    )

    private val POR_NOMBRE: Map<String, Lectura> = TODAS.associateBy { it.nombre }

    fun porNombre(nombre: String): Lectura? = POR_NOMBRE[nombre]

    fun es(nombre: String): Boolean = nombre in POR_NOMBRE
}

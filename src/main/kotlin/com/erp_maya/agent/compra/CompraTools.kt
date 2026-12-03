package com.erp_maya.agent.compra

import com.erp_maya.agent.api.dto.AgentEvent
import com.erp_maya.agent.api.dto.TurnInput
import com.erp_maya.agent.context.domain.ExecutionContext
import com.erp_maya.agent.erp.client.ErpClient
import com.erp_maya.agent.erp.domain.ErpException
import com.erp_maya.agent.erp.domain.ErpPurchasePreview
import com.erp_maya.agent.erp.domain.ProductSummary
import com.erp_maya.agent.model.repository.AgentRunRepository
import com.erp_maya.agent.prompt.domain.AdjuntoChat
import com.erp_maya.agent.prompt.domain.SessionState
import com.erp_maya.agent.tools.domain.PendingWrite
import com.erp_maya.agent.tools.domain.ToolCall
import com.erp_maya.agent.tools.domain.ToolResult
import com.erp_maya.agent.tools.service.GateDecision
import com.erp_maya.agent.tools.service.WriteContext
import com.erp_maya.agent.tools.service.WriteGate
import com.erp_maya.agent.tools.service.esVerdadero
import io.micronaut.serde.ObjectMapper
import jakarta.inject.Singleton
import org.slf4j.LoggerFactory
import java.math.BigDecimal

/** Lo que deja una herramienta o un boton de compras. */
data class CompraPaso(
    val resultado: ToolResult,
    val compra: CompraBorrador?,
    val tarjeta: AgentEvent.Card? = null,
    /** La vista previa del ERP que se mostro, si hubo. */
    val previo: ErpPurchasePreview? = null,
)

/** Lo que deja un boton del panel de compras (sin modelo). */
data class AccionCompra(
    val mensaje: String,
    val compra: CompraBorrador?,
    val pendiente: PendingWrite?,
    val tarjetas: List<AgentEvent.Card> = emptyList(),
)

/**
 * Las herramientas `compras.*`: registrar una compra desde la foto (o el PDF) de la
 * factura que el usuario adjunto en el chat.
 *
 *  - `compras.leer_factura` lee la imagen o el PDF, reconoce proveedor y productos y
 *    deja la compra en revision, con su vista previa del ERP en el panel;
 *  - `compras.ajustar` la corrige con lo que diga el usuario;
 *  - `compras.registrar` (escritura) la registra en el ERP.
 *
 * La compra en revision vive en el estado del hilo, no en los argumentos: la
 * vista previa declara su escritura equivalente ([ToolResult.Ok.vistaPrevia])
 * y el registro pasa por la misma [WriteGate] que cualquier escritura, con lo
 * que se compara contra esa huella. Quien puede usarlas, en que canal y con
 * que tope se concede en la consola, como toda herramienta.
 */
@Singleton
open class CompraTools(
    private val erp: ErpClient,
    private val lector: LectorFacturas,
    private val gate: WriteGate,
    private val corridas: AgentRunRepository,
    private val json: ObjectMapper,
) {

    open fun ejecutar(
        contexto: ExecutionContext,
        conversationId: Long,
        turnId: Long?,
        call: ToolCall,
        actual: CompraBorrador?,
        adjuntos: List<AdjuntoChat>,
        turno: WriteContext,
    ): CompraPaso = try {
        when (call.name) {
            LEER -> leer(contexto, conversationId, turnId, call, actual, adjuntos)
            AJUSTAR -> ajustar(contexto, conversationId, call, actual)
            REGISTRAR -> registrar(contexto, conversationId, actual, turno)
            else -> CompraPaso(ToolResult.Failed(call.name, "La herramienta '${call.name}' no tiene implementacion"), actual)
        }
    } catch (e: ErpException) {
        log.warn("{} fallo contra el ERP: {}", call.name, e.message)
        CompraPaso(ToolResult.Failed(call.name, e.message ?: "El ERP no respondio"), actual)
    } catch (e: IllegalArgumentException) {
        CompraPaso(ToolResult.Failed(call.name, e.message ?: "Datos invalidos"), actual)
    } catch (e: FacturaIlegibleException) {
        log.warn("no se pudo leer la factura: {}", e.message)
        CompraPaso(ToolResult.Failed(call.name, e.message ?: "No se pudo leer la factura"), actual)
    }

    // ── Herramientas ──────────────────────────────────────────────────────

    private fun leer(
        contexto: ExecutionContext,
        conversationId: Long,
        turnId: Long?,
        call: ToolCall,
        actual: CompraBorrador?,
        adjuntos: List<AdjuntoChat>,
    ): CompraPaso {
        if (adjuntos.isEmpty()) {
            return fallo(call, actual, "El usuario no ha adjuntado ningun archivo en esta conversacion. Pidele que adjunte la foto o el PDF de la factura con el clip (o que lo arrastre al chat).")
        }
        val n = call.longArg("adjunto")?.toInt()
        val adjunto = if (n == null) adjuntos.last() else adjuntos.getOrNull(n - 1)
            ?: return fallo(call, actual, "No hay un adjunto $n: hay ${adjuntos.size}.")
        val id = adjunto.ref.toLongOrNull()
            ?: return fallo(call, actual, "Ese adjunto no es un archivo del ERP.")
        val t = contexto.tenantId
        val bytes = erp.attachment(t, conversationId, id)
            ?: return fallo(call, actual, "El archivo ya no esta disponible (vencio o se borro): pidele que lo adjunte de nuevo.")

        val lectura = lector.leer(contexto, bytes, call.stringArg("nota"))
        auditar(contexto, conversationId, turnId, lectura)
        val f = lectura.factura
        when {
            f.documentoPersonal == true -> return fallo(call, actual, "El adjunto es un documento personal: no se transcribe. Pidele la foto o el PDF de la factura.")
            f.esFactura == false -> return fallo(call, actual, "El adjunto no parece una factura de compra (${f.notas ?: "sin detalle"}). Pidele la foto o el PDF de la factura.")
            f.lineas.isNullOrEmpty() && f.total == null -> return fallo(
                call, actual, "No se pudo leer la factura (${f.notas ?: "imagen poco clara"}). Pidele una foto mas nitida, de frente y con buena luz, o el PDF original.",
            )
        }

        var borrador = CompraRules.desdeLectura(f, id)
        // Primera vista: el ERP reconoce al proveedor por su NIT.
        borrador = CompraRules.conPrevio(borrador, erp.purchasePreview(t, conversationId, CompraRules.peticion(borrador)))
        borrador = reconocer(t, conversationId, borrador)
        val previo = erp.purchasePreview(t, conversationId, CompraRules.peticion(borrador))
        borrador = CompraRules.conPrevio(borrador, previo)
        log.info(
            "compras.leer_factura tenant={} conversation={} renglones={} proveedor={} listo={}",
            t, conversationId, borrador.lineas.size, previo.supplier.status, previo.ready,
        )
        return mostrado(LEER, borrador, previo)
    }

    private fun ajustar(contexto: ExecutionContext, conversationId: Long, call: ToolCall, actual: CompraBorrador?): CompraPaso {
        val b = vigente(actual) ?: return fallo(call, actual, sinCompra(actual))
        val t = contexto.tenantId
        val ajuste = ajusteDelModelo(t, conversationId, call)
        return cambiar(t, conversationId, b, ajuste, AJUSTAR)
    }

    private fun registrar(
        contexto: ExecutionContext,
        conversationId: Long,
        actual: CompraBorrador?,
        turno: WriteContext,
    ): CompraPaso {
        val b = vigente(actual) ?: return CompraPaso(ToolResult.Failed(REGISTRAR, sinCompra(actual)), actual)
        if (!b.listo) {
            return CompraPaso(
                ToolResult.Failed(REGISTRAR, "Aun no se puede registrar: " + b.errores.joinToString(" ").ifBlank { "revisa la vista previa." }),
                b,
            )
        }
        // La misma compuerta que toda escritura, contra la compra tal como se mostro.
        val call = ToolCall(REGISTRAR, CompraRules.escritura(b))
        when (val veredicto = gate.evaluate(contexto, call, turno)) {
            is GateDecision.Escalate -> {
                log.warn("compras.registrar bloqueada tenant={} conversation={} motivo={}", contexto.tenantId, conversationId, veredicto.reason)
                return CompraPaso(ToolResult.Escalate(REGISTRAR, veredicto.reason.name, veredicto.message), b)
            }
            GateDecision.Allow -> Unit
        }
        val r = erp.purchaseRegister(contexto.tenantId, conversationId, CompraRules.peticion(b))
        val hecha = b.copy(
            version = b.version + 1,
            registrada = CompraRegistrada(
                facturaId = r.invoiceId,
                documento = r.docNumber,
                proveedor = r.supplierName,
                ordenCompra = r.purchaseOrderNumber,
                productosNuevos = r.createdProductIds.size,
                total = r.total,
            ),
        )
        log.info(
            "compras.registrar tenant={} conversation={} factura={} productos_nuevos={} renglones={}",
            contexto.tenantId, conversationId, r.invoiceId, r.createdProductIds.size, r.receivedLines,
        )
        return CompraPaso(
            ToolResult.Ok(
                REGISTRAR,
                linkedMapOf(
                    "registrada" to true,
                    "factura" to r.docNumber,
                    "proveedor" to r.supplierName + if (r.supplierCreated) " (proveedor nuevo)" else "",
                    "ingreso_bodega" to r.purchaseOrderNumber,
                    "renglones_a_bodega" to r.receivedLines,
                    "productos_nuevos" to r.createdProductIds.size,
                    "total" to r.total,
                    "nota" to if (r.createdProductIds.isNotEmpty()) {
                        "Los productos nuevos quedaron sin precio de venta, pendientes de revision en Inventario."
                    } else null,
                ).filterValues { it != null },
            ),
            hecha,
            CompraCards.registrada(hecha, r),
        )
    }

    // ── Botones del panel ─────────────────────────────────────────────────

    /**
     * Un boton del panel de la compra. No pasa por el modelo: la intencion ya
     * es exacta. Pulsar «Registrar compra» es la confirmacion explicita del
     * usuario, igual que elegir la opcion `confirm`; lo demas (vista previa
     * en un turno anterior, sin cambios desde entonces, tope) lo sigue
     * exigiendo la compuerta.
     */
    open fun accion(contexto: ExecutionContext, conversationId: Long, estado: SessionState, input: TurnInput): AccionCompra {
        val actual = estado.compra
        val payload = input.payload.orEmpty()
        val t = contexto.tenantId
        return try {
            when (input.actionId) {
                ACCION_DESCARTAR -> AccionCompra(
                    mensaje = "Descarté la compra en revisión; no se registró nada.",
                    compra = null,
                    pendiente = estado.pendingWrite?.takeUnless { it.tool == REGISTRAR },
                    tarjetas = listOf(CompraCards.descartada()),
                )
                ACCION_EDITAR, ACCION_REGISTRAR -> {
                    val b = vigente(actual) ?: return AccionCompra(sinCompra(actual), actual, estado.pendingWrite)
                    val version = (payload["version"] as? Number)?.toInt() ?: payload["version"]?.toString()?.toIntOrNull()
                    if (version != null && version != b.version) {
                        // El modelo la cambio mientras el usuario la editaba: se muestra la de ahora.
                        val previo = erp.purchasePreview(t, conversationId, CompraRules.peticion(b))
                        val al = CompraRules.conPrevio(b, previo)
                        return AccionCompra(
                            "La compra cambió mientras la editaba. Revise la vista previa actualizada.",
                            al,
                            pendienteDe(estado, al, previo),
                            listOf(CompraCards.previo(al, previo)),
                        )
                    }
                    if (input.actionId == ACCION_EDITAR) {
                        val paso = cambiar(t, conversationId, b, ajusteDelPanel(payload), AJUSTAR)
                        val nuevo = paso.compra ?: b
                        AccionCompra(
                            mensaje = if (nuevo.listo) "Listo. Revise la compra y pulse «Registrar compra»."
                            else "Guardé los cambios. Falta: " + nuevo.errores.joinToString(" "),
                            compra = nuevo,
                            pendiente = paso.previo?.let { pendienteDe(estado, nuevo, it) } ?: estado.pendingWrite,
                            tarjetas = listOfNotNull(paso.tarjeta),
                        )
                    } else {
                        val paso = registrar(contexto, conversationId, b, WriteContext(estado.turn, estado.pendingWrite, confirmed = true))
                        when (val r = paso.resultado) {
                            is ToolResult.Ok -> AccionCompra(
                                mensaje = "Compra registrada: factura ${paso.compra?.registrada?.documento} de " +
                                    "${paso.compra?.registrada?.proveedor?.trimEnd('.')}." +
                                    if ((paso.compra?.registrada?.productosNuevos ?: 0) > 0) {
                                        " Los productos nuevos quedaron sin precio de venta, pendientes de revisión en Inventario."
                                    } else "",
                                compra = paso.compra,
                                pendiente = estado.pendingWrite?.takeUnless { it.tool == REGISTRAR },
                                tarjetas = listOfNotNull(paso.tarjeta),
                            )
                            is ToolResult.Escalate -> AccionCompra("No se registró: ${r.message}.", b, estado.pendingWrite)
                            is ToolResult.Failed -> AccionCompra("No se registró: ${r.message}", b, estado.pendingWrite)
                        }
                    }
                }
                else -> AccionCompra("No reconozco la acción '${input.actionId}'.", actual, estado.pendingWrite)
            }
        } catch (e: ErpException) {
            AccionCompra(e.message ?: "El ERP no respondió.", actual, estado.pendingWrite)
        } catch (e: IllegalArgumentException) {
            AccionCompra(e.message ?: "Datos inválidos.", actual, estado.pendingWrite)
        }
    }

    /** Texto con el que el boton queda en el historial. */
    fun describir(input: TurnInput): String = when (input.actionId) {
        ACCION_EDITAR -> "[Panel] Corregir la compra en revisión"
        ACCION_REGISTRAR -> "[Panel] Registrar compra"
        ACCION_DESCARTAR -> "[Panel] Descartar compra"
        else -> "[Panel] ${input.actionId}"
    }

    // ── Piezas ────────────────────────────────────────────────────────────

    private fun cambiar(t: Long, conversationId: Long, b: CompraBorrador, ajuste: AjusteCompra, herramienta: String): CompraPaso {
        var nuevo = CompraRules.aplicar(b, ajuste)
        // Otro proveedor: se vuelve a reconocer lo que el usuario no decidio.
        if (nuevo.proveedor.id != b.proveedor.id) {
            nuevo = CompraRules.conPrevio(nuevo, erp.purchasePreview(t, conversationId, CompraRules.peticion(nuevo)))
            nuevo = reconocer(t, conversationId, nuevo)
        }
        val previo = erp.purchasePreview(t, conversationId, CompraRules.peticion(nuevo))
        nuevo = CompraRules.conPrevio(nuevo, previo)
        return mostrado(herramienta, nuevo, previo)
    }

    /** Resultado de una vista previa: la tarjeta y la escritura equivalente para la compuerta. */
    private fun mostrado(herramienta: String, b: CompraBorrador, previo: ErpPurchasePreview) = CompraPaso(
        ToolResult.Ok(herramienta, CompraRules.resumen(b, previo), vistaPrevia = ToolCall(REGISTRAR, CompraRules.escritura(b))),
        b,
        CompraCards.previo(b, previo),
        previo,
    )

    private fun pendienteDe(estado: SessionState, b: CompraBorrador, previo: ErpPurchasePreview): PendingWrite =
        gate.previsualizado(estado.pendingWrite, ToolCall(REGISTRAR, CompraRules.escritura(b)), previo.total, estado.turn)

    /** Busca el producto de cada renglon: primero entre los del proveedor, luego en el catalogo. */
    private fun reconocer(t: Long, conversationId: Long, b: CompraBorrador): CompraBorrador {
        val delProveedor = b.proveedor.id?.let { id ->
            runCatching { erp.productsBySupplier(t, conversationId, id) }
                .onFailure { log.debug("sin productos del proveedor {}: {}", id, it.message) }
                .getOrDefault(emptyList())
        }.orEmpty()
        val cache = mutableMapOf<String, List<ProductSummary>>()
        fun buscar(q: String) = cache.getOrPut(q.lowercase()) {
            runCatching { erp.searchProducts(t, conversationId, q, POR_BUSQUEDA) }
                .onFailure { log.debug("busqueda de producto fallo: {}", it.message) }
                .getOrDefault(emptyList())
        }
        return b.copy(
            lineas = b.lineas.map { l ->
                if (l.coincidencia == CompraRules.COINCIDE_USUARIO || l.omitir) l
                else CompraRules.elegir(l, delProveedor, CompraRules.consultas(l).flatMap(::buscar))
            },
        )
    }

    private fun ajusteDelModelo(t: Long, conversationId: Long, call: ToolCall): AjusteCompra {
        var proveedorId = call.longArg("proveedor_id")
        val proveedorNombre = call.stringArg("proveedor_nombre")
        val proveedorNit = call.stringArg("proveedor_nit")
        // Solo el nombre: si hay un unico proveedor que coincide, es ese.
        if (proveedorId == null && proveedorNombre != null && proveedorNit == null) {
            val encontrados = runCatching { erp.searchSuppliers(t, conversationId, proveedorNombre) }.getOrDefault(emptyList())
            if (encontrados.size == 1) proveedorId = encontrados.single().id
        }
        val linea = call.longArg("linea")?.toInt()
        val productoId = call.longArg("producto_id")
        val cambiosLinea = linea?.let { n ->
            AjusteLinea(
                indice = n - 1,
                productoId = productoId,
                productoNombre = productoId?.let { id -> runCatching { erp.getProduct(t, conversationId, id)?.name }.getOrNull() },
                nuevo = call.stringArg("crear_producto"),
                omitir = call.arguments["omitir"]?.let(::esVerdadero),
                cantidad = call.decimalArg("cantidad"),
                precioUnitario = call.decimalArg("precio_unitario"),
                lote = call.stringArg("lote"),
                vence = call.stringArg("vence"),
            )
        }
        if (cambiosLinea == null && (productoId != null || call.stringArg("crear_producto") != null)) {
            throw IllegalArgumentException("Indica el renglon (linea) al que va el producto.")
        }
        return AjusteCompra(
            proveedorId = proveedorId,
            proveedorNombre = proveedorNombre,
            proveedorNit = proveedorNit,
            documento = call.stringArg("documento"),
            autorizacion = call.stringArg("autorizacion"),
            fecha = call.stringArg("fecha"),
            vencimiento = call.stringArg("vencimiento"),
            sucursalId = call.longArg("sucursal_id"),
            lineas = listOfNotNull(cambiosLinea),
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun ajusteDelPanel(p: Map<String, Any?>): AjusteCompra {
        fun num(v: Any?): BigDecimal? = when (v) {
            is BigDecimal -> v
            is Number -> BigDecimal(v.toString())
            is String -> v.trim().takeIf { it.isNotEmpty() }?.toBigDecimalOrNull()
            else -> null
        }
        fun id(v: Any?): Long? = num(v)?.toLong()
        fun txt(v: Any?): String? = v?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        val lineas = (p["lines"] as? List<Map<String, Any?>>).orEmpty().mapNotNull { l ->
            val indice = id(l["index"])?.toInt() ?: return@mapNotNull null
            AjusteLinea(
                indice = indice,
                productoId = id(l["product_id"]),
                productoNombre = txt(l["product_name"]),
                nuevo = txt(l["new_name"]),
                omitir = l["skip"]?.let(::esVerdadero),
                cantidad = num(l["qty"]),
                precioUnitario = num(l["unit_price"]),
                importe = num(l["line_total"]),
                lote = l["lot"]?.toString(),
                vence = l["expiry"]?.toString(),
            )
        }
        return AjusteCompra(
            proveedorId = id(p["supplier_id"]),
            proveedorNombre = txt(p["supplier_name"]),
            proveedorNit = txt(p["supplier_nit"]),
            documento = txt(p["doc_number"]),
            autorizacion = txt(p["fel_authorization"]),
            fecha = txt(p["invoice_date"]),
            vencimiento = txt(p["due_date"]),
            sucursalId = id(p["branch_id"]),
            total = num(p["total"]),
            lineas = lineas,
        )
    }

    private fun auditar(contexto: ExecutionContext, conversationId: Long, turnId: Long?, lectura: LectorFacturas.Lectura) {
        val c = lectura.corrida
        runCatching {
            corridas.record(
                turnId = turnId,
                conversationId = conversationId,
                agentId = contexto.agent.id,
                modelId = c.model.id,
                promptVersionId = contexto.prompt.id,
                usage = c.completion.usage,
                toolsCalledJson = json.writeValueAsString(listOf(LEER)),
                latencyMs = c.latencyMs,
                fallbackUsed = c.fallbackUsed,
                tenantAgentId = contexto.tenantAgent?.id,
                kind = AgentRunRepository.KIND_VISION,
            )
        }.onFailure { log.warn("no se pudo auditar la lectura de la factura: {}", it.message) }
    }

    private fun vigente(b: CompraBorrador?): CompraBorrador? = b?.takeIf { it.registrada == null }

    private fun sinCompra(b: CompraBorrador?): String =
        if (b?.registrada != null) "Esa compra ya se registro (factura ${b.registrada.documento}). Para otra, adjunta su factura."
        else "No hay una compra en revision: primero lee la factura con compras.leer_factura."

    private fun fallo(call: ToolCall, actual: CompraBorrador?, mensaje: String) =
        CompraPaso(ToolResult.Failed(call.name, mensaje), actual)

    companion object {
        const val PREFIJO = "compras."
        const val LEER = "compras.leer_factura"
        const val AJUSTAR = "compras.ajustar"
        const val REGISTRAR = "compras.registrar"

        const val ACCION_EDITAR = "compra_editar"
        const val ACCION_REGISTRAR = "compra_registrar"
        const val ACCION_DESCARTAR = "compra_descartar"
        val ACCIONES = setOf(ACCION_EDITAR, ACCION_REGISTRAR, ACCION_DESCARTAR)

        fun esAccion(actionId: String?): Boolean = actionId in ACCIONES

        private const val POR_BUSQUEDA = 8
        private val log = LoggerFactory.getLogger(CompraTools::class.java)
    }
}

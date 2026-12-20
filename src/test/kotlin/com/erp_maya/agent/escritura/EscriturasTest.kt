package com.erp_maya.agent.escritura

import com.erp_maya.agent.api.dto.TurnInput
import com.erp_maya.agent.context.domain.AgentRef
import com.erp_maya.agent.context.domain.Capabilities
import com.erp_maya.agent.context.domain.ChannelRef
import com.erp_maya.agent.context.domain.ExecutionContext
import com.erp_maya.agent.context.domain.ModelRef
import com.erp_maya.agent.context.domain.PromptRef
import com.erp_maya.agent.context.domain.TenantPolicy
import com.erp_maya.agent.context.domain.ToolGrant
import com.erp_maya.agent.context.domain.ToolMode
import com.erp_maya.agent.erp.client.ErpClient
import com.erp_maya.agent.erp.domain.ErpException
import com.erp_maya.agent.prompt.domain.SessionState
import com.erp_maya.agent.tools.domain.ToolCall
import com.erp_maya.agent.tools.domain.ToolResult
import com.erp_maya.agent.tools.service.ToolCatalog
import com.erp_maya.agent.tools.service.WriteGate
import io.micronaut.serde.ObjectMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import java.math.BigDecimal

class EscriturasTest {

    // ── catalogo ──

    @Test
    fun `cada escritura es de escritura, esta en el catalogo y no se previsualiza con otra herramienta`() {
        val catalogo = ToolCatalog()
        val nombres = Escrituras.TODAS.map { it.nombre }
        assertEquals(nombres.size, nombres.toSet().size)
        Escrituras.TODAS.forEach { e ->
            val d = requireNotNull(catalogo.byName(e.nombre))
            assertEquals(ToolMode.WRITE, d.mode)
            val spec = requireNotNull(d.write)
            assertNull(catalogo.byName(spec.previewTool), "${e.nombre}: su tarjeta es la previsualizacion")
            assertEquals(e.monto == null, spec.withoutAmount)
            assertTrue(e.ruta.startsWith("/api/"))
            assertEquals(e.requisito, d.requires, "${e.nombre} declara lo que pide el ERP")
            assertTrue(d.description.contains("Confirmar"), "${e.nombre} avisa que no se ejecuta sola")
            e.campos.forEach { c -> assertTrue(c.descripcion.length in 10..250, "${e.nombre}.${c.nombre}") }
        }
        assertTrue("cxc|crear" in Escrituras.porNombre["cxc.registrar_cobro"]!!.requisito.anyOf)
        assertEquals("inventory_plus", Escrituras.porNombre["transferencias.crear"]!!.requisito.module)
    }

    // ── argumentos ──

    @Test
    fun `limpia montos, ids y opciones como los escribe el modelo`() {
        val cobro = Escrituras.porNombre["cxc.registrar_cobro"]!!
        val a = cobro.limpiar(
            ToolCall(cobro.nombre, mapOf("cliente_id" to "12", "monto" to "Q 1,250.50", "metodo" to "Depósito", "cuenta_bancaria_id" to 3.0)),
        )
        assertEquals(12L, a["cliente_id"])
        assertEquals(BigDecimal("1250.5"), a["monto"])
        assertEquals("deposito", a["metodo"])
        assertEquals(3L, a["cuenta_bancaria_id"])
        assertEquals(
            mapOf("clientId" to 12L, "amount" to BigDecimal("1250.5"), "method" to "deposito", "bankAccountId" to 3L),
            cobro.cuerpo(a),
        )
    }

    @Test
    fun `dice todo lo que falta o esta mal de una vez`() {
        val cobro = Escrituras.porNombre["cxc.registrar_cobro"]!!
        val e = assertThrows(IllegalArgumentException::class.java) {
            cobro.limpiar(ToolCall(cobro.nombre, mapOf("monto" to -5, "metodo" to "bitcoin")))
        }
        assertTrue(e.message!!.contains("falta 'cliente_id'"))
        assertTrue(e.message!!.contains("mayor que cero"))
        assertTrue(e.message!!.contains("no es una opcion"))
        // Con transferencia hace falta la cuenta a la que entro el dinero.
        val sinCuenta = assertThrows(IllegalArgumentException::class.java) {
            cobro.limpiar(ToolCall(cobro.nombre, mapOf("cliente_id" to 1, "monto" to 10, "metodo" to "transferencia")))
        }
        assertTrue(sinCuenta.message!!.contains("cuenta_bancaria_id"))
    }

    @Test
    fun `un traslado lleva sus lineas al ERP y no va a la misma sucursal`() {
        val tr = Escrituras.porNombre["transferencias.crear"]!!
        val a = tr.limpiar(
            ToolCall(tr.nombre, mapOf("origen_id" to 1, "destino_id" to 2, "lineas" to listOf(mapOf("productId" to 5, "quantity" to "10")))),
        )
        assertEquals(listOf(mapOf("productId" to 5L, "quantity" to BigDecimal.TEN)), tr.cuerpo(a)["items"])
        val misma = assertThrows(IllegalArgumentException::class.java) {
            tr.limpiar(ToolCall(tr.nombre, mapOf("origen_id" to 1, "destino_id" to 1, "lineas" to listOf(mapOf("producto_id" to 5, "cantidad" to 1)))))
        }
        assertTrue(misma.message!!.contains("misma sucursal"))
        val ajuste = Escrituras.porNombre["inventario.ajustar"]!!
        assertThrows(IllegalArgumentException::class.java) {
            ajuste.limpiar(ToolCall(ajuste.nombre, mapOf("producto_id" to 1, "sucursal_id" to 1, "cantidad" to 0, "motivo" to "x")))
        }
    }

    // ── proponer ──

    @Test
    fun `proponer deja la tarjeta con los nombres y no escribe nada`() {
        val erp = ErpFalso()
        val p = tools(erp).proponer(contexto(tope = "5000"), 9, cobro(), turno = 4, actual = null)

        val ok = assertInstanceOf(ToolResult.Ok::class.java, p.resultado)
        assertEquals("esperando_confirmacion", (ok.data as Map<*, *>)["estado"])
        assertTrue(ok.data.toString().contains("NO está registrado"))
        val pendiente = requireNotNull(p.pendiente)
        assertEquals("cxc.registrar_cobro", pendiente.tool)
        assertEquals(0, BigDecimal("150").compareTo(pendiente.total))
        assertEquals(4, pendiente.turno)

        val tarjeta = requireNotNull(p.tarjeta)
        assertEquals(EscrituraTools.CARD, tarjeta.card)
        assertEquals(pendiente.id, tarjeta.data["id"])
        assertEquals("pending", tarjeta.data["status"])
        assertEquals("Q 150.00", tarjeta.data["total"])
        val filas = tarjeta.data["fields"] as List<*>
        assertTrue(filas.contains(mapOf("label" to "Cliente", "value" to "Juan Pérez · NIT 123")))
        assertTrue(filas.contains(mapOf("label" to "Forma de pago", "value" to "Efectivo")))
        assertTrue(erp.escrituras.isEmpty())
    }

    @Test
    fun `no propone sin tope, sobre el tope, fuera del panel o con un id que no existe`() {
        val t = tools(ErpFalso())
        fun fallo(p: PropuestaEscritura) = (assertInstanceOf(ToolResult.Failed::class.java, p.resultado) as ToolResult.Failed).message

        assertTrue(fallo(t.proponer(contexto(tope = null), 9, cobro(), 1, null)).contains("no hay un tope"))
        assertTrue(fallo(t.proponer(contexto(tope = "100"), 9, cobro(), 1, null)).contains("supera el tope de Q 100.00"))
        assertTrue(fallo(t.proponer(contexto(tope = "5000", canal = "whatsapp"), 9, cobro(), 1, null)).contains("panel de TINO"))
        assertTrue(fallo(t.proponer(contexto(tope = "5000"), 9, cobro(cliente = 404), 1, null)).contains("No existe el cliente con id 404"))
    }

    @Test
    fun `lo que no mueve dinero no necesita tope`() {
        val erp = ErpFalso()
        val call = ToolCall("inventario.ajustar", mapOf("producto_id" to 5, "sucursal_id" to 1, "cantidad" to -2, "motivo" to "merma"))
        val p = tools(erp).proponer(contexto(tope = null, tool = "inventario.ajustar"), 9, call, 1, null)
        assertInstanceOf(ToolResult.Ok::class.java, p.resultado)
        val filas = p.tarjeta!!.data["fields"] as List<*>
        assertTrue(filas.contains(mapOf("label" to "Producto", "value" to "Tabla pino (TP-1)")))
        assertTrue(filas.contains(mapOf("label" to "Ajuste", "value" to "-2")))
        assertNull(p.tarjeta!!.data["total"])
    }

    // ── botones ──

    @Test
    fun `confirmar ejecuta exactamente lo propuesto y deja la referencia`() {
        val erp = ErpFalso()
        val t = tools(erp)
        val ctx = contexto(tope = "5000")
        val pendiente = t.proponer(ctx, 9, cobro(), 4, null).pendiente!!

        val r = t.accion(ctx, 9, SessionState(turn = 5, escritura = pendiente), boton(EscrituraTools.ACCION_CONFIRMAR, pendiente.id))

        assertNull(r.pendiente)
        assertEquals("Cobro registrado (A-000015).", r.mensaje)
        assertEquals("done", r.tarjetas.single().data["status"])
        assertEquals("A-000015", r.tarjetas.single().data["reference"])
        val (ruta, cuerpo, herramienta) = erp.escrituras.single()
        assertEquals("/api/payments", ruta)
        assertEquals(mapOf("clientId" to 7L, "amount" to BigDecimal("150"), "method" to "efectivo"), cuerpo)
        assertEquals("cxc.registrar_cobro", herramienta)
    }

    @Test
    fun `una tarjeta vieja o cancelada no ejecuta nada`() {
        val erp = ErpFalso()
        val t = tools(erp)
        val ctx = contexto(tope = "5000")
        val pendiente = t.proponer(ctx, 9, cobro(), 4, null).pendiente!!
        val estado = SessionState(turn = 5, escritura = pendiente)

        val vieja = t.accion(ctx, 9, estado, boton(EscrituraTools.ACCION_CONFIRMAR, "otro"))
        assertEquals(pendiente, vieja.pendiente)
        assertEquals("expired", vieja.tarjetas.single().data["status"])

        val cancelada = t.accion(ctx, 9, estado, boton(EscrituraTools.ACCION_CANCELAR, pendiente.id))
        assertNull(cancelada.pendiente)
        assertEquals("cancelled", cancelada.tarjetas.single().data["status"])
        assertTrue(erp.escrituras.isEmpty())
    }

    @Test
    fun `la compuerta vuelve a revisar al confirmar`() {
        val erp = ErpFalso()
        val t = tools(erp)
        val pendiente = t.proponer(contexto(tope = "5000"), 9, cobro(), 4, null).pendiente!!
        val estado = SessionState(turn = 5, escritura = pendiente)

        // Le quitaron la herramienta en la consola mientras la tarjeta esperaba.
        val sinPermiso = t.accion(contexto(tope = "5000", tool = "otra.cosa"), 9, estado, boton(EscrituraTools.ACCION_CONFIRMAR, pendiente.id))
        assertEquals("failed", sinPermiso.tarjetas.single().data["status"])
        assertTrue(sinPermiso.mensaje.contains("ya no tiene concedida"))

        // Le bajaron el tope.
        val tope = t.accion(contexto(tope = "100"), 9, estado, boton(EscrituraTools.ACCION_CONFIRMAR, pendiente.id))
        assertTrue(tope.mensaje.contains("supera el tope"))

        // Mostrar y confirmar en el mismo turno no vale.
        val mismo = t.accion(contexto(tope = "5000"), 9, estado.copy(turn = 4), boton(EscrituraTools.ACCION_CONFIRMAR, pendiente.id))
        assertEquals("failed", mismo.tarjetas.single().data["status"])
        assertTrue(erp.escrituras.isEmpty())
    }

    @Test
    fun `si el ERP lo rechaza se dice por que y no se reintenta`() {
        val erp = ErpFalso(rechazo = "El cliente está inactivo")
        val t = tools(erp)
        val pendiente = t.proponer(contexto(tope = "5000"), 9, cobro(), 4, null).pendiente!!
        val r = t.accion(contexto(tope = "5000"), 9, SessionState(turn = 5, escritura = pendiente), boton(EscrituraTools.ACCION_CONFIRMAR, pendiente.id))
        assertEquals("No se registró: El cliente está inactivo", r.mensaje)
        assertNull(r.pendiente)
        assertEquals(1, erp.intentos)
    }

    @Test
    fun `el estado con la escritura pendiente sobrevive a guardarse`() {
        val json = ObjectMapper.getDefault()
        val pendiente = tools(ErpFalso()).proponer(contexto(tope = "5000"), 9, cobro(), 4, null).pendiente!!
        val estado = SessionState(turn = 5, escritura = pendiente)
        val leido = json.readValue(json.writeValueAsString(estado), SessionState::class.java)!!
        assertEquals(pendiente.id, leido.escritura?.id)
        assertEquals(0, pendiente.total.compareTo(leido.escritura!!.total))
        assertFalse(leido.escritura!!.argumentos.isBlank())
    }

    // ── apoyo ──

    private fun cobro(cliente: Int = 7) =
        ToolCall("cxc.registrar_cobro", mapOf("cliente_id" to cliente, "monto" to 150, "metodo" to "efectivo"))

    private fun boton(accion: String, id: String) = TurnInput(type = "action", actionId = accion, payload = mapOf("id" to id))

    private fun tools(erp: ErpFalso) = EscrituraTools(erp.cliente, ObjectMapper.getDefault(), WriteGate())

    /** Lee los nombres y anota las escrituras; el 404 es un id que no existe. */
    private class ErpFalso(val rechazo: String? = null) {
        val escrituras = mutableListOf<Triple<String, Map<*, *>, String>>()
        var intentos = 0

        val cliente: ErpClient = Proxy.newProxyInstance(ErpClient::class.java.classLoader, arrayOf(ErpClient::class.java)) { _, m, args ->
            when (m.name) {
                "leer" -> when (args[2] as String) {
                    "/api/clients/7" -> """{"id":7,"name":"Juan Pérez","nit":"123"}"""
                    "/api/products/5" -> """{"id":5,"name":"Tabla pino","sku":"TP-1"}"""
                    "/api/branches/1" -> """{"id":1,"name":"Central"}"""
                    else -> null
                }
                "escribir" -> {
                    intentos++
                    if (rechazo != null) throw ErpException(rechazo)
                    escrituras += Triple(args[3] as String, args[4] as Map<*, *>, args[5] as String)
                    """{"id":31,"receiptNumber":"A-000015","clientName":"Juan Pérez"}"""
                }
                else -> throw UnsupportedOperationException(m.name)
            }
        } as ErpClient
    }

    private fun contexto(tope: String?, canal: String = "erp", tool: String = "cxc.registrar_cobro") = ExecutionContext(
        tenantId = 1,
        channel = ChannelRef(1, canal, "$canal:1", Capabilities()),
        agent = AgentRef(1, "ventas", BigDecimal("0.2"), 5, 30000),
        model = ModelRef(1, "openai", "gpt-4o", 128000, true, true),
        fallbackModel = null,
        prompt = PromptRef(1, 1, "..."),
        tools = listOf(ToolGrant(tool, ToolMode.WRITE, false, tope?.let(::BigDecimal))),
        policy = TenantPolicy(1, true, null, null, null, "es-GT"),
    )
}

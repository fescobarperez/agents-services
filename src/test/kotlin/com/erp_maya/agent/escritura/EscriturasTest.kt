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
import com.erp_maya.agent.erp.domain.ErpAuthCreate
import com.erp_maya.agent.erp.domain.ErpAuthEvaluate
import com.erp_maya.agent.erp.domain.ErpAuthEvaluation
import com.erp_maya.agent.erp.domain.ErpAuthStep
import com.erp_maya.agent.erp.domain.ErpAuthorization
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

    @Test
    fun `el pago a proveedor dice de que cuenta sale el dinero`() {
        val pago = Escrituras.porNombre["cxp.registrar_pago"]!!
        val base = mapOf("proveedor_id" to 2, "monto" to 10)
        for (metodo in listOf("transferencia", "deposito", "cheque")) {
            val e = assertThrows(IllegalArgumentException::class.java) { pago.limpiar(ToolCall(pago.nombre, base + ("metodo" to metodo))) }
            assertTrue(e.message!!.contains("cuenta_bancaria_id"), metodo)
        }
        val a = pago.limpiar(ToolCall(pago.nombre, base + mapOf("metodo" to "cheque", "cuenta_bancaria_id" to 3)))
        assertEquals(3L, pago.cuerpo(a)["bankAccountId"])
        // En efectivo no hace falta: el ERP usa la caja de la plantilla.
        assertNull(pago.cuerpo(pago.limpiar(ToolCall(pago.nombre, base + ("metodo" to "efectivo"))))["bankAccountId"])
    }

    @Test
    fun `con una cuenta en otra moneda viaja tambien lo que se movio en ella`() {
        for ((nombre, quien) in mapOf("cxc.registrar_cobro" to "cliente_id", "cxp.registrar_pago" to "proveedor_id")) {
            val e = Escrituras.porNombre[nombre]!!
            val a = e.limpiar(
                ToolCall(nombre, mapOf(quien to 2, "monto" to 780, "metodo" to "transferencia", "cuenta_bancaria_id" to 3, "monto_en_cuenta" to "100.50")),
            )
            assertEquals(BigDecimal("100.5"), e.cuerpo(a)["bankAmount"])
            assertEquals(BigDecimal("780"), e.total(a), "el tope mide los quetzales")
        }
    }

    @Test
    fun `el tipo de ajuste viaja al ERP para la partida`() {
        val ajuste = Escrituras.porNombre["inventario.ajustar"]!!
        val base = mapOf("producto_id" to 1, "sucursal_id" to 1, "cantidad" to 5, "motivo" to "arranque")
        assertEquals("inicial", ajuste.cuerpo(ajuste.limpiar(ToolCall(ajuste.nombre, base + ("tipo" to "Inicial"))))["reason"])
        assertNull(ajuste.cuerpo(ajuste.limpiar(ToolCall(ajuste.nombre, base)))["reason"])
        assertThrows(IllegalArgumentException::class.java) { ajuste.limpiar(ToolCall(ajuste.nombre, base + ("tipo" to "robo"))) }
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
        // Sin el motor de autorizaciones configurado, pasar el tope sigue siendo un no.
        val sinMotor = tools(ErpFalso(sinMotor = true))
        val sobre = fallo(sinMotor.proponer(contexto(tope = "100"), 9, cobro(), 1, null))
        assertTrue(sobre.contains("supera el tope de Q 100.00"), sobre)
        assertTrue(sobre.contains("no tiene configurada la autorización"), sobre)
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
        val enEspera = tools(ErpFalso()).proponer(contexto(tope = "100"), 9, cobro(), 4, null).pendiente!!.copy(autorizacionId = 17)
        val estado = SessionState(turn = 5, escritura = pendiente, enEspera = listOf(enEspera))
        val leido = json.readValue(json.writeValueAsString(estado), SessionState::class.java)!!
        assertEquals(pendiente.id, leido.escritura?.id)
        assertEquals(0, pendiente.total.compareTo(leido.escritura!!.total))
        assertFalse(leido.escritura!!.argumentos.isBlank())
        val q = leido.enEspera.single()
        assertEquals(17L, q.autorizacionId)
        assertTrue(q.requiereAutorizacion)
        assertEquals("Supervisor", q.nivel)
        assertFalse(q.tarjeta.isNullOrBlank())
        // Un estado guardado antes de la 3b se sigue leyendo.
        val viejo = json.readValue("""{"turn":3}""", SessionState::class.java)!!
        assertTrue(viejo.enEspera.isEmpty())
    }

    // ── autorizaciones ──

    @Test
    fun `sobre el tope la tarjeta ofrece pedir autorizacion y no deja confirmar`() {
        val erp = ErpFalso()
        val t = tools(erp)
        val ctx = contexto(tope = "100")
        val p = t.proponer(ctx, 9, cobro(), 4, null)

        val ok = assertInstanceOf(ToolResult.Ok::class.java, p.resultado)
        assertEquals("requiere_autorizacion", (ok.data as Map<*, *>)["estado"])
        assertTrue(ok.data.toString().contains("Supervisor"))
        val pendiente = requireNotNull(p.pendiente)
        assertTrue(pendiente.requiereAutorizacion)
        assertEquals("Supervisor", pendiente.nivel)
        assertEquals(0, BigDecimal("150").compareTo(pendiente.porcentaje))
        val tarjeta = requireNotNull(p.tarjeta)
        assertEquals("needs_auth", tarjeta.data["status"])
        assertEquals("Supervisor", (tarjeta.data["authorization"] as Map<*, *>)["level"])
        assertEquals("Q 100.00", (tarjeta.data["authorization"] as Map<*, *>)["limit"])

        // Confirmar no la registra: primero va la autorizacion.
        val r = t.accion(ctx, 9, SessionState(turn = 5, escritura = pendiente), boton(EscrituraTools.ACCION_CONFIRMAR, pendiente.id))
        assertEquals(pendiente, r.pendiente)
        assertEquals("needs_auth", r.tarjetas.single().data["status"])
        assertTrue(erp.escrituras.isEmpty())
        assertTrue(erp.pedidas.isEmpty())
    }

    @Test
    fun `pedir autorizacion deja la solicitud en el ERP con la huella de lo propuesto`() {
        val erp = ErpFalso()
        val t = tools(erp)
        val ctx = contexto(tope = "100")
        val pendiente = t.proponer(ctx, 9, cobro(), 4, null).pendiente!!

        val r = t.accion(ctx, 9, SessionState(turn = 5, escritura = pendiente), boton(EscrituraTools.ACCION_SOLICITAR, pendiente.id))

        assertNull(r.pendiente)
        val q = r.enEspera.single()
        assertEquals(17L, q.autorizacionId)
        assertEquals(pendiente.id, q.id)
        val pedida = erp.pedidas.single()
        assertEquals("tino_operation", pedida.type)
        assertEquals(0, BigDecimal("150").compareTo(pedida.amount))
        assertEquals(0, BigDecimal("150").compareTo(pedida.percent))
        assertEquals("TINO-${pendiente.id}", pedida.reference)
        val carga = ObjectMapper.getDefault().readValue(pedida.payload, Map::class.java) as Map<*, *>
        assertEquals("tino", carga["origen"])
        assertEquals(pendiente.id, carga["tarjeta"])
        assertFalse(carga["huella"].toString().isBlank())
        assertTrue(carga["detalle"].toString().contains("Juan Pérez"))
        val tarjeta = r.tarjetas.single()
        assertEquals("awaiting_auth", tarjeta.data["status"])
        assertEquals(17L, (tarjeta.data["authorization"] as Map<*, *>)["id"])
        assertTrue(r.mensaje.contains("solicitud #17"))
        assertTrue(erp.escrituras.isEmpty())
    }

    @Test
    fun `registrar espera la aprobacion y la usa una sola vez aunque pase el tope`() {
        val erp = ErpFalso()
        val t = tools(erp)
        val ctx = contexto(tope = "100")
        val pendiente = t.proponer(ctx, 9, cobro(), 4, null).pendiente!!
        val pedida = t.accion(ctx, 9, SessionState(turn = 5, escritura = pendiente), boton(EscrituraTools.ACCION_SOLICITAR, pendiente.id))
        val estado = SessionState(turn = 6, enEspera = pedida.enEspera)

        val antes = t.accion(ctx, 9, estado, boton(EscrituraTools.ACCION_CONFIRMAR, pendiente.id))
        assertTrue(antes.mensaje.contains("Todavía no la aprueban"))
        assertEquals(1, antes.enEspera.size)
        assertTrue(erp.escrituras.isEmpty())

        erp.estadoSolicitud = "approved"
        val hecha = t.accion(ctx, 9, estado, boton(EscrituraTools.ACCION_CONFIRMAR, pendiente.id))
        assertEquals("Cobro registrado (A-000015).", hecha.mensaje)
        assertEquals("done", hecha.tarjetas.single().data["status"])
        assertTrue(hecha.enEspera.isEmpty(), "una aprobación no se usa dos veces")
        assertEquals(listOf<Long?>(17L), erp.autorizacionesUsadas)

        // Con lo que quedo, la misma tarjeta ya no registra nada.
        val otra = t.accion(ctx, 9, estado.copy(enEspera = hecha.enEspera), boton(EscrituraTools.ACCION_CONFIRMAR, pendiente.id))
        assertEquals("expired", otra.tarjetas.single().data["status"])
        assertEquals(1, erp.escrituras.size)
    }

    @Test
    fun `una aprobacion que no corresponde, una rechazada o una retirada no registran`() {
        val erp = ErpFalso()
        val t = tools(erp)
        val ctx = contexto(tope = "100")
        val pendiente = t.proponer(ctx, 9, cobro(), 4, null).pendiente!!
        val pedida = t.accion(ctx, 9, SessionState(turn = 5, escritura = pendiente), boton(EscrituraTools.ACCION_SOLICITAR, pendiente.id))
        val estado = SessionState(turn = 6, enEspera = pedida.enEspera)

        erp.estadoSolicitud = "approved"
        erp.cargaRespuesta = """{"origen":"tino","tarjeta":"${pendiente.id}","huella":"otra"}"""
        val ajena = t.accion(ctx, 9, estado, boton(EscrituraTools.ACCION_CONFIRMAR, pendiente.id))
        assertEquals("failed", ajena.tarjetas.single().data["status"])
        assertTrue(ajena.mensaje.contains("no corresponde"))

        erp.cargaRespuesta = null
        erp.estadoSolicitud = "rejected"
        val rechazada = t.accion(ctx, 9, estado, boton(EscrituraTools.ACCION_CONFIRMAR, pendiente.id))
        assertEquals("failed", rechazada.tarjetas.single().data["status"])
        assertTrue(rechazada.mensaje.contains("rechazada por Ana: muy alto"), rechazada.mensaje)
        assertTrue(rechazada.enEspera.isEmpty())

        val retirada = t.accion(ctx, 9, estado, boton(EscrituraTools.ACCION_CANCELAR, pendiente.id))
        assertEquals("cancelled", retirada.tarjetas.single().data["status"])
        assertEquals(listOf(17L), erp.retiradas)
        assertTrue(retirada.enEspera.isEmpty())
        assertTrue(erp.escrituras.isEmpty())
    }

    @Test
    fun `pedir lo mismo otra vez muestra la solicitud que ya espera y no pide otra`() {
        val erp = ErpFalso()
        val t = tools(erp)
        val ctx = contexto(tope = "100")
        val pendiente = t.proponer(ctx, 9, cobro(), 4, null).pendiente!!
        val pedida = t.accion(ctx, 9, SessionState(turn = 5, escritura = pendiente), boton(EscrituraTools.ACCION_SOLICITAR, pendiente.id))

        val otra = t.proponer(ctx, 9, cobro(), 7, null, pedida.enEspera)
        assertNull(otra.pendiente)
        assertEquals(pendiente.id, otra.tarjeta!!.data["id"])
        assertEquals("awaiting_auth", otra.tarjeta!!.data["status"])
        assertEquals("Registrar cobro", otra.tarjeta!!.data["title"])
        assertTrue((otra.resultado as ToolResult.Ok).data.toString().contains("Sigue esperando"))
        assertEquals(1, erp.pedidas.size)
    }

    @Test
    fun `con demasiadas en espera la mas vieja se retira de la bandeja`() {
        val erp = ErpFalso()
        val t = tools(erp)
        val ctx = contexto(tope = "100")
        var espera = emptyList<com.erp_maya.agent.prompt.domain.EscrituraPendiente>()
        repeat(6) { i ->
            val p = t.proponer(ctx, 9, ToolCall("cxc.registrar_cobro", mapOf("cliente_id" to 7, "monto" to 150 + i, "metodo" to "efectivo")), 4, null, espera).pendiente!!
            espera = t.accion(ctx, 9, SessionState(turn = 5, escritura = p, enEspera = espera), boton(EscrituraTools.ACCION_SOLICITAR, p.id)).enEspera
        }
        assertEquals(5, espera.size)
        assertEquals(listOf(17L), erp.retiradas)
        assertEquals(18L, espera.first().autorizacionId)
    }

    // ── apoyo ──

    private fun cobro(cliente: Int = 7) =
        ToolCall("cxc.registrar_cobro", mapOf("cliente_id" to cliente, "monto" to 150, "metodo" to "efectivo"))

    private fun boton(accion: String, id: String) = TurnInput(type = "action", actionId = accion, payload = mapOf("id" to id))

    private fun tools(erp: ErpFalso) = EscrituraTools(erp.cliente, ObjectMapper.getDefault(), WriteGate())

    /**
     * Lee los nombres y anota las escrituras; el 404 es un id que no existe.
     * El motor de autorizaciones pide Supervisor sobre el 100 % del tope, como
     * la regla que siembra la migracion 113.
     */
    private class ErpFalso(val rechazo: String? = null, val sinMotor: Boolean = false) {
        val escrituras = mutableListOf<Triple<String, Map<*, *>, String>>()
        val autorizacionesUsadas = mutableListOf<Long?>()
        val pedidas = mutableListOf<ErpAuthCreate>()
        val retiradas = mutableListOf<Long>()
        var intentos = 0
        /** Lo que respondera el ERP al consultar la solicitud. */
        var estadoSolicitud = "pending"
        var cargaRespuesta: String? = null
        var siguienteId = 17L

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
                    autorizacionesUsadas += args[7] as Long?
                    """{"id":31,"receiptNumber":"A-000015","clientName":"Juan Pérez"}"""
                }
                "evaluarAutorizacion" -> {
                    if (sinMotor) throw ErpException("Tipo de autorización 'tino_operation' no configurado")
                    val c = args[2] as ErpAuthEvaluate
                    val requiere = c.percent != null && c.percent!! > BigDecimal(100)
                    ErpAuthEvaluation(required = requiere, levelName = if (requiere) "Supervisor" else null)
                }
                "pedirAutorizacion" -> {
                    val c = args[2] as ErpAuthCreate
                    assertEquals("cxc.registrar_cobro", args[3], "la bitacora necesita la herramienta")
                    pedidas += c
                    ErpAuthorization(id = siguienteId++, type = c.type, status = "pending", amount = c.amount, payload = c.payload, levelName = "Supervisor")
                }
                "verAutorizacion" -> {
                    val pedida = pedidas.lastOrNull()
                    if (pedida == null) {
                        null
                    } else {
                        ErpAuthorization(
                            id = args[2] as Long, type = pedida.type, status = estadoSolicitud, amount = pedida.amount,
                            payload = cargaRespuesta ?: pedida.payload, levelName = "Supervisor",
                            steps = if (estadoSolicitud == "rejected") listOf(ErpAuthStep("Ana", "rejected", "muy alto")) else emptyList(),
                        )
                    }
                }
                "cancelarAutorizacion" -> {
                    assertEquals("cxc.registrar_cobro", args[3], "la bitacora necesita la herramienta")
                    retiradas += args[2] as Long
                    ErpAuthorization(id = args[2] as Long, status = "cancelled")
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

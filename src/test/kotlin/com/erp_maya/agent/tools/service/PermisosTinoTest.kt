package com.erp_maya.agent.tools.service

import com.erp_maya.agent.admin.ChannelToolRules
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
import com.erp_maya.agent.erp.client.ErpHttpClient
import com.erp_maya.agent.erp.client.ErpUserToken
import com.erp_maya.agent.erp.domain.ErpCapabilities
import com.erp_maya.agent.erp.domain.ErpException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.time.Instant

/**
 * Fase 1: TINO no le ofrece al modelo lo que el ERP negaría a quien opera el
 * turno, y lo que un canal no ofrece se decide en la consola.
 */
class PermisosTinoTest {

    // ── requisitos por herramienta (espejo de las reglas del ERP) ──

    @Test
    fun `cada herramienta declara el modulo y el permiso que pide el ERP`() {
        val c = ToolCatalog()
        assertEquals("quotes", c.byName("cotizacion.enviar")?.requires?.module)
        assertEquals(listOf("quotes|crear", "projects|crear"), c.byName("cotizacion.agregar")?.requires?.anyOf)
        assertEquals(listOf("quotes|editar"), c.byName("cotizacion.aprobar")?.requires?.anyOf, "lo exacto manda sobre el comodín")
        assertTrue("quotes|ver" in c.byName("cotizacion.listar")!!.requires!!.anyOf)
        assertEquals("salud", c.byName("citas.agendar")?.requires?.module)
        assertEquals(listOf("agenda|crear"), c.byName("citas.agendar")?.requires?.anyOf)
        assertEquals(listOf("purchases|crear"), c.byName("compras.registrar")?.requires?.anyOf)
        assertNull(c.byName("productos.search")?.requires, "el catálogo lo lee cualquiera")
        assertNull(c.byName(ToolCatalog.STICKER)?.requires)
    }

    // ── filtro por capacidades ──

    private val cotizar = listOf("cotizacion.enviar", "cotizacion.listar", "productos.search", "compras.registrar")

    @Test
    fun `en auditar solo pesa el plan y en aplicar tambien el rol`() {
        val cajero = capacidades(permisos = listOf("pos|ver", "pos|crear"), modulos = listOf("quotes"))
        val auditar = catalogo(cajero).availableFor(contexto(cotizar)).map { it.name }.toSet()
        // compras.registrar cae por el plan (sin purchases); lo demás pasa: el ERP solo anota.
        assertEquals(setOf("cotizacion.enviar", "cotizacion.listar", "productos.search"), auditar)

        val aplicar = catalogo(cajero.copy(permissionsMode = "enforce")).availableFor(contexto(cotizar)).map { it.name }
        assertEquals(listOf("productos.search"), aplicar)
    }

    @Test
    fun `con todos los permisos solo pesa el plan`() {
        val admin = capacidades(todos = true, modulos = listOf("quotes", "purchases"), modo = "enforce")
        assertEquals(cotizar.toSet(), catalogo(admin).availableFor(contexto(cotizar)).map { it.name }.toSet())
    }

    @Test
    fun `sin capacidades del ERP no se filtra y lo decide el ERP`() {
        val sinEndpoint = ToolCatalog(CapacidadesErp(erpCon { null }, 60))
        assertEquals(cotizar.toSet(), sinEndpoint.availableFor(contexto(cotizar)).map { it.name }.toSet())
    }

    @Test
    fun `explica lo retenido por plan o por rol`() {
        val vendedor = capacidades(permisos = listOf("quotes|ver"), modulos = listOf("quotes"), modo = "enforce")
        val r = catalogo(vendedor).withheldFor(contexto(cotizar))
        assertEquals(listOf("compras.registrar"), r.sinModulo)
        assertEquals(listOf("cotizacion.enviar"), r.sinPermiso)
        assertFalse(r.asistente)
        assertTrue(catalogo(vendedor.copy(kind = "service")).withheldFor(contexto(cotizar)).asistente)
    }

    // ── lo que quita el canal (consola) ──

    @Test
    fun `el canal quita herramientas por nombre o por familia`() {
        val ctx = contexto(cotizar, excluidas = listOf("cotizacion.*"))
        assertNull(ctx.toolFor("cotizacion.enviar"))
        assertNull(ctx.toolFor("cotizacion.listar"))
        assertEquals("productos.search", ctx.toolFor("productos.search")?.pattern)
        assertEquals(setOf("productos.search", "compras.registrar"), ToolCatalog().availableFor(ctx).map { it.name }.toSet())
    }

    @Test
    fun `la consola solo acepta herramientas que existen`() {
        val conocidas = ToolCatalog().all().map { it.name }
        val f = linkedMapOf<String, String>()
        assertEquals(listOf("cotizacion.*", "tino.sticker"), ChannelToolRules.normalizar(listOf(" tino.sticker", "cotizacion.*", "tino.sticker"), conocidas, f))
        assertTrue(f.isEmpty())
        ChannelToolRules.normalizar(listOf("tino.stiker"), conocidas, f)
        assertTrue(f.getValue("tools").contains("tino.stiker"))
        val g = linkedMapOf<String, String>()
        assertEquals("cliente", ChannelToolRules.audiencia(null, g))
        ChannelToolRules.audiencia("vendedor", g)
        assertTrue("audience" in g)
    }

    // ── capacidades guardadas por token ──

    @Test
    fun `las capacidades se guardan por token y un fallo se reintenta pronto`() {
        var llamadas = 0
        var falla = false
        var reloj = Instant.parse("2026-12-20T10:00:00Z")
        val servicio = object : CapacidadesErp(erpCon { llamadas++; if (falla) throw ErpException("caído"); capacidades() }, 60) {
            override fun ahora(): Instant = reloj
        }
        ErpUserToken.con("token-ana") { servicio.actuales(1); servicio.actuales(1) }
        assertEquals(1, llamadas, "el mismo token no vuelve a preguntar")
        ErpUserToken.con("token-luis") { servicio.actuales(1) }
        servicio.actuales(1) // el asistente de la empresa
        assertEquals(3, llamadas)

        falla = true
        reloj = reloj.plusSeconds(61)
        assertNull(servicio.actuales(1))
        assertNull(servicio.actuales(1))
        assertEquals(4, llamadas, "el fallo también se guarda, un rato corto")
        reloj = reloj.plusSeconds(CapacidadesErp.REINTENTO_SEGUNDOS + 1)
        falla = false
        assertEquals("user", servicio.actuales(1)?.kind)
    }

    // ── 403 del ERP ──

    @Test
    fun `el 403 le llega al modelo con algo que pueda decir`() {
        val usuario = ErpHttpClient.mensajeProhibido("PERMISSION_DENIED", "No tienes permiso para ver en Contabilidad.", conUsuario = true)
        assertTrue(usuario.startsWith("No tienes permiso para ver en Contabilidad."))
        assertTrue(usuario.contains("No lo reintentes"))
        val plan = ErpHttpClient.mensajeProhibido("MODULE_NOT_ENABLED", null, conUsuario = true)
        assertTrue(plan.contains("plan"))
        val cliente = ErpHttpClient.mensajeProhibido("PERMISSION_DENIED", "No tienes permiso…", conUsuario = false)
        assertTrue(cliente.contains("asesor"), "con un cliente no se habla de permisos ni administradores")
        assertFalse(cliente.contains("No tienes permiso"))
    }

    // ── apoyo ──

    private fun capacidades(
        permisos: List<String> = emptyList(),
        modulos: List<String> = emptyList(),
        todos: Boolean = false,
        modo: String = "audit",
    ) = ErpCapabilities(kind = "user", allPermissions = todos, permissions = permisos, modules = modulos, permissionsMode = modo)

    private fun catalogo(c: ErpCapabilities) = ToolCatalog(CapacidadesErp(erpCon { c }, 60))

    /** Un ErpClient que solo sabe responder capabilities (lo demás no se usa aquí). */
    private fun erpCon(capacidades: () -> ErpCapabilities?): ErpClient =
        Proxy.newProxyInstance(ErpClient::class.java.classLoader, arrayOf(ErpClient::class.java)) { _, m, _ ->
            if (m.name == "capabilities") capacidades() else throw UnsupportedOperationException(m.name)
        } as ErpClient

    private fun contexto(herramientas: List<String>, excluidas: List<String> = emptyList()) = ExecutionContext(
        tenantId = 1,
        channel = ChannelRef(1, "erp", "erp:1", Capabilities()),
        agent = AgentRef(1, "ventas", BigDecimal("0.2"), 5, 30000),
        model = ModelRef(1, "openai", "gpt-4o", 128000, true, true),
        fallbackModel = null,
        prompt = PromptRef(1, 1, "..."),
        tools = herramientas.map { ToolGrant(it, ToolMode.READ, false, null) },
        policy = TenantPolicy(1, true, null, null, null, "es-GT"),
        excludedTools = excluidas,
    )
}

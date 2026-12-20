package com.erp_maya.agent.lectura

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
import com.erp_maya.agent.escritura.Escrituras
import com.erp_maya.agent.erp.domain.ErpCapabilities
import com.erp_maya.agent.erp.domain.ErpException
import com.erp_maya.agent.tools.domain.ToolCall
import com.erp_maya.agent.tools.service.CapacidadesErp
import com.erp_maya.agent.tools.service.ToolCatalog
import io.micronaut.serde.ObjectMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import java.math.BigDecimal

/** Fase 2: TINO lee de todos los modulos con los permisos de quien opera. */
class LecturasTest {

    // ── el catalogo ──

    @Test
    fun `las lecturas entran al catalogo como herramientas de lectura sin repetir nombres`() {
        val catalogo = ToolCatalog()
        val nombres = catalogo.all().map { it.name }
        assertEquals(nombres.size, nombres.toSet().size, "ningun nombre repetido: ${nombres.groupBy { it }.filter { it.value.size > 1 }.keys}")
        Lecturas.TODAS.forEach { l ->
            val d = catalogo.byName(l.nombre)
            assertEquals(ToolMode.READ, d?.mode, l.nombre)
            assertEquals(l.requisito, d?.requires, "${l.nombre}: su requisito y no el de un comodin")
        }
        // compras.* pide crear compras a las escrituras; leer ordenes solo pide verlas.
        assertEquals("purchases", catalogo.byName("compras.ordenes")?.requires?.module)
        assertTrue("purchases|ver" in catalogo.byName("compras.ordenes")!!.requires!!.anyOf)
        assertFalse("purchases|crear" in catalogo.byName("compras.ordenes")!!.requires!!.anyOf)
    }

    @Test
    fun `cada ruta es de la API y cada parametro de ruta esta declarado`() {
        Lecturas.TODAS.forEach { l ->
            assertTrue(l.ruta.startsWith("/api/"), l.nombre)
            Regex("\\{(\\w+)}").findAll(l.ruta).forEach { m ->
                val p = l.parametros.firstOrNull { it.nombre == m.groupValues[1] }
                assertTrue(p != null && p.requerido && p.erp == null, "${l.nombre}: {${m.groupValues[1]}} sin parametro requerido")
            }
            assertTrue(l.descripcion.length in 30..400, "${l.nombre}: la descripcion orienta al modelo sin ser un manual")
        }
    }

    @Test
    fun `lo sensible queda fuera hasta la fase 4`() {
        val sensibles = listOf("/api/employees", "/api/payroll-periods", "/api/fel", "/api/salud")
        Lecturas.TODAS.forEach { l ->
            assertFalse(sensibles.any { l.ruta.startsWith(it) }, "${l.nombre} lee ${l.ruta}")
        }
    }

    @Test
    fun `sin el modulo en el plan la lectura no se ofrece`() {
        val sinContabilidad = ErpCapabilities(
            kind = "user", allPermissions = true, permissions = emptyList(),
            modules = listOf("base", "pos"), permissionsMode = "enforce",
        )
        val pedidas = listOf("contabilidad.estado_resultados", "ventas.resumen", "tablero.resumen", "caja.listar")
        val ofrecidas = catalogo(sinContabilidad).availableFor(contexto(pedidas)).map { it.name }.toSet()
        assertEquals(setOf("ventas.resumen", "tablero.resumen", "caja.listar"), ofrecidas)
    }

    @Test
    fun `con clientes el rol del asistente cuenta aunque la empresa siga en auditar`() {
        val asistente = ErpCapabilities(
            kind = ErpCapabilities.KIND_ASISTENTE, allPermissions = false,
            // Con lo que nace el rol «Asistente TINO» en el ERP.
            permissions = listOf(
                "clients|ver", "clients|crear", "quotes|ver", "quotes|crear", "quotes|editar",
                "patients|ver", "patients|crear", "agenda|ver", "agenda|crear", "agenda|editar",
            ),
            modules = listOf("base", "pos", "quotes", "commercial", "accounting"), permissionsMode = "audit",
        )
        val pedidas = listOf(
            "ventas.resumen", "cxc.antiguedad", "contabilidad.estado_resultados", "caja.listar",
            "productos.search", "clientes.buscar", "cotizacion.listar", "tablero.resumen",
        )
        val ofrecidas = catalogo(asistente).availableFor(contexto(pedidas)).map { it.name }.toSet()
        // Lo de siempre con clientes sigue; las cifras internas no, aunque el plan las incluya.
        // cxc.antiguedad pasa por clients|ver, como en el ERP: si no se quiere, se quita en el canal.
        assertEquals(setOf("productos.search", "clientes.buscar", "cotizacion.listar", "tablero.resumen", "cxc.antiguedad"), ofrecidas)
    }

    @Test
    fun `los canales con clientes no ofrecen lecturas internas y conservan lo de siempre`() {
        val yaml = javaClass.classLoader.getResource("db/changelog/changes/31-lecturas-internas-con-clientes.yaml")!!.readText()
        val valores = yaml.substringAfter("CROSS JOIN (VALUES").substringBefore(") AS t(tool)")
        val patrones = Regex("'([^']+)'").findAll(valores).map { it.groupValues[1] }.toList()
        fun cubre(p: String, n: String) = p == n || (p.endsWith(".*") && n.startsWith(p.dropLast(1)))

        // Una lectura nueva tiene que decidir si es para clientes: si no, va en una migracion como esta.
        val publicas = setOf("sucursales.listar")
        Lecturas.TODAS.map { it.nombre }.filterNot { it in publicas }.forEach { n ->
            assertTrue(patrones.any { cubre(it, n) }, "$n se ofreceria a clientes")
        }
        publicas.forEach { n -> assertFalse(patrones.any { cubre(it, n) }, "$n es para clientes") }
        // Las escrituras (fase 3) son operaciones internas: tampoco son para clientes.
        Escrituras.TODAS.map { it.nombre }.forEach { n ->
            assertTrue(patrones.any { cubre(it, n) }, "$n se ofreceria a clientes")
        }
        // Ningun patron le quita a los clientes lo que ya tenian.
        val deAntes = ToolCatalog().all().map { it.name }.filterNot { Lecturas.es(it) || Escrituras.es(it) }
        deAntes.forEach { n -> assertFalse(patrones.any { cubre(it, n) }, "$n no es una lectura y quedaria excluida") }
    }

    // ── ruta y consulta ──

    @Test
    fun `la ruta lleva el id y la consulta los nombres del ERP`() {
        val ver = Lecturas.porNombre("ventas.ver")!!
        assertEquals("/api/sales/42", ver.rutaPara(ToolCall("ventas.ver", mapOf("ventaId" to 42))))
        assertEquals("/api/sales/42", ver.rutaPara(ToolCall("ventas.ver", mapOf("ventaId" to "42"))))
        val falta = assertThrows(ErpException::class.java) { ver.rutaPara(ToolCall("ventas.ver", emptyMap())) }
        assertTrue(falta.message!!.contains("ventaId"))
        assertThrows(ErpException::class.java) { ver.rutaPara(ToolCall("ventas.ver", mapOf("ventaId" to "abc"))) }

        val pagos = Lecturas.porNombre("cxc.pagos")!!
        assertEquals(
            mapOf("clientId" to "7", "page" to "0", "size" to "15"),
            pagos.consultaPara(ToolCall("cxc.pagos", mapOf("clienteId" to 7))),
        )
        assertEquals("50", pagos.consultaPara(ToolCall("cxc.pagos", mapOf("limite" to 500)))["size"], "el limite tiene tope")
        assertEquals(mapOf("days" to "3"), Lecturas.porNombre("tablero.resumen")!!.consultaPara(ToolCall("tablero.resumen", mapOf("dias" to 3))))
        assertEquals(emptyMap<String, String>(), Lecturas.porNombre("tablero.resumen")!!.consultaPara(ToolCall("tablero.resumen", emptyMap())))
    }

    // ── recorte ──

    @Test
    fun `una pagina del ERP llega como total e items, sin lo interno ni lo secreto`() {
        val pagina = mapOf(
            "content" to (1..30).map { i ->
                mapOf(
                    "id" to i, "number" to "V-$i", "companyId" to 1, "total" to BigDecimal("100.50"),
                    "notes" to "", "voided" to false, "cashier" to null, "passwordHash" to "x", "apiToken" to "y",
                )
            },
            "totalSize" to 230, "pageable" to mapOf("number" to 0),
        )
        @Suppress("UNCHECKED_CAST")
        val r = RecorteLectura.recortar(pagina, lista = true, limite = 15) as Map<String, Any?>
        assertEquals(230, r["total"])
        assertEquals(15, r["mostrando"])
        assertTrue(r["nota"].toString().contains("limite"))
        @Suppress("UNCHECKED_CAST")
        val primero = (r["items"] as List<Map<String, Any?>>).first()
        assertEquals(mapOf("id" to 1, "number" to "V-1", "total" to BigDecimal("100.50"), "voided" to false), primero)
    }

    @Test
    fun `los textos largos se cortan y el contenido crudo se omite`() {
        @Suppress("UNCHECKED_CAST")
        val r = RecorteLectura.recortar(
            mapOf("descripcion" to "a".repeat(500), "imagen" to "b".repeat(5000)), lista = false, limite = 15,
        ) as Map<String, Any?>
        assertEquals(RecorteLectura.MAX_TEXTO + 1, r["descripcion"].toString().length)
        assertTrue(r["imagen"].toString().startsWith("[omitido"))
    }

    @Test
    fun `en una lista las sublistas se cortan y en un reporte se deja pasar mas`() {
        val lineas = (1..80).map { mapOf("linea" to it) }
        @Suppress("UNCHECKED_CAST")
        val lista = RecorteLectura.recortar(listOf(mapOf("id" to 1, "lines" to lineas)), lista = true, limite = 5) as Map<String, Any?>
        @Suppress("UNCHECKED_CAST")
        val sublista = ((lista["items"] as List<Map<String, Any?>>).first()["lines"] as List<Any?>)
        assertEquals(RecorteLectura.MAX_ANIDADOS + 1, sublista.size)
        assertEquals("… y 70 mas", sublista.last())

        @Suppress("UNCHECKED_CAST")
        val reporte = RecorteLectura.recortar(mapOf("cuentas" to lineas), lista = false, limite = 15) as Map<String, Any?>
        assertEquals(RecorteLectura.MAX_ANIDADOS_DETALLE + 1, (reporte["cuentas"] as List<*>).size)
    }

    @Test
    fun `una lista sin orden en el ERP se entrega de la mas reciente a la mas vieja`() {
        val cajas = listOf(
            mapOf("id" to 1, "openedAt" to "2026-12-01T08:00:00Z"),
            mapOf("id" to 3, "openedAt" to "2026-12-20T08:00:00Z"),
            mapOf("id" to 2, "openedAt" to "2026-12-10T08:00:00Z"),
            mapOf("id" to 4),
        )
        val caja = Lecturas.porNombre("caja.listar")!!
        @Suppress("UNCHECKED_CAST")
        val r = RecorteLectura.recortar(cajas, caja.lista, 2, caja.recientesPor) as Map<String, Any?>
        @Suppress("UNCHECKED_CAST")
        assertEquals(listOf(3, 2), (r["items"] as List<Map<String, Any?>>).map { it["id"] })
    }

    @Test
    fun `si aun recortada es demasiado se entregan menos y se dice`() {
        val grandes = (1..40).map { i -> mapOf("id" to i, "texto" to "x".repeat(RecorteLectura.MAX_TEXTO)) }
        @Suppress("UNCHECKED_CAST")
        val r = RecorteLectura.recortar(grandes, lista = true, limite = 40) as Map<String, Any?>
        assertTrue((r["mostrando"] as Int) < 40)
        assertTrue(RecorteLectura.tamano(r["items"]) <= RecorteLectura.MAX_CARACTERES)
        assertEquals(40, r["total"])
        assertTrue(r.containsKey("nota"))
    }

    // ── ejecucion ──

    @Test
    fun `pide al ERP la ruta armada y entrega la respuesta recortada`() {
        var pedido: Pair<String, Map<*, *>>? = null
        val tools = LecturaTools(erpQueResponde { ruta, consulta ->
            pedido = ruta to consulta
            """{"content":[{"id":9,"total":10,"companyId":1}],"totalSize":1}"""
        }, ObjectMapper.getDefault())
        @Suppress("UNCHECKED_CAST")
        val r = tools.ejecutar(1, 5, ToolCall("ventas.listar", mapOf("limite" to 3))) as Map<String, Any?>
        assertEquals("/api/sales", pedido?.first)
        assertEquals(mapOf("page" to "0", "size" to "3"), pedido?.second)
        assertEquals(1, r["total"])
        @Suppress("UNCHECKED_CAST")
        val venta = (r["items"] as List<Map<String, Any?>>).single()
        assertEquals(setOf("id", "total"), venta.keys, "sin companyId")
        assertEquals(9, (venta["id"] as Number).toInt())
        assertNull(r["nota"])
    }

    @Test
    fun `una respuesta que es un arreglo tambien se lee`() {
        // /api/cash-registers y otras listas sin paginar devuelven [ ... ] en la raiz.
        val tools = LecturaTools(erpQueResponde { _, _ ->
            """[{"id":1,"openedAt":"2026-11-02T06:30:00Z","status":"closed"},{"id":3,"openedAt":"2026-11-28T17:42:00Z","status":"open","closedAt":null}]"""
        }, ObjectMapper.getDefault())
        @Suppress("UNCHECKED_CAST")
        val r = tools.ejecutar(1, 5, ToolCall("caja.listar", emptyMap())) as Map<String, Any?>
        assertEquals(2, r["total"])
        @Suppress("UNCHECKED_CAST")
        assertEquals(listOf(3, 1), (r["items"] as List<Map<String, Any?>>).map { (it["id"] as Number).toInt() })
    }

    @Test
    fun `un registro que no existe se dice sin inventar`() {
        val tools = LecturaTools(erpQueResponde { _, _ -> null }, ObjectMapper.getDefault())
        @Suppress("UNCHECKED_CAST")
        val r = tools.ejecutar(1, 5, ToolCall("ventas.ver", mapOf("ventaId" to 1))) as Map<String, Any?>
        assertEquals(false, r["encontrado"])
    }

    // ── apoyo ──

    private fun erpQueResponde(respuesta: (String, Map<*, *>) -> String?): ErpClient =
        Proxy.newProxyInstance(ErpClient::class.java.classLoader, arrayOf(ErpClient::class.java)) { _, m, args ->
            if (m.name == "leer") respuesta(args[2] as String, args[3] as Map<*, *>) else throw UnsupportedOperationException(m.name)
        } as ErpClient

    private fun catalogo(c: ErpCapabilities) = ToolCatalog(
        CapacidadesErp(
            Proxy.newProxyInstance(ErpClient::class.java.classLoader, arrayOf(ErpClient::class.java)) { _, m, _ ->
                if (m.name == "capabilities") c else throw UnsupportedOperationException(m.name)
            } as ErpClient,
            60,
        ),
    )

    private fun contexto(herramientas: List<String>) = ExecutionContext(
        tenantId = 1,
        channel = ChannelRef(1, "erp", "erp:1", Capabilities()),
        agent = AgentRef(1, "ventas", BigDecimal("0.2"), 5, 30000),
        model = ModelRef(1, "openai", "gpt-4o", 128000, true, true),
        fallbackModel = null,
        prompt = PromptRef(1, 1, "..."),
        tools = herramientas.map { ToolGrant(it, ToolMode.READ, false, null) },
        policy = TenantPolicy(1, true, null, null, null, "es-GT"),
    )
}

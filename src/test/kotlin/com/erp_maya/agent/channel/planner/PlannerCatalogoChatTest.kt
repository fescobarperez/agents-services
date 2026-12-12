package com.erp_maya.agent.channel.planner

import com.erp_maya.agent.admin.TenantAdminService
import com.erp_maya.agent.channel.planner.PlannerFixtures.q
import com.erp_maya.agent.erp.client.ErpDePruebas
import com.erp_maya.agent.erp.domain.CatalogCategory
import com.erp_maya.agent.erp.domain.CatalogProduct
import com.erp_maya.agent.model.domain.ModelCompletion
import com.erp_maya.agent.model.domain.ModelUsage
import com.erp_maya.agent.model.domain.ToolInvocation
import com.erp_maya.agent.model.service.ProveedorDePruebas
import io.micronaut.jdbc.DataSourceResolver
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import javax.sql.DataSource
import kotlin.random.Random

/**
 * El catalogo en el chat: al planificar con chat o desde una imagen el catalogo
 * no esta a la vista; cuando el visitante pregunta por las opciones, Tino lo
 * pone en pantalla filtrado (planificador.catalogo) y el widget lo muestra.
 * La empresa lo apaga y elige las palabras que lo abren al enviar el mensaje.
 */
@MicronautTest(transactional = false)
class PlannerCatalogoChatTest {

    @Inject lateinit var admin: TenantAdminService
    @Inject lateinit var planner: PlannerService
    @Inject lateinit var chat: PlannerChatService
    @Inject lateinit var erp: ErpDePruebas
    @Inject lateinit var modelo: ProveedorDePruebas
    @Inject lateinit var dataSource: DataSource
    @Inject lateinit var dataSourceResolver: DataSourceResolver

    private lateinit var llave: String
    private var canal = 0L
    private val ip = "10.${Random.nextInt(256)}.${Random.nextInt(256)}.${Random.nextInt(256)}"

    private val colonial = CatalogProduct(
        id = P_COLONIAL, sku = "MV-P1", name = "Pérgola Corredor Colonial", price = q("950.00"), unit = "m²",
        categoryId = CAT_PERGOLAS, categoryName = "Pérgolas y Terrazas", status = "active",
        description = "Corredor techado con vigas de madera.",
    )
    private val moderna = CatalogProduct(
        id = P_MODERNA, sku = "MV-P2", name = "Pérgola Moderna", price = q("1200.00"), unit = "m²",
        categoryId = CAT_PERGOLAS, categoryName = "Pérgolas y Terrazas", status = "active",
        description = "Estructura de aluminio con policarbonato.",
    )
    private val deck = CatalogProduct(
        id = P_DECK, sku = "MV-D1", name = "Deck de Pino", price = q("700.00"), unit = "m²",
        categoryId = CAT_PISOS, categoryName = "Pisos exteriores", status = "active",
    )

    @BeforeEach
    fun preparar() {
        erp.limpiar()
        modelo.limpiar()
        erp.categorias += listOf(CatalogCategory(CAT_PERGOLAS, "Pérgolas y Terrazas"), CatalogCategory(CAT_PISOS, "Pisos exteriores"))
        erp.porCategoria[CAT_PERGOLAS] = listOf(colonial, moderna)
        erp.porCategoria[CAT_PISOS] = listOf(deck)
        admin.savePolicy(TENANT, mapOf("enabled" to true, "locale" to "es-GT"))
        // El tipo «planificador» lo siembra la migracion 21 con planificador.* (incluye planificador.catalogo).
        val tipo = consultarLargo("SELECT id FROM ai_agents WHERE code = 'planificador'")
        val agente = admin.createAgent(TENANT, mapOf("agentId" to tipo, "name" to "Planificador web")).agents.single().id
        val w = admin.createPlannerWidget(TENANT, mapOf(
            "name" to "Planificador Madera Viva",
            "allowedOrigins" to listOf(ORIGEN),
            "categoryIds" to listOf(CAT_PERGOLAS, CAT_PISOS),
            "catalogWords" to listOf("opciones", "qué tienen"),
            "tenantAgentId" to agente,
        )).plannerWidgets.single()
        llave = w.publicKey
        canal = w.id
    }

    @AfterEach
    fun limpiar() {
        val conversaciones = "SELECT id FROM conversations WHERE channel_id IN (SELECT channel_id FROM planner_widgets WHERE tenant_id = $TENANT)"
        listOf("agent_runs", "messages", "render_jobs", "agent_turns").forEach { t ->
            ejecutar("DELETE FROM $t WHERE conversation_id IN ($conversaciones)")
        }
        ejecutar("DELETE FROM conversations WHERE id IN ($conversaciones)")
        ejecutar("DELETE FROM channel_agents WHERE tenant_id = $TENANT")
        ejecutar("DELETE FROM channels WHERE kind = 'planner' AND id IN (SELECT channel_id FROM planner_widgets WHERE tenant_id = $TENANT)")
        ejecutar("DELETE FROM agent_playbooks WHERE tenant_id = $TENANT")
        ejecutar("DELETE FROM tenant_agents WHERE tenant_id = $TENANT")
        ejecutar("DELETE FROM agent_tenant_policies WHERE tenant_id = $TENANT")
        modelo.limpiar()
    }

    private fun herramienta(nombre: String, vararg args: Pair<String, Any?>) =
        ModelCompletion(null, ModelUsage(100, 0, 20), listOf(ToolInvocation("call_${Random.nextInt(1_000_000)}", nombre, mapOf(*args))))

    private fun texto(t: String) = ModelCompletion(t, ModelUsage(100, 0, 20))

    private fun id() = "msg_" + (1..22).map { "abcdefghijklmnopqrstuvwxyz0123456789"[Random.nextInt(36)] }.joinToString("")

    @Test
    fun `la consola enciende el catalogo en el chat y elige las palabras que lo abren`() {
        val vista = admin.view(TENANT).plannerWidgets.single()
        assertTrue(vista.chatCatalog)
        assertEquals(listOf("opciones", "qué tienen"), vista.catalogWords)
        val config = planner.config(llave, ORIGEN)
        assertTrue(config.chatCatalog)
        assertEquals(listOf("opciones", "qué tienen"), config.catalogWords)

        admin.updatePlannerWidget(TENANT, canal, mapOf("chatCatalog" to false))
        val apagado = planner.config(llave, ORIGEN)
        assertFalse(apagado.chatCatalog)
        assertTrue(apagado.catalogWords.isEmpty(), "apagado, el widget no lo abre al enviar")
        assertEquals(listOf("opciones", "qué tienen"), admin.view(TENANT).plannerWidgets.single().catalogWords, "se conservan para cuando lo encienda")
    }

    @Test
    fun `pregunta por las opciones y Tino pone en pantalla las que coinciden`() {
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(q("20000"), null))
        modelo.programar(
            herramienta("planificador.catalogo", "busqueda" to "pérgolas de madera"),
            texto("Te muestro la pérgola de madera que tenemos."),
        )
        val r = chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(id(), "¿Qué pérgolas de madera tienen?"))

        val c = r.catalog!!
        assertEquals("pérgolas de madera", c.query)
        assertNull(c.category)
        assertEquals(listOf("p$P_COLONIAL"), c.products.map { it.type })
        assertEquals(q("950.00"), c.products.single().price)
        assertEquals("m²", c.products.single().unit)

        // El modelo supo cuando usarla y que quedo en pantalla, para comentarlo sin listarlo.
        val prompt = modelo.recibidos.first().messages.joinToString("\n") { it.content.orEmpty() }
        assertTrue(prompt.contains("muestraselos con planificador.catalogo"), prompt)
        assertTrue(modelo.esquemasVistos.first().any { it.name == "planificador.catalogo" })
        val resultado = modelo.recibidos[1].messages.last().content.orEmpty()
        assertTrue(resultado.contains("1 producto(s) que coinciden con «pérgolas de madera»"), resultado)
        assertTrue(resultado.contains("Pérgola Corredor Colonial"), resultado)

        // La respuesta siguiente sin catalogo lo cierra.
        modelo.programar(texto("¿Qué medidas tiene tu espacio?"))
        assertNull(chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(id(), "Me interesa la colonial")).catalog)
    }

    @Test
    fun `si en el turno elige producto, el catalogo con que lo busco no abre el cajon`() {
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(q("20000"), null))
        modelo.programar(
            herramienta("planificador.catalogo", "busqueda" to "pérgola colonial"),
            herramienta("planificador.producto", "tipo" to "p$P_COLONIAL"),
            texto("Listo, tu pérgola colonial. ¿Qué medidas tiene tu espacio?"),
        )
        val r = chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(id(), "Quiero la colonial"))
        assertEquals("p$P_COLONIAL", r.state.projectType)
        assertNull(r.catalog, "ya eligió: el cajón taparía su propuesta")

        // Con el producto ya elegido, si pide ver otras opciones, el catálogo sí se abre.
        modelo.programar(herramienta("planificador.catalogo", "busqueda" to "pérgolas"), texto("Estas son las pérgolas que tenemos."))
        assertNotNull(chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(id(), "¿Qué otras pérgolas tienen?")).catalog)
    }

    @Test
    fun `sin busqueda o sin coincidencias se ve el catalogo para recorrerlo por categorias`() {
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(null, null))
        modelo.programar(herramienta("planificador.catalogo"), texto("Estas son nuestras opciones."))
        val todo = chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(id(), "¿Qué opciones tienen?")).catalog!!
        assertNull(todo.query)
        assertTrue(todo.products.isEmpty(), "el widget recorre por categorias")
        assertTrue(modelo.recibidos[1].messages.last().content.orEmpty().contains("Pisos exteriores"), "el modelo sabe que categorias hay")

        modelo.programar(herramienta("planificador.catalogo", "busqueda" to "cocinas", "categoria" to CAT_PISOS), texto("No tenemos cocinas."))
        val nada = chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(id(), "¿Tienen cocinas?")).catalog!!
        assertNull(nada.query)
        assertEquals(CAT_PISOS, nada.category)
        assertTrue(nada.products.isEmpty())
        val resultado = modelo.recibidos[3].messages.last().content.orEmpty()
        assertTrue(resultado.contains("nada coincide con «cocinas»"), resultado)
    }

    @Test
    fun `apagado en la consola, Tino solo lo cuenta y no se abre nada`() {
        admin.updatePlannerWidget(TENANT, canal, mapOf("chatCatalog" to false))
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(null, null))
        modelo.programar(herramienta("planificador.catalogo", "busqueda" to "deck"), texto("Tenemos el Deck de Pino."))
        val r = chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(id(), "¿Tienen decks?"))
        assertNull(r.catalog)
        val prompt = modelo.recibidos.first().messages.joinToString("\n") { it.content.orEmpty() }
        assertFalse(prompt.contains("muestraselos con planificador.catalogo"), prompt)
        val resultado = modelo.recibidos[1].messages.last().content.orEmpty()
        assertTrue(resultado.contains("no muestra el catálogo en el chat"), resultado)
        assertTrue(resultado.contains("Deck de Pino"), resultado)
    }

    private fun ejecutar(sql: String) {
        dataSourceResolver.resolve(dataSource).connection.use { con -> con.createStatement().use { it.execute(sql) } }
    }

    private fun consultarLargo(sql: String): Long =
        dataSourceResolver.resolve(dataSource).connection.use { con ->
            con.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next(); rs.getLong(1) } }
        }

    private companion object {
        const val TENANT = 7703L
        const val ORIGEN = "https://www.maderaviva.com"
        const val CAT_PERGOLAS = 31L
        const val CAT_PISOS = 32L
        const val P_COLONIAL = 601L
        const val P_MODERNA = 602L
        const val P_DECK = 603L
    }
}

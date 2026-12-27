package com.erp_maya.agent.channel.planner

import com.erp_maya.agent.admin.TenantAdminService
import com.erp_maya.agent.channel.planner.PlannerFixtures.q
import com.erp_maya.agent.erp.client.ErpDePruebas
import com.erp_maya.agent.erp.domain.CatalogCategory
import com.erp_maya.agent.erp.domain.CatalogProduct
import com.erp_maya.agent.erp.domain.ProductSummary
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
import java.net.URLDecoder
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

    @Test
    fun `cuantos productos se comparan se cambia en la consola y llega al widget`() {
        assertEquals(3, admin.view(TENANT).plannerWidgets.single().compareMax)
        assertEquals(3, planner.config(llave, ORIGEN).compareMax)
        admin.updatePlannerWidget(TENANT, canal, mapOf("compareMax" to 2))
        assertEquals(2, admin.view(TENANT).plannerWidgets.single().compareMax)
        assertEquals(2, planner.config(llave, ORIGEN).compareMax)
    }

    @Test
    fun `el estilo de Tino se elige en la consola y llega al widget`() {
        assertEquals("classic", planner.config(llave, ORIGEN).tinoStyle)
        admin.updatePlannerWidget(TENANT, canal, mapOf("tinoStyle" to "wood"))
        assertEquals("wood", admin.view(TENANT).plannerWidgets.single().tinoStyle)
        assertEquals("wood", planner.config(llave, ORIGEN).tinoStyle)
        assertEquals(3, planner.config(llave, ORIGEN).compareMax, "lo demás se conserva")
        // Uno nuevo tambien puede nacer con el.
        erp.productos[P_COLONIAL] = ProductSummary(P_COLONIAL, "MV-P1", "Pérgola Corredor Colonial", q("950.00"), "m²")
        val nuevo = admin.createPlannerWidget(TENANT, mapOf("name" to "Otro", "allowedOrigins" to listOf(ORIGEN),
            "projectTypes" to listOf(mapOf("code" to "colonial", "label" to "Colonial", "productId" to P_COLONIAL)), "tinoStyle" to "wood"))
        assertEquals("wood", nuevo.plannerWidgets.single { it.name == "Otro" }.tinoStyle)
    }

    @Test
    fun `lo que piensa Tino mientras se espera se escribe en la consola y llega al widget`() {
        assertTrue(planner.config(llave, ORIGEN).thinkPhrases.isEmpty(), "vacias: las de siempre del widget")
        admin.updatePlannerWidget(TENANT, canal, mapOf(
            "thinkPhrases" to listOf("Escogiendo la madera…"), "renderPhrases" to listOf("Lijando, con calma…", "Dando la última mano de barniz…")))
        val vista = admin.view(TENANT).plannerWidgets.single()
        assertEquals(listOf("Escogiendo la madera…"), vista.thinkPhrases)
        assertEquals(listOf("Lijando, con calma…", "Dando la última mano de barniz…"), vista.renderPhrases)
        // Otra edicion no las toca; vaciarlas vuelve a las de siempre.
        admin.updatePlannerWidget(TENANT, canal, mapOf("tinoStyle" to "wood", "thinkPhrases" to emptyList<String>()))
        val c = planner.config(llave, ORIGEN)
        assertTrue(c.thinkPhrases.isEmpty())
        assertEquals(vista.renderPhrases, c.renderPhrases)
    }

    @Test
    fun `comparar no elige ninguno y Tino sabe cuales esta viendo`() {
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(null, null))
        // Uno que ya no esta en el catalogo y uno repetido se descartan sin error.
        val estado = planner.actualizar(llave, ORIGEN, s.session,
            PlannerUpdateIn(compare = listOf("p$P_COLONIAL", "p999999", "p$P_MODERNA", "p$P_COLONIAL")))
        assertNull(estado.projectType, "apartar para ver no elige")

        modelo.programar(texto("La moderna es de aluminio."))
        chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(id(), "¿Cuál dura más?"))
        val prompt = modelo.recibidos.first().messages.joinToString("\n") { it.content.orEmpty() }
        assertTrue(prompt.contains("Productos que aparto para comparar"), prompt)
        assertTrue(prompt.contains("Pérgola Corredor Colonial (p$P_COLONIAL): Corredor techado con vigas de madera."), prompt)
        assertTrue(prompt.contains("Pérgola Moderna (p$P_MODERNA)"), prompt)
        assertTrue(prompt.contains("Todavia no elige"), prompt)
        assertFalse(prompt.contains("Elegir este"), "ese boton ya no existe: se elige tocando la miniatura")

        // Elige uno: sigue viendo los otros, pero ya no se le pide elegir. Vacia la lista: ya no compara.
        assertEquals("p$P_MODERNA", planner.actualizar(llave, ORIGEN, s.session, PlannerUpdateIn(projectType = "p$P_MODERNA")).projectType)
        modelo.limpiar()
        modelo.programar(texto("¿Qué medidas tiene?"), texto("Claro."))
        chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(id(), "Me interesa: Pérgola Moderna"))
        val elegido = modelo.recibidos.first().messages.joinToString("\n") { it.content.orEmpty() }
        assertTrue(elegido.contains("Productos que aparto para comparar"), elegido)
        assertFalse(elegido.contains("Todavia no elige"), elegido)
        // Cambiar de miniatura no le escribe a Tino: el prompt le dice que mande el elegido.
        assertTrue(elegido.contains("tocando su miniatura, sin avisarte"), elegido)
        assertTrue(elegido.contains("[Sobre: Pérgola Moderna] Me interesa: Pérgola Moderna"), "el mensaje queda con el producto que tenía elegido")
        planner.actualizar(llave, ORIGEN, s.session, PlannerUpdateIn(compare = emptyList()))
        chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(id(), "Gracias"))
        assertFalse(modelo.recibidos[1].messages.joinToString("\n") { it.content.orEmpty() }.contains("Productos que aparto para comparar"))
    }

    @Test
    fun `si Tino parte de la propuesta de otro producto, el cambio va al elegido y se le avisa`() {
        erp.productos[P_COLONIAL] = ProductSummary(P_COLONIAL, "MV-P1", "Pérgola Corredor Colonial", q("950.00"), "m²")
        erp.productos[P_DECK] = ProductSummary(P_DECK, "MV-D1", "Deck de Pino", q("700.00"), "m²")
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(null, "p$P_COLONIAL"))
        val medidas = "ancho=4; profundidad=3"
        planner.crearOpcion(llave, ORIGEN, ip, s.session, PlannerOptionIn(params = mapOf("ancho" to q("4"), "profundidad" to q("3"))))
        planner.actualizar(llave, ORIGEN, s.session, PlannerUpdateIn(projectType = "p$P_DECK"))
        modelo.programar(
            herramienta("planificador.opcion", "desde" to "A", "medidas" to medidas, "cambios" to "agregar luces"),
            herramienta("planificador.render", "letra" to "A"),
            texto("Listo, tu deck lleva luces."),
        )
        val r = chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(id(), "Marqué 1 cosa en la imagen de Deck de Pino: 1) aquí quiero luces"))
        assertEquals("p$P_DECK", r.state.projectType, "la pantalla sigue en el que tiene elegido")
        assertEquals("B", r.state.activeOption)
        val dichos = modelo.recibidos.last().messages.map { it.content.orEmpty() }
        assertTrue(dichos.any { it.contains("\"letra\":\"B\"") && it.contains("Deck de Pino") && it.contains("La A es de otro producto") }, dichos.toString())
        assertTrue(dichos.any { it.contains("es de otro producto, no del que tiene elegido") }, "el render de la otra no se gasta: $dichos")
    }

    @Test
    fun `cambiar de producto o quitarlo cambia de propuesta sin borrar ninguna`() {
        erp.productos[P_COLONIAL] = ProductSummary(P_COLONIAL, "MV-P1", "Pérgola Corredor Colonial", q("950.00"), "m²")
        admin.updatePlannerWidget(TENANT, canal, mapOf("contactWhatsapp" to "50212345678"))
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(q("20000"), "p$P_COLONIAL"))
        planner.crearOpcion(llave, ORIGEN, ip, s.session, PlannerOptionIn(params = mapOf("ancho" to q("4"), "profundidad" to q("3"))))
        fun cambiar(u: PlannerUpdateIn) = planner.actualizar(llave, ORIGEN, s.session, u)

        // Otro producto: su propuesta aun no existe y la del anterior deja de verse (tampoco va al asesor).
        val moderna = cambiar(PlannerUpdateIn(projectType = "p$P_MODERNA"))
        assertEquals("p$P_MODERNA", moderna.projectType)
        assertNull(moderna.activeOption)
        assertEquals(listOf("A"), moderna.options.map { it.letter })
        val mensaje = URLDecoder.decode(moderna.contact!!.whatsappUrl, "UTF-8")
        assertTrue(mensaje.contains("Pérgola Moderna"), mensaje)
        assertFalse(mensaje.contains("Colonial"), mensaje)
        // De vuelta al primero: vuelve su propuesta. Elegir el mismo no la cambia.
        assertEquals("A", cambiar(PlannerUpdateIn(projectType = "p$P_COLONIAL")).activeOption)
        assertEquals("A", cambiar(PlannerUpdateIn(projectType = "p$P_COLONIAL")).activeOption)

        val quitado = cambiar(PlannerUpdateIn(clearProject = true))
        assertNull(quitado.projectType)
        assertNull(quitado.activeOption)
        assertNull(quitado.contact, "sin producto elegido no hay nada que contarle al asesor")
        assertEquals(listOf("A"), quitado.options.map { it.letter }, "la propuesta se conserva")
        // Volver a esa propuesta devuelve tambien su producto.
        val devuelta = planner.activar(llave, ORIGEN, s.session, "A")
        assertEquals("A", devuelta.activeOption)
        assertEquals("p$P_COLONIAL", devuelta.projectType)
        // Si en la misma llamada elige otro, manda el elegido.
        assertEquals("p$P_DECK", cambiar(PlannerUpdateIn(projectType = "p$P_DECK", clearProject = true)).projectType)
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

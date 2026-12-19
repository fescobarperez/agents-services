package com.erp_maya.agent.channel.planner

import com.erp_maya.agent.admin.TenantAdminService
import com.erp_maya.agent.channel.planner.PlannerFixtures.PRODUCTO_DECK
import com.erp_maya.agent.channel.planner.PlannerFixtures.PRODUCTO_PERGOLA
import com.erp_maya.agent.channel.planner.PlannerFixtures.q
import com.erp_maya.agent.channel.web.WebException
import com.erp_maya.agent.channel.web.WebMediaRepository
import com.erp_maya.agent.erp.client.ErpDePruebas
import com.erp_maya.agent.erp.domain.ProductSummary
import com.erp_maya.agent.model.domain.ModelCompletion
import com.erp_maya.agent.model.domain.ModelUsage
import com.erp_maya.agent.model.domain.ToolInvocation
import com.erp_maya.agent.model.service.ProveedorDePruebas
import com.erp_maya.agent.render.RenderJobConsumer
import io.micronaut.context.annotation.Property
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpStatus
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.runtime.server.EmbeddedServer
import io.micronaut.jdbc.DataSourceResolver
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import javax.sql.DataSource
import kotlin.random.Random

/**
 * La conversacion del planificador de punta a punta: el visitante escribe, el
 * agente (modelo simulado con guion) usa las herramientas planificador.* y la
 * respuesta trae los mensajes, los botones y el estado con la opcion creada.
 */
@MicronautTest(transactional = false)
// El enlace al render que va en el WhatsApp es absoluto: necesita la direccion publica.
@Property(name = "web.public-url", value = "https://agentes.prueba")
// El widget llama desde otro Origin y el servidor de pruebas es localhost (ver PlannerFlowTest).
@Property(name = "micronaut.server.cors.localhost-pass-through", value = "true")
class PlannerChatFlowTest {

    @Inject lateinit var admin: TenantAdminService
    @Inject lateinit var planner: PlannerService
    @Inject lateinit var chat: PlannerChatService
    @Inject lateinit var erp: ErpDePruebas
    @Inject lateinit var modelo: ProveedorDePruebas
    @Inject lateinit var renders: RenderJobConsumer
    @Inject lateinit var sesiones: PlannerSessionRepository
    @Inject lateinit var media: WebMediaRepository
    @Inject lateinit var servidor: EmbeddedServer
    @Inject lateinit var dataSource: DataSource
    @Inject lateinit var dataSourceResolver: DataSourceResolver

    private lateinit var llave: String
    private var canal = 0L
    private val ip = "10.${Random.nextInt(256)}.${Random.nextInt(256)}.${Random.nextInt(256)}"

    @BeforeEach
    fun preparar() {
        erp.limpiar()
        modelo.limpiar()
        erp.productos[PRODUCTO_PERGOLA] = ProductSummary(PRODUCTO_PERGOLA, "PERG", "Pérgola", null, "unid")
        erp.productos[PRODUCTO_DECK] = ProductSummary(PRODUCTO_DECK, "DECK", "Deck", q("1250.00"), "m2")
        erp.plantillas[PRODUCTO_PERGOLA] = PlannerFixtures.pergola()
        erp.tarifa = PlannerFixtures::tarifa
        admin.savePolicy(TENANT, mapOf("enabled" to true, "locale" to "es-GT"))
        // El tipo «planificador» lo siembra la migracion 21 (215) con las herramientas planificador.*.
        val tipo = consultarLargo("SELECT id FROM ai_agents WHERE code = 'planificador'")
        val agente = admin.createAgent(TENANT, mapOf("agentId" to tipo, "name" to "Planificador web")).agents.single().id
        val w = admin.createPlannerWidget(TENANT, mapOf(
            "name" to "Planificador Madera Viva",
            "allowedOrigins" to listOf(ORIGEN),
            "projectTypes" to listOf(
                mapOf("code" to "pergola", "label" to "Pérgola", "productId" to PRODUCTO_PERGOLA),
                mapOf("code" to "deck", "label" to "Deck", "productId" to PRODUCTO_DECK),
            ),
            "tenantAgentId" to agente,
        )).plannerWidgets.single()
        llave = w.publicKey
        canal = w.id
    }

    @AfterEach
    fun limpiar() {
        // La conversacion y su rastro apuntan al canal sin cascada: se borran antes.
        val conversaciones = "SELECT id FROM conversations WHERE channel_id IN (SELECT channel_id FROM planner_widgets WHERE tenant_id = $TENANT)"
        listOf("agent_runs", "messages", "render_jobs", "agent_turns").forEach { t ->
            ejecutar("DELETE FROM $t WHERE conversation_id IN ($conversaciones)")
        }
        ejecutar("DELETE FROM conversations WHERE id IN ($conversaciones)")
        ejecutar("UPDATE ai_models SET is_active = FALSE WHERE model_name = 'gpt-image-planificador'")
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

    /** Como los genera el widget: 22 caracteres al azar. */
    private fun id() = "msg_" + (1..22).map { "abcdefghijklmnopqrstuvwxyz0123456789"[Random.nextInt(36)] }.joinToString("")

    @Test
    fun `la idea crea la opcion A con precio y semaforo, y el agente pregunta con botones`() {
        assertTrue(planner.config(llave, ORIGEN).chat, "con agente asignado hay chat")
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(q("20000"), "pergola"))

        modelo.programar(
            herramienta("planificador.opcion", "medidas" to "ancho=4; profundidad=3", "opciones" to "techo=dos_aguas"),
            herramienta("planificador.preguntar", "opcion" to "cubierta"),
            texto("Listo, armé la opción A: Q 16,400, encaja en tu presupuesto. ¿Policarbonato o teja?"),
        )
        val r = chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(id(), "Quiero una pérgola de 4 por 3, a dos aguas"))

        assertEquals(listOf("Listo, armé la opción A: Q 16,400, encaja en tu presupuesto. ¿Policarbonato o teja?"), r.messages)
        val a = r.state.options.single()
        assertEquals("A", a.letter)
        assertEquals(q("16400.00"), a.total)
        assertEquals(PlannerBudget.FITS, a.budget.status)
        assertEquals(listOf("Policarbonato", "Teja"), r.replies.map { it.label })
        assertEquals(mapOf("cubierta" to "teja"), r.replies[1].change, "el boton crea la opcion sin pasar por el modelo")

        // Lo que vio el modelo: el estado del planificador y solo sus herramientas.
        val prompt = modelo.recibidos.first().messages.joinToString("\n") { it.content.orEmpty() }
        assertTrue(prompt.contains("Planificador por presupuesto"), prompt)
        assertTrue(prompt.contains("Presupuesto: Q 20,000"), prompt)
        assertTrue(prompt.contains("cubierta (Cubierta, obligatoria)"), prompt)
        val herramientas = modelo.esquemasVistos.first().map { it.name }
        assertTrue(herramientas.containsAll(listOf("planificador.opcion", "planificador.preguntar", "planificador.presupuesto")), "$herramientas")
        assertTrue(herramientas.none { it.startsWith("cotizacion") }, "$herramientas")
    }

    @Test
    fun `un cambio crea B desde A sin borrar A y el turno siguiente ya la ve`() {
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(q("20000"), "pergola"))
        modelo.programar(herramienta("planificador.opcion", "opciones" to "techo=dos_aguas"), texto("Listo, opción A."))
        chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(id(), "Una pérgola a dos aguas"))

        modelo.programar(
            herramienta("planificador.opcion", "desde" to "A", "opciones" to "cubierta=teja; luces=led"),
            herramienta("planificador.anotar", "clave" to "uso", "valor" to "Patio trasero"),
            texto("Armé la opción B: se pasa por Q 4,800. Con policarbonato queda en Q 19,900."),
        )
        val r = chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(id(), "¿Y si fuera de teja con luces? Es para el patio"))
        val (a, b) = r.state.options
        assertEquals(q("16400.00"), a.total)
        assertEquals("A", b.parent)
        assertEquals(q("24800.00"), b.total)
        assertEquals(PlannerBudget.OVER, b.budget.status)
        assertEquals("B", r.state.activeOption)
        assertEquals(listOf(PlannerNoteView("uso", "Patio trasero")), r.state.notes)

        val segundo = modelo.recibidos[2].messages.joinToString("\n") { it.content.orEmpty() }
        assertTrue(segundo.contains("A · Pérgola · Dos aguas"), "el segundo turno ve la opcion A: $segundo")
    }

    @Test
    fun `el producto dicho en el chat queda elegido y ya puede pasar con un asesor`() {
        admin.updatePlannerWidget(TENANT, canal, mapOf("contactWhatsapp" to "+502 1234 5678"))
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(null, null))
        assertEquals(null, s.contact, "sin producto no hay nada que contar")

        modelo.programar(herramienta("planificador.producto", "tipo" to "pergola"), texto("¡Una pérgola! ¿Qué medidas tiene el espacio?"))
        val r = chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(id(), "Quiero una pérgola"))

        assertEquals("pergola", r.state.projectType)
        assertTrue(r.state.options.isEmpty(), "sin medidas todavía no hay propuesta")
        val texto = java.net.URLDecoder.decode(r.state.contact!!.whatsappUrl.substringAfter("text="), Charsets.UTF_8)
        assertTrue(texto.startsWith("Hola, me interesa este proyecto"), texto)
        assertTrue(texto.contains("Proyecto: Pérgola"), texto)
        val prompt = modelo.recibidos.first().messages.joinToString("\n") { it.content.orEmpty() }
        assertTrue(prompt.contains("planificador.producto"), prompt)
    }

    @Test
    fun `si se le acaban las vueltas, el aviso es el del planificador y no promete que alguien escriba`() {
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(q("20000"), "pergola"))
        // Más llamadas a herramientas que vueltas: el agente del planificador tiene 8 (migración 27).
        modelo.programar(*Array(9) { herramienta("planificador.productos") })
        val r = chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(id(), "¿Qué tienen?"))
        assertEquals(listOf(com.erp_maya.agent.api.service.AgentLoop.MENSAJE_SIN_RESOLVER_PLANIFICADOR), r.messages)
        assertEquals(9, modelo.recibidos.size, "8 vueltas de herramientas y la que redacta")
    }

    @Test
    fun `el presupuesto dicho en el chat se guarda`() {
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(null, "pergola"))
        modelo.programar(herramienta("planificador.presupuesto", "monto" to "Q 25,000"), texto("Anotado: Q 25,000."))
        val r = chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(id(), "Tengo unos 25 mil"))
        assertEquals(q("25000.00"), r.state.budget)
    }

    @Test
    fun `lo que la plantilla no admite vuelve al modelo como error y no crea nada`() {
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(q("20000"), "pergola"))
        modelo.programar(
            herramienta("planificador.opcion", "medidas" to "ancho=20"),
            texto("Esa medida no se puede: el ancho llega hasta 8 m."),
        )
        val r = chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(id(), "Una de 20 metros"))
        assertTrue(r.state.options.isEmpty())
        val resultado = modelo.recibidos[1].messages.last().content.orEmpty()
        assertTrue(resultado.contains("Ancho no puede pasar de 8 m"), resultado)
    }

    @Test
    fun `reintentar el mismo mensaje no corre otro turno y conserva los botones`() {
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(q("20000"), "pergola"))
        modelo.programar(herramienta("planificador.preguntar", "respuestas" to "Sí; No, gracias"), texto("¿Lo quieres con luces?"))
        val mensaje = PlannerMessageIn(id(), "Hola")
        val primero = chat.enviar(llave, ORIGEN, ip, s.session, mensaje)
        val llamadas = modelo.recibidos.size
        val segundo = chat.enviar(llave, ORIGEN, ip, s.session, mensaje)
        assertEquals(llamadas, modelo.recibidos.size, "la misma llave no vuelve a llamar al modelo")
        assertEquals(primero.messages, segundo.messages)
        assertEquals(listOf("Sí", "No, gracias"), segundo.replies.map { it.label })
        assertEquals("No, gracias", segundo.replies[1].text)
    }

    @Test
    fun `sin agente asignado no hay chat pero las opciones siguen funcionando`() {
        admin.updatePlannerWidget(TENANT, canal, mapOf("tenantAgentId" to null))
        assertFalse(planner.config(llave, ORIGEN).chat)
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(q("20000"), "pergola"))
        val e = assertThrows(WebException::class.java) { chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(id(), "Hola")) }
        assertEquals("UNAVAILABLE", e.code)
        assertEquals(1, planner.crearOpcion(llave, ORIGEN, ip, s.session, PlannerOptionIn()).state.options.size)
    }

    @Test
    fun `el tope de renders es el del playbook del agente, contado por diseño`() {
        // Sin generar_renders en el playbook ni modelo de imagenes: no hay renders.
        assertEquals(0, planner.config(llave, ORIGEN).rendersMax)

        ejecutar(
            """
            INSERT INTO ai_models (provider_id, model_name, context_window, supports_tools, generates_images, image_cost)
            SELECT provider_id, 'gpt-image-planificador', 1000, FALSE, TRUE, 0.04 FROM ai_models
            WHERE model_name = 'gpt-4o' AND NOT EXISTS (SELECT 1 FROM ai_models WHERE model_name = 'gpt-image-planificador')
            """.trimIndent(),
        )
        ejecutar("UPDATE ai_models SET is_active = TRUE WHERE model_name = 'gpt-image-planificador'")
        val imagenes = consultarLargo("SELECT id FROM ai_models WHERE model_name = 'gpt-image-planificador'")
        val agente = admin.view(TENANT).agents.single().id
        admin.updateAgent(TENANT, agente, mapOf("imageModelId" to imagenes))
        // Con modelo de imagenes pero sin generar_renders, sigue en 0.
        assertEquals(0, planner.config(llave, ORIGEN).rendersMax)

        // La misma configuracion que las «imagenes de ejemplo por cotizacion».
        admin.savePlaybook(TENANT, agente, mapOf("config" to mapOf(
            "imagenes" to mapOf("aceptar" to true, "max_por_turno" to 3, "generar_renders" to true, "renders_max" to 2),
        )), "prueba")
        assertEquals(2, planner.config(llave, ORIGEN).rendersMax)
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(q("20000"), "pergola"))
        assertEquals(PlannerRendersView(0, 2), s.renders, "cada diseño (sesion) tiene su tope")
    }

    /** Modelo de imagenes en el agente y renders en su playbook, como en la consola. */
    private fun habilitarRenders(maximo: Int) {
        ejecutar(
            """
            INSERT INTO ai_models (provider_id, model_name, context_window, supports_tools, generates_images, image_cost)
            SELECT provider_id, 'gpt-image-planificador', 1000, FALSE, TRUE, 0.04 FROM ai_models
            WHERE model_name = 'gpt-4o' AND NOT EXISTS (SELECT 1 FROM ai_models WHERE model_name = 'gpt-image-planificador')
            """.trimIndent(),
        )
        ejecutar("UPDATE ai_models SET is_active = TRUE WHERE model_name = 'gpt-image-planificador'")
        val imagenes = consultarLargo("SELECT id FROM ai_models WHERE model_name = 'gpt-image-planificador'")
        val agente = admin.view(TENANT).agents.single().id
        admin.updateAgent(TENANT, agente, mapOf("imageModelId" to imagenes))
        admin.savePlaybook(TENANT, agente, mapOf("config" to mapOf(
            "imagenes" to mapOf("aceptar" to true, "max_por_turno" to 3, "generar_renders" to true, "renders_max" to maximo),
        )), "prueba")
    }

    /** Una foto real (PNG) para la foto del espacio: el render la decodifica y la reduce. */
    private fun fotoPng(): String {
        val img = java.awt.image.BufferedImage(40, 30, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val out = java.io.ByteArrayOutputStream()
        javax.imageio.ImageIO.write(img, "png", out)
        return java.util.Base64.getEncoder().encodeToString(out.toByteArray())
    }

    @Test
    fun `ver render encola, la cola lo genera y queda listo en su opcion`() {
        habilitarRenders(2)
        assertTrue(planner.config(llave, ORIGEN).features.renders)
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(q("20000"), "pergola"))
        planner.crearOpcion(llave, ORIGEN, ip, s.session, PlannerOptionIn(choices = mapOf("techo" to "dos_aguas")))

        val pedido = planner.pedirRender(llave, ORIGEN, ip, s.session, "A")
        assertEquals("pending", pedido.options.single().render?.status)
        assertEquals(PlannerRendersView(1, 2), pedido.renders)
        // Otro toque mientras esta en camino no gasta otro render.
        assertEquals(PlannerRendersView(1, 2), planner.pedirRender(llave, ORIGEN, ip, s.session, "A").renders)

        assertEquals(1, renders.procesar())
        val (editada, instrucciones) = modelo.rendersPedidos.single()
        assertFalse(editada, "sin foto del espacio se genera desde cero")
        assertTrue(instrucciones.contains("Techo: Dos aguas"), instrucciones)

        val listo = planner.leer(llave, ORIGEN, s.session).options.single().render!!
        assertEquals("ready", listo.status)
        val id = listo.url!!.substringAfterLast('/')
        assertTrue(listo.url!!.startsWith("/$llave/media/wm_"), listo.url)
        assertTrue(planner.archivo(llave, id).bytes.contentEquals(ProveedorDePruebas.RENDER_FALSO))
        assertEquals("NOT_FOUND", assertThrows(WebException::class.java) { planner.archivo("pk_otroOtroOtroOtroOtro12", id) }.code)
    }

    @Test
    fun `el tope del diseño corta y un render fallido no cuenta`() {
        habilitarRenders(2)
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(q("20000"), "pergola"))
        planner.crearOpcion(llave, ORIGEN, ip, s.session, PlannerOptionIn())
        planner.crearOpcion(llave, ORIGEN, ip, s.session, PlannerOptionIn(from = "A", choices = mapOf("cubierta" to "teja")))
        planner.crearOpcion(llave, ORIGEN, ip, s.session, PlannerOptionIn(from = "B", choices = mapOf("luces" to "led")))

        // A falla en la cola: queda fallido y no cuenta.
        modelo.falloRender = "sin saldo"
        planner.pedirRender(llave, ORIGEN, ip, s.session, "A")
        ejecutar("UPDATE render_jobs SET attempts = 5 WHERE status = 'pending' AND account_ref = 'planner:$llave'")
        renders.procesar()
        val fallido = planner.leer(llave, ORIGEN, s.session)
        assertEquals("failed", fallido.options[0].render?.status)
        assertEquals(PlannerRendersView(0, 2), fallido.renders)

        modelo.falloRender = null
        planner.pedirRender(llave, ORIGEN, ip, s.session, "B")
        planner.pedirRender(llave, ORIGEN, ip, s.session, "C")
        val tope = assertThrows(WebException::class.java) { planner.pedirRender(llave, ORIGEN, ip, s.session, "A") }
        assertEquals("RENDER_LIMIT", tope.code)
        assertEquals(409, tope.status)
    }

    @Test
    fun `Tino recibe la foto del espacio una sola vez, en el primer mensaje despues de subirla`() {
        habilitarRenders(3)
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(q("20000"), "pergola"))
        planner.subirFoto(llave, ORIGEN, ip, s.session, PlannerPhotoIn(fotoPng(), "patio.png"))

        modelo.programar(texto("Veo tu patio: una pérgola junto a la casa le queda bien."))
        val primero = id()
        chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(primero, "¿Qué me recomiendas para este espacio?"))
        // El mensaje lleva la foto: en el historial su marca queda con la lectura (o con por que no se leyo).
        val cuerpo = consultarTexto("SELECT body FROM messages WHERE external_id = 'planner:${s.session}:$primero'")
        assertTrue(cuerpo.startsWith(MARCA), cuerpo)
        assertTrue(cuerpo.endsWith("¿Qué me recomiendas para este espacio?"), cuerpo)
        assertEquals(1, sesiones.eventos(s.session).count { it == PlannerSessionRepository.EV_FOTO_LEIDA })

        // El siguiente ya no la manda: Tino la tiene en la conversacion.
        modelo.programar(texto("Claro, de 4 por 3."))
        val segundo = id()
        chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(segundo, "¿Y de 4 por 3?"))
        assertEquals("¿Y de 4 por 3?", consultarTexto("SELECT body FROM messages WHERE external_id = 'planner:${s.session}:$segundo'"))
        // Lo que dijo el visitante (el prompt del sistema tambien nombra la marca).
        val dicho = modelo.recibidos.last().messages.filter { it.role == com.erp_maya.agent.model.domain.Role.USER }
            .joinToString("\n") { it.content.orEmpty() }
        assertEquals(1, Regex(Regex.escape(MARCA)).findAll(dicho).count(), dicho)

        // Otra foto: el siguiente mensaje la lleva.
        planner.subirFoto(llave, ORIGEN, ip, s.session, PlannerPhotoIn(fotoPng(), "frente.png"))
        modelo.programar(texto("Con esta foto se ve mejor."))
        val tercero = id()
        chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(tercero, "Mira esta otra"))
        assertTrue(consultarTexto("SELECT body FROM messages WHERE external_id = 'planner:${s.session}:$tercero'").startsWith(MARCA))
        assertEquals(2, sesiones.eventos(s.session).count { it == PlannerSessionRepository.EV_FOTO_LEIDA })
    }

    @Test
    fun `con foto del espacio el render sale sobre ella`() {
        habilitarRenders(3)
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(q("20000"), "pergola"))
        val conFoto = planner.subirFoto(llave, ORIGEN, ip, s.session, PlannerPhotoIn(fotoPng(), "patio.png"))
        assertEquals("patio.png", conFoto.photo?.name)
        assertEquals("BAD_IMAGE", assertThrows(WebException::class.java) {
            planner.subirFoto(llave, ORIGEN, ip, s.session, PlannerPhotoIn(java.util.Base64.getEncoder().encodeToString("no es foto".toByteArray())))
        }.code)

        planner.crearOpcion(llave, ORIGEN, ip, s.session, PlannerOptionIn())
        planner.pedirRender(llave, ORIGEN, ip, s.session, "A")
        renders.procesar()
        val (editada, instrucciones) = modelo.rendersPedidos.single()
        assertTrue(editada, "con foto se edita la foto")
        assertTrue(instrucciones.startsWith("Edita esta foto real del espacio"), instrucciones)
        assertEquals("ready", planner.leer(llave, ORIGEN, s.session).options.single().render?.status)

        // Quitar la foto: el siguiente render sale sin ella.
        assertEquals(null, planner.actualizar(llave, ORIGEN, s.session, PlannerUpdateIn(removePhoto = true)).photo)
    }

    @Test
    fun `sin renders en el playbook no hay ver render ni foto`() {
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(q("20000"), "pergola"))
        planner.crearOpcion(llave, ORIGEN, ip, s.session, PlannerOptionIn())
        assertFalse(planner.config(llave, ORIGEN).features.renders)
        assertEquals("RENDERS_OFF", assertThrows(WebException::class.java) { planner.pedirRender(llave, ORIGEN, ip, s.session, "A") }.code)
        assertEquals("RENDERS_OFF", assertThrows(WebException::class.java) {
            planner.subirFoto(llave, ORIGEN, ip, s.session, PlannerPhotoIn(fotoPng()))
        }.code)
    }

    @Test
    fun `el agente pide el render cuando el visitante lo pide en el chat`() {
        habilitarRenders(2)
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(q("20000"), "pergola"))
        planner.crearOpcion(llave, ORIGEN, ip, s.session, PlannerOptionIn())
        modelo.programar(herramienta("planificador.render", "letra" to "A"), texto("Listo, en unos segundos lo ves."))
        val r = chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(id(), "¿Me muestras cómo se ve?"))
        assertEquals("pending", r.state.options.single().render?.status)
        val prompt = modelo.recibidos.first().messages.joinToString("\n") { it.content.orEmpty() }
        assertTrue(prompt.contains("Renders de este diseño: 0 de 2"), prompt)
        assertTrue(prompt.contains("planificador.render"), prompt)
    }

    @Test
    fun `otra imagen de la misma propuesta cuenta contra el tope y si falla vuelve la anterior`() {
        habilitarRenders(3)
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(q("20000"), "pergola"))
        planner.crearOpcion(llave, ORIGEN, ip, s.session, PlannerOptionIn())
        planner.pedirRender(llave, ORIGEN, ip, s.session, "A")
        renders.procesar()
        val primera = planner.leer(llave, ORIGEN, s.session).options.single().render!!.url!!

        // Otra imagen (p. ej. ya sobre la foto que subio despues): en camino, y cuenta.
        val otra = planner.pedirRender(llave, ORIGEN, ip, s.session, "A")
        assertEquals("pending", otra.options.single().render?.status)
        assertEquals(PlannerRendersView(2, 3), otra.renders)
        renders.procesar()
        val segunda = planner.leer(llave, ORIGEN, s.session).options.single().render!!
        assertEquals("ready", segunda.status)
        assertNotEquals(primera, segunda.url)

        // La tercera falla: vuelve a verse la segunda y no cuenta.
        modelo.falloRender = "sin saldo"
        planner.pedirRender(llave, ORIGEN, ip, s.session, "A")
        ejecutar("UPDATE render_jobs SET attempts = 5 WHERE status = 'pending' AND account_ref = 'planner:$llave'")
        renders.procesar()
        val tras = planner.leer(llave, ORIGEN, s.session)
        assertEquals("ready", tras.options.single().render?.status)
        assertEquals(segunda.url, tras.options.single().render?.url)
        assertEquals(PlannerRendersView(2, 3), tras.renders)

        modelo.falloRender = null
        planner.pedirRender(llave, ORIGEN, ip, s.session, "A")
        renders.procesar()
        assertEquals("RENDER_LIMIT", assertThrows(WebException::class.java) { planner.pedirRender(llave, ORIGEN, ip, s.session, "A") }.code)
    }

    @Test
    fun `el agente pide otra imagen de una propuesta que ya tiene render`() {
        habilitarRenders(3)
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(q("20000"), "pergola"))
        planner.crearOpcion(llave, ORIGEN, ip, s.session, PlannerOptionIn())
        planner.pedirRender(llave, ORIGEN, ip, s.session, "A")
        renders.procesar()

        modelo.programar(herramienta("planificador.render", "letra" to "A"), texto("Listo, en unos segundos la ves."))
        val r = chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(id(), "Solo me gustaría ver cómo queda así"))
        assertEquals("pending", r.state.options.single().render?.status)
        assertEquals(PlannerRendersView(2, 3), r.state.renders)
        val pedido = modelo.recibidos.last().messages.last().content.orEmpty()
        assertTrue(pedido.contains("render 2 de 3"), pedido)

        // Mientras va en camino, otro pedido no gasta otro y el modelo no puede decir que pidio uno nuevo.
        modelo.programar(herramienta("planificador.render", "letra" to "A"), texto("Ya viene."))
        val r2 = chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(id(), "¿Y otra?"))
        assertEquals(PlannerRendersView(2, 3), r2.state.renders)
        val resultado = modelo.recibidos.last().messages.last().content.orEmpty()
        assertTrue(resultado.contains("ya va uno en camino"), resultado)
    }

    @Test
    fun `un material que la plantilla no tiene queda como cambio pedido, sin tocar el total`() {
        habilitarRenders(2)
        admin.updatePlannerWidget(TENANT, canal, mapOf("contactWhatsapp" to "+502 1234 5678"))
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(q("20000"), "pergola"))
        planner.crearOpcion(llave, ORIGEN, ip, s.session, PlannerOptionIn(choices = mapOf("techo" to "dos_aguas")))
        modelo.programar(
            herramienta("planificador.opcion", "desde" to "A", "cambios" to "techo de shingle café"),
            texto("Listo, con techo de shingle; un asesor confirma el precio de ese cambio."),
        )
        val r = chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(id(), "¿Y con techo de shingle café?"))
        val (a, b) = r.state.options
        assertEquals("B", r.state.activeOption)
        assertEquals(a.total, b.total, "el cambio pedido no cambia el total")
        assertEquals("techo de shingle café", b.details.single { it.kind == PlannerDetail.REQUEST }.value)
        assertTrue(b.title.contains("techo de shingle café"), b.title)
        val resultado = modelo.recibidos[1].messages.last().content.orEmpty()
        assertTrue(resultado.contains("el precio de esos cambios lo confirma un asesor"), resultado)
        val mensaje = java.net.URLDecoder.decode(r.state.contact!!.whatsappUrl.substringAfter("text="), Charsets.UTF_8)
        assertTrue(mensaje.contains("Cambio pedido (precio por confirmar): techo de shingle café"), mensaje)

        planner.pedirRender(llave, ORIGEN, ip, s.session, "B")
        renders.procesar()
        val instrucciones = modelo.rendersPedidos.single().second
        assertTrue(instrucciones.contains("techo de shingle café"), instrucciones)
    }

    @Test
    fun `contactar a un asesor abre WhatsApp con el diseño y su ultimo render, sin crear cotizacion`() {
        assertFalse(planner.config(llave, ORIGEN).features.contact, "sin numero no hay boton")
        admin.updatePlannerWidget(TENANT, canal, mapOf("contactWhatsapp" to "+502 1234 5678"))
        assertTrue(planner.config(llave, ORIGEN).features.contact)
        habilitarRenders(2)
        val sinProducto = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(q("20000"), null))
        assertEquals(null, sinProducto.contact, "sin producto elegido no hay nada que contar")
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(q("20000"), "pergola"))
        // Con el producto elegido ya puede pasar con un asesor, aunque aún no haya propuesta.
        val interes = java.net.URLDecoder.decode(s.contact!!.whatsappUrl.substringAfter("text="), Charsets.UTF_8)
        assertTrue(interes.startsWith("Hola, me interesa este proyecto"), interes)
        assertTrue(interes.contains("Proyecto: Pérgola"), interes)

        planner.crearOpcion(llave, ORIGEN, ip, s.session, PlannerOptionIn(choices = mapOf("techo" to "dos_aguas")))
        planner.pedirRender(llave, ORIGEN, ip, s.session, "A")
        renders.procesar()
        val b = planner.crearOpcion(llave, ORIGEN, ip, s.session, PlannerOptionIn(from = "A", choices = mapOf("cubierta" to "teja"))).state
        val enlace = b.contact!!.whatsappUrl
        assertTrue(enlace.startsWith("https://wa.me/50212345678?text="), enlace)
        val texto = java.net.URLDecoder.decode(enlace.substringAfter("text="), Charsets.UTF_8)
        // Corto: lo esencial y el enlace a la página del render, donde el asesor ve el detalle.
        assertTrue(texto.contains("Opción elegida: B — Q 21,300 (se pasa por Q 1,300)"), texto)
        assertTrue(texto.contains("Presupuesto: Q 20,000"), texto)
        // B aún no tiene render: va el de A, y se dice de cuál es.
        assertTrue(Regex("Detalle y render \\(A\\): https://agentes\\.prueba/v1/planner/d/[A-Za-z0-9]{10}\n").containsMatchIn(texto), texto)
        assertFalse(texto.contains("Otras opciones"), texto)
        assertFalse(texto.contains("Detalles"), texto)
        assertFalse(texto.contains("/media/"), "ya no va la dirección larga de la imagen")

        planner.contactar(llave, ORIGEN, s.session, PlannerContactIn("B"))
        assertEquals("contact_requested", sesiones.eventos(s.session).last())
        assertTrue(erp.emisiones.isEmpty(), "no se crea cotizacion en el ERP")
    }

    @Test
    fun `el render va con un enlace corto a una pagina con vista previa para WhatsApp`() {
        admin.updatePlannerWidget(TENANT, canal, mapOf("contactWhatsapp" to "+502 1234 5678"))
        habilitarRenders(2)
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(q("20000"), "pergola"))
        planner.crearOpcion(llave, ORIGEN, ip, s.session, PlannerOptionIn(choices = mapOf("techo" to "dos_aguas")))
        planner.pedirRender(llave, ORIGEN, ip, s.session, "A")
        renders.procesar()
        val mensaje = { java.net.URLDecoder.decode(planner.leer(llave, ORIGEN, s.session).contact!!.whatsappUrl.substringAfter("text="), Charsets.UTF_8) }
        val texto = mensaje()
        val enlace = Regex("Detalle y render: (https://agentes\\.prueba/v1/planner/d/([A-Za-z0-9]{10}))").find(texto)?.groupValues
        assertTrue(enlace != null, texto)
        val (url, codigo) = enlace!![1] to enlace[2]
        assertTrue(mensaje().contains(url), "el mismo código en cada estado: no se crea uno por consulta")

        val (status, html) = planner.paginaCompartida(codigo)
        assertEquals(200, status)
        assertTrue(html.contains("<meta property=\"og:image\" content=\"$url/imagen.jpg\">"), html)
        assertTrue(html.contains("<meta property=\"og:title\" content=\"Pérgola\">"), html)
        assertTrue(html.contains("<meta property=\"og:site_name\" content=\"maderaviva.com\">"), html)
        assertTrue(html.contains("<meta property=\"og:description\" content=\"Opción A · Q 16,400. Diseño armado en el planificador de maderaviva.com.\">"), html)
        // La vista del asesor: todo el detalle, sin repetir el producto en la opción.
        assertTrue(html.contains("<p class=\"op\">Opción A · Dos aguas, Policarbonato</p>"), html)
        assertTrue(html.contains("<span class=\"monto\">Q 16,400</span><span class=\"chip ok\">Encaja en su presupuesto</span>"), html)
        assertTrue(html.contains("Presupuesto del cliente: <b>Q 20,000</b>"), html)
        assertTrue(html.contains("<h2>Detalle de la propuesta</h2>"), html)
        assertTrue(html.contains("Ref. " + PlannerContacto.referencia(s.session)), html)
        assertTrue(html.contains("noindex"), html)

        // Por HTTP, como lo piden WhatsApp y el asesor: sin Origin ni llave.
        val http = HttpClient.create(servidor.url).toBlocking()
        val pagina = http.exchange(HttpRequest.GET<Any>("/v1/planner/d/$codigo"), String::class.java)
        assertEquals(HttpStatus.OK, pagina.status)
        assertTrue(pagina.contentType.get().toString().startsWith("text/html"), pagina.contentType.get().toString())
        assertEquals("noindex, nofollow", pagina.headers.get("X-Robots-Tag"))
        val img = http.exchange(HttpRequest.GET<Any>("/v1/planner/d/$codigo/imagen.jpg"), ByteArray::class.java)
        assertEquals(HttpStatus.OK, img.status)
        assertTrue(img.body()!!.isNotEmpty())

        // Un código que no existe: «ya no está disponible», sin vista previa.
        val (noHay, vacio) = planner.paginaCompartida("ZZZZZZZZZZ")
        assertEquals(404, noHay)
        assertFalse(vacio.contains("og:image"), vacio)
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(HttpClientResponseException::class.java) {
            http.exchange(HttpRequest.GET<Any>("/v1/planner/d/ZZZZZZZZZZ"), String::class.java)
        }.status)
        // La foto del cliente no se comparte por aquí aunque tuviera código: solo renders del planificador.
        val foto = media.guardar(llave, s.session, "image", "image/png", "patio.png", byteArrayOf(1, 2, 3))
        assertEquals(404, planner.paginaCompartida(media.codigoCompartido(foto)!!).first)
        assertEquals(null, planner.miniaturaCompartida(media.codigoCompartido(foto)!!))
    }

    /** Un render de verdad (PNG) para poder dibujar las marcas encima. */
    private fun renderPng(): ByteArray {
        val img = java.awt.image.BufferedImage(160, 100, java.awt.image.BufferedImage.TYPE_INT_RGB)
        img.createGraphics().apply { color = java.awt.Color(150, 104, 66); fillRect(0, 0, 160, 100); dispose() }
        val out = java.io.ByteArrayOutputStream()
        javax.imageio.ImageIO.write(img, "png", out)
        return out.toByteArray()
    }

    private val mensajeAsesor = { sid: String ->
        java.net.URLDecoder.decode(planner.leer(llave, ORIGEN, sid).contact!!.whatsappUrl.substringAfter("text="), Charsets.UTF_8)
    }

    /** La página del render que abre el asesor desde el mensaje. */
    private val paginaAsesor = { sid: String ->
        val codigo = Regex("/v1/planner/d/([A-Za-z0-9]{10})").find(mensajeAsesor(sid))!!.groupValues[1]
        planner.paginaCompartida(codigo).second
    }

    @Test
    fun `marca el render, sale la propuesta nueva y su render parte del marcado con la imagen marcada`() {
        admin.updatePlannerWidget(TENANT, canal, mapOf("contactWhatsapp" to "+502 1234 5678"))
        habilitarRenders(4)
        modelo.imagenRender = renderPng()
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(q("20000"), "pergola"))
        planner.crearOpcion(llave, ORIGEN, ip, s.session, PlannerOptionIn(choices = mapOf("techo" to "dos_aguas")))
        planner.pedirRender(llave, ORIGEN, ip, s.session, "A")
        renders.procesar()
        val renderA = planner.leer(llave, ORIGEN, s.session).options.single().render!!.url!!

        val marcado = planner.guardarMarcas(llave, ORIGEN, ip, s.session, PlannerMarksIn(renderA, listOf(
            PlannerMarkIn(listOf(listOf(0.4, 0.1), listOf(0.6, 0.15)), "la cubierta en madera"),
            PlannerMarkIn(listOf(listOf(0.9, 0.9)), "quitar la maceta"),
        )))
        val m = marcado.marks!!
        assertEquals(renderA, m.image)
        assertEquals("A", m.letter)
        assertTrue(m.forActive)
        assertEquals(listOf("arriba al centro", "abajo a la derecha"), m.items.map { it.zone })
        // La imagen marcada queda guardada para el render: un JPEG que se abre.
        val guardadas = sesiones.sesion(s.session, canal)!!.marks!!
        val compuesta = media.leer(guardadas.composite)!!
        assertEquals("image/jpeg", compuesta.mimeType)
        assertNotNull(javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(compuesta.bytes)))
        // El mensaje va corto: las marcas las ve el asesor en la página del render.
        assertFalse(mensajeAsesor(s.session).contains("Marcas"), mensajeAsesor(s.session))
        assertTrue(paginaAsesor(s.session).contains(
            "<ol><li>Arriba al centro: la cubierta en madera</li><li>Abajo a la derecha: quitar la maceta</li></ol>"), paginaAsesor(s.session))

        // Tino arma la propuesta nueva desde la marcada: su render aplica las marcas.
        planner.crearOpcion(llave, ORIGEN, ip, s.session, PlannerOptionIn(from = "A", requests = listOf("cubierta en madera")))
        assertTrue(planner.leer(llave, ORIGEN, s.session).marks!!.forActive, "B sale de A")
        planner.pedirRender(llave, ORIGEN, ip, s.session, "B")
        renders.procesar()
        val (editada, instrucciones) = modelo.rendersPedidos.last()
        assertTrue(editada, "parte del render marcado, no de cero")
        assertEquals(2, modelo.imagenesPorRender.last(), "la imagen limpia y la marcada")
        assertTrue(instrucciones.startsWith("Edita esta imagen del proyecto del cliente"), instrucciones)
        assertTrue(instrucciones.contains("1) arriba al centro: la cubierta en madera; 2) abajo a la derecha: quitar la maceta"), instrucciones)
        assertEquals(guardadas.media, consultarTexto("SELECT base_media_id FROM render_jobs ORDER BY id DESC LIMIT 1"))
        assertEquals(guardadas.composite, consultarTexto("SELECT marks_media_id FROM render_jobs ORDER BY id DESC LIMIT 1"))

        // Salio: las marcas ya estan en la imagen nueva y no se vuelven a aplicar.
        val despues = planner.leer(llave, ORIGEN, s.session)
        assertEquals("ready", despues.options.first { it.letter == "B" }.render!!.status)
        assertNull(despues.marks)
        assertNull(sesiones.sesion(s.session, canal)!!.marks)
        assertFalse(paginaAsesor(s.session).contains("Marcas del cliente"))
    }

    @Test
    fun `la pagina del asesor lleva la foto sobre la que se hizo el render, aunque luego la cambie o marque el render`() {
        admin.updatePlannerWidget(TENANT, canal, mapOf("contactWhatsapp" to "+502 1234 5678"))
        habilitarRenders(4)
        modelo.imagenRender = renderPng()
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(q("20000"), "pergola"))
        // Sin foto, la página queda como antes.
        planner.crearOpcion(llave, ORIGEN, ip, s.session, PlannerOptionIn(choices = mapOf("techo" to "dos_aguas")))
        planner.pedirRender(llave, ORIGEN, ip, s.session, "A")
        renders.procesar()
        assertFalse(paginaAsesor(s.session).contains("class=\"foto\""), paginaAsesor(s.session))

        // Con foto, el render sale sobre ella y la página la muestra para compararlos.
        planner.subirFoto(llave, ORIGEN, ip, s.session, PlannerPhotoIn(fotoPng(), "patio.png"))
        val patio = sesiones.sesion(s.session, canal)!!.photoMediaId!!
        planner.crearOpcion(llave, ORIGEN, ip, s.session, PlannerOptionIn(from = "A", choices = mapOf("cubierta" to "teja")))
        planner.pedirRender(llave, ORIGEN, ip, s.session, "B")
        renders.procesar()
        val pagina = paginaAsesor(s.session)
        assertTrue(pagina.contains("<h2>Foto del espacio del cliente</h2>"), pagina)
        assertTrue(pagina.contains("<img src=\"https://agentes.prueba/v1/planner/$llave/media/$patio\""), pagina)
        // Vive lo que el render: el asesor no se queda con el render sin la foto.
        val renderB = { sesiones.opciones(s.session).single { it.letter == "B" }.renderMediaId!! }
        assertEquals("igual", consultarTexto(
            "SELECT CASE WHEN f.expires_at = r.expires_at THEN 'igual' ELSE 'distinto' END FROM web_media f, web_media r " +
                "WHERE f.id = '$patio' AND r.id = '${renderB()}'",
        ))

        // Cambia la foto: la página de B sigue con la suya, no con la nueva.
        planner.subirFoto(llave, ORIGEN, ip, s.session, PlannerPhotoIn(fotoPng(), "frente.png"))
        val frente = sesiones.sesion(s.session, canal)!!.photoMediaId!!
        assertTrue(paginaAsesor(s.session).contains("/media/$patio\""))
        assertFalse(paginaAsesor(s.session).contains(frente))

        // Marca el render de B y sale C: su render parte del de B y la foto sigue siendo la del patio.
        planner.guardarMarcas(llave, ORIGEN, ip, s.session, PlannerMarksIn(
            PlannerService.ruta(llave, renderB()), listOf(PlannerMarkIn(listOf(listOf(0.5, 0.2)), "la cubierta en madera")),
        ))
        planner.crearOpcion(llave, ORIGEN, ip, s.session, PlannerOptionIn(from = "B", requests = listOf("cubierta en madera")))
        planner.pedirRender(llave, ORIGEN, ip, s.session, "C")
        renders.procesar()
        assertEquals(renderB(), consultarTexto("SELECT base_media_id FROM render_jobs ORDER BY id DESC LIMIT 1"), "C parte del render de B")
        val deC = paginaAsesor(s.session)
        assertTrue(deC.contains("<p class=\"op\">Opción C"), deC)
        assertTrue(deC.contains("/media/$patio\""), deC)
        assertFalse(deC.contains("/media/${renderB()}\" alt=\"Foto"), "el render de B no pasa por la foto del cliente")
    }

    @Test
    fun `las marcas de la foto valen para cada render sobre ella, se validan y se pueden quitar`() {
        habilitarRenders(3)
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(q("20000"), "pergola"))
        planner.subirFoto(llave, ORIGEN, ip, s.session, PlannerPhotoIn(fotoPng(), "patio.png"))
        planner.crearOpcion(llave, ORIGEN, ip, s.session, PlannerOptionIn(choices = mapOf("techo" to "dos_aguas")))
        val foto = planner.leer(llave, ORIGEN, s.session).photo!!.url
        val aqui = { texto: String -> listOf(PlannerMarkIn(listOf(listOf(0.1, 0.8), listOf(0.3, 0.9)), texto)) }

        assertEquals("MARK_COMMENT", assertThrows(WebException::class.java) {
            planner.guardarMarcas(llave, ORIGEN, ip, s.session, PlannerMarksIn(foto, aqui("  ")))
        }.code)
        assertEquals(404, assertThrows(WebException::class.java) {
            planner.guardarMarcas(llave, ORIGEN, ip, s.session, PlannerMarksIn("/$llave/media/wm_noExisteNoExisteNoExisteNoExist", aqui("aquí")))
        }.status)
        // La imagen de otra sesion no se marca desde esta.
        val otra = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(q("20000"), "pergola"))
        assertEquals(404, assertThrows(WebException::class.java) {
            planner.guardarMarcas(llave, ORIGEN, ip, otra.session, PlannerMarksIn(foto, aqui("aquí")))
        }.status)

        val m = planner.guardarMarcas(llave, ORIGEN, ip, s.session, PlannerMarksIn(foto, aqui("aquí va la pérgola"))).marks!!
        assertNull(m.letter)
        assertEquals(foto, m.image)
        planner.pedirRender(llave, ORIGEN, ip, s.session, "A")
        renders.procesar()
        val (editada, instrucciones) = modelo.rendersPedidos.last()
        assertTrue(editada)
        assertTrue(instrucciones.startsWith("Edita esta foto real del espacio del cliente"), instrucciones)
        assertTrue(instrucciones.contains("1) abajo a la izquierda: aquí va la pérgola"), instrucciones)
        assertEquals(2, modelo.imagenesPorRender.last())
        assertNotNull(planner.leer(llave, ORIGEN, s.session).marks, "dicen donde va el proyecto: siguen para otro render")

        // Por HTTP, como el widget (text/plain, sin preflight): sin marcas, se quitan.
        val http = HttpClient.create(servidor.url).toBlocking()
        val r = http.exchange(
            HttpRequest.POST("/v1/planner/$llave/sessions/${s.session}/marks", "{\"image\":\"$foto\",\"marks\":[]}")
                .contentType(io.micronaut.http.MediaType.TEXT_PLAIN).header("Origin", ORIGEN),
            String::class.java,
        )
        assertEquals(HttpStatus.OK, r.status)
        assertTrue(r.body()!!.contains("\"marks\":null"), r.body())
        assertNull(planner.leer(llave, ORIGEN, s.session).marks)
    }

    @Test
    fun `el mensaje se valida antes de gastar el modelo`() {
        val s = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(q("20000"), "pergola"))
        assertEquals("MESSAGE_ID", assertThrows(WebException::class.java) { chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn("x", "Hola")) }.code)
        assertEquals("EMPTY", assertThrows(WebException::class.java) { chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(id(), "  ")) }.code)
        assertEquals("TOO_LONG", assertThrows(WebException::class.java) { chat.enviar(llave, ORIGEN, ip, s.session, PlannerMessageIn(id(), "x".repeat(601))) }.code)
        assertEquals("ORIGIN", assertThrows(WebException::class.java) { chat.enviar(llave, "https://otro.com", ip, s.session, PlannerMessageIn(id(), "Hola")) }.code)
        assertTrue(modelo.recibidos.isEmpty())
    }

    private fun ejecutar(sql: String) {
        dataSourceResolver.resolve(dataSource).connection.use { con -> con.createStatement().use { it.execute(sql) } }
    }

    private fun consultarTexto(sql: String): String =
        dataSourceResolver.resolve(dataSource).connection.use { con ->
            con.createStatement().use { st -> st.executeQuery(sql).use { rs -> assertTrue(rs.next(), sql); rs.getString(1) } }
        }

    private fun consultarLargo(sql: String): Long =
        dataSourceResolver.resolve(dataSource).connection.use { con ->
            con.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next(); rs.getLong(1) } }
        }

    private companion object {
        val MARCA = com.erp_maya.agent.vision.service.LectorImagenes.MARCA_FOTO
        const val TENANT = 7701L
        const val ORIGEN = "https://www.maderaviva.com"
    }
}

package com.erp_maya.agent.channel.planner

import com.erp_maya.agent.admin.TenantAdminService
import com.erp_maya.agent.channel.planner.PlannerFixtures.q
import com.erp_maya.agent.channel.web.WebException
import com.erp_maya.agent.channel.web.WebMediaRepository
import com.erp_maya.agent.erp.client.ErpDePruebas
import com.erp_maya.agent.erp.domain.CatalogCategory
import com.erp_maya.agent.erp.domain.CatalogProduct
import com.erp_maya.agent.erp.domain.ProductImageData
import com.erp_maya.agent.erp.domain.ProductSummary
import com.erp_maya.agent.model.service.ProveedorDePruebas
import com.erp_maya.agent.render.RenderJobConsumer
import io.micronaut.context.annotation.Property
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpStatus
import io.micronaut.http.MediaType
import io.micronaut.http.client.HttpClient
import io.micronaut.jdbc.DataSourceResolver
import io.micronaut.runtime.server.EmbeddedServer
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import java.util.Base64
import javax.imageio.ImageIO
import javax.sql.DataSource
import kotlin.random.Random

/**
 * Escogio un producto del catalogo porque le gusto su foto: esa foto es la base
 * de su diseño. Se marca con el lapiz desde el principio, cada cambio parte de
 * la ultima imagen y tocar otra vez el producto vuelve a la original.
 */
@MicronautTest(transactional = false)
@Property(name = "web.public-url", value = "https://agentes.prueba")
@Property(name = "micronaut.server.cors.localhost-pass-through", value = "true")
class PlannerFotoCatalogoFlowTest {

    @Inject lateinit var admin: TenantAdminService
    @Inject lateinit var planner: PlannerService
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

    /** La que tiene el escenario del widget: la direccion de la lista, sin la miniatura. */
    private val fotoCocina get() = "/$llave/products/$P_COCINA/image?v=$VERSION"

    @BeforeEach
    fun preparar() {
        erp.limpiar()
        modelo.limpiar()
        erp.tarifa = PlannerFixtures::tarifa
        erp.categorias += CatalogCategory(CAT, "Cocinas")
        erp.porCategoria[CAT] = listOf(
            CatalogProduct(id = P_COCINA, sku = "MV-C1", name = "Cocina Bambú", price = q("950.00"), unit = "m²",
                categoryId = CAT, categoryName = "Cocinas", imageVersion = VERSION, status = "active", description = "Cocina con repisas."),
            CatalogProduct(id = P_KIOSCO, sku = "MV-P4", name = "Kiosco", price = q("500"), unit = "Unidad",
                categoryId = CAT, categoryName = "Cocinas", imageVersion = null, status = "active"),
            CatalogProduct(id = P_ISLA, sku = "MV-C2", name = "Cocina con Isla", price = q("800"), unit = "Unidad",
                categoryId = CAT, categoryName = "Cocinas", imageVersion = VERSION, status = "active"),
        )
        erp.productos[P_COCINA] = ProductSummary(P_COCINA, "MV-C1", "Cocina Bambú", q("950.00"), "m²")
        erp.productos[P_KIOSCO] = ProductSummary(P_KIOSCO, "MV-P4", "Kiosco", q("500"), "Unidad")
        erp.productos[P_ISLA] = ProductSummary(P_ISLA, "MV-C2", "Cocina con Isla", q("800"), "Unidad")
        erp.fotos[P_ISLA] = ProductImageData("image/png", png(120, 80, Color(120, 90, 60)))
        erp.fotos[P_COCINA] = ProductImageData("image/png", png(120, 80, Color(180, 140, 90)))
        modelo.imagenRender = png(160, 100, Color(150, 104, 66))

        admin.savePolicy(TENANT, mapOf("enabled" to true, "locale" to "es-GT"))
        val tipo = consultar("SELECT id FROM ai_agents WHERE code = 'planificador'")!!.toLong()
        val agente = admin.createAgent(TENANT, mapOf("agentId" to tipo, "name" to "Planificador web")).agents.single().id
        val w = admin.createPlannerWidget(TENANT, mapOf(
            "name" to "Planificador", "allowedOrigins" to listOf(ORIGEN), "categoryIds" to listOf(CAT),
            "tenantAgentId" to agente, "contactWhatsapp" to "+502 1234 5678",
        )).plannerWidgets.single()
        llave = w.publicKey
        canal = w.id
        ejecutar(
            """
            INSERT INTO ai_models (provider_id, model_name, context_window, supports_tools, generates_images, image_cost)
            SELECT provider_id, 'gpt-image-planificador', 1000, FALSE, TRUE, 0.04 FROM ai_models
            WHERE model_name = 'gpt-4o' AND NOT EXISTS (SELECT 1 FROM ai_models WHERE model_name = 'gpt-image-planificador')
            """.trimIndent(),
        )
        ejecutar("UPDATE ai_models SET is_active = TRUE WHERE model_name = 'gpt-image-planificador'")
        admin.updateAgent(TENANT, agente, mapOf(
            "imageModelId" to consultar("SELECT id FROM ai_models WHERE model_name = 'gpt-image-planificador'")!!.toLong(),
        ))
        admin.savePlaybook(TENANT, agente, mapOf("config" to mapOf(
            "imagenes" to mapOf("aceptar" to true, "max_por_turno" to 3, "generar_renders" to true, "renders_max" to 6),
        )), "prueba")
    }

    @AfterEach
    fun limpiar() {
        val conversaciones = "SELECT id FROM conversations WHERE channel_id IN (SELECT channel_id FROM planner_widgets WHERE tenant_id = $TENANT)"
        listOf("agent_runs", "messages", "render_jobs", "agent_turns").forEach { ejecutar("DELETE FROM $it WHERE conversation_id IN ($conversaciones)") }
        ejecutar("DELETE FROM conversations WHERE id IN ($conversaciones)")
        ejecutar("UPDATE ai_models SET is_active = FALSE WHERE model_name = 'gpt-image-planificador'")
        ejecutar("DELETE FROM channel_agents WHERE tenant_id = $TENANT")
        ejecutar("DELETE FROM channels WHERE kind = 'planner' AND id IN (SELECT channel_id FROM planner_widgets WHERE tenant_id = $TENANT)")
        ejecutar("DELETE FROM agent_playbooks WHERE tenant_id = $TENANT")
        ejecutar("DELETE FROM tenant_agents WHERE tenant_id = $TENANT")
        ejecutar("DELETE FROM agent_tenant_policies WHERE tenant_id = $TENANT")
        modelo.limpiar()
    }

    private fun sesion() = planner.crearSesion(llave, ORIGEN, ip, PlannerSessionIn(null, "p$P_COCINA")).session

    private fun opcion(sid: String, desde: String? = null, vararg cambios: String) = planner.crearOpcion(llave, ORIGEN, ip, sid, PlannerOptionIn(
        from = desde, params = if (desde == null) mapOf("ancho" to q("4"), "profundidad" to q("3")) else null,
        requests = cambios.toList().takeIf { it.isNotEmpty() },
    ))

    private fun leer(sid: String) = planner.leer(llave, ORIGEN, sid)

    /** Pide el render, lo saca de la cola y devuelve su trabajo. */
    private fun render(sid: String, letra: String): Trabajo {
        planner.pedirRender(llave, ORIGEN, ip, sid, letra)
        val t = Trabajo(ultimo("base_media_id")!!, ultimo("marks_media_id"), ultimo("reference_media_id"))
        renders.procesar()
        assertEquals("ready", leer(sid).options.single { it.letter == letra }.render!!.status)
        return t
    }

    private class Trabajo(val base: String, val marcas: String?, val diseno: String?)

    private fun ultimo(columna: String) = consultar("SELECT $columna FROM render_jobs ORDER BY id DESC LIMIT 1")

    private fun imagenDe(sid: String, letra: String) = sesiones.opciones(sid).single { it.letter == letra }.renderMediaId!!

    private fun marca(texto: String) = listOf(PlannerMarkIn(listOf(listOf(0.4, 0.1), listOf(0.6, 0.15)), texto))

    private fun esCopiaDelCatalogo(id: String) = media.leer(id)!!.let {
        it.fileName == "catalogo:$P_COCINA:$VERSION" && it.bytes.contentEquals(erp.fotos[P_COCINA]!!.bytes)
    }

    @Test
    fun `marca la foto del catalogo antes de cualquier render y el render la edita con esas marcas`() {
        val sid = sesion()
        // Aun sin propuesta: eligio el producto y ya puede decir que no quiere.
        val marcado = planner.guardarMarcas(llave, ORIGEN, ip, sid, PlannerMarksIn(fotoCocina, marca("estos trastes no los quiero")))
        assertEquals(fotoCocina, marcado.marks!!.image, "la misma direccion que tiene en pantalla")
        assertNull(marcado.marks!!.letter)
        assertFalse(marcado.marks!!.forActive, "todavía no hay propuesta")

        opcion(sid, null, "quitar los trastes de la repisa de arriba")
        assertTrue(leer(sid).marks!!.forActive)
        val t = render(sid, "A")
        assertTrue(esCopiaDelCatalogo(t.base), "la base es la foto que escogio")
        assertEquals("marcas.jpg", media.leer(t.marcas!!)!!.fileName)
        assertNull(t.diseno)
        val (editada, instrucciones) = modelo.rendersPedidos.single()
        assertTrue(editada, "se edita la foto, no se genera otra cocina")
        assertEquals(2, modelo.imagenesPorRender.single(), "la foto limpia y la marcada")
        assertTrue(instrucciones.startsWith("Edita esta foto del catálogo, el proyecto que eligió el cliente, para aplicar los cambios que marcó."), instrucciones)
        assertTrue(instrucciones.contains("1) arriba al centro: estos trastes no los quiero"), instrucciones)
        assertTrue(instrucciones.contains("quitar los trastes de la repisa de arriba"), instrucciones)
        assertNull(leer(sid).marks, "ya estan en la imagen nueva")

        // La foto se pide al ERP una vez por diseño, aunque la usen el lapiz y varios renders.
        val pedidas = erp.fotosPedidas
        render(sid, "A")
        assertEquals(pedidas, erp.fotosPedidas)
    }

    @Test
    fun `cada comentario se guarda al escribirlo y una marca con dos lineas llega como un solo cambio`() {
        val sid = sesion()
        val lamparas = PlannerMarkIn(listOf(listOf(0.33, 0.05), listOf(0.34, 0.3)), "agrega lámparas colgantes", listOf(listOf(listOf(0.6, 0.05), listOf(0.6, 0.3))))
        fun guardar(vararg m: PlannerMarkIn) = planner.guardarMarcas(llave, ORIGEN, ip, sid, PlannerMarksIn(fotoCocina, m.toList()))
        guardar(lamparas)
        val primera = sesiones.sesion(sid, canal)!!.marks!!.composite
        guardar(lamparas, PlannerMarkIn(listOf(listOf(0.78, 0.6), listOf(0.93, 0.9)), "la isla más grande hasta acá"))

        val m = leer(sid).marks!!.items
        assertEquals(listOf(1, 2), m.map { it.n })
        assertEquals(1, m[0].more.size, "la otra línea vuelve al reabrir el lápiz")
        assertEquals("en 2 lugares (arriba al centro)", m[0].zone)
        val s = sesiones.sesion(sid, canal)!!
        assertNull(media.leer(primera), "la imagen marcada de antes ya no sirve")
        assertTrue(media.leer(s.marks!!.composite) != null)
        // Tino las tiene en su contexto sin que nadie se las envíe.
        val contexto = PlannerPrompt.texto(planner.widgetDeCanal(canal)!!, s, emptyList(), null, "GTQ", rendersMax = 3)
        assertTrue(contexto.contains("1) en 2 lugares (arriba al centro): agrega lámparas colgantes; 2) abajo a la derecha: la isla más grande hasta acá."), contexto)

        opcion(sid, null, "dos lámparas colgantes, una en cada lugar marcado")
        val t = render(sid, "A")
        val (_, instrucciones) = modelo.rendersPedidos.single()
        assertTrue(instrucciones.contains("Los trazos con el mismo número son un solo pedido: aplícalo en cada uno de esos lugares."), instrucciones)
        // La que usó un render se queda, aunque marque otra cosa después.
        planner.guardarMarcas(llave, ORIGEN, ip, sid, PlannerMarksIn("/$llave/media/${imagenDe(sid, "A")}", marca("otra cosa")))
        assertTrue(media.leer(t.marcas!!) != null)
    }

    @Test
    fun `al comparar, el cambio y el render son del producto elegido aunque la unica propuesta sea de otro`() {
        // Pidio lamparas en una cocina y su render; luego toco la miniatura de otra y la marco.
        val sid = sesion()
        planner.actualizar(llave, ORIGEN, sid, PlannerUpdateIn(compare = listOf("p$P_COCINA", "p$P_ISLA")))
        opcion(sid, null, "agregar lámparas a la izquierda")
        render(sid, "A")
        planner.actualizar(llave, ORIGEN, sid, PlannerUpdateIn(projectType = "p$P_ISLA"))
        assertNull(leer(sid).activeOption, "la otra aún no tiene propuesta")
        val fotoIsla = "/$llave/products/$P_ISLA/image?v=$VERSION"
        planner.guardarMarcas(llave, ORIGEN, ip, sid, PlannerMarksIn(fotoIsla, marca("aquí quiero lámparas colgantes")))

        // Lo que ve Tino: la unica propuesta es de otro producto, aparte.
        val w = planner.widgetDeCanal(canal)!!
        val isla = planner.tipoProyecto(w, "p$P_ISLA")
        val s = sesiones.sesion(sid, canal)!!
        assertEquals("Cocina con Isla", planner.sobreCual(w, s))
        val contexto = PlannerPrompt.texto(w, s, planner.opciones(s), null, "GTQ", rendersMax = 6, tipoActivo = isla,
            comparando = listOf(planner.tipoProyecto(w, "p$P_COCINA"), isla))
        assertTrue(contexto.contains("- Opciones del producto elegido: ninguna todavia (la primera se crea sin desde"), contexto)
        assertTrue(contexto.contains("- Opciones de OTROS productos que vio antes. No partas de ellas"), contexto)
        assertTrue(contexto.contains("  [Cocina Bambú (p$P_COCINA)] A · "), contexto)
        assertTrue(contexto.contains("Sus mensajes empiezan con [Sobre: producto]"), contexto)

        // Aunque Tino parta de la A, la propuesta es del que tiene elegido y no lleva lo de la otra.
        planner.crearOpcion(llave, ORIGEN, ip, sid, PlannerOptionIn(from = "A", requests = listOf("agregar lámparas al centro")))
        val b = sesiones.opciones(sid).single { it.letter == "B" }
        assertEquals("p$P_ISLA", b.projectType)
        assertNull(b.parentLetter)
        assertEquals(listOf("agregar lámparas al centro"), b.spec.pedidos())
        assertEquals("p$P_ISLA", leer(sid).projectType, "la pantalla no se regresa a la otra")

        val t = render(sid, "B")
        assertEquals("catalogo:$P_ISLA:$VERSION", media.leer(t.base)!!.fileName, "parte de la foto de la que marcó")
        assertTrue(t.marcas != null, "y lleva sus marcas")

        // Si pide el otro por su nombre, si cambia.
        planner.crearOpcion(llave, ORIGEN, ip, sid, PlannerOptionIn(from = "A", projectType = "p$P_COCINA", requests = listOf("sin platos")))
        assertEquals("A", sesiones.opciones(sid).single { it.letter == "C" }.parentLetter)
        assertEquals("p$P_COCINA", leer(sid).projectType)
    }

    @Test
    fun `cada producto conserva sus marcas al pasar de uno a otro`() {
        val sid = sesion()
        val fotoIsla = "/$llave/products/$P_ISLA/image?v=$VERSION"
        fun elegir(id: Long) = planner.actualizar(llave, ORIGEN, sid, PlannerUpdateIn(projectType = "p$id"))
        fun marcar(foto: String, vararg textos: String) = planner.guardarMarcas(llave, ORIGEN, ip, sid, PlannerMarksIn(foto, textos.flatMap { marca(it) }))
        fun vistas() = leer(sid).marks?.items?.map { it.comment }

        marcar(fotoCocina, "sin trastes")
        elegir(P_ISLA)
        assertNull(vistas(), "las de la otra no se mezclan")
        marcar(fotoIsla, "isla más grande")
        assertEquals(listOf("isla más grande"), vistas())
        elegir(P_COCINA)
        assertEquals(listOf("sin trastes"), vistas(), "siguen ahí")
        assertEquals(fotoCocina, leer(sid).marks!!.image)
        marcar(fotoCocina, "sin trastes", "más luz")

        // El render de una consume solo las suyas, aunque ya este viendo la otra.
        opcion(sid, null, "quitar los trastes")
        planner.pedirRender(llave, ORIGEN, ip, sid, "A")
        elegir(P_ISLA)
        marcar(fotoIsla, "isla más grande hasta acá")
        renders.procesar()
        assertEquals(listOf("isla más grande hasta acá"), vistas())
        elegir(P_COCINA)
        assertNull(vistas(), "ya están en su imagen")
        assertTrue(ultimo("marks_media_id") != null)

        // Quitar las de una no toca las de la otra.
        planner.guardarMarcas(llave, ORIGEN, ip, sid, PlannerMarksIn("/$llave/media/${imagenDe(sid, "A")}", marca("otra cosa")))
        elegir(P_ISLA)
        marcar(fotoIsla)
        assertNull(vistas())
        elegir(P_COCINA)
        assertEquals(listOf("otra cosa"), vistas())
    }

    @Test
    fun `cada cambio parte de la ultima imagen, y tocar otra vez el producto vuelve a su foto`() {
        val sid = sesion()
        opcion(sid, null, "quitar los trastes")
        assertNull(leer(sid).options.single().previous, "todavía no hay imagen suya: se ve la del catálogo")
        render(sid, "A")
        val a = imagenDe(sid, "A")

        // B sale de A: mientras no tenga su render se ve la imagen de A, y de ella parte.
        opcion(sid, "A", "encimera negra")
        assertEquals(PlannerPreviousView("A", "/$llave/media/$a"), leer(sid).options.single { it.letter == "B" }.previous)
        assertNull(leer(sid).options.single { it.letter == "A" }.previous, "solo la que esta en pantalla")
        val deB = render(sid, "B")
        assertEquals(a, deB.base)
        assertNull(deB.marcas)
        assertEquals(1, modelo.imagenesPorRender.last())
        val instrucciones = modelo.rendersPedidos.last().second
        assertTrue(instrucciones.startsWith("Edita esta imagen del proyecto del cliente para aplicar los cambios que pidió."), instrucciones)
        assertTrue(instrucciones.contains("(aplica solo estos): encimera negra."), instrucciones)
        assertTrue(instrucciones.contains("Cambios de antes, que la imagen ya trae"), instrucciones)
        assertNull(leer(sid).options.single { it.letter == "B" }.previous, "ya tiene la suya")

        // Toca otra vez el producto: su foto, con las medidas que lleva y sin los cambios. Nada se borra.
        planner.guardarMarcas(llave, ORIGEN, ip, sid, PlannerMarksIn("/$llave/media/${imagenDe(sid, "B")}", marca("sin campana")))
        val lotes = erp.lotes.size
        val original = planner.actualizar(llave, ORIGEN, sid, PlannerUpdateIn(projectType = "p$P_COCINA", original = true))
        val c = original.options.last()
        assertEquals(listOf("A", "B", "C"), original.options.map { it.letter })
        assertEquals("C", original.activeOption)
        assertNull(c.parent)
        assertNull(c.render)
        assertNull(c.previous, "se ve la foto del catálogo")
        assertNull(original.marks, "las marcas eran de lo que llevaba")
        assertEquals("Cocina Bambú", c.title)
        assertEquals(q("11400.00"), c.total, "950 × 12 m²")
        assertTrue(c.details.none { it.kind == PlannerDetail.REQUEST || it.changed }, "${c.details}")
        assertEquals("4 × 3 m", c.details.first { it.kind == PlannerDetail.SIZE }.value)
        assertEquals(lotes, erp.lotes.size, "mismas medidas, mismo precio: sin volver al ERP")
        assertEquals("B", sesiones.sesion(sid, canal)!!.beforeOriginal, "la que Tino le regresa si la pide")

        // Otra vez: es la misma, no se llena de copias. Con su imagen ya hecha, sí hace falta una limpia.
        assertEquals(3, planner.actualizar(llave, ORIGEN, sid, PlannerUpdateIn(projectType = "p$P_COCINA", original = true)).options.size)
        assertEquals("B", sesiones.sesion(sid, canal)!!.beforeOriginal, "ya estaba en la original: lo que llevaba no cambia")
        assertTrue(esCopiaDelCatalogo(render(sid, "C").base), "parte otra vez de la foto del catálogo")
        val otra = planner.actualizar(llave, ORIGEN, sid, PlannerUpdateIn(projectType = "p$P_COCINA", original = true))
        assertEquals("D", otra.activeOption)
        assertNull(otra.options.last().render)
        assertEquals("C", sesiones.sesion(sid, canal)!!.beforeOriginal)

        // Estaba en una que no es la mas reciente: es esa la que llevaba.
        planner.activar(llave, ORIGEN, sid, "A")
        assertEquals("D", planner.actualizar(llave, ORIGEN, sid, PlannerUpdateIn(projectType = "p$P_COCINA", original = true)).activeOption)
        assertEquals("A", sesiones.sesion(sid, canal)!!.beforeOriginal)
    }

    @Test
    fun `con la foto de su espacio el diseño que eligio va de referencia para ponerlo ahi`() {
        val sid = sesion()
        planner.subirFoto(llave, ORIGEN, ip, sid, PlannerPhotoIn(Base64.getEncoder().encodeToString(png(40, 30, Color.GRAY)), "cocina.png"))
        val espacio = sesiones.sesion(sid, canal)!!.photoMediaId!!
        opcion(sid)
        val deA = render(sid, "A")
        assertEquals(espacio, deA.base, "se edita la foto de su espacio")
        assertTrue(esCopiaDelCatalogo(deA.diseno!!))
        assertEquals(2, modelo.imagenesPorRender.last())
        assertTrue(modelo.rendersPedidos.last().second.contains("Pon ese mismo diseño en el espacio de la primera"), modelo.rendersPedidos.last().second)

        // El siguiente cambio ya parte de esa imagen: el diseño ya esta puesto.
        opcion(sid, "A", "sin campana")
        val deB = render(sid, "B")
        assertEquals(imagenDe(sid, "A"), deB.base)
        assertNull(deB.diseno)

        // Cambia de foto: el diseño que lleva (su ultima imagen) va a la nueva.
        planner.subirFoto(llave, ORIGEN, ip, sid, PlannerPhotoIn(Base64.getEncoder().encodeToString(png(50, 30, Color.GRAY)), "otra.png"))
        opcion(sid, "B", "piso claro")
        assertNull(leer(sid).options.last().previous, "la imagen de B es de otro lugar: se ve la foto nueva")
        val deC = render(sid, "C")
        assertEquals(sesiones.sesion(sid, canal)!!.photoMediaId, deC.base)
        assertEquals(imagenDe(sid, "B"), deC.diseno)

        // Quita la foto: vuelve a la del catalogo, no a la de un espacio que ya quito.
        planner.actualizar(llave, ORIGEN, sid, PlannerUpdateIn(removePhoto = true))
        opcion(sid, "C", "tiradores negros")
        assertTrue(esCopiaDelCatalogo(render(sid, "D").base))
    }

    @Test
    fun `solo se marca la foto vigente del producto que eligio`() {
        val sid = sesion()
        fun error(imagen: String) = assertThrows(WebException::class.java) {
            planner.guardarMarcas(llave, ORIGEN, ip, sid, PlannerMarksIn(imagen, marca("esto no")))
        }
        val vieja = error("/$llave/products/$P_COCINA/image?v=1")
        assertEquals(404, vieja.status)
        assertTrue(vieja.message!!.startsWith("La foto de este producto cambió."), vieja.message)
        assertEquals(400, error("/$llave/products/12345/image?v=$VERSION").status, "no esta en el catalogo")
        assertEquals(404, error("/$llave/products/$P_KIOSCO/image?v=$VERSION").status, "no es el que eligio")
        planner.subirFoto(llave, ORIGEN, ip, sid, PlannerPhotoIn(Base64.getEncoder().encodeToString(png(40, 30, Color.GRAY)), "cocina.png"))
        assertEquals(404, error(fotoCocina).status, "en pantalla va la de su espacio")

        // Un producto sin foto se dibuja desde cero, como antes.
        planner.actualizar(llave, ORIGEN, sid, PlannerUpdateIn(projectType = "p$P_KIOSCO", removePhoto = true))
        planner.crearOpcion(llave, ORIGEN, ip, sid, PlannerOptionIn())
        assertEquals("", render(sid, "A").base)
        assertFalse(modelo.rendersPedidos.last().first)
    }

    @Test
    fun `el asesor ve la foto del catalogo de la que salio el render`() {
        val sid = sesion()
        opcion(sid, null, "quitar los trastes")
        val base = render(sid, "A").base
        opcion(sid, "A", "encimera negra")
        render(sid, "B")
        val mensaje = URLDecoder.decode(leer(sid).contact!!.whatsappUrl.substringAfter("text="), Charsets.UTF_8)
        val html = planner.paginaCompartida(Regex("/v1/planner/d/([A-Za-z0-9]{10})").find(mensaje)!!.groupValues[1]).second
        assertTrue(html.contains("<p class=\"op\">Opción B"), html)
        assertTrue(html.contains("<h2>Foto del catálogo que eligió</h2>"), html)
        assertTrue(html.contains("/media/$base\""), html)
        assertFalse(html.contains("Foto del espacio del cliente"), html)
    }

    @Test
    fun `por HTTP, como lo manda el widget`() {
        val sid = sesion()
        val http = HttpClient.create(servidor.url).toBlocking()
        fun post(ruta: String, cuerpo: String) = http.exchange(
            HttpRequest.POST("/v1/planner/$llave/sessions/$sid/$ruta", cuerpo).contentType(MediaType.TEXT_PLAIN).header("Origin", ORIGEN), String::class.java,
        )
        val marcas = post("marks", "{\"image\":\"$fotoCocina\",\"marks\":[{\"points\":[[0.5,0.1]],\"comment\":\"esto no\"}]}")
        assertEquals(HttpStatus.OK, marcas.status)
        assertTrue(marcas.body()!!.contains("\"image\":\"$fotoCocina\""), marcas.body())
        opcion(sid, null, "quitar esto")
        val original = post("update", "{\"projectType\":\"p$P_COCINA\",\"original\":true}")
        assertTrue(original.body()!!.contains("\"activeOption\":\"B\""), original.body())
        assertTrue(original.body()!!.contains("\"marks\":null"), original.body())
        assertTrue(original.body()!!.contains("\"previous\":null"), original.body())
    }

    private fun png(ancho: Int, alto: Int, color: Color): ByteArray {
        val img = BufferedImage(ancho, alto, BufferedImage.TYPE_INT_RGB)
        img.createGraphics().apply { this.color = color; fillRect(0, 0, ancho, alto); dispose() }
        return ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
    }

    private fun ejecutar(sql: String) {
        dataSourceResolver.resolve(dataSource).connection.use { con -> con.createStatement().use { it.execute(sql) } }
    }

    private fun consultar(sql: String): String? =
        dataSourceResolver.resolve(dataSource).connection.use { con ->
            con.createStatement().use { st -> st.executeQuery(sql).use { rs -> assertTrue(rs.next(), sql); rs.getString(1) } }
        }

    private companion object {
        const val TENANT = 7704L
        const val ORIGEN = "https://www.maderaviva.com"
        const val CAT = 23L
        const val P_COCINA = 501L
        const val P_KIOSCO = 504L
        const val P_ISLA = 505L
        const val VERSION = 1795403834821L
    }
}

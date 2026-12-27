package com.erp_maya.agent.channel.planner

import com.erp_maya.agent.channel.web.WebCarts
import com.erp_maya.agent.channel.web.WebChatService
import com.erp_maya.agent.channel.web.WebMediaArchivo
import com.erp_maya.agent.channel.web.WebMediaDatos
import com.erp_maya.agent.channel.web.WebMediaRepository
import com.erp_maya.agent.channel.web.WebException
import com.erp_maya.agent.channel.web.WebFirma
import com.erp_maya.agent.channel.web.WebOrigins
import com.erp_maya.agent.channel.web.WebRateLimiter
import com.erp_maya.agent.model.domain.ImagenParaModelo
import com.erp_maya.agent.vision.service.ImagenNoSoportadaException
import com.erp_maya.agent.vision.service.ImagenService
import com.erp_maya.agent.context.service.ExecutionContextResolver
import com.erp_maya.agent.conversation.service.ConversationService
import com.erp_maya.agent.erp.domain.CatalogProduct
import com.erp_maya.agent.erp.domain.ErpException
import com.erp_maya.agent.erp.domain.ProductImageData
import com.erp_maya.agent.erp.domain.ProductTemplate
import com.erp_maya.agent.playbook.service.PlaybookService
import com.erp_maya.agent.render.ColaRenders
import io.micronaut.context.annotation.Value
import jakarta.inject.Singleton
import org.slf4j.LoggerFactory
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.time.temporal.ChronoUnit

/**
 * El planificador por presupuesto: la sesion del visitante, sus opciones y el
 * semaforo.
 *
 * Tiene dos entradas al mismo nucleo:
 *  - la publica (widget): valida llave, dominio y limites antes de todo;
 *  - la del agente (herramientas `planificador.*`, [PlannerTools]): el canal y
 *    la sesion ya vienen del turno, asi que se llama directo al nucleo.
 *
 * La empresa sale siempre del planificador, nunca de lo que mande el
 * navegador. Los precios son los del ERP (cargos, ganancia, IVA y redondeo
 * dentro); el visitante nunca ve subtotal, IVA ni costos.
 */
@Singleton
open class PlannerService(
    private val widgets: PlannerWidgetRepository,
    private val sesiones: PlannerSessionRepository,
    private val catalogo: PlannerCatalog,
    private val precios: PlannerPricing,
    private val resolver: ExecutionContextResolver,
    private val playbooks: PlaybookService,
    /** Foto del espacio y renders: viven en web_media con vencimiento, como en el chat web. */
    private val media: WebMediaRepository,
    private val renders: ColaRenders,
    private val conversaciones: ConversationService,
    /** La miniatura del render para la vista previa del enlace en WhatsApp. */
    private val imagenes: ImagenService,
    @param:Value("\${planner.rate.sessions-per-ip:5}") private val sesionesPorIp: Int,
    @param:Value("\${planner.rate.options-per-session:6}") private val opcionesPorSesion: Int,
    @param:Value("\${planner.rate.options-per-ip:20}") private val opcionesPorIp: Int,
    @param:Value("\${planner.rate.options-per-widget:120}") private val opcionesPorWidget: Int,
    @param:Value("\${planner.rate.reads-per-session:60}") private val lecturasPorSesion: Int,
    @param:Value("\${planner.rate.photos-per-session:6}") private val fotosPorSesion: Int,
    @param:Value("\${planner.rate.marks-per-session:20}") private val marcasPorSesion: Int,
    @param:Value("\${planner.rate.renders-per-ip-day:15}") private val rendersPorIpDia: Int,
    @param:Value("\${planner.rate.renders-per-widget-day:300}") private val rendersPorWidgetDia: Int,
    /** Direccion publica del servicio: el enlace al render que va en el WhatsApp tiene que ser absoluto. */
    @param:Value("\${web.public-url:}") private val publicUrl: String,
    /** La firma «Con tecnología de Corvex» enlaza aqui (vacio: solo texto). */
    @param:Value("\${web.powered-by-url:}") private val poweredByUrl: String = "",
) {

    private val limites = WebRateLimiter()
    /**
     * Tope tecnico de renders por dia (IP y planificador). El de negocio es el
     * del playbook, por diseño; este solo frena a quien empieza diseños nuevos
     * para tener mas renders: cada uno cuesta. En memoria, como los limites del chat.
     */
    private val rendersDelDia = ConcurrentHashMap<String, Pair<LocalDate, Int>>()

    // ── entrada publica ─────────────────────────────────────────────────────

    /** Lo que pinta el widget al cargar. Tambien valida el dominio: si no pasa, no se muestra. */
    open fun config(llave: String, origin: String?): PlannerConfigView {
        val w = widget(llave, origin)
        val categorias = categoriasVisibles(w)
        return PlannerConfigView(
            title = w.title,
            lang = w.lang,
            accent = w.accentColor,
            currency = WebCarts.moneda(w.locale),
            fitThresholdPct = w.fitThresholdPct,
            rendersMax = limiteRenders(w),
            retentionDays = w.retentionDays,
            maxOptions = w.maxOptions,
            projectTypes = w.projectTypes.map { PlannerTypeRef(it.code, it.label) },
            categories = categorias,
            chat = conAgente(w),
            // Sin categorias no hay catalogo que mostrar en el chat.
            chatCatalog = w.chatCatalog && categorias.isNotEmpty(),
            catalogWords = if (w.chatCatalog) w.catalogWords else emptyList(),
            maxMessageLength = LARGO_MENSAJE,
            features = PlannerFeaturesView(renders = limiteRenders(w) > 0, contact = w.contactWhatsapp != null),
            poweredByUrl = WebFirma.enlace(poweredByUrl),
            compareMax = w.compareMax,
            tinoStyle = w.tinoStyle,
            thinkPhrases = w.thinkPhrases,
            renderPhrases = w.renderPhrases,
        )
    }

    /** Lo que se puede elegir en un tipo de proyecto (medidas, opciones, paquetes), sin costos. */
    open fun tipo(llave: String, origin: String?, codigo: String): PlannerTypeView = tipoDe(widget(llave, origin), codigo)

    /** Los productos de una categoria del planificador, con su foto: el visitante elige uno. */
    open fun productos(llave: String, origin: String?, ip: String, categoryId: Long): List<PlannerProductView> {
        val w = widget(llave, origin)
        limitar("pl:ip:$ip", lecturasPorSesion, "Vas muy rápido.")
        if (categoryId !in w.categoryIds) throw WebException(404, "NOT_FOUND", "Esa categoría no está en el planificador")
        return conErp { catalogo.productosDe(w.tenantId, categoryId) }.map { vistaProducto(w, it) }
    }

    /**
     * La foto de un producto del planificador. La pide un `<img>` (sin Origin):
     * solo se sirven productos de sus categorias, y la version va en la URL
     * para poder guardarla en cache sin vencimiento.
     */
    open fun fotoProducto(llave: String, productId: Long, miniatura: Boolean): Pair<ProductImageData, Long> {
        if (!LLAVE.matches(llave)) throw WebException(404, "NOT_FOUND", "No encontrado")
        val w = widgets.porLlave(llave)?.takeIf { it.active } ?: throw WebException(404, "NOT_FOUND", "No encontrado")
        val p = productoDelCatalogo(w, productId)?.takeIf { it.imageVersion != null }
            ?: throw WebException(404, "NOT_FOUND", "Este producto no tiene foto")
        val foto = conErp { catalogo.foto(w.tenantId, productId, p.imageVersion!!, miniatura) }
            ?: throw WebException(404, "NOT_FOUND", "Este producto no tiene foto")
        return foto to p.imageVersion!!
    }

    /** Los productos de una categoria del planificador (para el agente: sin llave ni limites, ya los paso el turno). */
    open fun productosDe(w: PlannerWidget, categoryId: Long): List<PlannerProductView> {
        if (categoryId !in w.categoryIds) throw WebException(404, "NOT_FOUND", "Esa categoría no está en el planificador")
        return conErp { catalogo.productosDe(w.tenantId, categoryId) }.map { vistaProducto(w, it) }
    }

    /**
     * Lo que el visitante busca en el catalogo del planificador (en todas sus
     * categorias o en una), sin repetir productos y en orden de coincidencia.
     * Sin busqueda, todos; con una busqueda que no coincide con nada, ninguno.
     */
    open fun buscarProductos(w: PlannerWidget, texto: String?, categoryId: Long?): List<PlannerProductView> {
        val cats = if (categoryId == null) w.categoryIds
        else listOf(categoryId).also { if (categoryId !in w.categoryIds) throw WebException(404, "NOT_FOUND", "Esa categoría no está en el planificador") }
        val todos = cats.flatMap { c -> conErp { catalogo.productosDe(w.tenantId, c) } }.distinctBy { it.id }.map { vistaProducto(w, it) }
        if (texto.isNullOrBlank()) return todos
        return PlannerBusqueda.buscar(texto, todos) { PlannerBusqueda.Campos(it.name, it.category, it.summary) }
    }

    /** Las categorias configuradas que existen en el ERP, en su orden. Sin ERP, ninguna (el widget sigue con los tipos fijos). */
    open fun categoriasVisibles(w: PlannerWidget): List<PlannerCategoryView> {
        if (w.categoryIds.isEmpty()) return emptyList()
        val todas = try {
            catalogo.categorias(w.tenantId).associateBy { it.id }
        } catch (e: ErpException) {
            log.warn("planificador {} sin categorias del ERP: {}", w.publicKey, e.message)
            return emptyList()
        }
        return w.categoryIds.mapNotNull { id -> todas[id]?.let { PlannerCategoryView(it.id, it.name) } }
    }

    /** El producto, si esta en alguna de las categorias del planificador (y sus subcategorias). */
    private fun productoDelCatalogo(w: PlannerWidget, productId: Long): CatalogProduct? =
        w.categoryIds.asSequence().mapNotNull { c -> conErp { catalogo.productosDe(w.tenantId, c) }.firstOrNull { it.id == productId } }.firstOrNull()

    private fun vistaProducto(w: PlannerWidget, p: CatalogProduct): PlannerProductView {
        val precio = p.price?.takeIf { it.signum() > 0 }
        return PlannerProductView(
            type = tipoDeProducto(p.id),
            id = p.id,
            name = p.name,
            summary = resumenDe(p.description),
            category = p.categoryName,
            price = precio,
            unit = p.unit,
            pricing = if (precio == null) PRICING_REVIEW else PRICING_OK,
            image = p.imageVersion?.let { "/${w.publicKey}/products/${p.id}/image?size=thumb&v=$it" },
        )
    }

    open fun crearSesion(llave: String, origin: String?, ip: String, body: PlannerSessionIn): PlannerStateView {
        val w = widget(llave, origin)
        limitar("ps:ip:$ip", sesionesPorIp, "Demasiadas sesiones nuevas.")
        val presupuesto = body.budget?.let { presupuesto(it) }
        val tipo = body.projectType?.let { tipoProyecto(w, it).code }
        val id = PlannerSessionRepository.nuevoId()
        sesiones.crear(id, w, presupuesto, tipo, vence(w))
        return estado(w, sesion(w, id))
    }

    open fun leer(llave: String, origin: String?, sid: String): PlannerStateView {
        val w = widget(llave, origin)
        limitar("pr:$sid", lecturasPorSesion, "Vas muy rápido.")
        return estado(w, sesion(w, sid))
    }

    /** Presupuesto, tipo y notas. Cambiar el presupuesto NO vuelve al ERP: el semaforo se recalcula con lo guardado. */
    open fun actualizar(llave: String, origin: String?, sid: String, body: PlannerUpdateIn): PlannerStateView {
        val w = widget(llave, origin)
        limitar("pr:$sid", lecturasPorSesion, "Vas muy rápido.")
        val s = sesion(w, sid)
        actualizarSesion(w, s, body)
        if (body.original == true) sesion(w, sid).let { con ->
            volverAlOriginal(w, con)
            // Las marcas que tenia pendientes son parte de esos cambios (las de la foto de su espacio dicen donde va: se quedan).
            if (con.marks != null && (con.marks.letter != null || con.marks.product != null || con.marks.aside != null)) {
                val opciones = sesiones.opciones(sid)
                borrarMarcadas(con, sesiones.guardarMarcas(sid, null, vence(w)) { PlannerMarcas.producto(it, opciones) != con.projectType })
            }
        }
        return estado(w, sesion(w, sid))
    }

    /**
     * Crea una opcion nueva (A, B, C…) sin tocar las anteriores, la valora en
     * el ERP junto con sus variantes y la deja activa.
     */
    open fun crearOpcion(llave: String, origin: String?, ip: String, sid: String, body: PlannerOptionIn): PlannerOptionCreated {
        val w = widget(llave, origin)
        limitarOpciones(llave, sid, ip)
        val letra = crearOpcion(w, sesion(w, sid), body)
        return PlannerOptionCreated(letra, estado(w, sesion(w, sid)))
    }

    open fun activar(llave: String, origin: String?, sid: String, letra: String): PlannerStateView {
        val w = widget(llave, origin)
        limitar("pr:$sid", lecturasPorSesion, "Vas muy rápido.")
        val s = sesion(w, sid)
        activar(w, s, letra)
        return estado(w, sesion(w, sid))
    }

    // ── nucleo (lo usan tambien las herramientas del agente) ───────────────

    /** El planificador de un canal, para el turno del agente (sin `Origin`: ya lo valido la entrada). */
    open fun widgetDeCanal(channelId: Long): PlannerWidget? = widgets.porCanal(channelId)

    /** La sesion del planificador que atiende esa conversacion, si sigue vigente. */
    open fun sesionDeConversacion(w: PlannerWidget, conversationId: Long): PlannerSessionRow? =
        sesiones.sesionDeConversacion(conversationId, w.channelId)?.let { sesiones.sesion(it, w.channelId) }

    open fun tipoDe(w: PlannerWidget, codigo: String): PlannerTypeView {
        val t = tipoProyecto(w, codigo)
        val plantilla = conErp { catalogo.producto(w.tenantId, t.productId) }.template
        return PlannerTypeView(
            code = t.code,
            label = t.label,
            params = plantilla?.params.orEmpty().map {
                PlannerParamView(it.code, it.label, it.unit, it.min, it.max, it.defaultValue, it.required == true)
            },
            options = plantilla?.options.orEmpty().map { o ->
                PlannerOptionDefView(o.code, o.label, o.required == true, o.choices.map {
                    PlannerChoiceView(it.code, it.label, it.isDefault == true, it.benefit)
                })
            },
            presets = plantilla?.presets.orEmpty().map { PlannerTypeRef(it.code, it.label) },
        )
    }

    /** La plantilla del tipo (o null si se cotiza por precio de lista). */
    open fun plantillaDe(w: PlannerWidget, codigo: String): ProductTemplate? =
        conErp { catalogo.producto(w.tenantId, tipoProyecto(w, codigo).productId) }.template

    open fun actualizarSesion(w: PlannerWidget, s: PlannerSessionRow, body: PlannerUpdateIn) {
        val presupuesto = body.budget?.let { presupuesto(it) }
        val tipo = body.projectType?.let { tipoProyecto(w, it).code }
        val notas = body.notes?.let { notas(s.notes, it) }
        // Comparar es solo mirar: un producto que ya no esta en el catalogo se descarta sin molestar.
        val comparando = body.compare?.mapNotNull { c -> runCatching { tipoProyecto(w, c).code }.getOrNull() }?.distinct()?.take(w.compareMax)
        sesiones.actualizar(s, presupuesto, tipo, notas, vence(w), comparando, sinTipo = body.clearProject == true && tipo == null)
        if (body.removePhoto == true && s.photoMediaId != null) sesiones.guardarFoto(s.id, null, vence(w))
    }

    /** Crea, valora y activa la opcion. Devuelve su letra. [WebException] con lo que este mal. */
    open fun crearOpcion(w: PlannerWidget, s: PlannerSessionRow, body: PlannerOptionIn): String {
        val actuales = sesiones.opciones(s.id)
        if (actuales.size >= w.maxOptions) throw maximo(w)
        val pedida = body.from?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }?.let { l ->
            actuales.firstOrNull { it.letter == l } ?: throw WebException(404, "OPTION", "La opción $l no existe")
        }
        // Manda el producto que tiene elegido. Al comparar cambia de uno a otro con un
        // clic: la letra de otro producto es otro diseño, no lo que esta viendo.
        val tipo = tipoProyecto(w, body.projectType ?: s.projectType ?: pedida?.projectType
            ?: throw WebException(400, "BAD_SPEC", "Elige el tipo de proyecto"))
        val padre = pedida?.let { p ->
            if (p.projectType == tipo.code) p
            else actuales.firstOrNull { it.letter == s.activeLetter && it.projectType == tipo.code }
        }

        val (opcion, letra) = try {
            val producto = conErp { catalogo.producto(w.tenantId, tipo.productId) }
            val unidad = (producto.product.unit ?: tipo.unit).takeIf { producto.template == null }
            val cambios = OptionChanges(body.params, body.choices, body.preset, body.quantity, body.requests)
            val spec = PlannerSpecs.combinar(
                tipo.productId, producto.template, padre?.spec, cambios,
                porArea = PlannerSpecs.porArea(unidad),
            )
            PlannerSpecs.validar(spec, producto.template)
            val v = conErp { precios.valorar(w.tenantId, spec, producto) }
            val detalles = PlannerSpecs.detalles(spec, producto.template, padre?.details, unidad)
            val fila = PlannerOptionRow(
                letter = "",
                parentLetter = padre?.letter,
                projectType = tipo.code,
                title = PlannerSpecs.titulo(tipo, detalles, body.title),
                summary = PlannerSpecs.resumen(detalles),
                spec = spec,
                details = detalles,
                pricing = if (v.precio.review) PRICING_REVIEW else PRICING_OK,
                total = v.precio.total,
                subtotal = v.precio.subtotal,
                tax = v.precio.tax,
                variants = v.variantes,
                budgetAtCreation = s.budget,
            )
            fila to (sesiones.guardarOpcion(s.id, w.maxOptions, fila, vence(w)) ?: throw maximo(w))
        } catch (e: PlannerSpecException) {
            throw WebException(400, "BAD_SPEC", e.message)
        }
        log.info("planificador {}: opción {} creada (tipo={}, precio={})", w.publicKey, letra, opcion.projectType, opcion.pricing)
        return letra
    }

    open fun activar(w: PlannerWidget, s: PlannerSessionRow, letra: String) {
        val l = letra.trim().uppercase()
        if (!sesiones.activar(s.id, l, vence(w))) throw WebException(404, "OPTION", "La opción $l no existe")
    }

    /**
     * Toco otra vez el producto que ya tenia: vuelve a verlo como en el
     * catalogo, con las medidas que lleva y sin los cambios que le habia
     * pedido. Lo que llevaba no se borra (Tino lo puede regresar). Si ya hay una
     * propuesta asi y sin imagen, es esa; si no, se crea. Su precio es el de
     * cualquier otra suya con las mismas medidas y elecciones: los cambios
     * pedidos no entran al total, asi que no hace falta volver al ERP.
     */
    open fun volverAlOriginal(w: PlannerWidget, s: PlannerSessionRow) {
        val opciones = sesiones.opciones(s.id)
        val suyas = opciones.filter { it.projectType == s.projectType }
        val lleva = suyas.firstOrNull { it.letter == s.activeLetter } ?: suyas.lastOrNull() ?: return
        // Las elecciones, como en el catalogo; solo sigue la que la plantilla exige y no trae una por defecto.
        val plantilla = lleva.spec.templateId?.let { conErp { catalogo.producto(w.tenantId, lleva.spec.productId) }.template }
        val exigidas = plantilla?.options.orEmpty().filter { it.required == true && it.choices.none { c -> c.isDefault == true } }.map { it.code }
        val spec = lleva.spec.copy(choices = lleva.spec.choices.filterKeys { it in exigidas }, preset = null, requests = null)
        suyas.firstOrNull { it.renderStatus == null && PlannerBase.esOriginal(it, opciones) && PlannerBase.mismoPrecio(it.spec, spec) }?.let {
            activar(w, s, it.letter)
            // Si ya estaba en la original, lo que llevaba sigue siendo lo de antes.
            if (it.letter != lleva.letter) sesiones.guardarLoQueLlevaba(s.id, lleva.letter)
            return
        }
        val igual = suyas.firstOrNull { PlannerBase.mismoPrecio(it.spec, spec) }
        if (igual == null) {
            crearOpcion(w, s, PlannerOptionIn(projectType = lleva.projectType, params = spec.params, choices = spec.choices, quantity = spec.quantity))
            sesiones.guardarLoQueLlevaba(s.id, lleva.letter)
            return
        }
        val detalles = igual.details.filter { it.kind != PlannerDetail.REQUEST }.map { it.copy(changed = false) }
        val fila = igual.copy(
            letter = "",
            parentLetter = null,
            title = PlannerSpecs.titulo(tipoProyecto(w, igual.projectType), detalles, null),
            summary = PlannerSpecs.resumen(detalles),
            spec = spec,
            details = detalles,
            budgetAtCreation = s.budget,
            renderStatus = null,
            renderMediaId = null,
            renderJobId = null,
        )
        val letra = sesiones.guardarOpcion(s.id, w.maxOptions, fila, vence(w)) ?: throw maximo(w)
        sesiones.guardarLoQueLlevaba(s.id, lleva.letter)
        log.info("planificador {}: vuelve a la foto original de {} (opción {})", w.publicKey, fila.projectType, letra)
    }

    /** Hubo actividad (p. ej. un mensaje): el diseño se guarda otros N dias desde ahora. */
    open fun tocar(w: PlannerWidget, s: PlannerSessionRow) = sesiones.tocar(s.id, vence(w))

    open fun estado(w: PlannerWidget, s: PlannerSessionRow): PlannerStateView {
        val opciones = sesiones.opciones(s.id)
        // Vencida en web_media, ya no se muestra (y el render sale sin ella).
        val foto = fotoDelEspacio(w, s)
        val activa = opciones.firstOrNull { it.letter == s.activeLetter }
        // Mientras no tenga su render se ve su imagen anterior (pidio otra) o la de la propuesta de la que salio.
        val anterior = activa?.takeIf { it.renderStatus != RENDER_LISTO }?.let { conImagen(w, it) ?: ultimaImagen(w, it, opciones, foto?.id) }
        return PlannerStateView(
            session = s.id,
            expiresAt = s.expiresAt.toString(),
            currency = WebCarts.moneda(w.locale),
            budget = s.budget,
            projectType = s.projectType,
            notes = s.notes.map { (k, v) -> PlannerNoteView(k, v) },
            activeOption = s.activeLetter,
            maxOptions = w.maxOptions,
            renders = PlannerRendersView(s.rendersUsed, limiteRenders(w)),
            photo = foto?.let { PlannerPhotoView(ruta(w.publicKey, it.id), it.fileName) },
            contact = contacto(w, s, opciones),
            options = opciones.map { o ->
                vista(o, s.budget, w.fitThresholdPct).copy(
                    render = o.renderStatus?.let { st ->
                        PlannerRenderView(st, o.renderMediaId?.takeIf { st == RENDER_LISTO }?.let { ruta(w.publicKey, it) })
                    },
                    previous = anterior?.takeIf { o === activa }?.let { PlannerPreviousView(it.opcion.letter, ruta(w.publicKey, it.media)) },
                )
            },
            marks = PlannerMarcas.vigentes(s, opciones)?.let { m ->
                PlannerMarksView(
                    image = m.image ?: ruta(w.publicKey, m.media),
                    letter = m.letter,
                    // Las de la foto de su espacio que ya trae la imagen de la que sigue no se vuelven a aplicar.
                    forActive = activa != null && PlannerMarcas.aplica(m, activa, opciones) &&
                        (anterior == null || anterior.opcion === activa || m.composite !in anterior.origen.marcas),
                    items = m.items.map { PlannerMarkView(it.n, it.comment, PlannerMarcas.donde(it, w.lang), it.points, it.more.orEmpty()) },
                )
            },
        )
    }

    open fun opciones(s: PlannerSessionRow): List<PlannerOptionRow> = sesiones.opciones(s.id)

    /**
     * De que producto habla en este mensaje, si lleva varios: es una sola
     * conversacion y cambia de uno a otro con un clic, sin escribir nada. Null si
     * solo ha visto uno.
     */
    open fun sobreCual(w: PlannerWidget, s: PlannerSessionRow): String? {
        val elegido = s.projectType ?: return null
        if (s.comparing.none { it != elegido } && sesiones.opciones(s.id).none { it.projectType != elegido }) return null
        return runCatching { tipoProyecto(w, elegido).label }.getOrNull()
    }

    // ── de que imagen parte cada render ─────────────────────────────────────

    /** La imagen que edita un render, las marcas que aplica y, en la foto de su espacio, el diseño que va ahi. */
    private class Partida(
        val base: BaseRender,
        val media: String? = null,
        /** Con [BaseRender.RENDER], la propuesta de esa imagen. */
        val previa: PlannerOptionRow? = null,
        val marcas: PlannerMarks? = null,
        val diseno: String? = null,
    )

    /** Una propuesta anterior con su imagen, y de donde salio esa imagen. */
    private class ConImagen(val opcion: PlannerOptionRow, val media: String, val origen: OrigenImagen)

    /**
     * De que imagen parte el render de una propuesta, en este orden:
     *  1. la que marco con el lapiz, si este render aplica sus marcas;
     *  2. su ultima imagen: cada cambio se hace sobre lo que ya estaba viendo;
     *  3. la foto de su espacio, con el diseño que eligio para ponerlo ahi;
     *  4. la foto del catalogo de su producto: la escogio porque le gusto;
     *  5. ninguna (un tipo fijo o un producto sin foto): se genera desde cero.
     */
    private fun partida(w: PlannerWidget, s: PlannerSessionRow, o: PlannerOptionRow, opciones: List<PlannerOptionRow>, tipo: ProjectType, variasImagenes: Boolean): Partida {
        val foto = fotoDelEspacio(w, s)?.id
        // Las del producto de la propuesta, aunque ya este viendo otro.
        val marcas = PlannerMarcas.vigentes(s.copy(projectType = o.projectType), opciones)?.takeIf { m ->
            PlannerMarcas.aplica(m, o, opciones) && archivoDe(w, m.media) != null && archivoDe(w, m.composite) != null
        }
        if (marcas?.letter != null) {
            return Partida(BaseRender.RENDER, marcas.media, previa = opciones.firstOrNull { it.letter == marcas.letter }, marcas = marcas)
        }
        if (marcas?.product != null) return Partida(BaseRender.CATALOGO, marcas.media, marcas = marcas)
        // Las de la foto de su espacio valen para todos sus renders: si la ultima imagen ya las trae, se sigue de ella.
        val ultima = ultimaImagen(w, o, opciones, foto)
        if (ultima != null && (marcas == null || marcas.composite in ultima.origen.marcas)) {
            return Partida(BaseRender.RENDER, ultima.media, previa = ultima.opcion)
        }
        if (foto != null) {
            return Partida(BaseRender.ESPACIO, foto, marcas = marcas, diseno = if (variasImagenes) disenoDe(w, s, o, opciones, foto, tipo) else null)
        }
        return fotoCatalogo(w, s, tipo)?.let { Partida(BaseRender.CATALOGO, it) } ?: Partida(BaseRender.CERO)
    }

    /**
     * La imagen de la propuesta mas cercana de las que salio esta, si es del
     * mismo lugar: con la foto de su espacio, un render sobre esa foto; sin
     * ella, uno que no sea sobre una foto que ya quito.
     */
    private fun ultimaImagen(w: PlannerWidget, o: PlannerOptionRow, opciones: List<PlannerOptionRow>, foto: String?): ConImagen? =
        PlannerBase.ancestros(o, opciones).asSequence().mapNotNull { conImagen(w, it) }.firstOrNull { x ->
            val origen = x.origen.foto
            if (foto != null) origen == foto else origen == null || esDelCatalogo(archivoDe(w, origen))
        }

    private fun conImagen(w: PlannerWidget, o: PlannerOptionRow): ConImagen? =
        o.renderMediaId?.takeIf { archivoDe(w, it) != null }?.let { ConImagen(o, it, sesiones.origen(it)) }

    /** El diseño que va en la foto de su espacio: su ultima imagen en otro lugar o la del catalogo. Null si no hay (o el ERP no la da). */
    private fun disenoDe(w: PlannerWidget, s: PlannerSessionRow, o: PlannerOptionRow, opciones: List<PlannerOptionRow>, foto: String, tipo: ProjectType): String? =
        (listOf(o) + PlannerBase.ancestros(o, opciones)).asSequence().mapNotNull { conImagen(w, it) }.firstOrNull { it.origen.foto != foto }?.media
            ?: runCatching { fotoCatalogo(w, s, tipo) }.getOrNull()

    /**
     * La foto del catalogo de un producto, copiada a web_media: de ahi la toman
     * la cola de renders, el lapiz y la pagina del asesor, y sigue siendo la que
     * eligio aunque la empresa la cambie despues. Una copia por diseño y
     * version. Null si el producto no tiene foto.
     */
    private fun fotoCatalogo(w: PlannerWidget, s: PlannerSessionRow, tipo: ProjectType): String? {
        val version = tipo.imageVersion ?: return null
        val nombre = "$FOTO_CATALOGO${tipo.productId}:$version"
        media.porNombre(w.publicKey, s.id, nombre)?.let { return it }
        val foto = try {
            catalogo.foto(w.tenantId, tipo.productId, version, miniatura = false)
        } catch (e: ErpException) {
            log.warn("planificador {} sin la foto del producto {}: {}", w.publicKey, tipo.productId, e.message)
            throw WebException(502, "PHOTO", "No pude traer la foto del catálogo. Intenta de nuevo en un momento.")
        }
        return foto?.let { media.guardar(w.publicKey, s.id, WebChatService.KIND_IMAGEN, it.mime, nombre, it.bytes) }
    }

    /** El nombre lo pone [fotoCatalogo]: el de una foto que sube el visitante no puede llevar «:». */
    private fun esDelCatalogo(a: WebMediaDatos?): Boolean = a?.fileName?.startsWith(FOTO_CATALOGO) == true

    /** Un archivo de este planificador que sigue disponible. */
    private fun archivoDe(w: PlannerWidget, mediaId: String): WebMediaDatos? = media.leerDatos(mediaId)?.takeIf { it.widgetKey == w.publicKey }

    private fun fotoDelEspacio(w: PlannerWidget, s: PlannerSessionRow): WebMediaDatos? = s.photoMediaId?.let { archivoDe(w, it) }

    // ── foto del espacio y renders ──────────────────────────────────────────

    /**
     * La foto del espacio: base del render (opcional). Solo fotos (por su
     * contenido, no por lo que diga el navegador), de hasta 5 MB, y solo si el
     * planificador hace renders. Reemplaza la anterior.
     */
    open fun subirFoto(llave: String, origin: String?, ip: String, sid: String, body: PlannerPhotoIn): PlannerStateView {
        val w = widget(llave, origin)
        val s = sesion(w, sid)
        if (limiteRenders(w) <= 0) throw WebException(409, "RENDERS_OFF", "Este planificador no hace renders.")
        limitar("pf:${s.id}", fotosPorSesion, "Demasiadas fotos.")
        limitar("pf:ip:$ip", fotosPorSesion * 3, "Demasiadas fotos.")
        val crudo = body.data?.substringAfter("base64,")?.trim().orEmpty()
        if (crudo.isEmpty()) throw WebException(400, "EMPTY", "Falta la foto")
        if (crudo.length > WebChatService.MAX_FOTO_BYTES * 4 / 3 + 8) throw WebException(413, "TOO_LARGE", "La foto pesa más de 5 MB")
        val bytes = runCatching { Base64.getDecoder().decode(crudo) }.getOrNull()
            ?: throw WebException(400, "BAD_IMAGE", "No pude leer la foto")
        if (bytes.size > WebChatService.MAX_FOTO_BYTES) throw WebException(413, "TOO_LARGE", "La foto pesa más de 5 MB")
        val mime = WebChatService.tipoImagen(bytes) ?: throw WebException(415, "BAD_IMAGE", "Solo fotos JPG, PNG o WebP")
        val nombre = body.name?.trim()?.replace(Regex("[^\\p{L}\\p{N} ._-]"), "")?.take(80)?.takeIf { it.isNotBlank() }
        val id = media.guardar(llave, s.id, WebChatService.KIND_IMAGEN, mime, nombre, bytes)
        sesiones.guardarFoto(s.id, id, vence(w))
        return estado(w, sesion(w, sid))
    }

    /**
     * La foto del espacio que Tino todavia no vio: la que subio o cambio despues
     * de su ultimo mensaje. Null si no hay foto, ya la vio o vencio.
     */
    open fun fotoSinLeer(w: PlannerWidget, s: PlannerSessionRow): WebMediaDatos? {
        val id = s.photoMediaId ?: return null
        if (sesiones.fotoLeida(s.id, id)) return null
        return media.leerDatos(id)?.takeIf { it.widgetKey == w.publicKey }
    }

    open fun fotoLeida(s: PlannerSessionRow, mediaId: String) = sesiones.marcarFotoLeida(s.id, mediaId)

    /**
     * Las marcas que dibujo con el lapiz sobre su render, la foto de su espacio
     * o la del catalogo del producto que eligio (no hace falta un render para
     * decir que cambiaria), con lo que cambiaria en cada una. El widget las manda
     * todas cada vez que termina un comentario: reemplazan las anteriores; sin
     * marcas, se quitan. La imagen marcada queda dibujada para
     * el render, que la recibe junto a la limpia para ubicar cada cambio.
     */
    open fun guardarMarcas(llave: String, origin: String?, ip: String, sid: String, body: PlannerMarksIn): PlannerStateView {
        val w = widget(llave, origin)
        val s = sesion(w, sid)
        if (limiteRenders(w) <= 0) throw WebException(409, "RENDERS_OFF", "Este planificador no hace renders.")
        limitar("mk:${s.id}", marcasPorSesion, "Vas muy rápido.")
        limitar("mk:ip:$ip", marcasPorSesion * 3, "Vas muy rápido.")
        val entrada = body.marks.orEmpty()
        if (entrada.isEmpty()) {
            if (s.marks != null) borrarMarcadas(s, sesiones.guardarMarcas(s.id, null, vence(w), deOtroProducto(s)))
            return estado(w, sesion(w, sid))
        }
        val items = PlannerMarcas.normalizar(entrada)
        val marcas = imagenMarcada(w, s, body.image?.trim().orEmpty(), items)
        val archivo = media.leer(marcas.media)?.takeIf { it.widgetKey == w.publicKey && it.sessionRef == s.id }
            ?: throw WebException(404, "IMAGE", IMAGEN_NO_DISPONIBLE)
        val marcada = try {
            imagenes.desdeImagen(imagenes.lienzo(archivo.bytes).also { PlannerMarcas.dibujar(it, items) })
        } catch (e: ImagenNoSoportadaException) {
            log.warn("planificador {}: no se pudo marcar la imagen {}: {}", w.publicKey, marcas.media, e.message)
            throw WebException(415, "BAD_IMAGE", "No pude marcar esa imagen. Intenta de nuevo.")
        }
        val id = media.guardar(llave, s.id, WebChatService.KIND_IMAGEN, marcada.mimeType, "marcas.jpg", marcada.bytes)
        // Las de la foto de su espacio van en los renders de todos: no queda ninguna aparte.
        val aparte = if (marcas.letter == null && marcas.product == null) { _ -> false } else deOtroProducto(s)
        borrarMarcadas(s, sesiones.guardarMarcas(s.id, marcas.copy(composite = id), vence(w), aparte))
        return estado(w, sesion(w, sid))
    }

    /** Las marcas que dejo en los demas productos que compara: siguen ahi cuando vuelva a ellos. */
    private fun deOtroProducto(s: PlannerSessionRow): (PlannerMarks) -> Boolean {
        val opciones = sesiones.opciones(s.id)
        return { m -> PlannerMarcas.producto(m, opciones).let { it != null && it != s.projectType } }
    }

    /** Las imagenes marcadas de antes ya no sirven (se dibuja otra con cada comentario), salvo que un render las haya usado. */
    private fun borrarMarcadas(s: PlannerSessionRow, quitadas: List<PlannerMarks>) {
        quitadas.filter { it.job == null }.forEach { media.borrar(it.composite, s.id) }
    }

    /**
     * Las marcas sobre la imagen que tiene en pantalla, por su direccion (o su
     * id): la foto del catalogo del producto que eligio, la de su espacio o el
     * render de una de sus propuestas. Falta dibujarlas (`composite`).
     */
    private fun imagenMarcada(w: PlannerWidget, s: PlannerSessionRow, direccion: String, items: List<PlannerMark>): PlannerMarks {
        FOTO_PRODUCTO.find(direccion)?.let { r ->
            val tipo = tipoProyecto(w, tipoDeProducto(r.groupValues[1].toLong()))
            // Solo la del que eligio, y mientras no haya foto de su espacio: en pantalla va esa.
            if (tipo.code != s.projectType || fotoDelEspacio(w, s) != null) throw WebException(404, "IMAGE", IMAGEN_NO_DISPONIBLE)
            if (r.groupValues[2] != tipo.imageVersion?.toString()) {
                throw WebException(404, "IMAGE", "La foto de este producto cambió. Elígelo otra vez en el catálogo para marcar la nueva.")
            }
            val copia = fotoCatalogo(w, s, tipo) ?: throw WebException(404, "IMAGE", IMAGEN_NO_DISPONIBLE)
            // La foto de su espacio ya vencio: que no le quite el lugar a la que marco.
            if (s.photoMediaId != null) sesiones.guardarFoto(s.id, null, vence(w))
            return PlannerMarks(copia, null, "", items, product = tipo.code, image = rutaFoto(w.publicKey, tipo.productId, tipo.imageVersion!!))
        }
        val mediaId = direccion.substringBefore('?').substringAfterLast('/')
        if (mediaId.isNotEmpty() && mediaId == s.photoMediaId) return PlannerMarks(mediaId, null, "", items)
        val letra = sesiones.opciones(s.id).firstOrNull { it.renderMediaId == mediaId && it.renderStatus == RENDER_LISTO }?.letter
            ?: throw WebException(404, "IMAGE", IMAGEN_NO_DISPONIBLE)
        return PlannerMarks(mediaId, letra, "", items)
    }

    /** «Ver render» de una opcion. Ademas del tope del diseño, un tope tecnico por dia (IP y planificador). */
    open fun pedirRender(llave: String, origin: String?, ip: String, sid: String, letra: String): PlannerStateView {
        val w = widget(llave, origin)
        val s = sesion(w, sid)
        limitar("pr:${s.id}", lecturasPorSesion, "Vas muy rápido.")
        pedirRender(w, s, letra, ip)
        return estado(w, sesion(w, sid))
    }

    /**
     * Reserva un render de la opcion y lo deja en la cola de renders. Misma regla
     * que el render de la cotizacion: `imagenes.generar_renders` y modelo de
     * imagenes del agente; tope `imagenes.renders_max` por diseño (los fallidos no
     * cuentan). Parte de la imagen que tiene en pantalla ([partida]). Si la
     * opcion ya tiene uno listo, hace otra imagen (p. ej. ya con la foto de su
     * espacio o con un cambio pedido). Devuelve el numero de render,
     * o null si ya va uno en camino para esa opcion (no se pide otro).
     * `ip` null = lo pide el agente (el visitante ya paso por el chat).
     */
    open fun pedirRender(w: PlannerWidget, s: PlannerSessionRow, letra: String, ip: String?): Int? {
        val l = letra.trim().uppercase()
        val contexto = runCatching { resolver.resolve(cuenta(w.publicKey), w.tenantId) }.getOrNull()
            ?: throw WebException(409, "RENDERS_OFF", "Este planificador no hace renders en este momento.")
        val imagenes = playbooks.para(contexto).imagenes
        val modelo = contexto.imageModel
        if (!imagenes.generarRenders || modelo == null) throw WebException(409, "RENDERS_OFF", "Este planificador no hace renders.")
        val maximo = imagenes.rendersMax.coerceAtLeast(1)
        val opciones = sesiones.opciones(s.id)
        val o = opciones.firstOrNull { it.letter == l } ?: throw WebException(404, "OPTION", "La opción $l no existe")
        if (o.renderStatus == RENDER_EN_CAMINO) return null
        if (sesiones.rendersUsados(s.id) < maximo) {
            ip?.let { del("ip:$it", rendersPorIpDia) }
            del("w:${w.publicKey}", rendersPorWidgetDia)
        }
        val numero = sesiones.reservarRender(s.id, l, maximo)
        when (numero) {
            PlannerSessionRepository.RESERVA_NO_EXISTE -> throw WebException(404, "OPTION", "La opción $l no existe")
            PlannerSessionRepository.RESERVA_YA -> return null
            PlannerSessionRepository.RESERVA_TOPE -> throw WebException(
                409, "RENDER_LIMIT",
                "Ya usaste los $maximo renders de este diseño. Puedes seguir ajustando tus opciones; un asesor ve los cambios.",
            )
        }
        try {
            val conversacion = conversaciones.abrirConversacion(contexto, s.id)
            val tipo = tipoProyecto(w, o.projectType)
            val plantilla = conErp { catalogo.producto(w.tenantId, tipo.productId) }.template
            // dall-e recibe una sola imagen: ahi el diseño va solo descrito.
            val de = partida(w, s, o, opciones, tipo, variasImagenes = !modelo.modelName.startsWith("dall-e"))
            val trabajo = renders.encolar(
                conversationId = conversacion.id,
                tenantId = w.tenantId,
                accountRef = cuenta(w.publicKey),
                recipient = DESTINO_RENDER,
                modelId = modelo.id,
                baseMediaId = de.media ?: SIN_FOTO,
                prompt = PlannerRender.instrucciones(
                    tipo, o, plantilla, s.notes, de.base, de.previa, de.marcas?.items.orEmpty(), conDiseno = de.diseno != null,
                ),
                renderNumber = numero,
                renderMax = maximo,
                marksMediaId = de.marcas?.composite,
                referenceMediaId = de.diseno,
            )
            sesiones.asignarTrabajo(s.id, l, trabajo)
            de.marcas?.let { sesiones.marcasEnRender(s.id, it.composite, trabajo) }
            log.info("planificador {}: render de la opción {} encolado ({} de {}, parte de {}, trabajo {})", w.publicKey, l, numero, maximo, de.base, trabajo)
            return numero
        } catch (e: Exception) {
            // No quedo en la cola: no cuenta contra el tope y se puede reintentar.
            sesiones.renderFallido(null, s.id, l)
            // El ERP que no responde habla de precios (PRICING): aqui se pidio una imagen.
            if (e is WebException && e.code != SIN_PRECIO) throw e
            log.error("planificador {}: no se pudo encolar el render de {}", w.publicKey, l, e)
            throw WebException(502, "RENDER", "No pude pedir el render. Intenta de nuevo en un momento.")
        }
    }

    /**
     * El enlace de WhatsApp con el diseño ya escrito: lo esencial de la opcion en
     * pantalla y el enlace corto a su render (o al ultimo), donde el asesor ve
     * todo el detalle; sin render, el detalle va en el mensaje. Va en cada estado para que el widget
     * lo use como un enlace normal (un window.open tras una llamada lo bloquean
     * los navegadores). Null sin WhatsApp configurado o mientras no haya elegido
     * producto: en cuanto lo elige (aunque falten medidas y no haya propuesta)
     * ya puede pasar con un asesor; seguir en el planificador o no es suyo.
     */
    private fun contacto(w: PlannerWidget, s: PlannerSessionRow, opciones: List<PlannerOptionRow>): PlannerContactView? {
        val numero = w.contactWhatsapp ?: return null
        if (s.projectType == null) return null
        // Las propuestas de otro producto que miro antes no van en el mensaje de este.
        val suyas = opciones.filter { it.projectType == s.projectType }
        val elegida = opciones.firstOrNull { it.letter == s.activeLetter } ?: suyas.lastOrNull()
        // El nombre del tipo o producto (el catálogo del planificador se guarda unos minutos: no es una llamada por estado).
        val proyecto = (elegida?.projectType ?: s.projectType)?.let { c -> runCatching { tipoProyecto(w, c).label }.getOrNull() }
        // El render de la opción que tiene en pantalla; si no tiene, el último.
        val render = elegida?.takeIf { it.renderStatus == RENDER_LISTO && it.renderMediaId != null } ?: PlannerContacto.ultimoRender(suyas)
        val base = publicUrl.trim().trimEnd('/').takeIf { it.isNotEmpty() }
        // Enlace corto a la página del render (con vista previa en WhatsApp), no a la imagen: WhatsApp muestra la dirección completa.
        val enlaceRender = render?.renderMediaId?.let { id -> base?.let { b -> media.codigoCompartido(id)?.let { "$b$RUTA_COMPARTIDO$it" } } }
        val marcas = PlannerMarcas.vigentes(s, opciones)?.let { PlannerMarcas.lista(it.items, w.lang) }
        val texto = PlannerContacto.mensaje(
            w, s, opciones, elegida, enlaceRender, render?.letter?.takeIf { enlaceRender != null }, WebCarts.moneda(w.locale), proyecto, marcas,
        )
        return PlannerContactView(PlannerContacto.enlace(numero, texto))
    }

    // ── enlace corto del render (lo abre el asesor desde WhatsApp) ─────────

    /** Lo que muestra la página del enlace corto: el render de una opción del planificador. */
    class PlannerCompartidoVista(
        val datos: PlannerCompartido.Datos,
        val llave: String,
        val mediaId: String,
        /** La foto de la que salió el render (la de su espacio o la del catálogo); null si salió sin foto o ya venció. */
        val fotoId: String? = null,
        val fotoDelCatalogo: Boolean = false,
    )

    /**
     * El render de un enlace corto, con todo el detalle para el asesor: su
     * opción, el semáforo, el presupuesto, las notas, las marcas y las demás
     * opciones, y la foto de la que salió. Null si venció,
     * si el planificador ya no está activo o si no es un render (la foto que
     * subió el cliente no tiene enlace propio: va en la página de su render).
     */
    open fun compartido(codigo: String): PlannerCompartidoVista? {
        val a = media.porCodigo(codigo) ?: return null
        val w = widgets.porLlave(a.widgetKey)?.takeIf { it.active } ?: return null
        val opciones = sesiones.opciones(a.sessionRef)
        val o = opciones.firstOrNull { it.renderMediaId == a.id } ?: return null
        // Sin la sesión (venció antes que el render) va la opción sola.
        val s = sesiones.sesion(a.sessionRef, w.channelId)
        val moneda = WebCarts.moneda(w.locale)
        val m = { v: java.math.BigDecimal -> PlannerPrompt.dinero(v, moneda) }
        val proyecto = runCatching { tipoProyecto(w, o.projectType).label }.getOrNull()
        // «Cocina en Madera · isla al centro» bajo el título «Cocina en Madera»: sin repetirlo.
        val nombre = { op: PlannerOptionRow ->
            PlannerSpecs.recortar(proyecto?.let { p -> op.title.removePrefix("$p · ").takeIf { it.isNotBlank() } } ?: op.title, 140)
        }
        val semaforo = PlannerBudget.evaluar(o.total, o.pricing == PRICING_REVIEW, s?.budget, w.fitThresholdPct)
        val datos = PlannerCompartido.Datos(
            titulo = proyecto ?: o.title,
            opcion = PlannerCompartido.opcion(w.lang, o.letter) + (if (proyecto != null) " · ${nombre(o)}" else ""),
            precio = o.total?.let(m) ?: PlannerCompartido.porConfirmar(w.lang),
            sitio = PlannerCompartido.sitio(w.allowedOrigins),
            acento = w.accentColor,
            lang = w.lang,
            letra = o.letter,
            semaforo = semaforo.status,
            exceso = semaforo.excess?.let(m),
            presupuesto = s?.budget?.let(m),
            detalles = o.details.map { it.label to it.value },
            notas = s?.notes.orEmpty().map { (k, v) -> PlannerCompartido.etiqueta(k) to v },
            marcas = s?.let { PlannerMarcas.vigentes(it, opciones) }?.items.orEmpty()
                .map { PlannerMarcas.donde(it, w.lang).replaceFirstChar { c -> c.uppercase() } + ": " + it.comment },
            otras = opciones.filter { it.letter != o.letter }.map {
                "${it.letter} · ${nombre(it)} — ${it.total?.let(m) ?: PlannerCompartido.porConfirmar(w.lang).lowercase()}"
            },
            referencia = PlannerContacto.referencia(a.sessionRef),
        )
        // La de esa imagen, no la última que subió: si la cambió después, el render no es sobre la nueva.
        val foto = sesiones.origen(a.id).foto?.let { archivoDe(w, it) }
        return PlannerCompartidoVista(datos, w.publicKey, a.id, foto?.id, esDelCatalogo(foto))
    }

    /** La página del enlace corto: 200 con el render o 404 «ya no está disponible». */
    open fun paginaCompartida(codigo: String): Pair<Int, String> {
        val firma = WebFirma.enlace(poweredByUrl)
        val v = compartido(codigo) ?: return 404 to PlannerCompartido.noDisponible("es", firma)
        // Absolutas para la vista previa (WhatsApp no resuelve relativas); sin dirección pública, relativas al servicio.
        val base = publicUrl.trim().trimEnd('/')
        val url = "$base$RUTA_COMPARTIDO$codigo"
        val foto = v.fotoId?.let { "$base/v1/planner${ruta(v.llave, it)}" }
        return 200 to PlannerCompartido.pagina(v.datos, url, "$url/imagen.jpg", "$base/v1/planner${ruta(v.llave, v.mediaId)}", firma, foto, v.fotoDelCatalogo)
    }

    /** La miniatura del render de un enlace corto (liviana: WhatsApp no muestra vistas previas pesadas). Null si venció. */
    open fun miniaturaCompartida(codigo: String): ImagenParaModelo? {
        val a = media.porCodigo(codigo) ?: return null
        if (sesiones.opciones(a.sessionRef).none { it.renderMediaId == a.id }) return null
        // Si no se puede reducir (formato raro), va tal cual: mejor pesada que sin imagen.
        return runCatching { imagenes.miniatura(a.bytes) }.getOrElse { ImagenParaModelo(a.bytes, a.mimeType) }
    }

    /** Toco «Contactar a un asesor»: queda el evento (que opcion y contra que presupuesto). El enlace ya lo tiene. */
    open fun contactar(llave: String, origin: String?, sid: String, body: PlannerContactIn) {
        val w = widget(llave, origin)
        val s = sesion(w, sid)
        limitar("pc:${s.id}", CONTACTOS_POR_SESION, "Vas muy rápido.")
        val o = sesiones.opciones(s.id).let { os -> os.firstOrNull { it.letter == body.option?.trim()?.uppercase() } ?: os.firstOrNull { it.letter == s.activeLetter } }
        val estado = o?.let { PlannerBudget.evaluar(it.total, it.pricing == PRICING_REVIEW, s.budget, w.fitThresholdPct).status }
        sesiones.contacto(s.id, mapOf("letter" to o?.letter, "total" to o?.total, "budget" to s.budget, "status" to estado))
        sesiones.tocar(s.id, vence(w))
    }

    /** Una foto o render del planificador. Lo pide un `<img>` (sin Origin): lo protege el id y que sea de este planificador. */
    open fun archivo(llave: String, id: String): WebMediaArchivo {
        if (!LLAVE.matches(llave)) throw WebException(404, "NOT_FOUND", "No encontrado")
        return media.leer(id)?.takeIf { it.widgetKey == llave }
            ?: throw WebException(404, "NOT_FOUND", "Esta imagen ya no está disponible")
    }

    /** Cuenta un render del dia para `clave`; 429 si ya llego al tope. */
    private fun del(clave: String, maximo: Int) {
        if (maximo <= 0) return
        val hoy = LocalDate.now()
        var paso = true
        rendersDelDia.compute(clave) { _, v ->
            val actual = if (v == null || v.first != hoy) hoy to 0 else v
            if (actual.second >= maximo) { paso = false; actual } else hoy to actual.second + 1
        }
        if (rendersDelDia.size > 20_000) rendersDelDia.entries.removeIf { it.value.first != hoy }
        if (!paso) throw WebException(429, "RATE_LIMIT", "Llegaste al máximo de renders por hoy. Vuelve mañana.")
    }

    // ── piezas ──────────────────────────────────────────────────────────────

    /** La entrada publica: llave, planificador encendido y dominio permitido. */
    open fun widget(llave: String, origin: String?): PlannerWidget {
        if (!LLAVE.matches(llave)) throw WebException(404, "NOT_FOUND", "Planificador no encontrado")
        val w = widgets.porLlave(llave) ?: throw WebException(404, "NOT_FOUND", "Planificador no encontrado")
        if (!w.active) throw WebException(409, "UNAVAILABLE", "El planificador no está disponible en este momento.")
        if (!WebOrigins.permitido(origin, w.allowedOrigins)) {
            log.warn("planificador {} usado desde un dominio no permitido: {}", llave, origin)
            throw WebException(403, "ORIGIN", "Este sitio no está autorizado para usar el planificador.")
        }
        return w
    }

    open fun sesion(w: PlannerWidget, sid: String): PlannerSessionRow {
        if (!PlannerSessionRepository.ID.matches(sid)) throw WebException(404, "SESSION", SIN_SESION)
        return sesiones.sesion(sid, w.channelId) ?: throw WebException(404, "SESSION", SIN_SESION)
    }

    open fun limitar(clave: String, maximo: Int, mensaje: String) {
        val espera = limites.intentar(clave, maximo)
        if (espera > 0) throw WebException(429, "RATE_LIMIT", "$mensaje Intenta de nuevo en $espera s.", espera)
    }

    /** Del mas fino al mas grueso: cada opcion es una llamada al ERP. */
    private fun limitarOpciones(llave: String, sid: String, ip: String) {
        limitar("po:$sid", opcionesPorSesion, "Vas muy rápido.")
        limitar("po:ip:$ip", opcionesPorIp, "Vas muy rápido.")
        limitar("po:w:$llave", opcionesPorWidget, "Hay mucha actividad.")
    }

    /**
     * Renders por diseño: la misma regla que en la cotizacion (RenderService).
     * Solo con `imagenes.generar_renders` en el playbook del agente asignado y
     * con modelo de imagenes; el tope es `imagenes.renders_max` y se cuenta por
     * sesion de planificacion (el prospecto actual). 0 = sin renders.
     */
    open fun limiteRenders(w: PlannerWidget): Int = runCatching {
        val contexto = resolver.resolve(cuenta(w.publicKey), w.tenantId)
        val imagenes = playbooks.para(contexto).imagenes
        if (imagenes.generarRenders && contexto.imageModel != null) imagenes.rendersMax.coerceAtLeast(1) else 0
    }.getOrDefault(0)

    /** ¿Hay un agente que converse? Sin el, el planificador funciona con chips y campos, sin chat. */
    private fun conAgente(w: PlannerWidget): Boolean =
        runCatching { resolver.resolve(cuenta(w.publicKey), w.tenantId) }.isSuccess

    /**
     * El tipo de proyecto de un codigo: uno fijo de la consola o, con `p{id}`,
     * el producto de una de las categorias del planificador (lo eligio de la lista).
     */
    open fun tipoProyecto(w: PlannerWidget, codigo: String): ProjectType {
        val c = codigo.trim()
        w.projectTypes.firstOrNull { it.code == c }?.let { return it }
        PRODUCTO.matchEntire(c)?.groupValues?.get(1)?.toLongOrNull()?.let { id ->
            productoDelCatalogo(w, id)?.let { p -> return ProjectType(c, p.name, p.id, p.unit, p.description, p.imageVersion) }
        }
        throw WebException(400, "BAD_SPEC", "Ese tipo de proyecto no está disponible")
    }

    private fun vence(w: PlannerWidget): Instant = Instant.now().plus(w.retentionDays.toLong().coerceAtLeast(1), ChronoUnit.DAYS)

    private fun maximo(w: PlannerWidget) =
        WebException(409, "MAX_OPTIONS", "Llegaste al máximo de ${w.maxOptions} cambios en este diseño. Toca «Empezar de nuevo» para armar otro.")

    /** El ERP caido no es culpa del visitante: 502 y un mensaje para reintentar. */
    private fun <T> conErp(llamada: () -> T): T = try {
        llamada()
    } catch (e: ErpException) {
        log.warn("planificador sin precios del ERP: {}", e.message)
        throw WebException(502, SIN_PRECIO, "No pude calcular el precio. Intenta de nuevo en un momento.")
    }

    companion object {
        const val PRICING_OK = "priced"
        const val PRICING_REVIEW = "review"
        /** El ERP no respondio. */
        const val SIN_PRECIO = "PRICING"
        const val CONTACTOS_POR_SESION = 10
        const val RENDER_EN_CAMINO = "pending"
        const val RENDER_LISTO = "ready"
        const val RENDER_FALLIDO = "failed"
        /** El destinatario de un render del planificador en la cola (la sesion sale de la conversacion). */
        const val DESTINO_RENDER = "planner"
        /** Render sin foto del espacio: se genera desde cero. */
        const val SIN_FOTO = ""
        /** Ruta de una foto o render, relativa a /v1/planner: el widget le antepone su base. */
        fun ruta(llave: String, id: String) = "/$llave/media/$id"
        /** La foto completa de un producto: la misma direccion que arma el widget (`fotoCompleta`) desde su miniatura. */
        fun rutaFoto(llave: String, productId: Long, version: Long) = "/$llave/products/$productId/image?v=$version"
        /** Una direccion de esas: el producto y la version que vio. */
        private val FOTO_PRODUCTO = Regex("/products/(\\d{1,18})/image\\?(?:[^#]*&)?v=(\\d{1,18})(?:&.*)?$")
        /** Nombre en web_media de la copia de una foto del catalogo: `catalogo:{producto}:{version}`. */
        const val FOTO_CATALOGO = "catalogo:"
        /** Prefijo del enlace corto del render: `{direccion publica}/v1/planner/d/{codigo}`. */
        const val RUTA_COMPARTIDO = "/v1/planner/d/"
        const val SIN_SESION = "Tu diseño ya no está disponible. Empieza uno nuevo."
        const val IMAGEN_NO_DISPONIBLE = "Esa imagen ya no está disponible."
        val LLAVE = Regex("^pk_[A-Za-z0-9]{20,40}$")
        /** Tope de NUMERIC(14,2), muy por encima de cualquier proyecto real. */
        val PRESUPUESTO_MAXIMO = BigDecimal("999999999999.99")
        const val MAX_NOTAS = 12
        const val LARGO_NOTA = 120
        /** Largo maximo de un mensaje del visitante. */
        const val LARGO_MENSAJE = 600
        /** Cuantas variantes de la opcion activa se ofrecen como cambios rapidos. */
        const val MAX_ALTERNATIVAS = 3

        /** La cuenta del canal: `planner:{llave}` (como `web:{llave}` en el chat). */
        fun cuenta(llave: String) = "planner:$llave"

        /** Codigo del tipo de un producto elegido de la lista: `p{productId}`. */
        val PRODUCTO = Regex("^p(\\d{1,18})$")
        fun tipoDeProducto(productId: Long) = "p$productId"

        /** El primer parrafo de la descripcion, recortado: lo que se lee en la lista. */
        fun resumenDe(descripcion: String?): String? =
            descripcion?.trim()?.substringBefore("\n\n")?.replace(Regex("\\s+"), " ")?.let {
                if (it.length <= LARGO_RESUMEN) it else it.take(LARGO_RESUMEN - 1).substringBeforeLast(' ') + "…"
            }?.takeIf { it.isNotEmpty() }

        private const val LARGO_RESUMEN = 160

        /** Sin minimo ni maximo de negocio: solo positivo, a centavos y que quepa en la columna. */
        fun presupuesto(monto: BigDecimal): BigDecimal {
            val m = monto.setScale(2, RoundingMode.HALF_UP)
            if (m.signum() <= 0) throw WebException(400, "BUDGET", "Escribe cuánto quieres invertir")
            if (m > PRESUPUESTO_MAXIMO) throw WebException(400, "BUDGET", "Ese monto es demasiado grande")
            return m
        }

        /** Las notas resultantes: las nuevas encima de las de antes; un valor vacio borra la nota. */
        fun notas(actuales: Map<String, String>, cambios: Map<String, String>): Map<String, String> {
            val out = LinkedHashMap(actuales)
            cambios.forEach { (k, v) ->
                val clave = k.trim()
                if (!PlannerSpecs.CODIGO.matches(clave)) throw WebException(400, "NOTES", "Nota inválida: «$k»")
                val valor = v.trim()
                if (valor.isEmpty()) out.remove(clave)
                else if (valor.length > LARGO_NOTA) throw WebException(400, "NOTES", "Máximo $LARGO_NOTA caracteres por nota")
                else out[clave] = valor
            }
            if (out.size > MAX_NOTAS) throw WebException(400, "NOTES", "Máximo $MAX_NOTAS notas")
            return out
        }

        /** La opcion como la ve el visitante, con el semaforo del presupuesto de ahora. */
        fun vista(o: PlannerOptionRow, presupuesto: BigDecimal?, umbral: BigDecimal): PlannerOptionView {
            val s = PlannerBudget.evaluar(o.total, o.pricing == PRICING_REVIEW, presupuesto, umbral)
            val sugerencia = if (s.status == PlannerBudget.OVER) PlannerBudget.sugerencia(o.variants, o.total, presupuesto) else null
            return PlannerOptionView(
                letter = o.letter,
                parent = o.parentLetter,
                projectType = o.projectType,
                title = o.title,
                summary = o.summary,
                details = o.details,
                pricing = o.pricing,
                total = o.total,
                budget = PlannerBudgetView(s.status, s.remaining, s.excess, s.ratio),
                suggestion = sugerencia?.let { PlannerSuggestionView(it.variant.label, it.variant.change, it.variant.total!!, it.fits) },
                // Cambios rapidos de un toque: las variantes ya valoradas (con precio confiable).
                alternatives = o.variants.filter { !it.review && it.total != null }.take(MAX_ALTERNATIVAS)
                    .map { PlannerAlternativeView(it.label, it.change, it.total!!) },
                createdAt = o.createdAt.toString(),
            )
        }

        private val log = LoggerFactory.getLogger(PlannerService::class.java)
    }
}

package com.erp_maya.agent.channel.planner

/**
 * La página del enlace corto que va en el WhatsApp al asesor
 * (`/v1/planner/d/{codigo}`). WhatsApp no admite texto con hipervínculo:
 * muestra la dirección tal cual, así que va corta, y esta página lleva las
 * etiquetas Open Graph con las que WhatsApp arma la vista previa (miniatura
 * del render, título y una descripción breve).
 *
 * Es la vista del asesor: el mensaje va con lo esencial y aquí está todo el
 * detalle (la propuesta, su semáforo, el presupuesto, la foto de la que salió
 * el render, las notas de la conversación, las marcas y las otras opciones). La protege el código, que no
 * se adivina, vence con el render y no se indexa. Sin IO.
 */
object PlannerCompartido {

    /** Lo que muestra la página. */
    data class Datos(
        /** El producto o tipo («Cocina Contemporánea en Madera»); si no se sabe, el título de la opción. */
        val titulo: String,
        /** «Opción B · ventanal e isla al centro»; null si la opción ya no existe. */
        val opcion: String?,
        /** «Q 17,024» o «Precio por confirmar»; null si la opción ya no existe. */
        val precio: String?,
        /** El dominio de la empresa («maderavivagt.com»), para la vista previa. */
        val sitio: String?,
        val acento: String?,
        val lang: String,
        /** La letra de la opción, para la descripción breve de la vista previa. */
        val letra: String? = null,
        /** El semáforo contra su presupuesto ([PlannerBudget.FITS], TIGHT u OVER); null sin presupuesto o sin precio. */
        val semaforo: String? = null,
        /** Por cuánto se pasa, ya con moneda (con OVER). */
        val exceso: String? = null,
        /** Su presupuesto, ya con moneda. */
        val presupuesto: String? = null,
        /** Lo de la propuesta (etiqueta, valor); las etiquetas que se repiten van juntas. */
        val detalles: List<Pair<String, String>> = emptyList(),
        /** Lo que se anotó en la conversación (medidas, uso, lo que pidió). */
        val notas: List<Pair<String, String>> = emptyList(),
        /** Las marcas que dibujó sobre la imagen («Arriba al centro: la cubierta en madera»). */
        val marcas: List<String> = emptyList(),
        /** Las demás opciones que armó («A · Dos aguas, teja — Q 16,400»). */
        val otras: List<String> = emptyList(),
        /** La referencia corta del diseño (la misma del mensaje). */
        val referencia: String? = null,
    )

    private data class Textos(
        val descripcion: (String?) -> String,
        val nota: String,
        val verCompleta: String,
        val firma: String,
        val noDisponible: String,
        val noDisponibleDetalle: String,
        val porConfirmar: String,
        val opcion: String,
        val presupuesto: String,
        val encaja: String,
        val justo: String,
        val sePasa: String,
        val detalle: String,
        val notas: String,
        val marcas: String,
        val otras: String,
        val referencia: String,
        val foto: String,
        val fotoNota: String,
        val fotoCatalogo: String,
        val fotoCatalogoNota: String,
        val verFoto: String,
    )

    private val ES = Textos(
        descripcion = { sitio -> "Diseño armado en el planificador" + (sitio?.let { " de $it" } ?: "") + "." },
        nota = "Imagen ilustrativa. Los precios son estimados del planificador; un asesor confirma la cotización final.",
        verCompleta = "Ver la imagen en tamaño completo",
        firma = "Con tecnología de Corvex",
        noDisponible = "Este diseño ya no está disponible",
        noDisponibleDetalle = "Los diseños del planificador se guardan unos días. Pide al cliente que lo arme de nuevo o que te comparta otro.",
        porConfirmar = "Precio por confirmar",
        opcion = "Opción",
        presupuesto = "Presupuesto del cliente",
        encaja = "Encaja en su presupuesto",
        justo = "Justo en su presupuesto",
        sePasa = "Se pasa de su presupuesto por {x}",
        detalle = "Detalle de la propuesta",
        notas = "Notas de la conversación",
        marcas = "Marcas del cliente sobre la imagen",
        otras = "Otras opciones que vio",
        referencia = "Ref.",
        foto = "Foto del espacio del cliente",
        fotoNota = "El render se hizo sobre esta foto que subió el cliente.",
        fotoCatalogo = "Foto del catálogo que eligió",
        fotoCatalogoNota = "El render parte de esta foto del producto: lo demás es lo que el cliente pidió cambiar.",
        verFoto = "Ver la foto en tamaño completo",
    )

    private val EN = Textos(
        descripcion = { sitio -> "Design put together in the " + (sitio?.let { "$it " } ?: "") + "planner." },
        nota = "Illustrative image. Prices are estimates from the planner; an advisor confirms the final quote.",
        verCompleta = "See the full-size image",
        firma = "Powered by Corvex",
        noDisponible = "This design is no longer available",
        noDisponibleDetalle = "Planner designs are kept for a few days. Ask the customer to put it together again or share another one.",
        porConfirmar = "Price to be confirmed",
        opcion = "Option",
        presupuesto = "Customer's budget",
        encaja = "Fits their budget",
        justo = "Right at their budget",
        sePasa = "Over their budget by {x}",
        detalle = "Proposal details",
        notas = "Conversation notes",
        marcas = "Customer's marks on the image",
        otras = "Other options they looked at",
        referencia = "Ref.",
        foto = "Customer's photo of the space",
        fotoNota = "The render was made on this photo the customer uploaded.",
        fotoCatalogo = "Catalog photo they chose",
        fotoCatalogoNota = "The render starts from this product photo; the rest is what the customer asked to change.",
        verFoto = "See the full-size photo",
    )

    private fun textos(lang: String) = if (lang == "en") EN else ES

    fun porConfirmar(lang: String) = textos(lang).porConfirmar

    /** «Opción B». */
    fun opcion(lang: String, letra: String) = textos(lang).opcion + " " + letra

    /** El dominio del primer origen permitido, sin «www.» ni esquema: lo que el asesor reconoce. */
    fun sitio(origenes: List<String>): String? =
        origenes.asSequence()
            .mapNotNull { runCatching { java.net.URI(it.trim()).host }.getOrNull() }
            .firstOrNull { it.isNotBlank() && it != "localhost" && !it.startsWith("127.") }
            ?.removePrefix("www.")

    /** «uso_del_espacio» → «Uso del espacio»: la clave de una nota, para leerla. */
    fun etiqueta(clave: String): String =
        clave.replace('_', ' ').trim().replaceFirstChar { it.uppercase() }

    /**
     * La página. `url` es su propia dirección absoluta, `miniatura` la imagen
     * liviana de la vista previa, `original` el render en tamaño completo y
     * `foto` la foto de la que salió: la de su espacio o, con `delCatalogo`, la
     * del producto (null si salió sin foto).
     */
    fun pagina(
        d: Datos,
        url: String,
        miniatura: String,
        original: String,
        firmaUrl: String? = null,
        foto: String? = null,
        delCatalogo: Boolean = false,
    ): String {
        val t = textos(d.lang)
        // Breve: WhatsApp la corta a dos líneas. El detalle está en la página.
        val descripcion = listOfNotNull(d.letra?.let { opcion(d.lang, it) }, d.precio).joinToString(" · ")
            .let { if (it.isEmpty()) "" else "$it. " } + t.descripcion(d.sitio)
        val titulo = d.titulo + (d.sitio?.let { " · $it" } ?: "")
        val acento = acento(d.acento)
        return buildString {
            append("<!doctype html><html lang=\"").append(if (d.lang == "en") "en" else "es").append("\"><head><meta charset=\"utf-8\">")
            append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
            append("<title>").append(e(titulo)).append("</title>")
            append("<meta name=\"robots\" content=\"noindex,nofollow\">")
            append("<meta name=\"description\" content=\"").append(e(descripcion)).append("\">")
            append("<meta property=\"og:type\" content=\"website\">")
            d.sitio?.let { append("<meta property=\"og:site_name\" content=\"").append(e(it)).append("\">") }
            append("<meta property=\"og:title\" content=\"").append(e(d.titulo)).append("\">")
            append("<meta property=\"og:description\" content=\"").append(e(descripcion)).append("\">")
            append("<meta property=\"og:url\" content=\"").append(e(url)).append("\">")
            append("<meta property=\"og:image\" content=\"").append(e(miniatura)).append("\">")
            append("<meta property=\"og:image:secure_url\" content=\"").append(e(miniatura)).append("\">")
            append("<meta property=\"og:image:type\" content=\"image/jpeg\">")
            append("<meta property=\"og:image:alt\" content=\"").append(e(d.titulo)).append("\">")
            append("<meta name=\"twitter:card\" content=\"summary_large_image\">")
            append("<style>").append(estilos(acento)).append("</style></head><body><main>")
            append("<a class=\"img\" href=\"").append(e(original)).append("\" target=\"_blank\" rel=\"noopener\">")
            append("<img src=\"").append(e(miniatura)).append("\" alt=\"").append(e(d.titulo)).append("\"></a>")

            append("<section class=\"cab\">")
            d.sitio?.let { append("<p class=\"sitio\">").append(e(it)).append("</p>") }
            append("<h1>").append(e(d.titulo)).append("</h1>")
            d.opcion?.let { append("<p class=\"op\">").append(e(it)).append("</p>") }
            val chip = semaforo(d, t)
            if (d.precio != null || chip != null) {
                append("<div class=\"precio\">")
                d.precio?.let { append("<span class=\"monto\">").append(e(it)).append("</span>") }
                chip?.let { (clase, texto) -> append("<span class=\"chip ").append(clase).append("\">").append(e(texto)).append("</span>") }
                append("</div>")
            }
            d.presupuesto?.let { append("<p class=\"presu\">").append(e(t.presupuesto)).append(": <b>").append(e(it)).append("</b></p>") }
            append("</section>")

            // El antes: la foto que subió o la del catálogo, para compararla con el render.
            foto?.let { f ->
                val nombre = if (delCatalogo) t.fotoCatalogo else t.foto
                append("<section class=\"foto\"><a href=\"").append(e(f)).append("\" target=\"_blank\" rel=\"noopener\">")
                append("<img src=\"").append(e(f)).append("\" alt=\"").append(e(nombre)).append("\" loading=\"lazy\"></a>")
                append("<div><h2>").append(e(nombre)).append("</h2><p>").append(e(if (delCatalogo) t.fotoCatalogoNota else t.fotoNota)).append("</p>")
                append("<a class=\"full\" href=\"").append(e(f)).append("\" target=\"_blank\" rel=\"noopener\">").append(e(t.verFoto)).append("</a></div></section>")
            }

            val bloques = buildList {
                if (d.detalles.isNotEmpty()) add(t.detalle to lista(d.detalles))
                if (d.notas.isNotEmpty()) add(t.notas to lista(d.notas))
                if (d.marcas.isNotEmpty()) add(t.marcas to d.marcas.joinToString("", "<ol>", "</ol>") { "<li>" + e(it) + "</li>" })
                if (d.otras.isNotEmpty()) add(t.otras to d.otras.joinToString("", "<ul>", "</ul>") { "<li>" + e(it) + "</li>" })
            }
            if (bloques.isNotEmpty()) {
                append("<section class=\"info\">")
                bloques.forEach { (tit, html) -> append("<div class=\"bloque\"><h2>").append(e(tit)).append("</h2>").append(html).append("</div>") }
                append("</section>")
            }

            append("<section class=\"pie\"><p class=\"nota\">").append(e(t.nota)).append("</p><p class=\"acciones\">")
            append("<a class=\"full\" href=\"").append(e(original)).append("\" target=\"_blank\" rel=\"noopener\">").append(e(t.verCompleta)).append("</a>")
            d.referencia?.let { append("<span class=\"ref\">").append(e(t.referencia)).append(" ").append(e(it)).append("</span>") }
            append("</p></section></main>")
            append("<footer>").append(firma(t.firma, firmaUrl)).append("</footer></body></html>")
        }
    }

    /** «Encaja en su presupuesto» y su clase; null sin semáforo. */
    private fun semaforo(d: Datos, t: Textos): Pair<String, String>? = when (d.semaforo) {
        PlannerBudget.FITS -> "ok" to t.encaja
        PlannerBudget.TIGHT -> "justo" to t.justo
        PlannerBudget.OVER -> "pasa" to t.sePasa.replace("{x}", d.exceso.orEmpty()).trim()
        else -> null
    }

    /** Etiqueta y valor; las que se repiten seguidas («Cambio pedido») van juntas, una por renglón. */
    private fun lista(filas: List<Pair<String, String>>): String {
        val grupos = mutableListOf<Pair<String, MutableList<String>>>()
        filas.forEach { (etiqueta, valor) ->
            val ultimo = grupos.lastOrNull()
            if (ultimo != null && ultimo.first == etiqueta) ultimo.second += valor else grupos += etiqueta to mutableListOf(valor)
        }
        return buildString {
            append("<dl>")
            grupos.forEach { (etiqueta, valores) ->
                append("<dt>").append(e(etiqueta)).append("</dt><dd>")
                if (valores.size == 1) append(e(valores[0])) else valores.joinTo(this, "", "<ul>", "</ul>") { "<li>" + e(it) + "</li>" }
                append("</dd>")
            }
            append("</dl>")
        }
    }

    /** Venció o no existe: lo dice, sin vista previa. */
    fun noDisponible(lang: String, firmaUrl: String? = null): String {
        val t = textos(lang)
        return "<!doctype html><html lang=\"" + (if (lang == "en") "en" else "es") + "\"><head><meta charset=\"utf-8\">" +
            "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><meta name=\"robots\" content=\"noindex,nofollow\">" +
            "<title>" + e(t.noDisponible) + "</title><style>" + estilos(acento(null)) + "</style></head><body><main class=\"vacio\"><section class=\"cab\">" +
            "<h1>" + e(t.noDisponible) + "</h1><p class=\"nota\">" + e(t.noDisponibleDetalle) + "</p></section></main>" +
            "<footer>" + firma(t.firma, firmaUrl) + "</footer></body></html>"
    }

    private fun firma(texto: String, url: String?): String =
        url?.let { "<a href=\"" + e(it) + "\" target=\"_blank\" rel=\"noopener\">" + e(texto) + "</a>" } ?: e(texto)

    /** Solo un color hexadecimal: va dentro del CSS. */
    private fun acento(c: String?): String = c?.trim()?.takeIf { COLOR.matches(it) } ?: "#8B6549"

    private fun estilos(acento: String) =
        "*{box-sizing:border-box}body{margin:0;background:#f4f1ec;color:#1f1b17;font-family:system-ui,-apple-system,'Segoe UI',Roboto,sans-serif;" +
            "line-height:1.45;min-height:100vh;display:flex;flex-direction:column;align-items:center;padding:24px 16px}" +
            "main{width:100%;max-width:880px;background:#fff;border-radius:18px;overflow:hidden;box-shadow:0 10px 30px rgba(31,27,23,.10)}" +
            "main.vacio{max-width:520px;margin-top:12vh}" +
            ".img{display:block;background:#e9e3da}.img img{display:block;width:100%;height:auto;max-height:72vh;object-fit:contain}" +
            "section{padding:20px 24px}.cab{padding-bottom:18px}" +
            ".sitio{margin:0 0 4px;color:$acento;font-size:.8rem;font-weight:600;letter-spacing:.06em;text-transform:uppercase}" +
            "h1{margin:0 0 6px;font-size:1.45rem;line-height:1.2}.op{margin:0;color:#5c544b}" +
            ".precio{display:flex;flex-wrap:wrap;align-items:center;gap:8px 12px;margin-top:12px}" +
            ".monto{font-size:1.15rem;font-weight:700;color:$acento}" +
            ".chip{border-radius:999px;padding:3px 10px;font-size:.8rem;font-weight:600}" +
            ".chip.ok{background:#e3f1e5;color:#1e6b34}.chip.justo{background:#fbf0d9;color:#7a5203}.chip.pasa{background:#fce4e2;color:#b3261e}" +
            ".presu{margin:8px 0 0;color:#5c544b;font-size:.92rem}.presu b{color:#1f1b17}" +
            ".info{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:22px 36px;border-top:1px solid #eee7de;padding-top:22px}" +
            ".foto{display:flex;align-items:center;gap:18px;border-top:1px solid #eee7de;padding-top:18px;padding-bottom:18px}" +
            ".foto>a{flex:none;display:block;width:200px;border-radius:12px;overflow:hidden;background:#e9e3da}" +
            ".foto img{display:block;width:100%;height:150px;object-fit:cover}" +
            ".foto p{margin:0 0 8px;color:#4a433c;font-size:.92rem}" +
            ".bloque h2,.foto h2{margin:0 0 8px;color:#8a7f75;font-size:.74rem;font-weight:700;letter-spacing:.07em;text-transform:uppercase}" +
            "dl{margin:0}dt{font-size:.88rem;font-weight:600;color:#1f1b17}dd{margin:2px 0 12px;color:#4a433c;font-size:.92rem}" +
            "dd:last-child{margin-bottom:0}ul,ol{margin:0;padding-left:18px;color:#4a433c;font-size:.92rem}li+li{margin-top:4px}" +
            ".pie{border-top:1px solid #eee7de;padding-top:16px;padding-bottom:22px}" +
            ".nota{margin:0;color:#7a7168;font-size:.85rem}" +
            ".acciones{display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:8px 16px;margin:12px 0 0}" +
            ".full{color:$acento;font-size:.9rem;font-weight:600;text-decoration:none}.full:hover{text-decoration:underline}" +
            ".ref{color:#7a7168;font-size:.85rem;font-weight:600;letter-spacing:.03em}" +
            "footer{margin-top:18px;color:#9a9087;font-size:.78rem}footer a{color:inherit}" +
            "@media (max-width:640px){body{padding:12px 10px}section{padding:16px 18px}.info{grid-template-columns:1fr;gap:18px}" +
            ".foto{flex-direction:column;align-items:stretch;gap:12px}.foto>a{width:100%}.foto img{height:auto;max-height:50vh;object-fit:contain}" +
            "h1{font-size:1.3rem}}"

    private fun e(s: String) = buildString(s.length) {
        for (c in s) when (c) {
            '&' -> append("&amp;"); '<' -> append("&lt;"); '>' -> append("&gt;")
            '"' -> append("&quot;"); '\'' -> append("&#39;"); else -> append(c)
        }
    }

    private val COLOR = Regex("^#[0-9A-Fa-f]{3,8}$")
}

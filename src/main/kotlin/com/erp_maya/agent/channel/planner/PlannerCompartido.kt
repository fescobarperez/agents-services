package com.erp_maya.agent.channel.planner

/**
 * La página del enlace corto que va en el WhatsApp al asesor
 * (`/v1/planner/d/{codigo}`). WhatsApp no admite texto con hipervínculo:
 * muestra la dirección tal cual, así que va corta, y esta página lleva las
 * etiquetas Open Graph con las que WhatsApp arma la vista previa (miniatura
 * del render, título y descripción). Quien la abre ve el render y lo justo
 * para ubicarlo; nada de notas ni presupuesto. Sin IO.
 */
object PlannerCompartido {

    /** Lo que muestra la página. */
    data class Datos(
        /** El producto o tipo («Cocina Contemporánea en Madera»); si no se sabe, el título de la opción. */
        val titulo: String,
        /** «B · Cocina en madera con ventanal e isla al centro»; null si la opción ya no existe. */
        val opcion: String?,
        /** «Q 17,024» o «Precio por confirmar»; null si la opción ya no existe. */
        val precio: String?,
        /** El dominio de la empresa («maderavivagt.com»), para la vista previa. */
        val sitio: String?,
        val acento: String?,
        val lang: String,
    )

    private data class Textos(
        val descripcion: (String?) -> String,
        val nota: String,
        val verCompleta: String,
        val firma: String,
        val noDisponible: String,
        val noDisponibleDetalle: String,
        val porConfirmar: String,
    )

    private val ES = Textos(
        descripcion = { sitio -> "Diseño armado en el planificador" + (sitio?.let { " de $it" } ?: "") + "." },
        nota = "Imagen ilustrativa. Los precios son estimados del planificador; un asesor confirma la cotización final.",
        verCompleta = "Ver la imagen en tamaño completo",
        firma = "Con tecnología de Corvex",
        noDisponible = "Este diseño ya no está disponible",
        noDisponibleDetalle = "Los diseños del planificador se guardan unos días. Pide al cliente que lo arme de nuevo o que te comparta otro.",
        porConfirmar = "Precio por confirmar",
    )

    private val EN = Textos(
        descripcion = { sitio -> "Design put together in the " + (sitio?.let { "$it " } ?: "") + "planner." },
        nota = "Illustrative image. Prices are estimates from the planner; an advisor confirms the final quote.",
        verCompleta = "See the full-size image",
        firma = "Powered by Corvex",
        noDisponible = "This design is no longer available",
        noDisponibleDetalle = "Planner designs are kept for a few days. Ask the customer to put it together again or share another one.",
        porConfirmar = "Price to be confirmed",
    )

    private fun textos(lang: String) = if (lang == "en") EN else ES

    fun porConfirmar(lang: String) = textos(lang).porConfirmar

    /** «Opción B», cuando no se sabe el nombre del producto. */
    fun opcion(lang: String, letra: String) = (if (lang == "en") "Option " else "Opción ") + letra

    /** El dominio del primer origen permitido, sin «www.» ni esquema: lo que el asesor reconoce. */
    fun sitio(origenes: List<String>): String? =
        origenes.asSequence()
            .mapNotNull { runCatching { java.net.URI(it.trim()).host }.getOrNull() }
            .firstOrNull { it.isNotBlank() && it != "localhost" && !it.startsWith("127.") }
            ?.removePrefix("www.")

    /**
     * La página. `url` es su propia dirección absoluta, `miniatura` la imagen
     * liviana de la vista previa y `original` el render en tamaño completo.
     */
    fun pagina(d: Datos, url: String, miniatura: String, original: String, firmaUrl: String? = null): String {
        val t = textos(d.lang)
        val descripcion = listOfNotNull(d.opcion, d.precio).joinToString(" · ").let { if (it.isEmpty()) "" else "$it. " } + t.descripcion(d.sitio)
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
            append("<section>")
            d.sitio?.let { append("<p class=\"sitio\">").append(e(it)).append("</p>") }
            append("<h1>").append(e(d.titulo)).append("</h1>")
            d.opcion?.let { append("<p class=\"op\">").append(e(it)).append("</p>") }
            d.precio?.let { append("<p class=\"precio\">").append(e(it)).append("</p>") }
            append("<p class=\"nota\">").append(e(t.nota)).append("</p>")
            append("<a class=\"full\" href=\"").append(e(original)).append("\" target=\"_blank\" rel=\"noopener\">").append(e(t.verCompleta)).append("</a>")
            append("</section></main>")
            append("<footer>").append(firma(t.firma, firmaUrl)).append("</footer></body></html>")
        }
    }

    /** Venció o no existe: lo dice, sin vista previa. */
    fun noDisponible(lang: String, firmaUrl: String? = null): String {
        val t = textos(lang)
        return "<!doctype html><html lang=\"" + (if (lang == "en") "en" else "es") + "\"><head><meta charset=\"utf-8\">" +
            "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><meta name=\"robots\" content=\"noindex,nofollow\">" +
            "<title>" + e(t.noDisponible) + "</title><style>" + estilos(acento(null)) + "</style></head><body><main class=\"vacio\"><section>" +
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
            "section{padding:20px 24px 24px}.sitio{margin:0 0 4px;color:$acento;font-size:.8rem;font-weight:600;letter-spacing:.06em;text-transform:uppercase}" +
            "h1{margin:0 0 6px;font-size:1.45rem;line-height:1.2}.op{margin:0;color:#5c544b}" +
            ".precio{margin:10px 0 0;font-size:1.15rem;font-weight:700;color:$acento}" +
            ".nota{margin:14px 0 0;color:#7a7168;font-size:.85rem}" +
            ".full{display:inline-block;margin-top:14px;color:$acento;font-size:.9rem;font-weight:600;text-decoration:none}" +
            ".full:hover{text-decoration:underline}" +
            "footer{margin-top:18px;color:#9a9087;font-size:.78rem}footer a{color:inherit}"

    private fun e(s: String) = buildString(s.length) {
        for (c in s) when (c) {
            '&' -> append("&amp;"); '<' -> append("&lt;"); '>' -> append("&gt;")
            '"' -> append("&quot;"); '\'' -> append("&#39;"); else -> append(c)
        }
    }

    private val COLOR = Regex("^#[0-9A-Fa-f]{3,8}$")
}

package com.erp_maya.agent.channel.web

import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpResponse
import io.micronaut.http.HttpStatus
import io.micronaut.http.MutableHttpResponse
import org.slf4j.Logger
import java.security.MessageDigest

/**
 * Lo comun de las entradas publicas del navegador (chat web y planificador):
 * CORS a mano, la IP del visitante y la traduccion de errores.
 *
 * Sin api-key: lo que protege es el `Origin` (ya validado por el servicio
 * antes de responder) y los limites. Los widgets mandan el JSON como
 * `text/plain` para que el navegador no haga preflight.
 */
object WebHttp {

    /**
     * Corre `accion` y responde 200 con su resultado; un [WebException] sale
     * con su estado y codigo, y cualquier otra falla como 500 sin detalles.
     */
    fun responder(origin: String?, log: Logger, contexto: String, accion: () -> Any): MutableHttpResponse<Any> = try {
        cors(HttpResponse.ok<Any>(accion()), origin)
    } catch (e: WebException) {
        val r = HttpResponse.status<Any>(HttpStatus.valueOf(e.status)).body<Any>(WebError(e.code, e.message))
        e.retryAfter?.let { r.header("Retry-After", it.toString()) }
        cors(r, origin)
    } catch (e: Exception) {
        log.error("fallo {}", contexto, e)
        cors(
            HttpResponse.serverError<Any>().body<Any>(WebError("ERROR", "No pude responder. Intenta de nuevo en un momento.")),
            origin,
        )
    }

    /**
     * Se refleja el origen tal cual: si no estaba permitido, el servicio ya
     * respondio 403 y el navegador igual vera el error (no hay datos que filtrar).
     */
    fun <T : Any> cors(r: MutableHttpResponse<T>, origin: String?): MutableHttpResponse<T> {
        if (!origin.isNullOrBlank()) r.header("Access-Control-Allow-Origin", origin)
        r.header("Vary", "Origin")
        return r
    }

    /** Respuesta al OPTIONS de un POST (solo llega si alguien manda `application/json`). */
    fun preflight(origin: String?): MutableHttpResponse<Any> =
        cors(HttpResponse.noContent<Any>(), origin)
            .header("Access-Control-Allow-Methods", "POST, OPTIONS")
            .header("Access-Control-Allow-Headers", "Content-Type")
            .header("Access-Control-Max-Age", "600")

    /** La IP del visitante: detras del proxy viene en X-Forwarded-For. */
    fun ip(request: HttpRequest<*>, confiarProxy: Boolean): String {
        if (confiarProxy) {
            request.headers.get("X-Forwarded-For")?.split(',')?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        return request.remoteAddress.address?.hostAddress ?: "desconocida"
    }
}

/**
 * El script de un widget: un archivo del jar que se lee una vez al arrancar
 * (reiniciar tras cambiarlo). El navegador lo guarda, pero en cada carga
 * pregunta si cambio (`no-cache` y la huella del contenido): si es el mismo,
 * 304 sin volver a bajarlo; tras un despliegue, la version nueva sale ya, no
 * cuando venza la copia guardada.
 */
class WebScript(ruta: String) {
    private val bytes: ByteArray = WebScript::class.java.getResourceAsStream(ruta)?.use { it.readBytes() } ?: ByteArray(0)

    // Debil (W/): un proxy que comprime la respuesta no la cambia ni la quita.
    private val huella = "\"" + MessageDigest.getInstance("SHA-256").digest(bytes).take(12).joinToString("") { "%02x".format(it) } + "\""

    /** `siNoEs`: el `If-None-Match` del navegador, con la huella de la copia que guarda (o varias). */
    fun responder(siNoEs: String?): HttpResponse<ByteArray> {
        val laTiene = siNoEs?.split(',')?.any { it.trim().removePrefix("W/") == huella } == true
        val r = if (laTiene) HttpResponse.notModified<ByteArray>()
        else HttpResponse.ok(bytes).contentType("application/javascript; charset=utf-8")
        return r.header("Cache-Control", "no-cache")
            .header("ETag", "W/$huella")
            .header("Access-Control-Allow-Origin", "*")
    }
}

/**
 * La firma «Con tecnología de Corvex» de los widgets (chat y planificador):
 * enlaza a `web.powered-by-url` si es https; si no, queda como texto.
 */
object WebFirma {
    fun enlace(url: String?): String? = url?.trim()?.takeIf { it.startsWith("https://") && it.length <= 200 && it.none(Char::isWhitespace) }
}

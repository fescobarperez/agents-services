package com.erp_maya.agent.render

import com.erp_maya.agent.channel.planner.PlannerSessionRepository
import com.erp_maya.agent.channel.web.WebChatService
import com.erp_maya.agent.channel.web.WebMediaRepository
import com.erp_maya.agent.channel.whatsapp.client.MediaNoDisponibleException
import com.erp_maya.agent.channel.whatsapp.client.MediaDemasiadoGrandeException
import com.erp_maya.agent.channel.whatsapp.client.WhatsAppCloudClient
import com.erp_maya.agent.channel.whatsapp.service.WhatsAppOutbound
import com.erp_maya.agent.context.domain.ModelRef
import com.erp_maya.agent.conversation.service.ConversationService
import com.erp_maya.agent.model.service.ModelRouter
import com.erp_maya.agent.vision.service.ImagenNoSoportadaException
import com.erp_maya.agent.vision.service.ImagenService
import io.micronaut.context.annotation.Value
import io.micronaut.scheduling.annotation.Scheduled
import jakarta.inject.Singleton
import org.slf4j.LoggerFactory
import java.net.InetAddress
import java.util.UUID

/**
 * Genera los renders encolados y los envia por WhatsApp o al chat web.
 *
 * Corre aparte del consumidor de mensajes: un render tarda 10-30 s y, dentro
 * del turno, dejaria esperando a los demas clientes. Por cada trabajo: baja
 * la foto base de Meta, la edita con el modelo de imagenes, sube el resultado
 * a Meta y lo envia con un pie. Nada se escribe a disco ni a la base salvo
 * las referencias (media id, wamid) y el costo.
 */
@Singleton
open class RenderJobConsumer(
    private val trabajos: RenderJobRepository,
    private val whatsapp: WhatsAppCloudClient,
    private val imagenes: ImagenService,
    private val router: ModelRouter,
    private val conversaciones: ConversationService,
    /** Los renders del chat web: foto base y resultado viven aqui, no en Meta. */
    private val web: WebMediaRepository,
    /** Los renders del planificador: quedan en su opcion, no en una bandeja. */
    private val planificador: PlannerSessionRepository,
    @param:Value("\${renders.consumer.enabled:true}") private val habilitado: Boolean,
    @param:Value("\${renders.timeout-ms:120000}") private val timeoutMs: Int,
) {

    private val worker = "${runCatching { InetAddress.getLocalHost().hostName }.getOrDefault("agents")}-render-" +
        UUID.randomUUID().toString().take(8)

    @Scheduled(fixedDelay = "\${renders.consumer.interval:2s}", initialDelay = "\${renders.consumer.initial-delay:15s}")
    open fun alTick() {
        if (!habilitado) return
        try {
            procesar()
        } catch (e: Exception) {
            log.error("fallo el ciclo de renders", e)
        }
    }

    /** Un ciclo: reclama y atiende. Devuelve cuantos trabajos tomo. */
    open fun procesar(): Int {
        val lote = trabajos.reclamar(worker, LOTE)
        lote.forEach { atender(it) }
        return lote.size
    }

    private fun atender(job: RenderJob) {
        destinoPlanificador(job)?.let { atenderPlanificador(job, it); return }
        val modelo = trabajos.modelo(job.modelId)
        if (modelo == null) {
            terminarConAviso(job, "el modelo de imagenes ${job.modelId} ya no esta activo", MENSAJE_FALLO)
            return
        }
        try {
            val destino = destinoWeb(job)
            val base = if (destino != null) {
                web.leer(job.baseMediaId)?.bytes ?: throw MediaNoDisponibleException(job.baseMediaId, "vencida en el chat web")
            } else {
                whatsapp.descargarMedia(job.baseMediaId, ImagenService.MAX_BYTES).bytes
            }
            val foto = imagenes.preparar(base)
            val ref = ModelRef(modelo.id, modelo.providerCode, modelo.modelName, 0, supportsTools = false, supportsCache = false)
            val render = router.editImage(ref, job.prompt, foto, timeoutMs)
            val pie = pie(job)
            val (mediaId, wamid) = if (destino != null) {
                // Web: se guarda y queda en la bandeja de la sesion; el widget la recoge.
                val id = web.guardar(destino.first, destino.second, WebChatService.KIND_IMAGEN, render.mimeType, "render-${job.id}.png", render.bytes)
                web.entregar(destino.first, destino.second, WebChatService.KIND_IMAGEN, pie, id)
                id to "web:$id"
            } else {
                val id = whatsapp.subirMedia(job.accountRef, render.bytes, render.mimeType, "render-${job.id}.png")
                id to whatsapp.send(job.accountRef, job.recipient, WhatsAppOutbound.Image(id, pie))
            }
            // Queda en el hilo para que el modelo sepa que el cliente ya la vio.
            conversaciones.registrarAviso(job.conversationId, wamid, "[Render ${job.renderNumber} de ${job.renderMax} enviado al cliente] $pie")
            trabajos.terminar(job.id, mediaId, wamid, modelo.imageCost)
            log.info("render {} enviado (conversacion {}, {} de {})", job.id, job.conversationId, job.renderNumber, job.renderMax)
        } catch (e: MediaDemasiadoGrandeException) {
            terminarConAviso(job, e.message ?: "foto demasiado grande", MENSAJE_FOTO)
        } catch (e: ImagenNoSoportadaException) {
            terminarConAviso(job, e.message ?: "foto no soportada", MENSAJE_FOTO)
        } catch (e: MediaNoDisponibleException) {
            // La foto ya no esta en Meta: reintentar no la trae de vuelta.
            terminarConAviso(job, e.message ?: "foto no disponible", MENSAJE_FOTO)
        } catch (e: Exception) {
            val detalle = "${e.javaClass.simpleName}: ${e.message.orEmpty()}"
            if (job.attempts < MAX_INTENTOS) {
                log.warn("render {} fallo (intento {}): {}; se reintenta", job.id, job.attempts, detalle)
                trabajos.reintentar(job.id, ESPERA_SEGUNDOS * job.attempts, detalle)
            } else {
                terminarConAviso(job, detalle, MENSAJE_FALLO)
            }
        }
    }

    /** Lo da por perdido y se lo dice al cliente, para que no se quede esperando. */
    private fun terminarConAviso(job: RenderJob, error: String, mensaje: String) {
        log.warn("render {} perdido: {}", job.id, error)
        trabajos.fallar(job.id, error)
        runCatching {
            val destino = destinoWeb(job)
            val wamid = if (destino != null) {
                "web:aviso:" + web.entregar(destino.first, destino.second, WebChatService.KIND_TEXTO, mensaje, null)
            } else {
                whatsapp.send(job.accountRef, job.recipient, WhatsAppOutbound.Text(mensaje))
            }
            conversaciones.registrarAviso(job.conversationId, wamid, "[Render ${job.renderNumber} no se pudo generar] $mensaje")
        }.onFailure { log.warn("no se pudo avisar del render {} perdido: {}", job.id, it.message) }
    }

    /**
     * Render del planificador: sobre la imagen de la que parte (la foto de su
     * espacio, la del catalogo o su ultimo render), con la imagen marcada y el
     * diseño de referencia si los lleva; sin imagen, se genera desde cero.
     * Queda en web_media y en su opcion (el widget la ve al
     * consultar el estado). Fallido, no cuenta contra el tope del diseño.
     */
    private fun atenderPlanificador(job: RenderJob, destino: Pair<String, String>) {
        val modelo = trabajos.modelo(job.modelId)
            ?: return perderPlanificador(job, "el modelo de imagenes ${job.modelId} ya no esta activo")
        try {
            val ref = ModelRef(modelo.id, modelo.providerCode, modelo.modelName, 0, supportsTools = false, supportsCache = false)
            val render = if (job.baseMediaId.isBlank()) {
                router.generateImage(ref, job.prompt, timeoutMs)
            } else {
                val base = web.leer(job.baseMediaId)?.bytes ?: throw MediaNoDisponibleException(job.baseMediaId, "vencida en el planificador")
                // Con marcas: la imagen limpia (la que se edita) y la misma con las marcas del visitante.
                val marcada = job.marksMediaId?.let { id ->
                    web.leer(id)?.bytes ?: throw MediaNoDisponibleException(id, "marcas vencidas en el planificador")
                }
                // El diseño que eligio, para ponerlo en la foto de su espacio.
                val diseno = job.referenceMediaId?.let { id ->
                    web.leer(id)?.bytes ?: throw MediaNoDisponibleException(id, "diseño de referencia vencido en el planificador")
                }
                router.editImages(ref, job.prompt, listOfNotNull(base, marcada, diseno).map(imagenes::preparar), timeoutMs)
            }
            val id = web.guardar(destino.first, destino.second, WebChatService.KIND_IMAGEN, render.mimeType, "render-${job.id}.png", render.bytes)
            planificador.renderListo(job.id, id)
            // Queda en el hilo para que el agente sepa que el visitante ya lo ve.
            conversaciones.registrarAviso(job.conversationId, "planner:render:${job.id}", "[Render ${job.renderNumber} de ${job.renderMax} listo en el planificador]")
            trabajos.terminar(job.id, id, "planner:$id", modelo.imageCost)
            log.info("render {} del planificador listo (conversacion {}, {} de {})", job.id, job.conversationId, job.renderNumber, job.renderMax)
        } catch (e: MediaNoDisponibleException) {
            perderPlanificador(job, e.message ?: "foto no disponible")
        } catch (e: ImagenNoSoportadaException) {
            perderPlanificador(job, e.message ?: "foto no soportada")
        } catch (e: Exception) {
            val detalle = "${e.javaClass.simpleName}: ${e.message.orEmpty()}"
            if (job.attempts < MAX_INTENTOS) {
                log.warn("render {} del planificador fallo (intento {}): {}; se reintenta", job.id, job.attempts, detalle)
                trabajos.reintentar(job.id, ESPERA_SEGUNDOS * job.attempts, detalle)
            } else {
                perderPlanificador(job, detalle)
            }
        }
    }

    private fun perderPlanificador(job: RenderJob, error: String) {
        log.warn("render {} del planificador perdido: {}", job.id, error)
        trabajos.fallar(job.id, error)
        runCatching { planificador.renderFallido(job.id) }
            .onFailure { log.warn("no se pudo marcar el render {} como fallido: {}", job.id, it.message) }
        // En el hilo, para que el agente sepa que no llego (y que no conto contra el tope).
        runCatching {
            conversaciones.registrarAviso(job.conversationId, "planner:render-fallido:${job.id}", "[Render ${job.renderNumber} no se pudo generar en el planificador; no cuenta contra el tope]")
        }.onFailure { log.warn("no se pudo avisar del render {} perdido: {}", job.id, it.message) }
    }

    /** Llave del planificador y su sesion si el render es del planificador; null si no. */
    private fun destinoPlanificador(job: RenderJob): Pair<String, String>? {
        if (!job.accountRef.startsWith(PLANIFICADOR)) return null
        val sesion = web.sesionDe(job.conversationId) ?: error("la conversacion ${job.conversationId} no tiene sesion del planificador")
        return job.accountRef.removePrefix(PLANIFICADOR) to sesion
    }

    /** Llave del widget y sesion si el render es del chat web; null si es de WhatsApp. */
    private fun destinoWeb(job: RenderJob): Pair<String, String>? {
        if (!job.accountRef.startsWith(WEB)) return null
        val sesion = web.sesionDe(job.conversationId) ?: error("la conversacion ${job.conversationId} no tiene sesion web")
        return job.accountRef.removePrefix(WEB) to sesion
    }

    companion object {
        private const val WEB = "web:"
        private const val PLANIFICADOR = "planner:"
        private val log = LoggerFactory.getLogger(RenderJobConsumer::class.java)

        private const val LOTE = 2
        private const val MAX_INTENTOS = 2
        private const val ESPERA_SEGUNDOS = 20

        const val MENSAJE_FALLO =
            "No pude generar la imagen en este momento. Si quieres lo intento de nuevo, o un asesor te comparte fotos de trabajos similares."
        const val MENSAJE_FOTO =
            "No pude abrir la foto para hacer la imagen. ¿Me la mandas de nuevo?"

        /** El pie del render: siempre como ilustrativo y con cuantos quedan. */
        fun pie(job: RenderJob): String = buildString {
            append("Imagen ilustrativa (").append(job.renderNumber).append(" de ").append(job.renderMax).append("). ")
            append(
                if (job.renderNumber < job.renderMax) "¿Te gusta así o qué le cambiamos?"
                else "Es la última imagen que puedo generar; si quieres más cambios, los anotamos para tu cotización.",
            )
        }
    }
}

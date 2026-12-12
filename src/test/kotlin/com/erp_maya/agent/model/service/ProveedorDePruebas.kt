package com.erp_maya.agent.model.service

import com.erp_maya.agent.context.domain.ModelRef
import com.erp_maya.agent.model.domain.ImagenGenerada
import com.erp_maya.agent.model.domain.ImagenParaModelo
import com.erp_maya.agent.model.domain.ModelCallException
import com.erp_maya.agent.model.domain.ModelCompletion
import com.erp_maya.agent.model.domain.ModelOptions
import com.erp_maya.agent.model.domain.ModelPrompt
import com.erp_maya.agent.model.domain.ModelUsage
import com.erp_maya.agent.model.domain.ToolSchema
import io.micronaut.context.annotation.Replaces
import io.micronaut.context.annotation.Requires
import io.micronaut.context.env.Environment
import jakarta.inject.Singleton

/**
 * Sustituye a OpenAI en las pruebas.
 *
 * Existe para que la bateria no dependa de una clave, de la red ni del saldo
 * de una cuenta, y para que el texto sea determinista. Se activa solo en el
 * entorno de test: en cualquier otro, el bean real sigue siendo el de verdad.
 */
@Singleton
@Replaces(OpenAiModelProvider::class)
@Requires(env = [Environment.TEST])
class ProveedorDePruebas : ModelProvider {

    override val providerCode = "openai"

    /** Los prompts que recibio, para poder afirmar sobre como se armaron. */
    val recibidos = mutableListOf<ModelPrompt>()

    /** Los esquemas que se le declararon, para poder afirmar sobre ellos. */
    val esquemasVistos = mutableListOf<List<ToolSchema>>()

    override fun complete(
        model: ModelRef,
        prompt: ModelPrompt,
        tools: List<ToolSchema>,
        options: ModelOptions,
    ): ModelCompletion {
        recibidos += prompt
        esquemasVistos += tools
        // Guion programado por el test, si lo hay; si no, respuesta por defecto.
        guion.poll()?.let { return it }
        return ModelCompletion(
            text = "respuesta simulada de ${model.modelName}",
            usage = ModelUsage(input = 120, cached = 80, output = 20),
        )
    }

    /** Lecturas de fotos que pidio el turno: cuantas imagenes traia cada llamada. */
    val lecturasPedidas = mutableListOf<Int>()

    /** Lo que responde la lectura de fotos; por defecto, una pergola. */
    @Volatile
    var respuestaImagenes: String =
        """{"fotos":[{"relevante":true,"producto":"Pergola","descripcion":"Pergola de madera junto a la casa",""" +
            """"material":"madera","medidas_estimadas":{"alto":2.5,"ancho":3,"profundidad":4,"unidad":"m"},""" +
            """"referencia_escala":"una puerta","confianza":"media"}]}"""

    override fun completeWithImages(
        model: ModelRef,
        instrucciones: String,
        imagenes: List<ImagenParaModelo>,
        options: ModelOptions,
    ): ModelCompletion {
        lecturasPedidas += imagenes.size
        return ModelCompletion(text = respuestaImagenes, usage = ModelUsage(input = 900, cached = 0, output = 60))
    }

    /** Renders pedidos: (editada sobre una foto, instrucciones). */
    val rendersPedidos = mutableListOf<Pair<Boolean, String>>()

    /** Los bytes que devuelve el render (una imagen de verdad si la prueba la va a abrir, p. ej. para marcarla). */
    @Volatile
    var imagenRender: ByteArray = RENDER_FALSO

    /** Si no es null, el render falla con este motivo. */
    @Volatile
    var falloRender: String? = null

    override fun editImage(model: ModelRef, instrucciones: String, foto: ImagenParaModelo, timeoutMs: Int): ImagenGenerada {
        rendersPedidos += true to instrucciones
        falloRender?.let { throw ModelCallException(it) }
        return ImagenGenerada(imagenRender, "image/png")
    }

    /** Cuantas imagenes recibio cada render editado (2 = con la imagen marcada). */
    val imagenesPorRender = mutableListOf<Int>()

    override fun editImages(model: ModelRef, instrucciones: String, imagenes: List<ImagenParaModelo>, timeoutMs: Int): ImagenGenerada {
        imagenesPorRender += imagenes.size
        return editImage(model, instrucciones, imagenes.first(), timeoutMs)
    }

    override fun generateImage(model: ModelRef, instrucciones: String, timeoutMs: Int): ImagenGenerada {
        rendersPedidos += false to instrucciones
        falloRender?.let { throw ModelCallException(it) }
        return ImagenGenerada(imagenRender, "image/png")
    }

    /** Respuestas programadas, que se consumen en orden. */
    val guion: java.util.Queue<ModelCompletion> = java.util.concurrent.ConcurrentLinkedQueue()

    fun programar(vararg respuestas: ModelCompletion) {
        guion.clear()
        respuestas.forEach { guion.add(it) }
    }

    fun limpiar() {
        guion.clear()
        recibidos.clear()
        esquemasVistos.clear()
        lecturasPedidas.clear()
        rendersPedidos.clear()
        imagenesPorRender.clear()
        imagenRender = RENDER_FALSO
        falloRender = null
    }

    companion object {
        /** Los bytes del render simulado (la firma de un PNG basta: nadie lo decodifica). */
        val RENDER_FALSO = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10, 0, 0, 0, 0)
    }
}

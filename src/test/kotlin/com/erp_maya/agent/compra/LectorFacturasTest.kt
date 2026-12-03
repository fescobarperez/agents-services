package com.erp_maya.agent.compra

import com.erp_maya.agent.channel.whatsapp.client.WhatsAppDePruebas
import com.erp_maya.agent.context.domain.AgentRef
import com.erp_maya.agent.context.domain.Capabilities
import com.erp_maya.agent.context.domain.ChannelRef
import com.erp_maya.agent.context.domain.ExecutionContext
import com.erp_maya.agent.context.domain.ModelRef
import com.erp_maya.agent.context.domain.PromptRef
import com.erp_maya.agent.context.domain.TenantPolicy
import com.erp_maya.agent.model.domain.ImagenParaModelo
import com.erp_maya.agent.model.domain.ModelCompletion
import com.erp_maya.agent.model.domain.ModelOptions
import com.erp_maya.agent.model.domain.ModelPrompt
import com.erp_maya.agent.model.domain.ModelUsage
import com.erp_maya.agent.model.domain.ToolSchema
import com.erp_maya.agent.model.service.ModelProvider
import com.erp_maya.agent.model.service.ModelRouter
import com.erp_maya.agent.vision.service.ImagenService
import com.erp_maya.agent.vision.service.PdfService
import com.erp_maya.agent.vision.service.PdfServiceTest
import io.micronaut.serde.ObjectMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/** La factura llega como foto o como PDF; el modelo de vision es de mentira. */
class LectorFacturasTest {

    /** Guarda lo que se le pidio al modelo y responde la factura programada. */
    private class Vision : ModelProvider {
        override val providerCode = "openai"
        val instrucciones = mutableListOf<String>()
        val imagenes = mutableListOf<List<ImagenParaModelo>>()

        override fun complete(model: ModelRef, prompt: ModelPrompt, tools: List<ToolSchema>, options: ModelOptions) =
            error("la lectura no usa el chat con herramientas")

        override fun completeWithImages(
            model: ModelRef,
            instrucciones: String,
            imagenes: List<ImagenParaModelo>,
            options: ModelOptions,
        ): ModelCompletion {
            this.instrucciones += instrucciones
            this.imagenes += imagenes
            return ModelCompletion(
                """{"es_factura":true,"proveedor":{"nombre":"Distribuidora El Sol","nit":"1234567-8"},""" +
                    """"lineas":[{"codigo":"CEM-425","descripcion":"Cemento gris","cantidad":20,"total":1760}],""" +
                    """"total":1760,"notas":"Todo legible."}""",
                ModelUsage(900, 0, 120),
            )
        }
    }

    private val vision = Vision()
    private val imagenes = ImagenService()
    private val lector = LectorFacturas(ModelRouter(listOf(vision)), imagenes, PdfService(imagenes), ObjectMapper.getDefault())

    private fun contexto() = ExecutionContext(
        tenantId = 1,
        channel = ChannelRef(1, "erp", "erp:1", Capabilities()),
        agent = AgentRef(1, "interno", BigDecimal("0.2"), 5, 30000),
        model = ModelRef(1, "openai", "gpt-4o", 128000, true, true, supportsVision = true),
        fallbackModel = null,
        prompt = PromptRef(1, 1, "..."),
        tools = emptyList(),
        policy = TenantPolicy(1, true, null, null, null, "es-GT"),
    )

    @Test
    fun `una foto pasa como una sola imagen y sin texto de PDF`() {
        val r = lector.leer(contexto(), WhatsAppDePruebas.PNG_DE_PRUEBA, null)

        assertEquals(1, vision.imagenes.single().size)
        assertFalse(vision.instrucciones.single().contains("TEXTO_PDF"))
        assertTrue(vision.instrucciones.single().contains("Te pasan la foto"))
        assertEquals("Distribuidora El Sol", r.factura.proveedor?.nombre)
        assertEquals("Todo legible.", r.factura.notas)
    }

    @Test
    fun `un PDF pasa con su pagina y su texto para copiar los numeros exactos`() {
        val r = lector.leer(contexto(), PdfServiceTest.pdf(), "es la de cemento")

        assertEquals(1, vision.imagenes.single().size)
        val instrucciones = vision.instrucciones.single()
        assertTrue(instrucciones.contains("Te pasan un PDF"), instrucciones)
        assertTrue(instrucciones.contains("<<<TEXTO_PDF"), instrucciones)
        assertTrue(instrucciones.contains("3F2A9C10-1B2C-4D5E-8F90-ABCDEF123456"), instrucciones)
        assertTrue(instrucciones.contains("es la de cemento"), instrucciones)
        assertEquals("Todo legible.", r.factura.notas)
    }

    @Test
    fun `de un PDF largo avisa en las notas que paginas no se leyeron`() {
        val r = lector.leer(contexto(), PdfServiceTest.pdf(paginas = 6), null)

        assertEquals(PdfService.MAX_PAGINAS, vision.imagenes.single().size)
        assertTrue(vision.instrucciones.single().contains("misma factura"))
        assertEquals("Todo legible. El PDF tiene 6 paginas: solo se leyeron las primeras 4.", r.factura.notas)
    }

    @Test
    fun `un PDF con contraseña no llega al modelo`() {
        val e = assertThrows(FacturaIlegibleException::class.java) {
            lector.leer(contexto(), PdfServiceTest.pdf(clave = "secreta"), null)
        }
        assertTrue(e.message!!.contains("contraseña"), e.message)
        assertTrue(vision.imagenes.isEmpty())
    }
}

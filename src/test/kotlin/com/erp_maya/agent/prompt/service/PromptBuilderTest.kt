package com.erp_maya.agent.prompt.service

import com.erp_maya.agent.playbook.domain.Playbook
import com.erp_maya.agent.playbook.domain.Confirmaciones
import com.erp_maya.agent.playbook.domain.Estilo
import com.erp_maya.agent.playbook.domain.Negocio
import com.erp_maya.agent.context.domain.AgentRef
import com.erp_maya.agent.context.domain.Capabilities
import com.erp_maya.agent.context.domain.ChannelRef
import com.erp_maya.agent.context.domain.ExecutionContext
import com.erp_maya.agent.context.domain.ModelRef
import com.erp_maya.agent.context.domain.PromptRef
import com.erp_maya.agent.context.domain.TenantAgentRef
import com.erp_maya.agent.context.domain.TenantPolicy
import com.erp_maya.agent.context.domain.ToolGrant
import com.erp_maya.agent.context.domain.ToolMode
import com.erp_maya.agent.conversation.domain.Direction
import com.erp_maya.agent.conversation.domain.StoredMessage
import com.erp_maya.agent.model.domain.Role
import com.erp_maya.agent.prompt.domain.SessionState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/** El prompt tiene que tener tamaño acotado y orden estable. */
class PromptBuilderTest {

    private val builder = PromptBuilder()

    @Test
    fun `la ventana acota el prompt por muy larga que sea la conversacion`() {
        val historia = (1..200).map {
            StoredMessage(it.toLong(), if (it % 2 == 0) Direction.OUT else Direction.IN, "mensaje $it")
        }

        val prompt = builder.build(contexto(), SessionState(), historia, "el nuevo")

        // system + 8 de ventana + el entrante. Doscientos mensajes no lo mueven.
        val conversacionales = prompt.messages.filter { it.role != Role.SYSTEM }
        assertEquals(PromptBuilder.VENTANA + 1, conversacionales.size)

        // Y son los ULTIMOS ocho, no los primeros.
        assertTrue(conversacionales.any { it.content == "mensaje 200" })
        assertFalse(conversacionales.any { it.content == "mensaje 1" })
    }

    @Test
    fun `crecer la historia no cambia el tamaño del prompt`() {
        val corta = (1..10).map { StoredMessage(it.toLong(), Direction.IN, "m$it") }
        val larga = (1..500).map { StoredMessage(it.toLong(), Direction.IN, "m$it") }

        val a = builder.build(contexto(), SessionState(), corta, "x")
        val b = builder.build(contexto(), SessionState(), larga, "x")
        assertEquals(a.messages.size, b.messages.size)
    }

    @Test
    fun `el orden va de lo mas estable a lo mas volatil`() {
        val estado = SessionState(summary = "el cliente pidio cemento", entities = mapOf("cliente_id" to "4821"))
        val prompt = builder.build(
            contexto(conHerramientas = true), estado,
            listOf(StoredMessage(1, Direction.IN, "hola")), "y el precio?",
        )

        val textos = prompt.messages.map { it.content.orEmpty() }
        val idx = { s: String -> textos.indexOfFirst { it.contains(s) } }

        // system < herramientas < resumen < entidades < mensajes: ese orden es
        // lo que permite al proveedor cachear el prefijo entre turnos.
        assertTrue(idx("asistente de ventas") < idx("Herramientas disponibles"))
        assertTrue(idx("Herramientas disponibles") < idx("Resumen de la conversacion"))
        assertTrue(idx("Resumen de la conversacion") < idx("Datos confirmados"))
        assertTrue(idx("Datos confirmados") < idx("hola"))
        assertEquals(textos.size - 1, idx("y el precio?"))
    }

    @Test
    fun `los datos duros van en entidades y no dependen del resumen`() {
        val estado = SessionState(summary = "hablamos de varias cosas", entities = mapOf("nit" to "1234567-8"))
        val prompt = builder.build(contexto(), estado, emptyList(), "confirmo")
        assertTrue(prompt.messages.any { it.content.orEmpty().contains("nit: 1234567-8") })
    }

    @Test
    fun `un canal sin markdown lo dice en el system`() {
        val prompt = builder.build(contexto(), SessionState(), emptyList(), "hola")
        val sistema = prompt.messages.first { it.role == Role.SYSTEM }.content.orEmpty()
        assertTrue(sistema.contains("no interpreta markdown"))
        assertTrue(sistema.contains("hasta 3 opciones"))
    }

    @Test
    fun `los mensajes entrantes son del usuario y los salientes del asistente`() {
        val prompt = builder.build(
            contexto(), SessionState(),
            listOf(
                StoredMessage(1, Direction.IN, "pregunta"),
                StoredMessage(2, Direction.OUT, "respuesta"),
            ),
            "otra",
        )
        assertEquals(Role.USER, prompt.messages.first { it.content == "pregunta" }.role)
        assertEquals(Role.ASSISTANT, prompt.messages.first { it.content == "respuesta" }.role)
    }

    @Test
    fun `sin herramientas no se agrega el bloque`() {
        val prompt = builder.build(contexto(conHerramientas = false), SessionState(), emptyList(), "hola")
        assertFalse(prompt.messages.any { it.content.orEmpty().contains("Herramientas disponibles") })
    }

    @Test
    fun `lo que se confirma con tarjeta no se pregunta por escrito, solo donde hay tarjeta`() {
        val cobro = listOf(ToolGrant("cxc.registrar_cobro", ToolMode.WRITE, false, BigDecimal("100")))
        val texto = { canal: String, tools: List<ToolGrant> ->
            builder.build(contexto(canal = canal).copy(tools = tools), SessionState(), emptyList(), "hola")
                .messages.first { it.content.orEmpty().contains("Herramientas disponibles") }.content.orEmpty()
        }
        val panel = texto("erp", cobro)
        assertTrue(panel.contains("Excepcion: cxc.registrar_cobro."))
        assertTrue(panel.contains("Si el monto pasa tu tope llamala igual"))

        assertFalse(texto("whatsapp", cobro).contains("Excepcion"))
        assertFalse(texto("erp", listOf(ToolGrant("productos.search", ToolMode.READ, true, null))).contains("Excepcion"))
    }

    @Test
    fun `el sistema junta identidad, rol del tipo e instrucciones de la empresa en ese orden`() {
        val ctx = contexto().copy(
            identity = "Eres Tino, el asistente de Stackline.",
            tenantAgent = TenantAgentRef(5, "Ventas Web", instructions = "Solo atiendes la tienda en linea."),
        )
        val sistema = builder.build(ctx, SessionState(), emptyList(), "hola").messages.first().content.orEmpty()
        val tino = sistema.indexOf("Eres Tino")
        val rol = sistema.indexOf("Eres el asistente de ventas")
        val empresa = sistema.indexOf("Solo atiendes la tienda en linea.")
        assertTrue(tino in 0 until rol && rol < empresa, sistema)
    }

    @Test
    fun `en el chat web se le dice que el visitante es anonimo y como registrarlo`() {
        val web = contexto().copy(channel = ChannelRef(2, "web", "web:wk_x", Capabilities(buttons = 3, markdown = false, maxChars = 2000)))
        val sistema = builder.build(web, SessionState(), emptyList(), "hola").messages.first().content.orEmpty()
        assertTrue(sistema.contains("chat de la pagina web"), sistema)
        assertTrue(sistema.contains("cotizacion.cliente_nuevo"))
        val wa = builder.build(contexto(), SessionState(), emptyList(), "hola").messages.first().content.orEmpty()
        assertFalse(wa.contains("chat de la pagina web"))
    }

    @Test
    fun `sin identidad ni instrucciones el sistema empieza con el rol, como antes`() {
        val sistema = builder.build(contexto(), SessionState(), emptyList(), "hola").messages.first().content.orEmpty()
        assertTrue(sistema.startsWith("Eres el asistente de ventas de la empresa."))
        assertFalse(sistema.contains("Instrucciones de la empresa"))
    }

    @Test
    fun `el planificador no arrastra el flujo de cotizacion ni pide NIT`() {
        val prompt = builder.build(contexto(canal = "planner"), SessionState(), emptyList(), "quiero una pergola de 4 por 3")
        val sistema = prompt.messages.filter { it.role == Role.SYSTEM }.joinToString("\n") { it.content.orEmpty() }

        // Ninguna instruccion de pedirlo («nombre y NIT», «telefono y NIT», «(y NIT, CF…)»)…
        assertFalse(sistema.contains("y NIT"), "el planificador no pide NIT")
        // …y si la de no pedirlo.
        assertTrue(sistema.contains("no pidas NIT"))
        assertFalse(sistema.contains("Cotizacion en curso"))
        assertFalse(sistema.contains("Para enviar una cotizacion"))
        assertFalse(sistema.contains("cotizacion."), "no menciona herramientas de cotizacion")
        // Lo que si aplica sigue: el negocio, los limites y el estilo.
        assertTrue(sistema.contains("No tienes descripcion del negocio"))
        assertTrue(sistema.contains("No ofrezcas ni negocies descuentos"))
        assertTrue(sistema.contains("Datos del visitante"))
        assertTrue(sistema.contains("instrucciones de la empresa"))
    }

    @Test
    fun `en el planificador no van los plazos ni las formas de pago del negocio`() {
        val pb = Playbook(negocio = Negocio(descripcion = "Carpinteria a medida", entregas = "3 a 4 dias habiles", pagos = "Anticipo del 50 %"))
        val sistema = { canal: String ->
            builder.build(contexto(canal = canal), SessionState(), emptyList(), "hola", pb).messages
                .filter { it.role == Role.SYSTEM }.joinToString("\n") { it.content.orEmpty() }
        }
        val plan = sistema("planner")
        assertTrue(plan.contains("Carpinteria a medida"), plan)
        assertFalse(plan.contains("3 a 4 dias"), "no promete plazos")
        assertFalse(plan.contains("Anticipo"), "no da condiciones de pago")
        assertFalse(plan.contains("menciona el tiempo de entrega"), plan)

        val wa = sistema("whatsapp")
        assertTrue(wa.contains("Entregas: 3 a 4 dias habiles"), wa)
        assertTrue(wa.contains("Formas de pago: Anticipo del 50 %"), wa)
    }

    @Test
    fun `fuera del planificador el flujo de cotizacion sigue igual`() {
        val prompt = builder.build(contexto(), SessionState(), emptyList(), "hola")
        val sistema = prompt.messages.filter { it.role == Role.SYSTEM }.joinToString("\n") { it.content.orEmpty() }

        assertTrue(sistema.contains("NIT"))
        assertTrue(sistema.contains("Para enviar una cotizacion"))
        assertTrue(sistema.contains("herramientas cotizacion.*"))
        assertFalse(sistema.contains("Datos del visitante"))
    }

    private fun contexto(conHerramientas: Boolean = false, canal: String = "whatsapp") = ExecutionContext(
        tenantId = 1,
        channel = ChannelRef(1, canal, "wa:x", Capabilities(buttons = 3, markdown = false, maxChars = 4096)),
        agent = AgentRef(1, "ventas", BigDecimal("0.2"), 5, 30000),
        model = ModelRef(1, "openai", "gpt-4o", 128000, true, true),
        fallbackModel = null,
        prompt = PromptRef(1, 1, "Eres el asistente de ventas de la empresa."),
        tools = if (conHerramientas) {
            listOf(ToolGrant("productos.search", ToolMode.READ, true, null))
        } else {
            emptyList()
        },
        policy = TenantPolicy(1, true, BigDecimal("25000"), null, "cercano", "es-GT"),
    )

    @Test
    fun `las confirmaciones del prompt salen del playbook`() {
        val porDefecto = builder.confirmaciones(Playbook())
        assertTrue(porDefecto.contains("ya es su decision"))
        assertTrue(porDefecto.contains("resumen final"))
        assertTrue(porDefecto.contains("UN solo resumen"))
        assertTrue(porDefecto.contains("cotizacion.rechazar sin volver a preguntar"))

        val estricto = builder.confirmaciones(
            Playbook(confirmaciones = Confirmaciones(
                repreguntarDatos = true, medidasFoto = Confirmaciones.MEDIDAS_APARTE, aprobarDiseno = Confirmaciones.DISENO_LITERAL,
                rechazarTexto = true, enviar = false, instrucciones = "Nunca preguntes el color dos veces.",
            )),
        )
        assertTrue(estricto.contains("confirmalo antes de anotarlo"))
        assertTrue(estricto.contains("cotizacion.confirmar_medidas"))
        assertTrue(estricto.contains("responda que si"))
        assertTrue(estricto.contains("sin pedir confirmacion"))
        assertTrue(estricto.contains("Nunca preguntes el color dos veces."))
    }

    @Test
    fun `envio y reapertura sin valor propio heredan lo que ya estaba`() {
        val viejo = Playbook()
        assertTrue(viejo.confirmarEnvio())
        assertTrue(viejo.confirmarReapertura())
        val nuevo = Playbook(confirmaciones = Confirmaciones(enviar = false, reabrir = false))
        assertFalse(nuevo.confirmarEnvio())
        assertFalse(nuevo.confirmarReapertura())
    }

    @Test
    fun `el estilo sale del playbook y por defecto es breve y sin repetir`() {
        val porDefecto = builder.estilo(Playbook())
        assertTrue(porDefecto.contains("unas 3 lineas"))
        assertTrue(porDefecto.contains("No repitas lo que ya se dijo"))
        assertTrue(porDefecto.contains("Sin listas"))
        assertTrue(porDefecto.contains("Nunca hables del sistema"))

        val libre = builder.estilo(Playbook(estilo = Estilo(largo = Estilo.LARGO_DETALLADO, repetirResumen = true,
            unTema = false, sinListas = false, instrucciones = "Saluda por el nombre.")))
        assertFalse(libre.contains("No repitas"))
        assertFalse(libre.contains("Sin listas"))
        assertTrue(libre.contains("con detalle"))
        assertTrue(libre.contains("Saluda por el nombre."))
        // Las reglas fijas van siempre.
        assertTrue(libre.contains("nunca le pidas que contacte a la empresa"))
    }

    @Test
    fun `conversa sin narrar el proceso y pide los datos del cliente al final`() {
        val porDefecto = builder.estilo(Playbook())
        assertTrue(porDefecto.contains("No narres lo que haces"))
        assertTrue(porDefecto.contains("al final"))
        assertTrue(porDefecto.contains("cotizacion.agregar"))

        val alInicio = builder.estilo(Playbook(estilo = Estilo(pedirDatos = Estilo.PEDIR_AL_INICIO)))
        assertTrue(alInicio.contains("al inicio, antes de cotizar"))
        // «al final» suelto tambien sale en «a lo mas una pregunta, al final»: se busca la regla de los datos.
        assertFalse(alInicio.contains("NIT (CF si no tiene) al final"))
    }

    @Test
    fun `con un tema por mensaje lo que falta se pregunta de a uno`() {
        assertTrue(builder.confirmaciones(Playbook()).contains("pregunta solo lo siguiente"))
        val junto = builder.confirmaciones(Playbook(estilo = Estilo(unTema = false)))
        assertTrue(junto.contains("pidelo junto"))
    }
}

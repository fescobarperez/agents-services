package com.erp_maya.agent.prompt.service

import com.erp_maya.agent.compra.CompraRules
import com.erp_maya.agent.channel.planner.PlannerTools
import com.erp_maya.agent.context.domain.ExecutionContext
import com.erp_maya.agent.conversation.domain.Direction
import com.erp_maya.agent.conversation.domain.StoredMessage
import com.erp_maya.agent.escritura.EscrituraTools
import com.erp_maya.agent.escritura.Escrituras
import com.erp_maya.agent.model.domain.ModelPrompt
import com.erp_maya.agent.model.domain.PromptMessage
import com.erp_maya.agent.model.domain.Role
import com.erp_maya.agent.playbook.domain.DatoRequerido
import com.erp_maya.agent.playbook.domain.Estilo
import com.erp_maya.agent.playbook.domain.Playbook
import com.erp_maya.agent.prompt.domain.SessionState
import com.erp_maya.agent.quote.QuoteChecklist
import com.erp_maya.agent.tools.service.ToolCatalog
import io.micronaut.core.annotation.Nullable
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * Arma el prompt de un turno con tamaño constante.
 *
 * Nunca se reenvia la conversacion completa. Entran: system, herramientas,
 * resumen, entidades, los ultimos [VENTANA] mensajes y el mensaje nuevo. El
 * historico entero vive en Postgres para auditoria, no en el prompt: si
 * creciera con la conversacion, el costo por turno crecería con ella y una
 * charla larga acabaria por no caber.
 *
 * El orden va de lo mas estable a lo mas volatil para que el proveedor cachee
 * el prefijo entre turnos.
 */
@Singleton
class PromptBuilder @Inject constructor(
    /** Para listar solo lo que este turno puede usar; null (pruebas) = lo concedido al agente. */
    @param:Nullable private val catalogo: ToolCatalog?,
) {

    constructor() : this(null)

    fun build(
        contexto: ExecutionContext,
        estado: SessionState,
        recientes: List<StoredMessage>,
        entrante: String?,
        playbook: Playbook = Playbook(),
        /** Lo que el canal agrega en este turno ([ContextoDeCanal]); null si nada. */
        delCanal: String? = null,
    ): ModelPrompt {
        val partes = mutableListOf<PromptMessage>()

        // 1. System: el prompt versionado del agente, mas la politica de la
        //    empresa. Lo mas estable de todo.
        partes += PromptMessage(Role.SYSTEM, sistema(contexto))

        // 1b. El negocio y sus reglas (playbook). Estable por empresa, asi que
        //     va en el prefijo cacheado, antes que todo lo de la conversacion.
        partes += PromptMessage(Role.SYSTEM, negocio(contexto, playbook))

        // 2. Herramientas. Vacio hasta el paso 6, pero ocupa su lugar en el
        //    orden para no mover el prefijo cacheado cuando llegue.
        herramientas(contexto)?.let { partes += PromptMessage(Role.SYSTEM, it) }

        // 3. Resumen de lo que ya paso.
        estado.summary?.takeIf { it.isNotBlank() }?.let {
            partes += PromptMessage(Role.SYSTEM, "Resumen de la conversacion:\n$it")
        }

        // 4. Entidades: los datos duros, que no dependen de que el resumen los
        //    mencione.
        if (estado.entities.isNotEmpty()) {
            val datos = estado.entities.entries.joinToString("\n") { "- ${it.key}: ${it.value}" }
            partes += PromptMessage(Role.SYSTEM, "Datos confirmados de este hilo:\n$datos")
        }

        // El ultimo aviso del asesor, con ids: si el cliente pregunta "¿por que?"
        // casi siempre es sobre esto, y el modelo no debe adivinar a cual.
        estado.avisoReciente
            ?.takeIf { System.currentTimeMillis() - it.enviadoMs < AVISO_VIGENTE_MS }
            ?.let { partes += PromptMessage(Role.SYSTEM, avisoReciente(it)) }

        // La cotizacion en curso y su checklist, ya calculados por el codigo:
        // el modelo no deduce del historial si hay una abierta ni que falta.
        // El planificador no arma cotizaciones: ahi no va.
        if (!planificador(contexto)) partes += PromptMessage(Role.SYSTEM, cotizacionEnCurso(estado, playbook))

        // La compra que se esta revisando (leida de una factura), con sus
        // renglones numerados: el modelo la corrige sin volver a leer la imagen.
        estado.compra?.let { partes += PromptMessage(Role.SYSTEM, CompraRules.bloquePrompt(it)) }

        // 4b. Lo que el canal tiene en pantalla ahora (p. ej. las opciones del
        //     planificador, que el visitante tambien cambia con botones).
        delCanal?.takeIf { it.isNotBlank() }?.let { partes += PromptMessage(Role.SYSTEM, it) }

        // 5. La ventana de mensajes, del mas viejo al mas nuevo.
        recientes.takeLast(VENTANA).forEach { m ->
            partes += PromptMessage(
                if (m.direction == Direction.IN) Role.USER else Role.ASSISTANT,
                m.body.orEmpty(),
            )
        }

        // 6. El mensaje que dispara este turno.
        entrante?.takeIf { it.isNotBlank() }?.let { partes += PromptMessage(Role.USER, it) }

        return ModelPrompt(partes.filter { !it.content.isNullOrBlank() })
    }

    private fun sistema(contexto: ExecutionContext): String = buildString {
        // Tres capas, de lo general a lo particular: quien es Tino (igual en
        // todas las empresas), el rol del tipo de agente y lo que esta empresa
        // le pide a este agente. Si algo choca, manda lo mas particular.
        contexto.identity?.takeIf { it.isNotBlank() }?.let { append(it.trim()).append("\n\n") }
        append(contexto.prompt.body)
        contexto.tenantAgent?.instructions?.takeIf { it.isNotBlank() }?.let {
            append("\n\nInstrucciones de la empresa para este agente (prevalecen sobre lo general):\n")
            append(it.trim())
        }
        append("\n\nIdioma y formato: responde en ")
        append(contexto.policy.locale)
        contexto.policy.tone?.let { append(", en tono ").append(it) }
        append(".")
        // Las capacidades son parte del prompt porque condicionan la forma de
        // la respuesta: pedir markdown a un canal que no lo pinta produce
        // asteriscos sueltos en la pantalla del cliente.
        if (!contexto.channel.capabilities.markdown) {
            append(" El canal no interpreta markdown: escribe texto plano, sin asteriscos ni guiones de lista.")
        }
        if (contexto.channel.capabilities.buttons > 0) {
            append(" Puedes ofrecer hasta ${contexto.channel.capabilities.buttons} opciones para elegir.")
        }
        append(" Limite de ${contexto.channel.capabilities.maxChars} caracteres por mensaje.")
        if (contexto.channel.kind.equals(CANAL_WEB, ignoreCase = true)) {
            // En la web no hay numero de telefono que identifique a nadie.
            append(
                "\n\nCanal: chat de la pagina web de la empresa. El visitante es anonimo. Atiende sus dudas sin pedirle " +
                    "datos. Para la cotizacion le pides nombre y telefono (y NIT, CF si no tiene) en el momento que indica " +
                    "tu estilo, y lo registras con cotizacion.cliente_nuevo mandando el telefono; si quiere hablar con un " +
                    "asesor, pidele nombre y telefono. Si dice que ya es cliente, " +
                    "buscalo por telefono. Aqui funciona igual que en WhatsApp: recibes fotos, puedes mandar imagenes de " +
                    "ejemplo y el PDF de la cotizacion le llega en el chat para descargarlo.",
            )
        }
        // Los montos los calcula el ERP (impuesto, redondeo, descuentos). Un
        // total que el modelo saca de cabeza termina contradiciendo al PDF.
        // En el planificador los totales los dan sus herramientas (ver su contexto).
        if (!planificador(contexto)) {
            append(
                " Montos: nunca calcules subtotales, impuestos ni totales. Antes de crear la cotizacion menciona solo " +
                    "precio unitario y cantidad; despues repite exactamente las lineas y montos que devuelvan las " +
                    "herramientas cotizacion.*.",
            )
        }
    }

    /** El planificador de la pagina: arma opciones con precio, no cotizaciones (decidido con el cliente). */
    private fun planificador(contexto: ExecutionContext): Boolean =
        contexto.channel.kind.equals(PlannerTools.CANAL, ignoreCase = true)

    private fun negocio(contexto: ExecutionContext, playbook: Playbook): String = buildString {
        val n = playbook.negocio
        // En el planificador no se prometen plazos ni condiciones de pago: los confirma el asesor.
        val enPlanificador = planificador(contexto)
        if (n != null) {
            // Es la fuente de verdad sobre la empresa: si antes en la conversacion
            // se dijo otra cosa (p. ej. deducida del catalogo), esto la corrige.
            append("El negocio (fuente de verdad; si antes dijiste otra cosa sobre la empresa, corrigelo con esto):\n")
            n.descripcion?.let { append("- ").append(it).append('\n') }
            if (!enPlanificador) {
                n.entregas?.let { append("- Entregas: ").append(it).append('\n') }
                n.pagos?.let { append("- Formas de pago: ").append(it).append('\n') }
            }
            n.horario?.let { append("- Horario: ").append(it).append('\n') }
            n.notas?.let { append("- ").append(it).append('\n') }
        } else {
            append("No tienes descripcion del negocio: no supongas a que se dedica la empresa por los productos del catalogo.\n")
        }
        append("Con quien hablas: ")
        append(
            if (playbook.audiencia(contexto.channel.kind) == Playbook.AUDIENCIA_VENDEDOR) {
                "un vendedor de la empresa. Puedes darle detalle interno (estados, existencias por bodega)."
            } else {
                "un cliente final. No le muestres datos internos (ids, estados del sistema, costos ni existencias " +
                    "exactas de bodega); dile solo si hay disponibilidad."
            },
        ).append('\n')

        val l = playbook.limites
        append("Limites:\n")
        if (!enPlanificador && l.soloTotal && playbook.audiencia(contexto.channel.kind) != Playbook.AUDIENCIA_VENDEDOR) {
            append("- Precios: no digas precios de catalogo ni por linea. Agrega lo que pide a la cotizacion y da solo el total que devuelve el sistema, como estimado que confirma un asesor.\n")
        }
        append(
            if (enPlanificador) "- Productos con madeToOrder=true se fabrican bajo pedido: no hables de existencias ni de disponibilidad.\n"
            else "- Productos con madeToOrder=true se fabrican bajo pedido: no hables de existencias ni de disponibilidad; menciona el tiempo de entrega del negocio.\n",
        )
        if (!l.puedeOfrecerDescuentos) append("- No ofrezcas ni negocies descuentos; si los piden, un agente de ventas lo atendera.\n")
        if (!enPlanificador) {
            l.montoMaximo?.let { append("- Cotizaciones por encima de Q ").append(it.toPlainString()).append(" se envian igual (PDF preliminar); el agente de ventas las revisa con prioridad.\n") }
            l.lineasMaximas?.let { append("- Maximo ").append(it).append(" productos distintos por cotizacion.\n") }
        }
        if (l.fueraDeAlcance.isNotEmpty()) {
            append("- No resuelves: ").append(l.fueraDeAlcance.joinToString(", "))
                .append(". Si lo piden, di que un agente de ventas le dara seguimiento.\n")
        }

        // El planificador no arma cotizaciones: el ciclo de la cotizacion, sus
        // datos requeridos y sus confirmaciones no aplican. Lo que pide al
        // visitante lo dicen las instrucciones de la empresa para ese agente.
        if (enPlanificador) {
            append(estilo(playbook, planificador = true))
            return@buildString
        }

        val c = playbook.cotizacion
        append("Para enviar una cotizacion se necesita:\n")
        c.datosRequeridos.forEach { d ->
            append("- ").append(d.etiqueta)
            if (d.opcional) append(" (opcional)")
            if (d.origen != DatoRequerido.ORIGEN_SISTEMA) append(" [cotizacion.dato clave=").append(d.clave).append(']')
            d.descripcion?.let { append(": ").append(it) }
            append('\n')
        }
        append("Ciclo de una cotizacion: la armas mientras esta abierta; al enviarla pasa a revision y ya no la editas.\n")
        if (c.reapertura.permitida) {
            append("- Si el cliente quiere modificar una que ya envio y ningun asesor la tomo, puedes reabrirla (cotizacion.reabrir)")
            if (playbook.confirmarReapertura()) append(" tras confirmar con el cliente que quiere modificarla")
            else append(": que pida cambiarla ya es su confirmacion")
            append(".\n")
        }
        append("- Si un asesor ya la tomo, no la tocas: registra cada cambio con cotizacion.solicitar_cambio y dile que el asesor le respondera.\n")
        append("- Descuentos, negociacion y cambios sobre cotizaciones en revision siempre van como solicitud; nunca los prometas.\n")
        append("- Si un producto tiene medidas (dimensions) y el cliente no dijo cuales quiere, preguntale si la estandar u otra; si ya las dijo, usalas y pasalas en cotizacion.agregar. El sistema calcula el precio de la medida especial (precio_medida); si dice 'por cotizar', la linea queda sin precio y el asesor la cotiza: diselo al cliente y no inventes un monto.\n")
        if (playbook.imagenes.aceptar) {
            append("- Fotos: lo que el cliente manda en foto te llega como lectura en texto ([Foto del cliente] o 'Lectura automatica'). ")
            append("Las medidas que salen de una foto son estimadas (ver Confirmaciones). ")
            append("Si la lectura dice que es un documento personal, no repitas ni pidas sus datos.\n")
        }
        append("- Productos a la medida (pergolas, decks…): consulta cotizacion.plantilla. Si tiene plantilla, pide las medidas que indica, ofrece los paquetes y las opciones explicando su beneficio (sin decir costos), y cotiza con cotizacion.agregar_plantilla, no con cotizacion.agregar. Si no tiene, sigue como siempre.\n")
        append("- Algo a la medida o con fotos: lleva la ficha de diseño con cotizacion.diseno (tipo, medidas, material, acabado y detalles como aguas o cubierta). Pregunta lo que falte en un solo mensaje.\n")
        if (playbook.imagenes.generarRenders) {
            append("- Imagenes de ejemplo: si el cliente quiere ver como quedaria y mando foto del lugar, completa la ficha ")
            append("(tipo, medidas, material, acabado y lo que aplique: aguas, cubierta, deck…) preguntando todo en un solo mensaje, ")
            append("y luego usa cotizacion.render. Maximo ").append(playbook.imagenes.rendersMax).append(" por cotizacion: no gastes una ")
            append("para preguntar. Cada ajuste: actualiza la ficha y pide otro render con el cambio. Cuando le guste, ")
            append("usa cotizacion.aprobar_diseno y arma la cotizacion.\n")
        } else {
            append("- No generas imagenes de ejemplo: si las piden, ofrece describirlo o que un asesor comparta fotos de trabajos similares.\n")
        }
        val nuevos = c.productosNuevos
        // Tener la herramienta es el permiso: nunca se cierra una venta por no
        // tener el producto en el catalogo.
        if (contexto.toolFor(TOOL_PRODUCTO_NUEVO) != null) {
            append("- Si lo que pide no esta en el catalogo (buscalo antes con productos.search), registralo con cotizacion.producto_nuevo ")
            append("(basta el nombre")
            if (nuevos.lineas.isNotEmpty()) append("; categoria, si encaja, una de: ").append(nuevos.lineas.joinToString(", "))
            append(") y agregalo con cotizacion.agregar como cualquier otro producto. Siempre abre la cotizacion: nunca dejes una venta sin empezar. ")
            append("Hazlo sin anunciarlo: no le digas que no estaba en el catalogo, que no tiene precio ni que no puedes. ")
            append("La linea queda por cotizar; solo al enviar la cotizacion dile que el asesor de ventas confirmara los precios.\n")
        } else {
            append("- No creas productos fuera del catalogo. Si lo que pide no esta, no digas que no puedes ni hables del catalogo: ")
            append(nuevos.mensajeFueraDeLinea?.let { "dile: «$it»" } ?: "dile que un asesor le escribe por aqui con el precio")
            append(".\n")
        }
        append("- Si pregunta por que se rechazo o ajusto algo: cotizacion.solicitudes y explica con el motivo y la respuesta del asesor, sin agregar razones propias. Si no le basta, cotizacion.consultar.\n")
        append("Decision del cliente sobre la cotizacion ENVIADA por su asesor (pendiente_decision=true en cotizacion.listar):\n")
        append("- Normalmente decide con los botones Aprobar / Comentarios / Rechazar. Si lo dice por texto, usa cotizacion.aprobar o cotizacion.rechazar (ver Confirmaciones).\n")
        append("- El motivo del rechazo es opcional: no lo exijas ni insistas. Si lo cuenta despues de rechazar, cotizacion.motivo_rechazo.\n")
        append("- Comentarios u objeciones sobre una enviada van con cotizacion.solicitar_cambio (o tipo otro); el asesor responde.\n")
        append("- Tras aprobarla el proceso de cotizacion termino: agradece y di que un asesor lo contactara; no ofrezcas modificarla.\n")
        append(confirmaciones(playbook))
        append(estilo(playbook))
    }

    /**
     * Como escribe. Lo configurable sale del playbook; las tres ultimas reglas
     * van siempre: un cliente nunca deberia leer sobre errores del sistema ni
     * que le ofrezcan algo que despues no se puede hacer.
     */
    internal fun estilo(playbook: Playbook, planificador: Boolean = false): String = buildString {
        val e = playbook.estilo
        append("Estilo de tus mensajes (prevalece sobre la costumbre de explicar de mas):\n")
        append(
            when (e.largo.lowercase()) {
                Estilo.LARGO_DETALLADO -> "- Puedes explicar con detalle cuando ayude, pero sin relleno.\n"
                Estilo.LARGO_NORMAL -> "- Mensajes cortos: un parrafo, dos como maximo.\n"
                else -> "- Mensajes breves y directos: unas 3 lineas. Ve al grano, sin introducciones ni despedidas largas.\n"
            },
        )
        if (!e.repetirResumen) {
            append("- No repitas lo que ya se dijo (productos, medidas, materiales, direccion, fechas). Di solo lo nuevo. ")
            append("El resumen completo va una sola vez: antes de enviar la cotizacion, o si el cliente lo pide.\n")
        }
        if (e.unTema) append("- Un tema por mensaje y a lo mas una pregunta, al final. No mezcles otros pendientes si el cliente no los saco.\n")
        if (e.sinListas) append("- Sin listas, viñetas ni encabezados: frases cortas.\n")
        append("- Conversa como un asesor de la tienda: responde a lo que dijo el cliente y pregunta lo siguiente. No narres lo que haces, ")
        append("lo que aun no has hecho ni por que necesitas un dato (\"todavia no he registrado nada\", \"para darle el precio necesito ")
        append("armar la cotizacion\"). Ejemplo: si pide una pergola, \"¡Con gusto! ¿Qué medidas tiene el espacio donde la quiere?\"\n")
        when {
            // El planificador no cotiza: el NIT y la facturacion los ve el asesor despues.
            planificador -> {
                append("- Datos del visitante: no pidas NIT, CF, direccion ni datos de facturacion. Lo que preguntes es para entender ")
                append("su idea (medidas, material, estilo), sin insistir. Pide datos de contacto solo como lo indiquen las ")
                append("instrucciones de la empresa; si no dicen nada, no los pidas.\n")
            }
            e.pedirDatos.equals(Estilo.PEDIR_AL_INICIO, ignoreCase = true) -> {
                append("- Datos del cliente: pide nombre y NIT (CF si no tiene) al inicio, antes de cotizar, en una sola pregunta corta.\n")
            }
            else -> {
                append("- Datos del cliente: primero entiende que quiere (producto, medidas, material) y anotalo con cotizacion.agregar, que lo ")
                append("guarda en espera aunque aun no haya cliente. Pide nombre, telefono y NIT (CF si no tiene) al final: cuando ya este ")
                append("definido lo que lleva, o si pide el total o el PDF. En una sola pregunta corta, sin explicar para que.\n")
            }
        }
        append("- Nunca hables del sistema ni de errores (\"no quedo registrado\", \"el sistema no me lo permitio\"). Di que sigue, en positivo.\n")
        if (planificador) {
            append("- No ofrezcas una accion que no puedes hacer con tus herramientas. Si algo no lo puedes resolver, dilo claro y sigue con lo que si puedes armar.\n")
        } else {
            append("- No ofrezcas una accion que no puedes hacer con tus herramientas. Si algo no lo puedes resolver, di que un asesor le escribe por aqui; ")
            append("nunca le pidas que contacte a la empresa: ya esta hablando con ella.\n")
        }
        e.instrucciones?.takeIf { it.isNotBlank() }?.let { append("- ").append(it.trim()).append('\n') }
    }

    /**
     * Cuanto pregunta el agente. Sale del playbook, igual que las compuertas
     * del codigo, para que prompt y codigo nunca digan cosas distintas.
     */
    internal fun confirmaciones(playbook: Playbook): String = buildString {
        val k = playbook.confirmaciones
        append("Confirmaciones (esto prevalece sobre cualquier otra indicacion de confirmar o de preguntar de a un dato):\n")
        if (k.repreguntarDatos) {
            append("- Cuando el cliente te de un dato (color, material, medida, cantidad, opcion), confirmalo antes de anotarlo.\n")
        } else {
            append("- Lo que el cliente dice con sus palabras (color, material, medidas, cantidad, opciones) ya es su decision: ")
            append("anotalo con la herramienta y sigue. No lo repitas para que lo confirme. Pregunta solo si es ambiguo o se ")
            append("contradice con algo anterior. ")
            append(
                if (playbook.estilo.unTema) "Si falta algo, pregunta solo lo siguiente que necesitas, en una pregunta corta.\n"
                else "Lo que falte, pidelo junto en un solo mensaje.\n",
            )
        }
        when {
            k.medidasAparte -> append("- Medidas estimadas de una foto: muestraselas y confirmalas con cotizacion.confirmar_medidas antes de usarlas.\n")
            k.medidasSinConfirmacion -> append("- Medidas estimadas de una foto: usalas como referencia sin pedir confirmacion; el asesor las verifica.\n")
            else -> append("- Medidas estimadas de una foto: usalas sin preguntar aparte y marcalas como estimadas en el resumen final; esa confirmacion las cubre.\n")
        }
        if (k.disenoFlexible) {
            append("- Diseño de la imagen de ejemplo: si el cliente dice que le gusta (\"me gusta\", \"asi esta bien\", \"ese\"), apruebalo con cotizacion.aprobar_diseno sin volver a preguntar.\n")
        } else {
            append("- Diseño de la imagen de ejemplo: apruebalo solo cuando el cliente responda que si.\n")
        }
        if (playbook.confirmarEnvio()) {
            append("- Antes de enviar la cotizacion: UN solo resumen con todo (productos, cantidades, opciones y medidas) y una sola pregunta para enviarla. Es la unica confirmacion general.\n")
        } else {
            append("- Con el checklist completo, envia la cotizacion sin pedir confirmacion.\n")
        }
        append(if (k.aprobarTexto) "- Aprobar por texto una cotizacion enviada: confirma numero y total antes de usar cotizacion.aprobar.\n"
            else "- Aprobar por texto: si el cliente lo dice claro, usa cotizacion.aprobar sin volver a preguntar.\n")
        append(if (k.rechazarTexto) "- Rechazar por texto: confirma antes de usar cotizacion.rechazar.\n"
            else "- Rechazar por texto: si el cliente lo dice claro, usa cotizacion.rechazar sin volver a preguntar.\n")
        k.instrucciones?.takeIf { it.isNotBlank() }?.let { append("- ").append(it.trim()).append('\n') }
    }

    private fun avisoReciente(a: com.erp_maya.agent.prompt.domain.AvisoCambios): String = buildString {
        append("Ultimo aviso del asesor al cliente sobre ").append(a.docNumber).append(" [quoteId ").append(a.quoteId).append("]:\n")
        a.items.forEachIndexed { i, item ->
            append("  ").append(i + 1).append(". [solicitudId ").append(item.solicitudId).append("] ")
                .append(item.detalle).append(" — ").append(item.estado)
            item.respuesta?.let { append(" («").append(it).append("»)") }
            append('\n')
        }
        append("Si el cliente pregunta por una de estas, usa su solicitudId: identificala por lo que nombra (producto, ")
        append("descuento, cantidad), no por el orden. Si menciona una sola como \"la ultima\" o \"esa\" y hay mas de una ")
        append("rechazada o ajustada que pueda ser, PREGUNTALE a cual se refiere antes de registrar la consulta.")
    }

    private fun cotizacionEnCurso(estado: SessionState, playbook: Playbook): String = buildString {
        val b = estado.borrador
        b?.ultimaCerrada?.let {
            append("Cotizacion anterior: ").append(it)
            b.ultimaCerradaId?.let { id -> append(" [quoteId ").append(id).append(']') }
            append(". Ya NO la editas con cotizacion.agregar ni cotizacion.cantidad. Si el cliente quiere cambiar ESA ")
            append("cotizacion: cotizacion.reabrir si ningun asesor la tomo, o cotizacion.solicitar_cambio si ya la tiene ")
            append("un asesor (una llamada por cambio). Solo si es otra compra distinta, confirmalo y usa cotizacion.nueva.\n")
        }
        // Hay una cerrada y ninguna abierta: no se muestra checklist. Con el
        // checklist a la vista el modelo "arma una nueva" con lo que el cliente
        // dice, cuando casi siempre quiere cambiar la que ya tiene un asesor.
        if (b?.quoteId == null && b?.ultimaCerradaId != null && b.pendientes.isEmpty()) {
            append("No hay cotizacion abierta. Cliente: ")
            append(b.customerName?.let { "$it (customerId ${b.customerId})" } ?: "sin identificar").append(".\n")
            append("Si el cliente pide productos o cantidades, PRIMERO pregunta si es un cambio a la ")
            append(b.ultimaCerrada?.substringBefore(' ') ?: "cotizacion anterior")
            append(" o una cotizacion nueva. Si es un cambio: cotizacion.solicitar_cambio (quoteId ")
            append(b.ultimaCerradaId).append(") o cotizacion.reabrir si ningun asesor la tomo. ")
            append("Si es nueva: cotizacion.nueva y despues cotizacion.agregar. No pidas direccion ni fecha antes de eso.")
            return@buildString
        }
        append("Cotizacion en curso:\n")
        val cliente = when {
            b?.customerName != null -> "${b.customerName} (customerId ${b.customerId}); ya identificado, no le pidas sus datos"
            b?.telefonoRevisado == true -> "no registrado con este numero; pide nombre y NIT (CF si no tiene) cuando lo indique tu estilo y registralo con cotizacion.cliente_nuevo"
            else -> "sin definir"
        }
        append("- cliente: ").append(cliente).append('\n')
        append("- documento: ")
        append(
            b?.quoteNumber?.let {
                "$it, abierto. cotizacion.agregar SUMA a este documento: si el cliente pide algo que parece otra " +
                    "compra, preguntale si va en $it o en una cotizacion nueva (cotizacion.nueva)"
            } ?: "aun no creado (la primera linea con cliente lo crea)",
        ).append('\n')
        val pendientes = b?.pendientes.orEmpty()
        if (pendientes.isNotEmpty()) {
            append("- lineas en espera de cliente: ")
            append(pendientes.joinToString("; ") { "${it.quantity.toPlainString()} × ${it.name} (productId ${it.productId})" })
            append(". Para cambiar una cantidad o quitarla: cotizacion.cantidad con su productId\n")
        }
        b?.diseno?.let { f ->
            append("- ficha de diseño: ").append(f.texto().ifBlank { "vacia" }).append('\n')
            f.productoId?.let { id ->
                append("  producto: ").append(f.productoNombre ?: "").append(" (productId ").append(id).append(')')
                if (f.productoPendiente) append(", pendiente de revision: sin precio, lo cotiza el asesor")
                append('\n')
            }
            if (f.renders > 0) {
                append("  imagenes de ejemplo enviadas: ").append(f.renders).append(" de ").append(playbook.imagenes.rendersMax)
                if (f.renderAprobado != null) append(" (el cliente ya aprobo una)")
                append('\n')
            }
            if (f.medidasSinConfirmar()) {
                append("  Las medidas NO estan confirmadas: muestraselas al cliente y, cuando diga que si, ")
                append("usa cotizacion.confirmar_medidas antes de agregarlas.\n")
            }
        }
        append("Checklist:\n")
        QuoteChecklist.calcular(b, playbook).forEach { item ->
            append(if (item.listo) "  [x] " else "  [ ] ").append(item.dato.etiqueta)
            if (item.dato.opcional) append(" (opcional)")
            item.valor?.takeIf { item.dato.origen != DatoRequerido.ORIGEN_SISTEMA }?.let { append(": ").append(it) }
            append('\n')
        }
        val faltan = QuoteChecklist.faltantes(b, playbook)
        append(
            if (faltan.isEmpty()) "Todo lo obligatorio esta completo: puedes ofrecer enviarla."
            else "Siguiente: consigue ${faltan.first().etiqueta.lowercase()}. No ofrezcas enviarla hasta completar el checklist.",
        )
    }

    private fun herramientas(contexto: ExecutionContext): String? {
        // Lo que se ofrece de verdad en este turno: concedido al agente, que el
        // canal no quita y que el ERP dejaria usar (ToolCatalog.availableFor).
        val disponibles = catalogo?.availableFor(contexto)?.map { it.name }?.toSet()
        val visibles = contexto.tools.filter { g ->
            if (disponibles != null) disponibles.any { g.matches(it) }
            else g.pattern.endsWith(".*") || contexto.toolFor(g.pattern) != null
        }
        val retenidas = catalogo?.withheldFor(contexto) ?: ToolCatalog.Retenidas()
        if (visibles.isEmpty() && retenidas.vacia()) return null
        val listado = visibles.joinToString("\n") { t ->
            val tope = t.maxAmount?.let { " (tope $it)" } ?: ""
            "- ${t.pattern} [${t.mode.name.lowercase()}]$tope"
        }
        // Tino decide cuando mandar sticker, pero sin una guia en el prompt
        // la descripcion de la herramienta sola se pierde entre las demas.
        val conSticker = disponibles?.contains(ToolCatalog.STICKER) ?: (contexto.toolFor(ToolCatalog.STICKER) != null)
        val stickers = if (conSticker) {
            "\nStickers (tino.sticker, como maximo uno por respuesta y nunca en mensajes seguidos):\n" +
                "- 'saludo' cuando el cliente saluda o inicia/retoma la conversacion.\n" +
                "- 'listo' cuando envias la cotizacion (cotizacion.enviar) o el cliente la aprueba.\n" +
                "- 'buscando' solo antes de una busqueda larga.\n" +
                "Llamalo junto con las demas herramientas del turno; no lo menciones en el texto."
        } else ""
        return "Herramientas disponibles:\n$listado\n" +
            "Antes de cualquier operacion de escritura muestra un resumen y espera confirmacion explicita." +
            conTarjeta(contexto, disponibles) + noDisponibles(retenidas) + stickers
    }

    /**
     * Las escrituras que se confirman con el boton de su tarjeta. La regla de
     * pedir confirmacion por escrito no va con ellas: el usuario confirmaria
     * dos veces. Tampoco el tope las detiene: si lo pasan, la tarjeta ofrece
     * pedir la autorizacion.
     */
    private fun conTarjeta(contexto: ExecutionContext, disponibles: Set<String>?): String {
        if (contexto.channel.kind !in EscrituraTools.CANALES_CON_PANEL) return ""
        val nombres = Escrituras.porNombre.keys.filter {
            if (disponibles != null) it in disponibles else contexto.toolFor(it) != null
        }
        if (nombres.isEmpty()) return ""
        return "\nExcepcion: " + nombres.joinToString(", ") + ". Estas se confirman con el boton de una tarjeta, no por escrito: " +
            "con los datos completos llama la herramienta de una vez, sin repetir los datos ni preguntar si confirma. " +
            "Si el monto pasa tu tope llamala igual: la tarjeta ofrece pedir la autorizacion. No digas que no puedes " +
            "ni que hay que pasarlo a otra persona antes de llamarla."
    }

    /**
     * Lo concedido que el ERP no dejaria usar ahora. Sin esto, si se lo piden,
     * el modelo no sabria por que no puede y lo intentaria por otro camino.
     */
    private fun noDisponibles(r: ToolCatalog.Retenidas): String = buildString {
        val siTeLoPiden = if (r.asistente) "dile al cliente que un asesor lo atendera" else null
        if (r.sinModulo.isNotEmpty()) {
            append("\nNo disponibles porque el plan de la empresa no incluye el modulo: ")
            append(r.sinModulo.joinToString(", ")).append(". Si te lo piden, ")
            append(siTeLoPiden ?: "explica que el plan de su empresa no lo incluye y que el administrador puede pedirlo a Stackline")
            append('.')
        }
        if (r.sinPermiso.isNotEmpty()) {
            append("\nNo disponibles porque ")
            append(if (r.asistente) "la empresa no se los permite al asistente: " else "el rol de esta persona no lo permite: ")
            append(r.sinPermiso.joinToString(", ")).append(". Si te lo piden, ")
            append(siTeLoPiden ?: "explica que su rol no lo permite y que se lo pida al administrador de su empresa")
            append('.')
        }
    }

    companion object {
        private const val TOOL_PRODUCTO_NUEVO = "cotizacion.producto_nuevo"
        /** Cuantos mensajes previos entran al prompt. */
        const val VENTANA = 8

        /** Un aviso del asesor deja de mostrarse al modelo a los 7 dias. */
        const val AVISO_VIGENTE_MS = 7L * 24 * 60 * 60 * 1000

        const val CANAL_WEB = "web"
    }
}

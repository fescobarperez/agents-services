package com.erp_maya.agent.tools.service

import com.erp_maya.agent.context.domain.ExecutionContext
import com.erp_maya.agent.context.domain.ToolMode
import com.erp_maya.agent.escritura.Escrituras
import com.erp_maya.agent.lectura.Lecturas
import com.erp_maya.agent.tools.domain.ToolDefinition
import com.erp_maya.agent.model.domain.ToolSchema
import com.erp_maya.agent.model.domain.ToolSchemaParam
import com.erp_maya.agent.tools.domain.ToolParameter
import com.erp_maya.agent.tools.domain.ToolRequirement
import com.erp_maya.agent.tools.domain.WriteSpec
import io.micronaut.core.annotation.Nullable
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * Catalogo de herramientas.
 *
 * Se construye una vez al arrancar y se comparte entre todas las
 * conversaciones; nunca uno por conversacion. Lo que cambia por agente no es
 * el catalogo sino QUE herramientas tiene concedidas, y eso se filtra contra
 * `ai_agent_tools`.
 */
@Singleton
class ToolCatalog @Inject constructor(
    /** Lo que puede quien opera el turno según el ERP; null (pruebas) = no se filtra por el ERP. */
    @param:Nullable private val capacidades: CapacidadesErp?,
) {

    constructor() : this(null)

    private val todas: List<ToolDefinition> =
        (definiciones() + Lecturas.TODAS.map { it.definicion() } + Escrituras.TODAS.map { it.definicion() })
            .map { it.copy(requires = requisitoDe(it.name)) }

    private fun definiciones(): List<ToolDefinition> = listOf(
        ToolDefinition(
            name = "productos.search",
            mode = ToolMode.READ,
            description = "Busca productos por nombre o SKU (ignora mayusculas y tildes). Usa palabras del nombre; si no hay resultados, prueba con un sinonimo o una palabra mas corta. " +
                "unitPrice es el precio publico por unidad; volumePrices, el que baja desde cierta cantidad: si el " +
                "cliente pide esa cantidad o mas, dale ese. Un cliente registrado puede tener otro precio: el suyo " +
                "es el que devuelve cotizacion.agregar.",
            parameters = listOf(
                ToolParameter("query", "string", true, "Texto a buscar"),
                ToolParameter("limit", "integer", false, "Maximo de resultados, por defecto 10"),
            ),
        ),
        ToolDefinition(
            name = "productos.stock",
            mode = ToolMode.READ,
            description = "Consulta la existencia disponible de un producto.",
            parameters = listOf(ToolParameter("productId", "integer", true, "Id del producto")),
        ),
        ToolDefinition(
            name = "clientes.find",
            mode = ToolMode.READ,
            description = "Busca un cliente por su numero de telefono.",
            parameters = listOf(ToolParameter("phone", "string", true, "Telefono del cliente")),
        ),
        ToolDefinition(
            name = "clientes.buscar",
            mode = ToolMode.READ,
            description = "Busca clientes por NIT (exacto) o por nombre (parcial). Devuelve id, nombre y NIT. " +
                "Si te dan NIT y nombre, busca primero por NIT; si no aparece, prueba por nombre.",
            parameters = listOf(
                ToolParameter("query", "string", true, "Un NIT o parte del nombre, no ambos juntos"),
            ),
        ),
        ToolDefinition(
            name = "cotizacion.cliente",
            mode = ToolMode.READ,
            description = "Fija el cliente de la cotizacion en curso (usa el id de clientes.buscar). " +
                "Si habia productos en espera, crea la cotizacion como prospecto.",
            parameters = listOf(ToolParameter("customerId", "integer", true, "Id del cliente")),
        ),
        ToolDefinition(
            name = "cotizacion.cliente_nuevo",
            mode = ToolMode.READ,
            description = "Registra como cliente a quien escribe y lo fija en la cotizacion. Solo si el cliente no " +
                "esta identificado. En WhatsApp su numero se toma de la conversacion; en el chat web pidelo y mandalo " +
                "en telefono. Si el NIT ya existe, usa ese cliente.",
            parameters = listOf(
                ToolParameter("nombre", "string", true, "Nombre completo o razon social"),
                ToolParameter("nit", "string", false, "NIT; CF si no tiene"),
                ToolParameter("telefono", "string", false, "Telefono de contacto (solo chat web; en WhatsApp se ignora)"),
            ),
        ),
        ToolDefinition(
            name = "cotizacion.plantilla",
            mode = ToolMode.READ,
            description = "Muestra la plantilla de calculo de un producto a la medida (pergola, deck…): que medidas " +
                "pide, las opciones de diseño con su beneficio y los paquetes (basica, recomendada, premium). Usala " +
                "antes de cotizar algo a la medida; si el producto no tiene plantilla, usa cotizacion.agregar.",
            parameters = listOf(
                ToolParameter("productId", "integer", true, "Id del producto (de productos.search)"),
            ),
        ),
        ToolDefinition(
            name = "cotizacion.agregar_plantilla",
            mode = ToolMode.READ,
            description = "Agrega a la cotizacion un producto calculado con su plantilla: el sistema calcula materiales " +
                "y precio con las medidas y opciones que eligio el cliente. Necesita cliente identificado. Usa los " +
                "code de cotizacion.plantilla. Las opciones que no mandes toman las del paquete o las de por defecto.",
            parameters = listOf(
                ToolParameter("productId", "integer", true, "Id del producto (el de cotizacion.plantilla)"),
                ToolParameter("medidas", "string", true, "Medidas por code, p. ej. 'ancho=3; largo=4.5; alto=2.5' (en la unidad de cada una)"),
                ToolParameter("opciones", "string", false, "Elecciones por code de opcion, p. ej. 'techo=shingle; cielo=regletas'"),
                ToolParameter("paquete", "string", false, "Code del paquete elegido (p. ej. recomendada)"),
                ToolParameter("cantidad", "number", false, "Cuantas unidades iguales (por defecto 1)"),
            ),
        ),
        ToolDefinition(
            name = "cotizacion.agregar",
            mode = ToolMode.READ,
            description = "Agrega un producto a la cotizacion en curso (queda como prospecto, no se envia). " +
                "Si ya estaba en la misma medida, suma la cantidad. Si aun no hay cliente, la linea espera y hay que " +
                "pedirlo. Si el producto tiene medidas (dimensions) y el cliente pide otras, pasalas en alto, ancho " +
                "y profundidad; si lo quiere en la medida estandar, omitelas. No calcules ni prometas el precio de " +
                "una medida especial: lo confirma el asesor.",
            parameters = listOf(
                ToolParameter("productId", "integer", true, "Id del producto (de productos.search)"),
                ToolParameter("quantity", "number", true, "Cantidad exacta que pidio el cliente (p. ej. 25), como numero"),
                ToolParameter("alto", "number", false, "Alto que pide el cliente, en la unidad del producto (p. ej. 2.0)"),
                ToolParameter("ancho", "number", false, "Ancho que pide el cliente"),
                ToolParameter("profundidad", "number", false, "Profundidad que pide el cliente"),
            ),
        ),
        ToolDefinition(
            name = "cotizacion.diseno",
            mode = ToolMode.READ,
            description = "Anota o corrige la ficha de diseño de lo que el cliente quiere (sobre todo cuando manda fotos " +
                "o pide algo a la medida): tipo, descripcion, material, acabado, medidas y detalles como aguas o " +
                "cubierta. Lo que no mandes se conserva. Si las medidas salen de una foto usa origen_medidas=foto " +
                "(quedan sin confirmar); si el cliente las dijo, origen_medidas=cliente.",
            parameters = listOf(
                ToolParameter("tipo", "string", false, "Que es: pergola, deck, mueble…"),
                ToolParameter("descripcion", "string", false, "Una o dos frases con lo que quiere"),
                ToolParameter("material", "string", false, "Material"),
                ToolParameter("acabado", "string", false, "Acabado o color"),
                ToolParameter("alto", "number", false, "Alto en metros"),
                ToolParameter("ancho", "number", false, "Ancho en metros"),
                ToolParameter("profundidad", "number", false, "Profundidad en metros"),
                ToolParameter("origen_medidas", "string", false, "foto (estimadas) o cliente (las dijo el cliente)"),
                ToolParameter("detalles", "string", false, "Otros datos como 'aguas=1; cubierta=teja'. Un valor vacio borra el dato"),
            ),
        ),
        ToolDefinition(
            name = "cotizacion.confirmar_medidas",
            mode = ToolMode.READ,
            description = "Marca como confirmadas las medidas de la ficha de diseño. Solo funciona si el cliente dijo " +
                "que si en su ultimo mensaje, despues de que le mostraste las medidas.",
        ),
        ToolDefinition(
            name = "cotizacion.producto_nuevo",
            mode = ToolMode.READ,
            description = "Registra un producto que el cliente pide y NO esta en el catalogo (buscalo antes con " +
                "productos.search). Basta con el nombre: queda sin precio y pendiente de que un asesor lo complete; " +
                "despues agregalo con cotizacion.agregar y la linea queda por cotizar.",
            parameters = listOf(
                ToolParameter("nombre", "string", true, "Nombre corto del producto, p. ej. 'Pergola de madera a 1 agua'"),
                ToolParameter("categoria", "string", false, "Linea de producto (categoria), si es clara; si no, omitela"),
            ),
        ),
        ToolDefinition(
            name = "cotizacion.render",
            mode = ToolMode.READ,
            description = "Genera una imagen de ejemplo de como quedaria lo que se cotiza, editando la foto del lugar " +
                "que mando el cliente. Usala cuando el cliente pida ver como quedaria, con la ficha de diseño completa " +
                "(tipo y medidas). Hay un limite de imagenes por cotizacion: junta todo antes de la primera. La imagen " +
                "llega aparte en unos segundos.",
            parameters = listOf(
                ToolParameter("foto", "integer", false, "Normalmente omitelo: se usa la foto mas reciente que mando el cliente. " +
                    "Solo indicalo si el cliente pide expresamente una foto anterior (1 = la mas vieja que se recuerda)"),
                ToolParameter("ajuste", "string", false, "El cambio que pidio el cliente respecto a la imagen anterior, si lo hay"),
            ),
        ),
        ToolDefinition(
            name = "cotizacion.aprobar_diseno",
            mode = ToolMode.READ,
            description = "El cliente dice que le gusta la ultima imagen de ejemplo: la anota como su diseño y la guarda " +
                "en la cotizacion para el asesor. Solo funciona si el cliente dijo que si en su ultimo mensaje.",
        ),
        ToolDefinition(
            name = "cotizacion.dato",
            mode = ToolMode.READ,
            description = "Guarda un dato que la cotizacion necesita (los pide el checklist de la cotizacion en " +
                "curso, p. ej. direccion de entrega). Usa exactamente la clave que indica el checklist.",
            parameters = listOf(
                ToolParameter("clave", "string", true, "Clave del dato, tal como aparece en el checklist"),
                ToolParameter("valor", "string", true, "Lo que dijo el cliente"),
            ),
        ),
        ToolDefinition(
            name = "cotizacion.listar",
            mode = ToolMode.READ,
            description = "Lista las cotizaciones del cliente identificado con su estado, si puede reabrirse y si " +
                "admite solicitudes de cambio. Usala cuando pregunte por una cotizacion anterior o quiera cambiarla.",
        ),
        ToolDefinition(
            name = "cotizacion.reabrir",
            mode = ToolMode.READ,
            description = "Reabre una cotizacion que el cliente ya habia terminado para modificarla. Solo si " +
                "cotizacion.listar dice puede_reabrirse=true y el cliente quiere modificarla (ver Confirmaciones). Si un " +
                "asesor ya la tomo, el sistema lo rechaza: usa cotizacion.solicitar_cambio.",
            parameters = listOf(ToolParameter("quoteId", "integer", true, "quoteId de cotizacion.listar")),
        ),
        ToolDefinition(
            name = "cotizacion.solicitar_cambio",
            mode = ToolMode.READ,
            description = "Registra un pedido de cambio sobre una cotizacion que ya revisa un asesor (no la " +
                "modifica: el asesor decide). Una llamada por cada cambio. tipo: agregar, quitar, cantidad, " +
                "descuento, condiciones u otro.",
            parameters = listOf(
                ToolParameter("quoteId", "integer", true, "quoteId de cotizacion.listar"),
                ToolParameter("tipo", "string", true, "agregar | quitar | cantidad | descuento | condiciones | otro"),
                ToolParameter("productId", "integer", false, "Producto (de productos.search) para agregar, quitar o cantidad"),
                ToolParameter("cantidad", "number", false, "Cantidad para agregar o la nueva cantidad"),
                ToolParameter("descuento", "number", false, "Porcentaje de descuento que pide el cliente"),
                ToolParameter("detalle", "string", false, "Lo que pidio el cliente, con sus palabras"),
            ),
        ),
        ToolDefinition(
            name = "cotizacion.aprobar",
            mode = ToolMode.READ,
            description = "El cliente aprueba por texto la cotizacion que su asesor le ENVIO (estado enviada). " +
                "Si Confirmaciones lo pide, antes confirma numero y total. El mensaje " +
                "que devuelve es el cierre: despues el proceso de cotizacion termino.",
            parameters = listOf(ToolParameter("quoteId", "integer", true, "quoteId de cotizacion.listar")),
        ),
        ToolDefinition(
            name = "cotizacion.rechazar",
            mode = ToolMode.READ,
            description = "El cliente rechaza por texto la cotizacion enviada (confirma antes solo si Confirmaciones lo pide). El motivo " +
                "es OPCIONAL: pasalo solo si el cliente lo dijo, nunca lo exijas.",
            parameters = listOf(
                ToolParameter("quoteId", "integer", true, "quoteId de cotizacion.listar"),
                ToolParameter("motivo", "string", false, "precio | plazo_entrega | compro_en_otro_lugar | ya_no_lo_necesita | otro"),
                ToolParameter("nota", "string", false, "Lo que dijo el cliente, con sus palabras"),
            ),
        ),
        ToolDefinition(
            name = "cotizacion.motivo_rechazo",
            mode = ToolMode.READ,
            description = "Guarda el motivo que el cliente cuenta DESPUES de haber rechazado una cotizacion.",
            parameters = listOf(
                ToolParameter("quoteId", "integer", true, "quoteId de la cotizacion rechazada"),
                ToolParameter("motivo", "string", false, "precio | plazo_entrega | compro_en_otro_lugar | ya_no_lo_necesita | otro"),
                ToolParameter("nota", "string", false, "Lo que dijo el cliente, con sus palabras"),
            ),
        ),
        ToolDefinition(
            name = "cotizacion.solicitudes",
            mode = ToolMode.READ,
            description = "Las solicitudes de cambio de una cotizacion con su estado, el motivo y lo que respondio el " +
                "asesor. Usala cuando el cliente pregunte que paso con lo que pidio o por que se rechazo.",
            parameters = listOf(ToolParameter("quoteId", "integer", true, "quoteId de cotizacion.listar")),
        ),
        ToolDefinition(
            name = "cotizacion.consultar",
            mode = ToolMode.READ,
            description = "Le pasa al asesor una pregunta del cliente sobre la respuesta a una solicitud (p. ej. por " +
                "que se rechazo) cuando el motivo registrado no le basta. El asesor responde por este medio.",
            parameters = listOf(
                ToolParameter("quoteId", "integer", true, "quoteId de la cotizacion"),
                ToolParameter("solicitudId", "integer", true, "solicitudId del aviso reciente o de cotizacion.solicitudes"),
                ToolParameter("tipo", "string", true, "Tipo de esa solicitud (agregar, quitar, cantidad, descuento…), para verificar que es la correcta"),
                ToolParameter("pregunta", "string", true, "Lo que pregunta el cliente, con sus palabras"),
            ),
        ),
        ToolDefinition(
            name = "cotizacion.nueva",
            mode = ToolMode.READ,
            description = "Deja la cotizacion en curso como esta y empieza una nueva para el mismo cliente. Usala " +
                "cuando el cliente pida algo que no va en la cotizacion abierta (pregunta antes si hay una).",
        ),
        ToolDefinition(
            name = "cotizacion.cantidad",
            mode = ToolMode.READ,
            description = "Cambia la cantidad de una linea de la cotizacion en curso, o de una linea en espera de " +
                "cliente; 0 la elimina. Si falla, la cantidad NO cambio: no digas que si.",
            parameters = listOf(
                ToolParameter("productId", "integer", false, "Id del producto de la linea; es lo que identifica a una linea en espera"),
                ToolParameter("lineId", "integer", false, "Id de la linea, si la cotizacion ya existe y lo tienes"),
                ToolParameter("quantity", "number", true, "Nueva cantidad (la total, no la diferencia)"),
            ),
        ),
        ToolDefinition(
            name = ENVIAR,
            mode = ToolMode.READ,
            description = "Da por terminada la cotizacion en curso (pasa a revision de un asesor) y le envia el PDF " +
                "preliminar al cliente. Usala SOLO con el checklist completo y segun Confirmaciones. Dile que " +
                "un agente de ventas la revisara y aprobara. Despues ya no la modificas: si quiere cambiarla, " +
                "cotizacion.reabrir (si nadie la tomo) o cotizacion.solicitar_cambio.",
        ),
        ToolDefinition(
            name = STICKER,
            mode = ToolMode.READ,
            description = "Envia un sticker animado de Tino junto a tu respuesta. Usalo SOLO en momentos clave y " +
                "como maximo uno por turno: 'saludo' al iniciar o retomar la conversacion con alguien; 'listo' al " +
                "crear la cotizacion o cerrar algo que el cliente pidio; 'buscando' solo si la busqueda sera larga " +
                "o compleja. No lo uses en respuestas rutinarias, ni repitas el mismo en mensajes seguidos.",
            parameters = listOf(
                ToolParameter("momento", "string", true, "Uno de: ${MOMENTOS_STICKER.joinToString(", ")}"),
            ),
        ),
        ToolDefinition(
            name = CONTACTO,
            mode = ToolMode.READ,
            description = "Registra a quien escribe como prospecto para que el equipo de ventas lo contacte. Usala " +
                "cuando la persona quiera una demo, una propuesta o hablar con alguien, y ya te haya dado su nombre y " +
                "al menos un telefono o un correo (pidelos con naturalidad, uno a la vez). En WhatsApp su numero se " +
                "toma de la conversacion. Si despues corrige o agrega datos, vuelve a llamarla: actualiza el mismo " +
                "prospecto. Nunca inventes datos. Al terminar, dile que el equipo lo contactara pronto.",
            parameters = listOf(
                ToolParameter("nombre", "string", true, "Nombre de la persona"),
                ToolParameter("telefono", "string", false, "Telefono de contacto"),
                ToolParameter("correo", "string", false, "Correo electronico"),
                ToolParameter("empresa", "string", false, "Empresa o negocio, si lo menciono"),
                ToolParameter("interes", "string", false, "Uno de: stackline, tino, software_a_medida, otro"),
                ToolParameter("mensaje", "string", false, "Resumen breve de lo que necesita, con sus palabras"),
                ToolParameter("demo", "boolean", false, "true si pidio una demo"),
            ),
        ),
        // ── Citas (Stackline Salud) ──────────────────────────────────────
        ToolDefinition(
            name = "citas.opciones",
            mode = ToolMode.READ,
            description = "Tipos de cita (con su duracion y precio) y profesionales de la clinica, y la fecha de hoy. " +
                "Usala antes de buscar horarios.",
        ),
        ToolDefinition(
            name = "citas.disponibilidad",
            mode = ToolMode.READ,
            description = "Horarios libres para un tipo de cita en un dia. Sin profesional, trae los de todos. Si ese " +
                "dia no hay, devuelve el dia libre mas cercano. Ofrece 2 o 3 horarios, no la lista completa.",
            parameters = listOf(
                ToolParameter("typeId", "integer", true, "Id del tipo de cita (de citas.opciones)"),
                ToolParameter("fecha", "string", true, "Dia en formato AAAA-MM-DD, o hoy / mañana"),
                ToolParameter("professionalId", "integer", false, "Id del profesional, si el paciente tiene preferencia"),
                ToolParameter("desde", "string", false, "Hora minima HH:mm (p. ej. 14:00 si prefiere la tarde)"),
            ),
        ),
        ToolDefinition(
            name = "citas.agendar",
            mode = ToolMode.READ,
            description = "Agenda la cita en un horario libre de citas.disponibilidad, SOLO despues de que el paciente " +
                "confirme dia, hora y tipo. Queda pendiente de que la clinica la confirme: diselo. Si es la primera " +
                "vez que agenda (o agenda para otra persona, como un hijo), manda el nombre completo del paciente.",
            parameters = listOf(
                ToolParameter("typeId", "integer", true, "Id del tipo de cita"),
                ToolParameter("professionalId", "integer", true, "Id del profesional"),
                ToolParameter("inicio", "string", true, "El valor 'inicio' del horario elegido en citas.disponibilidad"),
                ToolParameter("nombre", "string", false, "Nombre completo del paciente"),
                ToolParameter("motivo", "string", false, "Motivo de la consulta, con sus palabras y breve"),
                ToolParameter("telefono", "string", false, "Telefono del paciente (solo chat web; en WhatsApp se ignora)"),
                ToolParameter("followUpId", "integer", false, "Id del control que se agenda (del boton del recordatorio de control)"),
            ),
        ),
        ToolDefinition(
            name = "citas.mis_citas",
            mode = ToolMode.READ,
            description = "Proximas citas de quien escribe (y de quienes tienen su mismo numero), con su id.",
            parameters = listOf(
                ToolParameter("telefono", "string", false, "Telefono del paciente (solo chat web; en WhatsApp se ignora)"),
            ),
        ),
        ToolDefinition(
            name = "citas.reprogramar",
            mode = ToolMode.READ,
            description = "Mueve una cita a otro horario libre de citas.disponibilidad (mismo tipo de cita). Usala solo " +
                "cuando el paciente confirme el nuevo horario. Vuelve a quedar pendiente de confirmar por la clinica.",
            parameters = listOf(
                ToolParameter("citaId", "integer", true, "Id de la cita (de citas.mis_citas o del boton del recordatorio)"),
                ToolParameter("inicio", "string", true, "El valor 'inicio' del nuevo horario"),
                ToolParameter("professionalId", "integer", false, "Otro profesional; si no, el mismo"),
                ToolParameter("telefono", "string", false, "Telefono del paciente (solo chat web; en WhatsApp se ignora)"),
            ),
        ),
        ToolDefinition(
            name = "citas.cancelar",
            mode = ToolMode.READ,
            description = "Cancela una cita. Pregunta antes si esta seguro y ofrece reprogramarla en su lugar.",
            parameters = listOf(
                ToolParameter("citaId", "integer", true, "Id de la cita"),
                ToolParameter("motivo", "string", false, "Motivo, si lo dijo"),
                ToolParameter("telefono", "string", false, "Telefono del paciente (solo chat web; en WhatsApp se ignora)"),
            ),
        ),
        ToolDefinition(
            name = "citas.confirmar",
            mode = ToolMode.READ,
            description = "Confirma la asistencia del paciente a una cita (cuando responde que si va).",
            parameters = listOf(
                ToolParameter("citaId", "integer", true, "Id de la cita"),
                ToolParameter("telefono", "string", false, "Telefono del paciente (solo chat web; en WhatsApp se ignora)"),
            ),
        ),
        // ── Insumos e inventario (personal de la clinica) ────────────────
        // Solo leen. Quien las usa se concede en la consola; los pacientes de
        // un lote los entrega el ERP solo si el token tiene clinical_record.
        ToolDefinition(
            name = "insumos.stock",
            mode = ToolMode.READ,
            description = "Existencia de un insumo o producto por sucursal, consultorio y lote, con su vencimiento. " +
                "Busca por nombre o SKU (query) o por productId. 'disponible' es lo que se puede usar; lo vencido o en " +
                "cuarentena sale aparte en 'noDisponible' y nunca se ofrece.",
            parameters = listOf(
                ToolParameter("query", "string", false, "Nombre o SKU del insumo, p. ej. 'jeringa 5 ml'"),
                ToolParameter("productId", "integer", false, "Id del producto, si ya lo tienes"),
            ),
        ),
        ToolDefinition(
            name = "insumos.por_vencer",
            mode = ToolMode.READ,
            description = "Lotes con existencia vencidos o por vencer, con su sucursal y consultorio. Sin dias usa la " +
                "anticipacion que configuro la clinica en sus alertas; con dias, los que vencen en esos dias o menos.",
            parameters = listOf(
                ToolParameter("dias", "integer", false, "Dias de anticipacion, solo si el usuario los pide (p. ej. 30)"),
                ToolParameter("query", "string", false, "Filtra por nombre, SKU o codigo de lote"),
            ),
        ),
        ToolDefinition(
            name = "insumos.trazabilidad",
            mode = ToolMode.READ,
            description = "Trazabilidad de un lote por su codigo: producto, vencimiento, lo que queda, sus entradas y " +
                "salidas y a que pacientes se aplico, si el usuario tiene permiso de expediente clinico (si no, " +
                "'pacientes' viene vacio con una nota: dilo, no lo supongas).",
            parameters = listOf(
                ToolParameter("lote", "string", true, "Codigo del lote tal como aparece en la caja o el frasco"),
                ToolParameter("productId", "integer", false, "Id del producto, si el codigo se repite entre productos"),
            ),
        ),
        ToolDefinition(
            name = "insumos.sugerir_compra",
            mode = ToolMode.READ,
            description = "Que insumos reponer: los que estan bajo el minimo o en el punto de reorden en cada sucursal y " +
                "consultorio, cuanto pedir, cuanto se uso en los ultimos dias y para cuantos dias alcanza. No crea ninguna orden.",
            parameters = listOf(
                ToolParameter("dias", "integer", false, "Dias de consumo a considerar (por defecto 30)"),
                ToolParameter("query", "string", false, "Filtra por nombre o SKU"),
            ),
        ),
        ToolDefinition(
            name = "insumos.consumo_preview",
            mode = ToolMode.READ,
            description = "Arma, SIN guardar nada, el registro de insumos usados en una cita: de que lote saldria cada uno " +
                "(el que vence primero), lo disponible, el precio que se cobra y el costo. Muestraselo al usuario y pidele " +
                "confirmacion; despues usa insumos.consumo con EXACTAMENTE los mismos argumentos. Identifica la cita con " +
                "citaId o con el nombre del paciente (cita atendida hoy). Los productId salen de insumos.stock.",
            parameters = listOf(
                ToolParameter("citaId", "integer", false, "Id de la cita, si lo sabes"),
                ToolParameter("paciente", "string", false, "Nombre del paciente con cita atendida hoy, si no tienes citaId"),
                ToolParameter("insumos", "array", true, "Insumos con productId y cantidad, p. ej. [{productId: 5, cantidad: 2}]"),
            ),
        ),
        ToolDefinition(
            name = "insumos.consumo",
            mode = ToolMode.WRITE,
            description = "Agrega a la lista de insumos de la cita lo que mostraste con insumos.consumo_preview, con los mismos " +
                "argumentos, solo despues de que el usuario confirme en su mensaje. No cierra la lista: la existencia sale " +
                "cuando alguien la cierra en el ERP. Cada insumo registrado se cobra al facturar.",
            parameters = listOf(
                ToolParameter("citaId", "integer", false, "El mismo de la previsualizacion"),
                ToolParameter("paciente", "string", false, "El mismo de la previsualizacion"),
                ToolParameter("insumos", "array", true, "Los mismos de la previsualizacion"),
            ),
            // El monto es el costo al promedio: el tope que se ponga en la consola limita
            // cuanto puede registrar TINO sin que lo haga una persona.
            write = WriteSpec(previewTool = "insumos.consumo_preview", amountKey = "costo"),
        ),
        ToolDefinition(
            name = "compras.leer_factura",
            mode = ToolMode.READ,
            description = "Lee la factura de COMPRA (foto o PDF) que el usuario adjunto en el chat y la deja en revision en " +
                "el panel, SIN registrar nada: proveedor (lo reconoce por NIT o lo propone nuevo), cada renglon con el " +
                "producto del inventario que le corresponde (o propone crearlo), impuestos y total calculados por el ERP. " +
                "Usala cuando el usuario adjunte una factura o te pida registrar una compra con su foto o PDF. Despues resume " +
                "lo leido, señala lo dudoso y pregunta si la registras.",
            parameters = listOf(
                ToolParameter("adjunto", "integer", false, "Numero del adjunto (#n); sin el, el ultimo archivo adjunto"),
                ToolParameter("nota", "string", false, "Lo que el usuario dijo de la factura, si ayuda a leerla"),
            ),
        ),
        ToolDefinition(
            name = "compras.ajustar",
            mode = ToolMode.READ,
            description = "Corrige la compra en revision con lo que diga el usuario, sin registrarla, y actualiza el panel. " +
                "Por renglon (linea = numero de la lista): producto_id para asignarle un producto existente (de los " +
                "candidatos o de productos.search), crear_producto con el nombre para darlo de alta, omitir=true para que " +
                "no entre a bodega, cantidad, precio_unitario, lote y vence. De la factura: proveedor (proveedor_id, o " +
                "nombre y NIT si es nuevo), documento, autorizacion, fecha, vencimiento y sucursal_id.",
            parameters = listOf(
                ToolParameter("linea", "integer", false, "Numero del renglon a corregir (1 = el primero)"),
                ToolParameter("producto_id", "integer", false, "Producto existente para ese renglon"),
                ToolParameter("crear_producto", "string", false, "Nombre del producto nuevo para ese renglon"),
                ToolParameter("omitir", "boolean", false, "true: el renglon no entra a inventario"),
                ToolParameter("cantidad", "number", false, "Cantidad del renglon"),
                ToolParameter("precio_unitario", "number", false, "Precio unitario tal como viene en la factura"),
                ToolParameter("lote", "string", false, "Lote del renglon"),
                ToolParameter("vence", "string", false, "Vencimiento del lote, AAAA-MM-DD"),
                ToolParameter("proveedor_id", "integer", false, "Proveedor existente"),
                ToolParameter("proveedor_nombre", "string", false, "Nombre del proveedor (nuevo o para buscarlo)"),
                ToolParameter("proveedor_nit", "string", false, "NIT del proveedor nuevo"),
                ToolParameter("documento", "string", false, "Serie-numero de la factura"),
                ToolParameter("autorizacion", "string", false, "Numero de autorizacion FEL"),
                ToolParameter("fecha", "string", false, "Fecha de la factura, AAAA-MM-DD"),
                ToolParameter("vencimiento", "string", false, "Fecha de pago, AAAA-MM-DD"),
                ToolParameter("sucursal_id", "integer", false, "Sucursal a la que entra la mercaderia"),
            ),
        ),
        ToolDefinition(
            name = "compras.registrar",
            mode = ToolMode.WRITE,
            description = "Registra en el ERP la compra en revision tal como se mostro: da de alta el proveedor y los " +
                "productos nuevos, ingresa la mercaderia a bodega (costo y lotes) y crea la cuenta por pagar. Solo despues " +
                "de que el usuario confirme en su mensaje y en un turno posterior a la vista previa. No lleva argumentos.",
            // El monto es el total de la factura segun el ERP: el tope que se ponga en la
            // consola limita cuanto puede registrar TINO sin que lo haga una persona.
            write = WriteSpec(previewTool = "compras.leer_factura", amountKey = "total"),
        ),
        ToolDefinition(
            name = "empresa.get",
            mode = ToolMode.READ,
            description = "Devuelve moneda, impuesto y estado de la empresa.",
        ),
        ToolDefinition(
            name = "cotizaciones.preview",
            mode = ToolMode.READ,
            description = "Calcula el total de una cotizacion sin emitirla. " +
                "Es obligatorio mostrarla al cliente antes de emitir.",
            parameters = listOf(
                ToolParameter("customerId", "integer", false, "Id del cliente"),
                ToolParameter("lines", "array", true, "Lineas con productId y quantity"),
            ),
        ),
        ToolDefinition(
            name = "cotizaciones.issue",
            mode = ToolMode.WRITE,
            description = "Emite la cotizacion previamente mostrada y confirmada por el cliente.",
            parameters = listOf(
                ToolParameter("customerId", "integer", false, "Id del cliente"),
                ToolParameter("lines", "array", true, "Lineas con productId y quantity"),
                ToolParameter("total", "number", true, "Total confirmado, debe coincidir con el preview"),
            ),
            write = WriteSpec(previewTool = "cotizaciones.preview", amountKey = "total", amountInCall = true, companyLimit = true),
        ),

        // ── planificador por presupuesto (canal planner) ──
        // Cambian la sesion del planificador, no el ERP: el precio sale de la
        // vista previa y nada se emite. Por eso son de lectura para la compuerta.
        ToolDefinition(
            name = "planificador.tipo",
            mode = ToolMode.READ,
            description = "Lo que se puede elegir en un tipo de proyecto del planificador: medidas (code, unidad, minimo, " +
                "maximo, por defecto), opciones de diseño con sus elecciones y paquetes. Usa sus code en planificador.opcion.",
            parameters = listOf(ToolParameter("tipo", "string", true, "Code del tipo de proyecto (p. ej. pergola)")),
        ),
        ToolDefinition(
            name = "planificador.producto",
            mode = ToolMode.READ,
            description = "Marca el producto (o tipo de proyecto) que el visitante eligió, aunque todavía falten medidas u otro dato " +
                "para armar la propuesta. Desde ese momento puede pasar con un asesor si quiere. Si ya puedes armar la propuesta, " +
                "usa planificador.opcion directamente.",
            parameters = listOf(ToolParameter("tipo", "string", true, "Code del tipo de proyecto o del producto (p. ej. p7)")),
        ),
        ToolDefinition(
            name = "planificador.productos",
            mode = ToolMode.READ,
            description = "Sin categoria: las categorias del planificador. Con categoria: sus productos (tipo, nombre, precio " +
                "de referencia por unidad y de que se trata). Para armar una opcion de un producto usa su tipo (p. ej. p7) " +
                "en planificador.opcion.",
            parameters = listOf(ToolParameter("categoria", "integer", false, "Id de la categoria")),
        ),
        ToolDefinition(
            name = "planificador.catalogo",
            mode = ToolMode.READ,
            description = "Muestra el catalogo en la pantalla del visitante cuando pregunta que opciones o productos hay " +
                "(o por un tipo de producto), filtrado por lo que busca; sin busqueda, todo el catalogo por categorias. " +
                "Devuelve lo que quedo en pantalla para que lo comentes en una o dos frases, sin listarlo.",
            parameters = listOf(
                ToolParameter("busqueda", "string", false, "Lo que busca, en pocas palabras (p. ej. 'pérgola de madera'); vacio = todo"),
                ToolParameter("categoria", "integer", false, "Id de la categoria, si pregunta por una"),
            ),
        ),
        ToolDefinition(
            name = "planificador.opcion",
            mode = ToolMode.READ,
            description = "Crea una opcion nueva (A, B, C…) con su precio total real y el semaforo contra el presupuesto. " +
                "La primera nace de la idea del visitante; cada cambio que pida crea otra a partir de la que esta viendo " +
                "(desde=letra) sin borrar las anteriores. Manda solo lo que cambia: lo demas se queda como en la opcion " +
                "de origen o por defecto.",
            parameters = listOf(
                ToolParameter("desde", "string", false, "Letra de la opcion de la que parte (la activa, si es un cambio). Solo una del producto elegido; si no tiene, vacio"),
                ToolParameter("tipo", "string", false, "Code del tipo de proyecto o del producto (p. ej. p7); por defecto el de la sesion"),
                ToolParameter("medidas", "string", false, "Medidas por code, p. ej. 'ancho=4; profundidad=3; alto=2.4'. " +
                    "En un producto que se vende por m², ancho y profundidad dan el area (la cantidad)"),
                ToolParameter("opciones", "string", false, "Elecciones por code de opcion, p. ej. 'techo=dos_aguas; cubierta=teja'"),
                ToolParameter("paquete", "string", false, "Code del paquete (p. ej. premium); vacio lo quita"),
                ToolParameter("cantidad", "number", false, "Cuantas unidades iguales (por defecto 1)"),
                ToolParameter("titulo", "string", false, "Titulo corto de la opcion, si el de por defecto no la describe bien"),
                ToolParameter("cambios", "string", false, "Cambios que pide y que la plantilla no tiene (o el producto no tiene " +
                    "plantilla), p. ej. 'techo de shingle café'; varios separados por ';'. Se suman a los de la opcion de origen, " +
                    "se dibujan en el render y no cambian el total: su precio lo confirma un asesor"),
            ),
        ),
        ToolDefinition(
            name = "planificador.activar",
            mode = ToolMode.READ,
            description = "Vuelve a una opcion que ya existe (p. ej. 'volvamos a la A'): queda activa y los cambios siguientes parten de ella.",
            parameters = listOf(ToolParameter("letra", "string", true, "Letra de la opcion")),
        ),
        ToolDefinition(
            name = "planificador.render",
            mode = ToolMode.READ,
            description = "Pide el render (imagen ilustrativa) de una opcion cuando el visitante lo pide en el chat; " +
                "es lo mismo que el boton «Ver render». Si la opcion ya tiene render, hace otra imagen (p. ej. ya sobre la foto de su espacio). " +
                "Cada render cuenta contra el tope del diseño: no lo uses sin que lo pida. Llega en unos segundos.",
            parameters = listOf(ToolParameter("letra", "string", true, "Letra de la opcion (la activa, si no dice otra)")),
        ),
        ToolDefinition(
            name = "planificador.presupuesto",
            mode = ToolMode.READ,
            description = "Guarda el monto total que el visitante quiere invertir cuando lo dice en el chat. Recalcula el semaforo de todas las opciones.",
            parameters = listOf(ToolParameter("monto", "number", true, "Monto total, solo el numero (p. ej. 20000)")),
        ),
        ToolDefinition(
            name = "planificador.anotar",
            mode = ToolMode.READ,
            description = "Anota un detalle del proyecto que NO cambia el precio (uso, ubicacion, gustos). Un valor vacio lo borra.",
            parameters = listOf(
                ToolParameter("clave", "string", true, "Clave corta en minusculas, p. ej. uso; las medidas del espacio van con clave medidas"),
                ToolParameter("valor", "string", false, "Lo que dijo el visitante, p. ej. Patio trasero"),
            ),
        ),
        ToolDefinition(
            name = "planificador.preguntar",
            mode = ToolMode.READ,
            description = "Pone botones de respuesta rapida bajo tu mensaje. Con opcion (code de una opcion de diseño) " +
                "muestra sus elecciones y al tocar una se crea la opcion con ese cambio, sin que escriba. Con " +
                "respuestas, textos cortos separados por ';'. Usa uno de los dos.",
            parameters = listOf(
                ToolParameter("opcion", "string", false, "Code de la opcion de diseño a elegir (p. ej. techo)"),
                ToolParameter("respuestas", "string", false, "Respuestas cortas separadas por ';' (maximo 3)"),
            ),
        ),
    )

    private val porNombre = todas.associateBy { it.name }

    fun byName(name: String): ToolDefinition? = porNombre[name]

    /** La escritura que se previsualiza con esta herramienta, si alguna. */
    fun writeForPreview(previewTool: String): ToolDefinition? = todas.firstOrNull { it.write?.previewTool == previewTool }

    /** Todas las herramientas que el codigo sabe ejecutar (la consola elige cuales concede). */
    fun all(): List<ToolDefinition> = todas

    /** Los esquemas que se le declaran al proveedor del modelo. */
    fun schemasFor(contexto: ExecutionContext): List<ToolSchema> =
        availableFor(contexto).map { d ->
            ToolSchema(
                name = d.name,
                description = d.description,
                parameters = d.parameters.map { ToolSchemaParam(it.name, it.type, it.required, it.description) },
            )
        }

    /**
     * Las que se le ofrecen al modelo en este turno: concedidas al agente (el
     * tipo, menos lo que quita la empresa y lo que quita el canal en la
     * consola) y que el ERP dejaría usar a quien opera el turno (el módulo en
     * el plan y, si la empresa ya aplica permisos, el permiso del rol).
     */
    fun availableFor(contexto: ExecutionContext): List<ToolDefinition> {
        val puede = capacidades?.actuales(contexto.tenantId)
        return todas.filter { contexto.toolFor(it.name) != null && (puede == null || puede.permite(it.requires)) }
    }

    /**
     * Las concedidas que el ERP no dejaría usar en este turno, con el motivo,
     * para que el modelo sepa explicarlo si se las piden.
     */
    fun withheldFor(contexto: ExecutionContext): Retenidas {
        val puede = capacidades?.actuales(contexto.tenantId) ?: return Retenidas()
        val concedidas = todas.filter { contexto.toolFor(it.name) != null && !puede.permite(it.requires) }
        val (plan, permiso) = concedidas.partition { !puede.tieneModulo(it.requires) }
        return Retenidas(plan.map { it.name }, permiso.map { it.name }, puede.esAsistente())
    }

    /** Lo que no se ofrece: por el plan de la empresa o por el rol de quien opera. */
    data class Retenidas(
        val sinModulo: List<String> = emptyList(),
        val sinPermiso: List<String> = emptyList(),
        /** Quien opera es el asistente con clientes, no una persona de la empresa. */
        val asistente: Boolean = false,
    ) {
        fun vacia(): Boolean = sinModulo.isEmpty() && sinPermiso.isEmpty()
    }

    companion object {
        const val STICKER = "tino.sticker"
        const val CONTACTO = "contacto.registrar"
        const val ENVIAR = "cotizacion.enviar"
        const val RENDER = "cotizacion.render"
        const val APROBAR_DISENO = "cotizacion.aprobar_diseno"
        val MOMENTOS_STICKER = listOf("saludo", "listo", "buscando")

        // ── Lo que exige el ERP (espejo de ModuleCatalog y PermissionCatalog) ──

        private fun req(module: String?, vararg anyOf: String) = ToolRequirement(module, anyOf.toList())

        /** GET /api/clients…: los datos de clientes los lee cualquier pantalla que los usa. */
        private val VER_CLIENTES = req(
            null, "clients|ver", "pos|ver", "billing|ver", "returns|ver", "quotes|ver", "projects|ver",
            "cxc|ver", "loyalty|ver", "reports|ver", "patients|ver", "agenda|ver", "salud_billing|ver",
        )
        private val VER_COTIZACIONES = req("quotes", "quotes|ver", "projects|ver", "clients|ver", "reports|ver")
        private val CREAR_COTIZACIONES = req("quotes", "quotes|crear", "projects|crear")
        private val EDITAR_COTIZACIONES = req("quotes", "quotes|editar")
        private val VER_AGENDA = req("salud", "agenda|ver")
        private val VER_COMPRAS = req("purchases", "purchases|ver", "cxp|ver")

        /**
         * Por herramienta, o por familia con `prefijo.*`; lo exacto manda.
         * Las que no aparecen solo leen catálogo, existencias o datos de la
         * empresa, que cualquier usuario puede ver, o no tocan el ERP.
         */
        private val REQUISITOS: Map<String, ToolRequirement> = mapOf(
            "clientes.find" to VER_CLIENTES,
            "clientes.buscar" to VER_CLIENTES,
            CONTACTO to req(null, "clients|crear"),
            // El borrador de cotización termina creando la cotización en el ERP.
            "cotizacion.*" to CREAR_COTIZACIONES,
            "cotizacion.listar" to VER_COTIZACIONES,
            "cotizacion.consultar" to VER_COTIZACIONES,
            "cotizacion.solicitudes" to VER_COTIZACIONES,
            "cotizacion.reabrir" to EDITAR_COTIZACIONES,
            "cotizacion.solicitar_cambio" to EDITAR_COTIZACIONES,
            "cotizacion.aprobar" to EDITAR_COTIZACIONES,
            "cotizacion.rechazar" to EDITAR_COTIZACIONES,
            "cotizacion.motivo_rechazo" to EDITAR_COTIZACIONES,
            "cotizaciones.preview" to VER_COTIZACIONES,
            "cotizaciones.issue" to CREAR_COTIZACIONES,
            "citas.*" to VER_AGENDA,
            "citas.agendar" to req("salud", "agenda|crear"),
            "citas.reprogramar" to req("salud", "agenda|editar"),
            "citas.cancelar" to req("salud", "agenda|editar"),
            "citas.confirmar" to req("salud", "agenda|editar"),
            "insumos.consumo_preview" to req("salud", "salud_supplies|crear"),
            "insumos.consumo" to req("salud", "salud_supplies|crear"),
            "compras.*" to VER_COMPRAS,
            "compras.registrar" to req("purchases", "purchases|crear"),
            "planificador.opcion" to VER_COTIZACIONES,
        )

        internal fun requisitoDe(nombre: String): ToolRequirement? =
            // Cada lectura de la fase 2 declara el suyo; ningun comodin lo pisa.
            if (Lecturas.es(nombre)) Lecturas.porNombre(nombre)?.requisito
            else if (Escrituras.es(nombre)) Escrituras.porNombre[nombre]?.requisito
            else REQUISITOS[nombre] ?: REQUISITOS.entries
                .filter { it.key.endsWith(".*") && nombre.startsWith(it.key.dropLast(1)) }
                .maxByOrNull { it.key.length }?.value
    }
}

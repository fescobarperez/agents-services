package com.erp_maya.agent.lectura

/**
 * Deja una respuesta del ERP del tamaño que le sirve al modelo.
 *
 * Las pantallas del ERP piden mucho mas de lo que hace falta para contestar
 * una pregunta, y cada caracter que llega al modelo cuesta y lo distrae. Sin
 * conocer cada respuesta: aplana las paginas a `total` + `items`, limita las
 * listas y los textos, y quita lo vacio y lo que no le toca ver (ids de
 * empresa, hashes, tokens, archivos en base64).
 */
object RecorteLectura {

    /** Elementos de una lista dentro de un registro (lineas de una venta, por ejemplo). */
    const val MAX_ANIDADOS = 10
    /** En un solo registro o un reporte, donde todas las filas cuentan. */
    const val MAX_ANIDADOS_DETALLE = 60
    const val MAX_TEXTO = 300
    /** Un texto mas largo que esto no es para leerlo (base64, HTML): se omite. */
    const val MAX_TEXTO_CRUDO = 2_000
    const val MAX_PROFUNDIDAD = 5
    /** Tope aproximado de lo que se le entrega al modelo en una lectura. */
    const val MAX_CARACTERES = 12_000

    private val CLAVES_INTERNAS = setOf("companyid", "tenantid", "version", "pageable", "sort")
    private val CLAVES_SECRETAS = listOf("password", "secret", "token", "hash", "apikey", "credential")
    private val CLAVES_TOTAL = listOf("totalSize", "totalElements")

    /**
     * @param lista la lectura devuelve varios registros: se entregan como `items`.
     * @param limite cuantos registros entregar a lo mas.
     */
    fun recortar(crudo: Any?, lista: Boolean, limite: Int, recientesPor: String? = null): Any? {
        val (todos, total) = registrosDe(crudo) ?: return detalle(crudo)
        val registros = if (recientesPor == null) todos else todos.sortedWith(masReciente(recientesPor))
        // Una lectura que no es lista y aun asi devuelve varios: se entregan igual, como items.
        val tope = if (lista) limite else Lectura.LIMITE_MAXIMO
        var cuantos = minOf(tope, registros.size)
        var items = registros.take(cuantos).mapNotNull { limpiar(it, 1) }
        // Si aun asi es demasiado, se entregan menos y se dice.
        while (cuantos > 3 && tamano(items) > MAX_CARACTERES) {
            cuantos = maxOf(3, cuantos / 2)
            items = items.take(cuantos)
        }
        val resultado = LinkedHashMap<String, Any?>()
        resultado["total"] = total ?: registros.size
        resultado["mostrando"] = items.size
        resultado["items"] = items
        if ((total ?: registros.size) > items.size) {
            resultado["nota"] = "Hay mas registros de los que se muestran. Pide un limite mayor (maximo ${Lectura.LIMITE_MAXIMO}) " +
                "o, si la herramienta lo permite, filtra."
        }
        return resultado
    }

    /**
     * Un solo registro o un reporte (estado de resultados, antiguedad de
     * saldos): sus listas pueden ser largas y todas cuentan, asi que se deja
     * pasar mas; si con eso se pasa del tope, se corta como cualquier otra.
     */
    private fun detalle(crudo: Any?): Any {
        val amplio = limpiar(crudo, 0, MAX_ANIDADOS_DETALLE) ?: return VACIO
        if (tamano(amplio) <= MAX_CARACTERES) return amplio
        return limpiar(crudo, 0) ?: VACIO
    }

    /** La lista de registros y el total que dice el ERP; null si la respuesta no es una lista. */
    private fun registrosDe(crudo: Any?): Pair<List<Any?>, Int?>? = when (crudo) {
        is List<*> -> crudo to null
        is Map<*, *> -> {
            val contenido = crudo["content"]
            if (contenido is List<*>) {
                val total = CLAVES_TOTAL.firstNotNullOfOrNull { (crudo[it] as? Number)?.toInt() }
                contenido to total
            } else {
                null
            }
        }
        else -> null
    }

    /** Quita lo vacio, lo interno y lo secreto; corta listas, textos y profundidad. */
    fun limpiar(valor: Any?, profundidad: Int, maxAnidados: Int = MAX_ANIDADOS): Any? = when (valor) {
        null -> null
        is String -> when {
            valor.isBlank() -> null
            valor.length > MAX_TEXTO_CRUDO -> OMITIDO
            valor.length > MAX_TEXTO -> valor.take(MAX_TEXTO) + "…"
            else -> valor
        }
        is Map<*, *> -> if (profundidad > MAX_PROFUNDIDAD) {
            CORTADO
        } else {
            val limpio = LinkedHashMap<String, Any?>()
            valor.forEach { (k, v) ->
                val clave = k?.toString() ?: return@forEach
                if (!visible(clave)) return@forEach
                limpiar(v, profundidad + 1, maxAnidados)?.let { limpio[clave] = it }
            }
            limpio.ifEmpty { null }
        }
        is List<*> -> if (profundidad > MAX_PROFUNDIDAD) {
            CORTADO
        } else {
            val limpios = valor.take(maxAnidados).mapNotNull { limpiar(it, profundidad + 1, maxAnidados) }
            when {
                limpios.isEmpty() -> null
                valor.size > maxAnidados -> limpios + "… y ${valor.size - maxAnidados} mas"
                else -> limpios
            }
        }
        else -> valor
    }

    private fun visible(clave: String): Boolean {
        val c = clave.lowercase()
        return c !in CLAVES_INTERNAS && CLAVES_SECRETAS.none { c.contains(it) }
    }

    /** Tamaño aproximado en caracteres, sin serializar. */
    fun tamano(valor: Any?): Int = when (valor) {
        null -> 4
        is String -> valor.length + 2
        is Map<*, *> -> valor.entries.sumOf { (k, v) -> k.toString().length + 4 + tamano(v) } + 2
        is List<*> -> valor.sumOf { tamano(it) + 1 } + 2
        else -> valor.toString().length
    }

    /** De mayor a menor por un campo (fechas ISO o numeros); sin el campo, al final. */
    private fun masReciente(campo: String): Comparator<Any?> = Comparator { a, b ->
        val va = (a as? Map<*, *>)?.get(campo)
        val vb = (b as? Map<*, *>)?.get(campo)
        when {
            va == null && vb == null -> 0
            va == null -> 1
            vb == null -> -1
            va is Number && vb is Number -> vb.toDouble().compareTo(va.toDouble())
            else -> vb.toString().compareTo(va.toString())
        }
    }

    private const val OMITIDO = "[omitido: contenido largo]"
    private const val CORTADO = "[…]"
    private val VACIO = mapOf("nota" to "El ERP no devolvio datos para esta consulta.")
}

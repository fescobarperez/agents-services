package com.erp_maya.agent.channel.planner

import java.text.Normalizer

/**
 * Buscar en el catalogo del planificador por lo que el visitante pide
 * («pérgolas de madera»): sin mayusculas ni tildes, palabra por palabra y por
 * el comienzo de cada palabra (así «pérg» ya encuentra «Pérgola» y
 * «pérgolas» tambien). El widget hace lo mismo en el navegador mientras el
 * visitante escribe (planner.js, `buscar`): si cambia una, cambia la otra.
 *
 * Gana el producto que cumple mas palabras de la busqueda; entre esos, el que
 * las tiene en el nombre o la categoria antes que solo en su descripcion.
 */
object PlannerBusqueda {

    /** Palabras sin contenido para buscar (articulos, preposiciones, verbos de pedir). Son del idioma, no del negocio. */
    private val VACIAS = setOf(
        // Las de 2 letras solo cuentan en el buscador del widget (aqui se busca desde 3), pero las listas van iguales.
        "de", "la", "el", "en", "un", "al", "lo", "se", "mi", "tu", "su", "es", "no", "si", "le", "ya",
        "of", "in", "on", "to", "an", "or", "is", "it", "my", "at", "by",
        "los", "las", "una", "uno", "unos", "unas", "del", "con", "sin", "para", "por", "que", "como", "mas", "muy",
        "hay", "son", "sus", "tus", "mis", "este", "esta", "estos", "estas", "ese", "esa", "algo", "algun", "alguna",
        "otro", "otra", "otros", "otras", "tipo", "tipos",
        "tienen", "tiene", "tengo", "quiero", "queria", "busco", "necesito", "me", "puedo", "pueden", "ver", "venden",
        "the", "and", "for", "with", "you", "your", "have", "what", "any", "some", "want", "need", "show",
        "other", "others", "type", "types", "kind", "kinds",
    )

    /** «Pérgola» → «pergola». */
    fun normalizar(texto: String): String =
        Normalizer.normalize(texto.lowercase(), Normalizer.Form.NFD).replace(MARCAS, "")

    private fun palabras(texto: String): List<String> = normalizar(texto).split(NO_LETRA).filter { it.isNotEmpty() }

    /** Las palabras de la busqueda que sirven para buscar: de 3 letras o mas y con contenido. */
    fun terminos(texto: String): List<String> = palabras(texto).filter { it.length >= 3 && it !in VACIAS }.distinct()

    /** La palabra buscada coincide con una del producto por su comienzo (o el plural con el singular). */
    private fun coincide(t: String, palabra: String): Boolean =
        palabra.startsWith(t) || (palabra.length >= 4 && t.startsWith(palabra) && t.substring(palabra.length) in PLURAL)

    /** Lo que agrega el plural: «pergolas» encuentra «pergola», pero «tecazz» no encuentra «teca». */
    private val PLURAL = setOf("s", "es")

    /**
     * Los productos que mejor coinciden con [texto], en orden. Sin terminos
     * (vacio o solo palabras vacias) no hay busqueda: devuelve una lista vacia.
     */
    fun <T> buscar(texto: String, productos: List<T>, campos: (T) -> Campos): List<T> {
        val ts = terminos(texto)
        if (ts.isEmpty()) return emptyList()
        val puntuados = productos.mapIndexedNotNull { i, p ->
            val c = campos(p)
            val titulo = palabras(c.nombre + " " + c.categoria.orEmpty())
            val resto = palabras(c.descripcion.orEmpty())
            var cumple = 0
            var peso = 0
            for (t in ts) {
                when {
                    titulo.any { coincide(t, it) } -> { cumple++; peso += 2 }
                    resto.any { coincide(t, it) } -> { cumple++; peso += 1 }
                }
            }
            if (cumple == 0) null else Puntaje(p, cumple, peso, i)
        }
        val mejor = puntuados.maxOfOrNull { it.cumple } ?: return emptyList()
        return puntuados.filter { it.cumple == mejor }
            .sortedWith(compareByDescending<Puntaje<T>> { it.peso }.thenBy { it.orden })
            .map { it.producto }
    }

    /** Lo que se mira de cada producto. */
    data class Campos(val nombre: String, val categoria: String?, val descripcion: String?)

    private data class Puntaje<T>(val producto: T, val cumple: Int, val peso: Int, val orden: Int)

    private val MARCAS = Regex("\\p{Mn}+")
    private val NO_LETRA = Regex("[^\\p{L}\\p{N}]+")
}

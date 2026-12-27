package com.erp_maya.agent.channel.planner

/** De que imagen parte un render. */
enum class BaseRender {
    /** De ninguna: un tipo fijo o un producto sin foto. Se genera desde cero. */
    CERO,
    /** La foto real de su espacio. */
    ESPACIO,
    /** La foto del catalogo del producto que eligio: la escogio porque le gusto. */
    CATALOGO,
    /** Su ultima imagen: el render de la propuesta de la que salio esta. */
    RENDER,
}

/**
 * De donde salio la imagen de un render: la foto del principio (la de su
 * espacio o la copia de la del catalogo; null si se genero desde cero) y las
 * imagenes marcadas que ya se le aplicaron.
 */
class OrigenImagen(val foto: String?, val marcas: Set<String>)

/** De donde viene una propuesta. Sin IO: la imagen de la que parte su render la decide [PlannerService]. */
object PlannerBase {

    /**
     * Las propuestas de las que salio `o`, de la mas cercana a la primera. Se
     * corta al cambiar de producto: lo que habia antes es otro diseño.
     */
    fun ancestros(o: PlannerOptionRow, opciones: List<PlannerOptionRow>): List<PlannerOptionRow> {
        val out = mutableListOf<PlannerOptionRow>()
        var actual = o
        while (out.size < PlannerSessionRepository.MAX_LETRAS) {
            val padre = actual.parentLetter?.let { l -> opciones.firstOrNull { it.letter == l } } ?: break
            if (padre.projectType != o.projectType) break
            out += padre
            actual = padre
        }
        return out
    }

    /** ¿Empieza desde la foto original del producto? No sale de otra suya ni lleva cambios pedidos. */
    fun esOriginal(o: PlannerOptionRow, opciones: List<PlannerOptionRow>): Boolean =
        o.spec.pedidos().isEmpty() && ancestros(o, opciones).isEmpty()

    /** ¿Cuestan lo mismo? Mismas medidas, elecciones y cantidad: los cambios pedidos no entran al precio. */
    fun mismoPrecio(a: OptionSpec, b: OptionSpec): Boolean =
        a.productId == b.productId && a.templateId == b.templateId && a.choices == b.choices && a.preset == b.preset &&
            a.quantity.compareTo(b.quantity) == 0 && a.params.keys == b.params.keys &&
            a.params.all { (k, v) -> v.compareTo(b.params.getValue(k)) == 0 }
}

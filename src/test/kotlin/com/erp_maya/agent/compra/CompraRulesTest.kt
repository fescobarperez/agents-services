package com.erp_maya.agent.compra

import com.erp_maya.agent.erp.domain.ErpBranchView
import com.erp_maya.agent.erp.domain.ErpPurchasePreview
import com.erp_maya.agent.erp.domain.ErpPurchaseSupplierView
import com.erp_maya.agent.erp.domain.ProductSummary
import com.erp_maya.agent.tools.domain.ToolCall
import com.erp_maya.agent.tools.service.WriteGate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/** Las reglas de la compra en revision: lectura → borrador, reconocer productos, cambios y huella. */
class CompraRulesTest {

    private fun q(v: String) = BigDecimal(v)

    private fun lectura() = FacturaLeida(
        esFactura = true,
        proveedor = FacturaProveedor(" Distribuidora  El Sol, S.A. ", "1234567-8"),
        documento = FacturaDocumento(serie = "A1B2", numero = "998877", autorizacion = "UUID-1", fecha = "01/11/2026", moneda = "GTQ"),
        lineas = listOf(
            FacturaLinea(codigo = "JER-5", descripcion = "JERINGA 5 ML C/AGUJA", cantidad = q("10"), precioUnitario = q("2.50"), total = q("25.00")),
            FacturaLinea(descripcion = "Guantes de nitrilo talla M", cantidad = null, total = q("80.00")),
            FacturaLinea(descripcion = "   ", total = null),
        ),
        impuestos = listOf(
            FacturaImpuesto(tipo = "IVA", nombre = "Impuesto al Valor Agregado", tasa = q("12"), monto = q("11.25")),
            FacturaImpuesto(tipo = "Timbre de prensa", monto = null),
        ),
        preciosIncluyenImpuestos = true,
        total = q("105.00"),
        legible = "alta",
    )

    @Test
    fun `la lectura pasa al borrador limpia y sin renglones vacios`() {
        val b = CompraRules.desdeLectura(lectura(), 42)

        assertEquals(42L, b.adjuntoId)
        assertEquals("Distribuidora El Sol, S.A.", b.proveedor.nombre)
        assertEquals("A1B2-998877", b.documento)
        assertEquals("2026-11-01", b.fecha)
        assertEquals(2, b.lineas.size)
        // Sin cantidad impresa cuenta como 1.
        assertEquals(BigDecimal.ONE, b.lineas[1].cantidad)
        // Un impuesto sin monto no se inventa.
        assertEquals(listOf("IVA"), b.impuestos.map { it.codigo })
        assertEquals(1, b.version)
        assertFalse(b.listo)
    }

    @Test
    fun `fechas y codigos de impuesto`() {
        assertEquals("2026-12-01", CompraRules.fechaIso("2026-12-01"))
        assertEquals("2026-12-01", CompraRules.fechaIso("1-12-2026"))
        assertNull(CompraRules.fechaIso("31/02/2026"))
        assertNull(CompraRules.fechaIso("ayer"))
        assertEquals("IDP", CompraRules.codigoImpuesto("Impuesto a la distribución de petróleo"))
        assertEquals("OTRO", CompraRules.codigoImpuesto(null))
    }

    @Test
    fun `el codigo del proveedor igual al sku elige el producto`() {
        val linea = CompraRules.desdeLectura(lectura(), null).lineas[0]
        val r = CompraRules.elegir(linea, emptyList(), listOf(ProductSummary(5, "JER-5", "Jeringa desechable")))
        assertEquals(5L, r.productoId)
        assertEquals(CompraRules.COINCIDE_CODIGO, r.coincidencia)
        assertNull(r.nuevo)
    }

    @Test
    fun `sin nada parecido propone crearlo y con parecidos dudosos deja candidatos`() {
        val guantes = CompraRules.desdeLectura(lectura(), null).lineas[1]

        val nuevo = CompraRules.elegir(guantes, emptyList(), listOf(ProductSummary(9, "PER-1", "Pergola de madera")))
        assertNull(nuevo.productoId)
        assertEquals("Guantes de nitrilo talla M", nuevo.nuevo)

        val dudoso = CompraRules.elegir(
            guantes,
            emptyList(),
            listOf(ProductSummary(1, "GU-S", "Guantes nitrilo talla S"), ProductSummary(2, "GU-L", "Guantes nitrilo talla L")),
        )
        assertNull(dudoso.productoId)
        assertNull(dudoso.nuevo)
        assertEquals(listOf(1L, 2L), dudoso.candidatos.map { it.id })
    }

    @Test
    fun `lo que decidio el usuario no se vuelve a reconocer`() {
        val linea = CompraRules.desdeLectura(lectura(), null).lineas[0].copy(omitir = true, coincidencia = CompraRules.COINCIDE_USUARIO)
        val r = CompraRules.elegir(linea, emptyList(), listOf(ProductSummary(5, "JER-5", "Jeringa")))
        assertNull(r.productoId)
        assertTrue(r.omitir)
    }

    @Test
    fun `ajustar sube la version y recalcula el importe al cambiar la cantidad`() {
        val b = CompraRules.desdeLectura(lectura(), null)
        val a = CompraRules.aplicar(b, AjusteCompra(lineas = listOf(AjusteLinea(indice = 0, cantidad = q("12"), productoId = 5, productoNombre = "Jeringa"))))

        assertEquals(2, a.version)
        assertEquals(q("12"), a.lineas[0].cantidad)
        // El importe impreso ya no vale: lo calcula el ERP con cantidad × precio.
        assertNull(a.lineas[0].importe)
        assertEquals(5L, a.lineas[0].productoId)
        assertEquals(CompraRules.COINCIDE_USUARIO, a.lineas[0].coincidencia)

        // Sin precio impreso se deduce del importe para no dejar el renglon en cero.
        val g = CompraRules.aplicar(b, AjusteCompra(lineas = listOf(AjusteLinea(indice = 1, cantidad = q("2")))))
        assertEquals(0, q("80").compareTo(g.lineas[1].precioUnitario))
    }

    @Test
    fun `ajustes invalidos se rechazan con un mensaje claro`() {
        val b = CompraRules.desdeLectura(lectura(), null)
        assertThrows(IllegalArgumentException::class.java) { CompraRules.aplicar(b, AjusteCompra(lineas = listOf(AjusteLinea(indice = 7)))) }
        assertThrows(IllegalArgumentException::class.java) { CompraRules.aplicar(b, AjusteCompra(fecha = "mañana")) }
        assertThrows(IllegalArgumentException::class.java) {
            CompraRules.aplicar(b, AjusteCompra(lineas = listOf(AjusteLinea(indice = 0, cantidad = BigDecimal.ZERO))))
        }
    }

    @Test
    fun `la huella cambia con la compra pero no con la version`() {
        val gate = WriteGate()
        val b = CompraRules.desdeLectura(lectura(), 42)
        fun huella(x: CompraBorrador) = gate.hashDe(ToolCall(CompraTools.REGISTRAR, CompraRules.escritura(x)))

        assertEquals(huella(b), huella(b.copy(version = 9, listo = true)))
        assertNotEquals(huella(b), huella(CompraRules.aplicar(b, AjusteCompra(documento = "A1B2-1"))))
        assertNotEquals(huella(b), huella(b.copy(lineas = b.lineas.mapIndexed { i, l -> if (i == 0) l.copy(productoId = 5) else l })))
    }

    @Test
    fun `la vista previa fija el proveedor reconocido por NIT y la sucursal`() {
        val b = CompraRules.desdeLectura(lectura(), null)
        val p = ErpPurchasePreview(
            supplier = ErpPurchaseSupplierView(7, "Distribuidora El Sol", "12345678", "existing"),
            branch = ErpBranchView(3, "Central"),
            total = q("105.00"),
            errors = listOf("Falta elegir el producto del renglon 2."),
        )
        val c = CompraRules.conPrevio(b, p)
        assertEquals(7L, c.proveedor.id)
        assertEquals(3L, c.sucursalId)
        assertFalse(c.listo)
        assertEquals(q("105.00"), c.totalPrevio)
        assertTrue(CompraRules.bloquePrompt(c).contains("Falta elegir"))
    }

    @Test
    fun `una compra registrada se anuncia como tal en el prompt`() {
        val b = CompraRules.desdeLectura(lectura(), null).copy(
            registrada = CompraRegistrada(1, "A1B2-998877", "Distribuidora El Sol", "OC-000003", 1, q("105.00")),
        )
        val bloque = CompraRules.bloquePrompt(b)
        assertTrue(bloque.contains("ya registrada"))
        assertTrue(bloque.contains("No la registres de nuevo"))
    }
}

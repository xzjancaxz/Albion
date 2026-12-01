package com.dsh.albiontracker.data

/**
 * Aritmética de impuestos del mercado de Albion Online.
 *
 * Todos los importes se manejan como plata entera (`Long`); nunca `Float` ni
 * `Double`, para no perder precisión monetaria.
 *
 * Los tipos se expresan en puntos base (bp): 1 bp = 0,01 %. El redondeo es
 * half-up mediante la suma de 5000 antes de dividir entre 10000.
 *
 * Portado de Java en la Fase 3. La API es la misma (`@JvmStatic` y `const val`)
 * para no tocar ni una llamada: lo único que cambia es el idioma del archivo.
 */
object Tax {

    /** Impuesto de venta con premium: 4,00 %. */
    const val SALE_TAX_PREMIUM_BP: Int = 400

    /** Impuesto de venta sin premium: 8,00 %. */
    const val SALE_TAX_FREE_BP: Int = 800

    /** Recargo por vender mediante orden de venta: 2,50 %. */
    const val ORDER_TAX_BP: Int = 250

    /** Sin recargo cuando la venta es directa. */
    const val DIRECT_TAX_BP: Int = 0

    /** Escala de los puntos base: 10000 bp = 100 %. */
    private const val BP_SCALE: Long = 10_000L

    /** Constante de redondeo half-up para importes positivos. */
    private const val HALF: Long = 5_000L

    /**
     * Aplica un impuesto o cargo sobre un precio base.
     *
     * `(base * (10000 + taxBp) + 5000) / 10000`
     *
     * @param basePrice precio de partida, en plata
     * @param taxBp puntos base a sumar (puede ser 0)
     * @return precio ya gravado
     */
    @JvmStatic
    fun withTax(basePrice: Long, taxBp: Int): Long {
        require(basePrice >= 0L) { "basePrice < 0: $basePrice" }
        require(taxBp in 0..BP_SCALE.toInt()) { "taxBp fuera de rango: $taxBp" }
        val factor = BP_SCALE + taxBp
        // La multiplicación va en Long: se comprueba antes de hacerla que
        // basePrice * factor + HALF no desborde (si no, el resultado salía
        // negativo y el beneficio mostrado era falso).
        require(basePrice <= (Long.MAX_VALUE - HALF) / factor) {
            "desbordamiento: $basePrice * $factor"
        }
        return (basePrice * factor + HALF) / BP_SCALE
    }

    /**
     * Descuenta un impuesto o cargo de un precio de venta y devuelve lo que
     * realmente queda.
     *
     * `(price * (10000 - taxBp) + 5000) / 10000`
     *
     * @param price precio bruto de venta, en plata
     * @param taxBp puntos base a descontar
     * @return retorno limpio (nunca negativo)
     */
    @JvmStatic
    fun cleanReturn(price: Long, taxBp: Int): Long {
        require(price >= 0L) { "price < 0: $price" }
        require(taxBp in 0..BP_SCALE.toInt()) { "taxBp fuera de rango: $taxBp" }
        val factor = BP_SCALE - taxBp
        // 100 % de impuesto: no queda nada. Se resuelve antes de multiplicar
        // para no dividir por cero en la guarda de desbordamiento.
        if (factor <= 0L) {
            return 0L
        }
        // Misma guarda que `withTax`: price * factor + HALF no debe desbordar
        // (si desbordaba, net salía negativo, se convertía en 0 y la venta
        // registraba un beneficio falso).
        require(price <= (Long.MAX_VALUE - HALF) / factor) {
            "desbordamiento: $price * $factor"
        }
        val net = (price * factor + HALF) / BP_SCALE
        return if (net < 0L) 0L else net
    }

    /**
     * Utilidad de una unidad: lo que queda tras impuestos menos lo pagado.
     *
     * @param salePrice precio bruto de venta
     * @param saleTaxBp impuesto de venta aplicable (ya incluye el recargo de
     * orden si toca)
     * @param priceWithTax coste de adquisición ya gravado
     * @return utilidad unitaria (puede ser negativa)
     */
    @JvmStatic
    fun unitProfit(salePrice: Long, saleTaxBp: Int, priceWithTax: Long): Long {
        require(priceWithTax >= 0L) { "priceWithTax < 0: $priceWithTax" }
        return cleanReturn(salePrice, saleTaxBp) - priceWithTax
    }
}

package com.dsh.albiontracker.data

/**
 * Resumen de una importación JSON: filas escritas por colección.
 *
 * Inmutable. Solo cuentan las colecciones que el JSON traía (las ausentes no se
 * tocan y quedan a 0).
 *
 * Portado de Java en la Fase 3 conservando los accesores con paréntesis.
 */
class ImportSummary(
    private val orderCount: Int,
    private val stockCount: Int,
    private val saleCount: Int,
    private val priceCount: Int,
    private val priceLogCount: Int
) {

    fun orders(): Int = orderCount

    fun stock(): Int = stockCount

    fun sales(): Int = saleCount

    fun prices(): Int = priceCount

    fun priceLog(): Int = priceLogCount

    /** Suma de todas las filas escritas. */
    fun total(): Int = orderCount + stockCount + saleCount + priceCount + priceLogCount

    override fun toString(): String =
        "ImportSummary{orders=$orderCount, stock=$stockCount, sales=$saleCount" +
            ", prices=$priceCount, priceLog=$priceLogCount, total=${total()}}"
}

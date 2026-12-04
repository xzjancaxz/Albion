package com.dsh.albiontracker.data

/**
 * Resumen de una importación JSON: filas escritas por colección.
 *
 * Inmutable. Solo cuentan las colecciones que el JSON traía (las ausentes no se
 * tocan y quedan a 0). Incluye trades y capturas: la importación ya los
 * escribía, pero el resumen no los contaba y el total de la restauración
 * quedaba corto.
 *
 * Portado de Java en la Fase 3 conservando los accesores con paréntesis.
 */
class ImportSummary(
    private val orderCount: Int,
    private val stockCount: Int,
    private val saleCount: Int,
    private val priceCount: Int,
    private val priceLogCount: Int,
    private val tradeCount: Int,
    private val captureSessionCount: Int,
    private val captureRowCount: Int,
    private val sellOrderCount: Int = 0,
    private val feeCount: Int = 0
) {

    fun orders(): Int = orderCount

    fun stock(): Int = stockCount

    fun sales(): Int = saleCount

    fun prices(): Int = priceCount

    fun priceLog(): Int = priceLogCount

    fun trades(): Int = tradeCount

    fun captures(): Int = captureSessionCount

    fun captureRows(): Int = captureRowCount

    fun sellOrders(): Int = sellOrderCount

    fun fees(): Int = feeCount

    /** Suma de todas las filas escritas (sesiones y filas de captura incluidas). */
    fun total(): Int =
        orderCount + stockCount + saleCount + priceCount + priceLogCount +
            tradeCount + captureSessionCount + captureRowCount +
            sellOrderCount + feeCount

    override fun toString(): String =
        "ImportSummary{orders=$orderCount, stock=$stockCount, sales=$saleCount" +
            ", prices=$priceCount, priceLog=$priceLogCount, trades=$tradeCount" +
            ", captures=$captureSessionCount, captureRows=$captureRowCount" +
            ", sellOrders=$sellOrderCount, fees=$feeCount" +
            ", total=${total()}}"
}

package com.dsh.albiontracker.data

/**
 * Resumen del negocio en un instante.
 *
 * Inmutable. Todos los importes son plata entera.
 *
 * Portado de Java en la Fase 3 conservando los accesores con paréntesis
 * (`marketInvestment()`), que es como los llama la portada.
 */
class Stats(
    private val market: Long,
    private val warehouse: Long,
    private val estimated: Long,
    private val real: Long
) {

    /** Capital comprometido en órdenes con unidades pendientes. */
    fun marketInvestment(): Long = market

    /** Capital inmovilizado en existencias del almacén. */
    fun warehouseInvestment(): Long = warehouse

    /** Utilidad que se obtendría al vender todo el almacén a precio de Caerleon. */
    fun estimatedProfit(): Long = estimated

    /** Utilidad ya realizada según las ventas registradas. */
    fun realProfit(): Long = real

    override fun toString(): String =
        "Stats{market=$market, warehouse=$warehouse, estimated=$estimated, real=$real}"
}

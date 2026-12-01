package com.dsh.albiontracker.data

/**
 * Venta registrada (fila de `sales`).
 *
 * Inmutable. `netProfit` es la utilidad total de la línea (utilidad unitaria ×
 * cantidad), ya descontados los impuestos.
 *
 * Portado de Java en la Fase 3 con la misma API (accesores con paréntesis).
 */
class Sale {

    private val id: Long
    private val itemId: String
    private val itemName: String
    private val quality: Int
    private val quantity: Int
    private val salePrice: Long
    private val netProfit: Long
    private val at: Long

    /** Construye una venta nueva (sin id) fechada ahora. */
    constructor(
        itemId: String,
        itemName: String?,
        quality: Int,
        quantity: Int,
        salePrice: Long,
        netProfit: Long
    ) : this(0L, itemId, itemName, quality, quantity, salePrice, netProfit,
        System.currentTimeMillis())

    /** Reconstruye una venta leída de la base de datos. */
    constructor(
        id: Long,
        itemId: String?,
        itemName: String?,
        quality: Int,
        quantity: Int,
        salePrice: Long,
        netProfit: Long,
        at: Long
    ) {
        require(!itemId.isNullOrEmpty()) { "itemId vacío" }
        require(quality in 1..5) { "quality fuera de 1..5: $quality" }
        require(quantity >= 1) { "quantity < 1: $quantity" }
        require(salePrice >= 0L) { "salePrice < 0: $salePrice" }
        require(at >= 0L) { "at < 0: $at" }
        this.id = id
        this.itemId = itemId!!
        this.itemName = if (itemName.isNullOrEmpty()) itemId else itemName
        this.quality = quality
        this.quantity = quantity
        this.salePrice = salePrice
        this.netProfit = netProfit
        this.at = at
    }

    fun id(): Long = id

    fun itemId(): String = itemId

    fun itemName(): String = itemName

    fun quality(): Int = quality

    fun quantity(): Int = quantity

    fun salePrice(): Long = salePrice

    fun netProfit(): Long = netProfit

    fun at(): Long = at

    override fun toString(): String =
        "Sale{$id, $itemId($itemName)/q$quality, q=$quantity, price=$salePrice" +
            ", profit=$netProfit, at=$at}"
}

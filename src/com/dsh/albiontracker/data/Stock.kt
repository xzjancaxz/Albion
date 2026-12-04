package com.dsh.albiontracker.data

/**
 * Existencias del almacén: una compra ya recibida (fila de `stock`).
 *
 * Inmutable. `id == 0` significa "todavía no guardada". El par `itemId` +
 * `quality` identifica el objeto del catálogo; `itemName` es una caché para
 * pintar sin consultar.
 *
 * Portado de Java en la Fase 3 con la misma API (accesores con paréntesis).
 */
class Stock {

    private val id: Long
    private val market: String
    private val itemId: String
    private val itemName: String
    private val quality: Int
    private val quantity: Int
    private val basePrice: Long
    private val priceWithTax: Long
    private val orderSale: Boolean

    /** Construye una existencia nueva (sin id). */
    constructor(
        market: String?,
        itemId: String?,
        itemName: String?,
        quality: Int,
        quantity: Int,
        basePrice: Long,
        priceWithTax: Long,
        orderSale: Boolean
    ) : this(0L, market, itemId, itemName, quality, quantity, basePrice, priceWithTax, orderSale)

    /** Reconstruye una existencia leída de la base de datos. */
    constructor(
        id: Long,
        market: String?,
        itemId: String?,
        itemName: String?,
        quality: Int,
        quantity: Int,
        basePrice: Long,
        priceWithTax: Long,
        orderSale: Boolean
    ) {
        this.id = id
        this.market = requireText(market, "market")
        this.itemId = requireText(itemId, "itemId")
        this.itemName = if (itemName.isNullOrEmpty()) itemId!! else itemName
        require(quality in 1..5) { "quality fuera de 1..5: $quality" }
        require(quantity >= 0) { "quantity < 0: $quantity" }
        require(basePrice >= 0L) { "basePrice < 0: $basePrice" }
        require(priceWithTax >= 0L) { "priceWithTax < 0: $priceWithTax" }
        this.quality = quality
        this.quantity = quantity
        this.basePrice = basePrice
        this.priceWithTax = priceWithTax
        this.orderSale = orderSale
    }

    fun id(): Long = id

    fun market(): String = market

    fun itemId(): String = itemId

    fun itemName(): String = itemName

    fun quality(): Int = quality

    fun quantity(): Int = quantity

    fun basePrice(): Long = basePrice

    fun priceWithTax(): Long = priceWithTax

    fun orderSale(): Boolean = orderSale

    /** Copia con otra cantidad (0 permitido: la fila se borra al guardar). */
    fun withQuantity(q: Int): Stock {
        require(q >= 0) { "q < 0: $q" }
        return Stock(id, market, itemId, itemName, quality, q, basePrice, priceWithTax, orderSale)
    }

    /** Copia decidiendo si la venta se hará por orden (recargo de 250 bp). */
    fun withOrderSale(value: Boolean): Stock =
        Stock(id, market, itemId, itemName, quality, quantity, basePrice, priceWithTax, value)

    /**
     * Copia movida a otra ciudad/mercado (9.4.0, «Mover a ciudad»).
     *
     * Conserva id, objeto, calidad, cantidad y coste: solo cambia el mercado
     * donde está guardado el lote.
     */
    fun withMarket(newMarket: String): Stock {
        require(newMarket.isNotEmpty()) { "market vacío" }
        return Stock(id, newMarket, itemId, itemName, quality, quantity, basePrice,
            priceWithTax, orderSale)
    }

    override fun toString(): String =
        "Stock{$id, $market, $itemId($itemName)/q$quality, q=$quantity" +
            ", pwt=$priceWithTax, orderSale=$orderSale}"

    private companion object {
        /** Valida texto obligatorio. */
        private fun requireText(value: String?, field: String): String {
            require(!value.isNullOrEmpty()) { "$field vacío" }
            return value!!
        }
    }
}

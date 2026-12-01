package com.dsh.albiontracker.data

/**
 * Orden de compra de mercado (una fila de la tabla `orders`).
 *
 * Inmutable. `id == 0` significa "todavía no guardada". El objeto se identifica
 * por [itemId] (clave del catálogo) y la calidad 1..5; `itemName` es una caché
 * del nombre para pintar sin consultar el catálogo.
 *
 * Portado de Java en la Fase 3 con la misma API (accesores con paréntesis).
 */
class Order {

    private val id: Long
    private val market: String
    private val itemId: String
    private val itemName: String
    private val quality: Int
    private val basePrice: Long
    private val taxBp: Int
    private val priceWithTax: Long
    private val requested: Int
    private val received: Int
    private val createdAt: Long

    /**
     * Construye una orden nueva (sin id) calculando el precio con impuesto.
     * La marca de creación se toma en este momento.
     */
    constructor(
        market: String?,
        itemId: String?,
        itemName: String?,
        quality: Int,
        basePrice: Long,
        taxBp: Int,
        requested: Int
    ) : this(0L, market, itemId, itemName, quality, basePrice, taxBp,
        Tax.withTax(basePrice, taxBp), requested, 0, System.currentTimeMillis())

    /** Reconstruye una orden leída de la base de datos. */
    constructor(
        id: Long,
        market: String?,
        itemId: String?,
        itemName: String?,
        quality: Int,
        basePrice: Long,
        taxBp: Int,
        priceWithTax: Long,
        requested: Int,
        received: Int,
        createdAt: Long
    ) {
        this.id = id
        this.market = requireText(market, "market")
        this.itemId = requireText(itemId, "itemId")
        this.itemName = if (itemName.isNullOrEmpty()) itemId!! else itemName
        require(quality in 1..5) { "quality fuera de 1..5: $quality" }
        require(basePrice >= 0L) { "basePrice < 0: $basePrice" }
        require(taxBp in 0..10000) { "taxBp fuera de rango: $taxBp" }
        require(priceWithTax >= 0L) { "priceWithTax < 0: $priceWithTax" }
        require(requested >= 1) { "requested < 1: $requested" }
        require(received in 0..requested) { "received fuera de rango: $received/$requested" }
        require(createdAt >= 0L) { "createdAt < 0: $createdAt" }
        this.quality = quality
        this.basePrice = basePrice
        this.taxBp = taxBp
        this.priceWithTax = priceWithTax
        this.requested = requested
        this.received = received
        this.createdAt = createdAt
    }

    fun id(): Long = id

    fun market(): String = market

    fun itemId(): String = itemId

    fun itemName(): String = itemName

    fun quality(): Int = quality

    fun basePrice(): Long = basePrice

    fun taxBp(): Int = taxBp

    fun priceWithTax(): Long = priceWithTax

    fun requested(): Int = requested

    fun received(): Int = received

    fun createdAt(): Long = createdAt

    /** Unidades pendientes de recibir (nunca negativas). */
    fun remaining(): Int {
        val left = requested - received
        return if (left < 0) 0 else left
    }

    /**
     * Copia con otro precio base; recalcula el precio con impuesto y conserva
     * id, recibido y fecha de creación.
     */
    fun withPrice(newBasePrice: Long): Order {
        require(newBasePrice >= 0L) { "newBasePrice < 0: $newBasePrice" }
        return Order(id, market, itemId, itemName, quality, newBasePrice, taxBp,
            Tax.withTax(newBasePrice, taxBp), requested, received, createdAt)
    }

    /**
     * Copia con otra cantidad pedida. Requiere `newRequested >= 1` y
     * `received <= newRequested`.
     */
    fun withRequested(newRequested: Int): Order {
        require(newRequested >= 1) { "newRequested < 1: $newRequested" }
        require(newRequested >= received) {
            "newRequested < received: $newRequested/$received"
        }
        return Order(id, market, itemId, itemName, quality, basePrice, taxBp,
            priceWithTax, newRequested, received, createdAt)
    }

    override fun toString(): String =
        "Order{$id, $market, $itemId($itemName)/q$quality, $basePrice" +
            ", bp=$taxBp, pwt=$priceWithTax, $received/$requested}"

    private companion object {
        /** Valida texto obligatorio. */
        private fun requireText(value: String?, field: String): String {
            require(!value.isNullOrEmpty()) { "$field vacío" }
            return value!!
        }
    }
}

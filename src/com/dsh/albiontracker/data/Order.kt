package com.dsh.albiontracker.data

/**
 * Orden de compra de mercado (una fila de la tabla `orders`).
 *
 * Inmutable. `id == 0` significa "todavía no guardada". El objeto se identifica
 * por [itemId] (clave del catálogo) y la calidad 1..5; `itemName` es una caché
 * del nombre para pintar sin consultar el catálogo.
 *
 * Desde la 9.4.0 la orden tiene ciclo de vida propio: [status] (`open`,
 * `filled`, `cancelled`), [feePaid] (todo lo pagado en el libro de cargos),
 * [feeLost] (lo que se perdió al cancelar) y [closedAt]. Completar o cancelar
 * no borra la fila: se cierra para que Operaciones conserve el historial.
 *
 * Portado de Java en la Fase 3 con la misma API (accesores con paréntesis).
 */
class Order private constructor(
    private val id: Long,
    private val market: String,
    private val itemId: String,
    private val itemName: String,
    private val quality: Int,
    private val basePrice: Long,
    private val taxBp: Int,
    private val priceWithTax: Long,
    private val requested: Int,
    private val received: Int,
    private val createdAt: Long,
    private val status: String,
    private val source: String,
    private val feePaid: Long,
    private val feeLost: Long,
    private val closedAt: Long
) {

    init {
        require(!market.isEmpty()) { "market vacío" }
        require(!itemId.isEmpty()) { "itemId vacío" }
        require(quality in 1..5) { "quality fuera de 1..5: $quality" }
        require(basePrice >= 0L) { "basePrice < 0: $basePrice" }
        require(taxBp in 0..10000) { "taxBp fuera de rango: $taxBp" }
        require(priceWithTax >= 0L) { "priceWithTax < 0: $priceWithTax" }
        require(requested >= 1) { "requested < 1: $requested" }
        require(received in 0..requested) { "received fuera de rango: $received/$requested" }
        require(createdAt >= 0L) { "createdAt < 0: $createdAt" }
        require(status.isNotEmpty()) { "status vacío" }
        require(source.isNotEmpty()) { "source vacío" }
        require(feePaid >= 0L) { "feePaid < 0: $feePaid" }
        require(feeLost >= 0L) { "feeLost < 0: $feeLost" }
        require(feeLost <= feePaid) { "feeLost > feePaid: $feeLost/$feePaid" }
        require(closedAt >= 0L) { "closedAt < 0: $closedAt" }
    }

    /**
     * Construye una orden nueva (sin id) calculando el precio con impuesto.
     * Nace abierta y manual; la marca de creación se toma en este momento.
     */
    constructor(
        market: String?,
        itemId: String?,
        itemName: String?,
        quality: Int,
        basePrice: Long,
        taxBp: Int,
        requested: Int
    ) : this(0L, requireText(market, "market"), requireText(itemId, "itemId"),
        if (itemName.isNullOrEmpty()) itemId!! else itemName, quality, basePrice, taxBp,
        Tax.withTax(basePrice, taxBp), requested, 0, System.currentTimeMillis(),
        OrderCycle.STATUS_OPEN, Operation.SOURCE_MANUAL, 0L, 0L, 0L)

    /** Reconstruye una orden leída de la base de datos (sin ciclo de vida). */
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
    ) : this(id, requireText(market, "market"), requireText(itemId, "itemId"),
        if (itemName.isNullOrEmpty()) itemId!! else itemName, quality, basePrice, taxBp,
        priceWithTax, requested, received, createdAt, OrderCycle.STATUS_OPEN,
        Operation.SOURCE_MANUAL, 0L, 0L, 0L)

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

    /** `open`, `filled` o `cancelled`. */
    fun status(): String = status

    /** `manual` o `capture`. */
    fun source(): String = source

    /** Suma de todos los cargos pagados (publicación y modificaciones). */
    fun feePaid(): Long = feePaid

    /** Cargos perdidos al cancelar; 0 mientras la orden siga viva. */
    fun feeLost(): Long = feeLost

    /** Marca de cierre (0 si sigue abierta). */
    fun closedAt(): Long = closedAt

    /** True si todavía admite recibir, modificar o cancelar. */
    fun isOpen(): Boolean = OrderCycle.STATUS_OPEN == status

    /** True si se completó (todo recibido) y ya vive solo en Operaciones. */
    fun isFilled(): Boolean = OrderCycle.STATUS_FILLED == status

    /** True si se canceló; la fila se conserva para el historial. */
    fun isCancelled(): Boolean = OrderCycle.STATUS_CANCELLED == status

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
            Tax.withTax(newBasePrice, taxBp), requested, received, createdAt,
            status, source, feePaid, feeLost, closedAt)
    }

    /**
     * Copia con otra cantidad pedida. Requiere `newRequested >= received`:
     * una orden no puede pedir menos de lo que ya tiene dentro.
     */
    fun withRequested(newRequested: Int): Order {
        require(OrderCycle.validRequested(newRequested, received)) {
            "newRequested < received: $newRequested/$received"
        }
        return Order(id, market, itemId, itemName, quality, basePrice, taxBp,
            priceWithTax, newRequested, received, createdAt,
            status, source, feePaid, feeLost, closedAt)
    }

    /** Copia con otro estado y su cierre (lo usa el ciclo de vida). */
    fun withLifecycle(newStatus: String, newFeePaid: Long, newFeeLost: Long,
                      newClosedAt: Long): Order {
        return Order(id, market, itemId, itemName, quality, basePrice, taxBp,
            priceWithTax, requested, received, createdAt,
            newStatus, source, newFeePaid, newFeeLost, newClosedAt)
    }

    /**
     * Copia con estado, origen y libro de cargos completos. La usa
     * `TradeRepository.readOrder` al reconstruir una fila de la base.
     */
    fun withLifecycle(newStatus: String, newSource: String, newFeePaid: Long,
                      newFeeLost: Long, newClosedAt: Long): Order {
        return Order(id, market, itemId, itemName, quality, basePrice, taxBp,
            priceWithTax, requested, received, createdAt,
            newStatus, newSource, newFeePaid, newFeeLost, newClosedAt)
    }

    override fun toString(): String =
        "Order{$id, $market, $itemId($itemName)/q$quality, $basePrice" +
            ", bp=$taxBp, pwt=$priceWithTax, $received/$requested, $status," +
            " fee=$feePaid/$feeLost}"

    private companion object {
        /** Valida texto obligatorio. */
        private fun requireText(value: String?, field: String): String {
            require(!value.isNullOrEmpty()) { "$field vacío" }
            return value!!
        }
    }
}

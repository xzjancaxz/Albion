package com.dsh.albiontracker.data;

/**
 * Orden de venta que nace en el Almacén («Poner en venta», 9.4.0).
 *
 * <p>La app instalada publica la orden con una tasa de publicación del
 * <b>2,5 %</b> del valor puesto en venta, pagada al publicar. Esta clase reúne
 * el cálculo y los valores de la fila de {@code sell_orders} para que la
 * pantalla, el repositorio y las pruebas usen exactamente la misma aritmética:
 * un solo sitio donde mirar si el importe no cuadra.</p>
 *
 * <p>El coste de las unidades sale del almacén. En la base real de la 9.4.0 los
 * dos campos de coste guardan el coste <b>unitario</b> heredado del lote
 * ({@code cost_base_price = stock.base_price}, {@code cost_price_with_tax =
 * stock.price_with_tax}), no el total de la línea.</p>
 *
 * <p>Sin dependencias de Android: se prueba en la JVM, sin base de datos ni
 * emulador.</p>
 */
public final class SellListing {

    /** Puntos base de la tasa de publicación: 2,50 %. */
    public static final int FEE_BP = 250;

    /** Escala de puntos base: 10000 bp = 100 %. */
    private static final long BP_SCALE = 10_000L;

    /** Estado con el que nace una orden publicada. */
    public static final String STATUS_OPEN = "open";

    /** Tabla lógica del libro de cargos para una orden de venta. */
    public static final String REF_TYPE = "sell_order";

    /** Motivo del cargo de publicación en {@code fees.kind}. */
    public static final String KIND_PUBLICATION = "publication";

    private final long stockId;
    private final String market;
    private final String itemId;
    private final String itemName;
    private final int quality;
    private final int listed;
    private final long basePrice;
    private final int taxBp;
    private final long feePaid;
    private final long costBasePrice;
    private final long costPriceWithTax;
    private final long createdAt;
    private final int remainingUnits;

    private SellListing(long stockId, String market, String itemId, String itemName,
                        int quality, int listed, long basePrice, int taxBp, long feePaid,
                        long costBasePrice, long costPriceWithTax, long createdAt,
                        int remainingUnits) {
        this.stockId = stockId;
        this.market = market;
        this.itemId = itemId;
        this.itemName = itemName;
        this.quality = quality;
        this.listed = listed;
        this.basePrice = basePrice;
        this.taxBp = taxBp;
        this.feePaid = feePaid;
        this.costBasePrice = costBasePrice;
        this.costPriceWithTax = costPriceWithTax;
        this.createdAt = createdAt;
        this.remainingUnits = remainingUnits;
    }

    /**
     * Orden de venta calculada a partir de un lote del almacén.
     *
     * @param stock     lote que se publica (su cantidad es el máximo)
     * @param units     unidades a poner en venta (1..cantidad del lote)
     * @param unitPrice precio de venta por unidad (mayor que 0)
     * @param premium   cuenta con premium (impuesto de venta 4 %; sin él, 8 %)
     * @param now       marca de creación; 0 o negativo = ahora
     * @throws IllegalArgumentException si el lote es nulo, las unidades no
     *         están dentro del lote o el precio no es válido
     */
    public static SellListing of(Stock stock, int units, long unitPrice, boolean premium,
                                 long now) {
        if (stock == null) {
            throw new IllegalArgumentException("stock == null");
        }
        if (!validUnits(units, stock.quantity())) {
            throw new IllegalArgumentException("unidades fuera del lote: "
                    + units + "/" + stock.quantity());
        }
        if (!validPrice(unitPrice)) {
            throw new IllegalArgumentException("precio no válido: " + unitPrice);
        }
        long created = now > 0L ? now : System.currentTimeMillis();
        return new SellListing(stock.id(), stock.market(), stock.itemId(), stock.itemName(),
                stock.quality(), units, unitPrice, saleTaxBp(premium),
                publicationFee(units, unitPrice), stock.basePrice(), stock.priceWithTax(),
                created, remaining(stock.quantity(), units));
    }

    public long stockId() {
        return stockId;
    }

    /** Ciudad/mercado donde se publica (la del lote). */
    public String market() {
        return market;
    }

    public String itemId() {
        return itemId;
    }

    public String itemName() {
        return itemName;
    }

    public int quality() {
        return quality;
    }

    /** Unidades puestas en venta. */
    public int listed() {
        return listed;
    }

    /** Precio unitario de venta. */
    public long basePrice() {
        return basePrice;
    }

    /** Impuesto de venta de la operación (400 premium / 800 sin premium). */
    public int taxBp() {
        return taxBp;
    }

    /** Tasa de publicación pagada al publicar. */
    public long feePaid() {
        return feePaid;
    }

    /** Valor bruto de la orden ({@code units × price}). */
    public long orderValue() {
        return orderValue(listed, basePrice);
    }

    /** Coste unitario sin impuesto, heredado del lote. */
    public long costBasePrice() {
        return costBasePrice;
    }

    /** Coste unitario con impuesto, heredado del lote. */
    public long costPriceWithTax() {
        return costPriceWithTax;
    }

    /** Marca de creación de la orden (y del cargo de publicación). */
    public long createdAt() {
        return createdAt;
    }

    /** Unidades que quedan en el lote tras publicar (0 = se borra la fila). */
    public int remainingUnits() {
        return remainingUnits;
    }

    /** Estado inicial de la orden: siempre {@code open}. */
    public String status() {
        return STATUS_OPEN;
    }

    /** Origen de la orden publicada a mano. */
    public String source() {
        return Operation.SOURCE_MANUAL;
    }

    /** {@code game_id} de una orden manual: la captura todavía no la conoce. */
    public String gameId() {
        return "";
    }

    /** {@code closed_at} de una orden abierta. */
    public long closedAt() {
        return 0L;
    }

    /** Impuesto de venta según la cuenta: 4 % con premium, 8 % sin él. */
    public static int saleTaxBp(boolean premium) {
        return premium ? Tax.SALE_TAX_PREMIUM_BP : Tax.SALE_TAX_FREE_BP;
    }

    /**
     * Tasa de publicación: 2,5 % de {@code unidades × precio}, redondeada al
     * sol más cercano (mitad hacia arriba), que es lo que hace el juego.
     *
     * <p>3.000 → 75; 999 → 25 (24,975); 50.088 → 1.252 (1.252,2); 36.963 → 924
     * (924,075).</p>
     */
    public static long publicationFee(int units, long unitPrice) {
        long total = orderValue(units, unitPrice);
        if (total <= 0L) {
            return 0L;
        }
        long scaled = multiplyCapped(total, FEE_BP);
        if (scaled == Long.MAX_VALUE) {
            // Un importe imposible no debe desbordar ni tumbar la pantalla.
            return Long.MAX_VALUE;
        }
        return (scaled + BP_SCALE / 2L) / BP_SCALE;
    }

    /**
     * Precio con un porcentaje aplicado, redondeado al sol más cercano.
     *
     * <p>Es el atajo de precio de los formularios: 700 con −5 % da 665 y con
     * +5 % da 735. El redondeo es mitad hacia arriba, igual que el de las
     * tasas, para que la ficha del diálogo y la orden no discrepen.</p>
     *
     * @param unitPrice precio de partida (0 o negativo devuelve 0)
     * @param percent   porcentaje a aplicar (95, 105…)
     */
    public static long pricePercent(long unitPrice, int percent) {
        if (unitPrice <= 0L || percent <= 0) {
            return 0L;
        }
        long scaled = multiplyCapped(unitPrice, percent);
        if (scaled == Long.MAX_VALUE) {
            return Long.MAX_VALUE;
        }
        return (scaled + 50L) / 100L;
    }

    /**
     * Neto de vender {@code units} unidades tras el impuesto de venta.
     *
     * <p>Se calcula con el mismo redondeo por unidad que
     * {@link Tax#cleanReturn(long, int)} para que la vista previa del diálogo
     * enseñe exactamente lo que registran las ventas.</p>
     *
     * @param units    unidades vendidas (0 o menos devuelve 0)
     * @param unitPrice precio bruto de cada unidad
     * @param taxBp    impuesto de venta en puntos base (400/800)
     */
    public static long netTotal(int units, long unitPrice, int taxBp) {
        if (units <= 0 || unitPrice <= 0L) {
            return 0L;
        }
        int clampedBp = Math.max(0, Math.min(10_000, taxBp));
        long factor = 10_000L - clampedBp;
        if (factor <= 0L) {
            return 0L;
        }
        if (unitPrice > (Long.MAX_VALUE - 5_000L) / factor) {
            return Long.MAX_VALUE;
        }
        long perUnit = (unitPrice * factor + 5_000L) / 10_000L;
        return multiplyCapped(perUnit, units);
    }

    /** Impuesto de venta total del lote: bruto menos neto. */
    public static long saleTax(int units, long unitPrice, int taxBp) {
        long gross = orderValue(units, unitPrice);
        long net = netTotal(units, unitPrice, taxBp);
        return gross > net ? gross - net : 0L;
    }

    /**
     * Ganancia neta de vender todo el lote: neto de la venta menos el coste
     * con impuesto. Negativa = pérdida (la vista la pinta en rojo).
     */
    public static long netProfit(int units, long salePrice, int taxBp,
                                 long unitCostWithTax) {
        if (units <= 0 || salePrice <= 0L) {
            return 0L;
        }
        long net = netTotal(units, salePrice, taxBp);
        long cost = multiplyCapped(Math.max(0L, unitCostWithTax), units);
        return net - cost;
    }

    /**
     * Lo que recibe el jugador si la orden de venta se vende entera: valor
     * bruto menos la tasa de publicación ya pagada.
     */
    public static long listingProceeds(int units, long unitPrice) {
        long gross = orderValue(units, unitPrice);
        long fee = publicationFee(units, unitPrice);
        long left = gross - fee;
        return left < 0L ? 0L : left;
    }

    /** Valor bruto de la orden ({@code units × price}), con tope. */
    public static long orderValue(int units, long unitPrice) {
        if (units <= 0 || unitPrice <= 0L) {
            return 0L;
        }
        return multiplyCapped(unitPrice, units);
    }

    /** True si las unidades caben en el lote disponible. */
    public static boolean validUnits(int units, int available) {
        return units >= 1 && units <= available;
    }

    /** Un precio de venta válido es positivo: 0 no es una venta. */
    public static boolean validPrice(long unitPrice) {
        return unitPrice > 0L;
    }

    /** Unidades que quedan en el lote, nunca negativas. */
    public static int remaining(int available, int units) {
        int left = available - units;
        return left < 0 ? 0 : left;
    }

    /** Multiplicación con tope en vez de desbordamiento a negativo. */
    private static long multiplyCapped(long value, long factor) {
        if (value <= 0L || factor <= 0L) {
            return 0L;
        }
        if (value > Long.MAX_VALUE / factor) {
            return Long.MAX_VALUE;
        }
        return value * factor;
    }

    @Override
    public String toString() {
        return "SellListing{" + market + ", " + itemId + "/q" + quality
                + ", " + listed + "×" + basePrice + ", fee=" + feePaid
                + ", bp=" + taxBp + ", quedan=" + remainingUnits + "}";
    }
}

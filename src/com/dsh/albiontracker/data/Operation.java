package com.dsh.albiontracker.data;

/**
 * Una operación del mercado ya normalizada para la página Operaciones.
 *
 * <p>La 9.4.0 no guarda el historial en una tabla única: una compra o venta
 * directa vive en {@code trades}, una orden de compra en {@code orders} y una
 * orden de venta en {@code sell_orders}. Esta clase aplana las tres fuentes en
 * la misma forma para que la pantalla solo tenga que pintar filas.</p>
 *
 * <p>Los campos de dinero ya están resueltos: {@link #tax} son las tasas
 * pagadas, {@link #lost} lo que se perdió al cancelar y {@link #amount} el
 * importe que se enseña en la fila (con {@link #amountKind} diciendo de qué
 * tipo es). Las tres fuentes se traducen en las fábricas estáticas, que no
 * dependen de Android y se prueban sin base de datos.</p>
 */
public final class Operation {

    /** Tabla lógica de origen: una fila de {@code trades}. */
    public static final String TABLE_TRADE = "trade";
    /** Tabla lógica de origen: una fila de {@code sales} (venta directa). */
    public static final String TABLE_SALE = "sale";
    /** Tabla lógica de origen: una fila de {@code orders}. */
    public static final String TABLE_ORDER = "order";
    /** Tabla lógica de origen: una fila de {@code sell_orders}. */
    public static final String TABLE_SELL_ORDER = "sell_order";

    /** Compra directa (trade {@code kind=buy}). */
    public static final String KIND_PURCHASE = "purchase";
    /** Venta directa (trade {@code kind=sell}). */
    public static final String KIND_SALE = "sale";
    /** Orden de compra (tabla {@code orders}). */
    public static final String KIND_BUY_ORDER = "buy_order";
    /** Orden de venta (tabla {@code sell_orders}). */
    public static final String KIND_SELL_ORDER = "sell_order";

    /** Etiqueta del importe: dinero gastado. */
    public static final String MONEY_SPENT = "spent";
    /** Etiqueta del importe: dinero ingresado (bruto). */
    public static final String MONEY_EARNED = "earned";
    /** Etiqueta del importe: pérdida por cancelación. */
    public static final String MONEY_LOSS = "loss";
    /** Etiqueta del importe: valor todavía en venta. */
    public static final String MONEY_LISTED = "listed";

    /** Origen manual: la fila se puede deshacer. */
    public static final String SOURCE_MANUAL = "manual";
    /** Origen captura: la fila no se toca a mano. */
    public static final String SOURCE_CAPTURE = "capture";

    /**
     * Impuesto de venta directa usado para desglosar el "impuesto" de una
     * venta que no guarda sus puntos base: 8 % sin premium, que es el valor
     * con el que la app instalada calculó las ventas de referencia
     * (73.926 → 5.914). El premium reduce la tasa, pero el trade no la guarda.
     */
    private static final int DIRECT_SALE_TAX_BP = 800;

    /** Tabla real de origen ({@code trades}, {@code orders}, {@code sell_orders}). */
    public final String refType;
    /** Id de la fila en su tabla de origen. */
    public final long id;
    /** Uno de los cuatro tipos ({@link #KIND_PURCHASE}…). */
    public final String kind;
    /** Id del catálogo; puede quedar vacío en un trade antiguo. */
    public final String itemId;
    /** Nombre visible del objeto. */
    public final String itemName;
    /** Ciudad del mercado. */
    public final String market;
    /** Calidad 1..5 (los trades anteriores al esquema 22 valen 1). */
    public final int quality;
    /** Unidades pedidas/publicadas (en un trade, las operadas). */
    public final int quantity;
    /** Precio unitario en plata. */
    public final long unitPrice;
    /** Importe bruto de la operación completa. */
    public final long total;
    /** Llenadas (orden de compra) o vendidas (orden de venta). */
    public final int filled;
    /** Objetivo de {@link #filled}: lo pedido o lo publicado. */
    public final int target;
    /** Tasas pagadas por esta operación. */
    public final long tax;
    /** Dinero perdido al cancelar (0 si no se canceló). */
    public final long lost;
    /** {@code manual} o {@code capture}. */
    public final String source;
    /** Marca temporal de la operación (creación o ejecución). */
    public final long at;
    /** Estado de la orden ({@code open}, {@code filled}, {@code cancelled}…). */
    public final String status;
    /** Importe que se pinta en la fila. */
    public final long amount;
    /** Tipo del importe ({@link #MONEY_SPENT}…). */
    public final String amountKind;

    private Operation(String refType, long id, String kind, String itemId, String itemName,
                      String market, int quality, int quantity, long unitPrice, long total,
                      int filled, int target, long tax, long lost, String source, long at,
                      String status, long amount, String amountKind) {
        this.refType = refType;
        this.id = id;
        this.kind = kind;
        this.itemId = text(itemId);
        this.itemName = itemName == null || itemName.length() == 0
                ? this.itemId : itemName;
        this.market = text(market);
        this.quality = clampQuality(quality);
        this.quantity = Math.max(0, quantity);
        this.unitPrice = Math.max(0L, unitPrice);
        this.total = Math.max(0L, total);
        this.filled = Math.max(0, filled);
        this.target = Math.max(0, target);
        this.tax = Math.max(0L, tax);
        this.lost = Math.max(0L, lost);
        this.source = SOURCE_CAPTURE.equals(source) ? SOURCE_CAPTURE : SOURCE_MANUAL;
        this.at = Math.max(0L, at);
        this.status = text(status);
        this.amount = Math.max(0L, amount);
        this.amountKind = amountKind;
    }

    /**
     * Traduce una fila de {@code trades}.
     *
     * @param mode {@code direct} para compra/venta directa; {@code order} si la
     *             operación nació de una orden. Vacío se trata como directa:
     *             es el valor de las filas anteriores al esquema 22.
     */
    public static Operation fromTrade(long id, String itemId, String itemName, String market,
                                      String kind, String mode, String source, int quality,
                                      long price, int quantity, long at) {
        boolean buy = "buy".equals(kind);
        boolean order = "order".equals(mode);
        String type;
        if (buy) {
            type = order ? KIND_BUY_ORDER : KIND_PURCHASE;
        } else {
            type = order ? KIND_SELL_ORDER : KIND_SALE;
        }
        int units = Math.max(0, quantity);
        long unit = Math.max(0L, price);
        long total = product(unit, units);
        long tax = KIND_SALE.equals(type) ? directSaleTax(total) : 0L;
        String money = KIND_PURCHASE.equals(type) || KIND_BUY_ORDER.equals(type)
                ? MONEY_SPENT : MONEY_EARNED;
        return new Operation(TABLE_TRADE, id, type, itemId, itemName, market, quality,
                units, unit, total, units, units, tax, 0L, source, at, "", total, money);
    }

    /**
     * Traduce una fila de {@code sales} (venta directa).
     *
     * <p>Es la fuente canónica de la venta directa en la 9.4.0: guarda la
     * ciudad, la calidad, el impuesto aplicado y su origen. Si la fila es
     * anterior al esquema 22, {@code tax_bp} vale -1 y se desglosa con el 8 %
     * de referencia.</p>
     */
    public static Operation fromSale(long id, String itemId, String itemName, String market,
                                     int quality, long unitPrice, int quantity, int taxBp,
                                     String source, long at) {
        int units = Math.max(0, quantity);
        long unit = Math.max(0L, unitPrice);
        long total = product(unit, units);
        int bp = taxBp > 0 && taxBp <= 10_000 ? taxBp : DIRECT_SALE_TAX_BP;
        long tax = (total * bp + 5_000L) / 10_000L;
        return new Operation(TABLE_SALE, id, KIND_SALE, itemId, itemName, market, quality,
                units, unit, total, units, units, tax, 0L, source, at, "", total,
                MONEY_EARNED);
    }

    /**
     * Traduce una fila de {@code orders} (orden de compra).
     *
     * <p>El impuesto es la suma de cargos del libro ({@code fees}) y la
     * pérdida sale de la columna {@code orders.fee_lost}: cancelar una orden
     * no borra la fila, así que el historial conserva lo perdido aunque los
     * cargos se hayan consultado aparte.</p>
     *
     * @param taxPaid suma de cargos de la orden ({@code fees.ref_type='order'})
     * @param feeLost {@code orders.fee_lost} (todo lo pagado al cancelar)
     * @param status  {@code orders.status}; vacío se deduce de las unidades
     */
    public static Operation fromOrder(long id, String itemId, String itemName, String market,
                                      int quality, long basePrice, int requested, int received,
                                      long createdAt, String source, long taxPaid, long feeLost,
                                      String status) {
        int wanted = Math.max(1, requested);
        int got = Math.max(0, Math.min(received, wanted));
        long unit = Math.max(0L, basePrice);
        long total = product(unit, wanted);
        long lost = Math.max(0L, feeLost);
        String state = text(status);
        if (state.length() == 0) {
            state = got >= wanted ? "filled" : "open";
        }
        return new Operation(TABLE_ORDER, id, KIND_BUY_ORDER, itemId, itemName, market,
                quality, wanted, unit, total, got, wanted, taxPaid, lost, source,
                createdAt, state, total, MONEY_SPENT);
    }

    /**
     * Traduce una fila de {@code sell_orders} (orden de venta).
     *
     * <p>Si se canceló con pérdida, la fila enseña esa pérdida y no vuelve a
     * contar la tasa de publicación como impuesto (sería el mismo dinero dos
     * veces). Mientras sigue viva, el importe es el valor puesto en venta y la
     * tasa pagada va a impuestos.</p>
     */
    public static Operation fromSellOrder(long id, String itemId, String itemName, String market,
                                          int quality, int listed, int sold, long basePrice,
                                          long feePaid, long feeLost, String status,
                                          String source, long createdAt) {
        int put = Math.max(0, listed);
        int gone = Math.max(0, Math.min(sold, put));
        long unit = Math.max(0L, basePrice);
        long total = product(unit, put);
        long lost = Math.max(0L, feeLost);
        boolean cancelled = lost > 0L || "cancelled".equals(status)
                || "canceled".equals(status);
        long tax = cancelled ? 0L : Math.max(0L, feePaid);
        long amount = cancelled ? lost : total;
        String money = cancelled ? MONEY_LOSS : MONEY_LISTED;
        return new Operation(TABLE_SELL_ORDER, id, KIND_SELL_ORDER, itemId, itemName, market,
                quality, put, unit, total, gone, put, tax, lost, source, createdAt,
                status, amount, money);
    }

    /** True si la fila se puede deshacer desde Operaciones. */
    public boolean isManual() {
        return SOURCE_MANUAL.equals(source);
    }

    /**
     * True si la fila se puede editar a pantalla completa (fase D).
     *
     * <p>Solo las operaciones manuales directas: una compra directa vive en
     * {@code trades} y una venta directa en {@code sales}. Las órdenes, las
     * filas capturadas y los trades sueltos de venta que no pasaron por el
     * Almacén no se editan desde aquí, porque sus métodos transaccionales
     * esperan exactamente esas tablas.</p>
     */
    public boolean canEdit() {
        if (!isManual()) {
            return false;
        }
        if (KIND_PURCHASE.equals(kind)) {
            return TABLE_TRADE.equals(refType);
        }
        if (KIND_SALE.equals(kind)) {
            return TABLE_SALE.equals(refType);
        }
        return false;
    }

    /**
     * True si la fila se puede deshacer desde Operaciones.
     *
     * <p>Solo las compras directas manuales: la app instalada no ofrece
     * deshacer en ventas (el stock ya salió), ni en órdenes o ventas por
     * orden, que tienen su propio ciclo de vida (cancelar, completar).</p>
     */
    public boolean canUndo() {
        return isManual() && KIND_PURCHASE.equals(kind);
    }

    /** True si la fila suma unidades vendidas (orden de venta). */
    public boolean isSellOrder() {
        return KIND_SELL_ORDER.equals(kind);
    }

    /** Impuesto de una venta directa: 8 % del bruto, redondeado como {@link Tax}. */
    private static long directSaleTax(long total) {
        if (total <= 0L) {
            return 0L;
        }
        try {
            return total - Tax.cleanReturn(total, DIRECT_SALE_TAX_BP);
        } catch (IllegalArgumentException overflow) {
            // Un importe imposible no debe tumbar la pantalla: sin desglose.
            return 0L;
        }
    }

    /** Multiplicación monetaria con tope en vez de desbordamiento negativo. */
    private static long product(long unit, int quantity) {
        if (unit <= 0L || quantity <= 0) {
            return 0L;
        }
        if (unit > Long.MAX_VALUE / quantity) {
            return Long.MAX_VALUE;
        }
        return unit * (long) quantity;
    }

    /** Texto nunca {@code null}. */
    private static String text(String value) {
        return value == null ? "" : value;
    }

    /** Calidad válida 1..5; las filas antiguas con 0 se muestran como 1. */
    private static int clampQuality(int quality) {
        if (quality < 1) {
            return 1;
        }
        return quality > 5 ? 5 : quality;
    }
}

package com.dsh.albiontracker.data;

/**
 * Compra directa registrada a mano desde «Nueva orden» (9.4.0).
 *
 * <p>El desplegable «Impuesto» de la pantalla tiene dos modos: la orden de
 * compra (2,5 %) y la compra directa (0 %). En el modo directo no hay orden ni
 * tasa de publicación: la operación nace cerrada en {@code trades} y las
 * unidades entran en el Almacén en el mismo mercado. Esta clase reúne los
 * valores de la fila para que la pantalla, el repositorio y las pruebas usen
 * exactamente la misma aritmética y las mismas marcas ({@code kind='buy'},
 * {@code mode='direct'} y {@code source='manual'}).</p>
 *
 * <p>Sin dependencias de Android: se prueba en la JVM, sin base de datos ni
 * emulador.</p>
 */
public final class ManualPurchase {

    /** Tipo de la fila de {@code trades}: es una compra, no una venta. */
    public static final String KIND_BUY = "buy";

    /** Modalidad de la operación: compra directa, sin orden de por medio. */
    public static final String MODE_DIRECT = "direct";

    /** Origen de una compra tecleada en la app. */
    public static final String SOURCE_MANUAL = Operation.SOURCE_MANUAL;

    private final String itemId;
    private final String itemName;
    private final String market;
    private final int quality;
    private final long unitPrice;
    private final int quantity;
    private final long at;
    private final long total;

    private ManualPurchase(String itemId, String itemName, String market, int quality,
                           long unitPrice, int quantity, long at) {
        this.itemId = itemId;
        this.itemName = itemName;
        this.market = market;
        this.quality = quality;
        this.unitPrice = unitPrice;
        this.quantity = quantity;
        this.at = at;
        this.total = SellListing.orderValue(quantity, unitPrice);
    }

    /**
     * Compra directa calculada con los datos del formulario.
     *
     * <p>Si el nombre viene vacío se usa el id del catálogo (es lo que pinta la
     * app instalada). La marca {@code at} 0 o negativa se resuelve como
     * «ahora»; una fecha negativa se rechaza.</p>
     *
     * @param itemId    id del catálogo (obligatorio)
     * @param itemName  nombre visible; vacío = se usa {@code itemId}
     * @param market    ciudad de compra y de almacenamiento (obligatoria)
     * @param quality   calidad 1..5
     * @param unitPrice precio unitario en plata (0 permitido, nunca negativo)
     * @param quantity  unidades compradas (1 o más)
     * @param at        marca de la operación; 0 = ahora
     * @throws IllegalArgumentException si falta el objeto o el mercado, la
     *         calidad, la cantidad, el precio o la fecha no son válidos
     */
    public static ManualPurchase of(String itemId, String itemName, String market, int quality,
                                    long unitPrice, int quantity, long at) {
        String id = trim(itemId);
        if (id == null) {
            throw new IllegalArgumentException("itemId vacío");
        }
        String city = trim(market);
        if (city == null) {
            throw new IllegalArgumentException("market vacío");
        }
        if (quality < 1 || quality > 5) {
            throw new IllegalArgumentException("quality fuera de 1..5: " + quality);
        }
        if (quantity < 1) {
            throw new IllegalArgumentException("quantity < 1: " + quantity);
        }
        if (unitPrice < 0L) {
            throw new IllegalArgumentException("unitPrice < 0: " + unitPrice);
        }
        if (at < 0L) {
            throw new IllegalArgumentException("at < 0: " + at);
        }
        String name = trim(itemName);
        long when = at > 0L ? at : System.currentTimeMillis();
        return new ManualPurchase(id, name == null ? id : name, city, quality, unitPrice,
                quantity, when);
    }

    /** Id del catálogo del objeto comprado. */
    public String itemId() {
        return itemId;
    }

    /** Tipo de la fila de {@code trades}: siempre {@link #KIND_BUY}. */
    public String kind() {
        return KIND_BUY;
    }

    /** Modalidad de la operación: siempre {@link #MODE_DIRECT}. */
    public String mode() {
        return MODE_DIRECT;
    }

    /** Origen de la fila: siempre {@link #SOURCE_MANUAL}. */
    public String source() {
        return SOURCE_MANUAL;
    }

    /** Nombre visible; nunca vacío (si faltaba, es el id). */
    public String itemName() {
        return itemName;
    }

    /** Ciudad de compra y, a la vez, de almacenamiento. */
    public String market() {
        return market;
    }

    /** Calidad del objeto (1..5). */
    public int quality() {
        return quality;
    }

    /** Precio unitario pagado, sin impuesto. */
    public long unitPrice() {
        return unitPrice;
    }

    /** Unidades compradas. */
    public int quantity() {
        return quantity;
    }

    /** Marca de la operación (nunca 0: se resuelve a «ahora»). */
    public long at() {
        return at;
    }

    /**
     * Coste unitario con el que entra en el Almacén.
     *
     * <p>Aunque la compra directa sea el modo del <b>0 %</b> (sin tasa de
     * publicación), la 9.4.0 real guarda en el Almacén el coste con el
     * <b>2,5 %</b> aplicado: su base de datos tiene 500 → 513 y el código
     * descompilado usa {@code withTax(250, unitPrice)}. Se replica para que el
     * stock y la ganancia cuadren con la app instalada.</p>
     */
    public long priceWithTax() {
        return Tax.withTax(unitPrice, Tax.ORDER_TAX_BP);
    }

    /** Importe bruto de la compra: {@code precio × cantidad}, sin impuesto. */
    public long total() {
        return total;
    }

    /** Texto recortado, o {@code null} si es nulo o queda vacío. */
    private static String trim(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() == 0 ? null : trimmed;
    }

    @Override
    public String toString() {
        return "ManualPurchase{" + market + ", " + itemId + "/q" + quality + ", "
                + quantity + "×" + unitPrice + ", at=" + at + "}";
    }
}

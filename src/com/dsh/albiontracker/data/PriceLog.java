package com.dsh.albiontracker.data;

/**
 * Entrada del histórico de precios (fila de {@code price_log}).
 *
 * <p>Inmutable. Se registra un cambio de precio de un objeto del catálogo
 * ({@code itemId}) en una ciudad y una calidad.</p>
 *
 * <p>{@code runId} es la tanda de la sincronización que escribió la fila: todas
 * las que salen de un mismo barrido de precios comparten valor y la pestaña
 * Captura las enseña juntas, en una sola tarjeta. Vale {@code 0} en las filas
 * anteriores al esquema 21, que no se pueden agrupar por tanda.</p>
 */
public final class PriceLog {

    private final long id;
    private final String city;
    private final String itemId;
    private final String itemName;
    private final int quality;
    private final long oldPrice;
    private final long newPrice;
    private final long at;
    private final long runId;

    /** Reconstruye una entrada del histórico. */
    public PriceLog(long id, String city, String itemId, String itemName, int quality,
                    long oldPrice, long newPrice, long at, long runId) {
        if (city == null || city.length() == 0) {
            throw new IllegalArgumentException("city vacía");
        }
        if (itemId == null || itemId.length() == 0) {
            throw new IllegalArgumentException("itemId vacío");
        }
        if (quality < 1 || quality > 5) {
            throw new IllegalArgumentException("quality fuera de 1..5: " + quality);
        }
        if (oldPrice < 0L || newPrice < 0L) {
            throw new IllegalArgumentException("precio negativo");
        }
        if (at < 0L) {
            throw new IllegalArgumentException("at < 0: " + at);
        }
        this.id = id;
        this.city = city;
        this.itemId = itemId;
        this.itemName = itemName == null || itemName.length() == 0 ? itemId : itemName;
        this.quality = quality;
        this.oldPrice = oldPrice;
        this.newPrice = newPrice;
        this.at = at;
        // Una tanda nunca es negativa; un valor raro se toma como «sin tanda».
        this.runId = runId < 0L ? 0L : runId;
    }

    public long id() {
        return id;
    }

    public String city() {
        return city;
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

    public long oldPrice() {
        return oldPrice;
    }

    public long newPrice() {
        return newPrice;
    }

    public long at() {
        return at;
    }

    /** Tanda de la sincronización que escribió la fila; 0 si es anterior al esquema 21. */
    public long runId() {
        return runId;
    }

    @Override
    public String toString() {
        return "PriceLog{" + id + ", " + city + ", " + itemId + "(" + itemName + ")"
                + "/q" + quality + ", " + oldPrice + " -> " + newPrice + ", at=" + at
                + ", run=" + runId + "}";
    }
}

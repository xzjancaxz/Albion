package com.dsh.albiontracker.data;

/**
 * Detalle agregado de una sesión de captura: un objeto en una ciudad.
 *
 * <p>Es la fila de {@code capture_session_items} ya leída: cuántas ofertas de
 * ese objeto se vieron en esa ciudad y con qué rango de precios. No hay una
 * fila por oferta a propósito (ver {@link CaptureOffers}).</p>
 */
public final class CaptureSessionItem {

    private final long sessionId;
    private final String itemId;
    private final String itemName;
    private final String city;
    private final int offers;
    private final long minPrice;
    private final long maxPrice;
    private final long lastPrice;

    public CaptureSessionItem(long sessionId, String itemId, String itemName, String city,
                              int offers, long minPrice, long maxPrice, long lastPrice) {
        this.sessionId = Math.max(0L, sessionId);
        this.itemId = itemId == null ? "" : itemId;
        this.itemName = itemName == null || itemName.length() == 0
                ? this.itemId : itemName;
        this.city = city == null ? "" : city;
        this.offers = Math.max(0, offers);
        this.minPrice = Math.max(0L, minPrice);
        this.maxPrice = Math.max(0L, maxPrice);
        this.lastPrice = Math.max(0L, lastPrice);
    }

    public long sessionId() {
        return sessionId;
    }

    public String itemId() {
        return itemId;
    }

    public String itemName() {
        return itemName;
    }

    public String city() {
        return city;
    }

    public int offers() {
        return offers;
    }

    public long minPrice() {
        return minPrice;
    }

    public long maxPrice() {
        return maxPrice;
    }

    public long lastPrice() {
        return lastPrice;
    }
}

package com.dsh.albiontracker.data;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Ofertas de una captura agregadas por objeto + ciudad.
 *
 * <p>El mercado del juego manda cientos de ofertas del mismo objeto (una por
 * lote) en cada página: guardar una fila por oferta llenaba la base con datos
 * repetidos y el detalle de la sesión no se podía leer. Aquí se suman las
 * ofertas de cada combinación objeto + ciudad y se conservan el precio mínimo,
 * el máximo y el último visto.</p>
 *
 * <p>Clase pura (sin Android) para poder probarla sin dispositivo. Las filas
 * son inmutables: agregar una oferta sustituye la fila por una nueva, así una
 * copia de {@link #rows()} se puede leer desde otro hilo sin carreras.</p>
 */
public final class CaptureOffers {

    /** Ciudad de reserva mientras el juego no ha dicho en qué mapa estamos. */
    public static final String CITY_UNKNOWN = "Mercado";

    /**
     * Id de mapa con el que el juego nombra Fort Sterling.
     *
     * <p>Los precios ya se guardan con el nombre de la ciudad
     * ({@code price_log}, {@code prices}), así que el detalle de la sesión usa
     * el mismo nombre: si no, la misma ciudad saldría dos veces.</p>
     */
    private static final String FORT_STERLING_ID = "4301";

    /** Tope de combinaciones por sesión, para que una captura eterna no crezca sin fin. */
    private static final int MAX_ROWS = 4000;

    /** Separador de la clave interna: no aparece en ids ni en nombres de ciudad. */
    private static final char KEY_SEPARATOR = '\u0001';

    /** Una fila del detalle: un objeto en una ciudad. Inmutable. */
    public static final class Row {
        private final String itemId;
        private final String itemName;
        private final String city;
        private final int offers;
        private final long minPrice;
        private final long maxPrice;
        private final long lastPrice;

        private Row(String itemId, String itemName, String city, int offers,
                    long minPrice, long maxPrice, long lastPrice) {
            this.itemId = itemId;
            this.itemName = itemName;
            this.city = city;
            this.offers = offers;
            this.minPrice = minPrice;
            this.maxPrice = maxPrice;
            this.lastPrice = lastPrice;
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

    private final Map<String, Row> rows = new LinkedHashMap<String, Row>();
    private final Set<String> itemIds = new LinkedHashSet<String>();
    private final Set<String> cities = new LinkedHashSet<String>();
    private int offers;

    /**
     * Suma una oferta. Las que no traen objeto o precio ({@code price <= 0}) se
     * ignoran: no son una oferta real y contarían objetos que no existen.
     *
     * @param city ubicación del personaje al llegar la oferta; puede venir vacía
     */
    public void add(String itemId, String itemName, String city, long price) {
        if (itemId == null || itemId.length() == 0 || price <= 0L) {
            return;
        }
        String place = normalizeCity(city);
        String key = key(itemId, place);
        Row previous = rows.get(key);
        if (previous == null && rows.size() >= MAX_ROWS) {
            // Con el detalle lleno, la oferta no se guarda: tampoco se cuenta,
            // o el resumen diría más ofertas que filas tiene el detalle.
            return;
        }
        String name = itemName != null && itemName.length() > 0
                ? itemName
                : previous != null ? previous.itemName() : itemId;
        offers++;
        itemIds.add(itemId);
        cities.add(place);
        if (previous == null) {
            rows.put(key, new Row(itemId, name, place, 1, price, price, price));
            return;
        }
        rows.put(key, new Row(itemId, name, place, previous.offers() + 1,
                Math.min(previous.minPrice(), price),
                Math.max(previous.maxPrice(), price), price));
    }

    /** Ofertas contadas en la sesión. */
    public int offers() {
        return offers;
    }

    /** Objetos distintos vistos en la sesión. */
    public int itemCount() {
        return itemIds.size();
    }

    /** Ciudades distintas vistas en la sesión. */
    public int cityCount() {
        return cities.size();
    }

    /** Detalle agregado; la lista es una copia y las filas no cambian. */
    public List<Row> rows() {
        return new ArrayList<Row>(rows.values());
    }

    /** Deja el acumulador como recién creado (captura nueva). */
    public void clear() {
        rows.clear();
        itemIds.clear();
        cities.clear();
        offers = 0;
    }

    /** Clave interna objeto + ciudad. */
    private static String key(String itemId, String city) {
        return itemId + KEY_SEPARATOR + city;
    }

    /**
     * Nombre de la ciudad tal y como se guarda en la base: vacío → «Mercado»
     * (el juego aún no ha dicho el mapa) y el id de mapa de Fort Sterling →
     * su nombre.
     */
    public static String normalizeCity(String location) {
        if (location == null) {
            return CITY_UNKNOWN;
        }
        String value = location.trim();
        if (value.length() == 0) {
            return CITY_UNKNOWN;
        }
        if (FORT_STERLING_ID.equals(value)) {
            return "Fort Sterling";
        }
        return value;
    }
}

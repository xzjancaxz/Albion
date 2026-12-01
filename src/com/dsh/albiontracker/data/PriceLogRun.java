package com.dsh.albiontracker.data;

/**
 * Una tanda de precios: todas las filas que escribió una misma sincronización.
 *
 * <p>Es lo que la pestaña Captura enseña en una tarjeta («N precios · M objetos ·
 * K ciudades» y el horario) en vez de una fila por cambio. Al tocarla se abre
 * el detalle objeto por objeto con el precio viejo y el nuevo.</p>
 *
 * <p>Las filas anteriores al esquema 21 no tienen tanda ({@code runId = 0}); se
 * agrupan por minuto, que es la mejor aproximación disponible sin reescribir el
 * histórico: {@link #minuteStart()} dice a qué minuto pertenece el grupo.</p>
 */
public final class PriceLogRun {

    private final long runId;
    private final long minuteStart;
    private final long firstAt;
    private final long lastAt;
    private final int prices;
    private final int items;
    private final int cities;

    /**
     * @param runId       tanda real; 0 cuando el grupo viene de filas antiguas
     * @param minuteStart minuto (ms, redondeado hacia abajo) del grupo antiguo;
     *                    0 cuando hay {@code runId}
     */
    public PriceLogRun(long runId, long minuteStart, long firstAt, long lastAt,
                       int prices, int items, int cities) {
        this.runId = runId < 0L ? 0L : runId;
        this.minuteStart = minuteStart < 0L ? 0L : minuteStart;
        this.firstAt = firstAt < 0L ? 0L : firstAt;
        this.lastAt = Math.max(this.firstAt, lastAt);
        this.prices = Math.max(0, prices);
        this.items = Math.max(0, items);
        this.cities = Math.max(0, cities);
    }

    /** Tanda de la sincronización; 0 si el grupo es de filas anteriores al esquema 21. */
    public long runId() {
        return runId;
    }

    /** Minuto al que pertenece un grupo antiguo ({@code runId == 0}). */
    public long minuteStart() {
        return minuteStart;
    }

    public long firstAt() {
        return firstAt;
    }

    public long lastAt() {
        return lastAt;
    }

    /** Cuántos precios cambiaron en la tanda. */
    public int prices() {
        return prices;
    }

    /** Cuántos objetos distintos (sin contar calidad ni ciudad). */
    public int items() {
        return items;
    }

    /** En cuántas ciudades distintas. */
    public int cities() {
        return cities;
    }

    /** True si el grupo sale de filas antiguas (agrupadas por minuto). */
    public boolean legacy() {
        return runId <= 0L;
    }

    @Override
    public String toString() {
        return "PriceLogRun{run=" + runId + ", minuto=" + minuteStart + ", at=" + firstAt
                + ".." + lastAt + ", precios=" + prices + ", objetos=" + items
                + ", ciudades=" + cities + "}";
    }
}

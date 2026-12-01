package com.dsh.albiontracker.data;

/**
 * Una sesión de captura: cuándo empezó y terminó y qué se contó.
 *
 * <p>Los números son del resumen, no del detalle: {@code offers} cuenta ofertas
 * capturadas, {@code items} objetos distintos, {@code cities} ciudades
 * distintas y {@code trades} operaciones guardadas en la base. El detalle por
 * objeto y ciudad vive en {@code capture_session_items}.</p>
 *
 * <p>{@code ended_at = 0} significa «en curso»: si el proceso muere sin
 * detener la captura, la sesión se queda así y la pantalla la enseña abierta
 * hasta que arranca la siguiente (que la cierra).</p>
 */
public final class CaptureSession {

    private final long id;
    private final long startedAt;
    private final long endedAt;
    private final int offers;
    private final int items;
    private final int cities;
    private final int trades;

    public CaptureSession(long id, long startedAt, long endedAt, int offers, int items,
                          int cities, int trades) {
        // Una fila tocada a mano o de una versión anterior no puede tumbar la
        // pantalla: los negativos se quedan a cero en vez de lanzar.
        this.id = Math.max(0L, id);
        this.startedAt = Math.max(0L, startedAt);
        this.endedAt = Math.max(0L, endedAt);
        this.offers = Math.max(0, offers);
        this.items = Math.max(0, items);
        this.cities = Math.max(0, cities);
        this.trades = Math.max(0, trades);
    }

    public long id() {
        return id;
    }

    public long startedAt() {
        return startedAt;
    }

    public long endedAt() {
        return endedAt;
    }

    public int offers() {
        return offers;
    }

    public int items() {
        return items;
    }

    public int cities() {
        return cities;
    }

    public int trades() {
        return trades;
    }

    /** ¿La captura sigue abierta? (nunca se cerró: sin hora de fin). */
    public boolean running() {
        return endedAt == 0L;
    }

    /** Duración conocida en milisegundos; 0 mientras la sesión está en curso. */
    public long durationMs() {
        return running() ? 0L : Math.max(0L, endedAt - startedAt);
    }
}

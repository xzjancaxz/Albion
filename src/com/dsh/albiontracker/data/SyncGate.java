package com.dsh.albiontracker.data;

/**
 * Candado global de las sincronizaciones de precios.
 *
 * <p>Solo puede haber una pasada a la vez: la manual (pestaña Mercado) y la
 * automática (trabajo horario) pedían a AODP a la vez sin saberlo, y al sumar
 * su ritmo llegaba el HTTP 429. La pasada que llega segunda se salta en vez de
 * duplicar peticiones.</p>
 *
 * <p>También centraliza la petición de cancelación: el botón «Detener» de la
 * página y cualquier otro punto llaman a {@link #requestCancel()} y los bucles
 * de descarga lo consultan; así se corta sin depender de la instancia de la
 * página que lanzó la descarga.</p>
 */
public final class SyncGate {

    /** Dueño actual: {@code "manual"} o {@code "auto"}. */
    private static final Object LOCK = new Object();
    private static boolean busy;
    private static String owner;
    private static boolean cancelRequested;

    private SyncGate() {
    }

    /**
     * Intenta empezar una pasada.
     *
     * @return {@code true} si no había otra en curso (y limpia cualquier
     *         cancelación anterior)
     */
    public static boolean tryStart(String who) {
        synchronized (LOCK) {
            if (busy) {
                return false;
            }
            busy = true;
            owner = who;
            cancelRequested = false;
            return true;
        }
    }

    /** Suelta el candado si lo tiene {@code who} (idempotente). */
    public static void finish(String who) {
        synchronized (LOCK) {
            if (!busy) {
                return;
            }
            if (who == null || who.equals(owner)) {
                busy = false;
                owner = null;
                cancelRequested = false;
            }
        }
    }

    /** ¿Hay una pasada en curso? */
    public static boolean isBusy() {
        synchronized (LOCK) {
            return busy;
        }
    }

    /** Pide que la pasada en curso se corte en la siguiente comprobación. */
    public static void requestCancel() {
        synchronized (LOCK) {
            if (busy) {
                cancelRequested = true;
            }
        }
    }

    /** ¿Se pidió cancelar la pasada en curso? */
    public static boolean cancelRequested() {
        synchronized (LOCK) {
            return cancelRequested;
        }
    }
}

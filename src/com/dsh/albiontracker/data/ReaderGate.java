package com.dsh.albiontracker.data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Puerta de lectores sobre un recurso compartido (la conexión SQLite).
 *
 * <p>Cuenta cuántos lectores están usando la conexión y decide cuándo se puede
 * cerrar de verdad. Sin esto, {@code Repository#close()} cerraba la conexión
 * mientras otro hilo leía: la operación fallaba con
 * {@code IllegalStateException} y la lectura se perdía.</p>
 *
 * <p>El dueño del recurso llama a {@link #requestClose(Object)} cuando quiere
 * cerrarlo. Si hay lectores activos, el recurso queda aplazado y se devuelve
 * en el {@link #release()} del último lector; si no hay ninguno, se devuelve
 * al momento. Quien recibe la lista es quien cierra los recursos (esta clase
 * no conoce SQLite).</p>
 *
 * <p>Clase pura (sin Android) para que la coordinación tenga pruebas propias
 * con dos hilos, sin emulador.</p>
 *
 * @param <T> tipo del recurso cuyo cierre se difiere
 */
final class ReaderGate<T> {

    /** Lectores activos en este momento. */
    private final AtomicInteger active = new AtomicInteger();

    /** Recursos cuyo cierre pidió el dueño mientras había lectores. */
    private final List<T> deferred = new ArrayList<T>();

    /** Registra un lector antes de pedir el recurso. */
    void acquire() {
        active.incrementAndGet();
    }

    /**
     * Suelta la reserva de un lector.
     *
     * @return recursos que hay que cerrar ahora (vacía mientras queden lectores)
     */
    List<T> release() {
        if (active.decrementAndGet() != 0) {
            return Collections.emptyList();
        }
        synchronized (this) {
            return drainLocked();
        }
    }

    /**
     * Pide cerrar un recurso respetando a los lectores activos.
     *
     * @return recursos que hay que cerrar ahora (vacía si el cierre se aplaza)
     */
    List<T> requestClose(T resource) {
        synchronized (this) {
            if (active.get() > 0) {
                deferred.add(resource);
                return Collections.emptyList();
            }
            List<T> out = drainLocked();
            out.add(resource);
            return out;
        }
    }

    /** Lectores activos ahora mismo (para diagnósticos y pruebas). */
    int active() {
        return active.get();
    }

    /** Vacía la lista de cierres aplazados; quien llama tiene el monitor. */
    private List<T> drainLocked() {
        if (deferred.isEmpty()) {
            return new ArrayList<T>();
        }
        List<T> out = new ArrayList<T>(deferred);
        deferred.clear();
        return out;
    }
}

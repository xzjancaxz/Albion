package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.data.SyncScheduler;

/**
 * Cadencia de la sincronización automática.
 *
 * <p>Fija lo que se rompió dos veces: el intervalo (una hora, sin selector) y
 * que la antigüedad que se considera «vieja» sea una <b>duración</b> y no un
 * instante. Aquella confusión dejaba el corte en 1970 y la pasada no refrescaba
 * nada.</p>
 */
final class SyncWindowTest {

    private SyncWindowTest() {
    }

    static void run() {
        Check.group("Sincronización automática");

        Check.ok(SyncScheduler.INTERVAL_MS == 3_600_000L,
                "la cadencia es de una hora");
        Check.ok(SyncScheduler.STALE_MS == SyncScheduler.INTERVAL_MS,
                "un precio es viejo al cumplir la cadencia");

        long now = 1_700_000_000_000L;
        Check.ok(SyncScheduler.nextAt(now) == now + 3_600_000L,
                "la próxima pasada es ahora + 1 h");
        Check.ok(SyncScheduler.nextAt(now) - now == SyncScheduler.STALE_MS,
                "la ventana de frescura y la cadencia coinciden");

        // La decisión de verdad la toma SyncScheduler.isStale (la misma que usa
        // PriceRepository.idsStaleFor): se prueba la comparación, no la copia
        // de la fórmula. Un instante absoluto usado como duración dejaría el
        // corte en 1970 y estos casos lo detectan.
        Check.ok(SyncScheduler.isStale(now, now - 2L * 3_600_000L),
                "un precio de hace 2 h está viejo");
        Check.ok(!SyncScheduler.isStale(now, now - 5L * 60_000L),
                "un precio de hace 5 min sigue fresco");
        Check.ok(!SyncScheduler.isStale(now, now - SyncScheduler.STALE_MS),
                "el corte es estricto: justo una hora todavía no está viejo");
        Check.ok(!SyncScheduler.isStale(now, now + 3_600_000L),
                "un precio con fecha futura (reloj movido) no está viejo");
    }
}

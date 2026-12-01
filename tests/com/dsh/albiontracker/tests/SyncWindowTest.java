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

        // Un instante absoluto no puede servir como duración: el corte tiene que
        // caer en el futuro reciente, no en 1970.
        long cutoff = now - SyncScheduler.STALE_MS;
        Check.ok(cutoff > 0L && cutoff < now,
                "el corte de antigüedad cae entre 1970 y ahora");
        Check.ok(now - SyncScheduler.STALE_MS == now - 3_600_000L,
                "el corte está a una hora del presente");
    }
}

package com.dsh.albiontracker.data;

import com.dsh.albiontracker.AppLog;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Sincronización automática: dispara la actualización de los precios guardados
 * que estén viejos y prueba unos cuantos objetos sin precio para descubrir si
 * han aparecido datos nuevos. Se reprograma sola al terminar.
 *
 * <p>El receptor es solo el disparador fino: comprueba el interruptor y le
 * pasa el trabajo pesado a {@link AutoSyncJobService} con {@code JobScheduler}.
 * Antes lo hacía todo un hilo con {@code goAsync()}: ocho mercados con esperas
 * de 350 ms por lote superaban la vida de un receptor y el sistema podía matar
 * el proceso a mitad de la pasada (misma selección de mercados y mismo
 * comportamiento, ahora dentro del servicio).</p>
 */
public final class AutoSyncReceiver extends BroadcastReceiver {

    public static final String ACTION_AUTO_SYNC = "com.dsh.albiontracker.AUTO_SYNC";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null) {
            return;
        }
        Context app = context.getApplicationContext();
        if (app == null) {
            app = context;
        }
        if (!new Settings(app).autoSyncEnabled()) {
            // Apagado: que no quede una alarma vieja dando vueltas.
            SyncScheduler.apply(app, false);
            return;
        }
        // Nada de red ni de base de datos aquí: el receptor solo encola.
        if (!AutoSyncJobService.schedule(app)) {
            // Sin JobScheduler (o rechazado) la cadena no puede quedarse sin la
            // siguiente alarma o la sincronización no volvería a ejecutarse.
            AppLog.log("AutoSync",
                    "no se pudo encolar el trabajo; se reprograma la alarma");
            SyncScheduler.afterRun(app, true);
        }
    }
}

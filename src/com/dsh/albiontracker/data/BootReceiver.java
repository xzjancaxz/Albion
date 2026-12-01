package com.dsh.albiontracker.data;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Rearma la sincronización automática tras reiniciar el móvil o actualizar la
 * app.
 *
 * <p>Las alarmas de {@code AlarmManager} no sobreviven a un reinicio, y la app
 * no tenía ningún receptor de {@code BOOT_COMPLETED}: el interruptor de Ajustes
 * seguía encendido pero no había nada programado hasta que el usuario abría la
 * app otra vez.</p>
 */
public final class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            return;
        }
        Context app = context.getApplicationContext();
        if (app == null) {
            app = context;
        }
        // La actualización ya se instaló: sobran los APK descargados.
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            UpdateDownloader.cleanup(app);
        }
        // Solo lee la preferencia y programa una alarma: nada de red ni de base
        // de datos dentro del receptor (el trabajo lo hace AutoSyncReceiver).
        SyncScheduler.rearm(app, new Settings(app).autoSyncEnabled());
    }
}

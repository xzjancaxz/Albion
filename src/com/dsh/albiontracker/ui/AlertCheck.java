package com.dsh.albiontracker.ui;

import com.dsh.albiontracker.AppLog;

import android.app.Activity;
import android.content.Context;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.data.Repository;

import java.util.List;

/** Comprueba los avisos de precio y los publica en la campana. */
public final class AlertCheck {

    private AlertCheck() {
    }

    /**
     * Lanza la comprobación en el hilo de datos.
     *
     * <p>El contexto de aplicación y el título se capturan <b>aquí</b>, en el
     * hilo que llama (el principal): el Runnable no toca la Activity ni la
     * retiene durante toda la tarea (trimLogNow + consulta + escritura). Antes
     * se pasaba la Activity al hilo de datos y se llamaba a
     * {@code activity.getString(...)} desde él; si la pantalla moría mientras
     * tanto, la tarea seguía con una Activity destruida.</p>
     */
    public static void check(final Activity activity) {
        if (activity == null) {
            return;
        }
        Context appContext = activity.getApplicationContext();
        if (appContext == null) {
            // Sin contexto de aplicación no hay forma segura de abrir la base
            // desde el hilo de datos: se omite antes que retener la Activity.
            return;
        }
        final Context context = appContext;
        final String title = activity.getString(R.string.alert_title);
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                final Repository repo = new Repository(context);
                try {
                    repo.trimLogNow();
                    List<Repository.Alert> hits = repo.takeTriggeredAlerts();
                    // Notices.add está sincronizado y no toca vistas: se puede
                    // publicar desde el hilo de datos.
                    for (int i = 0; i < hits.size(); i++) {
                        Repository.Alert hit = hits.get(i);
                        String name = hit.nameEs != null && hit.nameEs.length() > 0
                                ? hit.nameEs : hit.name;
                        Notices.add(title, name + " · " + hit.city, false);
                    }
                    // Solo después de publicarlos se borran de la base.
                    repo.confirmTriggeredAlerts();
                } catch (RuntimeException error) {
                    AppLog.failure("AlertCheck", "AlertCheck#run", error);
                } finally {
                    try {
                        repo.close();
                    } catch (RuntimeException error) {
                        AppLog.failure("AlertCheck", "AlertCheck#run", error);
                        // ya cerrada
                    }
                }
            }
        });
    }
}

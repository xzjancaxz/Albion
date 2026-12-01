package com.dsh.albiontracker;

import android.app.Application;

/** Punto de arranque: instala el registro de fallos antes que todo lo demás. */
public final class App extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        AppLog.init(this);
        // Nombres de mapa para «Ubicación» y para distinguir ciudades.
        com.dsh.albiontracker.data.MapIndex.preload(this);
        // Las tablas de índice numérico son grandes (12.248 objetos y ~5.500
        // mobs): se leen en un hilo de datos para que la primera pantalla de
        // Actividad no las parsee en el hilo que pinta.
        final android.content.Context warmContext = getApplicationContext();
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                com.dsh.albiontracker.data.ItemIndex.warm(warmContext);
                com.dsh.albiontracker.data.MobIndex.warm(warmContext);
            }
        });
    }
}

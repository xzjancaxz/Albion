package com.dsh.albiontracker.data;

/**
 * Reengancha la captura cuando PCAPdroid ya está capturando; no la enciende sola.
 *
 * <p>Antes, al abrir la app (y al entrar en cada página) se lanzaba un intent de
 * control a PCAPdroid para arrancar la captura. Ese auto-arranque sale del
 * contexto de la aplicación, no de una Activity, así que PCAPdroid no puede
 * identificar al llamador y mostraba su diálogo de permiso («Solicitud de
 * control por PCAPdroid») <b>cada vez</b> que se abría la app.</p>
 *
 * <p>Ahora la captura solo se enciende con el botón Capturar, que sí lanza el
 * intent desde la Activity: PCAPdroid puede identificar a la app y, tras
 * aceptar el permiso la primera vez, lo recuerda. Aquí solo queda lo que no
 * abre ningún diálogo: si PCAPdroid ya está capturando (VPN activa), se
 * reengancha el receptor de esta app (por ejemplo tras reiniciarla).</p>
 */
public final class CaptureKeepAlive {

    private static final long RESTART_COOLDOWN_MS = 60_000L;

    /**
     * Tope de reinicios automáticos de la captura (SA1-04). Cada reinicio
     * lanza dos intents de control a PCAPdroid y puede robar el foco; sin tope,
     * una captura que sigue sin datos se reiniciaba para siempre. El contador
     * se persiste en Ajustes y solo se reinicia cuando vuelven a llegar datos.
     */
    private static final int MAX_AUTO_RESTARTS = 3;

    private static long lastRestartAt;
    private static boolean warnedOff;
    private static boolean warnedRestarts;

    private CaptureKeepAlive() {
    }

    /**
     * Con PCAPdroid capturando, mantiene el receptor en marcha. Sin captura,
     * no hace nada: encenderla es cosa del botón Capturar.
     */
    public static void ensure(android.content.Context context) {
        if (context == null) {
            return;
        }
        try {
            // «Registrar actividad» decide solo si se escribe el resumen de la
            // sesión (lo mira CaptureService#logEvents); NO decide si la
            // captura sigue enganchada. Antes, con el interruptor apagado, no
            // se reenganchaba el receptor ni se arrancaba CaptureService aunque
            // PCAPdroid estuviera capturando.
            Settings settings = new Settings(context);
            if (!CaptureControl.installed(context)) {
                return;
            }
            if (!CaptureControl.vpnActive(context)) {
                // Sin VPN no hay captura en marcha. Aquí antes se llamaba a
                // CaptureControl.start y eso abría el diálogo de PCAPdroid en
                // cada apertura de la app.
                if (!warnedOff) {
                    warnedOff = true;
                    com.dsh.albiontracker.AppLog.log("Capture",
                            "captura apagada: se enciende con el botón Capturar");
                }
                return;
            }
            // VPN activa: PCAPdroid está capturando. El receptor tiene que
            // estar escuchando (tras un reinicio de la app, por ejemplo).
            CaptureService.start(context);
            if (CaptureReceiver.receivedBytes() > 0L) {
                // Hay datos: la captura está sana. Se rearma el tope de
                // reinicios para una próxima racha sin datos.
                if (settings.captureRestartCount() != 0) {
                    settings.setCaptureRestartCount(0);
                }
                warnedRestarts = false;
                return;
            }
            if (CaptureReceiver.hasClient()) {
                // Receptor vivo con el cliente aceptado: el exportador está
                // conectado y el mercado puede estar simplemente tranquilo.
                // Reiniciar aquí no arreglaba nada y sí robaba el foco.
                com.dsh.albiontracker.AppLog.debug("Capture",
                        "VPN sin bytes todavía pero con cliente aceptado: no se reinicia");
                return;
            }
            // VPN activa pero sin datos ni cliente: normalmente el exportador
            // está mal configurado. Reiniciar exige un intent de control, que
            // sin clave API vuelve a preguntar, así que solo se hace con clave
            // puesta.
            if (settings.pcapdroidApiKey().length() == 0) {
                com.dsh.albiontracker.AppLog.debug("Capture",
                        "VPN sin datos y sin clave API: no se reinicia sola");
                return;
            }
            if (settings.captureRestartCount() >= MAX_AUTO_RESTARTS) {
                if (!warnedRestarts) {
                    warnedRestarts = true;
                    com.dsh.albiontracker.AppLog.log("Capture",
                            "VPN sin datos: " + MAX_AUTO_RESTARTS
                                    + " reinicios automáticos sin éxito; no se reintenta"
                                    + " hasta que vuelvan a llegar datos");
                }
                return;
            }
            long now = System.currentTimeMillis();
            if (now - lastRestartAt < RESTART_COOLDOWN_MS) {
                return;
            }
            lastRestartAt = now;
            settings.setCaptureRestartCount(settings.captureRestartCount() + 1);
            CaptureControl.stop(context);
            restartLater(context);
            com.dsh.albiontracker.AppLog.log("Capture",
                    "VPN activa sin datos: reiniciando la captura");
        } catch (RuntimeException error) {
            com.dsh.albiontracker.AppLog.failure("CaptureKeepAlive", "ensure", error);
        }
    }

    /** Lanza el arranque 1,5 s después del stop, en un hilo de datos. */
    private static void restartLater(final android.content.Context context) {
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                try {
                    Thread.sleep(1500L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
                try {
                    CaptureControl.start(context);
                    CaptureService.start(context);
                    com.dsh.albiontracker.AppLog.log("Capture",
                            "captura reiniciada con el exportador");
                } catch (RuntimeException error) {
                    com.dsh.albiontracker.AppLog.failure("CaptureKeepAlive", "restart", error);
                }
            }
        });
    }
}

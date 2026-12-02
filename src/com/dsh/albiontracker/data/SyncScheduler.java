package com.dsh.albiontracker.data;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

/**
 * Programa la sincronización automática de precios.
 *
 * <p><b>Cadencia fija de una hora y sin selector</b>: el interruptor de Ajustes
 * solo enciende o apaga. La alarma se programa para un instante concreto y se
 * vuelve a programar al terminar cada pasada; abrir la app <b>no</b> reinicia la
 * cuenta.</p>
 *
 * <p>Antes se cancelaba y se reprogramaba a «ahora + horas» en cada
 * {@code onCreate} del paginador, así que con uso diario la alarma no llegaba a
 * dispararse nunca, y no había receptor de arranque: tras reiniciar el móvil no
 * había nada programado. Ahora:</p>
 *
 * <ul>
 *   <li>{@link #apply} es idempotente: si ya hay una pasada programada para el
 *       futuro, no la toca.</li>
 *   <li>{@link #afterRun} programa la siguiente al terminar cada pasada.</li>
 *   <li>{@link BootReceiver} la rearma tras reiniciar o actualizar la app.</li>
 * </ul>
 */
public final class SyncScheduler {

    /** Cadencia de la sincronización automática: 1 hora. */
    public static final long INTERVAL_MS = 60L * 60L * 1000L;

    /**
     * Antigüedad a partir de la cual un precio cuenta como viejo. Igual que la
     * cadencia: cada pasada refresca lo que no se ha pedido en la última hora.
     */
    public static final long STALE_MS = INTERVAL_MS;

    /** Reintento de una pasada que quedó incompleta. */
    public static final long RETRY_DELAY_MS = 15L * 60L * 1000L;

    /** Instante (ms) de la próxima pasada ya programada; 0 = ninguna. */
    private static final String KEY_NEXT = "auto_sync_next_at";

    private static final String PREFS = "albion_trading_prefs";

    private SyncScheduler() {
    }

    /**
     * Momento de la próxima pasada a partir de ahora.
     *
     * <p>Función pura a propósito: es lo que fija la prueba de la cadencia, sin
     * tocar {@link AlarmManager}.</p>
     */
    public static long nextAt(long nowMs) {
        return nowMs + INTERVAL_MS;
    }

    /**
     * True si un precio guardado en {@code priceAtMs} cuenta como viejo.
     *
     * <p>Función pura (SA4-01): compara la antigüedad contra la cadencia, no
     * contra un instante absoluto. Un {@code priceAtMs} futuro (reloj movido)
     * no es viejo; un precio sin fecha (0) sí. {@link PriceRepository#idsStaleFor}
     * usa esta misma comparación, así que la prueba no comprueba una copia de
     * la fórmula: comprueba la que decide la sincronización real.</p>
     */
    public static boolean isStale(long nowMs, long priceAtMs) {
        return isStale(nowMs, priceAtMs, STALE_MS);
    }

    /**
     * Igual que {@link #isStale(long, long)} con una antigüedad concreta.
     *
     * <p>La usa {@link PriceRepository#idsStaleFor} con la ventana que pide
     * cada sincronización (la manual pide todo con 0 ms). Así la comparación
     * vive en un solo sitio y la prueba cubre también la ruta real.</p>
     */
    public static boolean isStale(long nowMs, long priceAtMs, long maxAgeMs) {
        return priceAtMs <= 0L || nowMs - priceAtMs > maxAgeMs;
    }

    /** Instante de la próxima pasada programada, o 0 si no hay ninguna. */
    public static long nextRun(Context context) {
        SharedPreferences prefs = prefs(context);
        return prefs == null ? 0L : prefs.getLong(KEY_NEXT, 0L);
    }

    /**
     * True si ya hay una pasada programada y con sentido.
     *
     * <p>La marca guardada puede quedarse «en el futuro» sin alarma detrás (un
     * reinicio la pierde). Por eso solo se da por buena si cae dentro de la
     * próxima cadencia: cualquier otro valor se reprograma.</p>
     */
    public static boolean isScheduled(Context context) {
        long now = System.currentTimeMillis();
        long next = nextRun(context);
        return next > now && next <= now + INTERVAL_MS + 60_000L;
    }

    /**
     * Enciende o apaga la alarma.
     *
     * <p>Se puede llamar en cada arranque de la app sin coste: si ya hay una
     * pasada pendiente, la deja como está (no reinicia la cuenta).</p>
     */
    public static void apply(Context context, boolean enabled) {
        if (context == null) {
            return;
        }
        Context app = application(context);
        if (!enabled) {
            cancel(app);
            storeNext(app, 0L);
            return;
        }
        if (isScheduled(app)) {
            return;
        }
        schedule(app, nextAt(System.currentTimeMillis()));
    }

    /**
     * Reanuda una pasada que se quedó incompleta (lotes fallidos o pendientes)
     * dentro de {@code delayMs}. Reutiliza la misma alarma de la sincronización
     * automática: al terminar, {@link #afterRun} vuelve a la cadencia horaria.
     */
    public static void scheduleRetry(Context context, long delayMs) {
        if (context == null) {
            return;
        }
        Context app = application(context);
        schedule(app, System.currentTimeMillis() + Math.max(60_000L, delayMs));
    }

    /** Programa la siguiente pasada cuando una acaba de terminar. */
    public static void afterRun(Context context, boolean enabled) {
        if (context == null || !enabled) {
            return;
        }
        schedule(application(context), nextAt(System.currentTimeMillis()));
    }

    /**
     * Programa de nuevo sin mirar la marca guardada.
     *
     * <p>La usa {@link BootReceiver}: tras un reinicio la marca puede seguir en
     * el futuro aunque la alarma ya no exista, así que hay que rearmar a
     * ciegas.</p>
     */
    public static void rearm(Context context, boolean enabled) {
        if (context == null) {
            return;
        }
        Context app = application(context);
        if (!enabled) {
            cancel(app);
            storeNext(app, 0L);
            return;
        }
        schedule(app, nextAt(System.currentTimeMillis()));
    }

    private static Context application(Context context) {
        Context app = context.getApplicationContext();
        return app != null ? app : context;
    }

    private static void schedule(Context app, long at) {
        AlarmManager manager = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pending = pending(app);
        if (manager == null || pending == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= 23) {
            // Inexacta a propósito: no pide SCHEDULE_EXACT_ALARM y el sistema
            // puede agruparla con otras alarmas sin gastar batería de más.
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending);
        } else {
            manager.set(AlarmManager.RTC_WAKEUP, at, pending);
        }
        storeNext(app, at);
    }

    private static void cancel(Context app) {
        AlarmManager manager = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pending = pending(app);
        if (manager != null && pending != null) {
            manager.cancel(pending);
        }
    }

    private static void storeNext(Context app, long at) {
        SharedPreferences prefs = prefs(app);
        if (prefs != null) {
            prefs.edit().putLong(KEY_NEXT, at).apply();
        }
    }

    private static SharedPreferences prefs(Context context) {
        if (context == null) {
            return null;
        }
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static PendingIntent pending(Context context) {
        Intent intent = new Intent(context, AutoSyncReceiver.class);
        intent.setAction(AutoSyncReceiver.ACTION_AUTO_SYNC);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getBroadcast(context, 0, intent, flags);
    }
}

package com.dsh.albiontracker.ui;

import com.dsh.albiontracker.AppLog;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Bandeja de avisos de la app, <b>persistente</b> entre reinicios.
 *
 * <p>Los avisos históricos se guardan como JSON en las preferencias
 * {@value #PREFS} (clave {@value #KEY_ITEMS}): texto, detalle, hora y tipo de
 * cada uno. No se borran solos: solo desaparecen cuando el usuario pulsa la X
 * de una fila o "Borrar todo" en el panel de la campana. La entrada <b>viva</b>
 * de progreso de la sincronización sigue viviendo solo en memoria, porque no es
 * un aviso sino estado de una operación en curso.</p>
 *
 * <p>Se puede llamar desde cualquier hilo: el estado está sincronizado y los
 * avisos al {@link Listener} se lanzan <b>fuera</b> del bloqueo. El listener lo
 * instala {@link AppShell} para refrescar el contador de la campana, repintar
 * el panel abierto y mostrar la burbuja flotante al añadir un aviso.</p>
 */
public final class Notices {

    /** Fichero de preferencias donde viven los avisos. */
    private static final String PREFS = "albion_notices";

    /** Clave del array JSON con los avisos guardados. */
    private static final String KEY_ITEMS = "items";

    private static final String TYPE_ERROR = "error";
    private static final String TYPE_INFO = "info";

    /** Aviso inmutable tal y como lo pinta el panel. */
    public static final class Notice {

        /** Identificador de sesión, para borrar una fila concreta. */
        public final long id;

        /** Título en blanco (o rojo si {@link #error}). */
        public final String title;

        /** Línea de detalle en morado suave (o rojo si {@link #error}). */
        public final String detail;

        /** Hora de creación (epoch ms); 0 en la entrada de progreso. */
        public final long time;

        /** {@code true} si el aviso es un error. */
        public final boolean error;

        /** {@code true} en la entrada viva de progreso. */
        public final boolean progress;

        /** Lotes hechos en la entrada de progreso (0 en el resto). */
        public final int done;

        /** Lotes totales en la entrada de progreso (0 si aún no se sabe). */
        public final int total;

        private Notice(long id, String title, String detail, long time, boolean error,
                       boolean progress, int done, int total) {
            this.id = id;
            this.title = title == null ? "" : title;
            this.detail = detail == null ? "" : detail;
            this.time = time;
            this.error = error;
            this.progress = progress;
            this.done = done;
            this.total = total;
        }
    }

    /**
     * Traduce el progreso a texto. {@link AppShell} instala uno con los recursos
     * de la pantalla viva para respetar el idioma elegido; sin formatter (o si
     * la pantalla ya no existe) se usa el texto por defecto en español.
     */
    public interface Formatter {
        /** Detalle de la entrada de progreso; {@code null} = usar el de reserva. */
        String progress(int done, int total, long etaMs);
    }

    /** Callback del shell: cambios en la bandeja y avisos recién añadidos. */
    public interface Listener {

        /** La bandeja cambió (alta, borrado, borrado total o progreso). */
        void onNoticesChanged();

        /**
         * Se acaba de añadir un aviso histórico. El shell lo usa para enseñar
         * la burbuja flotante además de refrescar el panel.
         */
        void onNoticeAdded(Notice notice);
    }

    /** Callback para refrescar la campana. Lo instala {@link AppShell}. */
    public static volatile Listener listener;

    /** Formatter opcional (recursos de la pantalla viva). */
    public static volatile Formatter formatter;

    private static final Object LOCK = new Object();

    /** Avisos guardados como máximo; los más viejos se descartan. */
    private static final int MAX_HISTORY = 50;

    /** Avisos históricos guardados, el más reciente primero. */
    private static final ArrayList<Notice> history = new ArrayList<Notice>();

    /** Entrada viva de progreso, o {@code null} si no hay ninguna. */
    private static Notice progress;

    /** Contexto de aplicación para leer y escribir las preferencias. */
    private static Context appContext;

    /** {@code true} cuando ya se intentó cargar el JSON de disco. */
    private static boolean loaded;

    /** Siguiente id de sesión (los avisos guardados no conservan el id). */
    private static long nextId = 1L;

    private Notices() {
    }

    /**
     * Engancha la bandeja a su almacén persistente. Es idempotente: la primera
     * llamada carga el JSON guardado y las siguientes no hacen nada. La hace
     * {@link AppShell#install(android.app.Activity, int, int)} antes de pintar
     * el contador, de modo que los avisos de la sesión anterior ya están
     * disponibles al arrancar.
     */
    public static void init(Context context) {
        if (context == null) {
            return;
        }
        synchronized (LOCK) {
            Context app = context.getApplicationContext();
            appContext = app != null ? app : context;
            if (loaded) {
                return;
            }
            // loaded se marca DESPUÉS de cargar: si la carga falla, el
            // siguiente init lo reintenta (antes quedaba vacío para siempre).
            loadLocked();
            loaded = true;
        }
    }

    /** Añade un aviso (el más reciente primero), lo guarda y avisa al shell. */
    public static void add(String title, String detail, boolean error) {
        final Notice notice;
        synchronized (LOCK) {
            notice = new Notice(nextId++, title, detail, System.currentTimeMillis(),
                    error, false, 0, 0);
            history.add(0, notice);
            while (history.size() > MAX_HISTORY) {
                history.remove(history.size() - 1);
            }
            saveLocked();
        }
        fireAdded(notice);
    }

    /**
     * Crea o refresca la única entrada de progreso: "12 de 35 lotes · quedan
     * 1 min 20 s". No se guarda en disco ni cuenta para el contador de la
     * campana (es estado vivo, no un aviso nuevo) y no toca el historial.
     */
    public static void setProgress(String title, int done, int total, long etaMs) {
        int safeTotal = total < 0 ? 0 : total;
        int safeDone = done < 0 ? 0 : done;
        if (safeTotal > 0 && safeDone > safeTotal) {
            safeDone = safeTotal;
        }
        Notice next = new Notice(0L, title, detailText(appContext, safeDone, safeTotal, etaMs),
                System.currentTimeMillis(), false, true, safeDone, safeTotal);
        synchronized (LOCK) {
            progress = next;
        }
        fireChanged();
    }

    /* Quita la entrada de progreso (la sincronización terminó). */
    /** ¿Hay una sincronización en curso publicada en la campana? */
    public static boolean hasProgress() {
        synchronized (LOCK) {
            return progress != null;
        }
    }

    public static void clearProgress() {
        synchronized (LOCK) {
            if (progress == null) {
                return;
            }
            progress = null;
        }
        fireChanged();
    }

    /** Copia de la bandeja: primero la entrada de progreso, luego los avisos. */
    public static List<Notice> list() {
        ArrayList<Notice> out = new ArrayList<Notice>();
        synchronized (LOCK) {
            if (progress != null) {
                out.add(progress);
            }
            out.addAll(history);
        }
        return out;
    }

    /** Cantidad de avisos guardados; es lo que muestra el badge de la campana. */
    public static int count() {
        synchronized (LOCK) {
            return history.size();
        }
    }

    /**
     * Borra un aviso histórico (la X de su fila).
     *
     * @return {@code true} si existía y se quitó
     */
    public static boolean remove(long id) {
        boolean changed = false;
        synchronized (LOCK) {
            for (int i = 0; i < history.size(); i++) {
                if (history.get(i).id == id) {
                    history.remove(i);
                    changed = true;
                    break;
                }
            }
            if (changed) {
                saveLocked();
            }
        }
        if (changed) {
            fireChanged();
        }
        return changed;
    }

    /**
     * Borra todos los avisos históricos (botón "Borrar todo" ya confirmado).
     * La entrada de progreso, si hay una sincronización viva, se queda.
     */
    public static void clearAll() {
        synchronized (LOCK) {
            if (history.isEmpty()) {
                return;
            }
            history.clear();
            saveLocked();
        }
        fireChanged();
    }

    /**
     * Texto del aviso: el del formatter instalado o, si no hay pantalla
     * delante (proceso del receptor de sincronización), el de los recursos.
     *
     * <p>Antes este camino escribía español a mano, así que con la app en
     * inglés los avisos del sistema seguían en español.</p>
     */
    private static String detailText(Context context, int done, int total, long etaMs) {
        Formatter active = formatter;
        if (active != null) {
            String text = active.progress(done, total, etaMs);
            if (text != null) {
                return text;
            }
        }
        Context base = context == null ? appContext : context;
        if (base == null) {
            return "";
        }
        Context localized = com.dsh.albiontracker.ui.LocaleHelper.wrap(base);
        if (localized == null) {
            localized = base;
        }
        if (total <= 0) {
            return localized.getString(com.dsh.albiontracker.R.string.shell_sync_progress_title)
                    + "…";
        }
        if (etaMs > 0L) {
            return localized.getString(com.dsh.albiontracker.R.string.shell_sync_progress_eta,
                    Integer.valueOf(done), Integer.valueOf(total), formatEta(etaMs));
        }
        return localized.getString(com.dsh.albiontracker.R.string.shell_sync_progress,
                Integer.valueOf(done), Integer.valueOf(total));
    }

    /** "1 min 20 s", "45 s", "2 min" o "1 h 5 min". */
    public static String formatEta(long ms) {
        long seconds = (ms + 999L) / 1000L;
        if (seconds < 1L) {
            seconds = 1L;
        }
        if (seconds < 60L) {
            return seconds + " s";
        }
        long minutes = seconds / 60L;
        long rest = seconds % 60L;
        if (minutes < 60L) {
            return rest == 0L ? minutes + " min" : minutes + " min " + rest + " s";
        }
        long hours = minutes / 60L;
        long mins = minutes % 60L;
        return hours + " h " + mins + " min";
    }

    // ------------------------------------------------------------------
    // Persistencia
    // ------------------------------------------------------------------

    /** Lee el JSON guardado; se llama una vez, con {@link #LOCK} tomado. */
    private static void loadLocked() {
        if (appContext == null) {
            return;
        }
        SharedPreferences prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = prefs.getString(KEY_ITEMS, null);
        if (raw == null || raw.length() == 0) {
            return;
        }
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                String title = item.optString("text", "");
                String detail = item.optString("detail", "");
                long time = item.optLong("time", 0L);
                boolean error = TYPE_ERROR.equals(item.optString("type", TYPE_INFO));
                history.add(new Notice(nextId++, title, detail, time, error,
                        false, 0, 0));
            }
        } catch (JSONException error) {
            AppLog.failure("Notices", "Notices#loadLocked", error);
            // Un JSON corrupto no debe tumbar la app: se empieza con la bandeja
            // vacía y el siguiente aviso reescribe el almacén.
        }
        // El JSON podría venir de una versión anterior sin tope: se recorta
        // igual que al añadir una notificación nueva.
        while (history.size() > MAX_HISTORY) {
            history.remove(history.size() - 1);
        }
    }

    /** Serializa y guarda la bandeja; se llama con {@link #LOCK} tomado. */
    private static void saveLocked() {
        if (appContext == null) {
            return;
        }
        JSONArray array = new JSONArray();
        for (int i = 0; i < history.size(); i++) {
            Notice notice = history.get(i);
            JSONObject item = new JSONObject();
            try {
                item.put("text", notice.title);
                item.put("detail", notice.detail);
                item.put("time", notice.time);
                item.put("type", notice.error ? TYPE_ERROR : TYPE_INFO);
            } catch (JSONException error) {
                AppLog.failure("Notices", "Notices#saveLocked", error);
                // Los valores son cadenas y números: no debería ocurrir.
                continue;
            }
            array.put(item);
        }
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_ITEMS, array.toString())
                .apply();
    }

    // ------------------------------------------------------------------
    // Avisos al shell
    // ------------------------------------------------------------------

    /** Avisa de un alta sin retener el bloqueo. */
    private static void fireAdded(Notice notice) {
        Listener target = listener;
        if (target == null) {
            return;
        }
        try {
            target.onNoticeAdded(notice);
        } catch (RuntimeException error) {
            // Un listener roto nunca debe tumbar la lógica de avisos.
        }
    }

    /** Avisa de un cambio sin retener el bloqueo. */
    private static void fireChanged() {
        Listener target = listener;
        if (target == null) {
            return;
        }
        try {
            target.onNoticesChanged();
        } catch (RuntimeException error) {
            // Un listener roto nunca debe tumbar la lógica de avisos.
        }
    }
}

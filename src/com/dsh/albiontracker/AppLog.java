package com.dsh.albiontracker;

import android.content.Context;
import android.os.Build;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Registro local de la app y de fallos (nada sale del móvil). */
public final class AppLog {

    private static final String FILE_LOG = "app.log";
    private static final String FILE_CRASH = "crash.log";
    private static final int MAX_BYTES = 256 * 1024;

    /** Tope de líneas en espera: si el disco va lento, se descartan antes de crecer. */
    private static final int QUEUE_LIMIT = 1024;

    private static volatile File dir;
    private static volatile boolean installed;
    /** Con el nivel "Depuración" se escriben también las trazas finas. */
    private static volatile boolean debugEnabled;

    private AppLog() {
    }

    /** Prepara la carpeta y captura los fallos no controlados. */
    public static synchronized void init(Context context) {
        if (installed || context == null) {
            return;
        }
        installed = true;
        dir = new File(context.getFilesDir(), "logs");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        final Thread.UncaughtExceptionHandler previous =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread thread, Throwable error) {
                crash(error);
                if (previous != null) {
                    previous.uncaughtException(thread, error);
                }
            }
        });
        log("App", "Inicio · v" + version(context) + " · Android " + Build.VERSION.RELEASE);
        applyLevel(context);
    }

    /**
     * Relee el nivel de registro guardado en Ajustes del cliente y deja una
     * línea con el nivel activo (sirve para saber con qué se generó el log).
     *
     * <p>Niveles: {@code "info"} (por defecto) escribe lo importante;
     * {@code "debug"} añade las trazas finas de {@link #debug}. Se llama al
     * arrancar y cada vez que se cambia el ajuste.</p>
     */
    public static void applyLevel(Context context) {
        boolean debug = false;
        if (context != null) {
            try {
                debug = "debug".equals(context.getSharedPreferences("logs", 0)
                        .getString("level", "info"));
            } catch (RuntimeException ignored) {
                // sin preferencias se queda en "info"
            }
        }
        debugEnabled = debug;
        log("AppLog", "nivel de registro: " + (debug ? "debug" : "info"));
    }

    /**
     * Traza fina (paquete a paquete). Solo se escribe con el nivel
     * "Depuración": es la que convierte el registro en algo enorme.
     */
    public static void debug(String tag, String message) {
        if (!debugEnabled) {
            return;
        }
        append(FILE_LOG, "D", tag, message);
    }

    public static void log(String tag, String message) {
        append(FILE_LOG, "I", tag, message);
    }

    /**
     * ¿Está inicializado el registro en fichero?
     *
     * <p>En las pruebas sobre la JVM no hay {@code Context} y el registro no se
     * inicializa; sirve para no tocar APIs de Android en ese caso.</p>
     */
    public static boolean installed() {
        return dir != null;
    }

    public static void crash(Throwable error) {
        StringWriter writer = new StringWriter();
        error.printStackTrace(new PrintWriter(writer));
        // Volcado síncrono: el proceso está muriendo y la cola no llegaría a
        // vaciarse. Estas dos líneas son las que se necesitan para diagnosticar.
        writeNow(new Entry(FILE_CRASH, line("E", "Crash", writer.toString())));
        writeNow(new Entry(FILE_LOG, line("E", "Crash", String.valueOf(error))));
    }

    /**
     * Deja rastro de un fallo de "mejor esfuerzo" sin inundar el registro.
     *
     * <p>Los {@code catch (RuntimeException ignored)} de la app existen porque
     * no hay nada mejor que hacer: un recorte que falla, un borrado imposible,
     * una vista ya destruida. Antes esos fallos eran invisibles; ahora se
     * apuntan una sola vez por clave y minuto (más que suficiente para
     * diagnosticar) con el tipo y el mensaje de la excepción.</p>
     *
     * @param tag  etiqueta del registro (normalmente el nombre del fichero)
     * @param key  clave de agrupación para el límite (fichero#método)
     * @param error la excepción capturada
     */
    public static void failure(String tag, String key, Throwable error) {
        if (!shouldLogFailure(key)) {
            return;
        }
        String detail = error == null ? "sin detalle"
                : error.getClass().getSimpleName()
                + (error.getMessage() == null ? "" : ": " + error.getMessage());
        log(tag, "fallo controlado (" + key + "): " + detail);
    }

    /** Una línea por clave y minuto: evita llenar el registro en bucles. */
    private static boolean shouldLogFailure(String key) {
        long now = System.currentTimeMillis();
        synchronized (LAST_FAILURE) {
            Long previous = LAST_FAILURE.get(key);
            if (previous != null && now - previous < 60_000L) {
                return false;
            }
            if (LAST_FAILURE.size() > 200) {
                LAST_FAILURE.clear();
            }
            LAST_FAILURE.put(key, now);
            return true;
        }
    }

    private static final java.util.HashMap<String, Long> LAST_FAILURE =
            new java.util.HashMap<String, Long>();

    /** Cola acotada de líneas pendientes de escribir. */
    private static final java.util.concurrent.ArrayBlockingQueue<Entry> QUEUE =
            new java.util.concurrent.ArrayBlockingQueue<Entry>(QUEUE_LIMIT);

    /** Hilo escritor perezoso; {@code null} hasta el primer log. */
    private static volatile Thread writer;

    /** Serializa al escritor y al volcado síncrono del crash handler. */
    private static final Object WRITE_LOCK = new Object();

    /** SimpleDateFormat no es thread-safe: uno por hilo, con marca fija. */
    private static final ThreadLocal<SimpleDateFormat> STAMP =
            new ThreadLocal<SimpleDateFormat>() {
                @Override
                protected SimpleDateFormat initialValue() {
                    return new SimpleDateFormat("dd/MM HH:mm:ss", Locale.US);
                }
            };

    /** Línea ya formateada y fichero de destino. */
    private static final class Entry {
        final String file;
        final String line;

        Entry(String file, String line) {
            this.file = file;
            this.line = line;
        }
    }

    /**
     * Encola una línea. El hilo llamante nunca toca el fichero: abrirlo y
     * escribir en UI o en el crash handler bloqueaba el fotograma.
     */
    private static void append(String file, String level, String tag, String message) {
        if (dir == null) {
            return;
        }
        ensureWriter();
        // Cola acotada: con el disco atascado es preferible perder una traza a
        // crecer sin límite y comerse la memoria del proceso.
        QUEUE.offer(new Entry(file, line(level, tag, message)));
    }

    /** Línea con marca de tiempo; el formatter es por hilo, no compartido. */
    private static String line(String level, String tag, String message) {
        return STAMP.get().format(new Date()) + " " + level + "/" + tag + ": "
                + message + "\n";
    }

    /**
     * Un único hilo escritor, de nombre identificable, creado una sola vez de
     * forma perezosa.
     *
     * <p>La excepción a {@code DataThread} es legítima: DataThread es una cola
     * de trabajo para la base de datos y la UI, mientras que este hilo existe
     * precisamente para que escribir un log no dependa de ningún hilo llamante
     * (incluido el crash handler). Es daemon: no impide cerrar la app.</p>
     */
    private static synchronized void ensureWriter() {
        if (writer != null) {
            return;
        }
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                writerLoop();
            }
        }, "app-log-writer");
        thread.setDaemon(true);
        thread.start();
        writer = thread;
    }

    /** Vacía la cola en orden; el cierre de cada fichero hace de flush. */
    private static void writerLoop() {
        while (true) {
            Entry entry;
            try {
                entry = QUEUE.take();
            } catch (InterruptedException stop) {
                continue;
            }
            writeNow(entry);
        }
    }

    /** Escritura de una entrada ya formateada. */
    private static void writeNow(Entry entry) {
        synchronized (WRITE_LOCK) {
            writeEntry(entry);
        }
    }

    /** Abre, rota si toca, escribe y cierra: el cierre deja el contenido en disco. */
    private static void writeEntry(Entry entry) {
        File folder = dir;
        if (folder == null) {
            return;
        }
        try {
            File target = new File(folder, entry.file);
            if (target.length() > MAX_BYTES) {
                File old = new File(folder, entry.file + ".old");
                if (old.exists()) {
                    old.delete();
                }
                if (!target.renameTo(old)) {
                    // Sin archivo anterior (rename imposible, p. ej. otro proceso
                    // lo tiene abierto) se trunca: si no, el registro crecía sin
                    // límite y el tope de tamaño no servía de nada.
                    FileOutputStream truncate = new FileOutputStream(target, false);
                    truncate.close();
                }
            }
            FileOutputStream out = new FileOutputStream(target, true);
            try {
                out.write(entry.line.getBytes("UTF-8"));
                out.flush();
            } finally {
                out.close();
            }
        } catch (Exception ignored) {
            // sin registro si el almacenamiento falla
        }
    }

    /** Lee el final del registro pedido ("log" o "crash"). */
    public static String read(String which, int maxLines) {
        if (dir == null) {
            return "";
        }
        File target = new File(dir, "crash".equals(which) ? FILE_CRASH : FILE_LOG);
        if (!target.isFile()) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new InputStreamReader(
                    new FileInputStream(target), "UTF-8"));
            String line;
            int skip = 0;
            java.util.ArrayList<String> lines = new java.util.ArrayList<String>();
            while ((line = reader.readLine()) != null) {
                lines.add(line);
            }
            skip = Math.max(0, lines.size() - maxLines);
            for (int i = skip; i < lines.size(); i++) {
                out.append(lines.get(i)).append('\n');
            }
        } catch (Exception ignored) {
            return "";
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (Exception ignored) {
                    // nada
                }
            }
        }
        return out.toString();
    }

    public static void clear(String which) {
        if (dir == null) {
            return;
        }
        File target = new File(dir, "crash".equals(which) ? FILE_CRASH : FILE_LOG);
        if (target.exists()) {
            target.delete();
        }
    }

    private static String version(Context context) {
        try {
            return context.getPackageManager().getPackageInfo(
                    context.getPackageName(), 0).versionName;
        } catch (Exception error) {
            return "?";
        }
    }
}

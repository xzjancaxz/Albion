package com.dsh.albiontracker.ui;

import android.os.Handler;
import android.os.Looper;

import com.dsh.albiontracker.AppLog;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Único punto de entrada para el trabajo de datos (base de datos, disco, red).
 *
 * <p>Antes cada pantalla creaba su propio {@code new Thread(...)}: 52 en total,
 * sin límite, sin nombre y sin forma de saber cuántos había vivos. Ahora todo
 * pasa por aquí:</p>
 *
 * <ul>
 *   <li>{@link #run(Runnable)} ejecuta en un grupo ACOTADO de hilos de fondo.</li>
 *   <li>{@link #post(Runnable)} devuelve el resultado al hilo principal.</li>
 * </ul>
 *
 * <p>El grupo es de {@value #THREADS} hilos: SQLite admite lecturas y escrituras
 * concurrentes, y así una pantalla no se queda esperando a que otra termine.
 * Las tareas NO se interrumpen: las pantallas ya descartan los resultados
 * viejos con su token y su comprobación de vida ({@code alive()}), que sigue
 * siendo el mecanismo correcto.</p>
 *
 * <p>La sincronización con AODP es la excepción: dura minutos y se cancela con
 * {@code interrupt()}, así que conserva su propio hilo.</p>
 */
public final class DataThread {

    /** Hilos de fondo. Suficiente para varias pantallas a la vez sin exceso. */
    private static final int THREADS = 4;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(
            THREADS, new ThreadFactory() {
                private final AtomicInteger counter = new AtomicInteger(1);

                @Override
                public Thread newThread(Runnable task) {
                    Thread thread = new Thread(task, "datos-" + counter.getAndIncrement());
                    thread.setDaemon(true);
                    return thread;
                }
            });

    private DataThread() {
    }

    /**
     * Ejecuta la tarea en un hilo de datos.
     *
     * <p>La tarea se envuelve para que una {@link RuntimeException} no llegue
     * sin capturar al pool: sin este cierre, un fallo en cualquiera de las
     * llamadas terminaba el proceso. Se registra y el hilo queda libre para la
     * siguiente tarea. No se capturan {@link Error}: solo la excepción que el
     * contrato pide contener.</p>
     */
    public static void run(final Runnable task) {
        if (task == null) {
            return;
        }
        EXECUTOR.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    task.run();
                } catch (RuntimeException error) {
                    AppLog.failure("DataThread", "DataThread#run", error);
                }
            }
        });
    }

    /** Devuelve el resultado al hilo principal (seguro desde cualquier hilo). */
    public static void post(Runnable task) {
        if (task == null) {
            return;
        }
        MAIN.post(task);
    }

    /** Igual que {@link #post} pero con retardo, para esperas y rebotes. */
    public static void postDelayed(Runnable task, long delayMs) {
        if (task == null) {
            return;
        }
        MAIN.postDelayed(task, delayMs);
    }

    /** Quita una tarea programada del hilo principal. */
    public static void cancel(Runnable task) {
        if (task == null) {
            return;
        }
        MAIN.removeCallbacks(task);
    }
}

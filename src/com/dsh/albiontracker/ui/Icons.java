package com.dsh.albiontracker.ui;

import com.dsh.albiontracker.AppLog;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;
import android.view.animation.AlphaAnimation;
import android.widget.ImageView;

import com.dsh.albiontracker.R;

import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Carga de iconos de objetos desde el render oficial de Albion, con cache en
 * memoria y en disco. Todas las descargas van fuera del hilo principal y el
 * resultado solo se aplica si la vista sigue esperando ese mismo item.
 *
 * <p>Antes de descargar, la vista muestra un marcador de fondo
 * ({@code R.color.bg_input}); al llegar el bitmap se aplica con un fundido
 * corto. Un mismo item solo se descarga una vez: si otra fila pide el mismo
 * icono mientras la descarga está en curso, se registra como espera y recibe
 * el bitmap cuando termine (nunca se duplica la petición).</p>
 */
public final class Icons {

    /** Tamaño de descarga por defecto (px). */
    public static final int DEFAULT_PX = 64;

    /** Duración del fundido de entrada del icono (ms). */
    private static final long FADE_MS = 120L;

    private static final String ENDPOINT =
            "https://render.albiononline.com/v1/item/%s.png?size=%d&quality=%d";

    private static final String CACHE_DIR = "icons";

    /** Iconos máximos en disco; al pasar se borran los más antiguos. */
    private static final int MAX_DISK_ICONS = 4000;

    private static final java.util.concurrent.atomic.AtomicInteger WRITES =
            new java.util.concurrent.atomic.AtomicInteger();

    private static final LruCache<String, Bitmap> MEMORY = new LruCache<String, Bitmap>(8192) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount() / 1024;
        }
    };

    /** Vacía el caché en memoria (al borrar el de disco). */
    public static void clearMemory() {
        MEMORY.evictAll();
    }

    /** Claves con descarga en curso y quién espera ese bitmap. */
    private static final Map<String, List<Target>> WAITERS =
            new HashMap<String, List<Target>>();

    private static ExecutorService pool;

    /**
     * Claves que el servidor no tiene (o que fallaron): no se vuelven a pedir
     * en 30 minutos. Sin esto, cada vez que la fila se reciclaba se lanzaba
     * otra petición HTTPS para un icono que no existe.
     */
    private static final java.util.Map<String, Long> MISSING =
            new java.util.HashMap<String, Long>();
    private static final long MISSING_MS = 10L * 60L * 1000L;

    /** Intentos por icono cuando el fallo puede ser pasajero. */
    private static final int FETCH_ATTEMPTS = 4;

    /** Espera base entre intentos (crece al doble). */
    private static final long FETCH_RETRY_MS = 400L;

    /** El servidor no tiene ese render (no se reintenta nunca). */
    private static final int HTTP_NOT_FOUND = 404;

    /** Reintentos de la propia vista cuando la descarga falla sin ser 404. */
    private static final int MAX_VIEW_RETRIES = 2;

    /** Espera entre reintentos de la vista (crece con cada intento). */
    private static final long VIEW_RETRY_MS = 2500L;

    private static final android.os.Handler RETRY_HANDLER =
            new android.os.Handler(android.os.Looper.getMainLooper());

    /** Cuántas veces se ha reintentado esta vista y para qué clave. */
    private static final java.util.Map<ImageView, Integer> RETRY_COUNT =
            new java.util.WeakHashMap<ImageView, Integer>();
    private static final java.util.Map<ImageView, String> RETRY_KEY =
            new java.util.WeakHashMap<ImageView, String>();

    /** True si esa clave falló hace poco (y por tanto no merece otra petición). */
    private static boolean recentlyMissing(String key) {
        synchronized (MISSING) {
            Long at = MISSING.get(key);
            if (at == null) {
                return false;
            }
            if (System.currentTimeMillis() - at.longValue() > MISSING_MS) {
                MISSING.remove(key);
                return false;
            }
            return true;
        }
    }

    private static void markMissing(String key) {
        synchronized (MISSING) {
            if (MISSING.size() > 4000) {
                MISSING.clear(); // el mapa no puede crecer sin límite
            }
            MISSING.put(key, Long.valueOf(System.currentTimeMillis()));
        }
    }

    /** Contexto de aplicación para {@link #prefetch(String, int)} (sin vista). */
    private static volatile Context appContext;

    private Icons() {
    }

    private static synchronized ExecutorService pool() {
        if (pool == null) {
            // Hilos demonio: la pool no impide que el proceso termine (antes
            // quedaban 6 hilos vivos para siempre).
            pool = Executors.newFixedThreadPool(10, new java.util.concurrent.ThreadFactory() {
                @Override
                public Thread newThread(Runnable r) {
                    Thread thread = new Thread(r, "icons");
                    thread.setDaemon(true);
                    return thread;
                }
            });
        }
        return pool;
    }

    /** Guarda el contexto de aplicación que usará {@link #prefetch(String, int)}. */
    public static void init(Context context) {
        if (context == null) {
            return;
        }
        Context app = context.getApplicationContext();
        appContext = app != null ? app : context;
    }

    /**
     * Carga asíncrona del icono con el tamaño por defecto ({@link #DEFAULT_PX}).
     * Si falla, la vista conserva el marcador de fondo.
     */
    public static void load(ImageView view, String itemId) {
        load(view, itemId, DEFAULT_PX);
    }

    /* Carga asincrona del icono; si falla deja la vista como estaba. */
    /** Carga el icono con el marco de la calidad indicada (1..5). */
    public static void load(final ImageView view, final String itemId, final int px, int quality) {
        load(view, itemId, px, quality, 0);
    }

    public static void load(final ImageView view, final String itemId, final int px) {
        load(view, itemId, px, 1, 0);
    }

    private static void load(final ImageView view, final String itemId, final int px,
                             final int quality, final int unused) {
        if (view == null || itemId == null || itemId.length() == 0) {
            return;
        }
        final int size = px > 0 ? px : DEFAULT_PX;
        final String key = itemId + "@" + size + "q" + quality;
        view.setTag(key);
        resetRetries(view, key);

        Bitmap cached = MEMORY.get(key);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        if (recentlyMissing(key)) {
            // Ya se sabe que no hay render: marcador y ni una petición más.
            init(view.getContext());
            view.setBackgroundColor(placeholderColor(view.getContext()));
            view.setImageDrawable(null);
            return;
        }

        // Si ya está cacheado OTRO tamaño del mismo objeto (la fila pide 64 y
        // la ficha 128), se enseña al instante y se cambia cuando llegue el
        // bueno. Antes la ficha volvía a descargar y se veía el hueco.
        Bitmap preview = MEMORY.get(itemId + "@" + (size >= 128 ? 64 : 128) + "q" + quality);
        init(view.getContext());
        if (preview != null) {
            view.setBackgroundColor(android.graphics.Color.TRANSPARENT);
            view.setImageBitmap(preview);
        } else {
            // Marcador: fondo de campo mientras llega el icono.
            view.setBackgroundColor(placeholderColor(view.getContext()));
            view.setImageDrawable(null);
        }
        request(itemId, size, quality, key, new ViewTarget(view, key, itemId, size, quality));
    }

    /**
     * Descarga el icono a disco sin tocar ninguna vista (para adelantar la
     * fila siguiente de una lista). No hace nada si todavía no hay un
     * {@link Context} de aplicación disponible, si el bitmap ya está en
     * memoria o si esa misma descarga ya está en curso.
     */
    public static void prefetch(String itemId, int px) {
        prefetch(itemId, px, 1);
    }

    /**
     * Prefetch con la calidad con la que se va a pintar la fila.
     *
     * <p>Antes se adelantaba siempre la calidad 1: con un filtro de calidad 3
     * el prefetch no servía de nada porque la clave no coincidía y el icono se
     * pedía igualmente al enlazar la fila.</p>
     */
    public static void prefetch(String itemId, int px, int quality) {
        if (itemId == null || itemId.length() == 0) {
            return;
        }
        final int size = px > 0 ? px : DEFAULT_PX;
        final int q = quality >= 1 && quality <= 5 ? quality : 1;
        final String key = itemId + "@" + size + "q" + q;
        if (MEMORY.get(key) != null || recentlyMissing(key)) {
            return;
        }
        if (appContext == null) {
            return; // sin contexto no hay cacheDir: no se puede descargar
        }
        request(itemId, size, q, key, null);
    }

    /**
     * Encola la descarga de {@code key} o registra al interesado en la que ya
     * está en curso. Solo el primero lanza el trabajo de la pool.
     */
    private static void request(final String itemId, final int px, final int quality,
                                final String key,
                                final Target target) {
        final boolean start;
        synchronized (WAITERS) {
            List<Target> waiting = WAITERS.get(key);
            start = waiting == null;
            if (start) {
                waiting = new ArrayList<Target>(2);
                WAITERS.put(key, waiting);
            }
            if (target != null) {
                waiting.add(target);
            }
        }
        if (!start) {
            return; // ya hay una descarga en curso: el interesado solo espera
        }
        final Context context = appContext;
        pool().execute(new Runnable() {
            @Override
            public void run() {
                dispatch(context, itemId, px, quality, key);
            }
        });
    }

    /** Reinicia el contador de reintentos cuando la vista cambia de objeto. */
    private static void resetRetries(ImageView view, String key) {
        synchronized (RETRY_COUNT) {
            String current = RETRY_KEY.get(view);
            if (current == null || !current.equals(key)) {
                RETRY_KEY.put(view, key);
                RETRY_COUNT.remove(view);
            }
        }
    }

    /** Reintenta el icono en esta vista dentro de unos segundos, con tope. */
    private static void scheduleRetry(final ImageView view, final String itemId,
                                      final int px, final int quality, final String key) {
        final int attempt;
        synchronized (RETRY_COUNT) {
            String current = RETRY_KEY.get(view);
            if (current == null || !current.equals(key)) {
                RETRY_KEY.put(view, key);
                RETRY_COUNT.remove(view);
            }
            Integer done = RETRY_COUNT.get(view);
            int n = done == null ? 0 : done.intValue();
            if (n >= MAX_VIEW_RETRIES) {
                return;
            }
            attempt = n;
            RETRY_COUNT.put(view, Integer.valueOf(n + 1));
        }
        // SA3-03: el Handler es estático y vivía más que la fila; una
        // referencia fuerte a la ImageView retenía la vista y su Activity
        // hasta 7,5 s. Con WeakReference la fila puede reciclarse y el aviso
        // simplemente se descarta; además no se llama a load() sobre una vista
        // ya desprendida.
        final java.lang.ref.WeakReference<ImageView> ref =
                new java.lang.ref.WeakReference<ImageView>(view);
        RETRY_HANDLER.postDelayed(new Runnable() {
            @Override
            public void run() {
                ImageView target = ref.get();
                if (target == null || !target.isAttachedToWindow()) {
                    return; // la fila ya no existe o se desmontó
                }
                if (key.equals(target.getTag())) {
                    load(target, itemId, px, quality);
                }
            }
        }, VIEW_RETRY_MS * (attempt + 1L));
    }

    /** Descarga (o lee de disco), guarda en memoria y reparte el bitmap. */
    private static void dispatch(Context context, String itemId, int px, int quality, String key) {
        Result result = context == null ? null : fetch(context, itemId, px, quality, key);
        Bitmap bitmap = result == null ? null : result.bitmap;
        if (bitmap != null) {
            MEMORY.put(key, bitmap);
        } else if (result != null && result.permanent) {
            // Solo el 404 se recuerda: un fallo de red se reintenta al volver.
            markMissing(key);
        }
        List<Target> waiting;
        synchronized (WAITERS) {
            waiting = WAITERS.remove(key);
        }
        if (waiting == null) {
            return;
        }
        boolean permanent = result != null && result.permanent;
        for (int i = 0; i < waiting.size(); i++) {
            waiting.get(i).deliver(bitmap, permanent);
        }
    }

    /** Receptor del bitmap: la vista (o nadie, si solo era un prefetch). */
    private interface Target {
        void deliver(Bitmap bitmap, boolean permanent);
    }

    /** Entrega en el hilo de UI y solo si la vista sigue esperando esta clave. */
    private static final class ViewTarget implements Target {
        /**
         * SA3-03: referencia débil. WAITERS guarda este destino mientras dura
         * la descarga; con un campo fuerte, cerrar una pantalla dejaba la fila
         * (y su Activity) viva hasta que terminara la descarga.
         */
        private final java.lang.ref.WeakReference<ImageView> view;
        private final String key;
        private final String itemId;
        private final int px;
        private final int quality;

        ViewTarget(ImageView view, String key, String itemId, int px, int quality) {
            this.view = new java.lang.ref.WeakReference<ImageView>(view);
            this.key = key;
            this.itemId = itemId;
            this.px = px;
            this.quality = quality;
        }

        @Override
        public void deliver(final Bitmap bitmap, final boolean permanent) {
            final ImageView target = view.get();
            if (target == null) {
                return; // la fila ya no existe: el bitmap queda en MEMORY
            }
            if (bitmap == null) {
                // Fallo pasajero (sin red, timeout, 5xx): se reintenta sola un
                // par de veces mientras la fila siga esperando este icono. Antes
                // el «?» se quedaba hasta volver a entrar en la pantalla.
                if (!permanent && target.isAttachedToWindow()) {
                    scheduleRetry(target, itemId, px, quality, key);
                }
                // Sin render en el servidor: se deja un icono genérico para que
                // la fila no quede con un hueco vacío.
                target.post(new Runnable() {
                    @Override
                    public void run() {
                        ImageView current = view.get();
                        if (current != null && key.equals(current.getTag())) {
                            current.setImageResource(R.drawable.ic_item_placeholder);
                        }
                    }
                });
                return;
            }
            target.post(new Runnable() {
                @Override
                public void run() {
                    ImageView current = view.get();
                    if (current == null || !key.equals(current.getTag())) {
                        return; // vista reciclada para otro item
                    }
                    current.setImageBitmap(bitmap);
                    AlphaAnimation fade = new AlphaAnimation(0f, 1f);
                    fade.setDuration(FADE_MS);
                    current.startAnimation(fade);
                }
            });
        }
    }

    /** Deja el caché de iconos por debajo del límite, borrando los más viejos. */
    private static void prune(File dir) {
        if (dir == null) {
            return;
        }
        File[] files = dir.listFiles();
        if (files == null || files.length <= MAX_DISK_ICONS) {
            return;
        }
        java.util.Arrays.sort(files, new java.util.Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Long.compare(a.lastModified(), b.lastModified());
            }
        });
        int excess = files.length - MAX_DISK_ICONS;
        for (int i = 0; i < excess && i < files.length; i++) {
            files[i].delete();
        }
    }

    private static int placeholderColor(Context context) {
        return context.getResources().getColor(R.color.bg_input, context.getTheme());
    }

    /**
     * Descarga el PNG del objeto, con reintentos.
     *
     * <p>Tres intentos con espera creciente para lo que puede ser pasajero
     * (sin red un segundo, un 5xx, un timeout): antes el primer fallo dejaba el
     * «?» en la fila y, con la caché negativa, se quedaba así media hora. Solo
     * un 404 se considera definitivo y se recuerda para no repetirlo.</p>
     */
    private static Result fetch(Context context, String itemId, int px, int quality, String key) {
        File disk = new File(new File(context.getCacheDir(), CACHE_DIR), safeName(key) + ".png");
        if (disk.isFile() && disk.length() > 0) {
            Bitmap fromDisk = BitmapFactory.decodeFile(disk.getAbsolutePath());
            if (fromDisk != null) {
                // Marca de uso: el borrado posterior conserva los más vistos.
                disk.setLastModified(System.currentTimeMillis());
                return new Result(fromDisk, false);
            }
        }
        for (int attempt = 1; attempt <= FETCH_ATTEMPTS; attempt++) {
            HttpURLConnection connection = null;
            InputStream input = null;
            FileOutputStream output = null;
            try {
                URL url = new URL(String.format(ENDPOINT, itemId, px,
                        Math.max(1, Math.min(5, quality))));
                connection = (HttpURLConnection) url.openConnection();
                connection.setConnectTimeout(8000);
                connection.setReadTimeout(10000);
                connection.setRequestMethod("GET");
                int code = connection.getResponseCode();
                if (code == HTTP_NOT_FOUND) {
                    // El servidor no tiene ese render: no tiene sentido repetir.
                    return new Result(null, true);
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    // 5xx, 429 o lo que sea: se reintenta.
                    continue;
                }
                input = connection.getInputStream();
                File dir = disk.getParentFile();
                if (dir != null && !dir.exists()) {
                    dir.mkdirs();
                }
                output = new FileOutputStream(disk);
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) > 0) {
                    output.write(buffer, 0, read);
                }
                output.flush();
                if (WRITES.incrementAndGet() % 64 == 0) {
                    prune(disk.getParentFile());
                }
                Bitmap bitmap = BitmapFactory.decodeFile(disk.getAbsolutePath());
                if (bitmap != null) {
                    return new Result(bitmap, false);
                }
            } catch (Exception transientError) {
                if (disk.exists() && disk.length() == 0L) {
                    disk.delete();
                }
            } finally {
                close(output);
                close(input);
                if (connection != null) {
                    connection.disconnect();
                }
            }
            if (attempt < FETCH_ATTEMPTS) {
                try {
                    Thread.sleep(FETCH_RETRY_MS * attempt);
                } catch (InterruptedException stop) {
                    Thread.currentThread().interrupt();
                    return new Result(null, false);
                }
            }
        }
        return new Result(null, false);
    }

    /** Resultado de una descarga: el bitmap y si la ausencia es definitiva (404). */
    private static final class Result {
        final Bitmap bitmap;
        final boolean permanent;

        Result(Bitmap bitmap, boolean permanent) {
            this.bitmap = bitmap;
            this.permanent = permanent;
        }
    }

    private static String safeName(String key) {
        return key.replaceAll("[^A-Za-z0-9@._-]", "_");
    }

    private static void close(Closeable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (Exception error) {
            AppLog.failure("Icons", "Icons#close", error);
            // sin accion
        }
    }
}

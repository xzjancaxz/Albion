package com.dsh.albiontracker.ui;

import com.dsh.albiontracker.AppLog;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.Closeable;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Imágenes sueltas de un solo archivo: retratos de mobs e iconos de habilidad.
 *
 * <p>Va aparte de {@link Icons} a propósito. Los objetos se piden a
 * {@code render.albiononline.com} con tamaño y calidad en la URL; los retratos
 * son un {@code .webp} fijo por nombre desde el CDN de AFM, y los hechizos, un
 * {@code .png} del mismo servicio de render. Meter tres formatos de URL en la
 * caché de objetos habría complicado un código que ya funciona.</p>
 *
 * <p>Se descarga una sola vez por nombre y luego tira de disco. Si no hay red o
 * el nombre no existe, la vista se queda vacía y no se reintenta en bucle.</p>
 */
public final class MobIcons {

    /** Retrato de mob (WebP). */
    private static final String MOB_ENDPOINT =
            "https://cdn.albionfreemarket.com/AlbionWorld/map-features/icons/mobs/%s.webp?size=%d";

    /** Icono de habilidad (PNG), del mismo servicio que los objetos. */
    private static final String SPELL_ENDPOINT =
            "https://render.albiononline.com/v1/spell/%s.png?size=%d";

    private static final String CACHE_MOBS = "mobs";
    private static final String CACHE_SPELLS = "spells";

    /** Tope de imágenes en disco por carpeta: las más antiguas se van. */
    private static final int MAX_DISK = 600;

    private static final LruCache<String, Bitmap> MEMORY = new LruCache<String, Bitmap>(4096) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount() / 1024;
        }
    };

    /** Descargas en curso, para no pedir dos veces lo mismo. */
    private static final java.util.Set<String> IN_FLIGHT =
            java.util.Collections.synchronizedSet(new java.util.HashSet<String>());

    /** Quién espera cada descarga (referencias débiles: no retienen la fila). */
    private static final Map<String, List<WeakReference<ImageView>>> WAITERS =
            java.util.Collections.synchronizedMap(
                    new HashMap<String, List<WeakReference<ImageView>>>());

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static volatile Context appContext;

    /** Cola propia de descargas, como la de {@link Icons}. */
    private static java.util.concurrent.ExecutorService pool;

    private MobIcons() {
    }

    /** Guarda el contexto de aplicación (idempotente). */
    public static void init(Context context) {
        if (context == null || appContext != null) {
            return;
        }
        Context app = context.getApplicationContext();
        appContext = app != null ? app : context;
    }

    /**
     * Pinta el retrato del mob.
     *
     * @param avatar nombre del archivo del retrato ({@code null} = sin retrato)
     * @param px     tamaño de descarga en píxeles; va en la URL y en la caché
     */
    public static void load(ImageView view, String avatar, int px) {
        if (avatar == null || avatar.length() == 0) {
            clear(view);
            return;
        }
        int size = px > 0 ? px : 64;
        loadUrl(view, String.format(MOB_ENDPOINT, avatar, size), CACHE_MOBS,
                "mob:" + avatar + "@" + size, size);
    }

    /**
     * Pinta el icono de una habilidad.
     *
     * @param spellId id del hechizo tal cual viene en {@code spells.txt}
     */
    public static void loadSpell(ImageView view, String spellId, int px) {
        if (spellId == null || spellId.length() == 0) {
            clear(view);
            return;
        }
        int size = px > 0 ? px : 64;
        loadUrl(view, String.format(SPELL_ENDPOINT, spellId, size), CACHE_SPELLS,
                "spell:" + spellId + "@" + size, size);
    }

    private static void clear(ImageView view) {
        if (view != null) {
            view.setImageDrawable(null);
        }
    }

    /** Camino común: memoria, espera, descarga y entrega. */
    private static void loadUrl(ImageView view, String url, String cacheName, String key,
                                int px) {
        if (view == null) {
            return;
        }
        init(view.getContext());
        view.setTag(key);
        Bitmap cached = MEMORY.get(key);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        view.setImageDrawable(null);
        if (appContext == null) {
            return;
        }
        synchronized (WAITERS) {
            List<WeakReference<ImageView>> list = WAITERS.get(key);
            if (list == null) {
                list = new ArrayList<WeakReference<ImageView>>();
                WAITERS.put(key, list);
            }
            list.add(new WeakReference<ImageView>(view));
        }
        if (!IN_FLIGHT.add(key)) {
            return; // ya se está descargando
        }
        final String target = url;
        final String folder = cacheName;
        final String cacheKey = key;
        pool().execute(new Runnable() {
            @Override
            public void run() {
                Bitmap bitmap = fetch(target, folder, cacheKey);
                if (bitmap != null) {
                    MEMORY.put(cacheKey, bitmap);
                }
                IN_FLIGHT.remove(cacheKey);
                deliver(cacheKey, bitmap);
            }
        });
    }

    /** Cola de descargas (dos hilos: son imágenes pequeñas). */
    private static synchronized java.util.concurrent.ExecutorService pool() {
        if (pool == null) {
            pool = java.util.concurrent.Executors.newFixedThreadPool(2,
                    new java.util.concurrent.ThreadFactory() {
                        @Override
                        public Thread newThread(Runnable task) {
                            Thread thread = new Thread(task, "mob-icon");
                            thread.setDaemon(true);
                            return thread;
                        }
                    });
        }
        return pool;
    }

    /** Entrega el bitmap a todas las vistas que lo esperaban, en el hilo de UI. */
    private static void deliver(final String key, final Bitmap bitmap) {
        final List<WeakReference<ImageView>> waiting;
        synchronized (WAITERS) {
            waiting = WAITERS.remove(key);
        }
        if (waiting == null || waiting.isEmpty()) {
            return;
        }
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                for (int i = 0; i < waiting.size(); i++) {
                    WeakReference<ImageView> reference = waiting.get(i);
                    ImageView view = reference == null ? null : reference.get();
                    if (view == null) {
                        continue; // la fila ya se recolectó: nada que pintar
                    }
                    Object tag = view.getTag();
                    if (tag == null || !key.equals(tag.toString())) {
                        continue; // la fila ya se recicló para otra cosa
                    }
                    if (bitmap != null) {
                        view.setImageBitmap(bitmap);
                    }
                }
            }
        });
    }

    /** Disco primero, red después. */
    private static Bitmap fetch(String url, String folder, String key) {
        Context context = appContext;
        if (context == null) {
            return null;
        }
        File dir = new File(context.getCacheDir(), folder);
        if (!dir.exists() && !dir.mkdirs()) {
            return null;
        }
        File file = new File(dir, safeName(key) + ".img");
        if (file.exists() && file.length() > 0L) {
            Bitmap cached = BitmapFactory.decodeFile(file.getAbsolutePath());
            if (cached != null) {
                return cached;
            }
            file.delete(); // corrupto: se vuelve a pedir
        }
        HttpURLConnection connection = null;
        InputStream input = null;
        FileOutputStream output = null;
        File temp = new File(dir, safeName(key) + ".part");
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(10000);
            connection.setRequestMethod("GET");
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return null;
            }
            input = connection.getInputStream();
            output = new FileOutputStream(temp);
            byte[] buffer = new byte[8192];
            int read;
            long total = 0L;
            while ((read = input.read(buffer)) > 0) {
                total += read;
                if (total > 512L * 1024L) {
                    return null; // no es una imagen de las nuestras
                }
                output.write(buffer, 0, read);
            }
            output.close();
            output = null;
            if (!temp.renameTo(file)) {
                temp.delete();
                return null;
            }
            prune(dir);
            Bitmap decoded = BitmapFactory.decodeFile(file.getAbsolutePath());
            if (decoded == null) {
                file.delete();
            }
            return decoded;
        } catch (Exception noImage) {
            return null;
        } finally {
            closeQuietly(output);
            closeQuietly(input);
            if (connection != null) {
                connection.disconnect();
            }
            if (temp.exists()) {
                temp.delete();
            }
        }
    }

    /** Nombre de archivo seguro. */
    private static String safeName(String name) {
        StringBuilder out = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char ch = name.charAt(i);
            boolean ok = (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z')
                    || (ch >= '0' && ch <= '9') || ch == '_' || ch == '-';
            out.append(ok ? ch : '_');
        }
        return out.toString();
    }

    /** Poda simple: si hay demasiados, se borran los más antiguos. */
    private static void prune(File dir) {
        File[] files = dir.listFiles();
        if (files == null || files.length <= MAX_DISK) {
            return;
        }
        java.util.Arrays.sort(files, new java.util.Comparator<File>() {
            @Override
            public int compare(File left, File right) {
                return Long.compare(left.lastModified(), right.lastModified());
            }
        });
        int toDelete = files.length - MAX_DISK;
        for (int i = 0; i < toDelete && i < files.length; i++) {
            files[i].delete();
        }
    }

    private static void closeQuietly(Closeable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (Exception error) {
            AppLog.failure("MobIcons", "MobIcons#closeQuietly", error);
            // nada
        }
    }
}

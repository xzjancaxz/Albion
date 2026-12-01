package com.dsh.albiontracker.data;

import com.dsh.albiontracker.AppLog;

import android.content.Context;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.util.HashMap;
import java.util.Map;

/**
 * Tabla de correspondencia entre el <b>índice numérico</b> que viaja en los
 * paquetes ({@code HarvestFinished}, botín) y el <b>id del objeto</b> que usa el
 * resto de la app ({@code T4_BAG}).
 *
 * <p>El juego manda en el evento un número, no el nombre. La tabla sale del
 * dump público del catálogo ({@code items.json} de ao-bin-dumps, campo
 * {@code Index}) y se empaqueta en {@code assets/item_index.txt} como
 * {@code indice|id} para no depender de la red.</p>
 */
public final class ItemIndex {

    private static final String ASSET = "item_index.txt";

    private static volatile Map<Integer, String> cache;
    private static volatile boolean loaded;

    private ItemIndex() {
    }

    /** Id del objeto ({@code T4_BAG}), o {@code null} si el índice no está. */
    public static String uniqueId(Context context, int index) {
        Map<Integer, String> table = table(context);
        return table.get(Integer.valueOf(index));
    }

    /**
     * Precarga la tabla en el hilo que llame (debe ser uno de datos).
     *
     * <p>El asset son 12.248 líneas: sin esto la primera llamada desde la
     * pantalla de Actividad las parseaba en el hilo que pinta.</p>
     */
    public static void warm(Context context) {
        table(context);
    }

    /**
     * Carga la tabla una sola vez por proceso.
     *
     * <p>Solo se marca como cargada si el asset se leyó y se parseó bien: una
     * llamada sin contexto o un asset ilegible no puede dejar la tabla vacía
     * para el resto del proceso, así que se reintenta en la llamada siguiente.</p>
     */
    private static Map<Integer, String> table(Context context) {
        if (loaded) {
            return cache == null ? new HashMap<Integer, String>() : cache;
        }
        synchronized (ItemIndex.class) {
            if (loaded) {
                return cache == null ? new HashMap<Integer, String>() : cache;
            }
            Map<Integer, String> table = new HashMap<Integer, String>();
            boolean parsed = false;
            InputStream in = null;
            Reader reader = null;
            BufferedReader buffered = null;
            try {
                if (context != null) {
                    in = context.getAssets().open(ASSET);
                    reader = new InputStreamReader(in, "UTF-8");
                    buffered = new BufferedReader(reader);
                    parse(buffered, table);
                    parsed = true;
                }
            } catch (IOException unreadable) {
                // Sin tabla se muestran los índices; la app no se rompe.
            } finally {
                closeQuietly(buffered);
                closeQuietly(reader);
                closeQuietly(in);
            }
            if (!parsed) {
                // El fallo NO se cachea: la próxima llamada vuelve a intentarlo.
                return new HashMap<Integer, String>();
            }
            cache = table;
            loaded = true;
            return table;
        }
    }

    /**
     * Lee líneas {@code indice|id}. Tolera líneas vacías y mal formadas.
     *
     * <p>Está separado de {@link #table(Context)} para poder probarlo sin Android.</p>
     */
    public static void parse(BufferedReader reader, Map<Integer, String> out) throws IOException {
        String line;
        while ((line = reader.readLine()) != null) {
            int bar = line.indexOf('|');
            if (bar <= 0 || bar == line.length() - 1) {
                continue;
            }
            try {
                int index = Integer.parseInt(line.substring(0, bar).trim());
                String id = line.substring(bar + 1).trim();
                if (index > 0 && id.length() > 0) {
                    out.put(Integer.valueOf(index), id);
                }
            } catch (NumberFormatException notANumber) {
                // línea rota: se salta
            }
        }
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (IOException error) {
                AppLog.failure("ItemIndex", "ItemIndex#closeQuietly", error);
                // nada
            }
        }
    }
}

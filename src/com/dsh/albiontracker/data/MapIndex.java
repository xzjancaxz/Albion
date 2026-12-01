package com.dsh.albiontracker.data;

import android.content.Context;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Nombre y tipo de los mapas a partir de su id de cluster.
 *
 * <p>El juego manda el id del mapa en el {@code Join} y en {@code ChangeCluster}
 * (p. ej. {@code 4308}); para enseñar «Whitebank Stream» en vez del número hace
 * falta una tabla. Sale de {@code assets/mapas.txt}, generado del volcado
 * público de mapas que usa AFMDataClientCore ({@code activity-world.json} de
 * ao-bin-dumps): una línea {@code id|nombre|tipo} por mapa.</p>
 */
public final class MapIndex {

    private static final String ASSET = "mapas.txt";

    /**
     * Instancias que el juego identifica como {@code id@TIPO@guid}. El id a
     * secas no basta: {@code 4301@MISTS-...} es una niebla, no el portal.
     */
    private static final String[][] GENERATED = {
            {"CORRUPTEDDUNGEON", "Corrupted Dungeon"},
            {"RANDOMDUNGEON", "Dungeon"},
            {"MISTSDUNGEON", "Mists Dungeon"},
            {"MISTS", "Mists"},
            {"HELLDUNGEON", "Abyssal Depths"},
            {"HELLCLUSTER", "Hellgate"},
            {"EXPEDITION", "Expedition"},
            {"DRAGONAREA", "Ancient Lands"},
            {"ARENA", "Arena"},
            {"ISLAND", "Island"},
            {"HIDEOUT", "Hideout"}
    };

    /** id → {nombre, tipo}. */
    private static volatile Map<String, String[]> table;
    private static volatile boolean loaded;
    /**
     * El asset no se pudo leer.
     *
     * <p>A diferencia de otros índices, aquí el fallo <b>sí</b> se recuerda: el
     * asset pesa ~52 KB y cada {@link #name(String)} volvía a abrirlo y
     * parsearlo, así que sin asset la interfaz se pasaba el día releyendo un
     * fichero que no existe. Para reintentarlo a propósito está
     * {@link #preload(Context)}, que borra la marca de fallo.</p>
     */
    private static volatile boolean failed;

    private MapIndex() {
    }

    /**
     * Carga la tabla una vez; se llama al arrancar la app.
     *
     * <p>Si la carga anterior falló, {@code preload} es el reintento explícito:
     * limpia la marca de fallo y vuelve a intentarlo. Las llamadas normales a
     * {@link #name(Context, String)} no reintentan (evitan el reparse de 52 KB
     * en cada nombre).</p>
     */
    public static synchronized void preload(Context context) {
        failed = false;
        load(context);
    }

    /** Nombre del mapa, o {@code null} si no se conoce. */
    public static String name(Context context, String location) {
        load(context);
        return name(location);
    }

    /** Nombre del mapa una vez precargada la tabla, o {@code null}. */
    public static String name(String location) {
        String value = location == null ? "" : location.trim();
        if (value.length() == 0) {
            return null;
        }
        String instance = instanceName(value);
        if (instance != null) {
            return instance;
        }
        String[] entry = lookup(value);
        return entry == null ? null : entry[0];
    }

    /** Tipo del mapa ({@code Hub}, {@code OpenWorld}, {@code Mists}…), o {@code null}. */
    public static String kind(String location) {
        String[] entry = lookup(location);
        return entry == null ? null : entry[1];
    }

    /**
     * ¿Es ciudad, isla o guarida?
     *
     * <p>Esos mapas no abren sesión de actividad (no hay fama ni plata de
     * mundo). Se consulta desde {@code Zones.isTown}, así que si la tabla
     * todavía no está cargada devuelve {@code false} y queda el criterio
     * antiguo de ids de ciudad.</p>
     */
    public static boolean isTown(String location) {
        String kind = kind(location);
        return "Hub".equals(kind) || "Island".equals(kind) || "Hideout".equals(kind);
    }

    /** Nombre legible de una instancia por su token ({@code id@MISTS-...}). */
    private static String instanceName(String value) {
        if (value.indexOf('@') < 0) {
            return null;
        }
        String upper = value.toUpperCase(Locale.US);
        for (int i = 0; i < GENERATED.length; i++) {
            if (upper.indexOf(GENERATED[i][0]) >= 0) {
                return GENERATED[i][1];
            }
        }
        return null;
    }

    private static String[] lookup(String location) {
        Map<String, String[]> current = table;
        if (current == null || location == null) {
            return null;
        }
        String id = base(location);
        if (id.length() == 0) {
            return null;
        }
        String[] entry = current.get(id);
        if (entry != null) {
            return entry;
        }
        // El juego a veces manda «7» donde la tabla tiene «0007».
        if (isDigits(id) && id.length() < 4) {
            StringBuilder padded = new StringBuilder();
            for (int i = id.length(); i < 4; i++) {
                padded.append('0');
            }
            return current.get(padded.append(id).toString());
        }
        return null;
    }

    /** Id limpio: sin comillas y sin la parte de instancia tras «@». */
    private static String base(String location) {
        String value = location.trim();
        if (value.startsWith("\"") || value.startsWith("'")) {
            value = value.substring(1);
        }
        if (value.endsWith("\"") || value.endsWith("'")) {
            value = value.substring(0, value.length() - 1);
        }
        int at = value.indexOf('@');
        if (at > 0) {
            value = value.substring(0, at);
        }
        return value;
    }

    private static boolean isDigits(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (!Character.isDigit(value.charAt(i))) {
                return false;
            }
        }
        return value.length() > 0;
    }

    /** Carga perezosa y única de la tabla (el fallo también se recuerda). */
    private static void load(Context context) {
        // Con el fallo recordado no se reintenta en cada consulta: solo
        // preload() limpia la marca. Sin contexto tampoco hay nada que hacer.
        if (loaded || failed || context == null) {
            return;
        }
        synchronized (MapIndex.class) {
            if (loaded || failed) {
                return;
            }
            Map<String, String[]> parsed = new HashMap<String, String[]>();
            BufferedReader reader = null;
            try {
                reader = new BufferedReader(new InputStreamReader(
                        context.getAssets().open(ASSET), "UTF-8"), 16384);
                String line;
                while ((line = reader.readLine()) != null) {
                    int first = line.indexOf('|');
                    int second = line.indexOf('|', first + 1);
                    if (first <= 0 || second <= first) {
                        continue;
                    }
                    parsed.put(line.substring(0, first).trim(), new String[]{
                            line.substring(first + 1, second).trim(),
                            second + 1 < line.length()
                                    ? line.substring(second + 1).trim() : ""
                    });
                }
                table = parsed;
                loaded = true;
            } catch (IOException unreadable) {
                // Sin asset no hay nombres: se enseña el id. Se recuerda el
                // fallo para no reabrir el asset en cada name().
                failed = true;
            } finally {
                if (reader != null) {
                    try {
                        reader.close();
                    } catch (IOException ignored) {
                        // nada
                    }
                }
            }
        }
    }
}

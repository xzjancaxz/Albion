package com.dsh.albiontracker.data;

import com.dsh.albiontracker.AppLog;

import android.content.Context;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.Map;

/**
 * Nombres de los mobs por su índice del juego.
 *
 * <p>El evento {@code NewMob} solo trae el número del mob; el nombre sale de
 * {@code assets/mobs.txt}, generado a partir del catálogo público de mobs
 * ({@code mobId|nombre|uniqueName}). Se carga una vez y se queda en memoria: la
 * tabla completa son unos 5.500 mobs y 300 KB.</p>
 */
public final class MobIndex {

    private static final String ASSET = "mobs.txt";

    private static volatile Map<Integer, String> names;
    private static volatile Map<Integer, String> avatars;
    private static volatile boolean loaded;

    private MobIndex() {
    }

    /**
     * Nombre del mob, o {@code null} si no está en la tabla.
     *
     * <p>Para los mobs con varias variantes (mismo nombre, distinto tier) se
     * queda el primero, que es el que se ve en pantalla.</p>
     */
    public static String name(Context context, int index) {
        Map<Integer, String> table = table(context);
        return table.get(Integer.valueOf(index));
    }

    /**
     * Nombre del archivo del retrato del mob (sin extensión), o {@code null}.
     *
     * <p>Es el campo que usa el CDN de retratos: la imagen está en
     * {@code …/icons/mobs/<avatar>.webp}. 5.474 de los 5.479 mobs lo tienen.</p>
     */
    public static String avatar(Context context, int index) {
        load(context);
        Map<Integer, String> table = avatars;
        return table == null ? null : table.get(Integer.valueOf(index));
    }

    private static Map<Integer, String> table(Context context) {
        load(context);
        Map<Integer, String> table = names;
        return table == null ? new HashMap<Integer, String>() : table;
    }

    /**
     * Precarga las tablas en el hilo que llame (debe ser uno de datos).
     *
     * <p>Son unas 5.500 líneas: mejor leerlas antes de que la pantalla de
     * Actividad pida el primer nombre.</p>
     */
    public static void warm(Context context) {
        load(context);
    }

    /** Carga perezosa y única de la tabla (nombres y avatares). */
    private static void load(Context context) {
        if (loaded || context == null) {
            // Sin contexto no hay de dónde leer y NO se cachea el fallo: la
            // próxima llamada con contexto reintenta.
            return;
        }
        synchronized (MobIndex.class) {
            if (loaded) {
                return;
            }
            Map<Integer, String> parsedNames = new HashMap<Integer, String>();
            Map<Integer, String> parsedAvatars = new HashMap<Integer, String>();
            BufferedReader reader = null;
            boolean parsed = false;
            try {
                reader = new BufferedReader(new InputStreamReader(
                        context.getAssets().open(ASSET), "UTF-8"), 16384);
                parse(reader, parsedNames, parsedAvatars);
                parsed = true;
            } catch (IOException unreadable) {
                // Sin asset no hay nombres: se queda el número.
            } finally {
                closeQuietly(reader);
            }
            if (!parsed) {
                // El fallo NO se cachea: la próxima llamada vuelve a intentarlo.
                return;
            }
            names = parsedNames;
            avatars = parsedAvatars;
            loaded = true;
        }
    }

    /** Carga la tabla desde un lector ya abierto (para las pruebas). */
    public static void parse(BufferedReader reader, Map<Integer, String> out)
            throws IOException {
        parse(reader, out, new HashMap<Integer, String>());
    }

    /**
     * Igual, pero además rellena los avatares.
     *
     * <p>Formato: {@code índice|nombre|uniqueName|avatar}. Solo el índice, el
     * nombre y el avatar se usan; el uniqueName se conserva por trazabilidad.</p>
     */
    public static void parse(BufferedReader reader, Map<Integer, String> out,
                             Map<Integer, String> avatarsOut) throws IOException {
        String line;
        while ((line = reader.readLine()) != null) {
            String[] parts = line.split("\\|", -1);
            if (parts.length < 2) {
                continue;
            }
            String idText = parts[0].trim();
            String name = parts[1].trim();
            int index;
            try {
                index = Integer.parseInt(idText);
            } catch (NumberFormatException notNumber) {
                continue;
            }
            if (index <= 0 || name.length() == 0) {
                continue;
            }
            if (!out.containsKey(Integer.valueOf(index))) {
                out.put(Integer.valueOf(index), name);
            }
            if (parts.length >= 4) {
                String avatar = parts[3].trim();
                if (avatar.length() > 0 && !avatarsOut.containsKey(Integer.valueOf(index))) {
                    avatarsOut.put(Integer.valueOf(index), avatar);
                }
            }
        }
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (IOException error) {
            AppLog.failure("MobIndex", "MobIndex#closeQuietly", error);
            // nada
        }
    }
}

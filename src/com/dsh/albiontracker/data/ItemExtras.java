package com.dsh.albiontracker.data;

import com.dsh.albiontracker.AppLog;

import android.content.Context;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Datos ampliados del objeto: descripción, valor, atributos y recetas.
 *
 * <p>Sale de {@code assets/item_extras.txt}, generado de los volcados públicos
 * con este formato (8 columnas separadas por {@code |}):</p>
 *
 * <pre>id|descEs|descEn|valor|viaje|attrs|recetas|poderes</pre>
 *
 * <ul>
 *   <li><b>attrs</b>: {@code clave=valor} separadas por comas.</li>
 *   <li><b>recetas</b>: {@code MATERIAL*CANTIDAD} separados por {@code ;}, y
 *       cada nivel de encantamiento tras {@code #N:}.</li>
 *   <li><b>poderes</b>: poder de objeto por nivel, separados por comas.</li>
 * </ul>
 *
 * <p>Es opcional: si el asset no está, la ficha sigue funcionando con lo que ya
 * tenía.</p>
 */
public final class ItemExtras {

    private static final String ASSET = "item_extras.txt";

    private static volatile Map<String, Extra> table;
    private static volatile Map<String, List<Material>> usedFor;
    private static volatile boolean loaded;

    private ItemExtras() {
    }

    /**
     * Un material de la receta, con su cantidad.
     *
     * <p>Inmutable: {@link #usedFor} devuelve los materiales del índice inverso
     * compartido (la lista sí es {@code unmodifiableList}, pero antes los
     * objetos de dentro tenían campos públicos mutables y un llamador podía
     * corromper la caché estática para el resto de la app). Al ser
     * {@code final}, el material no se puede alterar.</p>
     */
    public static final class Material {
        public final String id;
        public final int count;

        Material(String id, int count) {
            this.id = id;
            this.count = count;
        }
    }

    /** Todo lo ampliado de un objeto. */
    public static final class Extra {
        public String id;
        public String descEs = "";
        public String descEn = "";
        public float value;
        public String travel = "";
        /** Atributos con su clave corta (hp, energy, armor…). */
        public final Map<String, String> attrs = new HashMap<String, String>();
        /** Recetas del objeto base. */
        public final List<Material> recipeBase = new ArrayList<Material>();
        /** Recetas por nivel de encantamiento: {@code level → materiales}. */
        public final Map<Integer, List<Material>> recipeByLevel =
                new HashMap<Integer, List<Material>>();
        /** Poder de objeto por nivel de encantamiento (0, 1, 2, 3). */
        public final List<Integer> powerByLevel = new ArrayList<Integer>();
    }

    /** Datos ampliados de un objeto, o {@code null} si no hay. */
    public static Extra get(Context context, String itemId) {
        load(context);
        Map<String, Extra> map = table;
        if (map == null || itemId == null) {
            return null;
        }
        Extra found = map.get(itemId);
        if (found != null) {
            return found;
        }
        int at = itemId.lastIndexOf('@');
        return at > 0 ? map.get(itemId.substring(0, at)) : null;
    }

    /**
     * Para qué sirve un material: los objetos que se fabrican con él.
     *
     * <p>Se saca invirtiendo las recetas que ya están cargadas, así que no hace
     * falta ningún dato extra en el asset.</p>
     *
     * <p>La lista devuelta es <b>de solo lectura</b> ({@link
     * java.util.Collections#unmodifiableList}): vive dentro del índice inverso
     * y devolverla mutable permitía que un llamador corrompiera la caché para
     * el resto de la app.</p>
     */
    public static List<Material> usedFor(Context context, String materialId) {
        load(context);
        Map<String, List<Material>> index = usedFor;
        if (index == null || materialId == null) {
            return new ArrayList<Material>();
        }
        List<Material> list = index.get(materialId);
        return list == null ? new ArrayList<Material>()
                : java.util.Collections.unmodifiableList(list);
    }

    /** Índice inverso material → objetos que lo usan (una sola pasada). */
    private static Map<String, List<Material>> buildUsedFor(Map<String, Extra> source) {
        Map<String, List<Material>> index = new HashMap<String, List<Material>>();
        for (Extra extra : source.values()) {
            addUsedFor(index, extra.recipeBase, extra.id);
            for (List<Material> list : extra.recipeByLevel.values()) {
                addUsedFor(index, list, extra.id);
            }
        }
        return index;
    }

    private static void addUsedFor(Map<String, List<Material>> index, List<Material> recipe,
                                   String itemId) {
        if (recipe == null) {
            return;
        }
        for (int i = 0; i < recipe.size(); i++) {
            Material material = recipe.get(i);
            List<Material> users = index.get(material.id);
            if (users == null) {
                users = new ArrayList<Material>();
                index.put(material.id, users);
            }
            boolean already = false;
            for (int j = 0; j < users.size(); j++) {
                if (users.get(j).id.equals(itemId)) {
                    already = true;
                    break;
                }
            }
            if (!already && users.size() < 12) {
                users.add(new Material(itemId, material.count));
            }
        }
    }

    /** Poder de objeto del nivel pedido, o -1 si no hay dato. */
    public static int powerAt(Extra extra, int level) {
        if (extra == null || extra.powerByLevel.isEmpty()) {
            return -1;
        }
        int index = Math.max(0, Math.min(extra.powerByLevel.size() - 1, level));
        return extra.powerByLevel.get(index).intValue();
    }

    /** Carga la tabla de extras en el hilo que llame (debe ser uno de datos). */
    public static void warm(Context context) {
        load(context);
    }

    /**
     * True si {@code item_extras.txt} ya está parseado en memoria.
     *
     * <p>La interfaz lo consulta antes de pedir los datos ampliados (M-08): si
     * el precargado de arranque aún no ha terminado, la ficha se pinta sin
     * ellos en vez de leer y parsear el asset en el hilo principal. Un fallo no
     * se cachea, así que puede pasar de {@code false} a {@code true} después.</p>
     */
    public static boolean isLoaded() {
        return loaded;
    }

    private static void load(Context context) {
        if (loaded || context == null) {
            // Sin contexto no hay de dónde leer y NO se cachea el fallo.
            return;
        }
        synchronized (ItemExtras.class) {
            if (loaded) {
                return;
            }
            Map<String, Extra> parsed = new HashMap<String, Extra>();
            BufferedReader reader = null;
            boolean complete = false;
            try {
                reader = new BufferedReader(new InputStreamReader(
                        context.getAssets().open(ASSET), "UTF-8"), 16384);
                String line;
                while ((line = reader.readLine()) != null) {
                    Extra extra = parse(line);
                    if (extra != null) {
                        parsed.put(extra.id, extra);
                    }
                }
                complete = true;
            } catch (IOException unreadable) {
                // Sin asset no hay datos ampliados: la ficha sigue igual.
            } finally {
                closeQuietly(reader);
            }
            if (!complete) {
                // El fallo NO se cachea: la próxima llamada vuelve a intentarlo.
                return;
            }
            table = parsed;
            usedFor = buildUsedFor(parsed);
            loaded = true;
        }
    }

    /** Una línea del asset. */
    public static Extra parse(String line) {
        if (line == null || line.length() == 0) {
            return null;
        }
        String[] parts = line.split("\\|", -1);
        if (parts.length < 8 || parts[0].length() == 0) {
            return null;
        }
        Extra extra = new Extra();
        extra.id = parts[0];
        extra.descEs = parts[1];
        extra.descEn = parts[2];
        extra.value = floatOf(parts[3]);
        extra.travel = parts[4];
        parseAttrs(parts[5], extra);
        parseRecipes(parts[6], extra);
        parsePowers(parts[7], extra);
        return extra;
    }

    private static void parseAttrs(String field, Extra extra) {
        if (field.length() == 0) {
            return;
        }
        String[] pairs = field.split(",");
        for (int i = 0; i < pairs.length; i++) {
            int eq = pairs[i].indexOf('=');
            if (eq > 0 && eq < pairs[i].length() - 1) {
                extra.attrs.put(pairs[i].substring(0, eq).trim(),
                        pairs[i].substring(eq + 1).trim());
            }
        }
    }

    private static void parseRecipes(String field, Extra extra) {
        if (field.length() == 0) {
            return;
        }
        String[] groups = field.split("#", -1);
        for (int i = 0; i < groups.length; i++) {
            String group = groups[i];
            if (group.length() == 0) {
                continue;
            }
            int level = 0;
            int colon = group.indexOf(':');
            if (colon > 0) {
                level = intOf(group.substring(0, colon));
                group = group.substring(colon + 1);
            }
            List<Material> list = new ArrayList<Material>();
            String[] items = group.split(";");
            for (int j = 0; j < items.length; j++) {
                String item = items[j].trim();
                if (item.length() == 0) {
                    continue;
                }
                int star = item.lastIndexOf('*');
                if (star <= 0) {
                    continue;
                }
                int count = intOf(item.substring(star + 1));
                if (count <= 0) {
                    continue;
                }
                list.add(new Material(item.substring(0, star).trim(), count));
            }
            if (list.isEmpty()) {
                continue;
            }
            if (level == 0) {
                extra.recipeBase.addAll(list);
            } else {
                extra.recipeByLevel.put(Integer.valueOf(level), list);
            }
        }
    }

    /**
     * Poder de objeto por nivel: {@code 700,800,900…}.
     *
     * <p>La lista se indexa por nivel de encantamiento, así que un valor roto
     * <b>ocupa su posición</b> con un 0 en vez de saltarse: descartarlo era
     * justo lo que desplazaba todos los poderes siguientes (B-03). Un 0 nunca
     * se enseña: {@link #powerAt} lo devuelve como «sin dato» y la ficha usa la
     * regla de +100 por encantamiento.</p>
     */
    private static void parsePowers(String field, Extra extra) {
        if (field.length() == 0) {
            return;
        }
        String[] parts = field.split(",");
        for (int i = 0; i < parts.length; i++) {
            String value = parts[i].trim();
            if (value.length() == 0) {
                // Hueco vacío: conserva el nivel con 0 para no desplazar.
                extra.powerByLevel.add(Integer.valueOf(0));
                continue;
            }
            try {
                extra.powerByLevel.add(Integer.valueOf(
                        (int) Double.parseDouble(value)));
            } catch (NumberFormatException notANumber) {
                // Valor roto: ocupa su nivel con 0 en vez de mover los demás.
                extra.powerByLevel.add(Integer.valueOf(0));
            }
        }
    }

    private static float floatOf(String text) {
        if (text == null || text.length() == 0) {
            return 0f;
        }
        try {
            return Float.parseFloat(text.trim());
        } catch (NumberFormatException notNumber) {
            return 0f;
        }
    }

    private static int intOf(String text) {
        if (text == null || text.length() == 0) {
            return 0;
        }
        try {
            return (int) Double.parseDouble(text.trim());
        } catch (NumberFormatException notNumber) {
            return 0;
        }
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (IOException error) {
            AppLog.failure("ItemExtras", "ItemExtras#closeQuietly", error);
            // nada
        }
    }
}

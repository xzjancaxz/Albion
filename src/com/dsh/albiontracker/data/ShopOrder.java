package com.dsh.albiontracker.data;

import com.dsh.albiontracker.AppLog;

import android.content.Context;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Orden del juego para el árbol del catálogo: categorías, subcategorías y
 * tipos (líneas de objeto).
 *
 * <p>El árbol lo pintan tres pantallas (catálogo del paginador, catálogo
 * clásico y selector de categorías) y todas ordenaban por abecedario. El juego
 * no usa el abecedario: el volcado público ({@code items.json} de
 * ao-bin-dumps) trae en {@code shopcategories} un {@code @value} por
 * {@code shopcategory}, por {@code shopsubcategory} y por
 * {@code shopsubcategory2} (100, 200, 300…), y ese valor <b>es</b> el orden de
 * la tienda: primero las túnicas de tela, luego las chaquetas de cuero, luego
 * las placas, y dentro de las placas el equipo de soldado antes que el de
 * caballero, el de guardián, el de guardatumbas…</p>
 *
 * <p>El asset {@code assets/shop_order.txt} (generado con
 * {@code files/tmp/gen_rows_and_order.js}) lleva ese orden ya resuelto contra
 * los nombres en español que usa el catálogo, en dos clases de línea:</p>
 * <ul>
 *   <li>{@code C|categoria|valor} — orden de la categoría.</li>
 *   <li>{@code S|categoria|subcategoria|valor} — orden de la subcategoría.</li>
 *   <li>{@code L|categoria|subcategoria|linea|valor} — orden del tipo.</li>
 * </ul>
 *
 * <p>La clave lleva la categoría delante porque un mismo nombre en español se
 * repite en categorías distintas («Varios» está en Otros y en Fabricación) y su
 * valor de tienda es distinto en cada una.</p>
 *
 * <p>Sin asset, o para una clave desconocida, el valor es 0 y se cae al orden
 * alfabético de siempre: nunca se pierde una fila por no tener orden.</p>
 */
public final class ShopOrder {

    private static final String ASSET = "shop_order.txt";

    /** Separador interno de las claves; no puede aparecer en un nombre. */
    private static final char SEP = '\u001f';

    private static volatile Table cache;
    private static volatile boolean loaded;

    private ShopOrder() {
    }

    /** Tabla vacía: sin asset todo cae al orden alfabético. */
    private static final Table EMPTY = new Table(
            Collections.<String, Integer>emptyMap(), Collections.<String, Integer>emptyMap(),
            Collections.<String, Integer>emptyMap());

    /**
     * Deja la tabla cargada. Se llama al abrir el repositorio (una vez por
     * proceso): el asset son ~1.300 líneas y el parseo no llega al milisegundo,
     * pero así el primer pintado del árbol ya sale ordenado.
     */
    public static void warm(Context context) {
        table(context);
    }

    /**
     * Tabla de orden, cargada la primera vez. Si el asset no se puede leer, la
     * tabla queda vacía y la app ordena alfabéticamente como antes.
     *
     * <p>Solo se marca como cargada cuando el parseo terminó bien: sin contexto
     * o con el asset ilegible no se cachea el fallo, para poder reintentarlo en
     * la llamada siguiente.</p>
     */
    public static Table table(Context context) {
        if (loaded) {
            return cache == null ? EMPTY : cache;
        }
        synchronized (ShopOrder.class) {
            if (loaded) {
                return cache == null ? EMPTY : cache;
            }
            if (context == null) {
                // No hay de dónde leer: no se da por cargada la tabla.
                return EMPTY;
            }
            Table parsed = null;
            BufferedReader reader = null;
            try {
                reader = new BufferedReader(new InputStreamReader(
                        context.getAssets().open(ASSET), "UTF-8"), 8192);
                parsed = parse(reader);
            } catch (IOException unreadable) {
                parsed = null;
            } finally {
                closeQuietly(reader);
            }
            if (parsed == null) {
                // El fallo NO se cachea: la próxima llamada vuelve a intentarlo.
                return EMPTY;
            }
            cache = parsed;
            loaded = true;
            return parsed;
        }
    }

    /** Tabla ya cargada, o vacía si nadie la pidió todavía. No toca el disco. */
    public static Table current() {
        Table table = cache;
        return table == null ? EMPTY : table;
    }

    /** Deja la tabla cargada como si viniera del asset (pruebas y respaldo). */
    public static void install(Table table) {
        synchronized (ShopOrder.class) {
            cache = table == null ? EMPTY : table;
            loaded = true;
        }
    }

    /** Lee las líneas {@code S|…} y {@code L|…}. Tolera líneas rotas. */
    public static Table parse(BufferedReader reader) throws IOException {
        Map<String, Integer> cats = new HashMap<String, Integer>();
        Map<String, Integer> subs = new HashMap<String, Integer>();
        Map<String, Integer> lines = new HashMap<String, Integer>();
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.length() < 5) {
                continue;
            }
            String[] parts = line.split("\\|", -1);
            if (parts.length == 3 && "C".equals(parts[0])) {
                put(cats, key(parts[1]), parts[2]);
            } else if (parts.length == 4 && "S".equals(parts[0])) {
                put(subs, key(parts[1], parts[2]), parts[3]);
            } else if (parts.length == 5 && "L".equals(parts[0])) {
                put(lines, key(parts[1], parts[2], parts[3]), parts[4]);
            }
        }
        return new Table(cats, subs, lines);
    }

    private static void put(Map<String, Integer> into, String key, String value) {
        try {
            int order = Integer.parseInt(value.trim());
            if (order > 0) {
                into.put(key, Integer.valueOf(order));
            }
        } catch (NumberFormatException notANumber) {
            // línea rota: se salta
        }
    }

    private static String key(String... parts) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                out.append(SEP);
            }
            out.append(parts[i] == null ? "" : parts[i]);
        }
        return out.toString();
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (IOException error) {
            AppLog.failure("ShopOrder", "ShopOrder#closeQuietly", error);
            // nada
        }
    }

    /**
     * Orden del juego ya resuelto. Inmutable.
     *
     * <p>Los métodos {@code compare*} devuelven 0 cuando no hay datos para
     * decidir: quien llama cae entonces al orden alfabético, de modo que un
     * objeto de un asset futuro nunca desaparece ni se descoloca al azar.</p>
     */
    public static final class Table {

        private final Map<String, Integer> cats;
        private final Map<String, Integer> subs;
        private final Map<String, Integer> lines;

        Table(Map<String, Integer> cats, Map<String, Integer> subs,
              Map<String, Integer> lines) {
            this.cats = cats == null ? Collections.<String, Integer>emptyMap() : cats;
            this.subs = subs == null ? Collections.<String, Integer>emptyMap() : subs;
            this.lines = lines == null ? Collections.<String, Integer>emptyMap() : lines;
        }

        /** Puesto de la categoría en la tienda del juego, o 0 si no está. */
        public int categoryRank(String category) {
            if (category == null) {
                return 0;
            }
            Integer value = cats.get(key(category));
            return value == null ? 0 : value.intValue();
        }

        /** Puesto de la subcategoría en el juego, o 0 si no está en el asset. */
        public int subRank(String category, String subcategory) {
            if (subcategory == null) {
                return 0;
            }
            Integer value = subs.get(key(category, subcategory));
            return value == null ? 0 : value.intValue();
        }

        /** Puesto del tipo (línea) en el juego, o 0 si no está en el asset. */
        public int lineRank(String category, String subcategory, String lineId) {
            if (lineId == null) {
                return 0;
            }
            Integer value = lines.get(key(category, subcategory, lineId));
            return value == null ? 0 : value.intValue();
        }

        /** {@code true} si el asset trajo algún orden. */
        public boolean isEmpty() {
            return cats.isEmpty() && subs.isEmpty() && lines.isEmpty();
        }

        /**
         * Compara dos subcategorías de la misma categoría: primero las que el
         * juego pone antes; las desconocidas, detrás y por nombre.
         */
        public int compareSubcategories(String category, String left, String right) {
            return byRank(subRank(category, left), subRank(category, right));
        }

        /**
         * Compara dos tipos de una subcategoría por su puesto en el juego y, a
         * igual puesto (o sin datos), por nombre visible y clave.
         */
        public int compareLines(String category, String subcategory, String leftKey,
                               String leftName, String rightKey, String rightName) {
            int byRank = byRank(lineRank(category, subcategory, leftKey),
                    lineRank(category, subcategory, rightKey));
            if (byRank != 0) {
                return byRank;
            }
            int byName = safe(leftName).compareToIgnoreCase(safe(rightName));
            if (byName != 0) {
                return byName;
            }
            return safe(leftKey).compareToIgnoreCase(safe(rightKey));
        }

        /**
         * Orden de una lista de objetos: primero la categoría del juego, después
         * el tipo (así se ve el equipo de soldado antes que el de caballero), el
         * tier, el encantamiento, el nombre y por último la clave.
         */
        public int compareItems(Item left, Item right) {
            if (left == null || right == null) {
                return left == right ? 0 : (left == null ? 1 : -1);
            }
            int byCategory = byRank(categoryRank(left.category()), categoryRank(right.category()));
            if (byCategory != 0) {
                return byCategory;
            }
            int byLine = byRank(
                    lineRank(left.category(), left.subcategory(), left.lineId()),
                    lineRank(right.category(), right.subcategory(), right.lineId()));
            if (byLine != 0) {
                return byLine;
            }
            if (left.tier() != right.tier()) {
                return left.tier() < right.tier() ? -1 : 1;
            }
            if (left.enchant() != right.enchant()) {
                return left.enchant() < right.enchant() ? -1 : 1;
            }
            int byName = left.localizedName().compareToIgnoreCase(right.localizedName());
            if (byName != 0) {
                return byName;
            }
            return left.id().compareTo(right.id());
        }

        /** Comparación de puestos: 0 (desconocido) siempre detrás de 1..N. */
        private static int byRank(int left, int right) {
            if (left == right) {
                return 0;
            }
            if (left == 0) {
                return 1;
            }
            if (right == 0) {
                return -1;
            }
            return left < right ? -1 : 1;
        }

        private static String safe(String text) {
            return text == null ? "" : text;
        }
    }
}

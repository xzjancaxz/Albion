package com.dsh.albiontracker.data;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.dsh.albiontracker.AppLog;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Catálogo de objetos: búsquedas, categorías, árbol, lotes y nombres.
 *
 * <p>Antes vivía dentro de {@link Repository}, que mezclaba el catálogo con
 * los precios, el comercio y la captura en un solo archivo de 3.800 líneas.
 * Aquí quedan solo las consultas que leen la tabla {@code items} (y el nombre
 * cacheado en otras tablas): cambiar una búsqueda o el orden del árbol ya no
 * obliga a leer la zona de dinero.</p>
 *
 * <p>No abre la base: pide la conexión a {@link Repository#database()}. La
 * apertura perezosa, el fichero de autopruebas y {@code close()} siguen
 * teniendo un único dueño, la fachada.</p>
 */
final class ItemRepository {

    /** Fachada dueña de la conexión; aquí nunca se guarda una base propia. */
    private final Repository repository;

    ItemRepository(Repository repository) {
        this.repository = repository;
    }

    /**
     * Base de datos de la fachada: la apertura perezosa ({@code db()}) y
     * {@code close()} viven solo allí, así que es el único punto de verdad de
     * la conexión. Un {@link Repository} cerrado ya no se reabre (M-22): esta
     * llamada lanza {@link IllegalStateException}.
     */
    private SQLiteDatabase db() {
        return repository.database();
    }

    // ------------------------------------------------------------------
    // Columnas (proyecciones fijas: se leen por índice, más rápido y seguro).
    // Son constantes de solo lectura: nunca se modifican en tiempo de ejecución.
    // ------------------------------------------------------------------
    private static final String[] ITEM_COLS = {
            "item_id", "name", "category", "subcategory", "tier", "enchant", "black_market",
            "name_es"};

    /**
     * Orden fijo de presentación de las categorías reales del juego. Las
     * categorías presentes que no figuren aquí se añaden al final, en orden
     * alfabético, para no ocultar datos de un asset futuro.
     */
    private static final String[] CATEGORY_ORDER = {
            "Armas", "Armadura de Pecho", "Armadura de Cabeza", "Armadura de Pies",
            "Armas Secundarias", "Capas", "Bolsas", "Montura", "Consumible",
            "Equipo de Recolección", "Fabricación", "Artefacto", "Agricultura",
            "Mueble", "Cosmética", "Otros"};

    /**
     * Mercados soportados, en el orden fijo de presentación. Se usa para
     * pintar selectores sin volver a consultar la base y para validar nombres
     * en la UI; el orden no depende del contenido de {@code prices}.
     */
    private static final String[] MARKET_ORDER = {
            Repository.MARKET_BLACK, "Caerleon", "Thetford", "Bridgewatch", "Fort Sterling",
            "Lymhurst", "Martlock", "Brecilien"};

    // ------------------------------------------------------------------
    // Catálogo de objetos
    // ------------------------------------------------------------------
    /** Variante de la misma línea (tier + encantamiento), o null. */
    public Item findVariant(String lineId, int tier, int enchant) {
        if (lineId == null || lineId.length() == 0) {
            return null;
        }
        repository.acquireReader();
        Cursor c = null;
        try {
            c = db().query(Db.T_ITEMS, ITEM_COLS, "tier=? AND enchant=?",
                    new String[]{String.valueOf(tier), String.valueOf(enchant)}, null, null, null);
            while (c.moveToNext()) {
                Item item = readItem(c);
                if (lineId.equals(item.lineId())) {
                    return item;
                }
            }
            return null;
        } catch (RuntimeException error) {
            return null;
        } finally {
            Repository.closeQuietly(c);
            repository.releaseReader();
        }
    }

    /**
     * Busca un objeto del catálogo por su clave exacta.
     *
     * @return el objeto, o {@code null} si no existe (o el id está vacío)
     */
    public Item item(String itemId) {
        if (itemId == null || itemId.length() == 0) {
            return null;
        }
        repository.acquireReader();
        Cursor c = null;
        try {
            c = db().query(Db.T_ITEMS, ITEM_COLS, "item_id = ?", new String[]{itemId},
                    null, null, null, "1");
            if (c.moveToFirst()) {
                return readItem(c);
            }
            return null;
        } finally {
            Repository.closeQuietly(c);
            repository.releaseReader();
        }
    }

    /**
     * Busca objetos por nombre o por clave, ordenados alfabéticamente.
     *
     * <p>Una {@code query} vacía devuelve todos los objetos (acotados por
     * {@code limit}). La búsqueda es insensible a mayúsculas para texto ASCII y
     * trata {@code %} y {@code _} como literales. Categoría y subcategoría son
     * filtros exactos opcionales.</p>
     *
     * @param query       texto a buscar; {@code null} o vacío = sin filtro
     * @param category    categoría exacta; {@code null} o vacío = sin filtro
     * @param subcategory subcategoría exacta; {@code null} o vacío = sin filtro
     * @param limit       máximo de resultados; {@code <= 0} = sin límite
     */
    public List<Item> searchItems(String query, String category, String subcategory, int limit) {
        repository.acquireReader();
        try {
            return searchItems(query, category, subcategory, limit, false);
        } finally {
            repository.releaseReader();
        }
    }

    /** Igual que el anterior, pudiendo limitar a objetos vendibles en el Mercado Negro. */
    public List<Item> searchItems(String query, String category, String subcategory, int limit,
                                  boolean blackMarketOnly) {
        String q = query == null ? "" : query.trim();
        String cat = Repository.textOrNull(category);
        String sub = Repository.textOrNull(subcategory);
        StringBuilder selection = new StringBuilder();
        List<String> args = new ArrayList<String>(4);
        if (q.length() > 0) {
            String pattern = "%" + escapeLike(q) + "%";
            selection.append("(name LIKE ? ESCAPE '\\' OR name_es LIKE ? ESCAPE '\\'"
                    + " OR item_id LIKE ? ESCAPE '\\')");
            args.add(pattern);
            args.add(pattern);
            args.add(pattern);
        }
        if (cat != null) {
            if (selection.length() > 0) {
                selection.append(" AND ");
            }
            selection.append("category = ?");
            args.add(cat);
        }
        if (sub != null) {
            if (selection.length() > 0) {
                selection.append(" AND ");
            }
            selection.append("subcategory = ?");
            args.add(sub);
        }
        if (blackMarketOnly) {
            if (selection.length() > 0) {
                selection.append(" AND ");
            }
            selection.append("black_market = 1 AND category NOT IN ('Cosmética','Otros')")
                    .append(" AND item_id NOT LIKE 'UNIQUE\\_%' ESCAPE '\\'")
                    .append(" AND item_id NOT LIKE 'SKIN\\_%' ESCAPE '\\'");
        }
        // limit <= 0 se interpreta como "sin límite" (la UI siempre acota).
        String limitClause = limit > 0 ? Integer.toString(limit) : null;
        String[] selectionArgs = args.isEmpty() ? null : args.toArray(new String[args.size()]);
        List<Item> out = new ArrayList<Item>();
        repository.acquireReader();
        Cursor c = null;
        try {
            c = db().query(Db.T_ITEMS, ITEM_COLS,
                    selection.length() == 0 ? null : selection.toString(),
                    selectionArgs, null, null,
                    "name COLLATE NOCASE ASC, item_id ASC", limitClause);
            while (c.moveToNext()) {
                out.add(readItem(c));
            }
        } finally {
            Repository.closeQuietly(c);
            repository.releaseReader();
        }
        return out;
    }

    /**
     * Variante del catálogo sin filtros de categoría.
     *
     * @deprecated usa {@link #searchItems(String, String, String, int)}; se
     *             conserva para no romper llamadas antiguas.
     */
    @Deprecated
    public List<Item> searchItems(String query, int limit) {
        repository.acquireReader();
        try {
            return searchItems(query, null, null, limit);
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Categorías presentes en el catálogo, en el orden fijo de presentación
     * ({@code Armas}, {@code Peto}, …, {@code Otros}). Las categorías
     * desconocidas se añaden al final por orden alfabético.
     */
    public List<String> categories() {
        Set<String> present = new HashSet<String>();
        repository.acquireReader();
        Cursor c = null;
        try {
            c = db().rawQuery("SELECT DISTINCT category FROM " + Db.T_ITEMS, null);
            while (c.moveToNext()) {
                String value = c.getString(0);
                if (value != null && value.length() > 0) {
                    present.add(value);
                }
            }
        } finally {
            Repository.closeQuietly(c);
            repository.releaseReader();
        }
        List<String> out = new ArrayList<String>(present.size());
        for (int i = 0; i < CATEGORY_ORDER.length; i++) {
            if (present.remove(CATEGORY_ORDER[i])) {
                out.add(CATEGORY_ORDER[i]);
            }
        }
        if (!present.isEmpty()) {
            List<String> rest = new ArrayList<String>(present);
            Collections.sort(rest, String.CASE_INSENSITIVE_ORDER);
            out.addAll(rest);
        }
        return out;
    }

    /**
     * Subcategorías presentes, en orden alfabético.
     *
     * @param category categoría a filtrar; {@code null} o vacío = todas
     */
    public List<String> subcategories(String category) {
        String cat = Repository.textOrNull(category);
        String selection = "subcategory IS NOT NULL AND subcategory <> ''";
        String[] args = null;
        if (cat != null) {
            selection = "category = ? AND " + selection;
            args = new String[]{cat};
        }
        List<String> out = new ArrayList<String>();
        repository.acquireReader();
        Cursor c = null;
        try {
            c = db().rawQuery("SELECT DISTINCT subcategory FROM " + Db.T_ITEMS
                    + " WHERE " + selection
                    + " ORDER BY subcategory COLLATE NOCASE ASC", args);
            while (c.moveToNext()) {
                String value = c.getString(0);
                if (value != null && value.length() > 0) {
                    out.add(value);
                }
            }
        } finally {
            Repository.closeQuietly(c);
            repository.releaseReader();
        }
        return out;
    }

    /**
     * Árbol de categorías y subcategorías con el número de objetos de cada
     * una: {@code {categoria, subcategoria, count}}.
     *
     * <p>El orden es el de {@link Repository#categories()} (orden fijo de presentación)
     * y, dentro de cada categoría, subcategoría alfabética aproximada al
     * castellano: se ignoran mayúsculas y acentos ({@code á} = {@code a},
     * {@code ñ} = {@code n}); si dos quedan empatadas decide la comparación
     * literal. Las categorías ajenas al orden fijo se agrupan al final, por
     * orden alfabético, para no ocultar datos de un asset futuro.</p>
     *
     * @return lista nueva (nunca {@code null}); cada fila tiene longitud 3:
     *         categoría, subcategoría (nunca {@code null}, puede ser vacía) y
     *         el conteo como texto
     */
    public List<String[]> catalogTree() {
        List<String[]> rows = new ArrayList<String[]>();
        repository.acquireReader();
        Cursor c = null;
        try {
            c = db().rawQuery("SELECT category, subcategory, COUNT(*) FROM " + Db.T_ITEMS
                    + " GROUP BY category, subcategory", null);
            while (c.moveToNext()) {
                String category = c.getString(0);
                String subcategory = c.getString(1);
                rows.add(new String[]{
                        category == null ? "" : category,
                        subcategory == null ? "" : subcategory,
                        Integer.toString(c.getInt(2))});
            }
        } finally {
            Repository.closeQuietly(c);
            repository.releaseReader();
        }
        Collections.sort(rows, CATALOG_ROW_ORDER);
        return rows;
    }

    /**
     * Objetos de una categoría/subcategoría, ordenados por nombre (sin
     * distinguir mayúsculas) y luego por clave.
     *
     * <p>Un filtro {@code null} o vacío se ignora: {@code subcategory} nula
     * devuelve toda la categoría y una categoría nula recorre el catálogo
     * entero.</p>
     *
     * @param category    categoría exacta; {@code null} o vacío = sin filtro
     * @param subcategory subcategoría exacta; {@code null} o vacío = toda la categoría
     * @param limit       máximo de resultados; {@code <= 0} = sin límite
     */
    public List<Item> itemsIn(String category, String subcategory, int limit) {
        String cat = Repository.textOrNull(category);
        String sub = Repository.textOrNull(subcategory);
        StringBuilder selection = new StringBuilder();
        List<String> args = new ArrayList<String>(2);
        appendCategoryFilter(selection, args, cat, sub);
        String limitClause = limit > 0 ? Integer.toString(limit) : null;
        String[] selectionArgs = args.isEmpty() ? null : args.toArray(new String[args.size()]);
        List<Item> out = new ArrayList<Item>();
        repository.acquireReader();
        Cursor c = null;
        try {
            c = db().query(Db.T_ITEMS, ITEM_COLS,
                    selection.length() == 0 ? null : selection.toString(),
                    selectionArgs, null, null,
                    "name COLLATE NOCASE ASC, item_id ASC", limitClause);
            while (c.moveToNext()) {
                out.add(readItem(c));
            }
        } finally {
            Repository.closeQuietly(c);
            repository.releaseReader();
        }
        return out;
    }

    /**
     * Claves ({@code item_id}) de una categoría/subcategoría, en el mismo
     * orden por nombre que {@link Repository#itemsIn(String, String, int)}.
     *
     * <p>Sirve para sincronizar precios sin cargar los objetos completos.
     * Lista vacía (nunca {@code null}) si no hay coincidencias.</p>
     *
     * @param category    categoría exacta; {@code null} o vacío = sin filtro
     * @param subcategory subcategoría exacta; {@code null} o vacío = toda la categoría
     */
    public List<String> itemIdsIn(String category, String subcategory) {
        String cat = Repository.textOrNull(category);
        String sub = Repository.textOrNull(subcategory);
        StringBuilder selection = new StringBuilder();
        List<String> args = new ArrayList<String>(2);
        appendCategoryFilter(selection, args, cat, sub);
        String[] selectionArgs = args.isEmpty() ? null : args.toArray(new String[args.size()]);
        List<String> out = new ArrayList<String>();
        repository.acquireReader();
        Cursor c = null;
        try {
            c = db().rawQuery("SELECT item_id FROM " + Db.T_ITEMS
                    + (selection.length() == 0 ? "" : " WHERE " + selection)
                    + " ORDER BY name COLLATE NOCASE ASC, item_id ASC", selectionArgs);
            while (c.moveToNext()) {
                String value = c.getString(0);
                if (value != null && value.length() > 0) {
                    out.add(value);
                }
            }
        } finally {
            Repository.closeQuietly(c);
            repository.releaseReader();
        }
        return out;
    }

    /** Número de objetos del catálogo (0 si el asset no se pudo cargar). */
    public int itemCount() {
        repository.acquireReader();
        Cursor c = null;
        try {
            c = db().rawQuery("SELECT COUNT(*) FROM " + Db.T_ITEMS, null);
            if (c.moveToFirst()) {
                return c.getInt(0);
            }
            return 0;
        } finally {
            Repository.closeQuietly(c);
            repository.releaseReader();
        }
    }

    // ------------------------------------------------------------------
    // Mercados y objetos seguidos
    // ------------------------------------------------------------------
    /**
     * Mercados disponibles, siempre en el mismo orden:
     * {@link Repository#MARKET_BLACK}, Caerleon, Thetford, Bridgewatch, Fort Sterling,
     * Lymhurst, Martlock y Brecilien.
     *
     * <p>Devuelve una lista nueva cada vez: el llamador puede modificarla sin
     * alterar el orden canónico.</p>
     */
    public List<String> markets() {
        List<String> out = new ArrayList<String>(MARKET_ORDER.length);
        for (int i = 0; i < MARKET_ORDER.length; i++) {
            out.add(MARKET_ORDER[i]);
        }
        return out;
    }

    /**
     * Objetos ({@code item_id}) con al menos un precio guardado en el mercado
     * indicado, sea cual sea la calidad.
     *
     * <p>El orden es por nombre del catálogo (alfabético, sin distinguir
     * mayúsculas); si el objeto no está en el catálogo se ordena por su propio
     * id para no perderlo. Un mercado {@code null} o vacío devuelve una lista
     * vacía en lugar de lanzar: la lectura nunca debe romper la UI.</p>
     */
    public List<String> trackedItems(String market) {
        List<String> out = new ArrayList<String>();
        String city = Repository.textOrNull(market);
        if (city == null) {
            return out;
        }
        repository.acquireReader();
        Cursor c = null;
        try {
            c = db().rawQuery(
                    "SELECT p.item_id, COALESCE(NULLIF(i.name, ''), p.item_id) AS sort_name"
                            + " FROM " + Db.T_PRICES + " p LEFT JOIN " + Db.T_ITEMS
                            + " i ON i.item_id = p.item_id"
                            + " WHERE p.city = ?"
                            + " GROUP BY p.item_id"
                            + " ORDER BY sort_name COLLATE NOCASE ASC, p.item_id ASC",
                    new String[]{city});
            while (c.moveToNext()) {
                String itemId = c.getString(0);
                if (itemId != null && itemId.length() > 0) {
                    out.add(itemId);
                }
            }
        } finally {
            Repository.closeQuietly(c);
            repository.releaseReader();
        }
        return out;
    }

    /** Nombre visible (español si existe) de cada id pedido. */
    public java.util.Map<String, String> namesFor(java.util.List<String> ids) {
        java.util.Map<String, String> out = new java.util.HashMap<String, String>();
        if (ids == null || ids.isEmpty()) {
            return out;
        }
        final int chunk = 400;
        repository.acquireReader();
        Cursor c = null;
        try {
            for (int start = 0; start < ids.size(); start += chunk) {
                int end = Math.min(ids.size(), start + chunk);
                StringBuilder marks = new StringBuilder();
                java.util.List<String> chunkIds = new java.util.ArrayList<String>(end - start);
                for (int i = start; i < end; i++) {
                    String id = ids.get(i);
                    // Un id nulo lanzaba IllegalArgumentException y abortaba
                    // el lote entero: se ignora y el resto se resuelve.
                    if (id == null) {
                        continue;
                    }
                    if (marks.length() > 0) {
                        marks.append(',');
                    }
                    marks.append('?');
                    chunkIds.add(id);
                }
                if (chunkIds.isEmpty()) {
                    continue;
                }
                c = db().rawQuery("SELECT item_id, name_es, name FROM items WHERE item_id IN ("
                        + marks + ")", chunkIds.toArray(new String[chunkIds.size()]));
                while (c.moveToNext()) {
                    String es = c.getString(1);
                    out.put(c.getString(0),
                            es != null && es.length() > 0 ? es : c.getString(2));
                }
                c.close();
                c = null;
            }
        } catch (RuntimeException error) {
            AppLog.failure("Repository", "Repository#namesFor", error);
            // sin nombres
        } finally {
            Repository.closeQuietly(c);
            repository.releaseReader();
        }
        return out;
    }

    /**
     * Objetos completos del catálogo para una lista de ids (por lotes, una
     * consulta por cada 400). Sustituye al patrón N+1 de {@link #item(String)}
     * al pintar listas.
     */
    public java.util.Map<String, Item> itemsFor(java.util.List<String> ids) {
        java.util.Map<String, Item> out = new java.util.HashMap<String, Item>();
        if (ids == null || ids.isEmpty()) {
            return out;
        }
        final int chunk = 400;
        repository.acquireReader();
        Cursor c = null;
        try {
            for (int start = 0; start < ids.size(); start += chunk) {
                int end = Math.min(ids.size(), start + chunk);
                StringBuilder marks = new StringBuilder();
                java.util.List<String> chunkIds = new java.util.ArrayList<String>(end - start);
                for (int i = start; i < end; i++) {
                    String id = ids.get(i);
                    // Un id nulo abortaba todo el lote: se filtra por lote.
                    if (id == null) {
                        continue;
                    }
                    if (marks.length() > 0) {
                        marks.append(',');
                    }
                    marks.append('?');
                    chunkIds.add(id);
                }
                if (chunkIds.isEmpty()) {
                    continue;
                }
                c = db().rawQuery("SELECT item_id, name, category, subcategory, tier, enchant,"
                        + " black_market, name_es FROM items WHERE item_id IN ("
                        + marks + ")", chunkIds.toArray(new String[chunkIds.size()]));
                while (c.moveToNext()) {
                    String es = c.getString(7);
                    Item item = new Item(c.getString(0), c.getString(1), es,
                            c.getString(2), c.getString(3), c.getInt(4), c.getInt(5),
                            c.getInt(6) != 0);
                    out.put(item.id(), item);
                }
                c.close();
                c = null;
            }
        } catch (RuntimeException error) {
            AppLog.failure("Repository", "Repository#itemsFor", error);
            // sin objetos
        } finally {
            Repository.closeQuietly(c);
            repository.releaseReader();
        }
        return out;
    }

    /** Todos los ids del catálogo (sin calidad ni mercado). */
    public java.util.List<String> allItemIds() {
        java.util.List<String> out = new java.util.ArrayList<String>();
        repository.acquireReader();
        Cursor cursor = null;
        try {
            cursor = db().rawQuery("SELECT item_id FROM items", null);
            while (cursor.moveToNext()) {
                String id = cursor.getString(0);
                if (id != null && id.length() > 0) {
                    out.add(id);
                }
            }
        } catch (RuntimeException error) {
            return out;
        } finally {
            if (cursor != null) {
                cursor.close();
            }
            repository.releaseReader();
        }
        return out;
    }

    /** Tipo de equipo ("mainhand", "armor"…), o cadena vacía. */
    public String slotOf(String itemId) {
        if (itemId == null) {
            return "";
        }
        repository.acquireReader();
        Cursor cursor = null;
        try {
            cursor = db().rawQuery("SELECT slot FROM items WHERE item_id = ?",
                    new String[]{itemId});
            if (cursor.moveToFirst()) {
                String slot = cursor.getString(0);
                return slot == null ? "" : slot;
            }
        } catch (RuntimeException error) {
            return "";
        } finally {
            if (cursor != null) {
                cursor.close();
            }
            repository.releaseReader();
        }
        return "";
    }

    // ------------------------------------------------------------------
    // Internos: lectura de filas
    // ------------------------------------------------------------------
    private static Item readItem(Cursor c) {
        return new Item(
                c.getString(0), // item_id
                c.getString(1), // name
                c.getString(7), // name_es
                c.getString(2), // category
                c.getString(3), // subcategory
                c.getInt(4),    // tier
                c.getInt(5),    // enchant
                c.getInt(6) != 0); // black_market
    }

    // ------------------------------------------------------------------
    // Internos: utilidades
    // ------------------------------------------------------------------
    /**
     * Orden del árbol del catálogo: primero el orden fijo de
     * {@link #CATEGORY_ORDER} (el mismo que expone {@link Repository#categories()}) y
     * después la subcategoría por el orden del juego ({@link ShopOrder}: tela,
     * cuero, placas…), con el abecedario aproximado al castellano como respaldo
     * para lo que no traiga orden. Las categorías desconocidas van al final,
     * agrupadas por nombre.
     */
    private static final Comparator<String[]> CATALOG_ROW_ORDER =
            new Comparator<String[]>() {
                @Override
                public int compare(String[] left, String[] right) {
                    int byCategory = compareCategoryRank(left[0], right[0]);
                    if (byCategory != 0) {
                        return byCategory;
                    }
                    int byShop = ShopOrder.current().compareSubcategories(left[0], left[1], right[1]);
                    if (byShop != 0) {
                        return byShop;
                    }
                    int bySubcategory = sortKey(left[1]).compareTo(sortKey(right[1]));
                    if (bySubcategory != 0) {
                        return bySubcategory;
                    }
                    return left[1].compareTo(right[1]);
                }
            };

    /** Compara dos categorías por su puesto en el orden fijo; las desconocidas, alfabéticas. */
    private static int compareCategoryRank(String left, String right) {
        int rankLeft = categoryRank(left);
        int rankRight = categoryRank(right);
        if (rankLeft != rankRight) {
            return rankLeft < rankRight ? -1 : 1;
        }
        if (rankLeft == CATEGORY_ORDER.length) {
            int byName = sortKey(left).compareTo(sortKey(right));
            if (byName != 0) {
                return byName;
            }
            return left.compareTo(right);
        }
        return 0;
    }

    /** Puesto de la categoría en {@link #CATEGORY_ORDER}, o su longitud si no está. */
    private static int categoryRank(String category) {
        for (int i = 0; i < CATEGORY_ORDER.length; i++) {
            if (CATEGORY_ORDER[i].equals(category)) {
                return i;
            }
        }
        return CATEGORY_ORDER.length;
    }

    /** Clave de orden alfabético aproximada al castellano: minúsculas y sin acentos. */
    private static String sortKey(String text) {
        if (text == null) {
            return "";
        }
        String lower = text.toLowerCase();
        StringBuilder sb = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length(); i++) {
            char ch = lower.charAt(i);
            switch (ch) {
                case '\u00e1': case '\u00e0': case '\u00e4': case '\u00e2': case '\u00e3':
                    ch = 'a';
                    break;
                case '\u00e9': case '\u00e8': case '\u00eb': case '\u00ea':
                    ch = 'e';
                    break;
                case '\u00ed': case '\u00ec': case '\u00ef': case '\u00ee':
                    ch = 'i';
                    break;
                case '\u00f3': case '\u00f2': case '\u00f6': case '\u00f4': case '\u00f5':
                    ch = 'o';
                    break;
                case '\u00fa': case '\u00f9': case '\u00fc': case '\u00fb':
                    ch = 'u';
                    break;
                case '\u00f1':
                    ch = 'n';
                    break;
                case '\u00e7':
                    ch = 'c';
                    break;
                default:
                    break;
            }
            sb.append(ch);
        }
        return sb.toString();
    }

    /** Añade a {@code selection} los filtros exactos de categoría/subcategoría. */
    private static void appendCategoryFilter(StringBuilder selection, List<String> args,
                                             String category, String subcategory) {
        if (category != null) {
            selection.append("category = ?");
            args.add(category);
        }
        if (subcategory != null) {
            if (selection.length() > 0) {
                selection.append(" AND ");
            }
            selection.append("subcategory = ?");
            args.add(subcategory);
        }
    }

    /** Escapa los comodines de SQL LIKE para que la búsqueda sea literal. */
    private static String escapeLike(String raw) {
        StringBuilder sb = new StringBuilder(raw.length() + 8);
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch == '\\' || ch == '%' || ch == '_') {
                sb.append('\\');
            }
            sb.append(ch);
        }
        return sb.toString();
    }
}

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
 * Ficha técnica de los objetos: estadísticas y habilidades.
 *
 * <p>Sale de los volcados públicos del juego (ao-bin-dumps), procesados al
 * generar la app en dos assets:</p>
 * <ul>
 *   <li>{@code assets/item_info.txt} — una línea por objeto:
 *       {@code id|poder|daño|velocidad|alcance|poder habilidad|ranura|dos manos|
 *       durabilidad|peso|pila|nutrición|hechizos}</li>
 *   <li>{@code assets/spells.txt} — una línea por habilidad:
 *       {@code id|nombre_es|nombre_en|desc_es|desc_en|energía|recarga|tiempo|
 *       alcance|categoría}</li>
 * </ul>
 *
 * <p>En el campo de hechizos cada uno va como {@code id@FILA}, donde la fila es
 * la que tiene de verdad en el juego: {@code Q}, {@code W}, {@code E} (solo en
 * armas), {@code A} (la activa de una armadura, capa o consumible) o
 * {@code P} (pasiva). La fila la decide el generador con los campos del volcado
 * (categoría de tienda, {@code @activespellslots} y {@code @slots} de cada
 * hechizo), no una suposición: antes el asset anotaba ahí el número de ranura y
 * la ficha lo leía como «fila Q/W/E», así que un peto salía con Q y W.</p>

 *
 * <p>Se carga una sola vez, en un hilo de datos ({@link #warm(Context)} al
 * arrancar o, si hiciera falta, en la primera consulta de fondo), y se queda en
 * memoria. La interfaz pregunta antes con {@link #isLoaded()}: si aún no está,
 * pinta la ficha sin datos en vez de parsear el asset en el hilo principal
 * (M-08). Todo es local: aquí no se pide nada por la red.</p>
 */
public final class ItemFacts {

    private static final String ITEMS_ASSET = "item_info.txt";
    private static final String SPELLS_ASSET = "spells.txt";

    /**
     * Filas de la ficha. No son un adorno: la estructura de habilidades depende
     * del tipo de objeto. Un arma tiene Q, W y E (sus ranuras activas) más sus
     * pasivas; una armadura, una capa o un consumible tienen una sola ranura
     * activa, así que su habilidad va en ACTIVA y nunca en Q/W.
     */
    public static final int ROW_Q = 1;
    public static final int ROW_W = 2;
    public static final int ROW_E = 3;
    public static final int ROW_ACTIVE = 4;
    public static final int ROW_PASSIVE = 5;

    private static volatile Map<String, Item> items;
    private static volatile Map<String, Spell> spells;
    private static volatile boolean loaded;

    private ItemFacts() {
    }

    /** Estadísticas y hechizos de un objeto. */
    public static final class Item {
        public String id;
        public int itemPower;
        public int attackDamage;
        public String attackSpeed = "";
        public String attackRange = "";
        public int abilityPower;
        public String slot = "";
        public boolean twoHanded;
        public long durability;
        public String weight = "";
        public int maxStack;
        public int nutrition;
        /** Ids de hechizo en el orden de la plantilla del juego. */
        public final List<String> spellIds = new ArrayList<String>();

        /**
         * Fila de cada hechizo, en paralelo a {@link #spellIds}: una de las
         * constantes {@code ROW_*} ({@link #ROW_Q}…{@link #ROW_PASSIVE}).
         */
        public final List<Integer> spellRows = new ArrayList<Integer>();

        /** {@code true} si hay algo que enseñar (estadística o habilidad). */
        public boolean interesting() {
            return itemPower > 0 || attackDamage > 0 || abilityPower > 0
                    || !spellIds.isEmpty() || nutrition > 0 || durability > 0L;
        }
    }

    /** Una habilidad con sus textos y sus números. */
    public static final class Spell {
        public String id;
        public String nameEs = "";
        public String nameEn = "";
        public String descEs = "";
        public String descEn = "";
        public String energy = "";
        public String cooldown = "";
        public String castTime = "";
        public String range = "";
        public String category = "";
    }

    /** Ficha de un objeto, o {@code null} si no está en la tabla. */
    public static Item item(Context context, String itemId) {
        load(context);
        Map<String, Item> table = items;
        if (table == null || itemId == null) {
            return null;
        }
        Item found = table.get(itemId);
        if (found != null) {
            return found;
        }
        // El catálogo guarda una fila por encantamiento (T8_X@2) y la tabla de
        // fichas va por objeto base: sin esto, todos los encantados se
        // quedarían sin ficha.
        int at = itemId.lastIndexOf('@');
        return at > 0 ? table.get(itemId.substring(0, at)) : null;
    }

    /** Nivel de encantamiento del id ({@code T8_X@2} → 2), o 0. */
    public static int enchantOf(String itemId) {
        if (itemId == null) {
            return 0;
        }
        int at = itemId.lastIndexOf('@');
        if (at <= 0 || at >= itemId.length() - 1) {
            return 0;
        }
        try {
            int level = Integer.parseInt(itemId.substring(at + 1));
            // El catálogo real llega hasta @4 (T4_2H_CLAYMORE@4, etc.): el
            // tope en 3 venía de cuando el juego solo tenía tres niveles.
            return level >= 1 && level <= 4 ? level : 0;
        } catch (NumberFormatException noLevel) {
            return 0;
        }
    }

    /** Hechizo por id, o {@code null}. */
    public static Spell spell(Context context, String spellId) {
        load(context);
        Map<String, Spell> table = spells;
        return table == null || spellId == null ? null : table.get(spellId);
    }

    /**
     * Carga los assets en el hilo que llame (debe ser uno de datos).
     *
     * <p>La primera ficha parsea `item_info.txt` + `spells.txt` (~2 MB, medido
     * en 1,2 s y 17 MB de heap). Hacerlo en el hilo de UI al abrir el diálogo
     * congelaba la pantalla.</p>
     */
    public static void warm(Context context) {
        load(context);
    }

    /**
     * True si los assets ya están parseados en memoria.
     *
     * <p>La interfaz lo consulta antes de pedir una ficha (M-08): si el
     * precargado de arranque, que va en un hilo de datos, todavía no ha
     * terminado, la tarjeta se pinta sin datos en vez de parsear ~2 MB en el
     * hilo principal. Un fallo de lectura no se cachea, así que esto puede
     * pasar de {@code false} a {@code true} en una llamada posterior.</p>
     */
    public static boolean isLoaded() {
        return loaded;
    }

    private static void load(Context context) {
        if (loaded || context == null) {
            // Sin contexto no hay de dónde leer y NO se cachea el fallo.
            return;
        }
        synchronized (ItemFacts.class) {
            if (loaded) {
                return;
            }
            Map<String, Item> parsedItems = new HashMap<String, Item>();
            Map<String, Spell> parsedSpells = new HashMap<String, Spell>();
            if (!parseItems(context, parsedItems) || !parseSpells(context, parsedSpells)) {
                // El fallo NO se cachea: la próxima llamada vuelve a intentarlo.
                return;
            }
            items = parsedItems;
            spells = parsedSpells;
            loaded = true;
        }
    }

    /**
     * Lee {@code item_info.txt} línea a línea.
     *
     * @return {@code true} si el asset se pudo abrir y leer entero
     */
    private static boolean parseItems(Context context, Map<String, Item> into) {
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new InputStreamReader(
                    context.getAssets().open(ITEMS_ASSET), "UTF-8"), 16384);
            String line;
            while ((line = reader.readLine()) != null) {
                Item item = parseItem(line);
                if (item != null) {
                    into.put(item.id, item);
                }
            }
            return true;
        } catch (IOException unreadable) {
            // Sin asset no hay ficha: el diálogo se queda como estaba.
            return false;
        } finally {
            closeQuietly(reader);
        }
    }

    /**
     * Lee {@code spells.txt} línea a línea.
     *
     * @return {@code true} si el asset se pudo abrir y leer entero
     */
    private static boolean parseSpells(Context context, Map<String, Spell> into) {
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new InputStreamReader(
                    context.getAssets().open(SPELLS_ASSET), "UTF-8"), 16384);
            String line;
            while ((line = reader.readLine()) != null) {
                Spell spell = parseSpell(line);
                if (spell != null) {
                    into.put(spell.id, spell);
                }
            }
            return true;
        } catch (IOException unreadable) {
            // sin asset, sin habilidades
            return false;
        } finally {
            closeQuietly(reader);
        }
    }

    /** Una línea de {@code item_info.txt}. */
    public static Item parseItem(String line) {
        if (line == null || line.length() == 0) {
            return null;
        }
        String[] parts = line.split("\\|", -1);
        if (parts.length < 13 || parts[0].length() == 0) {
            return null;
        }
        Item item = new Item();
        item.id = parts[0];
        item.itemPower = (int) number(parts[1]);
        item.attackDamage = (int) number(parts[2]);
        item.attackSpeed = parts[3];
        item.attackRange = parts[4];
        item.abilityPower = (int) number(parts[5]);
        item.slot = parts[6];
        item.twoHanded = "1".equals(parts[7]);
        item.durability = number(parts[8]);
        item.weight = parts[9];
        item.maxStack = (int) number(parts[10]);
        item.nutrition = (int) number(parts[11]);
        if (parts[12].length() > 0) {
            String[] ids = parts[12].split(",");
            for (int i = 0; i < ids.length; i++) {
                String token = ids[i].trim();
                if (token.length() == 0) {
                    continue;
                }
                // El asset anota la fila como «id@Q». El id se guarda limpio (es
                // la clave de spells.txt) y la fila aparte: si se dejara «id@Q»,
                // la búsqueda del nombre fallaría y la tarjeta se quedaría sin
                // nombre de habilidad, en silencio.
                int row;
                int at = token.lastIndexOf('@');
                String code = "";
                if (at > 0 && at < token.length() - 1) {
                    code = token.substring(at + 1);
                    token = token.substring(0, at);
                }
                if (token.length() == 0) {
                    continue;
                }
                row = rowOfCode(code, token);
                // Cinturón y tirantes: Q/W/E son exclusivos de las armas. Si un
                // asset futuro los pusiera en una armadura, se degradan a ACTIVA
                // en vez de enseñar una fila que ese objeto no tiene.
                if (!weaponSlot(item.slot)
                        && (row == ROW_Q || row == ROW_W || row == ROW_E)) {
                    row = ROW_ACTIVE;
                }
                item.spellIds.add(token);
                item.spellRows.add(Integer.valueOf(row));
            }
        }
        return item;
    }

    /** Ranuras de arma: las únicas que tienen filas Q, W y E. */
    public static boolean weaponSlot(String slot) {
        return "mainhand".equals(slot) || "offhand".equals(slot);
    }

    /**
     * Fila que anota el asset para un hechizo.
     *
     * <p>{@code Q}, {@code W}, {@code E}, {@code A} (activa) y {@code P}
     * (pasiva). Un sufijo numérico es del asset antiguo, donde se guardaba la
     * ranura del volcado ({@code PASSIVE_ARMOR_MR_AR@1}): eso <b>no</b> era una
     * fila Q, así que se clasifica por el nombre y no se inventa nada.</p>
     */
    private static int rowOfCode(String code, String spellId) {
        if (code != null && code.length() == 1) {
            char letter = Character.toUpperCase(code.charAt(0));
            if (letter == 'Q') {
                return ROW_Q;
            }
            if (letter == 'W') {
                return ROW_W;
            }
            if (letter == 'E') {
                return ROW_E;
            }
            if (letter == 'A') {
                return ROW_ACTIVE;
            }
            if (letter == 'P') {
                return ROW_PASSIVE;
            }
        }
        return spellId.startsWith("PASSIVE_") ? ROW_PASSIVE : ROW_ACTIVE;
    }

    /** Una línea de {@code spells.txt}. */
    public static Spell parseSpell(String line) {
        if (line == null || line.length() == 0) {
            return null;
        }
        String[] parts = line.split("\\|", -1);
        if (parts.length < 10 || parts[0].length() == 0) {
            return null;
        }
        Spell spell = new Spell();
        spell.id = parts[0];
        spell.nameEs = parts[1];
        spell.nameEn = parts[2];
        spell.descEs = clean(parts[3]);
        spell.descEn = clean(parts[4]);
        spell.energy = parts[5];
        spell.cooldown = parts[6];
        spell.castTime = parts[7];
        spell.range = parts[8];
        spell.category = parts[9];
        return spell;
    }

    /**
     * Deja la descripción legible.
     *
     * <p>Los textos del juego llevan marcadores que el cliente sustituye por
     * cifras: {@code $buff[0].value$}, {@code {0}}, {@code {1}}… y nosotros no
     * tenemos esos valores, así que se cambian por una «X» en vez de dejar el
     * texto lleno de símbolos. Se limpian también los restos de etiquetas.</p>
     */
    public static String clean(String raw) {
        if (raw == null || raw.length() == 0) {
            return "";
        }
        String text = raw
                // El juego a veces escribe «$»: se normaliza antes de quitar
                // los marcadores, si no el segundo $ rompía el emparejamiento.
                .replaceAll("\\${2,}", "\\$")
                // Marcadores de cifra del juego: $x$, $valor$ y las cadenas
                // largas tipo $ID.directattributechange[0].valueoverride[0]…
                // (a veces sin el $ de cierre). Antes solo se quitaban los
                // cortos y el resto se colaba en la descripción.
                .replaceAll("\\$[^$]{0,400}\\$?", "X")
                // Restos sin $ de cierre: cadenas tipo
                // CURSEDHANDS_X.directattributechange[0].valueoverride[0]…
                .replaceAll("[A-Z][A-Z0-9_]{2,}(?:\\.[a-z][A-Za-z0-9_]*(?:\\[\\d+\\])?)+", "X")
                .replaceAll("\\{\\d+\\}", "X")
                .replaceAll("\\[[0-9]\\]", " ")
                // Separador de bloques del juego.
                .replaceAll("\\[#\\]", "·")
                .replaceAll("<[^>]{1,40}>", " ")
                .replaceAll("\\s+", " ")
                .trim();
        return text;
    }

    private static long number(String text) {
        if (text == null || text.length() == 0) {
            return 0L;
        }
        try {
            return (long) Double.parseDouble(text.trim());
        } catch (NumberFormatException notNumber) {
            return 0L;
        }
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (IOException error) {
            AppLog.failure("ItemFacts", "ItemFacts#closeQuietly", error);
            // nada
        }
    }
}

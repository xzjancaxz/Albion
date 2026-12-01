package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.data.ItemFacts;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Fila real de cada habilidad en {@code assets/item_info.txt}.
 *
 * <p>En Albion la estructura de habilidades depende del tipo de objeto: un arma
 * tiene Q, W y E; un peto, un casco o unas botas tienen una ACTIVA y sus
 * PASIVAS; una capa o una bolsa, lo que traigan. Si esto se rompe, la ficha
 * enseña filas que el objeto no tiene (era el fallo: un peto salía con Q:3 ·
 * W:2 porque el asset anotaba la ranura de la pasiva {@code @1} y el lector la
 * tomaba por la fila Q).</p>
 */
final class ItemRowsTest {

    private static final String INFO = "assets/item_info.txt";

    /** Objetos que se comprueban uno a uno: cubren los cuatro tipos del juego. */
    private static final String WEAPON_2H = "T8_2H_ARCANESTAFF";
    private static final String WEAPON_1H = "T8_MAIN_SWORD";
    private static final String CHEST = "T8_ARMOR_PLATE_FEY";
    private static final String HEAD = "T8_HEAD_PLATE_FEY";
    private static final String SHOES = "T8_SHOES_PLATE_FEY";
    private static final String CAPE = "T8_CAPE";
    private static final String BAG = "T8_BAG";
    private static final String POTION = "T8_POTION_BERSERK";

    private ItemRowsTest() {
    }

    static void run() throws IOException {
        Check.group("Filas de habilidades por tipo de objeto");

        Map<String, ItemFacts.Item> items = load();
        Check.ok(items.size() > 1000, "el asset de fichas se lee (" + items.size() + " objetos)");

        weapon(items.get(WEAPON_2H), "arma a dos manos " + WEAPON_2H);
        weapon(items.get(WEAPON_1H), "arma a una mano " + WEAPON_1H);
        armor(items.get(CHEST), "peto " + CHEST);
        armor(items.get(HEAD), "casco " + HEAD);
        armor(items.get(SHOES), "botas " + SHOES);
        noQwe(items.get(CAPE), "capa " + CAPE);
        noQwe(items.get(BAG), "bolsa " + BAG);
        noQwe(items.get(POTION), "consumible " + POTION);

        // Y la misma regla para TODO el asset: ninguna armadura, capa, bolsa,
        // montura o consumible puede traer filas Q/W/E.
        int wrongRows = 0;
        String firstWrong = "";
        int weapons = 0;
        int withoutSpells = 0;
        for (ItemFacts.Item item : items.values()) {
            if (item.spellIds.isEmpty()) {
                withoutSpells++;
                continue;
            }
            boolean weaponSlot = ItemFacts.weaponSlot(item.slot);
            if (weaponSlot) {
                weapons++;
            }
            for (int i = 0; i < item.spellRows.size(); i++) {
                int row = item.spellRows.get(i).intValue();
                boolean qwe = row == ItemFacts.ROW_Q || row == ItemFacts.ROW_W
                        || row == ItemFacts.ROW_E;
                if (qwe && !weaponSlot) {
                    wrongRows++;
                    if (firstWrong.length() == 0) {
                        firstWrong = item.id + " (" + item.slot + ") con fila " + row;
                    }
                }
            }
        }
        Check.eqNum("objetos con filas Q/W/E fuera de un arma", 0, wrongRows);
        if (wrongRows > 0) {
            Check.ok(false, "primer objeto con fila imposible: " + firstWrong);
        }
        Check.ok(weapons > 100, "hay armas con Q/W/E (" + weapons + ")");
        Check.ok(withoutSpells > 100, "hay objetos sin habilidades (" + withoutSpells + ")");

        rawRows();
    }

    /**
     * La anotación del asset, sin normalizar: ningún token {@code @Q}, {@code @W}
     * o {@code @E} puede aparecer en un objeto cuyo slot no sea de arma.
     *
     * <p>El bucle de arriba mide el resultado ya degradado a ACTIVA por el
     * parser, así que nunca podría fallar (SA4B-03). Aquí se lee el campo de
     * hechizos crudo de {@code item_info.txt} y se aplica el mismo criterio de
     * arma que {@link ItemFacts#weaponSlot(String)}, que es lo que detectaría
     * que el generador vuelve a anotar Q/W/E en un peto.</p>
     */
    private static void rawRows() throws IOException {
        List<String> lines = Fs.lines(INFO);
        int wrongRows = 0;
        String firstWrong = "";
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.length() == 0) {
                continue;
            }
            String[] parts = line.split("\\|", -1);
            if (parts.length < 13 || parts[0].length() == 0) {
                continue;
            }
            String slot = parts[6];
            if (ItemFacts.weaponSlot(slot)) {
                continue;
            }
            String[] tokens = parts[12].split(",");
            for (int t = 0; t < tokens.length; t++) {
                String token = tokens[t].trim();
                int at = token.lastIndexOf('@');
                if (at <= 0 || at >= token.length() - 1) {
                    continue;
                }
                String code = token.substring(at + 1);
                if (code.length() != 1) {
                    continue;
                }
                char letter = Character.toUpperCase(code.charAt(0));
                if (letter == 'Q' || letter == 'W' || letter == 'E') {
                    wrongRows++;
                    if (firstWrong.length() == 0) {
                        firstWrong = parts[0] + " (" + slot + ") con token " + token;
                    }
                }
            }
        }
        Check.eqNum("tokens @Q/@W/@E crudos fuera de un arma", 0, wrongRows);
        if (wrongRows > 0) {
            Check.ok(false, "primer token imposible en el asset: " + firstWrong);
        }
    }

    /** Un arma: Q, W y E, y las pasivas aparte. */
    private static void weapon(ItemFacts.Item item, String what) {
        Check.ok(item != null, what + ": está en el asset");
        if (item == null) {
            return;
        }
        // Q lleva varias alternativas y W más (la espada a una mano trae 6); lo
        // que no puede faltar es que E sea UNA: la habilidad definitiva.
        int q = count(item, ItemFacts.ROW_Q);
        int w = count(item, ItemFacts.ROW_W);
        Check.ok(q >= 2 && q <= 4, what + ": filas Q entre 2 y 4 (hay " + q + ")");
        Check.ok(w >= 4, what + ": filas W desde 4 (hay " + w + ")");
        Check.eqNum(what + ": filas E", 1, count(item, ItemFacts.ROW_E));
        Check.ok(count(item, ItemFacts.ROW_PASSIVE) >= 3,
                what + ": pasivas (hay " + count(item, ItemFacts.ROW_PASSIVE) + ")");
        Check.eqNum(what + ": ninguna ACTIVA", 0, count(item, ItemFacts.ROW_ACTIVE));
    }

    /** Armadura: una ACTIVA (con sus opciones) y las PASIVAS; ni Q ni W ni E. */
    private static void armor(ItemFacts.Item item, String what) {
        Check.ok(item != null, what + ": está en el asset");
        if (item == null) {
            return;
        }
        Check.eqNum(what + ": fila ACTIVA", 3, count(item, ItemFacts.ROW_ACTIVE));
        Check.ok(count(item, ItemFacts.ROW_PASSIVE) >= 3,
                what + ": pasivas (hay " + count(item, ItemFacts.ROW_PASSIVE) + ")");
        Check.eqNum(what + ": ninguna Q", 0, count(item, ItemFacts.ROW_Q));
        Check.eqNum(what + ": ninguna W", 0, count(item, ItemFacts.ROW_W));
        Check.eqNum(what + ": ninguna E", 0, count(item, ItemFacts.ROW_E));
    }

    /** Capas, bolsas y consumibles: sin Q/W inventadas. */
    private static void noQwe(ItemFacts.Item item, String what) {
        Check.ok(item != null, what + ": está en el asset");
        if (item == null) {
            return;
        }
        Check.eqNum(what + ": ninguna Q", 0, count(item, ItemFacts.ROW_Q));
        Check.eqNum(what + ": ninguna W", 0, count(item, ItemFacts.ROW_W));
        Check.eqNum(what + ": ninguna E", 0, count(item, ItemFacts.ROW_E));
    }

    private static int count(ItemFacts.Item item, int row) {
        int total = 0;
        for (int i = 0; i < item.spellRows.size(); i++) {
            if (item.spellRows.get(i).intValue() == row) {
                total++;
            }
        }
        return total;
    }

    /** Lee el asset completo con el mismo parser que usa la app. */
    private static Map<String, ItemFacts.Item> load() throws IOException {
        Map<String, ItemFacts.Item> out = new HashMap<String, ItemFacts.Item>();
        List<String> lines = Fs.lines(INFO);
        List<String> errors = new ArrayList<String>();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.length() == 0) {
                continue;
            }
            ItemFacts.Item item = ItemFacts.parseItem(line);
            if (item == null) {
                if (errors.size() < 3) {
                    errors.add("línea " + (i + 1));
                }
                continue;
            }
            out.put(item.id, item);
        }
        Check.eqNum("líneas ilegibles del asset de fichas", 0, errors.size());
        return out;
    }
}

package com.dsh.albiontracker.tests;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Catálogo empaquetado en {@code assets/items.txt}.
 *
 * <p>Formato real (lo que lee {@code Db.importCatalog}):
 * {@code item_id|nombre|categoria|subcategoria|tier|enchant|blackmarket}.</p>
 *
 * <p>El asset real tiene 11.400 líneas válidas y 78 nodos
 * categoría/subcategoría; las pruebas fijan una cota inferior (11.400 y 78)
 * para detectar un catálogo truncado sin romper cada vez que se regenere con
 * más objetos. Además se comprueban los invariantes del formato (campos, ids
 * únicos, rangos, categorías conocidas), que es lo que de verdad rompe la app
 * si cambia.</p>
 *
 * <p>Si esto falla, la app arranca con un catálogo incompleto o con precios de
 * Mercado Negro para objetos que no se venden allí: mejor romper el build.</p>
 */
final class CatalogTest {

    private static final String CATALOG = "assets/items.txt";

    private static final String[] CATEGORIES = {
            "Agricultura", "Armadura de Cabeza", "Armadura de Pecho", "Armadura de Pies",
            "Armas", "Armas Secundarias", "Artefacto", "Bolsas", "Capas", "Consumible",
            "Cosmética", "Equipo de Recolección", "Fabricación", "Montura", "Mueble", "Otros"
    };

    private CatalogTest() {
    }

    static void run() throws IOException {
        Check.group("Catálogo (assets/items.txt)");

        List<String> lines = Fs.lines(CATALOG);
        Check.ok(lines.size() > 0, "el catálogo tiene líneas (" + lines.size() + ")");

        Set<String> ids = new HashSet<String>();
        Set<String> categories = new TreeSet<String>();
        Set<String> nodes = new TreeSet<String>();
        int nonEmpty = 0;
        int badFields = 0;
        int badId = 0;
        int badName = 0;
        int badTier = 0;
        int badEnchant = 0;
        int badBlackMarket = 0;
        int badCategory = 0;
        int unknownCategory = 0;
        int badSubcategory = 0;
        int duplicates = 0;
        String exampleBadFields = "";

        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.trim().length() == 0) {
                continue;
            }
            nonEmpty++;
            String[] parts = line.split("\\|", -1);
            if (parts.length != 7) {
                badFields++;
                if (exampleBadFields.length() == 0) {
                    exampleBadFields = "línea " + (i + 1) + ": " + line;
                }
                continue;
            }
            String id = parts[0];
            String name = parts[1];
            String category = parts[2];
            String subcategory = parts[3];
            if (id.length() == 0 || !ids.add(id)) {
                if (id.length() == 0) {
                    badId++;
                } else {
                    duplicates++;
                }
            }
            if (name.length() == 0) {
                badName++;
            }
            if (category.length() == 0) {
                badCategory++;
            } else {
                categories.add(category);
                if (!isKnownCategory(category)) {
                    unknownCategory++;
                }
            }
            if (subcategory.length() == 0) {
                badSubcategory++;
            } else if (category.length() > 0) {
                nodes.add(category + "|" + subcategory);
            }
            if (!isIntInRange(parts[4], 0, 8)) {
                badTier++;
            }
            if (!isIntInRange(parts[5], 0, 4)) {
                badEnchant++;
            }
            if (!"0".equals(parts[6]) && !"1".equals(parts[6])) {
                badBlackMarket++;
            }
        }

        Check.ok(nonEmpty >= 11400, "el catálogo tiene al menos 11.400 objetos ("
                + nonEmpty + " líneas con datos)");
        Check.eqNum("líneas con exactamente 7 campos" + suffix(exampleBadFields),
                0L, badFields);
        Check.eqNum("ids no vacíos ni repetidos", 0L, badId + duplicates);
        Check.eqNum("nombres no vacíos", 0L, badName);
        Check.eqNum("tier dentro de 0..8", 0L, badTier);
        Check.eqNum("encantamiento dentro de 0..4", 0L, badEnchant);
        Check.eqNum("marca de Mercado Negro 0 o 1", 0L, badBlackMarket);
        Check.eqNum("categorías no vacías", 0L, badCategory);
        Check.eqNum("categorías dentro de la lista del juego", 0L, unknownCategory);
        Check.eqNum("subcategorías no vacías", 0L, badSubcategory);
        Check.ok(nodes.size() >= 78, "hay al menos 78 nodos categoría/subcategoría ("
                + nodes.size() + ")");

        Set<String> missing = new TreeSet<String>();
        for (int i = 0; i < CATEGORIES.length; i++) {
            if (!categories.contains(CATEGORIES[i])) {
                missing.add(CATEGORIES[i]);
            }
        }
        Check.ok(missing.isEmpty(), "están las 16 categorías del juego"
                + (missing.isEmpty() ? "" : " (faltan: " + missing + ")"));

        // Un objeto concreto: bolsa de tier 4, comerciable en el Mercado Negro.
        boolean bagFound = false;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).startsWith("T4_BAG|")) {
                bagFound = true;
                String[] parts = lines.get(i).split("\\|", -1);
                Check.ok(parts.length == 7, "T4_BAG tiene exactamente 7 campos");
                if (parts.length == 7) {
                    Check.eq("T4_BAG es categoría Bolsas", "Bolsas", parts[2]);
                    Check.eq("T4_BAG es tier 4", "4", parts[4]);
                    Check.eq("T4_BAG se vende en el Mercado Negro", "1", parts[6]);
                }
                break;
            }
        }
        Check.ok(bagFound, "T4_BAG está en el catálogo");
    }

    private static boolean isKnownCategory(String category) {
        for (int i = 0; i < CATEGORIES.length; i++) {
            if (CATEGORIES[i].equals(category)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isIntInRange(String text, int min, int max) {
        try {
            int value = Integer.parseInt(text);
            return value >= min && value <= max;
        } catch (NumberFormatException notANumber) {
            return false;
        }
    }

    private static String suffix(String detail) {
        return detail.length() == 0 ? "" : " (" + detail + ")";
    }
}

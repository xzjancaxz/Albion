package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.data.Item;
import com.dsh.albiontracker.data.ShopOrder;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;

/**
 * Orden del juego para el árbol del catálogo ({@code assets/shop_order.txt}).
 *
 * <p>El juego no ordena por abecedario: las categorías y sus subcategorías van
 * en el orden de la tienda (tela, cuero, placas; soldado, caballero, guardián,
 * guardatumbas…) y ese orden sale del {@code @value} de {@code shopcategories}
 * en el volcado. Sin esto, «Armadura crepuscular» aparecía antes que «Armadura
 * de soldado» solo porque la «c» va antes que la «d».</p>
 */
final class ShopOrderTest {

    private static final String ASSET = "assets/shop_order.txt";

    private ShopOrderTest() {
    }

    static void run() throws IOException {
        Check.group("Orden del juego en el árbol del catálogo");

        ShopOrder.Table table = ShopOrder.parse(
                new BufferedReader(new StringReader(Fs.read(ASSET))));
        Check.ok(!table.isEmpty(), "el asset de orden se lee");

        categories(table);
        subcategories(table);
        lines(table);
        weapons(table);
        otherCategories(table);
        fallback(table);
        items(table);
    }

    /** Categorías: el orden de la tienda, que la app ya usaba en el árbol. */
    private static void categories(ShopOrder.Table table) {
        Check.ok(table.categoryRank("Armas") > 0, "hay puesto para Armas");
        Check.ok(table.categoryRank("Armas") < table.categoryRank("Armadura de Pecho"),
                "Armas va antes que Armadura de Pecho");
        Check.ok(table.categoryRank("Armadura de Pecho") < table.categoryRank("Consumible"),
                "Armadura de Pecho va antes que Consumible");
        Check.ok(table.categoryRank("Consumible") < table.categoryRank("Otros"),
                "Consumible va antes que Otros");
    }

    /** Armaduras de pecho: tela, cuero y placas, en ese orden (no alfabético). */
    private static void subcategories(ShopOrder.Table table) {
        String category = "Armadura de Pecho";
        Check.ok(table.subRank(category, "Túnica de tela") > 0, "hay puesto para la túnica");
        Check.ok(table.compareSubcategories(category, "Túnica de tela", "Chaqueta de cuero") < 0,
                "la túnica de tela va antes que la chaqueta de cuero");
        Check.ok(table.compareSubcategories(category, "Chaqueta de cuero", "Armadura de placas") < 0,
                "la chaqueta de cuero va antes que las placas");
        // «Otro» es el cajón de sastre: en el juego va al final.
        Check.ok(table.compareSubcategories(category, "Armadura de placas", "Otro") < 0,
                "las placas van antes que «Otro»");
    }

    /** Tipos de las placas: soldado, caballero, guardián, guardatumbas… */
    private static void lines(ShopOrder.Table table) {
        String category = "Armadura de Pecho";
        String sub = "Armadura de placas";
        String[] order = {
                "ARMOR_PLATE_SET1", "ARMOR_PLATE_SET2", "ARMOR_PLATE_SET3",
                "ARMOR_PLATE_UNDEAD", "ARMOR_PLATE_ROYAL", "ARMOR_PLATE_HELL",
                "ARMOR_PLATE_KEEPER", "ARMOR_PLATE_FEY", "ARMOR_PLATE_AVALON"};
        for (int i = 1; i < order.length; i++) {
            int left = table.lineRank(category, sub, order[i - 1]);
            int right = table.lineRank(category, sub, order[i]);
            Check.ok(left > 0 && right > 0,
                    "puesto de " + order[i - 1] + " y " + order[i]);
            Check.ok(left < right, order[i - 1] + " va antes que " + order[i]);
        }
        // El caso del fallo: la armadura crepuscular (FEY) iba la primera por
        // abecedario y en el juego va tras las de juez.
        Check.ok(table.compareLines(category, sub, "ARMOR_PLATE_FEY", "Armadura crepuscular",
                "ARMOR_PLATE_SET1", "Armadura de soldado") > 0,
                "la crepuscular va después de la de soldado");
        Check.ok(table.compareLines(category, sub, "ARMOR_PLATE_FEY", "Armadura crepuscular",
                "ARMOR_PLATE_AVALON", "Armadura de valor") < 0,
                "la crepuscular va antes que la de valor");
    }

    /** Armas: el arco antes que la ballesta y, dentro del arco, su familia. */
    private static void weapons(ShopOrder.Table table) {
        Check.ok(table.subRank("Armas", "Arco") > 0, "hay puesto para el arco");
        Check.ok(table.compareSubcategories("Armas", "Arco", "Ballesta") < 0,
                "el arco va antes que la ballesta");
        String[] bows = {"2H_BOW", "2H_LONGBOW", "2H_WARBOW", "2H_LONGBOW_UNDEAD",
                "2H_BOW_HELL", "2H_BOW_KEEPER", "2H_BOW_AVALON", "2H_BOW_CRYSTAL"};
        for (int i = 1; i < bows.length; i++) {
            int left = table.lineRank("Armas", "Arco", bows[i - 1]);
            int right = table.lineRank("Armas", "Arco", bows[i]);
            Check.ok(left > 0 && right > 0 && left < right, bows[i - 1] + " antes que " + bows[i]);
        }
    }

    /** Otras categorías que no son armaduras: monturas. */
    private static void otherCategories(ShopOrder.Table table) {
        Check.ok(table.compareSubcategories("Montura", "Montura", "Montura rara") < 0,
                "la montura normal va antes que la rara");
        Check.ok(table.compareSubcategories("Montura", "Montura rara", "Montura de batalla") < 0,
                "la montura rara va antes que la de batalla");
    }

    /** Lo que el asset no trae cae al abecedario: nunca se pierde una fila. */
    private static void fallback(ShopOrder.Table table) {
        Check.eqNum("subcategoría desconocida no tiene puesto", 0,
                table.subRank("Armas", "Inventada"));
        Check.eqNum("tipo desconocido no tiene puesto", 0,
                table.lineRank("Armas", "Arco", "INVENTADO"));
        Check.eqNum("dos desconocidas empatan", 0,
                table.compareSubcategories("Armas", "Inventada", "Otra inventada"));
        Check.ok(table.compareLines("Armas", "Arco", "INVENTADO", "Zeta", "OTRO", "Alfa") > 0,
                "sin puesto decide el nombre");
    }

    /** La lista del catálogo: primero el tipo del juego, después el tier. */
    private static void items(ShopOrder.Table table) {
        Item soldier = item("T8_ARMOR_PLATE_SET1", "Soldier Armor", "Armadura de Pecho",
                "Armadura de placas", 8, 0);
        Item fey = item("T8_ARMOR_PLATE_FEY", "Fey Armor", "Armadura de Pecho",
                "Armadura de placas", 8, 0);
        Item feyLow = item("T4_ARMOR_PLATE_FEY", "Adept's Fey Armor", "Armadura de Pecho",
                "Armadura de placas", 4, 0);
        Check.ok(table.compareItems(soldier, fey) < 0,
                "la de soldado va antes que la crepuscular");
        Check.ok(table.compareItems(fey, soldier) > 0,
                "y no al revés");
        Check.ok(table.compareItems(feyLow, fey) < 0,
                "dentro del tipo, el tier bajo primero");
        Check.eqNum("un objeto consigo mismo no se mueve", 0, table.compareItems(fey, fey));

        // Entre categorías manda el orden de la tienda: el arma antes que el peto.
        Item staff = item("T8_2H_ARCANESTAFF", "Elder's Great Arcane Staff", "Armas",
                "Bastón arcano", 8, 0);
        Check.ok(table.compareItems(staff, soldier) < 0,
                "un arma va antes que un peto en la lista completa");
    }

    private static Item item(String id, String name, String category, String subcategory,
                             int tier, int enchant) {
        return new Item(id, name, category, subcategory, tier, enchant, false);
    }
}

package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.data.Item;
import com.dsh.albiontracker.data.QualityFlags;

import java.util.Collections;
import java.util.Locale;

/**
 * Modelo de objeto del catálogo ({@link Item}, Kotlin).
 *
 * <p>El id y el nombre son la clave de las consultas y de la interfaz; una
 * regresión en {@code lineId()} o en el recorte del adjetivo de tier deja
 * filas que no casan entre idiomas. Se prueba también la validación del
 * constructor y la traducción que decide el nombre de la línea.</p>
 */
final class ItemModelTest {

    private ItemModelTest() {
    }

    static void run() {
        Check.group("Objetos del catálogo (Item.kt)");
        basics();
        lineIds();
        lineNames();
        validation();
        quality();
    }

    private static void basics() {
        Item item = new Item("T8_2H_CLAYMORE@2", "Elder's Claymore",
                "Espada del anciano .2", "Armas", "Espada", 8, 2, true);
        Check.eq("id", "T8_2H_CLAYMORE@2", item.id());
        Check.eq("name", "Elder's Claymore", item.name());
        Check.eq("nameEs", "Espada del anciano .2", item.nameEs());
        Check.eq("category", "Armas", item.category());
        Check.eq("subcategory", "Espada", item.subcategory());
        Check.eqNum("tier", 8L, item.tier());
        Check.eqNum("encantamiento", 2L, item.enchant());
        Check.ok(item.isBlackMarket(), "es de Mercado Negro");
        Check.eq("displayName con encantamiento", "Elder's Claymore .2",
                item.displayName());
        Check.eq("tierLabel con encantamiento", "T8.2", item.tierLabel());

        Item plain = new Item("T4_BAG", "Adept's Bag", "Bolsa del experto",
                "Bolsas", null, 4, 0, false);
        Check.eq("displayName sin encantamiento", "Adept's Bag", plain.displayName());
        Check.eq("tierLabel sin encantamiento", "T4", plain.tierLabel());
        Check.eq("subcategory nula queda vacía", "", plain.subcategory());
        Check.eq("nameEs ausente queda vacía",
                "", new Item("T4_X", "X", null, "Otros", "", 4, 0, false).nameEs());
    }

    private static void lineIds() {
        Item weapon = new Item("T8_2H_CLAYMORE@2", "Elder's Claymore",
                "Espada del anciano .2", "Armas", "Espada", 8, 2, false);
        Check.eq("lineId quita tier y encantamiento", "2H_CLAYMORE", weapon.lineId());

        Item leveled = new Item("T4_BAG_LEVEL1", "Adept's Bag",
                "Bolsa del experto", "Bolsas", "", 4, 0, false);
        Check.eq("lineId quita el sufijo _LEVEL", "BAG", leveled.lineId());

        Item raw = new Item("T4_WOOD", "Adept's Wood", "Madera del experto",
                "Materia prima", "", 4, 0, false);
        Check.eq("lineId de materia prima", "WOOD", raw.lineId());
    }

    private static void lineNames() {
        Item weapon = new Item("T8_2H_CLAYMORE@2", "Expert's Claymore",
                "Espada ancha del experto .2", "Armas", "Espada", 8, 2, false);
        Check.eq("lineName quita el adjetivo inglés", "Claymore", weapon.lineName());
        Check.eq("lineNameEs quita encantamiento y adjetivo", "Espada ancha",
                weapon.lineNameEs());

        Item raw = new Item("T4_WOOD", "Expert's Wood", "Madera del experto",
                "Materia prima", "", 4, 0, false);
        Check.eq("la familia de recursos manda en lineName (inglés)", "Wood",
                raw.lineName());
        Check.eq("la familia de recursos manda en español", "Madera",
                raw.lineNameEs());

        Item noTranslation = new Item("T4_SWORD", "Adept's Sword", null,
                "Armas", "", 4, 0, false);
        Check.eq("sin nameEs queda vacío", "", noTranslation.lineNameEs());

        Locale original = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("es"));
            Check.eq("en español se usa la línea traducida", "Espada ancha",
                    weapon.localizedLineName());
            Check.eq("en español se usa el nombre traducido",
                    "Espada ancha del experto .2", weapon.localizedName());
            Check.eq("sin traducción cae al inglés", "Sword",
                    noTranslation.localizedLineName());
        } finally {
            Locale.setDefault(original);
        }
        try {
            Locale.setDefault(Locale.ENGLISH);
            Check.eq("en inglés se usa la línea inglesa", "Claymore",
                    weapon.localizedLineName());
        } finally {
            Locale.setDefault(original);
        }
    }

    private static void validation() {
        Check.ok(throwsIllegalArgument(new Runnable() {
            @Override
            public void run() {
                new Item("", "X", "Otros", "", 1, 0, false);
            }
        }), "id vacío se rechaza");
        Check.ok(throwsIllegalArgument(new Runnable() {
            @Override
            public void run() {
                new Item(null, "X", "Otros", "", 1, 0, false);
            }
        }), "id nulo se rechaza");
        Check.ok(throwsIllegalArgument(new Runnable() {
            @Override
            public void run() {
                new Item("T1_X", "", "Otros", "", 1, 0, false);
            }
        }), "name vacío se rechaza");
        Check.ok(throwsIllegalArgument(new Runnable() {
            @Override
            public void run() {
                new Item("T1_X", null, "Otros", "", 1, 0, false);
            }
        }), "name nulo se rechaza");

        Item noCategory = new Item("T1_X", "X", null, null, 1, 0, false);
        Check.eq("categoría vacía cae a Otros", "Otros", noCategory.category());
        Check.eq("subcategoría nula queda vacía", "", noCategory.subcategory());
    }

    private static void quality() {
        QualityFlags.install(Collections.singleton("T4_BAG"));
        Check.ok(new Item("T4_BAG", "Bag", "Bolsa", "Bolsas", "", 4, 0, false)
                .hasQuality(), "un id de la lista admite calidades");
        Check.ok(!new Item("T4_WOOD", "Wood", "Madera", "Materia prima", "",
                4, 0, false).hasQuality(), "un id fuera de la lista no");
        Check.ok(new Item("T4_BAG@2", "Bag .2", "Bolsa .2", "Bolsas", "",
                4, 2, false).hasQuality(), "el sufijo @N no impide encontrarlo");
    }

    private static boolean throwsIllegalArgument(Runnable action) {
        try {
            action.run();
            return false;
        } catch (IllegalArgumentException expected) {
            return true;
        }
    }
}

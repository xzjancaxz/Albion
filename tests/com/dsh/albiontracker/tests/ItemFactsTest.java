package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.data.ItemFacts;

import java.io.BufferedReader;
import java.io.StringReader;
import java.util.HashMap;
import java.util.Map;

/**
 * Pruebas de la ficha técnica del objeto: el formato de los assets y la lectura
 * del encantamiento.
 *
 * <p>El formato de {@code item_info.txt} anota la fila como {@code id@2}. Si eso
 * se colara tal cual en el id, la búsqueda del nombre del hechizo fallaría y la
 * tarjeta se quedaría sin textos <b>sin dar ningún error</b>; por eso se prueba
 * aquí.</p>
 */
public final class ItemFactsTest {

    private ItemFactsTest() {
    }

    public static void run() {
        enchant();
        parseWithRows();
        legacyRows();
        weaponGuard();
        parseWithoutRows();
        rowsParallel();
        extras();
    }

    private static void enchant() {
        Check.eqNum("encantamiento de T8_X@2", 2,
                ItemFacts.enchantOf("T8_2H_SHAPESHIFTER_SET3@2"));
        Check.eqNum("sin sufijo no hay encantamiento", 0, ItemFacts.enchantOf("T8_X"));
        Check.eqNum("sufijo fuera de rango se ignora", 0, ItemFacts.enchantOf("T8_X@9"));
        Check.eqNum("id nulo no rompe", 0, ItemFacts.enchantOf(null));
    }

    private static void parseWithRows() {
        // El asset anota la fila real: Q, W, E en un arma, P en la pasiva.
        String line = "T4_2H_AXE|700|56|0.8|3|138|mainhand|1|12706|6.8|||"
                + "RENDINGSTRIKE@Q,AXESMASH@W,AXEWHIRLWIND2@E,PASSIVE_BLEEDCHANCE@P";
        ItemFacts.Item item = ItemFacts.parseItem(line);
        Check.ok(item != null, "la línea con filas se lee");
        if (item == null) {
            return;
        }
        Check.eqNum("cuatro hechizos", 4, item.spellIds.size());
        Check.eq("el id va limpio de la fila", "RENDINGSTRIKE", item.spellIds.get(0));
        Check.eqNum("fila Q del primero", ItemFacts.ROW_Q, item.spellRows.get(0).intValue());
        Check.eqNum("fila W del segundo", ItemFacts.ROW_W, item.spellRows.get(1).intValue());
        Check.eqNum("fila E del tercero", ItemFacts.ROW_E, item.spellRows.get(2).intValue());
        Check.eqNum("la pasiva va a PASIVA", ItemFacts.ROW_PASSIVE,
                item.spellRows.get(3).intValue());
        Check.eq("la pasiva conserva su id", "PASSIVE_BLEEDCHANCE", item.spellIds.get(3));
        Check.eqNum("poder de objeto", 700, item.itemPower);
        Check.eqNum("daño", 56, item.attackDamage);
        Check.eq("ranura", "mainhand", item.slot);
        Check.ok(item.twoHanded, "a dos manos");
    }

    /**
     * Asset antiguo: el sufijo numérico era la RANURA del volcado, no una fila.
     * Se sigue leyendo (el id va limpio) pero jamás se convierte en Q/W/E.
     */
    private static void legacyRows() {
        String line = "T8_ARMOR_PLATE_FEY|1175||||100|armor||184528|17.1|||"
                + "TAUNT,ARMOR_WEB,PASSIVE_ARMOR_MR_AR@1,PASSIVE_PLATEARMOR_HEALTH_REDUCTION@2";
        ItemFacts.Item item = ItemFacts.parseItem(line);
        Check.ok(item != null, "la línea con ranuras se lee");
        if (item == null) {
            return;
        }
        Check.eqNum("cuatro hechizos", 4, item.spellIds.size());
        Check.eqNum("una activa no se vuelve Q", ItemFacts.ROW_ACTIVE,
                item.spellRows.get(0).intValue());
        Check.eqNum("una pasiva con sufijo no se vuelve Q", ItemFacts.ROW_PASSIVE,
                item.spellRows.get(2).intValue());
        Check.eq("el id de la pasiva va sin sufijo", "PASSIVE_ARMOR_MR_AR",
                item.spellIds.get(2));
        Check.eqNum("ni W", 0, numberOf(item, ItemFacts.ROW_Q) + numberOf(item, ItemFacts.ROW_W));
    }

    /** Q/W/E solo existen en armas: en una armadura se degradan a ACTIVA. */
    private static void weaponGuard() {
        String line = "T8_ARMOR_X|1175||||100|armor||184528|17.1|||TAUNT@Q,ENRAGE@W";
        ItemFacts.Item item = ItemFacts.parseItem(line);
        Check.ok(item != null, "la línea de armadura se lee");
        if (item != null) {
            Check.eqNum("Q en una armadura se queda en ACTIVA", ItemFacts.ROW_ACTIVE,
                    item.spellRows.get(0).intValue());
            Check.eqNum("W en una armadura se queda en ACTIVA", ItemFacts.ROW_ACTIVE,
                    item.spellRows.get(1).intValue());
        }
        Check.ok(ItemFacts.weaponSlot("mainhand"), "mainhand es ranura de arma");
        Check.ok(ItemFacts.weaponSlot("offhand"), "offhand es ranura de arma");
        Check.ok(!ItemFacts.weaponSlot("head"), "head no es ranura de arma");
        Check.ok(!ItemFacts.weaponSlot(""), "sin ranura no es arma");
    }

    private static int numberOf(ItemFacts.Item item, int row) {
        int total = 0;
        for (int i = 0; i < item.spellRows.size(); i++) {
            if (item.spellRows.get(i).intValue() == row) {
                total++;
            }
        }
        return total;
    }

    private static void parseWithoutRows() {
        // El formato anterior (sin filas) tiene que seguir leyéndose.
        String line = "T3_CAPE|600||||100|cape||6600|1.1|||";
        ItemFacts.Item item = ItemFacts.parseItem(line);
        Check.ok(item != null && item.spellIds.isEmpty(), "sin hechizos se lee igual");
        if (item != null) {
            Check.eqNum("poder de la capa", 600, item.itemPower);
        }
    }

    private static void extras() {
        // Formato real del asset: valor con decimales, atributos, recetas por
        // nivel de encantamiento y poder por nivel.
        String line = "T5_FIBER|Materia prima.|Raw material.|5.34|2|armor=143,mres=112,energycost=-0.02"
                + "|T4_METALBAR*8;T4_PLANKS*4#1:T4_METALBAR_LEVEL1*8#2:T4_METALBAR_LEVEL2*8"
                + "|700,800,900,1000,1100";
        com.dsh.albiontracker.data.ItemExtras.Extra extra =
                com.dsh.albiontracker.data.ItemExtras.parse(line);
        Check.ok(extra != null, "la línea de datos ampliados se lee");
        if (extra == null) {
            return;
        }
        Check.ok(Math.abs(extra.value - 5.34f) < 0.001f, "el valor admite decimales");
        Check.eq("coste de viaje", "2", extra.travel);
        Check.eq("atributo de armadura", "143", extra.attrs.get("armor"));
        Check.eqNum("materiales de la receta base", 2, extra.recipeBase.size());
        Check.eq("primer material", "T4_METALBAR", extra.recipeBase.get(0).id);
        Check.eqNum("cantidad del material", 8, extra.recipeBase.get(0).count);
        Check.ok(extra.recipeByLevel.containsKey(Integer.valueOf(2)),
                "hay receta del nivel 2");
        Check.eqNum("poder del nivel 3", 1000,
                com.dsh.albiontracker.data.ItemExtras.powerAt(extra, 3));
        Check.eqNum("nivel fuera de rango usa el último", 1100,
                com.dsh.albiontracker.data.ItemExtras.powerAt(extra, 9));

        // Coste de viaje: 2 en un material (se enseña), 0/1 no (no aporta).
        Check.ok(Math.abs(2f - Float.parseFloat(extra.travel)) < 0.001f,
                "el coste de viaje se lee como número");

        // Una línea incompleta no debe crear datos a medias.
        Check.ok(com.dsh.albiontracker.data.ItemExtras.parse("T4_X|a|b") == null,
                "línea corta de datos ampliados se descarta");
    }

    private static void rowsParallel() {
        String line = "T5_X|100||||100|head||1000|1.0|||A@1";
        ItemFacts.Item item = ItemFacts.parseItem(line);
        Check.ok(item != null && item.spellIds.size() == item.spellRows.size(),
                "ids y filas van en paralelo");

        // Una línea corta no debe crear una ficha a medias.
        Check.ok(ItemFacts.parseItem("T5_X|1|2") == null, "línea incompleta se descarta");

        // El parser de hechizos sigue leyendo el formato de spells.txt.
        String spellLine = "DODGE|Esquivar|Dodge|Salta y esquiva|Dodge it|0|20|0|5|instant";
        ItemFacts.Spell spell = ItemFacts.parseSpell(spellLine);
        Check.ok(spell != null, "hechizo leído");
        if (spell != null) {
            Check.eq("nombre en español", "Esquivar", spell.nameEs);
            Check.eq("recarga", "20", spell.cooldown);
            Check.eq("categoría", "instant", spell.category);
        }

        // Y el parse por lotes deja el mapa listo.
        Map<Integer, String> names = new HashMap<Integer, String>();
        Map<Integer, String> avatars = new HashMap<Integer, String>();
        try {
            ItemFacts.class.getName();
            com.dsh.albiontracker.data.MobIndex.parse(
                    new BufferedReader(new StringReader("7|Lobo|T1_WOLF|WOLF\n")), names, avatars);
        } catch (Exception error) {
            Check.ok(false, "lectura de mobs: " + error.getMessage());
        }
        Check.eq("nombre del mob", "Lobo", names.get(Integer.valueOf(7)));
    }
}

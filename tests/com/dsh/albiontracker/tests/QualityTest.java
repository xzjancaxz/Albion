package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.data.Item;
import com.dsh.albiontracker.ui.QualityOf;

import java.util.HashMap;
import java.util.Map;

/**
 * Calidad mostrada y guardada ({@link QualityOf}).
 *
 * <p>Regla que unificó el proyecto: manda el filtro de pantalla; si está en
 * "Todas", manda la calidad del precio que se muestra; si no hay dato, Normal.
 * Antes, la ficha del Catálogo decía una calidad y enseñaba precios de otra.</p>
 */
final class QualityTest {

    private QualityTest() {
    }

    static void run() {
        Check.group("Calidades (QualityOf)");

        Check.eqNum("clamp(-5) = 1", 1L, QualityOf.clamp(-5));
        Check.eqNum("clamp(0) = 1", 1L, QualityOf.clamp(0));
        Check.eqNum("clamp(3) = 3", 3L, QualityOf.clamp(3));
        Check.eqNum("clamp(6) = 5", 5L, QualityOf.clamp(6));

        Item bag = new Item("T4_BAG", "Adept's Bag", "Bolsas", "Bolsa", 4, 0, true);

        // Filtro concreto: manda el filtro, aunque haya otro precio en pantalla.
        Map<String, Integer> shown = new HashMap<String, Integer>();
        shown.put("T4_BAG", Integer.valueOf(3));
        Check.eqNum("filtro 4 gana a la fila 3", 4L, QualityOf.of(bag, 4, shown));
        Check.eqNum("filtro 9 se acota a 5", 5L, QualityOf.of(bag, 9, shown));

        // Filtro "Todas": manda la calidad de la fila.
        Check.eqNum("filtro 0 usa la fila (3)", 3L, QualityOf.of(bag, 0, shown));

        // Sin dato: Normal.
        Check.eqNum("filtro 0 sin mapa = 1", 1L, QualityOf.of(bag, 0, null));
        Check.eqNum("filtro 0 con mapa vacío = 1", 1L,
                QualityOf.of(bag, 0, new HashMap<String, Integer>()));
        Check.eqNum("objeto nulo = 1", 1L, QualityOf.of(null, 0, shown));
        Check.eqNum("fila con calidad 0 se acota a 1", 1L,
                QualityOf.of(bag, 0, mapOf("T4_BAG", 0)));
        Check.eqNum("fila con calidad 7 se acota a 5", 5L,
                QualityOf.of(bag, 0, mapOf("T4_BAG", 7)));
    }

    private static Map<String, Integer> mapOf(String id, int quality) {
        Map<String, Integer> out = new HashMap<String, Integer>();
        out.put(id, Integer.valueOf(quality));
        return out;
    }
}

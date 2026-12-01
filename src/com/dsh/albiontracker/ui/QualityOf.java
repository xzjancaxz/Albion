package com.dsh.albiontracker.ui;

import com.dsh.albiontracker.data.Item;

import java.util.Map;

/**
 * Única fuente de verdad para la calidad que se pinta y se guarda.
 *
 * <p>Regla: manda el filtro de pantalla si es una calidad concreta; si está en
 * "Todas", manda la calidad del precio que se está mostrando en la fila; si no
 * hay dato, Normal. Todo el código que necesite una calidad debe pasar por
 * aquí para no volver a descuadrar icono, texto, precio y guardado.</p>
 */
public final class QualityOf {

    private QualityOf() {
    }

    /** Acota a 1..5. */
    public static int clamp(int value) {
        return Math.max(1, Math.min(5, value));
    }

    /** Calidad real de un objeto en la pantalla actual. */
    public static int of(Item item, int filterQuality, Map<String, Integer> shown) {
        if (filterQuality > 0) {
            return clamp(filterQuality);
        }
        if (shown == null || item == null) {
            return 1;
        }
        Integer level = shown.get(item.id());
        return level == null ? 1 : clamp(level.intValue());
    }
}

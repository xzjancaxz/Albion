package com.dsh.albiontracker.data.activity;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * ¿La zona a la que acaba de entrar el jugador es una ciudad?
 *
 * <p>Sale de lo que manda el juego al cambiar de mapa (operación
 * {@code ChangeCluster}): el destino (parámetro 0), la plantilla del mapa
 * (parámetro 1) y, si es una mazmorra, sus datos (parámetro 3).</p>
 *
 * <p>Las ciudades y sus ids están sacados del volcado oficial de mapas
 * ({@code world.json} de ao-bin-dumps), el mismo que usa el cliente de
 * referencia para resolver ubicaciones. Se deja en el código para no depender
 * de la red.</p>
 */
public final class Zones {

    private Zones() {
    }

    /**
     * @param destination id o nombre del mapa de destino tal cual llega
     * @param layoutId    plantilla del mapa ({@code ISLAND-…} para islas)
     * @param dungeon     {@code true} si el paquete trae datos de mazmorra
     * @return {@code true} si es ciudad, isla, refugio o similar: no abre sesión
     */
    public static boolean isTown(String destination, String layoutId, boolean dungeon) {
        if (dungeon) {
            // Una mazmorra nunca es ciudad, aunque se entre desde ella.
            return false;
        }
        String layout = layoutId == null ? "" : layoutId.trim().toUpperCase(java.util.Locale.US);
        if (layout.startsWith("ISLAND-") || layout.contains("HIDEOUT")
                || layout.startsWith("PLAYERISLAND")) {
            return true;
        }
        String id = destination == null ? "" : destination.trim();
        if (id.length() == 0) {
            return false;
        }
        if (CITY_NAMES.containsKey(id.toUpperCase(java.util.Locale.US))) {
            return true;
        }
        // Tabla de mapas: Hub/Island/Hideout no abren sesión de actividad.
        if (com.dsh.albiontracker.data.MapIndex.isTown(id)) {
            return true;
        }
        String normalized = normalizeId(id);
        return normalized != null && CITY_IDS.containsKey(normalized);
    }

    /**
     * Deja el id como los del volcado: cuatro cifras.
     *
     * <p>Llega como {@code "3005"}, {@code "7"} o {@code "0007"} según el
     * mapa; aquí se unifica para poder comparar.</p>
     */
    static String normalizeId(String id) {
        String value = id.trim();
        if (value.length() == 0 || value.length() > 12) {
            return null;
        }
        for (int i = 0; i < value.length(); i++) {
            if (!Character.isDigit(value.charAt(i))) {
                return null;
            }
        }
        int number;
        try {
            number = Integer.parseInt(value);
        } catch (NumberFormatException notNumber) {
            return null;
        }
        if (number < 0) {
            return null;
        }
        String digits = String.valueOf(number);
        StringBuilder padded = new StringBuilder();
        for (int i = digits.length(); i < 4; i++) {
            padded.append('0');
        }
        return padded.append(digits).toString();
    }

    /** Ciudades tal cual vienen en el volcado: id → nombre. */
    private static final Map<String, String> CITY_IDS = new LinkedHashMap<String, String>();

    /** Y por nombre, por si el juego manda el nombre y no el id. */
    private static final Map<String, String> CITY_NAMES = new LinkedHashMap<String, String>();

    static {
        // Zona de la ciudad.
        CITY_IDS.put("0000", "Thetford");
        CITY_IDS.put("1000", "Lymhurst");
        CITY_IDS.put("2000", "Bridgewatch");
        CITY_IDS.put("3003", "Caerleon");
        CITY_IDS.put("3004", "Martlock");
        CITY_IDS.put("4000", "Fort Sterling");
        CITY_IDS.put("5000", "Brecilien");
        CITY_IDS.put("5001", "Brecilien");
        // Y el mercado de cada ciudad, que es otra zona dentro de ella: estar
        // ahí también es estar en ciudad (si no, abriría sesión sin salir).
        CITY_IDS.put("0007", "Thetford");
        CITY_IDS.put("1002", "Lymhurst");
        CITY_IDS.put("2004", "Bridgewatch");
        CITY_IDS.put("3005", "Caerleon");
        CITY_IDS.put("3008", "Martlock");
        CITY_IDS.put("4002", "Fort Sterling");
        CITY_IDS.put("5003", "Brecilien");
        CITY_NAMES.put("THETFORD", "Thetford");
        CITY_NAMES.put("LYMHURST", "Lymhurst");
        CITY_NAMES.put("BRIDGEWATCH", "Bridgewatch");
        CITY_NAMES.put("CAERLEON", "Caerleon");
        CITY_NAMES.put("MARTLOCK", "Martlock");
        CITY_NAMES.put("FORT STERLING", "Fort Sterling");
        CITY_NAMES.put("BRECILIEN", "Brecilien");
        // La subasta de Caerleon no es numérica en el volcado.
        CITY_NAMES.put("3013-AUCTION2", "Caerleon");
    }

    /** Nombre de la ciudad si el destino es una, o {@code null}. */
    public static String cityName(String destination, String layoutId, boolean dungeon) {
        if (!isTown(destination, layoutId, dungeon)) {
            return null;
        }
        String id = destination == null ? "" : destination.trim();
        String byName = CITY_NAMES.get(id.toUpperCase(java.util.Locale.US));
        if (byName != null) {
            return byName;
        }
        String normalized = normalizeId(id);
        return normalized == null ? null : CITY_IDS.get(normalized);
    }
}

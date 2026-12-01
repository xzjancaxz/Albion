package com.dsh.albiontracker.ui;

/**
 * Selección compartida entre Catálogo y Mercado mientras la app está abierta.
 *
 * <p>Es estado estático del proceso: sobrevive al cambio de pantalla, pero se
 * pierde al cerrar la app, de modo que al volver a abrir el filtro arranca en
 * "todo el catálogo".</p>
 */
public final class SelectionState {

    private static String category;
    private static String subcategory;
    private static String line;
    private static String lineName;
    private static int tier = -1;
    private static int enchant = -1;
    private static int quality = -1;

    private SelectionState() {
    }

    public static synchronized void set(String category, String subcategory,
                                        String line, String lineName) {
        SelectionState.category = category;
        SelectionState.subcategory = subcategory;
        SelectionState.line = line;
        SelectionState.lineName = lineName;
    }

    /** Olvida la ruta elegida (al cerrar el selector de objetos). */
    public static synchronized void clear() {
        category = null;
        subcategory = null;
        line = null;
        lineName = null;
        tier = -1;
        enchant = -1;
        quality = -1;
    }

    /** Filtros de Tier, Encantamiento y Calidad (-1 = todos). */
    public static synchronized void setFilters(int tier, int enchant, int quality) {
        SelectionState.tier = tier;
        SelectionState.enchant = enchant;
        SelectionState.quality = quality;
    }

    public static synchronized int tier() {
        return tier;
    }

    public static synchronized int enchant() {
        return enchant;
    }

    public static synchronized int quality() {
        return quality;
    }

    public static synchronized String category() {
        return category;
    }

    public static synchronized String subcategory() {
        return subcategory;
    }

    public static synchronized String line() {
        return line;
    }

    public static synchronized String lineName() {
        return lineName;
    }
}

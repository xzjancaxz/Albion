package com.dsh.albiontracker.ui;

/**
 * Traduce los avisos históricos guardados como texto.
 *
 * <p>Los avisos nuevos ya nacen en el idioma activo. Los que se guardaron antes
 * de cambiar de idioma conservan el texto original; esta clase reconoce los
 * títulos y las palabras habituales y los pasa al idioma actual sin tocar los
 * nombres de objetos ni las horas.</p>
 */
final class NoticeI18n {

    private NoticeI18n() {
    }

    static String title(String text, boolean english) {
        if (text == null) {
            return "";
        }
        String value = text;
        if (english) {
            value = replace(value, "Sincronización automática", "Automatic sync");
            value = replace(value, "Precios actualizados", "Prices updated");
            value = replace(value, "Actualización disponible", "Update available");
            value = replace(value, "No se pudieron actualizar los precios",
                    "Could not update prices");
            value = replace(value, "Sincronización cancelada", "Sync cancelled");
            value = replace(value, "Aviso de precio", "Price alert");
        } else {
            value = replace(value, "Automatic sync", "Sincronización automática");
            value = replace(value, "Prices updated", "Precios actualizados");
            value = replace(value, "Update available", "Actualización disponible");
            value = replace(value, "Could not update prices",
                    "No se pudieron actualizar los precios");
            value = replace(value, "Sync cancelled", "Sincronización cancelada");
            value = replace(value, "Price alert", "Aviso de precio");
        }
        return value;
    }

    static String detail(String text, boolean english) {
        if (text == null) {
            return "";
        }
        String value = text;
        if (english) {
            value = replace(value, "Ya está la versión ", "Version ");
            value = replace(value, "precios actualizados", "prices updated");
            value = replace(value, "precios", "prices");
            value = replace(value, "objetos", "items");
            value = replace(value, "ciudades", "cities");
            value = replace(value, "ofertas", "offers");
        } else {
            value = replace(value, "prices updated", "precios actualizados");
            value = replace(value, "prices", "precios");
            value = replace(value, "items", "objetos");
            value = replace(value, "cities", "ciudades");
            value = replace(value, "offers", "ofertas");
            value = replace(value, "Version ", "Ya está la versión ");
        }
        return value;
    }

    private static String replace(String text, String from, String to) {
        return text.replace(from, to);
    }
}

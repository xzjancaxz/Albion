package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.ui.DateDialog;

/**
 * Fase B de la maqueta: confirmaciones destructivas, clave API de PCAPdroid,
 * fecha de inicio con MaterialDatePicker y diálogos de avisos.
 *
 * <p>No hay emulador en la batería: se vigila el contrato de los layouts y del
 * código que los monta. La interacción real (casilla que habilita el botón,
 * error que no cierra el diálogo) se comprueba aquí por las llamadas que la
 * implementan y se probó en dispositivo aparte.</p>
 */
final class SettingsMockupTest {

    private static final String SRC = "src/com/dsh/albiontracker";

    private SettingsMockupTest() {
    }

    static void run() {
        Check.group("Ajustes: confirmaciones, clave, fecha y avisos");
        try {
            // --- 1. Confirmación común -------------------------------------
            String confirm = Fs.read("res/layout/dialog_confirm_danger.xml");
            Check.ok(confirm.contains("@+id/dlg_confirm_check"),
                    "la confirmación tiene una casilla de borrado");
            Check.ok(confirm.contains("MaterialCheckBox"),
                    "la casilla es Material 3");
            Check.ok(confirm.contains("@+id/dlg_confirm_summary"),
                    "la confirmación admite un resumen opcional");

            String helper = Fs.read(SRC + "/ui/ConfirmDialog.java");
            Check.ok(helper.contains("positive.setEnabled(false)"),
                    "el botón destructivo nace deshabilitado");
            Check.ok(helper.contains("positive.setEnabled(checked)"),
                    "la casilla es la que habilita el botón");
            Check.ok(helper.contains("R.drawable.bg_btn_danger"),
                    "la acción destructiva se pinta en rojo");

            String settings = Fs.read(SRC + "/ui/pager/SettingsPage.java");
            Check.ok(settings.contains("ConfirmDialog.show"),
                    "Ajustes usa la confirmación común");
            Check.ok(settings.contains("R.string.settings_reset_step1_title"),
                    "el borrado total conserva su título");
            Check.ok(settings.contains("R.string.settings_cache_action"),
                    "la caché usa una acción normal y no roja");
            Check.ok(settings.contains("R.string.settings_cache_free"),
                    "la caché enseña el espacio a liberar");
            Check.ok(settings.contains("R.id.alert_list_empty"),
                    "la lista de avisos tiene estado vacío");
            Check.ok(settings.contains("R.layout.item_alert_row"),
                    "la lista de avisos pinta filas propias");

            // --- 2. Clave API de PCAPdroid --------------------------------
            String data = Fs.read(SRC + "/ui/DataSettingsPage.java");
            Check.ok(data.contains("MIN_API_KEY_LENGTH = 8"),
                    "la clave API exige un mínimo de 8 caracteres");
            Check.ok(data.contains("lastFour("),
                    "la pantalla enseña solo los últimos cuatro caracteres");
            Check.ok(data.contains("ConfirmDialog.show"),
                    "Ajustes del cliente usa la confirmación común");
            Check.ok(data.contains("R.string.dt_settings_clear_trades_no_touch"),
                    "los trades dicen qué no se toca");

            String keyLayout = Fs.read("res/layout/dialog_api_key.xml");
            Check.ok(keyLayout.contains("@string/dt_settings_api_key_short"),
                    "el diálogo de clave muestra el error de longitud");
            Check.ok(keyLayout.contains("@+id/apikey_error"),
                    "el diálogo de clave tiene un hueco para el error");
            Check.ok(keyLayout.contains("textPassword"),
                    "la clave se escribe enmascarada");
            Check.ok(keyLayout.contains("@+id/apikey_cancel")
                            && keyLayout.contains("@+id/apikey_save"),
                    "el diálogo de clave tiene Cancelar y Guardar");

            // --- 3. Fecha con MaterialDatePicker --------------------------
            String date = Fs.read(SRC + "/ui/DateDialog.java");
            Check.ok(date.contains("MaterialDatePicker"),
                    "el selector de fecha usa MaterialDatePicker");
            Check.ok(date.contains("toUtcDate") && date.contains("toLocalDate"),
                    "convierte el día UTC del picker a la fecha local");
            Check.ok(settings.contains("MaterialDatePicker"),
                    "Ajustes guarda el picker para cerrarlo con la vista");
            Check.ok(Fs.read(SRC + "/ui/pager/HomePage.java").contains("MaterialDatePicker"),
                    "Inicio usa el nuevo selector de fecha");
            Check.ok(settings.contains("DateDialog.show")
                            && Fs.read(SRC + "/ui/pager/HomePage.java").contains("DateDialog.show"),
                    "Elegir y Cambiar fecha de inicio comparten selector");

            // El picker devuelve UTC: el día local debe sobrevivir al viaje.
            java.util.Calendar day = java.util.Calendar.getInstance();
            day.clear();
            day.set(2026, java.util.Calendar.DECEMBER, 4, 0, 0, 0);
            long localMidnight = day.getTimeInMillis();
            Check.eqNum("el día local se conserva al pasar por UTC",
                    localMidnight,
                    DateDialog.toLocalDate(DateDialog.toUtcDate(localMidnight)));

            // --- 4. Diálogos de avisos ------------------------------------
            String alert = Fs.read("res/layout/dialog_price_alert.xml");
            Check.ok(alert.contains("MaterialButtonToggleGroup"),
                    "el aviso usa la condición segmentada");
            Check.ok(alert.contains("@+id/alert_condition_below")
                            && alert.contains("@+id/alert_condition_above"),
                    "el segmentado tiene Por debajo y Por encima");
            Check.ok(alert.contains("@+id/alert_chip_market"),
                    "el aviso tiene atajos rápidos");
            Check.ok(alert.contains("@+id/alert_item_image"),
                    "el aviso enseña el icono del objeto");
            Check.ok(alert.contains("@+id/alert_target_input"),
                    "el aviso tiene campo de precio objetivo");
            Check.ok(Fs.read("res/layout/dialog_alert_list.xml").contains("alert_empty_hint"),
                    "la lista de avisos explica cómo crear uno");
            Check.ok(Fs.read(SRC + "/ui/pager/MarketItemDialog.java")
                            .contains("R.id.alert_chip_minus10"),
                    "Mercado rellena los atajos de porcentaje");
        } catch (java.io.IOException error) {
            Check.ok(false, "no se pudieron leer las pantallas: " + error.getMessage());
        }
    }
}

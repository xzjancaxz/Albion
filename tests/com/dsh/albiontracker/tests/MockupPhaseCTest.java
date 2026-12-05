package com.dsh.albiontracker.tests;

import java.io.IOException;

/**
 * Fase C de la maqueta aprobada (secciones C, D y E).
 *
 * <p>Comprueba, sobre los fuentes, las cuatro piezas nuevas: el selector de
 * impuesto como menú anclado con explicaciones, los menús de mercado/ciudad
 * sin buscador con las siete ciudades de almacenamiento, el helper de
 * snackbar y los segmentados de Órdenes e Inicio.</p>
 */
final class MockupPhaseCTest {

    private static final String SRC = "src/com/dsh/albiontracker";

    private MockupPhaseCTest() {
    }

    static void run() throws IOException {
        Check.group("Maqueta fase C (hojas, snackbars y segmentados)");
        taxSheet();
        marketSheets();
        snackbars();
        segmented();
        texts();
    }

    // ------------------------------------------------------------------
    // Selector de impuesto
    // ------------------------------------------------------------------

    private static void taxSheet() throws IOException {
        String activity = Fs.read(SRC + "/ui/NewOrderSheet.java");
        String menu = Fs.read(SRC + "/ui/Dropdown.java");

        String taxMenu = between(activity, "private void showTaxMenu(",
                "private void finishWithSnackbar(");
        Check.ok(taxMenu.contains("Dropdown.attachAndOpen("),
                "el impuesto de compra se elige en el menú anclado");
        Check.ok(taxMenu.contains("R.string.tax_order_25_desc")
                        && taxMenu.contains("R.string.tax_direct_0_desc"),
                "las dos opciones de impuesto explican su efecto");
        Check.ok(!taxMenu.contains("EditText"),
                "el menú de impuesto no lleva buscador");
        Check.ok(menu.contains("String[] details")
                        && menu.contains("public interface Details"),
                "el menú anclado admite una segunda línea de explicación");
        Check.ok(menu.contains("R.drawable.bg_option_selected")
                        && menu.contains("R.color.m3_primary")
                        && menu.contains("MARK_WIDTH_DP"),
                "la opción activa se marca con barra lila y fondo resaltado");
        Check.ok(!menu.contains("CHECK") && !menu.contains("✓"),
                "el menú anclado no usa ✓");
        Check.ok(menu.contains("bg_input_open") && menu.contains("▴")
                        && menu.contains("lastIndexOf('▾')"),
                "el campo se resalta y la flecha pasa de ▾ a ▴");
        Check.ok(menu.contains("MAX_HEIGHT_DP") && menu.contains("dropUp")
                        && menu.contains("ScrollView"),
                "el menú limita su alto con scroll y se abre hacia arriba si no cabe");
    }

    // ------------------------------------------------------------------
    // Menús de mercado / ciudad
    // ------------------------------------------------------------------

    private static void marketSheets() throws IOException {
        String activity = Fs.read(SRC + "/ui/NewOrderSheet.java");
        String orders = Fs.read(SRC + "/ui/pager/OrdersPage.java");
        String warehouse = Fs.read(SRC + "/ui/pager/WarehousePage.java");

        Check.ok(activity.contains("Dropdown.attachAndOpen(field, new Dropdown.Items()"),
                "Nueva orden abre el mercado en el menú anclado");
        Check.ok(orders.contains("Dropdown.attachAndOpen(field, new Dropdown.Items()"),
                "Órdenes abre el filtro de mercado en el menú anclado");
        Check.ok(warehouse.contains("Dropdown.attachAndOpen(field, new Dropdown.Items()"),
                "Almacén abre el filtro de ciudad en el menú anclado");
        Check.ok(warehouse.contains("showCityMenu(")
                        && warehouse.contains("Dropdown.attachAndOpen(field, options"),
                "Cambiar ciudad reutiliza el mismo menú anclado");
        String marketMenu = between(activity, "private void showMarketMenu(",
                "private void showTaxMenu(");
        Check.ok(!marketMenu.contains("EditText"),
                "el menú de mercado no tiene buscador");

        String esArray = arrayBlock(Fs.read("res/values/base.xml"), "markets");
        String enArray = arrayBlock(Fs.read("res/values-en/strings.xml"), "markets");
        Check.eqNum("las ciudades de almacenamiento son siete",
                7, arrayItems(esArray));
        Check.eqNum("la lista inglesa tiene las mismas ciudades",
                7, arrayItems(enArray));
        Check.ok(esArray.contains("Caerleon") && enArray.contains("Caerleon"),
                "las siete ciudades incluyen Caerleon");
        Check.ok(!esArray.contains("Mercado Negro")
                        && !enArray.contains("Black Market"),
                "la lista de almacenamiento no incluye el Mercado Negro");
    }

    // ------------------------------------------------------------------
    // Confirmaciones con snackbar
    // ------------------------------------------------------------------

    private static void snackbars() throws IOException {
        String ui = Fs.read(SRC + "/ui/Ui.java");
        String activity = Fs.read(SRC + "/ui/NewOrderSheet.java");
        String warehouse = Fs.read(SRC + "/ui/pager/WarehousePage.java");
        String orders = Fs.read(SRC + "/ui/pager/OrdersPage.java");
        String operations = Fs.read(SRC + "/ui/pager/OperationsPage.java");

        Check.ok(ui.contains("public static void snackbar(")
                        && ui.contains("Snackbar.make("),
                "Ui expone un helper de Snackbar de Material");
        Check.ok(ui.contains("isAttachedToWindow()")
                        && ui.contains("getWindowToken()"),
                "el helper solo muestra el snackbar con la vista viva");
        Check.ok(ui.contains("actionRes") && ui.contains("SnackAction"),
                "el helper admite una acción opcional");

        Check.ok(activity.contains("Ui.snackbar(target, messageRes, 0, null)"),
                "Nueva orden confirma con snackbar");
        Check.ok(warehouse.contains("Ui.snackbar(pageRoot, R.string.wh_sold, 0, null)"),
                "Almacén confirma la venta con snackbar");
        Check.ok(warehouse.contains("Ui.snackbar(pageRoot, R.string.ops_wh_list_ok, 0, null)"),
                "Almacén confirma la publicación con snackbar");
        Check.ok(warehouse.contains("Ui.snackbar(pageRoot, R.string.ops_wh_moved, 0, null)"),
                "Almacén confirma el movimiento con snackbar");
        Check.ok(orders.contains("Ui.snackbar(pageRoot, R.string.ord_cancelled, 0, null)"),
                "Órdenes confirma la cancelación con snackbar");
        Check.ok(orders.contains("Ui.snackbar(pageRoot, R.string.ord_offer_cancelled, 0, null)"),
                "Órdenes confirma la oferta cancelada con snackbar");
        Check.ok(operations.contains("Ui.snackbar(pageRoot, R.string.ops_undo_done, 0, null)"),
                "Operaciones confirma el deshacer con snackbar");

        Check.ok(!warehouse.contains("Ui.toast(activity, R.string.wh_sold")
                        && !warehouse.contains("Ui.toast(activity, R.string.ops_wh_list_ok")
                        && !warehouse.contains("Ui.toast(activity, R.string.ops_wh_moved"),
                "el éxito del Almacén no se duplica con toast");
        Check.ok(!orders.contains("Ui.toast(activity, R.string.ord_cancelled")
                        && !orders.contains("Ui.toast(activity, R.string.ord_offer_cancelled"),
                "el éxito de Órdenes no se duplica con toast");
    }

    // ------------------------------------------------------------------
    // Segmentados
    // ------------------------------------------------------------------

    private static void segmented() throws IOException {
        String ordersLayout = Fs.read("res/layout/activity_orders.xml");
        String mainLayout = Fs.read("res/layout/activity_main.xml");
        String orders = Fs.read(SRC + "/ui/pager/OrdersPage.java");
        String home = Fs.read(SRC + "/ui/pager/HomePage.java");

        Check.ok(ordersLayout.contains(
                        "com.google.android.material.button.MaterialButtonToggleGroup")
                        && ordersLayout.contains("@+id/orders_tabs_group")
                        && ordersLayout.contains("@+id/orders_tab_buy")
                        && ordersLayout.contains("@+id/orders_tab_sell"),
                "Compras/Ventas usa MaterialButtonToggleGroup");
        Check.ok(orders.contains("MaterialButtonToggleGroup")
                        && orders.contains("tabsGroup.check(")
                        && orders.contains("applyTab("),
                "el segmentado conserva la pestaña y el recargado");
        Check.ok(mainLayout.contains(
                        "com.google.android.material.button.MaterialButtonToggleGroup")
                        && mainLayout.contains("@+id/main_gold_ranges")
                        && !mainLayout.contains("chip.ChipGroup"),
                "el gráfico de Inicio usa MaterialButtonToggleGroup");
        Check.ok(mainLayout.contains("@+id/main_gold_1d")
                        && mainLayout.contains("@+id/main_gold_7d")
                        && mainLayout.contains("@+id/main_gold_30d"),
                "el segmentado de Inicio mantiene 1D/7D/31D");
        Check.ok(home.contains("MaterialButtonToggleGroup")
                        && home.contains("OnButtonCheckedListener")
                        && home.contains("loadGold("),
                "el segmentado de Inicio recarga el oro al cambiar");
    }

    // ------------------------------------------------------------------
    // Textos nuevos
    // ------------------------------------------------------------------

    private static void texts() throws IOException {
        String es = Fs.read("res/values/strings_orders.xml");
        String en = Fs.read("res/values-en/strings.xml");
        String[] keys = {
                "new_order_tax_title", "tax_order_25_desc", "tax_direct_0_desc"
        };
        for (int i = 0; i < keys.length; i++) {
            Check.ok(es.contains("name=\"" + keys[i] + "\""),
                    "el texto " + keys[i] + " existe en español");
            Check.ok(en.contains("name=\"" + keys[i] + "\""),
                    "el texto " + keys[i] + " existe en inglés");
        }
        Check.ok(es.contains("<string name=\"new_order_tax_title\">Impuesto de compra</string>"),
                "la hoja de impuesto se titula «Impuesto de compra»");
        Check.ok(en.contains("<string name=\"new_order_tax_title\">Purchase tax</string>"),
                "el título de impuesto se traduce");
    }

    // ------------------------------------------------------------------
    // Utilidades
    // ------------------------------------------------------------------

    /** Trozo de un fuente entre dos marcas (vacío si no están). */
    private static String between(String text, String from, String to) {
        int start = text.indexOf(from);
        if (start < 0) {
            return "";
        }
        int end = text.indexOf(to, start + from.length());
        return end < 0 ? text.substring(start) : text.substring(start, end);
    }

    /** Bloque completo de un {@code string-array}. */
    private static String arrayBlock(String text, String name) {
        int start = text.indexOf("<string-array name=\"" + name + "\"");
        if (start < 0) {
            return "";
        }
        int end = text.indexOf("</string-array>", start);
        return end < 0 ? text.substring(start) : text.substring(start, end);
    }

    /** Número de {@code <item>} de un bloque de lista. */
    private static int arrayItems(String block) {
        int count = 0;
        int from = 0;
        while (true) {
            int at = block.indexOf("<item", from);
            if (at < 0) {
                return count;
            }
            count++;
            from = at + 5;
        }
    }
}

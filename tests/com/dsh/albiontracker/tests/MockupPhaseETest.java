package com.dsh.albiontracker.tests;

import java.io.IOException;

/**
 * Fase E de la maqueta aprobada: menús anclados únicos y hojas inferiores.
 *
 * <p>Vigila lo que se ve y lo que ya no debe existir: el helper {@code
 * Dropdown} sin ✓ y con explicaciones, las cuatro confirmaciones de Órdenes
 * como hojas, Nueva orden y Editar operación como hojas reutilizables, las
 * pestañas de Datos intercambiadas, el cajón sin descripciones y el nivel de
 * registro con aspecto de selector.</p>
 */
final class MockupPhaseETest {

    private static final String SRC = "src/com/dsh/albiontracker";

    private MockupPhaseETest() {
    }

    static void run() throws IOException {
        Check.group("Maqueta fase E (menús anclados y hojas)");
        anchoredMenus();
        bottomSheets();
        tabsAndDrawer();
        logLevel();
    }

    // ------------------------------------------------------------------
    // Menú anclado único
    // ------------------------------------------------------------------

    private static void anchoredMenus() throws IOException {
        String menu = Fs.read(SRC + "/ui/Dropdown.java");

        Check.ok(menu.contains("public interface Details")
                        && menu.contains("String[] details"),
                "el menú anclado admite una segunda línea de explicación");
        Check.ok(menu.contains("MARK_WIDTH_DP")
                        && menu.contains("R.color.m3_primary")
                        && menu.contains("R.drawable.bg_option_selected"),
                "la opción activa se marca con barra lila y fondo resaltado");
        Check.ok(!menu.contains("CHECK") && !menu.contains("✓"),
                "ningún menú anclado marca la opción con ✓");
        Check.ok(menu.contains("R.drawable.bg_input_open")
                        && menu.contains("▴")
                        && menu.contains("lastIndexOf('▾')"),
                "el campo se resalta y su flecha pasa de ▾ a ▴");
        Check.ok(menu.contains("setSingleLine(true)")
                        && menu.contains("MIN_WIDTH_DP")
                        && menu.contains("paint.measureText"),
                "el ancho mínimo legible evita partir los títulos");
        Check.ok(menu.contains("MAX_HEIGHT_DP")
                        && menu.contains("dropUp")
                        && menu.contains("ScrollView"),
                "el menú limita su alto con scroll y se abre hacia arriba si no cabe");

        String trades = Fs.read(SRC + "/ui/DataTradesPage.java");
        Check.ok(trades.contains("Dropdown.attachAndOpen(view, MARKETS")
                        && !trades.contains("setSingleChoiceItems"),
                "el mercado de Trades usa el menú anclado y no un diálogo con ✓");
    }

    // ------------------------------------------------------------------
    // Hojas inferiores
    // ------------------------------------------------------------------

    private static void bottomSheets() throws IOException {
        String orders = Fs.read(SRC + "/ui/pager/OrdersPage.java");
        Check.ok(orders.contains("new BottomSheetDialog(activity)")
                        && orders.contains("dialog.setContentView(content)"),
                "Modificar, Recibir y Cancelar son hojas inferiores");
        Check.ok(orders.contains("private Dialog orderDialog")
                        && orders.contains("private Dialog confirmDialog"),
                "las hojas de Órdenes se cierran con la vista");

        String modify = Fs.read("res/layout/dialog_order.xml");
        String receive = Fs.read("res/layout/dialog_order_receive.xml");
        String cancel = Fs.read("res/layout/dialog_cancel_confirm.xml");
        Check.ok(modify.contains("@drawable/bg_handle")
                        && receive.contains("@drawable/bg_handle")
                        && cancel.contains("@drawable/bg_handle"),
                "las tres hojas llevan asa superior");

        String newOrder = Fs.read(SRC + "/ui/NewOrderSheet.java");
        Check.ok(newOrder.contains("BottomSheetDialog")
                        && newOrder.contains("pickCatalogItem(")
                        && newOrder.contains("finishWithSnackbar("),
                "Nueva orden es una hoja que recibe el objeto del catálogo");
        Check.ok(newOrder.contains("placeOrder()")
                        && newOrder.contains("new_order_field_market")
                        && newOrder.contains("new_order_field_tax"),
                "la hoja conserva objeto, mercado, impuesto, precio, cantidad y total");

        String base = Fs.read(SRC + "/ui/BaseActivity.java");
        Check.ok(base.contains("public void pickCatalogItem(")
                        && base.contains("EXTRA_ITEM_ID"),
                "la Activity anfitriona devuelve el objeto a la hoja");

        String edit = Fs.read(SRC + "/ui/EditOperationSheet.java");
        Check.ok(edit.contains("BottomSheetDialog")
                        && edit.contains("ManualOperationEdit.validQuantity")
                        && edit.contains("ManualOperationEdit.validPrice")
                        && edit.contains("updateManualPurchase(")
                        && edit.contains("updateManualSale("),
                "Editar operación es una hoja con las validaciones y el stock");

        String manifest = Fs.read("AndroidManifest.xml");
        Check.ok(!manifest.contains(".ui.NewOrderActivity")
                        && !manifest.contains(".ui.EditOperationActivity"),
                "las dos pantallas de formulario ya no están en el manifiesto");

        Check.ok(!new java.io.File(SRC + "/ui/ChoiceSheet.java").isFile()
                        && !new java.io.File("res/layout/sheet_choice.xml").isFile(),
                "ChoiceSheet y su layout se eliminaron al quedar sin uso");
        Check.ok(!new java.io.File(SRC + "/ui/NewOrderActivity.java").isFile()
                        && !new java.io.File(SRC + "/ui/EditOperationActivity.java").isFile(),
                "las dos pantallas de formulario se sustituyeron por hojas");
        Check.ok(!orders.contains("ChoiceSheet")
                        && !Fs.read(SRC + "/ui/pager/WarehousePage.java").contains("ChoiceSheet")
                        && !newOrder.contains("ChoiceSheet")
                        && !edit.contains("ChoiceSheet"),
                "ninguna pantalla referencia la hoja antigua");
    }

    // ------------------------------------------------------------------
    // Pestañas de Datos y cajón
    // ------------------------------------------------------------------

    private static void tabsAndDrawer() throws IOException {
        String es = Fs.read("res/values/strings_pager.xml");
        String en = Fs.read("res/values-en/strings.xml");
        Check.ok(es.contains("<string name=\"tab_data_main\">Captura</string>")
                        && es.contains("<string name=\"tab_data_capture\">Resumen</string>"),
                "la 1.ª pestaña se llama Captura y la 3.ª Resumen (ES)");
        Check.ok(en.contains("<string name=\"tab_data_main\">Capture</string>")
                        && en.contains("<string name=\"tab_data_capture\">Summary</string>"),
                "la 1.ª pestaña se llama Capture y la 3.ª Summary (EN)");

        String drawer = Fs.read("res/layout/view_drawer.xml");
        Check.ok(drawer.contains("@string/tab_data_main")
                        && drawer.contains("@string/tab_data_capture"),
                "el cajón usa las mismas etiquetas de Datos que las pestañas");
        Check.ok(!drawer.contains("_desc")
                        && !drawer.contains("shell_drawer_home_desc"),
                "las entradas del cajón ya no llevan descripción");

        String chip = Fs.read("res/layout/chip_section.xml");
        Check.ok(chip.contains("checkedIconVisible=\"false\""),
                "los chips de navegación no dibujan la marca ✓");
    }

    // ------------------------------------------------------------------
    // Nivel de registro
    // ------------------------------------------------------------------

    private static void logLevel() throws IOException {
        String page = Fs.read(SRC + "/ui/DataSettingsPage.java");
        Check.ok(page.contains("R.string.dt_settings_log_field")
                        && page.contains("R.drawable.bg_input")
                        && page.contains("Dropdown.attach(level"),
                "el nivel de registro se ve y se comporta como un selector");
        Check.ok(page.contains("dt_settings_log_field, levelLabels[currentLevel]"),
                "el selector muestra el valor actual con su flecha ▾");

        Check.ok(Fs.read("res/values/strings_datos.xml")
                        .contains("name=\"dt_settings_log_field\"")
                        && Fs.read("res/values-en/strings_datos.xml")
                        .contains("name=\"dt_settings_log_field\""),
                "el texto «Nivel de registro: … ▾» existe en ES y EN");
    }
}

package com.dsh.albiontracker.tests;

/**
 * Ronda de ajustes de diseño: hoja «Nueva orden» ajustada al contenido,
 * diálogo de actualización rediseñado, recuadro de Inicio con icono y dos
 * líneas, desplegables medidos y «cambiar ciudad» como selector.
 *
 * <p>Como el resto de pantallas, se comprueba el contrato del código y de los
 * layouts (la JVM no puede dibujar Android). La parte matemática del
 * desplegable se prueba de verdad en {@link DropdownFitTest}.</p>
 */
final class DesignRound2Test {

    private static final String SRC = "src/com/dsh/albiontracker";

    private DesignRound2Test() {
    }

    static void run() {
        Check.group("Ronda 2 de diseño");
        try {
            newOrderSheet();
            otherSheets();
            updateDialog();
            updateBanner();
            dropdown();
            citySelector();
        } catch (java.io.IOException error) {
            Check.ok(false, "no se pudieron leer los archivos de la ronda 2: "
                    + error.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // 1. Hojas ajustadas al contenido
    // ------------------------------------------------------------------

    private static void newOrderSheet() throws java.io.IOException {
        String sheet = Fs.read(SRC + "/ui/NewOrderSheet.java");
        String layout = Fs.read("res/layout/activity_new_order.xml");

        Check.ok(sheet.contains("behavior.setFitToContents(true)"),
                "Nueva orden se ajusta al contenido (fitToContents)");
        Check.ok(!sheet.contains("behavior.setFitToContents(false)"),
                "Nueva orden ya no se estira a pantalla completa");
        Check.ok(sheet.contains("behavior.setMaxHeight(maxSheetHeight())"),
                "Nueva orden tiene altura máxima si el contenido o el teclado la empujan");
        Check.ok(sheet.contains("private int maxSheetHeight()"),
                "la altura máxima se calcula sobre la pantalla real");
        Check.ok(sheet.contains("WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE"),
                "la hoja sigue reaccionando al teclado");

        int root = layout.indexOf("<LinearLayout");
        String head = layout.substring(root, Math.min(layout.length(), root + 260));
        Check.ok(head.contains("android:layout_height=\"wrap_content\""),
                "la raíz de la hoja mide lo que mide su contenido");
        Check.ok(layout.contains("android:fillViewport=\"false\""),
                "el formulario no se estira para rellenar la hoja");
        Check.ok(!layout.contains("android:layout_height=\"0dp\""),
                "no queda ningún panel de altura 0dp que estire la hoja");
    }

    private static void otherSheets() throws java.io.IOException {
        String edit = Fs.read(SRC + "/ui/EditOperationSheet.java");
        Check.ok(edit.contains("behavior.setFitToContents(true)"),
                "Editar operación también se ajusta al contenido");
        Check.ok(edit.contains("behavior.setMaxHeight(maxSheetHeight())"),
                "Editar operación tiene altura máxima con el teclado");
        Check.ok(edit.contains("LinearLayout.LayoutParams.WRAP_CONTENT));"),
                "el cuerpo de Editar operación envuelve su contenido");

        String orders = Fs.read(SRC + "/ui/pager/OrdersPage.java");
        String warehouse = Fs.read(SRC + "/ui/pager/WarehousePage.java");
        Check.ok(!orders.contains("setFitToContents(false)")
                        && !warehouse.contains("setFitToContents(false)"),
                "ninguna otra hoja fuerza el alto de pantalla completa");

        String[] sheets = {
                "res/layout/dialog_order.xml",
                "res/layout/dialog_order_receive.xml",
                "res/layout/dialog_cancel_confirm.xml",
                "res/layout/dialog_stock.xml",
                "res/layout/dialog_warehouse_listing.xml",
                "res/layout/dialog_warehouse_move.xml"
        };
        for (int i = 0; i < sheets.length; i++) {
            String text = Fs.read(sheets[i]);
            int scroll = text.indexOf("<ScrollView");
            Check.ok(scroll >= 0, sheets[i] + " es una hoja con scroll");
            if (scroll >= 0) {
                String head = text.substring(scroll,
                        Math.min(text.length(), scroll + 240));
                Check.ok(head.contains("android:layout_height=\"wrap_content\""),
                        sheets[i] + " ya mide su contenido y no deja hueco");
            }
        }
    }

    // ------------------------------------------------------------------
    // 2. Diálogo de actualización
    // ------------------------------------------------------------------

    private static void updateDialog() throws java.io.IOException {
        String prompt = Fs.read(SRC + "/ui/UpdatePrompt.java");
        Check.ok(prompt.contains("MaterialAlertDialogBuilder")
                        && prompt.contains("AlertDialog dialog"),
                "la actualización SIGUE siendo un diálogo, no una hoja inferior");
        Check.ok(!prompt.contains("BottomSheetDialog"),
                "el aviso no se convierte en hoja inferior");
        Check.ok(prompt.contains("R.string.upd_title")
                        && prompt.contains("R.string.upd_sub"),
                "título y subtítulo del diálogo");
        Check.ok(prompt.contains("R.string.upd_current")
                        && prompt.contains("R.string.upd_new")
                        && prompt.contains("pill("),
                "chips «Tienes X → Nueva Y»");
        Check.ok(prompt.contains("R.string.upd_changes")
                        && prompt.contains("MAX_NOTES")
                        && prompt.contains("oval(colorPrimary, 0, activity)"),
                "tarjeta «QUÉ CAMBIA» con viñetas de punto lila");
        Check.ok(prompt.contains("styledBullet(")
                        && prompt.contains("SpannableString")
                        && prompt.contains("StyleSpan"),
                "las notas con **negrita** se ven limpias, sin asteriscos");
        Check.ok(prompt.contains("private static final int MAX_NOTES = 5")
                        && prompt.contains("added < MAX_NOTES"),
                "las notas largas se recortan (máximo 5 líneas)");
        Check.ok(prompt.contains("R.drawable.ic_update_download")
                        && prompt.contains("R.color.m3_primary")
                        && prompt.contains("R.color.m3_on_primary"),
                "botón principal lila de la app con icono de descarga");
        Check.ok(!prompt.contains("R.color.purple")
                        && !prompt.contains("Color.WHITE"),
                "ya no se usa el violeta saturado del aviso anterior");
        Check.ok(prompt.contains("R.string.upd_later")
                        && prompt.contains("R.string.upd_github")
                        && prompt.contains("R.string.upd_note"),
                "«Ahora no», «Ver en GitHub ↗» y la nota al pie");
        Check.ok(prompt.contains("R.color.m3_on_surface_variant")
                        && prompt.contains("R.color.text_muted"),
                "las secundarias usan la paleta atenuada del proyecto");

        String es = Fs.read("res/values/strings_update.xml");
        String en = Fs.read("res/values-en/strings.xml");
        Check.ok(es.contains("name=\"upd_github\">Ver en GitHub ↗<")
                        && en.contains("name=\"upd_github\">View on GitHub ↗<"),
                "el enlace a GitHub lleva la flecha ↗ en ES y EN");
        Check.ok(Fs.read("res/drawable/ic_update_download.xml")
                        .contains("@color/m3_on_primary"),
                "el icono de descarga usa el color sobre primario");
    }

    // ------------------------------------------------------------------
    // 3. Recuadro de actualización en Inicio
    // ------------------------------------------------------------------

    private static void updateBanner() throws java.io.IOException {
        String layout = Fs.read("res/layout/activity_main.xml");
        int day = layout.indexOf("@+id/main_day_pill");
        int banner = layout.indexOf("@+id/main_update_banner");
        Check.ok(day >= 0 && banner > day,
                "el recuadro comparte la fila del contador de días");
        String block = layout.substring(banner, Math.min(layout.length(), banner + 3200));
        Check.ok(block.contains("android:orientation=\"horizontal\""),
                "el recuadro es una fila compacta");
        Check.ok(block.contains("android:text=\"↑\""),
                "el recuadro lleva el icono ↑");
        Check.ok(block.contains("@+id/main_update_title")
                        && block.contains("@string/main_update_title"),
                "primera línea «Actualización disponible»");
        Check.ok(block.contains("@+id/main_update_version"),
                "segunda línea con la versión");
        Check.ok(block.contains("android:text=\"›\""),
                "el recuadro lleva el chevron ›");
        Check.ok(block.contains("android:visibility=\"gone\""),
                "el recuadro nace oculto y solo aparece con actualización");

        String drawable = Fs.read("res/drawable/bg_update_banner.xml");
        Check.ok(drawable.contains("@color/m3_surface_container")
                        && !drawable.contains("@color/m3_primary_container"),
                "el fondo del recuadro es discreto, no el lila saturado anterior");

        String home = Fs.read(SRC + "/ui/pager/HomePage.java");
        Check.ok(home.contains("R.id.main_update_version")
                        && home.contains("R.string.main_update_version"),
                "Inicio rellena la versión en la segunda línea");
        Check.ok(home.contains("UpdatePrompt.showAvailable(host)"),
                "pulsar el recuadro sigue abriendo el diálogo");
        Check.ok(home.contains("banner.setVisibility(View.GONE)"),
                "sin actualización el recuadro se oculta");
    }

    // ------------------------------------------------------------------
    // 4. Desplegables medidos
    // ------------------------------------------------------------------

    private static void dropdown() throws java.io.IOException {
        String menu = Fs.read(SRC + "/ui/Dropdown.java");
        Check.ok(menu.contains("DropdownFit.plan("),
                "el desplegable mide el contenido y el hueco con DropdownFit");
        Check.ok(menu.contains("int[] rowHeights = new int[column.getChildCount()]")
                        && menu.contains("row.measure("),
                "mide el alto real de cada fila antes de abrir");
        Check.ok(menu.contains("MAX_HEIGHT_DP")
                        && menu.contains("scroller.setVerticalScrollBarEnabled(plan.scroll)"),
                "altura máxima con scroll cuando no cabe");
        Check.ok(menu.contains("findBottomSheet(anchor)"),
                "dentro de una hoja inferior se respeta el borde de la hoja");
        Check.ok(menu.contains("boundTop") && menu.contains("boundBottom"),
                "respeta los márgenes superior e inferior");

        String fit = Fs.read(SRC + "/ui/DropdownFit.java");
        Check.ok(fit.contains("dropUp = spaceAbove > spaceBelow"),
                "sin hueco, elige el lado con más espacio (empate: abajo)");
        Check.ok(fit.contains("snappedHeight(")
                        && fit.contains("filas completas"),
                "la altura se recorta a filas completas, nunca a medias");
    }

    // ------------------------------------------------------------------
    // 5. «Cambiar ciudad» como selector
    // ------------------------------------------------------------------

    private static void citySelector() throws java.io.IOException {
        String header = Fs.read("res/layout/item_warehouse_head.xml");
        Check.ok(header.contains("@+id/stock_filter")
                        && header.contains("@+id/stock_filter_value"),
                "el filtro de la izquierda se mantiene");
        Check.ok(header.contains("@+id/wh_change_city")
                        && header.contains("@string/ops_wh_change_city"),
                "la ciudad de referencia conserva su id y su descripción");
        int city = header.indexOf("@+id/wh_change_city");
        String block = header.substring(city, Math.min(header.length(), city + 1600));
        Check.ok(block.contains("@drawable/bg_input")
                        && block.contains("android:minHeight=\"44dp\""),
                "«Cambiar ciudad» se ve como un campo más (fondo, borde y alto)");
        Check.ok(block.contains("@+id/wh_city_value")
                        && block.contains("@string/chevron_down"),
                "muestra el valor actual de la ciudad y la flecha ▾");
        Check.ok(!header.contains("@color/gold"),
                "ya no es el texto dorado de antes");

        String page = Fs.read(SRC + "/ui/pager/WarehousePage.java");
        Check.ok(page.contains("R.id.wh_city_value")
                        && page.contains("cityValue.setText(shown)"),
                "la página pinta la ciudad de referencia en el selector");
        Check.ok(page.contains("showCityMenu(")
                        && page.contains("Dropdown.attachAndOpen(field, options"),
                "al pulsarlo abre el menú anclado de ciudad");
    }
}

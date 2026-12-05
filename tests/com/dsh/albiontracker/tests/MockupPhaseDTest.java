package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.data.ManualOperationEdit;
import com.dsh.albiontracker.data.Operation;

import java.io.IOException;

/**
 * Fase D de la maqueta aprobada (secciones E y F).
 *
 * <p>Comprueba el progreso determinado de la sincronización de precios, la
 * barra indeterminada de la captura, la edición en hoja inferior de compras y
 * ventas directas manuales y los métodos transaccionales del repositorio.</p>
 *
 * <p>La parte de SQLite no existe en la JVM de pruebas: las reglas de cantidad,
 * precio, coste y resta de stock se prueban con {@link ManualOperationEdit},
 * que es el objeto que usan la pantalla y el repositorio; la transacción y el
 * orden de las llamadas se revisan leyendo el fuente, igual que en las fases
 * anteriores.</p>
 */
final class MockupPhaseDTest {

    private static final String SRC = "src/com/dsh/albiontracker";
    private static final long NOW = 1_700_000_000_000L;

    private MockupPhaseDTest() {
    }

    static void run() throws IOException {
        Check.group("Maqueta fase D (edición de operaciones)");
        editableModel();
        editRules();

        Check.group("Maqueta fase D (repositorio transaccional)");
        purchaseUpdate();
        saleUpdate();

        Check.group("Maqueta fase D (pantalla y cableado)");
        screen();
        wiring();

        Check.group("Maqueta fase D (progreso)");
        syncProgress();
        captureProgress();

        Check.group("Maqueta fase D (textos)");
        texts();
    }

    // ------------------------------------------------------------------
    // Qué filas se pueden editar
    // ------------------------------------------------------------------

    private static void editableModel() {
        Operation purchase = Operation.fromTrade(7L, "T4_BAG", "Bolsa T4", "Thetford",
                "buy", "direct", "manual", 2, 500L, 3, NOW);
        Check.ok(purchase.canEdit(), "una compra directa manual se puede editar");
        Check.eq("la compra editable apunta a trades", Operation.TABLE_TRADE,
                purchase.refType);

        Operation captured = Operation.fromTrade(8L, "T4_BAG", "Bolsa T4", "Thetford",
                "buy", "direct", "capture", 2, 500L, 3, NOW);
        Check.ok(!captured.canEdit(), "una compra capturada no se edita");

        Operation order = Operation.fromTrade(9L, "T4_BAG", "Bolsa T4", "Thetford",
                "buy", "order", "manual", 2, 500L, 3, NOW);
        Check.ok(!order.canEdit(), "una orden de compra no se edita como compra directa");

        Operation sale = Operation.fromSale(10L, "T4_BAG", "Bolsa T4", "Thetford",
                2, 500L, 3, 800, "manual", NOW);
        Check.ok(sale.canEdit(), "una venta directa manual se puede editar");
        Check.eq("la venta editable apunta a sales", Operation.TABLE_SALE,
                sale.refType);

        Operation capturedSale = Operation.fromSale(11L, "T4_BAG", "Bolsa T4",
                "Thetford", 2, 500L, 3, 800, "capture", NOW);
        Check.ok(!capturedSale.canEdit(), "una venta capturada no se edita");

        // Una venta manual suelta de `trades` no pasó por el Almacén y su tabla
        // no coincide con updateManualSale: no debe ofrecer el lápiz.
        Operation tradeSale = Operation.fromTrade(12L, "T4_BAG", "Bolsa T4", "Thetford",
                "sell", "direct", "manual", 2, 500L, 3, NOW);
        Check.ok(!tradeSale.canEdit(), "una venta de trades no se edita como venta de sales");

        Operation sellOrder = Operation.fromSellOrder(13L, "T4_BAG", "Bolsa T4",
                "Thetford", 2, 3, 0, 500L, 0L, 0L, "open", "manual", NOW);
        Check.ok(!sellOrder.canEdit(), "una orden de venta no se edita desde Operaciones");
    }

    // ------------------------------------------------------------------
    // Validaciones y stock (modelo puro)
    // ------------------------------------------------------------------

    private static void editRules() {
        Check.ok(ManualOperationEdit.validQuantity(1), "1 unidad es una cantidad válida");
        Check.ok(!ManualOperationEdit.validQuantity(0), "0 unidades no es válido");
        Check.ok(!ManualOperationEdit.validQuantity(-1), "una cantidad negativa no es válida");
        Check.ok(ManualOperationEdit.validPrice(1L), "1 de plata es un precio válido");
        Check.ok(!ManualOperationEdit.validPrice(0L), "0 de plata no es un precio válido");
        Check.ok(!ManualOperationEdit.validPrice(-5L), "un precio negativo no es válido");

        Check.eqNum("el total es precio × cantidad", 1_500L,
                ManualOperationEdit.total(500L, 3));
        Check.eqNum("sin cantidad no hay total", 0L,
                ManualOperationEdit.total(500L, 0));
        Check.eqNum("el stock nuevo entra con el 2,5 % (500→513)", 513L,
                ManualOperationEdit.stockPriceWithTax(500L));
        Check.eqNum("el coste con impuesto coincide con la compra directa", 513L,
                com.dsh.albiontracker.data.ManualPurchase.of("T4_BAG", "Bolsa",
                        "Thetford", 1, 500L, 1, NOW).priceWithTax());

        Check.eqNum("restar la compra entera deja la fila a 0", 0,
                ManualOperationEdit.remainingAfterRemoving(3, 3));
        Check.eqNum("restar la compra de una fila mayor deja el resto", 1,
                ManualOperationEdit.remainingAfterRemoving(4, 3));
        Check.ok(falla(new Runnable() {
            @Override
            public void run() {
                // La compra ya se vendió: no quedan 3 unidades.
                ManualOperationEdit.remainingAfterRemoving(2, 3);
            }
        }), "restar más unidades de las que hay falla");
        try {
            ManualOperationEdit.remainingAfterRemoving(2, 3);
            Check.ok(false, "la resta imposible lanza excepción");
        } catch (IllegalArgumentException error) {
            Check.eq("el mensaje de stock insuficiente es claro",
                    ManualOperationEdit.INSUFFICIENT_STOCK, error.getMessage());
        }

        // Venta: el impuesto se deriva con el mismo tax_bp y el beneficio se
        // ajusta con el coste unitario implícito (2 × 1.000 al 8 % = 840).
        Check.eqNum("el beneficio de la venta se recalcula al subir el precio",
                1_760L, ManualOperationEdit.saleNetProfit(840L, 2, 1_000L,
                        1_500L, 2, 800));
        Check.eqNum("el beneficio se recalcula también al cambiar la cantidad",
                1_260L, ManualOperationEdit.saleNetProfit(840L, 2, 1_000L,
                        1_000L, 3, 800));
        Check.eqNum("sin tax_bp no se inventa el beneficio",
                840L, ManualOperationEdit.saleNetProfit(840L, 2, 1_000L,
                        1_500L, 2, -1));
        Check.eqNum("un tax_bp de 0 tampoco recalcula",
                840L, ManualOperationEdit.saleNetProfit(840L, 2, 1_000L,
                        1_500L, 2, 0));
    }

    // ------------------------------------------------------------------
    // updateManualPurchase
    // ------------------------------------------------------------------

    private static void purchaseUpdate() throws IOException {
        String facade = Fs.read(SRC + "/data/Repository.java");
        String trades = Fs.read(SRC + "/data/TradeRepository.java");

        Check.ok(facade.contains("public void updateManualPurchase("),
                "la fachada Repository expone updateManualPurchase");
        String method = between(trades, "public void updateManualPurchase(",
                "public void updateManualSale(");
        Check.ok(method.length() > 0, "se pudo aislar updateManualPurchase");
        Check.ok(method.contains("database.beginTransaction()"),
                "la edición de compra abre transacción");
        Check.ok(method.contains("database.endTransaction()"),
                "la transacción de compra se cierra en el finally");
        Check.ok(method.contains("database.setTransactionSuccessful()"),
                "la transacción de compra se confirma solo al final");

        Check.ok(method.contains("Operation.SOURCE_MANUAL.equals(source)"),
                "solo se editan filas manuales");
        Check.ok(method.contains("ManualPurchase.KIND_BUY.equals(kind)"),
                "solo se editan compras (kind=buy)");
        Check.ok(method.contains("ManualPurchase.MODE_DIRECT.equals(mode)"),
                "solo se editan compras directas (mode=direct)");
        Check.ok(method.contains("dedupe"),
                "una compra capturada (con dedupe) no se edita");

        int begin = method.indexOf("database.beginTransaction()");
        int subtract = method.indexOf("subtractFromStock(");
        int add = method.indexOf("addToStock(");
        Check.ok(begin >= 0 && subtract > begin,
                "la resta del stock viejo va dentro de la transacción");
        Check.ok(add > subtract,
                "primero se resta la contribución vieja y después se suma la nueva");
        Check.ok(method.contains("subtractFromStock(database, oldMarket, itemId, oldQuality,"),
                "la resta usa el mercado y la calidad antiguos");
        Check.ok(method.contains("oldPrice, ManualOperationEdit.stockPriceWithTax(oldPrice),"),
                "la resta usa el coste antiguo con su 2,5 %");
        Check.ok(method.indexOf("oldQuantity);", subtract) > subtract,
                "la resta quita la cantidad antigua del trade");
        Check.ok(method.contains(
                        "addToStock(database, newCity, itemId, itemName, quality, quantity,"),
                "la suma nueva va a la ciudad de almacenamiento elegida");
        Check.ok(method.contains("unitPrice, ManualOperationEdit.stockPriceWithTax(unitPrice)"),
                "el stock nuevo entra con el precio nuevo y su 2,5 %");

        Check.ok(method.contains("values.put(\"market\", newMarket)"),
                "se actualiza el mercado del trade");
        Check.ok(method.contains("values.put(\"quality\", quality)"),
                "se actualiza la calidad del trade");
        Check.ok(method.contains("values.put(\"price\", unitPrice)"),
                "se actualiza el precio del trade");
        Check.ok(method.contains("values.put(\"quantity\", quantity)"),
                "se actualiza la cantidad del trade");
        Check.ok(method.contains("_id = ? AND source = 'manual'"),
                "el UPDATE también exige que la fila siga siendo manual");

        String subtractMethod = between(trades,
                "private static void subtractFromStock(",
                "/**\n     * Coloca una orden de compra");
        Check.ok(subtractMethod.length() > 0, "se pudo aislar subtractFromStock");
        Check.ok(subtractMethod.contains("ManualOperationEdit.INSUFFICIENT_STOCK"),
                "si no hay unidades suficientes se lanza el mensaje claro");
        Check.ok(subtractMethod.indexOf("ManualOperationEdit.INSUFFICIENT_STOCK")
                        < subtractMethod.indexOf("db.delete("),
                "la comprobación de stock ocurre antes de borrar la fila");
        Check.ok(subtractMethod.contains("base_price = ? AND price_with_tax = ?"),
                "la resta busca la firma de coste del almacén");
    }

    // ------------------------------------------------------------------
    // updateManualSale
    // ------------------------------------------------------------------

    private static void saleUpdate() throws IOException {
        String facade = Fs.read(SRC + "/data/Repository.java");
        String trades = Fs.read(SRC + "/data/TradeRepository.java");

        Check.ok(facade.contains("public void updateManualSale("),
                "la fachada Repository expone updateManualSale");
        String method = between(trades, "public void updateManualSale(",
                "private static void subtractFromStock(");
        Check.ok(method.length() > 0, "se pudo aislar updateManualSale");
        Check.ok(method.contains("database.beginTransaction()")
                        && method.contains("database.setTransactionSuccessful()")
                        && method.contains("database.endTransaction()"),
                "la edición de venta es transaccional");
        Check.ok(method.contains("Operation.SOURCE_MANUAL.equals(source)"),
                "solo se editan ventas manuales");
        Check.ok(method.contains("\"direct\".equals(kind)"),
                "solo se editan ventas directas");
        Check.ok(method.contains("values.put(\"market\", newMarket)")
                        && method.contains("values.put(\"quality\", quality)")
                        && method.contains("values.put(\"sale_price\", unitPrice)")
                        && method.contains("values.put(\"quantity\", quantity)"),
                "se actualizan mercado, calidad, precio y cantidad de la venta");
        Check.ok(!method.contains("values.put(\"tax_bp\""),
                "se conserva el mismo tax_bp de la fila");
        Check.ok(method.contains("taxBp > 0") && method.contains("net_profit"),
                "el impuesto guardado se lee para recalcular el beneficio");
        Check.ok(method.contains("ManualOperationEdit.saleNetProfit("),
                "el beneficio de la venta se recalcula con el coste implícito");
        Check.ok(!method.contains("addToStock(") && !method.contains("subtractFromStock(")
                        && !method.contains("Db.T_STOCK"),
                "editar una venta no toca el Almacén (las unidades ya salieron)");
        Check.ok(method.contains("_id = ? AND source = 'manual'"),
                "el UPDATE también exige que la venta siga siendo manual");
    }

    // ------------------------------------------------------------------
    // Pantalla de edición y lápiz en Operaciones
    // ------------------------------------------------------------------

    private static void screen() throws IOException {
        String operations = Fs.read(SRC + "/ui/pager/OperationsPage.java");
        Check.ok(operations.contains("operation.canEdit()"),
                "Operaciones dibuja el lápiz solo si canEdit()");
        Check.ok(operations.contains("ops_edit_desc"),
                "el lápiz lleva descripción accesible");
        Check.ok(operations.contains("EditOperationSheet.show(activity, operation.refType, operation.id"),
                "el lápiz abre la hoja EditOperationSheet");
        Check.ok(operations.contains("operation.refType") && operations.contains("operation.id"),
                "la hoja recibe el id y la tabla de la fila");
        Check.ok(operations.contains("\"✎\""),
                "el indicador es un lápiz discreto");

        String edit = Fs.read(SRC + "/ui/EditOperationSheet.java");
        Check.ok(edit.contains("\"✕\""), "la cabecera tiene ✕ para cerrar");
        Check.ok(edit.contains("R.string.edit_op_save"),
                "la cabecera tiene Guardar");
        Check.ok(edit.contains("R.string.edit_op_save_changes"),
                "el pie tiene Guardar cambios");
        Check.ok(edit.contains("Dropdown.attachAndOpen(anchorView, options, selected"),
                "mercado y ciudad se eligen con el menú anclado");
        Check.ok(edit.contains("R.string.edit_op_storage") && edit.contains("if (purchase)"),
                "la ciudad de almacenamiento solo sale en compras");
        Check.ok(edit.contains("ManualOperationEdit.validQuantity")
                        && edit.contains("ManualOperationEdit.validPrice"),
                "cantidad y precio se validan antes de guardar");
        Check.ok(edit.contains("ManualOperationEdit.total(")
                        && edit.contains("R.string.qty_units"),
                "el resumen en vivo enseña total y unidades que entran");

        Check.ok(edit.contains("DataThread.run("),
                "guardar llama al repositorio fuera del hilo principal");
        Check.ok(edit.contains("updateManualPurchase(")
                        && edit.contains("updateManualSale("),
                "la hoja usa los dos métodos del repositorio");
        Check.ok(edit.contains("R.string.ops_edit_ok")
                        && edit.contains("Ui.snackbar("),
                "el éxito se confirma con snackbar «Operación actualizada»");
        Check.ok(edit.contains("Ui.errorSnackbar("),
                "los errores se muestran en snackbar rojo sin cerrar");
        Check.ok(edit.contains("setSaving(false)"),
                "un error vuelve a habilitar el formulario");
        Check.ok(edit.contains("BottomSheetDialog")
                        && edit.contains("dialog.dismiss()")
                        && edit.contains("onSaved.run()"),
                "el éxito cierra la hoja y avisa a la lista");

        String manifest = Fs.read("AndroidManifest.xml");
        Check.ok(!manifest.contains("android:name=\".ui.EditOperationActivity\""),
                "EditOperationActivity ya no está registrada en el manifiesto");
        Check.ok(manifest.contains("android:windowSoftInputMode=\"adjustResize\""),
                "la pantalla anfitriona sigue ajustándose con el teclado");
    }

    private static void wiring() throws IOException {
        String operations = Fs.read(SRC + "/ui/pager/OperationsPage.java");
        Check.ok(!operations.contains("operation.canUndo() && operation.canEdit()"),
                "el lápiz no depende del deshacer (las ventas no se deshacen)");
        Check.ok(operations.indexOf("operation.canEdit()") > operations.indexOf("amountLabel"),
                "el lápiz va junto al importe de la fila");

        String repository = Fs.read(SRC + "/data/Repository.java");
        String trades = Fs.read(SRC + "/data/TradeRepository.java");
        Check.ok(repository.contains("public Operation operationForEdit("),
                "el repositorio sabe leer una operación concreta para editar");
        Check.ok(trades.contains("public Operation operationForEdit("),
                "TradeRepository implementa operationForEdit");
        String read = between(trades, "public Operation operationForEdit(",
                "private static void readTradeOperations");
        Check.ok(read.contains("FROM trades WHERE _id = ?")
                        && read.contains("FROM sales WHERE _id = ?"),
                "lee el trade y la venta por id");
    }

    // ------------------------------------------------------------------
    // Progreso de sincronización y captura
    // ------------------------------------------------------------------

    private static void syncProgress() throws IOException {
        String layout = Fs.read("res/layout/activity_market.xml");
        Check.ok(layout.contains("com.google.android.material.progressindicator."
                        + "LinearProgressIndicator"),
                "el panel de sincronización usa LinearProgressIndicator");
        Check.ok(layout.contains("@+id/market_sync_progress"),
                "la barra tiene id market_sync_progress");
        Check.ok(layout.contains("android:indeterminate=\"false\""),
                "la barra de precios es determinada");
        Check.ok(layout.contains("android:visibility=\"gone\""),
                "la barra de precios nace oculta");

        String page = Fs.read(SRC + "/ui/pager/MarketPage.java");
        Check.ok(page.contains("LinearProgressIndicator syncProgress"),
                "MarketPage guarda la barra de sincronización");
        Check.ok(page.contains("R.id.market_sync_progress"),
                "MarketPage engancha la barra por id");
        Check.ok(page.contains("syncProgress.setMax(100)")
                        && page.contains("syncProgress.setProgress(percent)"),
                "showProgress convierte done/total en 0..100 %");
        Check.ok(page.contains("syncProgress.setVisibility(View.VISIBLE)"),
                "la barra aparece durante la sincronización");
        Check.ok(page.contains("syncProgress.setVisibility(busy ? View.VISIBLE : View.GONE)"),
                "la barra se oculta al terminar o al no haber sincronización");
        Check.ok(page.contains("syncButton.setText(getString(R.string.mk_sync_stop_progress"),
                "se mantiene el texto «Actualizando… n/m»");
        Check.ok(page.contains("syncProgress = null"),
                "la vista se suelta al destruirse la página");
    }

    private static void captureProgress() throws IOException {
        String data = Fs.read(SRC + "/ui/DataMainPage.java");
        Check.ok(data.contains(
                        "import com.google.android.material.progressindicator."
                                + "LinearProgressIndicator;"),
                "la tarjeta de captura usa LinearProgressIndicator");
        Check.ok(data.contains("progress.setIndeterminate(true)"),
                "la barra de captura es indeterminada");
        Check.ok(data.contains("if (traffic)"),
                "la barra solo se pinta con la captura activa y tráfico");
        Check.ok(data.indexOf("if (traffic)") < data.indexOf("setIndeterminate(true)"),
                "el estado esperando no pinta barra");
        Check.ok(data.contains("R.string.dt_main_on_title")
                        && data.contains("R.string.dt_main_wait_title"),
                "se conservan los estados «Capturando datos» y «Esperando»");
    }

    // ------------------------------------------------------------------
    // Textos
    // ------------------------------------------------------------------

    private static void texts() throws IOException {
        String es = Fs.read("res/values/strings_operations.xml");
        String en = Fs.read("res/values-en/strings.xml");
        String[] keys = {
                "ops_edit_desc", "ops_edit_ok", "edit_op_title", "edit_op_close",
                "edit_op_save", "edit_op_save_changes", "edit_op_market",
                "edit_op_quantity", "edit_op_price", "edit_op_storage",
                "edit_op_total", "edit_op_warehouse", "edit_op_item_meta",
                "edit_op_loading", "edit_op_not_editable", "edit_op_err_quantity",
                "edit_op_err_price", "edit_op_err_market", "edit_op_err_stock"
        };
        for (int i = 0; i < keys.length; i++) {
            Check.ok(es.contains("name=\"" + keys[i] + "\""),
                    "el texto " + keys[i] + " existe en español");
            Check.ok(en.contains("name=\"" + keys[i] + "\""),
                    "el texto " + keys[i] + " existe en inglés");
        }
        Check.ok(es.contains("<string name=\"edit_op_title\">Editar operación</string>"),
                "la pantalla se titula «Editar operación»");
        Check.ok(es.contains("<string name=\"ops_edit_ok\">Operación actualizada</string>"),
                "el aviso de éxito dice «Operación actualizada»");
        Check.ok(es.contains("<string name=\"edit_op_warehouse\">Entra en el Almacén</string>"),
                "el resumen de compra dice «Entra en el Almacén»");
    }

    // ------------------------------------------------------------------
    // Utilidades
    // ------------------------------------------------------------------

    /** True si el bloque lanza una excepción de validación. */
    private static boolean falla(Runnable action) {
        try {
            action.run();
            return false;
        } catch (RuntimeException expected) {
            return true;
        }
    }

    /** Trozo de un fuente entre dos marcas (vacío si no están). */
    private static String between(String text, String from, String to) {
        int start = text.indexOf(from);
        if (start < 0) {
            return "";
        }
        int end = text.indexOf(to, start + from.length());
        return end < 0 ? text.substring(start) : text.substring(start, end);
    }
}

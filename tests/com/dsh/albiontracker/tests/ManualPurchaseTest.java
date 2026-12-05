package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.data.ManualPurchase;
import com.dsh.albiontracker.data.Tax;

import java.io.IOException;

/**
 * Compra directa desde «Nueva orden» (9.4.0).
 *
 * <p>El desplegable de impuesto elige el modo: «Orden de compra (2,5 %)» crea
 * una orden y «Compra directa (0 %)» registra una compra directa manual. En el
 * modo directo no puede quedar ni orden ni cargo: solo un trade con
 * {@code mode='direct'}, {@code source='manual'} y su calidad, más las
 * unidades en el Almacén.</p>
 *
 * <p>La escritura en SQLite no existe en la JVM de pruebas, así que la fila se
 * prueba con {@link ManualPurchase} (el objeto exacto que escribe el
 * repositorio) y la transacción se revisa leyendo el fuente, igual que en
 * {@link WarehouseTest} y {@link OrdersTest}.</p>
 */
final class ManualPurchaseTest {

    private static final String SRC = "src/com/dsh/albiontracker";

    /** Marca fija para que las comprobaciones sean deterministas. */
    private static final long NOW = 1_700_000_000_000L;

    private ManualPurchaseTest() {
    }

    static void run() throws IOException {
        Check.group("Compra directa (modelo)");
        model();
        totals();
        validations();

        Check.group("Compra directa (repositorio)");
        repository();

        Check.group("Compra directa (pantalla y textos)");
        screen();
        texts();
    }

    // ------------------------------------------------------------------
    // La fila de trades
    // ------------------------------------------------------------------

    private static void model() {
        ManualPurchase purchase = ManualPurchase.of("T4_BAG_INSIGHT", "Bolsa de visión",
                "Bridgewatch", 2, 500L, 3, NOW);
        Check.eq("la compra directa es una compra (kind=buy)", "buy", purchase.kind());
        Check.eq("la compra directa es de modalidad directa", "direct", purchase.mode());
        Check.eq("la compra directa nace como operación manual", "manual",
                purchase.source());
        Check.eq("conserva el objeto del catálogo", "T4_BAG_INSIGHT", purchase.itemId());
        Check.eq("conserva el nombre visible", "Bolsa de visión", purchase.itemName());
        Check.eq("conserva el mercado", "Bridgewatch", purchase.market());
        Check.eqNum("conserva la calidad", 2, purchase.quality());
        Check.eqNum("conserva el precio unitario", 500L, purchase.unitPrice());
        Check.eqNum("conserva la cantidad", 3, purchase.quantity());
        Check.eqNum("conserva la fecha de la operación", NOW, purchase.at());
        Check.eqNum("el coste del Almacén lleva el 2,5 % (500→513)", 513L,
                purchase.priceWithTax());

        ManualPurchase noName = ManualPurchase.of("T4_BAG", null, "Thetford", 1,
                10L, 1, 0L);
        Check.eq("sin nombre se usa el id del catálogo", "T4_BAG", noName.itemName());
        Check.ok(noName.at() > 0L, "una fecha 0 se resuelve como ahora");
    }

    // ------------------------------------------------------------------
    // Total sin impuesto
    // ------------------------------------------------------------------

    private static void totals() {
        ManualPurchase purchase = ManualPurchase.of("T4_BAG", "Bolsa", "Thetford", 1,
                500L, 3, NOW);
        Check.eqNum("la compra directa no lleva impuesto", 1_500L, purchase.total());
        Check.eqNum("el total directo es precio × cantidad", 500L * 3L, purchase.total());
        Check.eqNum("el modo directo vale 0 bp", 0, Tax.DIRECT_TAX_BP);
        Check.eqNum("la orden de compra vale 250 bp (2,5 %)", 250, Tax.ORDER_TAX_BP);
        Check.eqNum("sin impuesto el unitario no cambia", 500L,
                Tax.withTax(500L, Tax.DIRECT_TAX_BP));
        Check.eqNum("con orden el unitario sube al 2,5 %", 513L,
                Tax.withTax(500L, Tax.ORDER_TAX_BP));
        Check.eqNum("el total de la orden sí lleva impuesto", 1_539L,
                Tax.withTax(500L, Tax.ORDER_TAX_BP) * 3L);
        Check.eqNum("sin cantidad no hay importe", 0L,
                ManualPurchase.of("T4_BAG", "Bolsa", "Thetford", 1, 0L, 1, NOW).total());
    }

    // ------------------------------------------------------------------
    // Validaciones
    // ------------------------------------------------------------------

    private static void validations() {
        Check.ok(falla(new Runnable() {
            @Override
            public void run() {
                ManualPurchase.of(null, "Bolsa", "Thetford", 1, 500L, 1, NOW);
            }
        }), "sin objeto se rechaza la compra directa");
        Check.ok(falla(new Runnable() {
            @Override
            public void run() {
                ManualPurchase.of("T4_BAG", "Bolsa", "", 1, 500L, 1, NOW);
            }
        }), "sin mercado se rechaza la compra directa");
        Check.ok(falla(new Runnable() {
            @Override
            public void run() {
                ManualPurchase.of("T4_BAG", "Bolsa", "Thetford", 0, 500L, 1, NOW);
            }
        }), "la calidad 0 no es válida");
        Check.ok(falla(new Runnable() {
            @Override
            public void run() {
                ManualPurchase.of("T4_BAG", "Bolsa", "Thetford", 6, 500L, 1, NOW);
            }
        }), "la calidad 6 no es válida");
        Check.ok(falla(new Runnable() {
            @Override
            public void run() {
                ManualPurchase.of("T4_BAG", "Bolsa", "Thetford", 1, 500L, 0, NOW);
            }
        }), "0 unidades no es una compra");
        Check.ok(falla(new Runnable() {
            @Override
            public void run() {
                ManualPurchase.of("T4_BAG", "Bolsa", "Thetford", 1, -1L, 1, NOW);
            }
        }), "un precio negativo no es válido");
        Check.ok(falla(new Runnable() {
            @Override
            public void run() {
                ManualPurchase.of("T4_BAG", "Bolsa", "Thetford", 1, 500L, 1, -1L);
            }
        }), "una fecha negativa no es válida");
    }

    // ------------------------------------------------------------------
    // Persistencia: trade + almacén en una transacción, sin orden ni fees
    // ------------------------------------------------------------------

    private static void repository() {
        String trades;
        String facade;
        try {
            trades = Fs.read(SRC + "/data/TradeRepository.java");
            facade = Fs.read(SRC + "/data/Repository.java");
        } catch (IOException error) {
            Check.ok(false, "no se pudo leer el repositorio: " + error.getMessage());
            return;
        }
        Check.ok(trades.contains("public long recordManualPurchase("),
                "el repositorio registra compras directas");
        Check.ok(facade.contains("public long recordManualPurchase("),
                "la fachada Repository expone recordManualPurchase");

        String method = between(trades, "public long recordManualPurchase(",
                "public long placeBuyOrder(");
        Check.ok(method.length() > 0, "se pudo aislar recordManualPurchase");
        Check.ok(method.contains("database.beginTransaction()"),
                "la compra directa abre una transacción");
        Check.ok(method.indexOf("database.beginTransaction()")
                        < method.indexOf("insertOrThrow(\"trades\""),
                "la transacción se abre antes de insertar el trade");
        Check.ok(method.contains("addToStock(database, purchase.market(), purchase.itemId(),"),
                "la compra directa suma stock con la fusión existente");
        Check.ok(method.indexOf("addToStock(") < method.indexOf("setTransactionSuccessful"),
                "el stock entra en la misma transacción");
        Check.ok(method.contains("database.insertOrThrow(\"trades\", null, values)"),
                "la operación se guarda en trades");
        Check.ok(method.contains("values.put(\"kind\", purchase.kind())"),
                "el trade se marca como compra");
        Check.ok(method.contains("values.put(\"mode\", purchase.mode())"),
                "el trade se marca como directo");
        Check.ok(method.contains("values.put(\"source\", purchase.source())"),
                "el trade se marca como manual");
        Check.ok(method.contains("values.put(\"quality\", purchase.quality())"),
                "el trade guarda la calidad");
        Check.ok(method.contains("values.put(\"price\", purchase.unitPrice())"),
                "el trade guarda el precio unitario");
        Check.ok(method.contains("values.put(\"quantity\", purchase.quantity())"),
                "el trade guarda la cantidad");
        Check.ok(method.contains("values.put(\"at\", purchase.at())"),
                "el trade guarda la fecha");
        Check.ok(method.contains("values.putNull(\"dedupe\")"),
                "una compra manual no lleva clave de deduplicación");
        Check.ok(!method.contains("Db.T_ORDERS") && !method.contains("T_ORDERS"),
                "la compra directa no crea una orden");
        Check.ok(!method.contains("insertOrThrow(\"fees\"") && !method.contains("\"fees\""),
                "la compra directa no paga cargos");
        Check.ok(method.contains("database.setTransactionSuccessful()"),
                "la transacción se confirma al final");
        Check.ok(method.contains("database.endTransaction()"),
                "la transacción se cierra en el finally");

        // El modo orden sigue exactamente como estaba: orders + fees.
        String order = between(trades, "public long placeBuyOrder(",
                "public long modifyOrder(");
        Check.ok(order.contains("insertOrThrow(Db.T_ORDERS, null, values)"),
                "el modo orden sigue insertando en orders");
        Check.ok(order.contains("insertOrThrow(\"fees\", null, fee)"),
                "el modo orden sigue pagando la tasa de publicación");
    }

    // ------------------------------------------------------------------
    // Pantalla: impuesto decide el modo y el total
    // ------------------------------------------------------------------

    private static void screen() {
        String activity;
        try {
            activity = Fs.read(SRC + "/ui/NewOrderActivity.java");
        } catch (IOException error) {
            Check.ok(false, "no se pudo leer NewOrderActivity.java: " + error.getMessage());
            return;
        }

        String taxMenu = between(activity, "private void showTaxMenu(",
                "private void finishWithSnackbar(");
        Check.ok(taxMenu.contains("ChoiceSheet.show("),
                "el selector de impuesto es una hoja inferior");
        Check.ok(taxMenu.contains("R.string.new_order_tax_title")
                        && taxMenu.contains("R.string.tax_order_25_desc")
                        && taxMenu.contains("R.string.tax_direct_0_desc"),
                "la hoja de impuesto explica cada opción");
        Check.ok(!taxMenu.contains("EditText"),
                "la hoja de impuesto no lleva buscador");
        Check.ok(taxMenu.contains("taxBp = index == 1 ? Tax.DIRECT_TAX_BP : Tax.ORDER_TAX_BP"),
                "el selector de impuesto cambia el modo (directo 0 / orden 250)");
        Check.ok(activity.contains("getString(R.string.tax_order_25), getString(R.string.tax_direct_0)"),
                "el desplegable conserva las dos etiquetas de la 9.4.0");

        String total = between(activity, "private void updateTotal()",
                "private void selectStep(");
        Check.ok(total.contains("Tax.withTax(price, taxBp)"),
                "el total estimado usa el impuesto del modo elegido");
        Check.ok(total.contains("unit * quantity"),
                "el total es unitario × cantidad");

        String place = between(activity, "private void placeOrder()",
                "private void showMarketMenu(");
        Check.ok(place.contains("final boolean direct = taxBp == Tax.DIRECT_TAX_BP;"),
                "la pantalla decide el modo por taxBp");
        Check.ok(place.contains("repo.recordManualPurchase(itemId, name, market, quality,"),
                "la compra directa llama al repositorio nuevo");
        Check.ok(place.contains("repo.placeBuyOrder(order)"),
                "la orden de compra sigue llamando a placeBuyOrder");
        Check.ok(place.contains("R.string.ops_purchase_ok"),
                "la compra directa avisa con ops_purchase_ok");
        Check.ok(place.contains("R.string.new_order_ok"),
                "la orden avisa con new_order_ok");
        Check.ok(activity.contains("Ui.snackbar(root, messageRes, 0, null)"),
                "la confirmación de Nueva orden usa snackbar, no toast");
        Check.ok(!place.contains("addTrade("),
                "la compra directa no usa el alta de trade genérica");
        Check.ok(place.contains("DataThread.run(") && place.contains("runOnUiThread("),
                "la escritura va fuera del hilo de interfaz y el aviso al de interfaz");
    }

    // ------------------------------------------------------------------
    // Textos de la 9.4.0 en ES y EN
    // ------------------------------------------------------------------

    private static void texts() {
        String es;
        String ordersEs;
        String en;
        try {
            es = Fs.read("res/values/strings_operations.xml");
            ordersEs = Fs.read("res/values/strings_orders.xml");
            en = Fs.read("res/values-en/strings.xml");
        } catch (IOException error) {
            Check.ok(false, "no se pudieron leer los textos: " + error.getMessage());
            return;
        }
        Check.ok(es.contains("<string name=\"ops_purchase_ok\">Compra directa registrada</string>"),
                "la compra directa usa el aviso real en español");
        Check.ok(en.contains("<string name=\"ops_purchase_ok\">Direct purchase recorded</string>"),
                "la compra directa usa el aviso real en inglés");
        Check.ok(ordersEs.contains("<string name=\"new_order_ok\">Orden colocada</string>"),
                "la orden conserva su aviso en español");
        Check.ok(en.contains("<string name=\"new_order_ok\">Order placed</string>"),
                "la orden conserva su aviso en inglés");
    }

    // ------------------------------------------------------------------
    // Utilidades
    // ------------------------------------------------------------------

    /** True si el bloque lanza {@link IllegalArgumentException}. */
    private static boolean falla(Runnable block) {
        try {
            block.run();
            return false;
        } catch (IllegalArgumentException expected) {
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

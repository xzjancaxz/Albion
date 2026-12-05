package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.data.Operation;
import com.dsh.albiontracker.data.SellListing;
import com.dsh.albiontracker.data.Stock;

import java.io.IOException;

/**
 * Almacén de la 9.4.0: «Poner en venta» con su tasa, «Mover a ciudad», venta
 * directa y la salida del historial de ventas de la pantalla.
 *
 * <p>La creación de la orden de venta y la venta directa escriben en SQLite,
 * que la JVM de pruebas no tiene. Por eso la aritmética y las validaciones se
 * prueban sobre {@link SellListing}, que es exactamente el objeto que el
 * repositorio escribe, y el resto se comprueba leyendo el fuente: la fila de
 * {@code sell_orders}, el cargo de {@code fees}, el descuento con
 * {@code updateStock}, la transacción única y los textos de la pantalla.</p>
 */
final class WarehouseTest {

    private static final String SRC = "src/com/dsh/albiontracker";

    /** Marca de creación fija para que las comprobaciones sean deterministas. */
    private static final long NOW = 1_700_000_000_000L;

    /** Lote de referencia: 4 espadas q5 compradas a 700 (718 con impuesto). */
    private static final Stock STOCK = new Stock(7L, "Thetford", "T1_MAIN_SWORD",
            "Espada ancha del principiante", 5, 4, 700L, 718L, false);

    private WarehouseTest() {
    }

    static void run() throws IOException {
        Check.group("Almacén 9.4.0 (poner en venta)");
        listing();
        fees();
        validations();

        Check.group("Almacén 9.4.0 (mover y vender directa)");
        moveCity();
        directSale();

        Check.group("Almacén 9.4.0 (pantalla y textos)");
        screen();
        livePreview();
        repository();
        texts();
    }

    // ------------------------------------------------------------------
    // Fila de sell_orders
    // ------------------------------------------------------------------

    private static void listing() {
        SellListing listing = SellListing.of(STOCK, 2, 1_500L, false, NOW);
        Check.eq("la orden se publica en la ciudad del lote", "Thetford",
                listing.market());
        Check.eq("la orden conserva el objeto del lote",
                "T1_MAIN_SWORD", listing.itemId());
        Check.eq("la orden conserva el nombre del lote",
                "Espada ancha del principiante", listing.itemName());
        Check.eqNum("la orden conserva la calidad de la fila", 5, listing.quality());
        Check.eqNum("se publican las unidades pedidas", 2, listing.listed());
        Check.eqNum("el precio es el del formulario", 1_500L, listing.basePrice());
        Check.eqNum("el valor de la orden es unidades × precio", 3_000L,
                listing.orderValue());
        Check.eq("nace abierta", "open", listing.status());
        Check.eq("nace como operación manual", "manual", listing.source());
        Check.eq("una orden manual no tiene game_id", "", listing.gameId());
        Check.eqNum("una orden abierta no tiene fecha de cierre", 0L,
                listing.closedAt());
        Check.eqNum("la fecha de creación es la de la operación", NOW,
                listing.createdAt());
        Check.eqNum("el lote se queda con las unidades no publicadas", 2,
                listing.remainingUnits());

        SellListing whole = SellListing.of(STOCK, 4, 1_500L, false, NOW);
        Check.eqNum("publicar el lote entero deja el lote a 0 (se borra)", 0,
                whole.remainingUnits());

        SellListing premium = SellListing.of(STOCK, 2, 1_500L, true, NOW);
        Check.eqNum("con premium el impuesto de venta es 400 bp", 400,
                premium.taxBp());
        Check.eqNum("sin premium el impuesto de venta es 800 bp", 800,
                listing.taxBp());
        Check.eqNum("con premium la tasa de publicación no cambia", listing.feePaid(),
                premium.feePaid());

        // Coste unitario heredado del lote: es lo que guarda la app instalada
        // en cost_base_price / cost_price_with_tax.
        Check.eqNum("el coste base unitario sale del lote", 700L,
                listing.costBasePrice());
        Check.eqNum("el coste con impuesto unitario sale del lote", 718L,
                listing.costPriceWithTax());
    }

    // ------------------------------------------------------------------
    // Tasa de publicación (2,5 % redondeado hacia arriba)
    // ------------------------------------------------------------------

    private static void fees() {
        Check.eqNum("2,5 % de 2 × 1.500 = 75", 75L,
                SellListing.publicationFee(2, 1_500L));
        Check.eqNum("2,5 % de 1 × 2.400 = 60", 60L,
                SellListing.publicationFee(1, 2_400L));
        Check.eqNum("2,5 % de 2 × 1.200 = 60", 60L,
                SellListing.publicationFee(2, 1_200L));
        // 999 × 2,5 % = 24,975 → 25 (al sol más cercano, mitad hacia arriba).
        Check.eqNum("el redondeo es al sol más cercano", 25L,
                SellListing.publicationFee(3, 333L));
        // 50.088 × 2,5 % = 1.252,2 → 1.252, igual que la app instalada.
        Check.eqNum("los céntimos por debajo de medio sol no suben", 1_252L,
                SellListing.publicationFee(1, 50_088L));
        Check.eqNum("sin unidades no hay tasa", 0L,
                SellListing.publicationFee(0, 1_000L));
        Check.eqNum("sin precio no hay tasa", 0L,
                SellListing.publicationFee(2, 0L));
        Check.eqNum("el valor de la orden usa la cantidad", 3_000L,
                SellListing.orderValue(2, 1_500L));
        Check.eqNum("sin cantidad el valor es 0", 0L,
                SellListing.orderValue(0, 1_500L));
        Check.eqNum("el impuesto de venta con premium es 4 %", 400,
                SellListing.saleTaxBp(true));
        Check.eqNum("el impuesto de venta sin premium es 8 %", 800,
                SellListing.saleTaxBp(false));
    }

    // ------------------------------------------------------------------
    // Validaciones del diálogo
    // ------------------------------------------------------------------

    private static void validations() {
        Check.ok(!SellListing.validUnits(0, 4), "0 unidades no es válido");
        Check.ok(!SellListing.validUnits(5, 4), "más unidades que el lote no vale");
        Check.ok(SellListing.validUnits(1, 4), "1 unidad es válida");
        Check.ok(SellListing.validUnits(4, 4), "el lote entero es válido");
        Check.ok(!SellListing.validUnits(1, 0), "un lote vacío no admite unidades");
        Check.ok(!SellListing.validPrice(0L), "un precio de 0 no es válido");
        Check.ok(!SellListing.validPrice(-5L), "un precio negativo no es válido");
        Check.ok(SellListing.validPrice(1L), "1 sol de precio es válido");
        Check.eqNum("quedan las unidades no publicadas", 2,
                SellListing.remaining(4, 2));
        Check.eqNum("nunca quedan unidades negativas", 0,
                SellListing.remaining(4, 5));

        Check.ok(throwsBadUnits(), "publicar 0 unidades lanza error");
        Check.ok(throwsMoreUnits(), "publicar más unidades que el lote lanza error");
        Check.ok(throwsBadPrice(), "publicar con precio 0 lanza error");
        Check.ok(throwsNullStock(), "publicar sin lote lanza error");
    }

    private static boolean throwsBadUnits() {
        try {
            SellListing.of(STOCK, 0, 1_500L, false, NOW);
            return false;
        } catch (IllegalArgumentException expected) {
            return true;
        }
    }

    private static boolean throwsMoreUnits() {
        try {
            SellListing.of(STOCK, 5, 1_500L, false, NOW);
            return false;
        } catch (IllegalArgumentException expected) {
            return true;
        }
    }

    private static boolean throwsBadPrice() {
        try {
            SellListing.of(STOCK, 1, 0L, false, NOW);
            return false;
        } catch (IllegalArgumentException expected) {
            return true;
        }
    }

    private static boolean throwsNullStock() {
        try {
            SellListing.of(null, 1, 1_500L, false, NOW);
            return false;
        } catch (IllegalArgumentException expected) {
            return true;
        }
    }

    // ------------------------------------------------------------------
    // Mover a ciudad
    // ------------------------------------------------------------------

    private static void moveCity() {
        Stock moved = STOCK.withMarket("Caerleon");
        Check.eq("mover cambia el mercado del lote", "Caerleon", moved.market());
        Check.eqNum("mover conserva el id del lote", STOCK.id(), moved.id());
        Check.eqNum("mover conserva la cantidad", STOCK.quantity(), moved.quantity());
        Check.eqNum("mover conserva la calidad", STOCK.quality(), moved.quality());
        Check.eq("mover conserva el objeto", STOCK.itemId(), moved.itemId());
        Check.eqNum("mover conserva el coste base", STOCK.basePrice(),
                moved.basePrice());
        Check.eqNum("mover conserva el coste con impuesto", STOCK.priceWithTax(),
                moved.priceWithTax());

        boolean rejected = false;
        try {
            STOCK.withMarket("");
        } catch (IllegalArgumentException expected) {
            rejected = true;
        }
        Check.ok(rejected, "mover a una ciudad vacía se rechaza");
    }

    // ------------------------------------------------------------------
    // Venta directa
    // ------------------------------------------------------------------

    private static void directSale() {
        Operation sale = Operation.fromSale(11L, "T4_BAG", "Bolsa", "Thetford",
                4, 1_000L, 2, 800, "manual", NOW);
        Check.eq("la venta directa se pinta como venta", Operation.KIND_SALE, sale.kind);
        Check.eq("la venta directa nace de sales", Operation.TABLE_SALE, sale.refType);
        Check.eq("la venta directa conserva la calidad de la fila", 4, sale.quality);
        Check.eq("la venta directa es manual", "manual", sale.source);
        Check.ok(sale.isManual(), "una venta directa es manual por su origen");
        Check.ok(!sale.canUndo(),
                "la venta directa no se deshace desde Operaciones: el stock ya salió");
        Check.eqNum("la venta directa suma el bruto", 2_000L, sale.total);
        Check.eq("la venta directa se pinta como bruto", Operation.MONEY_EARNED,
                sale.amountKind);
        Check.eqNum("la venta directa desglosa el impuesto", 160L, sale.tax);

        String tradeSource;
        try {
            tradeSource = Fs.read(SRC + "/data/TradeRepository.java");
        } catch (IOException error) {
            Check.ok(false, "no se pudo leer TradeRepository.java: " + error.getMessage());
            return;
        }
        String sellStock = between(tradeSource, "public long sellStock(",
                "public long publishSellOrder(");
        Check.ok(sellStock.contains("database.insertOrThrow(Db.T_SALES, null, sale)"),
                "la venta directa guarda su fila en sales");
        Check.ok(!sellStock.contains("insertOrThrow(\"trades\""),
                "la venta directa no duplica la fila en trades");
        Check.ok(sellStock.contains("sale.put(\"kind\", \"direct\")"),
                "la venta directa guarda kind=direct");
        Check.ok(sellStock.contains("sale.put(\"source\", Operation.SOURCE_MANUAL)"),
                "la venta directa guarda source=manual");
        Check.ok(sellStock.contains("sale.put(\"quality\", s.quality())"),
                "la venta directa guarda la calidad del lote");
        Check.ok(sellStock.contains("sale.put(\"market\", city)"),
                "la venta directa guarda la ciudad");
        Check.ok(sellStock.contains("sale.put(\"tax_bp\", saleTaxBp)"),
                "la venta directa guarda el impuesto aplicado");
        Check.ok(sellStock.contains("Tax.unitProfit("),
                "la venta directa mantiene el cálculo de ganancia neta");
    }

    // ------------------------------------------------------------------
    // La pantalla ya no tiene historial de ventas
    // ------------------------------------------------------------------

    private static void screen() throws IOException {
        String page;
        String layout;
        String header;
        String dialog;
        String row;
        String listing;
        String move;
        String empty;
        try {
            page = Fs.read(SRC + "/ui/pager/WarehousePage.java");
            layout = Fs.read("res/layout/activity_warehouse.xml");
            header = Fs.read("res/layout/item_warehouse_head.xml");
            dialog = Fs.read("res/layout/dialog_stock.xml");
            row = Fs.read("res/layout/row_stock.xml");
            listing = Fs.read("res/layout/dialog_warehouse_listing.xml");
            move = Fs.read("res/layout/dialog_warehouse_move.xml");
            empty = Fs.read("res/layout/item_warehouse_empty.xml");
        } catch (IOException error) {
            Check.ok(false, "no se pudo leer la pantalla del Almacén: "
                    + error.getMessage());
            return;
        }

        Check.ok(page.contains("BottomSheetDialog(")
                        && Fs.read("app/build.gradle")
                                .contains("com.google.android.material:material:"),
                "las hojas inferiores usan BottomSheetDialog de Material 3");

        Check.ok(!page.contains("listSales"), "el Almacén ya no carga el historial de ventas");
        Check.ok(!page.contains("item_sale_row"), "el Almacén ya no infla filas de venta");
        Check.ok(!page.contains("sales_pager"), "el Almacén ya no pagina ventas");
        Check.ok(!page.contains("wh_period"), "el Almacén ya no tiene chips de periodo");
        Check.ok(!page.contains("SaleRow"), "el Almacén ya no tiene modelo de fila de venta");
        Check.ok(!layout.contains("wh_sales_card"),
                "el layout del Almacén ya no tiene la tarjeta del historial");
        Check.ok(!layout.contains("wh_sales_list"),
                "el layout del Almacén ya no tiene la lista de ventas");

        Check.ok(layout.contains("@string/ops_wh_link")
                        && page.contains("R.id.wh_ops_link"),
                "el Almacén muestra el enlace al historial de Operaciones");
        Check.ok(page.contains("AppShell.TAB_OPERATIONS"),
                "el enlace salta a la página Operaciones del pager");
        Check.ok(header.contains("@string/ops_wh_all_cities")
                        && page.contains("R.id.stock_filter_value"),
                "la cabecera tiene el filtro Todas las ciudades");
        Check.ok(header.contains("@string/ops_wh_change_city")
                        && page.contains("R.id.wh_change_city"),
                "la cabecera tiene el botón Cambiar ciudad");
        Check.ok(page.contains("ChoiceSheet.show(field, R.string.orders_filter_label"),
                "el filtro de ciudad abre una hoja inferior sin buscador");
        Check.ok(page.contains("showCityMenu(") && page.contains("ChoiceSheet.show("),
                "Cambiar ciudad usa la misma hoja inferior");
        Check.ok(!page.contains("Dropdown."),
                "el Almacén ya no usa desplegables");
        Check.ok(page.contains("Ui.snackbar(pageRoot, R.string.wh_sold"),
                "la venta directa confirma con snackbar");
        Check.ok(page.contains("Ui.snackbar(pageRoot, R.string.ops_wh_list_ok"),
                "poner en venta confirma con snackbar");
        Check.ok(page.contains("Ui.snackbar(pageRoot, R.string.ops_wh_moved"),
                "mover a ciudad confirma con snackbar");
        Check.ok(page.contains("ops_wh_summary"),
                "la cabecera tiene el resumen de objetos y coste");
        Check.ok(page.contains("ops_wh_list_fee")
                        && page.contains("SellListing.publicationFee")
                        && page.contains("R.string.ops_wh_list_receive")
                        && page.contains("SellListing.listingProceeds("),
                "la hoja de poner en venta enseña tasa y lo que se recibe, en vivo");
        Check.ok(page.contains("ops_wh_list_err_qty") && page.contains("ops_wh_list_err_price"),
                "el diálogo valida unidades y precio con sus textos");
        Check.ok(move.contains("@string/ops_wh_move_title")
                        && !move.contains("@+id/move_search")
                        && move.contains("@+id/move_list")
                        && move.contains("@+id/move_after")
                        && page.contains("R.string.ops_wh_moved"),
                "la hoja de mover tiene lista y resumen, sin buscador, con su aviso");
        Check.ok(page.contains("repo.listStock(null)")
                        && page.contains("updateMoveSelection(")
                        && page.contains("bg_city_dot_on"),
                "la lista de ciudades marca la elegida y enseña su stock");
        Check.ok(page.contains("R.string.ops_wh_move_support")
                        && page.contains("R.string.ops_wh_move_after_value")
                        && move.contains("@string/ops_wh_move_after"),
                "la hoja de mover usa los textos nuevos de apoyo y resumen");
        Check.ok(page.contains("!Repository.MARKET_BLACK.equals(")
                        && page.contains("Para almacenar/mover"),
                "la hoja de mover no ofrece el Mercado Negro (está en Caerleon)");
        Check.ok(page.contains("repo.publishSellOrder("),
                "poner en venta llama a publishSellOrder");
        Check.ok(page.contains("repo.updateStock(row.stock.withMarket(city))"),
                "mover a ciudad actualiza el mercado del stock");
        Check.ok(page.contains("SellListing.saleTaxBp(premium)"),
                "la venta directa usa el impuesto de venta de la cuenta");

        Check.ok(!dialog.contains("dialog_sale_type"),
                "el diálogo Vender ya no ofrece venta por orden");
        Check.ok(dialog.contains("@string/wh_confirm_sale")
                        && dialog.contains("@string/wh_price_label"),
                "el diálogo de venta conserva precio y confirmación");
        Check.ok(dialog.contains("@+id/dlg_sale_gross")
                        && dialog.contains("@+id/dlg_sale_tax")
                        && dialog.contains("@+id/dlg_sale_profit")
                        && page.contains("SellListing.saleTax(")
                        && page.contains("SellListing.netProfit("),
                "la hoja de vender desglosa bruto, impuesto y ganancia en vivo");
        Check.ok(dialog.contains("@+id/dlg_sale_qty_all")
                        && dialog.contains("@+id/dlg_sale_qty_minus")
                        && dialog.contains("@+id/dlg_sale_price_low")
                        && dialog.contains("@+id/dlg_sale_price_market"),
                "la hoja de vender tiene − / + y atajos de unidades y precio");
        Check.ok(dialog.contains("@+id/dialog_delete")
                        && dialog.indexOf("@+id/dialog_delete")
                                > dialog.indexOf("@+id/dialog_sell")
                        && page.contains("R.string.wh_delete_title")
                        && page.contains("confirmDelete("),
                "Eliminar queda al pie, separado de la venta y con su confirmación");
        Check.ok(page.contains("FormKit.markChips(")
                        && page.contains("SellListing.pricePercent(row.referencePrice, 95)")
                        && page.contains("SellListing.pricePercent(row.referencePrice, 105)"),
                "los chips de precio se calculan sobre el precio de mercado");
        Check.ok(empty.contains("@string/wh_empty_title")
                        && empty.contains("@string/wh_empty_action")
                        && page.contains("R.id.wh_empty_action")
                        && page.contains("NewOrderActivity.class"),
                "el Almacén vacío tiene icono, título, explicación y Registrar compra");
        Check.ok(row.contains("@+id/stock_sell") && row.contains("@+id/stock_list")
                        && row.contains("@+id/stock_move"),
                "cada fila de existencias tiene Vender, Poner en venta y Mover");
        Check.ok(row.contains("@string/ops_wh_sell")
                        && row.contains("@string/ops_wh_listing")
                        && row.contains("@string/ops_wh_move"),
                "las acciones de la fila usan los textos de la 9.4.0");
        Check.ok(page.contains("showSaleDialog(row)"),
                "tocar una fila abre la venta directa");
        Check.ok(listing.contains("@string/ops_wh_publish"),
                "el botón de publicar usa el texto de la maqueta");
        Check.ok(row.contains("@string/ops_wh_listing"),
                "la fila del Almacén conserva «Poner en venta»");
        Check.ok(page.contains("R.id.wh_stock_list") && page.contains("R.id.wh_ops_link"),
                "la pantalla monta la lista y el enlace del pie");
    }

    // ------------------------------------------------------------------
    // Resúmenes en vivo de las hojas de la maqueta
    // ------------------------------------------------------------------

    private static void livePreview() {
        // Venta directa: bruto, impuesto y ganancia neta.
        Check.eqNum("vender 4 × 718 deja un bruto de 2.872", 2_872L,
                SellListing.orderValue(4, 718L));
        Check.eqNum("el impuesto de venta de 4 × 718 al 8 % es 228", 228L,
                SellListing.saleTax(4, 718L, 800));
        Check.eqNum("el neto de 4 × 718 al 4 % es 2.756", 2_756L,
                SellListing.netTotal(4, 718L, 400));
        Check.eqNum("vender a coste pierde el impuesto", -228L,
                SellListing.netProfit(4, 718L, 800, 718L));
        Check.eqNum("vender a 1.000 con coste 718 gana 808", 808L,
                SellListing.netProfit(4, 1_000L, 800, 718L));

        // Poner en venta: tasa de publicación y lo que se recibe si se vende.
        // Ejemplo real de la maqueta: 32.390 → tasa 810 y recibes 31.580.
        Check.eqNum("la tasa de 1 × 32.390 es 810", 810L,
                SellListing.publicationFee(1, 32_390L));
        Check.eqNum("recibes 31.580 si se vende a 32.390", 31_580L,
                SellListing.listingProceeds(1, 32_390L));
        Check.eqNum("solo se recibe el bruto menos la tasa", 2_800L,
                SellListing.listingProceeds(4, 718L));

        // Atajos de precio de las hojas.
        Check.eqNum("−5 % de 32.390 = 30.771", 30_771L,
                SellListing.pricePercent(32_390L, 95));
        Check.eqNum("+5 % de 32.390 = 34.010", 34_010L,
                SellListing.pricePercent(32_390L, 105));

        // Los formularios no pueden cerrarse sin validar como antes.
        Check.ok(SellListing.validUnits(4, 4), "el lote entero se puede vender");
        Check.ok(!SellListing.validUnits(5, 4), "no se venden más unidades que el lote");
        Check.ok(SellListing.validPrice(1L), "un precio positivo vale para publicar");
    }

    // ------------------------------------------------------------------
    // Persistencia: una transacción para orden + cargo + descuento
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
        Check.ok(trades.contains("public long publishSellOrder("),
                "el repositorio publica órdenes de venta");
        Check.ok(facade.contains("public long publishSellOrder("),
                "la fachada Repository expone publishSellOrder");

        String method = between(trades, "public long publishSellOrder(",
                "public List<Sale> listSales(");
        Check.ok(method.contains("database.beginTransaction()"),
                "la publicación abre una transacción");
        Check.ok(method.indexOf("database.beginTransaction()")
                        < method.indexOf("insertOrThrow(\"sell_orders\""),
                "la transacción se abre antes de insertar la orden");
        Check.ok(method.contains("database.insertOrThrow(\"sell_orders\", null, order)"),
                "la orden se inserta en sell_orders");
        Check.ok(method.contains("order.put(\"listed\", listing.listed())"),
                "la orden guarda las unidades publicadas");
        Check.ok(method.contains("order.put(\"sold\", 0)"),
                "la orden nace con 0 vendidas");
        Check.ok(method.contains("order.put(\"base_price\", listing.basePrice())"),
                "la orden guarda el precio de venta");
        Check.ok(method.contains("order.put(\"tax_bp\", listing.taxBp())"),
                "la orden guarda el impuesto de venta de la cuenta");
        Check.ok(method.contains("order.put(\"fee_paid\", listing.feePaid())"),
                "la orden guarda la tasa pagada");
        Check.ok(method.contains("order.put(\"fee_lost\", 0L)"),
                "una orden nueva no pierde tasa");
        Check.ok(method.contains("order.put(\"cost_base_price\", listing.costBasePrice())")
                        && method.contains(
                                "order.put(\"cost_price_with_tax\", listing.costPriceWithTax())"),
                "la orden guarda el coste del lote");
        Check.ok(method.contains("order.put(\"status\", listing.status())")
                        && method.contains("order.put(\"game_id\", listing.gameId())")
                        && method.contains("order.put(\"source\", listing.source())"),
                "la orden guarda estado, game_id y origen");
        Check.ok(method.contains("insertOrThrow(\"fees\", null, fee)"),
                "la tasa de publicación entra en el libro de cargos");
        Check.ok(method.contains("fee.put(\"ref_type\", SellListing.REF_TYPE)")
                        && method.contains("fee.put(\"ref_id\", id)"),
                "el cargo apunta a la orden de venta");
        Check.ok(method.contains("fee.put(\"kind\", SellListing.KIND_PUBLICATION)"),
                "el cargo es de publicación");
        Check.ok(method.contains("fee.put(\"amount\", listing.feePaid())")
                        && method.contains("fee.put(\"order_value\", listing.orderValue())"),
                "el cargo guarda la tasa y el valor de la orden");
        Check.ok(method.contains("updateStock(stock.withQuantity(listing.remainingUnits()))"),
                "publicar descuenta el lote con updateStock");
        Check.ok(method.indexOf("updateStock(") < method.indexOf("setTransactionSuccessful"),
                "el descuento del lote entra en la misma transacción");
        Check.ok(method.contains("database.setTransactionSuccessful()"),
                "la transacción se confirma al final");
        Check.ok(method.contains("SellListing.of(stock, units, unitPrice"),
                "la fila se calcula con el mismo SellListing de la pantalla");
    }

    // ------------------------------------------------------------------
    // Textos de la 9.4.0 en ES y EN
    // ------------------------------------------------------------------

    private static void texts() {
        String es;
        String warehouseEs;
        String en;
        try {
            es = Fs.read("res/values/strings_operations.xml");
            warehouseEs = Fs.read("res/values/strings_warehouse.xml");
            en = Fs.read("res/values-en/strings.xml");
        } catch (IOException error) {
            Check.ok(false, "no se pudieron leer los textos: " + error.getMessage());
            return;
        }
        String[] keys = {
                "ops_wh_all_cities", "ops_wh_change_city", "ops_wh_city", "ops_wh_link",
                "ops_wh_list_err_price", "ops_wh_list_err_qty", "ops_wh_list_fee",
                "ops_wh_list_ok", "ops_wh_list_price", "ops_wh_list_qty",
                "ops_wh_list_title", "ops_wh_listing", "ops_wh_move",
                "ops_wh_move_title", "ops_wh_moved", "ops_wh_note", "ops_wh_row_sub",
                "ops_wh_sell", "ops_wh_summary", "ops_wh_publish",
                "ops_wh_list_receive", "ops_wh_move_support", "ops_wh_move_search",
                "ops_wh_move_after", "ops_wh_move_after_value", "wh_empty_title",
                "wh_empty_action", "wh_sale_support", "wh_sale_item_meta",
                "wh_sale_gross", "wh_sale_tax", "wh_sale_profit", "wh_sale_delete",
                "wh_list_support", "wh_list_item_meta"
        };
        for (int i = 0; i < keys.length; i++) {
            Check.ok(es.contains("name=\"" + keys[i] + "\"")
                            || warehouseEs.contains("name=\"" + keys[i] + "\""),
                    "el texto " + keys[i] + " existe en español");
            Check.ok(en.contains("name=\"" + keys[i] + "\""),
                    "el texto " + keys[i] + " existe en inglés");
        }
        Check.ok(es.contains("Tasa de publicación: %1$s"),
                "la tasa se enseña con su formato en español");
        Check.ok(en.contains("Listing fee: %1$s"),
                "la tasa se enseña con su formato en inglés");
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
}

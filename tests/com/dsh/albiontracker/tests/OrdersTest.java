package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.data.Operation;
import com.dsh.albiontracker.data.Operations;
import com.dsh.albiontracker.data.Order;
import com.dsh.albiontracker.data.OrderCycle;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Órdenes de la 9.4.0 (F4): tasas de publicación y modificación, ciclo de vida
 * (completar/cancelar), devolución al Almacén y los chips de la página.
 *
 * <p>La aritmética se prueba sobre {@link OrderCycle} y {@link Order}, que no
 * dependen de Android. Las transacciones reales (orden + cargo, modificación,
 * cancelación y devolución de stock) se comprueban leyendo el repositorio: la
 * JVM de pruebas no tiene SQLite, así que se verifica que la transacción abre,
 * inserta y acumula exactamente lo que pide la 9.4.0.</p>
 */
final class OrdersTest {

    private static final String SRC = "src/com/dsh/albiontracker";

    /** Marca de cierre fija para que las comprobaciones sean deterministas. */
    private static final long NOW = 1_700_000_000_000L;

    private OrdersTest() {
    }

    static void run() throws IOException {
        Check.group("Órdenes 9.4.0 (tasas y ciclo de vida)");
        fees();
        lifecycle();

        Check.group("Órdenes 9.4.0 (Operaciones)");
        operations();

        Check.group("Órdenes 9.4.0 (persistencia)");
        repository();

        Check.group("Órdenes 9.4.0 (pantalla y textos)");
        screen();
        liveSummary();
        texts();
    }

    // ------------------------------------------------------------------
    // Tasas y ciclo de vida
    // ------------------------------------------------------------------

    private static void fees() {
        // Ejemplo real de la 9.4.0: orden de compra 6 × 700 = 4.200 → 105.
        Check.eqNum("publicar 6 × 700 cobra 105", 105L, OrderCycle.fee(6, 700L));
        // Ejemplo real de modificación: 4 × 750 = 3.000 → 75.
        Check.eqNum("modificar a 4 × 750 cobra 75", 75L, OrderCycle.fee(4, 750L));
        Check.eqNum("2,5 % de 2 × 1.000 = 50", 50L, OrderCycle.fee(2, 1_000L));
        Check.eqNum("el valor de la orden es precio × cantidad", 4_200L,
                OrderCycle.total(6, 700L));
        Check.eqNum("el redondeo es al sol más cercano", 25L,
                OrderCycle.fee(3, 333L));
        Check.eqNum("sin unidades no hay tasa", 0L, OrderCycle.fee(0, 700L));

        // Porcentaje de la fila: 0 %, 50 % y 100 %.
        Check.eqNum("0 de 6 se pinta como 0 %", 0,
                OrderCycle.progressPercent(0, 6));
        Check.eqNum("3 de 6 se pinta como 50 %", 50,
                OrderCycle.progressPercent(3, 6));
        Check.eqNum("6 de 6 se pinta como 100 %", 100,
                OrderCycle.progressPercent(6, 6));
        Check.eqNum("sin objetivo no hay porcentaje", 0,
                OrderCycle.progressPercent(2, 0));
        Check.eqNum("el porcentaje nunca pasa de 100", 100,
                OrderCycle.progressPercent(9, 6));

        // fee_paid acumulado: publicación 105 + modificación 75 = 180.
        Check.eqNum("la modificación se acumula en fee_paid", 180L,
                OrderCycle.accumulatedFee(105L, 75L));
        Check.eqNum("un cargo acumulado no desborda a negativo",
                Long.MAX_VALUE, OrderCycle.accumulatedFee(Long.MAX_VALUE, 1L));
        Check.eqNum("cancelar pierde todo lo pagado", 180L,
                OrderCycle.lossOnCancel(180L));

        Check.ok(OrderCycle.validRequested(5, 2),
                "se puede pedir 5 con 2 recibidas");
        Check.ok(OrderCycle.validRequested(2, 2),
                "se puede pedir justo lo recibido");
        Check.ok(!OrderCycle.validRequested(1, 2),
                "no se puede pedir menos de lo recibido");
        Check.ok(!OrderCycle.validRequested(0, 0),
                "la cantidad pedida nunca es 0");

        Check.eqNum("cancelar una venta devuelve las no vendidas", 6,
                OrderCycle.unsoldUnits(10, 4));
        Check.eqNum("una venta completa no devuelve nada", 0,
                OrderCycle.unsoldUnits(2, 2));
        Check.eqNum("sin ventas devuelve todo lo publicado", 3,
                OrderCycle.unsoldUnits(3, 0));
        Check.ok(OrderCycle.isKnownStatus(OrderCycle.STATUS_OPEN)
                        && OrderCycle.isKnownStatus(OrderCycle.STATUS_FILLED)
                        && OrderCycle.isKnownStatus(OrderCycle.STATUS_CANCELLED),
                "los tres estados del ciclo están definidos");
    }

    private static void lifecycle() {
        Order order = new Order(7L, "Thetford", "T1_MAIN_SWORD", "Espada", 5,
                700L, 250, 718L, 6, 4, NOW);
        Check.ok(order.isOpen(), "una fila leída sin estado nace abierta");
        Check.eqNum("una orden empieza sin cargos", 0L, order.feePaid());

        try {
            order.withRequested(3);
            Check.ok(false, "pedir 3 con 4 recibidas debe fallar");
        } catch (IllegalArgumentException expected) {
            Check.ok(true, "pedir menos de lo recibido lanza una excepción");
        }
        Check.eqNum("pedir justo lo recibido sí se permite", 4,
                order.withRequested(4).requested());

        // Cancelar: se conserva la fila con fee_lost = fee_paid.
        Order paid = order.withLifecycle(OrderCycle.STATUS_OPEN, 105L, 0L, 0L);
        Check.eqNum("la orden guarda su cargo pagado", 105L, paid.feePaid());
        Order cancelled = paid.withLifecycle(OrderCycle.STATUS_CANCELLED,
                paid.feePaid(), OrderCycle.lossOnCancel(paid.feePaid()), NOW);
        Check.ok(cancelled.isCancelled(), "cancelar deja el estado cancelled");
        Check.eqNum("cancelar registra la pérdida en fee_lost", 105L,
                cancelled.feeLost());
        Check.eqNum("cancelar fija la fecha de cierre", NOW,
                cancelled.closedAt());
        Check.eqNum("cancelar no borra el cargo pagado", 105L,
                cancelled.feePaid());

        // Completar: estado filled y cierre, sin perder la tasa.
        Order filled = paid.withLifecycle(OrderCycle.STATUS_FILLED,
                paid.feePaid(), 0L, NOW);
        Check.ok(filled.isFilled(), "completar deja el estado filled");
        Check.eqNum("completar no pierde la tasa", 105L, filled.feePaid());
    }

    // ------------------------------------------------------------------
    // Operaciones
    // ------------------------------------------------------------------

    private static void operations() {
        // Orden cancelada: impuesto de la suma de fees y pérdida de la columna.
        Operation cancelled = Operation.fromOrder(9L, "T1_MAIN_SWORD", "Espada",
                "Thetford", 5, 700L, 6, 6, NOW, "manual", 105L, 105L, "cancelled");
        Check.eq("la orden cancelada conserva su estado", "cancelled",
                cancelled.status);
        Check.eqNum("la pérdida sale de orders.fee_lost", 105L, cancelled.lost);
        Check.eqNum("el impuesto sigue saliendo de la suma de fees", 105L,
                cancelled.tax);
        Check.eq("la orden cancelada se sigue pintando como gasto",
                Operation.MONEY_SPENT, cancelled.amountKind);

        // Sin estado explícito se deduce de las unidades (compatibilidad).
        Operation derived = Operation.fromOrder(10L, "T1_MAIN_SWORD", "Espada",
                "Thetford", 5, 700L, 6, 6, NOW, "manual", 105L, 0L, "");
        Check.eq("sin columna de estado se deduce filled", "filled",
                derived.status);

        List<Operation> rows = new ArrayList<Operation>();
        rows.add(cancelled);
        long[] metrics = Operations.metrics(rows, NOW - 1L, NOW + 1L);
        Check.eqNum("la pérdida entra en las métricas del día", 105L,
                metrics[Operations.METRIC_LOSSES]);
        Check.eqNum("el impuesto pagado entra en las métricas", 105L,
                metrics[Operations.METRIC_TAXES]);
    }

    // ------------------------------------------------------------------
    // Persistencia: una transacción por operación
    // ------------------------------------------------------------------

    private static void repository() throws IOException {
        String trades;
        String facade;
        try {
            trades = Fs.read(SRC + "/data/TradeRepository.java");
            facade = Fs.read(SRC + "/data/Repository.java");
        } catch (IOException error) {
            Check.ok(false, "no se pudo leer el repositorio: " + error.getMessage());
            return;
        }

        Check.ok(trades.contains("public long placeBuyOrder("),
                "el repositorio coloca órdenes de compra");
        Check.ok(facade.contains("public long placeBuyOrder("),
                "la fachada Repository expone placeBuyOrder");
        Check.ok(facade.contains("public long modifyOrder("),
                "la fachada Repository expone modifyOrder");
        Check.ok(facade.contains("public int cancelOrder("),
                "la fachada Repository expone cancelOrder");
        Check.ok(facade.contains("public int cancelSellOrder("),
                "la fachada Repository expone cancelSellOrder");
        Check.ok(facade.contains("public List<Operation> listOpenOrderOperations("),
                "la fachada lista las órdenes abiertas");
        Check.ok(facade.contains("public List<Operation> listSellOrderOperations("),
                "la fachada lista las órdenes de venta");

        // Crear: orden + cargo de publicación en una transacción.
        String place = between(trades, "public long placeBuyOrder(",
                "public long modifyOrder(");
        Check.ok(place.contains("database.beginTransaction()"),
                "colocar la orden abre una transacción");
        Check.ok(place.indexOf("database.beginTransaction()")
                        < place.indexOf("insertOrThrow(Db.T_ORDERS"),
                "la transacción se abre antes de insertar la orden");
        Check.ok(place.contains("values.put(\"status\", OrderCycle.STATUS_OPEN)"),
                "la orden nace abierta");
        Check.ok(place.contains("values.put(\"source\", Operation.SOURCE_MANUAL)"),
                "la orden nace manual");
        Check.ok(place.contains("values.put(\"game_id\", \"\")"),
                "una orden manual no tiene game_id");
        Check.ok(place.contains("values.put(\"fee_paid\", feeAmount)"),
                "la orden guarda la tasa pagada");
        Check.ok(place.contains("values.put(\"fee_lost\", 0L)"),
                "una orden nueva no pierde tasa");
        Check.ok(place.contains("values.put(\"closed_at\", 0L)")
                        && place.contains("values.put(\"expires_at\", 0L)"),
                "una orden nueva no tiene cierre ni caducidad");
        Check.ok(place.contains("OrderCycle.fee(o.requested(), o.basePrice())"),
                "la tasa es el 2,5 % del valor de la orden");
        Check.ok(place.contains("insertOrThrow(\"fees\", null, fee)"),
                "la publicación entra en el libro de cargos");
        Check.ok(place.contains("fee.put(\"kind\", OrderCycle.KIND_PUBLICATION)"),
                "el cargo es de publicación");
        Check.ok(place.contains("fee.put(\"order_value\", orderValue)"),
                "el cargo guarda el valor de la orden");
        Check.ok(place.contains("database.setTransactionSuccessful()"),
                "la transacción se confirma al final");

        // Modificar: cargo completo del valor nuevo y fee_paid acumulado.
        String modify = between(trades, "public long modifyOrder(",
                "public int cancelOrder(");
        Check.ok(modify.contains("database.beginTransaction()"),
                "modificar abre una transacción");
        Check.ok(modify.contains("OrderCycle.validRequested(newRequested, current.received())"),
                "modificar impide pedir menos de lo recibido");
        Check.ok(modify.contains("OrderCycle.fee(newRequested, newBasePrice)"),
                "la tasa de modificación es el 2,5 % del valor nuevo");
        Check.ok(modify.contains("OrderCycle.accumulatedFee(current.feePaid(),"),
                "la modificación se suma a fee_paid");
        Check.ok(modify.contains("charge.put(\"kind\", OrderCycle.KIND_MODIFICATION)"),
                "el cargo se marca como modificación");
        Check.ok(modify.contains("charge.put(\"order_value\", value)"),
                "el cargo de modificación guarda el valor nuevo");
        Check.ok(modify.contains("values.put(\"fee_paid\", paid)"),
                "la orden actualiza su fee_paid acumulado");
        Check.ok(modify.contains("values.put(\"requested\", newRequested)"),
                "la orden actualiza la cantidad pedida");
        Check.ok(modify.contains("database.setTransactionSuccessful()"),
                "la modificación se confirma al final");

        // Cancelar compra: estado, cierre y pérdida, sin borrar la fila.
        String cancel = between(trades, "public int cancelOrder(",
                "public int updateOrder(");
        Check.ok(cancel.contains("values.put(\"status\", OrderCycle.STATUS_CANCELLED)"),
                "cancelar deja la orden en cancelled");
        Check.ok(cancel.contains("values.put(\"closed_at\","),
                "cancelar fija la fecha de cierre");
        Check.ok(cancel.contains("OrderCycle.lossOnCancel(current.feePaid())"),
                "cancelar registra todo lo pagado como pérdida");
        Check.ok(!cancel.contains("database.delete"),
                "cancelar no borra la orden: sigue en Operaciones");
        Check.ok(cancel.contains("database.setTransactionSuccessful()"),
                "la cancelación se confirma en su transacción");

        // Completar una compra tampoco borra la fila.
        String receive = between(trades, "public void receive(",
                "public List<Stock> listStock(");
        Check.ok(receive.contains("OrderCycle.STATUS_FILLED"),
                "recibir todo deja la orden en filled");
        Check.ok(receive.contains("values.put(\"closed_at\","),
                "completar fija la fecha de cierre");
        Check.ok(!receive.contains("database.delete(Db.T_ORDERS"),
                "completar no borra la orden: Operaciones conserva el historial");

        // Cancelar venta: devuelve las unidades no vendidas con su coste.
        String sellCancel = between(trades, "public int cancelSellOrder(",
                "public List<Sale> listSales(");
        Check.ok(sellCancel.contains("OrderCycle.unsoldUnits(listed, sold)"),
                "la devolución usa las unidades no vendidas");
        Check.ok(sellCancel.contains("addToStock(database, market, itemId, itemName, quality,"),
                "las unidades vuelven al Almacén");
        Check.ok(sellCancel.contains("cost_base_price")
                        && sellCancel.contains("cost_price_with_tax"),
                "la devolución conserva el coste original del lote");
        Check.ok(sellCancel.contains("values.put(\"status\", OrderCycle.STATUS_CANCELLED)"),
                "la orden de venta queda cancelled");
        Check.ok(sellCancel.contains("values.put(\"fee_lost\","),
                "la orden de venta registra su pérdida");
        Check.ok(sellCancel.contains("database.beginTransaction()")
                        && sellCancel.contains("database.setTransactionSuccessful()"),
                "stock y estado se guardan en la misma transacción");

        // Operaciones lee estado y pérdida de las columnas.
        String read = between(trades, "private static void readOrderOperations(",
                "private static void readSellOrderOperations(");
        Check.ok(read.contains("COALESCE(o.fee_lost, 0)"),
                "Operaciones toma la pérdida de orders.fee_lost");
        Check.ok(read.contains("COALESCE(o.status, 'open')"),
                "Operaciones toma el estado de orders.status");
        Check.ok(read.contains("c.getString(12)"),
                "el estado llega a Operation.fromOrder");

        Check.ok(facade.contains("\"fee_paid\", \"fee_lost\", \"closed_at\""),
                "la proyección de órdenes incluye el ciclo de vida");
        Check.ok(facade.contains("\"status\", \"game_id\", \"fee_paid\", "
                        + "\"fee_lost\", \"closed_at\", \"expires_at\""),
                "la copia de seguridad incluye el ciclo de vida");
        Check.ok(facade.contains("OrderCycle.isKnownStatus(status)")
                        && facade.contains("o.put(\"feeLost\", c.getLong(15))"),
                "el respaldo guarda y restaura la pérdida de la orden");
        Check.ok(facade.contains("requested > received AND status = 'open'"),
                "la inversión de mercado solo cuenta órdenes abiertas");

        String home = Fs.read(SRC + "/ui/pager/HomePage.java");
        Check.ok(home.contains("order.isOpen()"),
                "Inicio no cuenta como abiertas las órdenes canceladas");
    }

    // ------------------------------------------------------------------
    // Pantalla y textos
    // ------------------------------------------------------------------

    private static void screen() throws IOException {
        String page;
        String layout;
        String row;
        String modify;
        String receive;
        try {
            page = Fs.read(SRC + "/ui/pager/OrdersPage.java");
            layout = Fs.read("res/layout/activity_orders.xml");
            row = Fs.read("res/layout/row_order.xml");
            modify = Fs.read("res/layout/dialog_order.xml");
            receive = Fs.read("res/layout/dialog_order_receive.xml");
        } catch (IOException error) {
            Check.ok(false, "no se pudo leer la pantalla de Órdenes: "
                    + error.getMessage());
            return;
        }

        Check.ok(layout.contains("@+id/orders_tab_buy")
                        && layout.contains("@+id/orders_tab_sell")
                        && layout.contains("@+id/orders_new"),
                "la cabecera tiene los chips Compras, Ventas y Nueva");
        Check.ok(layout.contains(
                        "com.google.android.material.button.MaterialButtonToggleGroup")
                        && layout.contains("@+id/orders_tabs_group"),
                "Compras/Ventas es un MaterialButtonToggleGroup");
        Check.ok(page.contains("MaterialButtonToggleGroup")
                        && page.contains("R.id.orders_tabs_group"),
                "la página enlaza el segmentado Compras/Ventas");
        Check.ok(page.contains("ChoiceSheet.show(field, R.string.orders_filter_label"),
                "el filtro de mercado abre una hoja inferior");
        Check.ok(!page.contains("Dropdown."),
                "el filtro de mercado ya no usa el desplegable");
        Check.ok(page.contains("Ui.snackbar(pageRoot, R.string.ord_cancelled"),
                "cancelar una compra confirma con snackbar");
        Check.ok(page.contains("Ui.snackbar(pageRoot, R.string.ord_offer_cancelled"),
                "cancelar una oferta confirma con snackbar");
        Check.ok(layout.contains("@+id/orders_note")
                        && layout.contains("@string/ord_note_buy"),
                "la página enseña el texto de ayuda del ciclo de vida");
        Check.ok(layout.contains("@+id/orders_empty_text"),
                "el estado vacío tiene texto propio por pestaña");
        Check.ok(page.contains("TAB_BUY") && page.contains("TAB_SELL"),
                "la página distingue las dos pestañas");
        Check.ok(page.contains("R.id.orders_tab_buy")
                        && page.contains("R.id.orders_tab_sell"),
                "los chips se enlazan con la página");
        Check.ok(page.contains("repo.listOpenOrderOperations(market)"),
                "Compras lista las órdenes de compra abiertas");
        Check.ok(page.contains("repo.listSellOrderOperations(market)"),
                "Ventas lista las órdenes de venta con sus estados");
        Check.ok(page.contains("R.string.ord_progress_filled")
                        && page.contains("R.string.ord_progress_sold"),
                "cada fila muestra «Llenadas x de y» o «Vendidas x de y»");
        Check.ok(page.contains("R.string.ord_status_open")
                        && page.contains("R.string.ord_status_filled")
                        && page.contains("R.string.ord_status_cancelled"),
                "cada fila muestra su estado");
        Check.ok(page.contains("repo.modifyOrder("),
                "modificar llama al ciclo de vida del repositorio");
        Check.ok(page.contains("repo.cancelOrder(")
                        && page.contains("R.string.ord_cancel_title"),
                "cancelar una compra pide confirmación y cierra la orden");
        Check.ok(page.contains("repo.cancelSellOrder(")
                        && page.contains("R.string.ord_cancel_offer"),
                "cancelar una venta devuelve las unidades al Almacén");
        Check.ok(page.contains("R.string.orders_err_below_received"),
                "la pantalla avisa de que no se puede pedir menos de lo recibido");
        Check.ok(page.contains("DataThread.run(")
                        && page.contains("runOnUiThread("),
                "la base de datos se lee fuera del hilo de interfaz");

        // Fila: nombre con qN, línea del objeto, importe con su tasa, progreso
        // con porcentaje y acciones (solo abiertas) o estado (cerradas).
        Check.ok(row.contains("@+id/order_quality") && page.contains("\"q\" +"),
                "la fila pone la etiqueta de calidad qN junto al nombre");
        Check.ok(page.contains("R.string.ord_meta")
                        && page.contains("R.string.ord_fee_label")
                        && page.contains("R.string.ord_listing_fee_label"),
                "la fila compone «id · calidad · ciudad · precio c/u» con su tasa");
        Check.ok(page.contains("R.string.ord_percent")
                        && page.contains("OrderCycle.progressPercent("),
                "la fila enseña el porcentaje de progreso");
        Check.ok(row.contains("@+id/order_receive")
                        && row.contains("@+id/order_modify")
                        && row.contains("@+id/order_cancel")
                        && row.contains("@+id/order_status"),
                "las acciones y el estado viven en la propia fila");
        Check.ok(page.contains("R.string.ord_receive_btn")
                        && page.contains("R.string.ord_cancel_offer"),
                "Recibir N y Cancelar oferta salen en las órdenes abiertas");
        Check.ok(page.contains("holder.status.setVisibility(open ? View.GONE : View.VISIBLE)"),
                "las órdenes cerradas enseñan su estado en vez de acciones");

        // Diálogo Modificar: título real, precio y cantidad, sin recibir.
        Check.ok(modify.contains("@+id/dlg_price")
                        && modify.contains("@+id/dlg_qty")
                        && modify.contains("@string/new_order_price")
                        && modify.contains("@string/ord_qty"),
                "el diálogo Modificar tiene precio y cantidad");
        Check.ok(!modify.contains("@+id/dlg_receive")
                        && !modify.contains("@+id/dlg_receive_btn"),
                "el diálogo Modificar ya no mezcla el campo de recibir");
        // Diálogo Recibir: título real, solo cantidad, con su máximo.
        Check.ok(receive.contains("@+id/dlg_receive_qty")
                        && receive.contains("@string/ord_qty"),
                "el diálogo Recibir solo pide la cantidad");
        Check.ok(modify.contains("@string/ord_modify_title")
                        && modify.contains("@+id/dlg_total_value")
                        && modify.contains("@+id/dlg_fee_value")
                        && modify.contains("@+id/dlg_save")
                        && modify.contains("@string/ord_save"),
                "el diálogo Modificar tiene icono, resumen en vivo y Guardar");
        Check.ok(modify.contains("@+id/dlg_price_low")
                        && modify.contains("@+id/dlg_price_current")
                        && modify.contains("@+id/dlg_price_high")
                        && modify.contains("@string/price_chip_low"),
                "el diálogo Modificar ofrece los atajos de precio −5 %, actual y +5 %");
        Check.ok(modify.contains("@+id/dlg_price_minus")
                        && modify.contains("@+id/dlg_price_plus")
                        && modify.contains("@+id/dlg_qty_minus")
                        && modify.contains("@+id/dlg_qty_plus"),
                "precio y cantidad se editan con − / + a los lados");
        Check.ok(receive.contains("@string/ord_receive_title")
                        && receive.contains("@+id/dlg_receive_units")
                        && receive.contains("@+id/dlg_receive_cost")
                        && receive.contains("@string/ord_receive_btn_plain")
                        && receive.contains("@+id/dlg_receive_all"),
                "el diálogo Recibir tiene resumen, atajo «todo» y botón real");
        Check.ok(page.contains("R.string.ord_receive_hint")
                        && page.contains("R.string.ord_receive_btn_plain")
                        && page.contains("R.string.ord_receive_btn,"),
                "el máximo y el «Recibir N» se calculan en la página");

        // Diálogo de confirmación destructiva.
        String cancelDialog;
        try {
            cancelDialog = Fs.read("res/layout/dialog_cancel_confirm.xml");
        } catch (IOException missing) {
            Check.ok(false, "no se pudo leer la confirmación: " + missing.getMessage());
            return;
        }
        Check.ok(cancelDialog.contains("@+id/dlg_cancel_icon")
                        && cancelDialog.contains("@+id/dlg_cancel_action")
                        && cancelDialog.contains("@+id/dlg_cancel_back")
                        && cancelDialog.contains("@string/ord_cancel_fee_lost"),
                "la confirmación tiene icono de aviso, Volver y la acción destructiva");
        Check.ok(page.contains("R.string.ord_cancel_message")
                        && page.contains("R.string.ord_cancel_sell_message")
                        && page.contains("R.string.ord_cancel_order_action")
                        && page.contains("OrderCycle.unsoldUnits(order.target, order.filled)"),
                "cancelar conserva el texto legal y resume unidades y tasa perdida");
        Check.ok(cancelDialog.contains("@string/ord_cancel_volver"),
                "el «Volver» va como texto y la acción destructiva aparte");

        // Estado vacío con acción «Nueva».
        Check.ok(layout.contains("@+id/orders_empty_action")
                        && layout.contains("@string/ord_empty_action")
                        && page.contains("R.id.orders_empty_action")
                        && page.contains("NewOrderActivity.class"),
                "Órdenes vacía ofrece la acción «Nueva»");

        // Resumen y campos en vivo.
        Check.ok(page.contains("FormKit.watch(") && page.contains("FormKit.stepper("),
                "los campos numéricos usan el vigilante y los botones − / +");
        Check.ok(page.contains("refreshModifySummary(")
                        && page.contains("OrderCycle.total(")
                        && page.contains("OrderCycle.fee("),
                "el resumen de modificar se recalcula con total y tasa");
        Check.ok(page.contains("OrderCycle.percentPrice(order.unitPrice, 95)")
                        && page.contains("OrderCycle.percentPrice(order.unitPrice, 105)"),
                "los atajos de precio se calculan sobre el precio actual");
        Check.ok(page.contains("refreshReceiveSummary(")
                        && page.contains("R.string.qty_units"),
                "el resumen de recibir se recalcula en vivo");
    }

    /**
     * Aritmética de los resúmenes en vivo: lo que pintan los diálogos con
     * {@link OrderCycle} (total, tasa, atajos de precio, devolución y pérdida).
     */
    private static void liveSummary() {
        Check.eqNum("el total en vivo de 6 × 718 = 4.308", 4_308L,
                OrderCycle.total(6, 718L));
        Check.eqNum("la tasa en vivo de 4.308 al 2,5 % = 108", 108L,
                OrderCycle.fee(6, 718L));

        // Atajos −5 % / actual / +5 % sobre 700, con redondeo al sol.
        Check.eqNum("−5 % de 700 = 665", 665L, OrderCycle.percentPrice(700L, 95));
        Check.eqNum("+5 % de 700 = 735", 735L, OrderCycle.percentPrice(700L, 105));
        Check.eqNum("−5 % de 1 se queda en 1", 1L, OrderCycle.percentPrice(1L, 95));
        Check.eqNum("sin precio no hay atajo", 0L, OrderCycle.percentPrice(0L, 95));

        // Recibir: máximo pendiente y coste unitario que enseña el resumen.
        Order order = new Order(7L, "Thetford", "T1_MAIN_SWORD", "Espada", 5,
                700L, 250, 718L, 6, 4, NOW);
        Check.eqNum("el coste unitario que enseña Recibir es el de la orden", 700L,
                order.basePrice());
        Check.eqNum("quedan 2 unidades pendientes de 6 con 4 recibidas", 2,
                order.requested() - order.received());
        Check.eqNum("recibir 2 completa la orden", 0,
                (order.requested() - order.received()) - 2);

        // Cancelar: unidades que vuelven al Almacén y tasa perdida.
        Check.eqNum("cancelar una oferta de 2 con 1 vendida devuelve 1 unidad", 1,
                OrderCycle.unsoldUnits(2, 1));
        Check.eqNum("cancelar pierde la tasa pagada", 105L,
                OrderCycle.lossOnCancel(105L));
    }

    private static void texts() throws IOException {
        String es;
        String en;
        try {
            es = Fs.read("res/values/strings_orders.xml");
            en = Fs.read("res/values-en/strings.xml");
        } catch (IOException error) {
            Check.ok(false, "no se pudieron leer los textos: " + error.getMessage());
            return;
        }
        Check.ok(es.contains("Al completarse o cancelarse, la orden pasa a "
                        + "Operaciones con su historial de impuestos."),
                "la nota de la orden tiene el texto exacto de la 9.4.0");
        Check.ok(en.contains("When completed or cancelled, the order moves to "
                        + "Operations with its fee history."),
                "la nota de la orden existe en inglés");
        String[] keys = {
                "ord_cancel", "ord_cancel_message", "ord_cancel_offer",
                "ord_cancel_sell_message", "ord_cancel_sell_title", "ord_cancel_title",
                "ord_cancelled", "ord_empty_buy", "ord_empty_sell", "ord_err_qty",
                "ord_fee_label", "ord_listing_fee_label", "ord_meta",
                "ord_modify", "ord_modify_price", "ord_modify_title", "ord_note_buy",
                "ord_note_sell", "ord_offer_cancelled", "ord_percent",
                "ord_progress_filled", "ord_progress_sold", "ord_qty",
                "ord_receive_btn", "ord_receive_btn_plain", "ord_receive_hint",
                "ord_receive_title", "ord_status_cancelled", "ord_status_filled",
                "ord_status_open", "ord_summary_buy", "ord_summary_sell",
                "unit_silver", "qty_units", "qty_chip_one", "qty_chip_three",
                "qty_chip_all", "price_chip_low", "price_chip_current",
                "price_chip_market", "price_chip_high", "ord_modify_support",
                "ord_total_label", "ord_modify_fee_label", "ord_save",
                "ord_receive_support", "ord_receive_enter_label",
                "ord_receive_cost_label", "ord_cancel_volver",
                "ord_cancel_order_action", "ord_cancel_units_kept",
                "ord_cancel_units_back", "ord_cancel_fee_lost", "ord_empty_action"
        };
        for (int i = 0; i < keys.length; i++) {
            Check.ok(es.contains("name=\"" + keys[i] + "\""),
                    "el texto " + keys[i] + " existe en español");
            Check.ok(en.contains("name=\"" + keys[i] + "\""),
                    "el texto " + keys[i] + " existe en inglés");
        }
        Check.ok(es.contains("Llenadas %1$d de %2$d")
                        && en.contains("Filled %1$d of %2$d"),
                "el progreso de compra mantiene su formato en ES y EN");
        Check.ok(es.contains("Vendidas %1$d de %2$d")
                        && en.contains("Sold %1$d of %2$d"),
                "el progreso de venta mantiene su formato en ES y EN");
        Check.ok(es.contains("Recibir %1$d") && en.contains("Receive %1$d"),
                "la etiqueta Recibir N es la de la 9.4.0");
        Check.ok(es.contains("Máximo %1$d") && en.contains("Max %1$d"),
                "el máximo de unidades usa el texto real");
        Check.ok(es.contains("%1$s · %2$s · %3$s · %4$s c/u")
                        && en.contains("%1$s · %2$s · %3$s · %4$s each"),
                "la línea del objeto es la de la 9.4.0");
        Check.ok(es.contains("Tasa %1$s") && en.contains("Fee %1$s"),
                "la tasa de la orden de venta tiene su texto real");
        Check.ok(es.contains("%1$d %%") && en.contains("%1$d %%"),
                "el porcentaje usa el formato real en ES y EN");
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

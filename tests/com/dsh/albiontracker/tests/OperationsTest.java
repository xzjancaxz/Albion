package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.data.Operation;
import com.dsh.albiontracker.data.Operations;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Página Operaciones (9.4.0): traducción de las tres fuentes, métricas del día,
 * filtros y una comprobación de que Trades ya no está en el pager.
 *
 * <p>La traducción y las sumas viven en {@link Operation} y {@link Operations},
 * que no dependen de Android, así que se prueban aquí sin base de datos ni
 * emulador. El cableado del pager se comprueba leyendo el fuente.</p>
 */
final class OperationsTest {

    private static final String SRC = "src/com/dsh/albiontracker";

    /** Día de prueba: [1.000.000, 2.000.000). */
    private static final long DAY_START = 1_000_000L;
    private static final long DAY_END = 2_000_000L;

    private OperationsTest() {
    }

    static void run() throws IOException {
        Check.group("Operaciones (modelo)");
        trades();
        orders();
        sellOrders();

        Check.group("Operaciones (métricas y filtros)");
        List<Operation> day = dayOperations();
        metrics(day);
        filters(day);
        sort();

        Check.group("Operaciones (pager y textos)");
        wiring();
    }

    // ------------------------------------------------------------------
    // Traducción de las tres fuentes
    // ------------------------------------------------------------------

    private static void trades() {
        Operation buy = Operation.fromTrade(7L, "T4_BAG", "Bolsa T4", "Thetford",
                "buy", "direct", "manual", 2, 500L, 3, 1_500L);
        Check.eq("un trade de compra directa es compra", Operation.KIND_PURCHASE, buy.kind);
        Check.eq("la compra conserva su tabla de origen", Operation.TABLE_TRADE, buy.refType);
        Check.eqNum("la compra suma precio × cantidad", 1_500L, buy.total);
        Check.eq("la compra se pinta como gasto", Operation.MONEY_SPENT, buy.amountKind);
        Check.eqNum("la compra no inventa impuestos", 0L, buy.tax);
        Check.ok(buy.isManual(), "una compra sin origen de captura es manual");
        Check.eqNum("la calidad 2 se conserva", 2L, buy.quality);

        Operation sale = Operation.fromTrade(8L, "T4_BAG", "Bolsa T4", "Thetford",
                "sell", "direct", "manual", 2, 36_963L, 2, 1_600_000L);
        Check.eq("un trade de venta directa es venta", Operation.KIND_SALE, sale.kind);
        Check.eqNum("la venta suma el bruto", 73_926L, sale.total);
        Check.eqNum("la venta desglosa el 8 % de impuesto", 5_914L, sale.tax);
        Check.eq("la venta se pinta como bruto", Operation.MONEY_EARNED, sale.amountKind);

        Operation orderBuy = Operation.fromTrade(9L, "T4_BAG", "Bolsa T4", "Thetford",
                "buy", "order", "capture", 1, 100L, 1, 1_700_000L);
        Check.eq("un trade con modo order y kind buy es orden de compra",
                Operation.KIND_BUY_ORDER, orderBuy.kind);
        Check.ok(!orderBuy.isManual(), "un trade capturado no se puede deshacer");
        Operation orderSell = Operation.fromTrade(10L, "T4_BAG", "Bolsa T4", "Thetford",
                "sell", "order", "capture", 1, 100L, 1, 1_700_000L);
        Check.eq("un trade con modo order y kind sell es orden de venta",
                Operation.KIND_SELL_ORDER, orderSell.kind);
        Check.ok(orderSell.isSellOrder(), "la orden de venta se reconoce como tal");

        Operation legacy = Operation.fromTrade(11L, null, null, "Thetford",
                "buy", "", "manual", 0, 10L, 2, 1_500L);
        Check.eqNum("una calidad 0 antigua se muestra como q1", 1L, legacy.quality);
        Check.eq("un trade sin item_id no deja el nombre nulo", "", legacy.itemName);
    }

    private static void orders() {
        Operation filled = Operation.fromOrder(1L, "T1_MAIN_SWORD", "Espada", "Thetford",
                5, 700L, 6, 6, 1_500_000L, "manual", 105L, 0L, "filled");
        Check.eq("una fila de orders es orden de compra", Operation.KIND_BUY_ORDER, filled.kind);
        Check.eq("la orden conserva su tabla", Operation.TABLE_ORDER, filled.refType);
        Check.eqNum("la orden suma precio × pedido", 4_200L, filled.total);
        Check.eqNum("las llenadas salen de received", 6L, filled.filled);
        Check.eqNum("el objetivo sale de requested", 6L, filled.target);
        Check.eqNum("el impuesto sale del libro de cargos", 105L, filled.tax);
        Check.eq("una orden llena queda en estado filled", "filled", filled.status);
        Check.eq("la orden se pinta como gasto", Operation.MONEY_SPENT, filled.amountKind);

        Operation partial = Operation.fromOrder(2L, "T1_MAIN_SWORD", "Espada", "Thetford",
                5, 1_000L, 5, 2, 1_600_000L, "manual", 0L, 40L, "open");
        Check.eqNum("una orden parcial enseña lo recibido", 2L, partial.filled);
        Check.eq("una orden parcial sigue abierta", "open", partial.status);
        Check.eqNum("la pérdida de la orden se conserva", 40L, partial.lost);
    }

    private static void sellOrders() {
        Operation listed = Operation.fromSellOrder(1L, "T1_MAIN_SWORD", "Espada", "Thetford",
                5, 2, 0, 1_500L, 135L, 0L, "open", "manual", 1_800_000L);
        Check.eq("una fila de sell_orders es orden de venta",
                Operation.KIND_SELL_ORDER, listed.kind);
        Check.eq("la orden de venta conserva su tabla",
                Operation.TABLE_SELL_ORDER, listed.refType);
        Check.eqNum("el importe es el valor puesto en venta", 3_000L, listed.amount);
        Check.eq("una orden viva se pinta «en venta»", Operation.MONEY_LISTED,
                listed.amountKind);
        Check.eqNum("la tasa de publicación va a impuestos", 135L, listed.tax);
        Check.eqNum("sin cancelar no hay pérdida", 0L, listed.lost);

        Operation cancelled = Operation.fromSellOrder(2L, "T1_MAIN_SWORD", "Espada", "Thetford",
                5, 2, 0, 1_500L, 135L, 135L, "cancelled", "manual", 1_900_000L);
        Check.eqNum("una orden cancelada enseña la pérdida", 135L, cancelled.amount);
        Check.eq("la orden cancelada se pinta como pérdida", Operation.MONEY_LOSS,
                cancelled.amountKind);
        Check.eqNum("la tasa ya perdida no se cuenta dos veces", 0L, cancelled.tax);
        Check.eqNum("la pérdida sale de fee_lost", 135L, cancelled.lost);
    }

    // ------------------------------------------------------------------
    // Métricas y filtros
    // ------------------------------------------------------------------

    /** Seis filas: cuatro de hoy, una de ayer y una futura que no debe sumar. */
    private static List<Operation> dayOperations() {
        List<Operation> operations = new ArrayList<Operation>();
        operations.add(Operation.fromTrade(1L, "T4_BAG", "Bolsa", "Thetford",
                "buy", "direct", "manual", 2, 500L, 3, 1_500_000L));
        operations.add(Operation.fromTrade(2L, "T4_BAG", "Bolsa", "Thetford",
                "sell", "direct", "manual", 2, 1_000L, 2, 1_600_000L));
        operations.add(Operation.fromOrder(3L, "T1_MAIN_SWORD", "Espada", "Thetford",
                5, 700L, 6, 6, 1_700_000L, "manual", 105L, 0L, "filled"));
        operations.add(Operation.fromSellOrder(4L, "T1_MAIN_SWORD", "Espada", "Thetford",
                5, 4, 1, 1_000L, 100L, 0L, "open", "manual", 1_800_000L));
        operations.add(Operation.fromSellOrder(5L, "T1_MAIN_SWORD", "Espada", "Thetford",
                5, 2, 0, 1_500L, 135L, 135L, "cancelled", "manual", 1_900_000L));
        operations.add(Operation.fromTrade(6L, "T4_BAG", "Bolsa", "Thetford",
                "buy", "direct", "manual", 2, 999L, 1, 500_000L));
        operations.add(Operation.fromTrade(7L, "T4_BAG", "Bolsa", "Thetford",
                "buy", "direct", "manual", 2, 100L, 1, 2_500_000L));
        return operations;
    }

    private static void metrics(List<Operation> operations) {
        long[] values = Operations.metrics(operations, DAY_START, DAY_END);
        // Gastado: compra directa 1.500 + orden de compra 4.200.
        Check.eqNum("gastado del día", 5_700L, values[Operations.METRIC_SPENT]);
        // Ingresos: venta directa 2.000 + una unidad vendida de la orden 1.000.
        Check.eqNum("ingresos del día", 3_000L, values[Operations.METRIC_EARNED]);
        // Impuestos: venta 160 + orden de compra 105 + orden de venta viva 100.
        Check.eqNum("impuestos del día", 365L, values[Operations.METRIC_TAXES]);
        Check.eqNum("pérdidas del día", 135L, values[Operations.METRIC_LOSSES]);

        long[] empty = Operations.metrics(operations, DAY_END, DAY_START);
        Check.eqNum("un día invertido no suma nada", 0L, empty[Operations.METRIC_SPENT]);
        Check.eqNum("sin ventana no hay pérdidas", 0L, empty[Operations.METRIC_LOSSES]);
        Check.eqNum("la fila futura no entra en el día",
                5_700L, Operations.metrics(operations, DAY_START, DAY_END)
                        [Operations.METRIC_SPENT]);
    }

    private static void filters(List<Operation> operations) {
        Check.eqNum("Todo no filtra nada", 7L,
                Operations.filter(operations, Operations.FILTER_ALL).size());
        Check.eqNum("Compras solo deja compras directas", 3L,
                Operations.filter(operations, Operations.FILTER_PURCHASES).size());
        Check.eqNum("Ventas solo deja ventas directas", 1L,
                Operations.filter(operations, Operations.FILTER_SALES).size());
        Check.eqNum("Órdenes de compra solo deja órdenes de compra", 1L,
                Operations.filter(operations, Operations.FILTER_BUY_ORDERS).size());
        Check.eqNum("Órdenes de venta solo deja órdenes de venta", 2L,
                Operations.filter(operations, Operations.FILTER_SELL_ORDERS).size());
        Check.eqNum("una lista nula se filtra a vacío", 0L,
                Operations.filter(null, Operations.FILTER_SALES).size());

        // Contadores de los chips sobre la misma lista cargada.
        Check.eqNum("el chip Todo cuenta 7", 7,
                Operations.count(operations, Operations.FILTER_ALL));
        Check.eqNum("el chip Compras cuenta 3", 3,
                Operations.count(operations, Operations.FILTER_PURCHASES));
        Check.eqNum("el chip Ventas cuenta 1", 1,
                Operations.count(operations, Operations.FILTER_SALES));
        Check.eqNum("el chip Órdenes de compra cuenta 1", 1,
                Operations.count(operations, Operations.FILTER_BUY_ORDERS));
        Check.eqNum("el chip Órdenes de venta cuenta 2", 2,
                Operations.count(operations, Operations.FILTER_SELL_ORDERS));
        Check.eqNum("una lista nula no se cuenta", 0,
                Operations.count(null, Operations.FILTER_ALL));
        List<Operation> withNull = new ArrayList<Operation>();
        withNull.add(operations.get(0));
        withNull.add(null);
        Check.eqNum("las filas nulas no inflan el contador", 1,
                Operations.count(withNull, Operations.FILTER_ALL));
    }

    private static void sort() {
        List<Operation> operations = dayOperations();
        Operations.sortNewestFirst(operations);
        Check.eqNum("la primera fila es la más reciente", 2_500_000L,
                operations.get(0).at);
        Check.eqNum("la última fila es la más antigua", 500_000L,
                operations.get(operations.size() - 1).at);
        Check.ok(Operations.isLossKind("cancellation"),
                "el motivo cancellation se reconoce como pérdida");
        Check.ok(!Operations.isLossKind("publication"),
                "publication no es una pérdida");
    }

    // ------------------------------------------------------------------
    // Cableado del pager y textos
    // ------------------------------------------------------------------

    private static void wiring() throws IOException {
        String pager = Fs.read(SRC + "/ui/pager/PagerActivity.java");
        Check.ok(pager.contains("PAGE_OPERATIONS"),
                "el pager define la página Operaciones");
        Check.ok(pager.contains("new OperationsPage()"),
                "el pager monta OperationsPage");
        Check.ok(!pager.contains("PAGE_DATA_TRADES"),
                "el pager ya no tiene la página Trades");
        Check.ok(!pager.contains("DataTradesPage"),
                "el pager ya no referencia DataTradesPage");
        Check.ok(pager.contains("R.string.tab_operations"),
                "los títulos del pager usan tab_operations");
        Check.ok(pager.contains(
                        "PAGE_WAREHOUSE, PAGE_OPERATIONS, PAGE_MARKET, PAGE_CATALOG"),
                "Operaciones queda entre Almacén y Mercado en los chips");

        String shell = Fs.read(SRC + "/ui/AppShell.java");
        Check.ok(shell.contains("TAB_OPERATIONS = 3"),
                "el cajón tiene la sección Operaciones en el índice correcto");
        Check.ok(shell.contains("TAB_DATA_MAIN = 8"),
                "las páginas de Datos se renumeraron sin Trades");
        Check.ok(!shell.contains("TAB_DATA_TRADES"),
                "el cajón ya no tiene la sección Trades");

        String settings = Fs.read(SRC + "/ui/DataSettingsPage.java");
        Check.ok(settings.contains("ops_settings_switch"),
                "Ajustes del cliente enseña el interruptor de operaciones");

        String es = Fs.read("res/values/strings_operations.xml");
        String en = Fs.read("res/values-en/strings.xml");
        Check.ok(es.contains("ops_empty") && en.contains("ops_empty"),
                "el estado vacío existe en ES y EN");
        Check.ok(es.contains("tab_operations") && en.contains("tab_operations"),
                "la pestaña Operaciones existe en ES y EN");

        // Chips con contador y acción en el estado vacío.
        String page = Fs.read(SRC + "/ui/pager/OperationsPage.java");
        Check.ok(page.contains("R.string.ops_filter_count")
                        && page.contains("Operations.count(period, value)"),
                "cada chip se pinta con su contador desde la lista cargada");
        Check.ok(page.contains("R.string.ops_empty_action")
                        && page.contains("NewOrderSheet.show("),
                "la página vacía ofrece la acción que abre la hoja de alta de orden");
        Check.ok(es.contains("ops_filter_count") && en.contains("ops_filter_count")
                        && es.contains("ops_empty_action") && en.contains("ops_empty_action"),
                "los textos nuevos de los chips y del vacío existen en ES y EN");
    }
}

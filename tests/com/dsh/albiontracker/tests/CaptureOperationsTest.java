package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.data.OrderCycle;
import com.dsh.albiontracker.data.mail.MailTrades;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Captura de operaciones del mercado (F5): enrutado de las cartas a las
 * órdenes, cancelación por caducidad, trade legado sin coincidencia y el
 * interruptor de Ajustes que lo gobierna.
 *
 * <p>La aplicación de una carta escribe en SQLite, que la JVM de pruebas no
 * tiene. Igual que {@code OrdersTest} y {@code WarehouseTest}, se comprueba la
 * lógica pura (clasificación de la carta y topes de unidades) y, sobre el
 * fuente, que cada carta acaba en la tabla y la columna que le tocan: recibidas
 * en {@code orders}, vendidas en {@code sell_orders}, cancelación con pérdida y
 * devolución de stock, y el trade legado con {@code dedupe} cuando no hay
 * coincidencia.</p>
 */
final class CaptureOperationsTest {

    private static final String SRC = "src/com/dsh/albiontracker";

    private CaptureOperationsTest() {
    }

    static void run() throws IOException {
        Check.group("Captura 9.4.0 (enrutado de cartas)");
        classification();
        capping();

        Check.group("Captura 9.4.0 (persistencia de operaciones)");
        persistence();

        Check.group("Captura 9.4.0 (interruptor de Ajustes)");
        settingsGate();
    }

    // ------------------------------------------------------------------
    // Clasificación por tipo de carta
    // ------------------------------------------------------------------

    private static void classification() {
        MailTrades.ParsedTrade buy = MailTrades.readMail(
                info(3001L, "3005", "MARKETPLACE_BUYORDER_FINISHED_SUMMARY"),
                "10|T7_ALCHEMY_RARE_ENT|11000100000|1100010000");
        Check.ok(buy != null, "compra completada: se clasifica");
        if (buy != null) {
            Check.ok(buy.isBuyOrderFinished(), "compra completada → orden de compra");
            Check.ok(!buy.isSellOrderFinished() && !buy.isBuyOrderExpired()
                    && !buy.isSellOrderExpired(), "compra completada: una sola ruta");
            Check.eq("compra completada: mailType", "MARKETPLACE_BUYORDER_FINISHED_SUMMARY",
                    buy.mailType);
            Check.ok(!buy.expired, "compra completada: no es caducidad");
        }

        MailTrades.ParsedTrade sell = MailTrades.readMail(
                info(3002L, "1002", "MARKETPLACE_SELLORDER_FINISHED_SUMMARY"),
                "4|T4_BAG|400000|100000");
        Check.ok(sell != null, "venta completada: se clasifica");
        if (sell != null) {
            Check.ok(sell.isSellOrderFinished(), "venta completada → orden de venta");
            Check.ok(!sell.isBuyOrderFinished(), "venta completada: no es compra");
            Check.ok(!sell.expired, "venta completada: no es caducidad");
        }

        MailTrades.ParsedTrade buyExpired = MailTrades.readMail(
                info(3003L, "3005", "MARKETPLACE_BUYORDER_EXPIRED_SUMMARY"),
                "23|100|65450000000|T5_ALCHEMY_RARE_PANTHER");
        Check.ok(buyExpired != null, "compra caducada: se clasifica");
        if (buyExpired != null) {
            Check.ok(buyExpired.isBuyOrderExpired(), "compra caducada → cancelar compra");
            Check.ok(buyExpired.expired, "compra caducada: marca de caducidad");
        }

        MailTrades.ParsedTrade sellExpired = MailTrades.readMail(
                info(3004L, "3005", "MARKETPLACE_SELLORDER_EXPIRED_SUMMARY"),
                "0|39|0|T7_JOURNAL_HUNTER_FULL");
        Check.ok(sellExpired != null, "venta caducada a 0 unidades: no se descarta");
        if (sellExpired != null) {
            Check.ok(sellExpired.isSellOrderExpired(), "venta caducada → cancelar venta");
            Check.eqNum("venta caducada a 0 unidades: cantidad", 0L, sellExpired.quantity);
        }

        MailTrades.ParsedTrade black = MailTrades.readMail(
                info(3005L, "5003", "BLACKMARKET_SELLORDER_EXPIRED_SUMMARY"),
                "6|53|4420680000|T6_OFF_HORN_KEEPER@1");
        Check.ok(black != null, "Mercado Negro caducado: se clasifica");
        if (black != null) {
            Check.ok(black.isSellOrderExpired(),
                    "Mercado Negro caducado → cancelar orden de venta");
        }

        Check.ok(MailTrades.readMail(info(3006L, "3005", "MARKETPLACE_SELLORDER_EXPIRED_SUMMARY"),
                "0|39|0|") == null, "una caducidad sin objeto no se inventa");
    }

    // ------------------------------------------------------------------
    // Topes de unidades
    // ------------------------------------------------------------------

    private static void capping() {
        // Compra: se suma lo recibido sin pasarse de lo pedido.
        Check.eqNum("recibidas 2 + 3 con 6 pedidas = 5", 5,
                OrderCycle.cappedReceived(6, 2, 3));
        Check.eqNum("recibidas 4 + 5 con 6 pedidas se queda en 6", 6,
                OrderCycle.cappedReceived(6, 4, 5));
        Check.eqNum("una carta de 0 no cambia lo recibido", 2,
                OrderCycle.cappedReceived(6, 2, 0));
        Check.eqNum("una orden ya llena sigue llena", 6,
                OrderCycle.cappedReceived(6, 6, 4));
        Check.eqNum("lo recibido nunca supera lo pedido", 10,
                OrderCycle.cappedReceived(10, 20, 5));

        // Venta: mismo tope sobre lo publicado.
        Check.eqNum("vendidas 4 + 7 con 10 publicadas se queda en 10", 10,
                OrderCycle.cappedSold(10, 4, 7));
        Check.eqNum("vendidas 4 + 2 con 10 publicadas = 6", 6,
                OrderCycle.cappedSold(10, 4, 2));
        Check.eqNum("sin ventas nuevas, lo vendido no cambia", 4,
                OrderCycle.cappedSold(10, 4, 0));
        Check.eqNum("lo vendido nunca supera lo publicado", 10,
                OrderCycle.cappedSold(10, 12, 3));
    }

    // ------------------------------------------------------------------
    // Persistencia: tablas y columnas de cada ruta
    // ------------------------------------------------------------------

    private static void persistence() throws IOException {
        String trades;
        String facade;
        try {
            trades = Fs.read(SRC + "/data/TradeRepository.java");
            facade = Fs.read(SRC + "/data/Repository.java");
        } catch (IOException error) {
            Check.ok(false, "no se pudo leer el repositorio: " + error.getMessage());
            return;
        }

        Check.ok(facade.contains("public boolean recordCapturedOperation("),
                "la fachada Repository expone recordCapturedOperation");
        Check.ok(trades.contains("public boolean recordCapturedOperation("),
                "TradeRepository implementa recordCapturedOperation");

        String record = between(trades, "public boolean recordCapturedOperation(",
                "public void clearTrades(");
        Check.ok(record.contains("database.beginTransaction()"),
                "una carta se aplica en una transacción");
        Check.ok(record.contains("routeCapturedOperation(database"),
                "la transacción delega en el enrutado por tipo");

        String route = between(trades, "private static boolean routeCapturedOperation(",
                "private static long insertCapturedTrade(");
        Check.ok(route.contains("trade.isBuyOrderFinished()"),
                "compra completada: ruta a orders");
        Check.ok(route.contains("trade.isSellOrderFinished()"),
                "venta completada: ruta a sell_orders");
        Check.ok(route.contains("trade.isBuyOrderExpired()"),
                "compra caducada: ruta de cancelación");
        Check.ok(route.contains("trade.isSellOrderExpired()"),
                "venta caducada: ruta de cancelación");
        Check.ok(route.contains("receiveCaptured(database, order, trade.quantity)"),
                "la compra suma unidades recibidas, no crea trade");
        Check.ok(route.contains("sellCaptured(database, row, trade.quantity)"),
                "la venta suma unidades vendidas, no crea trade");
        Check.ok(route.contains("cancelOrderLocked(database, order.id())"),
                "la caducidad de compra reutiliza la cancelación de la orden");
        Check.ok(route.contains("cancelSellOrderLocked(database, row.id)"),
                "la caducidad de venta reutiliza la cancelación con devolución");
        Check.ok(route.contains("insertCapturedTrade(database"),
                "sin coincidencia se guarda el trade legado");
        Check.ok(!route.contains("game_id"),
                "la captura no inventa game_id en la orden");
        Check.ok(!record.contains("insertOrThrow(\"sales\"")
                        && !record.contains("Db.T_SALES"),
                "la venta capturada no duplica filas en sales");

        // Compra: received con tope, cierre al completar.
        String receive = between(trades, "private static void receiveCaptured(",
                "private static void sellCaptured(");
        Check.ok(receive.contains("OrderCycle.cappedReceived("),
                "recibir suma con tope en lo pedido");
        Check.ok(receive.contains("values.put(\"received\", received)"),
                "el tope se escribe en orders.received");
        Check.ok(receive.contains("OrderCycle.STATUS_FILLED"),
                "completar la compra la deja filled");
        Check.ok(receive.contains("values.put(\"closed_at\","),
                "completar la compra fija closed_at");

        // Venta: sold con tope, cierre al vender todo, sin sales.
        String sell = between(trades, "private static void sellCaptured(",
                "public void clearTrades()");
        Check.ok(sell.contains("OrderCycle.cappedSold("),
                "vender suma con tope en lo publicado");
        Check.ok(sell.contains("values.put(\"sold\", sold)"),
                "el tope se escribe en sell_orders.sold");
        Check.ok(sell.contains("\"sell_orders\""),
                "la venta capturada actualiza sell_orders");
        Check.ok(sell.contains("OrderCycle.STATUS_FILLED"),
                "vender todo deja la orden filled");
        Check.ok(sell.contains("values.put(\"closed_at\","),
                "vender todo fija closed_at");
        Check.ok(!sell.contains("insertOrThrow(\"sales\"") && !sell.contains("Db.T_SALES"),
                "la venta capturada no crea una fila de sales");

        // Búsqueda de la orden abierta más antigua por objeto, mercado y precio.
        String findOrder = between(trades, "private static Order findOldestOpenOrder(",
                "private static SellOrderRow findOldestOpenSellOrder(");
        Check.ok(findOrder.contains("item_id = ? AND market = ?"),
                "la orden se busca por objeto y mercado");
        Check.ok(findOrder.contains("base_price = ?"),
                "la orden se busca por precio unitario");
        Check.ok(findOrder.contains("created_at ASC, _id ASC"),
                "se elige la orden abierta más antigua");
        Check.ok(findOrder.contains("COALESCE(status, '')"),
                "solo se miran órdenes abiertas");

        String findSell = between(trades, "private static SellOrderRow findOldestOpenSellOrder(",
                "private static void receiveCaptured(");
        Check.ok(findSell.contains("item_id = ? AND market = ?")
                        && findSell.contains("base_price = ?"),
                "la orden de venta se busca por objeto, mercado y precio");
        Check.ok(findSell.contains("\"sell_orders\""),
                "la búsqueda de venta consulta sell_orders");
        Check.ok(findSell.contains("created_at ASC, _id ASC"),
                "se elige la orden de venta abierta más antigua");

        // Caducidad de compra: cancelled + fee_lost.
        String cancelOrder = between(trades, "private static int cancelOrderLocked(",
                "public int updateOrder(");
        Check.ok(cancelOrder.contains("OrderCycle.STATUS_CANCELLED"),
                "la caducidad de compra deja la orden cancelled");
        Check.ok(cancelOrder.contains("values.put(\"closed_at\","),
                "la caducidad de compra fija closed_at");
        Check.ok(cancelOrder.contains("values.put(\"fee_lost\", "
                        + "OrderCycle.lossOnCancel(current.feePaid()))"),
                "la caducidad de compra registra fee_lost = fee_paid");
        Check.ok(!cancelOrder.contains("database.beginTransaction()"),
                "la cancelación interna no duplica la transacción");

        // Caducidad de venta: cancelled, pérdida y devolución de stock.
        String cancelSell = between(trades, "private static int cancelSellOrderLocked(",
                "public List<Sale> listSales(");
        Check.ok(cancelSell.contains("OrderCycle.unsoldUnits(listed, sold)"),
                "la caducidad de venta calcula listed - sold");
        Check.ok(cancelSell.contains("addToStock(database, market, itemId, itemName, quality,"),
                "las unidades no vendidas vuelven al Almacén");
        Check.ok(cancelSell.contains("costBase") && cancelSell.contains("costWithTax"),
                "la devolución conserva el coste original del lote");
        Check.ok(cancelSell.contains("OrderCycle.STATUS_CANCELLED"),
                "la caducidad de venta deja la orden cancelled");
        Check.ok(cancelSell.contains("values.put(\"fee_lost\","),
                "la caducidad de venta registra su pérdida");
        Check.ok(cancelSell.contains("OrderCycle.lossOnCancel(feePaid)"),
                "la pérdida es todo lo pagado");
        Check.ok(!cancelSell.contains("database.beginTransaction()"),
                "la cancelación interna no duplica la transacción");

        // Trade legado: misma inserción y clave de deduplicación.
        String legacy = between(trades, "private static long insertCapturedTrade(",
                "private static Order findOldestOpenOrder(");
        Check.ok(legacy.contains("values.put(\"dedupe\", dedupe)"),
                "el trade legado conserva su dedupe");
        Check.ok(legacy.contains("SQLiteDatabase.CONFLICT_IGNORE"),
                "la clave única evita duplicar la misma carta");
        Check.ok(legacy.contains("Operation.SOURCE_CAPTURE"),
                "el trade capturado se marca como origen capture");
        Check.ok(legacy.contains("values.put(\"mode\", \"direct\")"),
                "el trade capturado es una operación directa");
        Check.ok(legacy.contains("values.put(\"quality\", 1)"),
                "el trade capturado guarda su calidad");
    }

    // ------------------------------------------------------------------
    // Interruptor de Ajustes
    // ------------------------------------------------------------------

    private static void settingsGate() throws IOException {
        String capture;
        try {
            capture = Fs.read(SRC + "/data/CaptureService.java");
        } catch (IOException error) {
            Check.ok(false, "no se pudo leer CaptureService: " + error.getMessage());
            return;
        }
        String method = between(capture, "private void saveTradesLocked()",
                "/** Nombre del objeto para la lista");

        Check.ok(method.contains("Settings settings = new Settings(this);"),
                "la puerta lee los ajustes en una sola instancia");
        Check.eqNum("los ajustes se leen una vez por tanda", 1,
                count(method, "new Settings("));
        Check.ok(method.contains("boolean operations = settings.recordMarketOperations();"),
                "la puerta consulta «Registrar operaciones del mercado»");
        Check.ok(method.contains("boolean trades = settings.recordTrades();"),
                "la puerta consulta «Registrar trades»");
        Check.ok(method.contains("if (!operations && !trades)"),
                "con los dos interruptores apagados no se escribe nada");
        Check.ok(method.indexOf("if (!operations && !trades)")
                        < method.indexOf("Repository repo = repositoryLocked();"),
                "el descarte ocurre antes de abrir el repositorio");
        Check.ok(method.contains("if (operations) {"),
                "la ruta de operaciones está gobernada por su interruptor");
        Check.ok(method.indexOf("if (operations)")
                        < method.indexOf("repo.recordCapturedOperation("),
                "no se registra una operación fuera de la puerta");
        Check.ok(method.indexOf("repo.recordCapturedOperation(")
                        < method.indexOf("repo.addCapturedTrade("),
                "con operaciones activas manda el enrutado, no el trade legado");

        String legacyBranch = between(method, "} else if (card.quantity <= 0)",
                "confirmed++;");
        Check.ok(legacyBranch.contains("repo.addCapturedTrade("),
                "el trade legado es el camino alternativo");
        Check.ok(!legacyBranch.contains("repo.recordCapturedOperation("),
                "las operaciones no se cuelan en la rama legada");
        Check.eqNum("la cola se confirma solo en el punto de siempre", 2,
                count(method, "stream.confirmTrades("));
    }

    // ------------------------------------------------------------------
    // Utilidades
    // ------------------------------------------------------------------

    private static MailTrades.Info info(long mailId, String locationId, String type) {
        Map<Integer, Object> params = new LinkedHashMap<Integer, Object>();
        params.put(Integer.valueOf(3), new long[]{mailId});
        params.put(Integer.valueOf(7), new String[]{locationId});
        params.put(Integer.valueOf(11), new String[]{type});
        params.put(Integer.valueOf(12), new long[]{1700000000000L});
        return MailTrades.readInfos(params).get(Long.valueOf(mailId));
    }

    /** Texto entre dos marcas (sin incluirlas); si falta el final, hasta el final. */
    private static String between(String text, String start, String end) {
        int from = text.indexOf(start);
        if (from < 0) {
            return "";
        }
        from += start.length();
        int to = text.indexOf(end, from);
        return to < 0 ? text.substring(from) : text.substring(from, to);
    }

    private static int count(String text, String needle) {
        int total = 0;
        int index = text.indexOf(needle);
        while (index >= 0) {
            total++;
            index = text.indexOf(needle, index + needle.length());
        }
        return total;
    }
}

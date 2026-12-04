package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.data.mail.MailTrades;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Interpretación de las cartas del mercado.
 *
 * <p>Los cinco formatos están copiados de lo que manda el juego (los documenta
 * el cliente libre AFM Data Client): sin esta prueba, un cambio de formato
 * dejaría la pestaña Trades vacía sin que saltara nada.</p>
 *
 * <p>La plata en los paquetes va en escala 1/10000, como en {@code Tax}.</p>
 */
final class MailTradesTest {

    private MailTradesTest() {
    }

    static void run() {
        Check.group("Cartas del mercado (trades)");

        sellOrderFinished();
        buyOrderFinished();
        finishedPriceCoherence();
        buyOrderExpired();
        sellOrderExpired();
        blackMarketExpired();
        rejectsGarbage();
        readsInfos();
        marketNames();
        dateForms();
        dedupeKey();
    }

    // Completadas -----------------------------------------------------

    private static void sellOrderFinished() {
        // "1|T5_2H_SHAPESHIFTER_SET3@1|1549840000|1549840000"
        MailTrades.Info info = info(1001L, "3005", "MARKETPLACE_SELLORDER_FINISHED_SUMMARY");
        MailTrades.ParsedTrade trade = MailTrades.readMail(info,
                "1|T5_2H_SHAPESHIFTER_SET3@1|1549840000|1549840000");
        Check.ok(trade != null, "venta completada: se interpreta");
        if (trade == null) {
            return;
        }
        Check.eq("venta completada: objeto", "T5_2H_SHAPESHIFTER_SET3@1", trade.itemId);
        Check.eqNum("venta completada: unidades", 1L, trade.quantity);
        Check.eqNum("venta completada: precio unitario", 154984L, trade.unitPrice);
        Check.eq("venta completada: tipo", "sell", trade.kind);
        Check.eq("venta completada: mercado", "Caerleon", trade.market);
        Check.eq("venta completada: tipo de carta",
                "MARKETPLACE_SELLORDER_FINISHED_SUMMARY", trade.mailType);
        Check.ok(!trade.expired && trade.isSellOrderFinished(),
                "venta completada: se enruta a la orden de venta");
    }

    private static void buyOrderFinished() {
        // "10|T7_ALCHEMY_RARE_ENT|11000100000|1100010000"
        MailTrades.Info info = info(1002L, "3005", "MARKETPLACE_BUYORDER_FINISHED_SUMMARY");
        MailTrades.ParsedTrade trade = MailTrades.readMail(info,
                "10|T7_ALCHEMY_RARE_ENT|11000100000|1100010000");
        Check.ok(trade != null, "compra completada: se interpreta");
        if (trade == null) {
            return;
        }
        Check.eqNum("compra completada: unidades", 10L, trade.quantity);
        Check.eqNum("compra completada: precio unitario", 110001L, trade.unitPrice);
        Check.eq("compra completada: tipo", "buy", trade.kind);
        Check.eq("compra completada: tipo de carta",
                "MARKETPLACE_BUYORDER_FINISHED_SUMMARY", trade.mailType);
        Check.ok(!trade.expired && trade.isBuyOrderFinished(),
                "compra completada: se enruta a la orden de compra");
    }

    /**
     * Cuadre de precios de las cartas FINISHED (F5).
     *
     * <p>El total (campo 2) y el precio unitario (campo 3) los calcula el juego
     * por separado. Si el desvío supera un sol por unidad, manda el total; si
     * el campo 3 viene vacío o a 0, también. Un desvío de un sol por unidad es
     * redondeo normal y se respeta.</p>
     */
    private static void finishedPriceCoherence() {
        MailTrades.Info buy = info(2001L, "3005",
                "MARKETPLACE_BUYORDER_FINISHED_SUMMARY");

        // Coherente: 10 × 110.001 = 1.100.010 exacto. Se conserva el unitario.
        MailTrades.ParsedTrade coherent = MailTrades.readMail(buy,
                "10|T7_ALCHEMY_RARE_ENT|11000100000|1100010000");
        Check.ok(coherent != null, "cuadre: carta coherente se interpreta");
        if (coherent != null) {
            Check.eqNum("cuadre: el unitario coherente no se toca", 110001L,
                    coherent.unitPrice);
        }

        // Incoherente: el campo 3 dice 100.000 y el total implica 110.001.
        // |100.000 × 10 − 1.100.010| = 100.010 > 10 → manda el total.
        MailTrades.ParsedTrade wrong = MailTrades.readMail(buy,
                "10|T7_ALCHEMY_RARE_ENT|11000100000|1000000000");
        Check.ok(wrong != null, "cuadre: carta incoherente se interpreta");
        if (wrong != null) {
            Check.eqNum("cuadre: el unitario incoherente se recalcula", 110001L,
                    wrong.unitPrice);
        }

        // Desvío de exactamente un sol por unidad: se acepta (no es > cantidad).
        MailTrades.ParsedTrade edge = MailTrades.readMail(buy,
                "10|T7_ALCHEMY_RARE_ENT|11000100000|1100020000");
        Check.ok(edge != null, "cuadre: desvío de un sol por unidad se acepta");
        if (edge != null) {
            Check.eqNum("cuadre: el desvío de un sol no reescribe el precio",
                    110002L, edge.unitPrice);
        }

        // Campo 3 vacío: se reparte el total con redondeo half-up.
        MailTrades.ParsedTrade empty = MailTrades.readMail(buy,
                "3|T4_BAG|50000|");
        Check.ok(empty != null, "cuadre: sin unitario se usa el total");
        if (empty != null) {
            Check.eqNum("cuadre: 5 de plata entre 3 → 2 (half-up)", 2L,
                    empty.unitPrice);
        }

        // Campo 3 a 0: igual que vacío.
        MailTrades.ParsedTrade zero = MailTrades.readMail(buy,
                "2|T4_BAG|30000|0");
        Check.ok(zero != null, "cuadre: unitario 0 se sustituye por el total");
        if (zero != null) {
            Check.eqNum("cuadre: 3 de plata entre 2 → 2 (half-up)", 2L,
                    zero.unitPrice);
        }

        // La misma regla se aplica a las ventas completadas.
        MailTrades.Info sell = info(2002L, "3005",
                "MARKETPLACE_SELLORDER_FINISHED_SUMMARY");
        MailTrades.ParsedTrade sellWrong = MailTrades.readMail(sell,
                "10|T7_ALCHEMY_RARE_ENT|11000100000|1000000000");
        Check.ok(sellWrong != null, "cuadre: venta incoherente se interpreta");
        if (sellWrong != null) {
            Check.eqNum("cuadre: la venta también recalcula con el total", 110001L,
                    sellWrong.unitPrice);
        }
    }

    // Caducadas -------------------------------------------------------

    private static void buyOrderExpired() {
        // "23|100|65450000000|T5_ALCHEMY_RARE_PANTHER"
        MailTrades.Info info = info(1003L, "3005", "MARKETPLACE_BUYORDER_EXPIRED_SUMMARY");
        MailTrades.ParsedTrade trade = MailTrades.readMail(info,
                "23|100|65450000000|T5_ALCHEMY_RARE_PANTHER");
        Check.ok(trade != null, "compra caducada: se interpreta");
        if (trade == null) {
            return;
        }
        Check.eqNum("compra caducada: unidades compradas", 23L, trade.quantity);
        Check.eq("compra caducada: objeto", "T5_ALCHEMY_RARE_PANTHER", trade.itemId);
        // 65.450.000.000 / 10000 = 6.545.000 devueltos por 77 sin comprar.
        Check.eqNum("compra caducada: precio unitario inferido", 85000L, trade.unitPrice);
        Check.eq("compra caducada: tipo", "buy", trade.kind);
        Check.ok(trade.expired && trade.isBuyOrderExpired(),
                "compra caducada: se enruta a cancelar la orden");
    }

    private static void sellOrderExpired() {
        // "0|39|0|T7_JOURNAL_HUNTER_FULL" — no se vendió nada. La carta ya no
        // se descarta (F5): es el caso normal de una orden que expira vacía y
        // hay que cancelarla igualmente.
        MailTrades.Info info = info(1004L, "3005", "MARKETPLACE_SELLORDER_EXPIRED_SUMMARY");
        MailTrades.ParsedTrade trade = MailTrades.readMail(info,
                "0|39|0|T7_JOURNAL_HUNTER_FULL");
        Check.ok(trade != null, "venta caducada sin vender: se conserva");
        if (trade != null) {
            Check.eqNum("venta caducada sin vender: 0 unidades", 0L, trade.quantity);
            Check.eq("venta caducada sin vender: objeto",
                    "T7_JOURNAL_HUNTER_FULL", trade.itemId);
            Check.ok(trade.expired, "venta caducada sin vender: marca de caducidad");
            Check.ok(trade.isSellOrderExpired(), "venta caducada sin vender: va a cancelar");
            Check.eq("venta caducada sin vender: tipo", "sell", trade.kind);
        }

        // Con unidades vendidas sí es una operación válida.
        MailTrades.ParsedTrade sold = MailTrades.readMail(info,
                "6|53|4420680000|T6_OFF_HORN_KEEPER@1");
        Check.ok(sold != null, "venta caducada con unidades: se registra");
        if (sold != null) {
            Check.eqNum("venta caducada: unidades", 6L, sold.quantity);
            Check.eqNum("venta caducada: precio unitario", 73678L, sold.unitPrice);
        }
    }

    private static void blackMarketExpired() {
        // "6|53|4420680000|T6_OFF_HORN_KEEPER@1"
        MailTrades.Info info = info(5003L, "5003", "BLACKMARKET_SELLORDER_EXPIRED_SUMMARY");
        MailTrades.ParsedTrade trade = MailTrades.readMail(info,
                "6|53|4420680000|T6_OFF_HORN_KEEPER@1");
        Check.ok(trade != null, "Mercado Negro caducada: se interpreta");
        if (trade == null) {
            return;
        }
        Check.eqNum("Mercado Negro: unidades", 6L, trade.quantity);
        Check.eqNum("Mercado Negro: precio unitario", 73678L, trade.unitPrice);
        Check.eq("Mercado Negro: mercado", "Black Market", trade.market);
        Check.ok(trade.isSellOrderExpired(),
                "Mercado Negro: la caducidad también cancela la orden de venta");
    }

    // Basura ----------------------------------------------------------

    private static void rejectsGarbage() {
        MailTrades.Info info = info(1005L, "3005", "MARKETPLACE_SELLORDER_FINISHED_SUMMARY");
        Check.ok(MailTrades.readMail(info, "") == null, "carta vacía: se descarta");
        Check.ok(MailTrades.readMail(info, "texto sin barras") == null,
                "carta sin el formato: se descarta");
        Check.ok(MailTrades.readMail(info, "1|2|3") == null,
                "carta a medias: se descarta");
        MailTrades.Info other = info(1006L, "0", "GUILD_INVITE");
        Check.ok(MailTrades.readMail(other, "1|T4_BAG|10000|10000") == null,
                "correo que no es del mercado: se descarta");
        Check.ok(MailTrades.readMail(null, "1|T4_BAG|10000|10000") == null,
                "sin datos de la carta: se descarta");
    }

    // Lista de cartas -------------------------------------------------

    private static void readsInfos() {
        Map<Integer, Object> params = new LinkedHashMap<Integer, Object>();
        params.put(Integer.valueOf(3), new long[]{9001L, 9002L});
        params.put(Integer.valueOf(7), new String[]{"3005", "1002"});
        params.put(Integer.valueOf(11), new String[]{
                "MARKETPLACE_SELLORDER_FINISHED_SUMMARY", "MARKETPLACE_BUYORDER_FINISHED_SUMMARY"});
        params.put(Integer.valueOf(12), new long[]{1700000000000L, 1700000001000L});
        Map<Long, MailTrades.Info> infos = MailTrades.readInfos(params);
        Check.eqNum("lista de cartas: cuántas", 2L, infos.size());
        MailTrades.Info first = infos.get(Long.valueOf(9001L));
        Check.ok(first != null, "lista de cartas: primera encontrada");
        if (first != null) {
            Check.eq("lista de cartas: ubicación", "3005", first.locationId);
            Check.eq("lista de cartas: tipo", "MARKETPLACE_SELLORDER_FINISHED_SUMMARY", first.type);
            Check.eqNum("lista de cartas: fecha", 1700000000000L, first.received);
        }
        // Sin parámetros no revienta.
        Check.eqNum("lista de cartas vacía", 0L, MailTrades.readInfos(null).size());
    }

    private static void marketNames() {
        Check.eq("mercado 0007 (con ceros) = Thetford", "Thetford",
                MailTrades.marketOf("0007", false));
        Check.eq("mercado 7 = Thetford", "Thetford", MailTrades.marketOf("7", false));
        Check.eq("mercado 1002 = Lymhurst", "Lymhurst", MailTrades.marketOf("1002", false));
        Check.eq("mercado 2004 = Bridgewatch", "Bridgewatch", MailTrades.marketOf("2004", false));
        Check.eq("mercado 3005 = Caerleon", "Caerleon", MailTrades.marketOf("3005", false));
        Check.eq("mercado 3008 = Martlock", "Martlock", MailTrades.marketOf("3008", false));
        Check.eq("mercado 4002 = Fort Sterling", "Fort Sterling",
                MailTrades.marketOf("4002", false));
        Check.eq("mercado 5003 = Brecilien", "Brecilien", MailTrades.marketOf("5003", false));
        Check.eq("Mercado Negro manda sobre el id", "Black Market",
                MailTrades.marketOf("3005", true));
        Check.eq("id desconocido: se conserva", "9999", MailTrades.marketOf("9999", false));
    }

    private static void dateForms() {
        // Ticks .NET (2026-11-22 12:00 UTC), milisegundos y segundos.
        // El valor esperado es el que produce convertMillis para la fecha fija
        // (no "ahora": millis recorta a System.currentTimeMillis() cualquier
        // instante > now + 24 h, así que una fecha fija futura pasaría sin
        // convertirse de verdad).
        long fixedTicks = 639309456000000000L;
        long fixedMs = (fixedTicks - 621355968000000000L) / 10000L;
        Check.eqNum("la fecha fija son las 12:00 UTC de 2026-11-22",
                1795348800000L, fixedMs);
        Check.eqNum("fecha en ticks .NET", fixedMs,
                MailTrades.millis(fixedTicks));
        Check.eqNum("fecha en milisegundos", fixedMs,
                MailTrades.millis(fixedMs));
        Check.eqNum("fecha en segundos", fixedMs,
                MailTrades.millis(fixedMs / 1000L));

        // Una fecha ausente (0) se sustituye por "ahora", no por 1970.
        long before = System.currentTimeMillis();
        long absent = MailTrades.millis(0L);
        long after = System.currentTimeMillis();
        Check.ok(absent >= before - 60_000L && absent <= after + 60_000L,
                "fecha ausente: se usa la de ahora (±60 s)");
    }

    private static void dedupeKey() {
        MailTrades.Info info = info(4242L, "1002", "MARKETPLACE_BUYORDER_FINISHED_SUMMARY");
        MailTrades.ParsedTrade trade = MailTrades.readMail(info, "1|T4_BAG|100000|100000");
        Check.ok(trade != null, "clave de deduplicación: carta interpretada");
        if (trade != null) {
            Check.eq("clave de deduplicación: lleva el id de la carta", "mail:4242",
                    trade.dedupe);
        }
    }

    private static MailTrades.Info info(long mailId, String locationId, String type) {
        Map<Integer, Object> params = new LinkedHashMap<Integer, Object>();
        params.put(Integer.valueOf(3), new long[]{mailId});
        params.put(Integer.valueOf(7), new String[]{locationId});
        params.put(Integer.valueOf(11), new String[]{type});
        params.put(Integer.valueOf(12), new long[]{1700000000000L});
        return MailTrades.readInfos(params).get(Long.valueOf(mailId));
    }
}

package com.dsh.albiontracker.data.mail;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Convierte las cartas del mercado del juego en operaciones registrables.
 *
 * <p>El juego manda dos operaciones (verificado contra el cliente libre AFM Data
 * Client y su tabla de códigos):</p>
 * <ul>
 *   <li><b>GetMailInfos (174)</b> — la lista de cartas: ids, ubicación, tipo y
 *       fecha. Parámetros 3, 7, 11 y 12 respectivamente.</li>
 *   <li><b>ReadMail (176)</b> — el cuerpo de una carta: parámetro 0 el id y
 *       parámetro 1 el texto. El texto es la operación en sí, separada por
 *       barras, con la plata en la escala fija del juego (1/10000).</li>
 * </ul>
 *
 * <p>Formatos del cuerpo (los cinco que usa el juego):</p>
 * <pre>
 *   MARKETPLACE_SELLORDER_FINISHED_SUMMARY  cantidad|objeto|plata_total|plata_unidad
 *   MARKETPLACE_BUYORDER_FINISHED_SUMMARY   cantidad|objeto|plata_total|plata_unidad
 *   MARKETPLACE_BUYORDER_EXPIRED_SUMMARY    comprado|total|devuelto|objeto
 *   MARKETPLACE_SELLORDER_EXPIRED_SUMMARY   vendido|total|plata_total|objeto
 *   BLACKMARKET_SELLORDER_EXPIRED_SUMMARY   vendido|total|plata_total|objeto
 * </pre>
 *
 * <p>Las cartas FINISHED traen el total y el precio unitario en campos
 * separados. Si no cuadran (más de un sol por unidad de desvío) manda el
 * total: ver {@link #coherentUnitPrice(long, long, int)}.</p>
 *
 * <p>Todo es local: aquí no se envía nada a ninguna parte. Esta clase no toca
 * Android, así que se prueba en el arnés de {@code test.sh}.</p>
 */
public final class MailTrades {

    /** OperationCodes.GetMailInfos. */
    public static final int OP_GET_MAIL_INFOS = 174;
    /** OperationCodes.ReadMail. */
    public static final int OP_READ_MAIL = 176;

    /** Escala de la plata en los paquetes del juego. */
    private static final long SCALE = 10000L;

    /** Tope de memoria: el juego puede mandar cientos de cartas seguidas. */
    private static final int MAX_TRACKED = 500;

    private MailTrades() {
    }

    /** Lo que se sabe de una carta antes de abrirla. */
    public static final class Info {
        public final long mailId;
        public final String locationId;
        public final String type;
        public final long received;

        Info(long mailId, String locationId, String type, long received) {
            this.mailId = mailId;
            this.locationId = locationId == null ? "" : locationId;
            this.type = type == null ? "" : type;
            this.received = received;
        }
    }

    /** Una operación ya interpretada, lista para guardar. */
    public static final class ParsedTrade {
        public String itemId;
        public String market;
        public String kind;
        public long unitPrice;
        public int quantity;
        public long at;
        /** Clave de deduplicación: la misma carta no se registra dos veces. */
        public String dedupe;
        /** {@code Info.type}: el tipo de carta que originó la operación. */
        public String mailType;
        /**
         * True en las cartas de caducidad. Una carta caducada describe el
         * cierre de una orden, no una compra/venta directa: puede traer 0
         * unidades (no se vendió nada) y aun así hay que procesarla.
         */
        public boolean expired;

        /**
         * True si es una orden de compra que se completó (todas o parte de
         * las unidades recibidas). Su destino es sumar {@code received} a la
         * orden abierta que coincida, no crear un trade.
         */
        public boolean isBuyOrderFinished() {
            return !expired && "MARKETPLACE_BUYORDER_FINISHED_SUMMARY".equals(mailType);
        }

        /** True si es una orden de venta con unidades vendidas. */
        public boolean isSellOrderFinished() {
            return !expired && "MARKETPLACE_SELLORDER_FINISHED_SUMMARY".equals(mailType);
        }

        /** True si es una orden de compra caducada (hay que cancelarla). */
        public boolean isBuyOrderExpired() {
            return expired && "MARKETPLACE_BUYORDER_EXPIRED_SUMMARY".equals(mailType);
        }

        /** True si es una orden de venta caducada, normal o del Mercado Negro. */
        public boolean isSellOrderExpired() {
            return expired && ("MARKETPLACE_SELLORDER_EXPIRED_SUMMARY".equals(mailType)
                    || "BLACKMARKET_SELLORDER_EXPIRED_SUMMARY".equals(mailType));
        }

        /**
         * True si la carta sirve para registrar algo.
         *
         * <p>Una compra o venta necesita unidades y precio unitario positivos
         * (0 de plata no es un precio). Una caducidad <b>sí</b> se conserva con
         * 0 unidades: es el caso normal de una orden que expira sin vender
         * nada, y hay que cancelarla igualmente.</p>
         */
        boolean usable() {
            if (itemId == null || itemId.length() == 0) {
                return false;
            }
            if (expired) {
                return true;
            }
            return quantity > 0 && unitPrice > 0L;
        }
    }

    /**
     * Lee la lista de cartas de un mensaje {@code GetMailInfos}.
     *
     * @return id de carta → información, o un mapa vacío si el mensaje no trae
     *         lo que se espera (nunca lanza)
     */
    public static Map<Long, Info> readInfos(Map<Integer, Object> params) {
        Map<Long, Info> out = new LinkedHashMap<Long, Info>();
        if (params == null) {
            return out;
        }
        Object idsRaw = params.get(Integer.valueOf(3));
        Object locationsRaw = params.get(Integer.valueOf(7));
        Object typesRaw = params.get(Integer.valueOf(11));
        Object receivedRaw = params.get(Integer.valueOf(12));
        long[] ids = longs(idsRaw);
        String[] locations = strings(locationsRaw);
        String[] types = strings(typesRaw);
        long[] received = longs(receivedRaw);
        if (ids.length == 0) {
            return out;
        }
        for (int i = 0; i < ids.length && out.size() < MAX_TRACKED; i++) {
            out.put(Long.valueOf(ids[i]), new Info(ids[i],
                    locations != null && i < locations.length ? locations[i] : "",
                    types != null && i < types.length ? types[i] : "",
                    received != null && i < received.length ? received[i] : 0L));
        }
        return out;
    }

    /**
     * Interpreta el cuerpo de una carta.
     *
     * @param info lo que se sabía de la carta (tipo, ubicación, fecha)
     * @param text cuerpo tal cual lo manda el juego
     * @return la operación, o {@code null} si el texto no es de las que se
     *         registran (mensajes del sistema, correos de jugadores, etc.)
     */
    public static ParsedTrade readMail(Info info, String text) {
        if (info == null || text == null || text.length() == 0) {
            return null;
        }
        // El tipo viene en la lista de cartas (GetMailInfos), no en el cuerpo:
        // sin él no se puede saber si es compra o venta, así que se descarta.
        String type = info.type;
        String[] parts = text.split("\\|", -1);
        ParsedTrade trade = new ParsedTrade();
        trade.at = millis(info.received);
        trade.dedupe = "mail:" + info.mailId;
        trade.mailType = type;
        trade.expired = type.endsWith("_EXPIRED_SUMMARY");
        try {
            if ("MARKETPLACE_SELLORDER_FINISHED_SUMMARY".equals(type)) {
                if (parts.length < 4) {
                    return null;
                }
                trade.quantity = (int) num(parts[0]);
                trade.itemId = parts[1];
                trade.unitPrice = coherentUnitPrice(num(parts[3]) / SCALE,
                        num(parts[2]) / SCALE, trade.quantity);
                trade.kind = "sell";
                trade.market = marketOf(info.locationId, false);
            } else if ("MARKETPLACE_BUYORDER_FINISHED_SUMMARY".equals(type)) {
                if (parts.length < 4) {
                    return null;
                }
                trade.quantity = (int) num(parts[0]);
                trade.itemId = parts[1];
                trade.unitPrice = coherentUnitPrice(num(parts[3]) / SCALE,
                        num(parts[2]) / SCALE, trade.quantity);
                trade.kind = "buy";
                trade.market = marketOf(info.locationId, false);
            } else if ("MARKETPLACE_BUYORDER_EXPIRED_SUMMARY".equals(type)) {
                if (parts.length < 4) {
                    return null;
                }
                int bought = (int) num(parts[0]);
                int total = (int) num(parts[1]);
                long refund = num(parts[2]) / SCALE;
                trade.itemId = parts[3];
                trade.quantity = bought;
                int remaining = total - bought;
                if (remaining > 0) {
                    // La carta devuelve la plata de lo que no se compró: de ahí
                    // sale el precio unitario que se pagó de verdad.
                    trade.unitPrice = unitPrice(refund, remaining);
                }
                trade.kind = "buy";
                trade.market = marketOf(info.locationId, false);
            } else if ("MARKETPLACE_SELLORDER_EXPIRED_SUMMARY".equals(type)
                    || "BLACKMARKET_SELLORDER_EXPIRED_SUMMARY".equals(type)) {
                if (parts.length < 4) {
                    return null;
                }
                trade.quantity = (int) num(parts[0]);
                trade.itemId = parts[3];
                long total = num(parts[2]) / SCALE;
                trade.unitPrice = unitPrice(total, trade.quantity);
                trade.kind = "sell";
                trade.market = marketOf(info.locationId,
                        type.startsWith("BLACKMARKET"));
            } else {
                return null;
            }
        } catch (RuntimeException bad) {
            return null;
        }
        return trade.usable() ? trade : null;
    }

    /**
     * Convierte la fecha de la carta a milisegundos Unix, sea cual sea la forma
     * en que llegue.
     *
     * <p>El cliente libre de referencia la pasa a {@code DateTime(long)}, que
     * espera <b>ticks</b> (100 ns desde el año 1); otros paquetes del juego usan
     * milisegundos o segundos. Si se guardara el valor crudo, la lista de trades
     * ordenaría por un número del año 5000. Se distingue por magnitud y, al
     * final, se valida el resultado: solo se acepta un instante entre 0 y
     * mañana. Un valor raro (p. ej. ticks incompletos de 1e17, que restaban
     * negativos) cae a "ahora" en vez de guardar una fecha imposible.</p>
     */
    public static long millis(long raw) {
        long converted = convertMillis(raw);
        long limit = System.currentTimeMillis() + 24L * 60L * 60L * 1000L;
        if (converted <= 0L || converted > limit) {
            return System.currentTimeMillis();
        }
        return converted;
    }

    /** Conversión por magnitud; {@code 0} = forma desconocida. */
    private static long convertMillis(long raw) {
        if (raw <= 0L) {
            return 0L;
        }
        if (raw > 100000000000000000L) {
            // Ticks .NET: 6,39e17 para 2026.
            return (raw - 621355968000000000L) / 10000L;
        }
        if (raw > 100000000000L) {
            return raw; // milisegundos
        }
        if (raw > 1000000000L) {
            return raw * 1000L; // segundos
        }
        return 0L;
    }

    /** Nombre del mercado a partir del id de ubicación de la carta. */
    public static String marketOf(String rawLocationId, boolean blackMarket) {
        if (blackMarket) {
            return "Black Market";
        }
        String id = rawLocationId == null ? "" : rawLocationId.trim();
        if (id.length() == 0) {
            return "Mercado";
        }
        String name = MARKET_NAMES.get(id);
        if (name != null) {
            return name;
        }
        // Los ids llegan con o sin ceros a la izquierda ("0007" y "7").
        int numeric = -1;
        try {
            numeric = Integer.parseInt(id);
        } catch (NumberFormatException notNumber) {
            numeric = -1;
        }
        if (numeric >= 0) {
            name = MARKET_NAMES.get(String.valueOf(numeric));
            if (name != null) {
                return name;
            }
        }
        return id;
    }

    /**
     * Mercados del juego por id de ubicación.
     *
     * <p>Los ids salen del volcado oficial de mapas (`world.json` de
     * ao-bin-dumps): {@code 0007} es el mercado de Thetford, {@code 3005} el de
     * Caerleon, y así el resto. Se guarda la tabla en el código para no
     * depender de la red.</p>
     */
    private static final Map<String, String> MARKET_NAMES = new LinkedHashMap<String, String>();

    static {
        MARKET_NAMES.put("0007", "Thetford");
        MARKET_NAMES.put("7", "Thetford");
        MARKET_NAMES.put("0000", "Thetford");
        MARKET_NAMES.put("0", "Thetford");
        MARKET_NAMES.put("1002", "Lymhurst");
        MARKET_NAMES.put("1000", "Lymhurst");
        MARKET_NAMES.put("2004", "Bridgewatch");
        MARKET_NAMES.put("2000", "Bridgewatch");
        MARKET_NAMES.put("3005", "Caerleon");
        MARKET_NAMES.put("3003", "Caerleon");
        MARKET_NAMES.put("3013-Auction2", "Caerleon");
        MARKET_NAMES.put("3008", "Martlock");
        MARKET_NAMES.put("3004", "Martlock");
        MARKET_NAMES.put("4002", "Fort Sterling");
        MARKET_NAMES.put("4000", "Fort Sterling");
        MARKET_NAMES.put("5003", "Brecilien");
        MARKET_NAMES.put("5000", "Brecilien");
        MARKET_NAMES.put("5001", "Brecilien");
    }

    // ------------------------------------------------------------------
    // Conversión de los parámetros del paquete
    // ------------------------------------------------------------------

    static long[] longs(Object raw) {
        if (raw instanceof long[]) {
            return (long[]) raw;
        }
        if (raw instanceof int[]) {
            int[] source = (int[]) raw;
            long[] out = new long[source.length];
            for (int i = 0; i < source.length; i++) {
                out[i] = source[i];
            }
            return out;
        }
        if (raw instanceof java.util.List) {
            java.util.List<?> list = (java.util.List<?>) raw;
            long[] out = new long[list.size()];
            for (int i = 0; i < list.size(); i++) {
                out[i] = asLong(list.get(i));
            }
            return out;
        }
        return new long[0];
    }

    static String[] strings(Object raw) {
        if (raw instanceof String[]) {
            return (String[]) raw;
        }
        if (raw instanceof java.util.List) {
            java.util.List<?> list = (java.util.List<?>) raw;
            String[] out = new String[list.size()];
            for (int i = 0; i < list.size(); i++) {
                Object value = list.get(i);
                out[i] = value == null ? "" : String.valueOf(value);
            }
            return out;
        }
        if (raw instanceof Object[]) {
            Object[] source = (Object[]) raw;
            String[] out = new String[source.length];
            for (int i = 0; i < source.length; i++) {
                out[i] = source[i] == null ? "" : String.valueOf(source[i]);
            }
            return out;
        }
        return null;
    }

    private static long asLong(Object value) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        if (value == null) {
            return 0L;
        }
        try {
            return Long.parseLong(String.valueOf(value).trim());
        } catch (NumberFormatException notNumber) {
            return 0L;
        }
    }

    /**
     * Precio unitario coherente con el total de una carta completada.
     *
     * <p>El cuerpo trae el total (campo 2) y el precio unitario (campo 3). El
     * juego los calcula por separado y a veces no cuadran por redondeo; cuando
     * el desvío supera <b>un sol por unidad</b> ({@code |unidad × cantidad −
     * total| > cantidad}) manda el total y se recalcula el unitario con
     * redondeo half-up. Si el campo 3 llega vacío o a 0, se usa directamente el
     * total. Un desvío de hasta un sol por unidad se acepta: es el redondeo
     * normal del cliente y no compensa reescribir el precio que ya trae.</p>
     *
     * @param statedUnit precio unitario del campo 3
     * @param total      plata total del campo 2
     * @param quantity   unidades de la carta
     */
    static long coherentUnitPrice(long statedUnit, long total, int quantity) {
        if (quantity <= 0) {
            return statedUnit;
        }
        if (statedUnit <= 0L) {
            return unitPrice(total, quantity);
        }
        if (statedUnit > Long.MAX_VALUE / (long) quantity) {
            // Un producto imposible no puede cuadrar: manda el total.
            return unitPrice(total, quantity);
        }
        long product = statedUnit * (long) quantity;
        long spread = product >= total ? product - total : total - product;
        if (spread > (long) quantity) {
            return unitPrice(total, quantity);
        }
        return statedUnit;
    }

    /**
     * Precio unitario con redondeo half-up.
     *
     * <p>La división entera truncaba (100 / 3 = 33) y el histórico perdía
     * plata por unidad. Se redondea al valor más cercano, y si la carta trae
     * el precio unitario ya calculado se usa ese directamente.</p>
     */
    private static long unitPrice(long total, int quantity) {
        if (quantity <= 0) {
            return total;
        }
        long whole = total / quantity;
        long rest = total % quantity;
        return rest * 2L >= quantity ? whole + 1L : whole;
    }

    /** Número entero del texto; 0 si viene vacío o raro (la carta real lo trae). */
    private static long num(String text) {
        if (text == null) {
            return 0L;
        }
        String value = text.trim();
        if (value.length() == 0) {
            return 0L;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException notNumber) {
            return 0L;
        }
    }
}

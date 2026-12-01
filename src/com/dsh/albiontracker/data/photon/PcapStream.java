package com.dsh.albiontracker.data.photon;

import com.dsh.albiontracker.AppLog;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Map;

/** Convierte el flujo PCAP que llega por UDP en mensajes Photon de Albion. */
public final class PcapStream {

    /**
     * Gancho de diagnóstico: si no es nulo, recibe cada mensaje decodificado.
     * Lo usa una herramienta de escritorio para volcar los códigos de evento de
     * una captura; en la app siempre es null y no cuesta nada.
     */
    public static volatile java.util.function.Consumer<com.dsh.albiontracker.data.photon.PhotonMessage>
            debugSink;

    private final ByteArrayOutputStream pending = new ByteArrayOutputStream();
    /** Tipo de enlace sin determinar: se deduce del primer paquete. */
    private static final int LINK_UNKNOWN = 0;
    /** DLT_EN10MB (Ethernet). */
    private static final int LINK_ETHERNET = 1;
    /** DLT_LINUX_SLL. */
    private static final int LINK_SLL = 113;
    /** DLT_RAW (IPv4/IPv6 sin cabecera de enlace). */
    private static final int LINK_RAW = 101;

    private boolean headerRead;
    private int linkType = LINK_RAW;

    private long packets;
    private long messages;
    /** Traza de diagnóstico (nivel Depuración): mensajes y paquetes sin decodificar. */
    private static int traced;
    private static int undecoded;
    /** Paquetes descartados por una cabecera IPv4 imposible (tope del aviso). */
    private static int badHeader;

    /**
     * Marca del mercado en claro dentro del payload.
     *
     * <p>Se busca en <b>bytes</b> antes de crear el {@code String} ISO-8859-1:
     * construir la cadena y pasarla por los siete {@code Pattern} de
     * {@link MarketScanner} para cada paquete era el coste dominante del hilo
     * de captura. El prefiltro es el mismo literal que ya usaba
     * {@code MarketScanner}, así que no cambia qué bloques se escanean.</p>
     */
    private static final byte[] MARKET_MARKER =
            "UnitPriceSilver".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);

    /** Primeros {@code n} bytes en hexadecimal, para la traza. */
    private static String hex(byte[] data, int n) {
        if (data == null) {
            return "-";
        }
        int len = Math.min(n, data.length);
        StringBuilder out = new StringBuilder(len * 2);
        for (int i = 0; i < len; i++) {
            out.append(String.format("%02x", data[i] & 0xff));
        }
        return out.toString();
    }

    /**
     * ¿Aparece la secuencia ASCII {@code needle} entre {@code from} y
     * {@code to} (exclusivo)?
     *
     * <p>Comparación directa sobre bytes: no asigna cadenas ni usa expresiones
     * regulares. El rango debe estar dentro de {@code data}.</p>
     */
    private static boolean containsAscii(byte[] data, int from, int to, byte[] needle) {
        int last = to - needle.length;
        for (int i = from; i <= last; i++) {
            int j = 0;
            while (j < needle.length && data[i + j] == needle[j]) {
                j++;
            }
            if (j == needle.length) {
                return true;
            }
        }
        return false;
    }
    private long marketResponses;
    private long lastMarketOrders;
    private final java.util.Set<Integer> seenOps = new java.util.HashSet<Integer>();
    private volatile String character = "";
    private volatile String location = "";
    /**
     * ObjectId de mi personaje <b>en el mapa actual</b>.
     *
     * <p>El juego lo cambia en cada mapa: en una sola captura el mismo
     * personaje aparece con 15 ids distintos. Se refresca en cada {@code Join}
     * (operación 2), que es la fuente fiable. 0 significa "todavía no se sabe"
     * (p. ej. la app se abrió con el personaje ya dentro del mapa y aún no ha
     * habido cambio de zona).</p>
     */
    private volatile long objectId;
    private volatile String eventCodeSeen = "";
    private final java.util.List<java.util.Map<String, Object>> orders =
            new java.util.ArrayList<java.util.Map<String, Object>>();
    private final java.util.Set<Long> orderIds = new java.util.HashSet<Long>();
    private final java.util.Map<Integer, Integer> eventCounts =
            new java.util.TreeMap<Integer, Integer>();

    /** Códigos de actividad ya contados en esta captura (para no llenar el log). */
    private final java.util.Set<Integer> activityCodesSeen = new java.util.HashSet<Integer>();

    /** Cartas del mercado vistas en esta sesión: id → tipo, ubicación y fecha. */
    private final java.util.Map<Long, com.dsh.albiontracker.data.mail.MailTrades.Info> mailInfos =
            new java.util.LinkedHashMap<Long, com.dsh.albiontracker.data.mail.MailTrades.Info>();

    /** Operaciones de las cartas ya interpretadas, pendientes de guardar. */
    private final java.util.List<com.dsh.albiontracker.data.mail.MailTrades.ParsedTrade> trades =
            new java.util.ArrayList<com.dsh.albiontracker.data.mail.MailTrades.ParsedTrade>();
    /** Acumuladores de actividad de esta captura (plata, fama, recolección…). */
    private final com.dsh.albiontracker.data.activity.ActivitySession activity =
            new com.dsh.albiontracker.data.activity.ActivitySession(System.currentTimeMillis());

    /**
     * Ofertas de esta captura agregadas por objeto + ciudad.
     *
     * <p>Son las mismas ofertas que salen en {@code orders}, pero guardando la
     * ciudad que había en el momento de llegar el paquete: si el jugador se
     * mueve mientras captura, el volcado ya no puede reconstruir de qué ciudad
     * era cada precio. Es lo que alimenta la pestaña Captura.</p>
     */
    private final com.dsh.albiontracker.data.CaptureOffers captureOffers =
            new com.dsh.albiontracker.data.CaptureOffers();

    /**
     * Deja el flujo como recién creado.
     *
     * <p>La instancia es única por proceso ({@code CaptureReceiver.STREAM}), así
     * que al parar y volver a capturar se arrastraban la cabecera ya leída (la
     * global de la captura nueva se interpretaba como registro y se descartaba
     * el primer bloque), el tipo de enlace deducido de la sesión anterior, los
     * contadores y la actividad. El javadoc de {@code activity} ya decía "de
     * esta captura": ahora es verdad.</p>
     */
    public synchronized void reset() {
        pending.reset();
        headerRead = false;
        linkType = LINK_RAW;
        packets = 0L;
        messages = 0L;
        // Los topes de diagnóstico también son de esta captura: si no se
        // limpian, una sesión nueva empieza con los avisos ya agotados.
        traced = 0;
        undecoded = 0;
        badHeader = 0;
        marketResponses = 0L;
        lastMarketOrders = 0L;
        seenOps.clear();
        character = "";
        location = "";
        objectId = 0L;
        eventCodeSeen = "";
        orders.clear();
        orderIds.clear();
        captureOffers.clear();
        eventCounts.clear();
        mailInfos.clear();
        trades.clear();
        activityCodesSeen.clear();
        activity.reset(System.currentTimeMillis());
        // Captura nueva: la identidad se aprende del siguiente Join.
        activity.setCharacter(0L, "");
    }

    public synchronized void feed(byte[] chunk) {
        if (chunk == null || chunk.length == 0) {
            return;
        }
        pending.write(chunk, 0, chunk.length);
        byte[] all = pending.toByteArray();
        int offset = 0;
        if (!headerRead) {
            if (all.length < 24) {
                return;
            }
            int magic = ByteBuffer.wrap(all).order(ByteOrder.LITTLE_ENDIAN).getInt(0);
            if (magic == 0xa1b2c3d4 || magic == 0xa1b23c4d) {
                linkType = ByteBuffer.wrap(all).order(ByteOrder.LITTLE_ENDIAN)
                        .getInt(20);
                headerRead = true;
                offset = 24;
            } else if (looksLikeBareRecord(all)) {
                // PCAPdroid 2.0 y posteriores, con el exportador UDP, NO mandan
                // la cabecera global de 24 bytes: el flujo empieza directamente
                // por un registro (16 bytes + paquete). Al exigir el magic se
                // descartaba el 100 % de la captura con "magic inválido".
                linkType = LINK_UNKNOWN;
                headerRead = true;
                offset = 0;
                com.dsh.albiontracker.AppLog.log("Photon",
                        "flujo sin cabecera global: se deduce el tipo de enlace");
            } else {
                // No es un pcap (magic inválido o big-endian): se descarta el
                // flujo para no parsear basura como si fueran paquetes.
                com.dsh.albiontracker.AppLog.log("Photon",
                        "pcap con magic inválido: 0x" + Integer.toHexString(magic));
                pending.reset();
                return;
            }
        }
        while (all.length - offset >= 16) {
            ByteBuffer header = ByteBuffer.wrap(all).order(ByteOrder.LITTLE_ENDIAN);
            int incl = header.getInt(offset + 8);
            if (incl <= 0 || incl > 262144) {
                // Registro imposible: se vacía lo pendiente y se vuelve a
                // esperar cabecera global. Antes se dejaba headerRead=true y el
                // flujo se parseaba desalineado hasta el final.
                pending.reset();
                headerRead = false;
                return;
            }
            if (all.length - offset - 16 < incl) {
                break;
            }
            handlePacket(all, offset + 16, incl);
            offset += 16 + incl;
        }
        pending.reset();
        if (offset < all.length) {
            pending.write(all, offset, all.length - offset);
        }
    }

    /**
     * ¿El flujo empieza directamente por un registro, sin cabecera global?
     *
     * <p>Un registro son 16 bytes (seg, useg, incl_len, orig_len) y en el
     * exportador de PCAPdroid los dos últimos coinciden. Es la firma que
     * distingue este caso de una basura cualquiera.</p>
     */
    private static boolean looksLikeBareRecord(byte[] all) {
        if (all.length < 17) {
            return false;
        }
        ByteBuffer header = ByteBuffer.wrap(all).order(ByteOrder.LITTLE_ENDIAN);
        int incl = header.getInt(8);
        int orig = header.getInt(12);
        if (incl <= 0 || incl > 262144 || orig != incl) {
            return false;
        }
        // El paquete debe empezar por IPv4 (0x4_) o por Ethernet (MAC destino).
        int first = all[16] & 0xf0;
        return first == 0x40 || first == 0x00 || first == 0x80 || first == 0xf0;
    }

    /** Acumuladores de actividad de esta captura. */
    public synchronized com.dsh.albiontracker.data.activity.ActivitySession activity() {
        return activity;
    }

    /** Paquetes vistos hasta ahora (para diagnóstico y pruebas). */
    public synchronized long packetCount() {
        return packets;
    }

    private void handlePacket(byte[] data, int start, int length) {
        packets++;
        int ip = start;
        if (linkType == LINK_UNKNOWN) {
            // Sin cabecera global el tipo de enlace aún no se conoce: se prueba
            // con ESTE registro y solo se fija si el paquete valida como IPv4.
            // Así un ARP, un IPv6 o una trama 802.1Q al principio no congelan
            // un offset equivocado para toda la captura: se sigue probando con
            // el registro siguiente.
            int detected = detectLinkType(data, start, length);
            if (detected == LINK_UNKNOWN) {
                return;
            }
            linkType = detected;
            ip += detected == LINK_ETHERNET ? 14 : 0;
        } else if (linkType == LINK_ETHERNET) {
            ip += 14;
        } else if (linkType == LINK_SLL) {
            ip += 16;
        }
        if (ip + 20 > start + length) {
            return;
        }
        int version = (data[ip] >> 4) & 0xf;
        if (version != 4) {
            return;
        }
        int ihl = (data[ip] & 0xf) * 4;
        // IHL son palabras de 32 bits: 5 (20 bytes) es la cabecera mínima y 15
        // (60 bytes) la máxima de IPv4. Sin este rango, un ihl pequeño movía el
        // inicio del "payload" dentro de la propia cabecera y el decodificador
        // interpretaba esos bytes como Photon (basura); uno grande saltaba más
        // allá de los datos. Las sumas van en long para no desbordar.
        if (ihl < 20 || ihl > 60) {
            if (badHeader < 20) {
                badHeader++;
                AppLog.debug("Photon", "IPv4 con IHL inválido (" + ihl
                        + "): paquete descartado");
            }
            return;
        }
        long udpStart = (long) ip + ihl;
        if (data[ip + 9] != 17 || udpStart + 8L > (long) start + length) {
            return;
        }
        int sp = ((data[ip + ihl] & 0xff) << 8) | (data[ip + ihl + 1] & 0xff);
        int dp = ((data[ip + ihl + 2] & 0xff) << 8) | (data[ip + ihl + 3] & 0xff);
        if (!isGamePort(sp) && !isGamePort(dp)) {
            return;
        }
        int payloadStart = ip + ihl + 8;
        int payloadLength = start + length - payloadStart;
        if (payloadLength <= 0) {
            return;
        }
        // Prefiltro barato en bytes: solo se construye el String ISO-8859-1 y
        // se pasan las expresiones regulares de MarketScanner cuando el bloque
        // puede contener una oferta. Antes se hacía con cada paquete (también
        // los de movimiento, miles por segundo) y ese trabajo caía en el hilo
        // de captura.
        boolean marketHint = containsAscii(data, payloadStart,
                payloadStart + payloadLength, MARKET_MARKER);
        byte[] payload = new byte[payloadLength];
        System.arraycopy(data, payloadStart, payload, 0, payloadLength);
        if (marketHint) {
            scanOrders(payload);
        }
        List<PhotonMessage> decoded = PhotonDecoder.parse(payload);
        if (decoded.isEmpty() && undecoded < 60) {
            undecoded++;
            com.dsh.albiontracker.AppLog.debug("Photon", "sin decodificar #" + undecoded
                    + " len=" + payload.length + " head=" + hex(payload, 24));
        }
        for (int i = 0; i < decoded.size(); i++) {
            PhotonMessage message = decoded.get(i);
            messages++;
            boolean noise = (message.type == PhotonDecoder.TYPE_OPERATION_REQUEST
                    || message.type == PhotonDecoder.TYPE_OPERATION_RESPONSE)
                    ? message.opCode == 1
                    : message.eventCode == 1 || message.eventCode == 3;
            if (traced < 400 && !noise) {
                traced++;
                com.dsh.albiontracker.AppLog.debug("Photon", "msg t=" + message.type
                        + " c=" + (message.type == PhotonDecoder.TYPE_EVENT
                                ? "e" + message.eventCode : "op" + message.opCode)
                        + " n=" + (message.params == null ? 0 : message.params.size())
                        + " head=" + message.rawHead);
            }
            if (debugSink != null) {
                debugSink.accept(message);
            }
            trackIdentity(message);
            trackMail(message);
            if (message.type == PhotonDecoder.TYPE_OPERATION_RESPONSE
                    && message.opCode >= 0 && seenOps.size() < 40
                    && seenOps.add(message.opCode)) {
                com.dsh.albiontracker.AppLog.debug("Photon", "op=" + message.opCode
                        + " keys=" + (message.params == null ? "-" : message.params.keySet())
                        + " raw=" + message.rawHead);
            }
            if (message.type == PhotonDecoder.TYPE_OPERATION_RESPONSE
                    && message.params != null) {
                for (Object value : message.params.values()) {
                    if (value instanceof java.util.List) {
                        java.util.List<?> list = (java.util.List<?>) value;
                        if (!list.isEmpty() && list.get(0) instanceof String
                                && ((String) list.get(0)).contains("itemTypeId")) {
                            com.dsh.albiontracker.AppLog.debug("Photon",
                                    "ofertas encontradas=" + list.size()
                                            + " op=" + message.opCode);
                        }
                    }
                }
            }
            if (message.opCode == 69 && message.params != null && marketResponses < 50) {
                marketResponses++;
                Object orders = message.params.get(0);
                if (orders instanceof List) {
                    lastMarketOrders = ((List) orders).size();
                    com.dsh.albiontracker.AppLog.debug("Photon",
                            "op=69 ofertas=" + lastMarketOrders);
                }
            }
        }
    }

    /**
     * Tipo de enlace de un registro suelto, o {@code LINK_UNKNOWN} si el
     * paquete no valida y hay que probar con el siguiente.
     *
     * <p>Solo se fija cuando la cabecera IPv4 resultante es plausible: antes
     * se decidía con el primer paquete a secas y un ARP, un IPv6 o una trama
     * 802.1Q dejaban el offset mal para toda la captura.</p>
     */
    private static int detectLinkType(byte[] data, int start, int length) {
        int end = start + length;
        if (length >= 34 && (data[start + 12] & 0xff) == 0x08
                && (data[start + 13] & 0xff) == 0x00
                && validIpv4(data, start + 14, end)) {
            return LINK_ETHERNET;
        }
        if (validIpv4(data, start, end)) {
            return LINK_RAW;
        }
        return LINK_UNKNOWN;
    }

    /** ¿Hay una cabecera IPv4 plausible en {@code offset}? */
    private static boolean validIpv4(byte[] data, int offset, int end) {
        if (offset < 0 || offset + 20 > end) {
            return false;
        }
        if (((data[offset] >> 4) & 0xf) != 4) {
            return false;
        }
        int ihl = (data[offset] & 0xf) * 4;
        return ihl >= 20 && ihl <= 60 && offset + ihl <= end;
    }

    /**
     * Lee las cartas del mercado del juego (GetMailInfos y ReadMail).
     *
     * <p>Es lo que alimenta la pestaña Trades sin teclear nada: la lista de
     * cartas da el tipo, la ubicación y la fecha; el cuerpo de cada carta da la
     * operación. Nada de esto sale del teléfono.</p>
     */
    private void trackMail(PhotonMessage message) {
        if (message.type != PhotonDecoder.TYPE_OPERATION_RESPONSE || message.params == null) {
            return;
        }
        try {
            if (message.opCode == com.dsh.albiontracker.data.mail.MailTrades.OP_GET_MAIL_INFOS) {
                java.util.Map<Long, com.dsh.albiontracker.data.mail.MailTrades.Info> infos =
                        com.dsh.albiontracker.data.mail.MailTrades.readInfos(message.params);
                if (!infos.isEmpty()) {
                    mailInfos.putAll(infos);
                    // Tope: el juego puede mandar cientos de cartas seguidas y
                    // solo interesan las que se abran.
                    java.util.Iterator<Long> eldest = mailInfos.keySet().iterator();
                    while (mailInfos.size() > 600 && eldest.hasNext()) {
                        eldest.next();
                        eldest.remove();
                    }
                }
            } else if (message.opCode == com.dsh.albiontracker.data.mail.MailTrades.OP_READ_MAIL) {
                Object idValue = message.params.get(Integer.valueOf(0));
                Object textValue = message.params.get(Integer.valueOf(1));
                if (!(textValue instanceof String)) {
                    return;
                }
                long mailId = idValue instanceof Number ? ((Number) idValue).longValue()
                        : parseMailId(idValue);
                com.dsh.albiontracker.data.mail.MailTrades.Info info =
                        mailInfos.get(Long.valueOf(mailId));
                com.dsh.albiontracker.data.mail.MailTrades.ParsedTrade trade =
                        com.dsh.albiontracker.data.mail.MailTrades.readMail(info, (String) textValue);
                if (trade == null) {
                    return;
                }
                for (int i = 0; i < trades.size(); i++) {
                    if (trade.dedupe.equals(trades.get(i).dedupe)) {
                        return; // la misma carta, ya registrada
                    }
                }
                if (trades.size() < 500) {
                    trades.add(trade);
                }
            }
        } catch (RuntimeException error) {
            AppLog.failure("PcapStream", "PcapStream#trackMail", error);
            // Una carta rara no puede romper la captura.
        }
    }

    private static long parseMailId(Object value) {
        if (value == null) {
            return 0L;
        }
        try {
            return Long.parseLong(String.valueOf(value).trim());
        } catch (NumberFormatException notNumber) {
            return 0L;
        }
    }

    /** Operaciones de carta pendientes de guardar (y las vacía). */
    public synchronized java.util.List<com.dsh.albiontracker.data.mail.MailTrades.ParsedTrade>
            takeTrades() {
        java.util.List<com.dsh.albiontracker.data.mail.MailTrades.ParsedTrade> copy =
                new java.util.ArrayList<com.dsh.albiontracker.data.mail.MailTrades.ParsedTrade>(trades);
        trades.clear();
        return copy;
    }

    /**
     * Copia de las cartas pendientes <b>sin vaciarlas</b> (SA1-03).
     *
     * <p>El volcado antiguo vaciaba la cola antes de escribir: si una carta
     * fallaba, el resto se daba por guardado sin estarlo. Ahora se guarda sobre
     * una copia y solo se confirman las que de verdad se procesaron.</p>
     */
    public synchronized java.util.List<com.dsh.albiontracker.data.mail.MailTrades.ParsedTrade>
            pendingTrades() {
        return new java.util.ArrayList<com.dsh.albiontracker.data.mail.MailTrades.ParsedTrade>(
                trades);
    }

    /**
     * Quita las primeras {@code count} cartas, que ya están persistidas (o
     * descartadas a propósito). Las que lleguen mientras se escribe se quedan
     * en la cola para el siguiente volcado.
     */
    public synchronized void confirmTrades(int count) {
        if (count <= 0) {
            return;
        }
        int limit = Math.min(count, trades.size());
        if (limit > 0) {
            trades.subList(0, limit).clear();
        }
    }

    /** Códigos de operación de Albion ({@code OperationCodes} de la referencia). */
    private static final int OP_JOIN = 2;
    private static final int OP_CHANGE_CLUSTER = 41;
    /** Códigos de evento de Albion ({@code EventCodes} de la referencia). */
    private static final int EVENT_LEAVE = 1;
    private static final int EVENT_NEW_CHARACTER = 29;

    /** Nombre de personaje, ObjectId, ubicación y tipo de evento desde paquetes en claro. */
    private void trackIdentity(PhotonMessage message) {
        try {
            if (message.type == PhotonDecoder.TYPE_OPERATION_RESPONSE && message.params != null) {
                if (message.opCode == OP_JOIN) {
                    // Join (2): identidad del personaje en el mapa al que se acaba
                    // de entrar. Es la fuente del ObjectId propio.
                    applyJoin(message.params);
                } else if (message.opCode == OP_CHANGE_CLUSTER) {
                    // ChangeCluster: el índice del cluster puede llegar como
                    // número o como cadena (la referencia lo trata igual).
                    Object destinationValue = message.params.get(0);
                    String destination = asText(destinationValue);
                    if (destination.length() > 0) {
                        location = destination;
                        Object layout = message.params.get(Integer.valueOf(1));
                        Object dungeon = message.params.get(Integer.valueOf(3));
                        boolean inDungeon = dungeon instanceof byte[]
                                && ((byte[]) dungeon).length > 0;
                        boolean town = com.dsh.albiontracker.data.activity.Zones.isTown(
                                location, asText(layout), inDungeon);
                        // La sesión la abre el helper de ActivitySession: salir
                        // de ciudad la abre sola; en ciudad solo se registra la
                        // zona. Así el flujo automático tiene un único punto
                        // (probado por ActivitySessionTest).
                        boolean opened = activity.applyClusterChange(
                                location, town, System.currentTimeMillis());
                        if (opened) {
                            com.dsh.albiontracker.AppLog.log("Actividad",
                                    "sesión abierta al salir de ciudad: " + location);
                        }
                        com.dsh.albiontracker.AppLog.log("Photon",
                                "cambio de zona=" + location
                                        + (town ? " (ciudad)" : (inDungeon ? " (mazmorra)" : "")));
                    }
                }
            } else if (message.type == PhotonDecoder.TYPE_EVENT) {
                eventCounts.put(message.eventCode,
                        (eventCounts.containsKey(message.eventCode)
                                ? eventCounts.get(message.eventCode) : 0) + 1);
                if (message.eventCode == EVENT_LEAVE) {
                    // Leave (1): cada entidad que sale de tu vista. Solo interesa
                    // cuando el id es el mío (entonces salgo del mapa).
                    onLeave(message.params);
                } else if (message.eventCode == EVENT_NEW_CHARACTER) {
                    onNewCharacter(message.params);
                }
                // Los eventos de actividad alimentan los acumuladores de la sesión.
                boolean counted =
                        com.dsh.albiontracker.data.activity.ActivityEvents.apply(message, activity);
                if (counted && activityCodesSeen.add(Integer.valueOf(message.eventCode))) {
                    // Una línea por tipo y captura: confirma que la actividad
                    // llega sin inundar el registro.
                    com.dsh.albiontracker.AppLog.log("Actividad",
                            "evento " + message.eventCode + " contado");
                }
            }
        } catch (RuntimeException error) {
            AppLog.failure("PcapStream", "PcapStream#trackIdentity", error);
            // identidad no disponible
        }
    }

    /**
     * Join (operación 2): ObjectId y nombre del personaje en el mapa nuevo.
     *
     * <p>El byte de código del mensaje Photon vale 1 en todas las operaciones;
     * el código real (2 = Join) viene en el parámetro 253, y estas son las
     * claves de la respuesta: <b>0 = ObjectId</b>, 1 = guid del personaje,
     * <b>2 = nombre</b>, 8 = id de la zona. El ObjectId es por mapa: cambia en
     * cada Join, así que se refresca aquí sin condiciones.</p>
     */
    private void applyJoin(java.util.Map<Integer, Object> params) {
        long id = asLong(params.get(Integer.valueOf(0)));
        Object nameValue = params.get(Integer.valueOf(2));
        String name = nameValue instanceof String ? ((String) nameValue).trim() : "";
        String zone = asText(params.get(Integer.valueOf(8)));
        if (id > 0L) {
            objectId = id;
            activity.setCharacter(id, name);
        }
        if (plausibleName(name)) {
            character = name;
        }
        if (zone.length() > 0) {
            location = zone;
        }
        com.dsh.albiontracker.AppLog.log("Photon", "join: personaje="
                + (character.length() == 0 ? "?" : character)
                + " objectId=" + (objectId > 0L ? String.valueOf(objectId) : "?")
                + " zona=" + (zone.length() == 0 ? "?" : zone));
    }

    /**
     * Leave (evento 1) con mi ObjectId.
     *
     * <p><b>No</b> se olvida el ObjectId aquí. El flujo de la captura mezcla
     * conexiones (mapas anteriores y el actual) y en una captura real llega un
     * Leave con el mismo número ocho mensajes después del Join, que borraría
     * el id recién puesto y dejaría la sesión sin identidad. El id se sustituye
     * en el siguiente Join, que es la fuente fiable. Los Leave de otras
     * entidades (miles por captura) se ignoran.</p>
     */
    private void onLeave(java.util.Map<Integer, Object> params) {
        if (params == null || objectId <= 0L) {
            return;
        }
        long id = asLong(params.get(Integer.valueOf(0)));
        if (id == objectId) {
            AppLog.debug("Photon", "Leave con mi objectId=" + objectId
                    + ": se mantiene hasta el próximo Join");
        }
    }

    /**
     * NewCharacter (evento 29): personajes que entran en el mapa.
     *
     * <p>Trae el ObjectId de <b>otros</b> personajes (clave 0) y su nombre
     * (clave 1), así que no sirve para descubrir el mío. Se usa solo como
     * refuerzo: si el ObjectId todavía no se conoce pero el nombre sí, el
     * personaje que entra con mi nombre es el mío.</p>
     */
    private void onNewCharacter(java.util.Map<Integer, Object> params) {
        if (params == null) {
            return;
        }
        long id = asLong(params.get(Integer.valueOf(0)));
        Object nameValue = params.get(Integer.valueOf(1));
        String name = nameValue instanceof String ? ((String) nameValue).trim() : "";
        // Nombre para la ficha del mob (quién hizo el daño).
        activity.noteCharacter(id, name);
        if (objectId <= 0L && id > 0L && character.length() > 0 && character.equals(name)) {
            objectId = id;
            activity.setCharacter(id, name);
            com.dsh.albiontracker.AppLog.log("Photon",
                    "objectId recuperado por NewCharacter: " + id + " (" + name + ")");
        }
    }

    /** Valor numérico del parámetro, o 0 si no es un número. */
    private static long asLong(Object value) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        if (value instanceof Boolean) {
            return ((Boolean) value).booleanValue() ? 1L : 0L;
        }
        if (value instanceof String) {
            try {
                return Long.parseLong(((String) value).trim());
            } catch (NumberFormatException notNumber) {
                return 0L;
            }
        }
        return 0L;
    }

    /** El valor como texto si es cadena o número; vacío para el resto. */
    private static String asText(Object value) {
        if (value instanceof String) {
            return ((String) value).trim();
        }
        if (value instanceof Number) {
            return String.valueOf(value).trim();
        }
        return "";
    }

    /**
     * ¿El texto parece un nombre de personaje y no otra cosa?
     *
     * <p>La respuesta de join del lobby trae en el parámetro 0 la dirección
     * del mundo ({@code live01-…:5056}) o un identificador numérico; eso no
     * puede pintarse como personaje.</p>
     */
    private static boolean plausibleName(String value) {
        if (value.length() == 0 || value.length() > 64) {
            return false;
        }
        boolean hasLetter = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == ':' || c == '.' || c == '/' || c == '\\') {
                return false; // dirección de servidor
            }
            if (Character.isLetter(c)) {
                hasLetter = true;
            }
            if (!Character.isLetterOrDigit(c) && c != ' ' && c != '_'
                    && c != '-' && c != '@') {
                return false;
            }
        }
        return hasLetter;
    }

    /** Sufijo de las zonas de portal: «Fort Sterling Portal» ya es la ciudad. */
    private static final String PORTAL_SUFFIX = " Portal";

    /**
     * Ciudad de mercado a partir de la zona/clúster en la que está el personaje.
     *
     * <p>{@code location} trae el id del mapa («4002», «4301»), no su nombre.
     * Se resuelve con las tablas que ya tiene el proyecto: {@code Zones} para
     * los ids de ciudad y mercado, y {@code MapIndex} para el resto de zonas de
     * la ciudad (el portal, p. ej. {@code 4301} = «Fort Sterling Portal»).</p>
     *
     * @return el nombre de la ciudad, o {@code null} si aún no se conoce la
     *         zona o si la zona no es una ciudad de mercado
     */
    private static String marketCity(String location) {
        String value = location == null ? "" : location.trim();
        if (value.length() == 0) {
            // Sin zona no hay ciudad: devolver "" hacía que la oferta se
            // guardara bajo la ciudad falsa «Mercado».
            return null;
        }
        String city = com.dsh.albiontracker.data.activity.Zones.cityName(value, "", false);
        if (city != null) {
            return city;
        }
        // Traducción que ya existía para el portal de Fort Sterling: vale
        // aunque la tabla de mapas no esté cargada (p. ej. en PcapReplay).
        String known = com.dsh.albiontracker.data.CaptureOffers.normalizeCity(value);
        if (!known.equals(value)) {
            return known;
        }
        String map = com.dsh.albiontracker.data.MapIndex.name(value);
        if (map == null) {
            return null;
        }
        String base = map.endsWith(PORTAL_SUFFIX)
                ? map.substring(0, map.length() - PORTAL_SUFFIX.length()).trim()
                : map;
        return com.dsh.albiontracker.data.activity.Zones.cityName(base, "", false);
    }

    private void scanOrders(byte[] payload) {
        try {
            java.util.List<java.util.Map<String, Object>> found = MarketScanner.scan(payload);
            if (found.isEmpty()) {
                return;
            }
            // La ciudad se resuelve desde el id de zona, no se guarda el id:
            // el Mercado consulta por nombre y un precio bajo «4301» no lo ve
            // nadie. Si la zona no se puede traducir, la oferta se descarta.
            String city = marketCity(location);
            if (city == null) {
                // Sin ciudad no se inventa una: la oferta se descarta (antes
                // acababa bajo «Mercado», una ciudad que no existe).
                com.dsh.albiontracker.AppLog.log("Photon",
                        location == null || location.length() == 0
                                ? "ofertas descartadas: todavía no se conoce la zona"
                                : "ofertas descartadas: la zona " + location
                                        + " no es una ciudad de mercado");
                return;
            }
            for (int i = 0; i < found.size(); i++) {
                java.util.Map<String, Object> order = found.get(i);
                long id = (Long) order.get("id");
                if (id != 0L && !orderIds.add(id)) {
                    continue;
                }
                // La ciudad viaja CON la oferta: antes se guardaba una sola
                // para toda la tanda (la de la última zona vista), así que un
                // volcado que cruzara dos ciudades se guardaba entero en una.
                order.put("city", city);
                orders.add(order);
                // Conteo de la sesión: objeto, precio y la ciudad de AHORA
                // (ver captureOffers). Las ofertas sin objeto o sin precio no
                // cuentan: no son una oferta real.
                Object itemValue = order.get("itemId");
                Object priceValue = order.get("price");
                captureOffers.add(itemValue == null ? "" : String.valueOf(itemValue), null,
                        city, priceValue instanceof Number
                                ? ((Number) priceValue).longValue() : 0L);
            }
            com.dsh.albiontracker.AppLog.log("Photon", "ofertas="
                    + orders.size() + " (bloque " + found.size() + ")");
        } catch (RuntimeException error) {
            AppLog.failure("PcapStream", "PcapStream#scanOrders", error);
            // bloque no interpretable
        }
    }

    public synchronized java.util.List<java.util.Map<String, Object>> takeOrders() {
        java.util.List<java.util.Map<String, Object>> copy =
                new java.util.ArrayList<java.util.Map<String, Object>>(orders);
        orders.clear();
        orderIds.clear();
        return copy;
    }

    /**
     * Copia de las ofertas pendientes <b>sin vaciarlas</b> (SA1-03).
     *
     * <p>Igual que con las cartas: el volcado ya no destruye la cola antes de
     * escribir. Se guarda sobre esta copia y después se confirman solo las
     * procesadas.</p>
     */
    public synchronized java.util.List<java.util.Map<String, Object>> pendingOrders() {
        return new java.util.ArrayList<java.util.Map<String, Object>>(orders);
    }

    /**
     * Quita las primeras {@code count} ofertas ya persistidas. No se toca el
     * conjunto de ids vistos: repetir la misma oferta en la misma sesión no
     * debe volver a encolarse.
     */
    public synchronized void confirmOrders(int count) {
        if (count <= 0) {
            return;
        }
        int limit = Math.min(count, orders.size());
        if (limit > 0) {
            orders.subList(0, limit).clear();
        }
    }

    /**
     * Resumen de eventos vistos (código:veces) para mapear la actividad.
     *
     * <p>Incluye todos los códigos, también el 1 y el 3 (handshake/ruido):
     * así el registro de una captura sin actividad demuestra qué llegó y qué
     * no, en vez de parecer que no se decodificó nada.</p>
     */
    public synchronized String eventSummary() {
        StringBuilder out = new StringBuilder();
        for (java.util.Map.Entry<Integer, Integer> entry : eventCounts.entrySet()) {
            if (out.length() > 0) {
                out.append(", ");
            }
            out.append(entry.getKey()).append(':').append(entry.getValue());
        }
        return out.length() == 0 ? "ninguno" : out.toString();
    }

    /** Copia ordenada de los códigos de evento vistos y su cuenta (para la UI). */
    public synchronized java.util.Map<Integer, Integer> eventCountsSnapshot() {
        return new java.util.TreeMap<>(eventCounts);
    }

    public synchronized int orderCount() {
        return orders.size();
    }

    /** Ofertas capturadas en esta sesión (pestaña Captura). */
    public synchronized int offerCount() {
        return captureOffers.offers();
    }

    /** Objetos distintos vistos en las ofertas de esta sesión. */
    public synchronized int offerItemCount() {
        return captureOffers.itemCount();
    }

    /** Ciudades distintas vistas en las ofertas de esta sesión. */
    public synchronized int offerCityCount() {
        return captureOffers.cityCount();
    }

    /** Detalle agregado por objeto + ciudad (copia: las filas no cambian). */
    public synchronized java.util.List<com.dsh.albiontracker.data.CaptureOffers.Row>
            offerRows() {
        return captureOffers.rows();
    }

    public String character() {
        return character;
    }

    /** ObjectId de mi personaje en el mapa actual; 0 si aún no se sabe. */
    public long objectId() {
        return objectId;
    }

    public String location() {
        return location;
    }

    private static boolean isGamePort(int port) {
        return port == 4535 || port == 5055 || port == 5056 || port == 5057
                || port == 5058 || port == 5059;
    }

    public synchronized long packets() {
        return packets;
    }

    public synchronized long messages() {
        return messages;
    }

    public synchronized long marketResponses() {
        return marketResponses;
    }

    public synchronized long lastMarketOrders() {
        return lastMarketOrders;
    }
}

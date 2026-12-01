package com.dsh.albiontracker.data.photon;

import com.dsh.albiontracker.AppLog;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * Decodificador del flujo Photon de Albion (Protocol18).
 * Referencia: PhotonPackageParser/AFMDataClientCore (proyectos abiertos).
 */
public final class PhotonDecoder {

    public static final int TYPE_OPERATION_REQUEST = 2;
    public static final int TYPE_OPERATION_RESPONSE = 3;
    public static final int TYPE_EVENT = 4;

    /**
     * Fragmentos pendientes de reensamblar (los mensajes grandes vienen partidos).
     *
     * <p>La clave es (peerId, challenge, canal, secuencia de inicio): el número
     * de secuencia solo no distingue dos conexiones, y antes un fragmento de una
     * podía completar el mensaje de otra con datos mezclados. Lo usa el cliente
     * de referencia (PhotonPackageParser) con los mismos campos.</p>
     *
     * <p><b>Concurrencia:</b> todo acceso a este mapa (y a
     * {@link #pendingBytes}) ocurre bajo el candado de {@code PhotonDecoder}:
     * {@link #fragment}, {@link #cleanupSegments} y {@link #reset} son
     * {@code synchronized}, y {@link #reserve}/{@link #evictOldest} solo se
     * llaman desde ellos. No lo uses fuera de esos métodos.</p>
     */
    private static final java.util.Map<String, Segment> SEGMENTS =
            new java.util.HashMap<String, Segment>();

    /**
     * Tope de tamaño de un mensaje reensamblado.
     *
     * <p>Antes eran 1 MB por ensamblado: 256 ensamblados a la vez podían
     * reservar 256 MB con solo mandar fragmentos por el puerto 5123. Ningún
     * mensaje real del juego se acerca a este tope.</p>
     */
    private static final int MAX_SEGMENT_BYTES = 512 * 1024;

    /** Tope de memoria de los ensamblados pendientes (bytes declarados). */
    private static final int MAX_PENDING_BYTES = 4 * 1024 * 1024;

    /** Tope de ensamblados a la vez (antes 256). */
    private static final int MAX_SEGMENTS = 64;

    /** Bytes reservados por los ensamblados pendientes. */
    private static int pendingBytes;

    /** Un mensaje partido en varios paquetes. */
    private static final class Segment {
        final byte[] data;
        /** Bytes ya recibidos: un fragmento repetido no cuenta dos veces. */
        final java.util.BitSet seen;
        int written;
        /** Última vez que llegó un trozo: los ensamblados viejos se descartan. */
        long lastSeen;

        Segment(int total) {
            data = new byte[total];
            seen = new java.util.BitSet(total);
        }

        /**
         * Copia el trozo y devuelve cuántos de sus bytes eran nuevos.
         *
         * <p>{@code written += bytes} a ciegas daba por completo un mensaje
         * con fragmentos repetidos o solapados y se decodificaba basura.</p>
         */
        int write(byte[] source, int sourceOffset, int offset, int length) {
            int before = seen.cardinality();
            System.arraycopy(source, sourceOffset, data, offset, length);
            seen.set(offset, offset + length);
            return seen.cardinality() - before;
        }
    }

    /**
     * Mensajes que no se pudieron deserializar: tipo y primeros bytes.
     *
     * <p>Se conserva la vista pública ordenada de siempre, pero envuelta en
     * {@link java.util.Collections#synchronizedMap}: la escriben varios hilos
     * (el decodificador puede correr en el hilo de captura y en el de la
     * interfaz) y el {@code TreeMap} desnudo no era seguro. Para iterarla hay
     * que sincronizar sobre el propio mapa, como con cualquier mapa
     * sincronizado.</p>
     */
    public static final java.util.Map<String, Integer> dropped =
            java.util.Collections.synchronizedMap(
                    new java.util.TreeMap<String, Integer>());

    /**
     * Tope de entradas del mapa {@link #dropped}.
     *
     * <p>Es solo diagnóstico: un flujo corrupto podía inventar claves sin
     * límite durante toda la sesión y hacerlo crecer sin fin. Al llegar al
     * tope se siguen contando las claves que ya existen, pero no se añaden
     * nuevas hasta el siguiente {@link #reset()}.</p>
     */
    private static final int MAX_DROPPED = 4096;

    private static void drop(int type, byte[] data, int offset) {
        StringBuilder head = new StringBuilder();
        for (int i = 0; i < 16 && offset + i < data.length; i++) {
            head.append(String.format("%02x", data[offset + i] & 0xff));
        }
        String key = "t" + type + " " + head;
        // containsKey+put no es atómico aunque el mapa esté sincronizado.
        synchronized (dropped) {
            Integer previous = dropped.get(key);
            if (previous != null) {
                dropped.put(key, Integer.valueOf(previous.intValue() + 1));
                return;
            }
            if (dropped.size() >= MAX_DROPPED) {
                return; // mapa de diagnóstico lleno: no se añaden claves nuevas
            }
            dropped.put(key, Integer.valueOf(1));
        }
    }

    private PhotonDecoder() {
    }

    /** Decodifica todos los paquetes Photon contenidos en un datagrama UDP. */
    public static List<PhotonMessage> parse(byte[] payload) {
        List<PhotonMessage> out = new ArrayList<PhotonMessage>();
        if (payload == null || payload.length < 12) {
            return out;
        }
        try {
            cleanupSegments();
            int offset = 0;
            while (offset + 12 <= payload.length) {
                int flags = payload[offset + 2] & 0xff;
                if (flags == 1) {
                    // Paquete cifrado: no se puede interpretar sin la clave.
                    break;
                }
                int packetOffset = offset + 12;
                int count = payload[offset + 3] & 0xff;
                // Identidad de la conexión para reensamblar fragmentos sin
                // mezclar dos conexiones (mismo criterio que la referencia).
                int peerId = ((payload[offset] & 0xff) << 8)
                        | (payload[offset + 1] & 0xff);
                int challenge = readInt(payload, offset + 8);
                boolean parsed = false;
                int current = packetOffset;
                for (int i = 0; i < count; i++) {
                    if (current < 0 || current + 12 > payload.length) {
                        parsed = false;
                        break;
                    }
                    int length = readInt(payload, current + 4);
                    // Aritmética en long: una longitud cercana a 2^31 desbordaba
                    // current + length a negativo y esquivaba el chequeo.
                    if (length < 12 || (long) current + length > payload.length) {
                        parsed = false;
                        break;
                    }
                    int type = payload[current] & 0xff;
                    if (type == 6) {
                        PhotonMessage message = reliable(payload, current + 12,
                                length - 12);
                        if (message != null) {
                            out.add(message);
                        }
                    } else if (type == 7) {
                        // SendUnreliable: 4 bytes de secuencia y luego el mensaje.
                        PhotonMessage message = reliable(payload, current + 16,
                                length - 16);
                        if (message != null) {
                            out.add(message);
                        }
                    } else if (type == 8) {
                        // SendFragment: el mensaje viene partido en varios
                        // paquetes (así llegan los grandes: mercado, eventos).
                        fragment(payload, current + 12, length - 12, peerId,
                                challenge, payload[current + 1] & 0xff, out);
                    }
                    current += length;
                    parsed = true;
                }
                if (!parsed) {
                    break;
                }
                offset = current;
            }
        } catch (RuntimeException malformed) {
            // Un datagrama corrupto no debe matar el hilo de captura: se
            // devuelve lo decodificado hasta el fallo y se sigue con el resto.
        }
        return out;
    }

    private static int readInt(byte[] data, int offset) {
        return ((data[offset] & 0xff) << 24) | ((data[offset + 1] & 0xff) << 16)
                | ((data[offset + 2] & 0xff) << 8) | (data[offset + 3] & 0xff);
    }

    /**
     * Reensambla un paquete fragmentado y, cuando está completo, lo decodifica.
     *
     * <p>Formato (referencia PhotonPackageParser): tras la cabecera del comando
     * vienen {@code startSequence}, {@code fragmentCount}, {@code fragmentNumber},
     * {@code totalLength} y {@code fragmentOffset}, y luego los bytes del trozo.</p>
     */
    private static synchronized void fragment(byte[] data, int offset, int length,
                                              int peerId, int challenge, int channel,
                                              List<PhotonMessage> out) {
        if (length < 20) {
            return;
        }
        int start = readInt(data, offset);
        int fragmentCount = readInt(data, offset + 4);
        int fragmentNumber = readInt(data, offset + 8);
        int total = readInt(data, offset + 12);
        int fragmentOffset = readInt(data, offset + 16);
        int bytes = length - 20;
        // Los topes y rangos salen de la referencia: un fragmento raro se
        // descarta aquí y no puede envenenar el ensamblado. La suma va en long:
        // un fragmentOffset cercano a 2^31 desbordaba y esquivaba el rango.
        if (total <= 0 || total > MAX_SEGMENT_BYTES || fragmentCount <= 0
                || fragmentCount > 16 * 1024 || fragmentNumber < 0
                || fragmentNumber >= fragmentCount || fragmentOffset < 0
                || (long) fragmentOffset + bytes > total || bytes < 0) {
            return;
        }
        String key = peerId + "|" + challenge + "|" + channel + "|" + start;
        if (fragmentNumber == 0) {
            // El fragmento 0 marca el comienzo de un mensaje: si la secuencia
            // se reutiliza dentro de los 15 s, el ensamblado viejo se descarta
            // para que sus trozos no se mezclen con los nuevos.
            Segment stale = SEGMENTS.remove(key);
            if (stale != null) {
                pendingBytes -= stale.data.length;
            }
        }
        Segment segment = SEGMENTS.get(key);
        if (segment != null && segment.data.length != total) {
            // Misma identidad con otro tamaño declarado: es otro mensaje, no
            // el de antes. Copiar con el total viejo lanzaba
            // ArrayIndexOutOfBounds y se perdía el datagrama entero.
            SEGMENTS.remove(key);
            pendingBytes -= segment.data.length;
            segment = null;
        }
        if (segment == null) {
            if (!reserve(total)) {
                return;
            }
            segment = new Segment(total);
            pendingBytes += total;
            SEGMENTS.put(key, segment);
        }
        segment.lastSeen = System.currentTimeMillis();
        segment.written += segment.write(data, offset + 20, fragmentOffset, bytes);
        if (segment.written >= total) {
            SEGMENTS.remove(key);
            pendingBytes -= segment.data.length;
            PhotonMessage message = reliable(segment.data, 0, segment.data.length);
            if (message != null) {
                out.add(message);
            }
        }
    }

    /**
     * Hace sitio para un ensamblado nuevo desalojando los más viejos.
     *
     * <p>Sin este tope, un atacante (o un flujo roto) que abriera ensamblados
     * sin completarlos llenaba la memoria del proceso.</p>
     *
     * @return {@code false} si ni siquiera cabe y no se reserva nada
     */
    private static boolean reserve(int total) {
        while (pendingBytes + total > MAX_PENDING_BYTES && !SEGMENTS.isEmpty()) {
            evictOldest();
        }
        return pendingBytes + total <= MAX_PENDING_BYTES;
    }

    /** Saca el ensamblado que lleva más tiempo sin recibir un trozo. */
    private static void evictOldest() {
        String oldestKey = null;
        long oldest = Long.MAX_VALUE;
        java.util.Iterator<java.util.Map.Entry<String, Segment>> entries =
                SEGMENTS.entrySet().iterator();
        while (entries.hasNext()) {
            java.util.Map.Entry<String, Segment> entry = entries.next();
            if (entry.getValue().lastSeen < oldest) {
                oldest = entry.getValue().lastSeen;
                oldestKey = entry.getKey();
            }
        }
        if (oldestKey != null) {
            Segment removed = SEGMENTS.remove(oldestKey);
            if (removed != null) {
                pendingBytes -= removed.data.length;
            }
        }
    }

    /**
     * Descarta ensamblados a medio hacer que ya no van a completarse.
     *
     * <p>Sin esto, un fragmento perdido dejaba su {@link Segment} en memoria
     * para siempre y, peor, una secuencia reutilizada heredaba los trozos
     * viejos. El cliente de referencia expira a los 15 segundos y limita el
     * número de ensamblados pendientes; aquí se hace lo mismo.</p>
     */
    private static synchronized void cleanupSegments() {
        long now = System.currentTimeMillis();
        java.util.Iterator<Segment> values = SEGMENTS.values().iterator();
        while (values.hasNext()) {
            Segment segment = values.next();
            if (now - segment.lastSeen > 15000L) {
                pendingBytes -= segment.data.length;
                values.remove();
            }
        }
        while (SEGMENTS.size() > MAX_SEGMENTS) {
            evictOldest();
        }
    }

    /**
     * Vacía los ensamblados pendientes al empezar una captura.
     *
     * <p>Antes {@code SEGMENTS} sobrevivía entre capturas: la memoria que
     * reservó una sesión anterior seguía ocupada (y sus trozos podían
     * mezclarse con los de la nueva).</p>
     */
    public static synchronized void reset() {
        SEGMENTS.clear();
        pendingBytes = 0;
        // El diagnóstico es de la captura anterior: sus claves no deben dejar
        // el mapa lleno (ni sobrevivir) en la siguiente.
        synchronized (dropped) {
            dropped.clear();
        }
    }

    private static PhotonMessage reliable(byte[] data, int offset, int length) {
        if (length < 3) {
            return null;
        }
        try {
            // data[offset] es el byte de señal (0xF3) y no se necesita leerlo:
            // el tipo de mensaje va DESPUÉS. Aquí había un `data[offset] &= 0xff`
            // que no hacía nada (byte & 0xff cabe otra vez en un byte).
            int type = data[offset + 1] & 0xff;
            Protocol18 stream = new Protocol18(data, offset + 2, length - 2);
            PhotonMessage message = new PhotonMessage();
            message.type = type;
            message.rawHead = head(data, offset, length);
            if (type == TYPE_OPERATION_RESPONSE) {
                Protocol18.OperationResponse response = new Protocol18.OperationResponse();
                response.opCode = stream.u8() & 0xff;
                try {
                    response.returnCode = stream.i16();
                } catch (RuntimeException error) {
                    message.opCode = response.opCode;
                    return message;
                }
                int debugType = stream.u8() & 0xff;
                Object debug = stream.value(debugType);
                response.debug = debug instanceof String ? (String) debug : "";
                response.params = stream.parameters();
                message.opCode = code(response.params, 253, response.opCode);
                message.responseCode = response.returnCode;
                message.params = response.params;
                return message;
            }
            if (type == TYPE_OPERATION_REQUEST) {
                int op = stream.u8() & 0xff;
                message.params = stream.parameters();
                message.opCode = code(message.params, 253, op);
                return message;
            }
            if (type == TYPE_EVENT) {
                int headerCode = stream.u8() & 0xff;
                try {
                    message.params = stream.parameters();
                } catch (RuntimeException error) {
                    message.params = null;
                }
                // El código de verdad de Albion viaja en parameters[252], no en
                // el byte de cabecera (que vale 1 en todos los eventos; solo los
                // Move llegan con cabecera 3 y sin 252). Es un short: hay
                // eventos con código mayor que 255.
                message.eventCode = code(message.params, 252, headerCode);
                return message;
            }
        } catch (RuntimeException error) {
            AppLog.failure("PhotonDecoder", "PhotonDecoder#reliable", error);
            // mensaje mal formado: se apunta para poder arreglarlo
            drop(data[offset + 1] & 0xff, data, offset + 2);
        }
        return null;
    }

    /** Primeros bytes del mensaje en hexadecimal, para el registro. */
    private static String head(byte[] data, int offset, int length) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < 16 && i < length && offset + i < data.length; i++) {
            out.append(String.format("%02x", data[offset + i] & 0xff));
        }
        return out.toString();
    }

    /**
     * Código real de Albion dentro de la tabla de parámetros.
     *
     * <p>En Albion el byte de código del mensaje Photon no es el código de la
     * operación ni del evento: llega fijo a 1 (y a 3 en los Move, que no traen
     * parámetro 252). El código auténtico se manda como parámetro:
     * {@code 252} en los eventos y {@code 253} en las operaciones, tanto
     * peticiones como respuestas. Se lee con la cabecera como respaldo para no
     * perder los mensajes que no lo traigan.</p>
     */
    private static int code(java.util.Map<Integer, Object> params, int key, int fallback) {
        if (params == null) {
            return fallback;
        }
        Object value = params.get(Integer.valueOf(key));
        if (value instanceof Number) {
            int code = ((Number) value).intValue();
            // El 252/253 es un short con signo; un código alto podría llegar
            // negativo. Se recompone sin signo.
            return code < 0 ? (code & 0xffff) : code;
        }
        return fallback;
    }
}

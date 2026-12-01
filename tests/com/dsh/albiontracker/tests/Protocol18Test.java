package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.data.photon.PhotonDecoder;
import com.dsh.albiontracker.data.photon.PhotonMessage;

import java.io.ByteArrayOutputStream;
import java.util.List;

/**
 * Deserializador Protocol18: listas y anidamiento.
 *
 * <p>{@code Protocol18} es package-private, así que se ejercita por la API
 * pública que lo usa: {@link PhotonDecoder#parse(byte[])}. En el formato, una
 * lista declara su cuenta antes de los elementos; si esa cuenta se reservaba
 * sin mirar los bytes que quedaban, un datagrama corrupto con listas anidadas
 * podía pedir mucha memoria y acabar en {@code OutOfMemoryError} (un
 * {@code Error} que la ruta de decodificación no captura). También un
 * anidamiento sin límite reventaba la pila con {@code StackOverflowError}.</p>
 *
 * <p>Ahora una cuenta mayor que los bytes restantes y un anidamiento de más de
 * 64 niveles se rechazan como mensaje mal formado: el paquete se descarta pero
 * el proceso sigue. Esta prueba fija ese comportamiento con paquetes Photon
 * mínimos.</p>
 */
final class Protocol18Test {

    private Protocol18Test() {
    }

    static void run() {
        Check.group("Photon: listas y anidamiento de Protocol18");
        validList();
        listLongerThanPayload();
        tooDeep();
    }

    /** Una lista normal (tipo 68) se decodifica con sus valores. */
    private static void validList() {
        ByteArrayOutputStream value = new ByteArrayOutputStream();
        writeAll(value, leb128(3));
        writeShort(value, 10);
        writeShort(value, 20);
        writeShort(value, 30);
        PhotonMessage message = first(packet(PhotonDecoder.TYPE_EVENT,
                eventBody(1, 1, entry(1, 68, value.toByteArray()))));
        Check.ok(message != null, "el evento con lista válida se decodifica");
        Object param = message == null || message.params == null
                ? null : message.params.get(Integer.valueOf(1));
        Check.ok(param instanceof List, "el parámetro de tipo lista llega como List");
        if (!(param instanceof List)) {
            return;
        }
        List<?> list = (List<?>) param;
        Check.eqNum("la lista conserva su tamaño", 3L, list.size());
        Check.eqNum("la lista conserva el primer valor", 10L,
                ((Number) list.get(0)).longValue());
    }

    /**
     * Una lista que dice tener 100.000 elementos con el paquete agotado se
     * rechaza: no se reserva la capacidad ni se itera sobre bytes que no hay.
     */
    private static void listLongerThanPayload() {
        ByteArrayOutputStream value = new ByteArrayOutputStream();
        value.write(64); // tipo de elemento: otra lista (anidamiento)
        writeAll(value, leb128(100000));
        PhotonMessage message = first(packet(PhotonDecoder.TYPE_EVENT,
                eventBody(1, 1, entry(1, 64, value.toByteArray()))));
        Check.ok(message != null, "la lista imposible no tira el proceso");
        Check.ok(message != null && message.params == null,
                "la cuenta mayor que los bytes restantes se descarta");
    }

    /** Más de 64 listas anidadas se cortan antes de desbordar la pila. */
    private static void tooDeep() {
        ByteArrayOutputStream value = new ByteArrayOutputStream();
        for (int i = 0; i < 100; i++) {
            value.write(64); // cada nivel es una lista cuyo único elemento es otra
            value.write(1);  // cuenta 1
        }
        PhotonMessage message = first(packet(PhotonDecoder.TYPE_EVENT,
                eventBody(1, 1, entry(1, 64, value.toByteArray()))));
        Check.ok(message != null, "el anidamiento excesivo no tira el proceso");
        Check.ok(message != null && message.params == null,
                "el anidamiento de más de 64 niveles se descarta");
    }

    // ------------------------------------------------------------------
    // Construcción de paquetes Photon mínimos (cabecera + comando + mensaje)
    // ------------------------------------------------------------------

    private static PhotonMessage first(byte[] datagram) {
        List<PhotonMessage> decoded = PhotonDecoder.parse(datagram);
        return decoded.isEmpty() ? null : decoded.get(0);
    }

    /** Datagrama Photon: cabecera, comando fiable y mensaje 0xF3. */
    private static byte[] packet(int type, byte[] body) {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        // Cabecera de paquete: peerId (2), flags, nº de comandos, timestamp, challenge.
        payload.write(0);
        payload.write(0);
        payload.write(0);
        payload.write(1);
        writeInt(payload, 1);
        writeInt(payload, 2);
        // Comando tipo 6 (SendReliable): canal, flags, reservado, longitud y secuencia.
        payload.write(6);
        payload.write(0);
        payload.write(0);
        payload.write(0);
        writeInt(payload, 12 + 2 + body.length);
        writeInt(payload, 1);
        // Mensaje: señal 0xF3 + tipo + cuerpo.
        payload.write(0xF3);
        payload.write(type);
        writeAll(payload, body);
        return payload.toByteArray();
    }

    /** EventData: byte de código de cabecera + tabla de parámetros. */
    private static byte[] eventBody(int headerCode, int count, byte[] entry) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(headerCode);
        out.write(count);
        writeAll(out, entry);
        return out.toByteArray();
    }

    /** Entrada de la tabla de parámetros: clave, tipo y valor. */
    private static byte[] entry(int key, int type, byte[] value) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(key);
        out.write(type);
        writeAll(out, value);
        return out.toByteArray();
    }

    /** LEB128 sin signo, como el que usa Protocol18 para las cuentas. */
    private static byte[] leb128(int value) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int raw = value;
        while ((raw & ~0x7F) != 0) {
            out.write((raw & 0x7F) | 0x80);
            raw >>>= 7;
        }
        out.write(raw);
        return out.toByteArray();
    }

    private static void writeShort(ByteArrayOutputStream out, int value) {
        out.write(value & 0xff);
        out.write((value >>> 8) & 0xff);
    }

    private static void writeInt(ByteArrayOutputStream out, int value) {
        out.write((value >>> 24) & 0xff);
        out.write((value >>> 16) & 0xff);
        out.write((value >>> 8) & 0xff);
        out.write(value & 0xff);
    }

    private static void writeAll(ByteArrayOutputStream out, byte[] data) {
        out.write(data, 0, data.length);
    }
}

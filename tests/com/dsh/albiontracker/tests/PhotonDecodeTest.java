package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.data.photon.PhotonDecoder;
import com.dsh.albiontracker.data.photon.PhotonMessage;

import java.io.ByteArrayOutputStream;
import java.util.List;

/**
 * Decodificación de los códigos y de los enteros de 64 bits.
 *
 * <p>Dos regresiones que dejaban la Actividad a cero con capturas reales:</p>
 * <ol>
 *   <li>El código de operación y de evento de Albion no va en el byte de
 *       cabecera del mensaje Photon (vale 1); viaja en los parámetros 253
 *       (operaciones) y 252 (eventos). El 252 es un short: hay eventos por
 *       encima de 255.</li>
 *   <li>Los {@code CompressedLong} (tipo 10) de .NET ocupan hasta 9 bytes; el
 *       lector de 32 bits cortaba con "count" y se perdía la tabla entera de
 *       parámetros, incluido el 252 del final.</li>
 * </ol>
 */
final class PhotonDecodeTest {

    private PhotonDecodeTest() {
    }

    static void run() {
        Check.group("Photon: códigos 252/253 y enteros de 64 bits");

        // --- EventCode en parameters[252] ---------------------------------
        byte[] fameParams = params(2,
                entry(1, 4, shortValue(2510)),
                entry(252, 4, shortValue(82)));
        PhotonMessage fame = first(message(4, eventBody(1, fameParams)));
        Check.ok(fame != null, "el evento se decodifica");
        Check.eqNum("UpdateFame: EventCode desde parameters[252]", 82L, fame.eventCode);
        Check.eqNum("el parser sigue viendo los parámetros", 2L, fame.params.size());

        // --- Move: sin 252, el código es la cabecera (3) -------------------
        PhotonMessage move = first(message(4, eventBody(3, params(1,
                entry(0, 10, compressedLong(1234567L))))));
        Check.ok(move != null, "el Move se decodifica");
        Check.eqNum("Move sin 252: se queda con la cabecera", 3L, move.eventCode);

        // --- CompressedLong de 64 bits antes del 252 ----------------------
        long ticks = 639310711496903508L;
        byte[] tickParams = params(3,
                entry(0, 10, compressedLong(1234899L)),
                entry(1, 10, compressedLong(ticks)),
                entry(252, 4, shortValue(82)));
        PhotonMessage longEvent = first(message(4, eventBody(1, tickParams)));
        Check.ok(longEvent != null, "el evento con long de 64 bits se decodifica");
        Check.eqNum("el 252 sigue llegando tras el long", 82L, longEvent.eventCode);
        Check.eqNum("el CompressedLong de 64 bits conserva su valor",
                ticks, ((Number) longEvent.params.get(Integer.valueOf(1))).longValue());

        // --- 252 con códigos altos y con short negativo -------------------
        PhotonMessage fame300 = first(message(4, eventBody(1, params(1,
                entry(252, 4, shortValue(300))))));
        Check.ok(fame300 != null, "el evento con 252 = 300 se decodifica");
        Check.eqNum("el 252 admite códigos por encima de 255", 300L, fame300.eventCode);

        PhotonMessage fameNegative = first(message(4, eventBody(1, params(1,
                entry(252, 4, shortValue(-1))))));
        Check.ok(fameNegative != null, "el evento con 252 negativo se decodifica");
        Check.eqNum("un 252 negativo se recompone sin signo (65535)",
                65535L, fameNegative.eventCode);

        // --- OperationResponse: código en 253 -----------------------------
        ByteArrayOutputStream response = new ByteArrayOutputStream();
        response.write(1);          // cabecera: siempre 1 en Albion
        writeShort(response, 0);    // returnCode
        response.write(8);          // debug: null
        writeAll(response, params(4,
                entry(0, 10, compressedLong(1234899L)),
                entry(2, 7, stringValue("Garakutax")),
                entry(8, 7, stringValue("4301")),
                entry(253, 4, shortValue(2))));
        PhotonMessage join = first(message(3, response.toByteArray()));
        Check.ok(join != null, "la respuesta se decodifica");
        Check.eqNum("Join: opCode desde parameters[253]", 2L, join.opCode);
        Check.ok("Garakutax".equals(join.params.get(Integer.valueOf(2))),
                "el nombre del Join (clave 2) se lee");
        Check.eqNum("el ObjectId del Join (clave 0) se lee",
                1234899L, ((Number) join.params.get(Integer.valueOf(0))).longValue());

        // --- OperationRequest: también 253 --------------------------------
        PhotonMessage moveRequest = first(message(2, requestBody(1, params(1,
                entry(253, 4, shortValue(300))))));
        Check.ok(moveRequest != null, "la petición se decodifica");
        Check.eqNum("el 253 también admite códigos por encima de 255",
                300L, moveRequest.opCode);
    }

    // ------------------------------------------------------------------
    // Construcción de paquetes Photon mínimos (cabecera + comando + mensaje)
    // ------------------------------------------------------------------

    private static PhotonMessage first(byte[] photonMessage) {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        // Cabecera de paquete Photon: peerId, flags, nº de comandos, timestamp, challenge.
        payload.write(0);
        payload.write(0);
        payload.write(0);
        payload.write(1);
        writeInt(payload, 1);
        writeInt(payload, 2);
        // Comando: tipo 6 (SendReliable), canal, flags, reservado, longitud, secuencia.
        int length = 12 + photonMessage.length;
        payload.write(6);
        payload.write(0);
        payload.write(0);
        payload.write(0);
        writeInt(payload, length);
        writeInt(payload, 1);
        writeAll(payload, photonMessage);
        List<PhotonMessage> decoded = PhotonDecoder.parse(payload.toByteArray());
        return decoded.isEmpty() ? null : decoded.get(0);
    }

    /** Señal 0xF3 + tipo de mensaje + cuerpo. */
    private static byte[] message(int type, byte[] body) {
        byte[] out = new byte[2 + body.length];
        out[0] = (byte) 0xF3;
        out[1] = (byte) type;
        System.arraycopy(body, 0, out, 2, body.length);
        return out;
    }

    /** OperationRequest: byte de código de cabecera + tabla de parámetros. */
    private static byte[] requestBody(int headerOp, byte[] params) {
        byte[] out = new byte[1 + params.length];
        out[0] = (byte) headerOp;
        System.arraycopy(params, 0, out, 1, params.length);
        return out;
    }

    /** EventData: byte de código de cabecera + tabla de parámetros. */
    private static byte[] eventBody(int headerCode, byte[] params) {
        byte[] out = new byte[1 + params.length];
        out[0] = (byte) headerCode;
        System.arraycopy(params, 0, out, 1, params.length);
        return out;
    }

    /** Tabla de parámetros: cuenta + (clave, tipo, valor) por entrada. */
    private static byte[] params(int count, byte[]... entries) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(count);
        for (int i = 0; i < entries.length; i++) {
            writeAll(out, entries[i]);
        }
        return out.toByteArray();
    }

    private static byte[] entry(int key, int type, byte[] value) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(key);
        out.write(type);
        writeAll(out, value);
        return out.toByteArray();
    }

    private static byte[] shortValue(int value) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeShort(out, value);
        return out.toByteArray();
    }

    private static byte[] stringValue(String value) {
        byte[] raw;
        try {
            raw = value.getBytes("UTF-8");
        } catch (java.io.UnsupportedEncodingException impossible) {
            raw = value.getBytes();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(raw.length);
        writeAll(out, raw);
        return out.toByteArray();
    }

    /** CompressedLong: LEB128 sin signo del zigzag de 64 bits. */
    private static byte[] compressedLong(long value) {
        long raw = (value << 1) ^ (value >> 63);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while ((raw & ~0x7FL) != 0L) {
            out.write((int) (raw & 0x7F) | 0x80);
            raw >>>= 7;
        }
        out.write((int) raw);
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

package com.dsh.albiontracker.data.photon;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Deserializador Protocol18 (formato actual de Albion).
 * Basado en el núcleo abierto AFMDataClientCore (licencia del proyecto).
 */
final class Protocol18 {

    private static final Charset UTF8 = Charset.forName("UTF-8");

    /**
     * Profundidad máxima de anidamiento aceptada.
     *
     * <p>El formato es recursivo (parámetros dentro de parámetros, diccionarios
     * dentro de valores) y un datagrama corrupto puede encadenar miles de
     * niveles: 32 KB dan del orden de 8.000. Un {@link StackOverflowError} es
     * un {@code Error}, no lo captura ningún {@code catch (RuntimeException)}
     * de la ruta y se lleva por delante el proceso entero. Los mensajes reales
     * del juego no pasan de 3-4 niveles, así que 64 es margen de sobra.</p>
     */
    private static final int MAX_DEPTH = 64;

    /** Nivel de anidamiento actual; lo lleva {@link #value(int)}. */
    private int depth;

    private final ByteBuffer buf;

    Protocol18(byte[] data, int offset, int length) {
        buf = ByteBuffer.wrap(data, offset, length).slice().order(ByteOrder.LITTLE_ENDIAN);
    }

    int remaining() {
        return buf.remaining();
    }

    byte u8() {
        return buf.get();
    }

    short i16() {
        return buf.getShort();
    }

    int i32() {
        return buf.getInt();
    }

    /** LEB128 sin signo de 32 bits (tamaños, cuentas y cadenas). */
    int count() {
        int result = 0;
        int shift = 0;
        while (true) {
            int b = buf.get() & 0xff;
            result |= (b & 0x7f) << shift;
            if ((b & 0x80) == 0) {
                break;
            }
            shift += 7;
            if (shift > 28) {
                throw new IllegalArgumentException("count");
            }
        }
        return result;
    }

    /**
     * Cuenta de elementos de una lista, acotada a los bytes que quedan.
     *
     * <p>El tope absoluto de la capacidad (4096) no basta: un datagrama de
     * 65 KB con listas anidadas del tipo 64 podía reservar 32 KB por nivel y
     * disparar cientos de MB hasta un {@code OutOfMemoryError} (que es un
     * {@code Error} y no lo captura {@code reliable()}). Cada elemento de las
     * listas de este formato consume al menos un byte, así que una cuenta
     * mayor que {@link ByteBuffer#remaining()} es un paquete corrupto y se
     * rechaza antes de reservar nada.</p>
     */
    private int listCount() {
        int n = count();
        if (n < 0) {
            throw new IllegalArgumentException("cuenta negativa: " + n);
        }
        if (n > buf.remaining()) {
            throw new IllegalArgumentException("lista de " + n + " elementos con "
                    + buf.remaining() + " bytes disponibles");
        }
        return n;
    }

    /** Capacidad inicial de una lista: ni el tope ni más que los bytes restantes. */
    private int listCapacity(int n) {
        return Math.min(n, Math.min(4096, buf.remaining()));
    }

    /**
     * LEB128 sin signo de 64 bits.
     *
     * <p>Hace falta para los valores de 64 bits: el tipo 10 (CompressedLong) y
     * las listas del 74. Los ticks de .NET que manda el juego ocupan 9 bytes;
     * con el lector de 32 bits el acumulador pasaba de 28 bits, lanzaba
     * {@code IllegalArgumentException("count")} y se perdía <b>toda</b> la
     * tabla de parámetros del mensaje. Como el 252 (el EventCode) va al final,
     * el evento se quedaba sin código y se descartaba entero. En las capturas
     * reales eso ocultaba, entre otros, los eventos de fama (82).</p>
     */
    long countLong() {
        long result = 0L;
        int shift = 0;
        while (true) {
            int b = buf.get() & 0xff;
            result |= (long) (b & 0x7f) << shift;
            if ((b & 0x80) == 0) {
                break;
            }
            shift += 7;
            if (shift > 63) {
                throw new IllegalArgumentException("count");
            }
        }
        return result;
    }

    String string() {
        int length = count();
        if (length <= 0) {
            return "";
        }
        if (length > buf.remaining()) {
            throw new IllegalArgumentException("cadena de " + length
                    + " bytes con " + buf.remaining() + " disponibles");
        }
        byte[] raw = new byte[length];
        buf.get(raw);
        return new String(raw, UTF8);
    }

    Map<Integer, Object> parameters() {
        int size = u8() & 0xff;
        Map<Integer, Object> map = new LinkedHashMap<Integer, Object>();
        for (int i = 0; i < size && buf.remaining() >= 2; i++) {
            int key = u8() & 0xff;
            int type = u8() & 0xff;
            map.put(key, value(type));
        }
        return map;
    }

    /**
     * Lee un valor del flujo, con tope de anidamiento.
     *
     * <p>Envoltorio de {@link #valueAt(int)}: cuenta niveles y corta con
     * {@link IllegalArgumentException} (que sí capturan los parsers) antes de
     * que la pila reviente.</p>
     */
    Object value(int type) {
        if (depth >= MAX_DEPTH) {
            throw new IllegalArgumentException("anidamiento > " + MAX_DEPTH);
        }
        depth++;
        try {
            return valueAt(type);
        } finally {
            depth--;
        }
    }

    private Object valueAt(int type) {
        switch (type) {
            case 0:
            case 8:
                return null;
            case 2:
                return u8() != 0;
            case 3:
                return u8() & 0xff;
            case 4:
                return (int) i16();
            case 5:
                return buf.getFloat();
            case 6:
                return buf.getDouble();
            case 7:
                return string();
            case 9: {
                int raw = count();
                return (raw >>> 1) ^ -(raw & 1);
            }
            case 10: {
                long raw = countLong();
                return (raw >>> 1) ^ -(raw & 1L);
            }
            case 11:
                return u8() & 0xff;
            case 12:
                return -(u8() & 0xff);
            case 13:
                return (int) i16() & 0xffff;
            case 14:
                return -(((int) i16()) & 0xffff);
            case 15:
                return (long) (u8() & 0xff);
            case 16:
                return -(long) (u8() & 0xff);
            case 17:
                return (long) i16() & 0xffffL;
            case 18:
                return -(((long) i16()) & 0xffffL);
            case 19: {
                int custom = u8() & 0xff;
                return bytes(custom);
            }
            case 20:
            case 21:
                return dictionary();
            case 23:
                return objectArray();
            case 24: {
                int op = u8() & 0xff;
                return parameters();
            }
            case 25: {
                OperationResponse response = new OperationResponse();
                response.opCode = u8() & 0xff;
                response.returnCode = i16();
                int debugType = u8() & 0xff;
                Object debug = value(debugType);
                response.debug = debug instanceof String ? (String) debug : "";
                response.params = parameters();
                return response;
            }
            case 26: {
                u8();
                return parameters();
            }
            case 27:
                return Boolean.FALSE;
            case 28:
                return Boolean.TRUE;
            case 29:
                return 0;
            case 30:
                return 0;
            case 31:
                return 0L;
            case 32:
                return 0f;
            case 33:
                return 0d;
            case 34:
                return 0;
            case 64: {
                int elementType = u8() & 0xff;
                int n = listCount();
                List<Object> list = new ArrayList<Object>(listCapacity(n));
                for (int i = 0; i < n && buf.remaining() > 0; i++) {
                    int before = buf.remaining();
                    list.add(value(elementType));
                    // Los tipos 0/8/27-34 y los desconocidos no consumen bytes:
                    // sin esta guarda un paquete corrupto iteraba millones de
                    // veces añadiendo nulls (hang + OOM).
                    if (buf.remaining() >= before) {
                        break;
                    }
                }
                return list;
            }
            case 66: {
                int n = listCount();
                List<Object> list = new ArrayList<Object>(listCapacity(n));
                byte[] raw = raw(n);
                for (int i = 0; i < n && i < raw.length; i++) {
                    list.add(raw[i] != 0);
                }
                return list;
            }
            case 67:
                return raw(count());
            case 68: {
                int n = listCount();
                List<Object> list = new ArrayList<Object>(listCapacity(n));
                for (int i = 0; i < n && buf.remaining() >= 2; i++) {
                    list.add((int) i16());
                }
                return list;
            }
            case 69: {
                int n = listCount();
                List<Object> list = new ArrayList<Object>(listCapacity(n));
                for (int i = 0; i < n && buf.remaining() >= 4; i++) {
                    list.add(buf.getFloat());
                }
                return list;
            }
            case 70: {
                int n = listCount();
                List<Object> list = new ArrayList<Object>(listCapacity(n));
                for (int i = 0; i < n && buf.remaining() >= 8; i++) {
                    list.add(buf.getDouble());
                }
                return list;
            }
            case 71: {
                int n = listCount();
                List<Object> list = new ArrayList<Object>(listCapacity(n));
                for (int i = 0; i < n && buf.remaining() > 0; i++) {
                    list.add(string());
                }
                return list;
            }
            case 73: {
                int n = listCount();
                List<Object> list = new ArrayList<Object>(listCapacity(n));
                for (int i = 0; i < n && buf.remaining() > 0; i++) {
                    int raw = count();
                    list.add((raw >>> 1) ^ -(raw & 1));
                }
                return list;
            }
            case 74: {
                int n = listCount();
                List<Object> list = new ArrayList<Object>(listCapacity(n));
                for (int i = 0; i < n && buf.remaining() > 0; i++) {
                    long raw = countLong();
                    list.add((raw >>> 1) ^ -(raw & 1L));
                }
                return list;
            }
            case 83: {
                int customType = u8() & 0xff;
                int n = listCount();
                List<Object> list = new ArrayList<Object>(listCapacity(n));
                for (int i = 0; i < n && buf.remaining() > 0; i++) {
                    int size = count();
                    list.add(raw(size));
                }
                return list;
            }
            case 84: {
                int keyType = u8() & 0xff;
                int valueType = u8() & 0xff;
                if (valueType == 64) {
                    u8();
                    valueType = 0;
                }
                int n = listCount();
                List<Object> list = new ArrayList<Object>(listCapacity(n));
                for (int i = 0; i < n && buf.remaining() > 0; i++) {
                    int before = buf.remaining();
                    Object key = keyType == 0 ? value(0) : value(keyType);
                    Object val = valueType == 0 ? value(0) : value(valueType);
                    Map<Object, Object> entry = new LinkedHashMap<Object, Object>();
                    entry.put(key, val);
                    list.add(entry);
                    if (buf.remaining() >= before) {
                        break;
                    }
                }
                return list;
            }
            case 85: {
                int n = listCount();
                List<Object> list = new ArrayList<Object>(listCapacity(n));
                for (int i = 0; i < n && buf.remaining() > 0; i++) {
                    int before = buf.remaining();
                    list.add(value(0));
                    list.add(value(0));
                    if (buf.remaining() >= before) {
                        break;
                    }
                }
                return list;
            }
            default:
                if (type >= 0x80 && type <= 0xe4) {
                    return bytes(type - 0x80);
                }
                return null;
        }
    }

    private Object dictionary() {
        int keyType = u8() & 0xff;
        int valueType = u8() & 0xff;
        if (valueType == 64) {
            u8();
            valueType = 0;
        }
        int n = count();
        Map<Object, Object> map = new LinkedHashMap<Object, Object>();
        for (int i = 0; i < n && buf.remaining() > 0; i++) {
            int before = buf.remaining();
            Object key = keyType == 0 ? value(0) : value(keyType);
            Object val = valueType == 0 ? value(0) : value(valueType);
            if (key != null) {
                map.put(key, val);
            }
            if (buf.remaining() >= before) {
                break;
            }
        }
        return map;
    }

    private List<Object> objectArray() {
        int n = count();
        List<Object> list = new ArrayList<Object>(Math.min(n, 4096));
        for (int i = 0; i < n; i++) {
            int type = u8() & 0xff;
            list.add(value(type));
        }
        return list;
    }

    private byte[] bytes(int customType) {
        int size = count();
        return raw(size);
    }

    private byte[] raw(int size) {
        if (size <= 0) {
            return new byte[0];
        }
        size = Math.min(size, buf.remaining());
        byte[] out = new byte[size];
        buf.get(out);
        return out;
    }

    /** Respuesta de operación ya deserializada. */
    static final class OperationResponse {
        int opCode;
        int returnCode;
        String debug = "";
        Map<Integer, Object> params;
    }
}

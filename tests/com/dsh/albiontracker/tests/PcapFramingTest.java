package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.data.photon.PcapStream;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Enmarcado del volcado que manda PCAPdroid por UDP.
 *
 * <p>Regresión del fallo que dejó una captura de 3,36 MB sin decodificar ni un
 * paquete: las versiones 2.0 y posteriores, con el exportador UDP, <b>no
 * mandan la cabecera global de 24 bytes</b>; el flujo empieza directamente por
 * un registro (16 bytes + paquete). El parser exigía el magic y descartaba
 * todo con "magic inválido".</p>
 */
final class PcapFramingTest {

    private PcapFramingTest() {
    }

    static void run() {
        Check.group("Enmarcado del pcap (PCAPdroid)");

        // 1. pcap clásico: cabecera global + registro + trama Ethernet.
        byte[] classic = classicPcap();
        PcapStream a = new PcapStream();
        a.feed(classic);
        Check.eqNum("pcap con cabecera global: 1 paquete", 1L, a.packetCount());

        // 2. Flujo sin cabecera global (PCAPdroid 2.0+, IP directo).
        byte[] bare = bareStream();
        PcapStream b = new PcapStream();
        b.feed(bare);
        Check.eqNum("flujo sin cabecera global (IP directo): 1 paquete",
                1L, b.packetCount());

        // 3. El mismo flujo troceado, como llega por UDP.
        PcapStream c = new PcapStream();
        int cut = 0;
        while (cut < bare.length) {
            int size = Math.min(7, bare.length - cut);
            byte[] piece = new byte[size];
            System.arraycopy(bare, cut, piece, 0, size);
            c.feed(piece);
            cut += size;
        }
        Check.eqNum("el mismo flujo troceado en trozos de 7 bytes", 1L, c.packetCount());

        // 4. Basura: se sigue rechazando.
        PcapStream d = new PcapStream();
        byte[] garbage = new byte[64];
        for (int i = 0; i < garbage.length; i++) {
            garbage[i] = (byte) (i * 7 + 3);
        }
        d.feed(garbage);
        Check.eqNum("basura no se parsea como paquetes", 0L, d.packetCount());
    }

    /** Registro con IP directo (sin Ethernet) y su UDP al puerto del juego. */
    private static byte[] bareStream() {
        byte[] packet = udpPacket();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteBuffer header = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);
        header.putInt(0x6b010b84);      // segundos
        header.putInt(123456);          // microsegundos
        header.putInt(packet.length);   // incl_len
        header.putInt(packet.length);   // orig_len
        out.write(header.array(), 0, 16);
        out.write(packet, 0, packet.length);
        return out.toByteArray();
    }

    /** pcap clásico con trama Ethernet alrededor del mismo paquete UDP. */
    private static byte[] classicPcap() {
        byte[] packet = udpPacket();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteBuffer global = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        global.putInt(0xa1b2c3d4);
        global.putShort((short) 2);     // version mayor
        global.putShort((short) 4);     // version menor
        global.putInt(0);               // thiszone
        global.putInt(0);               // sigfigs
        global.putInt(65535);           // snaplen
        global.putInt(1);               // DLT_EN10MB
        out.write(global.array(), 0, 24);

        byte[] ethernet = new byte[14];
        ethernet[12] = 0x08;
        ethernet[13] = 0x00;

        ByteBuffer record = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);
        record.putInt(0x6b010b84);
        record.putInt(123456);
        record.putInt(ethernet.length + packet.length);
        record.putInt(ethernet.length + packet.length);
        out.write(record.array(), 0, 16);
        out.write(ethernet, 0, ethernet.length);
        out.write(packet, 0, packet.length);
        return out.toByteArray();
    }

    /** IPv4 + UDP al 5056 con 24 bytes de carga. */
    private static byte[] udpPacket() {
        int payload = 24;
        int udpLength = 8 + payload;
        int total = 20 + udpLength;
        ByteBuffer out = ByteBuffer.allocate(total).order(ByteOrder.BIG_ENDIAN);
        out.put((byte) 0x45);           // IPv4, IHL 5
        out.put((byte) 0);
        out.putShort((short) total);
        out.putShort((short) 0x108f);   // id
        out.putShort((short) 0x4000);   // flags
        out.put((byte) 64);             // TTL
        out.put((byte) 17);             // UDP
        out.putShort((short) 0);        // checksum
        out.putInt(0x0ad7ad01);         // origen
        out.putInt(0x0ad7ad02);         // destino
        out.putShort((short) 42138);    // puerto origen
        out.putShort((short) 5056);     // puerto destino (juego)
        out.putShort((short) udpLength);
        out.putShort((short) 0);
        for (int i = 0; i < payload; i++) {
            out.put((byte) i);
        }
        return out.array();
    }
}

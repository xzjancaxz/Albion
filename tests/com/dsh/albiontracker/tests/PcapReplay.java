package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.data.photon.PcapStream;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Herramienta: pasa un volcado {@code .pcap} por el parser y resume lo que saca.
 *
 * <p>Sirve para diagnosticar capturas sin el móvil. La batería automática se
 * ejecuta con {@code bash test.sh} ({@code :app:gateTest}); esa tarea compila
 * este archivo, pero no llama a {@code main} porque necesita un volcado. Para
 * reproducir una captura, invoca {@code PcapReplay.main} desde otra clase de
 * {@code tests/} con la ruta del archivo: el classpath lo aporta la tarea
 * {@code :app:gateCompileTests}.</p>
 */
public final class PcapReplay {

    private PcapReplay() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length < 1) {
            System.out.println("uso: PcapReplay <archivo.pcap>");
            System.exit(2);
            return;
        }
        File file = new File(args[0]);
        if (!file.isFile()) {
            System.out.println("no existe: " + file.getAbsolutePath());
            System.exit(2);
            return;
        }
        PcapStream stream = new PcapStream();
        InputStream in = new FileInputStream(file);
        try {
            byte[] buffer = new byte[65536];
            int read;
            while ((read = in.read(buffer)) > 0) {
                byte[] chunk = new byte[read];
                System.arraycopy(buffer, 0, chunk, 0, read);
                stream.feed(chunk);
            }
        } finally {
            in.close();
        }
        System.out.println("archivo:      " + file.getName() + " (" + file.length() + " bytes)");
        System.out.println("paquetes:     " + stream.packetCount());
        // Un archivo que no aporta ni un paquete no es un éxito: antes un .pcap
        // inválido acababa en "paquetes: 0" con código de salida 0.
        if (stream.packetCount() == 0) {
            System.out.println("error: el archivo no contiene paquetes Photon reconocibles");
            System.exit(1);
            return;
        }
        System.out.println("ofertas:      " + stream.orderCount());
        System.out.println("personaje:    " + (stream.character().length() == 0 ? "(sin datos)" : stream.character()));
        System.out.println("objectId:     " + (stream.objectId() == 0L ? "(sin datos)" : String.valueOf(stream.objectId())));
        System.out.println("ubicación:    " + (stream.location().length() == 0 ? "(sin datos)" : stream.location()));
        // Segundo argumento opcional: volcar las ofertas decodificadas a JSON.
        if (args.length > 1) {
            java.util.List<java.util.Map<String, Object>> orders = stream.takeOrders();
            StringBuilder json = new StringBuilder("[");
            for (int i = 0; i < orders.size(); i++) {
                java.util.Map<String, Object> o = orders.get(i);
                if (i > 0) {
                    json.append(',');
                }
                json.append("{\"itemId\":\"").append(o.get("itemId"))
                        .append("\",\"quality\":").append(o.get("quality"))
                        .append(",\"price\":").append(o.get("price"))
                        .append(",\"amount\":").append(o.get("amount"))
                        .append(",\"type\":\"").append(o.get("type")).append("\"}");
            }
            json.append(']');
            java.io.FileOutputStream out = new java.io.FileOutputStream(args[1]);
            try {
                out.write(json.toString().getBytes("UTF-8"));
            } finally {
                out.close();
            }
            System.out.println("ofertas volcadas: " + orders.size() + " -> " + args[1]);
        }
        String events = stream.eventSummary();
        System.out.println("eventos:      " + (events.length() == 0 ? "(ninguno)" : events));
        com.dsh.albiontracker.data.activity.ActivitySession activity = stream.activity();
        System.out.println("actividad:    plata=" + activity.silver()
                + " fama=" + activity.fameTotal()
                + " recogido=" + activity.gatheredUnits()
                + " botin=" + activity.lootUnits()
                + " mobs=" + activity.mobs()
                + " kills=" + activity.kills()
                + " muertes=" + activity.deaths());
        java.util.List<com.dsh.albiontracker.data.activity.ActivitySession.MobKill> kills =
                activity.mobKills();
        for (int i = 0; i < kills.size(); i++) {
            com.dsh.albiontracker.data.activity.ActivitySession.MobKill kill = kills.get(i);
            System.out.println("mob " + (i + 1) + ":         índice=" + kill.index
                    + " vida=" + (kill.maxHealth > 0 ? String.valueOf(kill.maxHealth) : "?")
                    + " daño=" + kill.damage + " golpes=" + kill.hits
                    + " fuentes=" + (kill.sources == null ? 0 : kill.sources.size()));
            for (int j = 0; kill.sources != null && j < kill.sources.size(); j++) {
                com.dsh.albiontracker.data.activity.ActivitySession.MobKill.Source source =
                        kill.sources.get(j);
                System.out.println("   fuente " + (j + 1) + ": "
                        + (source.self ? "TÚ" : (source.name.length() > 0 ? source.name
                        : "desconocido(" + source.objectId + ")"))
                        + " daño=" + source.damage + " golpes=" + source.hits);
            }
        }
    }
}

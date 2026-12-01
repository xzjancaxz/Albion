package com.dsh.albiontracker.tests;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Tabla de mapas que usa «Ubicación» en el Resumen.
 *
 * <p>El juego manda el id del mapa (p. ej. {@code 4308}) en el Join y en
 * ChangeCluster. {@code assets/mapas.txt} lo convierte en un nombre
 * ({@code id|nombre|tipo}|)}, generado del volcado público de mapas que usa
 * AFMDataClientCore. Sin esa tabla, «Ubicación» enseñaba el número.</p>
 */
final class MapIndexTest {

    private MapIndexTest() {
    }

    static void run() throws IOException {
        Check.group("Mapas (Ubicación)");

        List<String> lines = Fs.lines("assets/mapas.txt");
        Check.ok(lines.size() > 1000, "la tabla trae los mapas (" + lines.size() + ")");

        Map<String, String[]> table = new HashMap<String, String[]>();
        int bad = 0;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.trim().length() == 0) {
                continue;
            }
            String[] parts = line.split("\\|", -1);
            if (parts.length < 3 || parts[0].trim().length() == 0
                    || parts[1].trim().length() == 0) {
                bad++;
                continue;
            }
            table.put(parts[0].trim(), new String[]{parts[1].trim(), parts[2].trim()});
        }
        Check.eqNum("todas las líneas son id|nombre|tipo", 0L, bad);
        Check.ok(entry(table, "4308", "Whitebank Stream", "OpenWorld"),
                "4308 = Whitebank Stream (mundo abierto)");
        Check.ok(entry(table, "4301", "Fort Sterling Portal", "Hub"),
                "4301 = Fort Sterling Portal (ciudad)");
        Check.ok(entry(table, "0000", "Thetford", "Hub"),
                "0000 = Thetford");
        Check.ok(entry(table, "0007", "Thetford Market", "Hub"),
                "0007 = Thetford Market");
    }

    private static boolean entry(Map<String, String[]> table, String id,
                                 String name, String kind) {
        String[] entry = table.get(id);
        return entry != null && name.equals(entry[0]) && kind.equals(entry[1]);
    }
}

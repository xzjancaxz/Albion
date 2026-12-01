package com.dsh.albiontracker.tests;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Tabla índice numérico → id de objeto ({@code assets/item_index.txt}).
 *
 * <p>El juego manda un número en los eventos de recolección y botín; sin esta
 * tabla no se pueden poner nombres a lo recogido.</p>
 *
 * <p>Los valores esperados se derivan del propio asset: si se regenera con más
 * o menos entradas, la prueba sigue comprobando el parser y no un tamaño fijo.</p>
 */
final class ItemIndexTest {

    private static final String ASSET = "assets/item_index.txt";

    private ItemIndexTest() {
    }

    static void run() throws Exception {
        Check.group("Tabla de objetos (índice numérico)");

        // --- Parser ------------------------------------------------------
        Map<Integer, String> parsed = new HashMap<Integer, String>();
        com.dsh.albiontracker.data.ItemIndex.parse(new BufferedReader(new StringReader(
                "2888|T4_BAG\n" +
                        "0|INVALIDO\n" +
                        "9999|\n" +
                        "sin separador\n" +
                        "  42 | T4_CAPE  \n" +
                        "\n")), parsed);
        Check.eq("índice 2888 = T4_BAG", "T4_BAG", parsed.get(Integer.valueOf(2888)));
        Check.eq("se toleran espacios alrededor", "T4_CAPE", parsed.get(Integer.valueOf(42)));
        Check.eqNum("se descartan las líneas rotas", 2L, parsed.size());

        // --- Asset real --------------------------------------------------
        File file = new File(ASSET);
        Check.ok(file.isFile(), "existe " + ASSET);
        if (!file.isFile()) {
            return;
        }

        // Oráculo independiente: se lee el fichero con las mismas reglas del
        // formato (índice positivo | id no vacío) y se contrasta con el parser.
        List<String> lines = Fs.lines(ASSET);
        Map<Integer, String> expected = new HashMap<Integer, String>();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.trim().length() == 0) {
                continue;
            }
            int bar = line.indexOf('|');
            if (bar <= 0 || bar == line.length() - 1) {
                continue;
            }
            try {
                int index = Integer.parseInt(line.substring(0, bar).trim());
                String id = line.substring(bar + 1).trim();
                if (index > 0 && id.length() > 0) {
                    expected.put(Integer.valueOf(index), id);
                }
            } catch (NumberFormatException notANumber) {
                // Línea rota: el parser también la salta.
            }
        }
        Check.ok(!expected.isEmpty(), "el asset tiene entradas válidas ("
                + expected.size() + ")");

        Map<Integer, String> real = new HashMap<Integer, String>();
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), "UTF-8"));
        try {
            com.dsh.albiontracker.data.ItemIndex.parse(reader, real);
        } finally {
            reader.close();
        }
        Check.eqNum("entradas cargadas coinciden con el asset",
                (long) expected.size(), (long) real.size());

        int mismatches = 0;
        String firstMismatch = "";
        for (Map.Entry<Integer, String> entry : expected.entrySet()) {
            String actual = real.get(entry.getKey());
            if (!entry.getValue().equals(actual)) {
                if (mismatches == 0) {
                    firstMismatch = entry.getKey() + " → " + actual;
                }
                mismatches++;
            }
        }
        Check.eqNum("cada índice conserva su id"
                + (firstMismatch.length() == 0 ? "" : " (" + firstMismatch + ")"),
                0L, mismatches);

        Set<String> uniqueExpected = new HashSet<String>(expected.values());
        Set<String> uniqueReal = new HashSet<String>(real.values());
        Check.eqNum("el asset no repite ids",
                (long) expected.size(), (long) uniqueExpected.size());
        Check.eqNum("los ids distintos coinciden con el asset",
                (long) uniqueExpected.size(), (long) uniqueReal.size());

        int expectedMax = 0;
        for (Integer index : expected.keySet()) {
            expectedMax = Math.max(expectedMax, index.intValue());
        }
        int realMax = 0;
        for (Integer index : real.keySet()) {
            realMax = Math.max(realMax, index.intValue());
        }
        Check.eqNum("el índice mayor coincide con el asset",
                (long) expectedMax, (long) realMax);
    }
}

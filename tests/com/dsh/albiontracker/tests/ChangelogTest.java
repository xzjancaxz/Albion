package com.dsh.albiontracker.tests;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Formato del registro de cambios ({@code assets/changelog.txt}).
 *
 * <p>Una línea por versión: {@code versión|título|N:nuevo|M:mejorado|C:corregido}.
 * Lo lee {@code Changelog.read} para "Ajustes → Novedades" y para el diálogo
 * que aparece al estrenar versión. Un archivo vacío no aporta nada que
 * validar: se informa como omitido, nunca como éxito.</p>
 */
final class ChangelogTest {

    private static final String FILE = "assets/changelog.txt";

    private ChangelogTest() {
    }

    static void run() throws IOException {
        Check.group("Registro de cambios");

        List<String> lines = Fs.lines(FILE);
        List<String> entries = new ArrayList<String>();
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).trim().length() > 0) {
                entries.add(lines.get(i));
            }
        }

        if (entries.isEmpty()) {
            // Nada que validar no es lo mismo que haber validado: se marca
            // como omitido en vez de sumar una comprobación tautológica.
            System.out.println("  [omitido] " + FILE
                    + " está vacío: no hay versiones que validar");
            return;
        }

        List<String> badVersion = new ArrayList<String>();
        List<String> badTitle = new ArrayList<String>();
        List<String> badNote = new ArrayList<String>();
        List<int[]> parsed = new ArrayList<int[]>();

        for (int i = 0; i < entries.size(); i++) {
            String line = entries.get(i);
            String[] parts = line.split("\\|");
            if (parts.length < 3) {
                badNote.add("pocos campos: " + line);
                continue;
            }
            String version = parts[0].trim();
            int[] numbers = versionOf(version);
            if (numbers == null) {
                badVersion.add(version);
            } else {
                parsed.add(numbers);
            }
            if (parts[1].trim().length() == 0) {
                badTitle.add(version);
            }
            for (int p = 2; p < parts.length; p++) {
                String note = parts[p].trim();
                if (note.length() == 0) {
                    continue;
                }
                boolean ok = note.length() > 2 && note.charAt(1) == ':'
                        && "NMC".indexOf(note.charAt(0)) >= 0;
                if (!ok) {
                    badNote.add(version + ": " + note);
                }
            }
        }

        Check.ok(badVersion.isEmpty(), "versiones con formato X.Y.Z"
                + (badVersion.isEmpty() ? "" : " (mal: " + badVersion + ")"));
        Check.ok(badTitle.isEmpty(), "todas las versiones tienen título"
                + (badTitle.isEmpty() ? "" : " (sin título: " + badTitle + ")"));
        Check.ok(badNote.isEmpty(), "notas con prefijo N:, M: o C:"
                + (badNote.isEmpty() ? "" : " (mal: " + badNote + ")"));

        // La más nueva primero: Changelog.read() toma el primero como actual.
        boolean ordered = true;
        for (int i = 1; i < parsed.size(); i++) {
            if (compare(parsed.get(i - 1), parsed.get(i)) <= 0) {
                ordered = false;
            }
        }
        Check.ok(ordered, "versiones en orden descendente");
    }

    private static int[] versionOf(String version) {
        String[] parts = version.split("\\.");
        if (parts.length != 3) {
            return null;
        }
        int[] out = new int[3];
        for (int i = 0; i < 3; i++) {
            try {
                out[i] = Integer.parseInt(parts[i].trim());
                if (out[i] < 0) {
                    return null;
                }
            } catch (NumberFormatException notANumber) {
                return null;
            }
        }
        return out;
    }

    private static int compare(int[] left, int[] right) {
        for (int i = 0; i < 3; i++) {
            if (left[i] != right[i]) {
                return left[i] < right[i] ? -1 : 1;
            }
        }
        return 0;
    }
}

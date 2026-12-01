package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.data.UploadsLog;

import java.util.List;

/**
 * Historial de subidas ({@link UploadsLog}).
 *
 * <p>El historial se guarda como líneas con cuatro columnas separadas por
 * tabulador. Un tabulador o un salto de línea en el detalle rompía la fila y
 * {@code list()} la descartaba entera; se prueba el saneado y que el formato
 * guardado sigue leyéndose.</p>
 */
final class UploadsLogTest {

    private UploadsLogTest() {
    }

    static void run() {
        Check.group("Historial de subidas (UploadsLog)");
        sanitize();
        format();
        malformed();
    }

    private static void sanitize() {
        Check.eq("tabulador pasa a espacio", "a b", UploadsLog.sanitize("a\tb"));
        Check.eq("salto de línea pasa a espacio", "a b", UploadsLog.sanitize("a\nb"));
        Check.eq("retorno de carro pasa a espacio", "a b", UploadsLog.sanitize("a\rb"));
        Check.eq("varios saltos seguidos dejan varios espacios", "a  b",
                UploadsLog.sanitize("a\t\nb"));
        Check.eq("null se trata como vacío", "", UploadsLog.sanitize(null));
        Check.eq("el texto normal no cambia",
                "Subida: T4_BAG · Caerleon", UploadsLog.sanitize(
                        "Subida: T4_BAG · Caerleon"));
    }

    /** La fila que escribe add() se vuelve a leer como cuatro columnas. */
    private static void format() {
        String time = "12:34:56";
        String line = time + "\t" + UploadsLog.sanitize("Subida")
                + "\t" + UploadsLog.sanitize("objeto T4_BAG\ndetalle con\ttabulador")
                + "\t" + UploadsLog.sanitize("OK");
        List<String[]> rows = UploadsLog.parse(line, 100);
        Check.eqNum("la fila saneada se conserva", 1L, rows.size());
        if (rows.size() == 1) {
            String[] row = rows.get(0);
            Check.eqNum("cuatro columnas", 4L, row.length);
            Check.eq("hora", time, row[0]);
            Check.eq("título", "Subida", row[1]);
            Check.eq("detalle en una sola línea", "objeto T4_BAG detalle con tabulador",
                    row[2]);
            Check.eq("estado", "OK", row[3]);
        }

        String twoLines = time + "\ta\tb\tc\n" + time + "\td\te\tf";
        Check.eqNum("dos filas guardadas", 2L, UploadsLog.parse(twoLines, 100).size());
        Check.eqNum("el máximo se respeta", 1L, UploadsLog.parse(twoLines, 1).size());
        Check.eqNum("sin tope negativo no devuelve nada", 0L,
                UploadsLog.parse(twoLines, 0).size());
        Check.eqNum("volcado nulo", 0L, UploadsLog.parse(null, 10).size());
        Check.eqNum("volcado vacío", 0L, UploadsLog.parse("", 10).size());
    }

    /**
     * Regresión: sin sanear, un detalle multilínea parte la fila y la entrada
     * desaparece del historial.
     */
    private static void malformed() {
        String broken = "12:00:00\tSubida\tlinea1\nlinea2\tOK";
        Check.eqNum("una fila rota se descarta (el fallo original)", 0L,
                UploadsLog.parse(broken, 100).size());

        String good = "12:00:00\t" + UploadsLog.sanitize("Subida") + "\t"
                + UploadsLog.sanitize("linea1\nlinea2") + "\t" + UploadsLog.sanitize("OK");
        Check.eqNum("la misma entrada saneada sí se conserva", 1L,
                UploadsLog.parse(good, 100).size());
    }
}

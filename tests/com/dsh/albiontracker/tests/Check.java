package com.dsh.albiontracker.tests;

import java.util.ArrayList;
import java.util.List;

/**
 * Aserciones mínimas para la batería de pruebas: sin JUnit, sin emulador.
 *
 * <p>Cuenta aciertos y fallos, imprime solo los fallos y resume al final. El
 * resumen devuelve el número de fallos para que {@code test.sh} termine con
 * código distinto de cero y {@code build.sh} no firme un APK roto.</p>
 */
final class Check {

    private static int passed;
    private static int failed;
    private static String group = "(sin grupo)";
    private static final List<String> failures = new ArrayList<String>();

    private Check() {
    }

    /** Abre un bloque de comprobaciones con nombre. */
    static void group(String name) {
        group = name;
        System.out.println("== " + name);
    }

    static void ok(boolean condition, String what) {
        if (condition) {
            passed++;
            return;
        }
        fail(what);
    }

    /** Igualdad con mensaje legible; acepta {@code null}. */
    static void eq(String what, Object expected, Object actual) {
        boolean same = expected == null ? actual == null : expected.equals(actual);
        if (same) {
            passed++;
            return;
        }
        fail(what + " (esperado " + expected + ", real " + actual + ")");
    }

    static void eqNum(String what, long expected, long actual) {
        if (expected == actual) {
            passed++;
            return;
        }
        fail(what + " (esperado " + expected + ", real " + actual + ")");
    }

    private static void fail(String detail) {
        failed++;
        String line = group + " → " + detail;
        failures.add(line);
        System.out.println("  FALLO " + detail);
    }

    /** Imprime el resumen y devuelve el número de fallos. */
    static int summary() {
        System.out.println();
        if (failed == 0) {
            System.out.println("[tests] OK: " + passed + " comprobaciones, 0 fallos");
            return 0;
        }
        System.out.println("[tests] " + failed + " fallo(s) de " + (passed + failed)
                + " comprobaciones:");
        for (int i = 0; i < failures.size(); i++) {
            System.out.println("  - " + failures.get(i));
        }
        return failed;
    }
}

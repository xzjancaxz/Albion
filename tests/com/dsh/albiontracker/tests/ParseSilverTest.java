package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.ui.Ui;

/**
 * Importes escritos a mano ({@link Ui#parseSilver}).
 *
 * <p>Regresión del fallo de la 8.0.0: antes se borraban en silencio puntos y
 * comas, así que "1,5" se guardaba como 15 y "10.5" como 105. Ahora el
 * separador de miles se valida y los decimales se rechazan.</p>
 */
final class ParseSilverTest {

    private ParseSilverTest() {
    }

    static void run() {
        Check.group("Importes a mano (Ui.parseSilver)");

        // Enteros sin separador.
        Check.eqNum("\"1234\" = 1234", 1234L, Ui.parseSilver("1234"));
        Check.eqNum("\"0\" = 0", 0L, Ui.parseSilver("0"));
        Check.eqNum("espacios alrededor se ignoran", 42L, Ui.parseSilver("  42  "));

        // Separador de miles válido: punto o coma, grupos de tres.
        Check.eqNum("\"1.234\" = 1234", 1234L, Ui.parseSilver("1.234"));
        Check.eqNum("\"1,234\" = 1234", 1234L, Ui.parseSilver("1,234"));
        Check.eqNum("\"1.234.567\" = 1234567", 1234567L, Ui.parseSilver("1.234.567"));
        Check.eqNum("\"1,234,567\" = 1234567", 1234567L, Ui.parseSilver("1,234,567"));
        Check.eqNum("\"12.345\" = 12345", 12345L, Ui.parseSilver("12.345"));

        // Decimales: rechazados, nunca truncados en silencio (era el fallo).
        Check.eqNum("\"1,5\" se rechaza", -1L, Ui.parseSilver("1,5"));
        Check.eqNum("\"10,5\" se rechaza", -1L, Ui.parseSilver("10,5"));
        Check.eqNum("\"1.5\" se rechaza", -1L, Ui.parseSilver("1.5"));
        Check.eqNum("\"10.5\" se rechaza", -1L, Ui.parseSilver("10.5"));

        // Separadores mal puestos.
        Check.eqNum("\"1.23\" (grupo de dos) se rechaza", -1L, Ui.parseSilver("1.23"));
        Check.eqNum("\"1.2345\" (grupo de cuatro) se rechaza", -1L, Ui.parseSilver("1.2345"));
        Check.eqNum("\".123\" (empieza por separador) se rechaza", -1L, Ui.parseSilver(".123"));
        Check.eqNum("\"123.\" (acaba en separador) se rechaza", -1L, Ui.parseSilver("123."));
        Check.eqNum("\"1..234\" (dos seguidos) se rechaza", -1L, Ui.parseSilver("1..234"));

        // Basura y límites.
        Check.eqNum("null se rechaza", -1L, Ui.parseSilver(null));
        Check.eqNum("vacío se rechaza", -1L, Ui.parseSilver(""));
        Check.eqNum("solo espacios se rechaza", -1L, Ui.parseSilver("   "));
        Check.eqNum("\"12a\" se rechaza", -1L, Ui.parseSilver("12a"));
        Check.eqNum("\"-5\" se rechaza", -1L, Ui.parseSilver("-5"));
        Check.eqNum("\"1 234\" (espacio interno) se rechaza", -1L, Ui.parseSilver("1 234"));
        Check.eqNum("12 dígitos es el máximo válido", 999999999999L,
                Ui.parseSilver("999999999999"));
        Check.eqNum("13 dígitos se rechaza", -1L, Ui.parseSilver("1234567890123"));
    }
}

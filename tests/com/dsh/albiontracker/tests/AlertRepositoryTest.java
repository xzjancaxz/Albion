package com.dsh.albiontracker.tests;

import java.lang.reflect.Method;

/**
 * Avisos de precio ({@code AlertRepository}).
 *
 * <p>La clase es de paquete y su consulta real necesita SQLite, que no existe
 * en esta JVM; lo que sí se puede probar sin emulador es la decisión que
 * dispara un aviso ({@code isTriggered}): los dos sentidos, el empate y el
 * precio sin dato. Un error ahí avisa de compras que no tocaban o deja de
 * avisar de las que sí.</p>
 */
final class AlertRepositoryTest {

    private AlertRepositoryTest() {
    }

    static void run() {
        Check.group("Avisos de precio (AlertRepository)");
        try {
            Class<?> type = Class.forName("com.dsh.albiontracker.data.AlertRepository");
            Method hit = type.getDeclaredMethod("isTriggered",
                    String.class, long.class, long.class);
            hit.setAccessible(true);

            Check.ok(trigger(hit, "below", 100L, 90L), "below: 90 ≤ 100 dispara");
            Check.ok(trigger(hit, "below", 100L, 100L), "below: el empate dispara");
            Check.ok(!trigger(hit, "below", 100L, 101L), "below: por encima no");
            Check.ok(!trigger(hit, "below", 100L, 0L), "el precio 0 es «sin dato»");
            Check.ok(!trigger(hit, "below", 100L, -5L), "un precio negativo no dispara");

            Check.ok(trigger(hit, "above", 100L, 110L), "above: 110 ≥ 100 dispara");
            Check.ok(trigger(hit, "above", 100L, 100L), "above: el empate dispara");
            Check.ok(!trigger(hit, "above", 100L, 99L), "above: por debajo no");

            Check.ok(trigger(hit, null, 100L, 100L),
                    "dirección nula se trata como above");
            Check.ok(!trigger(hit, null, 100L, 99L),
                    "dirección nula no dispara por debajo");
            Check.ok(trigger(hit, "otra", 100L, 150L),
                    "dirección desconocida se trata como above");
        } catch (Exception error) {
            Check.ok(false, "no se pudo probar AlertRepository#isTriggered: " + error);
        }

        // La consulta ya no borra al devolver: el borrado está en otro método.
        try {
            String source = Fs.read(
                    "src/com/dsh/albiontracker/data/AlertRepository.java");
            int take = source.indexOf("public List<Repository.Alert> takeTriggeredAlerts()");
            int confirm = source.indexOf("public int confirmTriggeredAlerts()");
            Check.ok(take >= 0, "takeTriggeredAlerts sigue existiendo");
            Check.ok(confirm > take, "hay un método de confirmación aparte");
            String body = take >= 0 && confirm > take
                    ? source.substring(take, confirm) : source;
            Check.ok(!body.contains("removeAlert(alert.id)"),
                    "takeTriggeredAlerts ya no borra el aviso al devolverlo");
            Check.ok(body.contains("isTriggered("),
                    "la decisión del aviso se comparte con las pruebas");
        } catch (java.io.IOException error) {
            Check.ok(false, "no se pudo leer AlertRepository.java: " + error.getMessage());
        }
    }

    private static boolean trigger(Method method, String direction, long target, long price)
            throws Exception {
        return ((Boolean) method.invoke(null, direction,
                Long.valueOf(target), Long.valueOf(price))).booleanValue();
    }
}

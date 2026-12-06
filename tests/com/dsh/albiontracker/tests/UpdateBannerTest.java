package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.data.UpdateChecker;

/**
 * Aviso de actualización en Inicio: la comprobación de arranque guarda la
 * versión disponible y avisa a la pantalla; el diálogo solo se abre al pulsar
 * el recuadro o desde la comprobación manual de Ajustes.
 *
 * <p>La visibilidad no se puede probar con Android en esta JVM, así que se
 * comprueban la regla pura de versión y el contrato del código/layout que la
 * implementa (igual que el resto de pantallas).</p>
 */
final class UpdateBannerTest {

    private static final String SRC = "src/com/dsh/albiontracker";

    private UpdateBannerTest() {
    }

    static void run() {
        Check.group("Aviso de actualización en Inicio");

        // --- 1. Solo hay aviso con una versión realmente más nueva ---------
        Check.ok(UpdateChecker.isAvailable("9.4.1", "9.4.2"),
                "una versión superior está disponible");
        Check.ok(!UpdateChecker.isAvailable("9.4.1", "9.4.1"),
                "la misma versión no muestra el recuadro");
        Check.ok(!UpdateChecker.isAvailable("9.4.2", "9.4.1"),
                "una versión anterior no muestra el recuadro");
        Check.ok(!UpdateChecker.isAvailable("9.4.1", "9.4"),
                "una versión incompleta no supera a la instalada");
        Check.ok(!UpdateChecker.isAvailable("9.4.1", ""),
                "sin versión publicada no hay recuadro");
        Check.ok(!UpdateChecker.isAvailable("9.4.1", null),
                "una versión nula no hay recuadro");

        try {
            String prompt = Fs.read(SRC + "/ui/UpdatePrompt.java");
            // La comprobación automática guarda y avisa; el diálogo queda para
            // la acción manual o para el toque del recuadro.
            Check.ok(prompt.contains("public static void showAvailable(Activity activity)"),
                    "el recuadro puede abrir el diálogo guardado");
            Check.ok(prompt.contains("setAvailable(newer ? ready : null, prefs);"),
                    "cuando no hay versión nueva se limpia el aviso");
            Check.ok(prompt.contains("saveAvailable(prefs, update)"),
                    "la actualización guardada sobrevive al reinicio");
            Check.ok(prompt.contains("public static UpdateChecker.Update available(Activity activity)"),
                    "Inicio puede reconstruir la actualización guardada");
            Check.ok(prompt.contains("if (manual) {")
                            && prompt.contains("show(activity, current, ready, prefs);"),
                    "el diálogo directo queda para la comprobación manual");
            Check.ok(prompt.contains("La comprobación automática NO abre el diálogo"),
                    "la comprobación de arranque no muestra el diálogo sola");
            Check.ok(prompt.contains("available = newer ? ready : null;"),
                    "sin pantalla viva se guarda el estado y no se toca la UI");
            Check.ok(prompt.contains("public static void addListener(Listener listener)")
                            && prompt.contains("public static void removeListener(Listener listener)"),
                    "las pantallas se enganchan y desenganchan del aviso");
            Check.ok(prompt.contains("private static void setAvailable("),
                    "hay un único punto que guarda y notifica el estado");

            String home = Fs.read(SRC + "/ui/pager/HomePage.java");
            Check.ok(home.contains("R.id.main_update_banner"),
                    "Inicio busca el recuadro de actualización");
            Check.ok(home.contains("R.id.main_update_version"),
                    "Inicio rellena la segunda línea con la versión");
            Check.ok(home.contains("UpdatePrompt.showAvailable(host)"),
                    "tocar el recuadro abre el diálogo existente");
            Check.ok(home.contains("UpdatePrompt.addListener(updateListener)")
                            && home.contains("UpdatePrompt.removeListener(updateListener)"),
                    "Inicio se engancha al aviso y se quita al destruir la vista");
            Check.ok(home.contains("banner.setVisibility(View.VISIBLE)")
                            && home.contains("banner.setVisibility(View.GONE)"),
                    "el recuadro aparece solo con actualización y se oculta sin ella");
            Check.ok(home.contains("R.string.main_update_version"),
                    "el recuadro usa los textos acordados");

            String layout = Fs.read("res/layout/activity_main.xml");
            int day = layout.indexOf("@+id/main_day_pill");
            int banner = layout.indexOf("@+id/main_update_banner");
            Check.ok(day >= 0 && banner > day,
                    "el recuadro va junto a la fila del contador de días");
            String bannerBlock = layout.substring(banner,
                    Math.min(layout.length(), banner + 3200));
            Check.ok(bannerBlock.contains("android:visibility=\"gone\""),
                    "el recuadro nace oculto en el layout");
            Check.ok(bannerBlock.contains("android:orientation=\"horizontal\""),
                    "el recuadro es una fila con icono, textos y chevron");
            Check.ok(bannerBlock.contains("android:text=\"↑\""),
                    "el recuadro lleva el icono ↑");
            Check.ok(bannerBlock.contains("@+id/main_update_title"),
                    "el recuadro tiene la primera línea «Actualización disponible»");
            Check.ok(bannerBlock.contains("@+id/main_update_version"),
                    "el recuadro tiene la segunda línea con la versión");
            Check.ok(bannerBlock.contains("android:text=\"›\""),
                    "el recuadro lleva el chevron ›");

            String es = Fs.read("res/values/strings_update.xml");
            String en = Fs.read("res/values-en/strings.xml");
            Check.ok(es.contains("name=\"main_update_title\">Actualización disponible<"),
                    "el título español es «Actualización disponible»");
            Check.ok(es.contains("name=\"main_update_version\">v%1$s<"),
                    "la segunda línea española es «vX.Y.Z»");
            Check.ok(en.contains("name=\"main_update_title\">Update available<"),
                    "el texto inglés acompaña al español");
            Check.ok(en.contains("name=\"main_update_version\">v%1$s<"),
                    "la versión se ve igual en los dos idiomas");
            Check.ok(!es.contains("main_update_available"),
                    "el recuadro de una sola línea ya no se usa");
        } catch (java.io.IOException error) {
            Check.ok(false, "no se pudo leer el aviso de actualización: "
                    + error.getMessage());
        }
    }
}

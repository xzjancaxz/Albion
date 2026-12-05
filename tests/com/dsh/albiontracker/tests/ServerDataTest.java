package com.dsh.albiontracker.tests;

import java.lang.reflect.Method;

/**
 * Datos separados por servidor (paquete 3, opción A).
 *
 * <p>América conserva el fichero actual; Asia y Europa tienen ficheros
 * propios. El cambio de servidor se confirma, cierra conexiones y recrea la
 * misma Activity. La copia de seguridad incluye el servidor y la importación
 * entre servidores pide confirmación explícita.</p>
 *
 * <p>La JVM de pruebas no tiene SQLite: se comprueba el nombre del fichero
 * (función pura) por reflexión y el contrato del código de las pantallas y del
 * formato de respaldo por lectura de fuente, como el resto de pruebas.</p>
 */
final class ServerDataTest {

    private static final String SRC = "src/com/dsh/albiontracker";

    private ServerDataTest() {
    }

    static void run() {
        Check.group("Datos separados por servidor");

        try {
            // --- 1. Un fichero por servidor; América no cambia --------------
            Check.eq("América conserva albion_trading.db",
                    "albion_trading.db", fileName(null, "west"));
            Check.eq("sin servidor también es la base actual",
                    "albion_trading.db", fileName(null, null));
            Check.eq("Asia usa un fichero propio",
                    "albion_trading_east.db", fileName(null, "east"));
            Check.eq("Europa usa un fichero propio",
                    "albion_trading_europe.db", fileName(null, "europe"));
            Check.eq("el fichero de pruebas manda sobre el servidor",
                    "prueba.db", fileName("prueba.db", "east"));

            String db = Fs.read(SRC + "/data/Db.java");
            Check.ok(db.contains("static final String FILE_NAME = \"albion_trading.db\""),
                    "el nombre original de América sigue siendo la constante");
            Check.ok(db.contains("\"_east\"") && db.contains("\"_europe\""),
                    "los sufijos de Asia y Europa están en el nombre del fichero");

            String repo = Fs.read(SRC + "/data/Repository.java");
            Check.ok(repo.contains("new Db(context, file, server())"),
                    "cada Repository abre la base con SU servidor");
            Check.ok(repo.contains("Db.fileName(file, server())"),
                    "la preparación también usa el fichero del servidor");

            // --- 2. Cambio de servidor: confirmación, cierre y recreación ---
            String settings = Fs.read(SRC + "/ui/pager/SettingsPage.java");
            Check.ok(settings.contains("R.string.settings_server_confirm_title"),
                    "Ajustes pide confirmación antes de cambiar de servidor");
            Check.ok(settings.contains("R.string.settings_server_confirm_message"),
                    "la confirmación explica que cada servidor guarda sus datos");
            Check.ok(settings.contains("R.string.settings_server_change"),
                    "el botón de confirmar es «Cambiar»");
            Check.ok(settings.contains("R.string.cancel"),
                    "la confirmación ofrece Cancelar");
            Check.ok(!settings.contains("finishAffinity"),
                    "el cambio ya no reinicia la tarea entera");
            String change = methodBody(settings, "private void applyServerChange");
            Check.ok(!change.isEmpty(), "existe el método que aplica el cambio");
            Check.ok(change.contains("settingsData.setServer(target)"),
                    "al confirmar se guarda el servidor elegido");
            Check.ok(change.contains("closeAlertsRepo()") && change.contains("repo.close()"),
                    "al confirmar se cierran las conexiones abiertas de la pantalla");
            Check.ok(change.contains("activity.recreate()"),
                    "al confirmar se recrea la MISMA Activity");
            Check.ok(!change.contains("delete") && !change.contains("resetAll")
                            && !change.contains("DROP") && !change.contains("T_PRICES"),
                    "el cambio no borra datos ni precios de ningún servidor");

            // --- 3. Textos acordados (ES y EN) -----------------------------
            String es = Fs.read("res/values/strings_settings.xml");
            String en = Fs.read("res/values-en/strings.xml");
            Check.ok(es.contains("name=\"settings_server_confirm_title\">¿Cambiar de servidor?<"),
                    "el título en español es el acordado");
            Check.ok(es.contains("name=\"settings_server_confirm_message\">"
                            + "Cada servidor guarda sus propios datos.<"),
                    "el texto en español es el acordado");
            Check.ok(es.contains("name=\"settings_server_change\">Cambiar<"),
                    "el botón «Cambiar» está en español");
            Check.ok(en.contains("name=\"settings_server_confirm_title\">Change server?<")
                            && en.contains("name=\"settings_server_confirm_message\">"
                            + "Each server keeps its own data.<")
                            && en.contains("name=\"settings_server_change\">Change<"),
                    "la confirmación está también en inglés");

            // --- 4. Copia de seguridad con servidor ------------------------
            Check.ok(repo.contains("root.put(\"server\""),
                    "el JSON exportado incluye el servidor");
            Check.ok(repo.contains("public ImportSummary importJson(String json, "
                            + "boolean allowOtherServer)"),
                    "la importación admite confirmar un servidor distinto");
            Check.ok(repo.contains("throw new BackupServerMismatchException("),
                    "un respaldo de otro servidor no se importa en silencio");
            Check.ok(settings.contains("BackupServerMismatchException"),
                    "Ajustes distingue el respaldo de otro servidor");
            Check.ok(settings.contains("R.string.settings_backup_server_title")
                            && settings.contains("R.string.settings_backup_server_message")
                            && settings.contains("R.string.settings_backup_server_import"),
                    "Ajustes avisa con claridad antes de mezclar servidores");
            Check.ok(es.contains("name=\"settings_backup_server_title\"")
                            && en.contains("name=\"settings_backup_server_title\""),
                    "el aviso de otro servidor está en ES y EN");

            // Los respaldos antiguos sin `server` siguen entrando en el activo.
            Check.ok(repo.contains("root.optString(\"server\", \"\")"),
                    "un respaldo sin servidor se acepta (compatibilidad)");
        } catch (Exception error) {
            Check.ok(false, "no se pudieron comprobar los datos por servidor: "
                    + error);
        }
    }

    /** Invoca la función pura {@code Db.fileName(file, server)} por reflexión. */
    private static String fileName(String file, String server) throws Exception {
        Class<?> type = Class.forName("com.dsh.albiontracker.data.Db");
        Method method = type.getDeclaredMethod("fileName", String.class, String.class);
        method.setAccessible(true);
        Object value = method.invoke(null, file, server);
        return value == null ? null : value.toString();
    }

    /** Cuerpo de un método desde su firma hasta el cierre con 4 espacios. */
    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        if (start < 0) {
            return "";
        }
        int end = source.indexOf("\n    }", start);
        if (end < 0) {
            end = source.length();
        }
        return source.substring(start, end);
    }
}

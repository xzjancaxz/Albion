package com.dsh.albiontracker.tests;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Migración 1 → 2 (SA2-01): los datos de la versión 1 no se pierden.
 *
 * <p>La migración antigua renombraba {@code orders/stock/sales/prices/
 * price_log/catalog} a {@code *_v1}, creaba el esquema nuevo vacío y no volvía
 * a leerlas: los datos seguían en disco pero eran inalcanzables desde la app.
 * Como el esquema v1 se perdió con el historial, la solución no convierte filas
 * a ciegas: conserva las tablas y las exporta íntegras a JSON desde Ajustes.</p>
 *
 * <p>Esta prueba comprueba las dos mitades: que la migración no borra nada y
 * que el exportador conserva columnas y filas reales (con una tabla v1
 * sintética, porque la JVM de pruebas no tiene SQLite ni Android).</p>
 */
final class LegacyV1ExportTest {

    private static final String SRC = "src/com/dsh/albiontracker";

    private LegacyV1ExportTest() {
    }

    static void run() {
        Check.group("Migración v1 (datos conservados y exportables)");

        // --- 1. La migración conserva las tablas: nada de DROP de *_v1 -----
        try {
            String db = Fs.read(SRC + "/data/Db.java");
            Check.ok(db.contains("renameToV1(db, V1_TABLES[i])"),
                    "la migración 1→2 sigue renombrando cada tabla a *_v1");
            Check.ok(db.contains("RENAME TO"),
                    "el renombrado de la v1 sigue presente");
            Check.ok(db.contains("V1_TABLES") && db.contains("_v1"),
                    "siguen declaradas las tablas de la versión 1");
            Check.ok(!db.contains("DROP TABLE IF EXISTS \" + table"),
                    "la migración 1→2 no borra las tablas viejas");
        } catch (java.io.IOException error) {
            Check.ok(false, "no se pudo leer Db.java: " + error.getMessage());
        }

        // --- 2. El exportador es genérico y está expuesto --------------------
        try {
            String repo = Fs.read(SRC + "/data/Repository.java");
            Check.ok(repo.contains("public List<String> pendingLegacyTables()"),
                    "Repository expone las tablas *_v1 pendientes");
            Check.ok(repo.contains("public String exportLegacyV1Json()"),
                    "Repository exporta las tablas *_v1 a JSON");
            Check.ok(repo.contains("sqlite_master") && repo.contains("endsWith(\"_v1\")"),
                    "las tablas se descubren en sqlite_master (sin lista fija)");
            Check.ok(repo.contains("SELECT * FROM"),
                    "la exportación lee todas las columnas, no un mapeo adivinado");
            // M-04: la exportación ya no abre la transacción con
            // beginTransactionNonExclusive. (En Android beginTransaction() es
            // BEGIN EXCLUSIVE; la instantánea coherente se mantiene.)
            Check.ok(!repo.contains("beginTransactionNonExclusive"),
                    "la exportación no usa la transacción NonExclusive");
            Check.ok(repo.contains("db.beginTransaction();"),
                    "la exportación mantiene la transacción coherente");

            String settings = Fs.read(SRC + "/ui/pager/SettingsPage.java");
            Check.ok(settings.contains("btn_export_v1")
                            && settings.contains("exportLegacyV1Json()"),
                    "Ajustes ofrece exportar los datos de la versión 1");
            String layout = Fs.read("res/layout/activity_settings.xml");
            Check.ok(layout.contains("@+id/btn_export_v1"),
                    "el botón de exportar la v1 existe en el layout");
            String es = Fs.read("res/values/strings_settings.xml");
            String en = Fs.read("res/values-en/strings.xml");
            Check.ok(es.contains("settings_backup_v1_export")
                            && en.contains("settings_backup_v1_export"),
                    "el texto del botón está en ES y EN");
            Check.ok(es.contains("settings_backup_v1_notice_title")
                            && en.contains("settings_backup_v1_notice_title"),
                    "el aviso único de la v1 está en ES y EN");
        } catch (java.io.IOException error) {
            Check.ok(false, "no se pudo leer el código de la v1: " + error.getMessage());
        }

        // --- 3. La asociación columna→valor conserva el esquema ajeno --------
        try {
            Class<?> type = Class.forName("com.dsh.albiontracker.data.Repository");
            Method compose = type.getDeclaredMethod("legacyRows",
                    String[].class, List.class);
            compose.setAccessible(true);

            // Esquema v1 sintético: una columna que HOY no existe (item_name)
            // debe sobrevivir tal cual, sin intentar mapearla a item_id.
            String[] columns = {"_id", "item_name", "quantity", "price", "note"};
            List<Object[]> rows = new ArrayList<Object[]>();
            rows.add(new Object[]{Long.valueOf(1L), "Peto de placas", Long.valueOf(3L),
                    Long.valueOf(12500L), null});
            rows.add(new Object[]{Long.valueOf(2L), "Espada ancha", Long.valueOf(1L),
                    Double.valueOf(99.5d), "feria"});

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> mapped =
                    (List<Map<String, Object>>) compose.invoke(null, columns, rows);
            Check.ok(mapped != null && mapped.size() == 2,
                    "se asocian las 2 filas de la tabla v1");
            if (mapped != null && mapped.size() == 2) {
                Map<String, Object> first = mapped.get(0);
                Map<String, Object> second = mapped.get(1);
                Check.eq("fila 1: nombre libre", "Peto de placas",
                        first.get("item_name"));
                Check.eqNum("fila 1: cantidad", 3L,
                        ((Number) first.get("quantity")).longValue());
                Check.ok(first.containsKey("note") && first.get("note") == null,
                        "fila 1: un NULL del esquema viejo sigue siendo null");
                Check.eq("fila 2: texto", "feria", second.get("note"));
                Check.ok(second.get("price") instanceof Double
                                && ((Double) second.get("price")).doubleValue() == 99.5d,
                        "fila 2: un decimal se conserva");
                Check.ok(!second.containsKey("item_id"),
                        "no se inventa la columna item_id del esquema nuevo");
            }
        } catch (Exception error) {
            Check.ok(false, "no se pudo probar el exportador de la v1: " + error);
        }
    }
}

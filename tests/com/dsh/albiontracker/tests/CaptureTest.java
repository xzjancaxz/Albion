package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.data.CaptureOffers;
import com.dsh.albiontracker.data.CaptureSession;
import com.dsh.albiontracker.data.CaptureText;

import java.io.IOException;
import java.util.List;
import java.util.TimeZone;

/**
 * Pestaña Captura: agregado por objeto + ciudad, resumen y fechas.
 *
 * <p>Lo que se puede comprobar sin dispositivo: el acumulador que convierte
 * cientos de ofertas en una fila por objeto y ciudad, el formateo del resumen
 * de una sesión y los textos relativos. Además se vigila que la migración de
 * la base y el montaje de la pestaña sigan en su sitio, que es justo lo que
 * una sesión futura puede deshacer sin darse cuenta.</p>
 */
final class CaptureTest {

    private static final String SRC = "src/com/dsh/albiontracker";

    private CaptureTest() {
    }

    static void run() throws IOException {
        Check.group("Captura (sesiones y agregado)");

        // --- 1. Dos ofertas del mismo objeto y ciudad son UNA fila --------
        CaptureOffers offers = new CaptureOffers();
        offers.add("T4_BAG", "Bolsa de cuero", "Lymhurst", 1000L);
        offers.add("T4_BAG", "Bolsa de cuero", "Lymhurst", 900L);
        offers.add("T4_BAG", "Bolsa de cuero", "Martlock", 1200L);
        offers.add("", "sin objeto", "Lymhurst", 5000L);   // no es oferta real
        offers.add("T4_BAG", "Bolsa de cuero", "Lymhurst", 0L); // sin precio

        List<CaptureOffers.Row> rows = offers.rows();
        Check.eqNum("una fila por objeto + ciudad", 2, rows.size());
        Check.eqNum("las ofertas se suman", 3, offers.offers());
        Check.eqNum("un objeto distinto", 1, offers.itemCount());
        Check.eqNum("dos ciudades distintas", 2, offers.cityCount());
        Check.eq("la primera fila es la que se abrió antes",
                "Lymhurst", rows.get(0).city());
        Check.eqNum("suma de ofertas del mismo objeto y ciudad", 2, rows.get(0).offers());
        Check.eqNum("precio mínimo", 900L, rows.get(0).minPrice());
        Check.eqNum("precio máximo", 1000L, rows.get(0).maxPrice());
        Check.eqNum("último precio visto", 900L, rows.get(0).lastPrice());
        Check.eqNum("la otra ciudad va en su fila", 1, rows.get(1).offers());

        // Un precio más alto después mueve el máximo y el último, no el mínimo.
        offers.add("T4_BAG", "Bolsa de cuero", "Lymhurst", 1500L);
        rows = offers.rows();
        Check.eqNum("el máximo sube con la oferta nueva", 1500L, rows.get(0).maxPrice());
        Check.eqNum("el último precio es el de la oferta nueva", 1500L,
                rows.get(0).lastPrice());
        Check.eqNum("el mínimo no se mueve", 900L, rows.get(0).minPrice());
        Check.eqNum("la oferta nueva también cuenta", 3, rows.get(0).offers());

        // Sin nombre, la fila se queda con el id (el nombre lo pone el servicio).
        offers.add("T5_SWORD", null, "Thetford", 700L);
        CaptureOffers.Row sword = offers.rows().get(2);
        Check.eq("sin nombre se usa el id", "T5_SWORD", sword.itemName());

        offers.clear();
        Check.eqNum("clear deja la sesión a cero", 0, offers.offers());
        Check.eqNum("clear borra las filas", 0, offers.rows().size());

        // --- 2. Nombre de ciudad normalizado -----------------------------
        Check.eq("sin ubicación se usa el mercado", "Mercado",
                CaptureOffers.normalizeCity(""));
        Check.eq("sin ubicación (null)", "Mercado",
                CaptureOffers.normalizeCity(null));
        Check.eq("Fort Sterling llega como id de mapa", "Fort Sterling",
                CaptureOffers.normalizeCity("4301"));
        Check.eq("una ciudad se queda igual", "Bridgewatch",
                CaptureOffers.normalizeCity("Bridgewatch"));
        Check.eq("los espacios de sobra se recortan", "Lymhurst",
                CaptureOffers.normalizeCity("  Lymhurst  "));

        // --- 3. Resumen de la sesión ------------------------------------
        // Los recuentos llegan ya escritos (singular o plural) desde los
        // recursos; aquí se comprueba que se colocan en su sitio.
        String template = "%1$s · %2$s · %3$s · %4$s";
        Check.eq("resumen con las cuatro cifras",
                "12 ofertas · 3 objetos · 2 ciudades · 5 trades",
                CaptureText.summary(template,
                        "12 ofertas", "3 objetos", "2 ciudades", "5 trades"));
        Check.eq("resumen en singular",
                "1 oferta · 1 objeto · 1 ciudad · 1 trade",
                CaptureText.summary(template,
                        "1 oferta", "1 objeto", "1 ciudad", "1 trade"));
        Check.eq("resumen sin datos", "0 ofertas · 0 objetos · 0 ciudades · 0 trades",
                CaptureText.summary(template,
                        "0 ofertas", "0 objetos", "0 ciudades", "0 trades"));
        Check.eq("un recuento nulo no escribe «null»", " ·  ·  · ",
                CaptureText.summary(template, null, null, null, null));
        Check.eq("cada recuento va en su orden",
                "ofertas=2 | objetos=3 | ciudades=4 | trades=5",
                CaptureText.summary("%1$s | %2$s | %3$s | %4$s",
                        "ofertas=2", "objetos=3", "ciudades=4", "trades=5"));

        // --- 3b. Los textos de la pestaña existen en los dos idiomas -----
        String[] langs = {"res/values", "res/values-en"};
        String[] plurals = {"dt_capture_offers", "dt_capture_items",
                "dt_capture_cities", "dt_capture_trades"};
        for (int i = 0; i < langs.length; i++) {
            String xml = Fs.read(langs[i] + "/strings_datos.xml");
            Check.ok(xml.contains("dt_capture_summary_fmt"),
                    "hay plantilla de resumen en " + langs[i]);
            Check.ok(xml.contains("dt_capture_session_title"),
                    "hay título de sesión en " + langs[i]);
            for (int p = 0; p < plurals.length; p++) {
                Check.ok(xml.contains("<plurals name=\"" + plurals[p] + "\">"),
                        "existe el plural " + plurals[p] + " en " + langs[i]);
            }
        }

        // --- 4. Fechas relativas ----------------------------------------
        long now = 1_000_000_000_000L;
        Check.eq("recién capturado", "ahora",
                CaptureText.ago(now - 30_000L, now,
                        "ahora", "hace %1$d min", "hace %1$d h",
                        "hace %1$d día", "hace %1$d días"));
        Check.eq("hace minutos", "hace 5 min",
                CaptureText.ago(now - 5L * 60_000L, now,
                        "ahora", "hace %1$d min", "hace %1$d h",
                        "hace %1$d día", "hace %1$d días"));
        Check.eq("hace horas", "hace 3 h",
                CaptureText.ago(now - 3L * 3_600_000L, now,
                        "ahora", "hace %1$d min", "hace %1$d h",
                        "hace %1$d día", "hace %1$d días"));
        Check.eq("hace un día (singular)", "hace 1 día",
                CaptureText.ago(now - 86_400_000L, now,
                        "ahora", "hace %1$d min", "hace %1$d h",
                        "hace %1$d día", "hace %1$d días"));
        Check.eq("hace días (plural)", "hace 3 días",
                CaptureText.ago(now - 3L * 86_400_000L, now,
                        "ahora", "hace %1$d min", "hace %1$d h",
                        "hace %1$d día", "hace %1$d días"));
        Check.eq("una fecha futura (reloj desfasado) es «ahora»", "ahora",
                CaptureText.ago(now + 60_000L, now,
                        "ahora", "hace %1$d min", "hace %1$d h",
                        "hace %1$d día", "hace %1$d días"));

        // --- 5. Hora del horario de la sesión ---------------------------
        TimeZone utc = TimeZone.getTimeZone("UTC");
        Check.eq("medianoche", "00:00", CaptureText.clock(0L, utc));
        Check.eq("14:05 en la zona indicada",
                "14:05", CaptureText.clock(14L * 3_600_000L + 5L * 60_000L, utc));
        TimeZone bogota = TimeZone.getTimeZone("America/Bogota");
        Check.eq("la misma hora en otra zona",
                "09:05", CaptureText.clock(14L * 3_600_000L + 5L * 60_000L, bogota));

        // --- 6. Sesión: en curso o cerrada ------------------------------
        CaptureSession running = new CaptureSession(7L, now, 0L, 10, 3, 2, 1);
        Check.ok(running.running(), "sin hora de fin la sesión está en curso");
        Check.eqNum("en curso no tiene duración", 0L, running.durationMs());
        CaptureSession closed = new CaptureSession(8L, now, now + 3_600_000L, 10, 3, 2, 1);
        Check.ok(!closed.running(), "con hora de fin la sesión está cerrada");
        Check.eqNum("la duración sale de las dos horas", 3_600_000L, closed.durationMs());
        Check.eqNum("una fila rara no da números negativos", 0L,
                new CaptureSession(-1L, -5L, -9L, -2, -3, -4, -5).startedAt());

        // --- 7. La migración y la pestaña siguen montadas ---------------
        String db = Fs.read(SRC + "/data/Db.java");
        Check.ok(db.contains("VERSION = 21"), "la base está en la versión 21");
        Check.ok(db.contains("\"capture_sessions\""),
                "la tabla del resumen se crea con ese nombre exacto");
        Check.ok(db.contains("\"capture_session_items\""),
                "la tabla del detalle se crea con ese nombre exacto");
        Check.ok(db.contains("by_session"), "el detalle tiene el índice by_session");
        Check.ok(db.contains("oldVersion < 20"), "hay migración para la versión 20");
        Check.ok(db.contains("oldVersion < 21"), "hay migración para la versión 21");
        // La tanda de precios: sin esta columna los precios vuelven a salir uno
        // a uno en la pestaña Captura.
        Check.ok(db.contains("run_id INTEGER NOT NULL DEFAULT 0"),
                "price_log guarda la tanda en run_id");
        Check.ok(db.contains("idx_price_log_run"),
                "la tanda de price_log tiene índice");

        String stream = Fs.read(SRC + "/data/photon/PcapStream.java");
        Check.ok(stream.contains("captureOffers.add("),
                "PcapStream cuenta las ofertas del mercado");
        String service = Fs.read(SRC + "/data/CaptureService.java");
        Check.ok(service.contains("beginCaptureSession"),
                "la captura abre la sesión al arrancar");
        Check.ok(service.contains("endCaptureSession"),
                "la captura cierra la sesión al parar");
        Check.ok(Fs.read(SRC + "/ui/DataPagerActivity.java").contains("new DataCapturePage()"),
                "la pestaña Captura monta la página nueva");
        Check.ok(Fs.read(SRC + "/ui/pager/PagerActivity.java").contains("DataCapturePage"),
                "el pager principal también monta la página Captura");
        Check.ok(!Fs.read(SRC + "/ui/pager/PagerActivity.java").contains("DataUploadsPage"),
                "el pager principal ya no monta la página de subidas");
        String page = Fs.read(SRC + "/ui/DataCapturePage.java");
        Check.ok(page.contains("priceLogRuns"), "la pestaña agrupa los precios por tanda");
        Check.ok(page.contains("priceLogRunRows"), "la tanda se abre objeto por objeto");
        Check.ok(page.contains("captureSessions"), "la pestaña lista las sesiones de captura");
        // El orden pedido: sesiones arriba, precios debajo.
        Check.ok(page.contains("addSessionsBlock("),
                "el bloque de sesiones existe con su llamada");
        Check.ok(page.contains("addPricesBlock("),
                "el bloque de precios existe con su llamada");
        Check.ok(page.indexOf("addSessionsBlock") < page.indexOf("addPricesBlock"),
                "las sesiones van antes que los precios");
        // Los dos bloques llevan su título dentro de la tarjeta.
        Check.ok(page.contains("dt_capture_sessions_title")
                        && page.contains("dt_capture_prices_title"),
                "cada bloque lleva su título");
        Check.ok(page.contains("blockRow("),
                "las filas usan el bloque de Mercado (bg_input) dentro de la tarjeta");
        Check.ok(Fs.read(SRC + "/data/Repository.java").contains("priceLogRunRows("),
                "Repository agrupa el histórico por tanda");
        String priceLogRun = Fs.read(SRC + "/data/PriceLogRun.java");
        Check.ok(priceLogRun.contains("runId()"),
                "PriceLogRun expone runId() para abrir su tanda");
        Check.ok(page.contains("priceLogRunRows("),
                "la pestaña abre las filas de una tanda con priceLogRunRows(");
    }
}

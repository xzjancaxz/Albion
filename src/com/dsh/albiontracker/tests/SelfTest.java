package com.dsh.albiontracker.tests;

import android.content.Context;

import com.dsh.albiontracker.data.Order;
import com.dsh.albiontracker.data.Repository;
import com.dsh.albiontracker.data.Sale;
import com.dsh.albiontracker.data.Stock;
import com.dsh.albiontracker.data.Tax;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Autopruebas que necesitan SQLite de verdad y, por tanto, no pueden correr en
 * el arnés de {@code test.sh} (que compila sin Android).
 *
 * <p>Trabajan sobre un fichero APARTE ({@value #FILE}) que se borra al empezar
 * y al terminar: la base del usuario no se toca en ningún momento. Se lanzan
 * desde el cajón (Ayuda → Autopruebas) y dejan el resultado en el registro.</p>
 */
public final class SelfTest {

    /** Fichero temporal de las pruebas; nunca es la base real. */
    private static final String FILE = "selftest.db";

    private SelfTest() {
    }

    /** Resultado de una comprobación. */
    private static final class Check {
        final String name;
        final boolean ok;
        final String detail;

        Check(String name, boolean ok, String detail) {
            this.name = name;
            this.ok = ok;
            this.detail = detail;
        }
    }

    /**
     * Ejecuta la batería y devuelve un informe legible.
     *
     * <p>No lanza: cualquier fallo se anota como comprobación roja.</p>
     */
    public static String run(Context context) {
        if (context == null) {
            return "Sin contexto";
        }
        List<Check> checks = new ArrayList<Check>();
        // SQLiteOpenHelper guarda la base en databases/, no en files/.
        File file = context.getDatabasePath(FILE);
        Repository repo = null;
        try {
            // Base limpia: si quedó algo de una ejecución anterior, fuera.
            wipe(context);
            repo = new Repository(context, FILE);

            prices(repo, checks);
            priceRuns(repo, checks);
            quotes(repo, checks);
            cheapest(repo, checks);
            backup(repo, checks);
            money(repo, checks);
        } catch (Throwable error) {
            checks.add(new Check("ejecución general", false, String.valueOf(error)));
        } finally {
            if (repo != null) {
                try {
                    repo.close();
                } catch (RuntimeException ignored) {
                    // cerrando tras un fallo: da igual
                }
            }
            // El fichero de pruebas era propio de este Repository, así que no
            // hay nada que devolver: basta con borrarlo.
            wipe(context);
        }
        return report(checks);
    }

    /** Borra la base de pruebas y sus ficheros auxiliares. */
    private static void wipe(Context context) {
        File base = context.getDatabasePath(FILE);
        new File(base.getPath()).delete();
        new File(base.getPath() + "-journal").delete();
        new File(base.getPath() + "-wal").delete();
        new File(base.getPath() + "-shm").delete();
        new File(base.getPath() + "-mj").delete();
    }

    // ------------------------------------------------------------------
    // Comprobaciones
    // ------------------------------------------------------------------

    /** Guardar, leer, borrar y filtrar por ciudad y calidad. */
    private static void prices(Repository repo, List<Check> checks) {
        repo.setPrice("Caerleon", "T4_RUNE", 1, 233L);
        checks.add(new Check("guarda un precio",
                repo.price("Caerleon", "T4_RUNE", 1) == 233L, "233"));

        repo.setPrice("Caerleon", "T4_RUNE", 1, 250L);
        checks.add(new Check("sobrescribe el mismo precio",
                repo.price("Caerleon", "T4_RUNE", 1) == 250L, "250"));

        repo.setPrice("Caerleon", "T4_RUNE", 3, 900L);
        checks.add(new Check("separa por calidad",
                repo.price("Caerleon", "T4_RUNE", 1) == 250L
                        && repo.price("Caerleon", "T4_RUNE", 3) == 900L, "1≠3"));

        List<String> ids = Arrays.asList("T4_RUNE", "T2_MAIN_SWORD");
        repo.setPrice("Caerleon", "T2_MAIN_SWORD", 1, 353L);
        Map<String, Long> found = repo.pricesFor("Caerleon", 1, ids);
        checks.add(new Check("consulta por lote de ids",
                found != null && Long.valueOf(353L).equals(found.get("T2_MAIN_SWORD")),
                "2 objetos"));

        repo.removePrice("Caerleon", "T4_RUNE", 3);
        checks.add(new Check("borra un precio",
                repo.price("Caerleon", "T4_RUNE", 3) == 0L, "0 tras borrar"));

        repo.setPrice("Thetford", "T4_RUNE", 1, 260L);
        checks.add(new Check("no mezcla ciudades",
                repo.price("Thetford", "T4_RUNE", 1) == 260L
                        && repo.price("Caerleon", "T4_RUNE", 1) == 250L, "dos ciudades"));
    }

    /**
     * Tandas de precio: las filas de una misma sincronización comparten
     * {@code run_id} y la pestaña Captura las enseña en una sola tarjeta.
     *
     * <p>Es la parte del esquema 21 que no se puede probar en el arnés sin
     * Android (hace falta SQLite de verdad), así que se comprueba aquí.</p>
     */
    private static void priceRuns(Repository repo, List<Check> checks) {
        long run = Repository.newPriceRunId();
        repo.setPrice("Thetford", "T3_BAG", 1, 111L, run);
        repo.setPrice("Martlock", "T3_BAG", 1, 222L, run);
        repo.setPrice("Caerleon", "T3_BAG", 1, 333L, run);

        com.dsh.albiontracker.data.PriceLogRun found = null;
        List<com.dsh.albiontracker.data.PriceLogRun> runs = repo.priceLogRuns(0);
        for (int i = 0; i < runs.size(); i++) {
            if (runs.get(i).runId() == run) {
                found = runs.get(i);
                break;
            }
        }
        checks.add(new Check("una tanda agrupa todos sus precios",
                found != null && found.prices() == 3 && found.items() == 1
                        && found.cities() == 3,
                found == null ? "sin tanda" : found.prices() + " precios · "
                        + found.items() + " objetos · " + found.cities() + " ciudades"));

        checks.add(new Check("la tanda se abre objeto por objeto",
                repo.priceLogRunRows(run, 0L, 0).size() == 3, "3 filas"));

        long other = Repository.newPriceRunId();
        repo.setPrice("Bridgewatch", "T3_BAG", 1, 444L, other);
        int groups = 0;
        runs = repo.priceLogRuns(0);
        for (int i = 0; i < runs.size(); i++) {
            long id = runs.get(i).runId();
            if (id == run || id == other) {
                groups++;
            }
        }
        checks.add(new Check("cada sincronización es su propia tanda",
                groups == 2, "tandas=" + groups));
    }

    /** Las cotizaciones de la API: se aplican, no duplican y no tocan lo igual. */
    private static void quotes(Repository repo, List<Check> checks) {
        List<com.dsh.albiontracker.data.PriceApi.Quote> quotes =
                new ArrayList<com.dsh.albiontracker.data.PriceApi.Quote>();
        quotes.add(quote("Caerleon", "T1_HIDE", 1, 120L));
        quotes.add(quote("Bridgewatch", "T1_HIDE", 1, 130L));
        int changed = repo.applyQuotes(quotes);
        checks.add(new Check("aplica un lote de cotizaciones",
                changed == 2 && repo.price("Bridgewatch", "T1_HIDE", 1) == 130L,
                "cambios=" + changed + " Bridgewatch="
                        + repo.price("Bridgewatch", "T1_HIDE", 1)));

        int again = repo.applyQuotes(quotes);
        checks.add(new Check("sin cambio real no reescribe", again == 0, "0 cambios"));

        List<com.dsh.albiontracker.data.PriceApi.Quote> bad =
                new ArrayList<com.dsh.albiontracker.data.PriceApi.Quote>();
        bad.add(quote("Caerleon", "T1_HIDE", 1, 0L));
        repo.applyQuotes(bad);
        checks.add(new Check("precio 0 no borra el guardado",
                repo.price("Caerleon", "T1_HIDE", 1) == 120L, "sigue 120"));
    }

    /** La oferta más barata de cualquier ciudad y la del Mercado Negro. */
    private static void cheapest(Repository repo, List<Check> checks) {
        repo.setPrice("Thetford", "T2_BAG", 1, 500L);
        repo.setPrice("Martlock", "T2_BAG", 2, 400L);
        repo.setPrice("Black Market", "T2_BAG", 1, 700L);

        Map<String, Repository.Deal> deals = repo.cheapestByItem();
        Repository.Deal deal = deals == null ? null : deals.get("T2_BAG");
        checks.add(new Check("compra más barata con su ciudad",
                deal != null && deal.price == 400L && "Martlock".equals(deal.city),
                deal == null ? "sin dato" : deal.city + " " + deal.price));

        checks.add(new Check("el Mercado Negro no cuenta como compra",
                deal != null && !"Black Market".equals(deal.city), "excluido"));

        Map<String, Repository.Deal> bm =
                repo.cheapestWithQuality("Black Market", Arrays.asList("T2_BAG"));
        Repository.Deal bmDeal = bm == null ? null : bm.get("T2_BAG");
        checks.add(new Check("calidad del anuncio del Mercado Negro",
                bmDeal != null && bmDeal.price == 700L && bmDeal.quality == 1,
                bmDeal == null ? "sin dato" : "calidad " + bmDeal.quality));
    }

    /** Exportar, vaciar e importar: los precios vuelven tal cual. */
    private static void backup(Repository repo, List<Check> checks) {
        long before = repo.price("Caerleon", "T4_RUNE", 1);
        long stampBefore = repo.priceUpdatedAt("Caerleon", "T4_RUNE", 1);
        String json = null;
        try {
            json = repo.exportJson();
        } catch (Exception error) {
            checks.add(new Check("exporta a JSON", false, String.valueOf(error)));
            return;
        }
        checks.add(new Check("exporta a JSON", json != null && json.length() > 50,
                json == null ? "null" : json.length() + " caracteres"));

        repo.clearPrices();
        checks.add(new Check("vaciar precios funciona",
                repo.price("Caerleon", "T4_RUNE", 1) == 0L, "0 tras vaciar"));

        boolean imported = false;
        try {
            repo.importJson(json);
            imported = true;
        } catch (Exception error) {
            checks.add(new Check("importa el JSON", false, String.valueOf(error)));
        }
        if (imported) {
            checks.add(new Check("importa el JSON", true, "sin error"));
            checks.add(new Check("el precio vuelve idéntico",
                    repo.price("Caerleon", "T4_RUNE", 1) == before,
                    "esperado " + before));
            // La fecha del dato tiene que viajar con el precio: sin ella la
            // app lo trata como "sin datos" y lo redescarga entero.
            long stampAfter = repo.priceUpdatedAt("Caerleon", "T4_RUNE", 1);
            checks.add(new Check("la fecha del precio sobrevive a la copia",
                    stampBefore > 0L && stampAfter == stampBefore,
                    "antes " + stampBefore + " después " + stampAfter));
        }
    }

    /**
     * El dinero de verdad: orden → recibir → vender, la carta repetida, el
     * respaldo con filas ilegibles y el borrado total.
     *
     * <p>Son las rutas que no tenía ninguna prueba y donde un error cuesta
     * plata: el beneficio se comprueba con un importe calculado a mano, no con
     * la misma aritmética de {@link Tax} que generó el valor guardado.</p>
     */
    private static void money(Repository repo, List<Check> checks) {
        long orderId = repo.insertOrder(new Order("Caerleon", "T4_BAG", "Bolsa T4", 1,
                10_000L, Tax.ORDER_TAX_BP, 10));
        checks.add(new Check("se da de alta una orden", orderId > 0L, "id=" + orderId));

        repo.receive(orderId, 10);
        Stock lot = null;
        List<Stock> stock = repo.listStock("Caerleon");
        for (int i = 0; i < stock.size(); i++) {
            if ("T4_BAG".equals(stock.get(i).itemId())) {
                lot = stock.get(i);
            }
        }
        checks.add(new Check("recibir la orden crea el lote",
                lot != null && lot.quantity() == 10,
                lot == null ? "sin lote" : "uds=" + lot.quantity()));

        if (lot != null) {
            long salePrice = 12_000L;
            int taxBp = 400;
            repo.sellStock(lot.id(), 4, "Caerleon", salePrice, taxBp);
            List<Sale> sales = repo.listSales(0L);
            Sale last = sales.isEmpty() ? null : sales.get(0);
            // Cálculo a mano, independiente de Tax:
            //   coste de la orden (10.000 con 250 bp):
            //     (10.000 * 10.250 + 5.000) / 10.000 = 10.250
            //   retorno limpio de la venta (12.000 con 400 bp):
            //     (12.000 * 9.600 + 5.000) / 10.000 = 11.520
            //   beneficio unitario: 11.520 - 10.250 = 1.270
            //   beneficio de las 4 unidades: 1.270 * 4 = 5.080
            long expectedProfit = 5_080L;
            checks.add(new Check("la venta guarda el beneficio neto de la operación",
                    last != null && last.netProfit() == expectedProfit,
                    "esperado " + expectedProfit + ", hay "
                            + (last == null ? "nada" : String.valueOf(last.netProfit()))));
            Stock after = null;
            List<Stock> rest = repo.listStock("Caerleon");
            for (int i = 0; i < rest.size(); i++) {
                if (rest.get(i).id() == lot.id()) {
                    after = rest.get(i);
                }
            }
            checks.add(new Check("vender descuenta las unidades del lote",
                    after != null && after.quantity() == 6,
                    after == null ? "sin lote" : "uds=" + after.quantity()));
        }

        repo.addCapturedTrade("T4_BAG", "Bolsa T4", "Caerleon", "buy", 500L, 1, 0L, "selftest-1");
        repo.addCapturedTrade("T4_BAG", "Bolsa T4", "Caerleon", "buy", 500L, 1, 0L, "selftest-1");
        int trades = repo.trades("buy", null).size();
        checks.add(new Check("una carta repetida no duplica el trade",
                trades == 1, "trades=" + trades));

        repo.setPrice("Caerleon", "T4_BAG", 1, 777L);
        boolean rejected = false;
        try {
            repo.importJson("{\"version\":2,\"orders\":[{\"itemId\":null}]}");
        } catch (Exception expected) {
            rejected = true;
        }
        checks.add(new Check("un respaldo con filas ilegibles se rechaza",
                rejected, "no lanzó"));
        checks.add(new Check("el rechazo no toca los datos",
                repo.price("Caerleon", "T4_BAG", 1) == 777L, "precio perdido"));

        repo.resetAll();
        checks.add(new Check("resetAll conserva los precios",
                repo.price("Caerleon", "T4_BAG", 1) == 777L, "precio perdido"));
        checks.add(new Check("resetAll borra trades",
                repo.trades("buy", null).isEmpty(), "quedan trades"));
        checks.add(new Check("resetAll borra el almacén",
                repo.listStock(null).isEmpty(), "queda stock"));
    }

    // ------------------------------------------------------------------
    // Utilidades
    // ------------------------------------------------------------------

    /** Cotización mínima, con la fecha "ahora". */
    private static com.dsh.albiontracker.data.PriceApi.Quote quote(String city, String id,
                                                                   int quality, long price) {
        return new com.dsh.albiontracker.data.PriceApi.Quote(id, city, quality,
                price, price, 0L, 0L);
    }

    /** Texto del informe: resumen + una línea por comprobación fallida. */
    private static String report(List<Check> checks) {
        int ok = 0;
        StringBuilder failures = new StringBuilder();
        for (int i = 0; i < checks.size(); i++) {
            Check check = checks.get(i);
            if (check.ok) {
                ok++;
            } else {
                failures.append("\n· ").append(check.name).append(" → ").append(check.detail);
            }
        }
        int total = checks.size();
        String summary = (total - ok) == 0
                ? "Autopruebas: " + total + " comprobaciones, 0 fallos"
                : "Autopruebas: " + total + " comprobaciones, " + (total - ok) + " FALLOS"
                        + failures;
        com.dsh.albiontracker.AppLog.log("Autopruebas", summary.replace('\n', ' '));
        return summary;
    }
}

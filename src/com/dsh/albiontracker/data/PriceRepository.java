package com.dsh.albiontracker.data;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteDatabaseLockedException;
import android.database.sqlite.SQLiteTableLockedException;
import android.os.Looper;

import com.dsh.albiontracker.AppLog;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Precios: lectura y escritura de {@code prices}, histórico de cambios
 * ({@code price_log}), tandas de sincronización y consultas por lote.
 *
 * <p>Es la zona que más creció (AODP, la captura y el Mercado escriben aquí) y
 * la que tenía más helpers de fechas, de troceo de ids y de agrupación por
 * minuto. Separarla del catálogo y del comercio deja el SQL de precios en un
 * solo sitio.</p>
 *
 * <p>Comparte con la fachada {@link Repository#writePrice},
 * {@link Repository#readPrice} y {@link Repository#resolveItemName} porque la
 * venta del almacén también escribe precios: se quedan en {@link Repository}
 * para no duplicar la política de «mismo valor = solo {@code updated_at}» ni
 * el nombre del catálogo. El contador de tandas vive aquí, en un único
 * {@code static}, para que dos sincronizaciones no compartan tanda.</p>
 */
final class PriceRepository {

    /** Fachada dueña de la conexión; aquí nunca se guarda una base propia. */
    private final Repository repository;

    PriceRepository(Repository repository) {
        this.repository = repository;
    }

    /**
     * Base de datos de la fachada: la apertura perezosa ({@code db()}) y
     * {@code close()} viven solo allí, así que todos los repositorios ven
     * siempre la misma conexión mientras la fachada siga abierta. Tras
     * {@code close()} la fachada ya no reabre (M-22) y esta llamada lanza
     * {@link IllegalStateException}.
     */
    private SQLiteDatabase db() {
        return repository.database();
    }

    /**
     * Intentos de una escritura de precios. La primera puede fallar con
     * {@code SQLITE_BUSY} (otra conexión escribiendo: importJson,
     * saveCaptureSession…) y se reintenta con la conexión actual, con un tope
     * para no quedarse en bucle. Mismo patrón que {@code TradeRepository#write()}.
     */
    private static final int WRITE_ATTEMPTS = 3;

    /** Trabajo de escritura que puede repetirse tal cual si la base estaba ocupada. */
    private interface Write<T> {
        T run(SQLiteDatabase db);
    }

    /**
     * Ejecuta una escritura y la reintenta si la base estaba bloqueada
     * ({@link SQLiteDatabaseLockedException}/{@link SQLiteTableLockedException})
     * o si la conexión se cerró entre {@code db()} y el momento de usarla
     * ({@link IllegalStateException}).
     *
     * <p>El reintento sirve para el cierre concurrente dentro de la misma
     * instancia viva; una fachada ya cerrada no se reabre (M-22), así que en
     * ese caso la escritura termina lanzando la excepción, que la pantalla o
     * {@code DataThread} captura.</p>
     */
    private <T> T write(Write<T> work) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= WRITE_ATTEMPTS; attempt++) {
            try {
                return work.run(db());
            } catch (SQLiteDatabaseLockedException busy) {
                last = busy;
            } catch (SQLiteTableLockedException busyTable) {
                last = busyTable;
            } catch (IllegalStateException closed) {
                last = closed;
            }
            if (attempt < WRITE_ATTEMPTS) {
                pauseBeforeRetry(attempt);
            }
        }
        AppLog.failure("Repository", "PriceRepository#write", last);
        if (last != null) {
            throw last;
        }
        throw new IllegalStateException("escritura de precios fallida sin causa");
    }

    /** Espera corta entre intentos; en el hilo principal solo cede el turno. */
    private static void pauseBeforeRetry(int attempt) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Thread.yield();
            return;
        }
        try {
            Thread.sleep(50L * attempt);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /** Tope del diario interno de cambios de precio (opción B). */
    private static final int PRICE_LOG_LIMIT = 20000;

    private static final java.util.concurrent.atomic.AtomicInteger LOG_WRITES =
            new java.util.concurrent.atomic.AtomicInteger();

    /** Recorta el diario a las últimas {@value #PRICE_LOG_LIMIT} entradas. */
    static void trimPriceLog(SQLiteDatabase db) {
        if (LOG_WRITES.incrementAndGet() % 100 != 0) {
            return;
        }
        Cursor c = null;
        long keepFrom = -1L;
        try {
            c = db.rawQuery("SELECT _id FROM " + Db.T_PRICE_LOG
                    + " ORDER BY _id DESC LIMIT 1 OFFSET " + (PRICE_LOG_LIMIT - 1), null);
            if (c.moveToFirst()) {
                keepFrom = c.getLong(0);
            }
        } catch (RuntimeException error) {
            AppLog.failure("Repository", "Repository#trimPriceLog", error);
            return;
        } finally {
            if (c != null) {
                c.close();
            }
        }
        if (keepFrom > 0L) {
            try {
                db.delete(Db.T_PRICE_LOG, "_id < ?", new String[]{String.valueOf(keepFrom)});
            } catch (RuntimeException error) {
                AppLog.failure("Repository", "Repository#trimPriceLog", error);
                // sin recorte si falla
            }
        }
    }

    /** Recorta el diario ahora mismo (una vez por arranque). */
    public void trimLogNow() {
        repository.acquireReader();
        try {
            SQLiteDatabase db = db();
            Cursor c = db.rawQuery("SELECT _id FROM " + Db.T_PRICE_LOG
                    + " ORDER BY _id DESC LIMIT 1 OFFSET " + (PRICE_LOG_LIMIT - 1), null);
            long keepFrom = -1L;
            try {
                if (c.moveToFirst()) {
                    keepFrom = c.getLong(0);
                }
            } finally {
                c.close();
            }
            if (keepFrom > 0L) {
                db.delete(Db.T_PRICE_LOG, "_id < ?", new String[]{String.valueOf(keepFrom)});
            }
        } catch (RuntimeException error) {
            AppLog.failure("Repository", "Repository#trimLogNow", error);
            // sin recorte si falla
        } finally {
            repository.releaseReader();
        }
    }

    private static final String[] PRICE_LOG_COLS = {
            "_id", "city", "item_id", "item_name", "quality", "old_price", "new_price", "at",
            "run_id"};

    /**
     * Última tanda de precios repartida en este proceso.
     *
     * <p>La tanda se numera con la hora (ms) del momento en que empieza la
     * sincronización, así que el valor es único, creciente y legible, y no hace
     * falta consultar la base. El contador solo entra si dos sincronizaciones
     * empiezan en el mismo milisegundo: sin él compartirían tanda y la pantalla
     * las juntaría en una sola tarjeta.</p>
     */
    private static long lastPriceRunId;

    /**
     * Abre una tanda de precios: todas las filas escritas con el id que
     * devuelve esto se agrupan juntas en la pestaña Captura.
     */
    public static synchronized long newPriceRunId() {
        long id = Math.max(System.currentTimeMillis(), lastPriceRunId + 1L);
        lastPriceRunId = id;
        return id;
    }

    // ------------------------------------------------------------------
    // Precios
    // ------------------------------------------------------------------
    /**
     * Precio guardado de un objeto en una ciudad y calidad.
     *
     * @return el precio, o 0 si no hay registro
     */
    public long price(String city, String itemId, int quality) {
        if (!validPriceKey(city, itemId, quality)) {
            return 0L;
        }
        repository.acquireReader();
        try {
            long found = Repository.readPrice(db(), city, itemId, quality);
            return found < 0L ? 0L : found;
        } finally {
            repository.releaseReader();
        }
    }

    /** Precio guardado de un objeto en una ciudad y calidad, o 0. */
    public long priceAt(String city, String itemId, int quality) {
        repository.acquireReader();
        Cursor c = null;
        try {
            c = db().rawQuery("SELECT price FROM prices WHERE city=? AND item_id=?"
                            + " AND quality=? LIMIT 1",
                    new String[]{city, itemId, String.valueOf(quality)});
            return c.moveToFirst() ? c.getLong(0) : 0L;
        } catch (RuntimeException error) {
            return 0L;
        } finally {
            Repository.closeQuietly(c);
            repository.releaseReader();
        }
    }

    /**
     * Precios guardados de varios objetos en una ciudad y calidad, en
     * <b>una sola consulta</b> por cada 500 ids (nunca una por objeto).
     *
     * <p>Devuelve {@code item_id -> precio} solo para los objetos que tienen
     * fila en {@code prices}; un 0 se incluye tal cual porque 0 es un precio
     * guardado válido. Los ids nulos, vacíos o repetidos se ignoran; un
     * mercado vacío, una calidad fuera de 1..5 o una lista vacía devuelven un
     * mapa vacío en lugar de lanzar: pintar una lista nunca debe romper la
     * UI.</p>
     *
     * <p>Existe para sustituir el patrón N+1 de
     * {@link Repository#price(String, String, int)} al dibujar la lista del Mercado
     * (hasta cientos de filas).</p>
     */
    public java.util.Map<String, Long> pricesFor(String city, int quality,
                                                 java.util.List<String> itemIds) {
        java.util.Map<String, Long> out = new java.util.HashMap<String, Long>();
        String key = Repository.textOrNull(city);
        if (key == null || quality < 1 || quality > 5 || itemIds == null || itemIds.isEmpty()) {
            return out;
        }
        java.util.Set<String> unique = new java.util.LinkedHashSet<String>();
        for (int i = 0; i < itemIds.size(); i++) {
            String itemId = Repository.textOrNull(itemIds.get(i));
            if (itemId != null) {
                unique.add(itemId);
            }
        }
        if (unique.isEmpty()) {
            return out;
        }
        repository.acquireReader();
        try {
            java.util.ArrayList<String> ids = new java.util.ArrayList<String>(unique);
            // SQLite admite 999 argumentos por consulta: 500 ids + ciudad + calidad.
            final int chunkSize = 500;
            for (int start = 0; start < ids.size(); start += chunkSize) {
                int end = start + chunkSize;
                if (end > ids.size()) {
                    end = ids.size();
                }
                int count = end - start;
                StringBuilder selection = new StringBuilder(48 + count * 3)
                        .append("city = ? AND quality = ? AND item_id IN (");
                String[] args = new String[count + 2];
                args[0] = key;
                args[1] = Integer.toString(quality);
                for (int i = 0; i < count; i++) {
                    if (i > 0) {
                        selection.append(',');
                    }
                    selection.append('?');
                    args[i + 2] = ids.get(start + i);
                }
                selection.append(')');
                Cursor c = null;
                try {
                    c = db().query(Db.T_PRICES, new String[]{"item_id", "price"},
                            selection.toString(), args, null, null, null);
                    while (c.moveToNext()) {
                        String itemId = c.getString(0);
                        if (itemId != null && itemId.length() > 0) {
                            out.put(itemId, Long.valueOf(c.getLong(1)));
                        }
                    }
                } finally {
                    Repository.closeQuietly(c);
                }
            }
            return out;
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Fecha (ms) de la última escritura del precio, o 0 si no hay fila.
     *
     * <p>La escribe {@link Repository#setPrice(String, String, int, long)} y
     * {@link Repository#applyQuotes(List)}; las filas anteriores al esquema 7 valen 0,
     * que la UI pinta como "sin datos".</p>
     */
    public long priceUpdatedAt(String city, String itemId, int quality) {
        String keyCity = Repository.textOrNull(city);
        String keyItem = Repository.textOrNull(itemId);
        if (keyCity == null || keyItem == null || quality < 1 || quality > 5) {
            return 0L;
        }
        repository.acquireReader();
        try {
            return readUpdatedAt(db(), keyCity, keyItem, quality);
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Fechas (ms) de los precios guardados de {@code itemIds} en una ciudad y
     * calidad; los objetos sin fila no aparecen en el mapa (o valen 0).
     *
     * <p>Misma forma que {@link Repository#pricesFor(String, int, List)} para que el
     * diálogo de objeto resuelva precio y fecha en una sola pasada.</p>
     */
    public java.util.Map<String, Long> priceUpdatedFor(String city,
                                                       java.util.List<String> itemIds,
                                                       int quality) {
        java.util.Map<String, Long> out = new java.util.HashMap<String, Long>();
        String key = Repository.textOrNull(city);
        if (key == null || quality < 1 || quality > 5 || itemIds == null || itemIds.isEmpty()) {
            return out;
        }
        java.util.Set<String> unique = new java.util.LinkedHashSet<String>();
        for (int i = 0; i < itemIds.size(); i++) {
            String itemId = Repository.textOrNull(itemIds.get(i));
            if (itemId != null) {
                unique.add(itemId);
            }
        }
        if (unique.isEmpty()) {
            return out;
        }
        repository.acquireReader();
        try {
            java.util.ArrayList<String> ids = new java.util.ArrayList<String>(unique);
            // SQLite admite 999 argumentos por consulta: 500 ids + ciudad + calidad.
            final int chunkSize = 500;
            for (int start = 0; start < ids.size(); start += chunkSize) {
                int end = start + chunkSize;
                if (end > ids.size()) {
                    end = ids.size();
                }
                int count = end - start;
                StringBuilder selection = new StringBuilder(48 + count * 3)
                        .append("city = ? AND quality = ? AND item_id IN (");
                String[] args = new String[count + 2];
                args[0] = key;
                args[1] = Integer.toString(quality);
                for (int i = 0; i < count; i++) {
                    if (i > 0) {
                        selection.append(',');
                    }
                    selection.append('?');
                    args[i + 2] = ids.get(start + i);
                }
                selection.append(')');
                Cursor c = null;
                try {
                    c = db().query(Db.T_PRICES, new String[]{"item_id", "updated_at"},
                            selection.toString(), args, null, null, null);
                    while (c.moveToNext()) {
                        String itemId = c.getString(0);
                        if (itemId != null && itemId.length() > 0) {
                            out.put(itemId, Long.valueOf(c.getLong(1)));
                        }
                    }
                } finally {
                    Repository.closeQuietly(c);
                }
            }
            return out;
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Fija el precio de un objeto en una ciudad. Si cambia respecto al anterior
     * (o no existía) se registra una entrada en {@code price_log}.
     *
     * <p>Es una tanda de una sola fila. Para que varios cambios queden en la
     * misma tanda, pide el id con {@link Repository#newPriceRunId()} y usa
     * {@link #setPrice(String, String, int, long, long)}.</p>
     */
    public void setPrice(String city, String itemId, int quality, long price) {
        repository.acquireReader();
        try {
            setPrice(city, itemId, quality, price, newPriceRunId());
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Igual que {@link Repository#setPrice(String, String, int, long)} pero apuntando el
     * cambio en la tanda {@code runId}: lo usan los volcados que guardan muchos
     * precios de golpe, para que la pestaña Captura los enseñe juntos.
     */
    public void setPrice(final String city, final String itemId, final int quality,
                         final long price, final long runId) {
        if (!validPriceKey(city, itemId, quality)) {
            // Un mercado sin seleccionar no es un error de la app: la ficha ya
            // valida antes de guardar y aquí se ignora en vez de tumbar la UI.
            return;
        }
        if (price < 0L) {
            throw new IllegalArgumentException("price < 0: " + price);
        }
        repository.acquireReader();
        try {
            write(new Write<Void>() {
                @Override
                public Void run(SQLiteDatabase db) {
                    db.beginTransaction();
                    try {
                        String name = Repository.resolveItemName(db, itemId);
                        Repository.writePrice(db, city, itemId, name, quality, price,
                                System.currentTimeMillis(), runId);
                        db.setTransactionSuccessful();
                    } finally {
                        db.endTransaction();
                    }
                    return null;
                }
            });
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Aplica cotizaciones externas de AODP a {@code prices} en <b>una sola
     * transacción</b>.
     *
     * <p>Por cada cotización el precio es la oferta de venta más barata
     * ({@code sellMin}) si es mayor que 0; si no, la orden de compra más alta
     * ({@code buyMax}). Cuando ambos son 0 la API no tiene dato: la fila se
     * salta y no se toca lo que el usuario ya tenía guardado. Si el precio es
     * idéntico al guardado no se escribe nada (ni fila ni {@code updated_at});
     * si cambia, se hace un {@code REPLACE} sobre (city, item_id, quality) y se
     * registra una entrada en {@code price_log}, igual que
     * {@link Repository#setPrice(String, String, int, long)}.</p>
     *
     * <p>{@code updated_at} guarda la fecha que trae la propia cotización
     * ({@code sellMinDate} en las ciudades, {@code buyMaxDate} en el Mercado
     * Negro), no la de la sincronización; si no se puede leer se usa
     * {@link System#currentTimeMillis()}. El {@code at} de {@code price_log}
     * sigue siendo la hora real del cambio.</p>
     *
     * <p>Las cotizaciones inválidas (ciudad o id vacíos, calidad fuera de
     * 1..5) se ignoran sin abortar el lote. La UI llama a este método desde un
     * hilo de trabajo; el {@code synchronized} de {@link #db()} cubre la
     * apertura.</p>
     *
     * @return cuántos precios cambiaron realmente (0 si ninguno)
     */
    public int applyQuotes(List<PriceApi.Quote> quotes) {
        repository.acquireReader();
        try {
            return applyQuotes(quotes, newPriceRunId());
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Igual que {@link Repository#applyQuotes(List)}, pero apuntando todas las filas en
     * la tanda {@code runId}.
     *
     * <p>Una sincronización completa se pide en varios lotes con pausas (los
     * ocho mercados, cien ids cada vez). Compartiendo la tanda, la pestaña
     * Captura enseña <b>una</b> tarjeta por sincronización en vez de una por
     * lote; el id lo abre quien conduce la sincronización.</p>
     */
    public int applyQuotes(final List<PriceApi.Quote> quotes, final long runId) {
        if (quotes == null || quotes.isEmpty()) {
            return 0;
        }
        repository.acquireReader();
        try {
            return write(new Write<Integer>() {
                @Override
                public Integer run(SQLiteDatabase db) {
                    long now = System.currentTimeMillis();
                    int changed = 0;
                    // Nombres ya resueltos en este lote: antes se hacía un SELECT
                    // por cada precio cambiado (100 por lote) dentro de la misma
                    // transacción.
                    java.util.Map<String, String> names =
                            new java.util.HashMap<String, String>();
                    db.beginTransaction();
                    try {
                        for (int i = 0; i < quotes.size(); i++) {
                            PriceApi.Quote quote = quotes.get(i);
                            if (quote == null) {
                                continue;
                            }
                            String city = Repository.textOrNull(quote.city());
                            String itemId = Repository.textOrNull(quote.itemId());
                            int quality = quote.quality();
                            if (city == null || itemId == null || quality < 1 || quality > 5) {
                                continue;
                            }
                            long price = quote.price();
                            if (price <= 0L) {
                                continue; // sin dato: se conserva el precio guardado
                            }
                            // La fecha que se guarda es la del dato de AODP, no la
                            // de la sincronizacion: asi el "hace N min" del
                            // dialogo es real.
                            long updatedAt = quoteUpdatedAt(quote, now);
                            long previous = Repository.readPrice(db, city, itemId, quality);
                            if (previous == price) {
                                // Sin cambio real no se escribe nada: ni la fila ni
                                // el updated_at. Ese updated_at es la fecha del
                                // dato de AODP, y refrescarla sin cambio falsearia
                                // la frescura que consulta idsStaleFor().
                                continue;
                            }
                            ContentValues values = new ContentValues();
                            values.put("city", city);
                            values.put("item_id", itemId);
                            values.put("quality", quality);
                            values.put("price", price);
                            values.put("updated_at", updatedAt);
                            db.insertWithOnConflict(Db.T_PRICES, null, values,
                                    SQLiteDatabase.CONFLICT_REPLACE);

                            String itemName = names.get(itemId);
                            if (itemName == null) {
                                itemName = Repository.resolveItemName(db, itemId);
                                names.put(itemId, itemName);
                            }
                            ContentValues log = new ContentValues();
                            log.put("city", city);
                            log.put("item_id", itemId);
                            log.put("item_name", itemName);
                            log.put("quality", quality);
                            log.put("old_price", previous < 0L ? 0L : previous);
                            log.put("new_price", price);
                            log.put("at", now);
                            log.put("run_id", runId < 0L ? 0L : runId);
                            db.insertOrThrow(Db.T_PRICE_LOG, null, log);
                            trimPriceLog(db);
                            changed++;
                        }
                        db.setTransactionSuccessful();
                    } finally {
                        db.endTransaction();
                    }
                    return Integer.valueOf(changed);
                }
            }).intValue();
        } finally {
            repository.releaseReader();
        }
    }

    /** Formato ISO que manda AODP en las fechas de precio (siempre en UTC). */
    private static final String QUOTE_DATE_PATTERN = "yyyy-MM-dd'T'HH:mm:ss";

    /** Mismo instante pero con zona explícita ({@code Z} o {@code ±HH:MM}). */
    private static final String QUOTE_DATE_ZONED_PATTERN = "yyyy-MM-dd'T'HH:mm:ssXXX";

    /**
     * Formatter estricto y por hilo: {@code SimpleDateFormat} no es
     * thread-safe, y con {@code lenient} una fecha imposible (31 de febrero)
     * rodaba al mes siguiente en vez de descartarse.
     */
    private static final ThreadLocal<SimpleDateFormat> QUOTE_DATE =
            new ThreadLocal<SimpleDateFormat>() {
                @Override
                protected SimpleDateFormat initialValue() {
                    SimpleDateFormat format =
                            new SimpleDateFormat(QUOTE_DATE_PATTERN, Locale.US);
                    format.setLenient(false);
                    format.setTimeZone(TimeZone.getTimeZone("UTC"));
                    return format;
                }
            };

    /**
     * Formatter de las fechas que traen la zona explícita.
     *
     * <p>{@code XXX} acepta {@code Z} y {@code +02:00}/{@code -05:00}, y al
     * aplicarlo el {@link Date} resultante queda en el instante correcto
     * (B-04). Antes el sufijo se recortaba y se leía como UTC, así que una
     * fecha con {@code +02:00} se guardaba 2 h desplazada y una con
     * {@code -05:00} ni siquiera se reconocía y caía a la hora local.</p>
     */
    private static final ThreadLocal<SimpleDateFormat> QUOTE_DATE_ZONED =
            new ThreadLocal<SimpleDateFormat>() {
                @Override
                protected SimpleDateFormat initialValue() {
                    SimpleDateFormat format =
                            new SimpleDateFormat(QUOTE_DATE_ZONED_PATTERN, Locale.US);
                    format.setLenient(false);
                    format.setTimeZone(TimeZone.getTimeZone("UTC"));
                    return format;
                }
            };

    /**
     * Fecha (ms) del dato de una cotizacion de AODP: {@code sellMinDate} para
     * las ciudades y {@code buyMaxDate} para el Mercado Negro (los dos campos
     * que publica el endpoint de precios).
     *
     * <p>Si el campo esperado viene vacio, se prueba el otro; si ninguno se
     * puede leer se devuelve {@code fallback} (la hora local), de modo que una
     * fecha rara nunca deja la fila sin {@code updated_at}.</p>
     */
    private static long quoteUpdatedAt(PriceApi.Quote quote, long fallback) {
        if (quote == null) {
            return fallback;
        }
        String city = Repository.textOrNull(quote.city());
        boolean black = Repository.MARKET_BLACK.equalsIgnoreCase(city == null ? "" : city);
        String primary = black ? quote.buyMaxDate() : quote.sellMinDate();
        String secondary = black ? quote.sellMinDate() : quote.buyMaxDate();
        long millis = parseQuoteDate(primary);
        if (millis <= 0L) {
            millis = parseQuoteDate(secondary);
        }
        return millis > 0L ? millis : fallback;
    }

    /**
     * Convierte la fecha ISO de AODP ({@code "2026-11-17T15:00:00"}) a
     * milisegundos UTC.
     *
     * <p>Tolera fracciones de segundo (se recortan: no cambian la frescura) y
     * <b>aplica</b> el sufijo de zona cuando lo hay: {@code Z} o
     * {@code ±HH:MM}. Si el sufijo no se puede interpretar, devuelve 0 y el
     * llamador usa la hora local.</p>
     */
    private static long parseQuoteDate(String value) {
        String text = Repository.textOrNull(value);
        if (text == null) {
            return 0L;
        }
        int dot = text.indexOf('.');
        if (dot > 0) {
            // "…15:00:00.123Z": la fracción sobra para lo que se guarda.
            text = text.substring(0, dot);
        }
        try {
            SimpleDateFormat format;
            if (text.length() == 19) {
                format = QUOTE_DATE.get();
            } else {
                // Con zona explícita se usa el formateador que la interpreta
                // (XXX) en vez de recortarla y darla por UTC (B-04).
                format = QUOTE_DATE_ZONED.get();
            }
            Date parsed = format.parse(text);
            if (parsed == null) {
                return 0L;
            }
            long millis = parsed.getTime();
            return millis > 0L ? millis : 0L;
        } catch (ParseException error) {
            return 0L;
        }
    }

    /**
     * Borra el precio guardado de un objeto en un mercado y calidad.
     *
     * <p>No toca {@code price_log}: el histórico de cambios se conserva tal
     * cual estaba (borrar un precio no es un cambio de precio) y tampoco se
     * registra ninguna entrada nueva. Es idempotente: si la fila no existe no
     * hace nada.</p>
     *
     * <p>Los argumentos inválidos (mercado o id vacíos, calidad fuera de 1..5)
     * se ignoran sin lanzar: la UI puede llamar con un valor pendiente sin
     * romperse.</p>
     */
    public void removePrice(final String market, final String itemId, final int quality) {
        if (market == null || market.length() == 0) {
            return;
        }
        if (itemId == null || itemId.length() == 0) {
            return;
        }
        if (quality < 1 || quality > 5) {
            return;
        }
        repository.acquireReader();
        try {
            write(new Write<Void>() {
                @Override
                public Void run(SQLiteDatabase db) {
                    db.delete(Db.T_PRICES, "city = ? AND item_id = ? AND quality = ?",
                            new String[]{market, itemId, Integer.toString(quality)});
                    return null;
                }
            });
        } finally {
            repository.releaseReader();
        }
    }

    /** Borra los precios guardados (al cambiar de servidor no valen). */
    public void clearPrices() {
        repository.acquireReader();
        try {
            db().delete("prices", null, null);
        } catch (RuntimeException error) {
            AppLog.failure("Repository", "Repository#clearPrices", error);
            // nada
        } finally {
            repository.releaseReader();
        }
    }

    /** Calidad del precio más bajo de cada objeto (cualquier ciudad). */
    public java.util.Map<String, Integer> cheapestQuality(java.util.List<String> ids) {
        java.util.Map<String, Integer> out = new java.util.HashMap<String, Integer>();
        if (ids == null || ids.isEmpty()) {
            return out;
        }
        repository.acquireReader();
        try {
            java.util.Map<String, Long> best = new java.util.HashMap<String, Long>();
            for (int i = 0; i < ids.size(); i += 400) {
                int to = Math.min(ids.size(), i + 400);
                java.util.List<String> chunk = ids.subList(i, to);
                StringBuilder marks = new StringBuilder();
                for (int k = 0; k < chunk.size(); k++) {
                    if (k > 0) {
                        marks.append(",");
                    }
                    marks.append("?");
                }
                String[] args = chunk.toArray(new String[chunk.size()]);
                Cursor cursor = null;
                try {
                    cursor = db().rawQuery("SELECT item_id, quality, price FROM prices"
                            + " WHERE price > 0 AND item_id IN (" + marks + ")", args);
                    while (cursor.moveToNext()) {
                        String id = cursor.getString(0);
                        int quality = cursor.getInt(1);
                        long price = cursor.getLong(2);
                        Long current = best.get(id);
                        if (current == null || price < current.longValue()) {
                            best.put(id, price);
                            out.put(id, quality);
                        }
                    }
                } catch (RuntimeException error) {
                    return out;
                } finally {
                    if (cursor != null) {
                        cursor.close();
                    }
                }
            }
            return out;
        } finally {
            repository.releaseReader();
        }
    }

    /** Precio mínimo entre todas las calidades, por objeto. */
    public java.util.Map<String, Long> pricesForAnyQuality(String city, java.util.List<String> ids) {
        repository.acquireReader();
        try {
            java.util.Map<String, Long> out = new java.util.HashMap<String, Long>();
            for (int q = 1; q <= 5; q++) {
                java.util.Map<String, Long> found = pricesFor(city, q, ids);
                if (found == null) {
                    continue;
                }
                for (java.util.Map.Entry<String, Long> e : found.entrySet()) {
                    Long current = out.get(e.getKey());
                    if (current == null || e.getValue().longValue() < current.longValue()) {
                        out.put(e.getKey(), e.getValue());
                    }
                }
            }
            return out;
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Para cada objeto, el precio más barato de una ciudad y la calidad de ese
     * precio. Sirve para el Mercado Negro, donde solo hay venta: así la fila
     * puede enseñar la calidad del anuncio más barato en lugar de un guion.
     */
    public java.util.Map<String, Repository.Deal> cheapestWithQuality(String city,
                                                          java.util.List<String> ids) {
        java.util.Map<String, Repository.Deal> out =
                new java.util.HashMap<String, Repository.Deal>();
        if (city == null || ids == null || ids.isEmpty()) {
            return out;
        }
        repository.acquireReader();
        try {
            for (int quality = 1; quality <= 5; quality++) {
                java.util.Map<String, Long> found = pricesFor(city, quality, ids);
                if (found == null) {
                    continue;
                }
                for (java.util.Map.Entry<String, Long> e : found.entrySet()) {
                    long price = e.getValue() == null ? 0L : e.getValue().longValue();
                    if (price <= 0L) {
                        continue;
                    }
                    Repository.Deal current = out.get(e.getKey());
                    if (current == null || price < current.price) {
                        out.put(e.getKey(), new Repository.Deal(city, price, quality));
                    }
                }
            }
            return out;
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Para cada objeto, la ciudad y el precio de COMPRA más baratos de todo lo
     * guardado (cualquier ciudad y calidad). El Mercado Negro queda fuera: es
     * el sitio donde se vende, no una fuente de compra para revender.
     */
    public java.util.Map<String, Repository.Deal> cheapestByItem() {
        java.util.Map<String, Repository.Deal> out =
                new java.util.HashMap<String, Repository.Deal>();
        repository.acquireReader();
        Cursor cursor = null;
        try {
            cursor = db().rawQuery(
                    "SELECT item_id, city, price, quality FROM prices"
                            + " WHERE price > 0 AND city <> 'Black Market'"
                            + " ORDER BY item_id, price ASC", null);
            while (cursor.moveToNext()) {
                String id = cursor.getString(0);
                if (id == null || out.containsKey(id)) {
                    continue; // ya está el más barato de ese objeto
                }
                out.put(id, new Repository.Deal(cursor.getString(1), cursor.getLong(2),
                        cursor.getInt(3)));
            }
        } catch (RuntimeException error) {
            return out;
        } finally {
            if (cursor != null) {
                cursor.close();
            }
            repository.releaseReader();
        }
        return out;
    }

    /**
     * Oferta más barata de un objeto (sin Black Market), o {@code null}.
     *
     * <p>La usa la pantalla de Mercado para refrescar UNA fila después de
     * guardar o quitar un precio sin recargar la lista entera.</p>
     */
    public Repository.Deal cheapestFor(String itemId) {
        if (itemId == null || itemId.length() == 0) {
            return null;
        }
        repository.acquireReader();
        Cursor cursor = null;
        try {
            cursor = db().rawQuery("SELECT city, price, quality FROM prices"
                    + " WHERE item_id=? AND price>0 AND city<>'Market' AND city<>'Black Market'"
                    + " ORDER BY price ASC LIMIT 1", new String[]{itemId});
            if (!cursor.moveToFirst()) {
                return null;
            }
            return new Repository.Deal(cursor.getString(0), cursor.getLong(1), cursor.getInt(2));
        } catch (RuntimeException error) {
            return null;
        } finally {
            Repository.closeQuietly(cursor);
            repository.releaseReader();
        }
    }

    /** Peso (gramos), daño y tipo de equipo de un objeto. */
    public long[] statsOf(String itemId) {
        long[] out = new long[]{0L, 0L};
        if (itemId == null) {
            return out;
        }
        repository.acquireReader();
        Cursor cursor = null;
        try {
            cursor = db().rawQuery("SELECT weight, damage, slot FROM items WHERE item_id = ?",
                    new String[]{itemId});
            if (cursor.moveToFirst()) {
                out[0] = cursor.getLong(0);
                out[1] = cursor.getLong(1);
                return out;
            }
        } catch (RuntimeException error) {
            return new long[]{0L, 0L};
        } finally {
            if (cursor != null) {
                cursor.close();
            }
            repository.releaseReader();
        }
        return out;
    }

    /** Ids del catálogo que todavía no tienen precio para ese mercado y calidad. */
    public java.util.List<String> idsWithoutPrice(String city, int quality,
                                                  java.util.List<String> ids) {
        return idsWithoutPrice(city, quality, ids, SyncScheduler.STALE_MS);
    }

    /**
     * Igual que {@link #idsWithoutPrice(String, int, java.util.List)} pero sin
     * devolver los objetos que ya se consultaron hace menos de {@code freshMs}
     * aunque AODP no tuviera precio para ellos.
     *
     * <p>Antes esos objetos se volvían a sondear en cada pasada automática
     * (120 por mercado y hora) y gastaban peticiones que hacían falta para los
     * precios que sí cambian.</p>
     */
    public java.util.List<String> idsWithoutPrice(String city, int quality,
                                                  java.util.List<String> ids, long freshMs) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        if (city == null || ids == null || ids.isEmpty()) {
            return out;
        }
        repository.acquireReader();
        try {
            java.util.Set<String> withPrice = new java.util.HashSet<String>();
            for (int i = 0; i < ids.size(); i += 500) {
                int to = Math.min(ids.size(), i + 500);
                java.util.List<String> chunk = ids.subList(i, to);
                StringBuilder marks = new StringBuilder();
                for (int k = 0; k < chunk.size(); k++) {
                    if (k > 0) {
                        marks.append(",");
                    }
                    marks.append("?");
                }
                String[] args = new String[chunk.size() + 2];
                args[0] = city;
                args[1] = String.valueOf(quality);
                for (int k = 0; k < chunk.size(); k++) {
                    args[k + 2] = chunk.get(k);
                }
                Cursor cursor = null;
                try {
                    cursor = db().rawQuery("SELECT item_id FROM prices WHERE city = ?"
                            + " AND quality = ? AND item_id IN (" + marks + ")", args);
                    while (cursor.moveToNext()) {
                        withPrice.add(cursor.getString(0));
                    }
                } catch (RuntimeException error) {
                    return out;
                } finally {
                    if (cursor != null) {
                        cursor.close();
                    }
                }
            }
            java.util.Set<String> checked = new java.util.HashSet<String>();
            if (freshMs > 0L) {
                long since = System.currentTimeMillis() - freshMs;
                for (int i = 0; i < ids.size(); i += 500) {
                    int to = Math.min(ids.size(), i + 500);
                    java.util.List<String> chunk = ids.subList(i, to);
                    StringBuilder marks = new StringBuilder();
                    for (int k = 0; k < chunk.size(); k++) {
                        if (k > 0) {
                            marks.append(",");
                        }
                        marks.append("?");
                    }
                    String[] args = new String[chunk.size() + 2];
                    args[0] = city;
                    args[1] = String.valueOf(since);
                    for (int k = 0; k < chunk.size(); k++) {
                        args[k + 2] = chunk.get(k);
                    }
                    Cursor cursor = null;
                    try {
                        cursor = db().rawQuery("SELECT item_id FROM price_checks WHERE city = ?"
                                + " AND checked_at >= ? AND item_id IN (" + marks + ")", args);
                        while (cursor.moveToNext()) {
                            checked.add(cursor.getString(0));
                        }
                    } finally {
                        if (cursor != null) {
                            cursor.close();
                        }
                    }
                }
            }
            for (int i = 0; i < ids.size(); i++) {
                String itemId = ids.get(i);
                if (!withPrice.contains(itemId) && !checked.contains(itemId)) {
                    out.add(itemId);
                }
            }
            return out;
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Marca (mercado, objeto) como consultado en {@code at}, haya precio o no.
     *
     * <p>Cierra el agujero de los objetos de los que AODP no devuelve precio:
     * sin esta marca seguían contando como obsoletos para siempre y cada
     * sincronización volvía a pedirlos enteros. No toca {@code prices}: es una
     * marca de trabajo, no un dato de precio.</p>
     */
    public void markChecked(String city, java.util.List<String> ids, long at) {
        String key = Repository.textOrNull(city);
        if (key == null || ids == null || ids.isEmpty()) {
            return;
        }
        SQLiteDatabase db = db();
        db.beginTransaction();
        try {
            ContentValues values = new ContentValues(3);
            for (int i = 0; i < ids.size(); i++) {
                String itemId = Repository.textOrNull(ids.get(i));
                if (itemId == null) {
                    continue;
                }
                values.clear();
                values.put("city", key);
                values.put("item_id", itemId);
                values.put("checked_at", at);
                db.insertWithOnConflict("price_checks", null, values,
                        SQLiteDatabase.CONFLICT_REPLACE);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /** Olvida las marcas de "ya consultado" (al borrar los precios o los datos). */
    public void clearChecks() {
        db().delete("price_checks", null, null);
    }

    /**
     * Ids de los que NO tienen precio para (city, quality) o cuyo updated_at
     * es anterior a freshMs.
     *
     * <p>Consulta por trozos de 500 ({@code SELECT item_id, updated_at FROM
     * prices WHERE city=? AND quality=? AND item_id IN (...)}): un id sin fila
     * o con {@code updated_at < now - freshMs} se considera obsoleto. Sirve
     * para no volver a pedir a AODP lo que ya está fresco; los ids nulos,
     * vacíos o repetidos se ignoran, y un mercado vacío, una calidad fuera de
     * 1..5 o una lista vacía devuelven una lista vacía en vez de lanzar.</p>
     *
     * <p>Conserva el orden de {@code ids} y no repite resultados. Con
     * {@code freshMs <= 0} cualquier fila con {@code updated_at} anterior a
     * ahora cuenta como obsoleta.</p>
     */
    public java.util.List<String> idsStaleFor(String city, int quality,
                                              java.util.List<String> ids, long freshMs) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        String key = Repository.textOrNull(city);
        if (key == null || quality < 1 || quality > 5 || ids == null || ids.isEmpty()) {
            return out;
        }
        java.util.Set<String> unique = new java.util.LinkedHashSet<String>();
        for (int i = 0; i < ids.size(); i++) {
            String itemId = Repository.textOrNull(ids.get(i));
            if (itemId != null) {
                unique.add(itemId);
            }
        }
        if (unique.isEmpty()) {
            return out;
        }
        if (freshMs <= 0L) {
            // Sincronización manual: se pide todo, sin mirar la antigüedad.
            return new java.util.ArrayList<String>(unique);
        }
        repository.acquireReader();
        try {
            final long now = System.currentTimeMillis();
            java.util.ArrayList<String> list = new java.util.ArrayList<String>(unique);
            java.util.Map<String, Long> stored = new java.util.HashMap<String, Long>();
            // SQLite admite 999 argumentos por consulta: 500 ids + ciudad + calidad.
            final int chunkSize = 500;
            for (int start = 0; start < list.size(); start += chunkSize) {
                int end = start + chunkSize;
                if (end > list.size()) {
                    end = list.size();
                }
                int count = end - start;
                StringBuilder selection = new StringBuilder(48 + count * 3)
                        .append("city = ? AND quality = ? AND item_id IN (");
                String[] args = new String[count + 2];
                args[0] = key;
                args[1] = Integer.toString(quality);
                for (int i = 0; i < count; i++) {
                    if (i > 0) {
                        selection.append(',');
                    }
                    selection.append('?');
                    args[i + 2] = list.get(start + i);
                }
                selection.append(')');
                Cursor c = null;
                try {
                    c = db().query(Db.T_PRICES, new String[]{"item_id", "updated_at"},
                            selection.toString(), args, null, null, null);
                    while (c.moveToNext()) {
                        String itemId = c.getString(0);
                        if (itemId != null && itemId.length() > 0) {
                            stored.put(itemId, Long.valueOf(c.getLong(1)));
                        }
                    }
                } finally {
                    Repository.closeQuietly(c);
                }
            }
            // Objetos ya consultados hace poco, aunque AODP no devolviera
            // precio: no se vuelven a pedir dentro de la ventana.
            java.util.Map<String, Long> checked = new java.util.HashMap<String, Long>();
            for (int start = 0; start < list.size(); start += chunkSize) {
                int end = Math.min(list.size(), start + chunkSize);
                int count = end - start;
                StringBuilder selection = new StringBuilder(40 + count * 3)
                        .append("city = ? AND item_id IN (");
                String[] args = new String[count + 1];
                args[0] = key;
                for (int i = 0; i < count; i++) {
                    if (i > 0) {
                        selection.append(",");
                    }
                    selection.append("?");
                    args[i + 1] = list.get(start + i);
                }
                selection.append(")");
                Cursor c = null;
                try {
                    c = db().query("price_checks", new String[]{"item_id", "checked_at"},
                            selection.toString(), args, null, null, null);
                    while (c.moveToNext()) {
                        String itemId = c.getString(0);
                        if (itemId != null && itemId.length() > 0) {
                            checked.put(itemId, Long.valueOf(c.getLong(1)));
                        }
                    }
                } finally {
                    Repository.closeQuietly(c);
                }
            }
            for (int i = 0; i < list.size(); i++) {
                String itemId = list.get(i);
                Long updatedAt = stored.get(itemId);
                boolean priceFresh = updatedAt != null
                        && !SyncScheduler.isStale(now, updatedAt.longValue(), freshMs);
                Long checkedAt = checked.get(itemId);
                boolean checkFresh = checkedAt != null
                        && !SyncScheduler.isStale(now, checkedAt.longValue(), freshMs);
                if (!priceFresh && !checkFresh) {
                    out.add(itemId);
                }
            }
            // De más viejo a más nuevo (los que no tienen fila, primero): con un
            // tope por pasada, este orden garantiza que la rotación alcance a todo
            // el catálogo en vez de refrescar siempre los mismos objetos.
            final java.util.Map<String, Long> ages = stored;
            java.util.Collections.sort(out, new java.util.Comparator<String>() {
                @Override
                public int compare(String left, String right) {
                    Long a = ages.get(left);
                    Long b = ages.get(right);
                    long av = a == null ? 0L : a.longValue();
                    long bv = b == null ? 0L : b.longValue();
                    return av < bv ? -1 : (av > bv ? 1 : 0);
                }
            });
            return out;
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Histórico de precios, del más reciente al más antiguo.
     *
     * @param qualityFilter {@code "1"}..{@code "5"}, o {@code null} para todas
     * @param limit máximo de filas; {@code <= 0} sin límite
     */
    public List<PriceLog> listPriceLog(String qualityFilter, int limit) {
        String selection = null;
        String[] args = null;
        if (qualityFilter != null && qualityFilter.trim().length() > 0) {
            int quality = parseInt(qualityFilter.trim(), -1);
            if (quality >= 1 && quality <= 5) {
                selection = "quality = ?";
                args = new String[]{Integer.toString(quality)};
            }
        }
        String orderBy = "at DESC, _id DESC";
        if (limit > 0) {
            orderBy = orderBy + " LIMIT " + limit;
        }
        List<PriceLog> out = new ArrayList<PriceLog>();
        repository.acquireReader();
        Cursor c = null;
        try {
            c = db().query(Db.T_PRICE_LOG, PRICE_LOG_COLS, selection, args,
                    null, null, orderBy);
            while (c.moveToNext()) {
                out.add(readPriceLog(c));
            }
        } finally {
            Repository.closeQuietly(c);
            repository.releaseReader();
        }
        return out;
    }

    /** Borra una entrada del histórico de precios. */
    public int deletePriceLog(long id) {
        repository.acquireReader();
        try {
            return db().delete(Db.T_PRICE_LOG, "_id = ?", Repository.idArgs(id));
        } finally {
            repository.releaseReader();
        }
    }

    /** Milisegundos de un minuto: las filas antiguas se agrupan por minuto. */
    private static final long PRICE_LOG_MINUTE_MS = 60_000L;

    /**
     * Filas del histórico anteriores al esquema 21 (sin tanda) se agrupan por
     * minuto: es lo único que comparten las que escribió un mismo barrido antes
     * de que existiera {@code run_id}.
     */
    private static final String PRICE_LOG_GROUP_KEY =
            "CASE WHEN run_id > 0 THEN 'r' || run_id ELSE 'm' || (at / 60000) END";

    /**
     * Tandas de precios, de la más reciente a la más antigua.
     *
     * <p>Una tanda es lo que escribió una misma sincronización: la agregación
     * cuenta precios, objetos distintos y ciudades, que es el resumen que enseña
     * la tarjeta. Las filas antiguas ({@code run_id = 0}) se agrupan por minuto
     * y su {@link PriceLogRun#minuteStart()} dice a cuál pertenecen.</p>
     *
     * @param limit máximo de tandas; {@code <= 0} sin límite
     */
    public List<PriceLogRun> priceLogRuns(int limit) {
        String sql = "SELECT MIN(run_id), MIN(at), MAX(at), COUNT(*),"
                + " COUNT(DISTINCT item_id), COUNT(DISTINCT city)"
                + " FROM " + Db.T_PRICE_LOG
                + " GROUP BY " + PRICE_LOG_GROUP_KEY
                + " ORDER BY MAX(at) DESC, MIN(_id) DESC";
        if (limit > 0) {
            sql = sql + " LIMIT " + limit;
        }
        List<PriceLogRun> out = new ArrayList<PriceLogRun>();
        repository.acquireReader();
        Cursor c = null;
        try {
            c = db().rawQuery(sql, null);
            while (c.moveToNext()) {
                long runId = c.getLong(0);
                long firstAt = c.getLong(1);
                long lastAt = c.getLong(2);
                long minuteStart = runId > 0L
                        ? 0L
                        : (firstAt / PRICE_LOG_MINUTE_MS) * PRICE_LOG_MINUTE_MS;
                out.add(new PriceLogRun(runId, minuteStart, firstAt, lastAt,
                        c.getInt(3), c.getInt(4), c.getInt(5)));
            }
        } finally {
            Repository.closeQuietly(c);
            repository.releaseReader();
        }
        return out;
    }

    /**
     * Filas de una tanda, ordenadas por objeto y ciudad: es el detalle que se
     * abre al tocar su tarjeta.
     *
     * @param runId       tanda; {@code 0} para un grupo antiguo por minuto
     * @param minuteStart minuto del grupo cuando {@code runId} es 0
     * @param limit       máximo de filas; {@code <= 0} sin límite
     */
    public List<PriceLog> priceLogRunRows(long runId, long minuteStart, int limit) {
        repository.acquireReader();
        String selection;
        String[] args;
        if (runId > 0L) {
            selection = "run_id = ?";
            args = new String[]{Long.toString(runId)};
        } else {
            long from = (minuteStart / PRICE_LOG_MINUTE_MS) * PRICE_LOG_MINUTE_MS;
            selection = "run_id = 0 AND at >= ? AND at < ?";
            args = new String[]{Long.toString(from),
                    Long.toString(from + PRICE_LOG_MINUTE_MS)};
        }
        // Por nombre y, dentro del mismo nombre, por id: así las filas de un
        // objeto quedan seguidas y el detalle las agrupa sin repetir el nombre.
        String orderBy = "item_name COLLATE NOCASE, item_id, city, quality, _id";
        if (limit > 0) {
            orderBy = orderBy + " LIMIT " + limit;
        }
        List<PriceLog> out = new ArrayList<PriceLog>();
        Cursor c = null;
        try {
            c = db().query(Db.T_PRICE_LOG, PRICE_LOG_COLS, selection, args,
                    null, null, orderBy);
            while (c.moveToNext()) {
                out.add(readPriceLog(c));
            }
        } finally {
            Repository.closeQuietly(c);
            repository.releaseReader();
        }
        return out;
    }

    /**
     * Fecha (ms) de la ultima escritura del precio, 0 si no hay fila.
     */
    private static long readUpdatedAt(SQLiteDatabase db, String city, String itemId, int quality) {
        Cursor c = null;
        try {
            c = db.query(Db.T_PRICES, new String[]{"updated_at"},
                    "city = ? AND item_id = ? AND quality = ?",
                    new String[]{city, itemId, Integer.toString(quality)},
                    null, null, null, "1");
            if (c.moveToFirst()) {
                return c.getLong(0);
            }
            return 0L;
        } finally {
            Repository.closeQuietly(c);
        }
    }

    private static PriceLog readPriceLog(Cursor c) {
        return new PriceLog(
                c.getLong(0),   // _id
                c.getString(1), // city
                c.getString(2), // item_id
                c.getString(3), // item_name
                c.getInt(4),    // quality
                c.getLong(5),   // old_price
                c.getLong(6),   // new_price
                c.getLong(7),   // at
                c.getLong(8));  // run_id (tanda)
    }

    /** Entero decimal, o {@code fallback} si el texto no lo es. */
    private static int parseInt(String text, int fallback) {
        if (text == null || text.length() == 0) {
            return fallback;
        }
        long value = 0L;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch < '0' || ch > '9') {
                return fallback;
            }
            value = value * 10L + (ch - '0');
            if (value > Integer.MAX_VALUE) {
                return fallback;
            }
        }
        return (int) value;
    }

    /** Clave de precio utilizable: mercado e id no vacíos y calidad 1..5. */
    private static boolean validPriceKey(String city, String itemId, int quality) {
        if (city == null || city.length() == 0) {
            return false;
        }
        if (itemId == null || itemId.length() == 0) {
            return false;
        }
        return quality >= 1 && quality <= 5;
    }
}

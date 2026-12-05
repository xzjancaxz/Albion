package com.dsh.albiontracker.data;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteDatabaseLockedException;
import android.database.sqlite.SQLiteTableLockedException;
import android.os.Looper;

import com.dsh.albiontracker.AppLog;
import com.dsh.albiontracker.data.mail.MailTrades;

import java.util.ArrayList;
import java.util.List;

/**
 * Comercio: trades sueltos, órdenes de compra, almacén y ventas.
 *
 * <p>Todo lo que mueve dinero está aquí y comparte transacción: recibir una
 * orden suma almacén ({@code receive}), vender la existencia descuenta stock y
 * escribe el precio de la ciudad ({@code sellStock}). Al separarlo del
 * catálogo y de los precios, el flujo de una operación se lee de una vez y sin
 * saltar entre zonas.</p>
 *
 * <p>Se mantiene la regla de fusión del almacén (mismo mercado, objeto,
 * calidad, tipo de venta y coste) y los mismos {@code LIMIT}/{@code ORDER BY}.
 * Las proyecciones ({@code Repository.ORDERS_COLS}, {@code Repository.STOCK_COLS},
 * {@code Repository.SALES_COLS}) siguen en {@link Repository} porque la exportación JSON
 * también las usa; duplicarlas sería arriesgar el orden de columnas.</p>
 */
final class TradeRepository {

    /**
     * Intentos de una escritura. La primera puede fallar con
     * {@code SQLITE_BUSY} (otra conexión escribiendo) o porque otro hilo cerró
     * la conexión en caliente; en ambos casos se reintenta con la conexión
     * actual, con un tope para no quedarse en bucle.
     */
    private static final int WRITE_ATTEMPTS = 3;

    /** Fachada dueña de la conexión; aquí nunca se guarda una base propia. */
    private final Repository repository;

    TradeRepository(Repository repository) {
        this.repository = repository;
    }

    /**
     * Base de datos de la fachada: la apertura perezosa ({@code db()}) y
     * {@code close()} viven solo allí, así que es el único punto de verdad de
     * la conexión. Un {@link Repository} cerrado ya no se reabre (M-22): esta
     * llamada lanza {@link IllegalStateException}.
     */
    private SQLiteDatabase db() {
        return repository.database();
    }

    /** Trabajo de escritura que puede repetirse tal cual si la base estaba ocupada. */
    private interface Write<T> {
        T run(SQLiteDatabase db);
    }

    /**
     * Ejecuta una escritura y la reintenta si la base estaba bloqueada
     * ({@link SQLiteDatabaseLockedException}) o si la conexión se cerró entre
     * {@code db()} y el momento de usarla ({@link IllegalStateException}).
     *
     * <p>La conexión se pide en cada intento, pero un cierre de la fachada ya
     * no se reabre (M-22): si el {@link Repository} está cerrado, la excepción
     * acaba propagándose; el reintento solo cubre el bloqueo de SQLite. La
     * espera de SQLite ({@code busy_timeout}) ya ocurre dentro de la llamada;
     * aquí no se añade una espera larga y, en el hilo principal, no se duerme
     * nada (nada de ANR).</p>
     */
    private <T> T write(Write<T> work) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= WRITE_ATTEMPTS; attempt++) {
            try {
                // La conexión se pide en cada intento por si se cerró mientras
                // la fachada seguía viva; un Repository cerrado ya no se
                // reabre (M-22) y db() lanza IllegalStateException.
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
        AppLog.failure("Repository", "TradeRepository#write", last);
        if (last != null) {
            throw last;
        }
        throw new IllegalStateException("escritura fallida sin causa");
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

    /**
     * Da de alta un trade a mano.
     *
     * <p>Los campos obligatorios de la tabla se validan <b>antes</b> de tocar
     * SQLite: antes, un {@code item_name} o un {@code market} nulo violaba el
     * {@code NOT NULL}, la excepción se tragaba y la operación se perdía sin
     * que nadie se enterara. Ahora se rechaza con
     * {@link IllegalArgumentException} y la UI puede avisar.</p>
     *
     * @param itemId   id del catálogo; {@code null} permitido (trade a mano)
     * @throws IllegalArgumentException si falta el nombre, el mercado o el tipo
     */
    public void addTrade(final String itemId, final String itemName, final String market,
                         final String kind, final long price, final int quantity) {
        if (itemName == null || itemName.trim().length() == 0) {
            throw new IllegalArgumentException("itemName vacío");
        }
        if (market == null || market.trim().length() == 0) {
            throw new IllegalArgumentException("market vacío");
        }
        if (kind == null || kind.trim().length() == 0) {
            throw new IllegalArgumentException("kind vacío");
        }
        if (price < 0L) {
            throw new IllegalArgumentException("price < 0: " + price);
        }
        if (quantity < 1) {
            throw new IllegalArgumentException("quantity < 1: " + quantity);
        }
        repository.acquireReader();
        try {
            write(new Write<Void>() {
                @Override
                public Void run(SQLiteDatabase database) {
                    ContentValues values = new ContentValues();
                    values.put("item_id", itemId);
                    values.put("item_name", itemName);
                    values.put("market", market);
                    values.put("kind", kind);
                    values.put("price", price);
                    values.put("quantity", quantity);
                    // Alta manual: compra/venta directa y origen manual. Sin
                    // esto la fila quedaba con modo vacío y origen manual por
                    // defecto, y Operaciones la clasificaba por heurística.
                    values.put("quality", 1);
                    values.put("mode", "direct");
                    values.put("source", Operation.SOURCE_MANUAL);
                    values.put("at", System.currentTimeMillis());
                    database.insertOrThrow("trades", null, values);
                    return null;
                }
            });
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Registra una operación capturada del juego.
     *
     * <p>{@code dedupe} identifica la carta o la operación de origen: con el
     * índice único, volver a abrir la misma carta no duplica el trade. Los
     * trades dados de alta a mano llevan {@code null} y no colisionan.</p>
     *
     * @return {@code true} si se insertó; {@code false} si ya estaba o falló
     */
    public boolean addCapturedTrade(final String itemId, final String itemName,
                                    final String market, final String kind, final long price,
                                    final int quantity, final long at, final String dedupe) {
        if (itemName == null || itemName.trim().length() == 0
                || market == null || market.trim().length() == 0
                || kind == null || kind.trim().length() == 0) {
            AppLog.log("DB", "addCapturedTrade descartado: falta nombre, mercado o tipo");
            return false;
        }
        repository.acquireReader();
        try {
            Long id = write(new Write<Long>() {
                @Override
                public Long run(SQLiteDatabase database) {
                    return Long.valueOf(insertCapturedTrade(database, itemId, itemName,
                            market, kind, price, quantity, at, dedupe));
                }
            });
            return id.longValue() != -1L;
        } catch (RuntimeException error) {
            AppLog.log("DB", "addCapturedTrade falló: " + error);
            return false;
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Guarda una carta del mercado como operación del historial (F5).
     *
     * <p>Según el tipo de carta que trae {@link MailTrades.ParsedTrade}:</p>
     * <ul>
     *   <li><b>Compra completada</b>: suma {@code received} a la orden de
     *       compra abierta más antigua que coincide en objeto, mercado y
     *       precio; si llega a lo pedido, la deja {@code filled} con
     *       {@code closed_at}. No crea trade: Operaciones ya pinta la orden.</li>
     *   <li><b>Venta completada</b>: suma {@code sold} a la orden de venta
     *       abierta que coincide y la cierra al vender todo. No crea filas en
     *       {@code sales}: la orden de venta ya cuenta la operación.</li>
     *   <li><b>Caducidad</b>: cancela la orden (compra o venta) que coincide,
     *       con {@code fee_lost = fee_paid}; si es de venta, las unidades no
     *       vendidas vuelven al Almacén con su coste original. Reutiliza las
     *       mismas rutinas de cancelación que la UI.</li>
     *   <li><b>Sin coincidencia</b>: no se pierde el dato; se guarda el trade
     *       legado con su {@code dedupe}, como antes.</li>
     * </ul>
     *
     * <p>Todo va en una transacción: o se aplica la carta completa o no se
     * toca nada. El {@code game_id} no se inventa: estas cartas no traen el
     * identificador de la orden, así que las filas conservan el suyo (vacío en
     * las que no lo tengan).</p>
     *
     * @return true si la carta cambió algo; false si no había coincidencia y
     *         no había nada que guardar, o si falló
     */
    public boolean recordCapturedOperation(final MailTrades.ParsedTrade trade,
                                           final String itemName) {
        if (trade == null || trade.itemId == null || trade.itemId.length() == 0
                || trade.market == null || trade.market.length() == 0
                || trade.kind == null || trade.kind.length() == 0) {
            AppLog.log("DB", "recordCapturedOperation descartado: falta objeto, mercado o tipo");
            return false;
        }
        repository.acquireReader();
        try {
            Boolean changed = write(new Write<Boolean>() {
                @Override
                public Boolean run(SQLiteDatabase database) {
                    database.beginTransaction();
                    try {
                        boolean recorded = routeCapturedOperation(database, trade, itemName);
                        database.setTransactionSuccessful();
                        return Boolean.valueOf(recorded);
                    } finally {
                        database.endTransaction();
                    }
                }
            });
            return changed.booleanValue();
        } catch (RuntimeException error) {
            AppLog.log("DB", "recordCapturedOperation falló: " + error);
            return false;
        } finally {
            repository.releaseReader();
        }
    }

    // ------------------------------------------------------------------
    // Captura: cartas del mercado → operaciones (F5)
    // ------------------------------------------------------------------

    /** Fila mínima de {@code sell_orders} para aplicar una carta. */
    private static final class SellOrderRow {
        final long id;
        final int listed;
        final int sold;

        SellOrderRow(long id, int listed, int sold) {
            this.id = id;
            this.listed = Math.max(0, listed);
            this.sold = Math.max(0, sold);
        }
    }

    /**
     * Aplica una carta ya clasificada. Se ejecuta dentro de la transacción de
     * {@link #recordCapturedOperation}.
     *
     * @return true si la carta cambió una orden o dejó un trade
     */
    private static boolean routeCapturedOperation(SQLiteDatabase database,
                                                  MailTrades.ParsedTrade trade,
                                                  String itemName) {
        if (trade.isBuyOrderFinished()) {
            Order order = findOldestOpenOrder(database, trade.itemId, trade.market,
                    trade.unitPrice);
            if (order != null) {
                receiveCaptured(database, order, trade.quantity);
                return true;
            }
        } else if (trade.isSellOrderFinished()) {
            SellOrderRow row = findOldestOpenSellOrder(database, trade.itemId, trade.market,
                    trade.unitPrice);
            if (row != null) {
                sellCaptured(database, row, trade.quantity);
                return true;
            }
        } else if (trade.isBuyOrderExpired()) {
            Order order = findOldestOpenOrder(database, trade.itemId, trade.market,
                    trade.unitPrice);
            if (order != null) {
                return cancelOrderLocked(database, order.id()) > 0;
            }
        } else if (trade.isSellOrderExpired()) {
            SellOrderRow row = findOldestOpenSellOrder(database, trade.itemId, trade.market,
                    trade.unitPrice);
            if (row != null) {
                // Misma rutina que el botón «Cancelar»: estado, pérdida y
                // devolución de las unidades no vendidas con su coste.
                return cancelSellOrderLocked(database, row.id) > 0;
            }
        } else {
            return false;
        }
        // Sin coincidencia: el dato no se pierde, se guarda el trade legado
        // con su dedupe (como antes de F5). Una caducidad a 0 unidades no
        // movió plata ni género: no hay trade que insertar.
        if (trade.expired && trade.quantity <= 0) {
            return false;
        }
        return insertCapturedTrade(database, trade.itemId, itemName, trade.market,
                trade.kind, trade.unitPrice, trade.quantity, trade.at, trade.dedupe) != -1L;
    }

    /**
     * Inserta un trade capturado. Es el mismo INSERT que usa
     * {@link #addCapturedTrade} (una sola definición para no separar las dos
     * rutas) y marca la fila como {@code source=capture} y modo directo: es
     * una compra/venta suelta, no una orden.
     *
     * @return id insertado, o -1 si el {@code dedupe} ya estaba
     */
    private static long insertCapturedTrade(SQLiteDatabase database, String itemId,
                                            String itemName, String market, String kind,
                                            long price, int quantity, long at, String dedupe) {
        ContentValues values = new ContentValues();
        values.put("item_id", itemId);
        values.put("item_name", itemName);
        values.put("market", market);
        values.put("kind", kind);
        values.put("price", price);
        values.put("quantity", quantity);
        values.put("at", at > 0L ? at : System.currentTimeMillis());
        values.put("dedupe", dedupe);
        values.put("quality", 1);
        values.put("mode", "direct");
        values.put("source", Operation.SOURCE_CAPTURE);
        return database.insertWithOnConflict("trades", null, values,
                SQLiteDatabase.CONFLICT_IGNORE);
    }

    /**
     * Busca la orden de compra <b>abierta más antigua</b> que coincide en
     * objeto, mercado y precio unitario.
     *
     * <p>Si {@code unitPrice} es 0 (caducidad que no conserva el precio, como
     * una venta expirada sin vender nada) se busca solo por objeto y mercado:
     * es el único dato que la carta trae y, sin él, la orden nunca se
     * cancelaría.</p>
     *
     * @return la orden, o {@code null} si no hay ninguna abierta que cuadre
     */
    private static Order findOldestOpenOrder(SQLiteDatabase database, String itemId,
                                             String market, long unitPrice) {
        StringBuilder selection = new StringBuilder(
                "COALESCE(status, '') IN ('', 'open') AND item_id = ? AND market = ?");
        ArrayList<String> args = new ArrayList<String>();
        args.add(itemId);
        args.add(market);
        if (unitPrice > 0L) {
            selection.append(" AND base_price = ?");
            args.add(Long.toString(unitPrice));
        }
        Cursor c = null;
        try {
            c = database.query(Db.T_ORDERS, Repository.ORDERS_COLS, selection.toString(),
                    args.toArray(new String[args.size()]), null, null,
                    "created_at ASC, _id ASC", "1");
            if (c.moveToFirst()) {
                return readOrder(c);
            }
            return null;
        } finally {
            Repository.closeQuietly(c);
        }
    }

    /** Igual que {@link #findOldestOpenOrder} pero sobre {@code sell_orders}. */
    private static SellOrderRow findOldestOpenSellOrder(SQLiteDatabase database, String itemId,
                                                        String market, long unitPrice) {
        StringBuilder selection = new StringBuilder(
                "COALESCE(status, '') IN ('', 'open') AND item_id = ? AND market = ?");
        ArrayList<String> args = new ArrayList<String>();
        args.add(itemId);
        args.add(market);
        if (unitPrice > 0L) {
            selection.append(" AND base_price = ?");
            args.add(Long.toString(unitPrice));
        }
        Cursor c = null;
        try {
            c = database.query("sell_orders", new String[]{"_id", "listed", "sold"},
                    selection.toString(), args.toArray(new String[args.size()]),
                    null, null, "created_at ASC, _id ASC", "1");
            if (c.moveToFirst()) {
                return new SellOrderRow(c.getLong(0), c.getInt(1), c.getInt(2));
            }
            return null;
        } finally {
            Repository.closeQuietly(c);
        }
    }

    /**
     * Suma a {@code received} las unidades de una carta de compra completada,
     * con tope en lo pedido, y cierra la orden al completarse.
     */
    private static void receiveCaptured(SQLiteDatabase database, Order order, int quantity) {
        int received = OrderCycle.cappedReceived(order.requested(), order.received(),
                quantity);
        ContentValues values = new ContentValues();
        values.put("received", received);
        if (received >= order.requested()) {
            values.put("status", OrderCycle.STATUS_FILLED);
            values.put("closed_at", System.currentTimeMillis());
        }
        database.update(Db.T_ORDERS, values, "_id = ?",
                Repository.idArgs(order.id()));
    }

    /**
     * Suma a {@code sold} las unidades de una carta de venta completada, con
     * tope en lo publicado, y cierra la orden al venderse todo. No escribe en
     * {@code sales}: la orden de venta ya cuenta la operación en Operaciones.
     */
    private static void sellCaptured(SQLiteDatabase database, SellOrderRow row, int quantity) {
        int sold = OrderCycle.cappedSold(row.listed, row.sold, quantity);
        ContentValues values = new ContentValues();
        values.put("sold", sold);
        if (sold >= row.listed) {
            values.put("status", OrderCycle.STATUS_FILLED);
            values.put("closed_at", System.currentTimeMillis());
        }
        database.update("sell_orders", values, "_id = ?",
                Repository.idArgs(row.id));
    }

    public void clearTrades() {
        repository.acquireReader();
        try {
            write(new Write<Void>() {
                @Override
                public Void run(SQLiteDatabase database) {
                    database.delete("trades", null, null);
                    return null;
                }
            });
        } catch (RuntimeException error) {
            AppLog.failure("Repository", "Repository#clearTrades", error);
            // nada que borrar
        } finally {
            repository.releaseReader();
        }
    }

    public void removeTrade(final long id) {
        repository.acquireReader();
        try {
            write(new Write<Void>() {
                @Override
                public Void run(SQLiteDatabase database) {
                    database.delete("trades", "_id=?",
                            new String[]{String.valueOf(id)});
                    return null;
                }
            });
        } catch (RuntimeException error) {
            AppLog.failure("Repository", "Repository#removeTrade", error);
            // nada
        } finally {
            repository.releaseReader();
        }
    }

    /** Trades filtrados por tipo ("buy"/"sell"/null) y texto. */
    public List<Repository.Trade> trades(String kind, String query) {
        List<Repository.Trade> out = new ArrayList<Repository.Trade>();
        repository.acquireReader();
        Cursor c = null;
        try {
            StringBuilder selection = new StringBuilder();
            List<String> args = new ArrayList<String>();
            if (kind != null && kind.length() > 0) {
                selection.append("kind=?");
                args.add(kind);
            }
            if (query != null && query.length() > 0) {
                if (selection.length() > 0) {
                    selection.append(" AND ");
                }
                selection.append("(item_name LIKE ? ESCAPE '\\'"
                        + " OR market LIKE ? ESCAPE '\\')");
                String pattern = "%" + escapeLike(query) + "%";
                args.add(pattern);
                args.add(pattern);
            }
            c = db().query("trades", new String[]{"_id", "item_id", "item_name", "market",
                            "kind", "price", "quantity", "at"},
                    selection.length() == 0 ? null : selection.toString(),
                    args.isEmpty() ? null : args.toArray(new String[args.size()]),
                    null, null, "at DESC", "300");
            while (c.moveToNext()) {
                Repository.Trade trade = new Repository.Trade();
                trade.id = c.getLong(0);
                trade.itemId = c.getString(1);
                trade.itemName = c.getString(2);
                trade.market = c.getString(3);
                trade.kind = c.getString(4);
                trade.price = c.getLong(5);
                trade.quantity = c.getInt(6);
                trade.at = c.getLong(7);
                out.add(trade);
            }
        } catch (RuntimeException error) {
            AppLog.failure("Repository", "Repository#trades", error);
            // lista vacía
        } finally {
            Repository.closeQuietly(c);
            repository.releaseReader();
        }
        return out;
    }

    /** Suma y número de trades de un tipo ("buy"/"sell"/null = todos). */
    public long[] tradesSummary(String kind) {
        long[] out = new long[]{0L, 0L};
        repository.acquireReader();
        Cursor c = null;
        try {
            c = db().rawQuery("SELECT COUNT(*), COALESCE(SUM(price*quantity),0) FROM trades"
                            + (kind == null ? "" : " WHERE kind=?"),
                    kind == null ? null : new String[]{kind});
            if (c.moveToFirst()) {
                out[0] = c.getLong(0);
                out[1] = c.getLong(1);
            }
        } catch (RuntimeException error) {
            AppLog.failure("Repository", "Repository#tradesSummary", error);
            // ceros
        } finally {
            Repository.closeQuietly(c);
            repository.releaseReader();
        }
        return out;
    }

    // ------------------------------------------------------------------
    // Operaciones (historial del mercado)
    // ------------------------------------------------------------------

    /** Filas máximas por fuente: la página enseña el historial reciente. */
    private static final int OPERATIONS_LIMIT = 500;

    /**
     * Une las tres fuentes del historial del mercado en una sola lista.
     *
     * <p>Cada fuente se lee con su propia consulta (trades, órdenes de compra
     * y órdenes de venta) y se traduce con las fábricas puras de
     * {@link Operation}; después se ordena de lo más reciente a lo más antiguo.
     * Una consulta que falle no deja sin filas a las otras dos: el historial es
     * informativo y una tabla rara no debe vaciar la página.</p>
     *
     * <p>Los cargos de una orden de compra salen del libro {@code fees} con
     * subconsultas por fila, así no se hace una consulta por operación: el
     * impuesto es la suma de todos sus cargos y la pérdida sale de
     * {@code orders.fee_lost}, que es donde el ciclo de vida anota lo perdido
     * al cancelar.</p>
     */
    public List<Operation> operations() {
        List<Operation> out = new ArrayList<Operation>();
        repository.acquireReader();
        try {
            SQLiteDatabase db = db();
            readTradeOperations(db, out);
            readSaleOperations(db, out);
            readOrderOperations(db, out);
            readSellOrderOperations(db, out);
        } catch (RuntimeException error) {
            AppLog.failure("Repository", "Repository#operations", error);
        } finally {
            repository.releaseReader();
        }
        Operations.sortNewestFirst(out);
        return out;
    }

    /**
     * Lee una única operación para la pantalla de edición.
     *
     * <p>Solo se aceptan las dos fuentes editables: una compra directa en
     * {@code trades} y una venta directa en {@code sales}. Cualquier otra
     * tabla o id desconocido devuelve {@code null}; la pantalla comprueba
     * además {@link Operation#canEdit()} antes de pintar el formulario.</p>
     *
     * @param refType {@link Operation#TABLE_TRADE} o {@link Operation#TABLE_SALE}
     * @param id      id de la fila
     * @return la operación, o {@code null} si no existe o no es editable
     */
    public Operation operationForEdit(final String refType, final long id) {
        if (id <= 0L) {
            return null;
        }
        final boolean trade = Operation.TABLE_TRADE.equals(refType);
        final boolean sale = Operation.TABLE_SALE.equals(refType);
        if (!trade && !sale) {
            return null;
        }
        repository.acquireReader();
        Cursor c = null;
        try {
            SQLiteDatabase db = db();
            if (trade) {
                c = db.rawQuery("SELECT _id, item_id, item_name, market, kind, mode,"
                        + " CASE WHEN dedupe IS NOT NULL THEN 'capture' ELSE source END,"
                        + " quality, price, quantity, at FROM trades WHERE _id = ? LIMIT 1",
                        Repository.idArgs(id));
                if (c.moveToFirst()) {
                    return Operation.fromTrade(
                            c.getLong(0), c.getString(1), c.getString(2), c.getString(3),
                            c.getString(4), c.getString(5), c.getString(6), c.getInt(7),
                            c.getLong(8), c.getInt(9), c.getLong(10));
                }
                return null;
            }
            c = db.rawQuery("SELECT _id, item_id, item_name, market, quality, sale_price,"
                    + " quantity, tax_bp, source, at FROM sales WHERE _id = ? LIMIT 1",
                    Repository.idArgs(id));
            if (c.moveToFirst()) {
                return Operation.fromSale(
                        c.getLong(0), c.getString(1), c.getString(2), c.getString(3),
                        c.getInt(4), c.getLong(5), c.getInt(6), c.getInt(7),
                        c.getString(8), c.getLong(9));
            }
            return null;
        } catch (RuntimeException error) {
            AppLog.failure("Repository", "Repository#operationForEdit", error);
            return null;
        } finally {
            Repository.closeQuietly(c);
            repository.releaseReader();
        }
    }

    private static void readTradeOperations(SQLiteDatabase db, List<Operation> out) {
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT _id, item_id, item_name, market, kind, mode,"
                    + " CASE WHEN dedupe IS NOT NULL THEN 'capture' ELSE source END,"
                    + " quality, price, quantity, at FROM trades"
                    + " ORDER BY at DESC, _id DESC LIMIT " + OPERATIONS_LIMIT, null);
            while (c.moveToNext()) {
                out.add(Operation.fromTrade(
                        c.getLong(0),      // _id
                        c.getString(1),    // item_id
                        c.getString(2),    // item_name
                        c.getString(3),    // market
                        c.getString(4),    // kind
                        c.getString(5),    // mode
                        c.getString(6),    // source
                        c.getInt(7),       // quality
                        c.getLong(8),      // price
                        c.getInt(9),       // quantity
                        c.getLong(10)));   // at
            }
        } catch (RuntimeException error) {
            AppLog.failure("Repository", "Repository#readTradeOperations", error);
        } finally {
            Repository.closeQuietly(c);
        }
    }

    /**
     * Ventas directas: la 9.4.0 las guarda en {@code sales} con ciudad,
     * calidad, impuesto y origen. Las filas anteriores al esquema 22 llegan
     * con {@code kind} vacío y se tratan igual.
     */
    private static void readSaleOperations(SQLiteDatabase db, List<Operation> out) {
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT _id, item_id, item_name, market, quality, sale_price,"
                    + " quantity, tax_bp, source, at FROM sales"
                    + " WHERE kind IS NULL OR kind = '' OR kind = 'direct'"
                    + " ORDER BY at DESC, _id DESC LIMIT " + OPERATIONS_LIMIT, null);
            while (c.moveToNext()) {
                out.add(Operation.fromSale(
                        c.getLong(0),      // _id
                        c.getString(1),    // item_id
                        c.getString(2),    // item_name
                        c.getString(3),    // market
                        c.getInt(4),       // quality
                        c.getLong(5),      // sale_price
                        c.getInt(6),       // quantity
                        c.getInt(7),       // tax_bp
                        c.getString(8),    // source
                        c.getLong(9)));    // at
            }
        } catch (RuntimeException error) {
            AppLog.failure("Repository", "Repository#readSaleOperations", error);
        } finally {
            Repository.closeQuietly(c);
        }
    }

    /**
     * Órdenes de compra abiertas para la página Órdenes.
     *
     * @param market mercado a filtrar; {@code null} para todos
     */
    public List<Operation> listOpenOrderOperations(String market) {
        List<Operation> out = new ArrayList<Operation>();
        repository.acquireReader();
        try {
            readOrderOperations(db(), out, OrderCycle.STATUS_OPEN, market);
        } catch (RuntimeException error) {
            AppLog.failure("Repository", "Repository#listOpenOrderOperations", error);
        } finally {
            repository.releaseReader();
        }
        Operations.sortNewestFirst(out);
        return out;
    }

    /**
     * Órdenes de venta para la pestaña Ventas: abiertas, completadas y
     * canceladas, de la más reciente a la más antigua.
     *
     * @param market mercado a filtrar; {@code null} para todos
     */
    public List<Operation> listSellOrderOperations(String market) {
        List<Operation> out = new ArrayList<Operation>();
        repository.acquireReader();
        try {
            readSellOrderOperations(db(), out, market);
        } catch (RuntimeException error) {
            AppLog.failure("Repository", "Repository#listSellOrderOperations", error);
        } finally {
            repository.releaseReader();
        }
        Operations.sortNewestFirst(out);
        return out;
    }

    private static void readOrderOperations(SQLiteDatabase db, List<Operation> out) {
        readOrderOperations(db, out, null, null);
    }

    /**
     * Lee las órdenes de compra con sus cargos.
     *
     * @param status {@code open}/{@code filled}/{@code cancelled}; {@code null}
     *               para todas (lo usa la página Operaciones)
     * @param market mercado a filtrar; {@code null} para todos
     */
    private static void readOrderOperations(SQLiteDatabase db, List<Operation> out,
                                            String status, String market) {
        Cursor c = null;
        try {
            StringBuilder sql = new StringBuilder(
                    "SELECT o._id, o.item_id, o.item_name, o.market, o.quality,"
                    + " o.base_price, o.requested, o.received, o.created_at, o.source,"
                    + " COALESCE((SELECT SUM(f.amount) FROM fees f"
                    + "   WHERE f.ref_type='order' AND f.ref_id=o._id), 0),"
                    + " COALESCE(o.fee_lost, 0), COALESCE(o.status, 'open')"
                    + " FROM orders o");
            ArrayList<String> args = new ArrayList<String>();
            StringBuilder where = new StringBuilder();
            if (status != null) {
                where.append("o.status = ?");
                args.add(status);
            }
            if (market != null) {
                if (where.length() > 0) {
                    where.append(" AND ");
                }
                where.append("o.market = ?");
                args.add(market);
            }
            if (where.length() > 0) {
                sql.append(" WHERE ").append(where);
            }
            sql.append(" ORDER BY o.created_at DESC, o._id DESC LIMIT ")
                    .append(OPERATIONS_LIMIT);
            c = db.rawQuery(sql.toString(),
                    args.isEmpty() ? null : args.toArray(new String[args.size()]));
            while (c.moveToNext()) {
                out.add(Operation.fromOrder(
                        c.getLong(0),      // _id
                        c.getString(1),    // item_id
                        c.getString(2),    // item_name
                        c.getString(3),    // market
                        c.getInt(4),       // quality
                        c.getLong(5),      // base_price
                        c.getInt(6),       // requested
                        c.getInt(7),       // received
                        c.getLong(8),      // created_at
                        c.getString(9),    // source
                        c.getLong(10),     // tax (suma de fees)
                        c.getLong(11),     // lost (orders.fee_lost)
                        c.getString(12))); // status
            }
        } catch (RuntimeException error) {
            AppLog.failure("Repository", "Repository#readOrderOperations", error);
        } finally {
            Repository.closeQuietly(c);
        }
    }

    private static void readSellOrderOperations(SQLiteDatabase db, List<Operation> out) {
        readSellOrderOperations(db, out, null);
    }

    private static void readSellOrderOperations(SQLiteDatabase db, List<Operation> out,
                                                String market) {
        Cursor c = null;
        try {
            StringBuilder sql = new StringBuilder(
                    "SELECT _id, item_id, item_name, market, quality, listed, sold,"
                    + " base_price, fee_paid, fee_lost, status, source, created_at"
                    + " FROM sell_orders");
            String[] args = null;
            if (market != null) {
                sql.append(" WHERE market = ?");
                args = new String[]{market};
            }
            sql.append(" ORDER BY created_at DESC, _id DESC LIMIT ")
                    .append(OPERATIONS_LIMIT);
            c = db.rawQuery(sql.toString(), args);
            while (c.moveToNext()) {
                out.add(Operation.fromSellOrder(
                        c.getLong(0),      // _id
                        c.getString(1),    // item_id
                        c.getString(2),    // item_name
                        c.getString(3),    // market
                        c.getInt(4),       // quality
                        c.getInt(5),       // listed
                        c.getInt(6),       // sold
                        c.getLong(7),      // base_price
                        c.getLong(8),      // fee_paid
                        c.getLong(9),      // fee_lost
                        c.getString(10),   // status
                        c.getString(11),   // source
                        c.getLong(12)));   // created_at
            }
        } catch (RuntimeException error) {
            AppLog.failure("Repository", "Repository#readSellOrderOperations", error);
        } finally {
            Repository.closeQuietly(c);
        }
    }

    /**
     * Borra una fila manual y sus cargos. Es el "deshacer" de Operaciones.
     *
     * <p>Solo borra si {@code source='manual'}: una operación capturada es un
     * reflejo del juego y no se toca desde la lista. Los cargos van en la misma
     * transacción para que el libro no quede con huérfanos.</p>
     *
     * @return {@code true} si la fila existía, era manual y se borró
     */
    public boolean deleteManualOperation(final String refType, final long id) {
        final String table = tableOf(refType);
        if (table == null || id <= 0L) {
            return false;
        }
        repository.acquireReader();
        try {
            Boolean deleted = write(new Write<Boolean>() {
                @Override
                public Boolean run(SQLiteDatabase database) {
                    database.beginTransaction();
                    try {
                        int rows = database.delete(table, "_id = ? AND source = 'manual'",
                                Repository.idArgs(id));
                        if (rows > 0) {
                            database.delete("fees", "ref_type = ? AND ref_id = ?",
                                    new String[]{refType, String.valueOf(id)});
                        }
                        database.setTransactionSuccessful();
                        return Boolean.valueOf(rows > 0);
                    } finally {
                        database.endTransaction();
                    }
                }
            });
            return deleted.booleanValue();
        } catch (RuntimeException error) {
            AppLog.failure("Repository", "Repository#deleteManualOperation", error);
            return false;
        } finally {
            repository.releaseReader();
        }
    }

    /** Tabla real del historial a partir de su nombre lógico. */
    private static String tableOf(String refType) {
        if (Operation.TABLE_TRADE.equals(refType)) {
            return "trades";
        }
        if (Operation.TABLE_SALE.equals(refType)) {
            return "sales";
        }
        if (Operation.TABLE_ORDER.equals(refType)) {
            return "orders";
        }
        if (Operation.TABLE_SELL_ORDER.equals(refType)) {
            return "sell_orders";
        }
        return null;
    }

    // ------------------------------------------------------------------
    // Órdenes de compra
    // ------------------------------------------------------------------
    /** Inserta una orden nueva y devuelve su id. */
    public long insertOrder(final Order o) {
        if (o == null) {
            throw new IllegalArgumentException("order == null");
        }
        repository.acquireReader();
        try {
            Long id = write(new Write<Long>() {
                @Override
                public Long run(SQLiteDatabase database) {
                    ContentValues values = new ContentValues();
                    values.put("market", o.market());
                    values.put("item_id", o.itemId());
                    values.put("item_name", o.itemName());
                    values.put("quality", o.quality());
                    values.put("base_price", o.basePrice());
                    values.put("tax_bp", o.taxBp());
                    values.put("price_with_tax", o.priceWithTax());
                    values.put("requested", o.requested());
                    values.put("received", o.received());
                    values.put("created_at", o.createdAt() > 0L
                            ? o.createdAt() : System.currentTimeMillis());
                    return Long.valueOf(database.insertOrThrow(Db.T_ORDERS, null, values));
                }
            });
            return id.longValue();
        } finally {
            repository.releaseReader();
        }
    }

    // ------------------------------------------------------------------
    // Compras directas (9.4.0)
    // ------------------------------------------------------------------

    /**
     * Registra una compra directa tecleada en «Nueva orden» (9.4.0).
     *
     * <p>Es el modo del <b>0 %</b> del desplegable de impuesto: no hay orden ni
     * tasa de publicación. En <b>una sola transacción</b>:</p>
     * <ul>
     *   <li>suma las unidades al almacén del mismo mercado con la fusión de
     *       {@link #addToStock} (objeto, mercado, calidad y coste) y con
     *       {@code price_with_tax = precio}: la compra directa no lleva
     *       impuesto;</li>
     *   <li>inserta la operación en {@code trades} con {@code kind='buy'},
     *       {@code mode='direct'}, {@code source='manual'} y su calidad, para
     *       que Operaciones la pinte como compra directa.</li>
     * </ul>
     *
     * <p>No escribe nada en {@code orders} ni en {@code fees}: si la compra
     * directa fallara, tampoco quedaría el stock.</p>
     *
     * @return id del trade creado
     * @throws IllegalArgumentException si falta el objeto o el mercado, o la
     *         calidad, la cantidad, el precio o la fecha no son válidos
     */
    public long recordManualPurchase(final String itemId, final String itemName,
                                     final String market, final int quality,
                                     final long unitPrice, final int quantity,
                                     final long at) {
        final ManualPurchase purchase = ManualPurchase.of(itemId, itemName, market, quality,
                unitPrice, quantity, at);
        repository.acquireReader();
        try {
            Long id = write(new Write<Long>() {
                @Override
                public Long run(SQLiteDatabase database) {
                    database.beginTransaction();
                    try {
                        addToStock(database, purchase.market(), purchase.itemId(),
                                purchase.itemName(), purchase.quality(), purchase.quantity(),
                                purchase.unitPrice(), purchase.priceWithTax());
                        ContentValues values = new ContentValues();
                        values.put("item_id", purchase.itemId());
                        values.put("item_name", purchase.itemName());
                        values.put("market", purchase.market());
                        values.put("kind", purchase.kind());
                        values.put("price", purchase.unitPrice());
                        values.put("quantity", purchase.quantity());
                        values.put("at", purchase.at());
                        values.putNull("dedupe");
                        values.put("quality", purchase.quality());
                        values.put("mode", purchase.mode());
                        values.put("source", purchase.source());
                        long tradeId = database.insertOrThrow("trades", null, values);
                        database.setTransactionSuccessful();
                        return Long.valueOf(tradeId);
                    } finally {
                        database.endTransaction();
                    }
                }
            });
            return id.longValue();
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Edita una compra directa manual y mueve su contribución al Almacén.
     *
     * <p>En <b>una sola transacción</b>: se valida que la fila sea una compra
     * directa con {@code source='manual'} (y sin {@code dedupe}, para no tocar
     * una capturada), se restan del Almacén las unidades antiguas con su
     * mercado, calidad y coste, y se suman las nuevas en {@code storageCity}
     * con {@code base_price = unitPrice} y {@code price_with_tax} al 2,5 %,
     * igual que {@link #recordManualPurchase}. Después se actualizan
     * {@code market}, {@code quality}, {@code price} y {@code quantity} del
     * trade.</p>
     *
     * <p>Si al restar no quedan unidades suficientes —porque la compra ya se
     * vendió— se lanza {@link IllegalArgumentException} con un mensaje claro
     * <b>antes de modificar nada</b>; la transacción hace rollback.</p>
     *
     * @param tradeId     id de la fila de {@code trades}
     * @param market      mercado nuevo de la operación
     * @param quality     calidad nueva (1..5)
     * @param unitPrice   precio unitario nuevo (mayor que 0)
     * @param quantity    unidades nuevas (1 o más)
     * @param storageCity ciudad donde entran las unidades nuevas
     * @throws IllegalArgumentException si la fila no es editable o el stock no
     *         alcanza para restar la compra antigua
     */
    public void updateManualPurchase(final long tradeId, final String market,
                                     final int quality, final long unitPrice,
                                     final int quantity, final String storageCity) {
        final String newMarket = Repository.textOrNull(market);
        if (newMarket == null) {
            throw new IllegalArgumentException("market vacío");
        }
        final String newCity = Repository.textOrNull(storageCity);
        if (newCity == null) {
            throw new IllegalArgumentException("storageCity vacía");
        }
        if (quality < 1 || quality > 5) {
            throw new IllegalArgumentException("quality fuera de 1..5: " + quality);
        }
        if (!ManualOperationEdit.validQuantity(quantity)) {
            throw new IllegalArgumentException("quantity < 1: " + quantity);
        }
        if (!ManualOperationEdit.validPrice(unitPrice)) {
            throw new IllegalArgumentException("unitPrice <= 0: " + unitPrice);
        }
        if (tradeId <= 0L) {
            throw new IllegalArgumentException("tradeId inválido: " + tradeId);
        }
        repository.acquireReader();
        try {
            write(new Write<Void>() {
                @Override
                public Void run(SQLiteDatabase database) {
                    database.beginTransaction();
                    try {
                        Cursor c = null;
                        final String itemId;
                        final String itemName;
                        final String oldMarket;
                        final int oldQuality;
                        final long oldPrice;
                        final int oldQuantity;
                        try {
                            c = database.query("trades",
                                    new String[]{"item_id", "item_name", "market", "kind",
                                            "mode", "quality", "price", "quantity",
                                            "source", "dedupe"},
                                    "_id = ?", Repository.idArgs(tradeId),
                                    null, null, null, "1");
                            if (!c.moveToFirst()) {
                                throw new IllegalArgumentException(
                                        "operación inexistente: " + tradeId);
                            }
                            itemId = c.getString(0);
                            itemName = c.getString(1);
                            oldMarket = c.getString(2);
                            String kind = c.getString(3);
                            String mode = c.getString(4);
                            oldQuality = c.getInt(5);
                            oldPrice = c.getLong(6);
                            oldQuantity = c.getInt(7);
                            String source = c.getString(8);
                            String dedupe = c.getString(9);
                            if (!Operation.SOURCE_MANUAL.equals(source)) {
                                throw new IllegalArgumentException(
                                        "solo se editan operaciones manuales");
                            }
                            if (!ManualPurchase.KIND_BUY.equals(kind)) {
                                throw new IllegalArgumentException(
                                        "la fila no es una compra: " + kind);
                            }
                            if (mode != null && mode.length() > 0
                                    && !ManualPurchase.MODE_DIRECT.equals(mode)) {
                                throw new IllegalArgumentException(
                                        "la fila no es una compra directa: " + mode);
                            }
                            if (dedupe != null && dedupe.length() > 0) {
                                throw new IllegalArgumentException(
                                        "una operación capturada no se edita");
                            }
                        } finally {
                            Repository.closeQuietly(c);
                        }
                        if (itemId == null || itemId.length() == 0) {
                            throw new IllegalArgumentException(
                                    "la compra no tiene objeto de catálogo");
                        }
                        if (oldQuantity < 1) {
                            throw new IllegalArgumentException(
                                    "la compra no tiene unidades: " + oldQuantity);
                        }
                        // Restar la contribución antigua (mercado, calidad y
                        // coste con el 2,5 % de la compra directa).
                        subtractFromStock(database, oldMarket, itemId, oldQuality,
                                oldPrice, ManualOperationEdit.stockPriceWithTax(oldPrice),
                                oldQuantity);
                        // Sumar la nueva en la ciudad elegida, con la misma
                        // fusión del almacén y el 2,5 % de la compra directa.
                        addToStock(database, newCity, itemId, itemName, quality, quantity,
                                unitPrice, ManualOperationEdit.stockPriceWithTax(unitPrice));

                        ContentValues values = new ContentValues();
                        values.put("market", newMarket);
                        values.put("quality", quality);
                        values.put("price", unitPrice);
                        values.put("quantity", quantity);
                        int rows = database.update("trades", values,
                                "_id = ? AND source = 'manual'",
                                Repository.idArgs(tradeId));
                        if (rows != 1) {
                            throw new IllegalArgumentException(
                                    "no se pudo actualizar la compra: " + tradeId);
                        }
                        database.setTransactionSuccessful();
                        return null;
                    } finally {
                        database.endTransaction();
                    }
                }
            });
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Edita una venta directa manual (fila de {@code sales}).
     *
     * <p>Actualiza mercado, calidad, precio y cantidad. El stock no se toca:
     * las unidades ya salieron cuando se registró la venta. {@code tax_bp} se
     * conserva tal cual, y el impuesto que enseña Operaciones se vuelve a
     * calcular al leer la fila ({@link Operation#fromSale}) con el total nuevo;
     * la tabla no guarda un importe de impuesto aparte. El beneficio
     * ({@code net_profit}) sí se recalcula con
     * {@link ManualOperationEdit#saleNetProfit} para que los resúmenes de
     * Inicio no se queden con la cifra anterior.</p>
     *
     * @param saleId    id de la fila de {@code sales}
     * @param market    mercado nuevo
     * @param quality   calidad nueva (1..5)
     * @param unitPrice precio unitario nuevo (mayor que 0)
     * @param quantity  unidades nuevas (1 o más)
     * @throws IllegalArgumentException si la fila no es una venta directa
     *         manual o los valores no son válidos
     */
    public void updateManualSale(final long saleId, final String market,
                                 final int quality, final long unitPrice,
                                 final int quantity) {
        final String newMarket = Repository.textOrNull(market);
        if (newMarket == null) {
            throw new IllegalArgumentException("market vacío");
        }
        if (quality < 1 || quality > 5) {
            throw new IllegalArgumentException("quality fuera de 1..5: " + quality);
        }
        if (!ManualOperationEdit.validQuantity(quantity)) {
            throw new IllegalArgumentException("quantity < 1: " + quantity);
        }
        if (!ManualOperationEdit.validPrice(unitPrice)) {
            throw new IllegalArgumentException("unitPrice <= 0: " + unitPrice);
        }
        if (saleId <= 0L) {
            throw new IllegalArgumentException("saleId inválido: " + saleId);
        }
        repository.acquireReader();
        try {
            write(new Write<Void>() {
                @Override
                public Void run(SQLiteDatabase database) {
                    database.beginTransaction();
                    try {
                        Cursor c = null;
                        final int oldQuantity;
                        final long oldPrice;
                        final long oldNetProfit;
                        final int taxBp;
                        try {
                            c = database.query(Db.T_SALES,
                                    new String[]{"kind", "source", "quantity",
                                            "sale_price", "net_profit", "tax_bp"},
                                    "_id = ?", Repository.idArgs(saleId),
                                    null, null, null, "1");
                            if (!c.moveToFirst()) {
                                throw new IllegalArgumentException(
                                        "venta inexistente: " + saleId);
                            }
                            String kind = c.getString(0);
                            String source = c.getString(1);
                            oldQuantity = c.getInt(2);
                            oldPrice = c.getLong(3);
                            oldNetProfit = c.getLong(4);
                            taxBp = c.getInt(5);
                            if (!Operation.SOURCE_MANUAL.equals(source)) {
                                throw new IllegalArgumentException(
                                        "solo se editan operaciones manuales");
                            }
                            if (kind != null && kind.length() > 0
                                    && !"direct".equals(kind)) {
                                throw new IllegalArgumentException(
                                        "la fila no es una venta directa: " + kind);
                            }
                        } finally {
                            Repository.closeQuietly(c);
                        }
                        ContentValues values = new ContentValues();
                        values.put("market", newMarket);
                        values.put("quality", quality);
                        values.put("sale_price", unitPrice);
                        values.put("quantity", quantity);
                        // El impuesto no tiene columna propia: se recalcula al
                        // leer con el mismo tax_bp. El beneficio sí se guarda,
                        // así que se ajusta con el coste implícito de la fila.
                        if (taxBp > 0) {
                            values.put("net_profit", ManualOperationEdit.saleNetProfit(
                                    oldNetProfit, oldQuantity, oldPrice, unitPrice,
                                    quantity, taxBp));
                        }
                        int rows = database.update(Db.T_SALES, values,
                                "_id = ? AND source = 'manual'",
                                Repository.idArgs(saleId));
                        if (rows != 1) {
                            throw new IllegalArgumentException(
                                    "no se pudo actualizar la venta: " + saleId);
                        }
                        database.setTransactionSuccessful();
                        return null;
                    } finally {
                        database.endTransaction();
                    }
                }
            });
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Resta del Almacén las unidades de una compra antigua.
     *
     * <p>Busca las filas con la misma firma de fusión que usa
     * {@link #addToStock} (mercado, objeto, calidad, {@code order_sale = 0} y
     * coste) y descuenta de la más antigua a la más nueva. Si entre todas no
     * hay unidades suficientes, lanza {@link IllegalArgumentException} con el
     * mensaje de {@link ManualOperationEdit#INSUFFICIENT_STOCK} <b>antes</b> de
     * modificar ninguna fila; el llamador ya está dentro de una transacción,
     * así que el rollback deja todo como estaba.</p>
     */
    private static void subtractFromStock(SQLiteDatabase db, String market, String itemId,
                                          int quality, long basePrice, long priceWithTax,
                                          int quantity) {
        if (market == null || itemId == null || quantity < 1) {
            throw new IllegalArgumentException(
                    "no se puede restar stock: " + market + "/" + itemId + " x" + quantity);
        }
        ArrayList<long[]> rows = new ArrayList<long[]>();
        long available = 0L;
        Cursor c = null;
        try {
            c = db.query(Db.T_STOCK, new String[]{"_id", "quantity"},
                    "market = ? AND item_id = ? AND quality = ? AND order_sale = 0"
                            + " AND base_price = ? AND price_with_tax = ?",
                    new String[]{market, itemId, Integer.toString(quality),
                            Long.toString(basePrice), Long.toString(priceWithTax)},
                    null, null, "_id ASC", null);
            while (c.moveToNext()) {
                long id = c.getLong(0);
                long units = c.getLong(1);
                rows.add(new long[]{id, units});
                available += units;
            }
        } finally {
            Repository.closeQuietly(c);
        }
        if (available < quantity) {
            throw new IllegalArgumentException(ManualOperationEdit.INSUFFICIENT_STOCK);
        }
        int remaining = quantity;
        for (int i = 0; i < rows.size() && remaining > 0; i++) {
            long id = rows.get(i)[0];
            long units = rows.get(i)[1];
            if (units <= 0L) {
                continue;
            }
            long take = Math.min(units, remaining);
            long left = units - take;
            if (left <= 0L) {
                db.delete(Db.T_STOCK, "_id = ?", Repository.idArgs(id));
            } else {
                ContentValues values = new ContentValues();
                values.put("quantity", left);
                db.update(Db.T_STOCK, values, "_id = ?", Repository.idArgs(id));
            }
            remaining -= (int) take;
        }
        if (remaining > 0) {
            // Defensa: la suma ya se comprobó, pero si una fila cambió entre
            // las dos pasadas no se deja el stock a medias.
            throw new IllegalArgumentException(ManualOperationEdit.INSUFFICIENT_STOCK);
        }
    }

    /**
     * Coloca una orden de compra (9.4.0): inserta la fila en {@code orders}
     * con su ciclo de vida y anota la tasa de publicación en {@code fees},
     * todo en <b>una sola transacción</b>.
     *
     * <p>La orden nace {@code open} y manual, con {@code fee_paid} igual a la
     * tasa (2,5 % del valor), {@code fee_lost = 0} y {@code closed_at = 0}.
     * Si el cargo no se puede insertar, la orden tampoco queda.</p>
     *
     * @return id de la orden creada
     */
    public long placeBuyOrder(final Order o) {
        if (o == null) {
            throw new IllegalArgumentException("order == null");
        }
        repository.acquireReader();
        try {
            Long id = write(new Write<Long>() {
                @Override
                public Long run(SQLiteDatabase database) {
                    long created = o.createdAt() > 0L
                            ? o.createdAt() : System.currentTimeMillis();
                    long feeAmount = OrderCycle.fee(o.requested(), o.basePrice());
                    long orderValue = OrderCycle.total(o.requested(), o.basePrice());
                    database.beginTransaction();
                    try {
                        ContentValues values = new ContentValues();
                        values.put("market", o.market());
                        values.put("item_id", o.itemId());
                        values.put("item_name", o.itemName());
                        values.put("quality", o.quality());
                        values.put("base_price", o.basePrice());
                        values.put("tax_bp", o.taxBp());
                        values.put("price_with_tax", o.priceWithTax());
                        values.put("requested", o.requested());
                        values.put("received", o.received());
                        values.put("created_at", created);
                        values.put("status", OrderCycle.STATUS_OPEN);
                        values.put("game_id", "");
                        values.put("fee_paid", feeAmount);
                        values.put("fee_lost", 0L);
                        values.put("closed_at", 0L);
                        values.put("expires_at", 0L);
                        values.put("source", Operation.SOURCE_MANUAL);
                        long orderId = database.insertOrThrow(Db.T_ORDERS, null, values);

                        ContentValues fee = new ContentValues();
                        fee.put("ref_type", OrderCycle.REF_TYPE);
                        fee.put("ref_id", orderId);
                        fee.put("kind", OrderCycle.KIND_PUBLICATION);
                        fee.put("amount", feeAmount);
                        fee.put("order_value", orderValue);
                        fee.put("at", created);
                        database.insertOrThrow("fees", null, fee);

                        database.setTransactionSuccessful();
                        return Long.valueOf(orderId);
                    } finally {
                        database.endTransaction();
                    }
                }
            });
            return id.longValue();
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Modifica precio y/o cantidad de una orden de compra abierta.
     *
     * <p>La modificación se cobra <b>entera</b> sobre el valor nuevo, incluida
     * la diferencia: {@code tasa = 2,5 % de (precio × cantidad)}. El cargo se
     * apunta en {@code fees} como {@code modification} y se acumula en
     * {@code orders.fee_paid} dentro de la misma transacción.</p>
     *
     * <p>No se puede pedir menos de lo ya recibido.</p>
     *
     * @return tasa de modificación cobrada
     * @throws IllegalArgumentException si la orden no existe o no está abierta,
     *         o si la cantidad nueva es menor que lo recibido
     */
    public long modifyOrder(final long id, final long newBasePrice, final int newRequested) {
        if (newBasePrice <= 0L) {
            throw new IllegalArgumentException("newBasePrice <= 0: " + newBasePrice);
        }
        if (newRequested < 1) {
            throw new IllegalArgumentException("newRequested < 1: " + newRequested);
        }
        repository.acquireReader();
        try {
            Long fee = write(new Write<Long>() {
                @Override
                public Long run(SQLiteDatabase database) {
                    database.beginTransaction();
                    try {
                        Order current = findOrder(database, id);
                        if (current == null) {
                            throw new IllegalArgumentException("orden inexistente: " + id);
                        }
                        if (!current.isOpen()) {
                            throw new IllegalArgumentException("orden cerrada: " + id);
                        }
                        if (!OrderCycle.validRequested(newRequested, current.received())) {
                            throw new IllegalArgumentException("pedido por debajo de lo recibido: "
                                    + newRequested + "/" + current.received());
                        }
                        long value = OrderCycle.total(newRequested, newBasePrice);
                        long modificationFee = OrderCycle.fee(newRequested, newBasePrice);
                        long paid = OrderCycle.accumulatedFee(current.feePaid(),
                                modificationFee);
                        long at = System.currentTimeMillis();

                        ContentValues values = new ContentValues();
                        values.put("base_price", newBasePrice);
                        values.put("price_with_tax",
                                Tax.withTax(newBasePrice, current.taxBp()));
                        values.put("requested", newRequested);
                        values.put("fee_paid", paid);
                        database.update(Db.T_ORDERS, values, "_id = ?",
                                Repository.idArgs(id));

                        ContentValues charge = new ContentValues();
                        charge.put("ref_type", OrderCycle.REF_TYPE);
                        charge.put("ref_id", id);
                        charge.put("kind", OrderCycle.KIND_MODIFICATION);
                        charge.put("amount", modificationFee);
                        charge.put("order_value", value);
                        charge.put("at", at);
                        database.insertOrThrow("fees", null, charge);

                        database.setTransactionSuccessful();
                        return Long.valueOf(modificationFee);
                    } finally {
                        database.endTransaction();
                    }
                }
            });
            return fee.longValue();
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Cancela una orden de compra sin borrar la fila.
     *
     * <p>Queda {@code cancelled}, con {@code closed_at = ahora} y
     * {@code fee_lost = fee_paid}: todo lo pagado se registra como pérdida y
     * Operaciones sigue enseñando la orden con su historial.</p>
     *
     * @return filas afectadas (0 si ya estaba cancelada)
     */
    public int cancelOrder(final long id) {
        repository.acquireReader();
        try {
            Integer updated = write(new Write<Integer>() {
                @Override
                public Integer run(SQLiteDatabase database) {
                    database.beginTransaction();
                    try {
                        int rows = cancelOrderLocked(database, id);
                        database.setTransactionSuccessful();
                        return Integer.valueOf(rows);
                    } finally {
                        database.endTransaction();
                    }
                }
            });
            return updated.intValue();
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Cuerpo de la cancelación de una compra, sin abrir transacción: lo usan
     * el botón de la UI ({@link #cancelOrder}) y la carta de caducidad de la
     * captura, para no tener dos versiones del mismo cierre.
     *
     * @return filas afectadas (0 si ya estaba cerrada)
     */
    private static int cancelOrderLocked(SQLiteDatabase database, long id) {
        Order current = findOrder(database, id);
        if (current == null) {
            throw new IllegalArgumentException("orden inexistente: " + id);
        }
        if (!current.isOpen()) {
            // Cancelada o completada: no hay nada que cerrar.
            return 0;
        }
        ContentValues values = new ContentValues();
        values.put("status", OrderCycle.STATUS_CANCELLED);
        values.put("closed_at", System.currentTimeMillis());
        values.put("fee_lost", OrderCycle.lossOnCancel(current.feePaid()));
        return database.update(Db.T_ORDERS, values, "_id = ?",
                Repository.idArgs(id));
    }

    /**
     * Actualiza una orden existente. No toca {@code created_at}: la fecha de
     * creación es histórica.
     *
     * @return filas afectadas (0 si el id no existe)
     */
    public int updateOrder(final Order o) {
        if (o == null) {
            throw new IllegalArgumentException("order == null");
        }
        if (o.id() <= 0L) {
            throw new IllegalArgumentException("order.id <= 0: " + o.id());
        }
        repository.acquireReader();
        try {
            Integer updated = write(new Write<Integer>() {
                @Override
                public Integer run(SQLiteDatabase database) {
                    ContentValues values = new ContentValues();
                    values.put("market", o.market());
                    values.put("item_id", o.itemId());
                    values.put("item_name", o.itemName());
                    values.put("quality", o.quality());
                    values.put("base_price", o.basePrice());
                    values.put("tax_bp", o.taxBp());
                    values.put("price_with_tax", o.priceWithTax());
                    values.put("requested", o.requested());
                    values.put("received", o.received());
                    return Integer.valueOf(database.update(Db.T_ORDERS, values,
                            "_id = ?", Repository.idArgs(o.id())));
                }
            });
            return updated.intValue();
        } finally {
            repository.releaseReader();
        }
    }

    /** Borra una orden. */
    public int deleteOrder(final long id) {
        repository.acquireReader();
        try {
            Integer deleted = write(new Write<Integer>() {
                @Override
                public Integer run(SQLiteDatabase database) {
                    return Integer.valueOf(database.delete(Db.T_ORDERS, "_id = ?",
                            Repository.idArgs(id)));
                }
            });
            return deleted.intValue();
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Lista órdenes, de la más reciente a la más antigua.
     *
     * @param market mercado a filtrar; {@code null} para todas
     */
    public List<Order> listOrders(String market) {
        repository.acquireReader();
        try {
            SQLiteDatabase db = db();
            String selection = null;
            String[] args = null;
            if (market != null) {
                selection = "market = ?";
                args = new String[]{market};
            }
            List<Order> out = new ArrayList<Order>();
            Cursor c = null;
            try {
                c = db.query(Db.T_ORDERS, Repository.ORDERS_COLS, selection, args,
                        null, null, "created_at DESC, _id DESC");
                while (c.moveToNext()) {
                    Order order = readOrder(c);
                    if (order != null) {
                        out.add(order);
                    }
                }
            } finally {
                Repository.closeQuietly(c);
            }
            return out;
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Recibe unidades de una orden: suma stock, incrementa {@code received} y,
     * cuando ya está todo, la pasa a {@code filled} con su fecha de cierre.
     *
     * <p>La fila <b>no se borra</b>: completar la orden la envía a Operaciones
     * con su historial de impuestos, igual que cancelarla. Todo va en una
     * transacción.</p>
     *
     * @param orderId  id de la orden
     * @param quantity unidades recibidas (se recorta a lo pendiente)
     */
    public void receive(final long orderId, final int quantity) {
        if (quantity < 1) {
            throw new IllegalArgumentException("quantity < 1: " + quantity);
        }
        repository.acquireReader();
        try {
            write(new Write<Void>() {
                @Override
                public Void run(SQLiteDatabase database) {
                    database.beginTransaction();
                    try {
                        Order o = findOrder(database, orderId);
                        if (o == null) {
                            throw new IllegalArgumentException("orden inexistente: " + orderId);
                        }
                        if (!o.isOpen()) {
                            // Cancelada o completada: no se recibe nada más.
                            database.setTransactionSuccessful();
                            return null;
                        }
                        int remaining = o.remaining();
                        if (remaining > 0) {
                            int qty = quantity < remaining ? quantity : remaining;
                            addToStock(database, o, qty);
                            int received = o.received() + qty;
                            ContentValues values = new ContentValues();
                            values.put("received", received);
                            if (received >= o.requested()) {
                                values.put("status", OrderCycle.STATUS_FILLED);
                                values.put("closed_at", System.currentTimeMillis());
                            }
                            database.update(Db.T_ORDERS, values, "_id = ?",
                                    Repository.idArgs(orderId));
                        }
                        database.setTransactionSuccessful();
                    } finally {
                        database.endTransaction();
                    }
                    return null;
                }
            });
        } finally {
            repository.releaseReader();
        }
    }

    // ------------------------------------------------------------------
    // Almacén
    // ------------------------------------------------------------------
    /**
     * Lista las existencias por nombre de objeto.
     *
     * @param market mercado a filtrar; {@code null} para todas
     */
    public List<Stock> listStock(String market) {
        repository.acquireReader();
        try {
            SQLiteDatabase db = db();
            String selection = null;
            String[] args = null;
            if (market != null) {
                selection = "market = ?";
                args = new String[]{market};
            }
            List<Stock> out = new ArrayList<Stock>();
            Cursor c = null;
            try {
                c = db.query(Db.T_STOCK, Repository.STOCK_COLS, selection, args,
                        null, null, "item_name COLLATE NOCASE ASC, _id ASC");
                while (c.moveToNext()) {
                    Stock stock = readStock(c);
                    if (stock != null) {
                        out.add(stock);
                    }
                }
            } finally {
                Repository.closeQuietly(c);
            }
            return out;
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Actualiza una existencia existente. Una cantidad 0 borra la fila (el
     * objeto ya no está en el almacén); devuelve 1 si la fila se borró.
     */
    public int updateStock(final Stock s) {
        if (s == null) {
            throw new IllegalArgumentException("stock == null");
        }
        if (s.id() <= 0L) {
            throw new IllegalArgumentException("stock.id <= 0: " + s.id());
        }
        repository.acquireReader();
        try {
            if (s.quantity() == 0) {
                return deleteStock(s.id());
            }
            Integer updated = write(new Write<Integer>() {
                @Override
                public Integer run(SQLiteDatabase database) {
                    ContentValues values = new ContentValues();
                    values.put("market", s.market());
                    values.put("item_id", s.itemId());
                    values.put("item_name", s.itemName());
                    values.put("quality", s.quality());
                    values.put("quantity", s.quantity());
                    values.put("base_price", s.basePrice());
                    values.put("price_with_tax", s.priceWithTax());
                    values.put("order_sale", s.orderSale() ? 1 : 0);
                    return Integer.valueOf(database.update(Db.T_STOCK, values,
                            "_id = ?", Repository.idArgs(s.id())));
                }
            });
            return updated.intValue();
        } finally {
            repository.releaseReader();
        }
    }

    /** Borra una existencia. */
    public int deleteStock(final long id) {
        repository.acquireReader();
        try {
            Integer deleted = write(new Write<Integer>() {
                @Override
                public Integer run(SQLiteDatabase database) {
                    return Integer.valueOf(database.delete(Db.T_STOCK, "_id = ?",
                            Repository.idArgs(id)));
                }
            });
            return deleted.intValue();
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Vende parte (o todo) de una existencia: descuenta stock (borrando la fila
     * si llega a 0), registra la venta en {@code sales} y en {@code trades}
     * (modalidad directa, origen manual y calidad del lote), actualiza el
     * precio de la ciudad y deja constancia en el histórico de precios. Todo en
     * una transacción.
     *
     * <p>La fila de {@code trades} es la que pinta Operaciones como «Venta
     * directa»; la de {@code sales} mantiene los resúmenes de Inicio.</p>
     *
     * @return utilidad neta total de la venta (puede ser negativa)
     */
    public long sellStock(final long stockId, final int quantity, final String city,
                          final long salePrice, final int saleTaxBp) {
        if (quantity < 1) {
            throw new IllegalArgumentException("quantity < 1: " + quantity);
        }
        if (city == null || city.length() == 0) {
            throw new IllegalArgumentException("city vacía");
        }
        if (salePrice < 0L) {
            throw new IllegalArgumentException("salePrice < 0: " + salePrice);
        }
        if (saleTaxBp < 0 || saleTaxBp > 10000) {
            throw new IllegalArgumentException("saleTaxBp fuera de rango: " + saleTaxBp);
        }
        repository.acquireReader();
        try {
            Long profit = write(new Write<Long>() {
                @Override
                public Long run(SQLiteDatabase database) {
                    long now = System.currentTimeMillis();
                    database.beginTransaction();
                    try {
                        Stock s = findStock(database, stockId);
                        if (s == null) {
                            throw new IllegalArgumentException("existencia inexistente: "
                                    + stockId);
                        }
                        if (s.quantity() < 1) {
                            throw new IllegalArgumentException("sin existencias: " + stockId);
                        }
                        int qty = quantity < s.quantity() ? quantity : s.quantity();
                        long netProfit = Tax.unitProfit(salePrice, saleTaxBp,
                                s.priceWithTax()) * qty;

                        if (qty >= s.quantity()) {
                            database.delete(Db.T_STOCK, "_id = ?",
                                    Repository.idArgs(stockId));
                        } else {
                            ContentValues values = new ContentValues();
                            values.put("quantity", s.quantity() - qty);
                            database.update(Db.T_STOCK, values, "_id = ?",
                                    Repository.idArgs(stockId));
                        }

                        ContentValues sale = new ContentValues();
                        sale.put("item_id", s.itemId());
                        sale.put("item_name", s.itemName());
                        sale.put("quality", s.quality());
                        sale.put("quantity", qty);
                        sale.put("sale_price", salePrice);
                        sale.put("net_profit", netProfit);
                        sale.put("at", now);
                        // 9.4.0: la venta directa es una fila de `sales` con su
                        // ciudad, modalidad, impuesto y origen. Operaciones lee
                        // de aquí; `trades` no se duplica.
                        sale.put("market", city);
                        sale.put("kind", "direct");
                        sale.put("tax_bp", saleTaxBp);
                        sale.put("source", Operation.SOURCE_MANUAL);
                        database.insertOrThrow(Db.T_SALES, null, sale);

                        Repository.writePrice(database, city, s.itemId(), s.itemName(),
                                s.quality(), salePrice, now, Repository.newPriceRunId());

                        database.setTransactionSuccessful();
                        return Long.valueOf(netProfit);
                    } finally {
                        database.endTransaction();
                    }
                }
            });
            return profit.longValue();
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Publica una orden de venta desde el Almacén (9.4.0, «Poner en venta»).
     *
     * <p>Todo pasa en <b>una sola transacción</b>: se lee el lote, se inserta
     * la fila de {@code sell_orders}, se anota la tasa de publicación en el
     * libro de cargos ({@code fees}) y se descuentan las unidades del stock con
     * {@link #updateStock(Stock)} (que borra la fila si la cantidad llega a 0).
     * Si algo falla, no queda ni la orden ni el cargo ni el descuento.</p>
     *
     * <p>La tasa (2,5 %) y los dos campos de coste unitario los calcula
     * {@link SellListing}, el mismo objeto que usa la vista para enseñar la
     * tasa antes de confirmar.</p>
     *
     * @param stockId   lote del almacén que se publica
     * @param units     unidades a poner en venta (1..cantidad del lote)
     * @param unitPrice precio de venta por unidad (mayor que 0)
     * @param premium   cuenta con premium (impuesto de venta 4 %; sin él, 8 %)
     * @return id de la orden de venta creada
     * @throws IllegalArgumentException si el lote no existe, las unidades no
     *         están dentro del lote o el precio no es válido
     */
    public long publishSellOrder(final long stockId, final int units, final long unitPrice,
                                 final boolean premium) {
        repository.acquireReader();
        try {
            Long orderId = write(new Write<Long>() {
                @Override
                public Long run(SQLiteDatabase database) {
                    database.beginTransaction();
                    try {
                        Stock stock = findStock(database, stockId);
                        if (stock == null) {
                            throw new IllegalArgumentException("existencia inexistente: "
                                    + stockId);
                        }
                        SellListing listing = SellListing.of(stock, units, unitPrice,
                                premium, System.currentTimeMillis());

                        ContentValues order = new ContentValues();
                        order.put("market", listing.market());
                        order.put("item_id", listing.itemId());
                        order.put("item_name", listing.itemName());
                        order.put("quality", listing.quality());
                        order.put("listed", listing.listed());
                        order.put("sold", 0);
                        order.put("base_price", listing.basePrice());
                        order.put("tax_bp", listing.taxBp());
                        order.put("fee_paid", listing.feePaid());
                        order.put("fee_lost", 0L);
                        // Coste unitario heredado del lote (los dos campos que
                        // guarda la app instalada en sell_orders).
                        order.put("cost_base_price", listing.costBasePrice());
                        order.put("cost_price_with_tax", listing.costPriceWithTax());
                        order.put("status", listing.status());
                        order.put("game_id", listing.gameId());
                        order.put("source", listing.source());
                        order.put("created_at", listing.createdAt());
                        order.put("closed_at", listing.closedAt());
                        long id = database.insertOrThrow("sell_orders", null, order);

                        ContentValues fee = new ContentValues();
                        fee.put("ref_type", SellListing.REF_TYPE);
                        fee.put("ref_id", id);
                        fee.put("kind", SellListing.KIND_PUBLICATION);
                        fee.put("amount", listing.feePaid());
                        fee.put("order_value", listing.orderValue());
                        fee.put("at", listing.createdAt());
                        database.insertOrThrow("fees", null, fee);

                        // El lote se descuenta con la MISMA rutina del resto
                        // del almacén: con 0 la fila desaparece.
                        updateStock(stock.withQuantity(listing.remainingUnits()));

                        database.setTransactionSuccessful();
                        return Long.valueOf(id);
                    } finally {
                        database.endTransaction();
                    }
                }
            });
            return orderId.longValue();
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Cancela una orden de venta abierta (9.4.0).
     *
     * <p>En <b>una transacción</b>: las unidades no vendidas
     * ({@code listed - sold}) vuelven al Almacén en su mercado y con el coste
     * unitario original del lote ({@code cost_base_price} /
     * {@code cost_price_with_tax}); después la orden queda {@code cancelled},
     * con {@code closed_at = ahora} y {@code fee_lost = fee_paid}. La fila no
     * se borra: sigue en Operaciones como pérdida.</p>
     *
     * @return filas afectadas (0 si ya estaba cancelada)
     */
    public int cancelSellOrder(final long id) {
        repository.acquireReader();
        try {
            Integer updated = write(new Write<Integer>() {
                @Override
                public Integer run(SQLiteDatabase database) {
                    database.beginTransaction();
                    try {
                        int rows = cancelSellOrderLocked(database, id);
                        database.setTransactionSuccessful();
                        return Integer.valueOf(rows);
                    } finally {
                        database.endTransaction();
                    }
                }
            });
            return updated.intValue();
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Cuerpo de la cancelación de una orden de venta, sin abrir transacción:
     * lo usan el botón del Almacén ({@link #cancelSellOrder}) y la carta de
     * caducidad de la captura. Devuelve las unidades no vendidas al Almacén
     * con el coste original del lote y anota la pérdida.
     *
     * @return filas afectadas (0 si ya estaba cerrada)
     */
    private static int cancelSellOrderLocked(SQLiteDatabase database, long id) {
        Cursor c = null;
        try {
            c = database.query("sell_orders",
                    new String[]{"listed", "sold", "market", "item_id",
                            "item_name", "quality", "cost_base_price",
                            "cost_price_with_tax", "fee_paid", "status"},
                    "_id = ?", Repository.idArgs(id), null, null, null, "1");
            if (!c.moveToFirst()) {
                throw new IllegalArgumentException("orden de venta inexistente: "
                        + id);
            }
            int listed = c.getInt(0);
            int sold = c.getInt(1);
            String market = c.getString(2);
            String itemId = c.getString(3);
            String itemName = c.getString(4);
            int quality = c.getInt(5);
            long costBase = c.getLong(6);
            long costWithTax = c.getLong(7);
            long feePaid = c.getLong(8);
            String status = c.getString(9);
            boolean open = status == null || status.length() == 0
                    || OrderCycle.STATUS_OPEN.equals(status);
            if (!open) {
                // Cancelada o completada: no hay nada que devolver.
                return 0;
            }
            Repository.closeQuietly(c);
            c = null;

            int unsold = OrderCycle.unsoldUnits(listed, sold);
            if (unsold > 0) {
                addToStock(database, market, itemId, itemName, quality,
                        unsold, costBase, costWithTax);
            }

            ContentValues values = new ContentValues();
            values.put("status", OrderCycle.STATUS_CANCELLED);
            values.put("closed_at", System.currentTimeMillis());
            values.put("fee_lost", OrderCycle.lossOnCancel(feePaid));
            return database.update("sell_orders", values, "_id = ?",
                    Repository.idArgs(id));
        } finally {
            Repository.closeQuietly(c);
        }
    }

    // ------------------------------------------------------------------
    // Ventas
    // ------------------------------------------------------------------
    /**
     * Lista ventas de la más reciente a la más antigua.
     *
     * @param sinceMillis marca temporal mínima; 0 o negativo = todas
     */
    public List<Sale> listSales(long sinceMillis) {
        repository.acquireReader();
        try {
            return listSales(sinceMillis, 0L);
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Ventas dentro de una ventana {@code [since, until)}.
     *
     * <p>{@code until = 0} significa «hasta ahora». El filtro por día de la
     * pantalla de Almacén usaba {@code since = 0} y descartaba en memoria: con
     * meses de historial eso era leer la tabla entera para pintar un día.</p>
     */
    public List<Sale> listSales(long sinceMillis, long untilMillis) {
        repository.acquireReader();
        try {
            SQLiteDatabase db = db();
            StringBuilder selection = new StringBuilder();
            ArrayList<String> args = new ArrayList<String>();
            if (sinceMillis > 0L) {
                selection.append("at >= ?");
                args.add(Long.toString(sinceMillis));
            }
            if (untilMillis > 0L) {
                if (selection.length() > 0) {
                    selection.append(" AND ");
                }
                selection.append("at < ?");
                args.add(Long.toString(untilMillis));
            }
            List<Sale> out = new ArrayList<Sale>();
            Cursor c = null;
            try {
                c = db.query(Db.T_SALES, Repository.SALES_COLS,
                        selection.length() == 0 ? null : selection.toString(),
                        args.isEmpty() ? null : args.toArray(new String[args.size()]),
                        null, null, "at DESC, _id DESC");
                while (c.moveToNext()) {
                    Sale sale = readSale(c);
                    if (sale != null) {
                        out.add(sale);
                    }
                }
            } finally {
                Repository.closeQuietly(c);
            }
            return out;
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Suma de la utilidad neta realizada en el periodo.
     *
     * @param sinceMillis marca temporal mínima; 0 o negativo = todas
     */
    public long realProfit(long sinceMillis) {
        repository.acquireReader();
        try {
            SQLiteDatabase db = db();
            String sql = "SELECT COALESCE(SUM(net_profit), 0) FROM " + Db.T_SALES;
            String[] args = null;
            if (sinceMillis > 0L) {
                sql = sql + " WHERE at >= ?";
                args = new String[]{Long.toString(sinceMillis)};
            }
            Cursor c = null;
            try {
                c = db.rawQuery(sql, args);
                if (c.moveToFirst()) {
                    return c.getLong(0);
                }
                return 0L;
            } finally {
                Repository.closeQuietly(c);
            }
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Alias de {@link Repository#realProfit(long)}: utilidad neta realizada desde
     * {@code sinceMillis}. Se añade por claridad en las pantallas de resumen
     * ("beneficio desde…"); el cálculo es exactamente el mismo.
     *
     * @param sinceMillis marca temporal mínima; 0 o negativo = todas
     */
    public long profitSince(long sinceMillis) {
        repository.acquireReader();
        try {
            return realProfit(sinceMillis);
        } finally {
            repository.releaseReader();
        }
    }

    // ------------------------------------------------------------------
    // Internos: consultas puntuales
    // ------------------------------------------------------------------
    private static Order findOrder(SQLiteDatabase db, long id) {
        Cursor c = null;
        try {
            c = db.query(Db.T_ORDERS, Repository.ORDERS_COLS, "_id = ?", Repository.idArgs(id),
                    null, null, null, "1");
            if (c.moveToFirst()) {
                return readOrder(c);
            }
            return null;
        } finally {
            Repository.closeQuietly(c);
        }
    }

    private Stock findStock(SQLiteDatabase db, long id) {
        Cursor c = null;
        try {
            c = db.query(Db.T_STOCK, Repository.STOCK_COLS, "_id = ?", Repository.idArgs(id),
                    null, null, null, "1");
            if (c.moveToFirst()) {
                return readStock(c);
            }
            return null;
        } finally {
            Repository.closeQuietly(c);
        }
    }

    /**
     * Suma unidades al almacén. Solo fusiona con una fila existente cuando
     * coinciden mercado, objeto del catálogo, calidad, tipo de venta y
     * <b>también</b> el coste ({@code base_price} y {@code price_with_tax}):
     * dos compras al mismo precio se agrupan, a distinto precio quedan en
     * filas separadas (igual que la web), para no falsear el coste medio.
     */
    private static void addToStock(SQLiteDatabase db, Order o, int quantity) {
        addToStock(db, o.market(), o.itemId(), o.itemName(), o.quality(), quantity,
                o.basePrice(), o.priceWithTax());
    }

    /**
     * Suma unidades al almacén con su coste unitario.
     *
     * <p>Se fusiona con una fila existente solo cuando coinciden mercado,
     * objeto, calidad, tipo de venta y <b>también</b> el coste: dos compras al
     * mismo precio se agrupan, a distinto precio quedan en filas separadas.</p>
     */
    private static void addToStock(SQLiteDatabase db, String market, String itemId,
                                   String itemName, int quality, int quantity,
                                   long basePrice, long priceWithTax) {
        Cursor c = null;
        long existingId = -1L;
        int existingQuantity = 0;
        try {
            c = db.query(Db.T_STOCK, new String[]{"_id", "quantity"},
                    "market = ? AND item_id = ? AND quality = ? AND order_sale = 0"
                            + " AND base_price = ? AND price_with_tax = ?",
                    new String[]{market, itemId, Integer.toString(quality),
                            Long.toString(basePrice), Long.toString(priceWithTax)},
                    null, null, "_id ASC", "1");
            if (c.moveToFirst()) {
                existingId = c.getLong(0);
                existingQuantity = c.getInt(1);
            }
        } finally {
            Repository.closeQuietly(c);
        }
        if (existingId >= 0L) {
            ContentValues values = new ContentValues();
            values.put("quantity", existingQuantity + quantity);
            db.update(Db.T_STOCK, values, "_id = ?", Repository.idArgs(existingId));
            return;
        }
        ContentValues values = new ContentValues();
        values.put("market", market);
        values.put("item_id", itemId);
        values.put("item_name", itemName);
        values.put("quality", quality);
        values.put("quantity", quantity);
        values.put("base_price", basePrice);
        values.put("price_with_tax", priceWithTax);
        values.put("order_sale", 0);
        db.insertOrThrow(Db.T_STOCK, null, values);
    }

    /**
     * Reconstruye una orden saneando antes los valores de la fila.
     *
     * <p>{@link Order} valida con {@code require()}: una fila antigua con
     * calidad 0 o {@code received > requested} lanzaba
     * {@link IllegalArgumentException} al leer y tumbaba la lista entera. Los
     * valores se recortan al rango válido <b>antes</b> de construir el modelo
     * (no se toca la fila guardada).</p>
     *
     * @return la orden, o {@code null} si la fila no tiene mercado u objeto y
     *         no se puede representar sin inventar datos
     */
    private static Order readOrder(Cursor c) {
        String market = text(c.getString(1));
        String itemId = text(c.getString(2));
        if (market == null || itemId == null) {
            AppLog.log("DB", "orden ilegible descartada (_id " + c.getLong(0) + ")");
            return null;
        }
        int quality = clamp(c.getInt(4), 1, 5);
        long basePrice = Math.max(0L, c.getLong(5));
        int taxBp = clamp(c.getInt(6), 0, 10000);
        long priceWithTax = Math.max(0L, c.getLong(7));
        int requested = Math.max(1, c.getInt(8));
        int received = clamp(c.getInt(9), 0, requested);
        long createdAt = Math.max(0L, c.getLong(10));
        String status = text(c.getString(11));
        String source = text(c.getString(12));
        long feePaid = Math.max(0L, c.getLong(13));
        long feeLost = clampLong(c.getLong(14), 0L, feePaid);
        long closedAt = Math.max(0L, c.getLong(15));
        return new Order(
                c.getLong(0),   // _id
                market,
                itemId,
                text(c.getString(3)), // item_name (si falta, Order usa el id)
                quality,
                basePrice,
                taxBp,
                priceWithTax,
                requested,
                received,
                createdAt)
                .withLifecycle(
                        status == null || status.length() == 0
                                ? OrderCycle.STATUS_OPEN : status,
                        source == null || source.length() == 0
                                ? Operation.SOURCE_MANUAL : source,
                        feePaid,
                        feeLost,
                        closedAt);
    }

    /**
     * Reconstruye una existencia saneando la fila: misma razón que
     * {@link #readOrder(Cursor)} (cantidad negativa o calidad 0 no pueden
     * llegar al constructor de {@link Stock}).
     */
    private static Stock readStock(Cursor c) {
        String market = text(c.getString(1));
        String itemId = text(c.getString(2));
        if (market == null || itemId == null) {
            AppLog.log("DB", "existencia ilegible descartada (_id " + c.getLong(0) + ")");
            return null;
        }
        return new Stock(
                c.getLong(0),   // _id
                market,
                itemId,
                text(c.getString(3)), // item_name (si falta, Stock usa el id)
                clamp(c.getInt(4), 1, 5),        // quality
                Math.max(0, c.getInt(5)),        // quantity
                Math.max(0L, c.getLong(6)),      // base_price
                Math.max(0L, c.getLong(7)),      // price_with_tax
                c.getInt(8) != 0);               // order_sale
    }

    /**
     * Reconstruye una venta saneando la fila. El beneficio guardado no se
     * recalcula (puede ser negativo y es el importe real de la operación).
     */
    private static Sale readSale(Cursor c) {
        String itemId = text(c.getString(1));
        if (itemId == null) {
            AppLog.log("DB", "venta ilegible descartada (_id " + c.getLong(0) + ")");
            return null;
        }
        return new Sale(
                c.getLong(0),   // _id
                itemId,
                text(c.getString(2)), // item_name (si falta, Sale usa el id)
                clamp(c.getInt(3), 1, 5),   // quality
                Math.max(1, c.getInt(4)),   // quantity (una venta es de 1 o más)
                Math.max(0L, c.getLong(5)), // sale_price
                c.getLong(6),               // net_profit (puede ser negativo)
                Math.max(0L, c.getLong(7)));// at
    }

    /** Texto recortado, o {@code null} si es nulo o queda vacío. */
    private static String text(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() == 0 ? null : trimmed;
    }

    /** Recorta un entero al rango [{@code min}, {@code max}]. */
    private static int clamp(int value, int min, int max) {
        if (value < min) {
            return min;
        }
        return value > max ? max : value;
    }

    /** Recorta un importe al rango [{@code min}, {@code max}]. */
    private static long clampLong(long value, long min, long max) {
        if (value < min) {
            return min;
        }
        return value > max ? max : value;
    }

    /**
     * Escapa los comodines de SQL LIKE para que la búsqueda sea literal.
     *
     * <p>Mismo criterio que {@code ItemRepository#escapeLike}: sin esto,
     * buscar {@code "50%"} devolvía todos los trades.</p>
     */
    private static String escapeLike(String raw) {
        StringBuilder sb = new StringBuilder(raw.length() + 8);
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch == '\\' || ch == '%' || ch == '_') {
                sb.append('\\');
            }
            sb.append(ch);
        }
        return sb.toString();
    }
}

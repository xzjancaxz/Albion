package com.dsh.albiontracker.data;

import com.dsh.albiontracker.AppLog;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.database.sqlite.SQLiteStatement;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;

/**
 * Esquema y apertura de la base de datos SQLite local.
 *
 * <p>Versión 3: el catálogo de objetos es el real de Albion
 * ({@code assets/items.txt}, 11.400 entradas) con categoría y subcategoría
 * reales del juego y marca de Mercado Negro; las tablas de negocio
 * referencian {@code item_id} + {@code quality} en lugar de nombres libres.</p>
 *
 * <p>Clase de paquete: solo {@link Repository} debe usarla. Cada instancia es
 * un {@link SQLiteOpenHelper}, por lo que cerrar y volver a abrir es seguro.</p>
 */
final class Db extends SQLiteOpenHelper {
    /** Nombre del fichero de base de datos. */
    static final String FILE_NAME = "albion_trading.db";

    /**
     * Nombre del fichero para esta instancia.
     *
     * <p>El fichero de las autopruebas es <b>por instancia</b>: antes era una
     * estática global (`useFileForTests`) y durante la autoprueba cualquier
     * `Repository` que se abriera en la app apuntaba al fichero de pruebas, que
     * además se borra al terminar.</p>
     *
     * <p>El sufijo del servidor también es <b>por instancia</b>: era un static
     * global que reescribía cada {@code new Repository()} y una conexión
     * antigua (captura, auto-sync) podía acabar abriendo la base del servidor
     * nuevo.</p>
     */
    static String fileName(String file) {
        return fileName(file, null);
    }

    /** Nombre del fichero para un servidor ("west", "east", "europe"). */
    static String fileName(String file, String server) {
        if (file != null && file.length() > 0) {
            return file;
        }
        String suffix;
        if ("east".equals(server)) {
            suffix = "_east";
        } else if ("europe".equals(server)) {
            suffix = "_europe";
        } else {
            suffix = "";
        }
        return suffix.length() == 0 ? FILE_NAME : "albion_trading" + suffix + ".db";
    }

    /** Versión del esquema; subirla obliga a escribir la migración. */
    static final int VERSION = 22;

    /** Espera máxima cuando otra conexión tiene la base ocupada. */
    private static final int BUSY_TIMEOUT_MS = 3000;

    static final String T_ITEMS = "items";
    static final String T_ORDERS = "orders";
    static final String T_STOCK = "stock";
    static final String T_SALES = "sales";
    static final String T_PRICES = "prices";
    static final String T_PRICE_LOG = "price_log";
    static final String T_CAPTURE_SESSIONS = "capture_sessions";
    static final String T_CAPTURE_ITEMS = "capture_session_items";

    /** Asset con el catálogo real (una línea por objeto). */
    private static final String ASSET_ITEMS = "items.txt";

    /** Tablas de la versión 1 y el nombre con el que se conservan. */
    private static final String[] V1_TABLES = {
            "orders", "stock", "sales", "prices", "price_log", "catalog"};
    private static final String SQL_ITEMS =
            "CREATE TABLE IF NOT EXISTS items("
                    + "item_id TEXT PRIMARY KEY, "
                    + "name TEXT, "
                    + "category TEXT, "
                    + "subcategory TEXT, "
                    + "tier INTEGER, "
                    + "enchant INTEGER, "
                    + "black_market INTEGER, name_es TEXT, "
                    + "weight INTEGER DEFAULT 0, damage INTEGER DEFAULT 0, slot TEXT)";

    private static final String SQL_ORDERS =
            "CREATE TABLE IF NOT EXISTS orders("
                    + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                    + "market TEXT NOT NULL, "
                    + "item_id TEXT NOT NULL, "
                    + "item_name TEXT NOT NULL, "
                    + "quality INTEGER NOT NULL, "
                    + "base_price INTEGER NOT NULL, "
                    + "tax_bp INTEGER NOT NULL, "
                    + "price_with_tax INTEGER NOT NULL, "
                    + "requested INTEGER NOT NULL, "
                    + "received INTEGER NOT NULL, "
                    + "created_at INTEGER NOT NULL, "
                    // La 9.4.0 añade el ciclo de vida de la orden y su libro
                    // de cargos: estado (open/filled/cancelled), el
                    // identificador del juego, lo pagado y lo perdido en
                    // tasas, y las fechas de cierre y caducidad.
                    + "status TEXT NOT NULL DEFAULT 'open', "
                    + "game_id TEXT NOT NULL DEFAULT '', "
                    // La 9.4.0 distingue las órdenes creadas a mano de las que
                    // llegan por la captura: solo las manuales se deshacen
                    // desde Operaciones. Las filas anteriores valen 'manual'.
                    + "source TEXT NOT NULL DEFAULT 'manual', "
                    + "fee_paid INTEGER NOT NULL DEFAULT 0, "
                    + "fee_lost INTEGER NOT NULL DEFAULT 0, "
                    + "closed_at INTEGER NOT NULL DEFAULT 0, "
                    + "expires_at INTEGER NOT NULL DEFAULT 0)";

    private static final String SQL_STOCK =
            "CREATE TABLE IF NOT EXISTS stock("
                    + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                    + "market TEXT NOT NULL, "
                    + "item_id TEXT NOT NULL, "
                    + "item_name TEXT NOT NULL, "
                    + "quality INTEGER NOT NULL, "
                    + "quantity INTEGER NOT NULL, "
                    + "base_price INTEGER NOT NULL, "
                    + "price_with_tax INTEGER NOT NULL, "
                    + "order_sale INTEGER NOT NULL)";

    private static final String SQL_SALES =
            "CREATE TABLE IF NOT EXISTS sales("
                    + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                    + "item_id TEXT NOT NULL, "
                    + "item_name TEXT NOT NULL, "
                    + "quality INTEGER NOT NULL, "
                    + "quantity INTEGER NOT NULL, "
                    + "sale_price INTEGER NOT NULL, "
                    + "net_profit INTEGER NOT NULL, "
                    + "at INTEGER NOT NULL, "
                    // 9.4.0: la venta directa guarda la ciudad, la modalidad,
                    // el impuesto aplicado y su origen. Operaciones lee de aquí
                    // las ventas directas; `trades` queda para las compras y
                    // para lo que llega por la captura.
                    + "market TEXT NOT NULL DEFAULT '', "
                    + "kind TEXT NOT NULL DEFAULT '', "
                    + "tax_bp INTEGER NOT NULL DEFAULT -1, "
                    + "source TEXT NOT NULL DEFAULT 'manual')";

    private static final String SQL_PRICES =
            "CREATE TABLE IF NOT EXISTS prices("
                    + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                    + "city TEXT NOT NULL, "
                    + "item_id TEXT NOT NULL, "
                    + "quality INTEGER NOT NULL, "
                    + "price INTEGER NOT NULL, "
                    + "updated_at INTEGER NOT NULL DEFAULT 0, "
                    + "UNIQUE(city,item_id,quality))";

    /**
     * Histórico de cambios de precio.
     *
     * <p>{@code run_id} es la tanda: todas las filas que escribe una misma
     * sincronización de precios llevan el mismo valor, y así la pestaña Captura
     * las agrupa en una sola tarjeta. Las filas anteriores al esquema 21 valen
     * {@code 0} y la pantalla las agrupa por minuto como respaldo.</p>
     */
    private static final String SQL_PRICE_LOG =
            "CREATE TABLE IF NOT EXISTS price_log("
                    + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                    + "city TEXT NOT NULL, "
                    + "item_id TEXT NOT NULL, "
                    + "item_name TEXT NOT NULL, "
                    + "quality INTEGER NOT NULL, "
                    + "old_price INTEGER NOT NULL, "
                    + "new_price INTEGER NOT NULL, "
                    + "at INTEGER NOT NULL, "
                    + "run_id INTEGER NOT NULL DEFAULT 0)";

    /** Las tandas se leen agrupadas: sin este índice, cada pintado recorre la tabla. */
    private static final String SQL_INDEX_PRICE_LOG_RUN =
            "CREATE INDEX IF NOT EXISTS idx_price_log_run ON price_log(run_id)";

    /**
     * Resumen de una sesión de captura.
     *
     * <p>{@code ended_at = 0} significa «en curso»: si el proceso muere sin
     * detener la captura, la fila se queda así y la pantalla la enseña como
     * abierta hasta que arranca la sesión siguiente.</p>
     */
    private static final String SQL_CAPTURE_SESSIONS =
            "CREATE TABLE IF NOT EXISTS " + T_CAPTURE_SESSIONS + "("
                    + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                    + "started_at INTEGER NOT NULL, "
                    + "ended_at INTEGER NOT NULL DEFAULT 0, "
                    + "offers INTEGER NOT NULL DEFAULT 0, "
                    + "items INTEGER NOT NULL DEFAULT 0, "
                    + "cities INTEGER NOT NULL DEFAULT 0, "
                    + "trades INTEGER NOT NULL DEFAULT 0)";

    /**
     * Detalle de una sesión agregado por objeto + ciudad.
     *
     * <p>Una fila por combinación, no una por oferta: el mercado manda cientos
     * de ofertas del mismo objeto y guardarlas sueltas multiplicaba el tamaño
     * de la base sin añadir información. {@code last_price} es el último precio
     * visto, que es el que interesa para saber cómo acabó el mercado.</p>
     */
    private static final String SQL_CAPTURE_ITEMS =
            "CREATE TABLE IF NOT EXISTS " + T_CAPTURE_ITEMS + "("
                    + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                    + "session_id INTEGER NOT NULL, "
                    + "item_id TEXT NOT NULL, "
                    + "item_name TEXT NOT NULL, "
                    + "city TEXT NOT NULL, "
                    + "offers INTEGER NOT NULL DEFAULT 0, "
                    + "min_price INTEGER NOT NULL DEFAULT 0, "
                    + "max_price INTEGER NOT NULL DEFAULT 0, "
                    + "last_price INTEGER NOT NULL DEFAULT 0)";

    private static final String SQL_INDEX_CAPTURE_ITEMS =
            "CREATE INDEX IF NOT EXISTS by_session ON " + T_CAPTURE_ITEMS + "(session_id)";

    private static final String SQL_INDEX_ORDERS =
            "CREATE INDEX IF NOT EXISTS idx_orders_market ON orders(market)";

    private static final String SQL_INDEX_STOCK =
            "CREATE INDEX IF NOT EXISTS idx_stock_market ON stock(market)";

    private static final String SQL_INDEX_PRICES =
            "CREATE INDEX IF NOT EXISTS idx_prices_lookup ON prices(city,item_id,quality)";

    /** Ventas, histórico y trades se ordenan y filtran por la fecha. */
    private static final String[] SQL_INDEX_TIME = {
            "CREATE INDEX IF NOT EXISTS idx_sales_at ON sales(at)",
            "CREATE INDEX IF NOT EXISTS idx_price_log_at ON price_log(at)",
            "CREATE INDEX IF NOT EXISTS idx_trades_at ON trades(at)"
    };

    /**
     * Clave de negocio de los trades capturados: sin este índice UNIQUE, el
     * CONFLICT_IGNORE de {@code addCapturedTrade} no ignora nada y abrir dos
     * veces la misma carta registra la operación dos veces.
     *
     * <p>Va aparte de {@link #SQL_INDEX_TIME} a propósito: aquel bloque lo
     * ejecuta la migración <18>, que puede llegar antes de que la columna
     * {@code dedupe} exista. Se crea en la migración <21>, cuando la columna
     * ya está asegurada. La sentencia es {@code IF NOT EXISTS}, así que se
     * puede ejecutar también en bases que ya lo tuvieran.</p>
     */
    private static final String SQL_INDEX_TRADES_DEDUPE =
            "CREATE UNIQUE INDEX IF NOT EXISTS idx_trades_dedupe ON trades(dedupe)";

    /** DDL de la tabla legada {@code trades} (shell de cliente/datos). */
    private static final String SQL_TRADES =
            "CREATE TABLE IF NOT EXISTS trades("
                    + "_id INTEGER PRIMARY KEY AUTOINCREMENT,"
                    + " item_id TEXT,"
                    + " item_name TEXT NOT NULL,"
                    + " market TEXT NOT NULL,"
                    + " kind TEXT NOT NULL,"
                    + " price INTEGER NOT NULL,"
                    + " quantity INTEGER NOT NULL,"
                    + " at INTEGER NOT NULL,"
                    // Clave de la carta o de la operación que originó el trade:
                    // NULL en los que se dan de alta a mano y UNIQUE en los
                    // capturados, para que abrir dos veces la misma carta no
                    // registre la operación dos veces.
                    + " dedupe TEXT,"
                    // La 9.4.0 guarda la calidad también en los trades: la
                    // página Operaciones la pinta junto al objeto. Las filas
                    // anteriores al esquema 22 valen 0 y se muestran como q1.
                    + " quality INTEGER NOT NULL DEFAULT 0,"
                    // La 9.4.0 separa la operación del mercado en dos ejes:
                    // el modo (orden o directa) y el origen (manual o captura).
                    // Ambos van con valor por defecto para que las filas
                    // anteriores al esquema 22 sigan siendo válidas.
                    + " mode TEXT NOT NULL DEFAULT '',"
                    + " source TEXT NOT NULL DEFAULT 'manual')";

    /**
     * Órdenes de venta publicadas desde el Almacén.
     *
     * <p>Una orden vive desde que se publica hasta que se vende entera o se
     * cancela: {@code listed} es lo que se puso y {@code sold} lo que ya se ha
     * vendido, así que las ventas parciales solo suman aquí. {@code fee_paid}
     * acumula la tasa de publicación (y la de cada modificación) y
     * {@code fee_lost} lo que se perdió al cancelar. {@code game_id} es el
     * identificador de la orden en el juego cuando la captura la reconoce.</p>
     */
    private static final String SQL_SELL_ORDERS =
            "CREATE TABLE IF NOT EXISTS sell_orders("
                    + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                    + "market TEXT NOT NULL, "
                    + "item_id TEXT NOT NULL, "
                    + "item_name TEXT NOT NULL, "
                    + "quality INTEGER NOT NULL, "
                    + "listed INTEGER NOT NULL, "
                    + "sold INTEGER NOT NULL DEFAULT 0, "
                    + "base_price INTEGER NOT NULL, "
                    + "tax_bp INTEGER NOT NULL, "
                    + "fee_paid INTEGER NOT NULL DEFAULT 0, "
                    + "fee_lost INTEGER NOT NULL DEFAULT 0, "
                    + "cost_base_price INTEGER NOT NULL DEFAULT 0, "
                    + "cost_price_with_tax INTEGER NOT NULL DEFAULT 0, "
                    + "status TEXT NOT NULL DEFAULT 'open', "
                    + "game_id TEXT NOT NULL DEFAULT '', "
                    + "source TEXT NOT NULL DEFAULT 'manual', "
                    + "created_at INTEGER NOT NULL, "
                    + "closed_at INTEGER NOT NULL DEFAULT 0)";

    /**
     * Libro de cargos: cada tasa pagada o perdida, ligada a su operación.
     *
     * <p>{@code ref_type} dice de qué tabla es la fila ({@code sell_order},
     * {@code trade}), {@code ref_id} su identificador y {@code kind} el motivo
     * (publicación, modificación, cancelación). Sirve para responder «cuánto he
     * perdido en impuestos» sin recalcular nada.</p>
     */
    private static final String SQL_FEES =
            "CREATE TABLE IF NOT EXISTS fees("
                    + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                    + "ref_type TEXT NOT NULL, "
                    + "ref_id INTEGER NOT NULL, "
                    + "kind TEXT NOT NULL, "
                    + "amount INTEGER NOT NULL, "
                    + "order_value INTEGER NOT NULL, "
                    + "at INTEGER NOT NULL)";

    private static final String SQL_INDEX_SELL_ORDERS =
            "CREATE INDEX IF NOT EXISTS idx_sell_orders_market ON sell_orders(market)";

    private static final String SQL_INDEX_SELL_ORDERS_STATUS =
            "CREATE INDEX IF NOT EXISTS idx_sell_orders_status"
                    + " ON sell_orders(status, created_at)";

    private static final String SQL_INDEX_FEES_REF =
            "CREATE INDEX IF NOT EXISTS idx_fees_ref ON fees(ref_type, ref_id)";

    private static final String SQL_INSERT_ITEM =
            "INSERT OR IGNORE INTO items(item_id, name, category, subcategory, tier, enchant,"
                    + " black_market) VALUES(?, ?, ?, ?, ?, ?, ?)";

    private final Context context;

    /** @param context contexto de la aplicación (se guarda internamente) */
    Db(Context context) {
        this(context, null, null);
    }

    /** @param file fichero alternativo (autopruebas) o {@code null} para el de la app. */
    Db(Context context, String file) {
        this(context, file, null);
    }

    /**
     * @param file fichero alternativo (autopruebas) o {@code null} para el de la app
     * @param server servidor de datos de ESTA conexión; {@code null} usa la base original
     */
    Db(Context context, String file, String server) {
        super(context, fileName(file, server), null, VERSION);
        Context app = context.getApplicationContext();
        this.context = app != null ? app : context;
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL(SQL_ITEMS);
        db.execSQL(SQL_ORDERS);
        db.execSQL(SQL_STOCK);
        db.execSQL(SQL_SALES);
        db.execSQL(SQL_PRICES);
        db.execSQL(SQL_PRICE_LOG);
        db.execSQL(SQL_INDEX_PRICE_LOG_RUN);
        db.execSQL(SQL_CAPTURE_SESSIONS);
        db.execSQL(SQL_CAPTURE_ITEMS);
        db.execSQL(SQL_INDEX_CAPTURE_ITEMS);
        // Un índice de la versión 1 conserva su nombre al renombrar la tabla a
        // *_v1 y CREATE INDEX IF NOT EXISTS lo daría por creado: se libera el
        // nombre antes de crear los índices del esquema nuevo.
        db.execSQL("DROP INDEX IF EXISTS idx_orders_market");
        db.execSQL("DROP INDEX IF EXISTS idx_stock_market");
        db.execSQL("DROP INDEX IF EXISTS idx_prices_lookup");
        db.execSQL(SQL_INDEX_ORDERS);
        db.execSQL(SQL_INDEX_STOCK);
        db.execSQL(SQL_INDEX_PRICES);
        importItems(db);
        importSpanishNames(db);
        importStats(db);
        db.execSQL(SQL_TRADES);
        db.execSQL(SQL_SELL_ORDERS);
        db.execSQL(SQL_INDEX_SELL_ORDERS);
        db.execSQL(SQL_INDEX_SELL_ORDERS_STATUS);
        db.execSQL(SQL_FEES);
        db.execSQL(SQL_INDEX_FEES_REF);
        db.execSQL("CREATE TABLE IF NOT EXISTS alerts("
                + "_id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + " item_id TEXT NOT NULL, city TEXT NOT NULL, quality INTEGER NOT NULL,"
                + " direction TEXT NOT NULL, target INTEGER NOT NULL,"
                + " created_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE IF NOT EXISTS favorites(item_id TEXT NOT NULL,"
                + " market TEXT NOT NULL, quality INTEGER NOT NULL, added_at INTEGER NOT NULL,"
                + " PRIMARY KEY(item_id, market, quality))");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_favorites_added ON favorites(added_at)");
        // Última vez que se preguntó a AODP por (mercado, objeto), haya
        // precio o no. Sin esto, un objeto del que AODP no devuelve precio
        // seguía contando como obsoleto para siempre y cada sincronización
        // lo volvía a pedir entero (Sincronización de precios).
        db.execSQL("CREATE TABLE IF NOT EXISTS price_checks("
                + "city TEXT NOT NULL, item_id TEXT NOT NULL,"
                + " checked_at INTEGER NOT NULL, PRIMARY KEY(city, item_id))");
        db.execSQL("CREATE TABLE IF NOT EXISTS quality_items(item_id TEXT PRIMARY KEY)");
        importQuality(db);
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_items_category ON items(category, subcategory)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_items_tier_enchant ON items(tier, enchant)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_prices_item ON prices(item_id, quality)");
        // Los índices por fecha y la clave UNIQUE de los trades los creaba solo
        // onUpgrade: una instalación NUEVA se quedaba sin ellos (el UNIQUE no
        // existía y las cartas se podían registrar dos veces).
        for (int i = 0; i < SQL_INDEX_TIME.length; i++) {
            db.execSQL(SQL_INDEX_TIME[i]);
        }
        db.execSQL(SQL_INDEX_TRADES_DEDUPE);
    }

    /**
     * Reintenta sembrar el catálogo en cada apertura: si un arranque anterior
     * no pudo leer el asset, la tabla se queda vacía para siempre sin esto.
     * {@code importItems}, {@code importQuality} e {@code importStats} salen de
     * inmediato cuando ya hay datos (el de estadísticas porque {@link #hasStats}
     * lo comprueba antes: releer {@code stats.txt} en cada apertura costaría
     * miles de UPDATE sin necesidad).
     */
    @Override
    public void onOpen(SQLiteDatabase db) {
        super.onOpen(db);
        importItems(db);
        // Si un arranque anterior no pudo leer quality.txt, la tabla quedó
        // vacía y nadie la volvía a sembrar: QualityFlags no se cargaba y
        // ningún objeto admitía calidades. Se reintenta en cada apertura.
        if (!tableExists(db, "quality_items")) {
            db.execSQL("CREATE TABLE IF NOT EXISTS quality_items(item_id TEXT PRIMARY KEY)");
        }
        importQuality(db);
        // Lo mismo con peso, daño y tipo de equipo (B-05): importStats solo se
        // llamaba desde onCreate/onUpgrade, así que un fallo al crear la base
        // dejaba esos campos a 0 para siempre aunque el asset estuviera bien.
        if (!hasStats(db)) {
            importStats(db);
        }
        // Acelera el arbol y las listas por categoria (bases creadas antes).
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_items_category ON items(category, subcategory)");
        // Última vez que se preguntó a AODP por (mercado, objeto), haya
        // precio o no. Sin esto, un objeto del que AODP no devuelve precio
        // seguía contando como obsoleto para siempre y cada sincronización
        // lo volvía a pedir entero (Sincronización de precios).
        db.execSQL("CREATE TABLE IF NOT EXISTS price_checks("
                + "city TEXT NOT NULL, item_id TEXT NOT NULL,"
                + " checked_at INTEGER NOT NULL, PRIMARY KEY(city, item_id))");
        // Una base que ya estaba en la versión 22 antes de completar el
        // esquema de Operaciones no pasa por onUpgrade (misma versión): se
        // aseguran aquí las dos columnas que faltaban. Es idempotente.
        ensureOperationsColumns(db);
    }

    /**
     * Asegura las columnas que la página Operaciones necesita en bases que ya
     * estaban en la versión 22 sin ellas.
     *
     * <p>Los tramos de {@link #onUpgrade} solo se ejecutan al subir de versión;
     * una compilación intermedia de la 9.4.0 pudo crear la 22 sin
     * {@code trades.quality} ni {@code orders.source}. Sin esto, la consulta
     * del historial fallaría en esas bases. En una base normal las columnas ya
     * existen y no se toca nada.</p>
     */
    private void ensureOperationsColumns(SQLiteDatabase db) {
        if (tableExists(db, "trades") && !columnExists(db, "trades", "quality")) {
            db.execSQL("ALTER TABLE trades ADD COLUMN quality INTEGER NOT NULL DEFAULT 0");
        }
        if (tableExists(db, "sales")) {
            if (!columnExists(db, "sales", "market")) {
                db.execSQL("ALTER TABLE sales ADD COLUMN market TEXT NOT NULL DEFAULT ''");
            }
            if (!columnExists(db, "sales", "kind")) {
                db.execSQL("ALTER TABLE sales ADD COLUMN kind TEXT NOT NULL DEFAULT ''");
            }
            if (!columnExists(db, "sales", "tax_bp")) {
                db.execSQL("ALTER TABLE sales ADD COLUMN tax_bp INTEGER NOT NULL DEFAULT -1");
            }
            if (!columnExists(db, "sales", "source")) {
                db.execSQL("ALTER TABLE sales ADD COLUMN source TEXT NOT NULL DEFAULT 'manual'");
            }
        }
        if (tableExists(db, "orders")) {
            if (!columnExists(db, "orders", "source")) {
                db.execSQL("ALTER TABLE orders ADD COLUMN source TEXT NOT NULL DEFAULT 'manual'");
            }
            if (!columnExists(db, "orders", "status")) {
                db.execSQL("ALTER TABLE orders ADD COLUMN status TEXT NOT NULL DEFAULT 'open'");
            }
            if (!columnExists(db, "orders", "game_id")) {
                db.execSQL("ALTER TABLE orders ADD COLUMN game_id TEXT NOT NULL DEFAULT ''");
            }
            if (!columnExists(db, "orders", "fee_paid")) {
                db.execSQL("ALTER TABLE orders ADD COLUMN fee_paid INTEGER NOT NULL DEFAULT 0");
            }
            if (!columnExists(db, "orders", "fee_lost")) {
                db.execSQL("ALTER TABLE orders ADD COLUMN fee_lost INTEGER NOT NULL DEFAULT 0");
            }
            if (!columnExists(db, "orders", "closed_at")) {
                db.execSQL("ALTER TABLE orders ADD COLUMN closed_at INTEGER NOT NULL DEFAULT 0");
            }
            if (!columnExists(db, "orders", "expires_at")) {
                db.execSQL("ALTER TABLE orders ADD COLUMN expires_at INTEGER NOT NULL DEFAULT 0");
            }
        }
    }

    /**
     * True si alguna fila del catálogo tiene ya estadísticas.
     *
     * <p>Sirve para no reimportar {@code stats.txt} en cada apertura y, a la
     * vez, para reintentarlo cuando faltan: {@link #importStats} escribe todo
     * en una sola transacción, así que o quedan todas las filas con datos o
     * todas se quedan a 0. Ante un error de consulta se responde {@code true}
     * (no reimportar) para no romper la apertura de la base.</p>
     */
    private static boolean hasStats(SQLiteDatabase db) {
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT 1 FROM items WHERE weight <> 0 OR damage <> 0"
                    + " OR (slot IS NOT NULL AND slot <> '') LIMIT 1", null);
            return c.moveToFirst();
        } catch (RuntimeException error) {
            AppLog.failure("Db", "Db#hasStats", error);
            return true;
        } finally {
            closeQuietly(c);
        }
    }

    /**
     * Migración 1 → 2 y 2 → 3.
     *
     * <p>1 → 2: el esquema cambia por completo (nombres libres → catálogo
     * real), así que las tablas viejas se conservan renombradas como
     * {@code *_v1} y se crea el esquema nuevo con {@link #onCreate(SQLiteDatabase)}.
     * Se renombra cada tabla por separado y con tolerancia a fallos: una tabla
     * ausente no debe impedir la migración ni destruir datos.</p>
     *
     * <p>Las {@code *_v1} no se convierten ni se borran: el esquema v1 se
     * perdió al reiniciar el historial del repositorio, así que mapear sus
     * columnas sería adivinar. Como la app actual no las lee, Ajustes → Copia
     * de seguridad ofrece «Exportar datos de la versión 1», que vuelca todas
     * las columnas de esas tablas a JSON sin tocar la base (ver
     * {@code Repository#exportLegacyV1Json()}).</p>
     *
     * <p>2 → 3: solo cambia el catálogo (más columnas). {@code items} es de
     * solo lectura y se regenera desde el asset, por lo que se descarta y se
     * vuelve a importar; los datos de negocio (órdenes, almacén, ventas,
     * precios e histórico) no se tocan.</p>
     */
    @Override
    public void onConfigure(SQLiteDatabase db) {
        super.onConfigure(db);
        // Varias páginas escriben a la vez: si la base está ocupada se espera
        // un poco en vez de fallar con "database is locked".
        //
        // Se lee con rawQuery porque este PRAGMA devuelve una fila (el valor
        // nuevo) y execSQL la rechaza con "Queries can be performed using
        // SQLiteDatabase query or rawQuery methods only". Pero rawQuery es
        // perezoso: la sentencia no se ejecuta hasta pedir la primera fila, así
        // que sin moveToFirst() el PRAGMA nunca llegaba a aplicarse (antes se
        // creaba el cursor y se cerraba). moveToFirst() ejecuta el PRAGMA en
        // esta misma conexión, que es la que abre el helper.
        Cursor cursor = null;
        try {
            cursor = db.rawQuery("PRAGMA busy_timeout = " + BUSY_TIMEOUT_MS, null);
            if (cursor.moveToFirst()) {
                int applied = cursor.getInt(0);
                if (applied != BUSY_TIMEOUT_MS) {
                    AppLog.log("BD", "busy_timeout no aplicado: " + applied + " ms");
                }
            }
        } catch (RuntimeException error) {
            AppLog.failure("Db", "Db#onConfigure", error);
            // sin espera si el proveedor no lo permite
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            for (int i = 0; i < V1_TABLES.length; i++) {
                renameToV1(db, V1_TABLES[i]);
            }
            // onCreate crea el esquema actual e importa el catalogo.
            onCreate(db);
            return;
        }
        if (oldVersion < 6) {
            // Catalogo sin objetos no comerciables: se reimporta entero.
            db.execSQL("DROP TABLE IF EXISTS " + T_ITEMS);
            db.execSQL(SQL_ITEMS);
            importItems(db);
            importSpanishNames(db);
        }
        if (oldVersion < 7 && tableExists(db, T_PRICES)
                && !columnExists(db, T_PRICES, "updated_at")) {
            // Fecha de la ultima escritura de cada precio; las filas viejas
            // quedan con 0 ("sin datos" en el dialogo). La columna se comprueba
            // antes de añadirla: tras un downgrade y una vuelta a esta versión
            // la base ya la trae y el ALTER duplicado rompía el arranque.
            db.execSQL("ALTER TABLE " + T_PRICES
                    + " ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0");
        }
        if (oldVersion < 8) {
            // Nombres en espanol anadidos o corregidos: se reaplican.
            importSpanishNames(db);
        }
        if (oldVersion < 9) {
            // Fuera las skins: no se comercian en el mercado.
            db.execSQL("DELETE FROM items WHERE substr(item_id, 1, 5) = 'SKIN_'");
        }
        if (oldVersion < 10) {
            // Peso, daño y tipo de equipo desde el volcado del juego.
            if (!columnExists(db, T_ITEMS, "weight")) {
                db.execSQL("ALTER TABLE " + T_ITEMS + " ADD COLUMN weight INTEGER DEFAULT 0");
            }
            if (!columnExists(db, T_ITEMS, "damage")) {
                db.execSQL("ALTER TABLE " + T_ITEMS + " ADD COLUMN damage INTEGER DEFAULT 0");
            }
            if (!columnExists(db, T_ITEMS, "slot")) {
                db.execSQL("ALTER TABLE " + T_ITEMS + " ADD COLUMN slot TEXT");
            }
            importStats(db);
        }
        if (oldVersion < 11) {
            // Catalogo regenerado desde los volcados del juego: entran las
            // materias primas y los recursos (troncos, minerales, fibras,
            // pieles, piedra...) y sus variantes encantadas. La tabla es de
            // solo lectura, asi que se descarta y se vuelve a importar; los
            // datos de negocio no se tocan.
            db.execSQL("DROP TABLE IF EXISTS " + T_ITEMS);
            db.execSQL(SQL_ITEMS);
            importItems(db);
            importSpanishNames(db);
            importStats(db);
        }
        if (oldVersion < 12) {
            db.execSQL("CREATE TABLE IF NOT EXISTS quality_items(item_id TEXT PRIMARY KEY)");
            importQuality(db);
        }
        if (oldVersion < 13) {
            db.execSQL("CREATE TABLE IF NOT EXISTS favorites(item_id TEXT NOT NULL,"
                    + " market TEXT NOT NULL, quality INTEGER NOT NULL, added_at INTEGER NOT NULL,"
                    + " PRIMARY KEY(item_id, market, quality))");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_favorites_added ON favorites(added_at)");
        }
        if (oldVersion < 14) {
            db.execSQL("CREATE TABLE IF NOT EXISTS alerts("
                + "_id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + " item_id TEXT NOT NULL, city TEXT NOT NULL, quality INTEGER NOT NULL,"
                + " direction TEXT NOT NULL, target INTEGER NOT NULL,"
                + " created_at INTEGER NOT NULL)");
        }
        if (oldVersion < 15) {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_prices_item"
                    + " ON prices(item_id, quality)");
        }
        if (oldVersion < 16) {
            db.execSQL(SQL_TRADES);
        }
        if (oldVersion < 17) {
            // Indices de las instalaciones creadas antes: aceleran findVariant
            // (buscador del selector) y los favoritos.
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_items_tier_enchant"
                    + " ON items(tier, enchant)");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_favorites_added ON favorites(added_at)");
        }
        if (oldVersion < 18) {
            // Las listas de ventas, el histórico y los trades ordenan por fecha:
            // sin este índice cada consulta recorre la tabla entera.
            for (int i = 0; i < SQL_INDEX_TIME.length; i++) {
                db.execSQL(SQL_INDEX_TIME[i]);
            }
        }
        if (oldVersion < 20) {
            // Pestaña Captura: resumen de cada sesión de captura y su detalle
            // agregado por objeto + ciudad. Solo se añaden tablas: ni una fila
            // de las tablas existentes se toca.
            db.execSQL(SQL_CAPTURE_SESSIONS);
            db.execSQL(SQL_CAPTURE_ITEMS);
            db.execSQL(SQL_INDEX_CAPTURE_ITEMS);
        }
        if (oldVersion < 21) {
            // La pestaña Captura agrupa los precios por tanda, no uno a uno.
            // Solo se añade la columna: las filas que ya había se quedan con
            // run_id = 0 y la pantalla las agrupa por minuto, así que no se
            // reescribe ni una fila del histórico del usuario.
            if (tableExists(db, T_PRICE_LOG)
                    && !columnExists(db, T_PRICE_LOG, "run_id")) {
                db.execSQL("ALTER TABLE " + T_PRICE_LOG
                        + " ADD COLUMN run_id INTEGER NOT NULL DEFAULT 0");
            }
            db.execSQL(SQL_INDEX_PRICE_LOG_RUN);
            // Clave UNIQUE de los trades capturados. Antes vivía solo en el
            // tramo <19: una base creada en la versión 19 o 20 (que ya no
            // ejecuta ese tramo) nunca recibía el índice y las cartas se
            // podían registrar dos veces. Ahora se asegura aquí, de forma
            // idempotente: columna si falta, deduplicación previa (las filas
            // repetidas que ya hubiera no pueden quedar bajo el UNIQUE) y
            // CREATE UNIQUE INDEX IF NOT EXISTS.
            if (tableExists(db, "trades")) {
                if (!columnExists(db, "trades", "dedupe")) {
                    db.execSQL("ALTER TABLE trades ADD COLUMN dedupe TEXT");
                }
                db.execSQL("DELETE FROM trades WHERE dedupe IS NOT NULL"
                        + " AND _id NOT IN (SELECT MIN(_id) FROM trades"
                        + " WHERE dedupe IS NOT NULL GROUP BY dedupe)");
                db.execSQL(SQL_INDEX_TRADES_DEDUPE);
            }
        }
        if (oldVersion < 22) {
            // 9.4.0: Operaciones. Las órdenes de venta y el libro de cargos
            // nacen vacíos; los trades anteriores se quedan con modo vacío y
            // origen manual, que es exactamente lo que eran.
            db.execSQL(SQL_SELL_ORDERS);
            db.execSQL(SQL_INDEX_SELL_ORDERS);
            db.execSQL(SQL_INDEX_SELL_ORDERS_STATUS);
            db.execSQL(SQL_FEES);
            db.execSQL(SQL_INDEX_FEES_REF);
            if (tableExists(db, "trades")) {
                if (!columnExists(db, "trades", "quality")) {
                    db.execSQL("ALTER TABLE trades"
                            + " ADD COLUMN quality INTEGER NOT NULL DEFAULT 0");
                }
                if (!columnExists(db, "trades", "mode")) {
                    db.execSQL("ALTER TABLE trades"
                            + " ADD COLUMN mode TEXT NOT NULL DEFAULT ''");
                }
                if (!columnExists(db, "trades", "source")) {
                    db.execSQL("ALTER TABLE trades"
                            + " ADD COLUMN source TEXT NOT NULL DEFAULT 'manual'");
                }
            }
            if (tableExists(db, "orders")
                    && !columnExists(db, "orders", "source")) {
                db.execSQL("ALTER TABLE orders"
                        + " ADD COLUMN source TEXT NOT NULL DEFAULT 'manual'");
            }
            // Las columnas que falten de las dos tablas implicadas (una base
            // intermedia pudo crear la 22 a medias): mismo código idempotente
            // que se ejecuta en cada apertura.
            ensureOperationsColumns(db);
        }
    }

    /**
     * Política de downgrade.
     *
     * <p>La app distribuye APKs sueltos en {@code dist/}, así que es posible
     * instalar una versión anterior sobre una base más nueva. Sin este método,
     * {@link SQLiteOpenHelper} lanza {@code SQLiteException} («Can't downgrade
     * database from version 21 to N») en <b>cada</b> apertura y la app queda
     * inservible hasta borrar los datos.</p>
     *
     * <p>Se conservan todas las tablas de negocio (órdenes, almacén, ventas,
     * precios, histórico, trades, capturas, favoritos y avisos) porque son
     * datos del usuario. Solo se regenera el catálogo ({@code items}, de solo
     * lectura y derivado de los assets) con el esquema actual: las versiones
     * anteriores conocen un subconjunto de las tablas y columnas de esta, así
     * que lo que sobra no les estorba.</p>
     */
    @Override
    public void onDowngrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        AppLog.log("BD", "downgrade " + oldVersion + " -> " + newVersion
                + ": se conservan los datos de usuario y se regenera el catálogo");
        db.execSQL("DROP TABLE IF EXISTS " + T_ITEMS);
        db.execSQL(SQL_ITEMS);
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_items_category ON items(category, subcategory)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_items_tier_enchant ON items(tier, enchant)");
        importItems(db);
        importSpanishNames(db);
        importStats(db);
    }

    /**
     * Renombra una tabla de la versión 1 a {@code <tabla>_v1}.
     *
     * <p>Si la tabla no existe no hay nada que conservar y la migración sigue.
     * Si existe y el renombrado falla, se relanza la excepción: tragarse el
     * error dejaba la tabla vieja con el nombre nuevo ocupado, {@code onCreate}
     * la daba por creada ({@code CREATE TABLE IF NOT EXISTS}) y la versión se
     * marcaba como migrada; el «se reintentará en el próximo arranque» era
     * falso. Al relanzar, SQLiteOpenHelper hace rollback y la versión no sube.</p>
     */
    private static void renameToV1(SQLiteDatabase db, String table) {
        if (!tableExists(db, table)) {
            return;
        }
        String target = table + "_v1";
        try {
            db.execSQL("ALTER TABLE " + table + " RENAME TO " + target);
        } catch (RuntimeException renameFailed) {
            // No se destruye nada (antes se hacía DROP TABLE) y se relanza para
            // que la migración no se dé por buena a medias.
            com.dsh.albiontracker.AppLog.log("BD",
                    "no se pudo renombrar " + table + ": " + renameFailed);
            throw renameFailed;
        }
    }

    /** True si la tabla existe en el esquema actual. */
    private static boolean tableExists(SQLiteDatabase db, String table) {
        Cursor c = null;
        try {
            c = db.rawQuery(
                    "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ? LIMIT 1",
                    new String[]{table});
            return c.moveToFirst();
        } finally {
            closeQuietly(c);
        }
    }

    /**
     * Carga {@code assets/items.txt} en la tabla {@code items} dentro de una
     * única transacción.
     *
     * <p>Formato por línea (7 campos separados por {@code |}):
     * {@code item_id|nombre|categoria|subcategoria|tier|enchant|blackmarket}.
     * Se toleran líneas vacías y líneas mal formadas (se saltan). Si la tabla
     * ya tiene filas no se importa nada; si el asset no se puede leer, la tabla
     * queda vacía y no se lanza ninguna excepción.</p>
     *
     * @return número de filas insertadas (0 si ya había catálogo o no se pudo leer)
     */
    private int importItems(SQLiteDatabase db) {
        if (countItems(db) > 0) {
            return 0;
        }
        InputStream in = null;
        BufferedReader reader = null;
        db.beginTransaction();
        try {
            in = context.getAssets().open(ASSET_ITEMS);
            reader = new BufferedReader(new InputStreamReader(in, "UTF-8"), 16384);
            SQLiteStatement statement = db.compileStatement(SQL_INSERT_ITEM);
            try {
                int inserted = 0;
                String line;
                String[] fields = new String[7];
                while ((line = reader.readLine()) != null) {
                    if (!splitLine(line, fields)) {
                        continue;
                    }
                    // Las skins no se comercian en el mercado: fuera del catálogo.
                    if (fields[0] != null && fields[0].startsWith("SKIN_")) {
                        continue;
                    }
                    int tier = parseNonNegativeInt(fields[4]);
                    int enchant = parseNonNegativeInt(fields[5]);
                    if (tier < 0 || enchant < 0) {
                        continue;
                    }
                    // black_market se guarda como entero 0/1; un valor raro cae a 0.
                    int blackMarket = parseNonNegativeInt(fields[6]) > 0 ? 1 : 0;
                    statement.bindString(1, fields[0]);
                    statement.bindString(2, fields[1]);
                    statement.bindString(3, fields[2]);
                    statement.bindString(4, fields[3]);
                    statement.bindLong(5, tier);
                    statement.bindLong(6, enchant);
                    statement.bindLong(7, blackMarket);
                    statement.executeInsert();
                    inserted++;
                }
                db.setTransactionSuccessful();
                return inserted;
            } finally {
                statement.close();
            }
        } catch (IOException unreadableAsset) {
            // Sin asset no hay catálogo: la app arranca con búsqueda vacía.
            return 0;
        } finally {
            closeQuietly(reader);
            closeQuietly(in);
            db.endTransaction();
        }
    }

    /**
     * Parte una línea del asset en sus siete campos.
     *
     * <p>Solo la subcategoría (campo 3) puede venir vacía; el resto son
     * obligatorios salvo {@code category}, que cae a {@code "Otros"}.</p>
     *
     * @return {@code false} si la línea está vacía o no tiene 7 campos
     */
    private static boolean splitLine(String line, String[] out) {
        if (line == null) {
            return false;
        }
        int length = line.length();
        int start = 0;
        int field = 0;
        for (int i = 0; i <= length; i++) {
            if (i == length || line.charAt(i) == '|') {
                if (field >= out.length) {
                    return false;
                }
                int end = i;
                while (start < end && Character.isWhitespace(line.charAt(start))) {
                    start++;
                }
                while (end > start && Character.isWhitespace(line.charAt(end - 1))) {
                    end--;
                }
                if (end == start && field != 3) {
                    return false;
                }
                out[field] = end == start ? "" : line.substring(start, end);
                field++;
                start = i + 1;
            }
        }
        if (field != out.length) {
            return false;
        }
        // item_id y nombre son obligatorios; category puede faltar.
        if (out[0].length() == 0 || out[1].length() == 0) {
            return false;
        }
        if (out[2].length() == 0) {
            out[2] = "Otros";
        }
        return true;
    }

    /** Entero no negativo; -1 si el texto no es un entero válido. */
    private static int parseNonNegativeInt(String text) {
        if (text == null || text.length() == 0) {
            return -1;
        }
        long value = 0L;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch < '0' || ch > '9') {
                return -1;
            }
            value = value * 10L + (ch - '0');
            if (value > Integer.MAX_VALUE) {
                return -1;
            }
        }
        return (int) value;
    }

    /* Rellena {@code name_es} desde {@code assets/names_es.txt}. */
    /** ¿Existe la columna en la tabla? */
    private boolean columnExists(SQLiteDatabase db, String table, String column) {
        Cursor cursor = null;
        try {
            cursor = db.rawQuery("PRAGMA table_info(" + table + ")", null);
            while (cursor.moveToNext()) {
                if (column.equalsIgnoreCase(cursor.getString(1))) {
                    return true;
                }
            }
        } catch (RuntimeException error) {
            AppLog.failure("Db", "Db#columnExists", error);
            return false;
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        return false;
    }

    /** Rellena la tabla de objetos con calidades desde {@code assets/quality.txt}. */
    private void importQuality(SQLiteDatabase db) {
        if (countQuality(db) > 0) {
            return; // ya sembrada: no hace falta releer el asset
        }
        java.io.InputStream in = null;
        java.io.BufferedReader reader = null;
        db.beginTransaction();
        try {
            in = context.getAssets().open("quality.txt");
            reader = new java.io.BufferedReader(new java.io.InputStreamReader(in, "UTF-8"), 8192);
            SQLiteStatement statement = db.compileStatement(
                    "INSERT OR IGNORE INTO quality_items(item_id) VALUES(?)");
            try {
                String line;
                while ((line = reader.readLine()) != null) {
                    String id = line.trim();
                    if (id.length() == 0) {
                        continue;
                    }
                    statement.bindString(1, id);
                    statement.executeInsert();
                }
                db.setTransactionSuccessful();
            } finally {
                statement.close();
            }
        } catch (java.io.IOException unreadable) {
            // Sin asset: se usa la regla por categoría.
        } finally {
            db.endTransaction();
            try {
                if (reader != null) {
                    reader.close();
                }
            } catch (java.io.IOException error) {
                AppLog.failure("Db", "Db#importQuality", error);
                // nada
            }
            try {
                if (in != null) {
                    in.close();
                }
            } catch (java.io.IOException error) {
                AppLog.failure("Db", "Db#importQuality", error);
                // nada
            }
        }
    }

    /** Rellena peso, daño y tipo desde {@code assets/stats.txt}. */
    private void importStats(SQLiteDatabase db) {
        InputStream in = null;
        BufferedReader reader = null;
        db.beginTransaction();
        try {
            in = context.getAssets().open("stats.txt");
            reader = new BufferedReader(new InputStreamReader(in, "UTF-8"), 16384);
            SQLiteStatement statement = db.compileStatement(
                    "UPDATE items SET weight = ?, damage = ?, slot = ?"
                            + " WHERE item_id = ?"
                            + " OR substr(item_id, 1, length(?)) = ?");
            try {
                String line;
                while ((line = reader.readLine()) != null) {
                    String[] parts = line.split("\\|", -1);
                    if (parts.length < 4 || parts[0].length() == 0) {
                        continue;
                    }
                    long weight = parseGrams(parts[1]);
                    long damage = parseLongOrZero(parts[2]);
                    statement.bindLong(1, weight);
                    statement.bindLong(2, damage);
                    statement.bindString(3, parts[3]);
                    statement.bindString(4, parts[0]);
                    // El id "base@encantamiento" se compara por prefijo exacto:
                    // antes un LIKE con "_" o "%" dentro del id casaba filas de
                    // otros objetos y pisaba peso/daño/slot.
                    String prefix = parts[0] + "@";
                    statement.bindString(5, prefix);
                    statement.bindString(6, prefix);
                    statement.executeUpdateDelete();
                }
                db.setTransactionSuccessful();
            } finally {
                statement.close();
            }
        } catch (java.io.IOException unreadable) {
            // Sin asset: los objetos quedan sin estadísticas.
        } finally {
            db.endTransaction();
            try {
                if (reader != null) {
                    reader.close();
                }
            } catch (java.io.IOException error) {
                AppLog.failure("Db", "Db#importStats", error);
                // nada que hacer
            }
            try {
                if (in != null) {
                    in.close();
                }
            } catch (java.io.IOException error) {
                AppLog.failure("Db", "Db#importStats", error);
                // nada que hacer
            }
        }
    }

    private static long parseGrams(String text) {
        try {
            return Math.round(Double.parseDouble(text) * 100d);
        } catch (NumberFormatException error) {
            return 0L;
        }
    }

    private static long parseLongOrZero(String text) {
        try {
            return Math.round(Double.parseDouble(text));
        } catch (NumberFormatException error) {
            return 0L;
        }
    }

    private void importSpanishNames(SQLiteDatabase db) {
        InputStream in = null;
        BufferedReader reader = null;
        db.beginTransaction();
        try {
            in = context.getAssets().open("names_es.txt");
            reader = new BufferedReader(new InputStreamReader(in, "UTF-8"), 16384);
            SQLiteStatement statement = db.compileStatement(
                    "UPDATE items SET name_es = ? WHERE item_id = ?");
            try {
                String line;
                while ((line = reader.readLine()) != null) {
                    int bar = line.indexOf('|');
                    if (bar <= 0 || bar >= line.length() - 1) {
                        continue;
                    }
                    statement.bindString(1, line.substring(bar + 1));
                    statement.bindString(2, line.substring(0, bar));
                    statement.executeUpdateDelete();
                }
                db.setTransactionSuccessful();
            } finally {
                statement.close();
            }
        } catch (IOException error) {
            AppLog.failure("Db", "Db#importSpanishNames", error);
            // sin nombres en español se usa el inglés
        } finally {
            closeQuietly(reader);
            closeQuietly(in);
            db.endTransaction();
        }
    }

    private static int countItems(SQLiteDatabase db) {
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT COUNT(*) FROM " + T_ITEMS, null);
            if (c.moveToFirst()) {
                return c.getInt(0);
            }
            return 0;
        } finally {
            closeQuietly(c);
        }
    }

    /** Filas sembradas en {@code quality_items}: 0 si el asset no se pudo leer. */
    private static int countQuality(SQLiteDatabase db) {
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT COUNT(*) FROM quality_items", null);
            if (c.moveToFirst()) {
                return c.getInt(0);
            }
            return 0;
        } finally {
            closeQuietly(c);
        }
    }

    private static void closeQuietly(Cursor c) {
        if (c != null) {
            c.close();
        }
    }

    private static void closeQuietly(InputStream in) {
        if (in != null) {
            try {
                in.close();
            } catch (IOException error) {
                AppLog.failure("Db", "Db#closeQuietly", error);
                // cerrar no debe romper la creación de la base
            }
        }
    }

    private static void closeQuietly(Closeable reader) {
        if (reader != null) {
            try {
                reader.close();
            } catch (IOException error) {
                AppLog.failure("Db", "Db#closeQuietly", error);
                // cerrar no debe romper la creación de la base
            }
        }
    }
}

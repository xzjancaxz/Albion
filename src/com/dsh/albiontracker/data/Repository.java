package com.dsh.albiontracker.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import com.dsh.albiontracker.AppLog;
import com.dsh.albiontracker.data.mail.MailTrades;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * Fachada de acceso a datos de Albion Tracker.
 *
 * <p>Única puerta de entrada a SQLite. Desde la división de la antigua clase
 * única (3.800 líneas), la implementación vive en repositorios enfocados del
 * mismo paquete —{@link ItemRepository}, {@link PriceRepository},
 * {@link TradeRepository}, {@link AlertRepository} y
 * {@link CaptureRepository}—; esta clase conserva <b>todas</b> las firmas
 * públicas y delega en ellos, así que la interfaz y las autopruebas no
 * cambian.</p>
 *
 * <p>La base de datos se abre de forma perezosa en el primer uso (el
 * constructor barato es seguro en el hilo principal) y {@link #close()} la
 * cierra para siempre: una instancia cerrada no se reabre en silencio (M-22).
 * El helper, el fichero y el cierre se quedan aquí para que siga habiendo un
 * único estado de conexión aunque el código se haya repartido.</p>
 *
 * <p>Los objetos se identifican por su clave real del catálogo
 * ({@link Item#id()}) más la calidad 1..5; {@code itemName} se guarda como
 * caché para pintar sin consultar el catálogo.</p>
 *
 * <p>Las excepciones de E/S y de SQLite se propagan: la UI decide cómo
 * mostrarlas. Los argumentos inválidos se rechazan con
 * {@link IllegalArgumentException}.</p>
 */
public final class Repository {

    // ------------------------------------------------------------------
    // Columnas y constantes compartidas por varias zonas.
    // Se quedan aquí porque las usan tanto la fachada (exportación JSON) como
    // más de un repositorio: moverlas duplicaría la proyección y el orden de
    // columnas, que es justo lo que no se puede tocar.
    // ------------------------------------------------------------------

    static final String[] ORDERS_COLS = {
            "_id", "market", "item_id", "item_name", "quality", "base_price", "tax_bp",
            "price_with_tax", "requested", "received", "created_at", "status", "source",
            "fee_paid", "fee_lost", "closed_at"};

    /**
     * Proyección de órdenes para la copia de seguridad: las mismas columnas
     * más {@code source} (esquema 22) y el ciclo de vida 9.4.0
     * ({@code status}, {@code game_id}, {@code fee_paid}, {@code fee_lost},
     * {@code closed_at}, {@code expires_at}), para que un respaldo conserve el
     * origen y el estado de cada orden.
     */
    static final String[] ORDERS_BACKUP_COLS = {
            "_id", "market", "item_id", "item_name", "quality", "base_price", "tax_bp",
            "price_with_tax", "requested", "received", "created_at", "source",
            "status", "game_id", "fee_paid", "fee_lost", "closed_at", "expires_at"};

    static final String[] STOCK_COLS = {
            "_id", "market", "item_id", "item_name", "quality", "quantity", "base_price",
            "price_with_tax", "order_sale"};

    static final String[] SALES_COLS = {
            "_id", "item_id", "item_name", "quality", "quantity", "sale_price",
            "net_profit", "at", "market", "kind", "tax_bp", "source"};

    /** Ciudad de referencia para la ganancia estimada. */
    private static final String ESTIMATE_CITY = "Caerleon";

    /**
     * Nombre del Mercado Negro tal y como se guarda en {@code prices.city} y en
     * las órdenes/almacén. No es una ciudad con mercado normal, pero comparte
     * el mismo espacio de nombres.
     */
    public static final String MARKET_BLACK = "Black Market";

    /** Versión del formato de exportación. */
    private static final int EXPORT_VERSION = 2;

    // ------------------------------------------------------------------
    // Estado
    // ------------------------------------------------------------------

    private final Context context;

    /** Fichero propio (autopruebas); {@code null} = el de la app. */
    private final String file;

    /**
     * Servidor de datos de ESTA instancia: fija su base en cuanto se conoce.
     *
     * <p>El sufijo del servidor era un static global que reescribía cada
     * {@code new Repository()}: cambiar de servidor durante la captura o el
     * auto-sync hacía que una instancia antigua abriera la base equivocada.
     * Ahora cada una lleva el suyo a {@link Db}.</p>
     *
     * <p>Se lee de forma perezosa ({@link #server()}): el constructor se
     * ejecuta en el hilo de interfaz de una docena de pantallas y
     * {@code Settings.server()} bloquea la primera carga de SharedPreferences.
     * La primera lectura ocurre en el primer {@link #db()}, que en el arranque
     * es el hilo de datos de {@link #prepare()}.</p>
     */
    private volatile String server;

    /** Helper perezoso; {@code null} hasta el primer uso o tras {@link #close()}. */
    private Db helper;

    /**
     * True cuando {@link #close()} ya se llamó.
     *
     * <p>Cerrar es definitivo (M-22): antes, una tarea ya encolada que llegaba
     * tarde volvía a abrir la conexión de una pantalla destruida y nadie la
     * cerraba nunca. Las pantallas que necesiten de nuevo la base crean otro
     * {@code Repository}; las tareas viejas fallan con
     * {@link IllegalStateException}, que {@code DataThread.run} ya captura.</p>
     */
    private volatile boolean closed;

    /**
     * Coordinación del {@link #prepare()} de arranque por fichero de base.
     *
     * <p>La primera apertura crea el esquema e importa los 11.400 objetos del
     * catálogo: es lo que puede tardar segundos. El arranque de la app lanza
     * {@link #prepare()} en un hilo de datos (Splash/Pager); mientras dura,
     * {@link #db()} espera aquí en vez de abrir otra conexión y repetir ese
     * trabajo en el hilo que consulta. El dueño de la preparación nunca se
     * espera a sí mismo y la espera tiene tope, así que no puede haber
     * bloqueo mutuo.</p>
     */
    private static final Object WARM_LOCK = new Object();

    /** Fichero cuya preparación está en curso → hilo que la ejecuta. */
    private static final java.util.Map<String, Thread> WARM_RUNNING =
            new java.util.HashMap<String, Thread>();

    /** Ficheros ya preparados en este proceso. */
    private static final java.util.Set<String> WARM_READY =
            new java.util.HashSet<String>();

    /** Tope de espera de una consulta de fondo mientras otro hilo prepara (ms). */
    private static final long WARM_WAIT_MS = 15000L;

    /**
     * Tope de espera en el hilo principal (ms). Es menor que el tiempo de ANR
     * por entrada (5 s): si la preparación aún no ha acabado, la pantalla sigue
     * y se conforma con lo que haya (las lecturas ya toleran el fallo y las
     * escrituras reintentan). En la práctica no se llega aquí: Splash deja la
     * base preparada antes de abrir el pager.
     */
    private static final long WARM_WAIT_MAIN_MS = 2500L;

    /** Pausa entre comprobaciones de la preparación en curso (ms). */
    private static final long WARM_POLL_MS = 50L;

    /**
     * True cuando ESTA instancia ya abrió su conexión: a partir de ahí no hace
     * falta mirar la preparación de otros hilos (evita el coste por consulta).
     */
    private volatile boolean warmSettled;

    /**
     * Lectores activos de la conexión. Los repositorios registran uno antes de
     * consultar y lo sueltan en su {@code finally}; {@link #close()} solo
     * cierra de verdad cuando no queda ninguno (ver {@link ReaderGate}).
     */
    private final ReaderGate<Db> readers = new ReaderGate<Db>();

    // Repositorios enfocados. Se crean en el inicializador del campo y son
    // `final`: la fachada no cambia de colaboradores en toda su vida. Pasar
    // `this` es seguro porque el constructor de cada uno solo guarda la
    // referencia: no toca la base ni lee campos de esta clase.
    private final ItemRepository items = new ItemRepository(this);
    private final PriceRepository prices = new PriceRepository(this);
    private final TradeRepository trades = new TradeRepository(this);
    private final AlertRepository alerts = new AlertRepository(this);
    private final CaptureRepository captures = new CaptureRepository(this);

    public Repository(Context context) {
        if (context == null) {
            throw new IllegalArgumentException("context == null");
        }
        Context app = context.getApplicationContext();
        this.context = app != null ? app : context;
        this.file = null;
        // El servidor se resuelve en el primer uso (ver #server()): cambiar de
        // servidor no borra nada, cada uno usa su fichero. Sin E/S aquí: el
        // constructor se llama desde onCreate/onCreateView de muchas pantallas.
    }

    /**
     * Repositorio sobre un fichero aparte, solo para las autopruebas: nunca
     * apunta a la base del usuario.
     */
    public Repository(Context context, String testFileName) {
        if (context == null) {
            throw new IllegalArgumentException("context == null");
        }
        Context app = context.getApplicationContext();
        this.context = app != null ? app : context;
        // El fichero se queda en ESTA instancia: ninguna otra parte de la app
        // cambia de base de datos mientras corre una autoprueba.
        this.file = (testFileName == null || testFileName.length() == 0)
                ? null : testFileName;
        // Con fichero propio el servidor no interviene: el nombre ya lo fija
        // el llamador (#server() devuelve null cuando hay fichero).
    }

    /**
     * Servidor de datos de esta instancia, leído la primera vez que se pide.
     *
     * <p>Sin fichero propio, el nombre de la base depende del servidor
     * configurado. Se memoriza para que un cambio de ajuste a mitad de sesión
     * no cambie la base de una instancia ya en uso.</p>
     */
    private String server() {
        if (file != null) {
            return null;
        }
        String current = server;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (server == null) {
                server = new Settings(this.context).server();
            }
            return server;
        }
    }

    // ------------------------------------------------------------------
    // Apertura / cierre
    // ------------------------------------------------------------------
    /**
     * Abre la base de datos si aún no estaba abierta.
     *
     * <p>Primero espera, si hace falta, a que termine el {@link #prepare()} que
     * otro hilo tenga en marcha para este mismo fichero (ver
     * {@link #awaitPrepare()}). Después abre bajo el monitor de la instancia.
     * Si el helper se cerró por otra vía se recrea, y si la conexión devuelta
     * ya no está abierta se vuelve a abrir. Lo que NO hace es reabrir una
     * instancia a la que ya se llamó {@link #close()}: eso devolvía la vida a
     * una conexión de una pantalla destruida que nadie volvía a cerrar
     * (M-22).</p>
     *
     * @throws IllegalStateException si esta instancia ya se cerró
     */
    private SQLiteDatabase db() {
        awaitPrepare();
        synchronized (this) {
            if (closed) {
                throw new IllegalStateException("Repository cerrado");
            }
            return openLocked();
        }
    }

    /** Apertura real; quien llama ya tiene el monitor de esta instancia. */
    private SQLiteDatabase openLocked() {
        boolean fresh = false;
        if (helper == null) {
            helper = new Db(context, file, server());
            enableWal(helper);
            fresh = true;
        }
        SQLiteDatabase database;
        try {
            database = helper.getWritableDatabase();
        } catch (IllegalStateException closedHelper) {
            // El helper quedó inservible (cerrado dos veces o liberado): se reabre.
            helper = new Db(context, file, server());
            enableWal(helper);
            database = helper.getWritableDatabase();
            fresh = true;
        }
        if (database == null || !database.isOpen()) {
            // Otro hilo lo cerró entre la apertura y la entrega: se reabre.
            helper = new Db(context, file, server());
            enableWal(helper);
            database = helper.getWritableDatabase();
            fresh = true;
        }
        if (fresh) {
            // Solo en una conexión recién abierta: si el proveedor no admite
            // WAL no se reintenta en cada consulta.
            ensureWal(database);
        }
        ensureQualityFlags(database);
        warmSettled = true;
        return database;
    }

    /**
     * Activa WAL en la conexión nueva.
     *
     * <p>Con el diario por defecto, el escritor bloquea a los lectores y una
     * transacción larga (la del sync de precios) deja a la UI esperando
     * {@code busy_timeout} hasta fallar. En WAL lectores y escritor conviven,
     * y el {@code busy_timeout} que fija {@code Db.onConfigure} solo se
     * necesita para dos escritores a la vez. Se pide al helper antes de
     * abrirlo; si el proveedor no lo admite, se sigue con el diario normal.</p>
     */
    private static void enableWal(Db helper) {
        try {
            helper.setWriteAheadLoggingEnabled(true);
        } catch (RuntimeException error) {
            AppLog.failure("Repository", "Repository#enableWal", error);
            // Sin WAL se sigue funcionando, como antes.
        }
    }

    /**
     * Segunda oportunidad para WAL: si el helper no lo aplicó al abrir (por
     * ejemplo, porque la base ya estaba abierta por otra conexión), se pide
     * aquí, fuera de cualquier transacción. En una base ya en WAL no hace nada.
     */
    private static void ensureWal(SQLiteDatabase database) {
        try {
            if (database != null && !database.isWriteAheadLoggingEnabled()) {
                database.enableWriteAheadLogging();
            }
        } catch (RuntimeException error) {
            AppLog.failure("Repository", "Repository#ensureWal", error);
            // Sin WAL se sigue funcionando; el busy_timeout hace de red.
        }
    }

    /**
     * Espera a que termine la preparación de arranque de este fichero.
     *
     * <p>Sin bucle infinito: si el hilo que prepara es el actual no se espera
     * (evita el bloqueo mutuo de {@link #prepare()}); en un hilo de fondo se
     * espera como máximo {@value #WARM_WAIT_MS} ms y en el principal
     * {@value #WARM_WAIT_MAIN_MS} ms (por debajo del tiempo de ANR). Se
     * comprueba sin tener el monitor de la instancia, de modo que el hilo que
     * prepara puede entrar a abrirla mientras este espera.</p>
     */
    private void awaitPrepare() {
        if (warmSettled) {
            return; // esta instancia ya abrió: no hay nada que esperar
        }
        String name = Db.fileName(file, server());
        boolean mainThread = android.os.Looper.myLooper()
                == android.os.Looper.getMainLooper();
        long limit = mainThread ? WARM_WAIT_MAIN_MS : WARM_WAIT_MS;
        long deadline = 0L;
        while (true) {
            Thread owner;
            synchronized (WARM_LOCK) {
                if (WARM_READY.contains(name)) {
                    return;
                }
                owner = WARM_RUNNING.get(name);
            }
            if (owner == null || owner == Thread.currentThread()) {
                return; // nadie prepara: abre quien llama
            }
            if (deadline == 0L) {
                deadline = System.currentTimeMillis() + limit;
            }
            long left = deadline - System.currentTimeMillis();
            if (left <= 0L) {
                AppLog.log("BD", "prepare() sigue en curso; se consulta sin esperar más");
                return;
            }
            try {
                Thread.sleep(left < WARM_POLL_MS ? left : WARM_POLL_MS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /**
     * Base de datos compartida con los repositorios enfocados.
     *
     * <p>Existe para que repartir el código no duplique la apertura: el
     * helper perezoso, el fichero de autopruebas y {@link #close()} siguen
     * viviendo solo en esta clase. Los repositorios piden la conexión por
     * aquí y nunca abren ni cierran una propia, de modo que abrir y cerrar la
     * base sigue teniendo un único punto de verdad.</p>
     *
     * <p>Tras {@link #close()} esta llamada lanza {@link IllegalStateException}:
     * la instancia cerrada no se reabre (M-22).</p>
     *
     * <p>No es {@code synchronized} a propósito: {@link #db()} puede esperar a
     * la preparación de otro hilo y no debe retener el monitor mientras
     * espera (el hilo que prepara lo necesita para abrir).</p>
     */
    SQLiteDatabase database() {
        return db();
    }

    /** Carga una vez la lista de objetos que admiten calidades. */
    private static void ensureQualityFlags(SQLiteDatabase database) {
        if (QualityFlags.isLoaded() || database == null) {
            return;
        }
        java.util.Set<String> ids = new java.util.HashSet<String>();
        Cursor cursor = null;
        try {
            cursor = database.rawQuery("SELECT item_id FROM quality_items", null);
            while (cursor.moveToNext()) {
                String id = cursor.getString(0);
                if (id != null) {
                    ids.add(id);
                }
            }
        } catch (RuntimeException error) {
            AppLog.failure("Repository", "Repository#ensureQualityFlags", error);
            return;
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        if (ids.isEmpty()) {
            // La tabla está vacía: importQuality no pudo sembrarla. NO se
            // instala el conjunto vacío: QualityFlags.isLoaded() quedaría true
            // para siempre y ningún objeto admitiría calidades. Se deja sin
            // cargar para reintentarlo en la próxima apertura (Db#onOpen
            // vuelve a sembrar quality_items).
            return;
        }
        QualityFlags.install(ids);
    }

    /**
     * Abre (y crea si hace falta) la base y deja importado el catálogo.
     *
     * <p>La llama la pantalla de arranque para que el trabajo pesado de la
     * primera vez —crear el esquema e importar los 11.400 objetos— ocurra
     * mientras se ve «Preparando datos…», y no mientras varias páginas
     * consultan a la vez. Mientras un hilo prepara, las consultas de los demás
     * esperan en {@link #awaitPrepare()} a que termine.</p>
     */
    public void prepare() {
        String name = Db.fileName(file, server());
        boolean owner = false;
        synchronized (WARM_LOCK) {
            if (!WARM_READY.contains(name) && !WARM_RUNNING.containsKey(name)) {
                WARM_RUNNING.put(name, Thread.currentThread());
                owner = true;
            }
        }
        try {
            db();
            // Orden del juego para el árbol (asset pequeño, una vez por
            // proceso): se deja cargado aquí, en el hilo de datos, para que el
            // primer pintado del árbol salga como en la tienda sin leer el
            // asset desde el hilo de interfaz.
            ShopOrder.warm(this.context);
            synchronized (WARM_LOCK) {
                WARM_READY.add(name);
            }
        } finally {
            if (owner) {
                synchronized (WARM_LOCK) {
                    if (WARM_RUNNING.get(name) == Thread.currentThread()) {
                        WARM_RUNNING.remove(name);
                    }
                }
            }
        }
    }

    /** Número de precios guardados (0 en una instalación nueva). */
    public int priceCount() {
        acquireReader();
        try {
            SQLiteDatabase database = db();
            android.database.Cursor cursor = null;
            try {
                cursor = database.rawQuery("SELECT COUNT(*) FROM prices", null);
                return cursor.moveToFirst() ? cursor.getInt(0) : 0;
            } catch (RuntimeException error) {
                return 0;
            } finally {
                if (cursor != null) {
                    cursor.close();
                }
            }
        } finally {
            releaseReader();
        }
    }

    /**
     * Registra un lector antes de pedir la conexión con {@link #database()}.
     *
     * <p>Lo llaman los repositorios enfocados al entrar en un método que toca
     * SQLite y lo sueltan con {@link #releaseReader()} en su {@code finally}.
     * Así {@link #close()} no cierra la conexión mientras otro hilo la está
     * usando.</p>
     */
    void acquireReader() {
        readers.acquire();
    }

    /**
     * Suelta la reserva del lector y, si era el último, cierra las conexiones
     * que {@link #close()} hubo de aplazar.
     */
    void releaseReader() {
        closeHelpers(readers.release());
    }

    /**
     * Cierra la base de datos. Idempotente, pero <b>no reabrible</b>: una vez
     * cerrada, esta instancia no vuelve a abrir la conexión (M-22).
     *
     * <p>Antes {@code db()} reabría en silencio una conexión para el
     * repositorio de una pantalla ya destruida, y esa conexión no la cerraba
     * nadie. Ahora las tareas que se quedaron encoladas fallan con
     * {@link IllegalStateException}, que {@code DataThread.run} captura; quien
     * necesite la base otra vez crea un {@code Repository} nuevo.</p>
     *
     * <p>Los lectores se coordinan con {@link ReaderGate}: si otro hilo está a
     * mitad de una consulta, el cierre se aplaza y lo ejecuta el
     * {@code releaseReader()} del último lector; la conexión antigua solo se
     * destruye cuando nadie la usa.</p>
     */
    public void close() {
        Db current;
        synchronized (this) {
            closed = true;
            current = helper;
            helper = null;
        }
        if (current == null) {
            return;
        }
        closeHelpers(readers.requestClose(current));
    }

    /** Cierra la lista de conexiones que devuelve la puerta de lectores. */
    private static void closeHelpers(List<Db> helpers) {
        for (int i = 0; i < helpers.size(); i++) {
            try {
                helpers.get(i).close();
            } catch (RuntimeException error) {
                AppLog.failure("Repository", "Repository#close", error);
                // Ya estaba cerrada (o el proveedor falló): no hay nada que hacer.
            }
        }
    }

    // ------------------------------------------------------------------
    // Tandas de precios y mantenimiento del histórico.
    // La implementación vive en {@link PriceRepository}; aquí solo queda la
    // firma pública de siempre.
    // ------------------------------------------------------------------

    /**
     * Abre una tanda de precios: todas las filas escritas con el id que
     * devuelve esto se agrupan juntas en la pestaña Captura.
     */
    public static synchronized long newPriceRunId() {
        return PriceRepository.newPriceRunId();
    }

    /** Recorta el diario ahora mismo (una vez por arranque). */
    public void trimLogNow() {
        prices.trimLogNow();
    }

    // ------------------------------------------------------------------
    // Catálogo de objetos (delegado a ItemRepository)
    // ------------------------------------------------------------------

    /** Variante de la misma línea (tier + encantamiento), o null. */
    public Item findVariant(String lineId, int tier, int enchant) {
        return items.findVariant(lineId, tier, enchant);
    }

    /**
     * Busca un objeto del catálogo por su clave exacta.
     *
     * @return el objeto, o {@code null} si no existe (o el id está vacío)
     */
    public Item item(String itemId) {
        return items.item(itemId);
    }

    /**
     * Busca objetos por nombre o por clave, ordenados alfabéticamente.
     *
     * <p>Una {@code query} vacía devuelve todos los objetos (acotados por
     * {@code limit}). La búsqueda es insensible a mayúsculas para texto ASCII y
     * trata {@code %} y {@code _} como literales. Categoría y subcategoría son
     * filtros exactos opcionales.</p>
     *
     * @param query       texto a buscar; {@code null} o vacío = sin filtro
     * @param category    categoría exacta; {@code null} o vacío = sin filtro
     * @param subcategory subcategoría exacta; {@code null} o vacío = sin filtro
     * @param limit       máximo de resultados; {@code <= 0} = sin límite
     */
    public List<Item> searchItems(String query, String category, String subcategory, int limit) {
        return items.searchItems(query, category, subcategory, limit);
    }

    /** Igual que el anterior, pudiendo limitar a objetos vendibles en el Mercado Negro. */
    public List<Item> searchItems(String query, String category, String subcategory, int limit,
                                  boolean blackMarketOnly) {
        return items.searchItems(query, category, subcategory, limit, blackMarketOnly);
    }

    /**
     * Variante del catálogo sin filtros de categoría.
     *
     * @deprecated usa {@link #searchItems(String, String, String, int)}; se
     *             conserva para no romper llamadas antiguas.
     */
    @Deprecated
    public List<Item> searchItems(String query, int limit) {
        return items.searchItems(query, limit);
    }

    /**
     * Categorías presentes en el catálogo, en el orden fijo de presentación
     * ({@code Armas}, {@code Peto}, …, {@code Otros}). Las categorías
     * desconocidas se añaden al final por orden alfabético.
     */
    public List<String> categories() {
        return items.categories();
    }

    /**
     * Subcategorías presentes, en orden alfabético.
     *
     * @param category categoría a filtrar; {@code null} o vacío = todas
     */
    public List<String> subcategories(String category) {
        return items.subcategories(category);
    }

    /**
     * Árbol de categorías y subcategorías con el número de objetos de cada
     * una: {@code {categoria, subcategoria, count}}.
     *
     * <p>El orden es el de {@link #categories()} (orden fijo de presentación)
     * y, dentro de cada categoría, subcategoría alfabética aproximada al
     * castellano: se ignoran mayúsculas y acentos ({@code á} = {@code a},
     * {@code ñ} = {@code n}); si dos quedan empatadas decide la comparación
     * literal. Las categorías ajenas al orden fijo se agrupan al final, por
     * orden alfabético, para no ocultar datos de un asset futuro.</p>
     *
     * @return lista nueva (nunca {@code null}); cada fila tiene longitud 3:
     *         categoría, subcategoría (nunca {@code null}, puede ser vacía) y
     *         el conteo como texto
     */
    public List<String[]> catalogTree() {
        return items.catalogTree();
    }

    /**
     * Objetos de una categoría/subcategoría, ordenados por nombre (sin
     * distinguir mayúsculas) y luego por clave.
     *
     * <p>Un filtro {@code null} o vacío se ignora: {@code subcategory} nula
     * devuelve toda la categoría y una categoría nula recorre el catálogo
     * entero.</p>
     *
     * @param category    categoría exacta; {@code null} o vacío = sin filtro
     * @param subcategory subcategoría exacta; {@code null} o vacío = toda la categoría
     * @param limit       máximo de resultados; {@code <= 0} = sin límite
     */
    public List<Item> itemsIn(String category, String subcategory, int limit) {
        return items.itemsIn(category, subcategory, limit);
    }

    /**
     * Claves ({@code item_id}) de una categoría/subcategoría, en el mismo
     * orden por nombre que {@link #itemsIn(String, String, int)}.
     *
     * <p>Sirve para sincronizar precios sin cargar los objetos completos.
     * Lista vacía (nunca {@code null}) si no hay coincidencias.</p>
     *
     * @param category    categoría exacta; {@code null} o vacío = sin filtro
     * @param subcategory subcategoría exacta; {@code null} o vacío = toda la categoría
     */
    public List<String> itemIdsIn(String category, String subcategory) {
        return items.itemIdsIn(category, subcategory);
    }

    /** Número de objetos del catálogo (0 si el asset no se pudo cargar). */
    public int itemCount() {
        return items.itemCount();
    }

    /**
     * Mercados disponibles, siempre en el mismo orden:
     * {@link #MARKET_BLACK}, Caerleon, Thetford, Bridgewatch, Fort Sterling,
     * Lymhurst, Martlock y Brecilien.
     *
     * <p>Devuelve una lista nueva cada vez: el llamador puede modificarla sin
     * alterar el orden canónico.</p>
     */
    public List<String> markets() {
        return items.markets();
    }

    /**
     * Objetos ({@code item_id}) con al menos un precio guardado en el mercado
     * indicado, sea cual sea la calidad.
     *
     * <p>El orden es por nombre del catálogo (alfabético, sin distinguir
     * mayúsculas); si el objeto no está en el catálogo se ordena por su propio
     * id para no perderlo. Un mercado {@code null} o vacío devuelve una lista
     * vacía en lugar de lanzar: la lectura nunca debe romper la UI.</p>
     */
    public List<String> trackedItems(String market) {
        return items.trackedItems(market);
    }

    /** Nombre visible (español si existe) de cada id pedido. */
    public java.util.Map<String, String> namesFor(java.util.List<String> ids) {
        return items.namesFor(ids);
    }

    /**
     * Objetos completos del catálogo para una lista de ids (por lotes, una
     * consulta por cada 400). Sustituye al patrón N+1 de {@link #item(String)}
     * al pintar listas.
     */
    public java.util.Map<String, Item> itemsFor(java.util.List<String> ids) {
        return items.itemsFor(ids);
    }

    /** Todos los ids del catálogo (sin calidad ni mercado). */
    public java.util.List<String> allItemIds() {
        return items.allItemIds();
    }

    /** Tipo de equipo ("mainhand", "armor"…), o cadena vacía. */
    public String slotOf(String itemId) {
        return items.slotOf(itemId);
    }

    // ------------------------------------------------------------------
    // Precios (delegado a PriceRepository)
    // ------------------------------------------------------------------

    /**
     * Precio guardado de un objeto en una ciudad y calidad.
     *
     * @return el precio, o 0 si no hay registro
     */
    public long price(String city, String itemId, int quality) {
        return prices.price(city, itemId, quality);
    }

    /** Precio guardado de un objeto en una ciudad y calidad, o 0. */
    public long priceAt(String city, String itemId, int quality) {
        return prices.priceAt(city, itemId, quality);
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
     * {@link #price(String, String, int)} al dibujar la lista del Mercado
     * (hasta cientos de filas).</p>
     */
    public java.util.Map<String, Long> pricesFor(String city, int quality,
                                                 java.util.List<String> itemIds) {
        return prices.pricesFor(city, quality, itemIds);
    }

    /**
     * Fecha (ms) de la última escritura del precio, o 0 si no hay fila.
     *
     * <p>La escribe {@link #setPrice(String, String, int, long)} y
     * {@link #applyQuotes(List)}; las filas anteriores al esquema 7 valen 0,
     * que la UI pinta como "sin datos".</p>
     */
    public long priceUpdatedAt(String city, String itemId, int quality) {
        return prices.priceUpdatedAt(city, itemId, quality);
    }

    /**
     * Fechas (ms) de los precios guardados de {@code itemIds} en una ciudad y
     * calidad; los objetos sin fila no aparecen en el mapa (o valen 0).
     *
     * <p>Misma forma que {@link #pricesFor(String, int, List)} para que el
     * diálogo de objeto resuelva precio y fecha en una sola pasada.</p>
     */
    public java.util.Map<String, Long> priceUpdatedFor(String city,
                                                       java.util.List<String> itemIds,
                                                       int quality) {
        return prices.priceUpdatedFor(city, itemIds, quality);
    }

    /**
     * Fija el precio de un objeto en una ciudad. Si cambia respecto al anterior
     * (o no existía) se registra una entrada en {@code price_log}.
     *
     * <p>Es una tanda de una sola fila. Para que varios cambios queden en la
     * misma tanda, pide el id con {@link #newPriceRunId()} y usa
     * {@link #setPrice(String, String, int, long, long)}.</p>
     */
    public void setPrice(String city, String itemId, int quality, long price) {
        prices.setPrice(city, itemId, quality, price);
    }

    /**
     * Igual que {@link #setPrice(String, String, int, long)} pero apuntando el
     * cambio en la tanda {@code runId}: lo usan los volcados que guardan muchos
     * precios de golpe, para que la pestaña Captura los enseñe juntos.
     */
    public void setPrice(String city, String itemId, int quality, long price, long runId) {
        prices.setPrice(city, itemId, quality, price, runId);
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
     * {@link #setPrice(String, String, int, long)}.</p>
     *
     * <p>{@code updated_at} guarda la fecha que trae la propia cotización
     * ({@code sellMinDate} en las ciudades, {@code buyMaxDate} en el Mercado
     * Negro), no la de la sincronización; si no se puede leer se usa
     * {@link System#currentTimeMillis()}. El {@code at} de {@code price_log}
     * sigue siendo la hora real del cambio.</p>
     *
     * <p>Las cotizaciones inválidas (ciudad o id vacíos, calidad fuera de
     * 1..5) se ignoran sin abortar el lote. La UI llama a este método desde un
     * hilo de trabajo; la apertura sincronizada de {@link #db()} cubre la
     * conexión.</p>
     *
     * @return cuántos precios cambiaron realmente (0 si ninguno)
     */
    public int applyQuotes(List<PriceApi.Quote> quotes) {
        return prices.applyQuotes(quotes);
    }

    /**
     * Igual que {@link #applyQuotes(List)}, pero apuntando todas las filas en
     * la tanda {@code runId}.
     *
     * <p>Una sincronización completa se pide en varios lotes con pausas (los
     * ocho mercados, cien ids cada vez). Compartiendo la tanda, la pestaña
     * Captura enseña <b>una</b> tarjeta por sincronización en vez de una por
     * lote; el id lo abre quien conduce la sincronización.</p>
     */
    public int applyQuotes(List<PriceApi.Quote> quotes, long runId) {
        return prices.applyQuotes(quotes, runId);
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
    public void removePrice(String market, String itemId, int quality) {
        prices.removePrice(market, itemId, quality);
    }

    /** Borra los precios guardados (al cambiar de servidor no valen). */
    public void clearPrices() {
        prices.clearPrices();
        prices.clearChecks();
    }

    /** Calidad del precio más bajo de cada objeto (cualquier ciudad). */
    public java.util.Map<String, Integer> cheapestQuality(java.util.List<String> ids) {
        return prices.cheapestQuality(ids);
    }

    /** Precio mínimo entre todas las calidades, por objeto. */
    public java.util.Map<String, Long> pricesForAnyQuality(String city, java.util.List<String> ids) {
        return prices.pricesForAnyQuality(city, ids);
    }

    /**
     * Para cada objeto, el precio más barato de una ciudad y la calidad de ese
     * precio. Sirve para el Mercado Negro, donde solo hay venta: así la fila
     * puede enseñar la calidad del anuncio más barato en lugar de un guion.
     */
    public java.util.Map<String, Deal> cheapestWithQuality(String city,
                                                          java.util.List<String> ids) {
        return prices.cheapestWithQuality(city, ids);
    }

    /**
     * Para cada objeto, la ciudad y el precio de COMPRA más baratos de todo lo
     * guardado (cualquier ciudad y calidad). El Mercado Negro queda fuera: es
     * el sitio donde se vende, no una fuente de compra para revender.
     */
    public java.util.Map<String, Deal> cheapestByItem() {
        return prices.cheapestByItem();
    }

    /**
     * Oferta más barata de un objeto (sin Black Market), o {@code null}.
     *
     * <p>La usa la pantalla de Mercado para refrescar UNA fila después de
     * guardar o quitar un precio sin recargar la lista entera.</p>
     */
    public Deal cheapestFor(String itemId) {
        return prices.cheapestFor(itemId);
    }

    /** Peso (gramos), daño y tipo de equipo de un objeto. */
    public long[] statsOf(String itemId) {
        return prices.statsOf(itemId);
    }

    /** Ids del catálogo que todavía no tienen precio para ese mercado y calidad. */
    public java.util.List<String> idsWithoutPrice(String city, int quality,
                                                  java.util.List<String> ids) {
        return prices.idsWithoutPrice(city, quality, ids);
    }

    /**
     * Marca como consultados (mercado, objeto) en {@code at}, haya precio o no,
     * para no volver a pedir a AODP lo mismo en cada pasada.
     */
    public void markChecked(java.util.List<String> markets,
                            java.util.List<String> ids, long at) {
        if (markets == null || ids == null || ids.isEmpty()) {
            return;
        }
        for (int i = 0; i < markets.size(); i++) {
            prices.markChecked(markets.get(i), ids, at);
        }
    }

    /** Olvida las marcas de "ya consultado". */
    public void clearPriceChecks() {
        prices.clearChecks();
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
        return prices.idsStaleFor(city, quality, ids, freshMs);
    }

    /**
     * Histórico de precios, del más reciente al más antiguo.
     *
     * @param qualityFilter {@code "1"}..{@code "5"}, o {@code null} para todas
     * @param limit máximo de filas; {@code <= 0} sin límite
     */
    public List<PriceLog> listPriceLog(String qualityFilter, int limit) {
        return prices.listPriceLog(qualityFilter, limit);
    }

    /** Borra una entrada del histórico de precios. */
    public int deletePriceLog(long id) {
        return prices.deletePriceLog(id);
    }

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
        return prices.priceLogRuns(limit);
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
        return prices.priceLogRunRows(runId, minuteStart, limit);
    }

    // ------------------------------------------------------------------
    // Comercio (delegado a TradeRepository)
    // ------------------------------------------------------------------

    public void addTrade(String itemId, String itemName, String market, String kind,
                         long price, int quantity) {
        trades.addTrade(itemId, itemName, market, kind, price, quantity);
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
    public boolean addCapturedTrade(String itemId, String itemName, String market, String kind,
                                    long price, int quantity, long at, String dedupe) {
        return trades.addCapturedTrade(itemId, itemName, market, kind, price, quantity, at, dedupe);
    }

    /**
     * Registra una carta del mercado como operación (F5).
     *
     * <p>Actualiza la orden de compra/venta que coincida (unidades recibidas o
     * vendidas, cierre) o la cancela si la carta es de caducidad. Si no hay
     * coincidencia deja el trade legado con su {@code dedupe}. Ver
     * {@link TradeRepository#recordCapturedOperation(MailTrades.ParsedTrade,
     * String)} para las reglas completas.</p>
     *
     * @return true si la carta cambió algo; false si no había nada que guardar
     */
    public boolean recordCapturedOperation(MailTrades.ParsedTrade trade, String itemName) {
        return trades.recordCapturedOperation(trade, itemName);
    }

    public void clearTrades() {
        trades.clearTrades();
    }

    public void removeTrade(long id) {
        trades.removeTrade(id);
    }

    /** Trades filtrados por tipo ("buy"/"sell"/null) y texto. */
    public List<Trade> trades(String kind, String query) {
        return trades.trades(kind, query);
    }

    /** Suma y número de trades de un tipo ("buy"/"sell"/null = todos). */
    public long[] tradesSummary(String kind) {
        return trades.tradesSummary(kind);
    }

    /**
     * Historial del mercado uniendo trades, órdenes de compra y órdenes de
     * venta, de lo más reciente a lo más antiguo.
     *
     * <p>Es la consulta de la página Operaciones: cada fila llega ya
     * normalizada y con sus impuestos y pérdidas resueltos.</p>
     */
    public List<Operation> operations() {
        return trades.operations();
    }

    /**
     * Lee una operación concreta para la pantalla de edición.
     *
     * @param refType {@link Operation#TABLE_TRADE} o {@link Operation#TABLE_SALE}
     * @param id      id de la fila
     * @return la operación, o {@code null} si no existe o no es editable
     */
    public Operation operationForEdit(String refType, long id) {
        return trades.operationForEdit(refType, id);
    }

    /**
     * Edita una compra directa manual y mueve sus unidades en el Almacén.
     *
     * @see TradeRepository#updateManualPurchase(long, String, int, long, int, String)
     */
    public void updateManualPurchase(long tradeId, String market, int quality,
                                     long unitPrice, int quantity, String storageCity) {
        trades.updateManualPurchase(tradeId, market, quality, unitPrice, quantity,
                storageCity);
    }

    /**
     * Edita una venta directa manual; el stock no cambia.
     *
     * @see TradeRepository#updateManualSale(long, String, int, long, int)
     */
    public void updateManualSale(long saleId, String market, int quality,
                                 long unitPrice, int quantity) {
        trades.updateManualSale(saleId, market, quality, unitPrice, quantity);
    }

    /**
     * Deshace una operación manual (solo filas con {@code source='manual'}) y
     * borra sus cargos del libro.
     *
     * @param refType {@link Operation#TABLE_TRADE}, {@link Operation#TABLE_ORDER}
     *                o {@link Operation#TABLE_SELL_ORDER}
     * @return {@code true} si se borró
     */
    public boolean deleteManualOperation(String refType, long id) {
        return trades.deleteManualOperation(refType, id);
    }

    /** Inserta una orden nueva y devuelve su id. */
    public long insertOrder(Order o) {
        return trades.insertOrder(o);
    }

    /**
     * Registra una compra directa desde «Nueva orden» (9.4.0): trade con
     * {@code mode='direct'} y {@code source='manual'} más las unidades en el
     * almacén del mismo mercado, todo en una transacción
     * ({@link TradeRepository#recordManualPurchase}).
     *
     * <p>La compra directa no crea orden ni cargo de publicación: eso es
     * exclusivo del modo «Orden de compra (2,5 %)».</p>
     *
     * @return id del trade creado
     */
    public long recordManualPurchase(String itemId, String itemName, String market, int quality,
                                     long unitPrice, int quantity, long at) {
        return trades.recordManualPurchase(itemId, itemName, market, quality, unitPrice,
                quantity, at);
    }

    /**
     * Coloca una orden de compra 9.4.0: orden + cargo de publicación en una
     * transacción ({@link TradeRepository#placeBuyOrder(Order)}).
     *
     * @return id de la orden creada
     */
    public long placeBuyOrder(Order o) {
        return trades.placeBuyOrder(o);
    }

    /**
     * Modifica precio y/o cantidad de una orden abierta y cobra la tasa de
     * modificación completa ({@link TradeRepository#modifyOrder}).
     *
     * @return tasa de modificación cobrada
     */
    public long modifyOrder(long id, long newBasePrice, int newRequested) {
        return trades.modifyOrder(id, newBasePrice, newRequested);
    }

    /**
     * Cancela una orden de compra sin borrarla: queda como historial en
     * Operaciones con {@code fee_lost = fee_paid}.
     *
     * @return filas afectadas (0 si ya estaba cancelada)
     */
    public int cancelOrder(long id) {
        return trades.cancelOrder(id);
    }

    /**
     * Órdenes de compra abiertas, ya traducidas para la página Órdenes.
     *
     * @param market mercado a filtrar; {@code null} para todos
     */
    public List<Operation> listOpenOrderOperations(String market) {
        return trades.listOpenOrderOperations(market);
    }

    /**
     * Órdenes de venta (abiertas, completadas y canceladas) para la pestaña
     * Ventas de la página Órdenes.
     *
     * @param market mercado a filtrar; {@code null} para todos
     */
    public List<Operation> listSellOrderOperations(String market) {
        return trades.listSellOrderOperations(market);
    }

    /**
     * Cancela una orden de venta y devuelve al Almacén las unidades no
     * vendidas con su coste original.
     *
     * @return filas afectadas (0 si ya estaba cancelada)
     */
    public int cancelSellOrder(long id) {
        return trades.cancelSellOrder(id);
    }

    /**
     * Actualiza una orden existente. No toca {@code created_at}: la fecha de
     * creación es histórica.
     *
     * @return filas afectadas (0 si el id no existe)
     */
    public int updateOrder(Order o) {
        return trades.updateOrder(o);
    }

    /** Borra una orden. */
    public int deleteOrder(long id) {
        return trades.deleteOrder(id);
    }

    /**
     * Lista órdenes, de la más reciente a la más antigua.
     *
     * @param market mercado a filtrar; {@code null} para todas
     */
    public List<Order> listOrders(String market) {
        return trades.listOrders(market);
    }

    /**
     * Recibe unidades de una orden: suma stock, incrementa {@code received} y,
     * al completarse, la cierra como {@code filled} sin borrarla. Todo en una
     * transacción.
     *
     * @param orderId  id de la orden
     * @param quantity unidades recibidas (se recorta a lo pendiente)
     */
    public void receive(long orderId, int quantity) {
        trades.receive(orderId, quantity);
    }

    /**
     * Lista las existencias por nombre de objeto.
     *
     * @param market mercado a filtrar; {@code null} para todas
     */
    public List<Stock> listStock(String market) {
        return trades.listStock(market);
    }

    /**
     * Actualiza una existencia existente. Una cantidad 0 borra la fila (el
     * objeto ya no está en el almacén); devuelve 1 si la fila se borró.
     */
    public int updateStock(Stock s) {
        return trades.updateStock(s);
    }

    /** Borra una existencia. */
    public int deleteStock(long id) {
        return trades.deleteStock(id);
    }

    /**
     * Vende parte (o todo) de una existencia: descuenta stock (borrando la fila
     * si llega a 0), registra la venta, actualiza el precio de la ciudad y deja
     * constancia en el histórico de precios. Todo en una transacción.
     *
     * @return utilidad neta total de la venta (puede ser negativa)
     */
    public long sellStock(long stockId, int quantity, String city, long salePrice, int saleTaxBp) {
        return trades.sellStock(stockId, quantity, city, salePrice, saleTaxBp);
    }

    /**
     * Publica una orden de venta desde el Almacén (9.4.0): inserta la fila de
     * {@code sell_orders}, anota la tasa de publicación en {@code fees} y
     * descuenta el lote, todo en una transacción ({@link TradeRepository}).
     *
     * @return id de la orden de venta creada
     */
    public long publishSellOrder(long stockId, int units, long unitPrice, boolean premium) {
        return trades.publishSellOrder(stockId, units, unitPrice, premium);
    }

    /**
     * Lista ventas de la más reciente a la más antigua.
     *
     * @param sinceMillis marca temporal mínima; 0 o negativo = todas
     */
    public List<Sale> listSales(long sinceMillis) {
        return trades.listSales(sinceMillis);
    }

    /**
     * Ventas dentro de una ventana {@code [since, until)}.
     *
     * <p>{@code until = 0} significa «hasta ahora». El filtro por día de la
     * pantalla de Almacén usaba {@code since = 0} y descartaba en memoria: con
     * meses de historial eso era leer la tabla entera para pintar un día.</p>
     */
    public List<Sale> listSales(long sinceMillis, long untilMillis) {
        return trades.listSales(sinceMillis, untilMillis);
    }

    /**
     * Suma de la utilidad neta realizada en el periodo.
     *
     * @param sinceMillis marca temporal mínima; 0 o negativo = todas
     */
    public long realProfit(long sinceMillis) {
        return trades.realProfit(sinceMillis);
    }

    /**
     * Alias de {@link #realProfit(long)}: utilidad neta realizada desde
     * {@code sinceMillis}. Se añade por claridad en las pantallas de resumen
     * ("beneficio desde…"); el cálculo es exactamente el mismo.
     *
     * @param sinceMillis marca temporal mínima; 0 o negativo = todas
     */
    public long profitSince(long sinceMillis) {
        return trades.profitSince(sinceMillis);
    }

    // ------------------------------------------------------------------
    // Avisos y favoritos (delegado a AlertRepository)
    // ------------------------------------------------------------------

    /**
     * Crea un aviso de precio.
     *
     * <p>Los campos obligatorios se validan aquí, en la fachada, porque
     * {@code AlertRepository} se tragaba cualquier {@code RuntimeException}:
     * un {@code item_id}/{@code city} nulo violaba el {@code NOT NULL} y el
     * aviso se perdía sin avisar. Un aviso mal formado es un error de quien
     * llama, no un dato que haya que guardar a medias.</p>
     *
     * @throws IllegalArgumentException si falta el objeto, la ciudad, el
     *         sentido o el precio objetivo es negativo
     */
    public void addAlert(String itemId, String city, int quality, String direction, long target) {
        if (itemId == null || itemId.trim().length() == 0) {
            throw new IllegalArgumentException("itemId vacío");
        }
        if (city == null || city.trim().length() == 0) {
            throw new IllegalArgumentException("city vacía");
        }
        if (!"above".equals(direction) && !"below".equals(direction)) {
            throw new IllegalArgumentException("direction inválida: " + direction);
        }
        if (target < 0L) {
            throw new IllegalArgumentException("target < 0: " + target);
        }
        alerts.addAlert(itemId, city, quality, direction, target);
    }

    public void removeAlert(long id) {
        alerts.removeAlert(id);
    }

    public List<Alert> alerts() {
        return alerts.alerts();
    }

    /** Avisos que se han cumplido; no se borran hasta confirmarlos. */
    public List<Alert> takeTriggeredAlerts() {
        return alerts.takeTriggeredAlerts();
    }

    /** Confirma los avisos ya mostrados y los borra de la base. */
    public int confirmTriggeredAlerts() {
        return alerts.confirmTriggeredAlerts();
    }

    public boolean isFavorite(String itemId, String market, int quality) {
        return alerts.isFavorite(itemId, market, quality);
    }

    public void setFavorite(String itemId, String market, int quality, boolean on) {
        alerts.setFavorite(itemId, market, quality, on);
    }

    public void clearFavorites() {
        alerts.clearFavorites();
    }

    public int favoritesCount() {
        return alerts.favoritesCount();
    }

    /** Favoritos con nombre y datos del objeto, los más recientes primero. */
    public List<Favorite> favorites() {
        return alerts.favorites();
    }

    // ------------------------------------------------------------------
    // Captura (delegado a CaptureRepository)
    // ------------------------------------------------------------------

    /**
     * Abre una sesión de captura y devuelve su id.
     *
     * <p>Si alguna sesión quedó sin cerrar (el proceso murió sin detener la
     * captura), se cierra antes con su propia hora de inicio: no se sabe
     * cuándo acabó de verdad y poner la hora actual inventaría una duración de
     * días. Cerrar aquí es lo que garantiza que solo haya una sesión «en
     * curso» a la vez.</p>
     */
    public long beginCaptureSession() {
        return captures.beginCaptureSession();
    }

    /**
     * Guarda el resumen y el detalle de una sesión de captura.
     *
     * <p>Se reescribe el detalle entero (borrar + insertar en la misma
     * transacción) porque el acumulador en memoria guarda el total de la
     * sesión: así volcar dos veces el mismo minuto no suma las ofertas dos
     * veces. Solo se actualiza mientras la sesión sigue abierta
     * ({@code ended_at = 0}); al cerrarla, un volcado tardío ya no la toca.</p>
     *
     * @param rows detalle agregado por objeto + ciudad (puede venir vacío)
     */
    public void saveCaptureSession(long sessionId, int offers, int items, int cities,
                                   int trades, List<CaptureSessionItem> rows) {
        captures.saveCaptureSession(sessionId, offers, items, cities, trades, rows);
    }

    /** Cierra la sesión: deja de estar «en curso» con la hora actual. */
    public void endCaptureSession(long sessionId) {
        captures.endCaptureSession(sessionId);
    }

    /**
     * Sesiones de captura, de la más reciente a la más antigua.
     *
     * @param limit máximo de filas; {@code <= 0} sin límite
     */
    public List<CaptureSession> captureSessions(int limit) {
        return captures.captureSessions(limit);
    }

    /** Detalle agregado de una sesión, por objeto y ciudad. */
    public List<CaptureSessionItem> captureSessionItems(long sessionId) {
        return captures.captureSessionItems(sessionId);
    }

    // ------------------------------------------------------------------
    // Modelos que siguen anidados: la app y las autopruebas los nombran como
    // Repository.Trade, Repository.Alert, etc.; moverlos rompería esa API
    // pública aunque la implementación ya viva en otro archivo.
    // ------------------------------------------------------------------

    /** Compra o venta registrada a mano. */
    public static final class Trade {
        public long id;
        public String itemId;
        public String itemName;
        public String market;
        public String kind;
        public long price;
        public int quantity;
        public long at;
    }

    /** Aviso de precio para un objeto en un mercado y calidad. */
    public static final class Alert {
        public long id;
        public String itemId;
        public String city;
        public int quality;
        public String direction;
        public long target;
        public String name;
        public String nameEs;

        /**
         * Nombre para mostrar según el idioma activo del sistema (M-19).
         *
         * <p>Devuelve {@link #nameEs} solo si el idioma activo es español y hay
         * traducción; en cualquier otro caso, {@link #name}. Nunca devuelve
         * {@code null}: si no hay nombre queda una cadena vacía. Lo comparten
         * la campana, Oportunidades y los avisos de Ajustes para no repetir la
         * elección en cada pantalla.</p>
         */
        public String localizedName() {
            if ("es".equals(java.util.Locale.getDefault().getLanguage())
                    && nameEs != null && nameEs.length() > 0) {
                return nameEs;
            }
            return name == null ? "" : name;
        }
    }

    /** Un favorito guardado: objeto, mercado y calidad. */
    public static final class Favorite {
        public String itemId;
        public String market;
        public int quality;
        public long addedAt;
        public String name;
        public String nameEs;
        public int tier;
        public int enchant;
    }

    /** Oferta más barata encontrada para un objeto. */
    public static final class Deal {
        public final String city;
        public final long price;
        public final int quality;

        Deal(String city, long price, int quality) {
            this.city = city;
            this.price = price;
            this.quality = quality;
        }
    }

    /** Oportunidad de compra en una ciudad y venta en otra. */
    public static final class Flip {
        public String itemId;
        public String name;
        public String nameEs;
        public int tier;
        public int enchant;
        public String buyCity;
        public long buyPrice;
        public long sellPrice;
        public long profit;
        public double roi;
        public long sellAt;

        /**
         * Nombre para mostrar según el idioma activo del sistema (M-19).
         *
         * <p>Mismo contrato que {@link Alert#localizedName()}: {@code nameEs} si
         * el idioma activo es español y hay traducción, si no {@code name}, y
         * nunca {@code null} (cadena vacía si no hay nombre).</p>
         */
        public String localizedName() {
            if ("es".equals(java.util.Locale.getDefault().getLanguage())
                    && nameEs != null && nameEs.length() > 0) {
                return nameEs;
            }
            return name == null ? "" : name;
        }
    }

    /** Cuántas oportunidades se devuelven como máximo (ya ordenadas). */
    private static final int MAX_FLIPS = 400;

    /**
     * Oportunidades: precio de venta en {@code destination} y la compra más
     * barata en cualquier otra ciudad, descontando el impuesto de venta.
     *
     * <p>Si la consulta falla, la excepción se propaga: antes se registraba y
     * se devolvía una lista vacía, así que la pantalla decía «no hay
     * oportunidades» cuando en realidad había un error. La actividad que
     * consume esto ya captura {@link RuntimeException} y no pinta nada.</p>
     */
    public List<Flip> findFlips(String origin, String destination, int quality,
                                int tier, int enchant, double taxRate) {
        acquireReader();
        try {
            return findFlipsLocked(origin, destination, quality, tier, enchant, taxRate);
        } finally {
            releaseReader();
        }
    }

    /** Cálculo de oportunidades con la conexión ya reservada. */
    private List<Flip> findFlipsLocked(String origin, String destination, int quality,
                                       int tier, int enchant, double taxRate) {
        List<Flip> out = new ArrayList<Flip>();
        Cursor c = null;
        try {
            // El origen nunca es Black Market (allí solo se vende).
            String buyFilter;
            String[] buyArgs;
            if (origin != null && origin.length() > 0) {
                buyFilter = " AND b.city=? ";
                buyArgs = new String[]{origin};
            } else {
                buyFilter = " AND b.city<>? AND b.city<>'Black Market' ";
                buyArgs = new String[]{destination};
            }
            // Una sola agregación de la compra más barata por objeto y calidad.
            // Antes se recorría la tabla de precios del destino (~78.000 filas)
            // y por CADA fila se hacían dos subconsultas correlacionadas
            // (ciudad y precio mínimos del mismo objeto): el mismo mínimo se
            // recalculaba miles de veces. Ahora el mínimo se obtiene una vez
            // con GROUP BY (el índice prices(item_id, quality) lo cubre) y solo
            // queda resolver la ciudad de ese mínimo, que ya es un puñado de
            // filas por objeto.
            String cheapest = "SELECT b.item_id AS item_id, b.quality AS quality,"
                    + " MIN(b.price) AS min_price FROM prices b"
                    + " WHERE b.price>0" + buyFilter
                    + " GROUP BY b.item_id, b.quality";
            String sql = "SELECT s.item_id, s.price, i.name, i.name_es, i.tier, i.enchant,"
                    + " (SELECT b.city FROM prices b WHERE b.item_id=s.item_id"
                    + "   AND b.quality=s.quality AND b.price=m.min_price" + buyFilter
                    // Mismo desempate que la consulta anterior (la ciudad del
                    // precio mínimo del índice): el precio ya es el mínimo, así
                    // que el ORDER BY conserva la fila que se elegía antes.
                    + "   ORDER BY b.price ASC LIMIT 1),"
                    + " m.min_price,"
                    + " s.updated_at"
                    + " FROM prices s JOIN items i ON i.item_id=s.item_id"
                    + " JOIN (" + cheapest + ") m"
                    + "   ON m.item_id=s.item_id AND m.quality=s.quality"
                    + " WHERE s.city=? AND s.quality=? AND s.price>0"
                    + (tier > 0 ? " AND i.tier=?" : "")
                    + (enchant >= 0 ? " AND i.enchant=?" : "");
            // Sin LIMIT: SQLite recortaba ANTES de calcular el beneficio, así
            // que se ordenaba una muestra arbitraria (las primeras 400 filas
            // por el índice de item_id) y la mejor oportunidad podía no salir.
            // El recorte se hace al final, ya ordenado por beneficio.
            java.util.ArrayList<String> args = new java.util.ArrayList<String>();
            args.add(buyArgs[0]);           // agregación de la compra más barata
            args.add(buyArgs[0]);           // ciudad de ese precio mínimo
            args.add(destination);
            args.add(String.valueOf(quality));
            if (tier > 0) {
                args.add(String.valueOf(tier));
            }
            if (enchant >= 0) {
                args.add(String.valueOf(enchant));
            }
            c = db().rawQuery(sql, args.toArray(new String[args.size()]));
            while (c.moveToNext()) {
                String buyCity = c.getString(6);
                long buyPrice = c.getLong(7);
                if (buyCity == null || buyPrice <= 0L) {
                    continue;
                }
                Flip flip = new Flip();
                flip.itemId = c.getString(0);
                flip.sellPrice = c.getLong(1);
                flip.name = c.getString(2);
                flip.nameEs = c.getString(3);
                flip.tier = c.getInt(4);
                flip.enchant = c.getInt(5);
                flip.buyCity = buyCity;
                flip.buyPrice = buyPrice;
                flip.sellAt = c.getLong(8);
                // El impuesto se aplica con Tax (puntos base y redondeo half-up),
                // la misma política que la calculadora y la venta del almacén.
                // Antes se hacía con double y un Math.round: dos formas de
                // redondear el mismo dinero en la misma app.
                // Limitación conocida: no incluye el 2,5 % de recargo de compra
                // por orden, que depende de si el jugador compra con orden o
                // directo; la cifra que se enseña es la del caso sin recargo.
                int saleTaxBp = (int) Math.round(taxRate * 10000d);
                if (saleTaxBp < 0) {
                    saleTaxBp = 0;
                } else if (saleTaxBp > 10000) {
                    saleTaxBp = 10000;
                }
                flip.profit = Tax.cleanReturn(flip.sellPrice, saleTaxBp) - buyPrice;
                flip.roi = flip.buyPrice > 0L ? flip.profit / (double) flip.buyPrice : 0.0;
                out.add(flip);
            }
        } finally {
            closeQuietly(c);
        }
        java.util.Collections.sort(out, new java.util.Comparator<Flip>() {
            @Override
            public int compare(Flip a, Flip b) {
                return Long.compare(b.profit, a.profit);
            }
        });
        // Tope de memoria después de ordenar: las mejores, no las primeras.
        if (out.size() > MAX_FLIPS) {
            return new ArrayList<Flip>(out.subList(0, MAX_FLIPS));
        }
        return out;
    }

    // ------------------------------------------------------------------
    // Resumen
    // ------------------------------------------------------------------
    /**
     * Calcula el resumen del negocio.
     *
     * @param saleTaxBp impuesto de venta aplicable (400 premium / 800 sin premium)
     */
    public Stats stats(int saleTaxBp) {
        if (saleTaxBp < 0 || saleTaxBp > 10000) {
            throw new IllegalArgumentException("saleTaxBp fuera de rango: " + saleTaxBp);
        }
        acquireReader();
        try {
            return statsLocked(saleTaxBp);
        } finally {
            releaseReader();
        }
    }

    /** Resumen con la conexión ya reservada; ver {@link #stats(int)}. */
    private Stats statsLocked(int saleTaxBp) {
        SQLiteDatabase db = db();

        // Inversión de mercado: capital comprometido en lo que falta por recibir.
        long marketInvestment = 0L;
        Cursor orders = null;
        try {
            // Solo órdenes abiertas: cancelar ya no borra la fila, así que
            // sin el filtro una orden cancelada seguiría contando como
            // capital comprometido en el Resumen.
            orders = db.query(Db.T_ORDERS,
                    new String[]{"price_with_tax", "requested", "received"},
                    "requested > received AND status = 'open'",
                    null, null, null, null);
            while (orders.moveToNext()) {
                long pending = orders.getInt(1) - orders.getInt(2);
                marketInvestment += orders.getLong(0) * pending;
            }
        } finally {
            closeQuietly(orders);
        }

        // Inversión de almacén y ganancia estimada a precio de Caerleon.
        long warehouseInvestment = 0L;
        long estimatedProfit = 0L;
        Cursor stock = null;
        try {
            stock = db.query(Db.T_STOCK,
                    new String[]{"item_id", "quality", "quantity", "price_with_tax", "order_sale"},
                    null, null, null, null, null);
            while (stock.moveToNext()) {
                String itemId = stock.getString(0);
                int quality = stock.getInt(1);
                int quantity = stock.getInt(2);
                long priceWithTax = stock.getLong(3);
                boolean orderSale = stock.getInt(4) != 0;
                warehouseInvestment += priceWithTax * quantity;

                long reference = readPrice(db, ESTIMATE_CITY, itemId, quality);
                if (reference > 0L) {
                    int bp = saleTaxBp + (orderSale ? Tax.ORDER_TAX_BP : Tax.DIRECT_TAX_BP);
                    if (bp > 10000) {
                        bp = 10000; // el impuesto total nunca supera el 100 %
                    }
                    estimatedProfit += Tax.unitProfit(reference, bp, priceWithTax) * quantity;
                }
            }
        } finally {
            closeQuietly(stock);
        }

        return new Stats(marketInvestment, warehouseInvestment, estimatedProfit,
                trades.realProfit(0L));
    }

    // ------------------------------------------------------------------
    // Exportación / importación JSON (formato 2)
    // ------------------------------------------------------------------
    /**
     * Serializa todo el contenido del usuario (órdenes, almacén, ventas,
     * trades, sesiones de captura, precios, historial de precios, favoritos y
     * avisos) a un único objeto JSON.
     *
     * <p>Las claves son exactas y estables: {@code version}, {@code server},
     * {@code exportedAt}, {@code orders}, {@code stock}, {@code sales},
     * {@code trades}, {@code captures}, {@code prices}, {@code priceLog},
     * {@code favorites} y {@code alerts}. El catálogo de objetos no se exporta
     * (viene con la app).
     * Los ids internos no se exportan; el orden de las filas conserva el que
     * tenían al leerlas.</p>
     *
     * <p>{@link #resetAll()} borra trades y capturas (los precios y su
     * histórico se conservan), así que esas dos colecciones viajan en la copia:
     * exportar, borrar y restaurar ya no las pierde. Un respaldo antiguo sin
     * esas claves se importa igual (lo ausente no se toca).</p>
     */
    public String exportJson() throws JSONException {
        acquireReader();
        try {
            SQLiteDatabase db = db();
            // Una copia de seguridad tiene que ser un corte coherente. Sin
            // transacción, una venta escrita entre exportStock y exportSales
            // dejaba la copia con el almacén anterior y la venta nueva, y al
            // restaurarla el almacén se duplicaba. La transacción de lectura
            // congela las nueve colecciones en un mismo instante.
            //
            // M-04: se pide con beginTransaction() (la variante sin
            // NonExclusive), como indica el informe. Ojo: en Android
            // beginTransaction() es BEGIN EXCLUSIVE, no una transacción
            // diferida; con WAL lectores y escritor conviven igual que con
            // BEGIN IMMEDIATE (NonExclusive). Una transacción diferida de solo
            // lectura (beginTransactionReadOnly) solo existe desde API 35, así
            // que en minSdk 26 no hay una opción mejor sin renunciar a la
            // instantánea coherente de la copia.
            db.beginTransaction();
            try {
                JSONObject root = new JSONObject();
                root.put("version", EXPORT_VERSION);
                root.put("exportedAt", System.currentTimeMillis());
                // Servidor del que sale la copia. Los respaldos antiguos no
                // traen esta clave y se importan como siempre (tolerante).
                String activeServer = server();
                root.put("server", activeServer == null ? "" : activeServer);
                root.put("orders", exportOrders(db));
                root.put("stock", exportStock(db));
                root.put("sales", exportSales(db));
                root.put("trades", exportTrades(db));
                root.put("sellOrders", exportSellOrders(db));
                root.put("fees", exportFees(db));
                root.put("captures", exportCaptures(db));
                root.put("prices", exportPrices(db));
                root.put("priceLog", exportPriceLog(db));
                root.put("favorites", exportFavorites(db));
                root.put("alerts", exportAlerts(db));
                db.setTransactionSuccessful();
                return root.toString();
            } finally {
                db.endTransaction();
            }
        } finally {
            releaseReader();
        }
    }

    /**
     * Importa un volcado producido por {@link #exportJson()} (tolerante).
     *
     * <p>Si falta una clave, esa colección no se toca. Si un elemento no tiene
     * los campos mínimos, se salta (no aborta). Las tablas presentes se
     * vacían y se repueblan dentro de <b>una sola transacción</b>: o se aplica
     * todo, o no se aplica nada. Un JSON inválido lanza {@link JSONException}
     * antes de tocar nada. Además de las colecciones de siempre, se importan
     * {@code trades}, {@code captures} (con su detalle anidado en {@code rows})
     * y {@code priceLog} si el respaldo los trae.</p>
     *
     * @return cuántas filas se escribieron por colección
     * @throws JSONException si el texto no es un objeto JSON válido
     * @throws BackupServerMismatchException si la copia declara otro servidor
     *         y no se autorizó explícitamente mezclarla
     */
    public ImportSummary importJson(String json) throws JSONException {
        return importJson(json, false);
    }

    /**
     * Importa una copia que declara un servidor distinto del activo, solo
     * cuando el usuario ya lo confirmó.
     *
     * <p>La comprobación se hace <b>antes</b> de reservar la conexión y de
     * abrir la transacción: un archivo de otro servidor no toca ni una fila
     * mientras no haya confirmación. Los respaldos sin clave {@code server}
     * (anteriores a la separación de bases) se aceptan en el servidor activo
     * como siempre.</p>
     *
     * @param json            volcado completo
     * @param allowOtherServer {@code true} solo tras confirmación explícita
     */
    public ImportSummary importJson(String json, boolean allowOtherServer)
            throws JSONException {
        if (json == null) {
            throw new JSONException("JSON nulo");
        }
        JSONObject root = new JSONObject(json);
        // La versión se escribe al exportar y antes no se miraba: un respaldo de
        // otro formato se importaba a ciegas, vaciaba las colecciones que traía
        // y, si ninguna fila era válida, dejaba la app sin datos y avisando de
        // "copia importada". Se rechaza antes de tocar la base.
        int version = root.optInt("version", -1);
        if (version > EXPORT_VERSION) {
            throw new JSONException("copia de una versión más nueva (" + version + ")");
        }
        String backupServer = root.optString("server", "").trim();
        String activeServer = server();
        if (!allowOtherServer && backupServer.length() > 0 && activeServer != null
                && !backupServer.equals(activeServer)) {
            // Sin mezclar en silencio: la UI enseña el aviso y, si el usuario
            // acepta, reintenta con allowOtherServer = true.
            throw new BackupServerMismatchException(backupServer, activeServer);
        }
        acquireReader();
        try {
            return importLocked(root);
        } finally {
            releaseReader();
        }
    }

    /** Importación con la conexión ya reservada; ver {@link #importJson}. */
    private ImportSummary importLocked(JSONObject root) throws JSONException {
        SQLiteDatabase db = db();
        int orders = 0;
        int stock = 0;
        int sales = 0;
        int trades = 0;
        int prices = 0;
        int priceLog = 0;
        int captureSessions = 0;
        int captureRows = 0;
        int sellOrders = 0;
        int fees = 0;
        // Filas que el respaldo dice traer, y cuántas se pudieron leer de verdad.
        int expected = 0;
        db.beginTransaction();
        try {
            JSONArray a = array(root, "orders");
            int ordersExpected = 0;
            if (a != null) {
                ordersExpected = a.length();
                expected += ordersExpected;
                db.delete(Db.T_ORDERS, null, null);
                orders = insertOrders(db, a);
            }
            a = array(root, "stock");
            int stockExpected = 0;
            if (a != null) {
                stockExpected = a.length();
                expected += stockExpected;
                db.delete(Db.T_STOCK, null, null);
                stock = insertStock(db, a);
            }
            a = array(root, "sales");
            int salesExpected = 0;
            if (a != null) {
                salesExpected = a.length();
                expected += salesExpected;
                db.delete(Db.T_SALES, null, null);
                sales = insertSales(db, a);
            }
            // Trades: solo si el respaldo los trae. Un respaldo antiguo no
            // borra los que haya, igual que favoritos y avisos.
            a = array(root, "trades");
            int tradesExpected = 0;
            if (a != null) {
                tradesExpected = a.length();
                expected += tradesExpected;
                db.delete("trades", null, null);
                trades = insertTrades(db, a);
            }
            // Órdenes de venta y libro de cargos: colecciones nuevas de la
            // 9.4.0. Igual que los trades, un respaldo anterior no las trae y
            // no se toca lo que haya.
            a = array(root, "sellOrders");
            int sellOrdersExpected = 0;
            if (a != null) {
                sellOrdersExpected = a.length();
                expected += sellOrdersExpected;
                db.delete("sell_orders", null, null);
                sellOrders = insertSellOrders(db, a);
            }
            a = array(root, "fees");
            int feesExpected = 0;
            if (a != null) {
                feesExpected = a.length();
                expected += feesExpected;
                db.delete("fees", null, null);
                fees = insertFees(db, a);
            }
            a = array(root, "captures");
            int capturesExpected = 0;
            int captureRowsExpected = 0;
            if (a != null) {
                capturesExpected = a.length();
                expected += capturesExpected;
                db.delete(Db.T_CAPTURE_ITEMS, null, null);
                db.delete(Db.T_CAPTURE_SESSIONS, null, null);
                int[] inserted = insertCaptures(db, a);
                captureSessions = inserted[0];
                captureRows = inserted[1];
                captureRowsExpected = countCaptureRows(a);
            }
            a = array(root, "prices");
            int pricesExpected = 0;
            if (a != null) {
                pricesExpected = a.length();
                expected += pricesExpected;
                db.delete(Db.T_PRICES, null, null);
                prices = insertPrices(db, a);
            }
            a = array(root, "priceLog");
            int priceLogExpected = 0;
            if (a != null) {
                priceLogExpected = a.length();
                expected += priceLogExpected;
                db.delete(Db.T_PRICE_LOG, null, null);
                priceLog = insertPriceLog(db, a);
            }
            // Favoritos y avisos solo se reemplazan si el respaldo los trae:
            // un respaldo antiguo (sin esas claves) ya no los borra.
            int favorites = 0;
            int favoritesExpected = 0;
            a = array(root, "favorites");
            if (a != null) {
                favoritesExpected = a.length();
                db.delete("favorites", null, null);
                favorites = insertFavorites(db, a);
            }
            int alerts = 0;
            int alertsExpected = 0;
            a = array(root, "alerts");
            if (a != null) {
                alertsExpected = a.length();
                db.delete("alerts", null, null);
                alerts = insertAlerts(db, a);
            }
            // Colección a colección: si una venía con filas y no se pudo leer
            // ninguna, esa colección se habría quedado vacía. Se revierte todo
            // en vez de importar a medias.
            // Recuento EXACTO: antes solo se miraba que no quedara en cero, así
            // que un respaldo del que se leían 10 de 50 órdenes se daba por
            // bueno y las otras 40 se perdían sin decirlo.
            if (orders != ordersExpected
                    || stock != stockExpected
                    || sales != salesExpected
                    || trades != tradesExpected
                    || captureSessions != capturesExpected
                    || captureRows != captureRowsExpected
                    || prices != pricesExpected
                    || priceLog != priceLogExpected
                    || favorites != favoritesExpected
                    || alerts != alertsExpected) {
                throw new JSONException("el respaldo declara filas que no se pueden leer"
                        + " (órdenes " + orders + "/" + ordersExpected
                        + ", almacén " + stock + "/" + stockExpected
                        + ", ventas " + sales + "/" + salesExpected
                        + ", trades " + trades + "/" + tradesExpected
                        + ", capturas " + captureSessions + "/" + capturesExpected
                        + " (" + captureRows + "/" + captureRowsExpected + " filas)"
                        + ", precios " + prices + "/" + pricesExpected
                        + ", historial " + priceLog + "/" + priceLogExpected
                        + ", favoritos " + favorites + "/" + favoritesExpected
                        + ", avisos " + alerts + "/" + alertsExpected + ")");
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return new ImportSummary(orders, stock, sales, prices, priceLog,
                trades, captureSessions, captureRows, sellOrders, fees);
    }

    /**
     * Tablas {@code *_v1} que todavía conservan filas.
     *
     * <p>La migración 1 → 2 renombraba las tablas del esquema antiguo a
     * {@code *_v1} y creaba las nuevas vacías, pero ninguna consulta leía las
     * viejas: los datos del usuario quedaban conservados en disco e
     * inaccesibles desde la app. Al no existir en el repositorio el esquema v1
     * (se perdió al reiniciar el historial), una conversión automática de
     * filas sería adivinar columnas y podría corromper datos. La decisión es
     * conservarlas y ofrecer una exportación íntegra (todas las columnas tal
     * cual están) desde Ajustes → Copia de seguridad.</p>
     *
     * @return nombres de tabla, ordenados; vacía si no hay nada pendiente
     */
    public List<String> pendingLegacyTables() {
        List<String> out = new ArrayList<String>();
        acquireReader();
        Cursor c = null;
        try {
            SQLiteDatabase db = db();
            c = db.rawQuery(
                    "SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name", null);
            while (c.moveToNext()) {
                String name = c.getString(0);
                if (name != null && name.endsWith("_v1") && legacyTableHasRows(db, name)) {
                    out.add(name);
                }
            }
        } catch (RuntimeException error) {
            AppLog.failure("Repository", "Repository#pendingLegacyTables", error);
        } finally {
            closeQuietly(c);
            releaseReader();
        }
        return out;
    }

    /** True si la tabla tiene al menos una fila (sin lanzar por tablas raras). */
    private static boolean legacyTableHasRows(SQLiteDatabase db, String table) {
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT 1 FROM \"" + quoted(table) + "\" LIMIT 1", null);
            return c.moveToFirst();
        } catch (RuntimeException error) {
            return false;
        } finally {
            closeQuietly(c);
        }
    }

    /**
     * Vuelca a JSON las tablas {@code *_v1} pendientes, con sus columnas
     * reales tal y como están en disco.
     *
     * <p>No se convierte nada al esquema actual: sin el esquema v1 conocido,
     * mapear nombres libres a {@code item_id} sería una suposición. La copia
     * conserva todas las columnas de cada fila, así que ningún dato se pierde
     * y puede recuperarse con cualquier herramienta SQLite o volver a
     * procesarse cuando se conozca el formato antiguo.</p>
     *
     * @return objeto JSON con {@code tables: [{name, columns, rows}]}
     * @throws JSONException si no se puede componer el JSON
     */
    public String exportLegacyV1Json() throws JSONException {
        acquireReader();
        try {
            SQLiteDatabase db = db();
            JSONObject root = new JSONObject();
            root.put("format", "albion-tracker-v1");
            root.put("version", 1);
            root.put("exportedAt", System.currentTimeMillis());
            root.put("note", "Volcado íntegro de las tablas del esquema 1 conservadas"
                    + " como *_v1. No sustituye a la copia de seguridad: es una"
                    + " recuperación de datos antiguos.");
            JSONArray tables = new JSONArray();
            // M-04: beginTransaction() (sin NonExclusive), como el resto de
            // exportaciones. La lectura sigue siendo un corte coherente; ver la
            // nota de exportJson sobre el modo real de esta transacción.
            db.beginTransaction();
            try {
                List<String> names = pendingLegacyTablesLocked(db);
                for (int i = 0; i < names.size(); i++) {
                    tables.put(exportLegacyTable(db, names.get(i)));
                }
                root.put("tables", tables);
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
            return root.toString();
        } finally {
            releaseReader();
        }
    }

    /** Tablas *_v1 con filas, con la conexión ya reservada. */
    private static List<String> pendingLegacyTablesLocked(SQLiteDatabase db) {
        List<String> out = new ArrayList<String>();
        Cursor c = null;
        try {
            c = db.rawQuery(
                    "SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name", null);
            while (c.moveToNext()) {
                String name = c.getString(0);
                if (name != null && name.endsWith("_v1") && legacyTableHasRows(db, name)) {
                    out.add(name);
                }
            }
        } finally {
            closeQuietly(c);
        }
        return out;
    }

    /** Una tabla completa (columnas + filas) como objeto JSON. */
    private static JSONObject exportLegacyTable(SQLiteDatabase db, String table)
            throws JSONException {
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT * FROM \"" + quoted(table) + "\"", null);
            String[] names = c.getColumnNames();
            List<Object[]> rows = new ArrayList<Object[]>();
            while (c.moveToNext()) {
                Object[] row = new Object[names.length];
                for (int i = 0; i < names.length; i++) {
                    switch (c.getType(i)) {
                        case Cursor.FIELD_TYPE_NULL:
                            row[i] = null;
                            break;
                        case Cursor.FIELD_TYPE_INTEGER:
                            row[i] = Long.valueOf(c.getLong(i));
                            break;
                        case Cursor.FIELD_TYPE_FLOAT:
                            row[i] = Double.valueOf(c.getDouble(i));
                            break;
                        default:
                            row[i] = c.getString(i);
                            break;
                    }
                }
                rows.add(row);
            }
            return legacyTableJson(table, names, rows);
        } finally {
            closeQuietly(c);
        }
    }

    /**
     * Compone el JSON de una tabla a partir de nombres de columna y filas.
     *
     * <p>Se separa de {@link #exportLegacyTable(SQLiteDatabase, String)} para
     * poder probar la exportación con una tabla v1 sintética sin SQLite (la
     * JVM de pruebas no trae Android).</p>
     */
    static JSONObject legacyTableJson(String table, String[] columns, List<Object[]> rows)
            throws JSONException {
        JSONObject out = new JSONObject();
        out.put("name", table);
        JSONArray names = new JSONArray();
        for (int i = 0; i < columns.length; i++) {
            names.put(columns[i]);
        }
        JSONArray body = new JSONArray();
        List<java.util.Map<String, Object>> mapped = legacyRows(columns, rows);
        for (int r = 0; r < mapped.size(); r++) {
            java.util.Map<String, Object> values = mapped.get(r);
            JSONObject item = new JSONObject();
            for (java.util.Map.Entry<String, Object> entry : values.entrySet()) {
                Object value = entry.getValue();
                item.put(entry.getKey(), value == null ? JSONObject.NULL : value);
            }
            body.put(item);
        }
        out.put("columns", names);
        out.put("rows", body);
        return out;
    }

    /**
     * Asocia cada fila con sus columnas, conservando el nombre real de cada
     * una y el tipo (null, entero, decimal o texto).
     *
     * <p>Es puro Java a propósito: es la parte que garantiza que una columna
     * del esquema v1 (por ejemplo {@code item_name}) no se confunda con una
     * del esquema actual. Se prueba sin Android.</p>
     */
    static List<java.util.Map<String, Object>> legacyRows(String[] columns, List<Object[]> rows) {
        List<java.util.Map<String, Object>> out =
                new ArrayList<java.util.Map<String, Object>>();
        for (int r = 0; r < rows.size(); r++) {
            Object[] row = rows.get(r);
            java.util.Map<String, Object> values =
                    new java.util.LinkedHashMap<String, Object>();
            for (int i = 0; i < columns.length; i++) {
                Object value = i < row.length ? row[i] : null;
                if (value instanceof Long || value instanceof Integer) {
                    values.put(columns[i], Long.valueOf(((Number) value).longValue()));
                } else if (value instanceof Double) {
                    values.put(columns[i], Double.valueOf(((Double) value).doubleValue()));
                } else {
                    values.put(columns[i], value == null ? null : String.valueOf(value));
                }
            }
            out.add(values);
        }
        return out;
    }

    /** Identificador SQL entrecomillado (los nombres salen de sqlite_master). */
    private static String quoted(String identifier) {
        return identifier.replace("\"", "\"\"");
    }

    private static JSONArray array(JSONObject root, String key) {
        if (!root.has(key) || root.isNull(key)) {
            return null;
        }
        return root.optJSONArray(key); // null si no es un array: se ignora
    }

    private static String requiredText(JSONObject o, String key) {
        if (o == null || !o.has(key) || o.isNull(key)) {
            return null;
        }
        String value = o.optString(key, null);
        if (value == null) {
            return null;
        }
        value = value.trim();
        return value.length() == 0 ? null : value;
    }

    private static long number(JSONObject o, String key, long fallback) {
        if (o == null || !o.has(key) || o.isNull(key)) {
            return fallback;
        }
        return o.optLong(key, fallback);
    }

    private static boolean flag(JSONObject o, String key) {
        if (o == null || !o.has(key) || o.isNull(key)) {
            return false;
        }
        return o.optBoolean(key, false);
    }

    /**
     * Calidad que viaja en la copia: siempre la válida del juego (1..5).
     *
     * <p>La importación descarta las filas con la calidad fuera de rango, así
     * que volcar el valor tal cual podía producir un respaldo que la propia app
     * era incapaz de restaurar: una fila antigua con {@code quality = 0}
     * (AlertRepository ya la recorta al leer) tumbaba la importación entera por
     * el recuento exacto. Se recorta al exportar, que es donde el dato todavía
     * se puede conservar (A-02).</p>
     */
    private static int copyQuality(int quality) {
        if (quality < 1) {
            return 1;
        }
        return quality > 5 ? 5 : quality;
    }

    /**
     * Unidades que viajan en la copia: al menos 1, que es lo que exige la
     * importación ({@code insertStock}/{@code insertSales} descartan las filas
     * con menos). Evita que una fila antigua inválida haga irreproducible la
     * copia (A-02).
     */
    private static int copyQuantity(int quantity) {
        return quantity < 1 ? 1 : quantity;
    }

    private static JSONArray exportOrders(SQLiteDatabase db) throws JSONException {
        JSONArray out = new JSONArray();
        Cursor c = null;
        try {
            c = db.query(Db.T_ORDERS, ORDERS_BACKUP_COLS, null, null,
                    null, null, "created_at ASC, _id ASC");
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                o.put("market", c.getString(1));
                o.put("itemId", c.getString(2));
                o.put("itemName", c.getString(3));
                o.put("quality", copyQuality(c.getInt(4)));
                o.put("basePrice", c.getLong(5));
                o.put("taxBp", c.getInt(6));
                o.put("priceWithTax", c.getLong(7));
                o.put("requested", c.getInt(8));
                o.put("received", c.getInt(9));
                o.put("createdAt", c.getLong(10));
                o.put("source", c.isNull(11) ? "manual" : c.getString(11));
                // Ciclo de vida 9.4.0: sin estos campos, restaurar una copia
                // convertía una orden cancelada en una abierta sin pérdida.
                o.put("status", c.isNull(12) ? OrderCycle.STATUS_OPEN : c.getString(12));
                o.put("gameId", c.isNull(13) ? "" : c.getString(13));
                o.put("feePaid", c.getLong(14));
                o.put("feeLost", c.getLong(15));
                o.put("closedAt", c.getLong(16));
                o.put("expiresAt", c.getLong(17));
                out.put(o);
            }
        } finally {
            closeQuietly(c);
        }
        return out;
    }

    private static JSONArray exportStock(SQLiteDatabase db) throws JSONException {
        JSONArray out = new JSONArray();
        Cursor c = null;
        try {
            c = db.query(Db.T_STOCK, STOCK_COLS, null, null,
                    null, null, "market ASC, item_id ASC, quality ASC, _id ASC");
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                o.put("market", c.getString(1));
                o.put("itemId", c.getString(2));
                o.put("itemName", c.getString(3));
                o.put("quality", copyQuality(c.getInt(4)));
                o.put("quantity", copyQuantity(c.getInt(5)));
                o.put("basePrice", c.getLong(6));
                o.put("priceWithTax", c.getLong(7));
                o.put("orderSale", c.getInt(8) != 0);
                out.put(o);
            }
        } finally {
            closeQuietly(c);
        }
        return out;
    }

    private static JSONArray exportSales(SQLiteDatabase db) throws JSONException {
        JSONArray out = new JSONArray();
        Cursor c = null;
        try {
            c = db.query(Db.T_SALES, SALES_COLS, null, null, null, null, "at ASC, _id ASC");
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                o.put("itemId", c.getString(1));
                o.put("itemName", c.getString(2));
                o.put("quality", copyQuality(c.getInt(3)));
                o.put("quantity", copyQuantity(c.getInt(4)));
                o.put("salePrice", c.getLong(5));
                o.put("netProfit", c.getLong(6));
                o.put("at", c.getLong(7));
                // Esquema 22: ciudad, modalidad, impuesto y origen de la venta.
                o.put("market", c.getString(8));
                o.put("kind", c.getString(9));
                o.put("taxBp", c.getInt(10));
                o.put("source", c.getString(11));
                out.put(o);
            }
        } finally {
            closeQuietly(c);
        }
        return out;
    }

    private static JSONArray exportPrices(SQLiteDatabase db) throws JSONException {
        JSONArray out = new JSONArray();
        Cursor c = null;
        try {
            c = db.query(Db.T_PRICES,
                    new String[]{"city", "item_id", "quality", "price", "updated_at"},
                    null, null, null, null, "city ASC, item_id ASC, quality ASC");
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                o.put("city", c.getString(0));
                o.put("itemId", c.getString(1));
                o.put("quality", copyQuality(c.getInt(2)));
                o.put("price", c.getLong(3));
                // Sin la fecha, al restaurar una copia todos los precios
                // aparecían como "sin datos" y se redescargaban enteros.
                o.put("updatedAt", c.getLong(4));
                out.put(o);
            }
        } finally {
            closeQuietly(c);
        }
        return out;
    }

    private static JSONArray exportFavorites(SQLiteDatabase db) throws JSONException {
        JSONArray out = new JSONArray();
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT item_id, market, quality, added_at FROM favorites"
                    + " ORDER BY added_at ASC", null);
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                o.put("itemId", c.getString(0));
                o.put("market", c.getString(1));
                o.put("quality", copyQuality(c.getInt(2)));
                o.put("addedAt", c.getLong(3));
                out.put(o);
            }
        } finally {
            closeQuietly(c);
        }
        return out;
    }

    private static JSONArray exportAlerts(SQLiteDatabase db) throws JSONException {
        JSONArray out = new JSONArray();
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT item_id, city, quality, direction, target, created_at"
                    + " FROM alerts ORDER BY created_at ASC", null);
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                o.put("itemId", c.getString(0));
                o.put("city", c.getString(1));
                o.put("quality", copyQuality(c.getInt(2)));
                o.put("direction", c.getString(3));
                o.put("target", c.getLong(4));
                o.put("createdAt", c.getLong(5));
                out.put(o);
            }
        } finally {
            closeQuietly(c);
        }
        return out;
    }

    /**
     * Trades (capturados y a mano). {@code dedupe} viaja para que el índice
     * único siga evitando duplicados tras restaurar la copia.
     */
    private static JSONArray exportTrades(SQLiteDatabase db) throws JSONException {
        JSONArray out = new JSONArray();
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT item_id, item_name, market, kind, price, quantity, at,"
                    + " dedupe, mode, source, quality FROM trades ORDER BY at ASC, _id ASC",
                    null);
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                o.put("itemId", c.getString(0));
                o.put("itemName", c.getString(1));
                o.put("market", c.getString(2));
                o.put("kind", c.getString(3));
                o.put("price", c.getLong(4));
                o.put("quantity", c.getInt(5));
                o.put("at", c.getLong(6));
                if (!c.isNull(7)) {
                    o.put("dedupe", c.getString(7));
                }
                // Modo (orden/directa) y origen (manual/captura) del esquema 22.
                o.put("mode", c.isNull(8) ? "" : c.getString(8));
                o.put("source", c.isNull(9) ? "manual" : c.getString(9));
                // Calidad: la página Operaciones la pinta en cada fila.
                o.put("quality", c.getInt(10));
                out.put(o);
            }
        } finally {
            closeQuietly(c);
        }
        return out;
    }

    /**
     * Órdenes de venta publicadas desde el Almacén ({@code sell_orders}).
     *
     * <p>Se exporta tal cual, incluidos {@code status} y {@code game_id}: al
     * restaurar, una orden abierta debe seguir abierta y seguir reconociéndose
     * por su identificador del juego.</p>
     */
    private static JSONArray exportSellOrders(SQLiteDatabase db) throws JSONException {
        JSONArray out = new JSONArray();
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT market, item_id, item_name, quality, listed, sold,"
                    + " base_price, tax_bp, fee_paid, fee_lost, cost_base_price,"
                    + " cost_price_with_tax, status, game_id, source, created_at,"
                    + " closed_at FROM sell_orders ORDER BY created_at ASC, _id ASC", null);
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                o.put("market", c.getString(0));
                o.put("itemId", c.getString(1));
                o.put("itemName", c.getString(2));
                o.put("quality", c.getInt(3));
                o.put("listed", c.getInt(4));
                o.put("sold", c.getInt(5));
                o.put("basePrice", c.getLong(6));
                o.put("taxBp", c.getInt(7));
                o.put("feePaid", c.getLong(8));
                o.put("feeLost", c.getLong(9));
                o.put("costBasePrice", c.getLong(10));
                o.put("costPriceWithTax", c.getLong(11));
                o.put("status", c.getString(12));
                o.put("gameId", c.getString(13));
                o.put("source", c.getString(14));
                o.put("createdAt", c.getLong(15));
                o.put("closedAt", c.getLong(16));
                out.put(o);
            }
        } finally {
            closeQuietly(c);
        }
        return out;
    }

    /** Libro de cargos ({@code fees}): cada tasa pagada o perdida. */
    private static JSONArray exportFees(SQLiteDatabase db) throws JSONException {
        JSONArray out = new JSONArray();
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT ref_type, ref_id, kind, amount, order_value, at"
                    + " FROM fees ORDER BY at ASC, _id ASC", null);
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                o.put("refType", c.getString(0));
                o.put("refId", c.getLong(1));
                o.put("kind", c.getString(2));
                o.put("amount", c.getLong(3));
                o.put("orderValue", c.getLong(4));
                o.put("at", c.getLong(5));
                out.put(o);
            }
        } finally {
            closeQuietly(c);
        }
        return out;
    }

    /**
     * Historial de cambios de precio ({@code price_log}). La importación lo
     * mete en una sola tanda nueva, así que {@code run_id} no viaja: es
     * interno y se recalcula al restaurar.
     */
    private static JSONArray exportPriceLog(SQLiteDatabase db) throws JSONException {
        JSONArray out = new JSONArray();
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT city, item_id, item_name, quality, old_price,"
                    + " new_price, at FROM price_log ORDER BY at ASC, _id ASC", null);
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                o.put("city", c.getString(0));
                o.put("itemId", c.getString(1));
                o.put("itemName", c.getString(2));
                o.put("quality", copyQuality(c.getInt(3)));
                o.put("oldPrice", c.getLong(4));
                o.put("newPrice", c.getLong(5));
                o.put("at", c.getLong(6));
                out.put(o);
            }
        } finally {
            closeQuietly(c);
        }
        return out;
    }

    /**
     * Sesiones de captura: resumen de cada sesión con su detalle ({@code rows})
     * anidado. Sin ellas, exportar + borrar + restaurar dejaba la pestaña
     * Captura vacía.
     */
    private static JSONArray exportCaptures(SQLiteDatabase db) throws JSONException {
        JSONArray out = new JSONArray();
        Cursor sessions = null;
        Cursor rows = null;
        try {
            sessions = db.rawQuery("SELECT _id, started_at, ended_at, offers, items, cities,"
                    + " trades FROM " + Db.T_CAPTURE_SESSIONS
                    + " ORDER BY started_at ASC, _id ASC", null);
            while (sessions.moveToNext()) {
                JSONObject session = new JSONObject();
                long sessionId = sessions.getLong(0);
                session.put("startedAt", sessions.getLong(1));
                session.put("endedAt", sessions.getLong(2));
                session.put("offers", sessions.getInt(3));
                session.put("items", sessions.getInt(4));
                session.put("cities", sessions.getInt(5));
                session.put("trades", sessions.getInt(6));
                JSONArray detail = new JSONArray();
                rows = db.rawQuery("SELECT item_id, item_name, city, offers, min_price,"
                        + " max_price, last_price FROM " + Db.T_CAPTURE_ITEMS
                        + " WHERE session_id = ? ORDER BY _id ASC",
                        idArgs(sessionId));
                while (rows.moveToNext()) {
                    JSONObject row = new JSONObject();
                    row.put("itemId", rows.getString(0));
                    row.put("itemName", rows.getString(1));
                    row.put("city", rows.getString(2));
                    row.put("offers", rows.getInt(3));
                    row.put("minPrice", rows.getLong(4));
                    row.put("maxPrice", rows.getLong(5));
                    row.put("lastPrice", rows.getLong(6));
                    detail.put(row);
                }
                rows.close();
                rows = null;
                session.put("rows", detail);
                out.put(session);
            }
        } finally {
            closeQuietly(rows);
            closeQuietly(sessions);
        }
        return out;
    }

    /** Trades de un respaldo; cada fila válida se inserta tal cual. */
    private static int insertTrades(SQLiteDatabase db, JSONArray arr) {
        int inserted = 0;
        long now = System.currentTimeMillis();
        // Claves de deduplicación ya presentes. Un respaldo de una base creada
        // antes de que existiera el índice UNIQUE puede traer la misma
        // operación dos veces: el CONFLICT_IGNORE la descarta y el recuento
        // exacto de importJson la tomaba por «fila ilegible» y tiraba el
        // respaldo entero. Una fila cuyo dedupe ya estaba cuenta como válida
        // (es la misma operación, no una pérdida de datos).
        java.util.HashSet<String> seenDedupe = new java.util.HashSet<String>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String itemName = requiredText(o, "itemName");
            String market = requiredText(o, "market");
            String kind = requiredText(o, "kind");
            if (itemName == null || market == null || kind == null) {
                continue;
            }
            long at = number(o, "at", now);
            if (at <= 0L) {
                at = now;
            }
            ContentValues v = new ContentValues();
            String itemId = requiredText(o, "itemId");
            if (itemId == null) {
                v.putNull("item_id");
            } else {
                v.put("item_id", itemId);
            }
            v.put("item_name", itemName);
            v.put("market", market);
            v.put("kind", kind);
            v.put("price", number(o, "price", 0L));
            v.put("quantity", (int) number(o, "quantity", 1L));
            v.put("at", at);
            String dedupe = requiredText(o, "dedupe");
            v.put("dedupe", dedupe);
            // Esquema 22: un respaldo anterior no trae estos campos y la fila
            // se restaura como manual, que es lo que era.
            String mode = requiredText(o, "mode");
            v.put("mode", mode == null ? "" : mode);
            String source = requiredText(o, "source");
            v.put("source", source == null ? "manual" : source);
            v.put("quality", (int) Math.max(0L, number(o, "quality", 0L)));
            if (dedupe != null && seenDedupe.contains(dedupe)) {
                inserted++; // repetida dentro del propio respaldo
                continue;
            }
            if (db.insertWithOnConflict("trades", null, v,
                    SQLiteDatabase.CONFLICT_IGNORE) >= 0L) {
                inserted++;
                if (dedupe != null) {
                    seenDedupe.add(dedupe);
                }
            } else if (dedupe != null && tradeWithDedupeExists(db, dedupe)) {
                // Ya estaba en la base (p. ej. restaurar sobre datos
                // existentes): la fila no se pierde, es la misma operación.
                inserted++;
                seenDedupe.add(dedupe);
            }
        }
        return inserted;
    }

    /** True si ya hay un trade capturado con esa clave de deduplicación. */
    private static boolean tradeWithDedupeExists(SQLiteDatabase db, String dedupe) {
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT 1 FROM trades WHERE dedupe = ? LIMIT 1",
                    new String[]{dedupe});
            return c.moveToFirst();
        } finally {
            closeQuietly(c);
        }
    }

    /**
     * Órdenes de venta de un respaldo.
     *
     * <p>Los campos que la tabla declara {@code NOT NULL} se completan con su
     * valor por defecto si el respaldo no los trae: una copia escrita por una
     * versión anterior no puede dejar la restauración a medias.</p>
     */
    private static int insertSellOrders(SQLiteDatabase db, JSONArray arr) {
        int inserted = 0;
        long now = System.currentTimeMillis();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String market = requiredText(o, "market");
            String itemName = requiredText(o, "itemName");
            if (market == null || itemName == null) {
                continue;
            }
            String itemId = requiredText(o, "itemId");
            String status = requiredText(o, "status");
            String gameId = requiredText(o, "gameId");
            String source = requiredText(o, "source");
            long createdAt = number(o, "createdAt", now);
            ContentValues v = new ContentValues();
            v.put("market", market);
            v.put("item_id", itemId == null ? "" : itemId);
            v.put("item_name", itemName);
            v.put("quality", (int) number(o, "quality", 0L));
            v.put("listed", (int) number(o, "listed", 0L));
            v.put("sold", (int) number(o, "sold", 0L));
            v.put("base_price", number(o, "basePrice", 0L));
            v.put("tax_bp", (int) number(o, "taxBp", 0L));
            v.put("fee_paid", number(o, "feePaid", 0L));
            v.put("fee_lost", number(o, "feeLost", 0L));
            v.put("cost_base_price", number(o, "costBasePrice", 0L));
            v.put("cost_price_with_tax", number(o, "costPriceWithTax", 0L));
            v.put("status", status == null ? "open" : status);
            v.put("game_id", gameId == null ? "" : gameId);
            v.put("source", source == null ? "manual" : source);
            v.put("created_at", createdAt > 0L ? createdAt : now);
            v.put("closed_at", number(o, "closedAt", 0L));
            if (db.insert("sell_orders", null, v) >= 0L) {
                inserted++;
            }
        }
        return inserted;
    }

    /** Libro de cargos de un respaldo: solo se escribe si el JSON lo trae. */
    private static int insertFees(SQLiteDatabase db, JSONArray arr) {
        int inserted = 0;
        long now = System.currentTimeMillis();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String refType = requiredText(o, "refType");
            String kind = requiredText(o, "kind");
            if (refType == null || kind == null) {
                continue;
            }
            long at = number(o, "at", now);
            ContentValues v = new ContentValues();
            v.put("ref_type", refType);
            v.put("ref_id", number(o, "refId", 0L));
            v.put("kind", kind);
            v.put("amount", number(o, "amount", 0L));
            v.put("order_value", number(o, "orderValue", 0L));
            v.put("at", at > 0L ? at : now);
            if (db.insert("fees", null, v) >= 0L) {
                inserted++;
            }
        }
        return inserted;
    }

    /**
     * Cuenta las filas de detalle que declara un respaldo de capturas, para
     * comprobar después que se escribieron todas.
     */
    private static int countCaptureRows(JSONArray sessions) {
        int total = 0;
        for (int i = 0; i < sessions.length(); i++) {
            JSONObject session = sessions.optJSONObject(i);
            if (session == null) {
                continue;
            }
            JSONArray rows = session.optJSONArray("rows");
            if (rows != null) {
                total += rows.length();
            }
        }
        return total;
    }

    /**
     * Sesiones de captura de un respaldo.
     *
     * @return {@code [sesiones insertadas, filas de detalle insertadas]}
     */
    private static int[] insertCaptures(SQLiteDatabase db, JSONArray arr) {
        int sessions = 0;
        int rows = 0;
        long now = System.currentTimeMillis();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            long startedAt = number(o, "startedAt", now);
            if (startedAt <= 0L) {
                startedAt = now;
            }
            ContentValues session = new ContentValues();
            session.put("started_at", startedAt);
            session.put("ended_at", Math.max(0L, number(o, "endedAt", 0L)));
            session.put("offers", Math.max(0L, number(o, "offers", 0L)));
            session.put("items", Math.max(0L, number(o, "items", 0L)));
            session.put("cities", Math.max(0L, number(o, "cities", 0L)));
            session.put("trades", Math.max(0L, number(o, "trades", 0L)));
            long sessionId;
            try {
                sessionId = db.insertOrThrow(Db.T_CAPTURE_SESSIONS, null, session);
            } catch (RuntimeException error) {
                AppLog.failure("Repository", "Repository#insertCaptures", error);
                continue;
            }
            sessions++;
            JSONArray detail = o.optJSONArray("rows");
            if (detail == null) {
                continue;
            }
            for (int k = 0; k < detail.length(); k++) {
                JSONObject row = detail.optJSONObject(k);
                if (row == null) {
                    continue;
                }
                String itemId = requiredText(row, "itemId");
                String city = requiredText(row, "city");
                if (itemId == null || city == null) {
                    continue;
                }
                ContentValues values = new ContentValues();
                values.put("session_id", sessionId);
                values.put("item_id", itemId);
                values.put("item_name", itemNameFor(db, row, itemId));
                values.put("city", city);
                values.put("offers", Math.max(0L, number(row, "offers", 0L)));
                values.put("min_price", Math.max(0L, number(row, "minPrice", 0L)));
                values.put("max_price", Math.max(0L, number(row, "maxPrice", 0L)));
                values.put("last_price", Math.max(0L, number(row, "lastPrice", 0L)));
                if (db.insert(Db.T_CAPTURE_ITEMS, null, values) >= 0L) {
                    rows++;
                }
            }
        }
        return new int[]{sessions, rows};
    }

    private static int insertFavorites(SQLiteDatabase db, JSONArray arr) {
        int inserted = 0;
        long now = System.currentTimeMillis();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String itemId = requiredText(o, "itemId");
            String market = requiredText(o, "market");
            if (itemId == null || market == null) {
                continue;
            }
            long qualityLong = number(o, "quality", 1L);
            if (qualityLong < 1L || qualityLong > 5L) {
                continue;
            }
            long addedAt = number(o, "addedAt", now);
            if (addedAt <= 0L) {
                addedAt = now;
            }
            ContentValues v = new ContentValues();
            v.put("item_id", itemId);
            v.put("market", market);
            v.put("quality", (int) qualityLong);
            v.put("added_at", addedAt);
            if (db.insertWithOnConflict("favorites", null, v,
                    SQLiteDatabase.CONFLICT_IGNORE) >= 0L) {
                inserted++;
            }
        }
        return inserted;
    }

    private static int insertAlerts(SQLiteDatabase db, JSONArray arr) {
        int inserted = 0;
        long now = System.currentTimeMillis();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String itemId = requiredText(o, "itemId");
            String city = requiredText(o, "city");
            String direction = requiredText(o, "direction");
            if (itemId == null || city == null || direction == null) {
                continue;
            }
            if (!"above".equals(direction) && !"below".equals(direction)) {
                continue;
            }
            long qualityLong = number(o, "quality", 1L);
            if (qualityLong < 1L || qualityLong > 5L) {
                continue;
            }
            long target = number(o, "target", -1L);
            if (target < 0L) {
                continue;
            }
            long createdAt = number(o, "createdAt", now);
            if (createdAt <= 0L) {
                createdAt = now;
            }
            ContentValues v = new ContentValues();
            v.put("item_id", itemId);
            v.put("city", city);
            v.put("quality", (int) qualityLong);
            v.put("direction", direction);
            v.put("target", target);
            v.put("created_at", createdAt);
            db.insert("alerts", null, v);
            inserted++;
        }
        return inserted;
    }

    private static int insertOrders(SQLiteDatabase db, JSONArray arr) {
        int inserted = 0;
        long now = System.currentTimeMillis();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String market = requiredText(o, "market");
            String itemId = requiredText(o, "itemId");
            if (market == null || itemId == null) {
                continue;
            }
            long qualityLong = number(o, "quality", 1L);
            if (qualityLong < 1L || qualityLong > 5L) {
                continue;
            }
            long requestedLong = number(o, "requested", 0L);
            if (requestedLong < 1L || requestedLong > Integer.MAX_VALUE) {
                continue;
            }
            long basePrice = number(o, "basePrice", 0L);
            if (basePrice < 0L) {
                continue;
            }
            long taxBpLong = number(o, "taxBp", 0L);
            if (taxBpLong < 0L || taxBpLong > 10000L) {
                continue;
            }
            int taxBp = (int) taxBpLong;
            // El impuesto se recalcula SIEMPRE con Tax.withTax y no se acepta
            // el campo del respaldo (B-02): es un dato derivado y una copia
            // corrupta o manipulada metía cifras falsas en el Resumen
            // (marketInvestment/warehouseInvestment). basePrice y taxBp ya
            // están validados; un precio enorme que desbordara la cuenta
            // descarta la fila en vez de tumbar la importación entera.
            long priceWithTax;
            try {
                priceWithTax = Tax.withTax(basePrice, taxBp);
            } catch (IllegalArgumentException outOfRange) {
                continue;
            }
            long receivedLong = number(o, "received", 0L);
            if (receivedLong < 0L) {
                receivedLong = 0L;
            }
            if (receivedLong > requestedLong) {
                receivedLong = requestedLong;
            }
            long createdAt = number(o, "createdAt", now);
            if (createdAt <= 0L) {
                createdAt = now;
            }
            ContentValues v = new ContentValues();
            v.put("market", market);
            v.put("item_id", itemId);
            v.put("item_name", itemNameFor(db, o, itemId));
            v.put("quality", (int) qualityLong);
            v.put("base_price", basePrice);
            v.put("tax_bp", taxBp);
            v.put("price_with_tax", priceWithTax);
            v.put("requested", (int) requestedLong);
            v.put("received", (int) receivedLong);
            v.put("created_at", createdAt);
            // Esquema 22: respaldos anteriores no traen el campo y la orden se
            // restaura como manual, que es lo que era.
            String source = requiredText(o, "source");
            v.put("source", source == null ? "manual" : source);
            // Ciclo de vida 9.4.0. Un respaldo anterior no trae estos campos:
            // la orden se restaura abierta, que es como estaba entonces.
            String status = requiredText(o, "status");
            v.put("status", OrderCycle.isKnownStatus(status)
                    ? status : OrderCycle.STATUS_OPEN);
            String gameId = requiredText(o, "gameId");
            v.put("game_id", gameId == null ? "" : gameId);
            long feePaid = Math.max(0L, number(o, "feePaid", 0L));
            long feeLost = Math.max(0L, number(o, "feeLost", 0L));
            if (feeLost > feePaid) {
                feeLost = feePaid;
            }
            v.put("fee_paid", feePaid);
            v.put("fee_lost", feeLost);
            v.put("closed_at", Math.max(0L, number(o, "closedAt", 0L)));
            v.put("expires_at", Math.max(0L, number(o, "expiresAt", 0L)));
            if (db.insert(Db.T_ORDERS, null, v) >= 0L) {
                inserted++;
            }
        }
        return inserted;
    }

    private static int insertStock(SQLiteDatabase db, JSONArray arr) {
        int inserted = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String market = requiredText(o, "market");
            String itemId = requiredText(o, "itemId");
            if (market == null || itemId == null) {
                continue;
            }
            long qualityLong = number(o, "quality", 1L);
            if (qualityLong < 1L || qualityLong > 5L) {
                continue;
            }
            long quantityLong = number(o, "quantity", -1L);
            if (quantityLong < 1L || quantityLong > Integer.MAX_VALUE) {
                continue;
            }
            long basePrice = number(o, "basePrice", 0L);
            if (basePrice < 0L) {
                continue;
            }
            long priceWithTax = number(o, "priceWithTax", basePrice);
            if (priceWithTax < 0L) {
                continue;
            }
            ContentValues v = new ContentValues();
            v.put("market", market);
            v.put("item_id", itemId);
            v.put("item_name", itemNameFor(db, o, itemId));
            v.put("quality", (int) qualityLong);
            v.put("quantity", (int) quantityLong);
            v.put("base_price", basePrice);
            v.put("price_with_tax", priceWithTax);
            v.put("order_sale", flag(o, "orderSale") ? 1 : 0);
            if (db.insert(Db.T_STOCK, null, v) >= 0L) {
                inserted++;
            }
        }
        return inserted;
    }

    private static int insertSales(SQLiteDatabase db, JSONArray arr) {
        int inserted = 0;
        long now = System.currentTimeMillis();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String itemId = requiredText(o, "itemId");
            if (itemId == null) {
                continue;
            }
            long qualityLong = number(o, "quality", 1L);
            if (qualityLong < 1L || qualityLong > 5L) {
                continue;
            }
            long quantityLong = number(o, "quantity", 0L);
            if (quantityLong < 1L || quantityLong > Integer.MAX_VALUE) {
                continue;
            }
            long salePrice = number(o, "salePrice", -1L);
            if (salePrice < 0L) {
                continue;
            }
            long netProfit = number(o, "netProfit", 0L); // puede ser negativo
            long at = number(o, "at", now);
            if (at <= 0L) {
                at = now;
            }
            ContentValues v = new ContentValues();
            v.put("item_id", itemId);
            v.put("item_name", itemNameFor(db, o, itemId));
            v.put("quality", (int) qualityLong);
            v.put("quantity", (int) quantityLong);
            v.put("sale_price", salePrice);
            v.put("net_profit", netProfit);
            v.put("at", at);
            // Campos del esquema 22: un respaldo anterior no los trae y la
            // venta se restaura como directa manual sin ciudad conocida.
            String market = requiredText(o, "market");
            v.put("market", market == null ? "" : market);
            String kind = requiredText(o, "kind");
            v.put("kind", kind == null ? "direct" : kind);
            v.put("tax_bp", (int) number(o, "taxBp", -1L));
            String source = requiredText(o, "source");
            v.put("source", source == null ? "manual" : source);
            if (db.insert(Db.T_SALES, null, v) >= 0L) {
                inserted++;
            }
        }
        return inserted;
    }

    private static int insertPrices(SQLiteDatabase db, JSONArray arr) {
        int inserted = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String city = requiredText(o, "city");
            String itemId = requiredText(o, "itemId");
            if (city == null || itemId == null) {
                continue;
            }
            long qualityLong = number(o, "quality", 1L);
            if (qualityLong < 1L || qualityLong > 5L) {
                continue;
            }
            long price = number(o, "price", -1L);
            if (price < 0L) {
                continue;
            }
            ContentValues v = new ContentValues();
            v.put("city", city);
            v.put("item_id", itemId);
            v.put("quality", (int) qualityLong);
            v.put("price", price);
            // La fecha viaja en el respaldo; si no viene (copia antigua) se
            // guarda 0 = «sin datos» (M-05). Antes se ponía la hora de la
            // importación: una copia vieja entraba marcada como recién
            // sincronizada y idsStaleFor() no la refrescaba nunca.
            v.put("updated_at", number(o, "updatedAt", 0L));
            if (db.insertWithOnConflict(Db.T_PRICES, null, v,
                    SQLiteDatabase.CONFLICT_REPLACE) >= 0L) {
                inserted++;
            }
        }
        return inserted;
    }

    private static int insertPriceLog(SQLiteDatabase db, JSONArray arr) {
        int inserted = 0;
        long now = System.currentTimeMillis();
        // La copia restaurada entra como una sola tanda: en la pestaña Captura
        // se ve como «la importación», no como cientos de cambios sueltos.
        long runId = newPriceRunId();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String city = requiredText(o, "city");
            String itemId = requiredText(o, "itemId");
            if (city == null || itemId == null) {
                continue;
            }
            long qualityLong = number(o, "quality", 1L);
            if (qualityLong < 1L || qualityLong > 5L) {
                continue;
            }
            long oldPrice = number(o, "oldPrice", 0L);
            long newPrice = number(o, "newPrice", -1L);
            if (oldPrice < 0L || newPrice < 0L) {
                continue;
            }
            long at = number(o, "at", now);
            if (at <= 0L) {
                at = now;
            }
            ContentValues v = new ContentValues();
            v.put("city", city);
            v.put("item_id", itemId);
            v.put("item_name", itemNameFor(db, o, itemId));
            v.put("quality", (int) qualityLong);
            v.put("old_price", oldPrice);
            v.put("new_price", newPrice);
            v.put("at", at);
            v.put("run_id", runId);
            if (db.insert(Db.T_PRICE_LOG, null, v) >= 0L) {
                inserted++;
            }
        }
        return inserted;
    }

    /**
     * Nombre para la caché: el del JSON, o el del catálogo, o el propio id si
     * el objeto no existe.
     */
    private static String itemNameFor(SQLiteDatabase db, JSONObject o, String itemId) {
        String name = requiredText(o, "itemName");
        if (name != null) {
            return name;
        }
        return resolveItemName(db, itemId);
    }

    /** Nombre del catálogo para un id; si no existe, el propio id. */
    static String resolveItemName(SQLiteDatabase db, String itemId) {
        Cursor c = null;
        try {
            c = db.query(Db.T_ITEMS, new String[]{"name"}, "item_id = ?",
                    new String[]{itemId}, null, null, null, "1");
            if (c.moveToFirst()) {
                String name = c.getString(0);
                if (name != null && name.length() > 0) {
                    return name;
                }
            }
            return itemId;
        } finally {
            closeQuietly(c);
        }
    }

    // ------------------------------------------------------------------
    // Mantenimiento
    // ------------------------------------------------------------------
    /**
     * Borra <b>solo los datos del usuario</b>: órdenes, almacén, ventas (y con
     * ellas el historial de ventas), en una única transacción.
     *
     * <p><b>Conserva</b> {@code prices} y {@code price_log}: son precios
     * sincronizados desde AODP y precios guardados a mano —datos de la API y
     * del catálogo, no del usuario— y volver a descargarlos cuesta red y
     * tiempo. Tampoco se tocan el catálogo de objetos (viene con la app) ni las
     * preferencias (premium y fecha de inicio): esas viven en
     * {@code SharedPreferences} y las reinicia la pantalla de Ajustes, no el
     * repositorio. El diálogo de confirmación avisa de que los precios se
     * conservan.</p>
     */
    public void resetAll() {
        acquireReader();
        try {
            resetAllLocked();
        } finally {
            releaseReader();
        }
    }

    /** Borrado con la conexión ya reservada; ver {@link #resetAll()}. */
    private void resetAllLocked() {
        // Mismo criterio que las escrituras de TradeRepository: si la conexión
        // se cerró en caliente o estaba ocupada, se reintenta con la actual.
        // Es un borrado idempotente, así que repetirlo es seguro.
        RuntimeException last = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            SQLiteDatabase db = db();
            try {
                db.beginTransaction();
                try {
                    db.delete(Db.T_ORDERS, null, null);
                    db.delete(Db.T_STOCK, null, null);
                    db.delete(Db.T_SALES, null, null);
                    // «Borrar todos los datos» borra de verdad todo lo que ha
                    // creado el usuario, no solo las tres tablas de dinero: antes
                    // dejaba trades, favoritos, avisos y las sesiones de captura,
                    // y la pantalla seguía avisando con datos viejos. Trades y
                    // capturas viajan en la copia JSON, así que exportar + borrar
                    // + restaurar ya no las pierde.
                    db.delete("trades", null, null);
                    db.delete("favorites", null, null);
                    db.delete("alerts", null, null);
                    db.delete(Db.T_CAPTURE_ITEMS, null, null);
                    db.delete(Db.T_CAPTURE_SESSIONS, null, null);
                    // Marcas de trabajo de la sincronización: se rehacen solas.
                    db.delete("price_checks", null, null);
                    // T_PRICES y T_PRICE_LOG se conservan, como dice el javadoc
                    // y el diálogo de confirmación (M-07): son datos de la API y
                    // del catálogo, no del usuario, y volver a descargarlos
                    // cuesta red y tiempo. Antes se borraba el histórico y la
                    // pantalla seguía prometiendo que se conservaba.
                    db.setTransactionSuccessful();
                } finally {
                    db.endTransaction();
                }
                return;
            } catch (android.database.sqlite.SQLiteDatabaseLockedException busy) {
                last = busy;
            } catch (android.database.sqlite.SQLiteTableLockedException busyTable) {
                last = busyTable;
            } catch (IllegalStateException closed) {
                last = closed;
            }
            if (attempt < 3) {
                Thread.yield();
            }
        }
        if (last != null) {
            throw last;
        }
    }

    // ------------------------------------------------------------------
    // Internos compartidos por más de un grupo.
    // Se quedan aquí como static package-private (regla de la división): si
    // se mudaran a un grupo, el otro tendría que duplicarlos.
    // ------------------------------------------------------------------

    /**
     * Precio guardado o -1 si no hay registro (0 es un precio válido).
     */
    static long readPrice(SQLiteDatabase db, String city, String itemId, int quality) {
        Cursor c = null;
        try {
            c = db.query(Db.T_PRICES, new String[]{"price"},
                    "city = ? AND item_id = ? AND quality = ?",
                    new String[]{city, itemId, Integer.toString(quality)},
                    null, null, null, "1");
            if (c.moveToFirst()) {
                return c.getLong(0);
            }
            return -1L;
        } finally {
            closeQuietly(c);
        }
    }

    /** Valores minimos para refrescar solo {@code updated_at}. */
    static ContentValues updatedAtValues(long at) {
        ContentValues values = new ContentValues(1);
        values.put("updated_at", at);
        return values;
    }

    /**
     * Upsert de precio + entrada de histórico si el valor cambia.
     * No abre transacción: la aprovecha quien la llame (así el precio anterior,
     * el nuevo y la entrada de {@code price_log} quedan en la misma).
     */
    static void writePrice(SQLiteDatabase db, String city, String itemId, String itemName,
                                   int quality, long price, long at, long runId) {
        long previous = readPrice(db, city, itemId, quality);
        if (previous == price) {
            // Mismo valor: sin historico, pero la fecha de la fila es nueva.
            db.update(Db.T_PRICES, updatedAtValues(at),
                    "city = ? AND item_id = ? AND quality = ?",
                    new String[]{city, itemId, Integer.toString(quality)});
            return;
        }
        ContentValues values = new ContentValues();
        values.put("city", city);
        values.put("item_id", itemId);
        values.put("quality", quality);
        values.put("price", price);
        values.put("updated_at", at);
        // UPSERT atómico (M-06): con SELECT + insertOrThrow, dos escritores del
        // mismo (city, item_id, quality) chocaban con el UNIQUE de prices y la
        // SQLiteConstraintException no la reintenta nadie, así que el precio se
        // perdía. CONFLICT_REPLACE reemplaza la fila (o la crea si no estaba)
        // dentro de la transacción que ya abre el llamador.
        db.insertWithOnConflict(Db.T_PRICES, null, values,
                SQLiteDatabase.CONFLICT_REPLACE);
        ContentValues log = new ContentValues();
        log.put("city", city);
        log.put("item_id", itemId);
        log.put("item_name", itemName == null || itemName.length() == 0 ? itemId : itemName);
        log.put("quality", quality);
        log.put("old_price", previous < 0L ? 0L : previous);
        log.put("new_price", price);
        log.put("at", at);
        log.put("run_id", runId < 0L ? 0L : runId);
        db.insertOrThrow(Db.T_PRICE_LOG, null, log);
        PriceRepository.trimPriceLog(db);
    }

    static String[] idArgs(long id) {
        return new String[]{Long.toString(id)};
    }

    static void closeQuietly(Cursor c) {
        if (c != null) {
            c.close();
        }
    }

    /** Texto recortado, o {@code null} si queda vacío (filtro ausente). */
    static String textOrNull(String text) {
        if (text == null) {
            return null;
        }
        String value = text.trim();
        return value.length() == 0 ? null : value;
    }

    /**
     * Medianoche local (00:00:00.000) del día de calendario de {@code millis},
     * en milisegundos. Usa la zona del dispositivo y respeta el cambio de hora.
     */
    private static long startOfLocalDay(long millis) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(millis);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }
}

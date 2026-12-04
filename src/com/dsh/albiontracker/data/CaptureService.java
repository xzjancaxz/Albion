package com.dsh.albiontracker.data;

import com.dsh.albiontracker.AppLog;
import com.dsh.albiontracker.R;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

/** Servicio en primer plano que mantiene viva la captura delegada. */
public final class CaptureService extends Service {

    private static final String CHANNEL = "capture";
    private static final int ID = 42;

    /**
     * Cada cuánto se vuelca lo capturado a la base.
     *
     * <p>Antes solo se guardaba en {@code onDestroy}: si el sistema mataba el
     * proceso (poca memoria, cierre desde recientes, Doze) la sesión entera se
     * perdía, y la lista de ofertas pendientes crecía sin tope.</p>
     */
    private static final long FLUSH_MS = 60_000L;

    /**
     * Espera máxima del volcado final en {@link #onDestroy()}.
     *
     * <p>Se espera desde el hilo principal, así que el tope es obligatorio: un
     * {@code join} sin límite daría ANR con una sesión grande. Con 1,5 s el
     * volcado habitual termina dentro; si no, el hilo sigue vivo y acaba el
     * trabajo igualmente.</p>
     */
    private static final long FINAL_FLUSH_WAIT_MS = 1500L;

    /** Hilo e tarea del volcado periódico. */
    private android.os.HandlerThread flushThread;
    private android.os.Handler flushHandler;
    private final Runnable flushTask = new Runnable() {
        @Override
        public void run() {
            final android.os.Handler handler = flushHandler;
            if (handler == null) {
                return;
            }
            saveOrders();
            saveTrades();
            // La sesión se vuelca en el mismo paso que los precios: lo que
            // enseña la pestaña Captura es lo que ya está escrito en la base.
            writeSession();
            handler.postDelayed(this, FLUSH_MS);
        }
    };

    /** Sesión de captura abierta en la base; 0 mientras no haya ninguna. */
    private long sessionId;

    /**
     * Repositorio de ESTA sesión de captura (MEDIO-03).
     *
     * <p>{@link Repository} fija el servidor en su constructor leyendo
     * Ajustes. Antes se creaba uno nuevo en cada volcado: si el usuario
     * cambiaba de servidor con la captura en marcha, los volcados siguientes
     * escribían en la base nueva mientras {@link #sessionId} seguía siendo de la
     * antigua (el detalle no se guardaba y la sesión vieja quedaba abierta). Se
     * crea al abrir la sesión y se reutiliza en todos los volcados; se cierra al
     * cerrar la sesión. Siempre se toca bajo {@link #FLUSH_LOCK}.</p>
     */
    private Repository sessionRepo;

    /**
     * Repositorio del servicio. Devuelve el de la sesión abierta y, si aún no
     * hay ninguno (captura sin sesión), crea uno de respaldo para no perder los
     * datos capturados. Quien llama ya tiene {@link #FLUSH_LOCK}.
     */
    private Repository repositoryLocked() {
        if (sessionRepo == null) {
            sessionRepo = new Repository(this);
        }
        return sessionRepo;
    }

    /** El servicio se está parando: no se abre ninguna sesión nueva. */
    private volatile boolean stopping;

    /**
     * Se avisa cuando el receptor se para solo (tope de bytes, error o socket
     * muerto): sin esto el servicio seguía en primer plano sin receptor.
     */
    private final CaptureReceiver.StopListener receiverStopped =
            new CaptureReceiver.StopListener() {
                @Override
                public void onReceiverStopped(long session) {
                    // Una captura nueva ya puede haber tomado el relevo: su
                    // generación manda y este aviso atrasado no debe pararla.
                    if (!com.dsh.albiontracker.data.CaptureReceiver
                            .isCurrentSession(session)) {
                        return;
                    }
                    AppLog.log("Captura",
                            "el receptor se paró solo: se detiene el servicio");
                    stopSelf();
                }
            };

    /** Trades guardados en esta sesión (el volcado los suma al resumen). */
    private int sessionTrades;

    /** Ofertas del último volcado del detalle; -1 fuerza el primero. */
    private int sessionOffersWritten = -1;

    /** Trades del último volcado del resumen; -1 fuerza el primero. */
    private int sessionTradesWritten = -1;

    /**
     * Nombre de objeto ya resuelto para el detalle de la sesión.
     *
     * <p>El flujo solo conoce ids; resolver el nombre contra el catálogo por
     * cada oferta abriría la base cientos de veces por volcado.</p>
     */
    private final java.util.Map<String, String> sessionNames =
            new java.util.HashMap<String, String>();

    /**
     * Abre la sesión de captura (una por arranque del servicio).
     *
     * <p>Va en el hilo del volcado porque abre la base y escribe: hacerlo en
     * el hilo principal del servicio daría un tirón al arrancar la captura.</p>
     */
    private final Runnable openSessionTask = new Runnable() {
        @Override
        public void run() {
            if (flushHandler == null) {
                return; // el servicio ya se está parando
            }
            synchronized (FLUSH_LOCK) {
                // «stopping» cierra la carrera con la parada: la tarea pudo
                // quedarse esperando el turno del volcado final y, al soltarlo,
                // abriría una sesión nueva después de haber cerrado la última.
                if (sessionId != 0L || stopping) {
                    return;
                }
                sessionNames.clear();
                sessionTrades = 0;
                sessionOffersWritten = -1;
                sessionTradesWritten = -1;
                Repository repo = sessionRepo;
                boolean created = false;
                if (repo == null) {
                    repo = new Repository(CaptureService.this);
                    created = true;
                }
                try {
                    sessionId = repo.beginCaptureSession();
                    // El servidor queda fijado aquí y este mismo repositorio se
                    // usa en todos los volcados de la sesión (MEDIO-03).
                    sessionRepo = repo;
                    com.dsh.albiontracker.AppLog.log("Captura",
                            "sesión de captura abierta #" + sessionId);
                } catch (RuntimeException error) {
                    if (created) {
                        repo.close();
                    }
                    com.dsh.albiontracker.AppLog.log("Captura",
                            "no se pudo abrir la sesión: " + error);
                }
            }
        }
    };

    public static void start(Context context) {
        Intent intent = new Intent(context, CaptureService.class);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (RuntimeException error) {
            // Android 12+ prohíbe arrancar un servicio en primer plano desde
            // segundo plano (ForegroundServiceStartNotAllowedException) y el
            // llamador no puede comprobarlo antes: se atrapa aquí. Antes se
            // arrancaba el receptor sin servicio: capturaba sin sesión, sin
            // volcado periódico y sin notificación. Ahora se degrada a captura
            // APAGADA: se registra el fallo y se para cualquier resto.
            AppLog.log("Captura",
                    "no se pudo arrancar el servicio en primer plano; captura apagada: "
                            + error);
            CaptureReceiver.stop();
        }
    }

    public static void stop(Context context) {
        context.stopService(new Intent(context, CaptureService.class));
    }

    @Override
    public void onDestroy() {
        // Lo primero: marcar que se está parando, para que la tarea que abre la
        // sesión no la reabra mientras se cierra (ver openSessionTask).
        stopping = true;
        stopPeriodicFlush();
        com.dsh.albiontracker.data.CaptureReceiver.setStopListener(null);
        com.dsh.albiontracker.data.CaptureReceiver.stop();
        // MEDIO-01 y MEDIO-02: el cierre NO se ejecuta en el hilo principal.
        // Antes writeSession() (transacción con hasta 4000 insertOrThrow) y
        // endSession() corrían aquí y el volcado final se lanzaba DESPUÉS: el
        // resumen se escribía sin los trades del último minuto (MEDIO-02) y el
        // hilo principal hacía SQLite (MEDIO-01). Ahora el mismo hilo final hace
        // todo EN ORDEN: primero trades/ofertas (que actualizan sessionTrades),
        // después el resumen y por último el cierre. Se espera de forma acotada
        // para no dar ANR; si el tope se agota, el hilo sigue y termina igual.
        final CaptureService self = this;
        Thread finalFlush = new Thread(new Runnable() {
            @Override
            public void run() {
                self.saveTrades();
                self.saveOrders();
                self.writeSession();
                self.endSession();
                self.logEvents();
            }
        }, "capture-flush-final");
        finalFlush.start();
        try {
            finalFlush.join(FINAL_FLUSH_WAIT_MS);
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        }
        if (finalFlush.isAlive()) {
            AppLog.log("Captura", "el volcado final sigue en curso tras "
                    + FINAL_FLUSH_WAIT_MS + " ms");
        }
        super.onDestroy();
    }

    /**
     * M-03 / Android 15+: el sistema limita los servicios en primer plano de
     * tipo {@code dataSync} (6 h acumuladas) y, al agotarse, llama aquí en vez
     * de cortar el servicio en silencio. Se avisa en la campana y se para;
     * {@link #onDestroy()} hace el volcado final acotado (SQLite no puede
     * tocarse desde el hilo principal).
     *
     * <p>El método existe desde API 35 y solo lo invoca el sistema en esas
     * versiones: en Android 8-14 no se llama y no hace falta comprobar SDK.</p>
     */
    @Override
    public void onTimeout(int startId, int fgsType) {
        AppLog.log("Captura", "Android detuvo la captura en segundo plano por tiempo"
                + " (tipo " + fgsType + "): se vuelca y se para");
        try {
            Context ui = com.dsh.albiontracker.ui.LocaleHelper.wrap(getApplicationContext());
            if (ui == null) {
                ui = this;
            }
            com.dsh.albiontracker.ui.Notices.init(ui);
            com.dsh.albiontracker.ui.Notices.add(
                    ui.getString(R.string.capture_notification_timeout_title),
                    ui.getString(R.string.capture_notification_timeout_detail), true);
        } catch (RuntimeException error) {
            AppLog.failure("CaptureService", "CaptureService#onTimeout", error);
        } finally {
            // Pase lo que pase hay que parar: stopSelf() dispara onDestroy(),
            // que hace el volcado final acotado.
            stopSelf();
        }
    }

    /** Serializa los volcados: el periódico y el final no deben solaparse. */
    private static final Object FLUSH_LOCK = new Object();

    /** Guarda las ofertas capturadas como precios de mercado. */
    private void logEvents() {
        try {
            // El interruptor «Registrar actividad» de Datos → Ajustes se leía
            // pero no lo miraba nadie: ahora decide de verdad si se escribe el
            // resumen de la sesión.
            if (!new Settings(this).recordActivity()) {
                return;
            }
            String summary = com.dsh.albiontracker.data.CaptureReceiver.stream().eventSummary();
            com.dsh.albiontracker.AppLog.log("Photon", "eventos="
                    + (summary.length() == 0 ? "ninguno" : summary));
            com.dsh.albiontracker.data.activity.ActivitySession activity =
                    com.dsh.albiontracker.data.CaptureReceiver.stream().activity();
            if (activity != null && !activity.isEmpty()) {
                com.dsh.albiontracker.AppLog.log("Actividad", "plata=" + activity.silver()
                        + " fama=" + activity.fameTotal()
                        + " recogido=" + activity.gatheredUnits()
                        + " botin=" + activity.lootUnits()
                        + " mobs=" + activity.mobs()
                        + " kills=" + activity.kills()
                        + " muertes=" + activity.deaths());
            }
        } catch (RuntimeException error) {
            AppLog.failure("CaptureService", "CaptureService#logEvents", error);
            // sin resumen
        }
    }

    private void saveOrders() {
        synchronized (FLUSH_LOCK) {
            saveOrdersLocked();
        }
    }

    /**
     * Guarda las operaciones de las cartas del mercado.
     *
     * <p>Antes esto era un formulario a mano; ahora sale de lo que el juego
     * manda al abrir el correo del mercado, sin teclear nada y sin enviar nada
     * a ningún sitio. Dos interruptores de Datos → Ajustes deciden:</p>
     * <ul>
     *   <li><b>Registrar operaciones del mercado</b> (9.4.0): cada carta se
     *       enruta a su orden (recibidas, vendidas, cancelada) o, si no hay
     *       coincidencia, se guarda como trade capturado.</li>
     *   <li><b>Registrar trades</b>: comportamiento anterior, solo trades.</li>
     * </ul>
     * <p>Con los dos apagados no se escribe nada. La captura corre en su propio
     * hilo: aquí no se toca la interfaz.</p>
     */
    private void saveTrades() {
        synchronized (FLUSH_LOCK) {
            saveTradesLocked();
        }
    }

    private void saveTradesLocked() {
        final com.dsh.albiontracker.data.photon.PcapStream stream =
                com.dsh.albiontracker.data.CaptureReceiver.stream();
        try {
            // Copia SIN vaciar la cola (SA1-03): si una carta falla, el resto
            // no se pierde. Solo se confirman las procesadas.
            java.util.List<com.dsh.albiontracker.data.mail.MailTrades.ParsedTrade> pending =
                    stream.pendingTrades();
            if (pending.isEmpty()) {
                return;
            }
            // Una sola lectura de Ajustes para toda la tanda (F5). El
            // interruptor «Registrar operaciones del mercado» manda: con él
            // encendido cada carta se enruta a la orden que corresponda
            // (unidades, cierre o cancelación) y solo se deja un trade legado
            // cuando no hay ninguna orden que cuadre. Con él apagado se
            // mantiene el registro de trades anterior. Con los dos apagados,
            // las cartas se descartan a propósito.
            Settings settings = new Settings(this);
            boolean operations = settings.recordMarketOperations();
            boolean trades = settings.recordTrades();
            if (!operations && !trades) {
                com.dsh.albiontracker.AppLog.debug("Trades",
                        "registro desactivado: " + pending.size() + " cartas descartadas");
                // Descartarlas es intencionado: no se reencolan en cada volcado.
                stream.confirmTrades(pending.size());
                return;
            }
            Repository repo = repositoryLocked();
            int saved = 0;
            int repeated = 0;
            int empty = 0;
            int confirmed = 0;
            try {
                for (int i = 0; i < pending.size(); i++) {
                    com.dsh.albiontracker.data.mail.MailTrades.ParsedTrade card =
                            pending.get(i);
                    if (operations) {
                        // El enrutado por tipo de carta vive en el
                        // repositorio: compra/venta completada, caducidad o
                        // trade legado si no hay coincidencia.
                        String name = itemName(repo, card.itemId);
                        if (repo.recordCapturedOperation(card, name)) {
                            saved++;
                        } else {
                            repeated++;
                        }
                    } else if (card.quantity <= 0) {
                        // Cartas de orden caducada sin nada llenado: el cliente
                        // de referencia tampoco las convierte en trade, y en la
                        // lista solo añadirían filas de «0 unidades».
                        empty++;
                    } else {
                        String name = itemName(repo, card.itemId);
                        if (repo.addCapturedTrade(card.itemId, name, card.market,
                                card.kind, card.unitPrice, card.quantity, card.at,
                                card.dedupe)) {
                            saved++;
                        } else {
                            repeated++;
                        }
                    }
                    confirmed++;
                }
            } finally {
                // Si una carta lanzó, las anteriores ya están escritas y las
                // siguientes siguen en la cola para el próximo volcado.
                stream.confirmTrades(confirmed);
            }
            com.dsh.albiontracker.AppLog.log("Trades", "cartas=" + saved
                    + " guardadas, " + repeated + " ya estaban, " + empty + " vacías");
            // Lo guardado en este volcado se suma al resumen de la sesión: la
            // pestaña Captura enseña cuántos trades entraron mientras estaba
            // capturando, no los que ya había.
            sessionTrades += saved;
        } catch (RuntimeException error) {
            com.dsh.albiontracker.AppLog.log("Trades", "error guardando trades: " + error);
        }
    }

    /** Nombre del objeto para la lista: el del catálogo si está, si no el id. */
    private static String itemName(Repository repo, String itemId) {
        try {
            Item item = repo.item(itemId);
            if (item != null) {
                String localized = item.localizedName();
                if (localized != null && localized.length() > 0) {
                    return localized;
                }
            }
        } catch (RuntimeException error) {
            AppLog.failure("CaptureService", "CaptureService#itemName", error);
            // sin catálogo se queda el id
        }
        return itemId;
    }

    private void saveOrdersLocked() {
        final com.dsh.albiontracker.data.photon.PcapStream stream =
                com.dsh.albiontracker.data.CaptureReceiver.stream();
        try {
            // Copia SIN vaciar la cola (SA1-03): si una escritura falla, el
            // resto de ofertas no se pierde; solo se confirman las procesadas.
            java.util.List<java.util.Map<String, Object>> orders = stream.pendingOrders();
            if (orders.isEmpty()) {
                return;
            }
            // Sin respaldo a la zona actual: si una oferta no trae ciudad se
            // descarta. Antes se caía en CaptureOffers.normalizeCity("") y el
            // precio se guardaba bajo la ciudad falsa «Mercado».
            final java.util.Set<String> cities = new java.util.LinkedHashSet<String>();
            Repository repo = repositoryLocked();
            int saved = 0;
            int confirmed = 0;
            // Un volcado del mercado es UNA tanda de precios: la pestaña
            // Captura los enseña juntos, no uno por uno.
            long priceRun = Repository.newPriceRunId();
            try {
                for (int i = 0; i < orders.size(); i++) {
                    java.util.Map<String, Object> order = orders.get(i);
                    Object itemValue = order.get("itemId");
                    String item = itemValue == null ? "" : String.valueOf(itemValue);
                    Object priceValue = order.get("price");
                    long price = priceValue instanceof Number
                            ? ((Number) priceValue).longValue() : 0L;
                    Object qualityValue = order.get("quality");
                    int quality = qualityValue instanceof Number
                            ? ((Number) qualityValue).intValue() : 1;
                    if (item.length() > 0 && price > 0L) {
                        Object cityValue = order.get("city");
                        String raw = cityValue == null
                                ? "" : String.valueOf(cityValue).trim();
                        if (raw.length() > 0) {
                            String place = CaptureOffers.normalizeCity(raw);
                            cities.add(place);
                            repo.setPrice(place, item,
                                    Math.max(1, Math.min(5, quality)), price, priceRun);
                            saved++;
                        }
                        // Sin ciudad no se inventa una: la oferta se descarta
                        // (PcapStream ya rechaza las zonas que no son ciudad
                        // de mercado).
                    }
                    confirmed++;
                }
            } finally {
                // Lo confirmado es lo ya escrito (o descartado a propósito);
                // lo que falle y lo que llegue mientras tanto se queda.
                stream.confirmOrders(confirmed);
            }
            com.dsh.albiontracker.AppLog.log("Photon", "precios guardados="
                    + saved + " ciudades=" + cities);
            // Aquí se escribía una línea en UploadsLog («Orders → Captura»)
            // para la antigua pestaña Subidas: no hay subidas a ningún sitio y
            // esa pestaña ya no existe, así que el volcado del resumen de la
            // sesión es lo que se guarda ahora (ver writeSession).
        } catch (RuntimeException error) {
            com.dsh.albiontracker.AppLog.log("Photon", "error guardando: " + error);
        }
    }

    /**
     * Vuelca el resumen de la sesión y su detalle por objeto + ciudad.
     *
     * <p>Las cuentas salen del flujo: {@link com.dsh.albiontracker.data.photon.PcapStream}
     * cuenta cada oferta en la ciudad en la que estaba el personaje cuando
     * llegó el paquete, que es un dato que el volcado ya no puede reconstruir.
     * El detalle se reescribe entero porque el acumulador guarda el total de la
     * sesión: volver a volcarla no suma dos veces. Aun así, el volcado se salta
     * si no hay ofertas ni trades nuevos (el detalle puede tener hasta 4000
     * filas y reinsertarlas cada minuto era trabajo inútil).</p>
     */
    private void writeSession() {
        synchronized (FLUSH_LOCK) {
            if (sessionId == 0L) {
                return;
            }
            try {
                com.dsh.albiontracker.data.photon.PcapStream stream =
                        com.dsh.albiontracker.data.CaptureReceiver.stream();
                // Premium detectado en los eventos (fama o plata): se guarda en
                // Ajustes para que el impuesto de venta use el valor real sin
                // que el usuario tenga que marcarlo a mano. No forma parte del
                // detalle, así que se aplica antes del control de cambios.
                Boolean premium = stream.activity().premiumKnown();
                if (premium != null) {
                    Settings settings = new Settings(this);
                    if (settings.isPremium() != premium.booleanValue()) {
                        settings.setPremium(premium.booleanValue());
                        com.dsh.albiontracker.AppLog.log("Captura",
                                "premium detectado: "
                                        + (premium.booleanValue() ? "sí" : "no"));
                    }
                }
                int offers = stream.offerCount();
                int trades = sessionTrades;
                if (offers == sessionOffersWritten && trades == sessionTradesWritten) {
                    // Nada nuevo desde el último volcado: no se borra ni se
                    // reinserta el detalle (hasta 4000 filas) cada minuto.
                    return;
                }
                int itemCount = stream.offerItemCount();
                int cityCount = stream.offerCityCount();
                java.util.List<CaptureOffers.Row> rows = stream.offerRows();
                java.util.List<CaptureSessionItem> items =
                        new java.util.ArrayList<CaptureSessionItem>(rows.size());
                Repository repo = repositoryLocked();
                for (int i = 0; i < rows.size(); i++) {
                    CaptureOffers.Row row = rows.get(i);
                    items.add(new CaptureSessionItem(sessionId, row.itemId(),
                            cachedItemName(repo, row.itemId()), row.city(),
                            row.offers(), row.minPrice(), row.maxPrice(),
                            row.lastPrice()));
                }
                repo.saveCaptureSession(sessionId, offers, itemCount, cityCount,
                        trades, items);
                sessionOffersWritten = offers;
                sessionTradesWritten = trades;
                com.dsh.albiontracker.AppLog.log("Captura", "sesión #" + sessionId
                        + " ofertas=" + offers
                        + " objetos=" + itemCount
                        + " ciudades=" + cityCount
                        + " trades=" + trades);
            } catch (RuntimeException error) {
                com.dsh.albiontracker.AppLog.log("Captura",
                        "error guardando el resumen de la sesión: " + error);
            }
        }
    }

    /** Nombre del objeto para el detalle: se resuelve una vez por sesión. */
    private String cachedItemName(Repository repo, String itemId) {
        String known = sessionNames.get(itemId);
        if (known != null) {
            return known;
        }
        String name = itemName(repo, itemId);
        sessionNames.put(itemId, name);
        return name;
    }

    /**
     * Cierra la sesión: deja de estar «en curso» con la hora de la parada y
     * cierra el repositorio fijado a ella.
     *
     * <p>Si esto no llegara a ejecutarse (proceso muerto), la fila se queda
     * con {@code ended_at = 0} y {@link Repository#beginCaptureSession} la
     * cierra al arrancar la captura siguiente.</p>
     */
    private void endSession() {
        synchronized (FLUSH_LOCK) {
            long id = sessionId;
            sessionId = 0L;
            sessionNames.clear();
            Repository repo = sessionRepo;
            sessionRepo = null;
            try {
                if (repo == null || id == 0L) {
                    return;
                }
                repo.endCaptureSession(id);
                com.dsh.albiontracker.AppLog.log("Captura", "sesión cerrada #" + id);
            } catch (RuntimeException error) {
                com.dsh.albiontracker.AppLog.log("Captura",
                        "no se pudo cerrar la sesión #" + id + ": " + error);
            } finally {
                if (repo != null) {
                    repo.close();
                }
            }
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            // El sistema rearma el servicio tras matar el proceso. Sin el
            // intent original no hay captura que reabrir: se registra y se
            // para, en vez de abrir sesión y receptor en el aire (SA1-02).
            AppLog.log("Captura",
                    "servicio rearmado sin intent: se detiene (no se reabre la captura)");
            stopSelf();
            return START_NOT_STICKY;
        }
        // M-21: este servicio corre sin Activity; el idioma de la app solo se
        // aplica en attachBaseContext, así que la notificación y el canal se
        // resuelven con un contexto envuelto (antes eran literales en español).
        Context ui = com.dsh.albiontracker.ui.LocaleHelper.wrap(getApplicationContext());
        if (ui == null) {
            ui = this;
        }
        createChannel(ui);
        Notification.Builder builder = new Notification.Builder(this, CHANNEL);
        builder.setContentTitle(ui.getString(R.string.capture_notification_title))
                .setContentText(ui.getString(R.string.capture_notification_text))
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setOngoing(true);
        // El servicio pasa a primer plano ANTES de arrancar el receptor: el
        // sistema exige startForeground en los primeros segundos y arrancar
        // primero la captura dejaba una ventana sin servicio en primer plano.
        // Se protege como en start(): Android 12+ puede rechazar el paso a
        // primer plano y una excepción aquí mataba el proceso.
        try {
            startForeground(ID, builder.build());
        } catch (RuntimeException error) {
            AppLog.log("Captura",
                    "no se pudo pasar a primer plano: se detiene el servicio: " + error);
            stopSelf();
            return START_NOT_STICKY;
        }
        com.dsh.albiontracker.data.CaptureReceiver.setStopListener(receiverStopped);
        if (!com.dsh.albiontracker.data.CaptureReceiver.isRunning()) {
            // Captura nueva: no se heredan ensamblados Photon a medio hacer de
            // una sesión anterior (cada uno reserva memoria).
            com.dsh.albiontracker.data.photon.PhotonDecoder.reset();
        }
        if (!com.dsh.albiontracker.data.CaptureReceiver.start(this)) {
            // Sin puerto no hay captura posible: se propaga el fallo (antes se
            // ignoraba y el servicio se quedaba vivo sin recibir nada).
            AppLog.log("Captura", "no se pudo escuchar el puerto de captura: "
                    + "se detiene el servicio");
            stopSelf();
            return START_NOT_STICKY;
        }
        startPeriodicFlush();
        // Variable local: onDestroy pudo parar el hilo de volcado entre
        // startForeground y este punto, y flushHandler ya sería null (NPE).
        final android.os.Handler handler = flushHandler;
        if (handler == null) {
            AppLog.log("Captura", "sin hilo de volcado: se detiene el servicio");
            stopSelf();
            return START_NOT_STICKY;
        }
        handler.post(openSessionTask);
        // START_STICKY rearmaba el servicio tras matar el proceso y lo abría
        // sin PCAPdroid capturando (SA1-02). Ahora solo se rearma con el
        // intent explícito del botón Capturar.
        return START_NOT_STICKY;
    }

    /** Arranca el volcado periódico (idempotente). */
    private void startPeriodicFlush() {
        if (flushThread != null) {
            return;
        }
        flushThread = new android.os.HandlerThread("capture-flush");
        flushThread.start();
        flushHandler = new android.os.Handler(flushThread.getLooper());
        flushHandler.postDelayed(flushTask, FLUSH_MS);
    }

    /** Para el volcado periódico sin ejecutar el que estuviera en curso. */
    private void stopPeriodicFlush() {
        if (flushHandler != null) {
            flushHandler.removeCallbacks(flushTask);
            flushHandler = null;
        }
        if (flushThread != null) {
            flushThread.quitSafely();
            flushThread = null;
        }
    }

    private void createChannel(Context ui) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationManager manager =
                (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) {
            return;
        }
        // createNotificationChannel actualiza el nombre de un canal existente,
        // así que también se corrige el de las instalaciones antiguas.
        NotificationChannel channel = new NotificationChannel(CHANNEL,
                ui.getString(R.string.capture_notification_channel),
                NotificationManager.IMPORTANCE_LOW);
        manager.createNotificationChannel(channel);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}

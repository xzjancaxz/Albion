package com.dsh.albiontracker.data;

import com.dsh.albiontracker.AppLog;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Cliente de la API pública de precios de Albion Online Data Project (AODP).
 *
 * <p>Endpoint usado:
 * {@code GET https://west.albion-online-data.com/api/v2/stats/prices/{ids}
 * ?locations={ciudad}&qualities={1..5}}. Admite hasta 100 {@code item_id} por
 * petición, así que los lotes mayores se parten automáticamente. Un precio 0
 * significa "sin dato" y se conserva tal cual: decidir qué hacer con él es
 * cosa de quien consume las cotizaciones.</p>
 *
 * <p>Para no disparar el límite del servidor, entre lote y lote se espera
 * {@value #BATCH_DELAY_MS} ms. Si un lote responde HTTP 429 o 5xx se reintenta
 * con espera creciente (2 s y 4 s, hasta {@value #MAX_ATTEMPTS} intentos; la
 * cabecera {@code Retry-After}, si viene en segundos, sustituye a la espera
 * fija) y, si aun así falla, se cuenta en {@link #lastFailedBatches()}, se
 * activa un <b>cooldown global estático</b> de {@value #COOLDOWN_MS} ms durante
 * el cual cualquier {@link #fetch} nuevo lanza {@code ERR_HTTP "rate limit"}
 * sin tocar la red, y se sigue con el resto de lotes (así una categoría grande
 * no pierde los que sí llegaron).</p>
 *
 * <p>Cada {@link #fetch} abre y cierra sus propias conexiones y flujos. La
 * instancia guarda solo el contador de lotes fallidos del último {@code fetch}:
 * se crea una por sincronización y se usa desde un único hilo de fondo. No usa
 * lambdas ni streams (Java 8 sin desugaring) y lanza {@link PriceApiException}
 * con un código estable, nunca IOException.</p>
 */
public final class PriceApi {

    /** Serie histórica de un objeto en una ciudad. */
    public static final class History {
        public long[] times = new long[0];
        public long[] prices = new long[0];
    }


    /** Host por defecto (servidor West, el de Europa). */
    private static final String DEFAULT_HOST = "west.albion-online-data.com";

    /**
     * Hosts de AODP que la app puede usar. Es la lista real de servidores que
     * ofrece Ajustes (West, East, Europe); cualquier otro valor se ignora, así
     * que una preferencia corrupta o manipulada no puede redirigir las
     * peticiones con precios a un host ajeno.
     */
    private static final Set<String> HOSTS = java.util.Collections.unmodifiableSet(
            new LinkedHashSet<String>(java.util.Arrays.asList(
                    DEFAULT_HOST,
                    "east.albion-online-data.com",
                    "europe.albion-online-data.com")));

    /** Host activo según el servidor elegido en Ajustes. */
    private static volatile String host = DEFAULT_HOST;

    /**
     * Host fijado a ESTA instancia, que es el de la pasada (MEDIO-07).
     *
     * <p>Antes cada lote llamaba a {@code base()}, que releía el static: si el
     * usuario cambiaba de servidor con una sincronización en marcha, los lotes
     * siguientes iban al host nuevo y se guardaban en la base vieja. Ahora la
     * instancia captura el host al crearse (o recibe uno explícito) y todos sus
     * lotes van al mismo servidor. El static queda solo como valor por defecto
     * para los constructores que no reciben host (la UI de precios sueltos).</p>
     */
    private final String apiHost;

    /** Usa el host configurado en este momento en Ajustes. */
    public PriceApi() {
        this.apiHost = checkedHost(host);
    }

    /** Usa un host concreto, sin depender del static (una pasada). */
    public PriceApi(String value) {
        this.apiHost = checkedHost(value);
    }

    /** Host válido de la lista blanca, o el de por defecto. */
    private static String checkedHost(String value) {
        if (value == null || value.trim().length() == 0) {
            return DEFAULT_HOST;
        }
        String candidate = value.trim();
        return HOSTS.contains(candidate) ? candidate : DEFAULT_HOST;
    }

    private String baseForThis() {
        return "https://" + apiHost + "/api/v2/stats/prices/";
    }

    private String historyBaseForThis() {
        return "https://" + apiHost + "/api/v2/stats/history/";
    }

    /**
     * Cambia el host de la API.
     *
     * <p>Solo se aceptan los dominios de {@link #HOSTS}. Un valor nulo, vacío o
     * desconocido se ignora y se registra: el host anterior sigue valiendo, de
     * modo que el valor por defecto nunca se pierde.</p>
     */
    public static void setHost(String value) {
        if (value == null || value.length() == 0) {
            return;
        }
        String candidate = value.trim();
        if (!HOSTS.contains(candidate)) {
            AppLog.log("PriceApi", "host ignorado (fuera de la lista blanca): " + value);
            return;
        }
        host = candidate;
    }

    public static String host() {
        return host;
    }

    public static String base() {
        return "https://" + host + "/api/v2/stats/prices/";
    }

    public static String historyBase() {
        return "https://" + host + "/api/v2/stats/history/";
    }

    public static String goldUrl(int count, int scale) {
        return "https://" + host + "/api/v2/stats/gold?count=" + count
                + "&time-scale=" + scale;
    }

    /* Base del histórico de precios. */


    /** Máximo de ids por petición que admite el endpoint. */
    private static final int MAX_IDS = 100;

    /** Pausa entre lotes consecutivos, para respetar el límite del servidor (ms). */
    private static final long BATCH_DELAY_MS = 350L;

    /** Espera base antes de reintentar un lote limitado o caído (ms); crece al doble. */
    private static final long RETRY_DELAY_MS = 2000L;

    /** Tope de la espera entre reintentos (ms). */
    private static final long MAX_RETRY_DELAY_MS = 8000L;

    /** Intentos totales por lote ante HTTP 429 o 5xx (el primero incluido). */
    private static final int MAX_ATTEMPTS = 3;

    /** Pausa global tras agotar los reintentos de un lote (ms). */
    private static final long COOLDOWN_MS = 60000L;

    /**
     * Tope de la cabecera {@code Retry-After} que se respeta tal cual (s). Un
     * valor mayor se acota para no dejar la sincronización colgada.
     */
    private static final long MAX_RETRY_AFTER_SECONDS = 120L;

    /**
     * Instante (ms) hasta el que ninguna descarga nueva debe tocar la red. Es
     * estático a propósito: lo fija una sincronización y frena a las demás.
     */
    private static volatile long cooldownUntil;

    /** Código de "demasiadas peticiones" (no está en HttpURLConnection). */
    private static final int HTTP_TOO_MANY_REQUESTS = 429;

    private static final int CONNECT_TIMEOUT_MS = 8000;
    private static final int READ_TIMEOUT_MS = 10000;

    /**
     * Tamaño máximo de una respuesta (8 MB). Un lote de 100 ids con cinco
     * calidades ocupa unos cientos de KB; por encima de esto la respuesta es
     * anómala (o el {@code Content-Length} viene mentido) y no se carga en
     * memoria: se aborta con {@link PriceApiException}.
     */
    private static final long MAX_BODY_BYTES = 8L * 1024L * 1024L;

    /** Saltos de redirección que se siguen, cada uno validado (MEDIO-06). */
    private static final int MAX_REDIRECTS = 2;

    /** Filtro por defecto: las cinco calidades del juego. */
    private static final String DEFAULT_QUALITIES = "1,2,3,4,5";

    /**
     * Lotes que se quedaron sin datos tras agotar los reintentos en el último
     * {@link #fetch}. Se reinicia al empezar cada descarga.
     */
    private int lastFailedBatches;

    /** Cotización de un objeto en una ciudad y calidad. */
    public static final class Quote {

        public final String itemId;
        public final String city;
        public final int quality;
        public final long sellMin;
        public final long sellMax;
        public final long buyMin;
        public final long buyMax;

        /**
         * Fecha ISO de la oferta de venta más barata tal cual la manda AODP
         * ({@code "2026-11-17T14:20:00"}); vacía si no hay dato.
         */
        public final String sellMinDate;

        /**
         * Fecha ISO de la orden de compra más alta tal cual la manda AODP;
         * vacía si no hay dato.
         */
        public final String buyMaxDate;

        public Quote(String itemId, String city, int quality,
                     long sellMin, long sellMax, long buyMin, long buyMax) {
            this(itemId, city, quality, sellMin, sellMax, buyMin, buyMax, "", "");
        }

        public Quote(String itemId, String city, int quality,
                     long sellMin, long sellMax, long buyMin, long buyMax,
                     String sellMinDate, String buyMaxDate) {
            this.itemId = itemId;
            this.city = city;
            this.quality = quality;
            this.sellMin = sellMin;
            this.sellMax = sellMax;
            this.buyMin = buyMin;
            this.buyMax = buyMax;
            this.sellMinDate = safeDate(sellMinDate);
            this.buyMaxDate = safeDate(buyMaxDate);
        }

        /**
         * AODP manda {@code "0001-01-01T00:00:00"} cuando no hay dato: se
         * normaliza a cadena vacía y el resto se conserva tal cual.
         */
        private static String safeDate(String value) {
            if (value == null) {
                return "";
            }
            String trimmed = value.trim();
            if (trimmed.length() == 0 || trimmed.startsWith("0001-01-01")) {
                return "";
            }
            return trimmed;
        }

        public String itemId() {
            return itemId;
        }

        public String city() {
            return city;
        }

        public int quality() {
            return quality;
        }

        public long sellMin() {
            return sellMin;
        }

        public long sellMax() {
            return sellMax;
        }

        public long buyMin() {
            return buyMin;
        }

        public long buyMax() {
            return buyMax;
        }

        /** Fecha ISO de {@code sellMin}; vacía si la API no la trae. */
        public String sellMinDate() {
            return sellMinDate;
        }

        /** Fecha ISO de {@code buyMax}; vacía si la API no la trae. */
        public String buyMaxDate() {
            return buyMaxDate;
        }

        /**
         * Precio de referencia: la oferta de venta más barata y, si no hay,
         * la orden de compra más alta. 0 si la API no trae dato.
         *
         * <p>Se centraliza aquí para que el botón de actualización y el
         * precargado del diálogo elijan siempre el mismo número.</p>
         */
        public long price() {
            if (sellMin > 0L) {
                return sellMin;
            }
            return buyMax > 0L ? buyMax : 0L;
        }
    }

    /**
     * Aviso de avance entre lotes. Se invoca desde el mismo hilo que llamó a
     * {@link #fetch(List, String, String, Progress)}, nunca desde el principal.
     */
    public interface Progress {

        /**
         * @param done  lotes terminados (con o sin datos, incluidos los fallidos)
         * @param total lotes totales de esta descarga
         */
        void onBatch(int done, int total);
    }

    /*
     * Descarga las cotizaciones de {@code itemIds} en una ciudad y calidad.
     *
     * @param itemIds  ids del catálogo; nulos o vacíos se ignoran y los
     *                 repetidos se piden una sola vez
     * @param city     ciudad ({@code Black Market} incluido)
     * @param qualities {@code "1"}..{@code "5"} o {@code "1,2,3,4,5"}; vacío
     *                 usa las cinco
     * @return lista de cotizaciones, posiblemente vacía; nunca {@code null}
     * @throws PriceApiException si falla la red, la respuesta HTTP o el JSON
     */
    /**
     * Histórico de precios (AODP {@code /stats/history}): medias por hora o día.
     *
     * @param scale 1 = por horas, 24 = por días
     */
    public History fetchHistory(String itemId, String city, int quality, int scale) {
        History out = new History();
        if (itemId == null || city == null) {
            return out;
        }
        java.net.HttpURLConnection connection = null;
        java.io.InputStream in = null;
        try {
            String url = historyBaseForThis() + java.net.URLEncoder.encode(itemId, "UTF-8")
                    + "?locations=" + java.net.URLEncoder.encode(city, "UTF-8")
                    + "&qualities=" + Math.max(1, Math.min(5, quality))
                    + "&time-scale=" + (scale > 1 ? 24 : 1);
            connection = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(12000);
            // MEDIO-06: no se delegan redirecciones en el cliente; una
            // respuesta 3xx se descarta (el histórico se queda vacío) en vez de
            // saltar a un host que no pasó la lista blanca.
            connection.setInstanceFollowRedirects(false);
            if (connection.getResponseCode() != java.net.HttpURLConnection.HTTP_OK) {
                return out;
            }
            in = connection.getInputStream();
            org.json.JSONArray array = new org.json.JSONArray(readStream(in));
            if (array.length() == 0) {
                return out;
            }
            org.json.JSONObject first = array.optJSONObject(0);
            org.json.JSONArray data = first == null ? null : first.optJSONArray("data");
            if (data == null || data.length() == 0) {
                return out;
            }
            java.util.ArrayList<Long> times = new java.util.ArrayList<Long>();
            java.util.ArrayList<Long> prices = new java.util.ArrayList<Long>();
            java.text.SimpleDateFormat iso =
                    new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss");
            iso.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            for (int i = 0; i < data.length(); i++) {
                org.json.JSONObject row = data.optJSONObject(i);
                if (row == null) {
                    continue;
                }
                long price = row.optLong("avg_price");
                if (price <= 0L) {
                    continue;
                }
                long at = 0L;
                try {
                    at = iso.parse(row.optString("timestamp")).getTime();
                } catch (Exception error) {
                    AppLog.failure("PriceApi", "PriceApi#fetchHistory", error);
                    at = 0L;
                }
                times.add(Long.valueOf(at));
                prices.add(Long.valueOf(price));
            }
            out.times = new long[times.size()];
            out.prices = new long[prices.size()];
            for (int i = 0; i < times.size(); i++) {
                out.times[i] = times.get(i).longValue();
                out.prices[i] = prices.get(i).longValue();
            }
        } catch (Exception error) {
            com.dsh.albiontracker.AppLog.log("PriceApi",
                    "historial de oro falló: " + error);
            return out;
        } finally {
            try {
                if (in != null) {
                    in.close();
                }
            } catch (Exception error) {
                AppLog.failure("PriceApi", "PriceApi#fetchHistory", error);
                // nada
            }
            if (connection != null) {
                connection.disconnect();
            }
        }
        return out;
    }

    public List<Quote> fetch(List<String> itemIds, String city, String qualities)
            throws PriceApiException {
        return fetch(itemIds, city, qualities, null);
    }

    /**
     * Igual que {@link #fetch(List, String, String)} pero pidiendo <b>varios
     * mercados en la misma petición</b> ({@code locations=A,B,C}).
     *
     * <p>AODP admite la lista de localizaciones separada por comas, así que los
     * ocho mercados de la app caben en una sola llamada por lote de ids: baja
     * el número de peticiones ~8 veces (de ~900 a ~110 en el catálogo entero) y
     * con ello el tiempo y el riesgo de que AODP corte por ritmo.</p>
     */
    public List<Quote> fetchMarkets(List<String> itemIds, List<String> cities,
                                    String qualities) throws PriceApiException {
        return fetchMarkets(itemIds, cities, qualities, null);
    }

    /** Igual que {@link #fetchMarkets(List, List, String)} con aviso de avance. */
    public List<Quote> fetchMarkets(List<String> itemIds, List<String> cities,
                                    String qualities, Progress progress)
            throws PriceApiException {
        StringBuilder locations = new StringBuilder();
        if (cities != null) {
            for (int i = 0; i < cities.size(); i++) {
                String city = cities.get(i) == null ? "" : cities.get(i).trim();
                if (city.length() == 0) {
                    continue;
                }
                if (locations.length() > 0) {
                    locations.append(',');
                }
                locations.append(encode(city));
            }
        }
        if (locations.length() == 0) {
            throw new PriceApiException(PriceApiException.ERR_PARSE, "ciudades vacías");
        }
        return fetchWithLocations(itemIds, locations.toString(), qualities, progress);
    }

    /**
     * Igual que {@link #fetch(List, String, String)} informando del avance lote
     * a lote con {@code progress} (puede ser {@code null}). Los lotes que
     * agotan sus reintentos no abortan la descarga: se cuentan en
     * {@link #lastFailedBatches()} y se devuelven solo los que sí llegaron.
     *
     * <p>Si hay un cooldown activo ({@link #inCooldown()}) no se toca la red:
     * se lanza {@code ERR_HTTP "rate limit"} de inmediato.</p>
     */
    public List<Quote> fetch(List<String> itemIds, String city, String qualities,
                             Progress progress)
            throws PriceApiException {
        String location = city == null ? "" : city.trim();
        if (location.length() == 0) {
            throw new PriceApiException(PriceApiException.ERR_PARSE, "ciudad vacía");
        }
        return fetchWithLocations(itemIds, encode(location), qualities, progress);
    }

    /** Cuerpo común: {@code locations} ya codificado (una ciudad o varias). */
    private List<Quote> fetchWithLocations(List<String> itemIds, String locations,
                                           String qualities, Progress progress)
            throws PriceApiException {
        lastFailedBatches = 0;
        if (inCooldown()) {
            throw new PriceApiException(PriceApiException.ERR_HTTP, "rate limit");
        }
        List<String> ids = cleanIds(itemIds);
        if (ids.isEmpty()) {
            return new ArrayList<Quote>();
        }
        String qualityFilter = qualities == null || qualities.trim().length() == 0
                ? DEFAULT_QUALITIES : qualities.trim();

        int totalBatches = (ids.size() + MAX_IDS - 1) / MAX_IDS;
        List<Quote> out = new ArrayList<Quote>(ids.size());
        int batch = 0;
        for (int start = 0; start < ids.size(); start += MAX_IDS, batch++) {
            if (inCooldown()) {
                // Un lote anterior agotó los reintentos: no se sigue golpeando
                // al servidor y los que faltan cuentan como fallidos.
                lastFailedBatches += totalBatches - batch;
                break;
            }
            if (batch > 0) {
                pause(BATCH_DELAY_MS);
                if (Thread.currentThread().isInterrupted()) {
                    break; // descarga cancelada: se devuelve lo ya descargado
                }
            }
            int end = start + MAX_IDS;
            if (end > ids.size()) {
                end = ids.size();
            }
            List<String> slice = new ArrayList<String>(ids.subList(start, end));
            List<Quote> quotes = fetchBatch(slice, locations, qualityFilter);
            if (quotes == null) {
                lastFailedBatches++;
            } else {
                out.addAll(quotes);
            }
            if (progress != null) {
                progress.onBatch(batch + 1, totalBatches);
            }
        }
        return out;
    }

    /** Lotes que se perdieron en el último {@link #fetch} (0 si no falló ninguno). */
    public int lastFailedBatches() {
        return lastFailedBatches;
    }

    /**
     * ¿Está activo el cooldown global? Mientras dure, {@link #fetch} lanza
     * {@code ERR_HTTP "rate limit"} sin abrir ninguna conexión.
     */
    public static boolean inCooldown() {
        return System.currentTimeMillis() < cooldownUntil;
    }

    /** Milisegundos que quedan de cooldown (0 si no hay ninguno activo). */
    public static long cooldownRemainingMs() {
        long remaining = cooldownUntil - System.currentTimeMillis();
        return remaining > 0L ? remaining : 0L;
    }

    // ------------------------------------------------------------------
    // Internos: petición HTTP
    // ------------------------------------------------------------------

    /**
     * Descarga un lote. Ante HTTP 429 o 5xx reintenta hasta
     * {@value #MAX_ATTEMPTS} intentos totales con espera creciente (2 s y 4 s;
     * {@code Retry-After} en segundos manda si viene). Al agotar los intentos
     * activa el cooldown global y devuelve {@code null}; cualquier otro código
     * de error aborta la descarga.
     *
     * @return cotizaciones del lote, o {@code null} si se agotaron los
     *         reintentos (queda contabilizado en {@link #lastFailedBatches()})
     */
    private List<Quote> fetchBatch(List<String> batch, String locations, String qualities)
            throws PriceApiException {
        String url = buildUrl(batch, locations, qualities);
        long waitMs = 0L;
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            if (attempt > 0) {
                pause(waitMs > 0L ? waitMs : retryDelayMs(attempt));
                if (Thread.currentThread().isInterrupted()) {
                    return null;
                }
            }
            HttpResult response = request(url);
            if (response.status == HttpURLConnection.HTTP_OK) {
                return parse(response.body);
            }
            boolean retryable = response.status == HTTP_TOO_MANY_REQUESTS
                    || response.status >= 500;
            if (!retryable) {
                throw new PriceApiException(PriceApiException.ERR_HTTP,
                        "HTTP " + response.status + " en " + url);
            }
            // Solo se reaprovecha el Retry-After del último intento.
            waitMs = response.retryAfterMs;
        }
        // 429/503 persistentes: pausa global para no insistir con más lotes.
        cooldownUntil = System.currentTimeMillis() + COOLDOWN_MS;
        return null;
    }

    /** Espera del reintento {@code attempt} (1 = 2 s, 2 = 4 s, 3 = 8 s). */
    private static long retryDelayMs(int attempt) {
        long delay = RETRY_DELAY_MS << (attempt - 1);
        return delay > MAX_RETRY_DELAY_MS ? MAX_RETRY_DELAY_MS : delay;
    }

    /** Respuesta HTTP cruda: código, cuerpo (solo con 200) y Retry-After (ms). */
    private static final class HttpResult {

        final int status;
        final String body;
        final long retryAfterMs;

        HttpResult(int status, String body, long retryAfterMs) {
            this.status = status;
            this.body = body;
            this.retryAfterMs = retryAfterMs;
        }
    }

    /**
     * Descarga un lote con redirecciones desactivadas (MEDIO-06).
     *
     * <p>{@link HttpURLConnection} sigue los 3xx por defecto, así que la
     * allowlist solo habría validado la URL inicial: un 302 podía llevar la
     * petición a otro host (o a {@code http://}). Aquí se desactiva y cada
     * {@code Location} se valida con {@code urlProblem} antes de pedirla;
     * como mucho se siguen {@value #MAX_REDIRECTS} saltos.</p>
     */
    private static HttpResult request(String url) throws PriceApiException {
        String current = url;
        for (int hop = 0; ; hop++) {
            HttpURLConnection connection = null;
            InputStream stream = null;
            try {
                connection = (HttpURLConnection) new URL(current).openConnection();
                connection.setRequestMethod("GET");
                connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
                connection.setReadTimeout(READ_TIMEOUT_MS);
                connection.setUseCaches(false);
                connection.setInstanceFollowRedirects(false);
                connection.setRequestProperty("Accept", "application/json");
                connection.setRequestProperty("User-Agent", "AlbionTracker/4.0");

                int status = connection.getResponseCode();
                if (isRedirect(status)) {
                    String location = connection.getHeaderField("Location");
                    if (hop >= MAX_REDIRECTS) {
                        throw new PriceApiException(PriceApiException.ERR_NETWORK,
                                "demasiadas redirecciones en " + current);
                    }
                    if (location == null || location.trim().length() == 0) {
                        throw new PriceApiException(PriceApiException.ERR_NETWORK,
                                "redirección sin destino en " + current);
                    }
                    java.net.URL next = new java.net.URL(new java.net.URL(current),
                            location.trim());
                    String problem = urlProblem(next);
                    if (problem != null) {
                        throw new PriceApiException(PriceApiException.ERR_NETWORK,
                                "redirección rechazada: " + problem);
                    }
                    current = next.toString();
                    continue;
                }
                if (status != HttpURLConnection.HTTP_OK) {
                    // El código lo decide fetchBatch: 429/5xx se reintentan.
                    return new HttpResult(status, null,
                            parseRetryAfter(connection.getHeaderField("Retry-After")));
                }
                // Content-Length puede venir mentido o no venir: el límite real se
                // aplica al leer, en readStream.
                long declared = connection.getContentLengthLong();
                if (declared > MAX_BODY_BYTES) {
                    throw new PriceApiException(PriceApiException.ERR_NETWORK,
                            "respuesta demasiado grande: " + declared + " bytes en " + current);
                }
                stream = connection.getInputStream();
                return new HttpResult(status, readStream(stream), 0L);
            } catch (IOException error) {
                throw new PriceApiException(PriceApiException.ERR_NETWORK,
                        error.toString(), error);
            } finally {
                closeQuietly(stream);
                if (connection != null) {
                    connection.disconnect();
                }
            }
        }
    }

    /** ¿Es un código de redirección HTTP? */
    private static boolean isRedirect(int status) {
        return status == HttpURLConnection.HTTP_MOVED_PERM
                || status == HttpURLConnection.HTTP_MOVED_TEMP
                || status == HttpURLConnection.HTTP_SEE_OTHER
                || status == 307
                || status == 308;
    }

    /**
     * Valida esquema, credenciales, puerto y host de una URL de la API.
     *
     * @return {@code null} si se puede pedir; si no, el motivo
     */
    private static String urlProblem(java.net.URL url) {
        if (url == null) {
            return "URL vacía";
        }
        if (!"https".equalsIgnoreCase(url.getProtocol())) {
            return "solo se acepta https (era " + url.getProtocol() + ")";
        }
        if (url.getUserInfo() != null) {
            return "la URL no puede llevar credenciales";
        }
        int port = url.getPort();
        if (port != -1 && port != url.getDefaultPort()) {
            return "puerto no permitido: " + port;
        }
        String value = url.getHost();
        if (value == null || !HOSTS.contains(value.toLowerCase(java.util.Locale.ROOT))) {
            return "host no permitido: " + value;
        }
        return null;
    }

    /**
     * {@code Retry-After} en segundos a milisegundos (0 si falta, no es un
     * entero positivo o es una fecha HTTP, que AODP no usa).
     */
    private static long parseRetryAfter(String value) {
        String text = value == null ? "" : value.trim();
        if (text.length() == 0) {
            return 0L;
        }
        try {
            long seconds = Long.parseLong(text);
            if (seconds <= 0L) {
                return 0L;
            }
            if (seconds > MAX_RETRY_AFTER_SECONDS) {
                seconds = MAX_RETRY_AFTER_SECONDS;
            }
            return seconds * 1000L;
        } catch (NumberFormatException error) {
            AppLog.failure("PriceApi", "PriceApi#parseRetryAfter", error);
            return 0L;
        }
    }

    /**
     * Lee el cuerpo completo de la respuesta con un tope de {@value #MAX_BODY_BYTES}
     * bytes; una respuesta mayor (o un {@code Content-Length} falso) se aborta
     * en lugar de cargarse entera en memoria.
     */
    private static String readStream(InputStream stream) throws IOException, PriceApiException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(16384);
        byte[] chunk = new byte[8192];
        int read;
        long total = 0L;
        while ((read = stream.read(chunk)) > 0) {
            total += read;
            if (total > MAX_BODY_BYTES) {
                throw new PriceApiException(PriceApiException.ERR_NETWORK,
                        "respuesta demasiado grande (> " + MAX_BODY_BYTES + " bytes)");
            }
            buffer.write(chunk, 0, read);
        }
        return new String(buffer.toByteArray(), "UTF-8");
    }

    // ------------------------------------------------------------------
    // Internos: JSON
    // ------------------------------------------------------------------

    private static List<Quote> parse(String body) throws PriceApiException {
        final JSONArray array;
        try {
            array = new JSONArray(body == null ? "" : body);
        } catch (JSONException error) {
            throw new PriceApiException(PriceApiException.ERR_PARSE,
                    "respuesta JSON inválida", error);
        }
        List<Quote> out = new ArrayList<Quote>(array.length());
        for (int i = 0; i < array.length(); i++) {
            JSONObject row = array.optJSONObject(i);
            if (row == null) {
                continue;
            }
            String itemId = text(row, "item_id");
            String city = text(row, "city");
            if (itemId == null || city == null) {
                continue;
            }
            int quality = row.optInt("quality", 1);
            if (quality < 1 || quality > 5) {
                continue;
            }
            out.add(new Quote(itemId, city, quality,
                    row.optLong("sell_price_min", 0L),
                    row.optLong("sell_price_max", 0L),
                    row.optLong("buy_price_min", 0L),
                    row.optLong("buy_price_max", 0L),
                    text(row, "sell_price_min_date"),
                    text(row, "buy_price_max_date")));
        }
        return out;
    }

    private static String text(JSONObject row, String key) {
        if (!row.has(key) || row.isNull(key)) {
            return null;
        }
        String value = row.optString(key, null);
        if (value == null) {
            return null;
        }
        value = value.trim();
        return value.length() == 0 ? null : value;
    }

    // ------------------------------------------------------------------
    // Internos: utilidades
    // ------------------------------------------------------------------

    private String buildUrl(List<String> batch, String locations, String qualities)
            throws PriceApiException {
        String base = baseForThis();
        StringBuilder url = new StringBuilder(base.length() + 256);
        url.append(base);
        for (int i = 0; i < batch.size(); i++) {
            if (i > 0) {
                url.append(',');
            }
            url.append(encode(batch.get(i)));
        }
        // locations llega ya codificado: una ciudad o varias separadas por coma.
        url.append("?locations=").append(locations);
        url.append("&qualities=").append(encode(qualities));
        return url.toString();
    }

    private static String encode(String value) throws PriceApiException {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (UnsupportedEncodingException error) {
            throw new PriceApiException(PriceApiException.ERR_PARSE,
                    "UTF-8 no disponible", error);
        }
    }

    /**
     * Espera en el hilo de fondo sin propagar la interrupción como error: una
     * cancelación (pantalla cerrada) solo se marca para que el bucle corte en
     * la siguiente comprobación.
     */
    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        }
    }

    /** Ids recortados, sin vacíos y sin repetir, conservando el orden. */
    private static List<String> cleanIds(List<String> itemIds) {
        List<String> out = new ArrayList<String>();
        if (itemIds == null) {
            return out;
        }
        Set<String> seen = new LinkedHashSet<String>();
        for (int i = 0; i < itemIds.size(); i++) {
            String id = itemIds.get(i);
            if (id == null) {
                continue;
            }
            String trimmed = id.trim();
            if (trimmed.length() == 0 || !seen.add(trimmed)) {
                continue;
            }
            out.add(trimmed);
        }
        return out;
    }

    private static void closeQuietly(InputStream stream) {
        if (stream == null) {
            return;
        }
        try {
            stream.close();
        } catch (IOException error) {
            AppLog.failure("PriceApi", "PriceApi#closeQuietly", error);
            // Cerrar en finally: un fallo del close no oculta el resultado.
        }
    }
}

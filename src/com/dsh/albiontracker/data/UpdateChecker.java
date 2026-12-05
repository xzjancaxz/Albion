package com.dsh.albiontracker.data;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Comprueba si hay una versión nueva publicada en GitHub Releases.
 *
 * <p>El repositorio es público, así que la consulta no lleva token ni envía
 * datos del usuario: solo descarga el JSON de la última release y compara la
 * etiqueta con la versión instalada. La descarga del APK y la apertura del
 * instalador las hace {@code UpdatePrompt}; aquí no se descarga ni se instala
 * nada.</p>
 */
public final class UpdateChecker {

    /** Repositorio del proyecto en GitHub. */
    public static final String REPO = "xzjancaxz/Albion";

    private static final String API =
            "https://api.github.com/repos/" + REPO + "/releases/latest";

    /**
     * Tamaño máximo que se acepta del JSON de la release (8 MB). Una respuesta
     * gigante o un {@code Content-Length} falso no puede llenar la memoria.
     */
    private static final long MAX_BODY_BYTES = 8L * 1024L * 1024L;

    /** Saltos de redirección que se siguen, cada uno validado (MEDIO-06). */
    private static final int MAX_REDIRECTS = 2;

    private UpdateChecker() {
    }

    /** Última versión publicada. */
    public static final class Update {
        /** Versión sin la «v» del tag, p. ej. {@code 8.40.0}. */
        public final String version;
        /** Notas de la release (puede venir vacío). */
        public final String notes;
        /**
         * URL del APK adjunto; si la release no trae APK, la de la release.
         * Sin APK no se puede descargar: quien la use debe mirar {@link #hasApk}.
         */
        public final String downloadUrl;
        /** Página de la release en GitHub. */
        public final String htmlUrl;
        /** {@code true} si la release trae un APK adjunto descargable. */
        public final boolean hasApk;
        /**
         * SHA-256 del APK tal y como lo publica GitHub ({@code sha256:…} o hex),
         * o vacío si la release no lo trae. Se usa para verificar la descarga.
         */
        public final String sha256;
        /** Tamaño del APK en bytes, o {@code 0} si la release no lo publica. */
        public final long size;

        /**
         * Construye una actualización. Público también para reconstruir la
         * última versión guardada en preferencias entre arranques.
         */
        public Update(String version, String notes, String downloadUrl, String htmlUrl,
                      boolean hasApk, String sha256, long size) {
            this.version = version;
            this.notes = notes == null ? "" : notes;
            this.downloadUrl = downloadUrl == null ? "" : downloadUrl;
            this.htmlUrl = htmlUrl == null ? "" : htmlUrl;
            this.hasApk = hasApk;
            this.sha256 = sha256 == null ? "" : sha256;
            this.size = Math.max(0L, size);
        }
    }

    /**
     * Descarga la última release.
     *
     * @return la release, o {@code null} si no hay ninguna o la respuesta no
     *         es válida
     * @throws IOException si no hay red o GitHub no responde
     */
    public static Update fetch() throws IOException {
        HttpURLConnection connection = null;
        try {
            String url = API;
            // MEDIO-06: las redirecciones no las sigue el cliente. Un 3xx podía
            // llevar la consulta a otro host (o a http://) saltándose la
            // allowlist; aquí se valida cada Location antes de pedirla.
            for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
                connection = (HttpURLConnection) new URL(url).openConnection();
                connection.setConnectTimeout(8000);
                connection.setReadTimeout(8000);
                connection.setInstanceFollowRedirects(false);
                connection.setRequestProperty("User-Agent", "AlbionTracker");
                connection.setRequestProperty("Accept", "application/vnd.github+json");
                int code = connection.getResponseCode();
                if (isRedirect(code)) {
                    String location = connection.getHeaderField("Location");
                    java.net.URL next = location == null || location.trim().length() == 0
                            ? null : new java.net.URL(new java.net.URL(url), location.trim());
                    String problem = redirectProblem(next);
                    disconnect(connection);
                    connection = null;
                    if (problem != null) {
                        throw new IOException("redirección rechazada: " + problem);
                    }
                    if (hop >= MAX_REDIRECTS) {
                        throw new IOException("demasiadas redirecciones");
                    }
                    url = next.toString();
                    continue;
                }
                if (code != 200) {
                    return null;
                }
                // Content-Length puede venir mentido o no venir; el límite real
                // se aplica al leer, abajo.
                if (connection.getContentLengthLong() > MAX_BODY_BYTES) {
                    throw new IOException("respuesta de la release demasiado grande: "
                            + connection.getContentLengthLong() + " bytes");
                }
                return parseRelease(read(connection.getInputStream()));
            }
            return null;
        } finally {
            disconnect(connection);
        }
    }

    /** ¿Es un código de redirección HTTP? */
    private static boolean isRedirect(int code) {
        return code == HttpURLConnection.HTTP_MOVED_PERM
                || code == HttpURLConnection.HTTP_MOVED_TEMP
                || code == HttpURLConnection.HTTP_SEE_OTHER
                || code == 307
                || code == 308;
    }

    /**
     * Valida el destino de una redirección: solo https y solo los hosts de
     * GitHub que usa la API/descarga. Devuelve el motivo del rechazo o
     * {@code null} si se puede seguir.
     */
    private static String redirectProblem(java.net.URL url) {
        if (url == null) {
            return "redirección sin destino";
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
        String host = url.getHost();
        if (host == null || !(host.equalsIgnoreCase("api.github.com")
                || host.equalsIgnoreCase("github.com"))) {
            return "host no permitido: " + host;
        }
        return null;
    }

    /** Convierte el JSON de la release en {@link Update}, o {@code null}. */
    private static Update parseRelease(String json) {
        try {
            org.json.JSONObject root = new org.json.JSONObject(json);
            String version = normalize(root.optString("tag_name", ""));
            if (version.length() == 0) {
                return null;
            }
            String html = root.optString("html_url", "");
            String apk = "";
            String digest = "";
            long apkSize = 0L;
            org.json.JSONArray assets = root.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    org.json.JSONObject asset = assets.optJSONObject(i);
                    if (asset == null) {
                        continue;
                    }
                    String name = asset.optString("name", "");
                    if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".apk")) {
                        apk = asset.optString("browser_download_url", "");
                        // GitHub publica el SHA-256 ("sha256:…") y el tamaño del
                        // adjunto; el descargador los exige si están presentes.
                        digest = asset.optString("digest", "");
                        apkSize = asset.optLong("size", 0L);
                        break;
                    }
                }
            }
            boolean hasApk = apk.length() > 0;
            return new Update(version, root.optString("body", ""),
                    hasApk ? apk : html, html, hasApk,
                    hasApk ? digest : "", hasApk ? apkSize : 0L);
        } catch (org.json.JSONException error) {
            return null;
        }
    }

    private static void disconnect(HttpURLConnection connection) {
        if (connection != null) {
            connection.disconnect();
        }
    }

    private static String read(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            long total = 0L;
            while ((read = in.read(buffer)) > 0) {
                total += read;
                if (total > MAX_BODY_BYTES) {
                    // Se corta aquí: no se sigue cargando una respuesta enorme.
                    throw new IOException("respuesta de la release demasiado grande (> "
                            + MAX_BODY_BYTES + " bytes)");
                }
                out.write(buffer, 0, read);
            }
            return out.toString("UTF-8");
        } finally {
            in.close();
        }
    }

    /** Quita la «v» inicial del tag y espacios. */
    public static String normalize(String tag) {
        if (tag == null) {
            return "";
        }
        String value = tag.trim();
        if (value.length() > 0 && (value.charAt(0) == 'v' || value.charAt(0) == 'V')) {
            value = value.substring(1).trim();
        }
        return value;
    }

    /**
     * ¿La versión publicada es más nueva que la instalada?
     *
     * @param current versión instalada, p. ej. {@code 8.39.0}
     * @param candidate versión publicada, p. ej. {@code 8.40.0}
     */
    public static boolean isNewer(String current, String candidate) {
        int[] have = parts(current);
        int[] next = parts(candidate);
        for (int i = 0; i < 3; i++) {
            if (next[i] != have[i]) {
                return next[i] > have[i];
            }
        }
        return false;
    }

    /**
     * ¿Hay que avisar de una actualización disponible?
     *
     * <p>Es la misma regla que usa el aviso, separada para poder probarla sin
     * {@code Context}: una versión vacía o ausente nunca cuenta como
     * actualización, y la instalada no se anuncia a sí misma.</p>
     *
     * @param current   versión instalada, p. ej. {@code 9.4.1}
     * @param candidate versión publicada, p. ej. {@code 9.4.2} o {@code ""}
     * @return {@code true} solo si {@code candidate} supera a {@code current}
     */
    public static boolean isAvailable(String current, String candidate) {
        if (candidate == null) {
            return false;
        }
        String normalized = normalize(candidate);
        return normalized.length() > 0 && isNewer(current, normalized);
    }

    private static int[] parts(String value) {
        int[] out = new int[]{0, 0, 0};
        if (value == null) {
            return out;
        }
        String[] chunks = value.trim().split("\\.");
        for (int i = 0; i < 3 && i < chunks.length; i++) {
            try {
                out[i] = Integer.parseInt(chunks[i].trim());
            } catch (NumberFormatException wrong) {
                out[i] = 0;
            }
        }
        return out;
    }
}

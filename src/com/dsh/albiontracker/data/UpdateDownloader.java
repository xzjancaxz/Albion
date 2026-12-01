package com.dsh.albiontracker.data;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.net.Uri;
import android.os.Build;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/**
 * Descarga del APK de una actualización dentro de la app y apertura del
 * instalador.
 *
 * <p>El APK se guarda en la caché interna ({@code cache/updates/}) y se instala
 * con un {@link FileProvider}: no hace falta el gestor de descargas ni abrir el
 * navegador. Al terminar la instalación, {@link #cleanup(Context)} borra el
 * archivo (lo llama {@code BootReceiver} al recibir {@code MY_PACKAGE_REPLACED}).</p>
 *
 * <p>La URL no es de fiar: sale del JSON de la release. Antes de descargar se
 * exige https y un host de GitHub (allowlist exacta), y se valida cada salto de
 * redirección en lugar de dejárselas a {@link HttpURLConnection}. Al terminar se
 * comprueba que el archivo sea un APK (ZIP), que no esté vacío ni pase de
 * 200 MB, que el tamaño case con {@code Content-Length} y, si el llamador
 * aporta un SHA-256 o un tamaño esperados, que coincidan. Si algo falla se
 * borra el archivo parcial y no se entrega nada a {@code onDone}.</p>
 *
 * <p>La release se lee con {@link UpdateChecker}, que ya expone el SHA-256 y el
 * tamaño del adjunto; {@link #download(String, File, String, long, Listener)}
 * los exige cuando vienen en el JSON.</p>
 */
public final class UpdateDownloader {

    /** Autoridad del FileProvider declarado en el manifiesto. */
    public static final String AUTHORITY = "com.dsh.albiontracker.updates";

    private static final String DIR = "updates";

    /** Tope de tamaño del APK; por encima se descarta la descarga. */
    private static final long MAX_APK_BYTES = 200L * 1024L * 1024L;

    /** Redirecciones que se siguen, cada una validada antes de pedirla. */
    private static final int MAX_REDIRECTS = 5;

    /**
     * Hosts desde los que se acepta el APK. Se comparan exactos: ni
     * {@code github.com.evil.com} ni {@code otro.github.com} están aquí.
     *
     * <p>GitHub redirige las descargas de assets a
     * {@code release-assets.githubusercontent.com} (antes lo hacía a
     * {@code objects.githubusercontent.com}); si falta el host del salto, la
     * descarga se rechaza antes de empezar y la app no puede actualizarse.</p>
     */
    private static final String[] ALLOWED_HOSTS = {
            "github.com",
            "api.github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com",
            "github-releases.githubusercontent.com",
            "raw.githubusercontent.com",
    };

    private UpdateDownloader() {
    }

    /** Recibe el avance de la descarga en el hilo que la lanza. */
    public interface Listener {
        /**
         * @param percent 0-100, o -1 si el servidor no dijo el tamaño
         */
        void onProgress(int percent, long done, long total);

        void onDone(File apk);

        void onError(String message);
    }

    /** Carpeta de los APK descargados (se crea si no existe). */
    public static File dir(Context context) {
        File directory = new File(context.getCacheDir(), DIR);
        if (!directory.exists()) {
            directory.mkdirs();
        }
        return directory;
    }

    /** Borra los APK que quedaron de descargas anteriores. */
    public static void cleanup(Context context) {
        if (context == null) {
            return;
        }
        try {
            File[] files = dir(context).listFiles();
            if (files == null) {
                return;
            }
            for (int i = 0; i < files.length; i++) {
                files[i].delete();
            }
        } catch (RuntimeException error) {
            com.dsh.albiontracker.AppLog.failure("Update", "UpdateDownloader#cleanup", error);
        }
    }

    /**
     * Descarga el APK. Bloquea: hay que llamarlo desde un hilo de datos.
     *
     * @return el archivo descargado, o {@code null} si falló
     */
    public static File download(String url, File destination, Listener listener) {
        return download(url, destination, null, -1L, listener);
    }

    /**
     * Descarga el APK validando origen y contenido.
     *
     * <p>La URL inicial y cada redirección deben ser https y apuntar a un host
     * de la allowlist de GitHub, sin credenciales en la URL y sin puertos no
     * estándar. El archivo descargado debe ser un APK (ZIP), no puede estar
     * vacío ni pasar de 200 MB, y debe llegar completo según
     * {@code Content-Length}. Ante cualquier fallo se borra el archivo y se
     * avisa por {@link Listener#onError(String)}.</p>
     *
     * @param expectedSha256 SHA-256 del APK en hex (mayúsculas o minúsculas,
     *        con prefijo {@code sha256:} opcional), o {@code null}/vacío si el
     *        servidor no lo publica; en ese caso no se comprueba
     * @param expectedSize tamaño exacto en bytes, o un valor {@code <= 0} si no
     *        se conoce
     * @return el archivo descargado, o {@code null} si falló
     */
    public static File download(String url, File destination, String expectedSha256,
                                long expectedSize, Listener listener) {
        String failure;
        try {
            failure = fetch(url, destination, expectedSha256, expectedSize, listener);
        } catch (IOException error) {
            failure = error.getMessage() == null ? "error de red" : error.getMessage();
        }
        if (failure == null) {
            if (listener != null) {
                listener.onDone(destination);
            }
            return destination;
        }
        discard(destination);
        if (listener != null) {
            listener.onError(failure);
        }
        return null;
    }

    /** El instalador se abrió con el APK descargado. */
    public static final int INSTALL_OK = 0;
    /** Falló la preparación (APK ausente, firma distinta o error al abrir). */
    public static final int INSTALL_ERROR = 1;
    /** No hay ningún instalador del sistema visible para el MIME del APK. */
    public static final int INSTALL_NO_INSTALLER = 2;

    /**
     * Abre el instalador de Android con el APK descargado.
     *
     * <p>Antes comprueba que el APK es de esta app y que está firmado con la
     * misma clave que la instalada (Android lo exigiría igualmente al instalar;
     * así se rechaza antes de abrir el instalador).</p>
     *
     * @return {@link #INSTALL_OK} si se abrió; si no, el motivo para que la
     *         pantalla pueda avisar de verdad al usuario
     */
    public static int install(Activity activity, File apk) {
        if (activity == null || apk == null || !apk.exists() || apk.length() <= 0L) {
            return INSTALL_ERROR;
        }
        if (!sameSignerAsInstalled(activity, apk)) {
            discard(apk);
            return INSTALL_ERROR;
        }
        try {
            Uri uri = FileProvider.getUriForFile(activity, AUTHORITY, apk);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            // BAJO-01: el intent no puede quedar implícito. Cualquier app que
            // declare application/vnd.android.package-archive podía recibir el
            // content:// con permiso de lectura. Se fija el paquete del
            // instalador DEL SISTEMA que resuelve el intent; si no hay ninguno,
            // no se abre nada y se avisa (antes solo quedaba una línea en el
            // registro y el usuario veía un «no se pudo» genérico).
            String installer = systemInstaller(activity, intent);
            if (installer == null) {
                com.dsh.albiontracker.AppLog.log("Update",
                        "sin instalador del sistema para el APK");
                return INSTALL_NO_INSTALLER;
            }
            intent.setPackage(installer);
            activity.startActivity(intent);
            return INSTALL_OK;
        } catch (RuntimeException error) {
            com.dsh.albiontracker.AppLog.failure("Update", "UpdateDownloader#install", error);
            return INSTALL_ERROR;
        }
    }

    /**
     * Paquete del instalador del sistema que atiende el intent, o {@code null}.
     *
     * <p>Se exige que sea una app de sistema: un tercero puede declarar el
     * mismo MIME y quedarse con el {@code content://} si se le deja resolver el
     * intent. Se devuelve el primer candidato con {@code FLAG_SYSTEM} o
     * {@code FLAG_UPDATED_SYSTEM_APP}.</p>
     */
    private static String systemInstaller(Activity activity, Intent intent) {
        java.util.List<android.content.pm.ResolveInfo> candidates =
                activity.getPackageManager().queryIntentActivities(intent, 0);
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        for (int i = 0; i < candidates.size(); i++) {
            android.content.pm.ResolveInfo info = candidates.get(i);
            if (info.activityInfo == null || info.activityInfo.applicationInfo == null) {
                continue;
            }
            int flags = info.activityInfo.applicationInfo.flags;
            int system = android.content.pm.ApplicationInfo.FLAG_SYSTEM
                    | android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP;
            if ((flags & system) != 0) {
                return info.activityInfo.packageName;
            }
        }
        return null;
    }

    /** Nombre del archivo de una versión, p. ej. {@code albion-8.42.0.apk}. */
    public static String fileName(String version) {
        String safe = version == null ? "nueva" : version.replaceAll("[^0-9A-Za-z._-]", "");
        if (safe.length() == 0) {
            safe = "nueva";
        }
        return String.format(Locale.ROOT, "albion-%s.apk", safe);
    }

    /**
     * Descarga y valida.
     *
     * @return {@code null} si todo fue bien; si no, el motivo del rechazo
     */
    private static String fetch(String url, File destination, String expectedSha256,
                                long expectedSize, Listener listener) throws IOException {
        if (url == null || url.trim().length() == 0) {
            return "URL vacía";
        }
        if (destination == null) {
            return "sin archivo de destino";
        }
        String wanted = null;
        if (expectedSha256 != null && expectedSha256.trim().length() > 0) {
            wanted = normalizeHash(expectedSha256);
            if (wanted == null) {
                return "hash esperado no válido (se esperaba SHA-256 en hex)";
            }
        }
        MessageDigest digest = null;
        if (wanted != null) {
            try {
                digest = MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException missing) {
                return "SHA-256 no disponible en este dispositivo";
            }
        }

        URL current = new URL(url.trim());
        String problem = urlProblem(current);
        if (problem != null) {
            return problem;
        }

        HttpURLConnection connection = null;
        InputStream in = null;
        FileOutputStream out = null;
        int hop = 0;
        try {
            while (true) {
                connection = open(current);
                int code = connection.getResponseCode();
                if (isRedirect(code)) {
                    String location = connection.getHeaderField("Location");
                    disconnect(connection);
                    connection = null;
                    if (hop >= MAX_REDIRECTS) {
                        return "demasiadas redirecciones";
                    }
                    hop++;
                    if (location == null || location.trim().length() == 0) {
                        return "redirección sin destino";
                    }
                    URL next = new URL(current, location.trim());
                    problem = urlProblem(next);
                    if (problem != null) {
                        return "redirección rechazada: " + problem;
                    }
                    current = next;
                    continue;
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    return "HTTP " + code;
                }
                long total = connection.getContentLengthLong();
                if (total > MAX_APK_BYTES) {
                    return "APK demasiado grande (" + total + " bytes)";
                }
                if (expectedSize > 0L && total > 0L && total != expectedSize) {
                    return "el tamaño anunciado (" + total + ") no es el esperado ("
                            + expectedSize + ")";
                }
                in = connection.getInputStream();
                out = new FileOutputStream(destination);
                byte[] buffer = new byte[16384];
                byte[] head = new byte[4];
                int headLength = 0;
                long done = 0L;
                int lastPercent = -2;
                int read;
                while ((read = in.read(buffer)) > 0) {
                    if (headLength < head.length) {
                        int take = Math.min(head.length - headLength, read);
                        System.arraycopy(buffer, 0, head, headLength, take);
                        headLength += take;
                    }
                    out.write(buffer, 0, read);
                    if (digest != null) {
                        digest.update(buffer, 0, read);
                    }
                    done += read;
                    if (done > MAX_APK_BYTES) {
                        return "APK demasiado grande (más de " + MAX_APK_BYTES + " bytes)";
                    }
                    int percent = total > 0L ? (int) (done * 100L / total) : -1;
                    if (percent != lastPercent) {
                        lastPercent = percent;
                        if (listener != null) {
                            listener.onProgress(percent, done, total);
                        }
                    }
                }
                out.flush();
                return validate(head, headLength, done, total, expectedSize, wanted, digest);
            }
        } finally {
            closeQuietly(in);
            closeQuietly(out);
            disconnect(connection);
        }
    }

    /**
     * Comprueba el archivo ya escrito.
     *
     * @return {@code null} si es válido; si no, el motivo
     */
    private static String validate(byte[] head, int headLength, long done, long total,
                                   long expectedSize, String wanted, MessageDigest digest) {
        if (done <= 0L) {
            return "la descarga quedó vacía";
        }
        if (headLength < head.length
                || head[0] != (byte) 'P' || head[1] != (byte) 'K') {
            return "el archivo descargado no es un APK";
        }
        if (total > 0L && done != total) {
            return "descarga incompleta (" + done + " de " + total + " bytes)";
        }
        if (expectedSize > 0L && done != expectedSize) {
            return "tamaño distinto del esperado (" + done + " en vez de "
                    + expectedSize + ")";
        }
        if (wanted != null) {
            if (digest == null) {
                return "no se pudo comprobar el SHA-256";
            }
            String actual = toHex(digest.digest());
            if (!actual.equalsIgnoreCase(wanted)) {
                return "SHA-256 no coincide (esperado " + wanted + ", obtenido "
                        + actual + ")";
            }
        }
        return null;
    }

    private static HttpURLConnection open(URL url) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(15000);
        // Las redirecciones se siguen a mano para validar cada salto.
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("User-Agent", "AlbionTracker");
        return connection;
    }

    private static boolean isRedirect(int code) {
        return code == HttpURLConnection.HTTP_MOVED_PERM
                || code == HttpURLConnection.HTTP_MOVED_TEMP
                || code == HttpURLConnection.HTTP_SEE_OTHER
                || code == 307
                || code == 308;
    }

    /**
     * Valida esquema, credenciales, puerto y host de una URL.
     *
     * @return {@code null} si se puede usar; si no, el motivo
     */
    private static String urlProblem(URL url) {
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
        String host = url.getHost();
        if (host == null || host.length() == 0) {
            return "URL sin host";
        }
        if (!allowedHost(host)) {
            return "host no permitido: " + host;
        }
        return null;
    }

    private static boolean allowedHost(String host) {
        String value = host.toLowerCase(Locale.ROOT);
        for (int i = 0; i < ALLOWED_HOSTS.length; i++) {
            if (ALLOWED_HOSTS[i].equals(value)) {
                return true;
            }
        }
        return false;
    }

    /** Deja el hash en hex sin prefijo, o {@code null} si no es un SHA-256 válido. */
    private static String normalizeHash(String value) {
        String hash = value.trim();
        if (hash.regionMatches(true, 0, "sha256:", 0, 7)) {
            hash = hash.substring(7).trim();
        }
        if (hash.length() != 64) {
            return null;
        }
        for (int i = 0; i < hash.length(); i++) {
            if (Character.digit(hash.charAt(i), 16) < 0) {
                return null;
            }
        }
        return hash;
    }

    private static String toHex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (int i = 0; i < bytes.length; i++) {
            int value = bytes[i] & 0xFF;
            out.append(Character.forDigit(value >>> 4, 16));
            out.append(Character.forDigit(value & 0x0F, 16));
        }
        return out.toString();
    }

    /**
     * ¿Está el APK firmado con la misma clave que la app instalada?
     *
     * <p>Si no se pueden leer las firmas de la app instalada no se puede
     * comparar y se rechaza el APK: antes se dejaba pasar y un archivo de
     * firma desconocida llegaba al instalador. En API 28+ se leen los
     * certificados actuales ({@code GET_SIGNING_CERTIFICATES}); en API 26-27
     * se usa el campo antiguo {@code signatures}. Las dos lecturas están
     * aisladas para no referenciar símbolos deprecados (sin
     * {@code @SuppressWarnings}).</p>
     */
    private static boolean sameSignerAsInstalled(Activity activity, File apk) {
        try {
            PackageManager manager = activity.getPackageManager();
            PackageInfo archive = manager.getPackageArchiveInfo(
                    apk.getAbsolutePath(), signatureFlags());
            if (archive == null) {
                com.dsh.albiontracker.AppLog.log("Update",
                        "no se pudo leer el APK: " + apk.getName());
                return false;
            }
            Signature[] archiveSignatures = signaturesOf(archive);
            if (archiveSignatures == null || archiveSignatures.length == 0) {
                com.dsh.albiontracker.AppLog.log("Update",
                        "APK sin firma legible: " + apk.getName());
                return false;
            }
            if (!activity.getPackageName().equals(archive.packageName)) {
                com.dsh.albiontracker.AppLog.log("Update",
                        "el APK no es de esta app: " + archive.packageName);
                return false;
            }
            PackageInfo installed = manager.getPackageInfo(
                    activity.getPackageName(), signatureFlags());
            Signature[] installedSignatures = signaturesOf(installed);
            if (installedSignatures == null || installedSignatures.length == 0) {
                // Sin firma instalada no hay nada con lo que comparar: se
                // rechaza en lugar de dejar pasar el APK.
                com.dsh.albiontracker.AppLog.log("Update",
                        "sin firma de la app instalada para comparar");
                return false;
            }
            if (allPresent(archiveSignatures, installedSignatures)) {
                return true;
            }
            // MEDIO-05: con rotación de clave v3 el APK nuevo trae como
            // firmantes actuales la clave nueva, que no está entre los actuales
            // de la app instalada; Android lo acepta porque la cadena de
            // certificados del APK contiene la clave instalada. Se compara
            // contra esa cadena (API 28+); en API 26-27 no existe y solo vale
            // la comparación de firmantes actuales de arriba.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                Signature[] history = SigningCertificates.certificateHistory(archive);
                if (allPresent(installedSignatures, history)) {
                    com.dsh.albiontracker.AppLog.log("Update",
                            "la firma instalada está en el linaje del APK");
                    return true;
                }
            }
            com.dsh.albiontracker.AppLog.log("Update",
                    "la firma del APK no coincide con la instalada");
            return false;
        } catch (PackageManager.NameNotFoundException missing) {
            com.dsh.albiontracker.AppLog.failure("Update",
                    "UpdateDownloader#sameSignerAsInstalled", missing);
            return false;
        } catch (RuntimeException error) {
            com.dsh.albiontracker.AppLog.failure("Update",
                    "UpdateDownloader#sameSignerAsInstalled", error);
            return false;
        }
    }

    /**
     * ¿Están todas las firmas de {@code required} entre las de {@code pool}?
     *
     * <p>{@code pool} nulo o vacío no cumple nada. Se usa tanto para exigir
     * que los firmantes actuales del APK estén entre los instalados como para
     * comprobar que los instalados aparecen en el linaje del APK.</p>
     */
    private static boolean allPresent(Signature[] required, Signature[] pool) {
        if (required == null || pool == null || pool.length == 0) {
            return false;
        }
        for (int i = 0; i < required.length; i++) {
            Signature candidate = required[i];
            boolean found = false;
            for (int j = 0; j < pool.length; j++) {
                if (candidate.equals(pool[j])) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                return false;
            }
        }
        return true;
    }

    /**
     * Banderas para pedir las firmas: certificados de firma en API 28+ y el
     * campo antiguo {@code signatures} en API 26-27 (constante local, para no
     * usar el símbolo deprecado).
     */
    private static int signatureFlags() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return PackageManager.GET_SIGNING_CERTIFICATES;
        }
        return LegacySignatures.GET_SIGNATURES_FLAG;
    }

    /** Firmas del paquete, según la API disponible. */
    private static Signature[] signaturesOf(PackageInfo info) {
        if (info == null) {
            return null;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return SigningCertificates.apkContentsSigners(info);
        }
        return LegacySignatures.signatures(info);
    }

    /**
     * Aislado en su propia clase para que API 26-27 no tenga que resolver
     * {@link SigningInfo} (existe desde API 28).
     */
    private static final class SigningCertificates {

        private SigningCertificates() {
        }

        static Signature[] apkContentsSigners(PackageInfo info) {
            SigningInfo signing = info.signingInfo;
            return signing == null ? null : signing.getApkContentsSigners();
        }

        /**
         * Cadena de certificados del APK (linaje de rotación), o {@code null}
         * si el paquete no la trae. Es la que permite aceptar una actualización
         * firmada con la clave nueva sobre una instalada con la vieja.
         */
        static Signature[] certificateHistory(PackageInfo info) {
            SigningInfo signing = info.signingInfo;
            return signing == null ? null : signing.getSigningCertificateHistory();
        }
    }

    /**
     * Firmas de un paquete en API 26-27.
     *
     * <p>{@code PackageInfo.signatures} está deprecado desde API 28 y
     * {@code PackageManager.GET_SIGNATURES} también, así que ese camino no se
     * puede referenciar sin que salte el aviso de deprecación. En API 26-27 la
     * única vía para obtener las firmas es ese campo, de modo que se lee por
     * reflexión: el nombre del campo es el mismo y el valor sigue siendo un
     * {@code Signature[]}.</p>
     */
    private static final class LegacySignatures {

        /**
         * Valor de {@code PackageManager.GET_SIGNATURES}, deprecado en API 28.
         * Va como constante local para no referenciar el símbolo deprecado.
         */
        static final int GET_SIGNATURES_FLAG = 0x00000040;

        private LegacySignatures() {
        }

        static Signature[] signatures(PackageInfo info) {
            try {
                return (Signature[]) PackageInfo.class.getField("signatures").get(info);
            } catch (ReflectiveOperationException | ClassCastException error) {
                com.dsh.albiontracker.AppLog.failure("Update",
                        "UpdateDownloader#LegacySignatures", error);
                return null;
            }
        }
    }

    /** Borra el APK rechazado para no dejar un archivo listo para instalar. */
    private static void discard(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        if (!file.delete()) {
            com.dsh.albiontracker.AppLog.log("Update",
                    "no se pudo borrar el APK rechazado: " + file);
        }
    }

    private static void disconnect(HttpURLConnection connection) {
        if (connection != null) {
            connection.disconnect();
        }
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (IOException ignored) {
            // sin nada que hacer
        }
    }
}

package com.dsh.albiontracker.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import com.dsh.albiontracker.AppLog;

import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.security.KeyStore;
import java.util.Calendar;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Preferencias de la app (premium y día de inicio de la operación).
 *
 * <p>Se apoyan en {@link SharedPreferences} para sobrevivir al cierre de la
 * aplicación. Sin estado estático propio: todo vive en las preferencias.</p>
 *
 * <p>Los límites de día ({@link #dayStart()} / {@link #dayEnd()}) y el número
 * de día se calculan con el calendario <b>local</b> del dispositivo, no con
 * diferencias de milisegundos: a las 00:00 el día cambia aunque la jornada
 * tenga 23 o 25 horas por el horario de verano.</p>
 *
 * <p>La clave de la API de PCAPdroid no se guarda en claro: se cifra con
 * AES/GCM usando una clave del Android Keystore y el valor antiguo en claro se
 * migra en la primera lectura. Si el Keystore no está disponible (JVM de las
 * pruebas) se mantiene el respaldo anterior para no romper la app.</p>
 */
public final class Settings {

    /** Fichero de preferencias compartido con la app. */
    private static final String PREFS_NAME = "albion_trading_prefs";

    private static final String KEY_PREMIUM = "premium";
    /**
     * Marca de la corrección de la cuenta premium por defecto.
     *
     * <p>Hasta 9.3.0 {@link #isPremium()} valía {@code true} si nadie había
     * tocado el interruptor: una cuenta sin premium salía como premium (corona
     * a color y 4 % de impuesto). Se corrige una sola vez; después manda el
     * interruptor de Ajustes o lo que detecte la captura.</p>
     */
    private static final String KEY_PREMIUM_FIXED = "premium_off_by_default";
    private static final String KEY_START_DATE = "start_date";
    private static final String KEY_SYNC = "sync_enabled";
    private static final String KEY_SERVER = "server";
    /** Clave de la API de PCAPdroid (se guarda cifrada, ver más abajo). */
    private static final String KEY_PCAP_API = "dc_pcap_key";

    /** Marca de los valores cifrados; lo que no empieza así es un valor legado. */
    private static final String ENCRYPTED_PREFIX = "enc1:";
    /** Proveedor y alias de la clave AES/GCM del Android Keystore. */
    private static final String KEYSTORE_PROVIDER = "AndroidKeyStore";
    private static final String KEY_ALIAS = "albion_tracker_pcap";
    /** Transformación y tamaño del IV (GCM de 12 bytes y etiqueta de 128 bits). */
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BITS = 128;

    private final SharedPreferences prefs;

    /** Abre (o crea) el fichero de preferencias del contexto dado. */
    public Settings(Context context) {
        if (context == null) {
            throw new IllegalArgumentException("context == null");
        }
        Context app = context.getApplicationContext();
        Context target = app != null ? app : context;
        this.prefs = target.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        fixPremiumDefault();
    }

    /**
     * Corrige una sola vez el premium heredado de versiones anteriores.
     *
     * <p>Antes de esta versión el valor por defecto era {@code true}: una
     * cuenta sin premium aparecía como premium (corona a color), aunque nunca
     * se hubiera activado el interruptor. Se deja en {@code false} la primera
     * vez; el usuario puede volver a activarlo en Ajustes y la captura lo
     * actualiza sola cuando lo detecta.</p>
     */
    private void fixPremiumDefault() {
        if (prefs.getBoolean(KEY_PREMIUM_FIXED, false)) {
            return;
        }
        boolean previous = prefs.contains(KEY_PREMIUM)
                && prefs.getBoolean(KEY_PREMIUM, false);
        prefs.edit()
                .putBoolean(KEY_PREMIUM, false)
                .putBoolean(KEY_PREMIUM_FIXED, true)
                .apply();
        if (previous) {
            AppLog.log("Ajustes", "cuenta premium corregida a «sin premium» (por defecto)");
        }
    }

    /** True si se registra la actividad capturada (Ajustes de captura). */
    public boolean recordActivity() {
        return prefs.getBoolean("dc_record_activity", true);
    }

    public void setRecordActivity(boolean on) {
        prefs.edit().putBoolean("dc_record_activity", on).apply();
    }

    public boolean recordTrades() {
        return prefs.getBoolean("dc_record_trades", true);
    }

    public void setRecordTrades(boolean on) {
        prefs.edit().putBoolean("dc_record_trades", on).apply();
    }

    /**
     * True si la captura debe crear operaciones del mercado (9.4.0).
     *
     * <p>Gobierna el enrutado de las cartas del mercado en la captura (F5):
     * con él activo, cada carta suma unidades a su orden, la cierra o la
     * cancela; sin él se mantiene el registro de trades legado. Nace activado,
     * como en la app instalada.</p>
     */
    public boolean recordMarketOperations() {
        return prefs.getBoolean("dc_record_market_ops", true);
    }

    public void setRecordMarketOperations(boolean on) {
        prefs.edit().putBoolean("dc_record_market_ops", on).apply();
    }

    /**
     * True si ya se avisó una vez de que quedan datos de la versión 1 sin
     * convertir (migración 1 → 2). El aviso no se repite en cada arranque.
     */
    public boolean legacyV1NoticeShown() {
        return prefs.getBoolean("legacy_v1_notice_shown", false);
    }

    /** Marca el aviso de datos de la versión 1 como ya mostrado. */
    public void setLegacyV1NoticeShown() {
        prefs.edit().putBoolean("legacy_v1_notice_shown", true).apply();
    }

    /**
     * Reinicios automáticos de la captura intentados (SA1-04). Se persiste
     * para que reiniciar la app no reinicie también el contador y el vigilante
     * pueda entrar en un bucle stop/start sin límite.
     */
    public int captureRestartCount() {
        return prefs.getInt("capture_restart_count", 0);
    }

    /** Guarda el número de reinicios automáticos de la captura. */
    public void setCaptureRestartCount(int count) {
        prefs.edit().putInt("capture_restart_count", count < 0 ? 0 : count).apply();
    }

    /**
     * Clave de la API de PCAPdroid.
     *
     * <p>El valor se guarda cifrado (AES/GCM con una clave del Android
     * Keystore), pero la API pública no cambia: quien llama recibe siempre el
     * texto en claro. Un valor guardado por una versión anterior (en claro) se
     * cifra en el sitio la primera vez que se lee, sin perderlo ni pedir nada
     * al usuario.</p>
     *
     * @return la clave, o cadena vacía si no hay o no se puede descifrar
     */
    public String pcapdroidApiKey() {
        String stored = prefs.getString(KEY_PCAP_API, "");
        if (stored == null || stored.length() == 0) {
            return "";
        }
        if (stored.startsWith(ENCRYPTED_PREFIX)) {
            String plain = decrypt(stored);
            // Si el Keystore no está disponible ahora mismo se devuelve vacío,
            // pero NO se borra el valor: otro arranque podrá descifrarlo.
            return plain == null ? "" : plain;
        }
        // Valor legado en claro: se migra a cifrado y se devuelve igual.
        String legacy = stored.trim();
        if (legacy.length() > 0) {
            String sealed = encrypt(legacy);
            if (sealed != null) {
                prefs.edit().putString(KEY_PCAP_API, sealed).apply();
            }
        }
        return legacy;
    }

    public void setPcapdroidApiKey(String key) {
        String plain = key == null ? "" : key.trim();
        if (plain.length() == 0) {
            prefs.edit().putString(KEY_PCAP_API, "").apply();
            return;
        }
        String sealed = encrypt(plain);
        // Sin Keystore (pruebas/JVM) se guarda como antes: la app sigue
        // funcionando y el valor no se pierde; solo no queda cifrado.
        prefs.edit().putString(KEY_PCAP_API, sealed != null ? sealed : plain).apply();
    }

    /**
     * Clave AES del Keystore, creada la primera vez.
     *
     * @return la clave, o {@code null} si el Keystore no está disponible
     *         (por ejemplo en la JVM de las pruebas, que no lo tiene)
     */
    private static SecretKey keystoreKey() {
        try {
            KeyStore store = KeyStore.getInstance(KEYSTORE_PROVIDER);
            store.load(null);
            if (!store.containsAlias(KEY_ALIAS)) {
                KeyGenerator generator = KeyGenerator.getInstance(
                        KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER);
                generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build());
                generator.generateKey();
            }
            Key key = store.getKey(KEY_ALIAS, null);
            return key instanceof SecretKey ? (SecretKey) key : null;
        } catch (Exception unavailable) {
            // Sin Keystore (JVM de las pruebas o proveedor caído) se usa el
            // respaldo en claro de siempre: la app sigue funcionando.
            AppLog.log("Settings", "Keystore no disponible: " + unavailable);
            return null;
        }
    }

    /**
     * Cifra un texto con AES/GCM.
     *
     * @return {@code enc1:<iv b64>:<cifrado b64>}, o {@code null} si no se pudo
     */
    private static String encrypt(String plain) {
        SecretKey key = keystoreKey();
        if (key == null) {
            return null;
        }
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key);
            byte[] iv = cipher.getIV();
            if (iv == null || iv.length == 0) {
                return null;
            }
            byte[] sealed = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            java.util.Base64.Encoder base64 = java.util.Base64.getEncoder();
            return ENCRYPTED_PREFIX + base64.encodeToString(iv)
                    + ":" + base64.encodeToString(sealed);
        } catch (Exception error) {
            AppLog.failure("Settings", "Settings#encryptPcapKey", error);
            return null;
        }
    }

    /** Descifra un valor de {@link #encrypt(String)}; {@code null} si no se puede. */
    private static String decrypt(String stored) {
        int split = stored.indexOf(':', ENCRYPTED_PREFIX.length());
        if (split <= ENCRYPTED_PREFIX.length()) {
            return null;
        }
        SecretKey key = keystoreKey();
        if (key == null) {
            return null;
        }
        try {
            java.util.Base64.Decoder base64 = java.util.Base64.getDecoder();
            byte[] iv = base64.decode(stored.substring(ENCRYPTED_PREFIX.length(), split));
            byte[] sealed = base64.decode(stored.substring(split + 1));
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            return new String(cipher.doFinal(sealed), StandardCharsets.UTF_8);
        } catch (Exception error) {
            AppLog.failure("Settings", "Settings#decryptPcapKey", error);
            return null;
        }
    }


    /** Servidor de datos: "west", "east" o "europe". */
    public String server() {
        return prefs.getString(KEY_SERVER, "west");
    }

    /** Dominio de AODP para el servidor elegido. */
    public String host() {
        String value = server();
        if ("east".equals(value)) {
            return "east.albion-online-data.com";
        }
        if ("europe".equals(value)) {
            return "europe.albion-online-data.com";
        }
        return "west.albion-online-data.com";
    }

    public void setServer(String server) {
        prefs.edit().putString(KEY_SERVER, server).apply();
    }

    /**
     * True si la cuenta usa premium (impuesto de venta reducido).
     *
     * <p>Por defecto <b>no</b>: una cuenta sin premium no debe aparecer como
     * premium (corona a color y 4 % de impuesto). Se activa en Ajustes o lo
     * detecta la captura.</p>
     */
    public boolean isPremium() {
        return prefs.getBoolean(KEY_PREMIUM, false);
    }

    public void setPremium(boolean premium) {
        prefs.edit().putBoolean(KEY_PREMIUM, premium).apply();
    }

    /** True si la sincronización automática está encendida (Ajustes). */
    public boolean autoSyncEnabled() {
        return prefs.getBoolean("auto_sync", true);
    }

    public void setAutoSyncEnabled(boolean enabled) {
        prefs.edit().putBoolean("auto_sync", enabled).apply();
    }

    /** True si la app puede descargar precios públicos de AODP. */
    public boolean syncEnabled() {
        return prefs.getBoolean(KEY_SYNC, true);
    }

    public void setSyncEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_SYNC, enabled).apply();
    }

    /** Marca de tiempo del inicio (0 = sin iniciar). */
    public long startDate() {
        return prefs.getLong(KEY_START_DATE, 0L);
    }

    public void setStartDate(long millis) {
        prefs.edit().putLong(KEY_START_DATE, millis).apply();
    }

    /**
     * Medianoche local de hoy, en milisegundos. Es el instante a partir del
     * cual cuenta la jornada actual.
     */
    public long dayStart() {
        return startOfLocalDay(System.currentTimeMillis());
    }

    /**
     * Medianoche local de mañana, en milisegundos (límite exclusivo de hoy).
     *
     * <p>Se avanza un día de calendario sobre la medianoche de hoy, no se suman
     * 24 h fijas, para que un cambio de hora no desplace el corte.</p>
     */
    public long dayEnd() {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(dayStart());
        cal.add(Calendar.DAY_OF_MONTH, 1);
        return cal.getTimeInMillis();
    }

    /**
     * Día de operación actual: 1 el día de inicio (o si no se ha iniciado),
     * 2 el día siguiente, etc. Nunca menor que 1.
     *
     * <p>La diferencia se toma entre <b>números de día del calendario local</b>,
     * de modo que a las 00:00 se pasa al día siguiente y el resultado no se
     * desfasa con el horario de verano.</p>
     *
     * <p>Delega en {@link #dayNumber(long, long)} para que el cálculo se pueda
     * probar sin {@code Context}.</p>
     */
    public int dayNumber() {
        return dayNumber(System.currentTimeMillis(), startDate());
    }

    /**
     * Día de operación para un instante y una fecha de inicio dados.
     *
     * <p>Función pura (no toca {@code SharedPreferences}): es la misma cuenta
     * que {@link #dayNumber()}, separada para poder probarla sin
     * {@code Context}. {@code startMillis <= 0} (sin fecha de inicio) es el día
     * 1, y una fecha futura también. Se acota por arriba a
     * {@link Integer#MAX_VALUE}.</p>
     *
     * @param nowMillis   instante a evaluar, en milisegundos
     * @param startMillis fecha de inicio en milisegundos; {@code <= 0} = sin iniciar
     * @return día de operación, nunca menor que 1
     */
    public static int dayNumber(long nowMillis, long startMillis) {
        if (startMillis <= 0L) {
            return 1;
        }
        long days = civilDayIndex(nowMillis) - civilDayIndex(startMillis);
        if (days < 0L) {
            days = 0L; // fecha futura: se trata como el primer día
        }
        long day = days + 1L;
        if (day > Integer.MAX_VALUE) {
            return Integer.MAX_VALUE;
        }
        if (day < 1L) {
            return 1;
        }
        return (int) day;
    }

    /**
     * Número de día del calendario local (días desde 1970-01-01 en la fecha
     * civil del dispositivo).
     *
     * <p>Se leen año/mes/día de un {@link Calendar} ya convertido a la zona
     * local y se convierten con la fórmula de días civiles. Así un día de 23 o
     * 25 horas no altera el resultado: lo que cuenta es la fecha, no el
     * transcurso de milisegundos.</p>
     */
    private static long civilDayIndex(long millis) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(millis);
        return daysFromCivil(cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH));
    }

    /** Días desde 1970-01-01 de una fecha civil (algoritmo days_from_civil). */
    private static long daysFromCivil(long year, long month, long day) {
        long y = month <= 2L ? year - 1L : year;
        long era = (y >= 0L ? y : y - 399L) / 400L;
        long yearOfEra = y - era * 400L;
        long monthShifted = month + (month > 2L ? -3L : 9L);
        long dayOfYear = (153L * monthShifted + 2L) / 5L + day - 1L;
        long dayOfEra = yearOfEra * 365L + yearOfEra / 4L - yearOfEra / 100L + dayOfYear;
        return era * 146097L + dayOfEra - 719468L;
    }

    /** Medianoche local (00:00:00.000) del día de calendario de {@code millis}. */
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

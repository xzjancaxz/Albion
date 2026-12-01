package com.dsh.albiontracker.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;

import java.util.Locale;

/**
 * Idioma de la interfaz (español / inglés) sin AndroidX ni AppCompat.
 *
 * <p>La elección vive en el mismo fichero de preferencias que el resto de
 * ajustes de la app ({@code albion_trading_prefs}). {@link #wrap(Context)} se
 * aplica en {@code attachBaseContext} de cada Activity (ver
 * {@link BaseActivity}) para forzar el Locale tanto si el usuario eligió "en"
 * como si eligió "es": nunca se depende del idioma del sistema.</p>
 */
public final class LocaleHelper {

    /** Fichero de preferencias compartido con la app. */
    public static final String PREFS = "albion_trading_prefs";

    /** Clave donde se guarda el idioma elegido. */
    public static final String KEY_LANGUAGE = "language";

    /** Español (valor por defecto). */
    public static final String LANG_ES = "es";

    /** Inglés. */
    public static final String LANG_EN = "en";

    private LocaleHelper() {
    }

    /** Idioma guardado: {@code "es"} cuando no hay nada o el valor no es válido. */
    public static String current(Context c) {
        if (c == null) {
            return LANG_ES;
        }
        String stored;
        try {
            stored = prefs(c).getString(KEY_LANGUAGE, LANG_ES);
        } catch (RuntimeException error) {
            return LANG_ES;
        }
        return normalize(stored);
    }

    /** Guarda el idioma elegido para las próximas pantallas. */
    public static void setLanguage(Context c, String lang) {
        if (c == null) {
            return;
        }
        prefs(c).edit().putString(KEY_LANGUAGE, normalize(lang)).apply();
    }

    /**
     * Contexto con la Configuration y el Locale elegidos.
     *
     * <p>Se clona la Configuration actual y se le fija el Locale y la dirección
     * de escritura; también se actualiza el Locale por defecto del proceso para
     * que los diálogos del sistema (selector de fecha, formato de números) usen
     * el mismo idioma.</p>
     */
    public static Context wrap(Context base) {
        if (base == null) {
            return null;
        }
        Locale locale = Locale.forLanguageTag(normalize(current(base)));
        Locale.setDefault(locale);
        // Los importes se formatean con el idioma de la app, no con el del móvil.
        Ui.setLocale(locale);
        Configuration config = new Configuration(base.getResources().getConfiguration());
        config.setLocale(locale);
        config.setLayoutDirection(locale);
        fillScreenMetrics(base, config);
        return base.createConfigurationContext(config);
    }

    /**
     * Rellena ancho, alto y densidad cuando la Configuration llega vacía.
     *
     * <p>{@link Context#createConfigurationContext(Configuration)} se usa en
     * {@code attachBaseContext}, antes de que la Activity tenga su pantalla
     * asignada: la Configuration clonada puede tener {@code screenWidthDp} y
     * {@code screenHeightDp} a 0, y entonces Android ignora los calificadores
     * {@code w320dp/w360dp/w600dp} (la app se quedaba con las medidas base, y
     * también en tabletas). Se completan desde las métricas reales del
     * display.</p>
     */
    private static void fillScreenMetrics(Context base, Configuration config) {
        android.util.DisplayMetrics metrics = base.getResources().getDisplayMetrics();
        if (metrics == null || metrics.density <= 0f) {
            return;
        }
        if (config.screenWidthDp <= 0) {
            config.screenWidthDp = Math.round(metrics.widthPixels / metrics.density);
        }
        if (config.screenHeightDp <= 0) {
            config.screenHeightDp = Math.round(metrics.heightPixels / metrics.density);
        }
        if (config.smallestScreenWidthDp <= 0) {
            config.smallestScreenWidthDp = Math.min(config.screenWidthDp, config.screenHeightDp);
        }
        if (config.densityDpi <= 0) {
            config.densityDpi = metrics.densityDpi;
        }
    }

    /** "es" o "en"; cualquier otra cosa cae en "es". */
    private static String normalize(String lang) {
        if (lang == null) {
            return LANG_ES;
        }
        String value = lang.trim().toLowerCase(Locale.US);
        if (value.length() > 2) {
            value = value.substring(0, 2);
        }
        return LANG_EN.equals(value) ? LANG_EN : LANG_ES;
    }

    /** Preferencias de la app, siempre desde el contexto de aplicación. */
    private static SharedPreferences prefs(Context c) {
        Context app = c.getApplicationContext();
        Context target = app != null ? app : c;
        return target.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}

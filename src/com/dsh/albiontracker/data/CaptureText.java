package com.dsh.albiontracker.data;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Textos de la pestaña Captura que se pueden calcular sin Android.
 *
 * <p>La pantalla los rellena con las plantillas de {@code strings_datos.xml}
 * (una por idioma); aquí solo está la decisión de qué plantilla aplicar y con
 * qué números, que es la parte que se puede probar sin dispositivo.</p>
 */
public final class CaptureText {

    /** Milisegundos de un minuto: por debajo de eso el dato es «ahora». */
    private static final long MINUTE_MS = 60_000L;

    /** Milisegundos de una hora. */
    private static final long HOUR_MS = 60L * MINUTE_MS;

    /** Milisegundos de un día. */
    private static final long DAY_MS = 24L * HOUR_MS;

    private CaptureText() {
    }

    /**
     * Línea de resumen de una sesión: «N ofertas · M objetos · K ciudades · T trades».
     *
     * <p>Los cuatro recuentos llegan ya escritos en el idioma activo (con su
     * singular o plural resuelto por los {@code plurals} de los recursos) y
     * aquí solo se colocan en la plantilla: separar esto permite probar el
     * orden y los separadores sin dispositivo, y que el singular lo decida
     * Android, que es quien sabe de idiomas.</p>
     *
     * @param template texto con {@code %1$s}..{@code %4$s} (ofertas, objetos,
     *                 ciudades y trades, en ese orden)
     */
    public static String summary(String template, String offers, String items, String cities,
                                 String trades) {
        if (template == null) {
            return "";
        }
        try {
            return String.format(Locale.US, template,
                    safe(offers), safe(items), safe(cities), safe(trades));
        } catch (java.util.IllegalFormatException error) {
            // Una traducción puede cambiar %1$s por %1$d, o dejar un % suelto:
            // pintar la plantilla rota tumbaba la pantalla. Mejor sin resumen.
            return "";
        }
    }

    /** Texto vacío en vez de {@code null} (un recuento nunca debe pintar «null»). */
    private static String safe(String text) {
        return text == null ? "" : text;
    }

    /**
     * Tiempo relativo de una fecha: «ahora» (menos de un minuto, incluida una
     * fecha futura por desfase del reloj), «hace N min», «hace N h» o
     * «hace N día(s)».
     *
     * <p>Recibe las plantillas ya traducidas: día y días van en dos textos
     * porque en español el singular no lleva «s».</p>
     */
    public static String ago(long at, long now, String nowText, String minutesFormat,
                             String hoursFormat, String dayFormat, String daysFormat) {
        long diff = now - at;
        if (diff < MINUTE_MS) {
            return nowText == null ? "" : nowText;
        }
        long minutes = diff / MINUTE_MS;
        if (minutes < 60L) {
            return format(minutesFormat, minutes);
        }
        long hours = diff / HOUR_MS;
        if (hours < 24L) {
            return format(hoursFormat, hours);
        }
        long days = diff / DAY_MS;
        return format(days == 1L ? dayFormat : daysFormat, days);
    }

    /**
     * Hora del reloj del móvil en la zona indicada: «14:05».
     *
     * <p>Se pasa la zona a propósito: la sesión guarda milisegundos y la
     * pantalla debe enseñar la hora local del usuario, no la del sistema de
     * pruebas.</p>
     */
    public static String clock(long millis, TimeZone zone) {
        TimeZone use = zone == null ? TimeZone.getDefault() : zone;
        SimpleDateFormat format = new SimpleDateFormat("HH:mm", Locale.US);
        format.setTimeZone(use);
        return format.format(new Date(millis));
    }

    /** Relleno de una plantilla con un solo número; sin plantilla, cadena vacía. */
    private static String format(String template, long value) {
        if (template == null) {
            return "";
        }
        try {
            return String.format(Locale.US, template, value);
        } catch (java.util.IllegalFormatException error) {
            return "";
        }
    }
}

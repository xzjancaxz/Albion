package com.dsh.albiontracker.data;

import com.dsh.albiontracker.AppLog;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Historial corto de subidas/capturas para la pantalla Uploads. */
public final class UploadsLog {

    private static final String KEY = "uploads_log";
    private static final int LIMIT = 100;

    private UploadsLog() {
    }

    /** Añade una entrada: título, detalle y estado. */
    public static synchronized void add(Context context, String title, String detail,
                                        String status) {
        try {
            SharedPreferences prefs = context.getSharedPreferences("uploads", Context.MODE_PRIVATE);
            String time = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
            // Un tabulador o un salto de línea en el detalle partía la fila en
            // trozos: list() solo acepta cuatro columnas y descartaba la
            // entrada entera. Se sustituyen por espacios antes de persistir.
            String line = time + "\t" + sanitize(title) + "\t" + sanitize(detail)
                    + "\t" + sanitize(status);
            String all = prefs.getString(KEY, "");
            StringBuilder next = new StringBuilder(line);
            String[] lines = all.split("\n");
            int count = 0;
            for (int i = 0; i < lines.length && count < LIMIT - 1; i++) {
                if (lines[i].length() == 0) {
                    continue;
                }
                next.append('\n').append(lines[i]);
                count++;
            }
            prefs.edit().putString(KEY, next.toString()).apply();
        } catch (RuntimeException error) {
            AppLog.failure("UploadsLog", "UploadsLog#UploadsLog", error);
            // sin historial
        }
    }

    /**
     * Deja un campo en una sola línea: tabuladores y saltos de línea pasan a
     * espacio. {@code null} se trata como cadena vacía.
     *
     * <p>Público para que la batería de pruebas compruebe el saneado sin
     * necesitar un {@code Context} de Android.</p>
     */
    public static String sanitize(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder out = null;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\t' || c == '\r' || c == '\n') {
                if (out == null) {
                    out = new StringBuilder(value);
                }
                out.setCharAt(i, ' ');
            }
        }
        return out == null ? value : out.toString();
    }

    /** Entradas más recientes primero: {hora, título, detalle, estado}. */
    public static List<String[]> list(Context context, int max) {
        try {
            SharedPreferences prefs = context.getSharedPreferences("uploads", Context.MODE_PRIVATE);
            return parse(prefs.getString(KEY, ""), max);
        } catch (RuntimeException error) {
            AppLog.failure("UploadsLog", "UploadsLog#list", error);
            // vacío
        }
        return new ArrayList<String[]>();
    }

    /**
     * Interpreta un volcado ya guardado: una fila por línea y cuatro columnas
     * separadas por tabulador. Las líneas que no tienen exactamente cuatro
     * campos se descartan, como antes.
     *
     * <p>Público para que la batería de pruebas compruebe el formato.</p>
     */
    public static List<String[]> parse(String all, int max) {
        List<String[]> out = new ArrayList<String[]>();
        if (all == null || all.length() == 0 || max <= 0) {
            return out;
        }
        String[] lines = all.split("\n");
        for (int i = 0; i < lines.length && out.size() < max; i++) {
            String[] parts = lines[i].split("\t", 4);
            if (parts.length == 4) {
                out.add(parts);
            }
        }
        return out;
    }
}

package com.dsh.albiontracker.ui;

import com.dsh.albiontracker.AppLog;

import android.content.Context;
import android.graphics.Color;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;

import com.dsh.albiontracker.R;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Registro de cambios empaquetado en {@code assets/changelog.txt}. */
public final class Changelog {

    /** Un cambio y su tipo: N = nuevo, M = mejora, C = corrección. */
    public static final class Note {
        public final char kind;
        public final String text;

        Note(char kind, String text) {
            this.kind = kind;
            this.text = text;
        }
    }

    /** Una versión con sus notas. */
    public static final class Entry {
        public String version;
        public String title;
        public final List<Note> notes = new ArrayList<Note>();

        /** Notas agrupadas por tipo, en orden Nuevo, Mejorado, Corregido. */
        public Map<Character, List<String>> grouped() {
            Map<Character, List<String>> out = new LinkedHashMap<Character, List<String>>();
            out.put('N', new ArrayList<String>());
            out.put('M', new ArrayList<String>());
            out.put('C', new ArrayList<String>());
            for (int i = 0; i < notes.size(); i++) {
                Note note = notes.get(i);
                List<String> bucket = out.get(note.kind);
                if (bucket == null) {
                    bucket = out.get('N');
                }
                bucket.add(note.text);
            }
            return out;
        }
    }

    private Changelog() {
    }

    /** Lee el registro completo (versión más nueva primero). */
    public static List<Entry> read(Context context) {
        List<Entry> out = new ArrayList<Entry>();
        if (context == null) {
            return out;
        }
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new InputStreamReader(
                    context.getAssets().open("changelog.txt"), "UTF-8"));
            String line;
            while ((line = reader.readLine()) != null) {
                String[] parts = line.split("\\|");
                if (parts.length < 2) {
                    continue;
                }
                Entry entry = new Entry();
                entry.version = parts[0].trim();
                entry.title = parts[1].trim();
                for (int i = 2; i < parts.length; i++) {
                    String item = parts[i].trim();
                    if (item.length() == 0) {
                        continue;
                    }
                    char kind = 'N';
                    String text = item;
                    if (item.length() > 2 && item.charAt(1) == ':'
                            && "NMC".indexOf(item.charAt(0)) >= 0) {
                        kind = item.charAt(0);
                        text = item.substring(2).trim();
                    }
                    if (text.length() > 0) {
                        entry.notes.add(new Note(kind, text));
                    }
                }
                out.add(entry);
            }
        } catch (Exception error) {
            AppLog.failure("Changelog", "Changelog#read", error);
            return out;
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (Exception error) {
                    AppLog.failure("Changelog", "Changelog#read", error);
                    // nada
                }
            }
        }
        return out;
    }

    /** Notas de una versión concreta, ya formateadas. */
    public static CharSequence notesFor(Context context, String version) {
        List<Entry> all = read(context);
        for (int i = 0; i < all.size(); i++) {
            Entry entry = all.get(i);
            if (version != null && version.equals(entry.version)) {
                return format(context, entry, true);
            }
        }
        return "";
    }

    /** Formatea una versión: cabecera de tipo con color y viñetas. */
    public static CharSequence format(Context context, Entry entry, boolean withTitle) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        if (withTitle) {
            int start = out.length();
            out.append(entry.version).append(" · ").append(entry.title).append("\n");
            out.setSpan(new StyleSpan(android.graphics.Typeface.BOLD), start, out.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        Map<Character, List<String>> groups = entry.grouped();
        appendGroup(context, out, groups.get('N'), R.string.changelog_new, R.color.green);
        appendGroup(context, out, groups.get('M'), R.string.changelog_improved, R.color.purple_soft);
        appendGroup(context, out, groups.get('C'), R.string.changelog_fixed, R.color.danger);
        // Cada grupo terminaba con un salto extra: entre versiones se abrían
        // huecos de varias líneas en blanco.
        while (out.length() > 0 && out.charAt(out.length() - 1) == '\n') {
            out.delete(out.length() - 1, out.length());
        }
        return out;
    }

    private static void appendGroup(Context context, SpannableStringBuilder out,
                                    List<String> notes, int titleRes, int colorRes) {
        if (notes == null || notes.isEmpty()) {
            return;
        }
        int start = out.length();
        out.append(context.getString(titleRes)).append("\n");
        out.setSpan(new StyleSpan(android.graphics.Typeface.BOLD), start, out.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        out.setSpan(new ForegroundColorSpan(context.getResources().getColor(colorRes, null)),
                start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        int color = context.getResources().getColor(colorRes, null);
        for (int i = 0; i < notes.size(); i++) {
            int lineStart = out.length();
            out.append("• ").append(notes.get(i)).append('\n');
            out.setSpan(new ForegroundColorSpan(color), lineStart, out.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        out.append('\n');
    }
}

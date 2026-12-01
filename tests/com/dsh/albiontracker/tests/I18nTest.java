package com.dsh.albiontracker.tests;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Paridad de textos entre español (por defecto) e inglés.
 *
 * <p>La app cambia de idioma en caliente desde Ajustes, así que una clave que
 * falte en un idioma se ve como texto en el otro o como una excepción de
 * recurso. Los archivos están repartidos en varios {@code strings_*.xml} por
 * idioma, así que se comparan los conjuntos completos.</p>
 */
final class I18nTest {

    /** Claves que pueden quedar vacías a propósito. */
    private static final Set<String> ALLOWED_EMPTY = new TreeSet<String>();

    private static final Pattern STRING_TAG = Pattern.compile(
            "<string\\s+name=\"([^\"]+)\"[^>]*>(.*?)</string>", Pattern.DOTALL);
    private static final Pattern STRING_EMPTY_TAG = Pattern.compile(
            "<string\\s+name=\"([^\"]+)\"[^>]*/>", Pattern.DOTALL);
    private static final Pattern ARRAY_BLOCK = Pattern.compile(
            "<string-array\\s+name=\"([^\"]+)\"\\s*>(.*?)</string-array>", Pattern.DOTALL);
    private static final Pattern ARRAY_ITEM = Pattern.compile("<item\\b", Pattern.DOTALL);
    private static final Pattern PLURALS_BLOCK = Pattern.compile(
            "<plurals\\s+name=\"([^\"]+)\"\\s*>(.*?)</plurals>", Pattern.DOTALL);
    private static final Pattern PLURAL_ITEM = Pattern.compile(
            "<item\\s+quantity=\"([^\"]+)\"\\s*>(.*?)</item>", Pattern.DOTALL);
    /** Argumento de formato explícito: %1$s, %2$d... */
    private static final Pattern FORMAT_ARG = Pattern.compile("%(\\d+)\\$([A-Za-z])");

    private I18nTest() {
    }

    static void run() throws IOException {
        ALLOWED_EMPTY.add("tab_divider");

        Check.group("Idiomas (ES / EN)");

        Map<String, String> es = load("res/values");
        Map<String, String> en = load("res/values-en");

        Check.ok(es.size() > 300, "el español tiene textos (" + es.size() + ")");
        Check.ok(en.size() > 300, "el inglés tiene textos (" + en.size() + ")");

        List<String> onlyEs = missing(es.keySet(), en.keySet());
        List<String> onlyEn = missing(en.keySet(), es.keySet());
        Check.ok(onlyEs.isEmpty(), "no hay claves solo en español"
                + (onlyEs.isEmpty() ? "" : " (faltan en EN: " + preview(onlyEs) + ")"));
        Check.ok(onlyEn.isEmpty(), "no hay claves solo en inglés"
                + (onlyEn.isEmpty() ? "" : " (faltan en ES: " + preview(onlyEn) + ")"));

        List<String> emptyEs = new ArrayList<String>();
        for (Map.Entry<String, String> entry : es.entrySet()) {
            if (entry.getValue().trim().length() == 0
                    && !ALLOWED_EMPTY.contains(entry.getKey())) {
                emptyEs.add(entry.getKey());
            }
        }
        Check.ok(emptyEs.isEmpty(), "ningún texto español vacío"
                + (emptyEs.isEmpty() ? "" : " (vacíos: " + preview(emptyEs) + ")"));

        // La misma comprobación en inglés: un valor vacío en values-en deja la
        // pantalla en blanco al cambiar de idioma y la paridad de claves no lo
        // detecta.
        List<String> emptyEn = new ArrayList<String>();
        for (Map.Entry<String, String> entry : en.entrySet()) {
            if (entry.getValue().trim().length() == 0
                    && !ALLOWED_EMPTY.contains(entry.getKey())) {
                emptyEn.add(entry.getKey());
            }
        }
        Check.ok(emptyEn.isEmpty(), "ningún texto inglés vacío"
                + (emptyEn.isEmpty() ? "" : " (vacíos: " + preview(emptyEn) + ")"));

        // Mismos argumentos de formato en los dos idiomas: un %1$s de menos, un
        // %1$d cambiado por %1$s o un argumento reordenado rompen esa pantalla.
        List<String> badFormat = new ArrayList<String>();
        List<String> malformedFormat = new ArrayList<String>();
        for (Map.Entry<String, String> entry : es.entrySet()) {
            String translated = en.get(entry.getKey());
            if (translated == null) {
                continue;
            }
            String esSignature = formatSignature(entry.getValue());
            String enSignature = formatSignature(translated);
            if (esSignature.startsWith("!") || enSignature.startsWith("!")) {
                malformedFormat.add(entry.getKey() + " ("
                        + (esSignature.startsWith("!") ? esSignature : enSignature) + ")");
            }
            if (!esSignature.equals(enSignature)) {
                badFormat.add(entry.getKey() + " (ES «" + esSignature
                        + "», EN «" + enSignature + "»)");
            }
        }
        Check.ok(malformedFormat.isEmpty(), "los marcadores de formato son válidos"
                + (malformedFormat.isEmpty() ? "" : " (inválidos: "
                        + preview(malformedFormat) + ")"));
        Check.ok(badFormat.isEmpty(), "los marcadores %1$s coinciden en ES y EN"
                + (badFormat.isEmpty() ? "" : " (distintos: " + preview(badFormat) + ")"));

        // Listas (mercados, calidades, servidores, tiers): mismo nombre y mismo
        // número de elementos en los dos idiomas.
        Map<String, Integer> esArrays = arrays("res/values");
        Map<String, Integer> enArrays = arrays("res/values-en");
        Check.eq("mismas listas en ES y EN", new TreeSet<String>(esArrays.keySet()),
                new TreeSet<String>(enArrays.keySet()));
        List<String> badCount = new ArrayList<String>();
        for (Map.Entry<String, Integer> entry : esArrays.entrySet()) {
            Integer other = enArrays.get(entry.getKey());
            if (other != null && !other.equals(entry.getValue())) {
                badCount.add(entry.getKey() + " (ES " + entry.getValue()
                        + ", EN " + other + ")");
            }
        }
        Check.ok(badCount.isEmpty(), "las listas tienen los mismos elementos"
                + (badCount.isEmpty() ? "" : " (distintos: " + preview(badCount) + ")"));

        // Plurales ("1 lote" / "2 lotes"): mismos nombres, mismas cantidades y
        // mismos argumentos de formato (índice y tipo) en los dos idiomas.
        Map<String, Map<String, String>> esPlurals = pluralSignatures("res/values");
        Map<String, Map<String, String>> enPlurals = pluralSignatures("res/values-en");
        Check.ok(!esPlurals.isEmpty(), "hay plurales definidos (" + esPlurals.size() + ")");
        Check.eq("los mismos plurales en ES y EN",
                new TreeSet<String>(esPlurals.keySet()),
                new TreeSet<String>(enPlurals.keySet()));

        List<String> badPlurals = new ArrayList<String>();
        for (Map.Entry<String, Map<String, String>> entry : esPlurals.entrySet()) {
            Map<String, String> translated = enPlurals.get(entry.getKey());
            if (translated == null) {
                continue;
            }
            Map<String, String> source = entry.getValue();
            if (!new TreeSet<String>(source.keySet())
                    .equals(new TreeSet<String>(translated.keySet()))) {
                badPlurals.add(entry.getKey() + " (cantidades ES " + source.keySet()
                        + ", EN " + translated.keySet() + ")");
                continue;
            }
            for (Map.Entry<String, String> item : source.entrySet()) {
                String quantity = item.getKey();
                String esSignature = item.getValue();
                String enSignature = translated.get(quantity);
                if (esSignature.startsWith("!") || enSignature.startsWith("!")) {
                    badPlurals.add(entry.getKey() + "." + quantity + " ("
                            + (esSignature.startsWith("!") ? esSignature : enSignature) + ")");
                } else if (!esSignature.equals(enSignature)) {
                    badPlurals.add(entry.getKey() + "." + quantity + " (ES «"
                            + esSignature + "», EN «" + enSignature + "»)");
                } else if (hasStringQuantity(esSignature)) {
                    // getQuantityString(formato, n, …): el primer argumento es
                    // la cantidad, así que %1$s recibiría un entero.
                    badPlurals.add(entry.getKey() + "." + quantity
                            + " (la cantidad no puede ser %1$s)");
                }
            }
        }
        Check.ok(badPlurals.isEmpty(),
                "los plurales tienen los mismos nombres, cantidades y tipos en ES y EN"
                        + (badPlurals.isEmpty() ? "" : " (revisar: " + preview(badPlurals) + ")"));
    }

    /** Plurales de un directorio: nombre → cantidad → firma de formato. */
    private static Map<String, Map<String, String>> pluralSignatures(String dir)
            throws IOException {
        Map<String, Map<String, String>> out = new LinkedHashMap<String, Map<String, String>>();
        List<String> files = Fs.list(dir, ".xml");
        for (int i = 0; i < files.size(); i++) {
            Matcher block = PLURALS_BLOCK.matcher(Fs.read(files.get(i)));
            while (block.find()) {
                Map<String, String> items = new LinkedHashMap<String, String>();
                Matcher item = PLURAL_ITEM.matcher(block.group(2));
                while (item.find()) {
                    items.put(item.group(1), formatSignature(item.group(2)));
                }
                out.put(block.group(1), items);
            }
        }
        return out;
    }

    /** Listas {@code <string-array>} de un directorio: nombre → nº de elementos. */
    private static Map<String, Integer> arrays(String dir) throws IOException {
        Map<String, Integer> out = new LinkedHashMap<String, Integer>();
        List<String> files = Fs.list(dir, ".xml");
        for (int i = 0; i < files.size(); i++) {
            String text = Fs.read(files.get(i));
            Matcher block = ARRAY_BLOCK.matcher(text);
            while (block.find()) {
                Matcher item = ARRAY_ITEM.matcher(block.group(2));
                int count = 0;
                while (item.find()) {
                    count++;
                }
                out.put(block.group(1), Integer.valueOf(count));
            }
        }
        return out;
    }

    /** Carga todas las claves de un directorio de recursos. */
    private static Map<String, String> load(String dir) throws IOException {
        Map<String, String> out = new LinkedHashMap<String, String>();
        List<String> files = Fs.list(dir, ".xml");
        List<String> duplicated = new ArrayList<String>();
        for (int i = 0; i < files.size(); i++) {
            String text = Fs.read(files.get(i));
            Matcher matcher = STRING_TAG.matcher(text);
            while (matcher.find()) {
                put(out, duplicated, matcher.group(1), matcher.group(2));
            }
            Matcher empty = STRING_EMPTY_TAG.matcher(text);
            while (empty.find()) {
                put(out, duplicated, empty.group(1), "");
            }
        }
        Check.ok(duplicated.isEmpty(), "sin claves repetidas en " + dir
                + (duplicated.isEmpty() ? "" : " (repetidas: " + preview(duplicated) + ")"));
        return out;
    }

    private static void put(Map<String, String> target, List<String> duplicated,
                            String key, String value) {
        if (target.containsKey(key)) {
            duplicated.add(key);
        }
        target.put(key, value);
    }

    private static List<String> missing(Set<String> from, Set<String> other) {
        List<String> out = new ArrayList<String>();
        for (String key : from) {
            if (!other.contains(key)) {
                out.add(key);
            }
        }
        return out;
    }

    /**
     * Firma de los argumentos de formato de un texto: índice y tipo en el orden
     * en que aparecen ({@code "1:s 2:d"}). Devuelve una cadena que empieza por
     * {@code "!"} si el marcador no es válido.
     */
    private static String formatSignature(String value) {
        Matcher matcher = FORMAT_ARG.matcher(value);
        StringBuilder out = new StringBuilder();
        Map<Integer, String> types = new LinkedHashMap<Integer, String>();
        while (matcher.find()) {
            int index;
            try {
                index = Integer.parseInt(matcher.group(1));
            } catch (NumberFormatException notANumber) {
                return "!índice no numérico";
            }
            String type = matcher.group(2);
            if (index < 1) {
                return "!índice " + index;
            }
            if (!"s".equals(type) && !"d".equals(type)) {
                return "!tipo %" + index + "$" + type;
            }
            String previous = types.get(Integer.valueOf(index));
            if (previous != null && !previous.equals(type)) {
                return "!índice " + index + " usado como " + previous
                        + " y como " + type;
            }
            types.put(Integer.valueOf(index), type);
            if (out.length() > 0) {
                out.append(' ');
            }
            out.append(index).append(':').append(type);
        }
        return out.toString();
    }

    /** ¿La firma usa {@code %1$s}? En un plural el argumento 1 es la cantidad. */
    private static boolean hasStringQuantity(String signature) {
        return (" " + signature + " ").contains(" 1:s ");
    }

    private static String preview(List<String> values) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < values.size() && i < 8; i++) {
            if (i > 0) {
                out.append(", ");
            }
            out.append(values.get(i));
        }
        if (values.size() > 8) {
            out.append(" … (+").append(values.size() - 8).append(")");
        }
        return out.toString();
    }
}

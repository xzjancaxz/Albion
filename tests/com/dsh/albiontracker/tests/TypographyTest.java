package com.dsh.albiontracker.tests;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Escala tipográfica de la app.
 *
 * <p>Antes se usaban dieciséis tamaños distintos (9, 10, 11, 12, 13, 14, 15,
 * 16, 17, 18, 19, 20, 21, 22, 24 y 26sp), mezcla de dos generaciones de
 * diseño. Ahora hay una escala cerrada y esta prueba impide que vuelva a
 * dispersarse: cualquier tamaño nuevo tiene que entrar en la lista.</p>
 *
 * <p>Se revisan los layouts (incluidos los {@code textSize="@dimen/..."} y los
 * valores decimales), los {@code textSize} de los estilos de
 * {@code res/values/styles.xml}, las dimensiones {@code sp} declaradas en
 * {@code res/values/dimens.xml} (y sus variantes con calificador) y las
 * llamadas a {@code setTextSize}, tanto con literal suelto como con
 * {@code COMPLEX_UNIT_SP} explícito. También se revisan los fuentes Kotlin
 * ({@code .kt}), que javac no compila pero acaban en el mismo APK.</p>
 *
 * <p>10 micro · 11 pie · 12 etiqueta · 13 cuerpo · 14 cuerpo destacado ·
 * 15 título · 16 título grande · 18 pantalla · 20 destacado · 22 cifra ·
 * 24 display</p>
 */
final class TypographyTest {

    private static final int[] ALLOWED = {10, 11, 12, 13, 14, 15, 16, 18, 20, 22, 24};

    /** Cualquier textSize de un layout, también @dimen/... y decimales. */
    private static final Pattern LAYOUT_SIZE =
            Pattern.compile("textSize\\s*=\\s*\"([^\"]*)\"");
    /** Cualquier setTextSize(...); los argumentos se analizan aparte. */
    private static final Pattern CODE_SIZE =
            Pattern.compile("setTextSize\\s*\\(([^)]*)\\)");
    /** Valor numérico con unidad: 13sp, 13.5sp, 12dp... */
    private static final Pattern DIMENSION =
            Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(sp|dp|dip|px|pt|in|mm)");
    /** Literal numérico de Java: 13, 13f, 13.5f. */
    private static final Pattern CODE_LITERAL =
            Pattern.compile("(\\d+(?:\\.\\d+)?)[fFdD]?");
    /** setTextSize(TypedValue.COMPLEX_UNIT_XXX, valor). */
    private static final Pattern EXPLICIT_UNIT = Pattern.compile(
            "(?:(?:android\\.util\\.)?TypedValue\\.)?(COMPLEX_UNIT_[A-Z_]+)\\s*,\\s*(.+)");
    /** Declaración <dimen name="x">valor</dimen>. */
    private static final Pattern DIMEN_DECL = Pattern.compile(
            "<dimen\\s+name\\s*=\\s*\"([^\"]+)\"\\s*>([^<]*)</dimen>");
    /** textSize declarado como item de un estilo (res/values/styles.xml). */
    private static final Pattern STYLE_SIZE = Pattern.compile(
            "name\\s*=\\s*\"android:textSize\"\\s*>([^<]*)<");

    private static final String DIMEN_PREFIX = "@dimen/";

    private TypographyTest() {
    }

    static void run() throws IOException {
        Check.group("Escala tipográfica");

        Map<String, List<String>> dimenRefs = new HashMap<String, List<String>>();
        List<String> badLayouts = new ArrayList<String>();
        TreeSet<Integer> usedLayouts = new TreeSet<Integer>();
        List<String> files = Fs.list("res/layout", ".xml");
        for (int i = 0; i < files.size(); i++) {
            collectLayout(Fs.read(files.get(i)), files.get(i), usedLayouts,
                    badLayouts, dimenRefs);
        }

        // Los estilos también fijan textSize y acaban en los layouts: se
        // vigilan con la misma escala cerrada.
        int styleSizes = collectStyles("res/values/styles.xml", usedLayouts,
                badLayouts, dimenRefs);
        Check.ok(styleSizes > 0, "se revisan los textSize de styles.xml ("
                + styleSizes + " declarados)");

        // Los @dimen de los layouts solo se pueden validar contra las
        // definiciones reales, no contra una lista de nombres.
        Map<String, List<String>> dimens = readDimens();
        validateDimens(dimens, dimenRefs, usedLayouts, badLayouts);

        Check.ok(badLayouts.isEmpty(), "los layouts, estilos y dimens usan la escala"
                + (badLayouts.isEmpty() ? "" : " (fuera: " + preview(badLayouts) + ")"));

        List<String> badCode = new ArrayList<String>();
        TreeSet<Integer> usedCode = new TreeSet<Integer>();
        List<String> sources = new ArrayList<String>();
        collectSources("src/com/dsh/albiontracker", sources);
        for (int i = 0; i < sources.size(); i++) {
            collectCode(Fs.read(sources.get(i)), sources.get(i), usedCode, badCode);
        }
        Check.ok(badCode.isEmpty(), "el código usa la escala"
                + (badCode.isEmpty() ? "" : " (fuera: " + preview(badCode) + ")"));

        Check.ok(usedLayouts.size() >= 5, "hay variedad de tamaños ("
                + usedLayouts.size() + " distintos en layouts y estilos)");
    }

    /** Recorre un directorio de fuentes (.java y .kt) y apunta los archivos. */
    private static void collectSources(String dir, List<String> out) throws IOException {
        java.io.File folder = new java.io.File(dir);
        java.io.File[] children = folder.listFiles();
        if (children == null) {
            return;
        }
        java.util.Arrays.sort(children);
        for (int i = 0; i < children.length; i++) {
            if (children[i].isDirectory()) {
                collectSources(children[i].getPath(), out);
            } else if (children[i].getName().endsWith(".java")
                    || children[i].getName().endsWith(".kt")) {
                out.add(children[i].getPath());
            }
        }
    }

    /**
     * Un textSize de layout: literal con unidad o referencia a {@code @dimen}.
     * Las referencias se guardan para resolverlas cuando se lean los dimens.
     */
    private static void collectLayout(String text, String file, TreeSet<Integer> used,
                                      List<String> bad,
                                      Map<String, List<String>> dimenRefs) {
        Matcher matcher = LAYOUT_SIZE.matcher(text);
        while (matcher.find()) {
            checkSize(matcher.group(1).trim(), file, used, bad, dimenRefs);
        }
    }

    /**
     * Recorre los estilos de {@code res/values/styles.xml}: los textSize
     * declarados ahí llegan a los layouts y no pueden saltarse la escala.
     * Devuelve cuántos se han revisado.
     */
    private static int collectStyles(String file, TreeSet<Integer> used,
                                     List<String> bad,
                                     Map<String, List<String>> dimenRefs) throws IOException {
        int found = 0;
        Matcher matcher = STYLE_SIZE.matcher(Fs.read(file));
        while (matcher.find()) {
            found++;
            checkSize(matcher.group(1).trim(), file, used, bad, dimenRefs);
        }
        return found;
    }

    /**
     * Valida un textSize suelto: referencia a {@code @dimen}, que se resuelve
     * al leer los dimens, o valor en sp que entre en la escala cerrada.
     */
    private static void checkSize(String value, String file, TreeSet<Integer> used,
                                  List<String> bad,
                                  Map<String, List<String>> dimenRefs) {
        if (value.startsWith(DIMEN_PREFIX)) {
            String name = value.substring(DIMEN_PREFIX.length()).trim();
            List<String> where = dimenRefs.get(name);
            if (where == null) {
                where = new ArrayList<String>();
                dimenRefs.put(name, where);
            }
            where.add(file);
            return;
        }
        String unit = unitOf(value);
        int size = "sp".equals(unit) ? wholeSp(value) : -1;
        if (size < 0) {
            bad.add(file + ": " + value);
            return;
        }
        used.add(Integer.valueOf(size));
        if (!isAllowed(size)) {
            bad.add(file + ": " + value);
        }
    }

    /** Llamadas a setTextSize: literal suelto o con COMPLEX_UNIT_SP delante. */
    private static void collectCode(String text, String file, TreeSet<Integer> used,
                                    List<String> bad) {
        Matcher matcher = CODE_SIZE.matcher(text);
        while (matcher.find()) {
            String args = matcher.group(1).trim();
            String literal;
            Matcher explicit = EXPLICIT_UNIT.matcher(args);
            if (explicit.matches()) {
                if (!"COMPLEX_UNIT_SP".equals(explicit.group(1))) {
                    // Cualquier otra unidad (dip, px...) rompe la escala en sp.
                    bad.add(file + ": " + args);
                    continue;
                }
                literal = explicit.group(2).trim();
            } else if (args.indexOf(',') >= 0) {
                // Dos argumentos que no reconocemos: no se puede validar.
                continue;
            } else {
                literal = args;
            }
            Matcher number = CODE_LITERAL.matcher(literal);
            if (!number.matches()) {
                // Variable o expresión: no comprobable estáticamente.
                continue;
            }
            int size = wholeInt(number.group(1));
            if (size < 0) {
                bad.add(file + ": " + literal);
                continue;
            }
            used.add(Integer.valueOf(size));
            if (!isAllowed(size)) {
                bad.add(file + ": " + literal);
            }
        }
    }

    /** Lee todas las definiciones de dimens.xml, incluidas las de calificadores. */
    private static Map<String, List<String>> readDimens() throws IOException {
        Map<String, List<String>> out = new HashMap<String, List<String>>();
        java.io.File res = new java.io.File("res");
        java.io.File[] dirs = res.listFiles();
        if (dirs == null) {
            return out;
        }
        java.util.Arrays.sort(dirs);
        for (int i = 0; i < dirs.length; i++) {
            if (!dirs[i].isDirectory() || !dirs[i].getName().startsWith("values")) {
                continue;
            }
            java.io.File dimenFile = new java.io.File(dirs[i], "dimens.xml");
            if (!dimenFile.isFile()) {
                continue;
            }
            String path = "res/" + dirs[i].getName() + "/dimens.xml";
            Matcher matcher = DIMEN_DECL.matcher(Fs.read(path));
            while (matcher.find()) {
                String name = matcher.group(1).trim();
                List<String> definitions = out.get(name);
                if (definitions == null) {
                    definitions = new ArrayList<String>();
                    out.put(name, definitions);
                }
                definitions.add(path + "=" + matcher.group(2).trim());
            }
        }
        return out;
    }

    /**
     * Valida dos cosas: toda dimensión declarada en sp entra en la escala y
     * toda referencia {@code @dimen/x} de un textSize existe y es sp.
     */
    private static void validateDimens(Map<String, List<String>> dimens,
                                       Map<String, List<String>> refs,
                                       TreeSet<Integer> used, List<String> bad) {
        for (Map.Entry<String, List<String>> entry : dimens.entrySet()) {
            String name = entry.getKey();
            List<String> definitions = entry.getValue();
            for (int i = 0; i < definitions.size(); i++) {
                String definition = definitions.get(i);
                int eq = definition.indexOf('=');
                String path = definition.substring(0, eq);
                String value = definition.substring(eq + 1);
                String unit = unitOf(value);
                if ("sp".equals(unit)) {
                    int size = wholeSp(value);
                    if (size < 0 || !isAllowed(size)) {
                        bad.add(path + ": " + value);
                    } else {
                        used.add(Integer.valueOf(size));
                    }
                } else if (refs.containsKey(name)) {
                    // Un textSize no puede apuntar a una dimensión que no sea sp.
                    bad.add(path + ": " + value);
                }
            }
        }
        for (Map.Entry<String, List<String>> entry : refs.entrySet()) {
            if (dimens.containsKey(entry.getKey())) {
                continue;
            }
            List<String> where = entry.getValue();
            for (int i = 0; i < where.size(); i++) {
                bad.add(where.get(i) + ": @dimen/" + entry.getKey());
            }
        }
    }

    /** Unidad de un valor con dimensión, o {@code null} si no es numérico. */
    private static String unitOf(String value) {
        Matcher matcher = DIMENSION.matcher(value);
        return matcher.matches() ? matcher.group(2) : null;
    }

    /**
     * Convierte un valor en sp a entero. Devuelve -1 si no es un entero exacto:
     * 13sp y 13.0sp valen 13; 13.5sp no entra en la escala cerrada.
     */
    private static int wholeSp(String value) {
        Matcher matcher = DIMENSION.matcher(value);
        if (!matcher.matches() || !"sp".equals(matcher.group(2))) {
            return -1;
        }
        return wholeInt(matcher.group(1));
    }

    /** Entero exacto a partir de un literal numérico; -1 si tiene fracción. */
    private static int wholeInt(String number) {
        int dot = number.indexOf('.');
        if (dot >= 0) {
            for (int i = dot + 1; i < number.length(); i++) {
                if (number.charAt(i) != '0') {
                    return -1;
                }
            }
            number = number.substring(0, dot);
        }
        try {
            return Integer.parseInt(number);
        } catch (NumberFormatException notANumber) {
            return -1;
        }
    }

    private static boolean isAllowed(int size) {
        for (int i = 0; i < ALLOWED.length; i++) {
            if (ALLOWED[i] == size) {
                return true;
            }
        }
        return false;
    }

    private static String preview(List<String> values) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < values.size() && i < 6; i++) {
            if (i > 0) {
                out.append(", ");
            }
            out.append(values.get(i));
        }
        if (values.size() > 6) {
            out.append(" … (+").append(values.size() - 6).append(")");
        }
        return out.toString();
    }
}

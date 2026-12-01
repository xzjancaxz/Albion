package com.dsh.albiontracker.tests;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Reglas de arquitectura del proyecto, comprobadas sobre el código fuente.
 *
 * <p>No se mueven carpetas: se vigila que las dependencias vayan en un solo
 * sentido y que no vuelvan componentes que ya se retiraron. Si alguien (yo
 * mismo, en una sesión futura) rompe la regla, la batería falla y se ve el
 * archivo exacto.</p>
 */
final class ArchitectureTest {

    /** Dónde vive el código, relativo a la raíz del proyecto. */
    private static final String SRC = "src/com/dsh/albiontracker";

    /**
     * Creación de un hilo propio: Thread, HandlerThread, Timer, pools y
     * ejecutores. Se comprueba línea a línea sobre el código sin comentarios.
     */
    private static final Pattern THREAD_CREATION = Pattern.compile(
            "new\\s+(?:java\\.lang\\.)?Thread\\s*\\("
                    + "|new\\s+(?:android\\.os\\.)?HandlerThread\\s*\\("
                    + "|new\\s+(?:java\\.util\\.)?Timer\\s*\\("
                    + "|new\\s+(?:Scheduled)?ThreadPoolExecutor\\s*\\("
                    + "|new\\s+ForkJoinPool\\s*\\("
                    + "|Executors\\s*\\.\\s*new[A-Za-z0-9_]*\\s*\\(");

    /** Uso real de DataThread (DataThread.run/post), no una mención suelta. */
    private static final Pattern DATA_THREAD_USE = Pattern.compile("\\bDataThread\\s*\\.");

    /**
     * Hilos propios admitidos, por archivo y por símbolo/línea. No se exime el
     * archivo entero: cada creación de hilo tiene que coincidir con una de sus
     * excepciones, así que un hilo nuevo en estos archivos sigue fallando.
     */
    private static final String[][] ALLOWED_THREADS = {
            // Tarea única de JobScheduler (dos pasadas no pueden solaparse).
            {"AutoSyncJobService.java",
                    "Executors\\s*\\.\\s*newSingleThreadExecutor\\s*\\("},
            // Hilo que se interrumpe al parar la captura y volcado periódico.
            {"CaptureService.java",
                    "\\bfinalFlush\\s*=\\s*new\\s+Thread\\s*\\("},
            {"CaptureService.java",
                    "\\bflushThread\\s*=\\s*new\\s+android\\.os\\.HandlerThread\\s*\\("},
            {"CaptureReceiver.java",
                    "\\bThread\\s+thread\\s*=\\s*new\\s+Thread\\s*\\("},
            // Implementación del hilo de datos (DataThread).
            {"DataThread.java",
                    "Executors\\s*\\.\\s*newFixedThreadPool\\s*\\("},
            {"DataThread.java",
                    "\\bThread\\s+thread\\s*=\\s*new\\s+Thread\\s*\\("},
            // Cargadores de iconos con su propia cola.
            {"Icons.java",
                    "Executors\\s*\\.\\s*newFixedThreadPool\\s*\\("},
            {"Icons.java",
                    "\\bThread\\s+thread\\s*=\\s*new\\s+Thread\\s*\\("},
            {"MobIcons.java",
                    "Executors\\s*\\.\\s*newFixedThreadPool\\s*\\("},
            {"MobIcons.java",
                    "\\bThread\\s+thread\\s*=\\s*new\\s+Thread\\s*\\("},
            // Sincronización interrumpible de Mercado.
            {"MarketPage.java",
                    "new\\s+Thread\\s*\\(\\s*body\\s*\\)"},
            // Escritor dedicado de la cola de log (AppLog.ensureWriter): la
            // excepción se ata a la llamada a writerLoop, no a todo el archivo.
            {"AppLog.java",
                    "^\\s*Thread\\s+thread\\s*=\\s*new\\s+Thread\\s*\\(",
                    "writerLoop\\s*\\("},
    };

    private ArchitectureTest() {
    }

    static void run() {
        Check.group("Arquitectura y regresiones");

        // --- 1. La capa de datos no puede depender de la interfaz ----------
        try {
            List<String> offenders = new ArrayList<String>();
            for (String file : javaFiles(SRC + "/data")) {
                if (importsFrom(Fs.read(file), "com.dsh.albiontracker.ui")) {
                    offenders.add(file);
                }
            }
            Check.ok(offenders.isEmpty(),
                    "data/ no importa ui/ (revisar " + offenders + ")");
        } catch (java.io.IOException error) {
            Check.ok(false, "no se pudo leer data/: " + error.getMessage());
        }

        // --- 2. Las clases puras no importan Android ----------------------
        try {
            List<String> offenders = new ArrayList<String>();
            for (String file : javaFiles(SRC + "/data")) {
                String name = simpleName(file);
                if (isPure(name) && importsFrom(Fs.read(file), "android")) {
                    offenders.add(name);
                }
            }
            Check.ok(offenders.isEmpty(),
                    "las clases de dominio siguen sin Android (revisar " + offenders + ")");
        } catch (java.io.IOException error) {
            Check.ok(false, "no se pudo comprobar la pureza: " + error.getMessage());
        }

        // --- 3. No vuelve ListView a la app -------------------------------
        try {
            List<String> offenders = new ArrayList<String>();
            for (String file : javaFiles(SRC)) {
                String text = Fs.read(file);
                // Solo el uso real: import o cast, no los comentarios.
                if (text.contains("android.widget.ListView")
                        || text.contains("(ListView)")) {
                    offenders.add(simpleName(file));
                }
            }
            Check.ok(offenders.isEmpty(),
                    "no queda ListView (revisar " + offenders + ")");
        } catch (java.io.IOException error) {
            Check.ok(false, "no se pudo comprobar ListView: " + error.getMessage());
        }

        // --- 4. Los hilos de la interfaz pasan por DataThread -------------
        try {
            // Cada archivo tiene sus excepciones por línea/símbolo (arriba).
            // En el resto, cada línea que crea un hilo tiene que usarlo de
            // verdad en esa misma línea. Así un comentario que diga
            // "DataThread" ya no satisface la regla.
            List<String> offenders = new ArrayList<String>();
            for (String file : javaFiles(SRC)) {
                String name = simpleName(file);
                String[] lines = stripComments(Fs.read(file)).split("\n", -1);
                for (int i = 0; i < lines.length; i++) {
                    String line = lines[i];
                    if (!THREAD_CREATION.matcher(line).find()) {
                        continue;
                    }
                    if (allowedThread(name, lines, i)) {
                        continue;
                    }
                    if (DATA_THREAD_USE.matcher(line).find()) {
                        continue;
                    }
                    offenders.add(name + ":" + (i + 1) + " " + line.trim());
                }
            }
            Check.ok(offenders.isEmpty(),
                    "el trabajo de datos usa DataThread (revisar " + offenders + ")");
        } catch (java.io.IOException error) {
            Check.ok(false, "no se pudo comprobar DataThread: " + error.getMessage());
        }

        // --- 5. Las listas usan RecyclerView + separación -----------------
        try {
            String market = Fs.read(SRC + "/ui/pager/MarketPage.java");
            Check.ok(market.contains("RecyclerView.Adapter"),
                    "Mercado sigue con RecyclerView");
            Check.ok(market.contains("ListDecoration"),
                    "Mercado conserva la separación entre tarjetas");
            String catalog = Fs.read(SRC + "/ui/pager/CatalogPage.java");
            Check.ok(catalog.contains("ListDecoration"),
                    "Catálogo conserva la separación entre tarjetas");
        } catch (java.io.IOException error) {
            Check.ok(false, "no se pudieron revisar las listas: " + error.getMessage());
        }

        // --- 6. Los importes se formatean con el idioma de la app ---------
        try {
            String ui = Fs.read(SRC + "/ui/Ui.java");
            Check.ok(!ui.contains("getIntegerInstance(Locale.getDefault())"),
                    "Ui no formatea con el idioma del móvil");
            Check.ok(ui.contains("setLocale"),
                    "Ui acepta el idioma de la app");
            String helper = Fs.read(SRC + "/ui/LocaleHelper.java");
            Check.ok(helper.contains("Ui.setLocale"),
                    "LocaleHelper avisa a Ui del idioma");
        } catch (java.io.IOException error) {
            Check.ok(false, "no se pudo revisar el formato: " + error.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // Utilidades
    // ------------------------------------------------------------------

    /** ¿La línea que crea el hilo es una excepción localizada de ese archivo? */
    private static boolean allowedThread(String fileName, String[] lines, int index) {
        for (int i = 0; i < ALLOWED_THREADS.length; i++) {
            String[] exception = ALLOWED_THREADS[i];
            if (!exception[0].equals(fileName)) {
                continue;
            }
            if (!Pattern.compile(exception[1]).matcher(lines[index]).find()) {
                continue;
            }
            if (exception.length < 3) {
                return true;
            }
            // Excepción por símbolo: además exige que el contexto cercano
            // mencione el símbolo que la justifica (p. ej. writerLoop).
            StringBuilder window = new StringBuilder();
            for (int j = index; j < lines.length && j <= index + 8; j++) {
                window.append(lines[j]).append('\n');
            }
            if (Pattern.compile(exception[2]).matcher(window).find()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Clases que deben seguir sin depender de Android (dominio puro).
     *
     * <p>Se comparan por nombre sin extensión: el dominio se portó a Kotlin en
     * la Fase 3 y antes esta lista pedía literalmente {@code Tax.java}, así que
     * 9 de las 10 clases dejaron de comprobarse sin que se notara (un
     * {@code import android.util.Log} en {@code Item.kt} pasaba las 144).</p>
     */
    private static boolean isPure(String name) {
        String base = baseName(name);
        return "Tax".equals(base)
                || "Item".equals(base)
                || "Order".equals(base)
                || "Stock".equals(base)
                || "Sale".equals(base)
                || "PriceLog".equals(base)
                || "Stats".equals(base)
                || "QualityFlags".equals(base)
                || "PriceApiException".equals(base)
                || "ImportSummary".equals(base);
    }

    /** Nombre de archivo sin extensión: {@code Tax.java} y {@code Tax.kt} → {@code Tax}. */
    private static String baseName(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot < 0 ? fileName : fileName.substring(0, dot);
    }

    private static boolean importsFrom(String source, String prefix) {
        int from = 0;
        while (true) {
            int index = source.indexOf("import " + prefix, from);
            if (index < 0) {
                return false;
            }
            // "import android." no debe confundirse con "import androidx.".
            int end = index + ("import " + prefix).length();
            if (end >= source.length() || source.charAt(end) == '.'
                    || source.charAt(end) == ';' || source.charAt(end) == '*') {
                return true;
            }
            from = end;
        }
    }

    /**
     * Sustituye comentarios y literales de texto por espacios, conservando las
     * líneas y las columnas. Lo que se lee en el fuente no puede usarse para
     * satisfacer la regla de los hilos.
     */
    private static String stripComments(String text) {
        char[] out = text.toCharArray();
        boolean block = false;
        boolean string = false;
        boolean character = false;
        for (int i = 0; i < out.length; i++) {
            char c = out[i];
            if (block) {
                if (c == '*' && i + 1 < out.length && out[i + 1] == '/') {
                    out[i] = ' ';
                    out[i + 1] = ' ';
                    i++;
                    block = false;
                } else if (c != '\n') {
                    out[i] = ' ';
                }
                continue;
            }
            if (string || character) {
                if (c == '\\' && i + 1 < out.length) {
                    out[i] = ' ';
                    out[i + 1] = ' ';
                    i++;
                } else if (string && c == '"') {
                    out[i] = ' ';
                    string = false;
                } else if (character && c == '\'') {
                    out[i] = ' ';
                    character = false;
                } else if (c != '\n') {
                    out[i] = ' ';
                }
                continue;
            }
            if (c == '/' && i + 1 < out.length && out[i + 1] == '*') {
                out[i] = ' ';
                out[i + 1] = ' ';
                i++;
                block = true;
            } else if (c == '/' && i + 1 < out.length && out[i + 1] == '/') {
                while (i < out.length && out[i] != '\n') {
                    out[i] = ' ';
                    i++;
                }
                if (i < out.length) {
                    // El salto de línea se conserva para no perder las líneas.
                    i--;
                }
            } else if (c == '"') {
                out[i] = ' ';
                string = true;
            } else if (c == '\'') {
                out[i] = ' ';
                character = true;
            }
        }
        return new String(out);
    }

    /** Todos los fuentes (.java y .kt) de un directorio y sus subdirectorios. */
    private static List<String> javaFiles(String relativeDir) throws java.io.IOException {
        List<String> out = new ArrayList<String>();
        collect(relativeDir, out);
        return out;
    }

    private static void collect(String relativeDir, List<String> out) throws java.io.IOException {
        java.io.File dir = new java.io.File(relativeDir);
        java.io.File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        java.util.Arrays.sort(children);
        for (int i = 0; i < children.length; i++) {
            String name = children[i].getName();
            if (children[i].isDirectory()) {
                collect(relativeDir + "/" + name, out);
            } else if (name.endsWith(".java") || name.endsWith(".kt")) {
                out.add(relativeDir + "/" + name);
            }
        }
    }

    private static String simpleName(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? path : path.substring(slash + 1);
    }
}

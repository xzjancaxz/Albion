package com.dsh.albiontracker.tests;

/**
 * Modernización 2026: plataforma 36, AndroidX actualizada y API de resultados.
 *
 * <p>Estas comprobaciones son de contrato de build/arquitectura (como
 * {@code ManifestTest}): evitan que una revisión vuelva a bajar el targetSdk,
 * reintroduzca las versiones viejas de AndroidX o el patrón heredado
 * {@code startActivityForResult}, que ya no usa ninguna pantalla.</p>
 */
final class ModernizationTest {

    private static final String BUILD_GRADLE = "app/build.gradle";
    private static final String MANIFEST = "AndroidManifest.xml";
    private static final String SRC = "src/com/dsh/albiontracker";

    private ModernizationTest() {
    }

    /** Recorre src/ entero (Fs.list no baja de nivel). */
    private static void collect(java.io.File dir, java.util.List<java.io.File> out) {
        java.io.File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        for (int i = 0; i < files.length; i++) {
            if (files[i].isDirectory()) {
                collect(files[i], out);
            } else if (files[i].getName().endsWith(".java")
                    || files[i].getName().endsWith(".kt")) {
                out.add(files[i]);
            }
        }
    }

    static void run() {
        Check.group("Modernización (API 36, AndroidX y Activity Result)");
        try {
            String gradle = Fs.read(BUILD_GRADLE);
            Check.ok(gradle.contains("compileSdk 36"),
                    "se compila contra Android 16 (API 36)");
            Check.ok(gradle.contains("targetSdk 36"),
                    "targetSdk 36 (requisito actual de Play para 2026)");
            Check.ok(gradle.contains("minSdk 26"),
                    "minSdk 26 se mantiene (Android 8.0)");
            Check.ok(gradle.contains("buildToolsVersion '36.0.0'"),
                    "build-tools 36.0.0");
            Check.ok(gradle.contains("androidx.core:core:1.18.0"),
                    "core 1.18.0 (compatible con compileSdk 36)");
            Check.ok(gradle.contains("androidx.activity:activity:1.13.0"),
                    "activity 1.13.0 (Activity Result y predictive back)");
            Check.ok(gradle.contains("androidx.fragment:fragment:1.9.1"),
                    "fragment 1.9.1");
            Check.ok(gradle.contains("androidx.recyclerview:recyclerview:1.4.0"),
                    "recyclerview 1.4.0");
            Check.ok(gradle.contains("com.google.android.material:material:1.14.0"),
                    "Material Components 3 (material 1.14.0)");
            Check.ok(gradle.contains("androidx.appcompat:appcompat:1.8.0"),
                    "AppCompat 1.8.0 (base de Material 3)");

            String workflow = Fs.read(".github/workflows/release.yml");
            Check.ok(workflow.contains("platforms;android-36")
                            && workflow.contains("build-tools;36.0.0"),
                    "el CI instala la plataforma y las build-tools 36");

            String styles = Fs.read("res/values/styles.xml");
            Check.ok(styles.contains("Theme.Material3.Dark.NoActionBar"),
                    "el tema de la app es Material 3 oscuro");
            Check.ok(Fs.read(SRC + "/ui/BaseActivity.java").contains("extends AppCompatActivity"),
                    "las pantallas usan AppCompatActivity");
            Check.ok(Fs.read("res/layout/activity_settings.xml")
                            .contains("com.google.android.material.materialswitch.MaterialSwitch"),
                    "los switches de Ajustes son MaterialSwitch");
            Check.ok(Fs.read(SRC + "/ui/pager/MarketItemDialog.java")
                            .contains("MaterialAlertDialogBuilder"),
                    "los diálogos de Mercado son Material 3");
            Check.ok(Fs.read("res/layout/activity_market.xml").contains("mk_filters")
                            && Fs.read("res/layout/activity_catalog.xml").contains("cat_filters"),
                    "Mercado y Catálogo exponen paneles adaptativos");

            String manifest = Fs.read(MANIFEST);
            Check.ok(manifest.contains("android:enableOnBackInvokedCallback=\"true\""),
                    "predictive back activado en el manifiesto");

            String base = Fs.read(SRC + "/ui/BaseActivity.java");
            Check.ok(base.contains("WindowCompat.setDecorFitsSystemWindows"),
                    "la app se dibuja borde a borde de forma explícita");
            Check.ok(base.contains("ViewCompat.setOnApplyWindowInsetsListener")
                            && base.contains("WindowInsetsCompat.Type.systemBars()"),
                    "el relleno de barras se calcula con los insets reales");
            Check.ok(base.contains("WindowInsetsCompat.Type.ime()"),
                    "el teclado (IME) también cuenta para el relleno inferior");

            String settings = Fs.read(SRC + "/ui/pager/SettingsPage.java");
            Check.ok(settings.contains("ActivityResultContracts.CreateDocument")
                            && settings.contains("ActivityResultContracts.OpenDocument"),
                    "las copias de seguridad usan Activity Result");
            Check.ok(Fs.read(SRC + "/ui/BaseActivity.java")
                            .contains("ActivityResultContracts.StartActivityForResult")
                            && Fs.read(SRC + "/ui/NewOrderSheet.java")
                            .contains("pickCatalogItem("),
                    "el selector de objetos de Nueva orden usa Activity Result");
            Check.ok(Fs.read(SRC + "/ui/CalculatorActivity.java")
                            .contains("ActivityResultContracts.StartActivityForResult"),
                    "el selector de objetos de la Calculadora usa Activity Result");
            Check.ok(!Fs.read(SRC + "/data/CaptureControl.java")
                            .contains("startActivityForResult"),
                    "el control de PCAPdroid ya no espera resultado");

            // Ningún archivo (Java o Kotlin) puede volver al patrón heredado.
            java.util.List<java.io.File> sources = new java.util.ArrayList<java.io.File>();
            collect(new java.io.File(SRC), sources);
            java.util.List<String> legacy = new java.util.ArrayList<String>();
            for (int i = 0; i < sources.size(); i++) {
                java.io.File file = sources.get(i);
                String text = Fs.read(file.getPath());
                if (text.contains("startActivityForResult")
                        || text.contains("protected void onActivityResult")
                        || text.contains("override fun onActivityResult")) {
                    legacy.add(file.getName());
                }
            }
            Check.ok(legacy.isEmpty(),
                    "ninguna pantalla usa startActivityForResult/onActivityResult"
                            + (legacy.isEmpty() ? "" : " (quedan: " + legacy + ")"));
        } catch (java.io.IOException error) {
            Check.ok(false, "no se pudo leer el proyecto: " + error.getMessage());
        }
    }
}

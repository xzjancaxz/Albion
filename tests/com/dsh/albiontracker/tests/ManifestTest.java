package com.dsh.albiontracker.tests;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Coherencia del {@code AndroidManifest.xml}.
 *
 * <p>Lo que se comprueba aquí son cosas que aapt no valida y que solo se
 * notan en el móvil: permisos que faltan (cerraban una pantalla), componentes
 * declarados dos veces, componentes sin {@code android:exported} explícito
 * (obligatorio desde Android 12, targetSdk 31+), clases declaradas que ya no
 * existen y las versiones mínima y de destino con las que se compila.</p>
 *
 * <p>Las versiones viven en {@code app/build.gradle} cuando el manifiesto no
 * trae {@code <uses-sdk>}; si lo trae, además tienen que coincidir con Gradle.</p>
 */
final class ManifestTest {

    private static final String MANIFEST = "AndroidManifest.xml";
    private static final String BUILD_GRADLE = "app/build.gradle";
    private static final String PACKAGE = "com.dsh.albiontracker";

    /** Valores con los que se compila la app (app/build.gradle). */
    private static final int MIN_SDK = 26;
    /** Modernización 2026: Android 16 (API 36), el nivel exigido por Play. */
    private static final int TARGET_SDK = 36;

    private static final String[] REQUIRED_PERMISSIONS = {
            "android.permission.INTERNET",
            "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.FOREGROUND_SERVICE",
            "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.RECEIVE_BOOT_COMPLETED",
            "android.permission.REQUEST_INSTALL_PACKAGES",
            "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"
    };

    private static final Pattern COMPONENT = Pattern.compile(
            "<(activity|service|receiver|provider)\\s([^>]*)>", Pattern.DOTALL);
    private static final Pattern APPLICATION = Pattern.compile(
            "<application\\b([^>]*)>", Pattern.DOTALL);
    private static final Pattern NAME = Pattern.compile("android:name=\"([^\"]+)\"");
    private static final Pattern USES_SDK = Pattern.compile(
            "<uses-sdk\\b([^>]*)>", Pattern.DOTALL);
    private static final Pattern MANIFEST_MIN_SDK = Pattern.compile(
            "android:minSdkVersion\\s*=\\s*\"(\\d+)\"");
    private static final Pattern MANIFEST_TARGET_SDK = Pattern.compile(
            "android:targetSdkVersion\\s*=\\s*\"(\\d+)\"");
    private static final Pattern GRADLE_MIN_SDK = Pattern.compile(
            "\\bminSdk\\s+(\\d+)");
    private static final Pattern GRADLE_TARGET_SDK = Pattern.compile(
            "\\btargetSdk\\s+(\\d+)");
    private static final Pattern QUERIES_BLOCK = Pattern.compile(
            "<queries>(.*?)</queries>", Pattern.DOTALL);
    private static final Pattern QUERY_INTENT = Pattern.compile(
            "<intent>(.*?)</intent>", Pattern.DOTALL);

    private ManifestTest() {
    }

    static void run() throws IOException {
        Check.group("Manifiesto");

        String text = Fs.read(MANIFEST);

        Check.ok(text.contains("package=\"" + PACKAGE + "\""),
                "el paquete es " + PACKAGE);
        Check.ok(text.contains("android:allowBackup=\"false\""),
                "allowBackup desactivado (los datos no salen en copias de Android)");

        // Visibilidad de paquetes para targetSdk 34: sin el <intent> de VIEW el
        // instalador del APK no aparece en queryIntentActivities (la
        // autoactualización no se abría) y sin el <package> no se ve PCAPdroid.
        Matcher queries = QUERIES_BLOCK.matcher(text);
        boolean hasQueries = queries.find();
        Check.ok(hasQueries, "hay bloque <queries> para la visibilidad de paquetes");
        String queriesBlock = hasQueries ? queries.group(1) : "";
        Check.ok(queriesBlock.contains(
                        "<package android:name=\"com.emanuelef.remote_capture\""),
                "PCAPdroid sigue declarado dentro de <queries>");
        boolean viewArchive = false;
        Matcher queryIntent = QUERY_INTENT.matcher(queriesBlock);
        while (queryIntent.find()) {
            String body = queryIntent.group(1);
            if (body.contains("android.intent.action.VIEW")
                    && body.contains("application/vnd.android.package-archive")) {
                viewArchive = true;
            }
        }
        Check.ok(viewArchive, "el instalador de APK es visible: VIEW + "
                + "application/vnd.android.package-archive");

        List<String> missingPermissions = new ArrayList<String>();
        for (int i = 0; i < REQUIRED_PERMISSIONS.length; i++) {
            if (!text.contains(REQUIRED_PERMISSIONS[i])) {
                missingPermissions.add(REQUIRED_PERMISSIONS[i]);
            }
        }
        Check.ok(missingPermissions.isEmpty(), "están los "
                + REQUIRED_PERMISSIONS.length + " permisos que usa la app"
                + (missingPermissions.isEmpty() ? "" : " (faltan: " + missingPermissions + ")"));

        Set<String> seen = new HashSet<String>();
        List<String> duplicated = new ArrayList<String>();
        List<String> withoutExported = new ArrayList<String>();

        Matcher components = COMPONENT.matcher(text);
        while (components.find()) {
            String attributes = components.group(2);
            Matcher name = NAME.matcher(attributes);
            String componentName = name.find() ? name.group(1) : "(sin name)";
            if (!seen.add(componentName)) {
                duplicated.add(componentName);
            }
            if (!attributes.contains("android:exported=")) {
                withoutExported.add(componentName);
            }
        }

        Check.ok(seen.size() > 5, "hay componentes declarados (" + seen.size() + ")");
        Check.ok(duplicated.isEmpty(), "ningún componente declarado dos veces"
                + (duplicated.isEmpty() ? "" : " (repetidos: " + duplicated + ")"));
        Check.ok(withoutExported.isEmpty(),
                "todos los componentes declaran android:exported"
                        + (withoutExported.isEmpty() ? "" : " (sin exported: " + withoutExported + ")"));

        // El <application android:name> también es una clase declarada: si un
        // rename la deja apuntando a una clase inexistente, el sistema no
        // arranca la app y aapt no lo detecta.
        Matcher application = APPLICATION.matcher(text);
        String applicationName = "";
        if (application.find()) {
            Matcher applicationAttr = NAME.matcher(application.group(1));
            if (applicationAttr.find()) {
                applicationName = applicationAttr.group(1);
            }
        }
        Check.ok(applicationName.length() > 0,
                "el <application> declara android:name"
                        + (applicationName.length() > 0 ? "" : " (falta)"));

        // Las clases declaradas tienen que existir: un rename deja el
        // componente apuntando a una clase inexistente y el sistema falla al
        // arrancarlo (o al recibir el broadcast). El <provider> entra en esa
        // lista desde M-18; los de bibliotecas (androidx.*) no tienen fuentes
        // que comprobar y se omiten.
        List<String> missingClasses = new ArrayList<String>();
        String applicationClass = fullyQualified(applicationName);
        if (applicationClass != null && !sourceExists(applicationClass)) {
            missingClasses.add(applicationName);
        }
        for (String componentName : seen) {
            String className = fullyQualified(componentName);
            if (className == null) {
                continue;
            }
            if (!sourceExists(className)) {
                missingClasses.add(componentName);
            }
        }
        Check.ok(missingClasses.isEmpty(),
                "las clases declaradas existen en src/"
                        + (missingClasses.isEmpty() ? "" : " (faltan: " + missingClasses + ")"));

        // minSdk/targetSdk: el manifiesto puede no declararlos (los pone AGP
        // desde build.gradle), así que la fuente de verdad es Gradle. Si el
        // manifiesto los declara, además no pueden contradecirla.
        String gradle = Fs.read(BUILD_GRADLE);
        int gradleMin = sdkValue(gradle, GRADLE_MIN_SDK);
        int gradleTarget = sdkValue(gradle, GRADLE_TARGET_SDK);
        Check.eqNum("minSdk es el esperado", MIN_SDK, gradleMin);
        Check.eqNum("targetSdk es el esperado", TARGET_SDK, gradleTarget);

        Matcher usesSdk = USES_SDK.matcher(text);
        if (usesSdk.find()) {
            String attributes = usesSdk.group(1);
            int manifestMin = sdkValue(attributes, MANIFEST_MIN_SDK);
            int manifestTarget = sdkValue(attributes, MANIFEST_TARGET_SDK);
            Check.eqNum("minSdk del manifiesto coincide con Gradle",
                    gradleMin, manifestMin);
            Check.eqNum("targetSdk del manifiesto coincide con Gradle",
                    gradleTarget, manifestTarget);
        }
    }

    /** Nombre completo de un componente de la app, o {@code null} si es externo. */
    private static String fullyQualified(String componentName) {
        if (componentName.startsWith(".")) {
            return PACKAGE + componentName;
        }
        if (componentName.startsWith(PACKAGE + ".")) {
            return componentName;
        }
        // androidx.* u otras bibliotecas: aquí no hay fuentes que comprobar.
        return null;
    }

    /** True si la clase declarada tiene fuente Java o Kotlin en src/. */
    private static boolean sourceExists(String className) {
        String source = "src/" + className.replace('.', '/');
        return new java.io.File(source + ".java").isFile()
                || new java.io.File(source + ".kt").isFile();
    }

    private static int sdkValue(String text, Pattern pattern) {
        Matcher matcher = pattern.matcher(text);
        if (!matcher.find()) {
            return -1;
        }
        try {
            return Integer.parseInt(matcher.group(1));
        } catch (NumberFormatException notANumber) {
            return -1;
        }
    }
}

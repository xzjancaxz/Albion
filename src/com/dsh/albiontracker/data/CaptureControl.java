package com.dsh.albiontracker.data;

import android.content.Context;
import android.content.Intent;

import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.ActivityResultRegistry;
import androidx.activity.result.contract.ActivityResultContracts;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

/** Control de la captura delegando en PCAPdroid (sin VPN propia). */
public final class CaptureControl {

    /** Paquete de PCAPdroid. */
    public static final String PCAPDROID = "com.emanuelef.remote_capture";

    /** Acción de control que expone PCAPdroid. */
    private static final String CONTROL = "com.emanuelef.remote_capture.CONTROL";

    private CaptureControl() {
    }

    public static boolean installed(Context context) {
        try {
            context.getPackageManager().getPackageInfo(PCAPDROID, 0);
            return true;
        } catch (PackageManager.NameNotFoundException error) {
            return false;
        }
    }

    /** ¿Hay una VPN activa? PCAPdroid usa una VPN local para capturar. */
    public static boolean vpnActive(Context context) {
        try {
            ConnectivityManager manager =
                    (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (manager == null) {
                return false;
            }
            Network active = manager.getActiveNetwork();
            if (active != null) {
                NetworkCapabilities caps = manager.getNetworkCapabilities(active);
                if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                    return true;
                }
            }
        } catch (RuntimeException error) {
            // sin permiso o servicio no disponible: se trata como "sin VPN"
        }
        return false;
    }

    /*
     * Pide a PCAPdroid que empiece a capturar solo el tráfico de Albion.
     * Devuelve false si el intent no se pudo entregar.
     */
    /**
     * Arranca desde una Activity para que PCAPdroid vea al llamador.
     *
     * <p>No se espera resultado: la app no usa ninguno y un
     * la variante que esperaba un resultado solo añadía un callback heredado. PCAPdroid
     * sigue recibiendo el mismo intent de control desde la Activity.</p>
     */
    public static void startFromActivity(android.app.Activity activity) {
        if (activity == null) {
            return;
        }
        try {
            launchFromActivity(activity, buildIntent(activity, "start"), "start");
            com.dsh.albiontracker.AppLog.log("Capture",
                    "start enviado a CaptureCtrl");
        } catch (RuntimeException error) {
            com.dsh.albiontracker.AppLog.log("Capture", "start falló: " + error);
        }
    }

    /** Detiene desde una Activity para que PCAPdroid reconozca al llamador. */
    public static void stopFromActivity(android.app.Activity activity) {
        if (activity == null) {
            return;
        }
        try {
            launchFromActivity(activity, buildIntent(activity, "stop"), "stop");
            com.dsh.albiontracker.AppLog.log("Capture", "stop enviado");
        } catch (RuntimeException error) {
            com.dsh.albiontracker.AppLog.log("Capture", "stop falló: " + error);
        }
    }

    /**
     * Lanza el intent de control para resultado: PCAPdroid solo guarda el
     * permiso permanente si getCallingPackage() devuelve el paquete llamador.
     * Con startActivity el diálogo volvía a salir en cada start/stop.
     */
    private static void launchFromActivity(android.app.Activity activity, Intent intent,
                                           String action) {
        if (activity instanceof ComponentActivity) {
            ComponentActivity component = (ComponentActivity) activity;
            final ActivityResultRegistry registry = component.getActivityResultRegistry();
            final String key = "pcap-control-" + action + "-" + System.nanoTime();
            final java.util.concurrent.atomic.AtomicReference<ActivityResultLauncher<Intent>> ref =
                    new java.util.concurrent.atomic.AtomicReference<>();
            ActivityResultLauncher<Intent> launcher = registry.register(key,
                    new ActivityResultContracts.StartActivityForResult(),
                    new ActivityResultCallback<ActivityResult>() {
                        @Override
                        public void onActivityResult(ActivityResult result) {
                            ActivityResultLauncher<Intent> current = ref.get();
                            if (current != null) {
                                current.unregister();
                            }
                        }
                    });
            ref.set(launcher);
            launcher.launch(intent);
            return;
        }
        activity.startActivity(intent);
    }

    private static Intent buildIntent(Context context, String action) {
        Intent intent = new Intent(CONTROL);
        intent.setClassName(PCAPDROID,
                "com.emanuelef.remote_capture.activities.CaptureCtrl");
        intent.putExtra("action", action);
        if ("start".equals(action)) {
            // Sin esto PCAPdroid recorta el payload y el protocolo queda ilegible.
            intent.putExtra("full_payload", true);
            intent.putExtra("app_filter", "com.albiononline");
            // Exportador TCP («pcap-over-ip»): es el que recomienda PCAPdroid
            // para análisis en tiempo real. El exportador UDP puede perder
            // paquetes (captura parcial).
            intent.putExtra("pcap_dump_mode", "tcp_exporter");
            intent.putExtra("collector_host", "127.0.0.1");
            intent.putExtra("collector_port", CaptureReceiver.PORT);
        }
        String key = new com.dsh.albiontracker.data.Settings(context)
                .pcapdroidApiKey();
        if (key.length() > 0) {
            intent.putExtra("api_key", key);
        }
        return intent;
    }

    /**
     * Lanza el intent de control desde una Activity.
     *
     * <p>Desde Android 10 el sistema bloquea el inicio de actividades en
     * segundo plano, así que lanzarlo con {@code FLAG_ACTIVITY_NEW_TASK} desde
     * un {@code Context} de aplicación no funcionaba y aun así se devolvía
     * {@code true}. Ahora se exige una Activity (la única forma de que el
     * sistema no descarte el intent) y se informa del fallo real.</p>
     */
    private static boolean launch(Context context, String action) {
        if (!(context instanceof android.app.Activity)) {
            com.dsh.albiontracker.AppLog.log("Capture",
                    action + " no lanzado: solo se puede desde una Activity");
            return false;
        }
        try {
            // Mismos ajustes que el arranque manual (full payload, exportador
            // TCP a este receptor): antes el auto-arranque los omitía y el pcap
            // se quedaba en 0 bytes aunque PCAPdroid estuviera capturando.
            context.startActivity(buildIntent(context, action));
            com.dsh.albiontracker.AppLog.log("Capture",
                    action + " enviado a CaptureCtrl");
            return true;
        } catch (RuntimeException error) {
            com.dsh.albiontracker.AppLog.log("Capture", action + " falló: " + error);
            return false;
        }
    }

    public static boolean start(Context context) {
        return launch(context, "start");
    }

    public static boolean stop(Context context) {
        return launch(context, "stop");
    }

    /** Abre la app de PCAPdroid. */
    public static boolean open(Context context) {
        try {
            Intent intent =
                    context.getPackageManager().getLaunchIntentForPackage(PCAPDROID);
            if (intent == null) {
                return false;
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            return true;
        } catch (RuntimeException error) {
            com.dsh.albiontracker.AppLog.log("Capture", "open falló: " + error);
            return false;
        }
    }
}

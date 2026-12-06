package com.dsh.albiontracker.ui;

import android.app.Activity;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.graphics.Typeface;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.StyleSpan;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.data.UpdateChecker;
import com.dsh.albiontracker.data.UpdateDownloader;

import java.util.ArrayList;
import java.util.List;

/**
 * Aviso de actualización: consulta GitHub una vez al día y guarda la versión
 * nueva (versión, notas y URL) para que Inicio enseñe un recuadro compacto.
 *
 * <p>La comprobación de arranque <b>no abre ningún diálogo</b>: solo actualiza
 * el estado y avisa a las pantallas enganchadas. El diálogo con las novedades
 * se abre al pulsar el recuadro de Inicio o al usar la comprobación manual de
 * Ajustes, que sigue mostrándolo directamente.</p>
 *
 * <p>La comprobación no manda datos del usuario: solo pide el JSON público de
 * la última release. La instalación la confirma Android (misma firma, los
 * datos se conservan).</p>
 */
public final class UpdatePrompt {

    private static final String PREFS = "update_state";

    /**
     * Líneas de «QUÉ CAMBIA» que se enseñan como máximo. Las notas de GitHub
     * pueden ser muy largas; el diálogo se queda entre 4 y 6 viñetas.
     */
    private static final int MAX_NOTES = 5;

    /** Claves con la última actualización guardada entre arranques. */
    private static final String K_VERSION = "available_version";
    private static final String K_NOTES = "available_notes";
    private static final String K_DOWNLOAD = "available_download";
    private static final String K_HTML = "available_html";
    private static final String K_HAS_APK = "available_has_apk";
    private static final String K_SHA256 = "available_sha256";
    private static final String K_SIZE = "available_size";

    /** Una comprobación al día: GitHub da 60 consultas/hora por IP. */

    private static boolean checking;

    /**
     * Última actualización disponible, o {@code null} si no hay ninguna.
     *
     * <p>Se guarda aquí para que el recuadro de Inicio pueda abrir el diálogo
     * sin volver a pedir la release a GitHub. Tras instalar la versión nueva,
     * la siguiente comprobación no la encuentra y se limpia sola.</p>
     */
    private static volatile UpdateChecker.Update available;

    /** Pantallas que quieren enterarse de que el estado cambió (Inicio). */
    private static final List<Listener> LISTENERS = new ArrayList<Listener>();

    /** Diálogo abierto ahora mismo (uno como mucho): se cierra al destruir. */
    private static AlertDialog open;
    private static Activity openHost;
    private static boolean watching;

    /** Aviso a una pantalla de que cambió la actualización disponible. */
    public interface Listener {
        /**
         * @param update la actualización disponible, o {@code null} si ya no
         *               hay ninguna
         */
        void onUpdateStateChanged(UpdateChecker.Update update);
    }

    /**
     * Descarta el aviso en cuanto su Activity se destruye: los callbacks de la
     * descarga comprueban {@link #alive(Activity)} y no tocan vistas muertas.
     */
    private static final Application.ActivityLifecycleCallbacks LIFECYCLE =
            new Application.ActivityLifecycleCallbacks() {
        @Override
        public void onActivityCreated(Activity activity, Bundle state) {
        }

        @Override
        public void onActivityStarted(Activity activity) {
        }

        @Override
        public void onActivityResumed(Activity activity) {
        }

        @Override
        public void onActivityPaused(Activity activity) {
        }

        @Override
        public void onActivityStopped(Activity activity) {
        }

        @Override
        public void onActivitySaveInstanceState(Activity activity, Bundle state) {
        }

        @Override
        public void onActivityDestroyed(Activity activity) {
            if (activity == openHost) {
                dismissOpen();
            }
        }
    };

    private UpdatePrompt() {
    }

    /** ¿La Activity sigue viva para tocar vistas y mostrar avisos? */
    private static boolean alive(Activity activity) {
        return activity != null && !activity.isFinishing() && !activity.isDestroyed();
    }

    /** Cierra y olvida el diálogo abierto, si lo hay. */
    private static void dismissOpen() {
        AlertDialog dialog = open;
        open = null;
        openHost = null;
        if (dialog != null) {
            try {
                dialog.dismiss();
            } catch (RuntimeException error) {
                // La ventana ya no existe: no queda nada que cerrar.
            }
        }
    }

    /** Engancha (una sola vez) la vigilancia del ciclo de vida. */
    private static void watch(Activity activity) {
        if (watching) {
            return;
        }
        Application app = activity.getApplication();
        if (app != null) {
            app.registerActivityLifecycleCallbacks(LIFECYCLE);
            watching = true;
        }
    }

    /**
     * Engancha una pantalla al estado del aviso.
     *
     * <p>Se llama desde el hilo principal y se quita en
     * {@code onDestroyView()}; así una comprobación en segundo plano nunca
     * toca una vista que ya no existe.</p>
     */
    public static void addListener(Listener listener) {
        if (listener == null) {
            return;
        }
        synchronized (LISTENERS) {
            if (!LISTENERS.contains(listener)) {
                LISTENERS.add(listener);
            }
        }
    }

    /** Quita una pantalla del aviso; no falla si ya no estaba. */
    public static void removeListener(Listener listener) {
        if (listener == null) {
            return;
        }
        synchronized (LISTENERS) {
            LISTENERS.remove(listener);
        }
    }

    /** Actualización disponible ahora mismo, o {@code null} si no hay. */
    public static UpdateChecker.Update available(Activity activity) {
        if (available != null) {
            return available;
        }
        if (activity == null) {
            return null;
        }
        SharedPreferences prefs = activity.getSharedPreferences(PREFS, 0);
        UpdateChecker.Update stored = storedAvailable(prefs);
        if (stored == null) {
            return null;
        }
        // Tras instalar la versión nueva, la copia guardada deja de valer: se
        // descarta sola para que el recuadro no reaparezca.
        if (!UpdateChecker.isAvailable(versionName(activity), stored.version)) {
            saveAvailable(prefs, null);
            return null;
        }
        available = stored;
        return stored;
    }

    /**
     * Abre el diálogo de actualización con lo que ya se guardó.
     *
     * <p>Es la acción del recuadro de Inicio. Si la versión guardada ya no
     * supera a la instalada (por ejemplo, tras actualizar), se descarta y no se
     * muestra nada.</p>
     */
    public static void showAvailable(Activity activity) {
        if (!alive(activity)) {
            return;
        }
        UpdateChecker.Update update = available(activity);
        String current = versionName(activity);
        if (update == null || !UpdateChecker.isAvailable(current, update.version)) {
            if (update != null) {
                setAvailable(null, activity.getSharedPreferences(PREFS, 0));
            }
            return;
        }
        show(activity, current, update, activity.getSharedPreferences(PREFS, 0));
    }

    /** Guarda el estado (también en preferencias) y avisa a las pantallas. */
    private static void setAvailable(UpdateChecker.Update update, SharedPreferences prefs) {
        available = update;
        saveAvailable(prefs, update);
        List<Listener> snapshot;
        synchronized (LISTENERS) {
            snapshot = new ArrayList<Listener>(LISTENERS);
        }
        for (int i = 0; i < snapshot.size(); i++) {
            try {
                snapshot.get(i).onUpdateStateChanged(update);
            } catch (RuntimeException error) {
                com.dsh.albiontracker.AppLog.failure(
                        "Update", "UpdatePrompt#notify", error);
            }
        }
    }

    /** Guarda versión, notas y URL para poder enseñarlas tras reiniciar. */
    private static void saveAvailable(SharedPreferences prefs, UpdateChecker.Update update) {
        if (prefs == null) {
            return;
        }
        SharedPreferences.Editor editor = prefs.edit();
        if (update == null) {
            editor.remove(K_VERSION);
            editor.remove(K_NOTES);
            editor.remove(K_DOWNLOAD);
            editor.remove(K_HTML);
            editor.remove(K_HAS_APK);
            editor.remove(K_SHA256);
            editor.remove(K_SIZE);
        } else {
            editor.putString(K_VERSION, update.version);
            editor.putString(K_NOTES, update.notes);
            editor.putString(K_DOWNLOAD, update.downloadUrl);
            editor.putString(K_HTML, update.htmlUrl);
            editor.putBoolean(K_HAS_APK, update.hasApk);
            editor.putString(K_SHA256, update.sha256);
            editor.putLong(K_SIZE, update.size);
        }
        editor.apply();
    }

    /** Reconstruye la actualización guardada, o {@code null} si no hay. */
    private static UpdateChecker.Update storedAvailable(SharedPreferences prefs) {
        if (prefs == null) {
            return null;
        }
        String version = prefs.getString(K_VERSION, "");
        if (version == null || version.length() == 0) {
            return null;
        }
        return new UpdateChecker.Update(version,
                prefs.getString(K_NOTES, ""),
                prefs.getString(K_DOWNLOAD, ""),
                prefs.getString(K_HTML, ""),
                prefs.getBoolean(K_HAS_APK, false),
                prefs.getString(K_SHA256, ""),
                prefs.getLong(K_SIZE, 0L));
    }

    /** Lanza la comprobación en segundo plano (si toca). */
    public static void check(final Activity activity) {
        check(activity, false);
    }

    /** Comprobación manual desde Ajustes: abre el diálogo directamente. */
    public static void checkNow(final Activity activity) {
        check(activity, true);
    }

    private static void check(final Activity activity, final boolean manual) {
        if (activity == null) {
            return;
        }
        if (checking) {
            if (manual) {
                // Ya hay una comprobación en marcha: se avisa en vez de dejar
                // el botón sin respuesta.
                Ui.toast(activity, R.string.upd_checking);
            }
            return;
        }
        final SharedPreferences prefs = activity.getSharedPreferences(PREFS, 0);
        final long now = System.currentTimeMillis();
        // Se comprueba en cada apertura (decisión del usuario): sin ventana de
        // espera. La marca last_check se conserva solo como información.
        if (manual) {
            Ui.toast(activity, R.string.upd_checking);
        }
        checking = true;
        DataThread.run(new Runnable() {
            @Override
            public void run() {
                UpdateChecker.Update update = null;
                try {
                    update = UpdateChecker.fetch();
                } catch (java.io.IOException error) {
                    // Sin red: se reintenta en la siguiente apertura pasada
                    // la ventana, sin molestar.
                } catch (RuntimeException error) {
                    com.dsh.albiontracker.AppLog.failure("Update", "UpdatePrompt#check", error);
                }
                final UpdateChecker.Update ready = update;
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        checking = false;
                        prefs.edit().putLong("last_check", now).apply();
                        if (ready == null) {
                            // Sin red o sin release: el estado anterior se
                            // conserva; un fallo de red no demuestra que ya no
                            // haya actualización.
                            if (manual && alive(activity)) {
                                Ui.toast(activity, R.string.upd_error);
                            }
                            return;
                        }
                        String current = versionName(activity);
                        boolean newer = UpdateChecker.isAvailable(current, ready.version);
                        if (!alive(activity)) {
                            // La pantalla ya no está: se guarda el estado sin
                            // tocar oyentes ni mostrar ninguna ventana.
                            available = newer ? ready : null;
                            saveAvailable(prefs, available);
                            return;
                        }
                        // El estado se actualiza siempre: si la comprobación ya
                        // no encuentra versión nueva, el recuadro de Inicio
                        // desaparece solo.
                        setAvailable(newer ? ready : null, prefs);
                        if (!newer) {
                            if (manual) {
                                Ui.toast(activity, activity.getString(
                                        R.string.upd_latest, current));
                            }
                            return;
                        }
                        // La comprobación automática NO abre el diálogo: solo
                        // guarda la versión y avisa a la pantalla.
                        if (manual) {
                            show(activity, current, ready, prefs);
                        }
                    }
                });
            }
        });
    }

    private static String versionName(Activity activity) {
        try {
            String name = activity.getPackageManager()
                    .getPackageInfo(activity.getPackageName(), 0).versionName;
            return name == null ? "0" : name;
        } catch (PackageManager.NameNotFoundException wrong) {
            return "0";
        }
    }

    /** Android 8+: sin «instalar apps desconocidas» el instalador se cierra sin avisar. */
    private static boolean canInstallPackages(Activity activity) {
        return activity.getPackageManager().canRequestPackageInstalls();
    }

    /** Abre el ajuste de esta app para permitir la instalación y lo explica. */
    private static void askInstallPermission(Activity activity) {
        try {
            activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + activity.getPackageName())));
            Ui.toast(activity, R.string.upd_install_permission);
        } catch (RuntimeException error) {
            Ui.toast(activity, R.string.upd_install_error);
        }
    }

    private static void show(final Activity activity, String current,
                             final UpdateChecker.Update update,
                             final SharedPreferences prefs) {
        // Ninguna ventana sobre una Activity destruida: los dos caminos que
        // llegan aquí (manual y recuadro) ya lo comprueban, pero el guardia se
        // queda también en el punto que crea el diálogo.
        if (!alive(activity) || update == null) {
            return;
        }
        final int colorPrimary = activity.getColor(R.color.m3_primary);
        final int colorOnPrimary = activity.getColor(R.color.m3_on_primary);
        final int colorOnSurface = activity.getColor(R.color.m3_on_surface);
        final int colorOnSurfaceVariant = activity.getColor(R.color.m3_on_surface_variant);
        final int colorOutline = activity.getColor(R.color.m3_outline_variant);
        final int colorSurfaceLow = activity.getColor(R.color.m3_surface_container_low);
        final int colorSurfaceHigh = activity.getColor(R.color.m3_surface_container_high);
        final int colorSecondary = activity.getColor(R.color.m3_secondary_container);
        final int colorOnSecondary = activity.getColor(R.color.m3_on_secondary_container);
        final int colorCardOutline = activity.getColor(R.color.m3_card_outline);
        final int colorMuted = activity.getColor(R.color.text_muted);

        int pad = dp(activity, 20);
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        body.setPadding(pad, dp(activity, 20), pad, dp(activity, 6));

        // Icono en círculo tonal: superficie alta de la paleta con el lila de
        // la app. Ya no es el círculo violeta saturado de antes.
        TextView icon = new TextView(activity);
        icon.setText("\u2191");
        icon.setTextSize(24f);
        icon.setGravity(Gravity.CENTER);
        icon.setTextColor(colorPrimary);
        icon.setBackground(oval(colorSurfaceHigh, 0, activity));
        body.addView(icon, new LinearLayout.LayoutParams(dp(activity, 52), dp(activity, 52)));

        TextView title = new TextView(activity);
        title.setText(R.string.upd_title);
        title.setTextSize(20f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(colorOnSurface);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = dp(activity, 14);
        body.addView(title, titleLp);

        TextView sub = new TextView(activity);
        sub.setText(R.string.upd_sub);
        sub.setTextSize(13f);
        sub.setTextColor(colorOnSurfaceVariant);
        sub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(activity, 6);
        body.addView(sub, subLp);

        // Chips de versión: «Tienes X» → «Nueva Y», con la nueva resaltada.
        LinearLayout versions = new LinearLayout(activity);
        versions.setOrientation(LinearLayout.HORIZONTAL);
        versions.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams versionsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        versionsLp.topMargin = dp(activity, 16);
        body.addView(versions, versionsLp);
        versions.addView(pill(activity, activity.getString(R.string.upd_current, current),
                colorOnSurfaceVariant, colorSurfaceLow, colorOutline));
        TextView arrow = new TextView(activity);
        arrow.setText("\u2192");
        arrow.setTextSize(12f);
        arrow.setTextColor(colorMuted);
        arrow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams arrowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        arrowLp.leftMargin = dp(activity, 8);
        arrowLp.rightMargin = dp(activity, 8);
        versions.addView(arrow, arrowLp);
        versions.addView(pill(activity, activity.getString(R.string.upd_new, update.version),
                colorOnSecondary, colorSecondary, colorPrimary));

        // Tarjeta «QUÉ CAMBIA»: viñetas con punto lila, espaciado cómodo y un
        // máximo de líneas para que las notas largas no llenen el diálogo.
        String notes = cleanNotes(update.notes);
        if (notes.length() > 0) {
            LinearLayout box = new LinearLayout(activity);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setBackground(rounded(colorSurfaceLow, 18, colorCardOutline, activity));
            box.setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 16), dp(activity, 14));
            LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            boxLp.topMargin = dp(activity, 18);
            body.addView(box, boxLp);

            TextView label = new TextView(activity);
            label.setText(R.string.upd_changes);
            label.setTextSize(11f);
            label.setTypeface(Typeface.DEFAULT_BOLD);
            label.setLetterSpacing(0.12f);
            label.setTextColor(colorMuted);
            box.addView(label);

            String[] lines = notes.split("\n");
            int shown = 0;
            for (int i = 0; i < lines.length && shown < MAX_NOTES; i++) {
                String line = lines[i].trim();
                if (line.length() == 0) {
                    continue;
                }
                LinearLayout item = new LinearLayout(activity);
                item.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams itemLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                itemLp.topMargin = shown == 0 ? dp(activity, 10) : dp(activity, 7);
                box.addView(item, itemLp);

                View dot = new View(activity);
                dot.setBackground(oval(colorPrimary, 0, activity));
                LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(
                        dp(activity, 6), dp(activity, 6));
                dotLp.topMargin = dp(activity, 6);
                dotLp.rightMargin = dp(activity, 9);
                item.addView(dot, dotLp);

                TextView text = new TextView(activity);
                text.setText(styledBullet(line));
                text.setTextSize(12f);
                text.setLineSpacing(0f, 1.15f);
                text.setTextColor(colorOnSurfaceVariant);
                item.addView(text, new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                shown++;
            }
        }

        final LinearLayout panel = body;
        // Progreso de la descarga: aparece en la misma tarjeta.
        final LinearLayout progressBox = new LinearLayout(activity);
        progressBox.setOrientation(LinearLayout.VERTICAL);
        progressBox.setVisibility(View.GONE);
        final android.widget.ProgressBar bar = new android.widget.ProgressBar(
                activity, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setIndeterminate(true);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(colorPrimary));
        progressBox.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 8)));
        final TextView status = new TextView(activity);
        status.setText(R.string.upd_downloading_np);
        status.setTextSize(12f);
        status.setTextColor(colorOnSurfaceVariant);
        status.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusLp.topMargin = dp(activity, 8);
        progressBox.addView(status, statusLp);
        LinearLayout.LayoutParams progressLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        progressLp.topMargin = dp(activity, 18);
        panel.addView(progressBox, progressLp);

        // Botón principal: lila de la app (m3_primary) con texto m3_on_primary
        // e icono de descarga.
        TextView now = new TextView(activity);
        now.setText(R.string.upd_now);
        now.setTextSize(15f);
        now.setTypeface(Typeface.DEFAULT_BOLD);
        now.setTextColor(colorOnPrimary);
        now.setGravity(Gravity.CENTER);
        // Icono en línea con el texto (centrado con él), no pegado al borde
        // del botón: con drawable compuesto se recortaba en la esquina.
        android.graphics.drawable.Drawable download =
                activity.getDrawable(R.drawable.ic_update_download);
        if (download != null) {
            int side = dp(activity, 18);
            download.setBounds(0, 0, side, side);
            android.text.SpannableString label = new android.text.SpannableString(
                    "   " + activity.getString(R.string.upd_now));
            label.setSpan(new android.text.style.ImageSpan(download,
                            android.text.style.ImageSpan.ALIGN_CENTER),
                    0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            now.setText(label);
        }
        now.setBackground(rounded(colorPrimary, 26, 0, activity));
        LinearLayout.LayoutParams nowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 52));
        nowLp.topMargin = dp(activity, 18);
        panel.addView(now, nowLp);

        TextView later = new TextView(activity);
        later.setText(R.string.upd_later);
        later.setTextSize(14f);
        later.setTextColor(colorOnSurfaceVariant);
        later.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams laterLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 48));
        laterLp.topMargin = dp(activity, 4);
        panel.addView(later, laterLp);

        TextView github = new TextView(activity);
        github.setText(R.string.upd_github);
        github.setTextSize(13f);
        github.setTextColor(colorMuted);
        github.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams githubLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 44));
        githubLp.topMargin = dp(activity, 2);
        panel.addView(github, githubLp);

        TextView note = new TextView(activity);
        note.setText(R.string.upd_note);
        note.setTextSize(11f);
        note.setTextColor(colorMuted);
        note.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        noteLp.topMargin = dp(activity, 8);
        panel.addView(note, noteLp);

        final AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setView(panel)
                .create();
        dismissOpen();
        open = dialog;
        openHost = activity;
        watch(activity);
        final boolean[] cancelled = new boolean[]{false};
        dialog.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(android.content.DialogInterface d) {
                cancelled[0] = true;
                if (open == dialog) {
                    open = null;
                    openHost = null;
                }
            }
        });
        now.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (!update.hasApk) {
                    // M-02: la release no trae APK; downloadUrl es la página
                    // HTML y descargarla siempre fallaba la validación. Se
                    // abre la página en el navegador y no se descarga nada.
                    String page = update.htmlUrl.length() > 0
                            ? update.htmlUrl : update.downloadUrl;
                    if (page.length() == 0) {
                        Ui.toast(activity, R.string.upd_error);
                        return;
                    }
                    open(activity, page);
                    dialog.dismiss();
                    return;
                }
                final String url = update.downloadUrl;
                if (url.length() == 0) {
                    Ui.toast(activity, R.string.upd_error);
                    return;
                }
                if (!canInstallPackages(activity)) {
                    askInstallPermission(activity);
                    return;
                }
                now.setEnabled(false);
                now.setVisibility(View.GONE);
                later.setEnabled(false);
                progressBox.setVisibility(View.VISIBLE);
                bar.setIndeterminate(true);
                status.setText(R.string.upd_downloading_np);
                // Se borran restos de descargas anteriores y se baja en la app.
                UpdateDownloader.cleanup(activity);
                final java.io.File destination = new java.io.File(
                        UpdateDownloader.dir(activity), UpdateDownloader.fileName(update.version));
                DataThread.run(new Runnable() {
                    @Override
                    public void run() {
                        UpdateDownloader.download(url, destination,
                                update.sha256, update.size,
                                new UpdateDownloader.Listener() {
                            @Override
                            public void onProgress(final int percent, long done, long total) {
                                if (percent < 0) {
                                    return;
                                }
                                activity.runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (!alive(activity)) {
                                            return;
                                        }
                                        bar.setIndeterminate(false);
                                        bar.setProgress(percent);
                                        status.setText(activity.getString(
                                                R.string.upd_downloading, percent));
                                    }
                                });
                            }

                            @Override
                            public void onDone(final java.io.File apk) {
                                activity.runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (cancelled[0] || !alive(activity)) {
                                            apk.delete();
                                            return;
                                        }
                                        bar.setIndeterminate(false);
                                        bar.setProgress(100);
                                        status.setText(R.string.upd_installing);
                                        if (!canInstallPackages(activity)) {
                                            // B-01: sin permiso el instalador no
                                            // abre; se borra el APK en vez de
                                            // dejarlo huérfano y el diálogo sigue
                                            // abierto para reintentar.
                                            apk.delete();
                                            restoreActions(progressBox, now, later);
                                            askInstallPermission(activity);
                                            return;
                                        }
                                        final int installResult =
                                                UpdateDownloader.install(activity, apk);
                                        if (installResult != UpdateDownloader.INSTALL_OK) {
                                            Ui.toast(activity,
                                                    installResult
                                                            == UpdateDownloader.INSTALL_NO_INSTALLER
                                                            ? R.string.upd_install_no_installer
                                                            : R.string.upd_install_error);
                                            apk.delete();
                                            restoreActions(progressBox, now, later);
                                            return;
                                        }
                                        // M-01: «descartada» solo cuando el
                                        // instalador ya arrancó. Si la descarga,
                                        // el permiso o la instalación fallan, el
                                        // aviso vuelve a salir más adelante.
                                        prefs.edit().putString("dismissed",
                                                update.version).apply();
                                        dialog.dismiss();
                                    }
                                });
                            }

                            @Override
                            public void onError(final String message) {
                                activity.runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (!alive(activity)) {
                                            return;
                                        }
                                        progressBox.setVisibility(View.GONE);
                                        now.setEnabled(true);
                                        now.setVisibility(View.VISIBLE);
                                        later.setEnabled(true);
                                        Ui.toast(activity, R.string.upd_download_error);
                                        com.dsh.albiontracker.AppLog.log("Update",
                                                "descarga fallida: " + message);
                                    }
                                });
                            }
                        });
                    }
                });
            }
        });
        later.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                prefs.edit().putString("dismissed", update.version).apply();
                dialog.dismiss();
            }
        });
        github.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                open(activity, update.htmlUrl);
            }
        });
        dialog.show();

        Notices.init(activity);
        // Un aviso por versión: checkNow() manual y cada apertura llaman aquí,
        // así que sin esta comprobación la bandeja se llenaba de copias.
        final String noticeTitle = activity.getString(R.string.upd_notice_title);
        final String noticeDetail = activity.getString(R.string.upd_notice_detail, update.version);
        final java.util.List<Notices.Notice> tray = Notices.list();
        boolean alreadyNotified = false;
        for (int i = 0; i < tray.size(); i++) {
            Notices.Notice existing = tray.get(i);
            if (existing != null && noticeTitle.equals(existing.title)
                    && noticeDetail.equals(existing.detail)) {
                alreadyNotified = true;
                break;
            }
        }
        if (!alreadyNotified) {
            Notices.add(noticeTitle, noticeDetail, false);
        }
    }

    /**
     * Devuelve el diálogo a su estado normal cuando la descarga o la
     * instalación no llegan a arrancar: se oculta el progreso y vuelven los
     * botones para poder reintentar sin cerrar el aviso.
     */
    private static void restoreActions(LinearLayout progressBox, TextView now, TextView later) {
        progressBox.setVisibility(View.GONE);
        now.setEnabled(true);
        now.setVisibility(View.VISIBLE);
        later.setEnabled(true);
    }

    /**
     * Quita marcas de Markdown y deja las primeras líneas legibles.
     *
     * <p>Los encabezados de GitHub («## What's Changed») y la línea de «Full
     * Changelog» no son cambios: se saltan. Los marcadores de lista se quitan
     * sin comerse el `**` de la negrita, que se aplica en el diálogo con
     * {@link #styledBullet(String)}.</p>
     */
    static String cleanNotes(String notes) {
        if (notes == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        String[] lines = notes.replace("\r", "").split("\n");
        int added = 0;
        for (int i = 0; i < lines.length && added < MAX_NOTES; i++) {
            String line = lines[i].trim();
            if (line.length() == 0 || line.startsWith("#")
                    || line.indexOf("Full Changelog") >= 0
                    || line.startsWith("http")) {
                continue;
            }
            while (line.startsWith(">")) {
                line = line.substring(1).trim();
            }
            if (line.startsWith("- ") || line.startsWith("* ")
                    || line.startsWith("\u2022 ")) {
                line = line.substring(2).trim();
            }
            if (line.length() == 0) {
                continue;
            }
            if (line.length() > 120) {
                line = line.substring(0, 117) + "\u2026";
            }
            if (out.length() > 0) {
                out.append('\n');
            }
            out.append(line);
            added++;
        }
        return out.toString();
    }

    /**
     * Pinta una viñeta convirtiendo los tramos `**negrita**` de las notas en
     * negrita real y quitando los asteriscos. Sin marcas, devuelve el texto
     * tal cual.
     */
    private static CharSequence styledBullet(String source) {
        if (source == null || source.length() == 0) {
            return "";
        }
        StringBuilder visible = new StringBuilder();
        java.util.ArrayList<int[]> ranges = new java.util.ArrayList<int[]>();
        boolean bold = false;
        int start = 0;
        for (int i = 0; i < source.length(); i++) {
            char value = source.charAt(i);
            if (value == '*' && i + 1 < source.length()
                    && source.charAt(i + 1) == '*') {
                if (bold) {
                    if (visible.length() > start) {
                        ranges.add(new int[]{start, visible.length()});
                    }
                } else {
                    start = visible.length();
                }
                bold = !bold;
                i++;
            } else {
                visible.append(value);
            }
        }
        SpannableString out = new SpannableString(visible.toString());
        for (int i = 0; i < ranges.size(); i++) {
            int[] range = ranges.get(i);
            out.setSpan(new StyleSpan(Typeface.BOLD), range[0], range[1],
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return out;
    }

    private static void open(Activity activity, String url) {
        if (url == null || url.length() == 0) {
            return;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
        } catch (RuntimeException error) {
            Ui.toast(activity, R.string.upd_no_browser);
        }
    }

    private static TextView pill(Activity activity, String text, int color,
                                 int background, int stroke) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextSize(12f);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(activity, 12), dp(activity, 6), dp(activity, 12), dp(activity, 6));
        view.setBackground(rounded(background, 999, stroke, activity));
        return view;
    }

    private static GradientDrawable rounded(int color, int radiusDp, int stroke, Context context) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(context, Math.min(radiusDp, 40)));
        shape.setColor(color);
        if (stroke != 0) {
            shape.setStroke(dp(context, 1), stroke);
        }
        return shape;
    }

    private static GradientDrawable oval(int color, int stroke, Context context) {
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.OVAL);
        shape.setColor(color);
        shape.setStroke(dp(context, 1), stroke);
        return shape;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}

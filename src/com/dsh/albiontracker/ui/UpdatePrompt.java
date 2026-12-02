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
import android.graphics.Color;
import android.graphics.Typeface;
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

/**
 * Aviso de actualización: consulta GitHub una vez al día y, si hay una versión
 * nueva, enseña el recuadro con las novedades y el botón para descargarla.
 *
 * <p>La comprobación no manda datos del usuario: solo pide el JSON público de
 * la última release. La instalación la confirma Android (misma firma, los
 * datos se conservan).</p>
 */
public final class UpdatePrompt {

    private static final String PREFS = "update_state";

    /** Una comprobación al día: GitHub da 60 consultas/hora por IP. */
    private static final long CHECK_MS = 24L * 60L * 60L * 1000L;

    private static boolean checking;

    /** Diálogo abierto ahora mismo (uno como mucho): se cierra al destruir. */
    private static AlertDialog open;
    private static Activity openHost;
    private static boolean watching;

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

    /** Lanza la comprobación en segundo plano (si toca). */
    public static void check(final Activity activity) {
        check(activity, false);
    }

    /** Comprobación manual desde Ajustes: ignora la ventana y el «Ahora no». */
    public static void checkNow(final Activity activity) {
        check(activity, true);
    }

    private static void check(final Activity activity, final boolean manual) {
        if (activity == null || checking) {
            return;
        }
        final SharedPreferences prefs = activity.getSharedPreferences(PREFS, 0);
        final long now = System.currentTimeMillis();
        if (!manual && now - prefs.getLong("last_check", 0L) < CHECK_MS) {
            return;
        }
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
                        if (!alive(activity)) {
                            return;
                        }
                        if (ready == null) {
                            if (manual) {
                                Ui.toast(activity, R.string.upd_error);
                            }
                            return;
                        }
                        String current = versionName(activity);
                        if (!UpdateChecker.isNewer(current, ready.version)) {
                            if (manual) {
                                Ui.toast(activity, activity.getString(
                                        R.string.upd_latest, current));
                            }
                            return;
                        }
                        if (!manual && ready.version.equals(prefs.getString("dismissed", ""))) {
                            return;
                        }
                        show(activity, current, ready, prefs);
                    }
                });
            }
        });
    }

    private static String versionName(Activity activity) {
        try {
            return activity.getPackageManager()
                    .getPackageInfo(activity.getPackageName(), 0).versionName;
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
        int pad = dp(activity, 20);
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        body.setPadding(pad, dp(activity, 18), pad, dp(activity, 6));

        TextView icon = new TextView(activity);
        icon.setText("\u2191");
        icon.setTextSize(22f);
        icon.setGravity(Gravity.CENTER);
        icon.setTextColor(activity.getResources().getColor(R.color.purple, null));
        icon.setBackground(oval(0xFF2A1C3D, 0xFF3B2A55, activity));
        body.addView(icon, new LinearLayout.LayoutParams(dp(activity, 64), dp(activity, 64)));

        TextView title = new TextView(activity);
        title.setText(R.string.upd_title);
        title.setTextSize(18f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(0xFFFFFFFF);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = dp(activity, 14);
        body.addView(title, titleLp);

        TextView sub = new TextView(activity);
        sub.setText(R.string.upd_sub);
        sub.setTextSize(13f);
        sub.setTextColor(0xFF8F8F9C);
        sub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(activity, 6);
        body.addView(sub, subLp);

        LinearLayout versions = new LinearLayout(activity);
        versions.setOrientation(LinearLayout.HORIZONTAL);
        versions.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams versionsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        versionsLp.topMargin = dp(activity, 16);
        body.addView(versions, versionsLp);
        versions.addView(pill(activity, activity.getString(R.string.upd_current, current),
                0xFF8F8F9C, 0xFF1B1B22, 0xFF26262F));
        LinearLayout.LayoutParams newLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        newLp.leftMargin = dp(activity, 8);
        versions.addView(pill(activity, activity.getString(R.string.upd_new, update.version),
                0xFFD8B4FE, 0xFF1D1530, 0xFF4A3A66), newLp);

        String notes = cleanNotes(update.notes);
        if (notes.length() > 0) {
            LinearLayout box = new LinearLayout(activity);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setBackground(rounded(0xFF1B1B22, 16, 0xFF26262F, activity));
            box.setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 16), dp(activity, 14));
            LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            boxLp.topMargin = dp(activity, 18);
            body.addView(box, boxLp);

            TextView label = new TextView(activity);
            label.setText(R.string.upd_changes);
            label.setTextSize(11f);
            label.setLetterSpacing(0.12f);
            label.setTextColor(0xFF8F8F9C);
            box.addView(label);

            String[] lines = notes.split("\n");
            int shown = 0;
            for (int i = 0; i < lines.length && shown < 4; i++) {
                String line = lines[i].trim();
                if (line.length() == 0) {
                    continue;
                }
                TextView item = new TextView(activity);
                item.setText("\u00b7  " + line);
                item.setTextSize(13f);
                item.setTextColor(0xFFDCDCE4);
                LinearLayout.LayoutParams itemLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                itemLp.topMargin = shown == 0 ? dp(activity, 10) : dp(activity, 6);
                box.addView(item, itemLp);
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
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(
                activity.getResources().getColor(R.color.purple, null)));
        progressBox.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 8)));
        final TextView status = new TextView(activity);
        status.setText(R.string.upd_downloading_np);
        status.setTextSize(12f);
        status.setTextColor(0xFF8F8F9C);
        status.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusLp.topMargin = dp(activity, 8);
        progressBox.addView(status, statusLp);
        LinearLayout.LayoutParams progressLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        progressLp.topMargin = dp(activity, 18);
        panel.addView(progressBox, progressLp);

        // Botón principal.
        TextView now = new TextView(activity);
        now.setText(R.string.upd_now);
        now.setTextSize(15f);
        now.setTypeface(Typeface.DEFAULT_BOLD);
        now.setTextColor(Color.WHITE);
        now.setGravity(Gravity.CENTER);
        now.setBackground(rounded(activity.getResources().getColor(R.color.purple, null),
                16, 0, activity));
        LinearLayout.LayoutParams nowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 48));
        nowLp.topMargin = dp(activity, 18);
        panel.addView(now, nowLp);

        TextView later = new TextView(activity);
        later.setText(R.string.upd_later);
        later.setTextSize(14f);
        later.setTextColor(0xFF8F8F9C);
        later.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams laterLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 46));
        laterLp.topMargin = dp(activity, 4);
        panel.addView(later, laterLp);

        TextView github = new TextView(activity);
        github.setText(R.string.upd_github);
        github.setTextSize(12f);
        github.setTextColor(0xFFB794F6);
        github.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams githubLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        githubLp.topMargin = dp(activity, 2);
        panel.addView(github, githubLp);

        TextView note = new TextView(activity);
        note.setText(R.string.upd_note);
        note.setTextSize(11f);
        note.setTextColor(0xFF5E5E6E);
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

    /** Quita marcas de Markdown y deja las primeras líneas legibles. */
    static String cleanNotes(String notes) {
        if (notes == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        String[] lines = notes.replace("\r", "").split("\n");
        int added = 0;
        for (int i = 0; i < lines.length && added < 4; i++) {
            String line = lines[i].trim();
            while (line.startsWith("#") || line.startsWith("-")
                    || line.startsWith("*") || line.startsWith(">")) {
                line = line.substring(1).trim();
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

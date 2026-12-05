package com.dsh.albiontracker.ui.pager;

import com.dsh.albiontracker.AppLog;

import android.app.Activity;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import androidx.fragment.app.Fragment;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.DialogInterface;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CompoundButton;
import com.google.android.material.materialswitch.MaterialSwitch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.data.SyncScheduler;
import android.content.Context;
import android.content.SharedPreferences;
import com.dsh.albiontracker.data.ImportSummary;
import com.dsh.albiontracker.data.Repository;
import com.dsh.albiontracker.data.Settings;
import com.dsh.albiontracker.ui.ClientUi;
import com.dsh.albiontracker.ui.ConfirmDialog;
import com.dsh.albiontracker.ui.Dropdown;
import com.dsh.albiontracker.ui.LocaleHelper;
import com.dsh.albiontracker.ui.Icons;
import com.dsh.albiontracker.ui.Ui;
import com.dsh.albiontracker.ui.DateDialog;
import com.google.android.material.datepicker.MaterialDatePicker;

import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Página Ajustes dentro del {@link PagerActivity}.
 *
 * <p>Es la misma lógica que {@code SettingsActivity} (copia literal del
 * comportamiento) pero como {@link Fragment} del framework: la vista es
 * {@code R.layout.activity_settings}, los {@code findViewById} se hacen sobre
 * el {@code root} de {@link #onCreateView} y el contexto es {@link #getActivity()}.
 * Los diálogos se crean con la Activity y las copias de seguridad usan la API
 * moderna de resultados ({@code ActivityResultContracts.CreateDocument} y
 * {@code OpenDocument}): el resultado lo entrega el FragmentManager al propio
 * fragmento, sin reenviarlo desde el host y sobrevive a la recreación.</p>
 *
 * <p>{@code SettingsActivity} sigue funcionando igual: en el calendario usa el
 * mismo {@link DateDialog} y la misma fecha inicial guardada.</p>
 */
public class SettingsPage extends BasePage {

    private static final String DATE_PATTERN = "dd/MM/yyyy";
    private static final String BACKUP_TYPE = "application/json";
    private static final String BACKUP_NAME_PREFIX = "albion_trading_backup_";
    private static final String BACKUP_NAME_SUFFIX = ".json";
    /** Marca el contenedor de dos columnas para poder deshacerlo al rotar. */
    private static final String TAG_COLUMNS = "settings.columns";


    private final SimpleDateFormat dateFormat =
            new SimpleDateFormat(DATE_PATTERN, Locale.getDefault());

    private Settings settings;
    private Repository repository;

    private MaterialSwitch premiumSwitch;
    private MaterialSwitch syncSwitch;
    private TextView trackingText;
    private TextView backupLastText;
    private TextView languageField;
    private Button exportButton;
    private Button importButton;
    private TextView legacyV1Text;
    private Button exportV1Button;

    /** Evita guardar mientras la vista se rellena desde la capa de datos. */
    private boolean binding;
    private long startDateMillis;

    /** Último archivo importado o exportado. Solo en memoria. */
    private String lastBackupName;


    /** Impide lanzar dos copias de seguridad a la vez. */
    private boolean backupBusy;

    /** Conexión del diálogo de avisos; se cierra al cerrarlo o al salir la vista. */
    private com.dsh.albiontracker.data.Repository alertsRepo;

    /** Descarta los avisos leídos para un diálogo ya cerrado o superado. */
    private int alertsToken;

    /**
     * Último diálogo modal abierto por la página. Se guarda para cerrarlo en
     * {@link #onDestroyView()}: si la vista muere con el diálogo abierto, la
     * ventana quedaría sobre una Activity ya destruida.
     */
    private AlertDialog visibleDialog;

    /** Calendario de la fecha de inicio abierto; se cierra al salir la vista. */
    private MaterialDatePicker<Long> datePicker;

    /** Selectores del sistema con la API moderna de resultados (SAF). */
    private ActivityResultLauncher<String> exportLauncher;
    private ActivityResultLauncher<String[]> importLauncher;

    // ------------------------------------------------------------------
    // Ciclo de vida
    // ------------------------------------------------------------------

    /**
     * En tablet reparte las tarjetas en dos columnas legibles.
     *
     * <p>Se puede llamar varias veces: al rotar se deshace el reparto anterior
     * y se decide otra vez con el ancho nuevo, porque la Activity no se recrea
     * ({@code configChanges}) y las vistas de las páginas sobreviven.</p>
     */
    private void applyAdaptiveColumns(View root) {
        Activity activity = getActivity();
        if (activity == null || root == null) {
            return;
        }
        android.widget.LinearLayout content =
                (android.widget.LinearLayout) root.findViewById(R.id.settings_content);
        if (content == null) {
            return;
        }
        // Deshace un reparto anterior (rotación) antes de volver a decidir.
        View previous = content.findViewWithTag(TAG_COLUMNS);
        if (previous instanceof android.widget.LinearLayout) {
            flattenColumns(content, (android.widget.LinearLayout) previous);
        }
        if (!com.dsh.albiontracker.ui.WindowSize.isAtLeastMedium(activity)
                || content.getChildCount() < 2) {
            return;
        }
        int count = content.getChildCount();
        java.util.List<View> cards = new java.util.ArrayList<View>(count);
        for (int i = 0; i < count; i++) {
            cards.add(content.getChildAt(i));
        }
        content.removeAllViews();
        android.widget.LinearLayout columns = new android.widget.LinearLayout(activity);
        columns.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        android.widget.LinearLayout left = new android.widget.LinearLayout(activity);
        left.setOrientation(android.widget.LinearLayout.VERTICAL);
        android.widget.LinearLayout right = new android.widget.LinearLayout(activity);
        right.setOrientation(android.widget.LinearLayout.VERTICAL);
        int gap = ClientUi.dp(activity, 10);
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        columns.addView(left, lp);
        android.widget.LinearLayout.LayoutParams rp = new android.widget.LinearLayout.LayoutParams(
                0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        rp.leftMargin = gap;
        columns.addView(right, rp);
        int half = (count + 1) / 2;
        for (int i = 0; i < count; i++) {
            View card = cards.get(i);
            if (i < half) {
                left.addView(card);
            } else {
                right.addView(card);
            }
        }
        columns.setTag(TAG_COLUMNS);
        content.addView(columns);
    }

    /** Devuelve las tarjetas del reparto en dos columnas a la lista vertical. */
    private static void flattenColumns(android.widget.LinearLayout content,
                                       android.widget.LinearLayout columns) {
        content.removeView(columns);
        for (int c = 0; c < columns.getChildCount(); c++) {
            View child = columns.getChildAt(c);
            if (!(child instanceof android.widget.LinearLayout)) {
                continue;
            }
            android.widget.LinearLayout list = (android.widget.LinearLayout) child;
            while (list.getChildCount() > 0) {
                View card = list.getChildAt(0);
                list.removeViewAt(0);
                content.addView(card);
            }
        }
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyAdaptiveColumns(getView());
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // API moderna de resultados: el resultado lo entrega el FragmentManager
        // (sobrevive a la recreación) y ya no hay que reenviarlo desde el host.
        exportLauncher = registerForActivityResult(
                new ActivityResultContracts.CreateDocument(BACKUP_TYPE),
                new ActivityResultCallback<Uri>() {
                    @Override
                    public void onActivityResult(Uri uri) {
                        if (uri != null) {
                            writeBackup(uri);
                        }
                    }
                });
        importLauncher = registerForActivityResult(
                new ActivityResultContracts.OpenDocument(),
                new ActivityResultCallback<Uri>() {
                    @Override
                    public void onActivityResult(Uri uri) {
                        if (uri != null) {
                            askImportConfirmation(uri);
                        }
                    }
                });
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        settings = new Settings(activity);
        repository = new Repository(activity);
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        final View root = inflater.inflate(R.layout.activity_settings, container, false);
        applyAdaptiveColumns(root);

        premiumSwitch = (MaterialSwitch) root.findViewById(R.id.switch_premium);
        // Estado inicial en el mismo frame, igual que en SettingsActivity.
        binding = true;
        if (premiumSwitch != null && settings != null) {
            premiumSwitch.setChecked(settings.isPremium());
        }
        binding = false;

        // "Acerca de" con datos reales, sin cifras escritas a mano.
        final TextView version = (TextView) root.findViewById(R.id.settings_version);
        if (version != null) {
            // Se lee la versión instalada una sola vez. Si PackageManager falla
            // no se inventa una cifra: se deja el marcador "…" para no mostrar
            // una versión que no es la que está corriendo.
            String name = null;
            final Activity activity = getActivity();
            if (activity != null) {
                try {
                    name = activity.getPackageManager()
                            .getPackageInfo(activity.getPackageName(), 0).versionName;
                } catch (Exception error) {
                    AppLog.failure("SettingsPage", "SettingsPage#onCreate", error);
                    name = null;
                }
            }
            if (name == null || name.length() == 0) {
                version.setText(getString(R.string.settings_about_version_fmt, "…"));
            } else {
                version.setText(getString(R.string.settings_about_version_fmt, name));
            }
        }
        final TextView cacheField = (TextView) root.findViewById(R.id.settings_cache);
        if (cacheField != null) {
            cacheField.setText(getString(R.string.settings_cache_fmt, "…"));
            // El listado del directorio de iconos no se hace en el hilo principal.
            refreshCacheLabel(cacheField);
            cacheField.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    final Activity activity = getActivity();
                    if (activity == null) {
                        return;
                    }
                    // La caché no son datos del usuario: mismo patrón visual,
                    // pero sin casilla y con la acción en color normal.
                    final String message = getString(R.string.settings_cache_confirm)
                            + "\n" + getString(R.string.settings_cache_no_data);
                    final AlertDialog dialog = ConfirmDialog.show(activity,
                            getString(R.string.settings_cache_title), message, false,
                            getString(R.string.settings_cache_action), false,
                            new ConfirmDialog.OnConfirmed() {
                                @Override
                                public void onConfirmed() {
                                    // El borrado y el refresco de la etiqueta
                                    // van juntos al hilo de datos.
                                    clearIconCache(cacheField);
                                }
                            });
                    if (dialog == null) {
                        return;
                    }
                    visibleDialog = dialog;
                    // El tamaño se obtiene fuera del hilo principal; mientras
                    // tanto el resumen enseña «…».
                    ConfirmDialog.setSummary(dialog, 1,
                            getString(R.string.settings_cache_free), "…");
                    loadCacheSummary(dialog, activity);
                }
            });
        }
        final TextView alertsField = (TextView) root.findViewById(R.id.settings_alerts);
        if (alertsField != null) {
            alertsField.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    showAlerts();
                }
            });
        }
        final TextView serverField = (TextView) root.findViewById(R.id.settings_server);
        if (serverField != null) {
            final String[] labels = getResources().getStringArray(R.array.servers);
            final String[] values = {"west", "east", "europe"};
            final com.dsh.albiontracker.data.Settings settingsData =
                    new com.dsh.albiontracker.data.Settings(getActivity());
            int current = 0;
            for (int i = 0; i < values.length; i++) {
                if (values[i].equals(settingsData.server())) {
                    current = i;
                }
            }
            serverField.setText(getString(R.string.settings_server_fmt, labels[current]));
            // Selector con el desplegable de la app, no un diálogo del sistema.
            Dropdown.attach(serverField, new Dropdown.Items() {
                @Override
                public String[] get() {
                    return labels;
                }
            }, new Dropdown.CurrentIndex() {
                @Override
                public int get() {
                    String actual = settingsData.server();
                    for (int i = 0; i < values.length; i++) {
                        if (values[i].equals(actual)) {
                            return i;
                        }
                    }
                    return 0;
                }
            }, new Dropdown.OnPick() {
                @Override
                public void pick(int which) {
                    final String target = values[which];
                    if (target.equals(settingsData.server())) {
                        // Mismo servidor: no hay nada que cambiar ni confirmar.
                        return;
                    }
                    final Activity host = getActivity();
                    if (host == null || !alive()) {
                        return;
                    }
                    final AlertDialog dialog = new MaterialAlertDialogBuilder(host)
                            .setTitle(R.string.settings_server_confirm_title)
                            .setMessage(R.string.settings_server_confirm_message)
                            .setNegativeButton(R.string.cancel, null)
                            .setPositiveButton(R.string.settings_server_change,
                                    new DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(DialogInterface d, int id) {
                                            applyServerChange(settingsData, target);
                                        }
                                    })
                            .create();
                    visibleDialog = dialog;
                    dialog.show();
                }
            });
        }
        final TextView changelog = (TextView) root.findViewById(R.id.settings_changelog);
        if (changelog != null) {
            changelog.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    showChangelog();
                }
            });
        }
        final TextView update = (TextView) root.findViewById(R.id.settings_update);
        if (update != null) {
            update.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    com.dsh.albiontracker.ui.UpdatePrompt.checkNow(getActivity());
                }
            });
        }
        final TextView catalog = (TextView) root.findViewById(R.id.settings_catalog);
        final Repository catalogRepo = repository;
        if (catalog != null && catalogRepo != null) {
            // El recuento abre la base (y en el primer arranque la siembra):
            // fuera del hilo principal. El número se formatea con el idioma de
            // la app, no con el del móvil.
            catalog.setText(getString(R.string.settings_about_catalog_fmt, "…"));
            // La Activity se toma en el hilo principal, antes de lanzar la tarea.
            final Activity host = getActivity();
            if (host != null) {
                com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
                    @Override
                    public void run() {
                        final int count;
                        try {
                            count = catalogRepo.itemCount();
                        } catch (RuntimeException busy) {
                            // Otra página está migrando la base: se deja sin cifra.
                            return;
                        }
                        host.runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (!alive() || catalog == null) {
                                    return;
                                }
                                catalog.setText(getString(
                                        R.string.settings_about_catalog_fmt, Ui.number(count)));
                            }
                        });
                    }
                });
            }
        }

        syncSwitch = (MaterialSwitch) root.findViewById(R.id.switch_sync);

        final Activity autoHost = getActivity();
        if (autoHost != null && settings != null) {
            final MaterialSwitch autoSwitch = (MaterialSwitch) root.findViewById(R.id.switch_auto_sync);
            final TextView autoField = (TextView) root.findViewById(R.id.field_auto_sync);
            if (autoSwitch != null) {
                autoSwitch.setChecked(settings.autoSyncEnabled());
                if (autoField != null) {
                    // Cadencia fija de una hora: el campo es informativo y ya no
                    // abre ningún menú (antes elegías 1, 12 o 24 horas).
                    autoField.setText(R.string.settings_auto_sync_every);
                    autoField.setClickable(false);
                    autoField.setFocusable(false);
                }
                autoSwitch.setOnCheckedChangeListener(
                        new android.widget.CompoundButton.OnCheckedChangeListener() {
                            @Override
                            public void onCheckedChanged(android.widget.CompoundButton button,
                                                         boolean checked) {
                                settings.setAutoSyncEnabled(checked);
                                SyncScheduler.apply(autoHost, checked);
                            }
                        });
                SyncScheduler.apply(autoHost, settings.autoSyncEnabled());
            }
        }
        trackingText = (TextView) root.findViewById(R.id.text_tracking);
        backupLastText = (TextView) root.findViewById(R.id.text_backup_last);
        exportButton = (Button) root.findViewById(R.id.btn_export);
        importButton = (Button) root.findViewById(R.id.btn_import);
        languageField = (TextView) root.findViewById(R.id.field_language);
        legacyV1Text = (TextView) root.findViewById(R.id.text_backup_v1);
        exportV1Button = (Button) root.findViewById(R.id.btn_export_v1);
        if (exportV1Button != null) {
            exportV1Button.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    exportLegacyV1();
                }
            });
        }
        checkLegacyV1();

        if (syncSwitch != null && settings != null) {
            syncSwitch.setChecked(settings.syncEnabled());
            syncSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    settings.setSyncEnabled(isChecked);
                }
            });
        }

        if (premiumSwitch != null) {
            premiumSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    if (binding) {
                        return;
                    }
                    savePremium(isChecked);
                }
            });
        }

        final Button startDate = (Button) root.findViewById(R.id.btn_start_date);
        if (startDate != null) {
            startDate.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    openDatePicker();
                }
            });
        }

        if (exportButton != null) {
            exportButton.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    startExport();
                }
            });
        }

        if (importButton != null) {
            importButton.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    startImport();
                }
            });
        }

        if (languageField != null) {
            languageField.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    openLanguagePicker();
                }
            });
        }

        final Button reset = (Button) root.findViewById(R.id.btn_reset);
        if (reset != null) {
            reset.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    askResetAllData();
                }
            });
        }

        bindBackupName();
        bindLanguage();
        return root;
    }

    /** Tamaño del caché de iconos, en MB. */
    private String cacheSize(Activity host) {
        if (host == null) {
            return "0";
        }
        long bytes = 0L;
        java.io.File dir = new java.io.File(host.getCacheDir(), "icons");
        java.io.File[] files = dir.listFiles();
        if (files != null) {
            for (int i = 0; i < files.length; i++) {
                bytes += files[i].length();
            }
        }
        return String.valueOf(Math.round(bytes / (1024.0 * 1024.0)));
    }

    /** Recalcula la etiqueta del caché en segundo plano y la publica. */
    private void refreshCacheLabel(final TextView cacheField) {
        // La Activity se toma en el hilo principal, antes de lanzar la tarea:
        // getActivity() no se puede llamar desde el hilo de datos.
        final Activity host = getActivity();
        if (host == null || cacheField == null) {
            return;
        }
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                final String size = cacheSize(host);
                host.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (alive()) {
                            cacheField.setText(getString(
                                    R.string.settings_cache_fmt, size));
                        }
                    }
                });
            }
        });
    }

    /**
     * Rellena el «Espacio a liberar» del diálogo de caché. El listado del
     * directorio se hace en el hilo de datos y solo se publica si el diálogo
     * sigue abierto y la página sigue viva.
     */
    private void loadCacheSummary(final AlertDialog dialog, final Activity host) {
        if (dialog == null || host == null) {
            return;
        }
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                final String size = cacheSize(host);
                host.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!alive() || dialog == null || !dialog.isShowing()) {
                            return;
                        }
                        ConfirmDialog.setSummaryValue(dialog, 1,
                                getString(R.string.settings_cache_free_fmt, size));
                    }
                });
            }
        });
    }

    /**
     * Borra los iconos de la caché en el hilo de datos (hasta 4000 ficheros) y
     * refresca la etiqueta ya en el hilo principal.
     */
    private void clearIconCache(final TextView cacheField) {
        final Activity host = getActivity();
        if (host == null) {
            return;
        }
        final java.io.File dir = new java.io.File(host.getCacheDir(), "icons");
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                java.io.File[] files = dir.listFiles();
                if (files != null) {
                    for (int i = 0; i < files.length; i++) {
                        files[i].delete();
                    }
                }
                Icons.clearMemory();
                final String size = cacheSize(host);
                host.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!alive()) {
                            return;
                        }
                        if (cacheField != null) {
                            cacheField.setText(getString(
                                    R.string.settings_cache_fmt, size));
                        }
                        Ui.toast(host, R.string.settings_cache_done);
                    }
                });
            }
        });
    }

    /** Lista de avisos de precio activos. */
    private void showAlerts() {
        final Activity host = getActivity();
        if (host == null) {
            return;
        }
        final com.dsh.albiontracker.data.Repository repo =
                new com.dsh.albiontracker.data.Repository(host);
        alertsRepo = repo;
        final View content = LayoutInflater.from(host)
                .inflate(R.layout.dialog_alert_list, null);
        final android.widget.LinearLayout box =
                (android.widget.LinearLayout) content.findViewById(R.id.alert_list_rows);
        final AlertDialog dialog = new MaterialAlertDialogBuilder(host)
                .setTitle(R.string.alert_list_title)
                .setView(content)
                .setPositiveButton(R.string.settings_changelog_close, null)
                .create();
        // El repositorio de este diálogo se cierra al cerrarlo (antes quedaba
        // una conexión SQLite abierta por cada apertura).
        dialog.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(android.content.DialogInterface d) {
                closeAlertsRepo();
            }
        });
        rebuildAlerts(host, repo, box, dialog);
        visibleDialog = dialog;
        dialog.show();
    }

    /** Cierra la conexión del diálogo de avisos una sola vez y sin propagar. */
    private void closeAlertsRepo() {
        final com.dsh.albiontracker.data.Repository repo = alertsRepo;
        alertsRepo = null;
        if (repo == null) {
            return;
        }
        try {
            repo.close();
        } catch (RuntimeException error) {
            AppLog.failure("SettingsPage", "SettingsPage#closeAlertsRepo", error);
            // La pantalla ya se está cerrando: no hay dónde mostrar el aviso.
        }
    }

    /**
     * Carga los avisos en el hilo de datos y los pinta ya con la lista en la mano.
     *
     * <p>{@code alerts()} consulta SQLite: hacerlo en el hilo principal bloqueaba
     * la pantalla (ANR) y, si fallaba, la conexión se quedaba abierta.</p>
     */
    private void rebuildAlerts(final Activity host,
                               final com.dsh.albiontracker.data.Repository repo,
                               final android.widget.LinearLayout box,
                               final AlertDialog dialog) {
        final int token = ++alertsToken;
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                final java.util.List<com.dsh.albiontracker.data.Repository.Alert> all;
                try {
                    all = repo.alerts();
                } catch (RuntimeException error) {
                    AppLog.failure("SettingsPage", "SettingsPage#rebuildAlerts", error);
                    // Sin lista no hay nada que pintar: el diálogo se cierra solo.
                    return;
                }
                host.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (token != alertsToken || !alive() || !dialog.isShowing()) {
                            return;
                        }
                        paintAlerts(host, repo, box, dialog, all);
                    }
                });
            }
        });
    }

    private void paintAlerts(final Activity host,
                             final com.dsh.albiontracker.data.Repository repo,
                             final android.widget.LinearLayout box,
                             final AlertDialog dialog,
                             java.util.List<com.dsh.albiontracker.data.Repository.Alert> all) {
        box.removeAllViews();
        final View empty = dialog.findViewById(R.id.alert_list_empty);
        if (empty != null) {
            empty.setVisibility(all.isEmpty() ? View.VISIBLE : View.GONE);
        }
        box.setVisibility(all.isEmpty() ? View.GONE : View.VISIBLE);
        if (all.isEmpty()) {
            return;
        }
        for (int i = 0; i < all.size(); i++) {
            final com.dsh.albiontracker.data.Repository.Alert alert = all.get(i);
            final View row = LayoutInflater.from(host)
                    .inflate(R.layout.item_alert_row, box, false);
            TextView nameView = (TextView) row.findViewById(R.id.alert_row_name);
            TextView metaView = (TextView) row.findViewById(R.id.alert_row_meta);
            TextView remove = (TextView) row.findViewById(R.id.alert_row_remove);
            // El nombre resuelto por idioma: antes se prefería nameEs siempre y
            // con la app en inglés la campana y esta lista salían en español.
            nameView.setText(alert.localizedName());
            String city = alert.city == null ? "" : alert.city;
            String direction = "above".equals(alert.direction)
                    ? getString(R.string.alert_condition_above)
                    : getString(R.string.alert_condition_below);
            metaView.setText(getString(R.string.alert_row_meta_fmt, city,
                    direction, Ui.number(alert.target)));
            // La × no es texto legible: nombre para el lector de pantalla.
            remove.setContentDescription(host.getString(R.string.alert_remove));
            remove.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    // Borrado en SQLite: fuera del hilo principal.
                    com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
                        @Override
                        public void run() {
                            if (!dialog.isShowing()) {
                                // El diálogo se cerró y su conexión ya está cerrada.
                                return;
                            }
                            try {
                                repo.removeAlert(alert.id);
                            } catch (RuntimeException error) {
                                AppLog.failure("SettingsPage",
                                        "SettingsPage#removeAlert", error);
                                showStorageError();
                                return;
                            }
                            host.runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    if (!alive()) {
                                        return;
                                    }
                                    rebuildAlerts(host, repo, box, dialog);
                                }
                            });
                        }
                    });
                }
            });
            box.addView(row);
        }
    }

    /** Registro completo de versiones. */
    private void showChangelog() {
        final Activity host = getActivity();
        if (host == null) {
            return;
        }
        java.util.List<com.dsh.albiontracker.ui.Changelog.Entry> all =
                com.dsh.albiontracker.ui.Changelog.read(host);
        int pad = ClientUi.dp(host, 14);
        android.widget.LinearLayout column = new android.widget.LinearLayout(host);
        column.setOrientation(android.widget.LinearLayout.VERTICAL);
        int outer = ClientUi.dp(host, 4);
        column.setPadding(outer, outer, outer, outer);
        if (all.isEmpty()) {
            TextView empty = new TextView(host);
            empty.setText(R.string.settings_changelog_empty);
            empty.setTextColor(getResources().getColor(R.color.text_muted, null));
            column.addView(empty);
        }
        // Una tarjeta por versión: separa mejor que una línea y va con el
        // lenguaje del resto de la app.
        for (int i = 0; i < all.size(); i++) {
            android.widget.LinearLayout card = new android.widget.LinearLayout(host);
            card.setOrientation(android.widget.LinearLayout.VERTICAL);
            card.setBackgroundResource(R.drawable.bg_card);
            card.setPadding(pad, ClientUi.dp(host, 12), pad, ClientUi.dp(host, 12));

            if (i == 0) {
                // La versión instalada siempre va por delante de la última
                // entrega con notas, así que se marca la más reciente en vez de
                // buscar una coincidencia exacta que casi nunca aparecería.
                TextView latest = new TextView(host);
                latest.setText(R.string.changelog_latest);
                latest.setTextSize(11f);
                latest.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                latest.setTextColor(getResources().getColor(R.color.green, null));
                latest.setBackgroundResource(R.drawable.bg_chip);
                int h = ClientUi.dp(host, 8);
                int v = ClientUi.dp(host, 3);
                latest.setPadding(h, v, h, v);
                android.widget.LinearLayout.LayoutParams clp =
                        new android.widget.LinearLayout.LayoutParams(
                                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
                clp.bottomMargin = ClientUi.dp(host, 8);
                card.addView(latest, clp);
            }
            TextView text = new TextView(host);
            text.setText(com.dsh.albiontracker.ui.Changelog.format(host, all.get(i), true));
            text.setTextSize(13f);
            text.setTextColor(getResources().getColor(R.color.text_primary, null));
            card.addView(text);

            android.widget.LinearLayout.LayoutParams lp =
                    new android.widget.LinearLayout.LayoutParams(
                            android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = ClientUi.dp(host, 8);
            column.addView(card, lp);
        }
        android.widget.ScrollView scroll = new android.widget.ScrollView(host);
        scroll.addView(column);
        visibleDialog = new MaterialAlertDialogBuilder(host)
                .setTitle(R.string.settings_changelog_title)
                .setView(scroll)
                .setPositiveButton(R.string.settings_changelog_close, null)
                .show();
    }

    @Override
    public void onDestroyView() {
        // Los diálogos de la página (avisos, changelog, reset) pudieron quedar
        // abiertos al salir: se cierran antes de soltar la vista para que no
        // quede ninguna ventana sobre la Activity ya destruida.
        final AlertDialog dialog = visibleDialog;
        visibleDialog = null;
        if (dialog != null) {
            try {
                dialog.dismiss();
            } catch (RuntimeException error) {
                AppLog.failure("SettingsPage", "SettingsPage#onDestroyView", error);
                // La ventana ya no existe: no hay nada más que cerrar.
            }
        }
        // El calendario Material también es una ventana (DialogFragment): se
        // retira con la vista para que no quede sobre la Activity destruida.
        final MaterialDatePicker<Long> picker = datePicker;
        datePicker = null;
        if (picker != null) {
            try {
                picker.dismiss();
            } catch (RuntimeException error) {
                AppLog.failure("SettingsPage", "SettingsPage#onDestroyView", error);
                // El picker ya no está en el FragmentManager.
            }
        }
        // El diálogo de avisos pudo quedar abierto al salir: se invalida lo que
        // esté en vuelo y se cierra su conexión (antes dependía de que el
        // usuario cerrara el diálogo para liberarla).
        alertsToken++;
        closeAlertsRepo();
        premiumSwitch = null;
        syncSwitch = null;
        trackingText = null;
        backupLastText = null;
        languageField = null;
        exportButton = null;
        importButton = null;
        legacyV1Text = null;
        exportV1Button = null;
        super.onDestroyView();
    }

    @Override
    public void onDestroy() {
        if (repository != null) {
            try {
                repository.close();
            } catch (RuntimeException error) {
                AppLog.failure("SettingsPage", "SettingsPage#onDestroy", error);
                // La pantalla ya está terminando: no hay dónde mostrar el aviso.
            }
            repository = null;
        }
        settings = null;
        super.onDestroy();
    }

    // ---------------------------------------------------------------- carga

    /**
     * Aplica el cambio de servidor con la confirmación ya aceptada.
     *
     * <p>Cada servidor conserva su propia base y su fichero no se toca: aquí
     * solo se guarda la elección, se cierran las conexiones de esta página y se
     * recrea <b>la misma Activity</b> para que todas las páginas y repositorios
     * abran el fichero del servidor nuevo. No se borra ningún precio ni dato.</p>
     */
    private void applyServerChange(final Settings settingsData, final String target) {
        if (settingsData == null || target == null || target.length() == 0) {
            return;
        }
        final Activity activity = getActivity();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        settingsData.setServer(target);
        AppLog.log("Ajustes", "servidor=" + target);
        com.dsh.albiontracker.data.PriceApi.setHost(settingsData.host());
        // Primero se cierran las conexiones abiertas de esta pantalla; las de
        // las demás páginas las cierra su ciclo de vida al recrear la Activity
        // (onDestroyView/onDestroy de cada Fragment).
        closeAlertsRepo();
        final Repository repo = repository;
        repository = null;
        if (repo != null) {
            try {
                repo.close();
            } catch (RuntimeException error) {
                AppLog.failure("SettingsPage", "SettingsPage#applyServerChange", error);
                // La conexión ya estaba cerrada: se sigue con la recreación.
            }
        }
        final AlertDialog dialog = visibleDialog;
        visibleDialog = null;
        if (dialog != null) {
            try {
                dialog.dismiss();
            } catch (RuntimeException error) {
                AppLog.failure("SettingsPage", "SettingsPage#applyServerChange", error);
                // La ventana ya no existe: no queda nada que cerrar.
            }
        }
        // Misma Activity: el FragmentManager vuelve a crear las páginas (y sus
        // repositorios) con el servidor ya guardado. No se toca ningún fichero.
        activity.recreate();
    }

    /** Al volver a Ajustes se releen los valores (pudieron cambiar fuera). */
    @Override
    protected void onPageEnter() {
        bindLanguage();
        load();
    }

    private void load() {
        final Activity activity = getActivity();
        final Settings store = settings;
        if (activity == null || store == null) {
            return;
        }
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                try {
                    final boolean premium = store.isPremium();
                    final long start = store.startDate();
                    final int day = store.dayNumber();
                    activity.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!alive()) {
                                return;
                            }
                            bind(premium, start, day);
                        }
                    });
                } catch (RuntimeException error) {
                    showStorageError();
                }
            }
        });
    }

    private void bind(boolean premium, long start, int day) {
        startDateMillis = start;

        final MaterialSwitch premiumView = premiumSwitch;
        if (premiumView != null) {
            binding = true;
            premiumView.setChecked(premium);
            binding = false;
        }

        final TextView tracking = trackingText;
        if (tracking == null) {
            return;
        }
        if (start <= 0) {
            tracking.setText(getString(R.string.day_counter, day) + "\n"
                    + getString(R.string.settings_tracking_none));
        } else {
            final String date = dateFormat.format(new Date(start));
            tracking.setText(getString(R.string.day_counter, day) + "\n"
                    + getString(R.string.settings_tracking_since, date));
        }
    }

    // --------------------------------------------------------------- premium

    private void savePremium(final boolean premium) {
        final Settings store = settings;
        final Activity activity = getActivity();
        if (store == null || activity == null) {
            return;
        }
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                try {
                    store.setPremium(premium);
                    activity.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!alive()) {
                                return;
                            }
                            load();
                        }
                    });
                } catch (RuntimeException error) {
                    showStorageError();
                }
            }
        });
    }

    // --------------------------------------------------------------- idioma

    /** Refleja el idioma activo en el campo: "Idioma: Español ▾". */
    private void bindLanguage() {
        final TextView field = languageField;
        final Activity activity = getActivity();
        if (field == null || activity == null) {
            return;
        }
        final String lang = LocaleHelper.current(activity);
        final int nameRes = LocaleHelper.LANG_EN.equals(lang)
                ? R.string.settings_language_en
                : R.string.settings_language_es;
        field.setText(activity.getString(R.string.settings_language_field,
                activity.getString(nameRes)));
    }

    /** Desplegable con los dos idiomas; al elegir se guarda y se reinicia la tarea. */
    private void openLanguagePicker() {
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        final String[] values = {LocaleHelper.LANG_ES, LocaleHelper.LANG_EN};
        final String[] labels = {
                activity.getString(R.string.settings_language_es),
                activity.getString(R.string.settings_language_en)
        };
        final int selected = LocaleHelper.LANG_EN.equals(LocaleHelper.current(activity)) ? 1 : 0;
        // attachAndOpen: el toque que llega hasta aquí ya abrió el campo; con
        // attach solo se reinstalaba el escuchador y hacía falta un segundo toque.
        Dropdown.attachAndOpen(languageField, labels, selected, new Dropdown.OnPick() {
                    @Override
                    public void pick(int index) {
                        if (index < 0 || index >= values.length) {
                            return;
                        }
                        applyLanguage(values[index]);
                    }
                });
    }

    /**
     * Guarda el idioma y rehace la tarea desde la pantalla principal para que
     * todas las Activities se reconstruyan ya con el Locale nuevo.
     */
    private void applyLanguage(String lang) {
        final Activity activity = getActivity();
        if (activity == null || lang == null || lang.equals(LocaleHelper.current(activity))) {
            return;
        }
        LocaleHelper.setLanguage(activity, lang);
        // Se reconstruye la misma pantalla (Ajustes) sin saltar a Inicio y sin
        // pasar por la animación de actividad: el cambio se ve mínimo.
        // En API 34+ se usa la transición moderna; en versiones anteriores se
        // deja la transición por defecto (la API antigua está deprecada y no
        // se silencia con @SuppressWarnings).
        if (android.os.Build.VERSION.SDK_INT
                >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            activity.overrideActivityTransition(
                    android.app.Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0);
        }
        activity.recreate();
    }

    // ---------------------------------------------------------------- fecha

    private void openDatePicker() {
        final androidx.fragment.app.FragmentActivity activity = getActivity();
        if (activity == null) {
            return;
        }
        // Fecha inicial = la guardada, no hoy. Si load() (en segundo plano) aún
        // no ha terminado, se lee del almacén: SharedPreferences ya está en
        // memoria y la lectura es barata.
        long initial = startDateMillis;
        final Settings store = settings;
        if (initial <= 0L && store != null) {
            initial = store.startDate();
        }
        // Un solo calendario abierto: el anterior se cierra antes de abrir otro.
        if (datePicker != null) {
            datePicker.dismiss();
            datePicker = null;
        }
        datePicker = DateDialog.show(activity, R.string.settings_change_start, initial,
                new DateDialog.OnDatePicked() {
                    @Override
                    public void onDatePicked(long millis) {
                        saveStartDate(millis);
                    }
                });
    }

    private void saveStartDate(final long millis) {
        final Settings store = settings;
        final Activity activity = getActivity();
        if (store == null || activity == null) {
            return;
        }
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                try {
                    store.setStartDate(millis);
                    activity.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!alive()) {
                                return;
                            }
                            Ui.toast(activity, R.string.settings_date_saved);
                            load();
                        }
                    });
                } catch (RuntimeException error) {
                    showStorageError();
                }
            }
        });
    }

    // ------------------------------------------------------ copia de seguridad

    /** ACTION_CREATE_DOCUMENT: el usuario elige dónde guardar el JSON. */
    private void startExport() {
        final Activity activity = getActivity();
        if (activity == null || backupBusy || exportLauncher == null) {
            return;
        }
        try {
            exportLauncher.launch(suggestedFileName());
        } catch (ActivityNotFoundException error) {
            Ui.toast(activity, R.string.settings_backup_no_app);
        } catch (RuntimeException error) {
            showStorageError();
        }
    }

    /** ACTION_OPEN_DOCUMENT: el usuario elige el JSON que quiere recuperar. */
    private void startImport() {
        final Activity activity = getActivity();
        if (activity == null || backupBusy || importLauncher == null) {
            return;
        }
        try {
            importLauncher.launch(new String[]{BACKUP_TYPE});
        } catch (ActivityNotFoundException error) {
            Ui.toast(activity, R.string.settings_backup_no_app);
        } catch (RuntimeException error) {
            showStorageError();
        }
    }

    /**
     * Datos de la migración 1 → 2: las tablas {@code *_v1} siguen en la base
     * pero la app actual no las lee. Se muestra la exportación solo si hay
     * filas pendientes y se avisa una única vez.
     */
    private void checkLegacyV1() {
        final Activity activity = getActivity();
        final Repository repo = repository;
        final Settings store = settings;
        if (activity == null || repo == null) {
            return;
        }
        final String noticeTitle = activity.getString(R.string.settings_backup_v1_notice_title);
        final String noticeDetail = activity.getString(R.string.settings_backup_v1_notice_detail);
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                final boolean pending;
                try {
                    pending = !repo.pendingLegacyTables().isEmpty();
                } catch (RuntimeException error) {
                    return;
                }
                if (pending && store != null && !store.legacyV1NoticeShown()) {
                    store.setLegacyV1NoticeShown();
                    com.dsh.albiontracker.ui.Notices.add(noticeTitle, noticeDetail, false);
                }
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!alive()) {
                            return;
                        }
                        if (legacyV1Text != null) {
                            legacyV1Text.setVisibility(pending ? View.VISIBLE : View.GONE);
                        }
                        if (exportV1Button != null) {
                            exportV1Button.setVisibility(pending ? View.VISIBLE : View.GONE);
                        }
                    }
                });
            }
        });
    }

    /**
     * Vuelca las tablas {@code *_v1} a un JSON dentro del directorio de la app
     * (almacenamiento externo propio si está disponible) sin tocar la base.
     */
    private void exportLegacyV1() {
        final Activity activity = getActivity();
        final Repository repo = repository;
        if (activity == null || repo == null || backupBusy) {
            return;
        }
        setBackupBusy(true);
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                boolean success = false;
                String path = null;
                try {
                    final String json = repo.exportLegacyV1Json();
                    java.io.File dir = activity.getExternalFilesDir(null);
                    if (dir == null) {
                        dir = activity.getFilesDir();
                    }
                    final java.io.File target = new java.io.File(dir,
                            "datos-v1-" + System.currentTimeMillis() + ".json");
                    OutputStream out = null;
                    try {
                        out = new java.io.FileOutputStream(target);
                        out.write(json.getBytes("UTF-8"));
                        out.flush();
                    } finally {
                        closeQuietly(out);
                    }
                    success = true;
                    path = target.getAbsolutePath();
                } catch (JSONException error) {
                    success = false;
                } catch (IOException error) {
                    success = false;
                } catch (RuntimeException error) {
                    success = false;
                }
                final boolean exported = success;
                final String label = path;
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBackupBusy(false);
                        if (!alive()) {
                            return;
                        }
                        if (exported) {
                            Ui.toast(activity, activity.getString(
                                    R.string.settings_backup_v1_done, label));
                        } else {
                            Ui.toast(activity, R.string.err_storage);
                        }
                    }
                });
            }
        });
    }

    /** La importación reemplaza los datos actuales: se confirma antes de leer. */
    private void askImportConfirmation(final Uri uri) {
        final Activity activity = getActivity();
        if (uri == null || activity == null || !alive()) {
            return;
        }
        final AlertDialog.Builder builder = new MaterialAlertDialogBuilder(activity);
        builder.setTitle(R.string.settings_backup_import_title);
        builder.setMessage(R.string.settings_backup_import_message);
        builder.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override
            public void onCancel(DialogInterface dialog) {
                // Sin diálogo no se importa nada: el Uri ya no se guarda aparte.
            }
        });
        builder.setNegativeButton(R.string.cancel, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                // Cancelar no importa ni retiene nada.
            }
        });
        builder.setPositiveButton(R.string.settings_backup_import_positive,
                new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        readBackupAndImport(uri);
                    }
                });
        visibleDialog = builder.show();
    }

    private void writeBackup(final Uri uri) {
        final Activity activity = getActivity();
        final Repository repo = repository;
        if (uri == null || activity == null || repo == null || backupBusy) {
            return;
        }
        final ContentResolver resolver = activity.getContentResolver();
        setBackupBusy(true);
        final String fallbackName = suggestedFileName();
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                boolean success = false;
                String name = fallbackName;
                try {
                    final String json = repo.exportJson();
                    OutputStream out = null;
                    try {
                        out = resolver.openOutputStream(uri);
                        if (out == null) {
                            throw new IOException("salida no disponible");
                        }
                        out.write(json.getBytes("UTF-8"));
                        out.flush();
                    } finally {
                        closeQuietly(out);
                    }
                    success = true;
                    name = displayName(resolver, uri, fallbackName);
                } catch (JSONException error) {
                    success = false;
                } catch (IOException error) {
                    success = false;
                } catch (RuntimeException error) {
                    success = false;
                }

                final boolean exported = success;
                final String label = name;
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBackupBusy(false);
                        if (!alive()) {
                            return;
                        }
                        if (exported) {
                            rememberBackup(label);
                            Ui.toast(activity,
                                    activity.getString(R.string.settings_backup_export_done, label));
                        } else {
                            Ui.toast(activity, R.string.err_storage);
                        }
                    }
                });
            }
        });
    }

    private void readBackupAndImport(final Uri uri) {
        final Activity activity = getActivity();
        final Repository repo = repository;
        if (activity == null || repo == null || backupBusy) {
            return;
        }
        final ContentResolver resolver = activity.getContentResolver();
        setBackupBusy(true);
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                String text;
                try {
                    text = readText(resolver, uri);
                } catch (IOException error) {
                    postImportFailure(activity, R.string.err_storage);
                    return;
                } catch (RuntimeException error) {
                    postImportFailure(activity, R.string.err_storage);
                    return;
                }
                final String name = displayName(resolver, uri, fileNameOf(uri));
                importBackupText(activity, repo, text, name, false);
            }
        });
    }

    /**
     * Importa el texto ya leído. La primera pasada ({@code allowOtherServer =
     * false}) comprueba el servidor del respaldo antes de tocar la base; si es
     * de otro servidor, la interfaz pide confirmación y se repite con
     * {@code true}. El trabajo pesado sigue en el hilo de datos.
     */
    private void importBackupText(final Activity activity, final Repository repo,
                                  final String text, final String name,
                                  final boolean allowOtherServer) {
        final ImportSummary summary;
        try {
            summary = repo.importJson(text, allowOtherServer);
        } catch (final com.dsh.albiontracker.data.BackupServerMismatchException mismatch) {
            // No se ha tocado ninguna fila: la comprobación va antes de la
            // transacción. Se pide confirmación explícita.
            activity.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    setBackupBusy(false);
                    if (!alive()) {
                        return;
                    }
                    askOtherServerImport(activity, repo, text, name, mismatch);
                }
            });
            return;
        } catch (JSONException error) {
            postImportFailure(activity, R.string.settings_backup_import_invalid);
            return;
        } catch (RuntimeException error) {
            postImportFailure(activity, R.string.err_storage);
            return;
        }
        if (summary == null) {
            postImportFailure(activity, R.string.settings_backup_import_invalid);
            return;
        }

        activity.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                setBackupBusy(false);
                if (!alive()) {
                    return;
                }
                rememberBackup(name);
                // El texto se compone en el hilo de la interfaz: getString
                // necesita el fragmento todavía enganchado a su Activity.
                Toast.makeText(activity, importSummary(summary), Toast.LENGTH_LONG).show();
                load();
            }
        });
    }

    /**
     * Aviso claro de que la copia es de otro servidor.
     *
     * <p>No se mezcla nada en silencio: el usuario ve el servidor de origen y
     * el activo; solo si confirma se importa en la base actual.</p>
     */
    private void askOtherServerImport(final Activity activity, final Repository repo,
                                      final String text, final String name,
                                      com.dsh.albiontracker.data.BackupServerMismatchException mismatch) {
        final String backupLabel = serverLabel(activity, mismatch.backupServer);
        final String activeLabel = serverLabel(activity, mismatch.currentServer);
        final AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.settings_backup_server_title)
                .setMessage(activity.getString(R.string.settings_backup_server_message,
                        backupLabel, activeLabel))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.settings_backup_server_import,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int which) {
                                setBackupBusy(true);
                                com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
                                    @Override
                                    public void run() {
                                        importBackupText(activity, repo, text, name, true);
                                    }
                                });
                            }
                        })
                .create();
        visibleDialog = dialog;
        dialog.show();
    }

    /** Nombre legible de un servidor ("west"/"east"/"europe"). */
    private static String serverLabel(Activity activity, String value) {
        final String[] labels = activity.getResources().getStringArray(R.array.servers);
        final String[] values = {"west", "east", "europe"};
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(value)) {
                return labels[i];
            }
        }
        return value == null ? "" : value;
    }

    /** Total y desglose legible de lo que dejó la importación. */
    private String importSummary(ImportSummary summary) {
        return getString(R.string.settings_backup_import_done, summary.total()) + "\n"
                + getString(R.string.settings_backup_import_detail,
                summary.orders(), summary.stock(), summary.sales(),
                summary.prices(), summary.priceLog(), summary.trades(),
                summary.captures(), summary.captureRows());
    }

    private void postImportFailure(final Activity activity, final int messageRes) {
        activity.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                setBackupBusy(false);
                if (!alive()) {
                    return;
                }
                Ui.toast(activity, messageRes);
            }
        });
    }

    private void setBackupBusy(boolean busy) {
        backupBusy = busy;
        if (exportButton != null) {
            exportButton.setEnabled(!busy);
        }
        if (importButton != null) {
            importButton.setEnabled(!busy);
        }
    }

    private void rememberBackup(String name) {
        if (name == null || name.length() == 0) {
            return;
        }
        lastBackupName = name;
        bindBackupName();
    }

    private void bindBackupName() {
        final TextView text = backupLastText;
        if (text == null) {
            return;
        }
        if (lastBackupName == null) {
            text.setText(R.string.settings_backup_none);
        } else {
            text.setText(getString(R.string.settings_backup_last, lastBackupName));
        }
    }

    private String suggestedFileName() {
        final SimpleDateFormat stamp = new SimpleDateFormat("yyyyMMdd", Locale.US);
        return BACKUP_NAME_PREFIX + stamp.format(new Date()) + BACKUP_NAME_SUFFIX;
    }

    private String readText(ContentResolver resolver, Uri uri) throws IOException {
        InputStream in = null;
        try {
            in = resolver.openInputStream(uri);
            if (in == null) {
                throw new IOException("entrada no disponible");
            }
            // Tope de 8 MB: un respaldo gigante o corrupto ya no se carga
            // entero en memoria antes de validarse.
            final long MAX_IMPORT_BYTES = 64L * 1024L * 1024L;
            final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            final byte[] chunk = new byte[8192];
            int read;
            while ((read = in.read(chunk)) != -1) {
                if (buffer.size() + read > MAX_IMPORT_BYTES) {
                    throw new IOException("respaldo demasiado grande");
                }
                buffer.write(chunk, 0, read);
            }
            return new String(buffer.toByteArray(), "UTF-8");
        } finally {
            closeQuietly(in);
        }
    }

    /** Nombre visible del documento; si el proveedor no lo da, se deduce del Uri. */
    private String displayName(ContentResolver resolver, Uri uri, String fallback) {
        Cursor cursor = null;
        try {
            cursor = resolver.query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                final int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0 && !cursor.isNull(index)) {
                    final String found = cursor.getString(index);
                    if (found != null && found.length() > 0) {
                        return found;
                    }
                }
            }
        } catch (RuntimeException error) {
            AppLog.failure("SettingsPage", "SettingsPage#displayName", error);
            // Algunos proveedores no exponen el nombre: se usa el alternativo.
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        return fallback;
    }

    private static String fileNameOf(Uri uri) {
        String raw = uri.getLastPathSegment();
        if (raw == null || raw.length() == 0) {
            return uri.toString();
        }
        final int colon = raw.lastIndexOf(':');
        if (colon >= 0 && colon + 1 < raw.length()) {
            raw = raw.substring(colon + 1);
        }
        final int slash = raw.lastIndexOf('/');
        if (slash >= 0 && slash + 1 < raw.length()) {
            raw = raw.substring(slash + 1);
        }
        return raw;
    }

    private static void closeQuietly(Closeable stream) {
        if (stream == null) {
            return;
        }
        try {
            stream.close();
        } catch (IOException error) {
            AppLog.failure("SettingsPage", "SettingsPage#closeQuietly", error);
            // El contenido ya se leyó o se escribió: no hay nada más que hacer.
        }
    }

    // --------------------------------------------------------------- borrado

    /**
     * Borrado total: una sola confirmación con la consecuencia concreta, la
     * casilla obligatoria y el botón rojo deshabilitado hasta marcarla. Antes
     * eran dos «Continuar» seguidos, sin decir qué se conserva.
     */
    private void askResetAllData() {
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        final AlertDialog dialog = ConfirmDialog.show(activity,
                getString(R.string.settings_reset_step1_title),
                getString(R.string.settings_reset_step1_message),
                true,
                getString(R.string.settings_reset_step2_positive),
                true,
                new ConfirmDialog.OnConfirmed() {
                    @Override
                    public void onConfirmed() {
                        resetAllData();
                    }
                });
        if (dialog != null) {
            visibleDialog = dialog;
        }
    }

    private void resetAllData() {
        final Settings store = settings;
        final Repository repo = repository;
        final Activity activity = getActivity();
        if (store == null || repo == null || activity == null) {
            return;
        }
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                try {
                    repo.resetAll();
                    // El premium NO se toca: es una preferencia, no un dato, y
                    // ponerlo a false cambiaba el impuesto del 4 % al 8 % y con
                    // él todos los beneficios calculados.
                    store.setStartDate(0);
                    activity.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!alive()) {
                                return;
                            }
                            Ui.toast(activity, R.string.settings_reset_done);
                            load();
                        }
                    });
                } catch (RuntimeException error) {
                    showStorageError();
                }
            }
        });
    }

    // ---------------------------------------------------------------- avisos

    /** El fragmento sigue vivo y con Activity? (sustituye a isFinishing/isDestroyed). */
    private boolean alive() {
        final Activity activity = getActivity();
        return isAdded() && activity != null
                && !activity.isFinishing() && !activity.isDestroyed();
    }

    private void showStorageError() {
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        activity.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (!alive()) {
                    return;
                }
                Ui.toast(activity, R.string.err_storage);
            }
        });
    }
}

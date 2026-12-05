package com.dsh.albiontracker.ui;

import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.fragment.app.Fragment;

import com.dsh.albiontracker.AppLog;
import com.dsh.albiontracker.R;
import com.dsh.albiontracker.data.Repository;
import com.dsh.albiontracker.data.Settings;

/** Página Ajustes del cliente dentro del pager de Datos. */
public final class DataSettingsPage extends Fragment {

    /** Longitud mínima de la clave API de PCAPdroid. */
    private static final int MIN_API_KEY_LENGTH = 8;

    private Settings settings;
    private LinearLayout content;

    /** Último diálogo modal abierto; se cierra en {@link #onDestroyView()}. */
    private AlertDialog visibleDialog;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle state) {
        // Mismo panel único que Resumen: el contenido con su scroll dentro de
        // una tarjeta redondeada y 8dp de hueco sobre la barra inferior.
        LinearLayout root = ClientUi.pageRoot(getActivity());
        LinearLayout panel = ClientUi.panel(getActivity(), root);
        ScrollView scroll = new ScrollView(getActivity());
        scroll.setFillViewport(true);
        content = new LinearLayout(getActivity());
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = ClientUi.dp(getActivity(), 12);
        content.setPadding(pad, pad, pad, pad);
        scroll.addView(content);
        panel.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT));
        settings = new Settings(getActivity());
        render();
        return root;
    }

    private void render() {
        if (content == null) {
            return;
        }
        content.removeAllViews();

        ClientUi.section(getActivity(), content,
                getString(R.string.dt_settings_section_trackers));
        LinearLayout trackers = ClientUi.card(getActivity(), content);
        ClientUi.switchRow(getActivity(), trackers,
                getString(R.string.dt_settings_record_activity),
                getString(R.string.dt_settings_record_activity_desc),
                settings.recordActivity(), new ClientUi.Toggle() {
                    @Override
                    public void onChange(boolean on) {
                        settings.setRecordActivity(on);
                    }
                });
        ClientUi.switchRow(getActivity(), trackers,
                getString(R.string.dt_settings_record_trades),
                getString(R.string.dt_settings_record_trades_desc),
                settings.recordTrades(), new ClientUi.Toggle() {
                    @Override
                    public void onChange(boolean on) {
                        settings.setRecordTrades(on);
                    }
                });
        // 9.4.0: las operaciones del mercado se revisan en la página
        // Operaciones. En F5 este interruptor gobernará la captura.
        ClientUi.switchRow(getActivity(), trackers,
                getString(R.string.ops_settings_switch),
                getString(R.string.ops_settings_switch_desc),
                settings.recordMarketOperations(), new ClientUi.Toggle() {
                    @Override
                    public void onChange(boolean on) {
                        settings.setRecordMarketOperations(on);
                    }
                });
        LinearLayout actions = new LinearLayout(getActivity());
        actions.setPadding(0, ClientUi.dp(getActivity(), 8), 0, 0);
        TextView clearActivity = danger(getString(R.string.dt_settings_clear_activity));
        actions.addView(clearActivity, weightMargin());
        TextView clearTrades = danger(getString(R.string.dt_settings_clear_trades));
        actions.addView(clearTrades, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        trackers.addView(actions);
        clearActivity.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                final android.app.Activity activity = getActivity();
                if (activity == null) {
                    return;
                }
                // Dice qué se borra y qué NO; la acción va en rojo.
                String message = getString(R.string.dt_settings_clear_activity_confirm_desc)
                        + "\n" + getString(R.string.dt_settings_clear_activity_no_touch);
                AlertDialog dialog = ConfirmDialog.show(activity,
                        getString(R.string.dt_settings_clear_activity_confirm),
                        message, true,
                        getString(R.string.dt_clear), false,
                        new ConfirmDialog.OnConfirmed() {
                            @Override
                            public void onConfirmed() {
                                clearActivityHistory();
                            }
                        });
                if (dialog != null) {
                    visibleDialog = dialog;
                }
            }
        });
        clearTrades.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                final android.app.Activity activity = getActivity();
                if (activity == null) {
                    return;
                }
                // Cuántos trades se pierden y qué no se toca, antes de borrar.
                String message = getString(R.string.dt_settings_clear_trades_confirm_desc)
                        + "\n" + getString(R.string.dt_settings_clear_trades_no_touch);
                AlertDialog dialog = ConfirmDialog.show(activity,
                        getString(R.string.dt_settings_clear_trades_confirm),
                        message, true,
                        getString(R.string.dt_clear), false,
                        new ConfirmDialog.OnConfirmed() {
                            @Override
                            public void onConfirmed() {
                                clearTradesData();
                            }
                        });
                if (dialog == null) {
                    return;
                }
                visibleDialog = dialog;
                ConfirmDialog.setSummary(dialog, 1,
                        getString(R.string.dt_settings_trades_count), "…");
                ConfirmDialog.setSummary(dialog, 2,
                        getString(R.string.dt_settings_orders_affected), "0");
                loadTradesCount(dialog, activity);
            }
        });

        // El nivel de registro se queda aquí; Tutorial, Registros y Fallos
        // pasan al cajón, en su propia sección.
        LinearLayout logs = ClientUi.card(getActivity(), content);
        ClientUi.title(getActivity(), logs, getString(R.string.dt_settings_log_level), 15f);
        final TextView level = new TextView(getActivity());
        // Se guarda una clave estable ("info"/"debug") y se pinta la etiqueta
        // del idioma activo: antes se guardaba el texto español y en inglés
        // aparecía "Información y superiores".
        final String[] levelKeys = {"info", "debug"};
        final String[] levelLabels = {
                getString(R.string.dt_settings_log_info),
                getString(R.string.dt_settings_log_debug)
        };
        final int currentLevel = levelIndexOf(getActivity().getSharedPreferences("logs", 0)
                .getString("level", "info"));
        // Mismo aspecto que Servidor/Idioma/Avisos: valor actual, flecha ▾ y
        // campo pulsable, para que se vea que es un selector.
        level.setText(getString(R.string.dt_settings_log_field, levelLabels[currentLevel]));
        level.setTextSize(14f);
        level.setTextColor(getResources().getColor(R.color.text_primary, null));
        level.setBackgroundResource(R.drawable.bg_input);
        level.setClickable(true);
        level.setFocusable(true);
        level.setGravity(Gravity.CENTER_VERTICAL);
        level.setMinHeight(ClientUi.dp(getActivity(), 44));
        level.setSingleLine(true);
        level.setEllipsize(android.text.TextUtils.TruncateAt.END);
        level.setPadding(ClientUi.dp(getActivity(), 12), 0,
                ClientUi.dp(getActivity(), 12), 0);
        level.setContentDescription(getString(R.string.dt_settings_log_level));
        logs.addView(level);
        final TextView levelView = level;
        Dropdown.attach(level, levelLabels, currentLevel,
                new Dropdown.OnPick() {
                    @Override
                    public void pick(int which) {
                        levelView.setText(getString(R.string.dt_settings_log_field,
                                levelLabels[which]));
                        getActivity().getSharedPreferences("logs", 0).edit()
                                .putString("level", levelKeys[which]).apply();
                        // El registro empieza a filtrar con el nivel nuevo sin
                        // reiniciar la app.
                        com.dsh.albiontracker.AppLog.applyLevel(getActivity());
                    }
                });

        ClientUi.section(getActivity(), content,
                getString(R.string.dt_settings_section_pcapdroid));
        LinearLayout pcap = ClientUi.card(getActivity(), content);
        ClientUi.body(getActivity(), pcap, getString(R.string.dt_settings_pcap_note));
        TextView key = new TextView(getActivity());
        final String savedKey = settings.pcapdroidApiKey();
        final String last4 = lastFour(savedKey);
        key.setText(savedKey.length() == 0
                ? getString(R.string.dt_settings_api_key_empty)
                : getString(R.string.dt_settings_api_key_last_fmt, last4));
        key.setTextSize(14f);
        key.setTextColor(getResources().getColor(R.color.purple_soft, null));
        key.setPadding(0, ClientUi.dp(getActivity(), 10), 0, 0);
        key.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                showApiKeyDialog();
            }
        });
        pcap.addView(key);

        ClientUi.section(getActivity(), content,
                getString(R.string.dt_settings_section_battery));
        LinearLayout battery = ClientUi.card(getActivity(), content);
        TextView ignore = new TextView(getActivity());
        ignore.setText(getString(R.string.dt_settings_allow_bg));
        ignore.setTextSize(15f);
        ignore.setTextColor(getResources().getColor(R.color.text_primary, null));
        ignore.setPadding(0, ClientUi.dp(getActivity(), 8), 0, ClientUi.dp(getActivity(), 8));
        ignore.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                try {
                    Intent intent = new Intent(
                            android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                    intent.setData(android.net.Uri.parse("package:"
                            + getActivity().getPackageName()));
                    startActivity(intent);
                } catch (RuntimeException error) {
                    Ui.toast(getActivity(),
                            getString(R.string.dt_settings_battery_unavailable));
                }
            }
        });
        battery.addView(ignore);
        ClientUi.body(getActivity(), battery,
                getString(R.string.dt_settings_battery_note));
    }

    private void openLogs(String kind) {
        Intent intent = new Intent(getActivity(), LogViewerActivity.class);
        intent.putExtra(LogViewerActivity.EXTRA_KIND, kind);
        startActivity(intent);
    }

    private TextView danger(String text) {
        TextView button = new TextView(getActivity());
        button.setText(text);
        button.setTextSize(13f);
        button.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        button.setGravity(Gravity.CENTER);
        button.setTextColor(getResources().getColor(R.color.m3_on_error_container, null));
        button.setBackgroundResource(R.drawable.bg_btn_danger);
        button.setPadding(0, ClientUi.dp(getActivity(), 12), 0, ClientUi.dp(getActivity(), 12));
        return button;
    }

    private LinearLayout.LayoutParams weightMargin() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = ClientUi.dp(getActivity(), 8);
        return lp;
    }

    /**
     * Índice del nivel de registro guardado. Acepta las claves nuevas
     * ("info"/"debug") y el texto español que guardaban las versiones
     * anteriores, para que una instalación vieja no se quede en "info".
     */
    private static int levelIndexOf(String saved) {
        if ("debug".equals(saved) || "Depuración".equals(saved)) {
            return 1;
        }
        return 0;
    }

    private void navButton(LinearLayout row, String text, View.OnClickListener listener) {
        TextView button = new TextView(getActivity());
        button.setText(text);
        button.setTextSize(13f);
        button.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        button.setGravity(Gravity.CENTER);
        button.setTextColor(getResources().getColor(R.color.text_primary, null));
        button.setBackgroundResource(R.drawable.bg_btn_secondary);
        button.setPadding(0, ClientUi.dp(getActivity(), 12), 0, ClientUi.dp(getActivity(), 12));
        button.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = ClientUi.dp(getActivity(), 8);
        row.addView(button, lp);
    }

    /** Los últimos cuatro caracteres de la clave; nunca la clave completa. */
    private static String lastFour(String key) {
        if (key == null || key.length() == 0) {
            return "";
        }
        return key.length() <= 4 ? key : key.substring(key.length() - 4);
    }

    /**
     * Clave API de PCAPdroid: campo enmascarado, ayuda debajo y validación sin
     * cerrar el diálogo. Si ya hay una clave solo se enseñan sus últimos cuatro
     * caracteres y el campo queda vacío (no se rellena con el valor completo).
     */
    private void showApiKeyDialog() {
        final android.app.Activity host = getActivity();
        if (host == null) {
            return;
        }
        final View dialogView = LayoutInflater.from(host)
                .inflate(R.layout.dialog_api_key, null);
        final EditText input = (EditText) dialogView.findViewById(R.id.apikey_input);
        final TextView error = (TextView) dialogView.findViewById(R.id.apikey_error);
        final String current = settings.pcapdroidApiKey();
        if (current.length() > 0) {
            input.setHint(getString(R.string.dt_settings_api_key_hint_last_fmt,
                    lastFour(current)));
        }
        final AlertDialog dialog = new MaterialAlertDialogBuilder(host)
                .setView(dialogView)
                .create();
        TextView cancel = (TextView) dialogView.findViewById(R.id.apikey_cancel);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                dialog.dismiss();
            }
        });
        final Button save = (Button) dialogView.findViewById(R.id.apikey_save);
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                String raw = input.getText().toString().trim();
                if (raw.length() == 0 && current.length() > 0) {
                    // Campo vacío = conservar la clave actual. Nunca se borra
                    // una clave por pulsar Guardar sin escribir nada.
                    dialog.dismiss();
                    return;
                }
                if (raw.length() < MIN_API_KEY_LENGTH) {
                    // Error en rojo y el diálogo sigue abierto para corregir.
                    error.setVisibility(View.VISIBLE);
                    input.setBackgroundResource(R.drawable.bg_input_error);
                    input.requestFocus();
                    return;
                }
                settings.setPcapdroidApiKey(raw);
                dialog.dismiss();
                render();
            }
        });
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {
                // Nada: el aviso se limpia al escribir.
            }

            @Override
            public void onTextChanged(CharSequence text, int start, int before, int count) {
                if (error.getVisibility() != View.GONE) {
                    error.setVisibility(View.GONE);
                    input.setBackgroundResource(R.drawable.bg_input);
                }
            }

            @Override
            public void afterTextChanged(android.text.Editable text) {
                // Nada.
            }
        });
        visibleDialog = dialog;
        dialog.show();
        input.requestFocus();
    }

    /** Borra el historial de actividad (preferencias) y la sesión viva. */
    private void clearActivityHistory() {
        final android.app.Activity activity = getActivity();
        if (activity == null || !isAdded()) {
            return;
        }
        // La pantalla Actividad manda sobre la sesión VIVA (en memoria):
        // limpiar solo preferencias la dejaba grabando y al terminar volvía a
        // guardar la sesión "borrada".
        try {
            com.dsh.albiontracker.data.activity.ActivitySession live =
                    com.dsh.albiontracker.data.CaptureReceiver.stream().activity();
            if (live != null) {
                live.endSession();
                live.clearCounters();
            }
        } catch (RuntimeException error) {
            AppLog.failure("DataSettingsPage",
                    "DataSettingsPage#clearActivity", error);
            // Sin flujo de captura no hay sesión viva.
        }
        activity.getSharedPreferences("activity", 0).edit()
                .remove("sessions")
                .putLong("session_start", 0L)
                .apply();
        Ui.toast(activity, getString(R.string.dt_settings_activity_cleared));
    }

    /** Borra los trades en SQLite, fuera del hilo principal. */
    private void clearTradesData() {
        final android.app.Activity activity = getActivity();
        if (activity == null || !isAdded()) {
            return;
        }
        final android.content.Context context = activity.getApplicationContext();
        if (context == null) {
            return;
        }
        DataThread.run(new Runnable() {
            @Override
            public void run() {
                Repository repo = new Repository(context);
                try {
                    repo.clearTrades();
                } catch (RuntimeException error) {
                    AppLog.failure("DataSettingsPage",
                            "DataSettingsPage#clearTrades", error);
                    return;
                } finally {
                    repo.close();
                }
                DataThread.post(new Runnable() {
                    @Override
                    public void run() {
                        if (getActivity() == null || !isAdded()) {
                            return;
                        }
                        Ui.toast(getActivity(), getString(
                                R.string.dt_settings_trades_cleared));
                    }
                });
            }
        });
    }

    /** Cuenta los trades que se perderán y actualiza el resumen del diálogo. */
    private void loadTradesCount(final AlertDialog dialog, final android.app.Activity activity) {
        final android.content.Context context = activity.getApplicationContext();
        if (context == null) {
            return;
        }
        DataThread.run(new Runnable() {
            @Override
            public void run() {
                Repository repo = new Repository(context);
                final long count;
                try {
                    long[] summary = repo.tradesSummary(null);
                    count = summary == null || summary.length == 0 ? 0L : summary[0];
                } catch (RuntimeException error) {
                    AppLog.failure("DataSettingsPage",
                            "DataSettingsPage#loadTradesCount", error);
                    return;
                } finally {
                    repo.close();
                }
                DataThread.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!isAdded() || dialog == null || !dialog.isShowing()) {
                            return;
                        }
                        ConfirmDialog.setSummaryValue(dialog, 1, Ui.number(count));
                    }
                });
            }
        });
    }

    @Override
    public void onDestroyView() {
        // Los diálogos de confirmación y de clave API se cierran con la vista.
        if (visibleDialog != null) {
            visibleDialog.dismiss();
            visibleDialog = null;
        }
        content = null;
        super.onDestroyView();
    }
}

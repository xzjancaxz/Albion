package com.dsh.albiontracker.ui;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import com.dsh.albiontracker.AppLog;
import com.dsh.albiontracker.R;

/** Visor de registros: app o fallos, con copiar y borrar. */
public final class LogViewerActivity extends BaseActivity {

    public static final String EXTRA_KIND = "kind";

    private String kind = "log";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_client_shell);
        kind = getIntent() == null ? "log" : getIntent().getStringExtra(EXTRA_KIND);
        if (kind == null) {
            kind = "log";
        }
        TextView title = (TextView) findViewById(R.id.client_title);
        if (title != null) {
            title.setText("crash".equals(kind) ? getString(R.string.log_title_crash)
                    : getString(R.string.log_title_logs));
        }
        View back = findViewById(R.id.client_back);
        if (back != null) {
            back.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    finish();
                }
            });
        }
        View contentView = findViewById(R.id.client_content);
        if (contentView instanceof LinearLayout) {
            render((LinearLayout) contentView);
        }
    }

    private void render(final LinearLayout content) {
        content.removeAllViews();
        final TextView view = new TextView(this);
        view.setTextSize(11f);
        view.setTextColor(getResources().getColor(R.color.m3_on_surface_variant, null));
        view.setTypeface(android.graphics.Typeface.MONOSPACE);
        view.setTextIsSelectable(true);
        view.setText("…");
        final ScrollView scroll = new ScrollView(this);
        scroll.addView(view);
        LinearLayout card = ClientUi.card(this, content);
        card.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                // Altura en dp, no en px: antes quedaba enorme en pantallas densas.
                ClientUi.dp(this, 360)));

        // La lectura del archivo de log va fuera del hilo principal.
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                final String text = AppLog.read(kind, 400);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        view.setText(text.length() == 0 ? getString(R.string.log_empty) : text);
                    }
                });
            }
        });

        TextView copy = ClientUi.primary(this, content, getString(R.string.log_copy));
        copy.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final ClipboardManager clipboard = (ClipboardManager)
                        getSystemService(Context.CLIPBOARD_SERVICE);
                if (clipboard == null) {
                    return;
                }
                com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
                    @Override
                    public void run() {
                        final String text = AppLog.read(kind, 400);
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                clipboard.setPrimaryClip(ClipData.newPlainText("registro", text));
                                Ui.toast(LogViewerActivity.this, R.string.log_copied);
                            }
                        });
                    }
                });
            }
        });
        // Borrar es destructivo: botón con forma de tal y confirmación previa
        // (antes era un enlace rojo suelto que borraba al primer toque).
        MaterialButton clear = new MaterialButton(this);
        clear.setText(getString(R.string.log_clear));
        clear.setTextSize(13f);
        clear.setAllCaps(false);
        clear.setGravity(Gravity.CENTER);
        clear.setTextColor(getResources().getColor(R.color.m3_on_error_container, null));
        clear.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                getResources().getColor(R.color.m3_error_container, null)));
        clear.setCornerRadius(ClientUi.dp(this, 20));
        int pad = ClientUi.dp(this, 13);
        clear.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.topMargin = ClientUi.dp(this, 8);
        clear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                new MaterialAlertDialogBuilder(LogViewerActivity.this)
                        .setTitle(R.string.log_clear_title)
                        .setMessage(R.string.log_clear_message)
                        .setPositiveButton(R.string.log_clear, new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface dialog, int which) {
                                AppLog.clear(kind);
                                render(content);
                            }
                        })
                        .setNegativeButton(R.string.cancel, null)
                        .show();
            }
        });
        content.addView(clear, clp);
        ClientUi.body(this, content, getString(R.string.log_local));
    }
}

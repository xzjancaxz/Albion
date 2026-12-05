package com.dsh.albiontracker.ui.pager;

import android.app.Activity;
import android.content.Context;
import android.content.DialogInterface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.dsh.albiontracker.AppLog;
import com.dsh.albiontracker.R;
import com.dsh.albiontracker.data.Operation;
import com.dsh.albiontracker.data.Operations;
import com.dsh.albiontracker.data.Repository;
import com.dsh.albiontracker.ui.EditOperationSheet;
import com.dsh.albiontracker.ui.Icons;
import com.dsh.albiontracker.ui.NewOrderSheet;
import com.dsh.albiontracker.ui.Ui;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Página Operaciones del pager de Inicio (9.4.0).
 *
 * <p>Es el libro del mercado: compras y ventas directas (tabla {@code trades}),
 * órdenes de compra ({@code orders}) y órdenes de venta ({@code sell_orders})
 * en una sola lista agrupada por día. La vista se construye en código, como el
 * resto de páginas de datos, y no usa un layout nuevo.</p>
 *
 * <p>La consulta y el borrado van por {@link Repository} en
 * {@link com.dsh.albiontracker.ui.DataThread}; la vista solo se toca en el hilo
 * de la interfaz y después de comprobar que el fragmento sigue vivo
 * ({@link ListRowSupport#alive}). El botón ↺ aparece únicamente en filas
 * manuales: una operación capturada es un reflejo del juego y no se deshace
 * desde aquí.</p>
 */
public final class OperationsPage extends BasePage {

    /** Resolución de descarga del icono de fila (30dp). */
    private static final int ICON_PX = 90;

    private Repository repository;
    /** Raíz de la página: los snackbars se muestran sobre ella. */
    private View pageRoot;
    private LinearLayout content;

    /** Última lista leída: los chips filtran en memoria sin volver a SQLite. */
    private final List<Operation> loaded = new ArrayList<Operation>();

    /** Filtro activo (uno de los {@code Operations.FILTER_*}). */
    private int filter = Operations.FILTER_ALL;

    /**
     * Aviso de operaciones nuevas de la captura oculto para esta vista.
     *
     * <p>Se apaga al pulsar «Revisar»; vuelve a salir al reabrir la página si
     * sigue habiendo operaciones capturadas de hoy, como en la app instalada.</p>
     */
    private boolean captureBannerDismissed;

    /** Descarta respuestas antiguas cuando se recarga o se destruye la vista. */
    private int reloadToken;

    /** Confirmación de deshacer abierta (se cierra con la vista). */
    private AlertDialog undoDialog;

    private SimpleDateFormat timeFormat;
    private SimpleDateFormat dayFormat;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        Activity activity = getActivity();
        LinearLayout root = new LinearLayout(activity);
        pageRoot = root;
        root.setOrientation(LinearLayout.VERTICAL);

        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(12);
        content.setPadding(pad, pad, pad, pad);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT));

        timeFormat = new SimpleDateFormat("HH:mm", Locale.getDefault());
        dayFormat = new SimpleDateFormat("EEE d MMM", Locale.getDefault());
        repository = new Repository(activity);
        return root;
    }

    @Override
    public void onDestroyView() {
        // Los resultados en vuelo quedan descartados antes de soltar la vista.
        reloadToken++;
        if (repository != null) {
            try {
                repository.close();
            } catch (RuntimeException error) {
                AppLog.failure("OperationsPage", "OperationsPage#onDestroyView", error);
                // La vista ya no está: no hay dónde mostrar el aviso.
            }
            repository = null;
        }
        if (undoDialog != null) {
            undoDialog.dismiss();
            undoDialog = null;
        }
        loaded.clear();
        pageRoot = null;
        content = null;
        timeFormat = null;
        dayFormat = null;
        super.onDestroyView();
    }

    @Override
    protected void onPageEnter() {
        reload();
    }

    // ------------------------------------------------------------------
    // Carga
    // ------------------------------------------------------------------

    private void reload() {
        final Repository repo = repository;
        final Activity host = getActivity();
        if (repo == null || host == null) {
            return;
        }
        final int token = reloadToken + 1;
        reloadToken = token;
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                final List<Operation> rows;
                try {
                    rows = repo.operations();
                } catch (RuntimeException error) {
                    AppLog.failure("OperationsPage", "OperationsPage#reload", error);
                    // El aviso se muestra solo si la página sigue viva.
                    ListRowSupport.toastStorage(OperationsPage.this);
                    return;
                }
                host.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!ListRowSupport.alive(OperationsPage.this)
                                || token != reloadToken) {
                            return;
                        }
                        loaded.clear();
                        if (rows != null) {
                            loaded.addAll(rows);
                        }
                        render();
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------------
    // Pintado
    // ------------------------------------------------------------------

    /** Reconstruye la página con los datos y el filtro actuales. */
    private void render() {
        final Activity activity = getActivity();
        if (content == null || activity == null) {
            return;
        }
        content.removeAllViews();

        final long now = System.currentTimeMillis();
        final long todayStart = startOfDay(now);
        final long todayEnd = nextDayStart(todayStart);
        final long yesterdayStart = previousDayStart(todayStart);
        final long[] metrics = Operations.metrics(loaded, todayStart, todayEnd);

        addHeader(activity, now);
        addCaptureBanner(activity, todayStart, todayEnd);
        addMetrics(activity, metrics);
        addFilters(activity);

        final List<Operation> shown = Operations.filter(loaded, filter);
        if (shown.isEmpty()) {
            addEmpty(activity);
            return;
        }
        long currentDay = Long.MIN_VALUE;
        for (int i = 0; i < shown.size(); i++) {
            Operation operation = shown.get(i);
            if (operation == null) {
                continue;
            }
            long day = startOfDay(operation.at);
            if (day != currentDay) {
                currentDay = day;
                addDayHeader(activity, dayLabel(day, todayStart, yesterdayStart));
            }
            addRow(activity, operation);
        }
    }

    private void addHeader(Activity activity, long now) {
        TextView header = new TextView(activity);
        header.setText(getString(R.string.ops_today_metrics,
                formatDay(now).toUpperCase(Locale.getDefault())));
        header.setTextSize(12f);
        header.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        header.setLetterSpacing(0.12f);
        header.setTextColor(getResources().getColor(R.color.text_muted, null));
        content.addView(header);
    }

    /**
     * Aviso «N operaciones nuevas de la captura de hoy» con su botón Revisar.
     *
     * <p>Solo cuenta las filas de origen captura dentro del día de hoy. Al
     * pulsar Revisar se oculta hasta la próxima entrada en la página.</p>
     */
    private void addCaptureBanner(Activity activity, long todayStart, long todayEnd) {
        if (captureBannerDismissed) {
            return;
        }
        int fresh = 0;
        for (int i = 0; i < loaded.size(); i++) {
            Operation operation = loaded.get(i);
            if (operation == null || !Operation.SOURCE_CAPTURE.equals(operation.source)) {
                continue;
            }
            if (operation.at >= todayStart && operation.at < todayEnd) {
                fresh++;
            }
        }
        if (fresh <= 0) {
            return;
        }
        LinearLayout bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundResource(R.drawable.bg_card);
        int pad = dp(12);
        bar.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(8);
        content.addView(bar, params);

        TextView text = new TextView(activity);
        text.setText(getString(R.string.ops_banner_new, Integer.valueOf(fresh)));
        text.setTextSize(13f);
        text.setTextColor(getResources().getColor(R.color.text_primary, null));
        bar.addView(text, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView review = new TextView(activity);
        review.setText(R.string.ops_banner_review);
        review.setTextSize(13f);
        review.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        review.setTextColor(getResources().getColor(R.color.purple_soft, null));
        review.setPadding(dp(10), dp(6), dp(10), dp(6));
        review.setClickable(true);
        review.setFocusable(true);
        review.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                captureBannerDismissed = true;
                render();
            }
        });
        bar.addView(review);
    }

    /** Métricas 2x2 del día: gastado, ingresos, impuestos y pérdidas. */
    private void addMetrics(Activity activity, long[] metrics) {
        LinearLayout first = new LinearLayout(activity);
        first.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams firstParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        firstParams.topMargin = dp(8);
        content.addView(first, firstParams);
        addStatBox(activity, first, R.string.ops_metric_spent,
                Ui.money(metrics[Operations.METRIC_SPENT]), R.color.text_primary, true);
        addStatBox(activity, first, R.string.ops_metric_earned,
                Ui.money(metrics[Operations.METRIC_EARNED]), R.color.text_primary, false);

        LinearLayout second = new LinearLayout(activity);
        second.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams secondParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        secondParams.topMargin = dp(6);
        content.addView(second, secondParams);
        addStatBox(activity, second, R.string.ops_metric_taxes,
                Ui.money(metrics[Operations.METRIC_TAXES]), R.color.text_primary, true);
        addStatBox(activity, second, R.string.ops_metric_losses,
                Ui.money(metrics[Operations.METRIC_LOSSES]), R.color.danger, false);
    }

    private void addStatBox(Activity activity, LinearLayout row, int labelRes,
                            String value, int colorRes, boolean first) {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.bg_stat);
        int pad = dp(12);
        box.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        if (first) {
            params.rightMargin = dp(8);
        }
        row.addView(box, params);

        TextView label = new TextView(activity);
        label.setText(getString(labelRes));
        label.setTextSize(11f);
        label.setAllCaps(true);
        label.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        label.setLetterSpacing(0.12f);
        label.setTextColor(getResources().getColor(R.color.text_muted, null));
        box.addView(label);

        TextView amount = new TextView(activity);
        amount.setText(value);
        amount.setTextSize(20f);
        amount.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        amount.setTextColor(getResources().getColor(colorRes, null));
        LinearLayout.LayoutParams amountParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        amountParams.topMargin = dp(4);
        box.addView(amount, amountParams);
    }

    /** Chips de filtro con scroll horizontal (Todo, Compras, Ventas…). */
    private void addFilters(Activity activity) {
        HorizontalScrollView scroll = new ChipsScroll(activity);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        scrollParams.topMargin = dp(10);
        scrollParams.bottomMargin = dp(4);
        content.addView(scroll, scrollParams);

        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        scroll.addView(row);

        for (int i = 0; i < Operations.FILTERS.length; i++) {
            final int value = Operations.FILTERS[i];
            boolean active = value == filter;
            TextView chip = new TextView(activity);
            // Contador calculado sobre la lista ya cargada: «Todo 12», «Compras 2»…
            chip.setText(getString(R.string.ops_filter_count, filterLabel(value),
                    Integer.valueOf(Operations.count(loaded, value))));
            chip.setTextSize(13f);
            chip.setGravity(Gravity.CENTER);
            chip.setTypeface(active
                    ? android.graphics.Typeface.DEFAULT_BOLD
                    : android.graphics.Typeface.DEFAULT);
            int hpad = dp(14);
            int vpad = dp(8);
            chip.setPadding(hpad, vpad, hpad, vpad);
            chip.setBackgroundResource(active
                    ? R.drawable.bg_chip_selected : R.drawable.bg_chip);
            chip.setTextColor(getResources().getColor(
                    active ? R.color.text_primary : R.color.text_secondary, null));
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    if (filter == value) {
                        return;
                    }
                    filter = value;
                    // Los datos ya están en memoria: se repinta sin otra consulta.
                    render();
                }
            });
            LinearLayout.LayoutParams chipParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            chipParams.rightMargin = dp(6);
            row.addView(chip, chipParams);
        }
    }

    private void addDayHeader(Activity activity, String label) {
        TextView header = new TextView(activity);
        header.setText(label);
        header.setTextSize(11f);
        header.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        header.setLetterSpacing(0.12f);
        header.setTextColor(getResources().getColor(R.color.text_muted, null));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(12);
        params.bottomMargin = dp(6);
        content.addView(header, params);
    }

    /** Una fila: hora, icono, tipo, sub-línea, importe y ↺ si es manual. */
    private void addRow(Activity activity, Operation operation) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card);
        int pad = dp(10);
        card.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cardParams.bottomMargin = dp(6);
        content.addView(card, cardParams);

        TextView time = new TextView(activity);
        time.setText(timeFormat == null ? "" : timeFormat.format(new Date(operation.at)));
        time.setTextSize(12f);
        time.setTextColor(getResources().getColor(R.color.text_muted, null));
        card.addView(time, new LinearLayout.LayoutParams(dp(44),
                LinearLayout.LayoutParams.WRAP_CONTENT));

        ImageView icon = new ImageView(activity);
        icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(30), dp(30));
        iconParams.rightMargin = dp(8);
        card.addView(icon, iconParams);
        Icons.load(icon, operation.itemId, ICON_PX, operation.quality);

        LinearLayout info = new LinearLayout(activity);
        info.setOrientation(LinearLayout.VERTICAL);
        card.addView(info, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView title = new TextView(activity);
        title.setText(kindLabel(operation.kind));
        title.setTextSize(15f);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(getResources().getColor(R.color.text_primary, null));
        info.addView(title);

        // Etiqueta de origen: lo que entró por la captura se distingue de lo
        // que se registró a mano, como en la app instalada.
        if (Operation.SOURCE_CAPTURE.equals(operation.source)) {
            TextView tag = new TextView(activity);
            tag.setText(R.string.ops_capture_tag);
            tag.setTextSize(10f);
            tag.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            tag.setTextColor(getResources().getColor(R.color.purple_soft, null));
            LinearLayout.LayoutParams tagParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            tagParams.topMargin = dp(2);
            info.addView(tag, tagParams);
        }

        TextView sub = new TextView(activity);
        sub.setText(subLine(operation));
        sub.setTextSize(12f);
        sub.setTextColor(getResources().getColor(R.color.text_secondary, null));
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        subParams.topMargin = dp(2);
        info.addView(sub, subParams);

        LinearLayout money = new LinearLayout(activity);
        money.setOrientation(LinearLayout.VERTICAL);
        money.setGravity(Gravity.END);
        LinearLayout.LayoutParams moneyParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        moneyParams.leftMargin = dp(6);
        card.addView(money, moneyParams);

        TextView amount = new TextView(activity);
        amount.setText(amountText(operation));
        amount.setTextSize(15f);
        amount.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        amount.setGravity(Gravity.END);
        amount.setTextColor(getResources().getColor(amountColor(operation.amountKind), null));
        money.addView(amount);

        TextView amountLabel = new TextView(activity);
        amountLabel.setText(getString(amountLabel(operation.amountKind)));
        amountLabel.setTextSize(11f);
        amountLabel.setGravity(Gravity.END);
        amountLabel.setTextColor(getResources().getColor(
                Operation.MONEY_LOSS.equals(operation.amountKind)
                        ? R.color.danger : R.color.text_muted, null));
        money.addView(amountLabel);

        // Lápiz discreto junto al importe, solo en las filas que la pantalla
        // de edición sabe guardar (compra/venta directa manual). Abre el
        // formulario a pantalla completa con el id y la tabla de origen.
        if (operation.canEdit()) {
            final Operation target = operation;
            TextView edit = new TextView(activity);
            edit.setText("✎");
            edit.setTextSize(16f);
            edit.setGravity(Gravity.END);
            edit.setTextColor(getResources().getColor(R.color.text_secondary, null));
            edit.setContentDescription(getString(R.string.ops_edit_desc));
            edit.setMinWidth(dp(40));
            edit.setMinHeight(dp(32));
            edit.setClickable(true);
            edit.setFocusable(true);
            edit.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    openEditor(target);
                }
            });
            LinearLayout.LayoutParams editParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            editParams.topMargin = dp(2);
            money.addView(edit, editParams);
        }

        if (operation.canUndo()) {
            TextView undo = new TextView(activity);
            undo.setText("↺");
            undo.setTextSize(18f);
            undo.setGravity(Gravity.CENTER);
            undo.setTextColor(getResources().getColor(R.color.text_secondary, null));
            undo.setContentDescription(getString(R.string.ops_undo_desc));
            undo.setMinWidth(dp(40));
            undo.setMinHeight(dp(40));
            undo.setClickable(true);
            undo.setFocusable(true);
            undo.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    confirmUndo(operation);
                }
            });
            LinearLayout.LayoutParams undoParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            undoParams.leftMargin = dp(4);
            card.addView(undo, undoParams);
        }
    }

    /** Abre la hoja de edición con el id y la tabla de la fila. */
    private void openEditor(Operation operation) {
        Activity activity = getActivity();
        if (activity == null || operation == null || !operation.canEdit()) {
            return;
        }
        EditOperationSheet.show(activity, operation.refType, operation.id, pageRoot,
                new Runnable() {
                    @Override
                    public void run() {
                        reload();
                    }
                });
    }

    private void addEmpty(Activity activity) {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = dp(24);
        box.setPadding(pad, pad, pad, pad);
        box.setBackgroundResource(R.drawable.bg_card);
        LinearLayout.LayoutParams boxParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        boxParams.topMargin = dp(10);
        content.addView(box, boxParams);

        TextView title = new TextView(activity);
        title.setText(getString(R.string.ops_empty));
        title.setTextSize(15f);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        title.setTextColor(getResources().getColor(R.color.text_primary, null));
        box.addView(title);

        TextView hint = new TextView(activity);
        hint.setText(getString(R.string.ops_empty_hint));
        hint.setTextSize(13f);
        hint.setGravity(Gravity.CENTER);
        hint.setTextColor(getResources().getColor(R.color.text_muted, null));
        LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        hintParams.topMargin = dp(6);
        box.addView(hint, hintParams);

        // Acción del estado vacío: abre el alta de orden en vez de dejar la
        // pantalla sin salida.
        Button action = new Button(activity);
        action.setText(R.string.ops_empty_action);
        action.setTextSize(13f);
        action.setAllCaps(false);
        action.setBackgroundResource(R.drawable.btn_primary);
        action.setTextColor(getResources().getColor(R.color.m3_on_primary, null));
        action.setPadding(dp(18), dp(8), dp(18), dp(8));
        action.setMinHeight(dp(44));
        action.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                final Activity host = getActivity();
                if (host != null) {
                    NewOrderSheet.show(host, pageRoot, new Runnable() {
                        @Override
                        public void run() {
                            reload();
                        }
                    });
                }
            }
        });
        LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        actionParams.topMargin = dp(14);
        box.addView(action, actionParams);
    }

    // ------------------------------------------------------------------
    // Deshacer (solo filas manuales)
    // ------------------------------------------------------------------

    private void confirmUndo(final Operation operation) {
        final Activity activity = getActivity();
        if (activity == null || operation == null) {
            return;
        }
        undoDialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.ops_undo_title)
                .setMessage(R.string.ops_undo_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.ops_undo_desc,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                deleteOperation(operation);
                            }
                        })
                .show();
    }

    private void deleteOperation(final Operation operation) {
        final Repository repo = repository;
        final Activity host = getActivity();
        if (repo == null || host == null || operation == null) {
            return;
        }
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                boolean success;
                try {
                    success = repo.deleteManualOperation(operation.refType, operation.id);
                } catch (RuntimeException error) {
                    AppLog.failure("OperationsPage", "OperationsPage#deleteOperation", error);
                    success = false;
                }
                final boolean deleted = success;
                host.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!ListRowSupport.alive(OperationsPage.this)) {
                            return;
                        }
                        final Activity current = getActivity();
                        if (current == null) {
                            return;
                        }
                        if (deleted) {
                            Ui.snackbar(pageRoot, R.string.ops_undo_done, 0, null);
                            reload();
                        } else {
                            Ui.toast(current, R.string.err_storage);
                        }
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------------
    // Textos y fechas
    // ------------------------------------------------------------------

    private String kindLabel(String kind) {
        if (Operation.KIND_PURCHASE.equals(kind)) {
            return getString(R.string.ops_kind_purchase);
        }
        if (Operation.KIND_SALE.equals(kind)) {
            return getString(R.string.ops_kind_sale);
        }
        if (Operation.KIND_BUY_ORDER.equals(kind)) {
            return getString(R.string.ops_kind_buy_order);
        }
        return getString(R.string.ops_kind_sell_order);
    }

    private String filterLabel(int filter) {
        switch (filter) {
            case Operations.FILTER_PURCHASES:
                return getString(R.string.ops_filter_purchases);
            case Operations.FILTER_SALES:
                return getString(R.string.ops_filter_sales);
            case Operations.FILTER_BUY_ORDERS:
                return getString(R.string.ops_filter_buy_orders);
            case Operations.FILTER_SELL_ORDERS:
                return getString(R.string.ops_filter_sell_orders);
            default:
                return getString(R.string.ops_filter_all);
        }
    }

    private String subLine(Operation operation) {
        String name = ListRowSupport.safe(operation.itemName);
        String market = ListRowSupport.safe(operation.market);
        if (Operation.KIND_PURCHASE.equals(operation.kind)) {
            return getString(R.string.ops_sub_purchase_plain, operation.quantity, name,
                    operation.quality, market, Ui.money(operation.unitPrice));
        }
        if (Operation.KIND_SALE.equals(operation.kind)) {
            return getString(R.string.ops_sub_sale, operation.quantity, name,
                    operation.quality, market, Ui.money(operation.unitPrice),
                    Ui.money(operation.tax));
        }
        if (Operation.KIND_BUY_ORDER.equals(operation.kind)) {
            return getString(R.string.ops_sub_order, operation.quantity, name,
                    operation.quality, market, operation.filled, operation.target,
                    Ui.money(operation.tax), Ui.money(operation.lost));
        }
        return getString(R.string.ops_sub_sell_order, operation.quantity, name,
                operation.quality, market, operation.filled, operation.target);
    }

    private static String amountText(Operation operation) {
        if (Operation.MONEY_EARNED.equals(operation.amountKind)) {
            return Ui.signed(operation.amount);
        }
        return Ui.money(operation.amount);
    }

    private static int amountLabel(String kind) {
        if (Operation.MONEY_EARNED.equals(kind)) {
            return R.string.ops_money_earned;
        }
        if (Operation.MONEY_LOSS.equals(kind)) {
            return R.string.ops_money_loss;
        }
        if (Operation.MONEY_LISTED.equals(kind)) {
            return R.string.ops_money_listed;
        }
        return R.string.ops_money_spent;
    }

    private static int amountColor(String kind) {
        if (Operation.MONEY_EARNED.equals(kind)) {
            // El importe de una venta se pinta en blanco; solo la pérdida va
            // en rojo, como la app instalada.
            return R.color.text_primary;
        }
        if (Operation.MONEY_LOSS.equals(kind)) {
            return R.color.danger;
        }
        return R.color.text_primary;
    }

    /** Etiqueta del grupo: Hoy, Ayer o la fecha corta. */
    private String dayLabel(long day, long todayStart, long yesterdayStart) {
        if (day == todayStart) {
            return getString(R.string.ops_day_today).toUpperCase(Locale.getDefault());
        }
        if (day == yesterdayStart) {
            return getString(R.string.ops_day_yesterday).toUpperCase(Locale.getDefault());
        }
        return formatDay(day).toUpperCase(Locale.getDefault());
    }

    private String formatDay(long millis) {
        return dayFormat == null ? "" : dayFormat.format(new Date(millis));
    }

    private static long startOfDay(long millis) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(millis);
        calendar.set(Calendar.HOUR_OF_DAY, 0);
        calendar.set(Calendar.MINUTE, 0);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        return calendar.getTimeInMillis();
    }

    private static long nextDayStart(long dayStart) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(dayStart);
        calendar.add(Calendar.DAY_OF_YEAR, 1);
        return calendar.getTimeInMillis();
    }

    private static long previousDayStart(long dayStart) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(dayStart);
        calendar.add(Calendar.DAY_OF_YEAR, -1);
        return calendar.getTimeInMillis();
    }

    private int dp(int value) {
        Activity activity = getActivity();
        if (activity == null) {
            return value;
        }
        return (int) (activity.getResources().getDisplayMetrics().density * value);
    }

    /**
     * Fila de filtros desplazable sin que el paginador de secciones se quede el
     * gesto horizontal: al empezar el toque se le pide al padre que no
     * intercepte, de modo que deslizar mueve los chips y no cambia de página.
     */
    private static final class ChipsScroll extends HorizontalScrollView {

        ChipsScroll(Context context) {
            super(context);
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                getParent().requestDisallowInterceptTouchEvent(true);
            } else if (action == MotionEvent.ACTION_UP
                    || action == MotionEvent.ACTION_CANCEL) {
                getParent().requestDisallowInterceptTouchEvent(false);
            }
            return super.onInterceptTouchEvent(event);
        }
    }
}

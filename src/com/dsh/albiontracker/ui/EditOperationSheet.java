package com.dsh.albiontracker.ui;

import android.content.DialogInterface;
import android.graphics.Typeface;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.data.ManualOperationEdit;
import com.dsh.albiontracker.data.Operation;
import com.dsh.albiontracker.data.Repository;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;

import java.lang.ref.WeakReference;

/**
 * Hoja inferior «Editar operación».
 *
 * <p>Sustituye a la antigua pantalla completa: se abre desde Operaciones con
 * el id y la tabla de la fila. Solo acepta compras directas manuales
 * ({@code trades}) y ventas directas manuales ({@code sales}); la comprobación
 * la hace {@link Operation#canEdit()} al cargar y el repositorio al guardar.
 * El objeto y la calidad se muestran en solo lectura; el mercado, la cantidad,
 * el precio y (en compras) la ciudad de almacenamiento se editan aquí.</p>
 *
 * <p>Guardar llama al repositorio en {@link DataThread} y solo cierra cuando
 * la transacción termina bien. Los errores —stock insuficiente porque la
 * compra ya se vendió, cantidades o precios inválidos— se muestran en un
 * snackbar rojo y la hoja sigue abierta para corregir.</p>
 */
public final class EditOperationSheet {

    private final BaseActivity host;
    private final String refType;
    private final long id;
    private final View anchor;
    private final Runnable onSaved;

    private Repository repository;
    private BottomSheetDialog dialog;

    /** Hoja viva y su pantalla, para cerrarla si la pantalla se destruye. */
    private static WeakReference<BaseActivity> liveOwner;
    private static WeakReference<BottomSheetDialog> liveDialog;
    private Operation operation;
    private boolean purchase;
    private boolean saving;
    /** Evita que dos respuestas de guardado cierren o avisen dos veces. */
    private int saveToken;

    private View screenRoot;
    private LinearLayout body;
    private TextView saveTop;
    private Button saveBottom;
    private Button cancelBottom;

    private String[] markets = new String[0];
    private String[] storageCities = new String[0];
    private int marketIndex;
    private int storageIndex;

    private TextView marketField;
    private TextView storageField;
    private EditText quantityInput;
    private EditText priceInput;
    private TextView totalView;
    private TextView warehouseView;

    private EditOperationSheet(BaseActivity host, String refType, long id,
                               View anchor, Runnable onSaved) {
        this.host = host;
        this.refType = refType;
        this.id = id;
        this.anchor = anchor;
        this.onSaved = onSaved;
    }

    /**
     * Abre la hoja de edición.
     *
     * @param activity pantalla anfitriona (tiene que ser {@link BaseActivity})
     * @param refType  tabla de origen de la fila
     * @param id       id de la fila
     * @param anchor   vista sobre la que confirmar el éxito
     * @param onSaved  aviso opcional para recargar la lista de origen
     */
    public static void show(android.app.Activity activity, String refType, long id,
                            View anchor, Runnable onSaved) {
        if (!(activity instanceof BaseActivity)) {
            return;
        }
        final BaseActivity host = (BaseActivity) activity;
        if (host.isFinishing() || host.isDestroyed()
                || refType == null || refType.length() == 0 || id <= 0L) {
            return;
        }
        BottomSheetDialog existing = liveDialog == null ? null : liveDialog.get();
        if (existing != null && existing.isShowing()
                && liveOwner != null && liveOwner.get() == host) {
            return;
        }
        new EditOperationSheet(host, refType, id, anchor, onSaved).open();
    }

    private void open() {
        screenRoot = buildSheet();
        repository = new Repository(host);
        dialog = new BottomSheetDialog(host);
        liveOwner = new WeakReference<BaseActivity>(host);
        liveDialog = new WeakReference<BottomSheetDialog>(dialog);
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface dismissed) {
                Dropdown.dismissFor(host);
                saveToken++;
                closeRepository();
                if (liveDialog != null && liveDialog.get() == dialog) {
                    liveOwner = null;
                    liveDialog = null;
                }
                dialog = null;
                screenRoot = null;
            }
        });
        dialog.setContentView(screenRoot);
        resizeForKeyboard(dialog);
        dialog.show();
        BottomSheetBehavior<?> behavior = dialog.getBehavior();
        behavior.setFitToContents(true);
        behavior.setSkipCollapsed(true);
        behavior.setMaxHeight(maxSheetHeight());
        behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
        loadOperation();
    }

    /** Altura máxima de la hoja: la pantalla menos el margen superior. */
    private int maxSheetHeight() {
        int screen = host.getResources().getDisplayMetrics().heightPixels;
        int margin = dp(32);
        return screen > margin ? screen - margin : screen;
    }

    /** Cierra la hoja si sigue abierta en esa pantalla (al destruirla). */
    public static void dismissFor(BaseActivity activity) {
        if (activity == null || liveOwner == null || liveOwner.get() != activity) {
            return;
        }
        BottomSheetDialog current = liveDialog == null ? null : liveDialog.get();
        liveOwner = null;
        liveDialog = null;
        if (current != null && current.isShowing()) {
            current.dismiss();
        }
    }

    private void closeRepository() {
        if (repository != null) {
            repository.close();
            repository = null;
        }
    }

    // ------------------------------------------------------------------
    // Estructura de la hoja
    // ------------------------------------------------------------------

    private View buildSheet() {
        LinearLayout root = new LinearLayout(host);
        root.setOrientation(LinearLayout.VERTICAL);

        View handle = new View(host);
        handle.setBackgroundResource(R.drawable.bg_handle);
        LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(
                dp(34), dp(4));
        handleParams.gravity = Gravity.CENTER_HORIZONTAL;
        handleParams.topMargin = dp(8);
        root.addView(handle, handleParams);

        LinearLayout top = new LinearLayout(host);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(6), dp(6), dp(10), dp(6));
        root.addView(top, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView close = new TextView(host);
        close.setText("✕");
        close.setTextSize(20f);
        close.setGravity(Gravity.CENTER);
        close.setTextColor(host.getColor(R.color.text_secondary));
        close.setContentDescription(host.getString(R.string.edit_op_close));
        close.setMinWidth(dp(48));
        close.setMinHeight(dp(48));
        close.setClickable(true);
        close.setFocusable(true);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                closeSheet();
            }
        });
        top.addView(close);

        TextView title = new TextView(host);
        title.setText(R.string.edit_op_title);
        title.setTextSize(20f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(host.getColor(R.color.text_primary));
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        titleParams.leftMargin = dp(6);
        top.addView(title, titleParams);

        saveTop = new TextView(host);
        saveTop.setText(R.string.edit_op_save);
        saveTop.setTextSize(14f);
        saveTop.setTypeface(Typeface.DEFAULT_BOLD);
        saveTop.setTextColor(host.getColor(R.color.m3_primary));
        saveTop.setGravity(Gravity.CENTER);
        saveTop.setPadding(dp(14), dp(10), dp(14), dp(10));
        saveTop.setMinWidth(dp(48));
        saveTop.setMinHeight(dp(48));
        saveTop.setClickable(true);
        saveTop.setFocusable(true);
        saveTop.setEnabled(false);
        saveTop.setAlpha(0.4f);
        saveTop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                save();
            }
        });
        top.addView(saveTop);

        ScrollView scroll = new ScrollView(host);
        scroll.setFillViewport(false);
        scroll.setBackgroundColor(host.getColor(R.color.m3_surface));
        body = new LinearLayout(host);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(16), dp(16), dp(16));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout footer = new LinearLayout(host);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setPadding(dp(12), dp(10), dp(12), dp(16));
        footer.setBackgroundColor(host.getColor(R.color.m3_surface_container_low));
        root.addView(footer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        cancelBottom = new Button(host);
        cancelBottom.setText(R.string.cancel);
        cancelBottom.setAllCaps(false);
        cancelBottom.setTextSize(14f);
        cancelBottom.setBackgroundResource(R.drawable.btn_secondary);
        cancelBottom.setTextColor(host.getColor(R.color.m3_on_secondary_container));
        cancelBottom.setMinHeight(dp(48));
        cancelBottom.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                closeSheet();
            }
        });
        LinearLayout.LayoutParams cancelParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        cancelParams.rightMargin = dp(8);
        footer.addView(cancelBottom, cancelParams);

        saveBottom = new Button(host);
        saveBottom.setText(R.string.edit_op_save_changes);
        saveBottom.setAllCaps(false);
        saveBottom.setTextSize(14f);
        saveBottom.setBackgroundResource(R.drawable.btn_primary);
        saveBottom.setTextColor(host.getColor(R.color.m3_on_primary));
        saveBottom.setMinHeight(dp(48));
        saveBottom.setEnabled(false);
        saveBottom.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                save();
            }
        });
        footer.addView(saveBottom, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        // La hoja se ajusta al contenido: ni pantalla completa ni hueco vacío
        // bajo el pie. Con el teclado abierto, el ScrollView del cuerpo se
        // recorta a la altura máxima y desplaza el formulario.
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        showLoading();
        return root;
    }

    private void closeSheet() {
        if (dialog != null) {
            dialog.dismiss();
        }
    }

    private void showLoading() {
        if (body == null) {
            return;
        }
        body.removeAllViews();
        ProgressBar progress = new ProgressBar(host);
        progress.setIndeterminate(true);
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        progressParams.gravity = Gravity.CENTER_HORIZONTAL;
        progressParams.topMargin = dp(48);
        body.addView(progress, progressParams);

        TextView label = new TextView(host);
        label.setText(R.string.edit_op_loading);
        label.setTextSize(13f);
        label.setGravity(Gravity.CENTER);
        label.setTextColor(host.getColor(R.color.text_muted));
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        labelParams.topMargin = dp(12);
        body.addView(label, labelParams);
    }

    // ------------------------------------------------------------------
    // Carga de la fila
    // ------------------------------------------------------------------

    private void loadOperation() {
        final Repository repo = repository;
        if (repo == null) {
            closeSheet();
            return;
        }
        DataThread.run(new Runnable() {
            @Override
            public void run() {
                final Operation loaded;
                try {
                    loaded = repo.operationForEdit(refType, id);
                } catch (RuntimeException error) {
                    host.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (dialog == null || host.isFinishing()
                                    || host.isDestroyed()) {
                                return;
                            }
                            Ui.toast(host, R.string.err_storage);
                            closeSheet();
                        }
                    });
                    return;
                }
                host.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (dialog == null || host.isFinishing()
                                || host.isDestroyed()) {
                            return;
                        }
                        if (loaded == null || !loaded.canEdit()) {
                            Ui.toast(host, R.string.edit_op_not_editable);
                            closeSheet();
                            return;
                        }
                        operation = loaded;
                        populate();
                    }
                });
            }
        });
    }

    private void populate() {
        if (body == null || operation == null) {
            return;
        }
        purchase = Operation.KIND_PURCHASE.equals(operation.kind);
        markets = ensureOption(host.getResources().getStringArray(R.array.markets),
                operation.market);
        marketIndex = indexOf(markets, operation.market);
        storageCities = ensureOption(host.getResources().getStringArray(R.array.markets),
                operation.market);
        storageIndex = indexOf(storageCities, operation.market);

        body.removeAllViews();
        addItemCard();
        addMarketField();
        addQuantityField();
        addPriceField();
        if (purchase) {
            addStorageField();
        }
        addSummary();
        setSaving(false);
        updateSummary();
    }

    private void addItemCard() {
        LinearLayout card = new LinearLayout(host);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card);
        int pad = dp(12);
        card.setPadding(pad, pad, pad, pad);
        body.addView(card, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        ImageView icon = new ImageView(host);
        icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(
                dp(44), dp(44));
        iconParams.rightMargin = dp(10);
        card.addView(icon, iconParams);
        Icons.load(icon, operation.itemId, 110, operation.quality);

        LinearLayout text = new LinearLayout(host);
        text.setOrientation(LinearLayout.VERTICAL);
        card.addView(text, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView name = new TextView(host);
        name.setText(operation.itemName);
        name.setTextSize(15f);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setTextColor(host.getColor(R.color.text_primary));
        text.addView(name);

        TextView meta = new TextView(host);
        meta.setText(host.getString(R.string.edit_op_item_meta, operation.quality,
                host.getString(purchase ? R.string.ops_kind_purchase
                        : R.string.ops_kind_sale)));
        meta.setTextSize(12f);
        meta.setTextColor(host.getColor(R.color.text_secondary));
        LinearLayout.LayoutParams metaParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        metaParams.topMargin = dp(2);
        text.addView(meta, metaParams);
    }

    private void addMarketField() {
        addFieldLabel(R.string.edit_op_market);
        marketField = addFieldValue(fieldText(markets[marketIndex]));
        marketField.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                showChoice(view, markets, marketIndex, true);
            }
        });
    }

    private void addQuantityField() {
        addFieldLabel(R.string.edit_op_quantity);
        quantityInput = addNumberField(String.valueOf(operation.quantity));
        TradeFormSupport.watch(quantityInput, new Runnable() {
            @Override
            public void run() {
                updateSummary();
            }
        });
    }

    private void addPriceField() {
        addFieldLabel(R.string.edit_op_price);
        priceInput = addNumberField(String.valueOf(operation.unitPrice));
        TradeFormSupport.watch(priceInput, new Runnable() {
            @Override
            public void run() {
                updateSummary();
            }
        });
    }

    private void addStorageField() {
        addFieldLabel(R.string.edit_op_storage);
        storageField = addFieldValue(fieldText(storageCities[storageIndex]));
        storageField.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                showChoice(view, storageCities, storageIndex, false);
            }
        });
    }

    private void addSummary() {
        LinearLayout summary = new LinearLayout(host);
        summary.setOrientation(LinearLayout.VERTICAL);
        summary.setBackgroundResource(R.drawable.bg_summary);
        int pad = dp(12);
        summary.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams summaryParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        summaryParams.topMargin = dp(14);
        body.addView(summary, summaryParams);

        LinearLayout totalRow = addSummaryRow(summary, R.string.edit_op_total);
        totalView = (TextView) totalRow.getChildAt(1);

        if (purchase) {
            LinearLayout warehouseRow = addSummaryRow(summary,
                    R.string.edit_op_warehouse);
            warehouseView = (TextView) warehouseRow.getChildAt(1);
        }
    }

    /** Menú anclado de mercado/ciudad, con el índice activo. */
    private void showChoice(View anchorView, final String[] options,
                            int selected, final boolean marketChoice) {
        if (options.length == 0) {
            return;
        }
        Dropdown.attachAndOpen(anchorView, options, selected,
                new Dropdown.OnPick() {
                    @Override
                    public void pick(int index) {
                        if (index < 0 || index >= options.length) {
                            return;
                        }
                        if (marketChoice) {
                            marketIndex = index;
                            if (marketField != null) {
                                marketField.setText(fieldText(options[index]));
                            }
                        } else {
                            storageIndex = index;
                            if (storageField != null) {
                                storageField.setText(fieldText(options[index]));
                            }
                        }
                    }
                });
    }

    // ------------------------------------------------------------------
    // Guardar
    // ------------------------------------------------------------------

    private void save() {
        if (saving || operation == null || repository == null) {
            return;
        }
        final long quantity = TradeFormSupport.parseAmount(quantityInput);
        if (quantity < 1L || quantity > Integer.MAX_VALUE
                || !ManualOperationEdit.validQuantity((int) quantity)) {
            showError(host.getString(R.string.edit_op_err_quantity));
            return;
        }
        final long price = TradeFormSupport.parseAmount(priceInput);
        if (!ManualOperationEdit.validPrice(price)) {
            showError(host.getString(R.string.edit_op_err_price));
            return;
        }
        final String market = optionAt(markets, marketIndex);
        if (market == null) {
            showError(host.getString(R.string.edit_op_err_market));
            return;
        }
        final String storage = purchase ? optionAt(storageCities, storageIndex) : null;
        if (purchase && storage == null) {
            showError(host.getString(R.string.edit_op_err_market));
            return;
        }

        final Repository repo = repository;
        final Operation target = operation;
        final int units = (int) quantity;
        final int token = ++saveToken;
        setSaving(true);
        DataThread.run(new Runnable() {
            @Override
            public void run() {
                String failure = null;
                boolean ok = false;
                try {
                    if (purchase) {
                        repo.updateManualPurchase(target.id, market, target.quality,
                                price, units, storage);
                    } else {
                        repo.updateManualSale(target.id, market, target.quality,
                                price, units);
                    }
                    ok = true;
                } catch (RuntimeException error) {
                    failure = error.getMessage();
                }
                final boolean success = ok;
                final String message = failure;
                host.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (dialog == null || host.isFinishing()
                                || host.isDestroyed() || token != saveToken) {
                            return;
                        }
                        if (success) {
                            finishWithSnackbar();
                        } else {
                            setSaving(false);
                            String detail = message;
                            if (detail == null || detail.length() == 0) {
                                detail = host.getString(R.string.err_storage);
                            } else if (ManualOperationEdit.INSUFFICIENT_STOCK.equals(detail)) {
                                detail = host.getString(R.string.edit_op_err_stock);
                            }
                            showError(detail);
                        }
                    }
                });
            }
        });
    }

    private void finishWithSnackbar() {
        View target = anchor;
        if (target == null) {
            target = host.findViewById(android.R.id.content);
        }
        closeSheet();
        if (target != null && target.isAttachedToWindow()
                && !host.isFinishing() && !host.isDestroyed()) {
            Ui.snackbar(target, R.string.ops_edit_ok, 0, null);
        } else {
            Ui.toast(host, R.string.ops_edit_ok);
        }
        if (onSaved != null) {
            onSaved.run();
        }
    }

    private void setSaving(boolean busy) {
        saving = busy;
        if (saveTop != null) {
            saveTop.setEnabled(!busy);
            saveTop.setAlpha(busy ? 0.4f : 1f);
        }
        if (saveBottom != null) {
            saveBottom.setEnabled(!busy);
        }
        if (cancelBottom != null) {
            cancelBottom.setEnabled(!busy);
        }
        if (quantityInput != null) {
            quantityInput.setEnabled(!busy);
        }
        if (priceInput != null) {
            priceInput.setEnabled(!busy);
        }
        if (marketField != null) {
            marketField.setEnabled(!busy);
        }
        if (storageField != null) {
            storageField.setEnabled(!busy);
        }
    }

    private void showError(CharSequence message) {
        if (screenRoot == null) {
            Ui.toast(host, message.toString());
            return;
        }
        Ui.errorSnackbar(screenRoot, message);
    }

    // ------------------------------------------------------------------
    // Resumen en vivo
    // ------------------------------------------------------------------

    private void updateSummary() {
        if (totalView == null) {
            return;
        }
        long price = TradeFormSupport.parseAmount(priceInput);
        if (price < 0L) {
            price = 0L;
        }
        long quantity = TradeFormSupport.parseAmount(quantityInput);
        if (quantity < 0L) {
            quantity = 0L;
        }
        int units = quantity > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) quantity;
        totalView.setText(Ui.money(ManualOperationEdit.total(price, units)));
        if (warehouseView != null) {
            warehouseView.setText(host.getString(R.string.qty_units, units));
        }
    }

    // ------------------------------------------------------------------
    // Piezas de vista
    // ------------------------------------------------------------------

    private void addFieldLabel(int textRes) {
        TextView label = new TextView(host);
        label.setText(textRes);
        label.setAllCaps(true);
        label.setTextSize(11f);
        label.setLetterSpacing(0.08f);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setTextColor(host.getColor(R.color.text_muted));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(12);
        params.bottomMargin = dp(6);
        body.addView(label, params);
    }

    private TextView addFieldValue(String value) {
        TextView field = new TextView(host);
        field.setText(value);
        field.setTextSize(16f);
        field.setTextColor(host.getColor(R.color.text_primary));
        field.setBackgroundResource(R.drawable.bg_input);
        field.setMinHeight(dp(50));
        field.setGravity(Gravity.CENTER_VERTICAL);
        field.setPadding(dp(12), 0, dp(12), 0);
        field.setClickable(true);
        field.setFocusable(true);
        body.addView(field, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        return field;
    }

    private EditText addNumberField(String value) {
        EditText field = new EditText(host);
        field.setText(value);
        field.setTextSize(16f);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.setTextColor(host.getColor(R.color.text_primary));
        field.setHintTextColor(host.getColor(R.color.text_muted));
        field.setBackgroundResource(R.drawable.bg_input);
        field.setMinHeight(dp(50));
        field.setPadding(dp(12), 0, dp(12), 0);
        body.addView(field, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        return field;
    }

    private LinearLayout addSummaryRow(LinearLayout summary, int labelRes) {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(3), 0, dp(3));

        TextView label = new TextView(host);
        label.setText(labelRes);
        label.setTextSize(13f);
        label.setTextColor(host.getColor(R.color.text_secondary));
        row.addView(label, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView value = new TextView(host);
        value.setTextSize(13f);
        value.setTypeface(Typeface.DEFAULT_BOLD);
        value.setTextColor(host.getColor(R.color.text_primary));
        value.setGravity(Gravity.END);
        row.addView(value);

        summary.addView(row, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        return row;
    }

    private String fieldText(String value) {
        return (value == null ? "" : value) + "  ▾";
    }

    private static String optionAt(String[] options, int index) {
        if (options == null || options.length == 0) {
            return null;
        }
        int position = index < 0 ? 0 : index;
        if (position >= options.length) {
            position = options.length - 1;
        }
        String value = options[position];
        return value == null || value.length() == 0 ? null : value;
    }

    private static int indexOf(String[] options, String value) {
        if (options == null || value == null) {
            return 0;
        }
        for (int i = 0; i < options.length; i++) {
            if (value.equals(options[i])) {
                return i;
            }
        }
        return 0;
    }

    private static String[] ensureOption(String[] options, String value) {
        if (value == null || value.length() == 0) {
            return options == null ? new String[0] : options;
        }
        int length = options == null ? 0 : options.length;
        for (int i = 0; i < length; i++) {
            if (value.equals(options[i])) {
                return options;
            }
        }
        String[] grown = new String[length + 1];
        if (length > 0) {
            System.arraycopy(options, 0, grown, 0, length);
        }
        grown[length] = value;
        return grown;
    }

    private int dp(int value) {
        return (int) (host.getResources().getDisplayMetrics().density * value);
    }

    /**
     * La ventana del diálogo no hereda el adjustResize de la Activity: se fija
     * aquí para que el formulario se desplace con el teclado abierto.
     */
    @SuppressWarnings("deprecation")
    private static void resizeForKeyboard(BottomSheetDialog dialog) {
        if (dialog != null && dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
    }
}

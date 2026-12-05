package com.dsh.albiontracker.ui;

import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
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

/**
 * Edición de una operación manual a pantalla completa (fase D, maqueta F1).
 *
 * <p>Se abre desde Operaciones con el id y la tabla de la fila. Solo acepta
 * compras directas manuales ({@code trades}) y ventas directas manuales
 * ({@code sales}); la comprobación la hace {@link Operation#canEdit()} al
 * cargar y el repositorio al guardar. El objeto y la calidad se muestran en
 * solo lectura; el mercado, la cantidad, el precio y (en compras) la ciudad de
 * almacenamiento se editan aquí.</p>
 *
 * <p>Guardar llama al repositorio en {@link DataThread} y solo cierra cuando
 * la transacción termina bien. Los errores —stock insuficiente porque la
 * compra ya se vendió, cantidades o precios inválidos— se muestran en un
 * snackbar rojo y la pantalla sigue abierta para corregir.</p>
 */
public final class EditOperationActivity extends BaseActivity {

    /** Tabla lógica de origen: {@link Operation#TABLE_TRADE} o {@link Operation#TABLE_SALE}. */
    public static final String EXTRA_REF_TYPE = "edit.ref_type";
    /** Id de la fila que se edita. */
    public static final String EXTRA_ID = "edit.id";

    private static final String STATE_MARKET = "edit.market";
    private static final String STATE_STORAGE = "edit.storage";
    private static final String STATE_QUANTITY = "edit.quantity";
    private static final String STATE_PRICE = "edit.price";

    /** Resolución de descarga del icono de la tarjeta (44dp). */
    private static final int ICON_PX = 110;

    private Repository repository;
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

    private String savedQuantity;
    private String savedPrice;
    private int savedMarketIndex = -1;
    private int savedStorageIndex = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final Intent intent = getIntent();
        final String refType = intent == null ? null : intent.getStringExtra(EXTRA_REF_TYPE);
        final long id = intent == null ? 0L : intent.getLongExtra(EXTRA_ID, 0L);
        if (refType == null || refType.length() == 0 || id <= 0L) {
            finish();
            return;
        }
        if (savedInstanceState != null) {
            savedQuantity = savedInstanceState.getString(STATE_QUANTITY);
            savedPrice = savedInstanceState.getString(STATE_PRICE);
            savedMarketIndex = savedInstanceState.getInt(STATE_MARKET, -1);
            savedStorageIndex = savedInstanceState.getInt(STATE_STORAGE, -1);
        }

        screenRoot = buildShell();
        setContentView(screenRoot);
        repository = new Repository(this);
        loadOperation(refType, id);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_MARKET, marketIndex);
        outState.putInt(STATE_STORAGE, storageIndex);
        if (quantityInput != null) {
            outState.putString(STATE_QUANTITY, quantityInput.getText().toString());
        }
        if (priceInput != null) {
            outState.putString(STATE_PRICE, priceInput.getText().toString());
        }
    }

    @Override
    protected void onDestroy() {
        saveToken++;
        screenRoot = null;
        if (repository != null) {
            repository.close();
            repository = null;
        }
        super.onDestroy();
    }

    // ------------------------------------------------------------------
    // Estructura de la pantalla
    // ------------------------------------------------------------------

    private View buildShell() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        // El fondo de la raíz pinta también la franja de las barras del
        // sistema; el scroll lleva la superficie normal.
        root.setBackgroundColor(getColor(R.color.m3_surface_container_low));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(6), dp(6), dp(10), dp(6));
        top.setBackgroundColor(getColor(R.color.m3_surface_container_low));
        root.addView(top, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView close = new TextView(this);
        close.setText("✕");
        close.setTextSize(20f);
        close.setGravity(Gravity.CENTER);
        close.setTextColor(getColor(R.color.text_secondary));
        close.setContentDescription(getString(R.string.edit_op_close));
        close.setMinWidth(dp(48));
        close.setMinHeight(dp(48));
        close.setClickable(true);
        close.setFocusable(true);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                finish();
            }
        });
        top.addView(close);

        TextView title = new TextView(this);
        title.setText(R.string.edit_op_title);
        title.setTextSize(16f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(getColor(R.color.text_primary));
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        titleParams.leftMargin = dp(6);
        top.addView(title, titleParams);

        saveTop = new TextView(this);
        saveTop.setText(R.string.edit_op_save);
        saveTop.setTextSize(14f);
        saveTop.setTypeface(Typeface.DEFAULT_BOLD);
        saveTop.setTextColor(getColor(R.color.m3_primary));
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

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(getColor(R.color.m3_surface));
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(16), dp(16), dp(16));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setPadding(dp(12), dp(10), dp(12), dp(10));
        footer.setBackgroundColor(getColor(R.color.m3_surface_container_low));
        root.addView(footer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        cancelBottom = new Button(this);
        cancelBottom.setText(R.string.cancel);
        cancelBottom.setAllCaps(false);
        cancelBottom.setTextSize(14f);
        cancelBottom.setBackgroundResource(R.drawable.btn_secondary);
        cancelBottom.setTextColor(getColor(R.color.m3_on_secondary_container));
        cancelBottom.setMinHeight(dp(48));
        cancelBottom.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                finish();
            }
        });
        LinearLayout.LayoutParams cancelParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        cancelParams.rightMargin = dp(8);
        footer.addView(cancelBottom, cancelParams);

        saveBottom = new Button(this);
        saveBottom.setText(R.string.edit_op_save_changes);
        saveBottom.setAllCaps(false);
        saveBottom.setTextSize(14f);
        saveBottom.setBackgroundResource(R.drawable.btn_primary);
        saveBottom.setTextColor(getColor(R.color.m3_on_primary));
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

        showLoading();
        return root;
    }

    private void showLoading() {
        if (body == null) {
            return;
        }
        body.removeAllViews();
        ProgressBar progress = new ProgressBar(this);
        progress.setIndeterminate(true);
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        progressParams.gravity = Gravity.CENTER_HORIZONTAL;
        progressParams.topMargin = dp(48);
        body.addView(progress, progressParams);

        TextView label = new TextView(this);
        label.setText(R.string.edit_op_loading);
        label.setTextSize(13f);
        label.setGravity(Gravity.CENTER);
        label.setTextColor(getColor(R.color.text_muted));
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        labelParams.topMargin = dp(12);
        body.addView(label, labelParams);
    }

    // ------------------------------------------------------------------
    // Carga de la fila
    // ------------------------------------------------------------------

    private void loadOperation(final String refType, final long id) {
        final Repository repo = repository;
        if (repo == null) {
            finish();
            return;
        }
        DataThread.run(new Runnable() {
            @Override
            public void run() {
                final Operation loaded;
                try {
                    loaded = repo.operationForEdit(refType, id);
                } catch (RuntimeException error) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) {
                                return;
                            }
                            Ui.toast(EditOperationActivity.this, R.string.err_storage);
                            finish();
                        }
                    });
                    return;
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        if (loaded == null || !loaded.canEdit()) {
                            Ui.toast(EditOperationActivity.this,
                                    R.string.edit_op_not_editable);
                            finish();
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
        markets = ensureOption(getResources().getStringArray(R.array.markets),
                operation.market);
        marketIndex = indexOf(markets, operation.market);
        storageCities = ensureOption(getResources().getStringArray(R.array.markets),
                operation.market);
        storageIndex = indexOf(storageCities, operation.market);
        if (savedMarketIndex >= 0 && savedMarketIndex < markets.length) {
            marketIndex = savedMarketIndex;
        }
        if (savedStorageIndex >= 0 && savedStorageIndex < storageCities.length) {
            storageIndex = savedStorageIndex;
        }

        body.removeAllViews();
        addItemCard();
        addMarketField();
        addQuantityField();
        addPriceField();
        if (purchase) {
            addStorageField();
        }
        addSummary();
        applySavedForm();
        setSaving(false);
        updateSummary();
    }

    private void addItemCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card);
        int pad = dp(12);
        card.setPadding(pad, pad, pad, pad);
        body.addView(card, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        ImageView icon = new ImageView(this);
        icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(
                dp(44), dp(44));
        iconParams.rightMargin = dp(10);
        card.addView(icon, iconParams);
        Icons.load(icon, operation.itemId, ICON_PX, operation.quality);

        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        card.addView(text, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView name = new TextView(this);
        name.setText(operation.itemName);
        name.setTextSize(15f);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setTextColor(getColor(R.color.text_primary));
        text.addView(name);

        TextView meta = new TextView(this);
        meta.setText(getString(R.string.edit_op_item_meta, operation.quality,
                getString(purchase ? R.string.ops_kind_purchase : R.string.ops_kind_sale)));
        meta.setTextSize(12f);
        meta.setTextColor(getColor(R.color.text_secondary));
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
                showChoice(view, R.string.edit_op_market, markets, marketIndex,
                        true);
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
                showChoice(view, R.string.edit_op_storage, storageCities,
                        storageIndex, false);
            }
        });
    }

    private void addSummary() {
        LinearLayout summary = new LinearLayout(this);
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

    private void showChoice(View anchor, int titleRes, final String[] options,
                            int selected, final boolean marketChoice) {
        if (options.length == 0) {
            return;
        }
        ChoiceSheet.show(anchor, titleRes, options, null, selected,
                new ChoiceSheet.OnPick() {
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

    private void applySavedForm() {
        if (savedQuantity != null && quantityInput != null) {
            quantityInput.setText(savedQuantity);
            quantityInput.setSelection(quantityInput.getText().length());
        }
        if (savedPrice != null && priceInput != null) {
            priceInput.setText(savedPrice);
            priceInput.setSelection(priceInput.getText().length());
        }
        savedQuantity = null;
        savedPrice = null;
    }

    // ------------------------------------------------------------------
    // Guardar
    // ------------------------------------------------------------------

    private void save() {
        if (saving || operation == null || repository == null) {
            return;
        }
        final long quantity = TradeFormSupport.parseAmount(quantityInput);
        // La tercera condición solo se evalúa cuando el valor ya cabe en un
        // int, así que el cast no desborda.
        if (quantity < 1L || quantity > Integer.MAX_VALUE
                || !ManualOperationEdit.validQuantity((int) quantity)) {
            showError(getString(R.string.edit_op_err_quantity));
            return;
        }
        final long price = TradeFormSupport.parseAmount(priceInput);
        if (!ManualOperationEdit.validPrice(price)) {
            showError(getString(R.string.edit_op_err_price));
            return;
        }
        final String market = optionAt(markets, marketIndex);
        if (market == null) {
            showError(getString(R.string.edit_op_err_market));
            return;
        }
        final String storage = purchase ? optionAt(storageCities, storageIndex) : null;
        if (purchase && storage == null) {
            showError(getString(R.string.edit_op_err_market));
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
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed() || token != saveToken) {
                            return;
                        }
                        if (success) {
                            finishWithSnackbar();
                        } else {
                            setSaving(false);
                            String detail = message;
                            if (detail == null || detail.length() == 0) {
                                detail = getString(R.string.err_storage);
                            } else if (ManualOperationEdit.INSUFFICIENT_STOCK.equals(detail)) {
                                // El repositorio lanza el mismo mensaje en
                                // español; la pantalla lo traduce.
                                detail = getString(R.string.edit_op_err_stock);
                            }
                            showError(detail);
                        }
                    }
                });
            }
        });
    }

    private void finishWithSnackbar() {
        if (screenRoot == null || isFinishing() || isDestroyed()) {
            finish();
            return;
        }
        Ui.snackbar(screenRoot, R.string.ops_edit_ok, 0, null);
        screenRoot.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!isFinishing() && !isDestroyed()) {
                    finish();
                }
            }
        }, 1200L);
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
            Ui.toast(this, message.toString());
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
            warehouseView.setText(getString(R.string.qty_units, units));
        }
    }

    // ------------------------------------------------------------------
    // Piezas de vista
    // ------------------------------------------------------------------

    private void addFieldLabel(int textRes) {
        TextView label = new TextView(this);
        label.setText(textRes);
        label.setAllCaps(true);
        label.setTextSize(11f);
        label.setLetterSpacing(0.08f);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setTextColor(getColor(R.color.text_muted));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(12);
        params.bottomMargin = dp(6);
        body.addView(label, params);
    }

    private TextView addFieldValue(String value) {
        TextView field = new TextView(this);
        field.setText(value);
        field.setTextSize(16f);
        field.setTextColor(getColor(R.color.text_primary));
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
        EditText field = new EditText(this);
        field.setText(value);
        field.setTextSize(16f);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.setTextColor(getColor(R.color.text_primary));
        field.setHintTextColor(getColor(R.color.text_muted));
        field.setBackgroundResource(R.drawable.bg_input);
        field.setMinHeight(dp(50));
        field.setPadding(dp(12), 0, dp(12), 0);
        body.addView(field, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        return field;
    }

    private LinearLayout addSummaryRow(LinearLayout summary, int labelRes) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(3), 0, dp(3));

        TextView label = new TextView(this);
        label.setText(labelRes);
        label.setTextSize(13f);
        label.setTextColor(getColor(R.color.text_secondary));
        row.addView(label, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView value = new TextView(this);
        value.setTextSize(13f);
        value.setTypeface(Typeface.DEFAULT_BOLD);
        value.setTextColor(getColor(R.color.text_primary));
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

    /**
     * Añade el valor actual si no está en la lista. Un mercado antiguo o el
     * Mercado Negro no tienen por qué aparecer en {@code R.array.markets},
     * pero el formulario no debe cambiarlo en silencio.
     */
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
        return (int) (getResources().getDisplayMetrics().density * value);
    }
}

package com.dsh.albiontracker.ui;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.data.Item;
import com.dsh.albiontracker.data.Order;
import com.dsh.albiontracker.data.Repository;
import com.dsh.albiontracker.data.Tax;

/**
 * Alta de una operación de compra: objeto elegido con el selector de iconos,
 * mercado, impuesto de compra, paso de los botones -/+, precio autorrellenado
 * y cantidad. Muestra el total estimado con impuesto.
 *
 * <p>El desplegable de impuesto elige el modo, igual que en la 9.4.0:
 * «Orden de compra (2,5 %)» crea una orden con su tasa de publicación y
 * «Compra directa (0 %)» registra una compra directa manual en Operaciones y
 * suma las unidades al Almacén, sin orden ni cargo.</p>
 *
 * <p>Mercado e impuesto son campos {@code TextView} con fondo de campo que
 * abren un {@link Dropdown} con el mismo lenguaje visual que Catálogo y
 * Mercado; la calidad se hereda del objeto elegido en el selector.</p>
 */
public class NewOrderActivity extends BaseActivity {

    /** Selector de objetos con la API moderna de resultados. */
    private ActivityResultLauncher<Intent> pickCatalogLauncher;

    /** Paso aplicado por los botones - / +. */
    private static final long[] STEP_VALUES = new long[] {
            1L, 10L, 100L, 1000L, 10000L, 100000L
    };

    /** Resolución de descarga del icono de la tarjeta (56dp). */
    private static final int ICON_PX = 112;

    /** Claves del formulario al rotar la pantalla. */
    private static final String STATE_ITEM_ID = "new_order_item_id";
    private static final String STATE_ITEM_NAME = "new_order_item_name";
    private static final String STATE_MARKET = "new_order_market";
    private static final String STATE_TAX = "new_order_tax";
    private static final String STATE_QUALITY = "new_order_quality";
    private static final String STATE_STEP = "new_order_step";
    private static final String STATE_PRICE = "new_order_price";
    private static final String STATE_QUANTITY = "new_order_quantity";
    private static final String STATE_PRICE_TOUCHED = "new_order_price_touched";
    private static final String STATE_ROUTE = "new_order_route";
    private static final String STATE_FILTERS = "new_order_filters";

    private Repository repository;

    private TextView marketField;
    private TextView taxField;
    private EditText priceInput;
    private EditText quantityInput;
    private ImageView iconView;
    private TextView itemNameView;
    private TextView itemMetaView;
    private TextView totalView;
    private Button placeButton;
    private final Button[] stepButtons = new Button[STEP_VALUES.length];

    /** Objeto elegido; {@code null} mientras no haya selección. */
    private String itemId;
    private String itemName;

    private String[] markets = new String[0];
    private String[] qualityLabels = new String[0];
    private String[] taxLabels = new String[0];

    private int marketIndex;
    private int taxIndex;
    private int qualityIndex;

    private int taxBp = Tax.ORDER_TAX_BP;
    private long step = STEP_VALUES[0];

    /** Posición del paso activo en {@link #STEP_VALUES}. */
    private int stepIndex;

    /** Descarta autorrellenos de precio ya obsoletos. */
    private int priceToken;
    /** El usuario ya escribió el precio: el autorrelleno no puede pisarlo. */
    private boolean priceTouched;
    /** El texto del precio lo está escribiendo la propia pantalla. */
    private boolean applyingPrice;

    /** Ruta de categorías propia de esta pantalla (selector de objetos). */
    private String[] ownRoute;

    /** Filtros (tier, encantamiento, calidad) del selector de objetos. */
    private int[] ownFilters = new int[]{-1, -1, -1};

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        pickCatalogLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                new ActivityResultCallback<ActivityResult>() {
                    @Override
                    public void onActivityResult(ActivityResult result) {
                        // La ruta que se haya quedado en el selector es la de
                        // esta pantalla, incluso si el usuario cancela.
                        ownRoute = TradeFormSupport.ownRoute();
                        ownFilters = TradeFormSupport.ownFilters();
                        if (result == null
                                || result.getResultCode() != RESULT_OK) {
                            return;
                        }
                        Intent data = result.getData();
                        if (data == null) {
                            return;
                        }
                        String id = data.getStringExtra(CatalogActivity.EXTRA_ITEM_ID);
                        if (id == null || id.length() == 0) {
                            return;
                        }
                        String name = data.getStringExtra(CatalogActivity.EXTRA_ITEM_NAME);
                        int pickedQuality = Math.max(1, Math.min(5,
                                data.getIntExtra(CatalogActivity.EXTRA_ITEM_QUALITY, 0)));
                        qualityIndex = pickedQuality - 1;
                        applySelection(id, name);
                    }
                });
        // Retroceso: primero decide el shell; si no lo consume, este callback
        // se desactiva y el despachador continúa su curso normal (finish o la
        // pantalla que haya debajo).
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (AppShell.onBackPressed(NewOrderActivity.this)) {
                    return;
                }
                setEnabled(false);
                getOnBackPressedDispatcher().onBackPressed();
            }
        });
        setContentView(R.layout.activity_new_order);
        AppShell.install(this, R.string.new_order_title, AppShell.TAB_ORDERS);
        AppShell.backNavigation(this);

        repository = new Repository(this);

        marketField = (TextView) findViewById(R.id.new_market);
        taxField = (TextView) findViewById(R.id.new_tax);
        priceInput = (EditText) findViewById(R.id.new_price);
        quantityInput = (EditText) findViewById(R.id.new_qty);
        iconView = (ImageView) findViewById(R.id.new_order_icon);
        itemNameView = (TextView) findViewById(R.id.new_order_item_name);
        itemMetaView = (TextView) findViewById(R.id.new_order_item_meta);
        totalView = (TextView) findViewById(R.id.new_order_total);
        placeButton = (Button) findViewById(R.id.new_place);

        View pick = findViewById(R.id.new_order_pick);
        if (pick != null) {
            pick.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    openPicker();
                }
            });
        }

        markets = getResources().getStringArray(R.array.markets);
        qualityLabels = getResources().getStringArray(R.array.qualities);
        taxLabels = new String[] {
                getString(R.string.tax_order_25), getString(R.string.tax_direct_0)
        };

        if (marketField != null) {
            marketField.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    showMarketMenu(view);
                }
            });
        }
        if (taxField != null) {
            taxField.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    showTaxMenu(view);
                }
            });
        }

        renderFields();

        int[] stepIds = new int[] {
                R.id.mult_1, R.id.mult_10, R.id.mult_100,
                R.id.mult_1k, R.id.mult_10k, R.id.mult_100k
        };
        for (int i = 0; i < stepIds.length; i++) {
            final int index = i;
            stepButtons[i] = (Button) findViewById(stepIds[i]);
            if (stepButtons[i] != null) {
                stepButtons[i].setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        selectStep(index);
                    }
                });
            }
        }
        selectStep(0);

        // Valores iniciales antes de enganchar los vigilantes de texto.
        if (priceInput != null) {
            priceInput.setText(Ui.number(0L));
        }
        if (quantityInput != null) {
            quantityInput.setText(Ui.number(1L));
        }

        TradeFormSupport.watch(priceInput, new Runnable() {
            @Override
            public void run() {
                if (!applyingPrice) {
                    priceTouched = true;
                }
                updateTotal();
            }
        });

        TradeFormSupport.watch(quantityInput, new Runnable() {
            @Override
            public void run() {
                updateTotal();
            }
        });

        View priceMinus = findViewById(R.id.new_price_minus);
        if (priceMinus != null) {
            priceMinus.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    bumpPrice(-1);
                }
            });
        }
        View pricePlus = findViewById(R.id.new_price_plus);
        if (pricePlus != null) {
            pricePlus.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    bumpPrice(1);
                }
            });
        }
        View qtyMinus = findViewById(R.id.new_qty_minus);
        if (qtyMinus != null) {
            qtyMinus.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    bumpQuantity(-1);
                }
            });
        }
        View qtyPlus = findViewById(R.id.new_qty_plus);
        if (qtyPlus != null) {
            qtyPlus.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    bumpQuantity(1);
                }
            });
        }

        if (placeButton != null) {
            placeButton.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    placeOrder();
                }
            });
        }

        showEmptySelection();
        updateTotal();
        restoreState(savedInstanceState);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_ITEM_ID, itemId);
        outState.putString(STATE_ITEM_NAME, itemName);
        outState.putInt(STATE_MARKET, marketIndex);
        outState.putInt(STATE_TAX, taxIndex);
        outState.putInt(STATE_QUALITY, qualityIndex);
        outState.putInt(STATE_STEP, stepIndex);
        outState.putString(STATE_PRICE, textOf(priceInput));
        outState.putString(STATE_QUANTITY, textOf(quantityInput));
        outState.putBoolean(STATE_PRICE_TOUCHED, priceTouched);
        outState.putStringArray(STATE_ROUTE, ownRoute);
        outState.putIntArray(STATE_FILTERS, ownFilters);
    }

    /**
     * Devuelve el formulario al estado anterior a la rotación (objeto, nombre,
     * precios, cantidad, calidad, mercado e impuesto). Sin esto, girar la
     * pantalla dejaba el formulario vacío.
     */
    private void restoreState(Bundle state) {
        if (state == null) {
            return;
        }
        marketIndex = state.getInt(STATE_MARKET, marketIndex);
        if (marketIndex < 0 || marketIndex >= markets.length) {
            marketIndex = 0;
        }
        taxIndex = state.getInt(STATE_TAX, taxIndex) == 1 ? 1 : 0;
        taxBp = taxIndex == 1 ? Tax.DIRECT_TAX_BP : Tax.ORDER_TAX_BP;
        int quality = state.getInt(STATE_QUALITY, qualityIndex);
        qualityIndex = Math.max(0, Math.min(Math.max(0, qualityLabels.length - 1), quality));
        int savedStep = state.getInt(STATE_STEP, stepIndex);
        selectStep(Math.max(0, Math.min(STEP_VALUES.length - 1, savedStep)));
        renderFields();

        String id = state.getString(STATE_ITEM_ID);
        if (id != null && id.length() > 0) {
            applySelection(id, state.getString(STATE_ITEM_NAME));
        }
        // Los textos van después de applySelection: al restaurar el objeto se
        // resetea el autorrelleno y pisaría el importe escrito por el usuario.
        String price = state.getString(STATE_PRICE);
        if (price != null) {
            priceInput.setText(price);
            priceInput.setSelection(priceInput.getText().length());
        }
        String quantity = state.getString(STATE_QUANTITY);
        if (quantity != null) {
            quantityInput.setText(quantity);
            quantityInput.setSelection(quantityInput.getText().length());
        }
        priceTouched = state.getBoolean(STATE_PRICE_TOUCHED, priceTouched);
        ownRoute = state.getStringArray(STATE_ROUTE);
        int[] filters = state.getIntArray(STATE_FILTERS);
        if (filters != null && filters.length >= 3) {
            ownFilters = filters;
        }
        updateTotal();
    }

    /** Texto del campo, o {@code null} si no existe. */
    private static String textOf(EditText input) {
        return input == null ? null : input.getText().toString();
    }

    @Override
    protected void onDestroy() {
        if (repository != null) {
            repository.close();
            repository = null;
        }
        super.onDestroy();
    }

    /** Abre el selector de objetos esperando el resultado. */
    private void openPicker() {
        TradeFormSupport.openItemPicker(this, pickCatalogLauncher,
                R.string.new_order_pick_failed, ownRoute, ownFilters);
    }

    // ------------------------------------------------------------------
    // Estado del objeto seleccionado
    // ------------------------------------------------------------------

    private void showEmptySelection() {
        itemNameView.setText(R.string.new_order_choose_item);
        itemMetaView.setText("");
        itemMetaView.setVisibility(View.GONE);
        iconView.setVisibility(View.GONE);
        iconView.setImageDrawable(null);
    }

    private void applySelection(String id, String name) {
        itemId = id;
        itemName = name;
        itemNameView.setText(TradeFormSupport.safe(itemName));
        itemMetaView.setText("");
        itemMetaView.setVisibility(View.GONE);
        iconView.setVisibility(View.VISIBLE);
        iconView.setImageDrawable(null);
        Icons.load(iconView, itemId, ICON_PX, currentQuality());
        // Nueva selección: el autorrelleno vuelve a mandar sobre el precio.
        priceTouched = false;
        refreshItemAndPrice();
    }

    /**
     * Cambiar mercado o calidad invalida el autorrelleno anterior: se resetea
     * {@code priceTouched} y se vuelve a proponer el precio de mercado.
     */
    private void onPriceSourceChanged() {
        if (itemId == null) {
            updateTotal();
            return;
        }
        priceTouched = false;
        refreshItemAndPrice();
    }

    /** Carga metadatos del objeto y precio de referencia fuera del hilo principal. */
    private void refreshItemAndPrice() {
        final Repository repo = repository;
        final String id = itemId;
        if (repo == null || id == null) {
            return;
        }
        final String market = currentMarket();
        if (market == null) {
            return;
        }
        final int quality = currentQuality();
        final int token = ++priceToken;
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                try {
                    final Item item = repo.item(id);
                    final long price = repo.price(market, id, quality);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed() || token != priceToken) {
                                return;
                            }
                            showItemMeta(item);
                            if (!priceTouched) {
                                setPrice(price);
                            }
                            updateTotal();
                        }
                    });
                } catch (RuntimeException e) {
                    TradeFormSupport.toastStorage(NewOrderActivity.this);
                }
            }
        });
    }

    private void showItemMeta(Item item) {
        if (item == null) {
            return;
        }
        String[] qualities = getResources().getStringArray(R.array.qualities);
        int q = Math.max(1, Math.min(qualities.length, currentQuality()));
        itemMetaView.setText(getString(R.string.new_order_item_meta,
                TradeFormSupport.safe(item.tierLabel()), qualities[q - 1],
                TradeFormSupport.safe(item.category())));
        itemMetaView.setVisibility(View.VISIBLE);
        if (itemName == null || itemName.length() == 0) {
            itemName = TradeFormSupport.safe(item.name());
            itemNameView.setText(itemName);
        }
    }

    // ------------------------------------------------------------------
    // Precio, cantidad y total
    // ------------------------------------------------------------------

    private void setPrice(long value) {
        applyingPrice = true;
        priceInput.setText(Ui.number(value));
        priceInput.setSelection(priceInput.getText().length());
        applyingPrice = false;
    }

    private void bumpPrice(int direction) {
        priceTouched = true;
        long current = TradeFormSupport.parseAmount(priceInput);
        if (current < 0L) {
            current = 0L;
        }
        current += direction * step;
        if (current < 0L) {
            current = 0L;
        }
        setPrice(current);
        updateTotal();
    }

    private void bumpQuantity(int direction) {
        long current = TradeFormSupport.parseAmount(quantityInput);
        if (current < 1L) {
            current = 1L;
        }
        current += direction * step;
        if (current < 1L) {
            current = 1L;
        }
        if (current > Integer.MAX_VALUE) {
            current = Integer.MAX_VALUE;
        }
        quantityInput.setText(Ui.number(current));
        quantityInput.setSelection(quantityInput.getText().length());
        updateTotal();
    }

    /** Total estimado: precio con impuesto por cantidad, con guarda de desbordamiento. */
    private void updateTotal() {
        if (totalView == null) {
            return;
        }
        long price = TradeFormSupport.parseAmount(priceInput);
        if (price < 0L) {
            price = 0L;
        }
        long quantity = TradeFormSupport.parseAmount(quantityInput);
        if (quantity < 1L) {
            quantity = 1L;
        }
        long unit = Tax.withTax(price, taxBp);
        long total;
        if (unit > 0L && quantity > Long.MAX_VALUE / unit) {
            totalView.setText(R.string.new_order_total_overflow);
            return;
        }
        total = unit * quantity;
        totalView.setText(getString(R.string.new_order_total, Ui.money(total)));
    }

    private void selectStep(int index) {
        stepIndex = index;
        step = STEP_VALUES[index];
        for (int i = 0; i < stepButtons.length; i++) {
            Button button = stepButtons[i];
            if (button == null) {
                continue;
            }
            if (i == index) {
                button.setBackgroundResource(R.drawable.bg_btn_primary);
                button.setTextColor(getColor(R.color.white));
            } else {
                button.setBackgroundResource(R.drawable.bg_chip);
                button.setTextColor(getColor(R.color.text_secondary));
            }
        }
    }

    // ------------------------------------------------------------------
    // Alta de la operación
    // ------------------------------------------------------------------

    private void placeOrder() {
        if (itemId == null) {
            Ui.toast(this, R.string.new_order_err_item);
            return;
        }
        final String market = currentMarket();
        if (market == null) {
            Ui.toast(this, R.string.new_order_err_market);
            return;
        }
        long price = TradeFormSupport.parseAmount(priceInput);
        if (price <= 0L) {
            Ui.toast(this, R.string.new_order_err_price);
            return;
        }
        long quantity = TradeFormSupport.parseAmount(quantityInput);
        if (quantity < 1L || quantity > Integer.MAX_VALUE) {
            Ui.toast(this, R.string.new_order_err_quantity);
            return;
        }

        final Repository repo = repository;
        if (repo == null) {
            Ui.toast(this, R.string.err_storage);
            return;
        }

        // El modo lo decide el impuesto elegido, igual que en la 9.4.0:
        // «Orden de compra (2,5 %)» → orden; «Compra directa (0 %)» → directa.
        final boolean direct = taxBp == Tax.DIRECT_TAX_BP;
        final String name = TradeFormSupport.safe(itemName);
        final int quality = currentQuality();
        final int units = (int) quantity;
        final long now = System.currentTimeMillis();
        final Order order = direct ? null
                : new Order(market, itemId, name, quality, price, taxBp, units);
        placeButton.setEnabled(false);
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                boolean ok;
                try {
                    if (direct) {
                        // Compra directa: trade + almacén, sin orden ni tasa.
                        repo.recordManualPurchase(itemId, name, market, quality,
                                price, units, now);
                    } else {
                        repo.placeBuyOrder(order);
                    }
                    ok = true;
                } catch (RuntimeException e) {
                    ok = false;
                }
                final boolean success = ok;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        if (success) {
                            Ui.toast(NewOrderActivity.this, direct
                                    ? R.string.ops_purchase_ok : R.string.new_order_ok);
                            finish();
                        } else {
                            placeButton.setEnabled(true);
                            Ui.toast(NewOrderActivity.this, R.string.err_storage);
                        }
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------------
    // Campos con Dropdown
    // ------------------------------------------------------------------

    private void showMarketMenu(final View field) {
        if (markets.length == 0) {
            return;
        }
        // attachAndOpen: el toque ya ha llegado al campo (showMarketMenu viene de
        // su OnClickListener), así que enganchar sin abrir se lo comía y el
        // desplegable no aparecía hasta el segundo toque. Las opciones y el
        // índice se leen al abrir, para que el mercado activo sea el correcto.
        Dropdown.attachAndOpen(field, marketOptions(), new Dropdown.CurrentIndex() {
                    @Override
                    public int get() {
                        return marketIndex;
                    }
                },
                new Dropdown.OnPick() {
                    @Override
                    public void pick(int index) {
                        if (index < 0 || index >= markets.length || index == marketIndex) {
                            return;
                        }
                        marketIndex = index;
                        renderFields();
                        onPriceSourceChanged();
                    }
                });
    }

    private void showTaxMenu(final View field) {
        if (taxLabels.length == 0) {
            return;
        }
        // attachAndOpen por el mismo motivo que en el mercado.
        Dropdown.attachAndOpen(field, taxOptions(), new Dropdown.CurrentIndex() {
                    @Override
                    public int get() {
                        return taxIndex;
                    }
                },
                new Dropdown.OnPick() {
                    @Override
                    public void pick(int index) {
                        if (index == taxIndex) {
                            return;
                        }
                        taxIndex = index;
                        taxBp = index == 1 ? Tax.DIRECT_TAX_BP : Tax.ORDER_TAX_BP;
                        renderFields();
                        updateTotal();
                    }
                });
    }

    /** Opciones del mercado, pedidas al abrir el desplegable. */
    private Dropdown.Items marketOptions() {
        return new Dropdown.Items() {
            @Override
            public String[] get() {
                return markets;
            }
        };
    }

    /** Opciones del impuesto de compra, pedidas al abrir el desplegable. */
    private Dropdown.Items taxOptions() {
        return new Dropdown.Items() {
            @Override
            public String[] get() {
                return taxLabels;
            }
        };
    }

    /** Pinta "Mercado: … ▾" y "Impuesto: … ▾". */
    private void renderFields() {
        if (marketField != null) {
            String market = currentMarket();
            marketField.setText(getString(R.string.new_order_field_market,
                    market == null ? "" : market));
        }
        if (taxField != null) {
            taxField.setText(getString(R.string.new_order_field_tax,
                    labelAt(taxLabels, taxIndex)));
        }
    }

    /** Mercado activo, o {@code null} si no hay mercados. */
    private String currentMarket() {
        if (markets.length == 0) {
            return null;
        }
        int index = marketIndex < 0 ? 0 : marketIndex;
        if (index >= markets.length) {
            index = markets.length - 1;
        }
        return markets[index];
    }

    /** {@code @array/qualities} está en orden: la posición 0 es la calidad 1. */
    private int currentQuality() {
        return com.dsh.albiontracker.ui.QualityOf.clamp(qualityIndex + 1);
    }

    private static String labelAt(String[] values, int index) {
        if (values == null || values.length == 0) {
            return "";
        }
        int position = index < 0 ? 0 : index;
        if (position >= values.length) {
            position = values.length - 1;
        }
        return values[position];
    }
}

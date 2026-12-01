package com.dsh.albiontracker.ui;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.ui.ClientUi;
import com.dsh.albiontracker.data.Item;
import com.dsh.albiontracker.data.Repository;
import com.dsh.albiontracker.data.Settings;
import com.dsh.albiontracker.data.Tax;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Calculadora de rentabilidad de una operación de mercado.
 *
 * <p>El usuario elige objeto, calidad, mercado de compra (con su impuesto) y
 * mercado y tipo de venta; la pantalla calcula coste, retorno neto, beneficio,
 * margen, ROI y precio de equilibrio. Los importes se manejan siempre en
 * {@code long} (plata entera): el único {@code double} es el porcentaje final
 * que se muestra.</p>
 *
 * <p>Los resultados se recalculan en vivo desde los vigilantes de texto de
 * {@link TradeFormSupport}, sin hilos. Solo tocan la base de datos (objeto del
 * catálogo y precio guardado) y las preferencias las tareas que van a un hilo
 * aparte, que devuelven el resultado con {@code runOnUiThread} y comprueban que
 * la pantalla siga viva y que la selección no haya cambiado entretanto.</p>
 */
public class CalculatorActivity extends BaseActivity {

    /** Código de petición del selector de objetos. */
    /** Selector de objetos con la API moderna de resultados. */
    private ActivityResultLauncher<Intent> pickItemLauncher;

    /** Resolución del icono de la tarjeta (56dp a doble densidad). */
    private static final int ICON_PX = 112;

    /** Escala de los puntos base: 10000 bp = 100 %. */
    private static final long BP_SCALE = 10000L;

    /** Claves del estado guardado del formulario (rotación). */
    private static final String STATE_ITEM_ID = "calc_item_id";
    private static final String STATE_ITEM_NAME = "calc_item_name";
    private static final String STATE_ITEM_QUALITY = "calc_item_quality";
    private static final String STATE_ITEM_TIER = "calc_item_tier";
    private static final String STATE_ITEM_ENCHANT = "calc_item_enchant";
    private static final String STATE_BUY_PRICE = "calc_buy_price_text";
    private static final String STATE_SELL_PRICE = "calc_sell_price_text";
    private static final String STATE_QUANTITY = "calc_quantity_text";
    private static final String STATE_BUY_MARKET = "calc_buy_market_index";
    private static final String STATE_SELL_MARKET = "calc_sell_market_index";
    private static final String STATE_BUY_TAX = "calc_buy_tax_index";
    private static final String STATE_SELL_TYPE = "calc_sell_type_index";

    private Repository repository;
    private Settings settings;

    private View buyMarketRow;
    private TextView buyMarketValue;
    private View buyTaxRow;
    private TextView buyTaxValue;

    /** Texto visible → clave real de mercado (para el "Mercado Negro" traducido). */
    private final java.util.Map<String, String> marketKeys =
            new java.util.HashMap<String, String>();
    private View sellMarketRow;
    private TextView sellMarketValue;
    private View sellTypeRow;
    private TextView sellTypeValue;

    /** Opciones de cada desplegable y opción activa (sustituyen al Spinner). */
    private String[] buyMarketItems = new String[0];
    private String[] sellMarketItems = new String[0];
    private String[] buyTaxItems = new String[0];
    private String[] sellTypeItems = new String[0];
    private int buyMarketIndex;
    private int sellMarketIndex;
    private int buyTaxIndex;
    private int sellTypeIndex;

    private EditText buyPriceInput;
    private EditText sellPriceInput;
    private EditText quantityInput;

    private ImageView iconView;
    private TextView itemNameView;
    private TextView itemMetaView;
    private TextView qualityView;
    private TextView tierView;
    private TextView enchView;
    private TextView saleTaxView;
    private TextView warningView;

    private TextView costTotalView;
    private TextView grossView;
    private TextView saleTaxValueView;
    private TextView netView;
    private TextView profitView;
    private TextView unitProfitView;
    private TextView marginView;
    private TextView roiView;
    private TextView breakEvenView;

    /** Objeto elegido; {@code null} mientras no haya selección. */
    private String itemId;
    private String itemName;

    /** Calidad elegida para el objeto (1..5). */
    private int itemQuality = 1;

    /** Línea, tier y encantamiento de la variante mostrada. */
    private String itemLineId;
    private int itemTier;
    private int itemEnchant;

    /** El objeto del catálogo se vende en el Mercado Negro. */
    private boolean itemBlackMarket;

    /** Cuenta premium: impuesto de venta reducido (4 % en vez de 8 %). */
    private boolean premium = true;

    /** Descarta consultas de precio guardado ya obsoletas. */
    private int priceToken;

    /** Descarta respuestas viejas del selector de variantes. */
    private int variantToken;

    /** Ruta del catálogo que había antes de entrar: se devuelve al salir. */
    private String[] selectionSnapshot;

    /** Filtros (tier, encantamiento, calidad) del catálogo al entrar. */
    private int[] filterSnapshot = new int[]{-1, -1, -1};
    private int[] ownFilters = new int[]{-1, -1, -1};

    /** Ruta de categorías propia de esta pantalla (selector de objetos). */
    private String[] ownRoute;

    /**
     * Índices de mercado guardados en el Bundle. No se aplican hasta que la
     * consulta de mercados termina (las listas nacen vacías); {@code -1} = sin
     * valor que restaurar.
     */
    private int restoredBuyMarketIndex = -1;
    private int restoredSellMarketIndex = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        pickItemLauncher = registerForActivityResult(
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
                        itemQuality = Math.max(1, Math.min(5,
                                data.getIntExtra(CatalogActivity.EXTRA_ITEM_QUALITY, 1)));
                        applySelection(id, name);
                    }
                });
        // Retroceso: primero decide el shell; si no lo consume, este callback
        // se desactiva y el despachador continúa su curso normal (finish o la
        // pantalla que haya debajo).
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (AppShell.onBackPressed(CalculatorActivity.this)) {
                    return;
                }
                setEnabled(false);
                getOnBackPressedDispatcher().onBackPressed();
            }
        });
        selectionSnapshot = new String[]{SelectionState.category(), SelectionState.subcategory(),
                SelectionState.line(), SelectionState.lineName()};
        filterSnapshot = new int[]{SelectionState.tier(), SelectionState.enchant(),
                SelectionState.quality()};
        setContentView(R.layout.activity_calculator);
        AppShell.install(this, R.string.calc_title, AppShell.TAB_NONE);

        repository = new Repository(this);
        settings = new Settings(this);

        bindViews();
        wireListeners();

        buyTaxItems = new String[] {
                getString(R.string.calc_tax_order), getString(R.string.calc_tax_direct)
        };
        sellTypeItems = new String[] {
                getString(R.string.calc_sale_direct), getString(R.string.calc_sale_order)
        };
        paint(buyTaxValue, buyTaxItems, buyTaxIndex);
        paint(sellTypeValue, sellTypeItems, sellTypeIndex);

        setEditText(quantityInput, getString(R.string.calc_qty_hint));
        showEmptySelection();
        // El formulario se restaura al final del montaje (tras wireListeners):
        // el objeto, los textos y los índices de los desplegables vuelven a su
        // sitio antes del primer recálculo.
        restoreState(savedInstanceState);
        recalc();

        loadMarketsAndPremium();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_ITEM_ID, itemId);
        outState.putString(STATE_ITEM_NAME, itemName);
        outState.putInt(STATE_ITEM_QUALITY, itemQuality);
        outState.putInt(STATE_ITEM_TIER, itemTier);
        outState.putInt(STATE_ITEM_ENCHANT, itemEnchant);
        outState.putInt(STATE_BUY_MARKET, buyMarketIndex);
        outState.putInt(STATE_SELL_MARKET, sellMarketIndex);
        outState.putInt(STATE_BUY_TAX, buyTaxIndex);
        outState.putInt(STATE_SELL_TYPE, sellTypeIndex);
        outState.putString(STATE_BUY_PRICE, textOf(buyPriceInput));
        outState.putString(STATE_SELL_PRICE, textOf(sellPriceInput));
        outState.putString(STATE_QUANTITY, textOf(quantityInput));
    }

    /**
     * Devuelve el formulario al estado anterior a la rotación: objeto, textos
     * de los campos, variante (tier/encantamiento), calidad e índices de los
     * desplegables. Los mercados se aplican cuando llega su lista.
     */
    private void restoreState(Bundle state) {
        if (state == null) {
            return;
        }
        itemId = state.getString(STATE_ITEM_ID);
        itemName = state.getString(STATE_ITEM_NAME);
        itemQuality = Math.max(1, Math.min(5, state.getInt(STATE_ITEM_QUALITY, 1)));
        itemTier = state.getInt(STATE_ITEM_TIER, 0);
        itemEnchant = state.getInt(STATE_ITEM_ENCHANT, 0);
        buyTaxIndex = state.getInt(STATE_BUY_TAX, 0) == 1 ? 1 : 0;
        sellTypeIndex = state.getInt(STATE_SELL_TYPE, 0) == 1 ? 1 : 0;
        restoredBuyMarketIndex = state.getInt(STATE_BUY_MARKET, -1);
        restoredSellMarketIndex = state.getInt(STATE_SELL_MARKET, -1);
        paint(buyTaxValue, buyTaxItems, buyTaxIndex);
        paint(sellTypeValue, sellTypeItems, sellTypeIndex);
        String buyText = state.getString(STATE_BUY_PRICE);
        if (buyText != null) {
            setEditText(buyPriceInput, buyText);
        }
        String sellText = state.getString(STATE_SELL_PRICE);
        if (sellText != null) {
            setEditText(sellPriceInput, sellText);
        }
        String quantityText = state.getString(STATE_QUANTITY);
        if (quantityText != null) {
            setEditText(quantityInput, quantityText);
        }
        if (itemId == null || itemId.length() == 0) {
            updateQualityChip();
            return;
        }
        if (itemNameView != null && itemName != null) {
            itemNameView.setText(TradeFormSupport.safe(itemName));
        }
        if (iconView != null) {
            iconView.setVisibility(View.VISIBLE);
            iconView.setImageDrawable(null);
            Icons.load(iconView, itemId, ICON_PX, itemQuality);
        }
        updateQualityChip();
        updateWarning();
        // Vuelve a leer del catálogo la marca de Mercado Negro y la variante.
        loadItem();
    }

    /** Texto del campo, o {@code null} si no existe. */
    private static String textOf(EditText input) {
        return input == null ? null : input.getText().toString();
    }

    @Override
    protected void onDestroy() {
        // El selector de objetos escribe en la ruta global de Catálogo: al salir
        // se devuelve la que había al entrar, como si esta pantalla no hubiera
        // cambiado la selección de las demás.
        restoreCatalogSelection();
        if (repository != null) {
            repository.close();
            repository = null;
        }
        super.onDestroy();
    }

    /** Devuelve a {@link SelectionState} la ruta y los filtros de Catálogo. */
    private void restoreCatalogSelection() {
        if (selectionSnapshot == null || selectionSnapshot.length < 4) {
            return;
        }
        SelectionState.set(selectionSnapshot[0], selectionSnapshot[1],
                selectionSnapshot[2], selectionSnapshot[3]);
        if (filterSnapshot != null && filterSnapshot.length >= 3) {
            SelectionState.setFilters(filterSnapshot[0], filterSnapshot[1],
                    filterSnapshot[2]);
        }
    }

    // ------------------------------------------------------------------
    // Montaje de la pantalla
    // ------------------------------------------------------------------

    private void bindViews() {
        iconView = (ImageView) findViewById(R.id.calc_icon);
        itemNameView = (TextView) findViewById(R.id.calc_item_name);
        itemMetaView = (TextView) findViewById(R.id.calc_item_meta);
        qualityView = (TextView) findViewById(R.id.calc_quality);
        tierView = (TextView) findViewById(R.id.calc_tier);
        enchView = (TextView) findViewById(R.id.calc_ench);
        if (tierView != null) {
            tierView.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    showVariantMenu(true, view);
                }
            });
        }
        if (enchView != null) {
            enchView.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    showVariantMenu(false, view);
                }
            });
        }
        if (qualityView != null) {
            final String[] qualities = getResources().getStringArray(R.array.qualities);
            // El índice se lee al abrir, así el menú refleja la calidad que el
            // catálogo acaba de fijar en itemQuality (no un valor de arranque).
            Dropdown.attach(qualityView, new Dropdown.Items() {
                @Override
                public String[] get() {
                    return qualities;
                }
            }, new Dropdown.CurrentIndex() {
                @Override
                public int get() {
                    return Math.max(0, itemQuality - 1);
                }
            }, new Dropdown.OnPick() {
                                @Override
                                public void pick(int index) {
                                    if (index < 0 || index >= qualities.length) {
                                        return;
                                    }
                                    itemQuality = index + 1;
                                    updateQualityChip();
                                    if (itemId != null) {
                                        Icons.load(iconView, itemId, ICON_PX, itemQuality);
                                        loadItem();
                                    }
                                }
                            });
        }
        saleTaxView = (TextView) findViewById(R.id.calc_sale_tax);
        warningView = (TextView) findViewById(R.id.calc_bm_warning);

        buyMarketRow = findViewById(R.id.calc_buy_market);
        buyMarketValue = (TextView) findViewById(R.id.calc_buy_market_value);
        buyTaxRow = findViewById(R.id.calc_buy_tax);
        buyTaxValue = (TextView) findViewById(R.id.calc_buy_tax_value);
        sellMarketRow = findViewById(R.id.calc_sell_market);
        sellMarketValue = (TextView) findViewById(R.id.calc_sell_market_value);
        sellTypeRow = findViewById(R.id.calc_sell_type);
        sellTypeValue = (TextView) findViewById(R.id.calc_sell_type_value);

        buyPriceInput = (EditText) findViewById(R.id.calc_buy_price);
        sellPriceInput = (EditText) findViewById(R.id.calc_sell_price);
        quantityInput = (EditText) findViewById(R.id.calc_qty);

        costTotalView = (TextView) findViewById(R.id.calc_total_cost);
        grossView = (TextView) findViewById(R.id.calc_gross_return);
        saleTaxValueView = (TextView) findViewById(R.id.calc_sale_tax_value);
        netView = (TextView) findViewById(R.id.calc_net_return);
        profitView = (TextView) findViewById(R.id.calc_profit);
        unitProfitView = (TextView) findViewById(R.id.calc_unit_profit);
        marginView = (TextView) findViewById(R.id.calc_margin);
        roiView = (TextView) findViewById(R.id.calc_roi);
        breakEvenView = (TextView) findViewById(R.id.calc_breakeven);
    }

    private void wireListeners() {
        View back = findViewById(R.id.calc_back);
        if (back != null) {
            back.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    finish();
                }
            });
        }

        View pick = findViewById(R.id.calc_item_pick);
        if (pick != null) {
            pick.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    openPicker();
                }
            });
        }

        View buySaved = findViewById(R.id.calc_buy_saved);
        if (buySaved != null) {
            buySaved.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    useSavedPrice(false);
                }
            });
        }

        View sellSaved = findViewById(R.id.calc_sell_saved);
        if (sellSaved != null) {
            sellSaved.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    useSavedPrice(true);
                }
            });
        }

        if (buyTaxRow != null) {
            // La lista se despliega dentro de la misma tarjeta.
            wireInline(buyTaxRow, buyTaxOptions(),
                    new Dropdown.CurrentIndex() {
                        @Override
                        public int get() {
                            return buyTaxIndex;
                        }
                    },
                    new Dropdown.OnPick() {
                                @Override
                                public void pick(int index) {
                                    buyTaxIndex = index;
                                    paint(buyTaxValue, buyTaxItems, buyTaxIndex);
                                    recalc();
                                }
                    });
        }

        if (sellTypeRow != null) {
            // La lista se despliega dentro de la misma tarjeta.
            wireInline(sellTypeRow, sellTypeOptions(),
                    new Dropdown.CurrentIndex() {
                        @Override
                        public int get() {
                            return sellTypeIndex;
                        }
                    },
                    new Dropdown.OnPick() {
                                @Override
                                public void pick(int index) {
                                    sellTypeIndex = index;
                                    paint(sellTypeValue, sellTypeItems, sellTypeIndex);
                                    recalc();
                                }
                    });
        }

        if (sellMarketRow != null) {
            // La lista se despliega dentro de la misma tarjeta.
            wireInline(sellMarketRow, sellMarketOptions(),
                    new Dropdown.CurrentIndex() {
                        @Override
                        public int get() {
                            return sellMarketIndex;
                        }
                    },
                    new Dropdown.OnPick() {
                                @Override
                                public void pick(int index) {
                                    sellMarketIndex = index;
                                    paint(sellMarketValue, sellMarketItems, sellMarketIndex);
                                    updateWarning();
                                }
                    });
        }

        if (buyMarketRow != null) {
            // La lista se despliega dentro de la misma tarjeta.
            wireInline(buyMarketRow, buyMarketOptions(),
                    new Dropdown.CurrentIndex() {
                        @Override
                        public int get() {
                            return buyMarketIndex;
                        }
                    },
                    new Dropdown.OnPick() {
                                @Override
                                public void pick(int index) {
                                    buyMarketIndex = index;
                                    paint(buyMarketValue, buyMarketItems, buyMarketIndex);
                                }
                    });
        }

        addRecalcWatcher(buyPriceInput);
        addRecalcWatcher(sellPriceInput);
        addRecalcWatcher(quantityInput);
    }

    /** Cualquier cambio de texto recalcula los resultados en el hilo de UI. */
    private void addRecalcWatcher(EditText input) {
        TradeFormSupport.watch(input, new Runnable() {
            @Override
            public void run() {
                recalc();
            }
        });
    }

    /**
     * Mercados y cuenta premium: son consultas de base de datos y de
     * preferencias, así que se leen fuera del hilo principal.
     */
    private void loadMarketsAndPremium() {
        final Repository repo = repository;
        final Settings prefs = settings;
        if (repo == null) {
            applyMarketLists(new ArrayList<String>());
            return;
        }
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                final List<String> markets;
                final boolean premiumValue;
                try {
                    List<String> loaded = repo.markets();
                    markets = loaded == null ? new ArrayList<String>() : loaded;
                    premiumValue = prefs != null && prefs.isPremium();
                } catch (RuntimeException e) {
                    TradeFormSupport.toastStorage(CalculatorActivity.this);
                    return;
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        premium = premiumValue;
                        applyMarketLists(markets);
                        recalc();
                    }
                });
            }
        });
    }

    /**
     * El mercado de compra excluye el Mercado Negro (no se compra allí); el de
     * venta lo incluye. Los nombres se muestran en el idioma de la app.
     */
    private void applyMarketLists(List<String> markets) {
        List<String> buy = new ArrayList<String>(markets.size());
        List<String> sell = new ArrayList<String>(markets.size());
        for (int i = 0; i < markets.size(); i++) {
            String market = markets.get(i);
            if (market == null || market.length() == 0) {
                continue;
            }
            String display = localizedMarket(market);
            marketKeys.put(display, market);
            sell.add(display);
            if (!Repository.MARKET_BLACK.equals(market)) {
                buy.add(display);
            }
        }
        buyMarketItems = buy.toArray(new String[buy.size()]);
        sellMarketItems = sell.toArray(new String[sell.size()]);
        // Si veníamos de una rotación, los índices guardados mandan; si la
        // lista cambió y ya no son válidos, se cae a la primera opción.
        buyMarketIndex = clampIndex(restoredBuyMarketIndex, buyMarketItems.length);
        sellMarketIndex = clampIndex(restoredSellMarketIndex, sellMarketItems.length);
        restoredBuyMarketIndex = -1;
        restoredSellMarketIndex = -1;
        paint(buyMarketValue, buyMarketItems, buyMarketIndex);
        paint(sellMarketValue, sellMarketItems, sellMarketIndex);
        updateWarning();
    }

    /** Índice guardado si cabe en la lista; si no, 0. */
    private static int clampIndex(int index, int length) {
        return index >= 0 && index < length ? index : 0;
    }

    /** Nombre visible del mercado: traduce el Mercado Negro, el resto se mantiene. */
    private String localizedMarket(String key) {
        if (Repository.MARKET_BLACK.equals(key)) {
            return getString(R.string.market_black);
        }
        return key;
    }

    /** Clave real del mercado a partir del texto visible del selector. */
    private String marketKey(String display) {
        if (display == null) {
            return null;
        }
        String key = marketKeys.get(display);
        return key == null ? display : key;
    }

    // ------------------------------------------------------------------
    // Objeto seleccionado
    // ------------------------------------------------------------------

    /** Abre el selector de objetos esperando el resultado. */
    private void openPicker() {
        TradeFormSupport.openItemPicker(this, pickItemLauncher,
                R.string.calc_err_item_open, ownRoute, ownFilters);
    }

    private void showEmptySelection() {
        if (itemNameView != null) {
            itemNameView.setText(R.string.calc_item_none);
        }
        if (itemMetaView != null) {
            itemMetaView.setText("");
            itemMetaView.setVisibility(View.GONE);
        }
        if (iconView != null) {
            iconView.setVisibility(View.GONE);
            iconView.setImageDrawable(null);
        }
    }

    private void applySelection(String id, String name) {
        itemId = id;
        itemName = name;
        itemBlackMarket = false;
        updateQualityChip();
        priceToken++;
        if (itemNameView != null) {
            itemNameView.setText(TradeFormSupport.safe(itemName));
        }
        if (itemMetaView != null) {
            itemMetaView.setText("");
            itemMetaView.setVisibility(View.GONE);
        }
        if (iconView != null) {
            iconView.setVisibility(View.VISIBLE);
            iconView.setImageDrawable(null);
            Icons.load(iconView, id, ICON_PX, itemQuality);
        }
        // Objeto nuevo: la variante del anterior (línea, tier y encantamiento)
        // no vale. Si el nuevo no está en el catálogo, no debe quedar la vieja.
        itemLineId = null;
        itemTier = 0;
        itemEnchant = 0;
        loadItem();
        updateWarning();
    }

    /** Lee del catálogo la marca de Mercado Negro y los metadatos del objeto. */
    private void loadItem() {
        final Repository repo = repository;
        final String id = itemId;
        if (repo == null || id == null || id.length() == 0) {
            return;
        }
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                final Item item;
                try {
                    item = repo.item(id);
                } catch (RuntimeException e) {
                    TradeFormSupport.toastStorage(CalculatorActivity.this);
                    return;
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed() || !id.equals(itemId)) {
                            return;
                        }
                        itemBlackMarket = item != null && item.isBlackMarket();
                        if (item != null) {
                            itemLineId = item.lineId();
                            itemTier = item.tier();
                            itemEnchant = item.enchant();
                            updateQualityChip();
                        }
                        if (item != null) {
                            if (itemName == null || itemName.length() == 0) {
                                itemName = item.name();
                                if (itemNameView != null) {
                                    itemNameView.setText(TradeFormSupport.safe(itemName));
                                }
                            }
                            if (itemMetaView != null) {
                                String[] qualities = getResources().getStringArray(R.array.qualities);
                                int qq = Math.max(1, Math.min(qualities.length, selectedQuality()));
                                itemMetaView.setText(getString(R.string.calc_item_meta,
                                        TradeFormSupport.safe(item.tierLabel()), qualities[qq - 1],
                                        TradeFormSupport.safe(item.category())));
                                itemMetaView.setVisibility(View.VISIBLE);
                            }
                        }
                        updateWarning();
                    }
                });
            }
        });
    }

    /** Avisa de que el Mercado Negro no compra ese objeto. */
    private void updateWarning() {
        if (warningView == null) {
            return;
        }
        boolean blackMarketSale = Repository.MARKET_BLACK.equals(
                marketKey(selectedMarket(true)));
        boolean show = itemId != null && blackMarketSale && !itemBlackMarket;
        warningView.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    // ------------------------------------------------------------------
    // Precio guardado
    // ------------------------------------------------------------------

    /**
     * Rellena el precio unitario con el guardado para el mercado y la calidad
     * seleccionados. La consulta va en un hilo aparte.
     *
     * @param sell true para el precio de venta, false para el de compra
     */
    private void useSavedPrice(final boolean sell) {
        if (itemId == null) {
            Ui.toast(this, R.string.calc_err_item);
            return;
        }
        String market = marketKey(selectedMarket(sell));
        if (market == null) {
            Ui.toast(this, R.string.calc_err_market);
            return;
        }
        final Repository repo = repository;
        if (repo == null) {
            Ui.toast(this, R.string.err_storage);
            return;
        }
        final String id = itemId;
        final String city = market;
        final int quality = selectedQuality();
        final int token = ++priceToken;
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                final long price;
                try {
                    price = repo.price(city, id, quality);
                } catch (RuntimeException e) {
                    TradeFormSupport.toastStorage(CalculatorActivity.this);
                    return;
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed() || token != priceToken) {
                            return;
                        }
                        if (price <= 0L) {
                            Ui.toast(CalculatorActivity.this, R.string.calc_err_no_price);
                            return;
                        }
                        if (sell) {
                            setEditText(sellPriceInput, Ui.number(price));
                        } else {
                            setEditText(buyPriceInput, Ui.number(price));
                        }
                        recalc();
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------------
    // Cálculo
    // ------------------------------------------------------------------

    /** Impuesto de compra según el selector: orden (2,5 %) o directa (0 %). */
    private int buyTaxBp() {
        if (buyTaxIndex < 1) {
            return Tax.ORDER_TAX_BP;
        }
        return Tax.DIRECT_TAX_BP;
    }

    /** Impuesto de venta total: base (premium o no) más el recargo de orden. */
    private int saleTaxBp() {
        int base = premium ? Tax.SALE_TAX_PREMIUM_BP : Tax.SALE_TAX_FREE_BP;
        int surcharge = sellTypeIndex > 0
                ? Tax.ORDER_TAX_BP : Tax.DIRECT_TAX_BP;
        long total = (long) base + (long) surcharge;
        if (total > BP_SCALE) {
            return (int) BP_SCALE;
        }
        return (int) total;
    }

    /** Recalcula todas las filas de resultado. Sin hilos ni E/S. */
    private void recalc() {
        if (profitView == null) {
            return;
        }
        updateSaleTaxLine();

        long quantity = TradeFormSupport.parseAmount(quantityInput);
        if (quantity < 1L) {
            quantity = 1L;
        }
        long buyPrice = TradeFormSupport.parseAmount(buyPriceInput);
        if (buyPrice < 0L) {
            buyPrice = 0L;
        }
        long sellPrice = TradeFormSupport.parseAmount(sellPriceInput);
        if (sellPrice < 0L) {
            sellPrice = 0L;
        }

        int saleBp = saleTaxBp();
        long unitCost = Tax.withTax(buyPrice, buyTaxBp());
        long unitNet = Tax.cleanReturn(sellPrice, saleBp);

        long costTotal = multiply(unitCost, quantity);
        long gross = multiply(sellPrice, quantity);
        long net = multiply(unitNet, quantity);
        long saleTax = (gross < 0L || net < 0L) ? -1L : gross - net;

        setMoney(costTotalView, costTotal);
        setMoney(grossView, gross);
        setMoney(saleTaxValueView, saleTax);
        setMoney(netView, net);

        boolean totalsValid = costTotal >= 0L && net >= 0L;
        if (!totalsValid) {
            setMuted(profitView, getString(R.string.calc_overflow));
            setMuted(unitProfitView, getString(R.string.calc_dash));
            setMuted(marginView, getString(R.string.calc_dash));
            setMuted(roiView, getString(R.string.calc_dash));
        } else {
            long profit = net - costTotal;
            long unitProfit = unitNet - unitCost;
            int color = getColor(profit >= 0L ? R.color.green : R.color.danger);

            profitView.setText(Ui.signed(profit));
            profitView.setTextColor(color);
            unitProfitView.setText(Ui.signed(unitProfit));
            unitProfitView.setTextColor(color);

            if (net > 0L) {
                setPercent(marginView, (double) profit * 100.0 / (double) net, color);
            } else {
                setMuted(marginView, getString(R.string.calc_dash));
            }
            if (costTotal > 0L) {
                setPercent(roiView, (double) profit * 100.0 / (double) costTotal, color);
            } else {
                setMuted(roiView, getString(R.string.calc_dash));
            }
        }

        setMoney(breakEvenView, breakEvenPrice(unitCost, saleBp));
    }

    /**
     * Precio de venta mínimo por unidad para no perder plata:
     * {@code ceil(costeUnitarioConTax * 10000 / (10000 - bpVenta))}.
     *
     * @return el precio, o -1 si no se puede representar
     */
    private static long breakEvenPrice(long unitCost, int saleBp) {
        long denominator = BP_SCALE - saleBp;
        if (denominator <= 0L || unitCost < 0L) {
            return -1L;
        }
        if (unitCost > Long.MAX_VALUE / BP_SCALE) {
            return -1L;
        }
        long numerator = unitCost * BP_SCALE;
        long price = numerator / denominator;
        if (numerator % denominator != 0L) {
            price++;
        }
        return price;
    }

    /** Línea informativa del impuesto de venta aplicable. */
    private void updateSaleTaxLine() {
        if (saleTaxView == null) {
            return;
        }
        int base = premium ? Tax.SALE_TAX_PREMIUM_BP : Tax.SALE_TAX_FREE_BP;
        boolean order = sellTypeIndex > 0;
        int surcharge = order ? Tax.ORDER_TAX_BP : Tax.DIRECT_TAX_BP;
        String baseText = getString(premium ? R.string.calc_base_premium : R.string.calc_base_free);
        String surchargeText = getString(order
                ? R.string.calc_surcharge_order : R.string.calc_surcharge_direct);
        saleTaxView.setText(getString(R.string.calc_sale_tax,
                percent(base + surcharge), baseText, surchargeText));
    }

    /** "6,5 %" a partir de puntos base, con una décima y el separador del idioma. */
    private String percent(int bp) {
        int tenths = bp / 10;
        // El separador decimal lo decide el idioma de la app: antes la coma se
        // escribía a mano y en inglés salía "6,5 %".
        String number = Ui.decimal(tenths / 10.0, 1, 1);
        return getString(R.string.calc_percent, number);
    }

    // ------------------------------------------------------------------
    // Pintado de valores
    // ------------------------------------------------------------------

    /** Importe en plata; un valor negativo aquí significa desbordamiento. */
    private void setMoney(TextView view, long amount) {
        if (view == null) {
            return;
        }
        if (amount < 0L) {
            view.setText(R.string.calc_overflow);
            view.setTextColor(getColor(R.color.text_muted));
        } else {
            view.setText(Ui.money(amount));
            view.setTextColor(getColor(R.color.text_primary));
        }
    }

    private void setMuted(TextView view, String text) {
        if (view == null) {
            return;
        }
        view.setText(text);
        view.setTextColor(getColor(R.color.text_muted));
    }

    private void setPercent(TextView view, double value, int color) {
        if (view == null) {
            return;
        }
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            setMuted(view, getString(R.string.calc_dash));
            return;
        }
        view.setText(getString(R.string.calc_percent, String.format(
                java.util.Locale.getDefault(), "%.1f", value)));
        view.setTextColor(color);
    }

    // ------------------------------------------------------------------
    // Utilidades
    // ------------------------------------------------------------------

    /** Pinta el texto de un desplegable con la opción activa. */
    private void paint(TextView value, String[] items, int index) {
        if (value == null) {
            return;
        }
        String text = items != null && index >= 0 && index < items.length ? items[index] : "";
        value.setText(text);
    }

    /** Texto visible del mercado de compra o de venta. */
    private String selectedMarket(boolean sell) {
        String[] items = sell ? sellMarketItems : buyMarketItems;
        int index = sell ? sellMarketIndex : buyMarketIndex;
        return items != null && index >= 0 && index < items.length ? items[index] : null;
    }

    private static void setEditText(EditText input, String text) {
        if (input == null) {
            return;
        }
        input.setText(text);
        input.setSelection(input.getText().length());
    }


    /* Calidad fija: la app trabaja con objetos de calidad Normal. */
    /* Selector de tier (1-8) o encantamiento (0-4) de la misma línea. */
    /*
     * Despliega la lista justo debajo de la fila. La fila vive en un
     * contenedor horizontal (valor + flecha), así que la lista se inserta en
     * el contenedor VERTICAL (la tarjeta): si se inserta en el horizontal
     * queda aplastada dentro de la fila y no se ve.
     */
    /** Proveedores que leen el campo en el momento de abrir. */
    private Dropdown.Items buyTaxOptions() {
        return new Dropdown.Items() {
            @Override
            public String[] get() {
                return buyTaxItems;
            }
        };
    }

    private Dropdown.Items sellTypeOptions() {
        return new Dropdown.Items() {
            @Override
            public String[] get() {
                return sellTypeItems;
            }
        };
    }

    private Dropdown.Items buyMarketOptions() {
        return new Dropdown.Items() {
            @Override
            public String[] get() {
                return buyMarketItems;
            }
        };
    }

    private Dropdown.Items sellMarketOptions() {
        return new Dropdown.Items() {
            @Override
            public String[] get() {
                return sellMarketItems;
            }
        };
    }

    /**
     * Engancha un selector a su fila: la lista se abre superpuesta debajo y no
     * empuja el formulario. Las opciones se piden al abrir, porque los arrays
     * se rellenan después de cablear.
     */
    private void wireInline(View row, final Dropdown.Items items,
                            final Dropdown.CurrentIndex current,
                            final Dropdown.OnPick pick) {
        Dropdown.attach(row, items, current, pick);
    }

    private void showVariantMenu(final boolean tierMenu, final View anchor) {
        if (itemId == null) {
            return;
        }
        final String[] labels;
        if (tierMenu) {
            labels = new String[8];
            for (int i = 0; i < labels.length; i++) {
                labels[i] = getString(R.string.filter_tier_value, i + 1);
            }
        } else {
            labels = new String[5];
            for (int i = 0; i < labels.length; i++) {
                labels[i] = getString(R.string.filter_enchant_value, i);
            }
        }
        // attachAndOpen y no attach: este método ya viene de un toque en el
        // campo, así que engancharlo sin abrirlo se comía el primer toque. La
        // lista y el índice se leen al abrir, para resaltar el tier o el
        // encantamiento que hay ahora mismo.
        Dropdown.attachAndOpen(anchor, new Dropdown.Items() {
            @Override
            public String[] get() {
                return labels;
            }
        }, new Dropdown.CurrentIndex() {
            @Override
            public int get() {
                return tierMenu ? itemTier - 1 : itemEnchant;
            }
        }, new Dropdown.OnPick() {
                    @Override
                    public void pick(int index) {
                        final int nextTier = tierMenu ? index + 1 : itemTier;
                        final int nextEnchant = tierMenu ? itemEnchant : index;
                        final Repository repo = repository;
                        if (repo == null || itemLineId == null) {
                            return;
                        }
                        // La consulta del catálogo va fuera del hilo principal.
                        final int token = ++variantToken;
                        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
                            @Override
                            public void run() {
                                final Item variant;
                                try {
                                    variant = repo.findVariant(itemLineId, nextTier, nextEnchant);
                                } catch (RuntimeException error) {
                                    return;
                                }
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (isFinishing() || isDestroyed()
                                                || token != variantToken) {
                                            return;
                                        }
                                        if (variant == null) {
                                            Ui.toast(CalculatorActivity.this,
                                                    R.string.calc_variant_missing);
                                            return;
                                        }
                                        applySelection(variant.id(),
                                                TradeFormSupport.safe(variant.name()));
                                        itemTier = nextTier;
                                        itemEnchant = nextEnchant;
                                        updateQualityChip();
                                    }
                                });
                            }
                        });
                    }
                });
    }

    private void updateQualityChip() {
        if (qualityView == null) {
            return;
        }
        String[] qualities = getResources().getStringArray(R.array.qualities);
        int q = Math.max(1, Math.min(qualities.length, itemQuality));
        qualityView.setText(getString(R.string.calc_quality_fmt, qualities[q - 1]));
        qualityView.setVisibility(itemId == null ? View.GONE : View.VISIBLE);
        if (tierView != null) {
            tierView.setText(getString(R.string.calc_tier_fmt, String.valueOf(itemTier)));
            tierView.setVisibility(itemId == null ? View.GONE : View.VISIBLE);
        }
        if (enchView != null) {
            enchView.setText(getString(R.string.calc_enchant_fmt, String.valueOf(itemEnchant)));
            enchView.setVisibility(itemId == null ? View.GONE : View.VISIBLE);
        }
    }

    private int selectedQuality() {
        return com.dsh.albiontracker.ui.QualityOf.clamp(itemQuality);
    }

    /** Producto con guarda de desbordamiento; -1 si no cabe en un {@code long}. */
    private static long multiply(long value, long quantity) {
        if (value < 0L || quantity < 0L) {
            return -1L;
        }
        if (value == 0L || quantity == 0L) {
            return 0L;
        }
        if (value > Long.MAX_VALUE / quantity) {
            return -1L;
        }
        return value * quantity;
    }
}

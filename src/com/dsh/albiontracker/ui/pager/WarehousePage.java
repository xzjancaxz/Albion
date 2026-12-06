package com.dsh.albiontracker.ui.pager;

import com.dsh.albiontracker.AppLog;

import android.app.Activity;
import android.app.Dialog;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.content.DialogInterface;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.data.Item;
import com.dsh.albiontracker.data.Repository;
import com.dsh.albiontracker.data.SellListing;
import com.dsh.albiontracker.data.Settings;
import com.dsh.albiontracker.data.Stock;
import com.dsh.albiontracker.data.Tax;
import com.dsh.albiontracker.ui.AppShell;
import com.dsh.albiontracker.ui.Dropdown;
import com.dsh.albiontracker.ui.Icons;
import com.dsh.albiontracker.ui.NewOrderSheet;
import com.dsh.albiontracker.ui.Ui;

import java.util.ArrayList;
import java.util.List;

/**
 * Página Almacén dentro del {@link PagerActivity} (9.4.0).
 *
 * <p>Solo existencias. El historial de ventas salió de esta pantalla: vive en
 * Operaciones y se llega con el enlace «Historial de ventas → Operaciones» del
 * pie ({@link AppShell#TAB_OPERATIONS}). Antes había dos listas con scroll
 * propio (existencias e historial); ahora una sola, así que la tarjeta ocupa
 * todo el alto disponible.</p>
 *
 * <p>La cabecera filtra por ciudad («Todas las ciudades»), resume el stock
 * («N objetos · coste X») y deja fijar la ciudad de referencia con «Cambiar
 * ciudad»: es la ciudad cuyos precios valoran el stock y la que se precarga al
 * vender y al publicar una orden.</p>
 *
 * <p>Cada fila de existencias ofrece las acciones de la 9.4.0: <b>Vender</b>
 * (venta directa, que también se abre tocando la fila), <b>Poner en venta</b>
 * (orden con la tasa de publicación del 2,5 % calculada por la app) y <b>Mover
 * a ciudad</b>. Todo el trabajo de base de datos pasa por
 * {@link com.dsh.albiontracker.ui.DataThread}; la vista solo se toca en el hilo
 * de interfaz y después de comprobar que el fragmento sigue vivo
 * ({@link ListRowSupport#alive}).</p>
 */
public final class WarehousePage extends BasePage {

    /** Ciudad de referencia por defecto para valorar el stock. */
    private static final String DEFAULT_CITY = "Caerleon";

    /** Resolución de descarga del icono de fila (40dp). */
    private static final int ICON_PX = 96;

    /** Fila de existencias ({@code item_warehouse_stock.xml}). */
    private static final int TYPE_STOCK = 1;
    /** Aviso de almacén vacío. */
    private static final int TYPE_STOCK_EMPTY = 2;

    private static final String STATE_MARKET = "warehouse.market";
    private static final String STATE_CITY = "warehouse.city";

    private Repository repository;
    /** Raíz de la página: los snackbars se muestran sobre ella. */
    private View pageRoot;
    private Settings settings;
    private String[] qualities;

    /** Lista de existencias y su adaptador. */
    private RecyclerView stockList;
    private WarehouseAdapter stockAdapter;
    /** Cabecera inflada una vez (no se recicla: no es una fila de la lista). */
    private View headerView;
    /** Contador de lotes de la lista, en el título de la tarjeta. */
    private TextView lotCountView;

    /** Opciones del filtro: «Todas las ciudades» + las siete de almacenamiento. */
    private String[] marketOptions;

    /** Claves canónicas de mercado, en el mismo orden que {@link #marketOptions} sin «Todas». */
    private String[] marketKeys = new String[0];

    /** Existencias de la vista actual, ya filtradas por mercado. */
    private final ArrayList<StockRow> rows = new ArrayList<StockRow>();
    /** Valor invertido en {@link #rows}, para el resumen de la cabecera. */
    private long stockTotalValue;
    /** Ya llegó al menos una carga de existencias (evita el aviso prematuro). */
    private boolean stockLoaded;
    /** Ya se hizo el fundido de entrada de la lista (una vez por vista). */
    private boolean listAnimated;

    /** null = todos los mercados. */
    private String marketFilter;
    /** Ciudad cuyos precios valoran el stock y precargan los diálogos. */
    private String referenceCity = DEFAULT_CITY;
    private boolean premium;
    private int loadToken;

    /** Diálogos abiertos (se cierran con la vista). */
    private Dialog saleDialog;
    private Dialog listingDialog;
    private Dialog moveDialog;
    private AlertDialog confirmDialog;

    /** Evita confirmar dos operaciones a la vez desde el mismo diálogo. */
    private boolean saleInProgress;
    private boolean listingInProgress;
    private boolean moveInProgress;
    /** Hay una lectura de stock en vuelo para la hoja de mover (evita dos hojas). */
    private boolean moveLoading;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        final View root = inflater.inflate(R.layout.activity_warehouse, container, false);
        pageRoot = root;

        // El pager ya pinta la barra superior de la app: la del layout sobra.
        ListRowSupport.hideAppbar(root);

        final Activity activity = getActivity();
        if (activity == null) {
            return root;
        }
        repository = new Repository(activity);
        settings = new Settings(activity);
        qualities = getResources().getStringArray(R.array.qualities);

        if (savedInstanceState != null) {
            marketFilter = savedInstanceState.getString(STATE_MARKET);
            String city = savedInstanceState.getString(STATE_CITY);
            if (city != null && city.length() > 0) {
                referenceCity = city;
            }
        }

        // Las siete ciudades de almacenamiento salen de R.array.markets. El
        // Mercado Negro (que está en Caerleon) ya no se ofrece en el filtro:
        // sus lotes se siguen viendo con «Todas las ciudades».
        String[] cityLabels = loadMarketOptions();
        marketOptions = new String[cityLabels.length + 1];
        marketOptions[0] = getString(R.string.ops_wh_all_cities);
        System.arraycopy(cityLabels, 0, marketOptions, 1, cityLabels.length);
        marketFilter = knownCity(marketFilter);
        if (knownCity(referenceCity) == null) {
            referenceCity = cityLabels.length > 0 ? cityLabels[0] : DEFAULT_CITY;
        }

        ViewGroup headerBox = (ViewGroup) root.findViewById(R.id.wh_header);
        headerView = inflater.inflate(R.layout.item_warehouse_head, headerBox, false);
        headerBox.addView(headerView);
        lotCountView = (TextView) root.findViewById(R.id.wh_lot_count);
        stockList = (RecyclerView) root.findViewById(R.id.wh_stock_list);
        stockList.setLayoutManager(new LinearLayoutManager(activity));
        stockAdapter = new WarehouseAdapter(inflater);
        stockList.setAdapter(stockAdapter);

        wireHeader();
        wireOpsLink(root);
        bindHeader();
        return root;
    }

    @Override
    public void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString(STATE_MARKET, marketFilter);
        out.putString(STATE_CITY, referenceCity);
    }

    @Override
    public void onDestroyView() {
        if (repository != null) {
            try {
                repository.close();
            } catch (RuntimeException error) {
                AppLog.failure("WarehousePage", "WarehousePage#onDestroyView", error);
                // La vista ya no está: no hay dónde mostrar el aviso.
            }
            repository = null;
        }
        // Un diálogo vivo sobre una vista destruida filtra la ventana.
        if (saleDialog != null) {
            saleDialog.dismiss();
            saleDialog = null;
        }
        if (listingDialog != null) {
            listingDialog.dismiss();
            listingDialog = null;
        }
        if (moveDialog != null) {
            moveDialog.dismiss();
            moveDialog = null;
        }
        // La confirmación de borrado se abre sobre el diálogo de venta.
        if (confirmDialog != null) {
            confirmDialog.dismiss();
            confirmDialog = null;
        }
        settings = null;
        pageRoot = null;
        stockList = null;
        stockAdapter = null;
        headerView = null;
        lotCountView = null;
        marketOptions = null;
        qualities = null;
        saleInProgress = false;
        listingInProgress = false;
        moveInProgress = false;
        moveLoading = false;
        // Vista nueva: el fundido de entrada vuelve a hacerse una vez.
        listAnimated = false;
        super.onDestroyView();
    }

    // ------------------------------------------------------------------
    // Cabecera: filtro de ciudad, resumen y ciudad de referencia
    // ------------------------------------------------------------------

    /** Engancha el filtro por ciudad y el selector de la ciudad de referencia. */
    private void wireHeader() {
        if (headerView == null) {
            return;
        }
        final View filter = headerView.findViewById(R.id.stock_filter);
        if (filter != null) {
            filter.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    showMarketMenu(view);
                }
            });
        }

        final View changeCity = headerView.findViewById(R.id.wh_change_city);
        if (changeCity != null) {
            changeCity.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    showCityMenu(view);
                }
            });
        }
    }

    /** Menú del filtro: «Todas las ciudades» + las siete de almacenamiento. */
    private void showMarketMenu(View field) {
        final String[] options = marketOptions;
        if (options == null || options.length == 0) {
            return;
        }
        Dropdown.attachAndOpen(field, new Dropdown.Items() {
            @Override
            public String[] get() {
                return options;
            }
        }, new Dropdown.CurrentIndex() {
            @Override
            public int get() {
                return filterIndex();
            }
        }, new Dropdown.OnPick() {
            @Override
            public void pick(int index) {
                String next = index <= 0 || marketKeys == null
                        || index > marketKeys.length
                        ? null : marketKeys[index - 1];
                if (next == null ? marketFilter == null
                        : next.equals(marketFilter)) {
                    return;
                }
                marketFilter = next;
                reload();
                bindHeader();
            }
        });
    }

    /** Menú de la ciudad de referencia, sin Mercado Negro. */
    private void showCityMenu(View field) {
        final String[] options = cityOptions();
        if (options.length == 0) {
            return;
        }
        Dropdown.attachAndOpen(field, options, cityIndex(referenceCity),
                new Dropdown.OnPick() {
                    @Override
                    public void pick(int index) {
                        if (marketKeys == null || index < 0
                                || index >= marketKeys.length) {
                            return;
                        }
                        String next = marketKeys[index];
                        if (next.equals(referenceCity)) {
                            return;
                        }
                        referenceCity = next;
                        bindHeader();
                        reload();
                    }
                });
    }

    /** Abre la hoja reutilizable de Nueva orden sobre esta página. */
    private void openNewOrder() {
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        NewOrderSheet.show(activity, pageRoot, new Runnable() {
            @Override
            public void run() {
                reload();
            }
        });
    }

    /** Índice de «Todas»/mercado activo dentro de {@link #marketOptions}. */
    private int filterIndex() {
        if (marketFilter == null || marketKeys == null) {
            return 0;
        }
        for (int i = 0; i < marketKeys.length; i++) {
            if (marketFilter.equals(marketKeys[i])) {
                return i + 1;
            }
        }
        return 0;
    }

    /** Salta a Operaciones con el mecanismo del pager (misma página, no Activity). */
    private void wireOpsLink(View root) {
        View link = root == null ? null : root.findViewById(R.id.wh_ops_link);
        if (link == null) {
            return;
        }
        link.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View clicked) {
                Activity activity = getActivity();
                if (!ListRowSupport.alive(WarehousePage.this) || activity == null) {
                    return;
                }
                if (activity instanceof PagerActivity) {
                    ((PagerActivity) activity).showSection(AppShell.TAB_OPERATIONS);
                }
            }
        });
    }

    /**
     * Ciudades del filtro desde {@code R.array.markets}: las siete de
     * almacenamiento, sin Mercado Negro.
     *
     * @return los nombres visibles, en el orden de {@link #marketKeys}
     */
    private String[] loadMarketOptions() {
        marketKeys = getResources().getStringArray(R.array.markets);
        final String[] labels = new String[marketKeys.length];
        for (int i = 0; i < marketKeys.length; i++) {
            labels[i] = marketLabel(marketKeys[i]);
        }
        return labels;
    }

    /** Nombres visibles de las ciudades, sin el comodín «Todas». */
    private String[] cityOptions() {
        final String[] keys = marketKeys;
        if (keys == null) {
            return new String[0];
        }
        final String[] labels = new String[keys.length];
        for (int i = 0; i < keys.length; i++) {
            labels[i] = marketLabel(keys[i]);
        }
        return labels;
    }

    /** Devuelve la ciudad si está en la lista, o {@code null} si no. */
    private String knownCity(String city) {
        if (city == null) {
            return null;
        }
        for (int i = 0; i < marketKeys.length; i++) {
            if (city.equals(marketKeys[i])) {
                return city;
            }
        }
        return null;
    }

    /** Posición de una ciudad en {@link #marketKeys}, o 0 si no está. */
    private int cityIndex(String city) {
        final String[] keys = marketKeys;
        if (keys == null) {
            return 0;
        }
        final String label = marketLabel(city);
        for (int i = 0; i < keys.length; i++) {
            if (label.equals(marketLabel(keys[i]))) {
                return i;
            }
        }
        return 0;
    }

    /** Nombre visible del mercado: traduce el Mercado Negro, el resto se mantiene. */
    private String marketLabel(String key) {
        if (key == null) {
            return null;
        }
        if (Repository.MARKET_BLACK.equals(key)) {
            return getString(R.string.market_black);
        }
        return key;
    }

    /** Vuelca el estado en la cabecera (filtro, resumen y contador de lotes). */
    private void bindHeader() {
        if (headerView == null) {
            return;
        }
        final TextView filterValue = (TextView) headerView.findViewById(R.id.stock_filter_value);
        if (filterValue != null) {
            final String[] options = marketOptions;
            final String label;
            if (options == null || options.length == 0) {
                label = "";
            } else {
                int index = ListRowSupport.marketIndex(options, marketLabel(marketFilter));
                label = options[index];
            }
            if (!label.contentEquals(filterValue.getText())) {
                filterValue.setText(label);
            }
        }
        final TextView summary = (TextView) headerView.findViewById(R.id.wh_summary);
        if (summary != null) {
            if (stockLoaded) {
                summary.setText(getString(R.string.ops_wh_summary, rows.size(),
                        Ui.money(stockTotalValue)));
            } else {
                summary.setText(R.string.main_placeholder);
            }
        }
        // El selector de ciudad muestra el valor actual de la ciudad de
        // referencia, igual que un campo más de la cabecera.
        final TextView cityValue = (TextView) headerView.findViewById(R.id.wh_city_value);
        if (cityValue != null) {
            final String label = marketLabel(referenceCity);
            final String shown = label == null || label.length() == 0
                    ? getString(R.string.main_placeholder) : label;
            if (!shown.contentEquals(cityValue.getText())) {
                cityValue.setText(shown);
            }
        }
        if (lotCountView != null) {
            if (stockLoaded) {
                lotCountView.setText(String.valueOf(rows.size()));
            } else {
                lotCountView.setText(R.string.main_placeholder);
            }
        }
    }

    // ------------------------------------------------------------------
    // Carga del stock
    // ------------------------------------------------------------------

    /** Al volver a esta página se releen las existencias: otra pantalla pudo cambiarlas. */
    @Override
    protected void onPageEnter() {
        reload();
    }

    private void reload() {
        final Repository repo = repository;
        final Settings prefs = settings;
        final Activity activity = getActivity();
        if (repo == null || prefs == null || activity == null) {
            return;
        }
        final int token = loadToken + 1;
        loadToken = token;
        final String market = marketFilter;
        final String city = referenceCity;
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                final ArrayList<StockRow> computed = new ArrayList<StockRow>();
                final boolean isPremium;
                try {
                    isPremium = prefs.isPremium();
                    List<Stock> list = repo.listStock(market);
                    if (list != null && !list.isEmpty()) {
                        // Lotes de consultas en vez del patrón N+1 (dos
                        // consultas por fila): objetos y precios de la ciudad
                        // de referencia se leen por tandas por cada calidad.
                        java.util.ArrayList<String> ids = new java.util.ArrayList<String>();
                        for (int i = 0; i < list.size(); i++) {
                            Stock stock = list.get(i);
                            if (stock != null) {
                                ids.add(stock.itemId());
                            }
                        }
                        java.util.Map<String, Item> items = repo.itemsFor(ids);
                        java.util.Map<String, Long> prices = new java.util.HashMap<String, Long>();
                        for (int q = 1; q <= 5; q++) {
                            java.util.ArrayList<String> ofQuality =
                                    new java.util.ArrayList<String>();
                            for (int i = 0; i < list.size(); i++) {
                                Stock stock = list.get(i);
                                if (stock != null && stock.quality() == q) {
                                    ofQuality.add(stock.itemId());
                                }
                            }
                            if (!ofQuality.isEmpty()) {
                                java.util.Map<String, Long> batch =
                                        repo.pricesFor(city, q, ofQuality);
                                if (batch != null) {
                                    // La clave lleva la calidad: el mismo objeto
                                    // puede estar en varios lotes con calidades
                                    // distintas y cada precio es el suyo.
                                    java.util.Iterator<java.util.Map.Entry<String, Long>> it =
                                            batch.entrySet().iterator();
                                    while (it.hasNext()) {
                                        java.util.Map.Entry<String, Long> entry = it.next();
                                        prices.put(entry.getKey() + "@" + q,
                                                entry.getValue());
                                    }
                                }
                            }
                        }
                        for (int i = 0; i < list.size(); i++) {
                            Stock stock = list.get(i);
                            if (stock == null) {
                                continue;
                            }
                            Long price = prices.get(stock.itemId() + "@" + stock.quality());
                            long referencePrice = price == null ? 0L : price.longValue();
                            Item item = items.get(stock.itemId());
                            boolean noBlackMarket = item != null && !item.isBlackMarket();
                            StockRow row = new StockRow(stock, referencePrice, noBlackMarket);
                            recalcRow(row, isPremium);
                            computed.add(row);
                        }
                    }
                } catch (RuntimeException error) {
                    ListRowSupport.toastStorage(WarehousePage.this);
                    return;
                }
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!ListRowSupport.alive(WarehousePage.this) || token != loadToken) {
                            return;
                        }
                        premium = isPremium;
                        render(computed);
                    }
                });
            }
        });
    }

    private void render(ArrayList<StockRow> data) {
        final WarehouseAdapter target = stockAdapter;
        if (target == null) {
            return;
        }
        rows.clear();
        rows.addAll(data);
        stockTotalValue = headerValue(data);
        stockLoaded = true;
        bindHeader();
        target.notifyDataSetChanged();
        if (!listAnimated && !rows.isEmpty()) {
            animateListOnce();
        }
    }

    /** Valor del stock visible: coste con impuesto de todas las unidades. */
    private static long headerValue(ArrayList<StockRow> data) {
        long value = 0L;
        for (int i = 0; i < data.size(); i++) {
            StockRow row = data.get(i);
            value += row.stock.priceWithTax() * (long) row.stock.quantity();
        }
        return value;
    }

    /**
     * Fundido de entrada de la lista completa: una sola animación por carga,
     * aplicada al {@link RecyclerView}, nunca fila a fila.
     */
    private void animateListOnce() {
        if (stockList == null) {
            return;
        }
        listAnimated = true;
        android.view.animation.AlphaAnimation fade =
                new android.view.animation.AlphaAnimation(0f, 1f);
        fade.setDuration(150L);
        stockList.startAnimation(fade);
    }

    /**
     * Recalcula la ganancia estimada de la fila con el impuesto de la venta
     * directa. Sin precio en la ciudad de referencia no hay comparación: la
     * fila muestra "—" y aporta 0.
     */
    private static void recalcRow(StockRow row, boolean isPremium) {
        if (!row.hasPrice) {
            row.unit = 0L;
            row.total = 0L;
            return;
        }
        row.unit = Tax.unitProfit(row.referencePrice, SellListing.saleTaxBp(isPremium),
                row.stock.priceWithTax());
        row.total = row.unit * (long) row.stock.quantity();
    }

    // ------------------------------------------------------------------
    // Hoja «Vender» (venta directa)
    // ------------------------------------------------------------------

    /**
     * Hoja inferior de venta directa. Ficha del objeto, unidades con − / + y
     * «todo», precio con atajos y desglose bruto / impuesto / ganancia en
     * vivo. «Eliminar» queda al pie, separado de la venta y con confirmación.
     */
    private void showSaleDialog(final StockRow row) {
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        saleInProgress = false;
        final View content = LayoutInflater.from(activity)
                .inflate(R.layout.dialog_stock, null);

        final EditText quantityInput = (EditText) content.findViewById(R.id.dialog_quantity);
        final EditText priceInput = (EditText) content.findViewById(R.id.dialog_price);
        final TextView grossView = (TextView) content.findViewById(R.id.dlg_sale_gross);
        final TextView taxView = (TextView) content.findViewById(R.id.dlg_sale_tax);
        final TextView profitView = (TextView) content.findViewById(R.id.dlg_sale_profit);
        final Button sellButton = (Button) content.findViewById(R.id.dialog_sell);
        final Button cancelButton = (Button) content.findViewById(R.id.dlg_sale_cancel);
        final TextView deleteButton = (TextView) content.findViewById(R.id.dialog_delete);
        final ImageView icon = (ImageView) content.findViewById(R.id.dlg_item_icon);
        final TextView nameView = (TextView) content.findViewById(R.id.dlg_item_name);
        final TextView metaView = (TextView) content.findViewById(R.id.dlg_item_meta);
        final TextView quantityBadge = (TextView) content.findViewById(R.id.dlg_item_qty);
        final TextView allChip = (TextView) content.findViewById(R.id.dlg_sale_qty_all);
        final TextView oneChip = (TextView) content.findViewById(R.id.dlg_sale_qty_one);
        final View priceChipsRow = content.findViewById(R.id.dlg_sale_price_chips);
        final TextView[] priceChips = {
                (TextView) content.findViewById(R.id.dlg_sale_price_low),
                (TextView) content.findViewById(R.id.dlg_sale_price_market),
                (TextView) content.findViewById(R.id.dlg_sale_price_high)
        };

        final int stockQuantity = row.stock.quantity();
        Icons.load(icon, row.stock.itemId(), ICON_PX, row.stock.quality());
        nameView.setText(row.stock.itemName());
        metaView.setText(getString(R.string.wh_sale_item_meta, row.stock.quality(),
                marketLabel(row.stock.market()), Ui.money(row.stock.priceWithTax())));
        quantityBadge.setText(getString(R.string.qty_units, stockQuantity));

        final long[] quantityChipValues = {stockQuantity, 1L};
        final TextView[] quantityChips = {allChip, oneChip};
        allChip.setText(getString(R.string.qty_chip_all, stockQuantity));
        oneChip.setVisibility(stockQuantity > 1 ? View.VISIBLE : View.GONE);

        final long[] priceChipValues = {
                SellListing.pricePercent(row.referencePrice, 95),
                row.referencePrice,
                SellListing.pricePercent(row.referencePrice, 105)
        };
        // Sin precio de la ciudad de referencia no hay atajos que ofrecer.
        priceChipsRow.setVisibility(row.hasPrice ? View.VISIBLE : View.GONE);

        quantityInput.setHint(getString(R.string.wh_quantity_hint, stockQuantity));
        FormKit.setValue(quantityInput, stockQuantity);
        FormKit.setValue(priceInput, row.referencePrice);

        final Dialog dialog = new BottomSheetDialog(activity);
        saleDialog = dialog;
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                saleInProgress = false;
                if (saleDialog == dialog) {
                    saleDialog = null;
                }
            }
        });

        FormKit.OnAmount refresh = new FormKit.OnAmount() {
            @Override
            public void changed(long value) {
                refreshSaleSummary(quantityInput, priceInput, grossView, taxView, profitView,
                        quantityChips, quantityChipValues, priceChips, priceChipValues, row);
            }
        };
        FormKit.watch(quantityInput, refresh);
        FormKit.watch(priceInput, refresh);
        FormKit.stepper(quantityInput, content.findViewById(R.id.dlg_sale_qty_minus),
                content.findViewById(R.id.dlg_sale_qty_plus), 1L, 1L, stockQuantity);
        FormKit.stepper(priceInput, content.findViewById(R.id.dlg_sale_price_minus),
                content.findViewById(R.id.dlg_sale_price_plus), 1L, 0L, FormKit.MAX_AMOUNT);

        allChip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                FormKit.setValue(quantityInput, stockQuantity);
            }
        });
        oneChip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                FormKit.setValue(quantityInput, 1L);
            }
        });
        priceChips[0].setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                FormKit.setValue(priceInput, priceChipValues[0]);
            }
        });
        priceChips[1].setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                FormKit.setValue(priceInput, priceChipValues[1]);
            }
        });
        priceChips[2].setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                FormKit.setValue(priceInput, priceChipValues[2]);
            }
        });
        cancelButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                dialog.dismiss();
            }
        });
        sellButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                submitSale(dialog, row, quantityInput, priceInput, sellButton,
                        deleteButton, cancelButton);
            }
        });
        deleteButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                confirmDelete(dialog, row, sellButton, deleteButton);
            }
        });

        dialog.setContentView(content);
        refreshSaleSummary(quantityInput, priceInput, grossView, taxView, profitView,
                quantityChips, quantityChipValues, priceChips, priceChipValues, row);
        dialog.show();
    }

    /**
     * Desglose en vivo de la venta: bruto, impuesto y ganancia neta (en rojo
     * cuando la operación pierde dinero).
     */
    private void refreshSaleSummary(EditText quantityInput, EditText priceInput,
                                    TextView grossView, TextView taxView, TextView profitView,
                                    TextView[] quantityChips, long[] quantityChipValues,
                                    TextView[] priceChips, long[] priceChipValues,
                                    StockRow row) {
        long quantity = FormKit.value(quantityInput);
        long price = FormKit.value(priceInput);
        long safeQuantity = quantity < 0L ? 0L : quantity;
        if (safeQuantity > Integer.MAX_VALUE) {
            safeQuantity = Integer.MAX_VALUE;
        }
        long safePrice = price < 0L ? 0L : price;
        int units = (int) safeQuantity;
        int taxBp = SellListing.saleTaxBp(premium);
        long gross = SellListing.orderValue(units, safePrice);
        long tax = SellListing.saleTax(units, safePrice, taxBp);
        long profit = SellListing.netProfit(units, safePrice, taxBp,
                row.stock.priceWithTax());
        if (grossView != null) {
            grossView.setText(Ui.money(gross));
        }
        if (taxView != null) {
            taxView.setText(Ui.money(tax));
        }
        if (profitView != null) {
            profitView.setText(Ui.signed(profit));
            profitView.setTextColor(color(profit < 0L ? R.color.danger : R.color.gain));
        }
        FormKit.markChips(quantityChips, quantityChipValues, quantity);
        FormKit.markChips(priceChips, priceChipValues, safePrice);
    }

    private void submitSale(final Dialog dialog, final StockRow row,
                            EditText quantityInput, EditText priceInput,
                            final Button sellButton, final TextView deleteButton,
                            final Button cancelButton) {
        final Activity activity = getActivity();
        if (activity == null || saleInProgress) {
            return;
        }
        final long requested = ListRowSupport.parseAmount(quantityInput);
        if (requested < 1L || requested > row.stock.quantity()) {
            Ui.toast(activity, R.string.wh_error_quantity);
            return;
        }
        long price = ListRowSupport.parseAmount(priceInput);
        // Un precio de venta de 0 no es una venta: deja el lote "vendido" con
        // beneficio falso. El campo se precarga con el precio de referencia,
        // que es 0 cuando el objeto no tiene precio.
        if (price <= 0L) {
            Ui.toast(activity, R.string.wh_error_price);
            return;
        }
        final int quantity = (int) requested;
        final long salePrice = price;
        final int saleBp = SellListing.saleTaxBp(premium);
        final String city = referenceCity;

        final Repository repo = repository;
        if (repo == null) {
            Ui.toast(activity, R.string.err_storage);
            return;
        }

        saleInProgress = true;
        sellButton.setEnabled(false);
        cancelButton.setEnabled(false);
        deleteButton.setEnabled(false);
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                boolean ok;
                try {
                    repo.sellStock(row.stock.id(), quantity, city, salePrice, saleBp);
                    ok = true;
                } catch (RuntimeException error) {
                    ok = false;
                }
                final boolean success = ok;
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!ListRowSupport.alive(WarehousePage.this)) {
                            return;
                        }
                        if (success) {
                            saleInProgress = false;
                            dialog.dismiss();
                            Ui.snackbar(pageRoot, R.string.wh_sold, 0, null);
                            reload();
                        } else {
                            saleInProgress = false;
                            sellButton.setEnabled(true);
                            cancelButton.setEnabled(true);
                            deleteButton.setEnabled(true);
                            Ui.toast(activity, R.string.err_storage);
                        }
                    }
                });
            }
        });
    }

    /** Confirmación propia del borrado: ya no comparte espacio con la venta. */
    private void confirmDelete(final Dialog saleDialog, final StockRow row,
                               final Button sellButton, final TextView deleteButton) {
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        confirmDialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.wh_delete_title)
                .setMessage(R.string.wh_delete_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface confirm, int which) {
                        deleteStock(saleDialog, row, sellButton, deleteButton);
                    }
                })
                .show();
    }

    private void deleteStock(final Dialog saleDialog, final StockRow row,
                             final Button sellButton, final TextView deleteButton) {
        final Activity activity = getActivity();
        final Repository repo = repository;
        if (activity == null) {
            return;
        }
        if (repo == null) {
            Ui.toast(activity, R.string.err_storage);
            return;
        }
        sellButton.setEnabled(false);
        deleteButton.setEnabled(false);
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                boolean ok;
                try {
                    repo.deleteStock(row.stock.id());
                    ok = true;
                } catch (RuntimeException error) {
                    ok = false;
                }
                final boolean success = ok;
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!ListRowSupport.alive(WarehousePage.this)) {
                            return;
                        }
                        if (success) {
                            saleDialog.dismiss();
                            Ui.snackbar(pageRoot, R.string.wh_deleted, 0, null);
                            reload();
                        } else {
                            sellButton.setEnabled(true);
                            deleteButton.setEnabled(true);
                            Ui.toast(activity, R.string.err_storage);
                        }
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------------
    // Hoja «Poner en venta» (orden de venta con tasa)
    // ------------------------------------------------------------------

    /**
     * Hoja inferior de publicación: ficha del objeto, unidades, precio con
     * atajos y el resumen en vivo de la tasa de publicación y de lo que se
     * recibe si la orden se vende entera.
     */
    private void showListingDialog(final StockRow row) {
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        listingInProgress = false;
        final View content = LayoutInflater.from(activity)
                .inflate(R.layout.dialog_warehouse_listing, null);

        final EditText quantityInput =
                (EditText) content.findViewById(R.id.listing_quantity);
        final EditText priceInput = (EditText) content.findViewById(R.id.listing_price);
        final TextView feeView = (TextView) content.findViewById(R.id.listing_fee);
        final TextView receiveView = (TextView) content.findViewById(R.id.listing_receive);
        final Button okButton = (Button) content.findViewById(R.id.listing_ok);
        final Button cancelButton = (Button) content.findViewById(R.id.listing_cancel);
        final ImageView icon = (ImageView) content.findViewById(R.id.listing_item_icon);
        final TextView nameView = (TextView) content.findViewById(R.id.listing_item_name);
        final TextView metaView = (TextView) content.findViewById(R.id.listing_item_meta);
        final TextView quantityBadge = (TextView) content.findViewById(R.id.listing_item_qty);
        final TextView allChip = (TextView) content.findViewById(R.id.listing_qty_all);
        final TextView oneChip = (TextView) content.findViewById(R.id.listing_qty_one);
        final View priceChipsRow = content.findViewById(R.id.listing_price_chips);
        final TextView[] priceChips = {
                (TextView) content.findViewById(R.id.listing_price_low),
                (TextView) content.findViewById(R.id.listing_price_market),
                (TextView) content.findViewById(R.id.listing_price_high)
        };

        final int stockQuantity = row.stock.quantity();
        Icons.load(icon, row.stock.itemId(), ICON_PX, row.stock.quality());
        nameView.setText(row.stock.itemName());
        metaView.setText(getString(R.string.wh_list_item_meta, row.stock.quality(),
                marketLabel(row.stock.market()), Ui.money(row.stock.priceWithTax())));
        quantityBadge.setText(getString(R.string.qty_units, stockQuantity));

        final long[] quantityChipValues = {stockQuantity, 1L};
        final TextView[] quantityChips = {allChip, oneChip};
        allChip.setText(getString(R.string.qty_chip_all, stockQuantity));
        oneChip.setVisibility(stockQuantity > 1 ? View.VISIBLE : View.GONE);

        final long[] priceChipValues = {
                SellListing.pricePercent(row.referencePrice, 95),
                row.referencePrice,
                SellListing.pricePercent(row.referencePrice, 105)
        };
        priceChipsRow.setVisibility(row.hasPrice ? View.VISIBLE : View.GONE);

        quantityInput.setHint(getString(R.string.wh_quantity_hint, stockQuantity));
        FormKit.setValue(quantityInput, stockQuantity > 0 ? 1L : 0L);
        FormKit.setValue(priceInput, row.referencePrice);

        final Dialog dialog = new BottomSheetDialog(activity);
        listingDialog = dialog;
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                listingInProgress = false;
                if (listingDialog == dialog) {
                    listingDialog = null;
                }
            }
        });

        FormKit.OnAmount refresh = new FormKit.OnAmount() {
            @Override
            public void changed(long value) {
                refreshListingSummary(quantityInput, priceInput, feeView, receiveView,
                        quantityChips, quantityChipValues, priceChips, priceChipValues);
            }
        };
        FormKit.watch(quantityInput, refresh);
        FormKit.watch(priceInput, refresh);
        FormKit.stepper(quantityInput, content.findViewById(R.id.listing_qty_minus),
                content.findViewById(R.id.listing_qty_plus), 1L, 1L, stockQuantity);
        FormKit.stepper(priceInput, content.findViewById(R.id.listing_price_minus),
                content.findViewById(R.id.listing_price_plus), 1L, 0L, FormKit.MAX_AMOUNT);

        allChip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                FormKit.setValue(quantityInput, stockQuantity);
            }
        });
        oneChip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                FormKit.setValue(quantityInput, 1L);
            }
        });
        priceChips[0].setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                FormKit.setValue(priceInput, priceChipValues[0]);
            }
        });
        priceChips[1].setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                FormKit.setValue(priceInput, priceChipValues[1]);
            }
        });
        priceChips[2].setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                FormKit.setValue(priceInput, priceChipValues[2]);
            }
        });
        cancelButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                dialog.dismiss();
            }
        });
        okButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                submitListing(dialog, row, quantityInput, priceInput, okButton, cancelButton);
            }
        });

        dialog.setContentView(content);
        refreshListingSummary(quantityInput, priceInput, feeView, receiveView,
                quantityChips, quantityChipValues, priceChips, priceChipValues);
        dialog.show();
    }

    /**
     * Resumen en vivo de «Poner en venta»: la tasa de publicación (2,5 %) y
     * lo que recibe el jugador si la orden se vende entera.
     */
    private void refreshListingSummary(EditText quantityInput, EditText priceInput,
                                       TextView feeView, TextView receiveView,
                                       TextView[] quantityChips, long[] quantityChipValues,
                                       TextView[] priceChips, long[] priceChipValues) {
        long units = FormKit.value(quantityInput);
        long price = FormKit.value(priceInput);
        long safeUnits = units < 0L ? 0L : units;
        if (safeUnits > Integer.MAX_VALUE) {
            safeUnits = Integer.MAX_VALUE;
        }
        long safePrice = price < 0L ? 0L : price;
        int quantity = (int) safeUnits;
        long fee = quantity > 0 && safePrice > 0L
                ? SellListing.publicationFee(quantity, safePrice) : 0L;
        long proceeds = SellListing.listingProceeds(quantity, safePrice);
        if (feeView != null) {
            feeView.setText(getString(R.string.ops_wh_list_fee, Ui.money(fee)));
        }
        if (receiveView != null) {
            receiveView.setText(getString(R.string.ops_wh_list_receive,
                    Ui.money(proceeds)));
        }
        FormKit.markChips(quantityChips, quantityChipValues, units);
        FormKit.markChips(priceChips, priceChipValues, safePrice);
    }

    private void submitListing(final Dialog dialog, final StockRow row,
                               EditText quantityInput, EditText priceInput,
                               final Button okButton, final Button cancelButton) {
        final Activity activity = getActivity();
        if (activity == null || listingInProgress) {
            return;
        }
        long requested = ListRowSupport.parseAmount(quantityInput);
        if (requested > Integer.MAX_VALUE) {
            requested = Integer.MAX_VALUE;
        }
        final int units = (int) requested;
        if (!SellListing.validUnits(units, row.stock.quantity())) {
            Ui.toast(activity, R.string.ops_wh_list_err_qty);
            return;
        }
        long price = ListRowSupport.parseAmount(priceInput);
        if (!SellListing.validPrice(price)) {
            Ui.toast(activity, R.string.ops_wh_list_err_price);
            return;
        }
        final long unitPrice = price;

        final Repository repo = repository;
        if (repo == null) {
            Ui.toast(activity, R.string.err_storage);
            return;
        }

        listingInProgress = true;
        okButton.setEnabled(false);
        cancelButton.setEnabled(false);
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                boolean ok;
                try {
                    repo.publishSellOrder(row.stock.id(), units, unitPrice, premium);
                    ok = true;
                } catch (RuntimeException error) {
                    ok = false;
                }
                final boolean success = ok;
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!ListRowSupport.alive(WarehousePage.this)) {
                            return;
                        }
                        if (success) {
                            listingInProgress = false;
                            dialog.dismiss();
                            Ui.snackbar(pageRoot, R.string.ops_wh_list_ok, 0, null);
                            reload();
                        } else {
                            listingInProgress = false;
                            okButton.setEnabled(true);
                            cancelButton.setEnabled(true);
                            Ui.toast(activity, R.string.err_storage);
                        }
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------------
    // Hoja «Mover a otra ciudad»: buscador, lista con stock y resumen
    // ------------------------------------------------------------------

    /**
     * Abre la hoja de mover. Antes lee en segundo plano el stock de ese
     * objeto y calidad en todas las ciudades (una sola consulta, sin N+1) y
     * solo entonces construye la lista.
     */
    private void showMoveDialog(final StockRow row) {
        final Activity activity = getActivity();
        final Repository repo = repository;
        if (activity == null || repo == null) {
            return;
        }
        if (marketKeys == null || marketKeys.length == 0) {
            Ui.toast(activity, R.string.ui_no_options);
            return;
        }
        if (moveLoading) {
            // Un toque doble no debe abrir dos hojas ni leer el stock dos veces.
            return;
        }
        moveLoading = true;
        final String itemId = row.stock.itemId();
        final int quality = row.stock.quality();
        moveInProgress = false;
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                final java.util.HashMap<String, Integer> counts =
                        new java.util.HashMap<String, Integer>();
                boolean ok = true;
                try {
                    List<Stock> all = repo.listStock(null);
                    if (all != null) {
                        for (int i = 0; i < all.size(); i++) {
                            Stock stock = all.get(i);
                            if (stock == null || !itemId.equals(stock.itemId())
                                    || stock.quality() != quality) {
                                continue;
                            }
                            Integer current = counts.get(stock.market());
                            int sum = (current == null ? 0 : current.intValue())
                                    + stock.quantity();
                            counts.put(stock.market(), Integer.valueOf(sum));
                        }
                    }
                } catch (RuntimeException error) {
                    ok = false;
                }
                final boolean loaded = ok;
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        moveLoading = false;
                        if (!ListRowSupport.alive(WarehousePage.this)) {
                            return;
                        }
                        if (!loaded) {
                            ListRowSupport.toastStorage(WarehousePage.this);
                            return;
                        }
                        openMoveSheet(row, counts);
                    }
                });
            }
        });
    }

    /** Construye la hoja con la lista de ciudades y su stock actual. */
    private void openMoveSheet(final StockRow row,
                               java.util.Map<String, Integer> counts) {
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        // Para almacenar/mover no se ofrece el Mercado Negro: está en Caerleon.
        java.util.ArrayList<String> keep = new java.util.ArrayList<String>();
        if (marketKeys != null) {
            for (int i = 0; i < marketKeys.length; i++) {
                if (!Repository.MARKET_BLACK.equals(marketKeys[i])) {
                    keep.add(marketKeys[i]);
                }
            }
        }
        final String[] keys = keep.toArray(new String[keep.size()]);
        if (keys.length == 0) {
            Ui.toast(activity, R.string.ui_no_options);
            return;
        }
        final String[] labels = new String[keys.length];
        for (int i = 0; i < keys.length; i++) {
            labels[i] = marketLabel(keys[i]);
        }

        final View content = LayoutInflater.from(activity)
                .inflate(R.layout.dialog_warehouse_move, null);
        final TextView support = (TextView) content.findViewById(R.id.move_support);
        final LinearLayout list = (LinearLayout) content.findViewById(R.id.move_list);
        final TextView afterView = (TextView) content.findViewById(R.id.move_after);
        final Button okButton = (Button) content.findViewById(R.id.move_ok);
        final Button cancelButton = (Button) content.findViewById(R.id.move_cancel);

        final int quantity = row.stock.quantity();
        support.setText(getString(R.string.ops_wh_move_support, quantity,
                row.stock.itemName(), row.stock.quality()));

        // El índice debe buscarse en la lista YA filtrada: usar el índice de
        // marketKeys (que incluye el Mercado Negro) desplazaría la selección.
        int currentIndex = 0;
        for (int i = 0; i < keys.length; i++) {
            if (keys[i].equals(row.stock.market())) {
                currentIndex = i;
                break;
            }
        }
        final int[] selected = {currentIndex};
        final View[] optionViews = new View[keys.length];
        final View[] dots = new View[keys.length];

        for (int i = 0; i < keys.length; i++) {
            final int index = i;
            LinearLayout option = new LinearLayout(activity);
            option.setOrientation(LinearLayout.HORIZONTAL);
            option.setGravity(android.view.Gravity.CENTER_VERTICAL);
            option.setMinimumHeight(dp(44));
            option.setPadding(dp(12), dp(8), dp(12), dp(8));
            option.setBackgroundResource(R.drawable.bg_option);
            option.setClickable(true);
            option.setFocusable(true);

            View dot = new View(activity);
            LinearLayout.LayoutParams dotParams =
                    new LinearLayout.LayoutParams(dp(18), dp(18));
            dotParams.rightMargin = dp(11);
            option.addView(dot, dotParams);

            TextView name = new TextView(activity);
            name.setText(labels[i]);
            name.setTextSize(13f);
            name.setTextColor(color(R.color.text_primary));
            option.addView(name, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            Integer existing = counts == null ? null : counts.get(keys[i]);
            int stockThere = existing == null ? 0 : existing.intValue();
            TextView badge = new TextView(activity);
            badge.setText(getString(R.string.qty_units, stockThere));
            badge.setTextSize(10f);
            badge.setBackgroundResource(R.drawable.bg_badge);
            badge.setPadding(dp(9), dp(4), dp(9), dp(4));
            badge.setTextColor(color(R.color.m3_on_surface_variant));
            option.addView(badge);

            option.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    selected[0] = index;
                    updateMoveSelection(selected, optionViews, dots, afterView,
                            keys, labels, counts, quantity, row.stock.market());
                }
            });
            list.addView(option, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            optionViews[i] = option;
            dots[i] = dot;
        }


        final Dialog dialog = new BottomSheetDialog(activity);
        moveDialog = dialog;
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                moveInProgress = false;
                if (moveDialog == dialog) {
                    moveDialog = null;
                }
            }
        });
        cancelButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                dialog.dismiss();
            }
        });
        okButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                submitMove(dialog, row, keys[selected[0]], okButton, cancelButton);
            }
        });

        dialog.setContentView(content);
        updateMoveSelection(selected, optionViews, dots, afterView, keys, labels,
                counts, quantity, row.stock.market());
        dialog.show();
    }

    /** Marca la ciudad elegida y refresca el resumen «Después: …». */
    private void updateMoveSelection(int[] selected, View[] optionViews, View[] dots,
                                     TextView afterView, String[] keys, String[] labels,
                                     java.util.Map<String, Integer> counts, int quantity,
                                     String currentMarket) {
        for (int i = 0; i < optionViews.length; i++) {
            boolean active = i == selected[0];
            if (optionViews[i] != null) {
                optionViews[i].setBackgroundResource(active
                        ? R.drawable.bg_option_selected : R.drawable.bg_option);
            }
            if (dots[i] != null) {
                dots[i].setBackgroundResource(active
                        ? R.drawable.bg_city_dot_on : R.drawable.bg_city_dot);
            }
        }
        if (afterView == null || selected[0] < 0 || selected[0] >= labels.length) {
            return;
        }
        Integer existing = counts == null ? null : counts.get(keys[selected[0]]);
        int stockThere = existing == null ? 0 : existing.intValue();
        // Mover a la misma ciudad no suma existencias: el resumen muestra el
        // stock que ya hay allí, no el doble.
        boolean sameCity = currentMarket != null
                && currentMarket.equals(keys[selected[0]]);
        int after = sameCity ? stockThere : stockThere + quantity;
        afterView.setText(getString(R.string.ops_wh_move_after_value,
                labels[selected[0]], after));
    }

    private void submitMove(final Dialog dialog, final StockRow row,
                            final String city, final Button okButton,
                            final Button cancelButton) {
        final Activity activity = getActivity();
        if (activity == null || moveInProgress) {
            return;
        }
        if (city == null || city.length() == 0) {
            Ui.toast(activity, R.string.ui_no_options);
            return;
        }
        if (city.equals(row.stock.market())) {
            dialog.dismiss();
            return;
        }
        final Repository repo = repository;
        if (repo == null) {
            Ui.toast(activity, R.string.err_storage);
            return;
        }

        moveInProgress = true;
        okButton.setEnabled(false);
        cancelButton.setEnabled(false);
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                boolean ok;
                try {
                    repo.updateStock(row.stock.withMarket(city));
                    ok = true;
                } catch (RuntimeException error) {
                    ok = false;
                }
                final boolean success = ok;
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!ListRowSupport.alive(WarehousePage.this)) {
                            return;
                        }
                        if (success) {
                            moveInProgress = false;
                            dialog.dismiss();
                            Ui.snackbar(pageRoot, R.string.ops_wh_moved, 0, null);
                            reload();
                        } else {
                            moveInProgress = false;
                            okButton.setEnabled(true);
                            cancelButton.setEnabled(true);
                            Ui.toast(activity, R.string.err_storage);
                        }
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------------
    // Utilidades
    // ------------------------------------------------------------------

    /** Color de un recurso con el contexto de la Activity. */
    private int color(int resourceId) {
        final Activity activity = getActivity();
        return activity == null ? 0 : activity.getColor(resourceId);
    }

    /** Dimensión en píxeles a partir de dp (44dp de altura táctil, etc.). */
    private int dp(int value) {
        final Activity activity = getActivity();
        if (activity == null) {
            return value;
        }
        return (int) (activity.getResources().getDisplayMetrics().density * value);
    }

    // ------------------------------------------------------------------
    // Modelos
    // ------------------------------------------------------------------

    /** Existencia con el precio de la ciudad de referencia. */
    private static final class StockRow {
        /** Se reemplaza al mover el lote a otra ciudad. */
        Stock stock;
        final long referencePrice;
        final boolean hasPrice;
        /** true si el objeto existe en el catálogo y no se vende en el Mercado Negro. */
        final boolean noBlackMarket;
        long unit;
        long total;

        StockRow(Stock stock, long referencePrice, boolean noBlackMarket) {
            this.stock = stock;
            this.referencePrice = referencePrice;
            this.hasPrice = referencePrice > 0L;
            this.noBlackMarket = noBlackMarket;
        }
    }

    // ------------------------------------------------------------------
    // Adaptador de la lista de existencias
    // ------------------------------------------------------------------

    /**
     * Adaptador de la lista de existencias.
     *
     * <p>Las filas se reciclan con ViewHolder; los datos viven en el fragmento
     * y se vuelcan en {@link #onBindViewHolder}. La cabecera no está en la
     * lista: es una vista fija del layout.</p>
     */
    private final class WarehouseAdapter
            extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

        private final LayoutInflater inflater;

        WarehouseAdapter(LayoutInflater inflater) {
            this.inflater = inflater;
        }

        @Override
        public int getItemCount() {
            // Antes de la primera carga no hay filas: si se devolvía 1 se
            // pintaba "almacén vacío" durante la lectura inicial.
            return stockItemCount();
        }

        @Override
        public int getItemViewType(int position) {
            return rows.isEmpty() ? TYPE_STOCK_EMPTY : TYPE_STOCK;
        }

        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            int layout = viewType == TYPE_STOCK
                    ? R.layout.item_warehouse_stock : R.layout.item_warehouse_empty;
            View view = inflater.inflate(layout, parent, false);
            if (viewType == TYPE_STOCK) {
                createStockHolder(view);
            }
            return new RowHolder(view);
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
            View view = holder.itemView;
            if (rows.isEmpty()) {
                emptyView(view);
            } else {
                stockView(position, view);
            }
        }

        /**
         * Estado vacío de la maqueta: icono, título, explicación y botón para
         * registrar una compra (abre el alta de orden).
         */
        private void emptyView(View view) {
            View action = view.findViewById(R.id.wh_empty_action);
            if (action == null) {
                return;
            }
            action.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View clicked) {
                    openNewOrder();
                }
            });
        }

        /** Existencia de esa posición, o {@code null} si no hay fila. */
        StockRow stockRowAt(int position) {
            return position >= 0 && position < rows.size() ? rows.get(position) : null;
        }

        // -- Fila de existencias ----------------------------------------

        private void stockView(final int position, View view) {
            StockHolder holder = (StockHolder) view.getTag();
            if (holder == null) {
                holder = createStockHolder(view);
            }
            final StockRow row = stockRowAt(position);
            if (row == null || row.stock == null) {
                view.setOnClickListener(null);
                return;
            }
            // Tocar la fila también vende (como en la app instalada).
            view.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View clicked) {
                    showSaleDialog(row);
                }
            });
            holder.sell.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View clicked) {
                    showSaleDialog(row);
                }
            });
            holder.list.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View clicked) {
                    showListingDialog(row);
                }
            });
            holder.move.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View clicked) {
                    showMoveDialog(row);
                }
            });

            Stock stock = row.stock;
            // Se limpia el icono antes de cargar: al reciclar la fila se veía
            // un instante el icono del objeto anterior.
            holder.icon.setImageDrawable(null);
            Icons.load(holder.icon, stock.itemId(), ICON_PX);
            holder.bmTag.setVisibility(row.noBlackMarket ? View.VISIBLE : View.GONE);
            holder.title.setText(stock.itemName());
            holder.meta.setText(getString(R.string.wh_quality_short, stock.quality()));
            holder.subtitle.setText(getString(R.string.ops_wh_row_sub,
                    stock.itemId(), stock.quantity(), Ui.money(stock.priceWithTax()),
                    stock.market()));
            if (row.hasPrice) {
                holder.profit.setText(Ui.signed(row.total));
                holder.profit.setTextColor(color(row.total < 0L ? R.color.danger : R.color.gain));
            } else {
                holder.profit.setText(R.string.wh_no_price);
                holder.profit.setTextColor(color(R.color.text_muted));
            }
        }

        /**
         * Insignia "SIN BM" de la fila. Se crea una sola vez por vista (queda
         * en su ViewHolder) y se inserta bajo la línea de calidad de la columna
         * central del {@code row_stock}.
         */
        private TextView createBmTag(View item) {
            TextView label = new TextView(inflater.getContext());
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
            label.setTextColor(color(R.color.danger));
            label.setSingleLine(true);
            label.setLetterSpacing(0.06f);
            label.setText(R.string.wh_no_bm);
            label.setContentDescription(getString(R.string.wh_no_bm_desc));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            params.topMargin = Math.round(2f * getResources().getDisplayMetrics().density);
            label.setLayoutParams(params);
            View title = item.findViewById(R.id.stock_item);
            View column = title == null ? null : (View) title.getParent();
            if (column instanceof LinearLayout) {
                ((LinearLayout) column).addView(label);
            } else if (item instanceof LinearLayout) {
                ((LinearLayout) item).addView(label);
            }
            return label;
        }

        // -- ViewHolders ------------------------------------------------

        /** Crea el ViewHolder de una fila de existencias (y su insignia "SIN BM"). */
        private StockHolder createStockHolder(View view) {
            StockHolder holder = new StockHolder();
            holder.title = (TextView) view.findViewById(R.id.stock_item);
            holder.meta = (TextView) view.findViewById(R.id.stock_meta);
            holder.subtitle = (TextView) view.findViewById(R.id.stock_sub);
            holder.profit = (TextView) view.findViewById(R.id.stock_profit);
            holder.icon = (ImageView) view.findViewById(R.id.stock_icon);
            holder.sell = view.findViewById(R.id.stock_sell);
            holder.list = view.findViewById(R.id.stock_list);
            holder.move = view.findViewById(R.id.stock_move);
            holder.bmTag = createBmTag(view);
            view.setTag(holder);
            return holder;
        }

        final class RowHolder extends RecyclerView.ViewHolder {
            RowHolder(View view) {
                super(view);
            }
        }

        /** Vistas de una fila de almacén reciclada. */
        private final class StockHolder {
            TextView title;
            TextView meta;
            TextView subtitle;
            TextView profit;
            ImageView icon;
            View sell;
            View list;
            View move;
            TextView bmTag;
        }
    }

    /** Filas que ocupan las existencias: una por lote, o la del aviso vacío. */
    private int stockItemCount() {
        if (!stockLoaded) {
            return 0;
        }
        return rows.isEmpty() ? 1 : rows.size();
    }
}

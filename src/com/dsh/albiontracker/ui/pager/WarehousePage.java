package com.dsh.albiontracker.ui.pager;

import com.dsh.albiontracker.AppLog;

import android.app.Activity;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import androidx.fragment.app.Fragment;
import android.content.DialogInterface;
import android.content.res.Configuration;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.animation.AlphaAnimation;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import android.widget.Spinner;
import android.widget.TextView;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.ui.ClientUi;
import com.dsh.albiontracker.ui.Dropdown;
import com.dsh.albiontracker.data.Item;
import com.dsh.albiontracker.data.Repository;
import com.dsh.albiontracker.data.Sale;
import com.dsh.albiontracker.data.Settings;
import com.dsh.albiontracker.data.Stock;
import com.dsh.albiontracker.data.Tax;
import com.dsh.albiontracker.ui.DateDialog;
import com.dsh.albiontracker.ui.Icons;
import com.dsh.albiontracker.ui.Pager;
import com.dsh.albiontracker.ui.Ui;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Página Almacén dentro del {@link PagerActivity}.
 *
 * <p>Existencias por mercado con icono real, ganancia estimada contra el precio
 * de Caerleon, venta con impuestos de la cuenta e historial de ventas filtrable
 * por periodo. Es un {@link Fragment} del framework: la vista es
 * {@code R.layout.activity_warehouse}, los {@code findViewById} se hacen sobre
 * el {@code root} de {@link #onCreateView} y el contexto es
 * {@link #getActivity()}.</p>
 *
 * <p>La barra {@code appbar} del layout se oculta porque el pager ya pinta la
 * suya (igual que {@link SettingsPage}). El {@code Repository} y los
 * {@code Settings} son propios de la página y se liberan en
 * {@link #onDestroyView}.</p>
 *
 * <h3>Dos listas con su propio scroll</h3>
 *
 * <p>La pantalla tiene dos {@link RecyclerView} independientes, cada una con su
 * adaptador ({@link WarehouseAdapter}): la tarjeta de existencias (contadores y
 * lotes) y la tarjeta del historial (chips, ventas y pie de paginación). Antes
 * todo iba en una sola lista con tipos de fila, y para ver el historial había
 * que atravesar todas las existencias. Ahora cada lista infla y recicla solo
 * sus filas con ViewHolder y conserva su propio scroll: son dos listas
 * independientes y unificarlas obligaría a bajar por todas las existencias
 * para llegar al historial.</p>
 *
 * <p>Como las filas se reciclan, los textos y colores de la cabecera y del
 * historial no se pisan desde fuera: el adaptador los pinta en cada enlace a
 * partir del estado del fragmento (contadores, ganancia del periodo, chips,
 * día elegido y página). Los datos que cambian solo piden
 * {@code notifyDataSetChanged()}.</p>
 *
 * <p>El historial carga todas las ventas del periodo en memoria: el subtotal
 * ("Ganancia del periodo") suma el periodo completo, mientras que la lista
 * pinta solo las {@value #SALES_PAGE} de la página activa con la barra
 * numerada compartida {@link Pager}, que vive en el pie de la tarjeta del
 * historial y no recalcula el subtotal.</p>
 *
 * <p>Además de los chips de periodo (1d · 7d · 30d · Todos los tiempos) el
 * historial tiene un botón de calendario que lo filtra por un día concreto
 * ({@code [00:00, 24:00)} local). Ese filtro es efímero y solo de esta
 * pantalla: vive en un campo de la instancia y nunca se guarda en
 * preferencias.</p>
 */
public final class WarehousePage extends BasePage {

    /** Ciudad de referencia para valorar el stock y vender. */
    private static final String HOME_CITY = "Caerleon";

    /** Un día en milisegundos, para los filtros del historial. */
    private static final long DAY_MILLIS = 86400000L;

    private static final long PERIOD_ALL = 0L;
    private static final long PERIOD_DAY = DAY_MILLIS;
    private static final long PERIOD_WEEK = 7L * DAY_MILLIS;
    private static final long PERIOD_MONTH = 30L * DAY_MILLIS;

    /** Periodos de los chips, en el mismo orden que en {@code item_sales_head}. */
    private static final long[] PERIODS = {
            PERIOD_DAY, PERIOD_WEEK, PERIOD_MONTH, PERIOD_ALL
    };

    /**
     * Sin periodo activo: el filtro vigente es el día elegido con el
     * calendario. Ningún chip queda marcado en este estado.
     */
    private static final long PERIOD_NONE = -1L;

    /** Diálogo de venta abierto (se cierra con la vista). */
    private AlertDialog saleDialog;
    /** Confirmación de borrado abierta (se cierra con la vista). */
    private AlertDialog confirmDialog;
    /** Calendario del historial abierto (se cierra con la vista). */
    private AlertDialog dateDialog;

    /** Formato de la fecha de cada venta. */
    private static final String DATE_PATTERN = "dd/MM HH:mm";

    /** Formato del día elegido en el botón del calendario ("17/11"). */
    private static final String DAY_PATTERN = "dd/MM";

    /** Ventas que se pintan por página en el historial (100 por página). */
    private static final int SALES_PAGE = 100;

    /** Resolución de descarga del icono de fila (40dp). */
    private static final int ICON_PX = 96;

    /** Altura de ventana (dp) por debajo de la cual la página se desplaza. */
    private static final int SHORT_HEIGHT_DP = 480;

    /** Alto de cada mitad (dp) cuando la ventana es baja (horizontal). */
    private static final int SHORT_CARD_HEIGHT_DP = 180;

    // ------------------------------------------------------------------
    // Tipos de fila de cada RecyclerView: cada lista usa su propio adaptador,
    // así que el reciclaje nunca mezcla existencias con ventas.
    // ------------------------------------------------------------------

    /** Fila de existencias ({@code item_warehouse_stock.xml}). */
    private static final int TYPE_STOCK = 1;
    /** Aviso de almacén vacío. */
    private static final int TYPE_STOCK_EMPTY = 2;
    /** Fila de venta. */
    private static final int TYPE_SALE = 4;

    private Repository repository;
    private Settings settings;
    private SimpleDateFormat dateFormat;
    private SimpleDateFormat dayFormat;
    private String[] qualities;

    /** Lista de existencias (tarjeta de arriba) y su adaptador. */
    private RecyclerView stockList;
    private WarehouseAdapter stockAdapter;
    /** Lista del historial (tarjeta de abajo) y su adaptador. */
    private RecyclerView salesList;
    private WarehouseAdapter salesAdapter;
    /** Cabecera, cabecera del historial y pie, inflados una vez. */
    private View headerView;
    private View salesHeadView;
    private View salesFootView;

    /** Opciones del filtro de mercado: "Todos" + los mercados del repositorio. */
    private String[] marketOptions;

    /** Claves canónicas de mercado, en el mismo orden que {@link #marketOptions} sin "Todos". */
    private String[] marketKeys = new String[0];

    /** Existencias de la vista actual, ya filtradas por mercado. */
    private final ArrayList<StockRow> rows = new ArrayList<StockRow>();
    /** Valor invertido en {@link #rows}, para el contador de la cabecera. */
    private long stockTotalValue;
    /** Ya llegó al menos una carga de existencias (evita el aviso prematuro). */
    private boolean stockLoaded;
    /**
     * Ya se hizo el fundido de entrada de la lista de existencias.
     *
     * <p>Antes se repetía en cada carga (y el Almacén recarga al entrar), así
     * que la lista parpadeaba cada vez que se volvía a la página. Ahora solo se
     * anima la primera pintada de la vista.</p>
     */
    private boolean listAnimated;

    /** Ventas del periodo completo, en orden de la más reciente. */
    private final ArrayList<SaleRow> periodSales = new ArrayList<SaleRow>();
    /** Ventas de la página activa que se pintan en la lista. */
    private final ArrayList<SaleRow> sales = new ArrayList<SaleRow>();
    /** Ganancia del periodo completo (no solo de la página visible). */
    private long salesPeriodProfit;
    /** Ya llegó al menos una carga del historial. */
    private boolean salesLoaded;
    private long salesPeriod = PERIOD_ALL;
    /** Página activa del historial de ventas, base 1. */
    private int salesPage = 1;
    /** Tras restaurar el estado, la primera carga del historial conserva la página. */
    private boolean keepSalesPage;

    /**
     * Inicio del día elegido con el calendario (00:00 local) o 0 si no hay
     * filtro por día. Es efímero: vive en la instancia y nunca en preferencias.
     */
    private long salesDayStart;

    /** Pager que contiene esta página; solo para saber cuándo vuelve a verse. */
    private SwipePager pager;
    private ViewTreeObserver.OnScrollChangedListener pagerWatcher;
    /** Índice de esta página dentro del pager, base 0. */
    private int pagerPageIndex = -1;
    /** Última página asentada del pager, para detectar la entrada a esta. */
    private int pagerSettledPage = -1;

    /** null = todos los mercados. */
    private String marketFilter;
    private boolean premium;
    private int loadToken;
    private int salesToken;
    private int saleTypeToken;

    /** Evita confirmar dos ventas a la vez desde el mismo diálogo. */
    private boolean saleInProgress;

    private static final String STATE_MARKET = "warehouse.market";
    private static final String STATE_PERIOD = "warehouse.period";
    private static final String STATE_SALES_PAGE = "warehouse.sales_page";

    /** Salto de página desde la barra numerada del historial. */
    private final Pager.OnPage salesPagerCallback = new Pager.OnPage() {
        @Override
        public void onPage(int page) {
            goToSalesPage(page);
        }
    };

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        final View root = inflater.inflate(R.layout.activity_warehouse, container, false);

        // El pager ya pinta la barra superior de la app: la del layout sobra.
        ListRowSupport.hideAppbar(root);

        // Con poca altura las dos mitades con peso se quedaban a 0dp.
        applyAdaptiveHeight(root);

        final Activity activity = getActivity();
        if (activity == null) {
            return root;
        }
        repository = new Repository(activity);
        settings = new Settings(activity);
        dateFormat = new SimpleDateFormat(DATE_PATTERN, Locale.getDefault());
        dayFormat = new SimpleDateFormat(DAY_PATTERN, Locale.getDefault());
        qualities = getResources().getStringArray(R.array.qualities);

        // El filtro por día es efímero: cada vista nueva arranca sin día.
        salesDayStart = 0L;
        boolean restored = false;
        if (savedInstanceState != null) {
            // Antes la rotación/recreación perdía filtros y página.
            marketFilter = savedInstanceState.getString(STATE_MARKET);
            salesPeriod = savedInstanceState.getLong(STATE_PERIOD, PERIOD_ALL);
            salesPage = savedInstanceState.getInt(STATE_SALES_PAGE, 1);
            // La primera carga del historial tras restaurar no debe volver a
            // la página 1: se respeta la que el usuario estaba viendo.
            keepSalesPage = salesPage > 1;
            restored = true;
        }

        // Los mercados salen del repositorio (incluye Mercado Negro y
        // Caerleon): con la lista fija de seis ciudades esos lotes solo se
        // veían con "Todos".
        marketOptions = ListRowSupport.withAllLabel(activity, loadMarketOptions());

        ViewGroup headerBox = (ViewGroup) root.findViewById(R.id.wh_header);
        headerView = inflater.inflate(R.layout.item_warehouse_head, headerBox, false);
        headerBox.addView(headerView);
        ViewGroup salesHeadBox = (ViewGroup) root.findViewById(R.id.wh_sales_head);
        salesHeadView = inflater.inflate(R.layout.item_sales_head, salesHeadBox, false);
        salesHeadBox.addView(salesHeadView);
        ViewGroup salesFootBox = (ViewGroup) root.findViewById(R.id.wh_sales_foot);
        salesFootView = inflater.inflate(R.layout.item_sales_footer, salesFootBox, false);
        salesFootBox.addView(salesFootView);
        stockList = (RecyclerView) root.findViewById(R.id.wh_stock_list);
        stockList.setLayoutManager(new LinearLayoutManager(getActivity()));
        stockAdapter = new WarehouseAdapter(inflater, WarehouseAdapter.STOCK);
        stockList.setAdapter(stockAdapter);
        salesList = (RecyclerView) root.findViewById(R.id.wh_sales_list);
        salesList.setLayoutManager(new LinearLayoutManager(getActivity()));
        salesAdapter = new WarehouseAdapter(inflater, WarehouseAdapter.SALES);
        salesList.setAdapter(salesAdapter);
        stockAdapter.headView(headerView);
        salesAdapter.salesHeadView(salesHeadView);
        salesAdapter.salesFooterView(salesFootView);


        // El historial arranca en "1d" y sin día elegido, como antes; si la
        // vista se está recreando, manda el periodo guardado.
        applyPeriod(restored ? salesPeriod : PERIOD_DAY);
        watchPager(container);
        return root;
    }

    /**
     * Reparte las dos mitades según la altura de la ventana.
     *
     * <p>Con altura normal se mantiene el reparto a partes iguales de siempre
     * (y {@code wh_panel} mide exactamente la ventana, sin scroll de página).
     * Con la ventana baja —horizontal o ventanas pequeñas— las mitades se
     * quedan con una altura fija y el {@code NestedScrollView} de la página
     * desplaza el conjunto: antes cabecera + dos mitades con peso dejaban las
     * dos listas a 0dp y no se veía nada.</p>
     */
    private void applyAdaptiveHeight(View root) {
        if (root == null) {
            return;
        }
        View stockCard = root.findViewById(R.id.wh_stock_card);
        View salesCard = root.findViewById(R.id.wh_sales_card);
        if (stockCard == null || salesCard == null) {
            return;
        }
        boolean shortWindow = getResources().getConfiguration().screenHeightDp
                <= SHORT_HEIGHT_DP;
        int fixed = Math.round(SHORT_CARD_HEIGHT_DP
                * getResources().getDisplayMetrics().density);
        if (shortWindow) {
            stockCard.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, fixed));
            salesCard.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, fixed));
        } else {
            stockCard.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
            salesCard.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyAdaptiveHeight(getView());
    }

    @Override
    public void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString(STATE_MARKET, marketFilter);
        out.putLong(STATE_PERIOD, salesPeriod);
        // El día elegido es efímero (no se restaura al recrear), así que no se
        // guarda: antes se escribía STATE_DAY y nunca se leía.
        out.putInt(STATE_SALES_PAGE, salesPage);
    }

    @Override
    public void onDestroyView() {
        if (pager != null && pagerWatcher != null) {
            ViewTreeObserver observer = pager.getViewTreeObserver();
            if (observer.isAlive()) {
                observer.removeOnScrollChangedListener(pagerWatcher);
            }
        }
        pager = null;
        pagerWatcher = null;
        pagerPageIndex = -1;
        pagerSettledPage = -1;
        if (repository != null) {
            try {
                repository.close();
            } catch (RuntimeException error) {
                AppLog.failure("WarehousePage", "WarehousePage#onDestroyView", error);
                // La vista ya no está: no hay dónde mostrar el aviso.
            }
            repository = null;
        }
        // Un diálogo de dinero vivo sobre una vista destruida filtra la ventana
        // y puede recibir clics en campos que ya no existen.
        if (saleDialog != null) {
            saleDialog.dismiss();
            saleDialog = null;
        }
        // La confirmación de borrado se abre sobre el diálogo de venta: también
        // puede seguir viva cuando se destruye la vista.
        if (confirmDialog != null) {
            confirmDialog.dismiss();
            confirmDialog = null;
        }
        // El calendario pertenece a la Activity: una ventana viva sobre una
        // vista destruida filtra la ventana (WindowLeaked).
        if (dateDialog != null) {
            dateDialog.dismiss();
            dateDialog = null;
        }
        settings = null;
        stockList = null;
        stockAdapter = null;
        salesList = null;
        salesAdapter = null;
        headerView = null;
        salesHeadView = null;
        salesFootView = null;
        marketOptions = null;
        dateFormat = null;
        dayFormat = null;
        qualities = null;
        // Vista nueva: el fundido de entrada vuelve a hacerse una vez.
        listAnimated = false;
        super.onDestroyView();
    }

    // ------------------------------------------------------------------
    // Filtro de mercado
    // ------------------------------------------------------------------

    /**
     * Mercados del filtro desde {@link Repository#markets()}: así aparecen los
     * ocho (Mercado Negro y Caerleon incluidos) en vez de la lista fija de
     * seis ciudades, que dejaba esos lotes solo bajo "Todos".
     *
     * @return los nombres visibles, en el orden de {@link #marketKeys}
     */
    private String[] loadMarketOptions() {
        final ArrayList<String> keys = new ArrayList<String>();
        ListPageSupport.loadMarketKeys(keys, repository);
        marketKeys = keys.toArray(new String[keys.size()]);
        final String[] labels = new String[marketKeys.length];
        for (int i = 0; i < marketKeys.length; i++) {
            labels[i] = marketLabel(marketKeys[i]);
        }
        return labels;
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

    // ------------------------------------------------------------------
    // Carga del stock
    // ------------------------------------------------------------------

    /**
     * Al volver a esta página se releen existencias e historial: recibir una
     * orden o importar una copia desde otra pantalla los cambia. No se tocan
     * el mercado ni el periodo elegidos (el filtro por día sí es efímero).
     */
    @Override
    protected void onPageEnter() {
        // Al volver al Almacén el historial muestra "Todos los tiempos" otra
        // vez, pero se conserva la página que el usuario estaba viendo.
        resetSalesDay();
        keepSalesPage = salesPage > 1;
        reload();
        loadSales();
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
                        // consultas por fila): objetos y precios de Caerleon se
                        // leen por tandas por cada calidad 1..5.
                        java.util.ArrayList<String> ids = new java.util.ArrayList<String>();
                        for (int i = 0; i < list.size(); i++) {
                            Stock stock = list.get(i);
                            if (stock != null) {
                                ids.add(stock.itemId());
                            }
                        }
                        java.util.Map<String, Item> items = repo.itemsFor(ids);
                        java.util.Map<String, Long> caerleon = new java.util.HashMap<String, Long>();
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
                                java.util.Map<String, Long> prices =
                                        repo.pricesFor(HOME_CITY, q, ofQuality);
                                if (prices != null) {
                                    // La clave lleva la calidad: el mismo objeto
                                    // puede estar en varios lotes con calidades
                                    // distintas y cada precio es el suyo. Antes
                                    // se volcaban las cinco calidades en un mapa
                                    // por id y mandaba la última (la 5), así que
                                    // un lote Normal enseñaba el precio de
                                    // Excelente y ese precio se precargaba al
                                    // vender.
                                    java.util.Iterator<java.util.Map.Entry<String, Long>> it =
                                            prices.entrySet().iterator();
                                    while (it.hasNext()) {
                                        java.util.Map.Entry<String, Long> entry = it.next();
                                        caerleon.put(entry.getKey() + "@" + q, entry.getValue());
                                    }
                                }
                            }
                        }
                        for (int i = 0; i < list.size(); i++) {
                            Stock stock = list.get(i);
                            if (stock == null) {
                                continue;
                            }
                            Long price = caerleon.get(
                                    stock.itemId() + "@" + stock.quality());
                            long caerleonPrice = price == null ? 0L : price.longValue();
                            Item item = items.get(stock.itemId());
                            String tier = item != null ? item.tierLabel() : stock.itemName();
                            boolean noBlackMarket = item != null && !item.isBlackMarket();
                            StockRow row = new StockRow(stock, ListRowSupport.safe(tier),
                                    caerleonPrice, noBlackMarket);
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
        stockAdapter.notifyDataSetChanged();
        if (!listAnimated && !rows.isEmpty()) {
            animateListOnce();
        }
    }

    /** Contadores de la cabecera: valor invertido en los lotes visibles. */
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
        // Solo la primera pintada: las siguientes cargas (volver a la página)
        // no deben reiniciar el fundido, que se veía como un parpadeo.
        listAnimated = true;
        AlphaAnimation fade = new AlphaAnimation(0f, 1f);
        fade.setDuration(150L);
        stockList.startAnimation(fade);
    }

    /** Impuesto de venta en puntos base (premium/free + orden/directa). */
    private static int saleTaxBp(boolean orderSale, boolean isPremium) {
        int bp = isPremium ? Tax.SALE_TAX_PREMIUM_BP : Tax.SALE_TAX_FREE_BP;
        if (orderSale) {
            bp += Tax.ORDER_TAX_BP;
        }
        return bp;
    }

    /**
     * Recalcula la ganancia estimada de la fila. Sin precio de Caerleon no hay
     * referencia de venta: la fila muestra "—" y aporta 0.
     */
    private static void recalcRow(StockRow row, boolean isPremium) {
        if (!row.hasPrice) {
            row.unit = 0L;
            row.total = 0L;
            return;
        }
        row.unit = Tax.unitProfit(row.caerleon,
                saleTaxBp(row.stock.orderSale(), isPremium), row.stock.priceWithTax());
        row.total = row.unit * (long) row.stock.quantity();
    }

    /** Repinta las filas visibles; no recarga datos ni toca la base. */
    private void refresh() {
        bindHeader();
        if (stockAdapter != null) {
            stockAdapter.notifyDataSetChanged();
        }
        if (salesAdapter != null) {
            salesAdapter.notifyDataSetChanged();
        }
    }

    /** Vuelca el estado en la cabecera, la cabecera del historial y el pie. */
    private void bindHeader() {
        if (stockAdapter != null && headerView != null) {
            stockAdapter.headView(headerView);
        }
        if (salesAdapter != null && salesHeadView != null) {
            salesAdapter.salesHeadView(salesHeadView);
        }
        if (salesAdapter != null && salesFootView != null) {
            salesAdapter.salesFooterView(salesFootView);
        }
    }

    // ------------------------------------------------------------------
    // Historial de ventas
    // ------------------------------------------------------------------

    private void selectPeriod(long period) {
        // El periodo sustituye al día elegido: son filtros exclusivos.
        salesDayStart = 0L;
        applyPeriod(period);
        loadSales();
    }

    private void applyPeriod(long period) {
        salesPeriod = period;
        refresh();
    }

    // ------------------------------------------------------------------
    // Filtro por día (efímero, solo en esta pantalla)
    // ------------------------------------------------------------------

    /** Abre el calendario de la app para elegir un día del historial. */
    private void pickSalesDay() {
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        if (dateDialog != null) {
            dateDialog.dismiss();
            dateDialog = null;
        }
        dateDialog = DateDialog.show(activity, R.string.w_hist_pick_day, 0L,
                new DateDialog.OnDatePicked() {
                    @Override
                    public void onDatePicked(long millis) {
                        selectSalesDay(millis);
                    }
                });
    }

    /**
     * Filtra el historial por el día elegido: rango {@code [00:00, 24:00)}
     * local. No se guarda en preferencias ni sale de esta instancia.
     */
    private void selectSalesDay(long dayStart) {
        if (dayStart <= 0L) {
            return;
        }
        salesDayStart = dayStart;
        // El día manda sobre los chips: ninguno queda marcado.
        applyPeriod(PERIOD_NONE);
        loadSales();
    }

    /** Vuelve a "Todos los tiempos": descarta el día elegido. */
    private void resetSalesDay() {
        salesDayStart = 0L;
        if (salesPeriod < 0L) {
            // Coincide con el javadoc: al descartar el día se vuelve a
            // "Todos los tiempos" (antes aplicaba PERIOD_DAY).
            applyPeriod(PERIOD_ALL);
        } else {
            refresh();
        }
    }

    /**
     * Primer instante del día siguiente en hora local: el filtro usa
     * {@code [inicio, fin)} y así no depende de que el día tenga 24 h exactas
     * (cambios de hora).
     */
    private static long endOfDay(long dayStart) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(dayStart);
        calendar.add(Calendar.DAY_OF_MONTH, 1);
        calendar.set(Calendar.HOUR_OF_DAY, 0);
        calendar.set(Calendar.MINUTE, 0);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        return calendar.getTimeInMillis();
    }

    // ------------------------------------------------------------------
    // Visibilidad de la página dentro del pager
    // ------------------------------------------------------------------

    /**
     * El pager no pausa los fragmentos al cambiar de página, así que
     * {@link #onResume} no se entera: se escucha el asentamiento del pager para
     * descartar el día elegido al volver a esta página.
     */
    private void watchPager(ViewGroup container) {
        View host = container;
        while (host != null && !(host instanceof SwipePager)) {
            ViewParent parent = host.getParent();
            host = parent instanceof View ? (View) parent : null;
        }
        if (!(host instanceof SwipePager)) {
            return;
        }
        final SwipePager swipePager = (SwipePager) host;
        pagerPageIndex = container == null ? -1 : swipePager.indexOfChild(container);
        pagerSettledPage = swipePager.getCurrentItem();
        pagerWatcher = new ViewTreeObserver.OnScrollChangedListener() {
            @Override
            public void onScrollChanged() {
                onPagerScroll(swipePager);
            }
        };
        swipePager.getViewTreeObserver().addOnScrollChangedListener(pagerWatcher);
        pager = swipePager;
    }

    private void onPagerScroll(SwipePager swipePager) {
        int width = swipePager.getWidth();
        if (width <= 0) {
            return;
        }
        int scrollX = swipePager.getScrollX();
        if (scrollX % width != 0) {
            return;
        }
        int page = scrollX / width;
        if (page == pagerSettledPage) {
            return;
        }
        boolean entering = page == pagerPageIndex;
        pagerSettledPage = page;
        if (!entering || salesDayStart == 0L) {
            return;
        }
        resetSalesDay();
        loadSales();
    }

    /**
     * Carga todas las ventas y filtra el periodo en Java con
     * {@code System.currentTimeMillis() - sale.at()}.
     *
     * <p>El subtotal suma <b>todas</b> las ventas del periodo (no solo las
     * visibles) y el historial pinta las {@value #SALES_PAGE} más recientes con
     * un pie para saltar a otras {@value #SALES_PAGE} del mismo periodo sin
     * recalcular el subtotal.</p>
     */
    private void loadSales() {
        final Repository repo = repository;
        final Activity activity = getActivity();
        if (repo == null || activity == null) {
            return;
        }
        final int token = salesToken + 1;
        salesToken = token;
        final long period = salesPeriod;
        final long dayStart = salesDayStart;
        final long dayEnd = dayStart > 0L ? endOfDay(dayStart) : 0L;
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                final ArrayList<SaleRow> filtered = new ArrayList<SaleRow>();
                long profit = 0L;
                try {
                    long now = System.currentTimeMillis();
                    // La ventana se resuelve en SQL: con un día elegido se pide
                    // [00:00, 24:00) y con un periodo, «desde» hasta ahora. Antes
                    // el día se filtraba en memoria sobre la tabla COMPLETA.
                    long since;
                    long until = 0L;
                    if (dayStart > 0L) {
                        since = dayStart;
                        until = dayEnd;
                    } else if (period > 0L) {
                        since = now - period;
                    } else {
                        since = 0L;
                    }
                    List<Sale> all = repo.listSales(since, until);
                    if (all != null && !all.isEmpty()) {
                        // El tier de cada fila se resuelve con UNA consulta por
                        // lote de ids, no con una por objeto distinto.
                        java.util.Set<String> ids = new java.util.LinkedHashSet<String>();
                        for (int i = 0; i < all.size(); i++) {
                            Sale sale = all.get(i);
                            if (sale != null && sale.itemId() != null) {
                                ids.add(sale.itemId());
                            }
                        }
                        java.util.Map<String, Item> items =
                                repo.itemsFor(new java.util.ArrayList<String>(ids));
                        for (int i = 0; i < all.size(); i++) {
                            Sale sale = all.get(i);
                            if (sale == null) {
                                continue;
                            }
                            Item known = items == null ? null : items.get(sale.itemId());
                            String tier = known != null ? known.tierLabel() : sale.itemName();
                            filtered.add(SaleRow.of(sale, ListRowSupport.safe(tier)));
                            // El subtotal cuenta el periodo entero.
                            profit += sale.netProfit();
                        }
                    }
                } catch (RuntimeException error) {
                    ListRowSupport.toastStorage(WarehousePage.this);
                    return;
                }
                final long total = profit;
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!ListRowSupport.alive(WarehousePage.this) || token != salesToken) {
                            return;
                        }
                        renderSales(filtered, total);
                    }
                });
            }
        });
    }

    private void renderSales(ArrayList<SaleRow> data, long total) {
        final WarehouseAdapter target = salesAdapter;
        if (target == null) {
            return;
        }
        periodSales.clear();
        if (data != null) {
            periodSales.addAll(data);
        }
        salesPeriodProfit = total;
        salesLoaded = true;
        // Al restaurar, la primera carga conserva la página que se estaba
        // viendo; en cualquier otro caso (filtro o día nuevo) se vuelve a la 1.
        if (keepSalesPage) {
            keepSalesPage = false;
        } else {
            salesPage = 1;
        }
        rebuildSalesRows();
        // La cabecera (ganancia del periodo) y el pie (aviso de vacío) son
        // vistas fijas: sin esto se quedaban con el valor del periodo anterior.
        bindHeader();
    }

    // ------------------------------------------------------------------
    // Paginación del historial
    // ------------------------------------------------------------------

    /** Páginas totales del historial: al menos 1 aunque no haya ventas. */
    private int salesTotalPages() {
        int size = periodSales.size();
        return size <= 0 ? 1 : (size + SALES_PAGE - 1) / SALES_PAGE;
    }

    /** Página activa del historial acotada a [1, salesTotalPages()]. */
    private int currentSalesPage() {
        int total = salesTotalPages();
        boolean adjusted = false;
        if (salesPage < 1) {
            salesPage = 1;
            adjusted = true;
        }
        if (salesPage > total) {
            salesPage = total;
            adjusted = true;
        }
        if (adjusted) {
            // Si una recarga deja la página fuera de rango, la cabecera y el
            // pie se repintan con el valor acotado: Pager.render captura el
            // número actual en sus listeners y, si no, "›" seguía enviando la
            // página vieja.
            bindHeader();
        }
        return salesPage;
    }

    /**
     * Reconstruye {@link #sales} con las {@value #SALES_PAGE} ventas de la
     * página activa. El subtotal no se toca: ya suma el periodo completo.
     */
    private void rebuildSalesRows() {
        final WarehouseAdapter target = salesAdapter;
        if (target == null) {
            return;
        }
        sales.clear();
        int current = currentSalesPage();
        int start = (current - 1) * SALES_PAGE;
        int end = start + SALES_PAGE;
        if (end > periodSales.size()) {
            end = periodSales.size();
        }
        for (int i = start; i < end; i++) {
            sales.add(periodSales.get(i));
        }
        target.notifyDataSetChanged();
    }

    /** Salta a la página indicada del historial. */
    private void goToSalesPage(int next) {
        int total = salesTotalPages();
        if (next < 1) {
            next = 1;
        }
        if (next > total) {
            next = total;
        }
        if (next == currentSalesPage()) {
            return;
        }
        salesPage = next;
        rebuildSalesRows();
        // La lista del historial tiene su propio scroll: se coloca arriba para
        // que el salto de página se vea desde la primera venta.
        if (salesList != null) {
            salesList.scrollToPosition(0);
        }
        // El pie es una vista fija: sin repintarlo, el número activo y el
        // estado de "›" se quedaban en la página anterior (Pager.render captura
        // la página en sus listeners).
        bindHeader();
    }

    // ------------------------------------------------------------------
    // Diálogo de venta
    // ------------------------------------------------------------------

    private void showSaleDialog(final StockRow row) {
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        saleInProgress = false;
        View content = LayoutInflater.from(activity).inflate(R.layout.dialog_stock, null);
        final EditText quantityInput = (EditText) content.findViewById(R.id.dialog_quantity);
        final EditText priceInput = (EditText) content.findViewById(R.id.dialog_price);
        final View typeRow = content.findViewById(R.id.dialog_sale_type);
        final TextView typeValue = (TextView) content.findViewById(R.id.dialog_sale_type_value);
        final TextView preview = (TextView) content.findViewById(R.id.dialog_preview);
        final Button sellButton = (Button) content.findViewById(R.id.dialog_sell);
        final Button deleteButton = (Button) content.findViewById(R.id.dialog_delete);

        String[] types = new String[] {
                getString(R.string.wh_sale_direct),
                getString(R.string.wh_sale_order)
        };
        final SaleType typeSpinner = new SaleType(typeRow, typeValue, types,
                row.stock.orderSale() ? 1 : 0);
        if (typeRow != null) {
            typeRow.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    Dropdown.attach(typeRow, types, typeSpinner.index(), new Dropdown.OnPick() {
                        @Override
                        public void pick(int index) {
                            typeSpinner.set(index);
                            refreshPreview(preview, quantityInput, priceInput, typeSpinner, row);
                            persistSaleType(row, index == 1, typeSpinner, sellButton, deleteButton,
                                    preview, quantityInput, priceInput);
                        }
                    });
                }
            });
        }

        quantityInput.setText(Ui.number(row.stock.quantity()));
        quantityInput.setSelection(quantityInput.getText().length());
        quantityInput.setHint(getString(R.string.wh_quantity_hint, row.stock.quantity()));
        priceInput.setText(Ui.number(row.caerleon));
        priceInput.setSelection(priceInput.getText().length());

        final AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(row.stock.itemName())
                .setView(content)
                .create();
        saleDialog = dialog;
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                if (saleDialog == dialog) {
                    saleDialog = null;
                }
            }
        });

        TextWatcher watcher = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                // sin accion
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                // sin accion
            }

            @Override
            public void afterTextChanged(Editable s) {
                refreshPreview(preview, quantityInput, priceInput, typeSpinner, row);
            }
        };
        quantityInput.addTextChangedListener(watcher);
        priceInput.addTextChangedListener(watcher);

        sellButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                submitSale(dialog, row, quantityInput, priceInput, typeSpinner,
                        sellButton, deleteButton);
            }
        });
        deleteButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                confirmDelete(dialog, row, sellButton, deleteButton);
            }
        });

        dialog.show();
        refreshPreview(preview, quantityInput, priceInput, typeSpinner, row);
    }

    private void refreshPreview(TextView preview, EditText quantityInput, EditText priceInput,
                                SaleType typeSpinner, StockRow row) {
        if (preview == null) {
            return;
        }
        long quantity = ListRowSupport.parseAmount(quantityInput);
        if (quantity < 0L) {
            quantity = 0L;
        }
        if (quantity > row.stock.quantity()) {
            quantity = row.stock.quantity();
        }
        long price = ListRowSupport.parseAmount(priceInput);
        if (price < 0L) {
            price = 0L;
        }
        boolean isOrder = typeSpinner != null && typeSpinner.index() == 1;
        long unit = Tax.unitProfit(price, saleTaxBp(isOrder, premium), row.stock.priceWithTax());
        long net = unit * quantity;
        preview.setText(getString(R.string.wh_preview, Ui.signed(net)));
        preview.setTextColor(color(net < 0L ? R.color.danger : R.color.gain));
    }

    /**
     * Persiste el tipo de venta elegido para que la fila del almacén calcule
     * su ganancia con el mismo impuesto que muestra el diálogo.
     */
    private void persistSaleType(final StockRow row, final boolean isOrder,
                                 final SaleType typeSpinner, final Button sellButton,
                                 final Button deleteButton, final TextView preview,
                                 final EditText quantityInput, final EditText priceInput) {
        final Activity activity = getActivity();
        final Repository repo = repository;
        if (activity == null) {
            return;
        }
        if (repo == null) {
            Ui.toast(activity, R.string.err_storage);
            return;
        }
        final Stock updated = row.stock.withOrderSale(isOrder);
        final int token = saleTypeToken + 1;
        saleTypeToken = token;
        typeSpinner.setEnabled(false);
        sellButton.setEnabled(false);
        // El borrado también se bloquea: podía borrar el lote mientras su
        // tipo de venta se actualizaba en vuelo.
        deleteButton.setEnabled(false);
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                boolean ok;
                try {
                    repo.updateStock(updated);
                    ok = true;
                } catch (RuntimeException error) {
                    ok = false;
                }
                final boolean success = ok;
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!ListRowSupport.alive(WarehousePage.this) || token != saleTypeToken) {
                            return;
                        }
                        if (success) {
                            row.stock = updated;
                            recalcRow(row, premium);
                            // La fila reciclada se repinta con su nueva ganancia.
                            refresh();
                            typeSpinner.setEnabled(true);
                            sellButton.setEnabled(!saleInProgress);
                            deleteButton.setEnabled(true);
                            refreshPreview(preview, quantityInput, priceInput,
                                    typeSpinner, row);
                        } else {
                            typeSpinner.set(row.stock.orderSale() ? 1 : 0);
                            typeSpinner.setEnabled(true);
                            sellButton.setEnabled(!saleInProgress);
                            deleteButton.setEnabled(true);
                            refreshPreview(preview, quantityInput, priceInput,
                                    typeSpinner, row);
                            Ui.toast(activity, R.string.err_storage);
                        }
                    }
                });
            }
        });
    }

    private void submitSale(final AlertDialog dialog, final StockRow row,
                            EditText quantityInput, EditText priceInput, SaleType typeSpinner,
                            final Button sellButton, final Button deleteButton) {
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        if (saleInProgress) {
            return;
        }
        final long requested = ListRowSupport.parseAmount(quantityInput);
        if (requested < 1L || requested > row.stock.quantity()) {
            Ui.toast(activity, R.string.wh_error_quantity);
            return;
        }
        long price = ListRowSupport.parseAmount(priceInput);
        // Un precio de venta de 0 no es una venta: deja el lote "vendido" con
        // beneficio falso y contamina el historial y la tabla de precios. El
        // campo se precarga con el precio de Caerleon, que es 0 cuando el
        // objeto no tiene precio, así que este caso se daba de verdad.
        if (price <= 0L) {
            Ui.toast(activity, R.string.wh_error_price);
            return;
        }
        final int quantity = (int) requested;
        final long salePrice = price;
        final int saleBp = saleTaxBp(
                typeSpinner != null && typeSpinner.index() == 1, premium);

        final Repository repo = repository;
        if (repo == null) {
            Ui.toast(activity, R.string.err_storage);
            return;
        }

        saleInProgress = true;
        sellButton.setEnabled(false);
        deleteButton.setEnabled(false);
        typeSpinner.setEnabled(false);
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                boolean ok;
                try {
                    repo.sellStock(row.stock.id(), quantity, HOME_CITY, salePrice, saleBp);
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
                            Ui.toast(activity, R.string.wh_sold);
                            reload();
                            loadSales();
                        } else {
                            saleInProgress = false;
                            sellButton.setEnabled(true);
                            deleteButton.setEnabled(true);
                            typeSpinner.setEnabled(true);
                            Ui.toast(activity, R.string.err_storage);
                        }
                    }
                });
            }
        });
    }

    private void confirmDelete(final AlertDialog saleDialog, final StockRow row,
                               final Button sellButton, final Button deleteButton) {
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
                    public void onClick(DialogInterface confirmDialog, int which) {
                        deleteStock(saleDialog, row, sellButton, deleteButton);
                    }
                })
                .show();
    }

    private void deleteStock(final AlertDialog saleDialog, final StockRow row,
                             final Button sellButton, final Button deleteButton) {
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
                            Ui.toast(activity, R.string.wh_deleted);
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
    // Utilidades numéricas y de formato
    // ------------------------------------------------------------------

    /**
     * Color de un recurso con el contexto de la Activity (sustituye al
     * {@code getColor(int)} de la Activity original).
     */
    private int color(int resourceId) {
        final Activity activity = getActivity();
        return activity == null ? 0 : activity.getColor(resourceId);
    }

    // ------------------------------------------------------------------
    // Modelos
    // ------------------------------------------------------------------

    /* Existencia con su etiqueta de tier y la referencia de Caerleon. */
    /**
     * Tipo de venta del diálogo: antes era un {@code Spinner} nativo y era el
     * último control con el desplegable del sistema. Ahora es una fila con el
     * menú de la app y el índice se guarda aquí, no en la vista.
     */
    private final class SaleType {
        private final View row;
        private final TextView value;
        private final String[] labels;
        private int index;

        SaleType(View row, TextView value, String[] labels, int index) {
            this.row = row;
            this.value = value;
            this.labels = labels;
            this.index = index;
            paint();
        }

        int index() {
            return index;
        }

        void set(int next) {
            index = next;
            paint();
        }

        void setEnabled(boolean enabled) {
            row.setEnabled(enabled);
            row.setAlpha(enabled ? 1f : 0.5f);
        }

        private void paint() {
            if (value != null && labels != null && index >= 0 && index < labels.length) {
                value.setText(labels[index]);
            }
        }
    }

    private static final class StockRow {
        /** Se reemplaza al persistir el tipo de venta. */
        Stock stock;
        final String tierLabel;
        final long caerleon;
        final boolean hasPrice;
        /** true si el objeto existe en el catálogo y no se vende en el Mercado Negro. */
        final boolean noBlackMarket;
        long unit;
        long total;

        StockRow(Stock stock, String tierLabel, long caerleon, boolean noBlackMarket) {
            this.stock = stock;
            this.tierLabel = tierLabel;
            this.caerleon = caerleon;
            this.hasPrice = caerleon > 0L;
            this.noBlackMarket = noBlackMarket;
        }
    }

    /** Venta con la etiqueta de tier resuelta. */
    private static final class SaleRow {
        final Sale sale;
        final String tierLabel;

        private SaleRow(Sale sale, String tierLabel) {
            this.sale = sale;
            this.tierLabel = tierLabel;
        }

        static SaleRow of(Sale sale, String tierLabel) {
            return new SaleRow(sale, tierLabel);
        }
    }

    // ------------------------------------------------------------------
    // Adaptador de cada lista
    // ------------------------------------------------------------------

    /**
     * Adaptador de una de las dos listas: pinta existencias o ventas según su
     * {@code mode}, nunca las dos.
     *
     * <p>Las filas se reciclan con ViewHolder, así que el estado (contadores,
     * ganancia, chips, día, página) vive en el fragmento y se vuelca en
     * {@link #onBindViewHolder}: nada se pinta desde fuera del adaptador salvo
     * con {@code notifyDataSetChanged()}.</p>
     */
    private final class WarehouseAdapter
            extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

        /** La lista pinta existencias o filas de venta, no las dos. */
        static final int STOCK = 0;
        static final int SALES = 1;

        private final LayoutInflater inflater;
        private final int mode;

        WarehouseAdapter(LayoutInflater inflater, int mode) {
            this.inflater = inflater;
            this.mode = mode;
        }

        @Override
        public int getItemCount() {
            if (mode == SALES) {
                return sales.size();
            }
            // Antes de la primera carga no hay filas: si se devolvía 1 se
            // pintaba "almacén vacío" durante la lectura inicial.
            return stockItemCount();
        }

        @Override
        public int getItemViewType(int position) {
            if (mode == SALES) {
                return TYPE_SALE;
            }
            return rows.isEmpty() ? TYPE_STOCK_EMPTY : TYPE_STOCK;
        }

        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            int layout = viewType == TYPE_STOCK ? R.layout.item_warehouse_stock
                    : (viewType == TYPE_STOCK_EMPTY ? R.layout.item_warehouse_empty
                    : R.layout.item_sale_row);
            View view = inflater.inflate(layout, parent, false);
            switch (viewType) {
                case TYPE_STOCK:
                    createStockHolder(view);
                    break;
                case TYPE_STOCK_EMPTY:
                    // Sin ViewHolder propio: el aviso es texto fijo del XML.
                    break;
                default:
                    createSaleHolder(view);
                    break;
            }
            return new RowHolder(view);
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
            // Se pinta sobre la vista del ViewHolder: sin envoltorio ni vistas
            // «de repuesto». El aviso de almacén vacío viene entero en el XML.
            View view = holder.itemView;
            if (mode == SALES) {
                saleView(position, view);
            } else if (!rows.isEmpty()) {
                stockView(position, view);
            }
        }

        /** Existencia de esa posición, o {@code null} si no hay fila. */
        StockRow stockRowAt(int position) {
            return position >= 0 && position < rows.size() ? rows.get(position) : null;
        }

        /** Envoltorio mínimo: las vistas reales las manejan los *Holder de cada tipo. */
        private void headView(View view) {
            HeadHolder holder = (HeadHolder) view.getTag();
            if (holder == null) {
                holder = createHeadHolder(view);
            }
            if (stockLoaded) {
                holder.lotCount.setText(getResources().getQuantityString(
                        R.plurals.wh_lots, rows.size(), rows.size()));
                holder.totalValue.setText(getString(R.string.wh_value,
                        Ui.money(stockTotalValue)));
            } else {
                // Mismo marcador que el layout hasta que llega la primera carga.
                holder.lotCount.setText(R.string.main_placeholder);
                holder.totalValue.setText(R.string.main_placeholder);
            }
            syncMarket(holder.marketValue);
            bindMarketMenu(holder);
                return;
        }

        /**
         * Deja el texto del filtro en el mercado activo. Lo hace el adaptador
         * porque la cabecera se recicla y hay que repintarla al enlazarla.
         */
        private void syncMarket(TextView value) {
            if (value == null || marketOptions == null) {
                return;
            }
            int index = ListRowSupport.marketIndex(marketOptions, marketLabel(marketFilter));
            String label = marketOptions.length > 0 ? marketOptions[index] : "";
            if (!label.contentEquals(value.getText())) {
                value.setText(label);
            }
        }

        /**
         * Engancha el selector de mercado: la lista se abre superpuesta bajo la
         * fila, sin empujar las existencias.
         */
        private void bindMarketMenu(HeadHolder holder) {
            final Activity activity = getActivity();
            if (activity == null || holder == null || holder.market == null
                    || marketOptions == null || marketOptions.length == 0) {
                return;
            }
            final String[] options = marketOptions.clone();
            int selected = ListRowSupport.marketIndex(options, marketLabel(marketFilter));
            Dropdown.attach(holder.market, options, selected, new Dropdown.OnPick() {
                @Override
                public void pick(int index) {
                    String next = index <= 0 || index > marketKeys.length
                            ? null : marketKeys[index - 1];
                    if (next == null ? marketFilter == null : next.equals(marketFilter)) {
                        return;
                    }
                    marketFilter = next;
                    reload();
                    refresh();
                }
            });
        }

        // -- Fila de existencias ----------------------------------------

        private void stockView(final int position, View view) {
            StockHolder holder = (StockHolder) view.getTag();
            if (holder == null) {
                holder = createStockHolder(view);
            }
            // El bloque lo pinta la propia fila (row_stock): aquí no se pinta
            // otro fondo o se vería una franja clara debajo de cada bloque.
            final StockRow row = stockRowAt(position);
            if (row == null || row.stock == null) {
                view.setOnClickListener(null);
                return;
            }
            // Solo las existencias abren el diálogo de venta.
            view.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View clicked) {
                    showSaleDialog(row);
                }
            });
            Stock stock = row.stock;
            // Se limpia el icono antes de cargar: al reciclar la fila se veía
            // un instante el icono del objeto anterior.
            holder.icon.setImageDrawable(null);
            Icons.load(holder.icon, stock.itemId(), ICON_PX);
            holder.bmTag.setVisibility(row.noBlackMarket ? View.VISIBLE : View.GONE);
            holder.title.setText(stock.itemName());
            holder.meta.setText(getString(R.string.wh_row_meta,
                    ListRowSupport.safe(row.tierLabel),
                    ListRowSupport.qualityLabel(qualities, stock.quality())));
            holder.subtitle.setText(getString(R.string.wh_row_sub,
                    stock.market(), Ui.number(stock.quantity()), Ui.money(stock.priceWithTax())));
            if (row.hasPrice) {
                holder.profit.setText(Ui.signed(row.total));
                holder.profit.setTextColor(color(row.total < 0L ? R.color.danger : R.color.gain));
            } else {
                holder.profit.setText(R.string.wh_no_price);
                holder.profit.setTextColor(color(R.color.text_muted));
            }
                return;
        }

        /**
         * Insignia "SIN BM" de la fila. Se crea una sola vez por vista (queda
         * en su ViewHolder) y se inserta bajo la línea de mercado de la columna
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

        // -- Cabecera del historial -------------------------------------

        private void salesHeadView(View view) {
            SalesHeadHolder holder = (SalesHeadHolder) view.getTag();
            if (holder == null) {
                holder = createSalesHeadHolder(view);
            }
            holder.profit.setText(getString(R.string.wh_period_profit,
                    Ui.signed(salesPeriodProfit)));
            holder.profit.setTextColor(color(salesPeriodProfit < 0L
                    ? R.color.danger : R.color.gain));
            for (int i = 0; i < holder.chips.length; i++) {
                boolean active = PERIODS[i] == salesPeriod;
                holder.chips[i].setBackgroundResource(active
                        ? R.drawable.bg_chip_selected : R.drawable.bg_chip);
                holder.chips[i].setTextColor(color(active
                        ? R.color.m3_on_secondary_container : R.color.m3_on_surface_variant));
            }
            boolean day = salesDayStart > 0L && dayFormat != null;
            holder.calendar.setBackgroundResource(day
                    ? R.drawable.bg_chip_selected : R.drawable.bg_chip);
            if (day) {
                holder.calendar.setText(dayFormat.format(new Date(salesDayStart)));
                holder.calendar.setTextColor(color(R.color.m3_on_secondary_container));
            } else {
                holder.calendar.setText(R.string.wh_period_calendar);
                holder.calendar.setTextColor(color(R.color.m3_on_surface_variant));
            }
                return;
        }

        // -- Fila de venta ----------------------------------------------

        private void saleView(final int position, View view) {
            SaleHolder holder = (SaleHolder) view.getTag();
            if (holder == null) {
                holder = createSaleHolder(view);
            }
            SaleRow row = position >= 0 && position < sales.size()
                    ? sales.get(position) : null;
            if (row == null || row.sale == null) {
                return;
            }
            Sale sale = row.sale;
            if (holder.icon != null) {
                holder.icon.setImageDrawable(null);
                Icons.load(holder.icon, sale.itemId(), ICON_PX);
            }
            // El nombre va solo en el título (hasta dos líneas) y el
            // tier/calidad/cantidad bajan a su propia línea: antes todo junto
            // cortaba los nombres largos.
            holder.title.setText(ListRowSupport.safe(sale.itemName()));
            if (holder.meta != null) {
                holder.meta.setText(getString(R.string.wh_sale_row_meta,
                        ListRowSupport.safe(row.tierLabel),
                        ListRowSupport.qualityLabel(qualities, sale.quality()),
                        sale.quantity()));
            }
            if (dateFormat != null) {
                holder.date.setText(dateFormat.format(new Date(sale.at())));
            }
            holder.profit.setText(Ui.signed(sale.netProfit()));
            holder.profit.setTextColor(color(sale.netProfit() < 0L
                    ? R.color.danger : R.color.gain));
                return;
        }

        // -- Pie del historial ------------------------------------------

        private void salesFooterView(View view) {
            FootHolder holder = (FootHolder) view.getTag();
            if (holder == null) {
                holder = createFootHolder(view);
            }
            int total = salesTotalPages();
            boolean showPager = total > 1;
            if (holder.pager != null) {
                holder.pager.setVisibility(showPager ? View.VISIBLE : View.GONE);
                if (showPager) {
                    Pager.render(holder.pager, currentSalesPage(), total,
                            salesPagerCallback);
                }
            }
            if (holder.empty != null) {
                boolean empty = salesLoaded && periodSales.isEmpty();
                holder.empty.setVisibility(empty ? View.VISIBLE : View.GONE);
            }
                return;
        }

        // -- ViewHolders ------------------------------------------------

        /**
         * Crea el ViewHolder de la cabecera y lo deja en la etiqueta de la vista.
         * Se usa desde {@link #onCreateViewHolder} y como red de seguridad si
         * llega una vista sin etiqueta.
         */
        private HeadHolder createHeadHolder(View view) {
            HeadHolder holder = new HeadHolder();
            holder.lotCount = (TextView) view.findViewById(R.id.wh_lot_count);
            holder.totalValue = (TextView) view.findViewById(R.id.wh_total_value);
            holder.market = view.findViewById(R.id.stock_filter);
            holder.marketValue = (TextView) view.findViewById(R.id.stock_filter_value);
            view.setTag(holder);
            return holder;
        }

        /** Crea el ViewHolder de una fila de existencias (y su insignia "SIN BM"). */
        private StockHolder createStockHolder(View view) {
            StockHolder holder = new StockHolder();
            holder.title = (TextView) view.findViewById(R.id.stock_item);
            holder.meta = (TextView) view.findViewById(R.id.stock_meta);
            holder.subtitle = (TextView) view.findViewById(R.id.stock_sub);
            holder.profit = (TextView) view.findViewById(R.id.stock_profit);
            holder.icon = (ImageView) view.findViewById(R.id.stock_icon);
            holder.bmTag = createBmTag(view);
            view.setTag(holder);
            return holder;
        }

        /** Crea el ViewHolder de la cabecera del historial y cablea sus chips. */
        private SalesHeadHolder createSalesHeadHolder(View view) {
            SalesHeadHolder holder = new SalesHeadHolder();
            holder.profit = (TextView) view.findViewById(R.id.sales_period_profit);
            holder.calendar = (TextView) view.findViewById(R.id.sales_period_calendar);
            holder.chips = new TextView[] {
                    (TextView) view.findViewById(R.id.sales_period_day),
                    (TextView) view.findViewById(R.id.sales_period_week),
                    (TextView) view.findViewById(R.id.sales_period_month),
                    (TextView) view.findViewById(R.id.sales_period_all)
            };
            for (int i = 0; i < holder.chips.length; i++) {
                final long period = PERIODS[i];
                holder.chips[i].setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View clicked) {
                        selectPeriod(period);
                    }
                });
            }
            holder.calendar.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View clicked) {
                    pickSalesDay();
                }
            });
            view.setTag(holder);
            return holder;
        }

        /** Crea el ViewHolder de una fila del historial de ventas. */
        private SaleHolder createSaleHolder(View view) {
            SaleHolder holder = new SaleHolder();
            holder.icon = (ImageView) view.findViewById(R.id.sale_icon);
            holder.title = (TextView) view.findViewById(R.id.sale_item);
            holder.meta = (TextView) view.findViewById(R.id.sale_meta);
            holder.date = (TextView) view.findViewById(R.id.sale_date);
            holder.profit = (TextView) view.findViewById(R.id.sale_profit);
            view.setTag(holder);
            return holder;
        }

        /** Crea el ViewHolder del pie del historial (paginación y aviso de vacío). */
        private FootHolder createFootHolder(View view) {
            FootHolder holder = new FootHolder();
            holder.pager = (LinearLayout) view.findViewById(R.id.sales_pager);
            holder.empty = (TextView) view.findViewById(R.id.sales_empty);
            view.setTag(holder);
            return holder;
        }

        final class RowHolder extends RecyclerView.ViewHolder {
            RowHolder(View view) {
                super(view);
            }
        }

        private final class HeadHolder {
            TextView lotCount;
            TextView totalValue;
            View market;
            TextView marketValue;
        }

        /** Vistas de una fila de almacén reciclada. */
        private final class StockHolder {
            TextView title;
            TextView meta;
            TextView subtitle;
            TextView profit;
            ImageView icon;
            TextView bmTag;
        }

        /** Vistas de la cabecera del historial. */
        private final class SalesHeadHolder {
            TextView profit;
            TextView calendar;
            TextView[] chips;
        }

        /** Vistas de una fila de venta reciclada. */
        private final class SaleHolder {
            ImageView icon;
            TextView title;
            TextView meta;
            TextView date;
            TextView profit;
        }

        /** Vistas del pie del historial. */
        private final class FootHolder {
            LinearLayout pager;
            TextView empty;
        }
    }

    // ------------------------------------------------------------------

    // Filas de la lista de existencias
    // ------------------------------------------------------------------

    /** Filas que ocupan las existencias: una por lote, o la del aviso vacío. */
    private int stockItemCount() {
        if (!stockLoaded) {
            return 0;
        }
        return rows.isEmpty() ? 1 : rows.size();
    }
}

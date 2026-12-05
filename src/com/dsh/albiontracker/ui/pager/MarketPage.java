package com.dsh.albiontracker.ui.pager;

import com.dsh.albiontracker.AppLog;

import android.app.Activity;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import androidx.fragment.app.Fragment;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import android.widget.TextView;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.data.Item;
import com.dsh.albiontracker.data.PriceApi;
import com.dsh.albiontracker.data.Repository;
import com.dsh.albiontracker.ui.Dropdown;
import com.dsh.albiontracker.ui.Icons;
import com.dsh.albiontracker.ui.Notices;
import com.dsh.albiontracker.ui.Pager;
import com.dsh.albiontracker.ui.SelectionState;
import com.dsh.albiontracker.ui.TreePicker;
import com.dsh.albiontracker.ui.Ui;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Pestaña Mercado: precios de los objetos del catálogo por mercado y calidad.
 *
 * <p>La pantalla se organiza con campos de mercado, categoría, tier y
 * encantamiento, un buscador global y un selector de calidad. La categoría, la
 * subcategoría y el tipo se eligen en el diálogo jerárquico
 * {@link TreePicker} y se guardan como texto; cambiar cualquiera de los
 * filtros vuelve a cargar objetos y precios, y cada respuesta se aplica solo si
 * sigue siendo la última petición.</p>
 *
 * <p>El buscador tiene prioridad: con texto no vacío ignora categoría,
 * subcategoría, tipo, tier y encantamiento y busca en TODO el catálogo con
 * {@link Repository#searchItems(String, String, String, int, boolean)}; con el
 * texto vacío vuelve al filtro por categoría, subcategoría, tipo, tier y
 * encantamiento. En el Mercado Negro solo aparecen objetos vendibles allí: la
 * consulta usa {@code blackMarketOnly = true}; en el resto de mercados no se
 * filtra.</p>
 *
 * <p>La lista carga en memoria, en un hilo de fondo, <b>todos</b> los objetos que
 * cumplen el filtro (sin tope alguno) y pinta solo {@value #PAGE} por página
 * con la barra numerada compartida {@link Pager}, que queda debajo de
 * {@code market_list}. Cambiar mercado, categoría, tier, encantamiento o el
 * buscador vuelve a la página 1. Cada fila lleva su icono de 44dp, el nombre
 * (en español cuando hay traducción), el nivel y el tipo, y a la derecha el
 * precio del mercado y calidad activos (o "—"). Las filas las pinta
 * {@link MarketListAdapter}, que sigue siendo un {@code RecyclerView.Adapter}
 * pero solo lee lo que la página le publica.</p>
 *
 * <p>El botón "Actualizar precios" descarga de AODP la selección actual para el
 * mercado y las cinco calidades; {@link PriceApi} trocea en lotes de 100 ids,
 * los espacia y reintenta los limitados. Cada lote se guarda al vuelo con
 * {@link Repository#applyQuotes(List)} en el mismo hilo de fondo, así que si el
 * usuario sale a mitad lo descargado ya está en disco; al terminar se hace un
 * último guardado con lo que quede pendiente y se recarga la lista. Si la
 * sincronización está desactivada en Ajustes, avisa y no toca la red. Ese
 * proceso —estado, tandas, cooldown y avisos— vive en {@link MarketSync}.</p>
 *
 * <p>Tocar una fila abre {@code dialog_price} ({@link MarketItemDialog}), el
 * mismo diálogo de objeto que el Catálogo pero con edición: la rejilla 3x3 con
 * los ocho mercados (ciudad, precio y "17/11 16h05 · hace 12 min") y
 * "Sincronizar objeto" en la novena celda, y debajo el campo de precio con
 * Guardar ({@link Repository#setPrice(String, String, int, long)}) y Quitar
 * ({@link Repository#removePrice(String, String, int)}) para el mercado y la
 * calidad de la pantalla (el diálogo no trae selector de ciudad).</p>
 *
 * <p>Esta página es la coordinadora: vida del fragmento, filtros, estado de la
 * lista y paginación. El adaptador, la ficha y la descarga de precios viven en
 * sus propias clases del paquete y piden a la página solo lo que necesitan por
 * interfaz ({@link MarketListAdapter.Data}, {@link MarketItemDialog.Host} y
 * {@link MarketSync.Host}), así que ninguna de ellas puede tocar estado ajeno.</p>
 *
 * <p>Toda la E/S y la red van fuera del hilo principal; los errores de datos
 * se reducen a {@code err_storage} y nunca cierran la pantalla.</p>
 *
 * <p>Es la misma lógica que {@code MarketActivity} (que no se toca) pero como
 * {@link Fragment} del framework para la página 3 de {@link PagerActivity}: la
 * vista es {@code R.layout.activity_market}, los {@code findViewById} se hacen
 * sobre el {@code root} de {@link #onCreateView} y el contexto es
 * {@link #getActivity()}. La barra {@code appbar} del layout se oculta porque el
 * pager ya pinta la suya y no se instala {@code AppShell}; el
 * {@link Repository} es propio de la página y se cierra en
 * {@link #onDestroyView()}. Los hilos y {@code Runnable} que tocan vistas
 * comprueban {@link #alive()} antes de hacerlo.</p>
 */
public final class MarketPage extends BasePage {

    /**
     * Filas que se pintan por página. Ya no es un tope de resultados: en
     * memoria están todos los objetos del filtro y la barra numerada
     * compartida {@link Pager} pinta {@value #PAGE} por página.
     */
    private static final int PAGE = 100;

    /** Filas cuyos iconos se adelantan tras cargar la lista. */
    private static final int PREFETCH = 16;

    private static final String STATE_MARKET = "market.market_index";
    private static final String STATE_QUALITY = "market.quality";
    private static final String STATE_CATEGORY = "market.category";
    private static final String STATE_SUBCATEGORY = "market.subcategory";
    private static final String STATE_LINE = "market.line";
    private static final String STATE_LINE_NAME = "market.line_name";
    private static final String STATE_TIER = "market.tier";
    private static final String STATE_ENCHANT = "market.enchant";
    private static final String STATE_MARKET_ALL = "market.market_all";
    private static final String STATE_FAV_ONLY = "market.fav_only";
    private static final String STATE_SORT = "market.sort";

    private Repository repository;

    private TextView fieldMarket;
    private TextView fieldTree;
    private TextView fieldTier;
    private TextView fieldEnchant;
    private EditText searchInput;
    private TextView syncButton;
    /**
     * Barra determinada del panel de sincronización (0..100 %). Se pinta solo
     * mientras dura una descarga y se oculta al terminar o al cancelar; nunca
     * queda una barra colgada sobre la lista.
     */
    private LinearProgressIndicator syncProgress;
    private RecyclerView listView;
    private View emptyState;
    private LinearLayout pagerBar;

    private MarketListAdapter adapter;

    /** Ficha del objeto abierta ahora mismo; {@code null} si no hay ninguna. */
    private MarketItemDialog itemDialog;

    /** Claves canónicas de mercado, en el orden de {@link Repository#markets()}. */
    private final ArrayList<String> marketKeys = new ArrayList<String>();

    /**
     * Todos los objetos que cumplen el filtro actual, cargados en memoria sin
     * tope. {@link #rows} contiene solo la página activa de esta lista.
     */
    private final ArrayList<Item> allItems = new ArrayList<Item>();

    /** Oferta más barata por objeto (ciudad + precio) de todo lo guardado. */
    private volatile java.util.Map<String, com.dsh.albiontracker.data.Repository.Deal> cheapest =
            new java.util.HashMap<String, com.dsh.albiontracker.data.Repository.Deal>();

    /** Precio del Mercado Negro por objeto. */
    private volatile java.util.Map<String, Long> blackMarket =
            new java.util.HashMap<String, Long>();

    /** 0 alfabético, 1 precio descendente, 2 precio ascendente. */
    private int sortMode;

    /** Objetos del filtro, sin ordenar: la vista aplica orden y filtros. */
    private final ArrayList<Item> baseItems = new ArrayList<Item>();

    /** Calidad del precio mostrado cuando el filtro es "Todas". */
    private volatile java.util.Map<String, Integer> priceQuality =
            new java.util.HashMap<String, Integer>();

    /** Precio por objeto de la última carga ({@code item_id -> precio}). */
    private final HashMap<String, Long> prices = new HashMap<String, Long>();

    /** Filas de la página activa ({@value #PAGE} como máximo). */
    private final ArrayList<Item> rows = new ArrayList<Item>();

    /** Página activa, base 1. Cualquier cambio de filtro la devuelve a 1. */
    private int page = 1;

    private String[] qualities = new String[0];

    /** Índice del mercado activo dentro de {@link #marketKeys}. */
    private int marketIndex;

    /** El selector está en "Todos": no filtra por mercado. */
    private boolean marketAll = true;

    /** 1..5 (Normal..Obra Maestra). */
    private int quality;

    /** Categoría activa; {@code null} = todo el catálogo. */
    private String treeCategory;

    /** Subcategoría activa; {@code null} = toda la categoría. */
    private String treeSubcategory;

    /** Línea activa ({@code lineId()}); {@code null} = todos los tipos. */
    private String treeLine;

    /** Nombre visible de la línea activa, para el campo. */
    private String treeLineName;

    /** Tier activo: 0 = todos, 4..8 = T4..T8. */
    private int tierFilter;

    /** Encantamiento activo: -1 = todos, 0..3 = .0...3. */
    private int enchantFilter = -1;

    /** Solo favoritos del mercado actual. */
    private boolean favOnly;

    /** {@code true} cuando la página puede pedir ya la lista de objetos. */
    private boolean treeLoaded;

    /** Descarta respuestas de carga antiguas de la lista. */
    private int itemsToken;

    /**
     * Sincronización de precios: estado, tandas, pausas y avisos viven en
     * {@link MarketSync}; la página solo le presta el hilo y el botón.
     */
    private final MarketSync sync = new MarketSync(new SyncHome(), new SyncThreadStarter());

    /** Estados de la lista que lee el adaptador; se lee, no se modifica. */
    private final AdapterData adapterData = new AdapterData();

    /** Toque de fila: abre la ficha del objeto. */
    private final RowClick rowClick = new RowClick();

    /** Lo que la ficha ({@link MarketItemDialog}) puede preguntar y avisar. */
    private final DialogHome dialogHome = new DialogHome();

    /** Hilo de la sincronización en curso; se interrumpe al cerrar la pantalla. */
    private Thread syncThread;

    private final Handler handler = new Handler(Looper.getMainLooper());

    /** Recarga diferida de la lista mientras el usuario escribe. */
    private final Runnable searchReload = new Runnable() {
        @Override
        public void run() {
            reloadItems();
        }
    };

    /** Toque en la barra de páginas: salta a la página elegida. */
    private final Pager.OnPage pagerClick = new Pager.OnPage() {
        @Override
        public void onPage(int next) {
            goToPage(next);
        }
    };

    private final Runnable errorToast = new Runnable() {
        @Override
        public void run() {
            final Activity activity = getActivity();
            if (!alive() || activity == null) {
                return;
            }
            Ui.toast(activity, R.string.err_storage);
        }
    };

    // ------------------------------------------------------------------
    // Ciclo de vida
    // ------------------------------------------------------------------

    /**
     * Infla la vista de la pestaña, engancha los controles y deja la página
     * lista para cargar la lista (la primera consulta la lanza
     * {@link #onPageEnter()}).
     *
     * <p>La barra {@code appbar} del layout se oculta porque el pager ya pinta
     * la suya; el {@link Repository} es propio de la página y se cierra en
     * {@link #onDestroyView()}. El estado guardado del fragmento devuelve la
     * selección tras una recreación de la Activity.</p>
     */
    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        final View root = inflater.inflate(R.layout.activity_market, container, false);

        // El pager ya pinta la barra superior de la app: la del layout sobra.
        ListRowSupport.hideAppbar(root);
        com.dsh.albiontracker.ui.AdaptivePanes.apply(root, R.id.mk_filters, R.id.mk_results, 340);
        // La Activity no se reinfla al rotar: el modo de página baja se
        // monta y desmonta desde el aviso de tamaño (A-09).
        com.dsh.albiontracker.ui.AdaptivePanes.watchLowHeight(
                root, R.id.mk_filters, R.id.mk_results);

        final Activity activity = getActivity();
        if (activity == null) {
            return root;
        }
        // Repositorio propio de la página: se libera en onDestroyView().
        repository = new Repository(activity);
        qualities = getResources().getStringArray(R.array.qualities);

        // La vista puede recrearse: el fragmento vuelve a arrancar sus hilos.
        sync.reset();
        if (savedInstanceState != null) {
            marketIndex = savedInstanceState.getInt(STATE_MARKET, 0);
            // 0 = "Todas": pasarlo por clampQuality lo convertía en Normal al rotar.
            quality = Math.max(0, Math.min(5, savedInstanceState.getInt(STATE_QUALITY, 0)));
            treeCategory = savedInstanceState.getString(STATE_CATEGORY);
            treeSubcategory = savedInstanceState.getString(STATE_SUBCATEGORY);
            treeLine = savedInstanceState.getString(STATE_LINE);
            treeLineName = savedInstanceState.getString(STATE_LINE_NAME);
            tierFilter = ListPageSupport.clampTier(
                    savedInstanceState.getInt(STATE_TIER, 0));
            enchantFilter = ListPageSupport.clampEnchant(
                    savedInstanceState.getInt(STATE_ENCHANT, -1));
            // El selector de mercado, el filtro de favoritos y el orden: sin
            // esto, al morir el proceso la lista volvía a «Todos».
            marketAll = savedInstanceState.getBoolean(STATE_MARKET_ALL, true);
            favOnly = savedInstanceState.getBoolean(STATE_FAV_ONLY, false);
            sortMode = Math.max(0, Math.min(2, savedInstanceState.getInt(STATE_SORT, 0)));
        } else {
            // La pantalla arranca siempre en "Todos los objetos": solo se
            // recupera la selección que el usuario haya elegido en esta misma
            // sesión (SelectionState es estado del proceso, nunca de disco).
            treeCategory = SelectionState.category();
            treeSubcategory = SelectionState.subcategory();
            treeLine = SelectionState.line();
            treeLineName = SelectionState.lineName();
        }

        ListPageSupport.loadMarketKeys(marketKeys, repository);
        // El estado guardado puede traer un índice que ya no exista.
        marketIndex = clampMarket(marketIndex);
        bindViews(root);

        adapter = new MarketListAdapter(activity, inflater, adapterData, rowClick);
        listView.setLayoutManager(new LinearLayoutManager(activity));
        // Separación de 6dp entre tarjetas, la misma que en Catálogo.
        listView.addItemDecoration(
                com.dsh.albiontracker.ui.ListDecoration.gap(dp(6)));
        listView.setAdapter(adapter);

        syncButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                // Mientras descarga, el mismo botón cancela; antes quedaba
                // deshabilitado y no había forma de parar una pasada.
                if (sync.isSyncing()) {
                    final Activity current = getActivity();
                    sync.cancel();
                    setSyncBusy(false);
                    com.dsh.albiontracker.ui.Notices.clearProgress();
                    if (current != null) {
                        Ui.toast(current, R.string.mk_sync_cancelled);
                    }
                    return;
                }
                syncPrices();
            }
        });

        setupFields();
        setupSearch();
        renderFields();

        // B-26: el árbol de categorías no aporta nada a esta página. Antes se
        // lanzaba `catalogTree()` en segundo plano solo para esperar su fin
        // (agregación completa sobre `items` descartada); ahora el árbol se da
        // por listo y el primer `reloadItems()` lo hace onPageEnter().
        treeLoaded = true;
        return root;
    }

    @Override
    public void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_MARKET, marketIndex);
        outState.putInt(STATE_QUALITY, quality);
        outState.putString(STATE_CATEGORY, treeCategory);
        outState.putString(STATE_SUBCATEGORY, treeSubcategory);
        outState.putString(STATE_LINE, treeLine);
        outState.putString(STATE_LINE_NAME, treeLineName);
        outState.putInt(STATE_TIER, tierFilter);
        outState.putInt(STATE_ENCHANT, enchantFilter);
        outState.putBoolean(STATE_MARKET_ALL, marketAll);
        outState.putBoolean(STATE_FAV_ONLY, favOnly);
        outState.putInt(STATE_SORT, sortMode);
    }

    /**
     * Corta los hilos de la página y libera diálogos, vistas y el repositorio
     * al destruirse la vista del fragmento (sustituye a {@code onDestroy} de
     * {@code MarketActivity}).
     */
    @Override
    public void onDestroyView() {
        final boolean wasSyncing = sync.cancel();
        itemsToken++;
        // Una sincronización en curso deja de pedir lotes al cerrar la vista.
        Thread running = syncThread;
        syncThread = null;
        if (running != null) {
            running.interrupt();
        }
        if (wasSyncing) {
            // La entrada de progreso no puede quedarse colgada en la campana, y
            // lo ya descargado se guardó lote a lote: se avisa de la cancelación.
            Notices.clearProgress();
            Notices.add(getString(R.string.shell_sync_cancelled_title),
                    getString(R.string.shell_sync_cancelled_detail), false);
        }
        handler.removeCallbacks(searchReload);
        handler.removeCallbacks(errorToast);
        if (itemDialog != null) {
            itemDialog.dismiss();
            itemDialog = null;
        }
        if (repository != null) {
            try {
                repository.close();
            } catch (RuntimeException error) {
                AppLog.failure("MarketPage", "MarketPage#onDestroyView", error);
                // La vista ya no está: no hay dónde mostrar el aviso.
            }
            repository = null;
        }
        fieldMarket = null;
        fieldTree = null;
        fieldTier = null;
        fieldEnchant = null;
        searchInput = null;
        syncButton = null;
        syncProgress = null;
        listView = null;
        emptyState = null;
        pagerBar = null;
        adapter = null;
        super.onDestroyView();
    }

    /** Engancha los controles del layout sobre la vista raíz del fragmento. */
    private void bindViews(View root) {
        fieldMarket = (TextView) root.findViewById(R.id.field_market);
        fieldTree = (TextView) root.findViewById(R.id.field_tree);
        fieldTier = (TextView) root.findViewById(R.id.field_tier);
        fieldEnchant = (TextView) root.findViewById(R.id.field_enchant);

        final TextView qualityField = (TextView) root.findViewById(R.id.field_quality);
        Dropdown.register(qualityField);
        if (qualityField != null) {
            qualityField.setText(qualityLabel());
            qualityField.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    showQualityMenu(qualityField);
                }
            });
        }

        final TextView flips = (TextView) root.findViewById(R.id.mk_flips);
        if (flips != null) {
            flips.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    startActivity(new android.content.Intent(getActivity(),
                            com.dsh.albiontracker.ui.FlipsActivity.class));
                }
            });
        }
        final TextView favChip = (TextView) root.findViewById(R.id.mk_fav_chip);
        if (favChip != null) {
            favChip.setText(getString(R.string.mk_fav_chip_n, 0));
            // El filtro de favoritos puede venir restaurado: el chip lo refleja.
            favChip.setTextColor(getResources().getColor(
                    favOnly ? R.color.gold : R.color.text_secondary, null));
            // El COUNT(*) de favoritos no se hace en el hilo principal.
            final Repository favRepo = repository;
            if (favRepo != null) {
                com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
                    @Override
                    public void run() {
                        // La vista pudo cerrarse —y su Repository con ella—
                        // mientras la tarea esperaba turno en el hilo de datos.
                        if (!alive() || repository != favRepo) {
                            return;
                        }
                        final int count;
                        try {
                            count = favRepo.favoritesCount();
                        } catch (RuntimeException error) {
                            AppLog.failure("MarketPage", "MarketPage#bindViews", error);
                            return;
                        }
                        final Activity host = getActivity();
                        if (host == null) {
                            return;
                        }
                        host.runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (alive() && favChip != null) {
                                    favChip.setText(getString(R.string.mk_fav_chip_n, count));
                                }
                            }
                        });
                    }
                });
            }
            favChip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    favOnly = !favOnly;
                    favChip.setTextColor(getResources().getColor(
                            favOnly ? R.color.gold : R.color.text_secondary, null));
                    reloadItems();
                }
            });
        }

        final TextView sortField = (TextView) root.findViewById(R.id.field_sort);
        Dropdown.register(sortField);
        if (sortField != null) {
            // El orden puede venir restaurado: el campo debe decir cuál es.
            if (sortMode == 1) {
                sortField.setText(R.string.mk_sort_price_desc);
            } else if (sortMode == 2) {
                sortField.setText(R.string.mk_sort_price_asc);
            }
            sortField.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    showSortMenu(sortField);
                }
            });
        }
        searchInput = (EditText) root.findViewById(R.id.market_search);
        com.dsh.albiontracker.ui.ClientUi.clearButton(getActivity(), searchInput);
        syncButton = (TextView) root.findViewById(R.id.market_sync);
        syncProgress = (LinearProgressIndicator) root.findViewById(R.id.market_sync_progress);
        listView = (RecyclerView) root.findViewById(R.id.market_list);
        emptyState = root.findViewById(R.id.market_empty);
        pagerBar = (LinearLayout) root.findViewById(R.id.market_pager);
    }

    // ------------------------------------------------------------------
    // Mercados
    // ------------------------------------------------------------------

    private String currentMarket() {
        if (marketAll) {
            return null;
        }
        int index = clampMarket(marketIndex);
        if (marketKeys.isEmpty() || index >= marketKeys.size()) {
            return Repository.MARKET_BLACK;
        }
        return marketKeys.get(index);
    }

    /**
     * Clave de la marca de "cuándo se preguntó" por mercado, calidad y línea.
     *
     * <p>Antes solo llevaba mercado y calidad, así que sincronizar una
     * subcategoría marcaba el mercado entero como «preguntado hace poco»: la
     * siguiente categoría, dentro de los 10 minutos, no descargaba nada y el
     * aviso decía «Precios al día».</p>
     */
    private String syncKey(String market, int quality) {
        return (market == null ? "" : market.replace(' ', '_')) + "_" + quality
                + "_" + syncLine();
    }

    /** Firma de lo que se está sincronizando: línea, tier, encantamiento o búsqueda. */
    private String syncLine() {
        String query = ListPageSupport.searchText(searchInput);
        if (query.length() > 0) {
            return "q-" + query.trim().toLowerCase(java.util.Locale.ROOT);
        }
        String sub = currentSubcategory();
        String line = currentLineKey();
        return "l-" + (sub == null ? "" : sub) + "-" + (line == null ? "" : line)
                + "-" + tierFilter + "-" + enchantFilter;
    }

    private int clampMarket(int value) {
        if (value < 0) {
            return 0;
        }
        if (value >= marketKeys.size()) {
            return marketKeys.isEmpty() ? 0 : marketKeys.size() - 1;
        }
        return value;
    }

    // ------------------------------------------------------------------
    // Campos de filtro
    // ------------------------------------------------------------------

    private void setupFields() {
        Dropdown.register(fieldMarket);
        Dropdown.register(fieldTree);
        Dropdown.register(fieldTier);
        Dropdown.register(fieldEnchant);
        fieldMarket.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                showMarketMenu(view);
            }
        });
        fieldTree.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                openPicker(view);
            }
        });
        fieldTier.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                showTierMenu(view);
            }
        });
        fieldEnchant.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                showEnchantMenu(view);
            }
        });
    }

    private void showMarketMenu(final View field) {
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        // "Todos" primero: sin filtro de mercado.
        String[] items = new String[marketKeys.size() + 1];
        items[0] = getString(R.string.mk_market_all);
        for (int i = 0; i < marketKeys.size(); i++) {
            items[i + 1] = marketKeys.get(i);
        }
        int selected = marketAll ? 0 : clampMarket(marketIndex) + 1;
        Dropdown.attachAndOpen(field, items, selected,
                new Dropdown.OnPick() {
                    @Override
                    public void pick(int index) {
                        if (index <= 0) {
                            marketAll = true;
                        } else {
                            int next = clampMarket(index - 1);
                            if (!marketAll && next == marketIndex) {
                                return;
                            }
                            marketAll = false;
                            marketIndex = next;
                        }
                        SelectionState.set(treeCategory, treeSubcategory, treeLine, treeLineName);
                        renderFields();
                        reloadItems();
                        com.dsh.albiontracker.ui.AlertCheck.check(activity);
                    }
                });
    }

    /** Menú del tier: "Todos" y T4..T8. */
    private void showTierMenu(final View field) {
        ListPageSupport.showTierMenu(getActivity(), field, tierFilter,
                new ListPageSupport.OnFilterPick() {
                    @Override
                    public void onFilterPick(int value) {
                        tierFilter = value;
                        SelectionState.set(treeCategory, treeSubcategory, treeLine, treeLineName);
                        renderFields();
                        reloadItems();
                    }
                });
    }

    /** Menú del encantamiento: "Todos" y .0 .1 .2 .3. */
    private void showEnchantMenu(final View field) {
        ListPageSupport.showEnchantMenu(getActivity(), field, enchantFilter,
                new ListPageSupport.OnFilterPick() {
                    @Override
                    public void onFilterPick(int value) {
                        enchantFilter = value;
                        SelectionState.set(treeCategory, treeSubcategory, treeLine, treeLineName);
                        renderFields();
                        reloadItems();
                    }
                });
    }

    /** Abre el diálogo jerárquico {@link TreePicker} con la selección actual. */
    private void openPicker(View anchor) {
        ListPageSupport.openTreePicker(getActivity(), anchor, repository,
                treeCategory, treeSubcategory, treeLine, treeLineName,
                new ListPageSupport.OnTreePicked() {
                    @Override
                    public void onTreePicked(String category, String subcategory,
                                             String line, String lineName) {
                        treeCategory = category;
                        treeSubcategory = subcategory;
                        treeLine = line;
                        treeLineName = lineName;
                        SelectionState.set(treeCategory, treeSubcategory, treeLine, treeLineName);
                        renderFields();
                        reloadItems();
                    }
                });
    }

    /** Pinta los campos de mercado, categoría, tier, encantamiento y calidad. */
    private void renderFields() {
        if (fieldMarket != null) {
            String market = marketAll ? getString(R.string.mk_market_all)
                    : (marketKeys.isEmpty() ? Repository.MARKET_BLACK
                            : marketKeys.get(clampMarket(marketIndex)));
            fieldMarket.setText(getString(R.string.mk_field_value, market));
        }
        if (fieldTree != null) {
            fieldTree.setText(getString(R.string.tree_field, treePath()));
        }
        ListPageSupport.renderTierField(getActivity(), fieldTier, tierFilter);
        ListPageSupport.renderEnchantField(getActivity(), fieldEnchant, enchantFilter);
    }

    /** "Todo el catálogo" o "Armas › Hacha › Hacha de guerra". */
    private String treePath() {
        return ListPageSupport.treePath(getActivity(), treeCategory, treeSubcategory,
                treeLine, treeLineName);
    }

    /** Categoría activa, o {@code null} para todo el catálogo. */
    private String currentCategory() {
        return treeCategory;
    }

    /** Subcategoría activa, o {@code null} para toda la categoría. */
    private String currentSubcategory() {
        return treeSubcategory;
    }

    /** Clave del tipo activo, o {@code null} para "Todos los tipos". */
    private String currentLineKey() {
        return treeLine;
    }

    // ------------------------------------------------------------------
    // Buscador y calidad
    // ------------------------------------------------------------------

    private void setupSearch() {
        ListPageSupport.setupSearch(this, searchInput, handler, searchReload);
    }

    /** Calidad real de la fila: la del filtro o la del precio mostrado. */
    private int dialogQuality(Item item) {
        return com.dsh.albiontracker.ui.QualityOf.of(item, quality, priceQuality);
    }

    // ------------------------------------------------------------------
    // Lista (objetos + precio del mercado y la calidad activos)
    // ------------------------------------------------------------------

    /*
     * Consulta en un hilo de fondo <b>todos</b> los objetos que cumplen la
     * vista actual (sin tope), resuelve su precio en el mercado y la calidad
     * activos y deja el resultado en memoria; a la lista solo pasan los
     * primeros {@value #PAGE}. En el Mercado Negro se pide solo lo vendible
     * allí. Cada petición invalida la anterior.
     *
     * <p>Con texto en el buscador se consulta TODO el catálogo y se ignoran
     * categoría, subcategoría, tipo, tier y encantamiento; con el buscador
     * vacío se filtra por categoría, subcategoría, tipo, tier y encantamiento
     * (el tipo se resuelve en memoria con {@link #lineKeyOf(String)}).</p>
     */
    /** Al volver a la pestaña, los precios pueden haber cambiado (sincronización). */
    @Override
    protected void onPageEnter() {
        if (treeLoaded && repository != null && !sync.isSyncing()) {
            reloadItems();
        }
        maybeFirstPriceSync();
    }

    /**
     * La primera vez que no hay ningún precio guardado, se descargan solos.
     *
     * <p>La condición es «¿hay precios en la base?», no «¿acabo de instalar?»:
     * actualizar la app conserva la base y no vuelve a descargar nada. Si el
     * intento falla (sin red), se reintenta como mucho una vez por hora.</p>
     */
    private void maybeFirstPriceSync() {
        final Activity activity = getActivity();
        final Repository repo = repository;
        if (activity == null || repo == null || sync.isSyncing()) {
            return;
        }
        if (!new com.dsh.albiontracker.data.Settings(activity).syncEnabled()) {
            return;
        }
        final android.content.SharedPreferences prefs =
                activity.getSharedPreferences("sync_state", 0);
        final long now = System.currentTimeMillis();
        final long last = prefs.getLong("first_full_sync_at", 0L);
        if (last > 0L && now - last < 60L * 60L * 1000L) {
            return;
        }
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                final boolean empty;
                try {
                    empty = repo.priceCount() <= 0;
                } catch (RuntimeException error) {
                    return;
                }
                if (!empty) {
                    return;
                }
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (getActivity() == null || sync.isSyncing()) {
                            return;
                        }
                        prefs.edit().putLong("first_full_sync_at", now).apply();
                        Notices.add(getString(R.string.mk_first_sync_title),
                                getString(R.string.mk_first_sync_detail), false);
                        sync.startAllNow();
                    }
                });
            }
        });
    }

    /** Los precios cambian despacio: no se repite la consulta antes de 3 s. */
    @Override
    protected long enterGuardMs() {
        return 3000L;
    }

    private void reloadItems() {
        final Repository repo = repository;
        final Activity activity = getActivity();
        if (repo == null || activity == null) {
            return;
        }
        final String query = ListPageSupport.searchText(searchInput);
        final boolean searching = query.length() > 0;
        final String category = searching ? null : currentCategory();
        final String subcategory = searching ? null : currentSubcategory();
        final String lineKey = searching ? null : currentLineKey();
        final int wantedTier = searching ? 0 : tierFilter;
        final int wantedEnchant = searching ? -1 : enchantFilter;
        final int q = quality;
        final String market = currentMarket();
        final boolean onlyFav = favOnly;
        final int token = ++itemsToken;

        page = 1;

        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                final ArrayList<Item> matched = new ArrayList<Item>();
                final HashMap<String, Long> quotes = new HashMap<String, Long>();
                final HashMap<String, Integer> quality = new HashMap<String, Integer>();
                // Resultado de la consulta: se rellena dentro del try y se
                // publica de golpe en el hilo principal (antes era un Map[] sin
                // genéricos y con casts a ciegas en el otro hilo).
                final Loaded loaded = new Loaded();
                try {
                    // Favoritos se consulta dentro del hilo: antes era una
                    // consulta SQLite en el hilo principal por cada recarga.
                    final java.util.Set<String> favIds = new java.util.HashSet<String>();
                    if (onlyFav) {
                        java.util.List<Repository.Favorite> favorites = repo.favorites();
                        for (int i = 0; i < favorites.size(); i++) {
                            Repository.Favorite favorite = favorites.get(i);
                            // Con "Todos" vale el favorito de cualquier mercado.
                            if (favorite != null
                                    && (market == null || market.equals(favorite.market))) {
                                favIds.add(favorite.itemId);
                            }
                        }
                    }
                    // limit 0 = sin límite: todo el filtro se carga en memoria.
                    List<Item> items = repo.searchItems(query, category, subcategory, 0,
                            Repository.MARKET_BLACK.equals(market));
                    if (items != null) {
                        for (int i = 0; i < items.size(); i++) {
                            Item item = items.get(i);
                            if (item == null) {
                                continue;
                            }
                            if (q > 1 && !item.hasQuality()) {
                                continue;
                            }
                            if (onlyFav && !favIds.contains(item.id())) {
                                continue;
                            }
                            if (!searching) {
                                if (subcategory != null && subcategory.length() == 0
                                        && safe(item.subcategory()).length() != 0) {
                                    continue;
                                }
                                if (lineKey != null && !lineKey.equals(lineKeyOf(item.id()))) {
                                    continue;
                                }
                                if (wantedTier != 0 && item.tier() != wantedTier) {
                                    continue;
                                }
                                if (wantedEnchant >= 0 && item.enchant() != wantedEnchant) {
                                    continue;
                                }
                            }
                            matched.add(item);
                        }
                    }
                    // Una sola consulta por cada 500 ids en lugar de una por fila.
                    if (!matched.isEmpty()) {
                        ArrayList<String> ids = new ArrayList<String>(matched.size());
                        for (int i = 0; i < matched.size(); i++) {
                            ids.add(matched.get(i).id());
                        }
                        if (market == null) {
                            // "Todos": el precio de cada fila sale de la oferta
                            // más barata y del Mercado Negro, no de un mercado.
                        } else if (q == 0) {
                            for (int level = 1; level <= 5; level++) {
                                Map<String, Long> found = repo.pricesFor(market, level, ids);
                                if (found == null) {
                                    continue;
                                }
                                for (Map.Entry<String, Long> e : found.entrySet()) {
                                    long value = e.getValue().longValue();
                                    if (value <= 0L) {
                                        continue;
                                    }
                                    Long current = quotes.get(e.getKey());
                                    if (current == null || value < current.longValue()) {
                                        quotes.put(e.getKey(), value);
                                        quality.put(e.getKey(), Integer.valueOf(level));
                                    }
                                }
                            }
                        } else {
                            Map<String, Long> direct = repo.pricesFor(market, q, ids);
                            if (direct != null) {
                                quotes.putAll(direct);
                            }
                        }
                        if (q > 0 && market != null) {
                            // Calidad concreta: solo los que tienen precio en ella.
                            // Con "Todos" no se consultó ningún mercado, así que
                            // no hay precio que exigir: antes esta rama borraba
                            // la lista entera y la pantalla decía "no hay precios
                            // guardados" con la combinación por defecto.
                            for (int i = matched.size() - 1; i >= 0; i--) {
                                Long price = quotes.get(matched.get(i).id());
                                if (price == null || price.longValue() <= 0L) {
                                    matched.remove(i);
                                }
                            }
                        }
                    }
                } catch (RuntimeException error) {
                    activity.runOnUiThread(errorToast);
                    return;
                }
                java.util.Collections.sort(matched, new java.util.Comparator<Item>() {
                    @Override
                    public int compare(Item left, Item right) {
                        return left.localizedName().compareToIgnoreCase(right.localizedName());
                    }
                });
                // Datos de las dos líneas de precio: la oferta más barata de
                // cualquier ciudad y el precio del Mercado Negro.
                try {
                    java.util.Map<String, com.dsh.albiontracker.data.Repository.Deal> deals =
                            repo.cheapestByItem();
                    java.util.Map<String, Long> bm = new java.util.HashMap<String, Long>();
                    // Mapa propio: se publica completo en applyItems, porque
                    // escribir en un mapa que la lista ya lee desde el hilo
                    // principal era una carrera (HashMap no es seguro).
                    // bmQ solo sirve para completar la calidad mostrada con "Todos".
                    java.util.Map<String, Integer> bmQ =
                            new java.util.HashMap<String, Integer>();
                    java.util.ArrayList<String> ids = new java.util.ArrayList<String>();
                    for (int i = 0; i < matched.size(); i++) {
                        ids.add(matched.get(i).id());
                    }
                    // En tandas para no pasarse del límite de variables SQLite.
                    for (int from = 0; from < ids.size(); from += 400) {
                        java.util.List<String> chunk =
                                ids.subList(from, Math.min(ids.size(), from + 400));
                        java.util.Map<String, com.dsh.albiontracker.data.Repository.Deal> found =
                                repo.cheapestWithQuality(Repository.MARKET_BLACK, chunk);
                        if (found != null) {
                            for (java.util.Map.Entry<String,
                                    com.dsh.albiontracker.data.Repository.Deal> e
                                    : found.entrySet()) {
                                bm.put(e.getKey(), Long.valueOf(e.getValue().price));
                                bmQ.put(e.getKey(), Integer.valueOf(e.getValue().quality));
                            }
                        }
                    }
                    // Todo se publica de golpe en applyItems (hilo principal):
                    // nunca se modifican mapas que la lista ya está leyendo.
                    loaded.deals = deals;
                    loaded.prices = bm;
                    if (market == null) {
                        // Con "Todos" no se consultó un mercado, así que la
                        // calidad se toma de la oferta más barata: es la que se
                        // muestra en la fila. Sin esto todas salían "—".
                        for (java.util.Map.Entry<String, Integer> qe
                                : bmQ.entrySet()) {
                            quality.put(qe.getKey(), qe.getValue());
                        }
                        for (java.util.Map.Entry<String,
                                com.dsh.albiontracker.data.Repository.Deal> entry2
                                : deals.entrySet()) {
                            com.dsh.albiontracker.data.Repository.Deal deal = entry2.getValue();
                            if (deal != null && deal.quality >= 1) {
                                quality.put(entry2.getKey(),
                                        Integer.valueOf(deal.quality));
                            }
                        }
                        if (q > 0) {
                            // Calidad concreta con el mercado en «Todos»: se
                            // queda la fila solo si el precio que muestra es de
                            // esa calidad. Antes se borraba la lista entera;
                            // después, al dejar de filtrar por falta de mercado,
                            // el selector de calidad se volvía decorativo.
                            for (int i = matched.size() - 1; i >= 0; i--) {
                                Integer shown = quality.get(matched.get(i).id());
                                if (shown == null || shown.intValue() != q) {
                                    matched.remove(i);
                                }
                            }
                        }
                    }
                    loaded.itemQuality = quality;
                } catch (RuntimeException error) {
                    AppLog.failure("MarketPage", "MarketPage#compare", error);
                    // Sin datos de precio la fila muestra solo lo que haya.
                }
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!alive() || token != itemsToken) {
                            return;
                        }
                        applyItems(matched, quotes, loaded.deals, loaded.prices,
                                loaded.itemQuality);
                    }
                });
            }
        });
    }

    /**
     * Resultado de una consulta de precios, ya tipado.
     *
     * <p>Sustituye al {@code Map[]} sin genéricos que obligaba a hacer varios
     * casts unchecked al cruzar del hilo de datos al de interfaz.</p>
     */
    private static final class Loaded {
        java.util.Map<String, com.dsh.albiontracker.data.Repository.Deal> deals;
        java.util.Map<String, Long> prices;
        java.util.Map<String, Integer> itemQuality;
    }

    /** Instala el resultado completo en memoria y pinta la primera página. */
    private void applyItems(ArrayList<Item> items, HashMap<String, Long> quotes,
                            java.util.Map<String, com.dsh.albiontracker.data.Repository.Deal> deals,
                            java.util.Map<String, Long> marketPrices,
                            java.util.Map<String, Integer> qualityByItem) {
        if (adapter == null) {
            return;
        }
        baseItems.clear();
        if (items != null) {
            baseItems.addAll(items);
        }
        prices.clear();
        if (quotes != null) {
            prices.putAll(quotes);
        }
        // Intercambio: la lista pasa a leer mapas NUEVOS y completos. Antes se
        // vaciaban y rellenaban en el hilo de fondo mientras getView los leía,
        // lo que podía dejar una fila a medias o lanzar un NullPointer.
        cheapest = deals == null ? cheapest : deals;
        blackMarket = marketPrices == null ? blackMarket : marketPrices;
        priceQuality = qualityByItem == null ? priceQuality : qualityByItem;
        adapter.setPrices(prices);
        page = 1;
        applySort();
    }

    // ------------------------------------------------------------------
    // Paginación
    // ------------------------------------------------------------------

    /** Páginas totales: al menos 1 aunque no haya resultados. */
    private int totalPages() {
        int size = allItems.size();
        return size <= 0 ? 1 : (size + PAGE - 1) / PAGE;
    }

    /** Página activa acotada a [1, totalPages()]. */
    private int currentPage() {
        page = ListPageSupport.clampPage(page, totalPages());
        return page;
    }

    /*
     * Reconstruye {@link #rows} con los objetos de la página activa
     * ({@value #PAGE} como máximo), ya con su precio resuelto, adelanta la
     * descarga de los primeros iconos y pinta lista y barra.
     */
    /** Etiqueta de la calidad activa. */
    private String qualityLabel() {
        if (quality <= 0) {
            return getString(R.string.mk_quality_all);
        }
        int index = Math.max(0, Math.min(qualities.length - 1, quality - 1));
        return getString(R.string.mk_quality_fmt, qualities[index]);
    }

    /** Selector de calidad: cambia los precios que se muestran. */
    private void showQualityMenu(final TextView field) {
        final Activity host = getActivity();
        if (host == null) {
            return;
        }
        final String[] labels = new String[qualities.length + 1];
        labels[0] = getString(R.string.mk_quality_all);
        System.arraycopy(qualities, 0, labels, 1, qualities.length);
        Dropdown.attachAndOpen(field, labels,
                Math.max(0, quality),
                new Dropdown.OnPick() {
                    @Override
                    public void pick(int index) {
                        if (index < 0 || index >= labels.length) {
                            return;
                        }
                        quality = index;
                        field.setText(qualityLabel());
                        reloadItems();
                    }
                });
    }

    /** Menú de orden: alfabético o por precio. */
    private void showSortMenu(final TextView field) {
        final Activity host = getActivity();
        if (host == null) {
            return;
        }
        final String[] labels = {
                getString(R.string.mk_sort_alpha),
                getString(R.string.mk_sort_price_desc),
                getString(R.string.mk_sort_price_asc)
        };
        Dropdown.attachAndOpen(field, labels, sortMode,
                new Dropdown.OnPick() {
                    @Override
                    public void pick(int index) {
                        if (index < 0 || index >= labels.length) {
                            return;
                        }
                        sortMode = index;
                        field.setText(labels[index]);
                        page = 1;
                        applySort();
                    }
                });
    }

    /**
     * Aplica el orden activo. Se listan los objetos con ALGÚN precio guardado:
     * el de compra en cualquier ciudad o el de venta en el Mercado Negro. Si
     * solo hay precio de venta, la fila se queda y la línea de compra avisa de
     * que no hay precio.
     */
    private void applySort() {
        allItems.clear();
        for (int i = 0; i < baseItems.size(); i++) {
            Item item = baseItems.get(i);
            if (item == null) {
                continue;
            }
            boolean hasBuy = cheapest.containsKey(item.id());
            boolean hasSell = blackMarket.containsKey(item.id())
                    || priceOf(item) > 0L;
            // Con el filtro Favoritos se enseñan aunque todavía no tengan
            // precio (la fila pone «Sin compra»): antes desaparecían y el
            // contador decía «Favoritos (2)» con una sola fila.
            if (hasBuy || hasSell || favOnly) {
                allItems.add(item);
            }
        }
        final boolean ascending = sortMode == 2;
        Collections.sort(allItems, new Comparator<Item>() {
            @Override
            public int compare(Item left, Item right) {
                if (sortMode == 0) {
                    return left.localizedName().compareToIgnoreCase(right.localizedName());
                }
                long a = priceOf(left);
                long b = priceOf(right);
                if (a == b) {
                    return left.localizedName().compareToIgnoreCase(right.localizedName());
                }
                return ascending ? Long.compare(a, b) : Long.compare(b, a);
            }
        });
        currentPage();
        rebuildRows();
    }

    /** Precio del objeto en el mercado y calidad activos (0 si no hay). */
    private long priceOf(Item item) {
        if (item == null) {
            return 0L;
        }
        Long found = prices.get(item.id());
        if (found != null) {
            return found.longValue();
        }
        if (marketAll) {
            // Sin mercado concreto, para ordenar por precio vale la compra más
            // barata registrada.
            com.dsh.albiontracker.data.Repository.Deal deal = cheapest.get(item.id());
            return deal == null ? 0L : deal.price;
        }
        return 0L;
    }

    private void rebuildRows() {
        rows.clear();
        int current = currentPage();
        int start = (current - 1) * PAGE;
        int end = start + PAGE;
        if (end > allItems.size()) {
            end = allItems.size();
        }
        for (int i = start; i < end; i++) {
            Item item = allItems.get(i);
            if (item == null) {
                continue;
            }
            rows.add(item);
        }
        for (int i = 0; i < rows.size() && i < PREFETCH; i++) {
            Item row = rows.get(i);
            if (row != null) {
                // Con la MISMA calidad con la que se pinta: antes se adelantaba
                // siempre la 1 y con un filtro de calidad el prefetch no servía.
                Icons.prefetch(row.id(), MarketListAdapter.ICON_PX, iconQuality(row.id()));
            }
        }
        renderRows();
    }

    /** Calidad con la que se pinta el icono de un objeto (1 si no hay dato). */
    private int iconQuality(String itemId) {
        if (quality > 0) {
            return quality;
        }
        Integer known = priceQuality.get(itemId);
        return known == null ? 1 : known.intValue();
    }

    /** Pinta las filas y la barra numerada. */
    private void renderRows() {
        if (adapter == null || listView == null || emptyState == null) {
            return;
        }
        adapter.notifyDataSetChanged();
        boolean empty = rows.isEmpty();
        if (empty && emptyState instanceof android.widget.TextView) {
            int message;
            if (favOnly) {
                message = R.string.mk_empty_favorites;
            } else if (!marketAll && prices.isEmpty()) {
                // Sin mercado concreto («Todos») el mapa de precios va vacío
                // por diseño: no se puede decir «no hay precios guardados».
                message = R.string.mk_empty_no_prices;
            } else {
                message = R.string.mk_empty_hint;
            }
            ((android.widget.TextView) emptyState).setText(message);
        }
        ListPageSupport.setEmptyState(listView, emptyState, empty);
        updatePager();
    }

    /** Pinta la barra numerada; se oculta cuando todo cabe en una página. */
    private void updatePager() {
        ListPageSupport.updatePager(pagerBar, currentPage(), totalPages(), pagerClick);
    }

    /** Salta a la página indicada (acotada) y sube la lista al principio. */
    private void goToPage(int next) {
        next = ListPageSupport.clampPage(next, totalPages());
        if (next == currentPage()) {
            return;
        }
        page = next;
        rebuildRows();
        if (listView != null) {
            listView.scrollToPosition(0);
        }
    }

    // ------------------------------------------------------------------
    // Actualización de la selección desde AODP
    // ------------------------------------------------------------------

    /**
     * Descarga de AODP los precios de la selección actual.
     *
     * <p>El cuándo y el cómo —ventana de frescura, tandas de
     * {@link MarketSync#SYNC_BATCH}, pausas, cooldown, confirmación del catálogo
     * completo y avisos— viven en {@link MarketSync}; aquí solo queda el punto
     * de entrada del botón. El hilo lo crea la página porque la descarga se
     * interrumpe al cerrar la vista.</p>
     */
    private void syncPrices() {
        sync.start();
    }

    /** Bloquea el botón y muestra "Actualizando…" mientras dura la descarga. */
    private void setSyncBusy(boolean busy) {
        if (syncButton == null) {
            return;
        }
        // Sigue pulsable: durante la descarga el botón es "Detener".
        syncButton.setEnabled(true);
        syncButton.setText(busy ? R.string.mk_sync_stop : R.string.mk_sync);
        syncButton.setAlpha(1f);
        // La barra pertenece a la sincronización: sin descarga no se pinta, y
        // al terminar se oculta y vuelve a 0 para la siguiente pasada.
        if (syncProgress != null) {
            syncProgress.setProgress(0);
            syncProgress.setVisibility(busy ? View.VISIBLE : View.GONE);
        }
    }

    // ------------------------------------------------------------------
    // Ficha del objeto
    // ------------------------------------------------------------------

    /**
     * Abre la ficha del objeto ({@code dialog_price}).
     *
     * <p>El diálogo entero —rejilla de mercados, favorito, aviso, histórico,
     * Guardar/Quitar y "Sincronizar objeto"— vive en
     * {@link MarketItemDialog}; la página solo le pasa la actividad, el
     * repositorio, el objeto y las respuestas de {@link DialogHome}.</p>
     */
    private void openPriceDialog(Item item) {
        final Activity activity = getActivity();
        if (activity == null || item == null || repository == null) {
            return;
        }
        // Una ficha a la vez: la anterior se cierra antes de abrir la siguiente.
        if (itemDialog != null) {
            itemDialog.dismiss();
        }
        itemDialog = new MarketItemDialog(activity, repository, item, dialogHome);
        itemDialog.show();
    }

    /**
     * Recalcula la oferta más barata de un objeto y repinta la lista.
     *
     * <p>Con «Todos» la fila pinta {@code cheapest}, no el mapa de precios del
     * filtro: sin esto, guardar o quitar un precio no cambiaba la fila hasta
     * cambiar de página.</p>
     */
    private void refreshCheapest(final Item item) {
        final Repository repo = repository;
        final Activity activity = getActivity();
        if (repo == null || activity == null || item == null) {
            return;
        }
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                Repository.Deal deal;
                try {
                    deal = repo.cheapestFor(item.id());
                } catch (RuntimeException error) {
                    deal = null;
                }
                final Repository.Deal found = deal;
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!alive() || adapter == null) {
                            return;
                        }
                        java.util.HashMap<String, Repository.Deal> next =
                                new java.util.HashMap<String, Repository.Deal>(cheapest);
                        if (found == null) {
                            next.remove(item.id());
                        } else {
                            next.put(item.id(), found);
                        }
                        cheapest = next;
                        adapter.notifyDataSetChanged();
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------------
    // Utilidades
    // ------------------------------------------------------------------

    /**
     * Nombre visible del objeto: el español si la app está en español.
     *
     * <p>La usan la fila ({@link MarketListAdapter}) y el título de la ficha
     * ({@link MarketItemDialog}); por eso es {@code static} y de paquete.</p>
     */
    static String displayName(Item item) {
        return ListPageSupport.displayName(item);
    }

    private String metaText(Item item) {
        String tier = safe(item.tierLabel());
        // El tipo en español, igual que la meta del Catálogo.
        String line = safe(item.localizedLineName());
        if (line.length() == 0) {
            return tier;
        }
        if (tier.length() == 0) {
            return line;
        }
        String qualityLabel = qualityName(item);
        return getString(R.string.mk_meta_quality, tier, qualityLabel, line);
    }

    /** Calidad que se está mostrando para ese objeto (nunca "Todas"). */
    private String qualityName(Item item) {
        int level = quality;
        if (level <= 0) {
            Integer found = priceQuality.get(item.id());
            if (found == null) {
                // Sin precio guardado no se sabe la calidad: antes se ponía
                // "Normal" por defecto y todas las filas mentían.
                return getString(R.string.mk_no_price);
            }
            level = found.intValue();
        }
        return qualities[Math.min(qualities.length - 1, Math.max(0, level - 1))];
    }

    /**
     * Clave de línea de un {@code item_id}: quita encantamiento, sufijo
     * {@code _LEVEL} y prefijo de nivel ({@code T5_2H_AXE@2 -> 2H_AXE}).
     *
     * <p>Se normaliza aquí porque {@link Item#lineId()} conserva el prefijo
     * {@code T5_}, lo que abriría una entrada de tipo distinta por nivel en el
     * menú desplegable. {@link MarketSync} filtra con la misma regla al bajar
     * precios, así que comparte este método.</p>
     */
    static String lineKeyOf(String id) {
        String value = id == null ? "" : id;
        int at = value.indexOf('@');
        if (at >= 0) {
            value = value.substring(0, at);
        }
        int level = value.indexOf("_LEVEL");
        if (level >= 0) {
            value = value.substring(0, level);
        }
        if (value.length() > 3 && value.charAt(0) == 'T') {
            int digits = 1;
            while (digits < value.length() && Character.isDigit(value.charAt(digits))) {
                digits++;
            }
            if (digits > 1 && digits < value.length() && value.charAt(digits) == '_') {
                value = value.substring(digits + 1);
            }
        }
        return value;
    }

    /**
     * Texto tal cual: {@code null} se pinta como cadena vacía.
     *
     * <p>La comparten la página y la ficha ({@link MarketItemDialog}), que pinta
     * la misma ciudad y el mismo tipo; el cuerpo vive en el apoyo común para no
     * repetirlo. Se mantiene aquí porque las clases extraídas llaman a
     * {@code MarketPage.safe}.</p>
     */
    static String safe(String value) {
        return ListRowSupport.safe(value);
    }

    /** Densidad a píxeles (la usa la separación entre tarjetas de la lista). */
    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /**
     * El fragmento sigue vivo y con Activity? Sustituye a
     * {@code isFinishing() || isDestroyed()} de {@code MarketActivity}.
     */
    private boolean alive() {
        return ListRowSupport.alive(this);
    }

    /**
     * Cierra un diálogo que se esté mostrando; los {@code null} y los ya
     * cerrados se ignoran.
     *
     * <p>La comparten la página, la ficha y {@link MarketSync}: los tres abren y
     * cierran diálogos propios y ninguno quiere comprobar dos veces si sigue
     * abierto.</p>
     */
    static void dismiss(AlertDialog dialog) {
        if (dialog == null || !dialog.isShowing()) {
            return;
        }
        dialog.dismiss();
    }

    // ------------------------------------------------------------------
    // Puentes con las clases extraídas
    // ------------------------------------------------------------------
    //
    // Las clases sacadas de esta página (MarketListAdapter, MarketItemDialog y
    // MarketSync) no reciben el fragmento: piden por interfaz solo lo que
    // necesitan. Estos puentes son la otra cara, y su ventaja es que dejan a la
    // vista con los métodos privados de siempre en vez de abrir la API pública
    // del fragmento.

    /** Datos que el adaptador lee para pintar cada fila; no modifica nada. */
    private final class AdapterData implements MarketListAdapter.Data {

        @Override
        public int rowCount() {
            return rows.size();
        }

        @Override
        public Item rowAt(int position) {
            return position >= 0 && position < rows.size() ? rows.get(position) : null;
        }

        @Override
        public Repository.Deal cheapestOf(String itemId) {
            return cheapest.get(itemId);
        }

        @Override
        public Long blackMarketOf(String itemId) {
            return blackMarket.get(itemId);
        }

        @Override
        public String currentMarket() {
            return MarketPage.this.currentMarket();
        }

        @Override
        public int iconQuality(String itemId) {
            return MarketPage.this.iconQuality(itemId);
        }

        @Override
        public String displayName(Item item) {
            return MarketPage.displayName(item);
        }

        @Override
        public String metaText(Item item) {
            return MarketPage.this.metaText(item);
        }
    }

    /** Toque de fila: abre la ficha con el objeto ya resuelto. */
    private final class RowClick implements MarketListAdapter.Listener {

        @Override
        public void onRowClick(Item item) {
            openPriceDialog(item);
        }
    }

    /**
     * Respuestas que la ficha pide a la página y avisos con los que la fila de
     * la lista se entera de un precio guardado, sincronizado o borrado.
     */
    private final class DialogHome implements MarketItemDialog.Host {

        @Override
        public int qualityFilter() {
            return quality;
        }

        @Override
        public int qualityOf(Item item) {
            return dialogQuality(item);
        }

        @Override
        public String qualityLabel(int value) {
            return ListRowSupport.qualityLabel(qualities, value);
        }

        @Override
        public String[] markets() {
            return marketKeys.toArray(new String[marketKeys.size()]);
        }

        @Override
        public String screenMarket() {
            return currentMarket();
        }

        @Override
        public int screenMarketIndex() {
            return clampMarket(marketIndex);
        }

        @Override
        public Repository.Deal cheapestOf(String itemId) {
            return cheapest.get(itemId);
        }

        @Override
        public boolean alive() {
            return MarketPage.this.alive();
        }

        @Override
        public void onPriceEdited(Item item, String market, long value) {
            if (adapter == null) {
                return;
            }
            // Si la fila pinta un mercado concreto y no es el guardado, su
            // precio no cambia: solo se refresca cuando coinciden o con "Todos".
            String shown = currentMarket();
            if (shown != null && !shown.equals(market)) {
                return;
            }
            adapter.putPrice(item.id(), value);
            adapter.notifyDataSetChanged();
            refreshCheapest(item);
        }

        @Override
        public void onPriceSynced(Item item, long value) {
            if (adapter == null) {
                return;
            }
            // Con «Todos» el diálogo no tiene mercado de pantalla y su
            // `screenMarket` nulo devuelve 0: publicarlo borraría el precio de
            // la fila. Esa fila lee `cheapest`, que se refresca aparte.
            if (currentMarket() != null) {
                adapter.putPrice(item.id(), value);
                adapter.notifyDataSetChanged();
            }
            refreshCheapest(item);
        }

        @Override
        public void onPriceRemoved(Item item) {
            if (adapter == null) {
                return;
            }
            adapter.putPrice(item.id(), 0L);
            adapter.notifyDataSetChanged();
            // Con «Todos» la fila no lee ese mapa: enseña la ciudad más barata,
            // que hay que volver a calcular.
            refreshCheapest(item);
        }
    }

    /** Estado de la página que lee la sincronización y sus avisos de interfaz. */
    private final class SyncHome implements MarketSync.Host {

        @Override
        public Activity activity() {
            return getActivity();
        }

        @Override
        public Repository repository() {
            return repository;
        }

        @Override
        public List<String> markets() {
            return marketKeys;
        }

        @Override
        public String category() {
            return currentCategory();
        }

        @Override
        public String subcategory() {
            return currentSubcategory();
        }

        @Override
        public String lineKey() {
            return currentLineKey();
        }

        @Override
        public int quality() {
            return quality;
        }

        @Override
        public String syncKey(String market, int quality) {
            return MarketPage.this.syncKey(market, quality);
        }

        @Override
        public boolean alive() {
            return MarketPage.this.alive();
        }

        @Override
        public void setBusy(boolean busy) {
            setSyncBusy(busy);
        }

        @Override
        public void showProgress(int done, int total) {
            if (syncProgress != null) {
                // 0..100 %: la barra se actualiza con los lotes completados y
                // se queda visible mientras dure la sincronización (el
                // setBusy(false) final la oculta).
                int percent = 0;
                if (total > 0) {
                    long value = (long) done * 100L / (long) total;
                    if (value < 0L) {
                        value = 0L;
                    } else if (value > 100L) {
                        value = 100L;
                    }
                    percent = (int) value;
                }
                syncProgress.setMax(100);
                syncProgress.setProgress(percent);
                syncProgress.setVisibility(View.VISIBLE);
            }
            if (syncButton == null) {
                return;
            }
            syncButton.setText(getString(R.string.mk_sync_stop_progress, done, total));
        }

        @Override
        public void reload() {
            reloadItems();
        }
    }

    /**
     * Crea el hilo de la descarga de precios.
     *
     * <p>El hilo vive en la página y no en {@link MarketSync} porque la
     * sincronización se cancela con {@code interrupt()} al cerrar la vista, y
     * el proyecto solo admite hilos propios en esta página (los hilos de
     * {@code DataThread} no se interrumpen).</p>
     */
    private final class SyncThreadStarter implements MarketSync.ThreadStarter {

        @Override
        public void start(Runnable body) {
            final Thread thread = new Thread(body);
            syncThread = thread;
            thread.start();
        }
    }
}

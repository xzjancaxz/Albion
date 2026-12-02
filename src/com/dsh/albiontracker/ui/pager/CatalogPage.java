package com.dsh.albiontracker.ui.pager;

import com.dsh.albiontracker.AppLog;

import android.app.Activity;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import androidx.fragment.app.Fragment;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import android.widget.TextView;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.ui.ImagePreview;
import com.dsh.albiontracker.data.Item;
import com.dsh.albiontracker.data.PriceApi;
import com.dsh.albiontracker.data.PriceApiException;
import com.dsh.albiontracker.data.Repository;
import com.dsh.albiontracker.data.ShopOrder;
import com.dsh.albiontracker.ui.Dropdown;
import com.dsh.albiontracker.ui.Icons;
import com.dsh.albiontracker.ui.Pager;
import com.dsh.albiontracker.ui.SelectionState;
import com.dsh.albiontracker.ui.TreePicker;
import com.dsh.albiontracker.ui.Ui;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Página Catálogo dentro del {@link PagerActivity}.
 *
 * <p>Es la misma lógica que {@code CatalogActivity} (buscador global, categoría,
 * subcategoría, tipo, tier y encantamiento filtrando la lista de objetos) pero
 * como {@link Fragment} del framework: la vista es
 * {@code R.layout.activity_catalog}, los {@code findViewById} se hacen sobre el
 * {@code root} de {@link #onCreateView} y el contexto es
 * {@link #getActivity()}.</p>
 *
 * <p>El campo de categoría es un {@code TextView} con fondo de campo que abre
 * el diálogo jerárquico {@link TreePicker} con la selección actual; el tier y
 * el encantamiento son campos con {@link Dropdown}. El buscador tiene prioridad:
 * con texto no vacío ignora categoría, subcategoría, tipo, tier y encantamiento
 * y busca en TODO el catálogo con
 * {@link Repository#searchItems(String, String, String, int, boolean)}; con el
 * texto vacío vuelve al filtro jerárquico.</p>
 *
 * <p>La barra {@code appbar} del layout se oculta porque el pager ya pinta la
 * suya (igual que {@link MarketPage} y {@link WarehousePage}). El
 * {@link Repository} es propio de la página y se cierra en
 * {@link #onDestroyView}, donde también se cortan los hilos, se retiran los
 * {@code Runnable} pendientes y se cierra el diálogo de objeto. Los hilos y
 * {@code Runnable} que tocan vistas comprueban {@link #alive()} antes de
 * hacerlo.</p>
 *
 * <p>El árbol real ({@link Repository#catalogTree()}) se lee una sola vez en un
 * hilo de fondo para el subtítulo; los objetos de la selección se cargan
 * <b>todos</b> en un hilo con {@link Repository#itemsIn(String, String, int)}
 * (o con la búsqueda global, ambas sin tope) y se filtran en memoria por
 * subcategoría, tipo, tier y encantamiento.</p>
 *
 * <p>La lista es plana (sin cabeceras de tier, que se quitaron para que el
 * orden lo digan la etiqueta "T5.2" de cada fila) y pagina con la barra
 * numerada compartida {@link Pager}: se pintan {@value #PAGE} objetos por
 * página en orden alfabético por nombre visible. Cambiar cualquier filtro o
 * el buscador vuelve a la página 1. Tocar una fila abre
 * {@code dialog_catalog_item}, un diálogo de <b>solo lectura</b> con el nombre,
 * el subtítulo "T4.3 · Normal · Aegis astral" (tier y encantamiento del objeto,
 * calidad usada y tipo) y una rejilla 3x3 con los precios de los ocho mercados
 * para la calidad Normal (ciudad, precio y "17/11 16h05 · hace 12 min") y, en la
 * novena celda, el botón que descarga de AODP el objeto en todos los mercados y
 * las cinco calidades. La edición de precios vive en Mercado.</p>
 *
 * <p>El diálogo de objeto se construye y se muestra <b>antes</b> de cualquier
 * carga asíncrona; todo el relleno posterior va en un
 * {@code try/catch (RuntimeException)} que, si algo falla, cierra el diálogo y
 * avisa con un Toast, para que la pantalla nunca se quede sin diálogo ni
 * respuesta.</p>
 *
 * <p>Toda la lectura va fuera del hilo principal, cada respuesta se aplica
 * solo si sigue siendo la última petición y cualquier error inesperado se
 * reduce a {@code err_storage}. {@code CatalogActivity} no se toca: sigue
 * funcionando igual.</p>
 */
public final class CatalogPage extends BasePage {

    /**
     * Quien aloja la página puede querer el objeto elegido en vez de abrir su
     * ficha de precios. Lo usa el selector de «Nueva orden» y la Calculadora,
     * que reutilizan esta misma página en lugar de duplicar el catálogo.
     */
    public interface ItemPickedListener {

        void onItemPicked(Item item, int quality);
    }

    private ItemPickedListener pickListener;

    /** Activa el modo selector: el toque en una fila devuelve el objeto. */
    public void setItemPickedListener(ItemPickedListener listener) {
        pickListener = listener;
    }

    /** Resolución de descarga de los iconos de fila. */
    private static final int ICON_PX = 64;

    /** Filas cuyos iconos se adelantan tras cargar la lista. */
    private static final int PREFETCH = 16;

    /**
     * Objetos que se pintan por página. El filtro completo se carga en memoria
     * (hasta los 11.400 objetos del catálogo) y la barra {@link Pager} solo
     * pinta {@value #PAGE} cada vez; el total de páginas es
     * {@code techo(allItems / PAGE)}.
     */
    private static final int PAGE = 100;

    /** Calidad real de la fila abierta (para el icono y el subtítulo). */
    private int activeQuality = 1;

    private static final String STATE_CATEGORY = "catalog.category";
    private static final String STATE_SUBCATEGORY = "catalog.subcategory";
    private static final String STATE_LINE = "catalog.line";
    private static final String STATE_LINE_NAME = "catalog.line_name";
    private static final String STATE_TIER = "catalog.tier";
    private static final String STATE_ENCHANT = "catalog.enchant";
    private static final String STATE_QUALITY = "catalog.quality";
    private static final String STATE_PAGE = "catalog.page";

    private Repository repository;

    private TextView subtitleView;
    private TextView treeField;
    private TextView tierField;
    private TextView enchantField;

    /** Calidad elegida para el marco del icono: 0 = todas. */
    private int filterQuality;
    private TextView qualityField;




    private EditText searchInput;
    private RecyclerView listView;
    private View emptyView;
    private TextView emptyText;
    private LinearLayout pagerBar;

    private CatalogAdapter adapter;

    private final Handler handler = new Handler(Looper.getMainLooper());

    /** Categorías del árbol, en el orden de {@code catalogTree()}. */
    private final ArrayList<String> categories = new ArrayList<String>();

    /** Todos los objetos que cumplen los filtros actuales, sin tope. */
    private final ArrayList<Item> allItems = new ArrayList<Item>();

    /** Objetos de {@link #allItems} que forman la página activa. */
    private final ArrayList<Item> pageItems = new ArrayList<Item>();

    /** Calidad de cada fila de la página (0 = sin calidad). */
    private final java.util.ArrayList<Integer> pageQuality = new java.util.ArrayList<Integer>();

    /** Página activa, base 1. Cualquier cambio de filtro la devuelve a 1. */
    private int page = 1;

    /**
     * El estado venía de {@code savedInstanceState}: las recargas internas
     * (árbol, entrada en la pestaña) conservan la página guardada. Solo un
     * filtro o una búsqueda nuevos la devuelven a 1.
     */
    private boolean restorePage;

    /** Claves canónicas de mercado, en el orden de {@link Repository#markets()}. */
    private final ArrayList<String> marketKeys = new ArrayList<String>();

    private String[] qualities = new String[0];

    /** Total de objetos del catálogo (suma de los contadores del árbol). */
    private int objectCount;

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

    /** En el primer arranque se selecciona la primera categoría del árbol. */
    private boolean pendingDefaultCategory;

    /** Hay una lectura en curso: el hueco de la lista muestra "Cargando". */
    private boolean loading = true;

    /** Descarta respuestas antiguas de árbol y objetos. */
    private int treeToken;
    private int itemsToken;

    /** Hay una lectura del árbol en curso: no se lanza otra igual (B-07). */
    private boolean treeLoading;

    /** Recarga diferida de la lista mientras el usuario escribe. */
    private final Runnable searchReload = new Runnable() {
        @Override
        public void run() {
            resetPage();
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

    private AlertDialog itemDialog;

    private final Runnable errorToast = new Runnable() {
        @Override
        public void run() {
            final Activity activity = getActivity();
            if (!alive() || activity == null) {
                return;
            }
            loading = false;
            // El aviso llega al hilo principal: aquí también se libera la
            // guarda del árbol (B-07) si venía de esa lectura.
            treeLoading = false;
            updateEmptyState();
            Ui.toast(activity, R.string.err_storage);
        }
    };

    // ------------------------------------------------------------------
    // Ciclo de vida
    // ------------------------------------------------------------------

    /**
     * Infla la vista de la pestaña y engancha los controles. La carga del
     * árbol la lanza {@link #onPageEnter()} (B-07): así el montaje no dispara
     * dos consultas completas cuando coinciden onCreateView y la entrada.
     *
     * <p>La barra {@code appbar} del layout se oculta porque el pager ya pinta
     * la suya; el {@link Repository} es propio de la página y se cierra en
     * {@link #onDestroyView()}. El estado guardado del fragmento devuelve la
     * selección tras una recreación de la Activity.</p>
     */
    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        final View root = inflater.inflate(R.layout.activity_catalog, container, false);

        // El pager ya pinta la barra superior de la app: la del layout sobra.
        com.dsh.albiontracker.ui.AdaptivePanes.apply(root, R.id.cat_filters, R.id.cat_results, 340);
        // La Activity no se reinfla al rotar: el modo de página baja se
        // monta y desmonta desde el aviso de tamaño (A-09).
        com.dsh.albiontracker.ui.AdaptivePanes.watchLowHeight(
                root, R.id.cat_filters, R.id.cat_results);
        ListRowSupport.hideAppbar(root);

        final Activity activity = getActivity();
        if (activity == null) {
            return root;
        }
        // Repositorio propio de la página: se libera en onDestroyView().
        repository = new Repository(activity);
        qualities = getResources().getStringArray(R.array.qualities);
        ListPageSupport.loadMarketKeys(marketKeys, repository);

        // La vista puede recrearse: la página vuelve a arrancar su lectura.
        loading = true;

        if (savedInstanceState != null) {
            treeCategory = savedInstanceState.getString(STATE_CATEGORY);
            treeSubcategory = savedInstanceState.getString(STATE_SUBCATEGORY);
            treeLine = savedInstanceState.getString(STATE_LINE);
            treeLineName = savedInstanceState.getString(STATE_LINE_NAME);
            tierFilter = ListPageSupport.clampTier(
                    savedInstanceState.getInt(STATE_TIER, 0));
            enchantFilter = ListPageSupport.clampEnchant(
                    savedInstanceState.getInt(STATE_ENCHANT, -1));
            // La calidad y la página también: al morir el proceso la lista
            // volvía a la primera página y a «Todas».
            filterQuality = Math.max(0, Math.min(5, savedInstanceState.getInt(STATE_QUALITY, 0)));
            page = Math.max(1, savedInstanceState.getInt(STATE_PAGE, 1));
            restorePage = true;
        } else {
            pendingDefaultCategory = true;
        }

        // El antiguo modo selector (pickMode vía getIntent()/setResult) se
        // retira: el pager abre el Catálogo siempre como página propia y nunca
        // espera un objeto de vuelta, así que aquí no hay rama de selección.

        bindViews(root);

        adapter = new CatalogAdapter(inflater);
        listView.setAdapter(adapter);

        setupSearch();
        updateFields();
        updateEmptyState();
        return root;
    }

    @Override
    public void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_CATEGORY, treeCategory);
        outState.putString(STATE_SUBCATEGORY, treeSubcategory);
        outState.putString(STATE_LINE, treeLine);
        outState.putString(STATE_LINE_NAME, treeLineName);
        outState.putInt(STATE_TIER, tierFilter);
        outState.putInt(STATE_ENCHANT, enchantFilter);
        outState.putInt(STATE_QUALITY, filterQuality);
        outState.putInt(STATE_PAGE, page);
    }

    /**
     * Corta los hilos de la página y libera diálogo, vistas y el repositorio
     * al destruirse la vista del fragmento (sustituye a {@code onDestroy} de
     * {@code CatalogActivity}).
     */
    @Override
    public void onDestroyView() {
        treeToken++;
        itemsToken++;
        treeLoading = false;
        handler.removeCallbacks(searchReload);
        handler.removeCallbacks(errorToast);
        dismiss(itemDialog);
        itemDialog = null;
        if (repository != null) {
            try {
                repository.close();
            } catch (RuntimeException error) {
                AppLog.failure("CatalogPage", "CatalogPage#onDestroyView", error);
                // La vista ya no está: no hay dónde mostrar el aviso.
            }
            repository = null;
        }
        subtitleView = null;
        treeField = null;
        tierField = null;
        enchantField = null;
        searchInput = null;
        listView = null;
        emptyView = null;
        emptyText = null;
        pagerBar = null;
        adapter = null;
        super.onDestroyView();
    }

    /* Engancha los controles del layout sobre la vista raíz del fragmento. */
    /** Calidad del catálogo: cambia el marco de los iconos. */
    private void showQualityMenu(final TextView field) {
        final android.app.Activity host = getActivity();
        if (host == null) {
            return;
        }
        final String[] base = getResources().getStringArray(R.array.qualities);
        final String[] labels = new String[base.length + 1];
        labels[0] = getString(R.string.mk_quality_all);
        System.arraycopy(base, 0, labels, 1, base.length);
        Dropdown.attachAndOpen(field, labels,
                Math.max(0, filterQuality), new Dropdown.OnPick() {
                    @Override
                    public void pick(int index) {
                        if (index < 0 || index >= labels.length) {
                            return;
                        }
                        filterQuality = index;
                        publishFilters();
                        field.setText(labels[index]);
                        resetPage();
                        reloadItems();
                    }
                });
    }

    /** Nombre de la calidad por su número (1..5). */
    private String qualityName(int level) {
        String[] all = getResources().getStringArray(R.array.qualities);
        return all[Math.min(all.length - 1, Math.max(0, level - 1))];
    }

    private void bindViews(View root) {
        subtitleView = (TextView) root.findViewById(R.id.catalog_subtitle);
        treeField = (TextView) root.findViewById(R.id.field_tree);
        tierField = (TextView) root.findViewById(R.id.field_tier);
        qualityField = (TextView) root.findViewById(R.id.cat_quality);
        if (qualityField != null) {
            qualityField.setText(getString(R.string.mk_quality_all));
            qualityField.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    showQualityMenu(qualityField);
                }
            });
        }
        enchantField = (TextView) root.findViewById(R.id.field_enchant);
        searchInput = (EditText) root.findViewById(R.id.catalog_search);
        com.dsh.albiontracker.ui.ClientUi.clearButton(getActivity(), searchInput);
        listView = (RecyclerView) root.findViewById(R.id.item_list);
        listView.setLayoutManager(new LinearLayoutManager(getActivity()));
        // Sin esta separación las tarjetas del catálogo se tocaban entre sí.
        listView.addItemDecoration(com.dsh.albiontracker.ui.ListDecoration.gap(
                Math.round(getResources().getDisplayMetrics().density * 6f)));
        emptyView = root.findViewById(R.id.catalog_empty);
        emptyText = (TextView) root.findViewById(R.id.catalog_empty_text);
        pagerBar = (LinearLayout) root.findViewById(R.id.catalog_pager);

        // Marcados desde el principio: así, con otra lista abierta, un toque
        // sobre cualquiera de ellos lo reconoce y lo abre en el mismo gesto.
        Dropdown.register(treeField);
        Dropdown.register(tierField);
        Dropdown.register(enchantField);
        Dropdown.register(qualityField);
        treeField.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                openPicker(view);
            }
        });
        tierField.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                showTierMenu(view);
            }
        });
        enchantField.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                showEnchantMenu(view);
            }
        });
    }

    // ------------------------------------------------------------------
    // Árbol de categorías
    // ------------------------------------------------------------------

    /**
     * Lee {@link Repository#catalogTree()} una sola vez y agrupa las filas por
     * categoría respetando el orden recibido; solo hacen falta los nombres
     * para el subtítulo y el total de objetos.
     */
    private void loadTree() {
        // B-07: el árbol se pide solo al entrar en la página; esta guarda evita
        // relanzar la lectura completa si todavía hay una en curso.
        if (treeLoading) {
            return;
        }
        final Repository repo = repository;
        final Activity activity = getActivity();
        if (repo == null || activity == null) {
            return;
        }
        final int token = ++treeToken;
        treeLoading = true;
        loading = true;
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                final ArrayList<String> cats = new ArrayList<String>();
                int total = 0;
                try {
                    List<String[]> tree = repo.catalogTree();
                    if (tree != null) {
                        for (int i = 0; i < tree.size(); i++) {
                            String[] row = tree.get(i);
                            if (row == null || row.length < 2) {
                                continue;
                            }
                            String category = ListRowSupport.safe(row[0]);
                            if (category.length() == 0) {
                                continue;
                            }
                            int count = row.length > 2 ? parseInt(row[2], 0) : 0;
                            if (!cats.contains(category)) {
                                cats.add(category);
                            }
                            total += count;
                        }
                    }
                } catch (RuntimeException error) {
                    activity.runOnUiThread(errorToast);
                    return;
                }
                final int objects = total;
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        treeLoading = false;
                        if (!alive() || token != treeToken) {
                            return;
                        }
                        applyTree(cats, objects);
                    }
                });
            }
        });
    }

    /** Instala el árbol y, en el primer arranque, la primera categoría. */
    private void applyTree(ArrayList<String> cats, int objects) {
        categories.clear();
        if (cats != null) {
            categories.addAll(cats);
        }
        objectCount = objects;
        updateSubtitle();
        if (pendingDefaultCategory) {
            pendingDefaultCategory = false;
            treeCategory = SelectionState.category();
            treeSubcategory = SelectionState.subcategory();
            treeLine = SelectionState.line();
            treeLineName = SelectionState.lineName();
            // M-12: los filtros propios que Calculadora/Nueva orden dejaron en
            // SelectionState; antes el selector los ignoraba al reabrir.
            tierFilter = ListPageSupport.clampTier(SelectionState.tier());
            enchantFilter = ListPageSupport.clampEnchant(SelectionState.enchant());
            filterQuality = Math.max(0, Math.min(5, SelectionState.quality()));
        }
        updateFields();
        reloadItems();
    }

    private void updateSubtitle() {
        if (subtitleView == null) {
            return;
        }
        if (categories.isEmpty()) {
            subtitleView.setText(R.string.cat_no_categories);
            return;
        }
        subtitleView.setText(getString(R.string.cat_subtitle,
                Ui.number(categories.size()), Ui.number(objectCount)));
    }

    // ------------------------------------------------------------------
    // Selección (categoría / subcategoría / tipo)
    // ------------------------------------------------------------------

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
                        updateFields();
                        resetPage();
                        reloadItems();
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
                        publishFilters();
                        updateFields();
                        resetPage();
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
                        publishFilters();
                        updateFields();
                        resetPage();
                        reloadItems();
                    }
                });
    }

    /**
     * Publica en {@link SelectionState} los filtros propios de la página.
     *
     * <p>Calculadora y Nueva orden los guardan con {@code setFilters} y los
     * vuelven a aplicar antes de abrir el selector; para que el viaje de vuelta
     * funcione, aquí se escribe con la misma convención ({@code -1 = todos}).</p>
     */
    private void publishFilters() {
        SelectionState.setFilters(tierFilter == 0 ? -1 : tierFilter,
                enchantFilter, filterQuality == 0 ? -1 : filterQuality);
    }

    /**
     * Engancha el buscador global: mientras se escribe, la recarga se aplaza
     * 250 ms; al confirmar, se hace al momento y se oculta el teclado.
     */
    private void setupSearch() {
        ListPageSupport.setupSearch(this, searchInput, handler, searchReload);
    }

    /*
     * Carga en un hilo de fondo <b>todos</b> los objetos de la vista actual
     * (sin tope) y los ordena alfabéticamente por nombre visible (y por id a
     * igual nombre).
     *
     * <p>Con texto en el buscador se consulta TODO el catálogo
     * ({@code repo.searchItems(query, null, null, 0, false)}) y se ignoran
     * categoría, subcategoría, tipo, tier y encantamiento; con el buscador
     * vacío se cargan todos los objetos de la categoría
     * ({@link Repository#itemsIn(String, String, int)} con {@code limit = 0}) y
     * se filtran en memoria por subcategoría, tipo, tier y encantamiento.</p>
     *
     * <p>Cualquier cambio de filtro (o del texto) llama aquí y devuelve la
     * vista a la página 1.</p>
     */
    /**
     * Al volver a la pestaña, contadores y precios pueden haber cambiado.
     *
     * <p>Solo se lee el árbol: {@link #applyTree(ArrayList, int)} dispara la
     * recarga de objetos, así que la entrada hace una consulta de árbol y una
     * de objetos. Antes se llamaba también a {@code reloadItems()} aquí y la
     * entrada lanzaba tres consultas completas (dos de objetos, una anulada por
     * el token).</p>
     */
    @Override
    protected void onPageEnter() {
        loadTree();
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
        final int token = ++itemsToken;
        final String query = ListPageSupport.searchText(searchInput);
        final boolean searching = query.length() > 0;
        final String category = treeCategory;
        final String subcategory = treeSubcategory;
        final String wantedLine = treeLine;
        final int wantedTier = tierFilter;
        final int wantedEnchant = enchantFilter;
        final int wantedQuality = filterQuality;

        // Carga normal: vuelve a la página 1. Las recargas internas que siguen
        // a una restauración conservan la página guardada hasta que el usuario
        // cambie de filtro (resetPage()).
        if (!restorePage) {
            page = 1;
        }
        loading = true;
        updateFields();
        // Solo se toca el estado vacío si no hay nada que enseñar: si ya hay
        // resultados, ocultar la lista para pintar "Cargando…" hacía parpadear
        // la pantalla en cada pulsación del buscador.
        if (pageItems.isEmpty()) {
            updateEmptyState();
        }

        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                final ArrayList<Item> matched = new ArrayList<Item>();
                try {
                    // limit 0 = sin límite: todo el filtro se carga en memoria.
                    List<Item> source = searching
                            ? repo.searchItems(query, null, null, 0, false)
                            : repo.itemsIn(category, null, 0);
                    if (source != null) {
                        for (int i = 0; i < source.size(); i++) {
                            Item item = source.get(i);
                            if (item == null) {
                                continue;
                            }
                            if (wantedQuality > 1 && !item.hasQuality()) {
                                continue;
                            }
                            if (!searching) {
                                if (subcategory != null
                                        && !subcategory.equals(ListRowSupport.safe(item.subcategory()))) {
                                    continue;
                                }
                                if (wantedLine != null
                                        && !wantedLine.equals(ListRowSupport.safe(item.lineId()))) {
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
                    Collections.sort(matched, ITEM_ORDER);
                } catch (RuntimeException error) {
                    activity.runOnUiThread(errorToast);
                    return;
                }
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!alive() || token != itemsToken) {
                            return;
                        }
                        applyItems(matched);
                    }
                });
            }
        });
    }

    /** Instala el resultado completo en memoria y pinta la página activa. */
    private void applyItems(ArrayList<Item> data) {
        if (adapter == null) {
            return;
        }
        allItems.clear();
        if (data != null) {
            allItems.addAll(data);
        }
        // La página ya la fijó reloadItems(): aquí solo se acota a los
        // resultados reales, sin pisar la página restaurada.
        loading = false;
        rebuildPage();
        updateFields();
        prefetch();
    }

    /**
     * Carga nueva pedida por el usuario (filtro o búsqueda): vuelve a 1.
     * Desde una restauración, las recargas internas no tocan la página.
     */
    private void resetPage() {
        restorePage = false;
        page = 1;
    }

    // ------------------------------------------------------------------
    // Paginación
    // ------------------------------------------------------------------

    /** Páginas totales: al menos 1 aunque no haya resultados. */
    private int totalPages() {
        int size = expandedSize();
        return size <= 0 ? 1 : (size + PAGE - 1) / PAGE;
    }

    /** Filas visibles: con "Todas", cada objeto con calidad suma cinco filas. */
    private int expandedSize() {
        if (filterQuality > 0) {
            return allItems.size();
        }
        int total = 0;
        for (int i = 0; i < allItems.size(); i++) {
            Item item = allItems.get(i);
            if (item != null) {
                total += item.hasQuality() ? 5 : 1;
            }
        }
        return total;
    }

    /** Page activa acotada a [1, totalPages()]. */
    private int currentPage() {
        page = ListPageSupport.clampPage(page, totalPages());
        return page;
    }

    /**
     * Copia a {@link #pageItems} los objetos de {@link #allItems} de la página
     * activa ({@value #PAGE} como máximo) y repinta la lista y la barra.
     */
    private void rebuildPage() {
        if (adapter == null) {
            return;
        }
        pageItems.clear();
        pageQuality.clear();
        int current = currentPage();
        int start = (current - 1) * PAGE;
        int end = start + PAGE;
        int position = 0;
        for (int i = 0; i < allItems.size() && position < end; i++) {
            Item item = allItems.get(i);
            if (item == null) {
                continue;
            }
            int rows = (filterQuality <= 0 && item.hasQuality()) ? 5 : 1;
            // El tope se comprueba TAMBIÉN dentro del bucle de calidades: sin
            // esto, un objeto con 5 calidades metía 4 filas de más al final de
            // cada página y se repetían en la siguiente (páginas de 101-104).
            for (int q = 1; q <= rows && position < end; q++, position++) {
                if (position < start) {
                    continue;
                }
                pageItems.add(item);
                pageQuality.add(rows == 5 ? Integer.valueOf(q)
                        : Integer.valueOf(filterQuality > 0 ? filterQuality : 0));
            }
        }
        adapter.notifyDataSetChanged();
        updatePager();
        updateEmptyState();
    }

    /** Pinta la barra numerada; se oculta cuando todo cabe en una página. */
    private void updatePager() {
        ListPageSupport.updatePager(pagerBar, currentPage(), totalPages(), pagerClick);
    }

    /** Salta a la página indicada (acotada) y sube la lista al principio. */
    private void goToPage(int next) {
        next = ListPageSupport.clampPage(next, totalPages());
        if (next == currentPage() && !pageItems.isEmpty()) {
            return;
        }
        page = next;
        rebuildPage();
        if (listView != null) {
            listView.scrollToPosition(0);
        }
        prefetch();
    }

    private void updateEmptyState() {
        if (listView == null || emptyView == null || emptyText == null) {
            return;
        }
        boolean empty = pageItems.isEmpty();
        if (empty) {
            if (loading) {
                emptyText.setText(R.string.cat_loading);
            } else if (ListPageSupport.searchText(searchInput).length() > 0) {
                emptyText.setText(R.string.cat_no_results);
            } else {
                emptyText.setText(R.string.cat_no_items);
            }
        }
        ListPageSupport.setEmptyState(listView, emptyView, empty);
    }

    /** Pinta los campos de categoría, tier y encantamiento. */
    private void updateFields() {
        if (treeField == null) {
            return;
        }
        if (qualityField != null) {
            qualityField.setText(filterQuality <= 0
                    ? getString(R.string.mk_quality_all)
                    : getString(R.string.mk_quality_fmt, qualityName(filterQuality)));
        }
        treeField.setText(getString(R.string.tree_field, treePath()));
        treeField.setAlpha(treeCategory == null && categories.isEmpty() ? 0.5f : 1f);
        ListPageSupport.renderTierField(getActivity(), tierField, tierFilter);
        ListPageSupport.renderEnchantField(getActivity(), enchantField, enchantFilter);
    }

    /** "Todo el catálogo" o "Armas › Hacha › Hacha de guerra". */
    private String treePath() {
        return ListPageSupport.treePath(getActivity(), treeCategory, treeSubcategory,
                treeLine, lineDisplayName());
    }

    /**
     * Nombre de la línea para el breadcrumb: el árbol guarda el nombre que le
     * da {@code Item.lineName()} (inglés), así que en español se busca un
     * objeto de la lista con esa misma línea y se usa su
     * {@link Item#localizedLineName()}; si no hay, se deja el que había.
     */
    private String lineDisplayName() {
        if (treeLineName == null || treeLineName.length() == 0) {
            return ListRowSupport.safe(treeLine);
        }
        if (!"es".equals(Locale.getDefault().getLanguage()) || treeLine == null) {
            return treeLineName;
        }
        for (int i = 0; i < allItems.size(); i++) {
            Item candidate = allItems.get(i);
            if (candidate != null && treeLine.equals(candidate.lineId())) {
                String localized = candidate.localizedLineName();
                if (localized != null && localized.length() > 0) {
                    return localized;
                }
            }
        }
        return treeLineName;
    }

    // ------------------------------------------------------------------
    // Diálogo de detalle de un objeto
    // ------------------------------------------------------------------

    /**
     * Abre {@code dialog_catalog_item}: el diálogo de <b>solo lectura</b> con
     * el título, el subtítulo ("T4.3 · Normal · Aegis astral": tier y
     * encantamiento del objeto, calidad usada y tipo) y la rejilla 3x3 con los
     * ocho mercados y "Sincronizar objeto" en la novena celda. El catálogo no
     * edita precios: eso se hace en Mercado.
     *
     * <p>El diálogo se construye y se muestra <b>antes</b> de cualquier carga
     * asíncrona: así un fallo al resolver los datos nunca deja la pantalla sin
     * diálogo. Todo el relleno posterior va en un {@code try/catch}: si algo
     * lanza una {@link RuntimeException}, el diálogo se cierra y se avisa con
     * un Toast. Con {@code item} nulo también se avisa en vez de no hacer
     * nada.</p>
     */
    private void openItemDialog(final Item item, final int rowQuality) {
        activeQuality = com.dsh.albiontracker.ui.QualityOf.clamp(rowQuality);
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        if (item == null) {
            Ui.toast(activity, R.string.cat_dialog_error);
            return;
        }
        if (repository == null) {
            Ui.toast(activity, R.string.err_storage);
            return;
        }

        // Hueco para poder cerrar el diálogo desde el catch: el local que usan
        // los listeners debe ser final, así que el diálogo se guarda en un array.
        final AlertDialog[] created = new AlertDialog[1];
        try {
            final View content = LayoutInflater.from(activity)
                    .inflate(R.layout.dialog_catalog_item, null);
            final TextView title = (TextView) content.findViewById(R.id.cat_dialog_title);
            final TextView statsView = (TextView) content.findViewById(R.id.cat_dialog_stats);

            // La ficha técnica se rellena abajo con el catálogo empaquetado.

            final ImageView cat_pic = (ImageView) content.findViewById(R.id.cat_dialog_image);
            if (cat_pic != null) {
                Icons.load(cat_pic, item.id(), 128,
                        com.dsh.albiontracker.ui.QualityOf.clamp(rowQuality));
                // El icono abre la vista ampliada: se anuncia con el objeto.
                cat_pic.setContentDescription(ListPageSupport.displayName(item));
                cat_pic.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        ImagePreview.show(activity, item.id(), ListPageSupport.displayName(item));
                    }
                });
            }
            final TextView meta = (TextView) content.findViewById(R.id.cat_dialog_meta);
            final TextView loading =
                    (TextView) content.findViewById(R.id.cat_dialog_loading);
            final LinearLayout grid =
                    (LinearLayout) content.findViewById(R.id.cat_dialog_grid);
            // La ficha del catálogo es informativa: sin rejilla de ciudades ni
            // sync, así que la rejilla y el indicador de carga no se usan.
            if (grid != null) {
                grid.setVisibility(View.GONE);
            }
            if (loading != null) {
                loading.setVisibility(View.GONE);
            }
            final TextView closeX = (TextView) content.findViewById(R.id.cat_dialog_close_x);

            final AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                    .setView(content)
                    .create();
            created[0] = dialog;
            dismiss(itemDialog);
            itemDialog = dialog;
            // Se muestra antes de tocar ningún dato ni lanzar ninguna carga.
            dialog.show();

            // A partir de aquí solo se rellena un diálogo ya visible.
            title.setText(ListPageSupport.displayName(item));
            meta.setText(getString(R.string.cat_dialog_subtitle, item.tierLabel(),
                    ListRowSupport.qualityLabel(qualities,
                            com.dsh.albiontracker.ui.QualityOf.clamp(rowQuality)),
                    ListRowSupport.safe(item.localizedLineName())));

            closeX.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    dismiss(dialog);
                }
            });

            // Sin precios: la ficha muestra el objeto, su imagen ampliable,
            // sus estadísticas y sus habilidades.
            com.dsh.albiontracker.ui.ItemCardFacts.fill(activity, item, content,
                    com.dsh.albiontracker.ui.QualityOf.clamp(rowQuality));
        } catch (RuntimeException error) {
            AlertDialog failed = created[0];
            dismiss(failed);
            if (itemDialog == failed) {
                itemDialog = null;
            }
            Ui.toast(activity, R.string.cat_dialog_error);
        }
    }

    // ------------------------------------------------------------------
    // Utilidades
    // ------------------------------------------------------------------

    /** Adelanta la descarga de los primeros iconos de la página. */
    private void prefetch() {
        int started = 0;
        for (int i = 0; i < pageItems.size() && started < PREFETCH; i++) {
            Item item = pageItems.get(i);
            if (item != null) {
                // La calidad de la fila, no siempre la 1: con el filtro en una
                // calidad concreta el prefetch anterior no acertaba la clave.
                int rowQ = i < pageQuality.size() ? pageQuality.get(i).intValue() : 1;
                Icons.prefetch(item.id(), ICON_PX, rowQ > 0 ? rowQ : 1);
                started++;
            }
        }
    }

    /** Entero decimal, o {@code fallback} si el texto no lo es. */
    private static int parseInt(String text, int fallback) {
        if (text == null || text.length() == 0) {
            return fallback;
        }
        long value = 0L;
        for (int i = 0; i < text.length(); i++) {
            char character = text.charAt(i);
            if (character < '0' || character > '9') {
                return fallback;
            }
            value = value * 10L + (long) (character - '0');
            if (value > Integer.MAX_VALUE) {
                return fallback;
            }
        }
        return (int) value;
    }

    private boolean alive() {
        return ListRowSupport.alive(this);
    }

    /**
     * Color de un recurso con el contexto de la Activity (sustituye al
     * {@code getColor(int)} de {@code CatalogActivity}).
     */
    private int color(int resourceId) {
        final Activity activity = getActivity();
        return activity == null ? 0 : activity.getColor(resourceId);
    }

    private void dismiss(AlertDialog dialog) {
        if (dialog == null || !dialog.isShowing()) {
            return;
        }
        try {
            dialog.dismiss();
        } catch (RuntimeException error) {
            // El cierre del diálogo nunca debe tumbar la pantalla.
        }
    }

    // ------------------------------------------------------------------
    // Orden
    // ------------------------------------------------------------------

    /**
     * Orden de la lista: primero el tipo según el juego ({@link ShopOrder}: el
     * equipo de soldado antes que el de caballero, guardián, guardatumbas…),
     * después el tier, el encantamiento y el nombre visible. Antes era alfabético
     * puro, y así «Armadura crepuscular» salía antes que «Armadura de soldado»
     * aunque en la tienda vaya al final.
     */
    private static final Comparator<Item> ITEM_ORDER = new Comparator<Item>() {
        @Override
        public int compare(Item left, Item right) {
            return ShopOrder.current().compareItems(left, right);
        }
    };

    // ------------------------------------------------------------------
    // Adaptador de la página activa
    // ------------------------------------------------------------------

    /** Pinta los objetos de {@link #pageItems}; la lista es plana, sin cabeceras. */
    private final class CatalogAdapter extends RecyclerView.Adapter<Holder> {

        /** Inflador de las filas; lo entrega {@link #onCreateView}. */
        private final LayoutInflater inflater;

        CatalogAdapter(LayoutInflater inflater) {
            this.inflater = inflater;
        }

        @Override
        public int getItemCount() {
            return pageItems.size();
        }

        Item getItem(int position) {
            if (position < 0 || position >= pageItems.size()) {
                return null;
            }
            return pageItems.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public Holder onCreateViewHolder(ViewGroup parent, int viewType) {
            View view = inflater.inflate(R.layout.row_catalog_item, parent, false);
            return new Holder(view);
        }

        @Override
        public void onBindViewHolder(Holder holder, int position) {
            final int row = position;
            Item item = getItem(position);
            if (item == null) {
                return;
            }
            int rowQuality = position >= 0 && position < pageQuality.size()
                    ? pageQuality.get(position).intValue() : 0;
            holder.name.setText(ListPageSupport.displayName(item));
            holder.meta.setText(getString(R.string.cat_meta_quality, item.tierLabel(),
                    qualityName(rowQuality > 0 ? rowQuality : 1),
                    ListRowSupport.safe(item.localizedLineName())));

            holder.icon.setImageDrawable(null);
            Icons.load(holder.icon, item.id(), ICON_PX, rowQuality > 0 ? rowQuality : 1);
            holder.root.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    Item clicked = getItem(row);
                    if (clicked == null) {
                        return;
                    }
                    int q = row >= 0 && row < pageQuality.size()
                            ? pageQuality.get(row).intValue()
                            : (filterQuality > 0 ? filterQuality : 1);
                    if (pickListener != null) {
                        pickListener.onItemPicked(clicked, q);
                        return;
                    }
                    openItemDialog(clicked, q);
                }
            });
        }
    }

    /** Vistas de una fila reciclada de {@code row_catalog_item}. */
    private static final class Holder extends RecyclerView.ViewHolder {
        final View root;

        Holder(View view) {
            super(view);
            root = view;
            icon = (ImageView) view.findViewById(R.id.item_icon);
            name = (TextView) view.findViewById(R.id.item_name);
            meta = (TextView) view.findViewById(R.id.item_meta);
        }

        final ImageView icon;
        final TextView name;
        final TextView meta;
    }
}

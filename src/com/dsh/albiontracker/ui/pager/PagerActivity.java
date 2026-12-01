package com.dsh.albiontracker.ui.pager;

import com.dsh.albiontracker.AppLog;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.view.View;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.ui.AppShell;
import com.dsh.albiontracker.ui.BaseActivity;

/**
 * Pantalla única que reúne las seis secciones de la app en un pager horizontal:
 * Inicio, Órdenes, Almacén, Mercado, Catálogo y Ajustes.
 *
 * <p>Cada sección es un {@link Fragment} del framework dentro de un
 * {@link FrameLayout} que actúa como página del {@link SwipePager}. Las seis
 * tienen contenido real: {@link HomePage}, {@link OrdersPage},
 * {@link WarehousePage}, {@link MarketPage}, {@link CatalogPage} y
 * {@link SettingsPage}.</p>
 *
 * <p>La barra superior sí monta {@link AppShell} (ver {@code onCreate}): el
 * cajón y la campana se instalan sobre esta Activity y saltan de página en vez
 * de lanzar otra. El título de la sección lo pinta esta clase.</p>
 */
public final class PagerActivity extends BaseActivity {

    /** Secciones del pager, en el mismo orden que el cajón de la app. */
    private static final int PAGE_HOME = 0;
    private static final int PAGE_ORDERS = 1;
    private static final int PAGE_WAREHOUSE = 2;
    private static final int PAGE_MARKET = 3;
    private static final int PAGE_CATALOG = 4;
    private static final int PAGE_SETTINGS = 5;
    private static final int PAGE_DIVIDER = 6;
    private static final int PAGE_DATA_MAIN = 7;
    private static final int PAGE_DATA_ACTIVITY = 8;
    private static final int PAGE_DATA_TRADES = 9;
    private static final int PAGE_DATA_CAPTURE = 10;
    private static final int PAGE_DATA_SETTINGS = 11;

    /** Número de páginas del pager. */
    private static final int PAGE_COUNT = 12;

    /** Página en la que arranca la pantalla: Inicio. */
    private static final int START_PAGE = PAGE_HOME;

    /**
     * Ids fijos de los contenedores de fragmentos. Tienen que sobrevivir a una
     * recreación de la Activity: el FragmentManager restaura por id.
     */
    private static final int CONTAINER_ID_BASE = 0x0A100000;

    private static final String TAG_PREFIX = "pager_page_";
    private static final String STATE_PAGE = "pager_page";

    /** Título de cada página, en el mismo orden que {@link #PAGE_COUNT}. */
    private static final int[] PAGE_TITLES = {
            R.string.tab_home, R.string.tab_orders, R.string.tab_warehouse,
            R.string.tab_market, R.string.tab_catalog, R.string.tab_settings,
            R.string.tab_divider, R.string.tab_data_main, R.string.tab_data_activity,
            R.string.tab_data_trades, R.string.tab_data_capture, R.string.tab_data_settings
    };

    private SwipePager pager;

    /**
     * Handler del emblema de arranque. Es de campo para poder cancelar sus
     * tareas en {@link #onDestroy()}: si la Activity muere durante el arranque,
     * los {@code Runnable} ya programados no deben tocar una jerarquía destruida.
     */
    private final Handler startupHandler = new Handler(Looper.getMainLooper());

    /**
     * Emblema de arranque y preparación de la base.
     *
     * <p>La actividad lanzadora es esta, así que al tocar el icono con la app en
     * segundo plano Android trae la tarea existente en vez de reabrirla. El
     * trabajo pesado de la primera vez se hace aquí, con el emblema encima.</p>
     */
    private void showStartup(boolean coldStart) {
        if (!coldStart) {
            return;
        }
        final ViewGroup root = (ViewGroup) findViewById(android.R.id.content);
        if (root == null) {
            return;
        }
        final View overlay = getLayoutInflater().inflate(R.layout.activity_splash, root, false);
        overlay.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay.setClickable(true);
        root.addView(overlay);
        final View subtitle = overlay.findViewById(R.id.splash_subtitle);
        final long startedAt = System.currentTimeMillis();
        startupHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (isDestroyed()) {
                    return;
                }
                if (root.indexOfChild(overlay) >= 0 && subtitle instanceof TextView) {
                    ((TextView) subtitle).setText(R.string.splash_preparing);
                }
            }
        }, 400L);
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                try {
                    com.dsh.albiontracker.data.Repository repo =
                            new com.dsh.albiontracker.data.Repository(getApplicationContext());
                    repo.prepare();
                    repo.close();
                } catch (RuntimeException error) {
                    AppLog.failure("Arranque", "PagerActivity#startup", error);
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isDestroyed()) {
                            return;
                        }
                        long wait = Math.max(0L, 600L - (System.currentTimeMillis() - startedAt));
                        startupHandler.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                if (isDestroyed()) {
                                    return;
                                }
                                if (root.indexOfChild(overlay) >= 0) {
                                    root.removeView(overlay);
                                }
                            }
                        }, wait);
                    }
                });
            }
        });
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_pager);
        // Atrás, registrado una sola vez por instancia (el dueño es la propia
        // actividad, así que el callback se libera al morir): primero el cajón
        // o la campana si están abiertos —antes Atrás se los saltaba y volvía
        // a la pestaña anterior con el panel en pantalla—, después la página
        // anterior y, si ya es la primera, Atrás del sistema. El callback se
        // desactiva antes de delegar para no volver a entrar en él.
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (AppShell.onBackPressed(PagerActivity.this)) {
                    return;
                }
                if (pager != null && pager.getCurrentItem() > 0) {
                    pager.setCurrentItem(pager.getCurrentItem() - 1, true);
                    return;
                }
                setEnabled(false);
                getOnBackPressedDispatcher().onBackPressed();
            }
        });
        // Arranque en frío: se enseña el emblema mientras se prepara la base
        // (la primera vez importa el catálogo). En recreaciones no se repite.
        showStartup(savedInstanceState == null);
        // Captura continua: al abrir la app, si el usuario quiere registrar
        // actividad y PCAPdroid está instalado, se enciende sola.
        com.dsh.albiontracker.data.CaptureKeepAlive.ensure(this);
        // El vigilante periódico se encola solo en onResume: encolarlo también
        // aquí dejaba dos cadenas vivas cada 10 s.
        pager = (SwipePager) findViewById(R.id.pager);
        if (pager == null) {
            return;
        }
        // El deslizamiento se queda dentro de cada grupo (el de los chips).
        pager.setGroups(new int[][] {
                {PAGE_HOME, PAGE_CATALOG},
                {PAGE_SETTINGS, PAGE_SETTINGS},
                {PAGE_DIVIDER, PAGE_DIVIDER},
                {PAGE_DATA_MAIN, PAGE_DATA_SETTINGS}
        });
        pager.setOnPageChangedListener(new SwipePager.OnPageChangedListener() {
            @Override
            public void onPageChanged(int index) {
                ensurePage(index);
                ensurePage(index + 1);
                ensurePage(index - 1);
                ensurePage(index + 2);
                ensurePage(index - 2);
                bindTitle(index);
                updateBottomNav(index);
                updateChips(index);
                notifyShown(index);
            }
        });

        com.dsh.albiontracker.data.Settings startup = 
                new com.dsh.albiontracker.data.Settings(this);
        com.dsh.albiontracker.data.PriceApi.setHost(startup.host());
        // apply() es idempotente: si ya hay una pasada programada no la toca,
        // así que abrir la app no reinicia la cuenta (antes se cancelaba y se
        // reprogramaba a +24 h en cada onCreate y no llegaba a dispararse).
        // El reinicio del móvil lo cubre BootReceiver.
        com.dsh.albiontracker.data.SyncScheduler.apply(this, startup.autoSyncEnabled());
        // Primera ficha de objeto: los assets (~2 MB) se parsean aquí, en un
        // hilo de datos, para que el primer toque en una fila no congele la
        // interfaz 1,2 s (medido).
        final android.content.Context warmContext = getApplicationContext();
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                com.dsh.albiontracker.data.ItemFacts.warm(warmContext);
                com.dsh.albiontracker.data.ItemExtras.warm(warmContext);
            }
        });
        showWhatsNew();
        com.dsh.albiontracker.ui.UpdatePrompt.check(this);
        buildPages();
        int requested = getIntent().getIntExtra("tab", -1);
        com.dsh.albiontracker.ui.AlertCheck.check(this);

        int page = START_PAGE;
        if (savedInstanceState != null) {
            // Con estado guardado manda la página restaurada.
            page = savedInstanceState.getInt(STATE_PAGE, START_PAGE);
        } else if (requested >= 0) {
            // Arranque limpio con pestaña pedida por Intent (avisos, atajos).
            // Antes se llamaba a showSection() aquí y unas líneas después
            // setCurrentItem(START_PAGE) devolvía la app a Inicio: el salto se
            // perdía siempre.
            page = Math.max(0, Math.min(PAGE_COUNT - 1, requested));
        }
        // La página restaurada también se acota: PAGE_TITLES[page] se usa unas
        // líneas más abajo y un estado guardado fuera de rango reventaba.
        page = Math.max(0, Math.min(PAGE_COUNT - 1, page));
        pager.setCurrentItem(page, false);
        ensurePage(page);
        ensurePage(page + 1);
        ensurePage(page - 1);
        ensurePage(page + 2);
        ensurePage(page - 2);
        bindTitle(page);
        buildChips();
        updateChips(page);
        updateBottomNav(page);

        // El cajón y la campana son los de siempre; aquí solo cambia el salto
        // de sección, que ahora mueve páginas en vez de abrir Activities.
        AppShell.install(this, PAGE_TITLES[page], tabOf(page));
        wireBottomNav();
        updateBottomNav(page);
        // El pager ya mueve las páginas: el swipe de BaseActivity sobra aquí y
        // se comía el gesto antes de que llegara al pager.
        setSwipeListener(null);
    }

    /** Al cambiar de versión, muestra una vez las novedades. */
    private void showWhatsNew() {
        try {
            String version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            android.content.SharedPreferences prefs =
                    getSharedPreferences("albion_trading_prefs", MODE_PRIVATE);
            if (version == null || version.equals(prefs.getString("last_seen_version", ""))) {
                return;
            }
            final CharSequence notes = com.dsh.albiontracker.ui.Changelog.notesFor(this, version);
            prefs.edit().putString("last_seen_version", version).apply();
            if (notes.length() == 0) {
                return;
            }
            new android.app.AlertDialog.Builder(this, R.style.AppDialog)
                    .setTitle(getString(R.string.whats_new_title, version))
                    .setMessage(notes)
                    .setPositiveButton(R.string.settings_changelog_close, null)
                    .show();
        } catch (Exception error) {
            AppLog.failure("PagerActivity", "PagerActivity#showWhatsNew", error);
            // Sin datos de versión: no se muestra nada.
        }
    }

    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null) {
            int requested = intent.getIntExtra("tab", -1);
            if (requested >= 0 && requested < PAGE_COUNT) {
                showSection(requested);
            }
        }
    }

    /** Crea los seis contenedores y les engancha su fragmento. */
    private final boolean[] pageAttached = new boolean[PAGE_COUNT];

    /** Monta la página {@code index} si aún no existe (creación perezosa). */
    private void ensurePage(int index) {
        if (index < 0 || index >= PAGE_COUNT || pageAttached[index]) {
            return;
        }
        final FragmentManager manager = getSupportFragmentManager();
        final String tag = TAG_PREFIX + index;
        if (manager.findFragmentByTag(tag) != null) {
            pageAttached[index] = true;
            return;
        }
        pageAttached[index] = true;
        try {
            manager.beginTransaction()
                    .add(CONTAINER_ID_BASE + index, createPage(index), tag)
                    .commitAllowingStateLoss();
            manager.executePendingTransactions();
        } catch (RuntimeException error) {
            AppLog.failure("PagerActivity", "PagerActivity#ensurePage", error);
            // Si el estado ya está guardado, se reintenta al volver a pintar.
            pageAttached[index] = false;
        }
    }

    private void buildPages() {
        final FragmentManager manager = getSupportFragmentManager();
        final FragmentTransaction transaction = manager.beginTransaction();
        for (int i = 0; i < PAGE_COUNT; i++) {
            final int id = CONTAINER_ID_BASE + i;
            final FrameLayout container = new FrameLayout(this);
            container.setId(id);
            pager.addView(container,
                    new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT));

            final String tag = TAG_PREFIX + i;
            // Tras una recreación (proceso muerto) el fragmento ya está
            // restaurado y el FragmentManager lo vuelve a enganchar él solo.
            if (manager.findFragmentByTag(tag) != null) {
                pageAttached[i] = true;
            }
        }
        transaction.commit();
        // Las páginas se crean al acercarse: el arranque solo monta la visible.
        ensurePage(pager.getCurrentItem());
        ensurePage(pager.getCurrentItem() + 1);
    }

    /**
     * Fragmento de cada página. Las seis secciones tienen su página real; el
     * {@code default} no se alcanza ({@link #PAGE_COUNT} cubre todos los casos)
     * y solo existe para que el {@code switch} compile siempre.
     */
    private Fragment createPage(int index) {
        switch (index) {
            case PAGE_HOME:
                return new HomePage();
            case PAGE_ORDERS:
                return new OrdersPage();
            case PAGE_WAREHOUSE:
                return new WarehousePage();
            case PAGE_MARKET:
                return new MarketPage();
            case PAGE_CATALOG:
                return new CatalogPage();
            case PAGE_SETTINGS:
                return new SettingsPage();
            case PAGE_DIVIDER:
                return new com.dsh.albiontracker.ui.DataSpacerPage();
            case PAGE_DATA_MAIN:
                return new com.dsh.albiontracker.ui.DataMainPage();
            case PAGE_DATA_ACTIVITY:
                return new com.dsh.albiontracker.ui.DataActivityPage();
            case PAGE_DATA_TRADES:
                return new com.dsh.albiontracker.ui.DataTradesPage();
            case PAGE_DATA_CAPTURE:
                return new com.dsh.albiontracker.ui.DataCapturePage();
            case PAGE_DATA_SETTINGS:
                return new com.dsh.albiontracker.ui.DataSettingsPage();
            default:
                return new HomePage();
        }
    }

    /**
     * Pestañas de la barra inferior: tres grupos.
     *
     * <p>Antes había seis pestañas (Inicio, Órdenes, Almacén, Mercado, Catálogo y
     * Datos) y las etiquetas iban al límite. Ahora la barra tiene tres y cada
     * grupo reparte sus pantallas en los chips de la cabecera.</p>
     */
    private static final int[] NAV_PAGES = {PAGE_HOME, PAGE_DATA_MAIN, PAGE_SETTINGS};

    private static final int[] NAV_IDS = {R.id.nav_home, R.id.nav_data, R.id.nav_settings};

    private static final int[] NAV_ICONS = {R.id.nav_home_icon, R.id.nav_data_icon,
            R.id.nav_settings_icon};

    private static final int[] NAV_LABELS = {R.id.nav_home_label, R.id.nav_data_label,
            R.id.nav_settings_label};

    /** Chips de cada grupo, en orden. */
    private static final int[][] CHIP_PAGES = {
            {PAGE_HOME, PAGE_ORDERS, PAGE_WAREHOUSE, PAGE_MARKET, PAGE_CATALOG},
            {PAGE_DATA_MAIN, PAGE_DATA_ACTIVITY, PAGE_DATA_TRADES, PAGE_DATA_CAPTURE,
                    PAGE_DATA_SETTINGS},
            {PAGE_SETTINGS}
    };

    private LinearLayout chipsRow;
    private final java.util.Map<Integer, TextView> chipViews = new java.util.HashMap<Integer, TextView>();

    /** Cablea la barra inferior: cada pestaña salta a su página. */
    private void wireBottomNav() {
        // La ventana llega hasta el borde: sin este relleno la barra queda
        // debajo del área de gestos del sistema y sus pestañas no se pueden
        // pulsar con comodidad.
        final View bar = findViewById(R.id.bottom_nav);
        if (bar != null) {
            // El relleno se calcula cuando la ventana ya tiene insets.
            bar.post(new Runnable() {
                @Override
                public void run() {
                    int inset = 0;
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                        android.view.WindowInsets windowInsets =
                                getWindow().getDecorView().getRootWindowInsets();
                        if (windowInsets != null) {
                            inset = androidx.core.view.WindowInsetsCompat
                                    .toWindowInsetsCompat(windowInsets)
                                    .getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())
                                    .bottom;
                        }
                    }
                    if (inset <= 0) {
                        int res = getResources().getIdentifier(
                                "navigation_bar_height", "dimen", "android");
                        inset = res > 0 ? getResources().getDimensionPixelSize(res) : 0;
                    }
                    if (inset > 0) {
                        bar.setPadding(0, 0, 0, inset);
                    }
                }
            });
        }
        for (int i = 0; i < NAV_IDS.length; i++) {
            final int page = NAV_PAGES[i];
            final View item = findViewById(NAV_IDS[i]);
            if (item != null) {
                // El lector de pantalla necesita nombre en la pestaña.
                android.widget.TextView navLabel =
                        (android.widget.TextView) findViewById(NAV_LABELS[i]);
                if (navLabel != null) {
                    item.setContentDescription(navLabel.getText());
                }
                item.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        showSection(page);
                    }
                });
            }
        }
    }

    /* Tiñe la pestaña activa; el resto queda atenuado. */
    /** Grupo (pestaña) al que pertenece una página. */
    private static int groupOf(int page) {
        if (page <= PAGE_CATALOG) {
            return 0;
        }
        if (page == PAGE_SETTINGS) {
            return 2;
        }
        return 1;
    }

    /**
     * Crea los chips de la cabecera (una vez): cada uno salta a su página.
     *
     * <p>El grupo activo enseña sus chips; los demás se ocultan. Así la barra de
     * abajo puede quedarse en tres pestañas sin perder ningún destino.</p>
     */
    private void buildChips() {
        chipsRow = (LinearLayout) findViewById(R.id.pager_chips);
        if (chipsRow == null) {
            return;
        }
        final float density = getResources().getDisplayMetrics().density;
        for (int g = 0; g < CHIP_PAGES.length; g++) {
            for (int i = 0; i < CHIP_PAGES[g].length; i++) {
                final int page = CHIP_PAGES[g][i];
                TextView chip = new TextView(this);
                chip.setText(PAGE_TITLES[page]);
                chip.setTextSize(11f);
                chip.setGravity(android.view.Gravity.CENTER);
                int pad = (int) (12 * density);
                chip.setPadding(pad, 0, pad, 0);
                // Chips de sección con 48dp de zona pulsable; el texto (11sp) y
                // el relleno no cambian.
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, (int) (48 * density));
                chip.setMinWidth((int) (48 * density));
                lp.rightMargin = (int) (6 * density);
                chip.setLayoutParams(lp);
                chip.setBackgroundResource(R.drawable.bg_chip);
                chip.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        showSection(page);
                    }
                });
                chipsRow.addView(chip);
                chipViews.put(Integer.valueOf(page), chip);
            }
        }
    }

    /** Enseña los chips del grupo de {@code page} y marca el activo. */
    private void updateChips(int page) {
        if (chipsRow == null || chipViews.isEmpty()) {
            return;
        }
        int group = groupOf(page);
        View scroll = findViewById(R.id.pager_chips_scroll);
        if (scroll != null) {
            // Con una sola pantalla en el grupo (Ajustes) la fila sobra.
            scroll.setVisibility(CHIP_PAGES[group].length > 1 ? View.VISIBLE : View.GONE);
        }
        int muted = getResources().getColor(R.color.text_muted, null);
        int active = getResources().getColor(R.color.purple, null);
        for (java.util.Map.Entry<Integer, TextView> entry : chipViews.entrySet()) {
            int chipPage = entry.getKey().intValue();
            TextView chip = entry.getValue();
            boolean visible = groupOf(chipPage) == group;
            chip.setVisibility(visible ? View.VISIBLE : View.GONE);
            boolean selected = visible && chipPage == page;
            chip.setBackgroundResource(selected
                    ? R.drawable.bg_chip_selected : R.drawable.bg_chip);
            chip.setTextColor(selected ? active : muted);
        }
    }

    private void updateBottomNav(int page) {
        int muted = getResources().getColor(R.color.text_muted, null);
        int active = getResources().getColor(R.color.purple, null);
        int group = groupOf(page);
        for (int i = 0; i < NAV_PAGES.length; i++) {
            boolean selected = i == group;
            View item = findViewById(NAV_IDS[i]);
            android.widget.ImageView icon =
                    (android.widget.ImageView) findViewById(NAV_ICONS[i]);
            android.widget.TextView label =
                    (android.widget.TextView) findViewById(NAV_LABELS[i]);
            if (icon != null) {
                icon.setColorFilter(selected ? active : muted);
            }
            if (label != null) {
                label.setTextColor(selected ? active : muted);
                label.setTypeface(selected
                        ? android.graphics.Typeface.DEFAULT_BOLD
                        : android.graphics.Typeface.DEFAULT);
            }
            if (item != null) {
                item.setSelected(selected);
            }
        }
    }

    /** Salta a la página de una sección ({@code AppShell.TAB_*}). */
    public void showSection(int tab) {
        int page = Math.max(0, Math.min(PAGE_COUNT - 1, tab));
        // Traza de navegación: sirve para saber qué hizo el usuario antes de un
        // fallo. Es una línea por cambio, no por pintado.
        com.dsh.albiontracker.AppLog.log("Pantalla", "sección " + page
                + " (" + getString(PAGE_TITLES[page]) + ")");
        // La página se monta ANTES del salto: al revés se veía la franja vacía
        // un instante (destello) cada vez que se cambiaba de sección.
        ensurePage(page);
        // Si la página cambia, el listener del paginador ya avisa; avisar
        // también aquí duplicaba la recarga (onPageShown dos veces por salto).
        int previous = pager == null ? -1 : pager.getCurrentItem();
        if (pager != null && previous != page) {
            pager.setCurrentItem(page, false);
        }
        ensurePage(page + 1);
        ensurePage(page - 1);
        bindTitle(page);
        updateBottomNav(page);
        updateChips(page);
        // Solo cuando NO hubo cambio de página: entonces nadie avisó.
        if (pager == null || previous == page) {
            notifyShown(page);
        }
    }

    /**
     * Avisa a la página visible de que lo es, para que refresque lo que pudo
     * cambiar desde otra pantalla. Es idempotente y no hace nada si el
     * fragmento no implementa {@link PageShown}.
     */
    private void notifyShown(int index) {
        try {
            Fragment fragment =
                    getSupportFragmentManager().findFragmentByTag(TAG_PREFIX + index);
            if (fragment instanceof PageShown) {
                ((PageShown) fragment).onPageShown();
            }
        } catch (RuntimeException error) {
            AppLog.failure("PagerActivity", "PagerActivity#notifyShown", error);
            // Sin gestor de fragmentos no hay nada que avisar.
        }
    }

    /** Sección del shell equivalente a una página. */
    private static int tabOf(int page) {
        return Math.max(0, Math.min(PAGE_COUNT - 1, page));
    }

    /** Pinta el título de la sección en la barra superior. */
    private void bindTitle(int index) {
        final TextView title = (TextView) findViewById(R.id.appbar_title);
        if (title == null) {
            return;
        }
        final int safe = Math.max(0, Math.min(PAGE_TITLES.length - 1, index));
        title.setText(getString(PAGE_TITLES[safe]));
        AppShell.setSection(this, PAGE_TITLES[safe], tabOf(safe));
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (pager != null) {
            outState.putInt(STATE_PAGE, pager.getCurrentItem());
        }
    }

    /**
     * Ajustes lanza el selector de archivos del sistema desde la Activity
     * ({@code getActivity().startActivityForResult(...)}); el resultado se le
     * devuelve aquí al fragmento para que lo trate él.
     */
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        final Fragment fragment =
                getSupportFragmentManager().findFragmentByTag(TAG_PREFIX + PAGE_SETTINGS);
        if (fragment instanceof SettingsPage) {
            ((SettingsPage) fragment).handleActivityResult(requestCode, resultCode, data);
        }
    }

    /** Vigilante periódico de la captura: re-arma y repara la VPN sola. */
    private final android.os.Handler keepAliveHandler = new android.os.Handler(
            android.os.Looper.getMainLooper());
    private final Runnable keepAliveTick = new Runnable() {
        @Override
        public void run() {
            com.dsh.albiontracker.data.CaptureKeepAlive.ensure(PagerActivity.this);
            keepAliveHandler.postDelayed(this, 10000L);
        }
    };

    @Override
    protected void onPause() {
        keepAliveHandler.removeCallbacks(keepAliveTick);
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        com.dsh.albiontracker.data.CaptureKeepAlive.ensure(this);
        keepAliveHandler.postDelayed(keepAliveTick, 10000L);
    }

    @Override
    protected void onDestroy() {
        // El emblema de arranque pudo dejar tareas programadas: sin esto
        // seguían tocando root/overlay de una Activity ya destruida.
        startupHandler.removeCallbacksAndMessages(null);
        keepAliveHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}

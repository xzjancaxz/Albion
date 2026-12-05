package com.dsh.albiontracker.ui;

import com.dsh.albiontracker.AppLog;

import android.app.Activity;
import androidx.appcompat.app.AlertDialog;
import androidx.core.view.OnApplyWindowInsetsListener;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.app.Application;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.ui.pager.PagerActivity;

import java.lang.ref.WeakReference;
import java.util.Date;
import java.util.List;

/**
 * Shell de navegación de la app: barra superior con hamburguesa, título y
 * campana, cajón lateral y panel de notificaciones.
 *
 * <p>Cada Activity llama una sola vez a
 * {@link #install(Activity, int, int)} justo después de {@code setContentView}:
 * el shell pinta el título en {@code appbar_title}, cablea la hamburguesa y la
 * campana y deja la pantalla enlazada con {@link Notices} para que el contador
 * y la burbuja se actualicen aunque la sincronización venga de un hilo de fondo.</p>
 *
 * <p>Los dos paneles son <b>overlays</b> que el propio shell añade a
 * {@code android.R.id.content} (un {@link FrameLayout}): fondo oscuro
 * semitransparente + panel deslizante. El fondo cierra al tocarlo y
 * {@link #onBackPressed(Activity)} cierra el panel abierto antes de dejar que la
 * pantalla haga su retroceso normal.</p>
 *
 * <p>El cajón replica el comportamiento que tenía la antigua barra inferior
 * ({@link Nav}): salta a la pantalla elegida con
 * {@code FLAG_ACTIVITY_CLEAR_TOP | FLAG_ACTIVITY_SINGLE_TOP}, fundido de
 * transición y {@code finish()} salvo cuando la pantalla actual es Inicio.</p>
 *
 * <p>{@link #install(Activity, int, int)} sabe registrar también el cambio de
 * sección por <b>deslizamiento horizontal</b> (a la derecha la sección anterior,
 * a la izquierda la siguiente). <b>Hoy no se usa</b>: todas las secciones viven
 * dentro de {@code PagerActivity}, que tiene su propio paginador con gesto y
 * anula este registro con {@code setSwipeListener(null)}. Se conserva porque
 * {@code BaseActivity} sigue ofreciendo el gesto y el día que una sección vuelva
 * a ser una Activity suelta no hay que reescribirlo; el estado real es este y no
 * el que prometía el comentario anterior.</p>
 */
public final class AppShell {

    /** Pantallas que no son sección del cajón (Calculadora y similares). */
    public static final int TAB_NONE = -1;
    public static final int TAB_MAIN = 0;
    public static final int TAB_ORDERS = 1;
    public static final int TAB_WAREHOUSE = 2;
    public static final int TAB_OPERATIONS = 3;
    public static final int TAB_MARKET = 4;
    public static final int TAB_CATALOG = 5;
    public static final int TAB_SETTINGS = 6;
    public static final int TAB_DATA_MAIN = 8;
    public static final int TAB_DATA_ACTIVITY = 9;
    public static final int TAB_DATA_CAPTURE = 10;
    public static final int TAB_DATA_SETTINGS = 11;

    private static final int PANEL_NONE = 0;
    private static final int PANEL_DRAWER = 1;
    private static final int PANEL_NOTICES = 2;

    /** Duración de la entrada/salida de los paneles (ms). */
    private static final long ANIM_MS = 170L;

    /** La burbuja de un aviso nuevo se retira sola al segundo. */
    private static final long BUBBLE_MS = 1000L;

    /** Ancho del panel de notificaciones respecto al contenido. */
    private static final float NOTICES_WIDTH = 0.88f;

    /** Fondo de la sección activa en el cajón (morado translúcido). */
    private static final int ACTIVE_BACKGROUND = 0x1FA855F7;

    /** Ancho de reserva del cajón (dp), igual que en {@code view_drawer}. */
    private static final int DRAWER_DP = 286;

    /**
     * Secciones en el orden de navegación por deslizamiento. Índice y sección
     * coinciden con las constantes {@code TAB_*}.
     */
    private static final int[] SECTION_TABS = {
            TAB_MAIN, TAB_ORDERS, TAB_WAREHOUSE, TAB_OPERATIONS, TAB_MARKET, TAB_CATALOG,
            TAB_SETTINGS, TAB_NONE, TAB_DATA_MAIN, TAB_DATA_ACTIVITY, TAB_DATA_CAPTURE,
            TAB_DATA_SETTINGS
    };

    /** Pantalla de cada sección, en el mismo orden que {@link #SECTION_TABS}. */
    private static final Class<?>[] SECTION_SCREENS = {
            PagerActivity.class, PagerActivity.class, PagerActivity.class,
            PagerActivity.class, PagerActivity.class, PagerActivity.class,
            PagerActivity.class, PagerActivity.class, PagerActivity.class,
            PagerActivity.class, PagerActivity.class, PagerActivity.class
    };

    /** Pantalla viva, para refrescar su campana desde {@link Notices}. */
    private static WeakReference<Activity> activeActivity = new WeakReference<Activity>(null);

    /**
     * Shell de la pantalla viva. Se guarda aparte del tag de {@code content}
     * para poder soltarlo en {@code onActivityDestroyed} aunque el árbol de
     * vistas ya no se pueda consultar.
     */
    private static WeakReference<AppShell> activeShell = new WeakReference<AppShell>(null);

    /** Garantiza que los callbacks de ciclo de vida se registran una sola vez. */
    private static boolean lifecycleHooked;

    /**
     * Al volver a una pantalla ya creada (otra estuvo delante) su contador se
     * repinta: los avisos pueden haber cambiado mientras estaba en segundo plano.
     */
    private static final Application.ActivityLifecycleCallbacks LIFECYCLE =
            new Application.ActivityLifecycleCallbacks() {
                @Override
                public void onActivityResumed(Activity activity) {
                    if (activity == null) {
                        return;
                    }
                    activeActivity = new WeakReference<Activity>(activity);
                    Notices.formatter = new ResourceFormatter(activeActivity);
                    AppShell shell = shellOf(activity);
                    if (shell != null) {
                        shell.refresh();
                    }
                }

                @Override
                public void onActivityCreated(Activity activity, android.os.Bundle state) {
                }

                @Override
                public void onActivityStarted(Activity activity) {
                }

                @Override
                public void onActivityPaused(Activity activity) {
                }

                @Override
                public void onActivityStopped(Activity activity) {
                }

                @Override
                public void onActivitySaveInstanceState(Activity activity, android.os.Bundle state) {
                }

                @Override
                public void onActivityDestroyed(Activity activity) {
                    if (activity == null) {
                        return;
                    }
                    AppShell shell = shellOf(activity);
                    if (shell == null) {
                        AppShell last = activeShell.get();
                        shell = last != null && last.activity == activity ? last : null;
                    }
                    if (shell != null) {
                        // La animación INFINITE de la campana seguiría viva y
                        // retendría la pantalla ya destruida.
                        shell.destroy();
                    }
                }
            };

    /**
     * Callback que instala {@link Notices}: se ejecuta en el hilo que cambie la
     * bandeja, así que primero salta al hilo de la interfaz de la pantalla viva.
     * Un alta refresca además con la burbuja flotante que pide el requisito:
     * pequeña, abajo y visible solo un segundo.
     */
    private static final Notices.Listener NOTICES_LISTENER = new Notices.Listener() {
        @Override
        public void onNoticesChanged() {
            postToShell(null);
        }

        @Override
        public void onNoticeAdded(Notices.Notice notice) {
            postToShell(notice);
        }
    };

    /** Entrada del cajón que salta a una página del pager de Datos. */
    private void bindDataPage(View view, int id, final int page) {
        View item = view.findViewById(id);
        if (item == null) {
            return;
        }
        item.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View clicked) {
                closePanel();
                if (activity instanceof PagerActivity) {
                    ((PagerActivity) activity).showDataPage(page);
                    return;
                }
                android.content.Intent intent = new android.content.Intent(activity,
                        PagerActivity.class);
                intent.putExtra("tab", TAB_DATA_MAIN + page);
                activity.startActivity(intent);
            }
        });
    }

    /** Salta al hilo de la interfaz de la pantalla viva y refresca el shell. */
    private static void postToShell(final Notices.Notice added) {
        final Activity activity = activeActivity.get();
        if (activity == null) {
            return;
        }
        activity.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                AppShell shell = shellOf(activity);
                if (shell == null) {
                    return;
                }
                shell.refresh();
                if (added != null) {
                    shell.showBubble(added);
                }
            }
        });
    }

    private final Activity activity;
    private int currentTab;

    /** Animación de la bolita de progreso (si hay una sincronización en curso). */
    private android.animation.ValueAnimator blink;

    /** Burbuja flotante viva (o {@code null}); se retira sola al segundo. */
    private View bubble;

    private int panelKind = PANEL_NONE;
    private View overlay;
    private View panel;
    /**
     * Listener de layout pendiente del scroll del panel: se quita antes de
     * registrar otro para que cada render no deje una cadena más enganchada.
     */
    private ViewTreeObserver.OnGlobalLayoutListener clampListener;

    private AppShell(Activity activity, int currentTab) {
        this.activity = activity;
        this.currentTab = currentTab;
    }

    // ------------------------------------------------------------------
    // Instalación y retroceso
    // ------------------------------------------------------------------

    /**
     * Instala el shell en la pantalla: título, hamburguesa, campana con contador
     * y callback de avisos. Debe llamarse después de {@code setContentView}.
     *
     * @param activity   pantalla que lo instala
     * @param titleRes   título de la sección, pintado en la barra superior
     * @param currentTab sección activa ({@link #TAB_MAIN}, …, {@link #TAB_NONE})
     */
    public static void install(Activity activity, int titleRes, int currentTab) {
        if (activity == null) {
            return;
        }
        final FrameLayout content = contentOf(activity);
        if (content == null) {
            return;
        }
        final AppShell shell = new AppShell(activity, currentTab);
        content.setTag(shell);
        activeShell = new WeakReference<AppShell>(shell);
        activeActivity = new WeakReference<Activity>(activity);
        // Carga los avisos guardados antes de pintar el contador; es idempotente.
        Notices.init(activity.getApplicationContext());
        Notices.listener = NOTICES_LISTENER;
        Notices.formatter = new ResourceFormatter(activeActivity);
        hookLifecycle(activity);

        TextView title = (TextView) activity.findViewById(R.id.appbar_title);
        if (title != null) {
            // Los títulos de las pantallas traen un espacio inicial heredado de
            // las cabeceras antiguas; en la barra no pinta nada.
            title.setText(activity.getString(titleRes).trim());
        }

        View menu = activity.findViewById(R.id.appbar_menu);
        if (menu != null) {
            menu.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    shell.toggleDrawer();
                }
            });
        }

        View bell = activity.findViewById(R.id.appbar_bell);
        if (bell != null) {
            bell.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    shell.toggleNotices();
                }
            });
        }

        shell.refreshBadge();
        shell.installSwipe();
    }

    /*
     * Cierra el cajón o el panel de notificaciones si hay alguno abierto. Útil
     * antes de mostrar un diálogo propio de la pantalla, para que ningún
     * overlay del shell quede por encima.
     */
    /**
     * Cambia la sección activa del shell sin recrear nada: lo usa el pager al
     * deslizar entre páginas, para que el título y el cajón apunten a la buena.
     */
    public static void setSection(Activity activity, int titleRes, int tab) {
        AppShell shell = shellOf(activity);
        if (shell == null) {
            return;
        }
        shell.currentTab = tab;
        TextView title = (TextView) activity.findViewById(R.id.appbar_title);
        if (title != null && titleRes != 0) {
            title.setText(activity.getString(titleRes).trim());
        }
    }

    public static void closePanels(Activity activity) {
        AppShell shell = shellOf(activity);
        if (shell != null) {
            shell.closePanel();
        }
    }

    // ------------------------------------------------------------------
    // Deslizamiento entre secciones
    // ------------------------------------------------------------------

    /**
     * Registra el deslizamiento horizontal en la pantalla. El gesto lo observa
     * {@link BaseActivity#dispatchTouchEvent} sin consumir eventos: aquí solo se
     * recibe el aviso ya validado (desplazamiento mayor de 120 px y claramente
     * horizontal). La jerarquía de vistas queda intacta, así que el scroll y los
     * toques de las listas no cambian. Las pantallas que no son sección
     * (Calculadora, Nueva orden) no registran nada.
     */
    private void installSwipe() {
        if (!(activity instanceof BaseActivity) || sectionIndex() < 0) {
            return;
        }
        // Ojo: PagerActivity llama a setSwipeListener(null) justo después de
        // install() porque su SwipePager ya mueve las páginas; mientras todas
        // las secciones sean esa Activity, este registro queda anulado.
        ((BaseActivity) activity).setSwipeListener(new BaseActivity.SwipeListener() {
            @Override
            public void onSwipe(boolean toRight) {
                // Derecha → sección anterior; izquierda → siguiente.
                swipeTo(toRight ? -1 : 1);
            }
        });
    }

    /** Salta a la sección contigua; en los extremos no hace nada. */
    private void swipeTo(int delta) {
        int index = sectionIndex();
        if (index < 0) {
            return;
        }
        int target = index + delta;
        if (target < 0 || target >= SECTION_TABS.length) {
            return;
        }
        // El hueco central (TAB_NONE) es un extremo lógico: deslizar hacia él
        // no navega (antes caía en navigate(-1) y saltaba a Inicio).
        if (SECTION_TABS[target] == TAB_NONE) {
            return;
        }
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        // Mismo salto que el cajón: intent + fundido + finish.
        navigate(SECTION_TABS[target], SECTION_SCREENS[target]);
    }

    /** Posición de una sección en el orden del menú, o {@code -1}. */
    private static int indexOf(int tab) {
        for (int i = 0; i < SECTION_TABS.length; i++) {
            if (SECTION_TABS[i] == tab) {
                return i;
            }
        }
        return -1;
    }

    /** Índice de la sección actual, o {@code -1} si la pantalla no es sección. */
    private int sectionIndex() {
        Class<?> screen = activity == null ? null : activity.getClass();
        for (int i = 0; i < SECTION_TABS.length; i++) {
            if (SECTION_TABS[i] == currentTab && SECTION_SCREENS[i].equals(screen)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Cierra el panel abierto, si hay alguno.
     *
     * @return {@code true} si había un panel y se ha cerrado (el retroceso queda
     *         consumido); {@code false} para que la pantalla siga con su
     *         comportamiento normal
     */
    public static boolean onBackPressed(Activity activity) {
        AppShell shell = shellOf(activity);
        return shell != null && shell.closePanel();
    }

    // ------------------------------------------------------------------
    // Cajón lateral
    // ------------------------------------------------------------------

    private void toggleDrawer() {
        boolean wasDrawer = panelKind == PANEL_DRAWER;
        closePanel();
        if (!wasDrawer) {
            openDrawer();
        }
    }

    private void openDrawer() {
        final FrameLayout content = contentOf(activity);
        if (content == null) {
            return;
        }
        View view = LayoutInflater.from(activity)
                .inflate(R.layout.view_drawer, content, false);
        view.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View tapped) {
                closePanel();
            }
        });
        final View body = view.findViewById(R.id.drawer_panel);
        if (body != null) {
            // El panel consume sus toques: solo el fondo oscuro cierra.
            body.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View tapped) {
                    // Intencionadamente vacío.
                }
            });
        }

        bindDrawerItem(view, R.id.drawer_item_home, TAB_MAIN, PagerActivity.class);
        bindDrawerItem(view, R.id.drawer_item_orders, TAB_ORDERS, PagerActivity.class);
        bindDrawerNewOrder(view);
        bindDrawerAction(view, R.id.drawer_item_calc,
                new android.content.Intent(activity, CalculatorActivity.class));
        bindDrawerItem(view, R.id.drawer_item_warehouse, TAB_WAREHOUSE, PagerActivity.class);
        bindDrawerItem(view, R.id.drawer_item_market, TAB_MARKET, PagerActivity.class);
        bindDrawerItem(view, R.id.drawer_item_catalog, TAB_CATALOG, PagerActivity.class);
        bindDrawerItem(view, R.id.drawer_item_settings, TAB_SETTINGS, PagerActivity.class);
        bindDataPage(view, R.id.drawer_data_main, 0);
        bindDataPage(view, R.id.drawer_data_activity, 1);
        // 9.4.0: Trades ya no es una página propia; su historial vive en
        // Operaciones (grupo de Inicio). La fila del cajón se oculta.
        View trades = view.findViewById(R.id.drawer_data_trades);
        if (trades != null) {
            trades.setVisibility(View.GONE);
        }
        bindDataPage(view, R.id.drawer_data_capture, 2);
        bindDataPage(view, R.id.drawer_data_settings, 3);

        // Ayuda: cada entrada abre su pantalla (no son secciones del pager).
        bindDrawerAction(view, R.id.drawer_help_tutorial,
                new android.content.Intent(activity, TutorialActivity.class));
        bindDrawerAction(view, R.id.drawer_help_logs,
                new android.content.Intent(activity, LogViewerActivity.class)
                        .putExtra(LogViewerActivity.EXTRA_KIND, "log"));
        bindDrawerAction(view, R.id.drawer_help_crashes,
                new android.content.Intent(activity, LogViewerActivity.class)
                        .putExtra(LogViewerActivity.EXTRA_KIND, "crash"));
        bindSelfTest(view);

        attach(view, body, PANEL_DRAWER);
        applyDrawerInsets(view, body);
        if (body != null) {
            body.setTranslationX(-widthOf(body));
            body.animate().translationX(0f).setDuration(ANIM_MS).start();
        }
    }

    /**
     * Autopruebas de la base de datos (Ayuda → Autopruebas). Trabajan sobre un
     * fichero aparte, nunca sobre los datos del usuario, y muestran el informe.
     */
    /** Convierte la hamburguesa en «volver» en pantallas que no son secciones. */
    public static void backNavigation(Activity activity) {
        if (activity == null) {
            return;
        }
        TextView menu = (TextView) activity.findViewById(R.id.appbar_menu);
        if (menu == null) {
            return;
        }
        menu.setText(R.string.flip_back);
        menu.setContentDescription(activity.getString(R.string.back));
        menu.setTextSize(22f);
        menu.setTextColor(activity.getColor(R.color.m3_on_surface));
        menu.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                activity.finish();
            }
        });
    }

    /** El cajón ocupa toda la ventana: respeta estado y barra de navegación. */
    private void applyDrawerInsets(View overlay, final View panel) {
        if (panel == null) {
            return;
        }
        ViewGroup.LayoutParams raw = panel.getLayoutParams();
        if (!(raw instanceof ViewGroup.MarginLayoutParams)) {
            return;
        }
        final ViewGroup.MarginLayoutParams base = (ViewGroup.MarginLayoutParams) raw;
        final int baseTop = base.topMargin;
        final int baseBottom = base.bottomMargin;
        ViewCompat.setOnApplyWindowInsetsListener(overlay,
                new OnApplyWindowInsetsListener() {
                    @Override
                    public WindowInsetsCompat onApplyWindowInsets(View view,
                                                                 WindowInsetsCompat insets) {
                        androidx.core.graphics.Insets bars = insets.getInsets(
                                WindowInsetsCompat.Type.systemBars());
                        base.topMargin = baseTop + bars.top;
                        base.bottomMargin = baseBottom + bars.bottom;
                        panel.setLayoutParams(base);
                        return insets;
                    }
                });
        ViewCompat.requestApplyInsets(overlay);
    }

    private void bindSelfTest(View root) {
        final View row = root.findViewById(R.id.drawer_help_selftest);
        TextView item = drawerTitle(root, R.id.drawer_help_selftest);
        if (row == null || item == null) {
            return;
        }
        item.setTextColor(activity.getColor(R.color.m3_on_surface));
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                ProgressBar progressBar = new ProgressBar(activity);
                progressBar.setIndeterminate(true);
                int progressPadding = Math.round(
                        24f * activity.getResources().getDisplayMetrics().density);
                progressBar.setPadding(progressPadding, progressPadding,
                        progressPadding, progressPadding);
                final AlertDialog progress = new MaterialAlertDialogBuilder(activity)
                        .setTitle(R.string.self_test_title)
                        .setMessage(R.string.self_test_running)
                        .setView(progressBar)
                        .setCancelable(false)
                        .create();
                progress.show();
                com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
                    @Override
                    public void run() {
                        final String report = com.dsh.albiontracker.tests.SelfTest.run(activity);
                        activity.runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    progress.dismiss();
                                } catch (RuntimeException error) {
                                    AppLog.failure("AppShell", "AppShell#run", error);
                                    // la actividad ya no está
                                }
                                if (activity.isFinishing() || activity.isDestroyed()) {
                                    return;
                                }
                                try {
                                    new MaterialAlertDialogBuilder(activity)
                                            .setTitle(R.string.self_test_title)
                                            .setMessage(report)
                                            .setPositiveButton(android.R.string.ok, null)
                                            .show();
                                } catch (WindowManager.BadTokenException error) {
                                    // La ventana ya no existía: no hay dónde
                                    // mostrar el informe.
                                    AppLog.failure("AppShell", "AppShell#selfTest", error);
                                } catch (IllegalStateException error) {
                                    // La actividad se destruyó entre la
                                    // comprobación y show().
                                    AppLog.failure("AppShell", "AppShell#selfTest", error);
                                }
                            }
                        });
                    }
                });
            }
        });
    }

    /** Cablea «Nueva orden»: abre la hoja sobre la pantalla actual. */
    private void bindDrawerNewOrder(View root) {
        final View row = root.findViewById(R.id.drawer_item_new_order);
        TextView item = drawerTitle(root, R.id.drawer_item_new_order);
        if (row == null || item == null) {
            return;
        }
        item.setTextColor(activity.getColor(R.color.m3_on_surface));
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                closePanel();
                final int tab = currentTab;
                Runnable refresh = null;
                if (activity instanceof PagerActivity) {
                    refresh = new Runnable() {
                        @Override
                        public void run() {
                            ((PagerActivity) activity).showSection(tab);
                        }
                    };
                }
                NewOrderSheet.show(activity,
                        activity.findViewById(android.R.id.content), refresh);
            }
        });
    }

    /** Cablea una fila del cajón que abre otra pantalla (Ayuda). */
    private void bindDrawerAction(View root, int viewId, final android.content.Intent intent) {
        final View row = root.findViewById(viewId);
        TextView item = drawerTitle(root, viewId);
        if (row == null || item == null) {
            return;
        }
        item.setTextColor(activity.getColor(R.color.m3_on_surface));
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                // El cajón se cierra antes de abrir la otra pantalla: si no,
                // al volver seguía desplegado encima del contenido.
                closePanel();
                try {
                    activity.startActivity(intent);
                } catch (RuntimeException error) {
                    com.dsh.albiontracker.AppLog.log("Navegación",
                            "no se pudo abrir " + intent.getComponent());
                }
            }
        });
    }

    /* Cablea una fila del cajón y la resalta si es la sección activa. */
    /**
     * Título de una fila del cajón: la fila nueva es un contenedor con título +
     * descripción; el formato viejo era un TextView suelto. Devuelve el primero.
     */
    private TextView drawerTitle(View root, int viewId) {
        if (root == null || viewId == 0) {
            return null;
        }
        View item = root.findViewById(viewId);
        if (item instanceof TextView) {
            return (TextView) item;
        }
        if (item instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) item;
            if (group.getChildCount() > 0 && group.getChildAt(0) instanceof TextView) {
                return (TextView) group.getChildAt(0);
            }
        }
        return null;
    }

    private void bindDrawerItem(View root, int viewId, final int tab,
                                final Class<?> target) {
        final View row = root.findViewById(viewId);
        TextView item = drawerTitle(root, viewId);
        if (row == null || item == null) {
            return;
        }
        boolean active = tab == currentTab;
        item.setTextColor(activity.getColor(active
                ? R.color.m3_on_secondary_container : R.color.m3_on_surface));
        item.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
        row.setBackgroundResource(active
                ? R.drawable.bg_drawer_row_selected : R.drawable.bg_drawer_row);
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                navigate(tab, target);
            }
        });
    }

    /** Mismo salto que hacía la barra inferior: intent + fundido + finish. */
    private void navigate(int tab, Class<?> target) {
        closePanel();
        // Dentro del pager el salto es de página, no de Activity.
        if (activity instanceof com.dsh.albiontracker.ui.pager.PagerActivity) {
            ((com.dsh.albiontracker.ui.pager.PagerActivity) activity).showSection(tab);
            return;
        }
        if (target == null || tab == currentTab) {
            return;
        }
        // Sentido del salto: hacia delante desliza a la izquierda, hacia atrás
        // entra desde la izquierda. Así las pantallas se sienten continuas.
        int from = indexOf(currentTab);
        int to = indexOf(tab);
        boolean forward = from < 0 || to < 0 || to > from;
        int enter = forward ? R.anim.slide_in_right : R.anim.slide_in_left;
        int exit = forward ? R.anim.slide_out_left : R.anim.slide_out_right;

        Intent intent = new Intent(activity, PagerActivity.class);
        intent.putExtra("tab", tab);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        activity.startActivity(intent,
                android.app.ActivityOptions.makeCustomAnimation(activity, enter, exit)
                        .toBundle());
    }

    /** Animación de parpadeo de la bolita de progreso. */
    private void startBlink(final View badge) {
        stopBlink(badge);
        // Una pantalla que ya se está cerrando no debe arrancar una animación
        // infinita: nadie la cancelaría y se quedaría girando para siempre.
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        final android.animation.ValueAnimator animator =
                android.animation.ValueAnimator.ofFloat(1f, 0.25f);
        animator.setDuration(700L);
        animator.setRepeatMode(android.animation.ValueAnimator.REVERSE);
        animator.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        animator.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(android.animation.ValueAnimator animation) {
                badge.setAlpha((Float) animation.getAnimatedValue());
            }
        });
        animator.start();
        blink = animator;
    }

    private void stopBlink(View badge) {
        if (blink != null) {
            blink.cancel();
            blink = null;
        }
        badge.setAlpha(1f);
    }

    /**
     * Suelta lo que ata esta pantalla al proceso al destruirse: la animación
     * INFINITE de la campana seguía viva (y retenía la Activity y su badge)
     * porque nadie la cancelaba.
     */
    private void destroy() {
        if (blink != null) {
            blink.cancel();
            blink = null;
        }
        overlay = null;
        panel = null;
        panelKind = PANEL_NONE;
        bubble = null;
    }

    // ------------------------------------------------------------------
    // Panel de notificaciones
    // ------------------------------------------------------------------

    private void toggleNotices() {
        boolean wasNotices = panelKind == PANEL_NOTICES;
        closePanel();
        if (!wasNotices) {
            openNotices();
        }
    }

    private void openNotices() {
        FrameLayout content = contentOf(activity);
        if (content == null) {
            return;
        }
        View view = LayoutInflater.from(activity)
                .inflate(R.layout.view_notices, content, false);
        view.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View tapped) {
                closePanel();
            }
        });
        View body = view.findViewById(R.id.notices_panel);
        if (body != null) {
            body.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View tapped) {
                    // Intencionadamente vacío.
                }
            });
            // ~88 % del ancho de la pantalla, anclado arriba a la derecha.
            int width = Math.round(content.getWidth() * NOTICES_WIDTH);
            if (width <= 0) {
                width = Math.round(activity.getResources().getDisplayMetrics().widthPixels
                        * NOTICES_WIDTH);
            }
            ViewGroup.LayoutParams params = body.getLayoutParams();
            params.width = width;
            body.setLayoutParams(params);
        }

        View clearAll = view.findViewById(R.id.notices_clear_all);
        if (clearAll != null) {
            clearAll.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View tapped) {
                    confirmClearAll();
                }
            });
        }

        attach(view, body, PANEL_NOTICES);
        applyDrawerInsets(view, body);
        renderNotices();
        // Abrir el panel ya no borra nada: los avisos solo se quitan a mano.
        refreshBadge();

        if (body != null) {
            body.setTranslationY(-dp(120));
            body.animate().translationY(0f).setDuration(ANIM_MS).start();
        }
        clampNoticesHeight();
    }

    /** "Borrar todo" pide confirmación antes de vaciar la bandeja guardada. */
    private void confirmClearAll() {
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.shell_notices_clear_title)
                .setMessage(R.string.shell_notices_clear_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.shell_notices_clear_confirm,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                Notices.clearAll();
                            }
                        })
                .show();
    }

    // ------------------------------------------------------------------
    // Burbuja flotante
    // ------------------------------------------------------------------

    /**
     * Burbuja pequeña y no invasiva que anuncia un aviso recién añadido: un
     * {@link TextView} dentro de un {@link FrameLayout} anclado abajo, sobre
     * {@code android.R.id.content}. Ni el contenedor ni el texto son pulsables
     * ni focusables, así que los toques del contenido de debajo siguen
     * llegando; solo la X opcional se puede tocar. Desaparece sola al segundo.
     */
    private void showBubble(Notices.Notice notice) {
        if (notice == null || activity == null || activity.isFinishing()
                || activity.isDestroyed()) {
            return;
        }
        final FrameLayout content = contentOf(activity);
        if (content == null) {
            return;
        }
        dismissBubble();

        final FrameLayout root = new FrameLayout(activity);
        root.setClickable(false);
        root.setFocusable(false);
        FrameLayout.LayoutParams rootParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        rootParams.gravity = Gravity.BOTTOM;
        rootParams.bottomMargin = dp(28);
        root.setLayoutParams(rootParams);

        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card);
        card.setPadding(dp(12), dp(8), dp(6), dp(8));
        card.setClickable(false);
        card.setFocusable(false);
        FrameLayout.LayoutParams cardParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        cardParams.gravity = Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM;
        card.setLayoutParams(cardParams);

        TextView text = new TextView(activity);
        text.setText(shortText(notice.title));
        text.setTextSize(12f);
        text.setTextColor(activity.getColor(
                notice.error ? R.color.danger : R.color.white));
        text.setMaxLines(1);
        text.setEllipsize(TextUtils.TruncateAt.END);
        text.setMaxWidth(Math.round(activity.getResources()
                .getDisplayMetrics().widthPixels * 0.7f));
        text.setClickable(false);
        text.setFocusable(false);
        card.addView(text);

        TextView close = new TextView(activity);
        close.setText("×");
        close.setTextSize(14f);
        close.setTextColor(activity.getColor(R.color.m3_on_surface_variant));
        close.setGravity(Gravity.CENTER);
        close.setPadding(dp(10), 0, dp(4), 0);
        close.setContentDescription(activity.getString(R.string.shell_notice_bubble_close));
        // 48dp de zona pulsable: la × sigue midiendo lo mismo.
        close.setMinWidth(dp(48));
        close.setMinHeight(dp(48));
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                dismissBubble();
            }
        });
        card.addView(close);

        root.addView(card);
        root.setAlpha(0f);
        content.addView(root);
        bubble = root;
        root.animate().alpha(1f).setDuration(120L).start();
        root.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (bubble == root) {
                    dismissBubble();
                }
            }
        }, BUBBLE_MS);
    }

    /** Quita la burbuja actual, si sigue viva. */
    private void dismissBubble() {
        final View view = bubble;
        bubble = null;
        if (view == null) {
            return;
        }
        ViewParent parent = view.getParent();
        if (parent instanceof ViewGroup) {
            ((ViewGroup) parent).removeView(view);
        }
    }

    /** Recorta el texto de la burbuja: una línea corta, no un panel. */
    private static String shortText(String text) {
        if (text == null) {
            return "";
        }
        String value = text.trim();
        return value.length() > 60 ? value.substring(0, 59) + "…" : value;
    }

    /** Cierra el panel abierto (con su animación de salida). */
    private boolean closePanel() {
        if (panelKind == PANEL_NONE || overlay == null) {
            return false;
        }
        final View closing = overlay;
        final View body = panel;
        final int kind = panelKind;
        overlay = null;
        panel = null;
        panelKind = PANEL_NONE;

        closing.animate().alpha(0f).setDuration(ANIM_MS).start();
        if (body != null) {
            if (kind == PANEL_DRAWER) {
                body.animate().translationX(-widthOf(body)).setDuration(ANIM_MS).start();
            } else {
                body.animate().translationY(-dp(120)).setDuration(ANIM_MS).start();
            }
        }
        closing.postDelayed(new Runnable() {
            @Override
            public void run() {
                ViewGroup parent = (ViewGroup) closing.getParent();
                if (parent != null) {
                    parent.removeView(closing);
                }
            }
        }, ANIM_MS + 80L);
        return true;
    }

    /** Añade el overlay a {@code android.R.id.content} y arranca su entrada. */
    private void attach(View view, View body, int kind) {
        FrameLayout content = contentOf(activity);
        if (content == null) {
            return;
        }
        view.setAlpha(0f);
        content.addView(view);
        overlay = view;
        panel = body;
        panelKind = kind;
        view.animate().alpha(1f).setDuration(ANIM_MS).start();
    }

    // ------------------------------------------------------------------
    // Pintado de la bandeja
    // ------------------------------------------------------------------

    /** Repinta la campana y, si el panel está abierto, su lista. */
    private void refresh() {
        refreshBadge();
        if (panelKind == PANEL_NOTICES) {
            renderNotices();
        }
    }

    /**
     * Campana con <b>contador numérico</b>: cantidad de avisos guardados y, si
     * pasa de nueve, "9+" (como pide el diseño). Ya no es un punto rojo: los
     * avisos persisten hasta que se borran a mano.
     */
    private void refreshBadge() {
        TextView badge = (TextView) activity.findViewById(R.id.appbar_badge);
        if (badge == null) {
            return;
        }
        if (Notices.hasProgress()) {
            // En curso: bolita parpadeante en vez del número.
            stopBlink(badge);
            badge.setText("●");
            badge.setTextSize(10f);
            badge.setContentDescription(activity.getString(R.string.shell_sync_progress_title));
            badge.setVisibility(View.VISIBLE);
            startBlink(badge);
            return;
        }
        stopBlink(badge);
        badge.setTextSize(10f);
        int count = Notices.count();
        if (count <= 0) {
            badge.setVisibility(View.GONE);
            return;
        }
        badge.setText(count > 9 ? "9+" : String.valueOf(count));
        badge.setContentDescription(activity.getString(R.string.shell_badge_count, count));
        badge.setVisibility(View.VISIBLE);
    }

    /** Vuelca {@link Notices#list()} en el panel: viñetas, detalle y progreso. */
    private void renderNotices() {
        if (panelKind != PANEL_NOTICES || overlay == null) {
            return;
        }
        View listView = overlay.findViewById(R.id.notices_list);
        View emptyView = overlay.findViewById(R.id.notices_empty);
        if (!(listView instanceof LinearLayout) || !(emptyView instanceof TextView)) {
            return;
        }
        LinearLayout list = (LinearLayout) listView;
        TextView empty = (TextView) emptyView;
        list.removeAllViews();
        List<Notices.Notice> notices = Notices.list();
        empty.setVisibility(notices.isEmpty() ? View.VISIBLE : View.GONE);
        for (int i = 0; i < notices.size(); i++) {
            Notices.Notice notice = notices.get(i);
            if (notice != null) {
                list.addView(noticeRow(notice));
            }
        }
        clampNoticesHeight();
    }

    /**
     * Fila de un aviso: título, detalle/hora, barra de progreso si es la
     * entrada viva y una <b>X</b> para borrar los avisos guardados.
     */
    private View noticeRow(Notices.Notice notice) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);
        int pad = dp(6);
        row.setPadding(0, pad, 0, pad);

        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        row.addView(body, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        boolean english = LocaleHelper.LANG_EN.equals(LocaleHelper.current(activity));
        TextView title = new TextView(activity);
        String titleText = notice.progress ? notice.title
                : NoticeI18n.title(notice.title, english);
        title.setText("•  " + titleText);
        title.setTextSize(13f);
        title.setTextColor(activity.getColor(
                notice.error ? R.color.danger : R.color.white));
        title.setTypeface(null, Typeface.BOLD);
        body.addView(title);

        // El detalle de los avisos persistentes lleva la hora guardada.
        String detailText = notice.progress ? notice.detail
                : NoticeI18n.detail(notice.detail, english);
        if (!notice.progress && notice.time > 0L) {
            String clock = timeText(notice.time);
            detailText = detailText.length() == 0 ? clock : detailText + " · " + clock;
        }
        if (detailText.length() > 0) {
            TextView detail = new TextView(activity);
            detail.setText(detailText);
            detail.setTextSize(12f);
            detail.setTextColor(activity.getColor(
                    notice.error ? R.color.danger : R.color.text_secondary));
            detail.setPadding(dp(10), dp(1), 0, 0);
            body.addView(detail);
        }

        if (notice.progress) {
            ProgressBar bar = new ProgressBar(activity, null,
                    android.R.attr.progressBarStyleHorizontal);
            bar.setIndeterminate(false);
            bar.setMax(notice.total > 0 ? notice.total : 100);
            bar.setProgress(notice.total > 0 ? notice.done : 0);
            bar.setProgressTintList(ColorStateList.valueOf(
                    activity.getColor(R.color.purple)));
            bar.setBackgroundTintList(ColorStateList.valueOf(
                    activity.getColor(R.color.purple_dim)));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(3));
            params.topMargin = dp(6);
            bar.setLayoutParams(params);
            body.addView(bar);
        } else {
            // Borrado individual: la X de cada fila del panel.
            TextView remove = new TextView(activity);
            remove.setText("×");
            remove.setTextSize(16f);
            remove.setTextColor(activity.getColor(R.color.m3_on_surface_variant));
            remove.setGravity(Gravity.CENTER);
            remove.setClickable(true);
            remove.setFocusable(true);
            remove.setContentDescription(activity.getString(R.string.shell_notice_remove));
            // 48dp de zona pulsable para la X de cada fila del panel.
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(48), dp(48));
            params.leftMargin = dp(4);
            remove.setLayoutParams(params);
            remove.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    Notices.remove(notice.id);
                }
            });
            row.addView(remove);
        }
        return row;
    }

    /** Hora local del aviso ("14:05") según el idioma del sistema. */
    private String timeText(long millis) {
        return DateFormat.getTimeFormat(activity).format(new Date(millis));
    }

    /** Limita la altura del scroll del panel al 62 % del contenido. */
    private void clampNoticesHeight() {
        if (panelKind != PANEL_NOTICES || overlay == null) {
            return;
        }
        View scrollView = overlay.findViewById(R.id.notices_scroll);
        if (!(scrollView instanceof ScrollView)) {
            return;
        }
        final ScrollView scroll = (ScrollView) scrollView;
        ViewTreeObserver observer = scroll.getViewTreeObserver();
        // Cada render añadía otro oyente al mismo scroll (y el viejo seguía
        // vivo hasta el siguiente layout): se quita el anterior antes de poner
        // el nuevo, así solo hay uno pendiente.
        if (clampListener != null) {
            if (observer.isAlive()) {
                observer.removeOnGlobalLayoutListener(clampListener);
            }
            clampListener = null;
        }
        final ViewTreeObserver.OnGlobalLayoutListener listener =
                new ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override
                    public void onGlobalLayout() {
                        ViewTreeObserver own = scroll.getViewTreeObserver();
                        if (own.isAlive()) {
                            own.removeOnGlobalLayoutListener(this);
                        }
                        if (clampListener == this) {
                            clampListener = null;
                        }
                        View child = scroll.getChildAt(0);
                        FrameLayout content = contentOf(activity);
                        if (child == null || content == null) {
                            return;
                        }
                        int max = Math.round(content.getHeight() * 0.62f);
                        int needed = child.getHeight();
                        if (max <= 0 || needed <= max) {
                            return;
                        }
                        ViewGroup.LayoutParams params = scroll.getLayoutParams();
                        params.height = max;
                        scroll.setLayoutParams(params);
                    }
                };
        clampListener = listener;
        observer.addOnGlobalLayoutListener(listener);
    }

    // ------------------------------------------------------------------
    // Utilidades
    // ------------------------------------------------------------------

    private static FrameLayout contentOf(Activity activity) {
        View view = activity == null ? null : activity.findViewById(android.R.id.content);
        return view instanceof FrameLayout ? (FrameLayout) view : null;
    }

    /** Registra una sola vez el refresco al reanudar cualquier pantalla. */
    private static void hookLifecycle(Activity activity) {
        if (lifecycleHooked || activity == null) {
            return;
        }
        Application app = activity.getApplication();
        if (app == null) {
            return;
        }
        app.registerActivityLifecycleCallbacks(LIFECYCLE);
        lifecycleHooked = true;
    }

    private static AppShell shellOf(Activity activity) {
        FrameLayout content = contentOf(activity);
        if (content == null) {
            return null;
        }
        Object tag = content.getTag();
        return tag instanceof AppShell ? (AppShell) tag : null;
    }

    private int widthOf(View body) {
        if (body != null) {
            ViewGroup.LayoutParams params = body.getLayoutParams();
            if (params != null && params.width > 0) {
                return params.width;
            }
        }
        return dp(DRAWER_DP);
    }

    private int dp(int value) {
        return Math.round(activity.getResources().getDisplayMetrics().density * (float) value);
    }

    /**
     * Traducción del progreso con los recursos de la pantalla viva (respeta el
     * idioma elegido en Ajustes). Si la pantalla ya no existe devuelve
     * {@code null} y {@link Notices} usa su texto de reserva.
     */
    private static final class ResourceFormatter implements Notices.Formatter {

        private final WeakReference<Activity> host;

        ResourceFormatter(WeakReference<Activity> host) {
            this.host = host;
        }

        @Override
        public String progress(int done, int total, long etaMs) {
            Activity activity = host.get();
            if (activity == null) {
                return null;
            }
            Resources res = activity.getResources();
            if (total <= 0) {
                return res.getString(R.string.shell_sync_preparing);
            }
            if (etaMs <= 0L) {
                return res.getString(R.string.shell_sync_progress, done, total);
            }
            return res.getString(R.string.shell_sync_progress_eta, done, total,
                    etaText(res, etaMs));
        }

        /** "45 s", "1 min 20 s", "2 min" o "1 h 5 min". */
        private static String etaText(Resources res, long ms) {
            long seconds = (ms + 999L) / 1000L;
            if (seconds < 1L) {
                seconds = 1L;
            }
            if (seconds < 60L) {
                return res.getString(R.string.shell_eta_sec, seconds);
            }
            long minutes = seconds / 60L;
            long rest = seconds % 60L;
            if (minutes < 60L) {
                return rest == 0L
                        ? res.getString(R.string.shell_eta_min, minutes)
                        : res.getString(R.string.shell_eta_min_sec, minutes, rest);
            }
            long hours = minutes / 60L;
            long mins = minutes % 60L;
            return res.getString(R.string.shell_eta_hour, hours, mins);
        }
    }
}

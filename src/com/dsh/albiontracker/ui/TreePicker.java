package com.dsh.albiontracker.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.DialogInterface;
import android.util.DisplayMetrics;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import android.widget.TextView;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.data.Item;
import com.dsh.albiontracker.data.Repository;
import com.dsh.albiontracker.data.ShopOrder;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Selector jerárquico de categoría, subcategoría y tipo dentro de un
 * {@link Dialog} (no abre ninguna pantalla nueva).
 *
 * <p>La cabecera muestra la ruta actual ("Categorías", "Categorías › Armas",
 * "Categorías › Armas › Hacha") y el botón "‹" sube un nivel; en la raíz
 * cierra el diálogo. Los niveles son: "Todo el catálogo" y las categorías de
 * {@link Repository#catalogTree()}; "Toda la categoría" y sus subcategorías;
 * "Todos los tipos" y los tipos agrupados por {@link Item#lineId()} y
 * nombrados con {@link Item#lineName()}.</p>
 *
 * <p>Al elegir una opción "todo" o un tipo se entrega la selección con
 * {@link OnPick} ({@code null} significa "todo" en ese nivel) y el diálogo se
 * cierra. Las filas usan {@code row_tree_option}: nombre, contador y "›" solo
 * cuando la opción tiene hijos.</p>
 *
 * <p>Las lecturas ({@link Repository#catalogTree()} y
 * {@link Repository#itemsIn(String, String, int)}) van en hilos de fondo, cada
 * respuesta se aplica solo si sigue siendo la última petición y cualquier
 * error de datos se reduce a {@code err_storage}. El repositorio es el de la
 * pantalla que abre el diálogo y no se cierra aquí.</p>
 */
public final class TreePicker {

    /** Entrega la selección; {@code category}, {@code subcategory} y
     *  {@code line} son {@code null} cuando la opción elegida es "todo" en ese
     *  nivel. {@code lineName} es el nombre visible del tipo. */
    public interface OnPick {
        void pick(String category, String subcategory, String line, String lineName);
    }

    private static final int LEVEL_CATEGORY = 1;
    private static final int LEVEL_SUBCATEGORY = 2;
    private static final int LEVEL_LINE = 3;

    /** Opción "todo" del nivel actual. */
    private static final int KIND_ALL = 0;
    /** Categoría: baja al nivel 2. */
    private static final int KIND_CATEGORY = 1;
    /** Subcategoría: baja al nivel 3. */
    private static final int KIND_SUBCATEGORY = 2;
    /** Tipo: entrega la selección y cierra. */
    private static final int KIND_LINE = 3;

    /** Diálogo activo: uno nuevo cierra el anterior. */
    private static WeakReference<TreePicker> activeRef =
            new WeakReference<TreePicker>(null);

    private final Activity activity;
    private final Repository repository;
    private final OnPick callback;

    private android.widget.FrameLayout overlay;

    /** Campo que abrió el árbol (para el interruptor). */
    private View anchorView;

    /** Ventana en uso: la consulta del árbol puede llegar antes de mostrarla. */
    private boolean visible;
    private View content;
    private TextView titleView;
    private TextView statusView;
    private RecyclerView listView;
    private OptionAdapter adapter;

    /** Opciones del nivel actual. */
    private final ArrayList<Option> options = new ArrayList<Option>();

    /** Categorías del árbol con sus subcategorías y contadores. */
    private final ArrayList<Group> groups = new ArrayList<Group>();

    /** Tipos de la subcategoría activa (solo en el nivel 3). */
    private final ArrayList<Line> lines = new ArrayList<Line>();

    /** Total de objetos del catálogo. */
    private int totalCount;

    /** Total de objetos de la subcategoría activa. */
    private int lineTotal;

    private int level = LEVEL_CATEGORY;

    private String category;
    private String subcategory;
    private String lineKey;

    /** Selección recibida al abrir: fija el nivel inicial. */
    private String startCategory;
    private String startSubcategory;

    /** Hay una lectura en curso: la lista deja paso a "Cargando…". */
    private boolean loading;

    /**
     * La lectura ya tarda lo suficiente como para enseñar "Cargando…". Antes se
     * pintaba al instante y al bajar de nivel la lista parpadeaba: aparecía el
     * aviso una décima de segundo y volvía la lista.
     */
    private boolean slowLoading;

    /** Descarta respuestas antiguas del árbol y de los tipos. */
    private int treeToken;
    private int lineToken;

    /**
     * Colocación del panel respecto al ancla, para recalcular el alto cuando
     * llegan los datos. Al abrir se mide con la lista vacía (carga en curso):
     * sin este recálculo el panel se quedaba con el alto de la sola cabecera y
     * las opciones no se veían nunca.
     */
    private boolean dropUp;
    private int anchorY;
    private int anchorHeight;
    private int menuGap;

    private TreePicker(Activity activity, Repository repository, OnPick callback) {
        this.activity = activity;
        this.repository = repository;
        this.callback = callback;
    }

    /**
     * Abre el diálogo con la selección actual.
     *
     * @param activity pantalla que lo abre (dueña del diálogo)
     * @param repo     repositorio de esa pantalla; no se cierra aquí
     * @param category categoría activa; {@code null} = todo el catálogo
     * @param subcategory subcategoría activa; {@code null} = toda la categoría
     * @param line     tipo activo; {@code null} = todos los tipos
     * @param lineName nombre visible del tipo activo
     * @param callback recibe la selección elegida
     */
    public static void show(Activity activity, View anchor, Repository repo, String category,
                            String subcategory, String line, String lineName,
                            OnPick callback) {
        // El campo queda marcado como selector: así, si hay otra lista abierta,
        // el toque sobre este lo reconoce y lo abre en el mismo gesto.
        if (anchor != null) {
            anchor.setTag(R.id.inline_menu_anchor, Boolean.TRUE);
        }
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        if (repo == null) {
            Ui.toast(activity, R.string.err_storage);
            return;
        }
        if (anchor == null) {
            return;
        }
        TreePicker previous = activeRef.get();
        if (previous != null) {
            previous.close();
        }

        final TreePicker picker = new TreePicker(activity, repo, callback);
        picker.startCategory = normalize(category);
        picker.startSubcategory = subcategory;
        // Antes de crear: la lectura del árbol arranca dentro de create() y su
        // respuesta no debe descartarse por llegar antes de mostrar la ventana.
        picker.visible = true;
        picker.create();
        if (picker.content == null) {
            return;
        }

        // Igual que el resto de selectores: la lista vive DENTRO de la ventana
        // de la app, superpuesta al contenido. Así el toque de fuera no se
        // pierde y se puede pasar de un selector a otro con un solo toque.
        final android.view.ViewGroup root = Dropdown.rootFor(anchor);
        if (root == null) {
            return;
        }

        final android.widget.FrameLayout overlay = new android.widget.FrameLayout(activity);
        overlay.setLayoutParams(new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
        overlay.setOnTouchListener(new android.view.View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, android.view.MotionEvent event) {
                if (event == null
                        || event.getActionMasked() != android.view.MotionEvent.ACTION_DOWN) {
                    return false;
                }
                // Toque dentro del propio panel (título, huecos entre filas,
                // borde): es del árbol, no del fondo. Se consume sin cerrar, o
                // el selector se cerraba al tocar cualquier zona no clicable.
                android.view.View panel = picker.content;
                if (panel != null) {
                    int[] corner = new int[2];
                    panel.getLocationOnScreen(corner);
                    float rawX = event.getRawX();
                    float rawY = event.getRawY();
                    if (rawX >= corner[0] && rawX <= corner[0] + panel.getWidth()
                            && rawY >= corner[1] && rawY <= corner[1] + panel.getHeight()) {
                        return true;
                    }
                }
                int[] origin = new int[2];
                root.getLocationOnScreen(origin);
                View hit = Dropdown.anchorAt(root,
                        event.getRawX() - origin[0], event.getRawY() - origin[1]);
                boolean other = hit != null && hit != picker.anchorView;
                picker.close();
                // Mismo campo: se cierra y NO se reabre. Otro campo: pasa.
                return !other;
            }
        });
        int width = Math.min(anchor.getWidth(), dp(activity, 460));
        if (width <= 0) {
            // El ancla aún no está medida: sin ancho, el panel quedaba en 0 px
            // pero su overlay seguía interceptando toques. Se usa el ancho de
            // pantalla como referencia.
            width = Math.min(activity.getResources().getDisplayMetrics().widthPixels,
                    dp(activity, 460));
        }
        if (width <= 0) {
            // Sin medida válida no se muestra nada (ni overlay invisible).
            picker.close();
            return;
        }
        picker.content.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(dp(activity, 380),
                        View.MeasureSpec.AT_MOST));
        int height = Math.min(picker.content.getMeasuredHeight(), dp(activity, 380));
        if (picker.content.getMeasuredWidth() <= 0 || height <= 0) {
            picker.close();
            return;
        }

        int[] anchorPos = new int[2];
        anchor.getLocationInWindow(anchorPos);
        int[] rootPos = new int[2];
        root.getLocationInWindow(rootPos);
        int x = anchorPos[0] - rootPos[0];
        int y = anchorPos[1] - rootPos[1];
        int gap = dp(activity, 4);
        boolean dropUp = y + anchor.getHeight() + height + gap > root.getHeight();

        android.widget.FrameLayout.LayoutParams lp =
                new android.widget.FrameLayout.LayoutParams(width, height);
        lp.leftMargin = x;
        lp.topMargin = dropUp ? Math.max(gap, y - height - gap)
                : y + anchor.getHeight() + gap;
        // Se guarda la colocación: cuando lleguen las opciones hay que
        // recalcular el alto del panel (ver remeasure()).
        picker.dropUp = dropUp;
        picker.anchorY = y;
        picker.anchorHeight = anchor.getHeight();
        picker.menuGap = gap;
        overlay.addView(picker.content, lp);

        // Ninguna capa anterior sobrevive: antes se apilaban dos árboles y el
        // viejo se quedaba pegado sin poder cerrarse.
        Dropdown.clearOverlays(root);
        overlay.setTag(R.id.inline_menu_tag, Boolean.TRUE);
        picker.overlay = overlay;
        picker.anchorView = anchor;
        // Se registra el selector vivo: sin esto la guarda "uno nuevo cierra el
        // anterior" de más arriba nunca encontraba nada que cerrar y dos árboles
        // abiertos en ventanas distintas se quedaban los dos.
        activeRef = new WeakReference<TreePicker>(picker);
        Dropdown.markAnchor(anchor);
        root.addView(overlay);
        // Mismo lenguaje visual que los demás selectores: el campo se resalta
        // y su flecha ▾ pasa a ▴ mientras el árbol está abierto.
        Dropdown.highlight(anchor);
        picker.loadTree();
    }

    private static int dp(Activity activity, int value) {
        return (int) (value * activity.getResources().getDisplayMetrics().density);
    }

    /** Suelta las referencias cuando la ventana se cierra sola. */
    private void forget() {
        visible = false;
        treeToken++;
        lineToken++;
        if (activeRef.get() == this) {
            activeRef = new WeakReference<TreePicker>(null);
        }
    }

    // ------------------------------------------------------------------
    // Construcción del diálogo
    // ------------------------------------------------------------------

    private void create() {
        content = LayoutInflater.from(activity).inflate(R.layout.dialog_tree_picker, null);
        // El layout venía de un diálogo, que pone el fondo de la ventana: dentro
        // de un PopupWindow hay que ponerlo aquí o se ve el contenido a través.
        content.setBackgroundResource(R.drawable.bg_dialog);

        titleView = (TextView) content.findViewById(R.id.picker_title);
        statusView = (TextView) content.findViewById(R.id.picker_status);
        listView = (RecyclerView) content.findViewById(R.id.picker_list);
        listView.setLayoutManager(new LinearLayoutManager(activity));
        // 1dp de aire entre filas: el layout ya no trae las propiedades de
        // ListView (divider/dividerHeight), que RecyclerView ignora.
        listView.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override
            public void getItemOffsets(android.graphics.Rect outRect, View view,
                                       RecyclerView parent, RecyclerView.State state) {
                int position = parent.getChildAdapterPosition(view);
                if (position != RecyclerView.NO_POSITION
                        && position < state.getItemCount() - 1) {
                    outRect.bottom = dp(activity, 1);
                }
            }
        });

        adapter = new OptionAdapter();
        listView.setAdapter(adapter);

        content.findViewById(R.id.picker_up).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                goUp();
            }
        });

        loading = true;
        render();
    }

    /** Cierra el selector sin entregar nada. */
    private void close() {
        android.widget.FrameLayout current = overlay;
        overlay = null;
        visible = false;
        treeToken++;
        lineToken++;
        if (activeRef.get() == this) {
            activeRef = new WeakReference<TreePicker>(null);
        }
        Dropdown.restoreHighlight();
        if (current == null) {
            return;
        }
        android.view.ViewParent parent = current.getParent();
        if (parent instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) parent).removeView(current);
        }
    }

    // ------------------------------------------------------------------
    // Árbol de categorías
    // ------------------------------------------------------------------

    /**
     * Lee {@link Repository#catalogTree()} en un hilo de fondo y agrupa las
     * filas por categoría respetando el orden recibido.
     */
    private void loadTree() {
        final int token = ++treeToken;
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                final ArrayList<Group> built = new ArrayList<Group>();
                int total = 0;
                try {
                    List<String[]> tree = repository.catalogTree();
                    if (tree != null) {
                        for (int i = 0; i < tree.size(); i++) {
                            String[] row = tree.get(i);
                            if (row == null || row.length < 2) {
                                continue;
                            }
                            String name = safe(row[0]);
                            if (name.length() == 0) {
                                continue;
                            }
                            String sub = safe(row[1]);
                            int count = row.length > 2 ? parseInt(row[2], 0) : 0;
                            Group group = findGroup(built, name);
                            if (group == null) {
                                group = new Group(name);
                                built.add(group);
                            }
                            group.count += count;
                            if (findSub(group, sub) == null) {
                                group.subs.add(new Sub(sub, count));
                            }
                            total += count;
                        }
                    }
                } catch (RuntimeException error) {
                    postTreeError(token);
                    return;
                }
                final int objects = total;
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (token != treeToken || !canApply()) {
                            return;
                        }
                        applyTree(built, objects);
                    }
                });
            }
        });
    }

    /** Instala el árbol y arranca en el nivel que marque la selección previa. */
    private void applyTree(ArrayList<Group> built, int objects) {
        groups.clear();
        if (built != null) {
            groups.addAll(built);
        }
        totalCount = objects;
        loading = false;
        resolveSelection();
        if (level == LEVEL_LINE) {
            loadLines();
        } else {
            render();
        }
    }

    /**
     * Ajusta el nivel de arranque a la selección recibida: sin categoría abre
     * el nivel 1; con categoría, el 2; con subcategoría, el 3 (y carga sus
     * tipos). Si algo no existe en el árbol, se queda en el nivel anterior.
     */
    private void resolveSelection() {
        category = null;
        subcategory = null;
        lineKey = null;
        level = LEVEL_CATEGORY;
        if (startCategory == null) {
            return;
        }
        Group group = findGroup(groups, startCategory);
        if (group == null) {
            return;
        }
        category = group.name;
        level = LEVEL_SUBCATEGORY;
        if (startSubcategory == null) {
            return;
        }
        Sub sub = findSub(group, startSubcategory);
        if (sub == null) {
            return;
        }
        subcategory = sub.name;
        level = LEVEL_LINE;
    }

    // ------------------------------------------------------------------
    // Tipos de la subcategoría
    // ------------------------------------------------------------------

    /**
     * Calcula en un hilo los tipos de la subcategoría activa con
     * {@link Repository#itemsIn(String, String, int)}, agrupando por
     * {@link Item#lineId()} y contando objetos por tipo.
     */
    private void loadLines() {
        final String wantedCategory = category;
        final String wantedSubcategory = subcategory;
        final int token = ++lineToken;

        lines.clear();
        lineTotal = 0;
        loading = true;
        slowLoading = false;
        // Solo se pinta "Cargando…" si la consulta tarda: normalmente responde
        // en milisegundos y el aviso era un destello.
        content.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (loading && token == lineToken) {
                    slowLoading = true;
                    render();
                }
            }
        }, 150L);

        if (wantedCategory == null || wantedSubcategory == null) {
            loading = false;
            render();
            return;
        }

        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                final ArrayList<Line> built = new ArrayList<Line>();
                int total = 0;
                try {
                    List<Item> items = repository.itemsIn(wantedCategory, wantedSubcategory, 0);
                    if (items != null) {
                        for (int i = 0; i < items.size(); i++) {
                            Item item = items.get(i);
                            if (item == null) {
                                continue;
                            }
                            if (!wantedSubcategory.equals(safe(item.subcategory()))) {
                                continue;
                            }
                            String key = safe(item.lineId());
                            if (key.length() == 0) {
                                continue;
                            }
                            total++;
                            Line line = findLine(built, key);
                            if (line == null) {
                                built.add(new Line(key, safe(item.localizedLineName())));
                            } else {
                                line.count++;
                            }
                        }
                    }
                } catch (RuntimeException error) {
                    postLineError(token);
                    return;
                }
                // Los tipos van en el orden del juego (soldado, caballero,
                // guardián, guardatumbas…), no por abecedario: el puesto sale
                // del @value de shopsubcategory2 del volcado.
                Collections.sort(built, lineOrder(wantedCategory, wantedSubcategory));
                final int objects = total;
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (token != lineToken || !canApply()) {
                            return;
                        }
                        lines.clear();
                        if (built != null) {
                            lines.addAll(built);
                        }
                        lineTotal = objects;
                        loading = false;
                        render();
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------------
    // Navegación y entrega
    // ------------------------------------------------------------------

    /** Toca una fila: baja de nivel o entrega la selección. */
    private void pick(Option option) {
        if (option == null || loading) {
            return;
        }
        if (option.kind == KIND_ALL) {
            if (level == LEVEL_CATEGORY) {
                deliver(null, null, null, null);
            } else if (level == LEVEL_SUBCATEGORY) {
                deliver(category, null, null, null);
            } else {
                deliver(category, subcategory, null, null);
            }
            return;
        }
        if (option.kind == KIND_CATEGORY) {
            category = option.value;
            subcategory = null;
            lineKey = null;
            lines.clear();
            lineTotal = 0;
            level = LEVEL_SUBCATEGORY;
            lineToken++;
            loading = false;
            render();
            return;
        }
        if (option.kind == KIND_SUBCATEGORY) {
            subcategory = option.value;
            lineKey = null;
            level = LEVEL_LINE;
            loadLines();
            return;
        }
        if (option.kind == KIND_LINE) {
            deliver(category, subcategory, option.value, option.label);
        }
    }

    /** Sube un nivel; en la raíz cierra el diálogo. */
    private void goUp() {
        if (level == LEVEL_LINE) {
            level = LEVEL_SUBCATEGORY;
            subcategory = null;
            lineKey = null;
            lines.clear();
            lineTotal = 0;
            lineToken++;
            loading = false;
            render();
        } else if (level == LEVEL_SUBCATEGORY) {
            level = LEVEL_CATEGORY;
            category = null;
            subcategory = null;
            lineKey = null;
            lineToken++;
            loading = false;
            render();
        } else {
            close();
        }
    }

    /** Entrega la selección y cierra el diálogo. */
    private void deliver(String chosenCategory, String chosenSubcategory,
                         String chosenLine, String chosenLineName) {
        if (!visible || overlay == null) {
            return;
        }
        if (callback != null) {
            callback.pick(chosenCategory, chosenSubcategory, chosenLine, chosenLineName);
        }
        close();
    }

    // ------------------------------------------------------------------
    // Pintado
    // ------------------------------------------------------------------

    /** Pinta la cabecera, las opciones del nivel y el estado de carga. */
    private void render() {
        updateTitle();
        if (loading) {
            if (!slowLoading) {
                // Aún no sabemos si tardará: se deja la lista anterior tal cual.
                return;
            }
            options.clear();
        } else {
            slowLoading = false;
            buildOptions();
        }
        adapter.notifyDataSetChanged();
        statusView.setVisibility(loading ? View.VISIBLE : View.GONE);
        // La lista no se oculta al cambiar de nivel: se sustituye su contenido
        // cuando llega, así no parpadea en cada paso.
        listView.setVisibility(View.VISIBLE);
        requestRemeasure();
    }

    /**
     * Recalcula el alto del panel con el contenido actual.
     *
     * <p>El panel se mide al abrir, cuando la lectura del árbol aún está en
     * curso y la lista está vacía: se quedaba con el alto de la cabecera y las
     * categorías no aparecían nunca aunque la consulta respondiera bien. Tras
     * cada pintado se vuelve a medir, respetando el tope de 380dp y la
     * colocación (hacia arriba o hacia abajo) respecto al campo.</p>
     */
    private void requestRemeasure() {
        final View panel = content;
        if (panel == null) {
            return;
        }
        panel.post(new Runnable() {
            @Override
            public void run() {
                remeasure();
            }
        });
    }

    private void remeasure() {
        final View panel = content;
        final android.widget.FrameLayout host = overlay;
        if (panel == null || host == null) {
            return;
        }
        android.view.ViewGroup.LayoutParams params = panel.getLayoutParams();
        if (!(params instanceof android.widget.FrameLayout.LayoutParams)) {
            return;
        }
        final android.widget.FrameLayout.LayoutParams layout =
                (android.widget.FrameLayout.LayoutParams) params;
        int width = layout.width > 0 ? layout.width : panel.getWidth();
        if (width <= 0) {
            return;
        }
        int maxHeight = dp(activity, 380);
        panel.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST));
        int height = Math.min(panel.getMeasuredHeight(), maxHeight);
        if (height <= 0) {
            return;
        }
        layout.height = height;
        if (dropUp) {
            layout.topMargin = Math.max(menuGap, anchorY - height - menuGap);
        }
        panel.setLayoutParams(layout);
    }

    private void updateTitle() {
        String path = activity.getString(R.string.tree_title);
        if (category != null && level >= LEVEL_SUBCATEGORY) {
            path = activity.getString(R.string.tree_path, path, category);
        }
        if (subcategory != null && level >= LEVEL_LINE) {
            path = activity.getString(R.string.tree_path, path, displaySubcategory(subcategory));
        }
        titleView.setText(path);
    }

    private void buildOptions() {
        options.clear();
        if (level == LEVEL_CATEGORY) {
            options.add(new Option(KIND_ALL, activity.getString(R.string.tree_all_catalog),
                    totalCount, null, false));
            for (int i = 0; i < groups.size(); i++) {
                Group group = groups.get(i);
                options.add(new Option(KIND_CATEGORY, group.name, group.count,
                        group.name, true));
            }
            return;
        }
        if (level == LEVEL_SUBCATEGORY) {
            Group group = findGroup(groups, category);
            int count = group == null ? 0 : group.count;
            options.add(new Option(KIND_ALL, activity.getString(R.string.tree_all_category),
                    count, category, false));
            if (group != null) {
                for (int i = 0; i < group.subs.size(); i++) {
                    Sub sub = group.subs.get(i);
                    options.add(new Option(KIND_SUBCATEGORY,
                            displaySubcategory(sub.name), sub.count, sub.name, true));
                }
            }
            return;
        }
        options.add(new Option(KIND_ALL, activity.getString(R.string.tree_all_types),
                lineTotal, subcategory, false));
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            options.add(new Option(KIND_LINE, displayLine(line), line.count,
                    line.key, false));
        }
    }

    private String displaySubcategory(String value) {
        String text = safe(value);
        return text.length() == 0 ? activity.getString(R.string.tree_no_subcategory) : text;
    }

    private String displayLine(Line line) {
        String text = safe(line.name);
        return text.length() == 0 ? line.key : text;
    }

    // ------------------------------------------------------------------
    // Errores y guardas
    // ------------------------------------------------------------------

    private void postTreeError(final int token) {
        activity.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (token != treeToken || !canApply()) {
                    return;
                }
                loading = false;
                options.clear();
                adapter.notifyDataSetChanged();
                statusView.setText(R.string.err_storage);
                statusView.setVisibility(View.VISIBLE);
                listView.setVisibility(View.GONE);
                requestRemeasure();
                Ui.toast(activity, R.string.err_storage);
            }
        });
    }

    private void postLineError(final int token) {
        activity.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (token != lineToken || !canApply()) {
                    return;
                }
                lines.clear();
                lineTotal = 0;
                loading = false;
                render();
                Ui.toast(activity, R.string.err_storage);
            }
        });
    }

    private boolean canApply() {
        return visible && content != null
                && !activity.isFinishing() && !activity.isDestroyed();
    }

    // ------------------------------------------------------------------
    // Búsquedas en memoria
    // ------------------------------------------------------------------

    private static Group findGroup(List<Group> source, String name) {
        if (source == null || name == null) {
            return null;
        }
        for (int i = 0; i < source.size(); i++) {
            Group group = source.get(i);
            if (name.equals(group.name)) {
                return group;
            }
        }
        return null;
    }

    private static Sub findSub(Group group, String name) {
        if (group == null || name == null) {
            return null;
        }
        for (int i = 0; i < group.subs.size(); i++) {
            Sub sub = group.subs.get(i);
            if (name.equals(sub.name)) {
                return sub;
            }
        }
        return null;
    }

    private static Line findLine(List<Line> source, String key) {
        if (source == null || key == null) {
            return null;
        }
        for (int i = 0; i < source.size(); i++) {
            Line line = source.get(i);
            if (key.equals(line.key)) {
                return line;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------
    // Utilidades
    // ------------------------------------------------------------------

    private static String normalize(String value) {
        return value == null || value.length() == 0 ? null : value;
    }

    private static String safe(String value) {
        return value == null ? "" : value;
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

    // ------------------------------------------------------------------
    // Modelo
    // ------------------------------------------------------------------

    /** Una fila del nivel actual. */
    private static final class Option {
        final int kind;
        final String label;
        final int count;
        final String value;
        final boolean hasChildren;

        Option(int kind, String label, int count, String value, boolean hasChildren) {
            this.kind = kind;
            this.label = label;
            this.count = count;
            this.value = value;
            this.hasChildren = hasChildren;
        }
    }

    /** Categoría del árbol con su total y sus subcategorías. */
    private static final class Group {
        final String name;
        final ArrayList<Sub> subs = new ArrayList<Sub>();
        int count;

        Group(String name) {
            this.name = name;
        }
    }

    /** Subcategoría de una categoría con su contador de objetos. */
    private static final class Sub {
        final String name;
        final int count;

        Sub(String name, int count) {
            this.name = name;
            this.count = count;
        }
    }

    /** Tipo (línea) de una subcategoría con su contador de objetos. */
    private static final class Line {
        final String key;
        final String name;
        int count;

        Line(String key, String name) {
            this.key = key;
            this.name = name;
            this.count = 1;
        }
    }

    /* Orden alfabético de los tipos. */
    /**
     * Orden de los tipos de una subcategoría: el del juego ({@link ShopOrder}) y,
     * donde no haya dato, el abecedario de siempre.
     */
    private static Comparator<Line> lineOrder(final String category, final String subcategory) {
        return new Comparator<Line>() {
            @Override
            public int compare(Line left, Line right) {
                return ShopOrder.current().compareLines(category, subcategory,
                        safe(left.key), safe(left.name), safe(right.key), safe(right.name));
            }
        };
    }

    // ------------------------------------------------------------------
    // Adaptador
    // ------------------------------------------------------------------

    private final class OptionAdapter extends RecyclerView.Adapter<Holder> {

        private final LayoutInflater inflater = LayoutInflater.from(activity);

        @Override
        public int getItemCount() {
            return options.size();
        }

        Option getItem(int position) {
            if (position < 0 || position >= options.size()) {
                return null;
            }
            return options.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public Holder onCreateViewHolder(ViewGroup parent, int viewType) {
            View view = inflater.inflate(R.layout.row_tree_option, parent, false);
            return new Holder(view);
        }

        @Override
        public void onBindViewHolder(Holder holder, int position) {
            final Option option = getItem(position);
            if (option == null) {
                return;
            }
            holder.name.setText(option.label);
            holder.count.setText(Ui.number(option.count));
            holder.chevron.setVisibility(option.hasChildren ? View.VISIBLE : View.GONE);
            holder.root.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    pick(option);
                }
            });
        }
    }

    /** Vistas de una fila reciclada de {@code row_tree_option}. */
    private static final class Holder extends RecyclerView.ViewHolder {
        final View root;

        Holder(View row) {
            super(row);
            root = row;
            name = (TextView) row.findViewById(R.id.picker_row_name);
            count = (TextView) row.findViewById(R.id.picker_row_count);
            chevron = (TextView) row.findViewById(R.id.picker_row_chevron);
        }

        final TextView name;
        final TextView count;
        final TextView chevron;
    }
}

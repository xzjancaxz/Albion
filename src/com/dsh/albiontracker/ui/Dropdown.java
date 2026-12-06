package com.dsh.albiontracker.ui;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.TextPaint;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.MotionEvent;
import android.view.ViewParent;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.dsh.albiontracker.R;

import java.lang.ref.WeakReference;

/**
 * Menú desplegable anclado al campo que lo abre.
 *
 * <p>Se dibuja como una ventana <b>superpuesta</b> justo debajo del campo que
 * se pulsa: tapa lo que hay debajo en vez de empujarlo, y se cierra al elegir
 * una opción, al tocar fuera o con Atrás. Solo puede haber uno abierto a la
 * vez.</p>
 *
 * <p>Diseño único para todos los selectores anclados de la app (Mercado,
 * Calidad, Categoría, Tier, Encantamiento, Alfabético, Servidor, Idioma,
 * Nivel de registro, Avisos, Calculadora, Catálogo…):</p>
 *
 * <ul>
 *   <li>El campo se resalta con borde lila mientras el menú está abierto y su
 *       flecha pasa de ▾ a ▴.</li>
 *   <li>El menú cuelga del campo, con su ancho (o algo más) y un mínimo
 *       legible: los títulos no se parten, van en una sola línea.</li>
 *   <li>Cada opción puede llevar una segunda línea de explicación
 *       ({@code details}).</li>
 *   <li><b>Sin marca de verificación</b>: la opción activa se marca con una barra lila a la
 *       izquierda y el fondo resaltado.</li>
 *   <li>Antes de abrir se mide el contenido y el hueco real arriba y abajo
 *       ({@link DropdownFit}): si cabe entero se abre entero; si no, se abre
 *       hacia el lado con más espacio, con altura máxima y scroll. La altura
 *       se recorta a filas completas: el primer y el último elemento visibles
 *       nunca quedan a medias. Los bordes son los de la pantalla y, dentro de
 *       una hoja inferior, los de la propia hoja.</li>
 * </ul>
 */
public final class Dropdown {

    /** Callback con el índice elegido. */
    public interface OnPick {
        void pick(int index);
    }

    /** Opciones que se piden al abrir (pueden rellenarse después de cablear). */
    public interface Items {
        String[] get();
    }

    /** Segunda línea de cada opción; puede devolver {@code null}. */
    public interface Details {
        String[] get();
    }

    /** Índice marcado, consultado al abrir. */
    public interface CurrentIndex {
        int get();
    }

    /** Ancho mínimo del menú para que los títulos se lean enteros. */
    private static final int MIN_WIDTH_DP = 176;

    /** Alto máximo por diseño; si hay más opciones, se desplaza. */
    private static final int MAX_HEIGHT_DP = 340;

    /** Ancho de la barra lila que marca la opción activa. */
    private static final int MARK_WIDTH_DP = 4;

    /** Alto de la barra lila. */
    private static final int MARK_HEIGHT_DP = 34;

    /** Separación entre el campo y el menú. */
    private static final int GAP_DP = 4;

    /**
     * La lista abierta, para cerrarla antes de abrir otra. Es una referencia
     * débil: si la Activity muere con el menú abierto, su contexto no queda
     * retenido por este campo estático.
     */
    private static WeakReference<View> open;

    /** Campo que abrió la capa abierta (para el interruptor), también débil. */
    private static WeakReference<View> openAnchor;

    /** Pantalla dueña del menú abierto (para no cerrar el de otra al morir). */
    private static WeakReference<Activity> openActivity;

    /** Campo resaltado mientras su menú está abierto. */
    private static WeakReference<View> styledAnchor;

    /** Fondo original del campo, para devolvérselo al cerrar. */
    private static Drawable styledBackground;

    /** Texto original del campo (con ▾), para devolvérselo al cerrar. */
    private static CharSequence styledText;

    /** Flecha separada del campo (Calculadora), para devolverle su ▾. */
    private static WeakReference<TextView> styledArrow;

    /** Texto original de la flecha separada. */
    private static CharSequence styledArrowText;

    private Dropdown() {
    }

    /**
     * Engancha el desplegable a un campo: al pulsarlo se abre la lista encima
     * del contenido, sin moverlo.
     */
    public static void attach(View anchor, final String[] items, final int selected,
                              final OnPick pick) {
        attach(anchor, items, null, selected, pick);
    }

    /** Igual, con una segunda línea de explicación por opción. */
    public static void attach(View anchor, final String[] items, final String[] details,
                              final int selected, final OnPick pick) {
        final String[] snapshot = items;
        final String[] help = details;
        // El índice se recuerda aquí y se ACTUALIZA al elegir. Antes era una
        // copia fija del valor del primer enganche: el selector abría siempre
        // resaltado en la opción inicial (p. ej. Thetford aunque eligieras otra
        // ciudad) hasta volver a crear la pantalla.
        final int[] state = {selected};
        attach(anchor, new Items() {
            @Override
            public String[] get() {
                return snapshot;
            }
        }, new Details() {
            @Override
            public String[] get() {
                return help;
            }
        }, new CurrentIndex() {
            @Override
            public int get() {
                return state[0];
            }
        }, new OnPick() {
            @Override
            public void pick(int index) {
                state[0] = index;
                pick.pick(index);
            }
        });
    }

    /**
     * Marca un campo como selector sin abrirlo.
     *
     * <p>Hace falta marcarlo desde que se monta la pantalla: si solo se marcara
     * al engancharlo (primer toque), saltar de otro desplegable a este no
     * funcionaría hasta haberlo tocado una vez.</p>
     */
    public static void register(View anchor) {
        if (anchor != null) {
            anchor.setTag(R.id.inline_menu_anchor, Boolean.TRUE);
        }
    }

    /** Engancha el campo y abre la lista en el acto. */
    public static void attachAndOpen(final View anchor, final Items items,
                                     final CurrentIndex current, final OnPick pick) {
        attachAndOpen(anchor, items, null, current, pick);
    }

    /** Igual, con explicaciones por opción. */
    public static void attachAndOpen(final View anchor, final Items items,
                                     final Details details, final CurrentIndex current,
                                     final OnPick pick) {
        attach(anchor, items, details, current, pick);
        String[] options = items == null ? null : items.get();
        if (options == null || options.length == 0) {
            Context context = anchor == null ? null : anchor.getContext();
            if (context != null) {
                Ui.toast(context, R.string.ui_no_options);
            }
            return;
        }
        open(anchor, options, details == null ? null : details.get(),
                current == null ? 0 : current.get(), pick);
    }

    /** Igual, con la lista fija. */
    public static void attachAndOpen(View anchor, String[] options, int selected,
                                     OnPick pick) {
        attachAndOpen(anchor, options, null, selected, pick);
    }

    /** Igual, con la lista fija y explicaciones. */
    public static void attachAndOpen(View anchor, String[] options, String[] details,
                                     int selected, OnPick pick) {
        attachAndOpen(anchor, new Items() {
            @Override
            public String[] get() {
                return options;
            }
        }, new Details() {
            @Override
            public String[] get() {
                return details;
            }
        }, new CurrentIndex() {
            @Override
            public int get() {
                return selected;
            }
        }, pick);
    }

    public static void attach(final View anchor, final Items items,
                              final CurrentIndex current, final OnPick pick) {
        attach(anchor, items, null, current, pick);
    }

    public static void attach(final View anchor, final Items items,
                              final Details details, final CurrentIndex current,
                              final OnPick pick) {
        if (anchor == null || items == null || current == null) {
            return;
        }
        // Marca el campo para reconocerlo si el toque de fuera cae sobre otro
        // selector: ahí sí queremos que el toque siga y abra el suyo.
        register(anchor);
        anchor.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                String[] options = items.get();
                if (options == null || options.length == 0) {
                    Context context = anchor.getContext();
                    if (context != null) {
                        Ui.toast(context, R.string.ui_no_options);
                    }
                    return;
                }
                open(anchor, options, details == null ? null : details.get(),
                        current.get(), pick);
            }
        });
    }

    /**
     * Abre la lista superpuesta bajo {@code anchor} <b>dentro de la ventana de
     * la app</b>. Así el toque de fuera cierra la lista y además sigue su
     * camino hasta el control de debajo: cambiar de un filtro a otro se hace
     * con un solo toque.
     */
    private static void open(final View anchor, String[] items, String[] details,
                             int selected, final OnPick pick) {
        final Activity activity = findActivity(anchor.getContext());
        if (activity == null) {
            return;
        }
        dismiss();

        // La capa va en la MISMA ventana que el campo: si el selector vive en un
        // diálogo, su raíz es la del diálogo (si no, quedaría detrás de él).
        final ViewGroup root = rootFor(anchor);
        if (root == null) {
            return;
        }

        final int menuPad = dp(activity, 5);

        final LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(menuPad, menuPad, menuPad, menuPad);

        for (int i = 0; i < items.length; i++) {
            final int index = i;
            final boolean active = i == selected;
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(activity, 44));
            row.setPadding(dp(activity, 8), dp(activity, 7),
                    dp(activity, 12), dp(activity, 7));
            row.setBackgroundResource(active
                    ? R.drawable.bg_option_selected : R.drawable.bg_option);
            row.setClickable(true);
            row.setFocusable(true);

            View mark = new View(activity);
            mark.setBackgroundColor(active
                    ? activity.getColor(R.color.m3_primary) : Color.TRANSPARENT);
            LinearLayout.LayoutParams markParams = new LinearLayout.LayoutParams(
                    dp(activity, MARK_WIDTH_DP), dp(activity, MARK_HEIGHT_DP));
            markParams.gravity = Gravity.CENTER_VERTICAL;
            markParams.rightMargin = dp(activity, 10);
            row.addView(mark, markParams);

            LinearLayout texts = new LinearLayout(activity);
            texts.setOrientation(LinearLayout.VERTICAL);

            TextView title = new TextView(activity);
            title.setText(items[i]);
            title.setTextSize(14f);
            title.setSingleLine(true);
            title.setTextColor(activity.getColor(active
                    ? R.color.m3_on_surface : R.color.m3_on_surface_variant));
            title.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            texts.addView(title, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));

            String detail = details == null || i >= details.length ? null : details[i];
            if (detail != null && detail.length() > 0) {
                TextView help = new TextView(activity);
                help.setText(detail);
                help.setTextSize(11f);
                help.setTextColor(activity.getColor(R.color.m3_on_surface_variant));
                help.setMaxLines(2);
                help.setEllipsize(android.text.TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams helpParams = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                helpParams.topMargin = dp(activity, 2);
                texts.addView(help, helpParams);
            }
            row.addView(texts, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    dismiss();
                    if (pick != null) {
                        pick.pick(index);
                    }
                }
            });
            column.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        final FrameLayout overlay = new FrameLayout(activity);
        overlay.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        // El velo NO consume: devuelve false, así el toque llega al control que
        // hay debajo y este puede abrir su propio desplegable.
        final ViewGroup rootRef = root;
        overlay.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, MotionEvent event) {
                if (event == null || event.getActionMasked() != MotionEvent.ACTION_DOWN) {
                    return false;
                }
                // ¿El toque cae sobre OTRO campo con desplegable? Entonces se
                // deja pasar para que abra el suyo; si no, solo cierra.
                int[] origin = new int[2];
                rootRef.getLocationOnScreen(origin);
                float localX = event.getRawX() - origin[0];
                float localY = event.getRawY() - origin[1];
                View hit = anchorAt(rootRef, localX, localY);
                View anchorView = openAnchor == null ? null : openAnchor.get();
                boolean other = hit != null && hit != anchorView;
                dismiss();
                // Mismo campo: se cierra y NO se reabre (interruptor).
                // Otro campo: el toque sigue y abre el suyo.
                return !other;
            }
        });

        // Ancho: el del campo o algo más, con un mínimo legible. Se mide el
        // texto del título para que «Alfabético» o «Precio ↓» nunca se partan.
        int anchorWidth = anchor.getWidth();
        int rootWidth = root.getWidth();
        if (rootWidth <= 0) {
            rootWidth = activity.getResources().getDisplayMetrics().widthPixels;
        }
        int[] anchorPos = new int[2];
        anchor.getLocationInWindow(anchorPos);
        int[] rootPos = new int[2];
        root.getLocationInWindow(rootPos);
        int anchorLeft = anchorPos[0] - rootPos[0];
        int y = anchorPos[1] - rootPos[1];
        int anchorHeight = anchor.getHeight();
        // Si el campo vive en una hoja inferior, el menú se queda dentro de la
        // hoja: no debe flotar sobre el fondo oscurecido de detrás.
        int boundLeft = 0;
        int boundTop = 0;
        int boundRight = rootWidth;
        int boundBottom = Math.max(0, root.getHeight());
        View sheet = findBottomSheet(anchor);
        if (sheet != null && sheet != root
                && sheet.getWidth() > 0 && sheet.getHeight() > 0) {
            int[] sheetPos = new int[2];
            sheet.getLocationInWindow(sheetPos);
            boundLeft = sheetPos[0] - rootPos[0];
            boundTop = sheetPos[1] - rootPos[1];
            boundRight = boundLeft + sheet.getWidth();
            boundBottom = boundTop + sheet.getHeight();
        }
        if (boundBottom <= 0) {
            boundBottom = activity.getResources().getDisplayMetrics().heightPixels;
        }
        int boundsWidth = Math.max(dp(activity, MIN_WIDTH_DP), boundRight - boundLeft);
        TextPaint paint = new TextPaint();
        paint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
                14f, activity.getResources().getDisplayMetrics()));
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        int widest = 0;
        for (int i = 0; i < items.length; i++) {
            String text = items[i] == null ? "" : items[i];
            int measured = (int) Math.ceil(paint.measureText(text));
            if (measured > widest) {
                widest = measured;
            }
        }
        int minLegible = Math.max(dp(activity, MIN_WIDTH_DP),
                widest + dp(activity, 44) + menuPad * 2);
        int gap = dp(activity, GAP_DP);
        int maxWidth = Math.max(dp(activity, MIN_WIDTH_DP),
                boundsWidth - gap * 2);
        int width = Math.min(maxWidth, Math.max(anchorWidth, minLegible));
        if (width < dp(activity, MIN_WIDTH_DP)) {
            width = Math.min(maxWidth, dp(activity, MIN_WIDTH_DP));
        }

        // Se mide y se coloca ANTES de añadirlo a la ventana: si se añade sin
        // posición y se corrige después, se ve un fotograma en la esquina (el
        // "parpadeo" que parecía una carga).
        column.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int contentHeight = column.getMeasuredHeight();

        // Alto real de cada fila con el ancho definitivo: con él se elige una
        // altura visible de filas COMPLETAS (nunca una fila a medias).
        int rowWidth = Math.max(0, width - menuPad * 2);
        int[] rowHeights = new int[column.getChildCount()];
        for (int i = 0; i < rowHeights.length; i++) {
            View row = column.getChildAt(i);
            row.measure(View.MeasureSpec.makeMeasureSpec(rowWidth, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            rowHeights[i] = row.getMeasuredHeight();
        }

        int x = anchorLeft;
        if (x + width > boundRight - gap) {
            x = Math.max(boundLeft + gap, boundRight - gap - width);
        }
        if (x < boundLeft + gap) {
            x = boundLeft + gap;
        }

        // Regla única de apertura: cabe entero, o se abre al lado con más
        // hueco con altura máxima y scroll. Los bordes son los de la pantalla
        // y, dentro de una hoja inferior, los de la propia hoja.
        DropdownFit.Plan plan = DropdownFit.plan(
                y, y + anchorHeight, boundTop, boundBottom, gap,
                contentHeight, rowHeights, menuPad, dp(activity, MAX_HEIGHT_DP));
        int visibleHeight = plan.height;

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(width, visibleHeight);
        lp.leftMargin = x;
        lp.topMargin = plan.top;

        // La lista puede ser más alta que el hueco: se desplaza, en vez de
        // salirse del diálogo.
        ScrollView scroller = new ScrollView(activity);
        scroller.setFillViewport(false);
        scroller.setVerticalScrollBarEnabled(plan.scroll);
        // El fondo y la sombra van en el ScrollView, no en la columna: así el
        // borde redondeado se ve aunque la lista esté desplazada y el corte no
        // pinte una esquina suelta. La columna queda transparente dentro.
        scroller.setBackgroundResource(R.drawable.bg_dropdown);
        scroller.setElevation(dp(activity, 10));
        scroller.addView(column, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));
        overlay.addView(scroller, lp);

        // Ninguna capa anterior puede sobrevivir a esta.
        clearOverlays(root);
        overlay.setTag(R.id.inline_menu_tag, Boolean.TRUE);
        root.addView(overlay);
        open = new WeakReference<View>(overlay);
        openAnchor = new WeakReference<View>(anchor);
        openActivity = new WeakReference<Activity>(activity);
        highlight(anchor);
    }

    /** Resalta el campo abierto y cambia ▾ por ▴. */
    static void highlight(View anchor) {
        restoreHighlight();
        styledAnchor = new WeakReference<View>(anchor);
        styledBackground = anchor.getBackground();
        anchor.setBackgroundResource(R.drawable.bg_input_open);
        // Algunos campos llevan la flecha en un TextView aparte (Calculadora);
        // los demás la llevan dentro del propio texto (Mercado: … ▾).
        TextView arrow = findArrow(anchor);
        if (arrow != null) {
            styledArrow = new WeakReference<TextView>(arrow);
            styledArrowText = arrow.getText();
            arrow.setText("▴");
        } else if (anchor instanceof TextView) {
            CharSequence raw = ((TextView) anchor).getText();
            if (raw != null) {
                String text = raw.toString();
                int at = text.lastIndexOf('▾');
                if (at >= 0) {
                    styledText = raw;
                    ((TextView) anchor).setText(
                            text.substring(0, at) + "▴" + text.substring(at + 1));
                }
            }
        }
    }

    /** Contenedor de la hoja inferior donde vive el campo, si la hay. */
    private static View findBottomSheet(View anchor) {
        View current = anchor;
        while (current != null) {
            if (current.getId() == com.google.android.material.R.id.design_bottom_sheet) {
                return current;
            }
            android.view.ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return null;
    }

    /** Busca la flecha ▾ dentro del campo (puede ser un hijo del contenedor). */
    private static TextView findArrow(View view) {
        if (view instanceof TextView) {
            CharSequence text = ((TextView) view).getText();
            if (text != null && "▾".equals(text.toString().trim())) {
                return (TextView) view;
            }
            return null;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = findArrow(group.getChildAt(i));
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** Devuelve al campo su fondo y su flecha originales. */
    static void restoreHighlight() {
        View anchor = styledAnchor == null ? null : styledAnchor.get();
        if (anchor == null) {
            styledAnchor = null;
            styledBackground = null;
            styledText = null;
            styledArrow = null;
            styledArrowText = null;
            return;
        }
        if (styledArrowText != null) {
            TextView arrow = styledArrow == null ? null : styledArrow.get();
            if (arrow != null) {
                arrow.setText(styledArrowText);
            }
        }
        if (styledText != null && anchor instanceof TextView) {
            ((TextView) anchor).setText(styledText);
        }
        // El fondo se reemplazó al resaltar: se devuelve en todos los casos.
        anchor.setBackground(styledBackground);
        styledAnchor = null;
        styledBackground = null;
        styledText = null;
        styledArrow = null;
        styledArrowText = null;
    }

    /**
     * Raíz donde se cuelga la capa: la MISMA ventana que el campo (en un
     * diálogo, la del diálogo). TreePicker y Dropdown tienen que usar esta
     * misma raíz, o la limpieza de capas viejas no las encuentra y se quedan
     * pegadas en pantalla.
     */
    static ViewGroup rootFor(View anchor) {
        if (anchor == null) {
            return null;
        }
        View top = anchor.getRootView();
        if (top instanceof ViewGroup) {
            return (ViewGroup) top;
        }
        return null;
    }

    /** Desenvuelve el contexto hasta la Activity (los diálogos envuelven). */
    private static Activity findActivity(Context context) {
        Context current = context;
        while (current instanceof android.content.ContextWrapper) {
            if (current instanceof Activity) {
                return (Activity) current;
            }
            current = ((android.content.ContextWrapper) current).getBaseContext();
        }
        return current instanceof Activity ? (Activity) current : null;
    }

    /** ¿Hay un campo con desplegable en esa posición? (coordenadas locales) */
    static View anchorAt(ViewGroup group, float x, float y) {
        for (int i = group.getChildCount() - 1; i >= 0; i--) {
            View child = group.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE) {
                continue;
            }
            if (child.getTag(R.id.inline_menu_tag) != null) {
                continue;
            }
            float cx = child.getX();
            float cy = child.getY();
            if (x < cx || x > cx + child.getWidth() || y < cy || y > cy + child.getHeight()) {
                continue;
            }
            if (child.getTag(R.id.inline_menu_anchor) != null) {
                return child;
            }
            if (child instanceof ViewGroup) {
                // Hay que descontar el desplazamiento del contenedor: si la
                // página está bajada (ScrollView), las coordenadas de sus hijos
                // van en el contenido, no en la pantalla. Sin esto el toque no
                // encontraba el campo y el primer toque solo cerraba la lista,
                // así que cambiar de un filtro a otro costaba dos o tres toques.
                View found = anchorAt((ViewGroup) child,
                        x - cx + child.getScrollX(),
                        y - cy + child.getScrollY());
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * Quita del contenedor cualquier capa de desplegable que haya quedado
     * abierta (de esta instancia o de una anterior). Sin esto, abrir dos veces
     * apilaba dos listas y la vieja se quedaba pegada en la pantalla.
     */
    static void clearOverlays(ViewGroup root) {
        if (root == null) {
            return;
        }
        boolean removed = false;
        for (int i = root.getChildCount() - 1; i >= 0; i--) {
            View child = root.getChildAt(i);
            if (child.getTag(R.id.inline_menu_tag) != null) {
                root.removeView(child);
                removed = true;
            }
        }
        if (removed) {
            open = null;
            openAnchor = null;
            openActivity = null;
            restoreHighlight();
        }
    }

    /** Registra el campo dueño de la capa (lo usa también TreePicker). */
    static void markAnchor(View anchor) {
        openAnchor = anchor == null ? null : new WeakReference<View>(anchor);
    }

    /** Cierra el menú solo si pertenece a esa pantalla. */
    static void dismissFor(Activity activity) {
        Activity owner = openActivity == null ? null : openActivity.get();
        if (activity != null && owner == activity) {
            dismiss();
        }
    }

    /** Cierra la lista abierta, si hay alguna. */
    public static void dismiss() {
        View current = open == null ? null : open.get();
        open = null;
        openAnchor = null;
        openActivity = null;
        restoreHighlight();
        if (current == null) {
            return;
        }
        android.view.ViewParent parent = current.getParent();
        if (parent instanceof ViewGroup) {
            ((ViewGroup) parent).removeView(current);
        }
    }

    private static int dp(Context context, int value) {
        return (int) (context.getResources().getDisplayMetrics().density * value);
    }
}

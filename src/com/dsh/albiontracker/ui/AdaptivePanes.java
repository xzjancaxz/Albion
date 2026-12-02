package com.dsh.albiontracker.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.core.widget.NestedScrollView;

/**
 * Convierte una pantalla de filtros + resultados en dos paneles cuando la
 * ventana es expandida (tablet o ventana flotante ancha).
 *
 * <p>El layout de móvil se queda igual: una columna con los filtros arriba.
 * En expandido, los filtros pasan a una columna de 340dp a la izquierda y la
 * lista ocupa el resto, sin duplicar vistas ni lógica.</p>
 *
 * <p>Además mantiene la columna desplazable cuando la ventana es baja
 * (horizontal de móvil), porque allí la tarjeta de filtros no deja altura para
 * la lista. El estado de cada vista se guarda en la etiqueta de su raíz para
 * poder deshacer y volver a aplicar el reparto sin reinflar el layout: la
 * Activity no se recrea al rotar ({@code configChanges} absorbe la
 * orientación), así que {@link #reapply(View)} es la entrada para repetir el
 * reparto desde {@code onConfigurationChanged}.</p>
 */
public final class AdaptivePanes {

    /**
     * Alto de página (dp) por debajo del cual la columna pasa a desplazarse.
     * Por encima de este valor la lista siempre cabe bajo los filtros.
     */
    private static final int LOW_HEIGHT_DP = 460;

    /** Alto (dp) que toma la tarjeta de resultados en el modo de página baja. */
    private static final int LOW_RESULTS_DP = 360;

    /** Ancho (dp) de la columna de filtros cuando no se indica otro. */
    private static final int DEFAULT_FILTER_DP = 340;

    private AdaptivePanes() {
    }

    /**
     * Convierte la columna filtros + resultados en dos paneles cuando la
     * ventana es expandida.
     *
     * <p>En móvil no cambia nada; en cualquier caso deja registrada la vista
     * (con sus medidas base) para que {@link #reapply(View)} pueda repetir o
     * deshacer el reparto al cambiar la ventana.</p>
     *
     * @param root       raíz vertical que contiene ambos paneles.
     * @param filterId   tarjeta de filtros.
     * @param resultsId  panel de resultados (lista + paginación).
     * @param filterDp   ancho de la columna de filtros en dp.
     */
    public static void apply(View root, int filterId, int resultsId, int filterDp) {
        PageState state = stateOf(root, filterId, resultsId, filterDp);
        if (state == null) {
            return;
        }
        state.panesEnabled = true;
        state.filterDp = filterDp;
        applyPanes(root, state);
    }

    /**
     * Deja la página en modo desplazable cuando la ventana es baja (horizontal
     * de móvil) y la columna filtros + resultados no cabe.
     *
     * <p>Envuelve el contenido en un {@link NestedScrollView} y da a la tarjeta de
     * resultados un alto fijo ({@value #LOW_RESULTS_DP}dp) para que la lista no
     * quede a 0dp. Es idempotente y reversible: con la ventana alta deshace el
     * envoltorio y devuelve los pesos originales. No se aplica si los dos
     * paneles por ancho ya están activos, porque allí la lista recibe toda la
     * altura disponible.</p>
     *
     * @param root      raíz vertical de la página.
     * @param filterId  tarjeta de filtros.
     * @param resultsId panel de resultados.
     */
    public static void applyLowHeight(View root, int filterId, int resultsId) {
        PageState state = stateOf(root, filterId, resultsId, DEFAULT_FILTER_DP);
        if (state == null) {
            return;
        }
        Context context = root.getContext();
        if (context == null) {
            return;
        }
        LinearLayout page = (LinearLayout) root;
        if (!isLowHeight(context, root)) {
            if (state.scroll != null) {
                unwrapScroll(page, state);
            }
            return;
        }
        if (state.scroll != null || state.panes != null) {
            return;
        }
        if (state.filters == null || state.results == null
                || state.filters.getParent() != page) {
            return;
        }
        wrapScroll(page, state);
    }

    /**
     * Reaplica {@link #applyLowHeight(View, int, int)} cada vez que cambia el
     * tamaño de la página.
     *
     * <p>Es el aviso que falta cuando no se reinfla la vista: el pager conserva
     * las páginas al rotar, así que el modo de altura baja hay que montarlo y
     * desmontarlo a mano. Se puede llamar varias veces sobre la misma vista.</p>
     *
     * @param root      raíz vertical de la página.
     * @param filterId  tarjeta de filtros.
     * @param resultsId panel de resultados.
     */
    public static void watchLowHeight(final View root, final int filterId,
                                      final int resultsId) {
        if (root == null) {
            return;
        }
        root.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View view, int left, int top, int right, int bottom,
                                       int oldLeft, int oldTop, int oldRight, int oldBottom) {
                int width = right - left;
                int height = bottom - top;
                if (width == oldRight - oldLeft && height == oldBottom - oldTop) {
                    return;
                }
                // Fuera del recorrido de layout: mover vistas dentro de él
                // pedía una segunda pasada completa.
                root.post(new Runnable() {
                    @Override
                    public void run() {
                        applyLowHeight(root, filterId, resultsId);
                    }
                });
            }
        });
        applyLowHeight(root, filterId, resultsId);
    }

    /**
     * Vuelve a aplicar el reparto adaptativo de una página: deshace lo que
     * hubieran aplicado {@link #apply(View, int, int, int)} o
     * {@link #applyLowHeight(View, int, int)} y decide de nuevo según el tamaño
     * actual de la ventana (dos paneles si es expandida, columna desplazable si
     * es baja, columna normal en el resto de casos).
     *
     * <p>Contrato pensado para {@code onConfigurationChanged}, cuando la
     * Activity no se recrea y las vistas conservan la estructura anterior. Es
     * <b>idempotente</b>: llamarlo N veces seguidas deja el mismo resultado. Es
     * seguro con {@code root} nulo o con una vista que nunca pasó por esta
     * clase: en esos casos no hace nada.</p>
     *
     * @param root raíz vertical de una página montada con {@link #apply}.
     */
    public static void reapply(View root) {
        if (!(root instanceof LinearLayout)) {
            return;
        }
        Object tag = root.getTag();
        if (!(tag instanceof PageState)) {
            return;
        }
        PageState state = (PageState) tag;
        LinearLayout page = (LinearLayout) root;
        if (state.scroll != null) {
            unwrapScroll(page, state);
        }
        if (state.panes != null) {
            unwrapPanes(page, state);
        }
        if (state.filters == null || state.results == null) {
            return;
        }
        applyPanes(root, state);
        applyLowHeight(root, state.filterId, state.resultsId);
    }

    // ------------------------------------------------------------------
    // Dos paneles por ancho
    // ------------------------------------------------------------------

    /** Reparte filtros y resultados en dos columnas si la ventana es expandida. */
    private static void applyPanes(View root, PageState state) {
        if (!(root instanceof LinearLayout) || !state.panesEnabled
                || state.panes != null || state.scroll != null) {
            return;
        }
        Context context = root.getContext();
        if (context == null || !WindowSize.isExpanded(context)) {
            return;
        }
        LinearLayout outer = (LinearLayout) root;
        View filters = state.filters;
        View results = state.results;
        if (filters == null || results == null) {
            return;
        }
        if (filters.getParent() != outer || results.getParent() != outer) {
            return;
        }
        outer.removeView(filters);
        outer.removeView(results);

        LinearLayout panes = new LinearLayout(context);
        panes.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams paneParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        paneParams.topMargin = dp(context, 8);
        outer.addView(panes, paneParams);

        LinearLayout.LayoutParams filterParams = new LinearLayout.LayoutParams(
                dp(context, state.filterDp), LinearLayout.LayoutParams.WRAP_CONTENT);
        panes.addView(filters, filterParams);

        LinearLayout.LayoutParams resultsParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        panes.addView(results, resultsParams);
        state.panes = panes;
    }

    /** Devuelve filtros y resultados a la columna base, en su sitio original. */
    private static void unwrapPanes(LinearLayout page, PageState state) {
        if (state.filters == null || state.results == null
                || state.filtersBase == null || state.resultsBase == null) {
            // Sin las medidas base no se puede restaurar con garantías: se
            // deja el reparto de dos paneles como está.
            return;
        }
        LinearLayout panes = state.panes;
        state.panes = null;
        page.removeView(panes);
        // Hay que desengancharlos del contenedor de dos paneles antes de
        // devolverlos a la página.
        panes.removeView(state.filters);
        panes.removeView(state.results);
        page.addView(state.filters,
                Math.min(state.filtersIndex, page.getChildCount()),
                new LinearLayout.LayoutParams(state.filtersBase));
        page.addView(state.results,
                Math.min(state.resultsIndex, page.getChildCount()),
                new LinearLayout.LayoutParams(state.resultsBase));
    }

    // ------------------------------------------------------------------
    // Página desplazable por altura
    // ------------------------------------------------------------------

    /** Envuelve el contenido de la página en un NestedScrollView con la lista acotada. */
    private static void wrapScroll(LinearLayout page, PageState state) {
        Context context = page.getContext();
        if (context == null || state.resultsBase == null || state.results == null) {
            return;
        }
        NestedScrollView scroll = new NestedScrollView(context);
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(column, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        // Los LayoutParams viajan con cada hijo: el contenido conserva sus
        // pesos originales dentro de la columna nueva.
        while (page.getChildCount() > 0) {
            View child = page.getChildAt(0);
            page.removeViewAt(0);
            column.addView(child);
        }
        page.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT));

        LinearLayout.LayoutParams resultsParams = new LinearLayout.LayoutParams(
                state.resultsBase);
        resultsParams.height = dp(context, LOW_RESULTS_DP);
        resultsParams.weight = 0f;
        state.results.setLayoutParams(resultsParams);
        state.scroll = scroll;
        state.column = column;
    }

    /** Deshace {@link #wrapScroll(LinearLayout, PageState)}. */
    private static void unwrapScroll(LinearLayout page, PageState state) {
        page.removeView(state.scroll);
        while (state.column.getChildCount() > 0) {
            View child = state.column.getChildAt(0);
            state.column.removeViewAt(0);
            page.addView(child);
        }
        state.scroll = null;
        state.column = null;
        if (state.results != null && state.resultsBase != null) {
            state.results.setLayoutParams(new LinearLayout.LayoutParams(state.resultsBase));
        }
    }

    /**
     * ¿La página es tan baja que la columna no deja ver la lista?
     *
     * <p>Solo en horizontal: en vertical la altura útil siempre alcanza y así
     * el teclado no dispara el modo desplazable al escribir en el buscador.</p>
     */
    private static boolean isLowHeight(Context context, View root) {
        if (context.getResources().getConfiguration().orientation
                != Configuration.ORIENTATION_LANDSCAPE) {
            return false;
        }
        int height = root.getHeight();
        if (height > 0) {
            return height < dp(context, LOW_HEIGHT_DP);
        }
        // Antes de la primera medida se usa la altura declarada de la ventana.
        return context.getResources().getConfiguration().screenHeightDp < LOW_HEIGHT_DP;
    }

    /**
     * Estado del reparto adaptativo de una vista raíz.
     *
     * <p>Se guarda en la etiqueta de la raíz porque la vista no se reinfla al
     * rotar: hace falta recordar las medidas base para poder deshacer y repetir
     * el reparto las veces que haga falta.</p>
     */
    private static final class PageState {

        final int filterId;
        final int resultsId;
        int filterDp;
        boolean panesEnabled;

        View filters;
        View results;
        LinearLayout.LayoutParams filtersBase;
        LinearLayout.LayoutParams resultsBase;
        int filtersIndex;
        int resultsIndex;

        LinearLayout panes;
        NestedScrollView scroll;
        LinearLayout column;

        PageState(int filterId, int resultsId, int filterDp) {
            this.filterId = filterId;
            this.resultsId = resultsId;
            this.filterDp = filterDp;
        }
    }

    /**
     * Obtiene (o crea) el estado de la raíz y refresca las medidas base cuando
     * la estructura todavía es la del layout.
     */
    private static PageState stateOf(View root, int filterId, int resultsId,
                                     int filterDp) {
        if (!(root instanceof LinearLayout)) {
            return null;
        }
        Object tag = root.getTag();
        PageState state;
        if (tag instanceof PageState) {
            state = (PageState) tag;
        } else {
            if (tag != null) {
                // La etiqueta la usa otro componente: no se pisa.
                return null;
            }
            state = new PageState(filterId, resultsId, filterDp);
            root.setTag(state);
        }

        LinearLayout page = (LinearLayout) root;
        View filters = root.findViewById(filterId);
        View results = root.findViewById(resultsId);
        if (filters != null) {
            state.filters = filters;
        }
        if (results != null) {
            state.results = results;
        }
        if (state.filtersBase == null && filters != null
                && filters.getParent() == page
                && filters.getLayoutParams() instanceof LinearLayout.LayoutParams) {
            state.filtersBase = new LinearLayout.LayoutParams(
                    (LinearLayout.LayoutParams) filters.getLayoutParams());
            state.filtersIndex = page.indexOfChild(filters);
        }
        if (state.resultsBase == null && results != null
                && results.getParent() == page
                && results.getLayoutParams() instanceof LinearLayout.LayoutParams) {
            state.resultsBase = new LinearLayout.LayoutParams(
                    (LinearLayout.LayoutParams) results.getLayoutParams());
            state.resultsIndex = page.indexOfChild(results);
        }
        return state;
    }

    private static int dp(Context context, int value) {
        return (int) (context.getResources().getDisplayMetrics().density * value);
    }
}

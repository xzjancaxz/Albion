package com.dsh.albiontracker.ui;

import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;

/**
 * Convierte una pantalla de filtros + resultados en dos paneles cuando la
 * ventana es expandida (tablet o ventana flotante ancha).
 *
 * <p>El layout de móvil se queda igual: una columna con los filtros arriba.
 * En expandido, los filtros pasan a una columna de 340dp a la izquierda y la
 * lista ocupa el resto, sin duplicar vistas ni lógica.</p>
 */
public final class AdaptivePanes {

    private AdaptivePanes() {
    }

    /**
     * @param root       raíz vertical que contiene ambos paneles.
     * @param filterId   tarjeta de filtros.
     * @param resultsId  panel de resultados (lista + paginación).
     * @param filterDp   ancho de la columna de filtros en dp.
     */
    public static void apply(View root, int filterId, int resultsId, int filterDp) {
        if (!(root instanceof LinearLayout)) {
            return;
        }
        Context context = root.getContext();
        if (context == null || !WindowSize.isExpanded(context)) {
            return;
        }
        LinearLayout outer = (LinearLayout) root;
        View filters = root.findViewById(filterId);
        View results = root.findViewById(resultsId);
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
                dp(context, filterDp), LinearLayout.LayoutParams.WRAP_CONTENT);
        panes.addView(filters, filterParams);

        LinearLayout.LayoutParams resultsParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        panes.addView(results, resultsParams);
    }

    private static int dp(Context context, int value) {
        return (int) (context.getResources().getDisplayMetrics().density * value);
    }
}

package com.dsh.albiontracker.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.util.DisplayMetrics;

/**
 * Tamaños de ventana Material 3.
 *
 * <p>Los puntos de corte son los de Material Design 3: compacto (&lt; 600dp),
 * medio (600–839dp) y expandido (&ge; 840dp). La app es de móvil, pero en
 * tablet, ventana flotante o pantalla externa aprovecha el ancho disponible:
 * contenido centrado con un máximo legible, Ajustes en dos columnas y los KPI
 * de Inicio en una sola fila.</p>
 */
public final class WindowSize {

    public enum Size {
        COMPACT,
        MEDIUM,
        EXPANDED
    }

    /** Ancho a partir del cual la ventana deja de ser de móvil. */
    public static final int MEDIUM_DP = 600;
    /** Ancho a partir del cual hay sitio para dos paneles. */
    public static final int EXPANDED_DP = 840;
    /** Ancho máximo del contenido en pantallas grandes (líneas legibles). */
    public static final int MAX_CONTENT_DP = 960;

    private WindowSize() {
    }

    /** Clasifica un ancho en dp. Público para poder probarlo sin contexto. */
    public static Size classify(int widthDp) {
        if (widthDp >= EXPANDED_DP) {
            return Size.EXPANDED;
        }
        if (widthDp >= MEDIUM_DP) {
            return Size.MEDIUM;
        }
        return Size.COMPACT;
    }

    /** Tamaño actual de la ventana de la actividad. */
    public static Size of(Context context) {
        if (context == null) {
            return Size.COMPACT;
        }
        Configuration config = context.getResources().getConfiguration();
        return classify(config.screenWidthDp);
    }

    /** ¿Cabe una disposición de dos columnas? */
    public static boolean isAtLeastMedium(Context context) {
        return of(context) != Size.COMPACT;
    }

    /** ¿Cabe un diseño de dos paneles? */
    public static boolean isExpanded(Context context) {
        return of(context) == Size.EXPANDED;
    }

    /**
     * Margen lateral en píxeles para centrar el contenido en pantallas anchas.
     * En compacto devuelve 0 y no cambia nada.
     */
    public static int centeredInset(Context context) {
        if (context == null) {
            return 0;
        }
        int widthDp = context.getResources().getConfiguration().screenWidthDp;
        if (widthDp <= MAX_CONTENT_DP) {
            return 0;
        }
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        return (int) ((widthDp - MAX_CONTENT_DP) * metrics.density / 2f);
    }

    /** Columnas de Ajustes: una en móvil, dos a partir de 600dp. */
    public static int settingsColumns(Context context) {
        if (context == null) {
            return 1;
        }
        return columnsForWidth(context.getResources().getConfiguration().screenWidthDp);
    }

    /** Igual que {@link #settingsColumns(Context)} pero sin contexto, para probarlo. */
    public static int columnsForWidth(int widthDp) {
        return widthDp >= MEDIUM_DP ? 2 : 1;
    }
}

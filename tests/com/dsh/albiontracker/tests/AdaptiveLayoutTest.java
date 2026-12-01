package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.ui.WindowSize;

/** Comprueba los puntos de corte y las decisiones adaptativas sin contexto. */
public final class AdaptiveLayoutTest {

    private AdaptiveLayoutTest() {
    }

    public static void run() {
        Check.ok(WindowSize.classify(320) == WindowSize.Size.COMPACT,
                "320dp es compacto");
        Check.ok(WindowSize.classify(599) == WindowSize.Size.COMPACT,
                "599dp sigue siendo compacto");
        Check.ok(WindowSize.classify(600) == WindowSize.Size.MEDIUM,
                "600dp es medio");
        Check.ok(WindowSize.classify(839) == WindowSize.Size.MEDIUM,
                "839dp sigue siendo medio");
        Check.ok(WindowSize.classify(840) == WindowSize.Size.EXPANDED,
                "840dp es expandido");
        Check.ok(WindowSize.columnsForWidth(320) == 1,
                "una columna en móvil");
        Check.ok(WindowSize.columnsForWidth(600) == 2,
                "dos columnas desde 600dp");
        Check.ok(WindowSize.columnsForWidth(1200) == 2,
                "dos columnas en tablet");
        Check.ok(WindowSize.MAX_CONTENT_DP >= 840,
                "el ancho máximo no recorta el diseño de dos paneles");
    }
}

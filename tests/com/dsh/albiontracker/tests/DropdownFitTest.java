package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.ui.DropdownFit;

/**
 * Medición del desplegable anclado: comprueba con números reales que el menú
 * cabe entero cuando hay sitio, que se abre hacia el lado con más hueco cuando
 * no cabe, que la altura se recorta a filas completas y que respeta los
 * márgenes de la pantalla o de la hoja inferior.
 *
 * <p>La regla vive en {@link DropdownFit}, sin Android, así que se puede probar
 * en la JVM igual que el resto de cálculos puros del proyecto.</p>
 */
final class DropdownFitTest {

    private DropdownFitTest() {
    }

    static void run() {
        Check.group("Desplegable: medición de espacio");

        fitsEntireBelow();
        fitsEntireAbove();
        noFitUsesBiggerSideAndWholeRows();
        variableRowHeights();
        exactFitIsNotScrolled();
        designCapSnapsToWholeRows();
        respectsScreenMargins();
        tieOpensBelow();
        tinySpaceStillOpens();
    }

    /** Si el contenido cabe abajo, se abre entero y sin scroll. */
    private static void fitsEntireBelow() {
        int[] rows = {44, 44, 44};
        // 3 filas + 5 px de relleno arriba y abajo = 142.
        DropdownFit.Plan plan = DropdownFit.plan(
                100, 144, 0, 500, 4, 142, rows, 5, 340);
        Check.ok(!plan.dropUp, "cabe abajo: se abre hacia abajo");
        Check.eqNum("la altura es exactamente la del contenido", 142, plan.height);
        Check.ok(!plan.scroll, "si cabe entero no hay scroll");
        Check.eqNum("la última fila no se recorta", 3, plan.visibleRows);
        Check.eqNum("colgado justo debajo del campo", 148, plan.top);
    }

    /** Si solo cabe arriba, se abre hacia arriba sin recortar. */
    private static void fitsEntireAbove() {
        int[] rows = {44, 44, 44};
        DropdownFit.Plan plan = DropdownFit.plan(
                300, 344, 0, 360, 4, 142, rows, 5, 340);
        Check.ok(plan.dropUp, "cabe arriba: se abre hacia arriba");
        Check.eqNum("la altura sigue siendo la del contenido", 142, plan.height);
        Check.ok(!plan.scroll, "cabe entero arriba: sin scroll");
        Check.eqNum("la base queda sobre el campo", 154, plan.top);
        Check.ok(plan.top + plan.height <= 356,
                "el menú no se sale del borde inferior");
    }

    /** Sin hueco suficiente, elige el lado mayor y recorta a filas completas. */
    private static void noFitUsesBiggerSideAndWholeRows() {
        int[] rows = {44, 44, 44, 44, 44, 44, 44, 44};
        // 8 filas = 352 + 10 = 362; abajo hay 348 y el tope es 340.
        DropdownFit.Plan plan = DropdownFit.plan(
                300, 344, 0, 700, 4, 362, rows, 5, 340);
        Check.ok(!plan.dropUp, "hay más hueco abajo: se abre hacia abajo");
        Check.ok(plan.scroll, "no cabe: el menú se desplaza");
        Check.eqNum("la altura se recorta a 7 filas completas", 318, plan.height);
        Check.eqNum("no queda ninguna fila a medias", 7, plan.visibleRows);
        Check.eqNum("el menú se coloca bajo el campo", 348, plan.top);
        Check.ok(plan.top + plan.height <= 696,
                "respeta el margen inferior de la pantalla");
    }

    /** Las explicaciones hacen filas de distinta altura: también se respetan. */
    private static void variableRowHeights() {
        int[] rows = {52, 70, 52, 70, 52};
        // 296 + 12 = 308. Arriba 112 y abajo 196: caben tres filas (186).
        DropdownFit.Plan plan = DropdownFit.plan(
                120, 164, 0, 368, 4, 308, rows, 6, 340);
        Check.ok(!plan.dropUp, "se abre hacia el lado con más hueco");
        Check.ok(plan.scroll, "con explicaciones tampoco se recorta a medias");
        Check.eqNum("entran tres filas completas", 186, plan.height);
        Check.eqNum("y se cuentan tres filas", 3, plan.visibleRows);
    }

    /** Cabe justo: el borde de coincidencia no activa el scroll. */
    private static void exactFitIsNotScrolled() {
        int[] rows = {44, 44, 44};
        // 3 filas = 132 + 10 = 142; abajo hay exactamente 142.
        DropdownFit.Plan plan = DropdownFit.plan(
                100, 144, 0, 294, 4, 142, rows, 5, 340);
        Check.ok(!plan.dropUp, "cabe justo abajo: se abre abajo");
        Check.eqNum("altura exacta", 142, plan.height);
        Check.ok(!plan.scroll, "cabe justo: nada se desplaza");
    }

    /** Si el hueco supera el contenido pero el tope de diseño no, hay scroll. */
    private static void designCapSnapsToWholeRows() {
        int[] rows = {40, 40, 40, 40, 40, 40, 40, 40, 40};
        // 9 filas = 360 + 10 = 370; cabría abajo pero el tope es 250.
        DropdownFit.Plan plan = DropdownFit.plan(
                100, 144, 0, 700, 4, 370, rows, 5, 250);
        Check.ok(plan.scroll, "el tope de diseño obliga a desplazar");
        Check.eqNum("seis filas completas caben en el tope", 6 * 40 + 10,
                plan.height);
        Check.eqNum("se cuentan las seis filas", 6, plan.visibleRows);
    }

    /** Los márgenes se respetan también con la hoja inferior. */
    private static void respectsScreenMargins() {
        int[] rows = new int[10];
        for (int i = 0; i < rows.length; i++) {
            rows[i] = 40;
        }
        // Borde útil 110..490 (margen de 10 en ambos lados de la hoja).
        DropdownFit.Plan plan = DropdownFit.plan(
                150, 194, 100, 500, 10, 410, rows, 5, 340);
        Check.ok(!plan.dropUp, "abajo hay más hueco");
        Check.eqNum("seis filas completas", 6 * 40 + 10, plan.height);
        Check.ok(plan.top >= 110, "respeta el borde superior de la hoja");
        Check.ok(plan.top + plan.height <= 490,
                "respeta el borde inferior de la hoja");
    }

    /** Con el mismo hueco arriba y abajo, se prefiere abajo (natural). */
    private static void tieOpensBelow() {
        int[] rows = {50, 50, 50, 50, 50};
        DropdownFit.Plan plan = DropdownFit.plan(
                230, 270, 0, 500, 0, 260, rows, 5, 340);
        Check.ok(!plan.dropUp, "con empate se abre hacia abajo");
        Check.eqNum("cuatro filas completas", 4 * 50 + 10, plan.height);
        Check.ok(plan.scroll, "no cabe entero: hay scroll");
    }

    /** Ni una fila completa: se usa el hueco real en vez de no mostrar nada. */
    private static void tinySpaceStillOpens() {
        int[] rows = {44, 44, 44};
        DropdownFit.Plan plan = DropdownFit.plan(
                48, 92, 0, 140, 0, 142, rows, 5, 340);
        Check.ok(plan.height > 0, "siempre se abre con algo de altura");
        Check.ok(plan.scroll, "con muy poco hueco hay scroll");
        Check.eqNum("usa el hueco real disponible", 48, plan.height);
    }
}

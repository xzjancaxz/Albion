package com.dsh.albiontracker.ui;

/**
 * Cálculo puro del tamaño y la posición de un desplegable anclado.
 *
 * <p>Antes de abrir, {@link Dropdown} mide el contenido y el espacio real que
 * hay arriba y abajo del campo. Este ayudante decide, solo con números, si el
 * menú cabe entero, hacia qué lado se abre y qué altura máxima necesita cuando
 * no cabe. No toca Android: así la regla se puede probar en la JVM.</p>
 *
 * <p>Reglas:</p>
 * <ul>
 *   <li>Si el contenido cabe entero en el lado elegido (y no supera el tope de
 *       altura), se abre entero y sin scroll: la última fila nunca se recorta.</li>
 *   <li>Si no cabe, se abre hacia el lado con más hueco y la altura se recorta
 *       a un número ENTERO de filas. Así el primer y el último elemento
 *       visibles están completos: ninguna fila queda a medias.</li>
 *   <li>La posición respeta siempre un margen ({@code gap}) con el borde
 *       superior e inferior del área permitida: la pantalla o, dentro de una
 *       hoja inferior, el borde de la hoja.</li>
 * </ul>
 */
public final class DropdownFit {

    /** Resultado de la medición: lado, posición y altura visible. */
    public static final class Plan {
        /** {@code true} si el menú se abre hacia arriba del campo. */
        public final boolean dropUp;
        /** Coordenada superior del menú dentro del contenedor. */
        public final int top;
        /** Altura visible del menú (px). */
        public final int height;
        /** {@code true} si el contenido no cabe y hay que desplazarlo. */
        public final boolean scroll;
        /** Filas completas que caben en la altura visible. */
        public final int visibleRows;

        Plan(boolean dropUp, int top, int height, boolean scroll, int visibleRows) {
            this.dropUp = dropUp;
            this.top = top;
            this.height = height;
            this.scroll = scroll;
            this.visibleRows = visibleRows;
        }
    }

    private DropdownFit() {
    }

    /**
     * Calcula el plan de apertura.
     *
     * @param anchorTop     borde superior del campo (coordenadas del contenedor)
     * @param anchorBottom  borde inferior del campo
     * @param boundTop      borde superior permitido (pantalla o borde de la hoja)
     * @param boundBottom   borde inferior permitido
     * @param gap           margen que se deja con los bordes y con el campo
     * @param contentHeight alto medido del contenido completo
     * @param rowHeights    alto medido de cada fila, en orden
     * @param padding       relleno interior del menú arriba y abajo
     * @param maxHeight     tope de altura por diseño
     */
    public static Plan plan(int anchorTop, int anchorBottom,
                            int boundTop, int boundBottom, int gap,
                            int contentHeight, int[] rowHeights, int padding,
                            int maxHeight) {
        int safeGap = Math.max(0, gap);
        int safeMax = Math.max(0, maxHeight);
        int topLimit = boundTop + safeGap;
        int bottomLimit = Math.max(topLimit, boundBottom - safeGap);
        int safeContent = Math.max(0, contentHeight);

        int spaceAbove = Math.max(0, anchorTop - safeGap - topLimit);
        int spaceBelow = Math.max(0, bottomLimit - anchorBottom - safeGap);

        boolean fitsBelow = safeContent <= spaceBelow && safeContent <= safeMax;
        boolean fitsAbove = safeContent <= spaceAbove && safeContent <= safeMax;
        boolean dropUp;
        if (fitsBelow) {
            // El caso natural: cuelga del campo hacia abajo.
            dropUp = false;
        } else if (fitsAbove) {
            dropUp = true;
        } else {
            // No cabe en ninguno: se usa el lado con más hueco (empate: abajo).
            dropUp = spaceAbove > spaceBelow;
        }
        int available = dropUp ? spaceAbove : spaceBelow;
        int height;
        int rows;
        boolean scroll;
        if (fitsBelow || fitsAbove) {
            height = Math.min(safeContent, bottomLimit - topLimit);
            rows = rowHeights == null ? 0 : rowHeights.length;
            scroll = false;
        } else {
            int cap = Math.min(safeMax, available);
            int snapped = snappedHeight(cap, rowHeights, padding);
            if (snapped > 0) {
                height = Math.min(snapped, safeContent);
                rows = rowsFor(snapped, rowHeights, padding);
            } else {
                // Ni una fila completa: se usa el hueco real (mejor algo que
                // nada), aunque el borde recorte parte de la fila.
                height = Math.min(cap, safeContent);
                rows = 0;
            }
            scroll = height < safeContent;
        }
        if (height < 0) {
            height = 0;
        }

        int top;
        if (dropUp) {
            top = anchorTop - safeGap - height;
            if (top < topLimit) {
                top = topLimit;
            }
        } else {
            top = anchorBottom + safeGap;
        }
        int maxTop = bottomLimit - height;
        if (maxTop < topLimit) {
            maxTop = topLimit;
        }
        if (top > maxTop) {
            top = maxTop;
        }
        if (top < topLimit) {
            top = topLimit;
        }
        return new Plan(dropUp, top, height, scroll, rows);
    }

    /**
     * Altura resultante de mostrar solo filas completas: el mayor prefijo de
     * {@code rowHeights} (más el relleno) que no supere {@code cap}.
     */
    static int snappedHeight(int cap, int[] rowHeights, int padding) {
        if (rowHeights == null || rowHeights.length == 0) {
            return Math.max(0, cap);
        }
        int used = Math.max(0, padding) * 2;
        int best = 0;
        for (int i = 0; i < rowHeights.length; i++) {
            int next = used + Math.max(0, rowHeights[i]);
            if (next > cap) {
                break;
            }
            used = next;
            best = used;
        }
        return best;
    }

    /** Cuántas filas completas entran en {@code height}. */
    static int rowsFor(int height, int[] rowHeights, int padding) {
        if (rowHeights == null) {
            return 0;
        }
        int used = Math.max(0, padding) * 2;
        int rows = 0;
        for (int i = 0; i < rowHeights.length; i++) {
            int next = used + Math.max(0, rowHeights[i]);
            if (next > height) {
                break;
            }
            used = next;
            rows++;
        }
        return rows;
    }
}

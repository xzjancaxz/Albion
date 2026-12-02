package com.dsh.albiontracker.tests;

/**
 * El panel del selector de categorías ({@code TreePicker}) no se queda vacío.
 *
 * <p>Regresión real de la 9.1.0: el panel se medía al abrirlo, cuando la lectura
 * de {@code catalogTree()} aún estaba en curso y la lista no tenía filas. Se
 * quedaba con el alto de la cabecera y las opciones no se veían nunca, aunque
 * la consulta respondiera bien. La corrección vuelve a medir el panel tras
 * cada pintado.</p>
 *
 * <p>La medición en sí depende de Android (no hay emulador en la batería), así
 * que se vigila el contrato del código: que el repintado vuelva a medir y que
 * la altura se aplique al panel. La prueba en dispositivo se hizo aparte.</p>
 */
final class TreePickerLayoutTest {

    private static final String SOURCE =
            "src/com/dsh/albiontracker/ui/TreePicker.java";

    private TreePickerLayoutTest() {
    }

    static void run() {
        Check.group("Selector de categorías (alto del panel)");
        try {
            String source = Fs.read(SOURCE);

            Check.ok(source.contains("private void requestRemeasure()"),
                    "TreePicker tiene un recálculo del alto del panel");
            Check.ok(source.contains("private void remeasure()"),
                    "el recálculo mide y aplica la altura");

            int render = source.indexOf("private void render()");
            int next = source.indexOf("private void updateTitle()", render);
            Check.ok(render >= 0 && next > render,
                    "se localiza el método render() del selector");
            String renderBody = render >= 0 && next > render
                    ? source.substring(render, next) : "";
            Check.ok(renderBody.contains("requestRemeasure()"),
                    "render() vuelve a medir el panel después de pintar opciones");
            boolean publishes = renderBody.contains("adapter.notifyDataSetChanged()");
            Check.ok(publishes,
                    "render() publica las opciones en el adaptador");
            Check.ok(publishes
                            && renderBody.indexOf("adapter.notifyDataSetChanged()")
                            < renderBody.indexOf("requestRemeasure()"),
                    "la medición se pide después de publicar las opciones");

            int remeasure = source.indexOf("private void remeasure()");
            int remeasureEnd = source.indexOf("private void", remeasure + 10);
            String remeasureBody = remeasure >= 0
                    ? source.substring(remeasure,
                    remeasureEnd > remeasure ? remeasureEnd : source.length())
                    : "";
            Check.ok(remeasureBody.contains("panel.measure("),
                    "el panel se mide con el contenido actual");
            Check.ok(remeasureBody.contains("layout.height = height"),
                    "la nueva altura se aplica al panel");
            Check.ok(remeasureBody.contains("dropUp"),
                    "se respeta la colocación hacia arriba o hacia abajo");

            Check.ok(source.contains("picker.dropUp = dropUp")
                            && source.contains("picker.anchorY = y"),
                    "se guarda el ancla para recolocar al crecer");
        } catch (java.io.IOException error) {
            Check.ok(false, "no se pudo leer TreePicker.java: " + error.getMessage());
        }
    }
}

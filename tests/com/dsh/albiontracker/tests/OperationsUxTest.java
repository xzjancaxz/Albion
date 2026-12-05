package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.data.Operation;
import com.dsh.albiontracker.data.Operations;
import com.dsh.albiontracker.ui.Ui;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * Operaciones (paquete 2): chips de dos líneas, auto-scroll, calendario y
 * rango 1D/7D/31D, filtrado de lista y cifras, y anchura del importe.
 *
 * <p>La parte de cálculo se prueba sobre {@link Operations}, que no depende de
 * Android. Los layouts y el cableado de la pantalla se comprueban leyendo el
 * fuente, como el resto de la batería.</p>
 */
final class OperationsUxTest {

    private static final String SRC = "src/com/dsh/albiontracker";

    private OperationsUxTest() {
    }

    static void run() throws IOException {
        Check.group("Operaciones (día y rango)");
        ranges();

        Check.group("Operaciones (chips de dos líneas y auto-scroll)");
        chips();

        Check.group("Operaciones (calendario, rango y estados)");
        headerAndStates();

        Check.group("Operaciones (importes sin recorte)");
        amounts();
    }

    // ------------------------------------------------------------------
    // Cálculo puro: ventana de días y métricas acumuladas
    // ------------------------------------------------------------------

    private static void ranges() {
        // Un día local fijo; la resta se hace con Calendar para respetar el
        // horario de verano igual que Operations.rangeStart.
        long dayStart = day(2026, Calendar.DECEMBER, 5);
        long dayEnd = addDays(dayStart, 1);

        Check.eqNum("1D empieza en el día elegido", dayStart,
                Operations.rangeStart(dayStart, Operations.RANGE_DAY));
        Check.eqNum("7D empieza seis días antes", addDays(dayStart, -6),
                Operations.rangeStart(dayStart, Operations.RANGE_WEEK));
        Check.eqNum("31D empieza treinta días antes", addDays(dayStart, -30),
                Operations.rangeStart(dayStart, Operations.RANGE_MONTH));
        Check.eqNum("31D se queda en 31", 31,
                Operations.normalizeRange(Operations.RANGE_MONTH));
        Check.eqNum("7D se queda en 7", 7,
                Operations.normalizeRange(Operations.RANGE_WEEK));
        Check.eqNum("un rango desconocido cae en 1D", 1, Operations.normalizeRange(5));

        // Cuarenta compras manuales de 100, una por día, más una futura.
        List<Operation> many = new ArrayList<Operation>();
        for (int i = 0; i < 40; i++) {
            many.add(purchase(i + 1L, addDays(dayStart, -i) + 12L * 60L * 60L * 1000L));
        }
        many.add(purchase(99L, addDays(dayStart, 1) + 12L * 60L * 60L * 1000L));

        List<Operation> oneDay = Operations.inRange(many, dayStart, dayEnd);
        Check.eqNum("1D deja solo el día elegido", 1, oneDay.size());
        Check.eqNum("1D suma su gasto", 100L,
                Operations.metrics(oneDay, dayStart, dayEnd)[Operations.METRIC_SPENT]);

        List<Operation> week = Operations.inRange(many,
                Operations.rangeStart(dayStart, Operations.RANGE_WEEK), dayEnd);
        Check.eqNum("7D deja siete filas", 7, week.size());
        Check.eqNum("7D suma siete compras", 700L,
                Operations.rangeMetrics(many, dayStart, dayEnd,
                        Operations.RANGE_WEEK)[Operations.METRIC_SPENT]);
        Check.eqNum("el chip Todo cuenta solo la semana", 7,
                Operations.count(week, Operations.FILTER_ALL));
        Check.eqNum("el chip Compras cuenta solo la semana", 7,
                Operations.count(week, Operations.FILTER_PURCHASES));
        Check.eqNum("no hay ventas en la semana", 0,
                Operations.count(week, Operations.FILTER_SALES));

        List<Operation> month = Operations.inRange(many,
                Operations.rangeStart(dayStart, Operations.RANGE_MONTH), dayEnd);
        Check.eqNum("31D deja treinta y una filas", 31, month.size());
        Check.eqNum("31D suma treinta y una compras", 3_100L,
                Operations.rangeMetrics(many, dayStart, dayEnd,
                        Operations.RANGE_MONTH)[Operations.METRIC_SPENT]);

        // La fila de mañana no entra en ninguna ventana que termine hoy.
        Check.eqNum("la fila futura no entra en 1D", 1,
                Operations.inRange(many, dayStart, dayEnd).size());
        Check.eqNum("la fila futura no entra en 31D", 31, month.size());

        List<Operation> withNull = new ArrayList<Operation>();
        withNull.add(oneDay.get(0));
        withNull.add(null);
        Check.eqNum("las filas nulas no entran en la ventana", 1,
                Operations.inRange(withNull, dayStart, dayEnd).size());
        Check.eqNum("una ventana invertida queda vacía", 0,
                Operations.inRange(many, dayEnd, dayStart).size());
    }

    private static Operation purchase(long id, long at) {
        return Operation.fromTrade(id, "T4_BAG", "Bolsa", "Thetford",
                "buy", "direct", "manual", 1, 100L, 1, at);
    }

    // ------------------------------------------------------------------
    // Chips: dos líneas, contador y auto-scroll
    // ------------------------------------------------------------------

    private static void chips() throws IOException {
        String page = Fs.read(SRC + "/ui/pager/OperationsPage.java");
        Check.ok(page.contains("R.layout.chip_operations_filter"),
                "los chips usan su layout de dos líneas");
        Check.ok(page.contains("R.id.chip_operations_filter_label")
                        && page.contains("R.id.chip_operations_filter_count"),
                "el chip pinta etiqueta y contador por separado");
        Check.ok(page.contains("Operations.count(period, value)"),
                "el contador sale del periodo ya cargado en memoria");
        String es = Fs.read("res/values/strings_operations.xml");
        String en = Fs.read("res/values-en/strings.xml");
        Check.ok(es.contains("name=\"ops_filter_count\">( %1$d )</string>")
                        && en.contains("name=\"ops_filter_count\">( %1$d )</string>"),
                "el contador se pinta entre paréntesis");
        Check.ok(page.contains("chip.setSelected(active)")
                        && !page.contains("R.drawable.bg_chip"),
                "el activo se marca con estado, no con el gris de bg_chip");
        Check.ok(page.contains("scrollChipIntoView")
                        && page.contains("smoothScrollTo"),
                "al elegir un chip la fila se desplaza sola y suave");
        Check.ok(page.contains("target.post(new Runnable()"),
                "el desplazamiento se calcula tras el layout");

        String chip = Fs.read("res/layout/chip_operations_filter.xml");
        Check.ok(chip.contains("@+id/chip_operations_filter_label")
                        && chip.contains("@+id/chip_operations_filter_count"),
                "el layout del chip tiene las dos líneas");
        Check.ok(chip.contains("@drawable/bg_chip_filter")
                        && chip.contains("android:minHeight"),
                "el chip reutiliza el fondo de filtro y reserva alto");
        Check.ok(chip.contains("android:duplicateParentState=\"true\""),
                "las dos líneas heredan el estado activo del chip");
        Check.ok(chip.contains("android:textSize=\"12sp\"")
                        && chip.contains("android:textSize=\"11sp\""),
                "etiqueta y contador usan la escala tipográfica");

        String background = Fs.read("res/drawable/bg_chip_filter.xml");
        Check.ok(background.contains("@color/m3_surface")
                        && background.contains("@color/m3_outline")
                        && background.contains("@color/m3_secondary_container"),
                "el fondo copia los colores del chip de navegación");
        String textColor = Fs.read("res/color/chip_filter_text.xml");
        Check.ok(textColor.contains("@color/m3_on_surface_variant")
                        && textColor.contains("@color/m3_on_secondary_container"),
                "el texto copia el atenuado y el activo del chip de navegación");

        String pager = Fs.read(SRC + "/ui/pager/PagerActivity.java");
        Check.ok(pager.contains("R.id.pager_chips_scroll")
                        && pager.contains("scrollChipIntoView")
                        && pager.contains("smoothScrollTo"),
                "la barra superior también deja entero el chip activo");
    }

    // ------------------------------------------------------------------
    // Calendario, segmentado y estados de la lista
    // ------------------------------------------------------------------

    private static void headerAndStates() throws IOException {
        String page = Fs.read(SRC + "/ui/pager/OperationsPage.java");
        Check.ok(page.contains("R.layout.view_operations_header"),
                "la cabecera de periodo está en su layout");
        Check.ok(page.contains("R.id.ops_pick_day")
                        && page.contains("DateDialog.show("),
                "el botón de calendario abre el MaterialDatePicker");
        Check.ok(page.contains("MaterialDatePicker<Long>")
                        && page.contains("datePicker.dismissAllowingStateLoss()"),
                "el calendario se guarda y se cierra con la vista");
        Check.ok(page.contains("R.id.ops_range_group")
                        && page.contains("MaterialButtonToggleGroup.OnButtonCheckedListener"),
                "el segmentado 1D/7D/31D está atado a la vista");
        Check.ok(page.contains("Operations.rangeMetrics")
                        && page.contains("Operations.inRange"),
                "el día/rango recalcula cifras y lista en memoria");
        Check.ok(page.contains("R.string.ops_empty_period")
                        && page.contains("R.string.ops_empty_filter"),
                "el estado vacío distingue periodo y filtro");
        Check.ok(page.contains("R.string.ops_pick_day_desc"),
                "el botón de calendario anuncia la fecha activa");

        String header = Fs.read("res/layout/view_operations_header.xml");
        Check.ok(header.contains("@+id/ops_pick_day")
                        && header.contains("@+id/ops_range_group"),
                "la cabecera tiene calendario y segmentado");
        Check.ok(header.contains("@+id/ops_range_1d")
                        && header.contains("@+id/ops_range_7d")
                        && header.contains("@+id/ops_range_31d"),
                "el segmentado tiene 1D, 7D y 31D");
        Check.ok(header.contains("@style/SegmentedButton")
                        && header.contains("Widget.Material3.Button.TonalButton"),
                "el calendario y el segmentado usan los estilos existentes");

        String es = Fs.read("res/values/strings_operations.xml");
        String en = Fs.read("res/values-en/strings.xml");
        String[] keys = {
                "ops_header_day", "ops_header_range", "ops_range_1d", "ops_range_7d",
                "ops_range_31d", "ops_pick_day", "ops_pick_day_title",
                "ops_pick_day_desc", "ops_range_group",
                "ops_empty_period", "ops_empty_period_hint", "ops_empty_filter",
                "ops_empty_filter_hint", "ops_filter_chip_desc"
        };
        boolean allKeys = true;
        for (int i = 0; i < keys.length; i++) {
            if (!es.contains("name=\"" + keys[i] + "\"")
                    || !en.contains("name=\"" + keys[i] + "\"")) {
                allKeys = false;
            }
        }
        Check.ok(allKeys, "las claves nuevas del periodo existen en ES y EN");
    }

    // ------------------------------------------------------------------
    // Importe completo en filas con lápiz y/o ↺
    // ------------------------------------------------------------------

    private static void amounts() throws IOException {
        String page = Fs.read(SRC + "/ui/pager/OperationsPage.java");
        Check.ok(page.contains("amount.setSingleLine(true)")
                        && page.contains("amount.setEllipsize(null)"),
                "el importe va en una línea y sin elipsis");
        Check.ok(page.contains("card.addView(actions")
                        && page.contains("dp(44)")
                        && page.contains("actions.addView(edit")
                        && page.contains("actions.addView(undo")
                        && !page.contains("money.addView(edit"),
                "lápiz y ↺ van en una columna propia de ancho fijo");
        Check.ok(Ui.signed(73_926L).endsWith(" s"),
                "el importe largo conserva su «s»");
        Check.ok(Ui.signed(2_000L).endsWith(" s"),
                "el importe con miles conserva su «s»");
        Check.ok(Ui.money(32_390L).endsWith(" s"),
                "el importe sin signo conserva su «s»");
        Check.ok(!Ui.signed(73_926L).endsWith("."),
                "el importe no se corta con el punto final");
    }

    // ------------------------------------------------------------------
    // Fechas de prueba
    // ------------------------------------------------------------------

    private static long day(int year, int month, int date) {
        Calendar calendar = Calendar.getInstance();
        calendar.clear();
        calendar.set(year, month, date, 0, 0, 0);
        return calendar.getTimeInMillis();
    }

    private static long addDays(long millis, int days) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(millis);
        calendar.add(Calendar.DAY_OF_YEAR, days);
        return calendar.getTimeInMillis();
    }
}

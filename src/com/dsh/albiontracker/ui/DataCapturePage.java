package com.dsh.albiontracker.ui;

import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.fragment.app.Fragment;

import com.dsh.albiontracker.AppLog;
import com.dsh.albiontracker.R;
import com.dsh.albiontracker.data.CaptureSession;
import com.dsh.albiontracker.data.CaptureSessionItem;
import com.dsh.albiontracker.data.CaptureText;
import com.dsh.albiontracker.data.PriceLog;
import com.dsh.albiontracker.data.PriceLogRun;
import com.dsh.albiontracker.data.Repository;

import java.util.List;
import java.util.TimeZone;

/**
 * Página Resumen (sesiones y precios) dentro del pager de Datos.
 *
 * <p>Todo se lee de la base local y va en dos bloques dentro de un ÚNICO panel
 * redondeado: primero las <b>sesiones de captura</b> y después los <b>precios
 * actualizados</b>. Cada bloque conserva su propio scroll y su título fijo, con
 * una fila por elemento; al tocar una fila se abre su detalle (la sesión,
 * objeto por ciudad; la tanda de precios, objeto por objeto con el precio viejo
 * y el nuevo).</p>
 *
 * <p>Los precios no se listan uno a uno: se agrupan por tanda, es decir, por
 * sincronización. {@code price_log.run_id} es lo que las agrupa de forma exacta;
 * las filas anteriores al esquema 21 no tienen tanda y se agrupan por minuto,
 * que es lo único que comparten.</p>
 */
public final class DataCapturePage extends Fragment
        implements com.dsh.albiontracker.ui.pager.PageShown {

    /** Tandas de precio listadas (una fila por sincronización, de la más nueva a la más vieja). */
    private static final int PRICE_RUNS = 20;

    /** Sesiones listadas, de la más reciente a la más antigua. */
    private static final int SESSION_ROWS = 50;

    /**
     * Tope de filas en el detalle de una tanda.
     *
     * <p>Una sincronización completa cambia miles de precios y el diálogo es un
     * {@code LinearLayout}: sin tope se construirían miles de vistas de golpe.
     * Con el tope se avisa de cuántas quedan fuera.</p>
     */
    private static final int PRICE_DETAIL_ROWS = 300;

    /** Alto máximo del detalle dentro del diálogo, en fracción de la pantalla. */
    private static final float DIALOG_HEIGHT_FRACTION = 0.6f;

    private Repository repository;
    /** Mitad superior: sesiones de captura. */
    private LinearLayout sessionsContent;
    /** Mitad inferior: precios actualizados. */
    private LinearLayout pricesContent;

    /** Descarta pintados ya superados por una consulta más nueva. */
    private int renderToken;

    /** Diálogo de detalle abierto (se cierra con la vista). */
    private AlertDialog detailDialog;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle state) {
        // Como Mercado y Catálogo: un panel único que ocupa el resto de la
        // pantalla y lo que se desplaza es SU contenido, no la página entera.
        // Dentro quedan las dos mitades (sesiones y precios), cada una con su
        // propio scroll: unificarlas obligaría a atravesar todas las sesiones
        // para llegar a los precios.
        int pad = ClientUi.dp(getActivity(), 12);
        LinearLayout root = ClientUi.pageRoot(getActivity());
        LinearLayout panel = ClientUi.panel(getActivity(), root);
        sessionsContent = scrollCard(panel, pad,
                getString(R.string.dt_capture_sessions_title));
        pricesContent = scrollCard(panel, pad,
                getString(R.string.dt_capture_prices_title));
        repository = new Repository(getActivity());
        render();
        return root;
    }

    /**
     * Mitad del panel con su propio scroll y el título FIJO arriba: antes el
     * rótulo iba dentro del scroll y se perdía al bajar, dejando la lista sin
     * referencia de qué era. El fondo y las esquinas los pone el panel común,
     * así que aquí no se pinta tarjeta.
     */
    private LinearLayout scrollCard(LinearLayout panel, int pad, String title) {
        LinearLayout card = new LinearLayout(getActivity());
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        panel.addView(card, lp);
        ClientUi.section(getActivity(), card, title);
        ScrollView scroll = new ScrollView(getActivity());
        scroll.setFillViewport(true);
        LinearLayout content = new LinearLayout(getActivity());
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content);
        card.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT));
        return content;
    }

    /** Fila con el mismo bloque que usa Mercado/Catálogo (bg_input y margen). */
    private LinearLayout blockRow(android.app.Activity activity, LinearLayout parent) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setBackgroundResource(com.dsh.albiontracker.R.drawable.bg_card);
        int pad = ClientUi.dp(activity, 10);
        row.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = ClientUi.dp(activity, 6);
        parent.addView(row, lp);
        return row;
    }

    @Override
    public void onResume() {
        super.onResume();
        // La captura escribe cada minuto: al volver a la pestaña se repinta con
        // lo que haya ahora, sin que el usuario tenga que salir y entrar.
        render();
    }

    @Override
    public void onPageShown() {
        // Las páginas del paginador viven todas a la vez, así que volver a esta
        // no dispara onResume: sin esto, la pestaña se quedaba con lo que había
        // cuando se creó y una captura recién hecha no aparecía.
        render();
    }

    @Override
    public void onDestroyView() {
        // Primero se invalida el pintado en vuelo: si la consulta seguía
        // corriendo, su resultado ya no puede tocar la vista desmontada.
        renderToken++;
        if (repository != null) {
            try {
                repository.close();
            } catch (RuntimeException error) {
                AppLog.failure("DataCapturePage", "DataCapturePage#onDestroyView", error);
                // La vista ya se está desmontando: no hay dónde mostrar el aviso.
            }
            repository = null;
        }
        // El detalle abierto no puede sobrevivir a la vista.
        if (detailDialog != null) {
            detailDialog.dismiss();
            detailDialog = null;
        }
        super.onDestroyView();
    }

    /** Lee de la base en segundo plano y pinta con el resultado ya en la mano. */
    private void render() {
        if (sessionsContent == null || pricesContent == null || repository == null) {
            return;
        }
        final Repository repo = repository;
        final int token = ++renderToken;
        // El host se captura en el hilo principal, antes de lanzar la tarea.
        final android.app.Activity host = getActivity();
        if (host == null) {
            return;
        }
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                final List<PriceLogRun> runs;
                final List<CaptureSession> sessions;
                try {
                    runs = repo.priceLogRuns(PRICE_RUNS);
                    sessions = repo.captureSessions(SESSION_ROWS);
                } catch (RuntimeException error) {
                    // onDestroyView pudo cerrar la base con la consulta en
                    // vuelo: el resultado ya no interesa y no puede tumbar la app.
                    AppLog.failure("DataCapturePage", "DataCapturePage#render", error);
                    return;
                }
                host.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (token != renderToken || getActivity() == null) {
                            // Llegó tarde: hay otro pintado en curso.
                            return;
                        }
                        renderWith(host, runs, sessions);
                    }
                });
            }
        });
    }

    private void renderWith(android.app.Activity activity, List<PriceLogRun> runs,
                            List<CaptureSession> sessions) {
        if (sessionsContent == null || pricesContent == null) {
            return;
        }
        sessionsContent.removeAllViews();
        pricesContent.removeAllViews();
        long now = System.currentTimeMillis();
        // Las sesiones van primero: son lo que se mira al abrir la pestaña
        // (cuánto se capturó); los precios son el detalle de lo que cambió.
        // Las sesiones que no capturaron nada no se enseñan: eran filas con
        // «0 ofertas · 0 objetos» que solo hacían ruido.
        java.util.List<com.dsh.albiontracker.data.CaptureSession> withData =
                new java.util.ArrayList<com.dsh.albiontracker.data.CaptureSession>();
        for (int i = 0; sessions != null && i < sessions.size(); i++) {
            com.dsh.albiontracker.data.CaptureSession session = sessions.get(i);
            if (session != null && (session.offers() > 0 || session.items() > 0
                    || session.trades() > 0)) {
                withData.add(session);
            }
        }
        addSessionsBlock(activity, withData, now, sessionsContent);
        addPricesBlock(activity, runs, now, pricesContent);
    }

    // ------------------------------------------------------------------
    // Bloque 1: sesiones de captura
    // ------------------------------------------------------------------

    /** Una tarjeta gris para todo el bloque, con el título dentro y una fila por sesión. */
    private void addSessionsBlock(android.app.Activity activity, List<CaptureSession> sessions,
                                  long now, LinearLayout container) {
        LinearLayout block = container;
        if (sessions.isEmpty()) {
            ClientUi.empty(activity, block, android.R.drawable.ic_menu_agenda,
                    getString(R.string.dt_capture_sessions_empty_title),
                    getString(R.string.dt_capture_sessions_empty_hint));
            return;
        }
        for (int i = 0; i < sessions.size(); i++) {
            addSessionRow(activity, block, sessions.get(i), now);
        }
    }

    /** Una fila: cuándo, cuánto se capturó y su horario; se toca para el detalle. */
    private void addSessionRow(final android.app.Activity activity, LinearLayout block,
                               final CaptureSession session, long now) {
        LinearLayout row = blockRow(activity, block);
        row.addView(head(activity, getString(R.string.dt_capture_session_title),
                relative(session.startedAt(), now)));
        ClientUi.body(activity, row, summary(session));
        TextView schedule = muted(activity, schedule(session));
        schedule.setTextSize(12f);
        row.addView(schedule);
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                openSession(activity, session);
            }
        });
    }

    /** «14:05 → 14:37», o «14:05 → en curso» si la captura sigue abierta. */
    private String schedule(CaptureSession session) {
        TimeZone zone = TimeZone.getDefault();
        String start = CaptureText.clock(session.startedAt(), zone);
        String end = session.running()
                ? getString(R.string.dt_capture_running)
                : CaptureText.clock(session.endedAt(), zone);
        return getString(R.string.dt_capture_schedule_fmt, start, end);
    }

    /**
     * Detalle de una sesión: una tarjeta por objeto y, dentro, una línea por
     * ciudad con el número de ofertas y el rango de precio.
     *
     * <p>Las filas ya vienen agregadas de la base (una por objeto + ciudad):
     * aquí solo se agrupan por objeto para no repetir el nombre en cada
     * línea.</p>
     */
    private void openSession(final android.app.Activity activity, final CaptureSession session) {
        final Repository repo = repository;
        if (repo == null) {
            return;
        }
        final int token = renderToken;
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                if (token != renderToken || repository == null) {
                    // La vista ya se desmontó: no se consulta una base cerrada.
                    return;
                }
                final List<CaptureSessionItem> rows;
                try {
                    rows = repo.captureSessionItems(session.id());
                } catch (RuntimeException error) {
                    // Repository no captura RuntimeException: una SQLiteException
                    // aquí tumbaba el proceso entero.
                    AppLog.failure("DataCapturePage", "DataCapturePage#openSession", error);
                    return;
                }
                if (activity == null || token != renderToken) {
                    return;
                }
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (getActivity() == null || token != renderToken) {
                            return;
                        }
                        showSessionDialog(session, rows);
                    }
                });
            }
        });
    }

    private void showSessionDialog(CaptureSession session, List<CaptureSessionItem> rows) {
        android.app.Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        LinearLayout box = detailBox(activity);
        ClientUi.body(activity, box, schedule(session));
        ClientUi.body(activity, box, summary(session));
        if (rows.isEmpty()) {
            LinearLayout empty = ClientUi.card(activity, box);
            ClientUi.body(activity, empty, getString(R.string.dt_capture_detail_empty));
        } else {
            // Las filas llegan ordenadas por objeto y ciudad: se abre tarjeta
            // nueva cuando cambia el objeto.
            String currentItem = "";
            LinearLayout card = null;
            for (int i = 0; i < rows.size(); i++) {
                CaptureSessionItem row = rows.get(i);
                if (card == null || !row.itemId().equals(currentItem)) {
                    card = ClientUi.card(activity, box);
                    ClientUi.title(activity, card, row.itemName(), 15f);
                    currentItem = row.itemId();
                }
                ClientUi.body(activity, card, getString(R.string.dt_capture_item_row,
                        row.city(), count(R.plurals.dt_capture_offers, row.offers()),
                        Ui.money(row.minPrice()), Ui.money(row.maxPrice())));
            }
        }
        showDetailDialog(getString(R.string.dt_capture_session_title), box);
    }

    // ------------------------------------------------------------------
    // Bloque 2: precios actualizados, agrupados por tanda
    // ------------------------------------------------------------------

    /** Una tarjeta gris para todo el bloque, con el título dentro y una fila por tanda. */
    private void addPricesBlock(android.app.Activity activity, List<PriceLogRun> runs, long now,
                                LinearLayout container) {
        LinearLayout block = container;
        if (runs.isEmpty()) {
            ClientUi.empty(activity, block, android.R.drawable.ic_menu_recent_history,
                    getString(R.string.dt_capture_prices_empty_title),
                    getString(R.string.dt_capture_prices_empty_hint));
            return;
        }
        for (int i = 0; i < runs.size(); i++) {
            addPriceRunRow(activity, block, runs.get(i), now);
        }
    }

    /**
     * Una fila por actualización: «N precios · M objetos · K ciudades» y el
     * horario; se toca para ver objeto por objeto el precio viejo y el nuevo.
     */
    private void addPriceRunRow(final android.app.Activity activity, LinearLayout block,
                                final PriceLogRun run, long now) {
        LinearLayout row = blockRow(activity, block);
        row.addView(head(activity, priceSummary(run), relative(run.lastAt(), now)));
        TextView schedule = muted(activity, priceSchedule(run));
        schedule.setTextSize(12f);
        row.addView(schedule);
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                openPriceRun(activity, run);
            }
        });
    }

    /** «12 precios · 5 objetos · 3 ciudades», con el singular de cada idioma. */
    private String priceSummary(PriceLogRun run) {
        return getString(R.string.dt_capture_price_summary_fmt,
                count(R.plurals.dt_capture_prices_count, run.prices()),
                count(R.plurals.dt_capture_items, run.items()),
                count(R.plurals.dt_capture_cities, run.cities()));
    }

    /**
     * «14:05 → 14:06», o solo «14:05» si la tanda cupo en un minuto.
     *
     * <p>Una sincronización tarda segundos: repetir la misma hora dos veces
     * («14:05 → 14:05») solo haría ruido.</p>
     */
    private String priceSchedule(PriceLogRun run) {
        TimeZone zone = TimeZone.getDefault();
        String start = CaptureText.clock(run.firstAt(), zone);
        String end = CaptureText.clock(run.lastAt(), zone);
        if (start.equals(end)) {
            return start;
        }
        return getString(R.string.dt_capture_schedule_fmt, start, end);
    }

    /** Carga en segundo plano las filas de la tanda y abre su detalle. */
    private void openPriceRun(final android.app.Activity activity, final PriceLogRun run) {
        final Repository repo = repository;
        if (repo == null) {
            return;
        }
        final int token = renderToken;
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                if (token != renderToken || repository == null) {
                    // La vista ya se desmontó: no se consulta una base cerrada.
                    return;
                }
                // Una de más para saber si hay más de las que se enseñan.
                final List<PriceLog> rows;
                try {
                    rows = repo.priceLogRunRows(run.runId(),
                            run.minuteStart(), PRICE_DETAIL_ROWS + 1);
                } catch (RuntimeException error) {
                    // Repository no captura RuntimeException: una SQLiteException
                    // aquí tumbaba el proceso entero.
                    AppLog.failure("DataCapturePage", "DataCapturePage#openPriceRun", error);
                    return;
                }
                if (activity == null || token != renderToken) {
                    return;
                }
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (getActivity() == null || token != renderToken) {
                            return;
                        }
                        showPriceDialog(run, rows);
                    }
                });
            }
        });
    }

    /** Detalle de una tanda: una tarjeta por objeto y, dentro, ciudad · viejo → nuevo. */
    private void showPriceDialog(PriceLogRun run, List<PriceLog> rows) {
        android.app.Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        LinearLayout box = detailBox(activity);
        ClientUi.body(activity, box, priceSchedule(run));
        ClientUi.body(activity, box, priceSummary(run));
        if (rows.isEmpty()) {
            ClientUi.body(activity, box, getString(R.string.dt_capture_detail_empty));
        } else {
            int shown = Math.min(rows.size(), PRICE_DETAIL_ROWS);
            // Las filas llegan ordenadas por objeto: se abre tarjeta nueva
            // cuando cambia el objeto, así el nombre no se repite en cada línea.
            String currentItem = "";
            LinearLayout card = null;
            for (int i = 0; i < shown; i++) {
                PriceLog row = rows.get(i);
                if (card == null || !row.itemId().equals(currentItem)) {
                    card = ClientUi.card(activity, box);
                    ClientUi.title(activity, card, row.itemName(), 15f);
                    currentItem = row.itemId();
                }
                ClientUi.body(activity, card, getString(R.string.dt_capture_price_row,
                        row.city(), Ui.money(row.oldPrice()), Ui.money(row.newPrice())));
            }
            if (rows.size() > shown) {
                ClientUi.body(activity, box, getString(R.string.dt_capture_price_more,
                        rows.size() - shown));
            }
        }
        showDetailDialog(getString(R.string.dt_capture_prices_title), box);
    }

    // ------------------------------------------------------------------
    // Piezas compartidas por los dos bloques
    // ------------------------------------------------------------------

    /** Contenedor vertical con el mismo relleno que el resto de diálogos de datos. */
    private LinearLayout detailBox(android.app.Activity activity) {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = ClientUi.dp(activity, 14);
        box.setPadding(pad, pad, pad, pad);
        return box;
    }

    /**
     * Muestra el detalle midiendo antes su alto.
     *
     * <p>El panel va del alto del contenido, con tope: una lista larga se
     * comería la pantalla y dejaría el botón de cerrar fuera; una corta
     * quedaría con un hueco vacío enorme. Se mide lo ya montado (solo hay
     * texto, así que la medida es exacta) y se recorta al tope.</p>
     */
    private void showDetailDialog(String title, LinearLayout box) {
        android.app.Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        // El diálogo va oscuro y las filas en el gris M3: antes era al revés.
        TextView dialogTitle = new TextView(activity);
        dialogTitle.setText(title);
        dialogTitle.setTextSize(22f);
        dialogTitle.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        dialogTitle.setTextColor(getResources().getColor(R.color.m3_on_surface, null));
        int titlePad = ClientUi.dp(activity, 14);
        dialogTitle.setPadding(titlePad, titlePad, titlePad, ClientUi.dp(activity, 4));
        box.addView(dialogTitle, 0);

        int rowPad = ClientUi.dp(activity, 14);
        box.setPadding(rowPad, 0, rowPad, rowPad);
        box.setBackgroundColor(getResources().getColor(R.color.m3_surface, null));
        for (int i = 1; i < box.getChildCount(); i++) {
            View child = box.getChildAt(i);
            if (child instanceof LinearLayout) {
                child.setBackgroundResource(R.drawable.bg_card);
            }
        }

        ScrollView scroll = new ScrollView(activity);
        scroll.setBackgroundColor(getResources().getColor(R.color.m3_surface, null));
        scroll.addView(box);
        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        int dialogWidth = Math.max(240,
                metrics.widthPixels - 2 * ClientUi.dp(activity, 24));
        int unspecified = View.MeasureSpec.makeMeasureSpec(0,
                View.MeasureSpec.UNSPECIFIED);
        box.measure(View.MeasureSpec.makeMeasureSpec(dialogWidth,
                View.MeasureSpec.AT_MOST), unspecified);
        int maxHeight = Math.round(metrics.heightPixels * DIALOG_HEIGHT_FRACTION);
        scroll.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.min(Math.max(box.getMeasuredHeight(), 1), maxHeight)));

        detailDialog = new MaterialAlertDialogBuilder(activity)
                .setView(scroll)
                .setPositiveButton(getString(R.string.dt_capture_close), null)
                .create();
        detailDialog.show();
        if (detailDialog.getWindow() != null) {
            detailDialog.getWindow().setBackgroundDrawableResource(
                    R.drawable.bg_dialog_dark);
        }
    }

    /** Línea fina entre dos filas del mismo bloque: separa sin volver a tarjeta. */
    private void divider(android.app.Activity activity, LinearLayout block) {
        View line = new View(activity);
        line.setBackgroundColor(getResources().getColor(R.color.border, null));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Math.max(1, ClientUi.dp(activity, 1)));
        // La línea se pega a la fila de arriba: el hueco lo pone la propia fila.
        lp.topMargin = ClientUi.dp(activity, 2);
        block.addView(line, lp);
    }

    /** Cabecera de una fila: título a la izquierda y tiempo relativo a la derecha. */
    private LinearLayout head(android.app.Activity activity, String title, String right) {
        LinearLayout head = new LinearLayout(activity);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = ClientUi.title(activity, head, title, 15f);
        // title() añade la vista con parámetros por defecto; el peso empuja la
        // fecha al extremo derecho.
        name.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(muted(activity, right));
        return head;
    }

    /** Tiempo relativo con las plantillas del idioma activo. */
    private String relative(long at, long now) {
        return CaptureText.ago(at, now,
                getString(R.string.dt_capture_ago_now),
                getString(R.string.dt_capture_ago_min),
                getString(R.string.dt_capture_ago_hour),
                getString(R.string.dt_capture_ago_day),
                getString(R.string.dt_capture_ago_days));
    }

    /** Texto pequeño y apagado (fechas, horarios). */
    private TextView muted(android.app.Activity activity, String text) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextSize(12f);
        view.setTextColor(getResources().getColor(R.color.text_muted, null));
        return view;
    }

    /** «1 oferta» / «12 ofertas» y sus equivalentes en los otros tres recuentos. */
    private String count(int plurals, int value) {
        int safe = Math.max(0, value);
        return getResources().getQuantityString(plurals, safe, safe);
    }

    /**
     * Resumen de la sesión: «3 ofertas · 2 objetos · 1 ciudad · 0 trades».
     *
     * <p>Cada recuento pasa por {@code plurals} para que el singular sea el que
     * toca en cada idioma («1 ciudad» y no «1 ciudades»), y
     * {@link CaptureText#summary} solo coloca los cuatro en su sitio.</p>
     */
    private String summary(CaptureSession session) {
        return CaptureText.summary(getString(R.string.dt_capture_summary_fmt),
                count(R.plurals.dt_capture_offers, session.offers()),
                count(R.plurals.dt_capture_items, session.items()),
                count(R.plurals.dt_capture_cities, session.cities()),
                count(R.plurals.dt_capture_trades, session.trades()));
    }
}

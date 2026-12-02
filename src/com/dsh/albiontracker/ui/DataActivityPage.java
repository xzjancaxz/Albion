package com.dsh.albiontracker.ui;

import com.dsh.albiontracker.AppLog;

import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.fragment.app.Fragment;

import com.dsh.albiontracker.R;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Página Actividad dentro del pager de Datos. */
public final class DataActivityPage extends Fragment
        implements com.dsh.albiontracker.ui.pager.PageShown {

    /**
     * Aire de esta pantalla: tiene que entrar entera en 1080x2294 sin desplazar.
     *
     * <p>El contenido ocupaba 1,12 pantallas (2.252 px en una ventana de
     * 2.014 px), así que sobraban 238 px de scroll. Estos valores son los del
     * resto de la app menos un punto —8 dp de relleno en vez de 14, 6 dp de
     * separación en vez de 10— y con ellos cabe. No se toca ni un dato ni su
     * orden: solo el aire.</p>
     */
    private static final int CARD_PAD_DP = 8;

    /** Separación entre tarjetas de esta pantalla (antes 10 dp). */
    private static final int CARD_GAP_DP = 6;

    /** Alto fijo de las tres tarjetas de abajo, en dp (antes se repartían). */
    private static final int SECTION_HEIGHT_DP = 180;

    /** Cifras que se repintan con la captura, sin reconstruir la pantalla. */
    private TextView kpiSilver;
    private TextView kpiFame;
    private TextView kpiLoot;
    private TextView kpiGathered;
    private TextView kpiMobs;
    private TextView kpiKills;
    private TextView kpiDeaths;
    private TextView kpiRuns;
    private TextView captionSilver;
    private TextView captionFame;
    /** Contenedor del detalle de loot y recolección (se rehace al pintar). */
    private LinearLayout lootBox;
    private LinearLayout recentBox;
    /** Contenedor del detalle de mobs. */
    private LinearLayout mobsBox;
    /** Sesión pasada que se está viendo en esta misma pantalla (null = actual). */
    private com.dsh.albiontracker.data.activity.SessionRecord viewed;
    /** Últimos totales pintados de loot y mobs (para no reconstruir cada segundo). */
    private int lastLootPainted = -1;
    private int lastMobsPainted = -1;
    /** Descarta los nombres del catálogo de un pintado de loot ya superado. */
    private int lootToken;
    /** ¿La pantalla se pintó con una sesión en curso? (la auto-arranca el juego). */
    private boolean lastTickRunning;

    private LinearLayout content;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean ticking;

    /** Último diálogo modal abierto; se cierra en {@link #onDestroyView()}. */
    private AlertDialog visibleDialog;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle state) {
        // La página tiene su propio scroll: las tres tarjetas de abajo llevan
        // alto fijo (más grandes) y, si no caben, se desplaza la página. Cada
        // tarjeta conserva además su scroll interno para sus listas.
        LinearLayout root = ClientUi.pageRoot(getActivity());
        LinearLayout panel = ClientUi.panel(getActivity(), root);
        androidx.core.widget.NestedScrollView pageScroll =
                new androidx.core.widget.NestedScrollView(getActivity());
        pageScroll.setFillViewport(true);
        panel.addView(pageScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT));
        content = new LinearLayout(getActivity());
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = ClientUi.dp(getActivity(), 8);
        content.setPadding(pad, pad, pad, pad);
        pageScroll.addView(content, new android.widget.FrameLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        render();
        return root;
    }

    private SharedPreferences prefs() {
        return getActivity().getSharedPreferences("activity", 0);
    }

    private long started() {
        return prefs().getLong("session_start", 0L);
    }

    /** Cronómetro de la tarjeta superior: solo lo actualiza el tick. */
    private TextView timerView;

    private void render() {
        if (content == null) {
            return;
        }
        content.removeAllViews();
        lastLootPainted = -1;
        lastMobsPainted = -1;
        // La sesión REAL manda sobre la preferencia: si la captura se paró, la
        // píldora no puede seguir diciendo «Grabando», y si arrancó sola al
        // salir de la ciudad, tiene que decirlo.
        com.dsh.albiontracker.data.activity.ActivitySession live = session();
        long since = live == null ? 0L : live.activeSince();
        long start = since > 0L ? since : started();
        boolean running = live == null ? start > 0L : since > 0L;
        final boolean wasRunning = running;
        lastTickRunning = running;

        boolean showingPast = viewed != null;
        LinearLayout head = ClientUi.card(getActivity(), content, CARD_PAD_DP, CARD_GAP_DP);
        LinearLayout titleRow = new LinearLayout(getActivity());
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView badge = new TextView(getActivity());
        badge.setText(showingPast ? getString(R.string.dt_activity_past_badge)
                : running ? getString(R.string.dt_activity_recording)
                : getString(R.string.dt_activity_idle));
        badge.setTextSize(12f);
        badge.setTextColor(getResources().getColor(
                showingPast ? R.color.m3_on_secondary_container
                        : running ? R.color.green : R.color.m3_on_surface_variant, null));
        badge.setBackgroundResource(R.drawable.bg_chip);
        badge.setPadding(ClientUi.dp(getActivity(), 8), ClientUi.dp(getActivity(), 3),
                ClientUi.dp(getActivity(), 8), ClientUi.dp(getActivity(), 3));
        titleRow.addView(badge, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        String currentMap = running ? mapName(session()) : "";
        TextView title = new TextView(getActivity());
        title.setText(showingPast
                ? getString(R.string.dt_activity_past_title,
                new SimpleDateFormat("dd/MM HH:mm", Locale.US)
                        .format(new Date(viewed.startMillis)))
                : running ? (currentMap.length() > 0 ? currentMap
                : getString(R.string.dt_activity_city))
                : getString(R.string.dt_activity_no_session));
        title.setTextSize(18f);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(getResources().getColor(R.color.m3_on_surface, null));
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setPadding(ClientUi.dp(getActivity(), 10), ClientUi.dp(getActivity(), 8), 0, 0);
        titleRow.addView(title, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        timerView = new TextView(getActivity());
        timerView.setTextSize(18f);
        timerView.setTextColor(getResources().getColor(R.color.purple, null));
        if (showingPast) {
            timerView.setText(elapsedSeconds(viewed.durationSeconds));
        } else if (running) {
            timerView.setText(elapsed(start));
        }
        titleRow.addView(timerView);
        head.addView(titleRow);
        TextView detail = new TextView(getActivity());
        detail.setTextSize(12f);
        detail.setTextColor(getResources().getColor(R.color.text_secondary, null));
        detail.setPadding(0, ClientUi.dp(getActivity(), 4), 0, 0);
        if (showingPast) {
            detail.setText(viewed.mapName.length() == 0
                    ? dash() : viewed.mapName);
        } else if (running) {
            detail.setText(getString(R.string.dt_activity_started_today,
                    new SimpleDateFormat("HH:mm", Locale.US).format(new Date(start))));
        } else {
            detail.setText(getString(R.string.dt_activity_hint));
        }
        head.addView(detail);

        LinearLayout buttons = new LinearLayout(getActivity());
        buttons.setPadding(0, ClientUi.dp(getActivity(), 8), 0, 0);
        if (showingPast) {
            // Sin pantalla nueva: se vuelve a la sesión actual en esta misma.
            TextView back = new TextView(getActivity());
            back.setText(getString(R.string.dt_activity_back));
            style(back, true, true);
            buttons.addView(back, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            head.addView(buttons);
            back.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    viewed = null;
                    render();
                }
            });
        } else {
            TextView startButton = new TextView(getActivity());
            startButton.setText(running ? getString(R.string.dt_activity_new_session)
                    : getString(R.string.dt_activity_start_session));
            style(startButton, true, true);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            slp.rightMargin = ClientUi.dp(getActivity(), 8);
            buttons.addView(startButton, slp);
            TextView endButton = new TextView(getActivity());
            endButton.setText(getString(R.string.dt_activity_end_session));
            style(endButton, false, running);
            buttons.addView(endButton, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            head.addView(buttons);
            startButton.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    long now = System.currentTimeMillis();
                    com.dsh.albiontracker.data.activity.ActivitySession live = session();
                    if (live != null) {
                        if (wasRunning) {
                            // «Nueva sesión»: se empieza de cero a propósito.
                            live.reset(now);
                            live.startSession(now);
                        } else {
                            live.startSession(now);
                        }
                    }
                    prefs().edit().putLong("session_start", now).apply();
                    viewed = null;
                    render();
                }
            });
            endButton.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    askEnd();
                }
            });
        }

        LinearLayout row1 = ClientUi.statRow(getActivity(), content, 3);
        LinearLayout silverBox = ClientUi.statBox(getActivity(), row1,
                getString(R.string.dt_stat_silver), dash(), "—", "gold", true);
        kpiSilver = valueOf(silverBox);
        captionSilver = captionOf(silverBox);
        LinearLayout fameBox = ClientUi.statBox(getActivity(), row1,
                getString(R.string.dt_stat_fame), dash(), "—", "green", true);
        kpiFame = valueOf(fameBox);
        captionFame = captionOf(fameBox);
        LinearLayout row2 = ClientUi.statRow(getActivity(), content, 3);
        kpiLoot = valueOf(ClientUi.statBox(getActivity(), row2,
                getString(R.string.dt_stat_loot), dash(),
                getString(R.string.dt_stat_units), "purple", true));
        kpiGathered = valueOf(ClientUi.statBox(getActivity(), row2,
                getString(R.string.dt_stat_gathered), dash(),
                getString(R.string.dt_stat_units), "green", true));
        LinearLayout row3 = ClientUi.statRow(getActivity(), content, 3);
        kpiMobs = valueOf(ClientUi.statBox(getActivity(), row3,
                getString(R.string.dt_stat_mobs), dash(), "—", "gold", true));
        kpiKills = valueOf(ClientUi.statBox(getActivity(), row3,
                getString(R.string.dt_stat_kills), dash(), "—", "danger", true));
        LinearLayout row4 = ClientUi.statRow(getActivity(), content, 3);
        kpiDeaths = valueOf(ClientUi.statBox(getActivity(), row4,
                getString(R.string.dt_stat_deaths), dash(), "—", "danger", true));
        kpiRuns = valueOf(ClientUi.statBox(getActivity(), row4,
                getString(R.string.dt_activity_runs), dash(),
                getString(R.string.dt_activity_runs_short), "gold", true));

        if (showingPast) {
            paintRecord(viewed);
        } else {
            paintActivity(snapshot());
        }

        lootBox = sectionCard(content, getString(R.string.dt_activity_loot_title));
        paintLoot(showingPast ? viewed : null, snapshot(), lootBox);

        // La tarjeta de mobs se queda siempre; solo se ocultan sus filas
        // cuando no hay sesión en curso ni sesión pasada seleccionada.
        mobsBox = sectionCard(content, getString(R.string.dt_activity_mobs_title));
        if (showingPast) {
            paintMobs(viewed, null, mobsBox);
        } else if (running) {
            paintMobs(null, snapshot(), mobsBox);
        } else {
            ClientUi.body(getActivity(), mobsBox,
                    getString(R.string.dt_activity_mobs_no_session));
        }

        recentBox = sectionCard(content, getString(R.string.dt_activity_recent_sessions));
        paintRecent(recentBox);
    }

    /**
     * Sesiones recientes: una fila por sesión guardada. Al tocarla, esta misma
     * pantalla pasa a mostrar su detalle; «Volver» regresa a la sesión actual.
     */
    private void paintRecent(LinearLayout body) {
        if (body == null) {
            return;
        }
        body.removeAllViews();
        final java.util.List<com.dsh.albiontracker.data.activity.SessionRecord> records =
                loadSessions();
        if (records.isEmpty()) {
            ClientUi.body(getActivity(), body, getString(R.string.dt_activity_recent_empty));
            return;
        }
        TextView clearAll = new TextView(getActivity());
        clearAll.setText(getString(R.string.dt_activity_clear_all));
        clearAll.setTextSize(12f);
        clearAll.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        clearAll.setTextColor(getResources().getColor(R.color.m3_on_error_container, null));
        clearAll.setGravity(Gravity.END);
        clearAll.setPadding(0, ClientUi.dp(getActivity(), 2), 0, ClientUi.dp(getActivity(), 6));
        clearAll.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                visibleDialog = new MaterialAlertDialogBuilder(getActivity())
                        .setTitle(getString(R.string.dt_activity_clear_all_confirm))
                        .setMessage(getString(R.string.dt_activity_clear_all_confirm_desc))
                        .setPositiveButton(getString(R.string.dt_clear),
                                new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface dialog, int which) {
                                        clearSessions();
                                        viewed = null;
                                        render();
                                    }
                                })
                        .setNegativeButton(getString(R.string.cancel), null)
                        .show();
            }
        });
        body.addView(clearAll);
        for (int i = 0; i < records.size() && i < 50; i++) {
            final com.dsh.albiontracker.data.activity.SessionRecord record = records.get(i);
            final boolean selected = viewed != null && viewed.startMillis == record.startMillis;
            TextView row = new TextView(getActivity());
            row.setText(getString(R.string.dt_activity_recent_item,
                    new SimpleDateFormat("dd/MM HH:mm", Locale.US)
                            .format(new Date(record.startMillis))
                            + " · " + elapsedSeconds(record.durationSeconds)
                            + " · " + Ui.money(record.silver)));
            row.setTextSize(13f);
            if (selected) {
                row.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            }
            row.setTextColor(getResources().getColor(
                    selected ? R.color.purple : R.color.text_primary, null));
            row.setBackgroundResource(R.drawable.bg_card);
            int pad = ClientUi.dp(getActivity(), 12);
            row.setPadding(pad, pad, pad, pad);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = ClientUi.dp(getActivity(), 8);
            body.addView(row, lp);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    viewed = record;
                    render();
                }
            });
        }
    }

    /** Sesiones guardadas, de la más reciente a la más antigua. */
    private java.util.List<com.dsh.albiontracker.data.activity.SessionRecord> loadSessions() {
        java.util.List<com.dsh.albiontracker.data.activity.SessionRecord> out =
                new java.util.ArrayList<com.dsh.albiontracker.data.activity.SessionRecord>();
        String saved = prefs().getString("sessions", "");
        String[] lines = saved.split("\n");
        for (int i = 0; i < lines.length; i++) {
            com.dsh.albiontracker.data.activity.SessionRecord record =
                    com.dsh.albiontracker.data.activity.SessionRecord.decode(lines[i]);
            if (record != null) {
                out.add(record);
            }
        }
        return out;
    }

    /** Guarda una sesión al principio de la lista (tope 50). */
    private void saveSession(com.dsh.albiontracker.data.activity.SessionRecord record) {
        java.util.List<com.dsh.albiontracker.data.activity.SessionRecord> records =
                loadSessions();
        records.add(0, record);
        StringBuilder out = new StringBuilder();
        int limit = Math.min(records.size(), 50);
        for (int i = 0; i < limit; i++) {
            if (out.length() > 0) {
                out.append('\n');
            }
            out.append(records.get(i).encode());
        }
        prefs().edit().putString("sessions", out.toString()).apply();
    }

    private void clearSessions() {
        prefs().edit().remove("sessions").apply();
    }

    private void style(TextView view, boolean primary, boolean enabled) {
        view.setGravity(Gravity.CENTER);
        view.setTextSize(14f);
        view.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        view.setPadding(0, ClientUi.dp(getActivity(), 8), 0, ClientUi.dp(getActivity(), 8));
        if (primary) {
            view.setBackgroundResource(R.drawable.bg_btn_primary);
            view.setTextColor(getResources().getColor(R.color.black, null));
        } else {
            view.setBackgroundResource(R.drawable.bg_btn_secondary);
            view.setTextColor(getResources().getColor(
                    enabled ? R.color.text_primary : R.color.text_muted, null));
            if (!enabled) {
                view.setAlpha(0.5f);
            }
        }
    }

    private void askEnd() {
        // La sesión puede haberla arrancado sola el juego (cambio de mapa) sin
        // escribir la preferencia: manda la sesión real.
        long liveStart = started();
        com.dsh.albiontracker.data.activity.ActivitySession current = session();
        if (current != null && current.activeSince() > 0L) {
            liveStart = current.activeSince();
        }
        if (liveStart == 0L) {
            Ui.toast(getActivity(), getString(R.string.dt_activity_no_session));
            return;
        }
        visibleDialog = new MaterialAlertDialogBuilder(getActivity())
                .setTitle(getString(R.string.dt_activity_end_confirm))
                .setMessage(getString(R.string.dt_activity_end_confirm_desc))
                .setPositiveButton(getString(R.string.dt_activity_end),
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                long start = started();
                                com.dsh.albiontracker.data.activity.ActivitySession live =
                                        session();
                                if (live != null) {
                                    long since = live.activeSince();
                                    if (since > 0L) {
                                        start = since;
                                    }
                                    live.endSession();
                                }
                                long now = System.currentTimeMillis();
                                com.dsh.albiontracker.data.activity.ActivitySession.Snapshot snap =
                                        snapshot();
                                // Se guarda si hubo algún dato, dure lo que dure.
                                boolean hasData = snap != null && !snap.isEmpty();
                                if (start <= 0L || !hasData) {
                                    if (live != null) {
                                        live.clearCounters();
                                    }
                                    prefs().edit().putLong("session_start", 0L).apply();
                                    viewed = null;
                                    Ui.toast(getActivity(),
                                            getString(R.string.dt_activity_no_data));
                                    render();
                                    return;
                                }
                                // Se guarda el resumen completo (para poder
                                // abrirlo luego en esta misma pantalla) y se
                                // dejan las cifras a cero.
                                saveSession(com.dsh.albiontracker.data.activity.SessionRecord.of(
                                        snap, mapName(live), start, now));
                                if (live != null) {
                                    live.clearCounters();
                                }
                                prefs().edit().putLong("session_start", 0L).apply();
                                viewed = null;
                                render();
                            }
                        })
                .setNegativeButton(getString(R.string.cancel), null)
                .show();
    }

    /** Nombre legible del mapa de la sesión (o el id si no está en la tabla). */
    private String mapName(com.dsh.albiontracker.data.activity.ActivitySession live) {
        String zone = live == null ? "" : live.zone();
        if (zone.length() == 0) {
            try {
                zone = com.dsh.albiontracker.data.CaptureReceiver.stream().location();
            } catch (RuntimeException ignored) {
                // sin flujo no hay zona
            }
        }
        String name = com.dsh.albiontracker.data.MapIndex.name(getActivity(), zone);
        return name == null || name.length() == 0 ? zone : name;
    }

    private String elapsed(long start) {
        return elapsedSeconds(Math.max(0L, (System.currentTimeMillis() - start) / 1000L));
    }

    /** Duración como m:ss (o h:mm:ss), a partir de sus segundos. */
    private static String elapsedSeconds(long seconds) {
        long value = Math.max(0L, seconds);
        long hours = value / 3600L;
        long minutes = (value % 3600L) / 60L;
        long secs = value % 60L;
        if (hours > 0L) {
            return hours + ":" + (minutes < 10 ? "0" : "") + minutes
                    + ":" + (secs < 10 ? "0" : "") + secs;
        }
        return minutes + ":" + (secs < 10 ? "0" : "") + secs;
    }

    @Override
    public void onResume() {
        super.onResume();
        ticking = true;
        handler.removeCallbacks(tick);
        handler.postDelayed(tick, 1000L);
    }

    /**
     * La página vuelve a ser la visible: el cronómetro no corre mientras está
     * oculta y hay que reanudarlo al volver (cambiar de página no dispara
     * {@code onPause} porque las doce páginas viven a la vez).
     */
    @Override
    public void onPageShown() {
        if (!isResumed() || getView() == null) {
            return;
        }
        ticking = true;
        handler.removeCallbacks(tick);
        handler.post(tick);
    }

    @Override
    public void onPause() {
        ticking = false;
        handler.removeCallbacks(tick);
        super.onPause();
    }

    /** ¿Esta página es la que se ve ahora en el pager? */
    private boolean isPageVisible() {
        View view = getView();
        if (view == null) {
            return false;
        }
        android.view.ViewParent container = view.getParent();
        if (!(container instanceof View)) {
            return false;
        }
        android.view.ViewParent host = ((View) container).getParent();
        if (!(host instanceof com.dsh.albiontracker.ui.pager.SwipePager)) {
            return false;
        }
        com.dsh.albiontracker.ui.pager.SwipePager pager =
                (com.dsh.albiontracker.ui.pager.SwipePager) host;
        return pager.getCurrentItem() == pager.indexOfChild((View) container);
    }

    @Override
    public void onDestroyView() {
        // Los diálogos de la página (confirmaciones y detalle) pudieron quedar
        // abiertos: se cierran antes de soltar la vista.
        if (visibleDialog != null) {
            visibleDialog.dismiss();
            visibleDialog = null;
        }
        super.onDestroyView();
    }

    /*
     * Detalle de lo recogido y lo saqueado, con su icono y sus unidades.
     *
     * <p>Los eventos del juego dan el <b>número</b> del objeto; el catálogo
     * empaquetado ({@code item_index.txt}) lo convierte en el id de verdad para
     * sacar el nombre y el icono. Se muestran los ocho primeros de cada lista,
     * ordenados por unidades: es un resumen, no un inventario.</p>
     */
    /**
     * Tarjeta de sección con el título FIJO y una lista con su propio scroll.
     *
     * <p>Las tres (loot, mobs y sesiones) se reparten el alto sobrante a partes
     * iguales: antes crecían con el contenido y dejaban media pantalla vacía.</p>
     */
    private LinearLayout sectionCard(LinearLayout parent, String title) {
        LinearLayout card = new LinearLayout(getActivity());
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card);
        int pad = ClientUi.dp(getActivity(), 14);
        card.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = ClientUi.dp(getActivity(), 7);
        lp.bottomMargin = ClientUi.dp(getActivity(), 10);
        parent.addView(card, lp);
        TextView heading = ClientUi.section(getActivity(), card, title, 0, 3);
        heading.setTextSize(13f);
        androidx.core.widget.NestedScrollView scroll =
                new androidx.core.widget.NestedScrollView(getActivity());
        scroll.setVerticalScrollBarEnabled(true);
        LinearLayout body = new LinearLayout(getActivity());
        body.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(body, new android.widget.FrameLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        card.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        return body;
    }

    private void paintLoot(com.dsh.albiontracker.data.activity.SessionRecord record,
                           com.dsh.albiontracker.data.activity.ActivitySession.Snapshot snap,
                           LinearLayout body) {
        if (body == null) {
            return;
        }
        body.removeAllViews();
        java.util.Map<Integer, Integer> gathered = record != null
                ? record.gathered : (snap == null ? null : snap.gathered());
        java.util.Map<Integer, Integer> loot = record != null
                ? record.loot : (snap == null ? null : snap.loot());
        boolean any = (gathered != null && !gathered.isEmpty())
                || (loot != null && !loot.isEmpty());
        if (!any) {
            ClientUi.body(getActivity(), body, getString(R.string.dt_activity_loot_empty));
            return;
        }
        // El nombre de cada objeto sale del catálogo (SQLite): se lee en el hilo
        // de datos y las filas se pintan con los nombres ya en la mano. Antes la
        // consulta y la apertura de la base caían en el hilo principal, y el
        // tick de cada segundo volvía a pasar por aquí.
        final int token = ++lootToken;
        final java.util.List<java.util.Map.Entry<Integer, Integer>> gatheredRows =
                topLoot(gathered);
        final java.util.List<java.util.Map.Entry<Integer, Integer>> lootRows = topLoot(loot);
        // La Activity se toma en el hilo principal, antes de lanzar la tarea:
        // getActivity() no se puede llamar desde el hilo de datos.
        final android.app.Activity hostActivity = getActivity();
        if (hostActivity == null) {
            return;
        }
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                final String[] gatheredNames = lootNames(hostActivity, gatheredRows);
                final String[] lootItemNames = lootNames(hostActivity, lootRows);
                hostActivity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (token != lootToken) {
                            // Llegó tarde: hay otro pintado de loot en curso.
                            return;
                        }
                        android.app.Activity host = getActivity();
                        if (host == null) {
                            return;
                        }
                        body.removeAllViews();
                        if (!gatheredRows.isEmpty()) {
                            ClientUi.body(host, body, getString(R.string.dt_stat_gathered));
                            addLootRows(host, body, gatheredRows, gatheredNames);
                        }
                        if (!lootRows.isEmpty()) {
                            ClientUi.body(host, body, getString(R.string.dt_stat_loot));
                            addLootRows(host, body, lootRows, lootItemNames);
                        }
                    }
                });
            }
        });
    }

    /**
     * Los seis objetos que más aportan, de mayor a menor.
     *
     * <p>Seis en vez de ocho: es lo que entra sin desplazar. El orden no cambia,
     * así que se quedan fuera los que menos unidades aportan a la sesión.</p>
     */
    private java.util.List<java.util.Map.Entry<Integer, Integer>> topLoot(
            java.util.Map<Integer, Integer> items) {
        final int limit = 6;
        java.util.List<java.util.Map.Entry<Integer, Integer>> ordered =
                new java.util.ArrayList<java.util.Map.Entry<Integer, Integer>>();
        if (items == null || items.isEmpty()) {
            return ordered;
        }
        ordered.addAll(items.entrySet());
        java.util.Collections.sort(ordered,
                new java.util.Comparator<java.util.Map.Entry<Integer, Integer>>() {
                    @Override
                    public int compare(java.util.Map.Entry<Integer, Integer> left,
                                       java.util.Map.Entry<Integer, Integer> right) {
                        return right.getValue().compareTo(left.getValue());
                    }
                });
        while (ordered.size() > limit) {
            ordered.remove(ordered.size() - 1);
        }
        return ordered;
    }

    /**
     * Nombres localizados de esos objetos, leídos del catálogo en el hilo de datos.
     *
     * <p>Devuelve {@code null} en las posiciones sin nombre: quien pinta se queda
     * entonces con el id. La base se abre y se cierra aquí, nunca desde la UI;
     * la Activity llega capturada del hilo principal.</p>
     */
    private String[] lootNames(android.app.Activity activity,
            java.util.List<java.util.Map.Entry<Integer, Integer>> ordered) {
        String[] names = new String[ordered.size()];
        if (activity == null) {
            return names;
        }
        com.dsh.albiontracker.data.Repository repo = null;
        try {
            repo = new com.dsh.albiontracker.data.Repository(activity);
            for (int i = 0; i < ordered.size(); i++) {
                int index = ordered.get(i).getKey().intValue();
                String itemId = com.dsh.albiontracker.data.ItemIndex.uniqueId(activity, index);
                if (itemId == null || itemId.length() == 0) {
                    continue;
                }
                try {
                    com.dsh.albiontracker.data.Item item = repo.item(itemId);
                    if (item != null && item.localizedName().length() > 0) {
                        names[i] = item.localizedName();
                    }
                } catch (RuntimeException error) {
                    AppLog.failure("DataActivityPage", "DataActivityPage#lootNames", error);
                    // sin catálogo se queda el id
                }
            }
        } catch (RuntimeException error) {
            AppLog.failure("DataActivityPage", "DataActivityPage#lootNamesOpen", error);
            // sin base se pintan los ids
        } finally {
            if (repo != null) {
                try {
                    repo.close();
                } catch (RuntimeException error) {
                    AppLog.failure("DataActivityPage", "DataActivityPage#lootNamesClose", error);
                    // la conexión ya no se usa
                }
            }
        }
        return names;
    }

    /** Filas objeto + unidades, con el nombre ya resuelto (o el id si no lo hay). */
    private void addLootRows(android.app.Activity activity, LinearLayout parent,
                             java.util.List<java.util.Map.Entry<Integer, Integer>> ordered,
                             String[] names) {
        for (int i = 0; i < ordered.size(); i++) {
            int index = ordered.get(i).getKey().intValue();
            int units = ordered.get(i).getValue().intValue();
            String itemId = com.dsh.albiontracker.data.ItemIndex.uniqueId(activity, index);
            String name = names != null && i < names.length ? names[i] : null;
            if (name == null || name.length() == 0) {
                name = itemId;
            }
            parent.addView(lootRow(activity, itemId, name, units));
        }
    }

    /** Una fila: icono, nombre y unidades. */
    private View lootRow(android.app.Activity activity, String itemId, String name, int units) {
        return lootRow(activity, itemId, name, units, null);
    }

    /**
     * Una fila: icono, nombre y unidades.
     *
     * @param avatar retrato del mob; si viene, se usa en vez del icono de objeto
     */
    private View lootRow(android.app.Activity activity, String itemId, String name, int units,
                         String avatar) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        // Bloque como las filas del catálogo: fondo propio, esquinas y aire.
        row.setBackgroundResource(R.drawable.bg_card);
        int pad = ClientUi.dp(activity, 12);
        row.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams blockLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        blockLp.bottomMargin = ClientUi.dp(activity, 9);
        row.setLayoutParams(blockLp);
        ImageView icon = new ImageView(activity);
        // Los retratos de mob se ven más grandes: es la lista que se mira.
        int size = ClientUi.dp(activity, avatar != null && avatar.length() > 0 ? 40 : 22);
        icon.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        if (avatar != null && avatar.length() > 0) {
            MobIcons.load(icon, avatar, 48);
        } else if (itemId != null && itemId.length() > 0) {
            Icons.load(icon, itemId, 48);
        }
        row.addView(icon);
        TextView label = new TextView(activity);
        label.setText(name);
        label.setTextSize(13f);
        label.setTextColor(getResources().getColor(R.color.text_primary, null));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = ClientUi.dp(activity, 8);
        row.addView(label, lp);
        TextView count = new TextView(activity);
        count.setText(Ui.number(units));
        count.setTextSize(13f);
        count.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        count.setTextColor(getResources().getColor(R.color.gold, null));
        row.addView(count);
        return row;
    }

    /**
     * Fila de un mob: retrato grande (52 dp) y fila baja (~56 dp).
     *
     * <p>La imagen se ve más que antes sin que la fila crezca: el relleno
     * vertical mínimo compensa el icono más grande.</p>
     */
    private View mobRow(android.app.Activity activity, String name, int units,
                        String avatar) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.bg_card);
        int side = ClientUi.dp(activity, 12);
        int vertical = ClientUi.dp(activity, 2);
        row.setPadding(side, vertical, side, vertical);
        LinearLayout.LayoutParams blockLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        blockLp.bottomMargin = ClientUi.dp(activity, 9);
        row.setLayoutParams(blockLp);
        ImageView icon = new ImageView(activity);
        int size = ClientUi.dp(activity, 52);
        icon.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        if (avatar != null && avatar.length() > 0) {
            MobIcons.load(icon, avatar, 64);
        }
        row.addView(icon);
        TextView label = new TextView(activity);
        label.setText(name);
        label.setTextSize(13f);
        label.setTextColor(getResources().getColor(R.color.text_primary, null));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = ClientUi.dp(activity, 10);
        row.addView(label, lp);
        TextView count = new TextView(activity);
        count.setText(Ui.number(units));
        count.setTextSize(13f);
        count.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        count.setTextColor(getResources().getColor(R.color.gold, null));
        row.addView(count);
        return row;
    }

    /**
     * Detalle de mobs: nombre, retrato y muertes de cada tipo.
     *
     * <p>Al tocar una fila se abre su ficha: vida máxima, daño que le hiciste y
     * el desglose de cada muerte (los datos salen de {@code NewMob} y de los
     * {@code HealthUpdate}). Los cinco tipos más repetidos.</p>
     */
    private void paintMobs(com.dsh.albiontracker.data.activity.SessionRecord record,
                           com.dsh.albiontracker.data.activity.ActivitySession.Snapshot snap,
                           LinearLayout body) {
        if (body == null) {
            return;
        }
        body.removeAllViews();
        java.util.Map<Integer, Integer> byType = record != null
                ? record.mobsByType : (snap == null ? null : snap.mobsByType());
        final java.util.List<com.dsh.albiontracker.data.activity.ActivitySession.MobKill> kills =
                record != null ? record.mobKills : (snap == null ? null : snap.mobKills());
        if (byType == null || byType.isEmpty()) {
            ClientUi.body(getActivity(), body, getString(R.string.dt_activity_mobs_empty));
            return;
        }
        java.util.List<java.util.Map.Entry<Integer, Integer>> ordered =
                new java.util.ArrayList<java.util.Map.Entry<Integer, Integer>>(byType.entrySet());
        java.util.Collections.sort(ordered,
                new java.util.Comparator<java.util.Map.Entry<Integer, Integer>>() {
                    @Override
                    public int compare(java.util.Map.Entry<Integer, Integer> left,
                                       java.util.Map.Entry<Integer, Integer> right) {
                        return right.getValue().compareTo(left.getValue());
                    }
                });
        android.app.Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        for (int i = 0; i < ordered.size() && i < 5; i++) {
            final int index = ordered.get(i).getKey().intValue();
            final int times = ordered.get(i).getValue().intValue();
            String name = com.dsh.albiontracker.data.MobIndex.name(activity, index);
            if (name == null || name.length() == 0) {
                name = getString(R.string.dt_activity_mob_unknown, String.valueOf(index));
            }
            final String mobName = name;
            String avatar = com.dsh.albiontracker.data.MobIndex.avatar(activity, index);
            View row = mobRow(activity, name, times, avatar);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    showMobDetails(mobName, index, times, kills);
                }
            });
            body.addView(row);
        }
    }

    /**
     * Ficha de un mob: imagen grande, datos centrados y daño por personaje.
     *
     * @param deaths número de muertes del tipo (respaldo si no hay fichas)
     * @param kills  fichas de todas las muertes de la sesión
     */
    private void showMobDetails(String name, int index, int deaths,
                                java.util.List<com.dsh.albiontracker.data.activity.ActivitySession.MobKill>
                                        kills) {
        int maxHealth = -1;
        long damage = 0L;
        int found = 0;
        java.util.List<com.dsh.albiontracker.data.activity.ActivitySession.MobKill> ofType =
                new java.util.ArrayList<com.dsh.albiontracker.data.activity.ActivitySession.MobKill>();
        java.util.Map<String, long[]> totals = new java.util.LinkedHashMap<String, long[]>();
        java.util.Map<String, String> who = new java.util.HashMap<String, String>();
        if (kills != null) {
            for (int i = 0; i < kills.size(); i++) {
                com.dsh.albiontracker.data.activity.ActivitySession.MobKill kill =
                        kills.get(i);
                if (kill.index != index) {
                    continue;
                }
                found++;
                ofType.add(kill);
                if (kill.maxHealth > maxHealth) {
                    maxHealth = kill.maxHealth;
                }
                damage += kill.damage;
                if (kill.sources == null) {
                    continue;
                }
                for (int j = 0; j < kill.sources.size(); j++) {
                    com.dsh.albiontracker.data.activity.ActivitySession.MobKill.Source source =
                            kill.sources.get(j);
                    String key = source.self ? "self" : "id:" + source.objectId;
                    long[] total = totals.get(key);
                    if (total == null) {
                        total = new long[2];
                        totals.put(key, total);
                    }
                    total[0] += source.damage;
                    total[1] += source.hits;
                    if (!who.containsKey(key)) {
                        who.put(key, source.self
                                ? getString(R.string.dt_activity_damage_self)
                                : source.name.length() > 0 ? source.name
                                : getString(R.string.dt_activity_damage_unknown));
                    }
                }
            }
        }
        java.util.List<java.util.Map.Entry<String, long[]>> ordered =
                new java.util.ArrayList<java.util.Map.Entry<String, long[]>>(totals.entrySet());
        java.util.Collections.sort(ordered,
                new java.util.Comparator<java.util.Map.Entry<String, long[]>>() {
                    @Override
                    public int compare(java.util.Map.Entry<String, long[]> left,
                                       java.util.Map.Entry<String, long[]> right) {
                        return Long.compare(right.getValue()[0], left.getValue()[0]);
                    }
                });

        StringBuilder text = new StringBuilder();
        text.append(getString(R.string.dt_activity_mob_deaths,
                found > 0 ? found : deaths));
        if (maxHealth > 0) {
            text.append('\n').append(getString(R.string.dt_activity_mob_maxhp,
                    Ui.number(maxHealth)));
        }
        if (damage > 0L) {
            text.append('\n').append(getString(R.string.dt_activity_mob_damage,
                    Ui.number(damage)));
        }
        if (!ordered.isEmpty()) {
            text.append('\n').append(getString(R.string.dt_activity_damage_by));
            for (int i = 0; i < ordered.size() && i < 6; i++) {
                java.util.Map.Entry<String, long[]> entry = ordered.get(i);
                text.append('\n').append(getString(R.string.dt_activity_damage_source,
                        who.get(entry.getKey()), Ui.number(entry.getValue()[0]),
                        entry.getValue()[1]));
            }
        }
        if (!ofType.isEmpty()) {
            text.append('\n').append(getString(R.string.dt_activity_mob_detail_by));
            for (int i = 0; i < ofType.size() && i < 6; i++) {
                com.dsh.albiontracker.data.activity.ActivitySession.MobKill kill =
                        ofType.get(i);
                text.append('\n').append(getString(R.string.dt_activity_mob_kill_line,
                        kill.maxHealth > 0 ? Ui.number(kill.maxHealth) : "—",
                        Ui.number(kill.damage), kill.hits));
            }
            if (ofType.size() > 6) {
                text.append('\n').append(getString(R.string.dt_activity_mob_more,
                        ofType.size() - 6));
            }
        } else if (deaths > 0) {
            text.append('\n').append(getString(R.string.dt_activity_mob_no_detail));
        }

        android.app.Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = ClientUi.dp(activity, 16);
        body.setPadding(pad, ClientUi.dp(activity, 8), pad, 0);
        String avatar = com.dsh.albiontracker.data.MobIndex.avatar(activity, index);
        if (avatar != null && avatar.length() > 0) {
            ImageView icon = new ImageView(activity);
            int size = ClientUi.dp(activity, 150);
            icon.setLayoutParams(new LinearLayout.LayoutParams(size, size));
            MobIcons.load(icon, avatar, 200);
            body.addView(icon);
        }
        TextView info = new TextView(activity);
        info.setText(text.toString());
        info.setTextSize(14f);
        info.setGravity(Gravity.CENTER);
        info.setTextColor(getResources().getColor(R.color.text_primary, null));
        info.setPadding(0, ClientUi.dp(activity, 10), 0, 0);
        body.addView(info);
        // Título centrado (el de serie sale a la izquierda).
        TextView title = new TextView(activity);
        title.setText(name);
        title.setTextSize(18f);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(getResources().getColor(R.color.text_primary, null));
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, ClientUi.dp(activity, 6), 0, 0);
        // Botón propio dentro de la ficha: así queda centrado de verdad, no
        // como el botón de serie (que el tema pega a la derecha).
        TextView accept = new TextView(activity);
        accept.setText(android.R.string.ok);
        accept.setTextSize(14f);
        accept.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        accept.setTextColor(getResources().getColor(R.color.purple, null));
        accept.setGravity(Gravity.CENTER);
        accept.setAllCaps(true);
        accept.setLetterSpacing(0.06f);
        accept.setPadding(0, ClientUi.dp(activity, 14), 0, ClientUi.dp(activity, 6));
        body.addView(accept, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        final AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setCustomTitle(title)
                .setView(body)
                .create();
        accept.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                dialog.dismiss();
            }
        });
        visibleDialog = dialog;
        dialog.show();
        // Ancho ajustado al contenido: antes se estiraba casi a pantalla
        // completa y dejaba vacíos grandes a los lados.
        android.util.DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
        int width = Math.min(ClientUi.dp(activity, 320),
                (int) (metrics.widthPixels * 0.80f));
        if (dialog.getWindow() != null) {
            dialog.getWindow().setLayout(width,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    /** Vuelca las cifras de una sesión pasada (el tick no las toca). */
    private void paintRecord(com.dsh.albiontracker.data.activity.SessionRecord record) {
        if (record == null) {
            return;
        }
        setValue(kpiSilver, Ui.number(record.silver));
        setValue(kpiFame, Ui.number(record.fame));
        setValue(kpiLoot, Ui.number(record.lootUnits));
        setValue(kpiGathered, Ui.number(record.gatheredUnits));
        setValue(kpiMobs, Ui.number(record.mobs));
        setValue(kpiKills, Ui.number(record.kills));
        setValue(kpiDeaths, Ui.number(record.deaths));
        setValue(kpiRuns, Ui.number(record.runs));
        long silverHour = record.silverPerHour();
        long fameHour = record.famePerHour();
        setValue(captionSilver, silverHour < 0L ? "—"
                : getString(R.string.dt_activity_per_hour, Ui.number(silverHour)));
        setValue(captionFame, fameHour < 0L ? "—"
                : getString(R.string.dt_activity_per_hour, Ui.number(fameHour)));
    }

    /** Marcador de "sin dato todavía"; no es un cero, es una incógnita. */
    private String dash() {
        return getString(R.string.main_placeholder);
    }

    /** La cifra grande de una caja de estadística (es su segundo hijo). */
    private static TextView valueOf(LinearLayout box) {
        if (box == null || box.getChildCount() < 2) {
            return null;
        }
        View child = box.getChildAt(1);
        return child instanceof TextView ? (TextView) child : null;
    }

    /** La leyenda pequeña de una caja de estadística (es su tercer hijo). */
    private static TextView captionOf(LinearLayout box) {
        if (box == null || box.getChildCount() < 3) {
            return null;
        }
        View child = box.getChildAt(2);
        return child instanceof TextView ? (TextView) child : null;
    }

    /* Cifras de la captura en curso (copia consistente, no el objeto vivo). */
    /** Sesión viva que llena la captura (null si el flujo no está disponible). */
    private com.dsh.albiontracker.data.activity.ActivitySession session() {
        try {
            return com.dsh.albiontracker.data.CaptureReceiver.stream().activity();
        } catch (RuntimeException error) {
            return null;
        }
    }

    private com.dsh.albiontracker.data.activity.ActivitySession.Snapshot snapshot() {
        try {
            return com.dsh.albiontracker.data.CaptureReceiver.stream().activity().snapshot();
        } catch (RuntimeException error) {
            return null;
        }
    }

    /**
     * Vuelca las cifras de la captura en las tarjetas.
     *
     * <p>Mientras no haya eventos se enseña «—»: antes eran seis ceros fijos y
     * parecía una sesión medida cuando en realidad no había ni un dato.</p>
     */
    private void paintActivity(com.dsh.albiontracker.data.activity.ActivitySession.Snapshot snap) {
        boolean has = snap != null && !snap.isEmpty();
        setValue(kpiSilver, has ? Ui.number(snap.silver()) : dash());
        setValue(kpiFame, has ? Ui.number(snap.fame()) : dash());
        setValue(kpiLoot, has ? Ui.number(snap.lootUnits()) : dash());
        setValue(kpiGathered, has ? Ui.number(snap.gatheredUnits()) : dash());
        setValue(kpiMobs, has ? Ui.number(snap.mobs()) : dash());
        setValue(kpiKills, has ? Ui.number(snap.kills()) : dash());
        setValue(kpiDeaths, has ? Ui.number(snap.deaths()) : dash());
        setValue(kpiRuns, has ? Ui.number(snap.runs()) : dash());
        // Plata y fama por hora en la leyenda que ya tenía la tarjeta: con la
        // sesión recién abierta no se calcula (haría falta un minuto).
        long now = System.currentTimeMillis();
        long silverHour = snap == null ? -1L : snap.silverPerHour(now);
        long fameHour = snap == null ? -1L : snap.famePerHour(now);
        setValue(captionSilver, silverHour < 0L ? "—"
                : getString(R.string.dt_activity_per_hour, Ui.number(silverHour)));
        setValue(captionFame, fameHour < 0L ? "—"
                : getString(R.string.dt_activity_per_hour, Ui.number(fameHour)));
    }

    private static void setValue(TextView view, String text) {
        if (view != null && !text.contentEquals(view.getText())) {
            view.setText(text);
        }
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!ticking) {
                return;
            }
            if (!isPageVisible()) {
                // Otra página del pager está a la vista: se para el tick y
                // onPageShown lo reanuda al volver, en vez de repintar una
                // vista oculta cada segundo.
                ticking = false;
                return;
            }
            // Con una sesión pasada a la vista no hay nada que refrescar: el
            // cronómetro y las cifras están congelados.
            if (viewed == null) {
                com.dsh.albiontracker.data.activity.ActivitySession live = session();
                long since = live == null ? 0L : live.activeSince();
                long start = since > 0L ? since : started();
                // La sesión la arranca sola el juego al cambiar de mapa: al
                // pasar de «sin sesión» a «en curso» hay que rehacer la
                // pantalla (píldora, botones y tarjeta de mobs).
                if ((since > 0L) != lastTickRunning) {
                    render();
                    handler.postDelayed(this, 1000L);
                    return;
                }
                if (timerView != null && start > 0L) {
                    timerView.setText(elapsed(start));
                }
                // Las cifras se actualizan en su sitio: repintar la pantalla
                // entera cada segundo es lo que impedía hacer scroll.
                com.dsh.albiontracker.data.activity.ActivitySession.Snapshot snap =
                        snapshot();
                paintActivity(snap);
                // Loot y mobs cambian cuando matas o coges: se repintan solo
                // cuando su total cambia, no cada segundo.
                if (snap != null && since > 0L) {
                    if (mobsBox != null && snap.mobs() != lastMobsPainted) {
                        lastMobsPainted = snap.mobs();
                        paintMobs(null, snap, mobsBox);
                    }
                    int units = snap.lootUnits() + snap.gatheredUnits();
                    if (lootBox != null && units != lastLootPainted) {
                        lastLootPainted = units;
                        paintLoot(null, snap, lootBox);
                    }
                }
            }
            handler.postDelayed(this, 1000L);
        }
    };
}

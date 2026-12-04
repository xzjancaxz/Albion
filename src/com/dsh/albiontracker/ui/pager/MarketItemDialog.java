package com.dsh.albiontracker.ui.pager;

import com.dsh.albiontracker.AppLog;

import android.app.Activity;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.data.Item;
import com.dsh.albiontracker.data.PriceApi;
import com.dsh.albiontracker.data.PriceApiException;
import com.dsh.albiontracker.data.Repository;
import com.dsh.albiontracker.ui.AlertCheck;
import com.dsh.albiontracker.ui.DataThread;
import com.dsh.albiontracker.ui.GoldChart;
import com.dsh.albiontracker.ui.Icons;
import com.dsh.albiontracker.ui.Ui;
import com.google.android.material.button.MaterialButtonToggleGroup;

import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Ficha de un objeto del Mercado ({@code dialog_price}).
 *
 * <p>Es el mismo diálogo de objeto que el Catálogo pero con edición: título,
 * subtítulo con tier, encantamiento, calidad y tipo; rejilla 3x3 con los ocho
 * mercados (ciudad, precio y "17/11 16h05 · hace 12 min") y "Sincronizar
 * objeto" en la novena celda; histórico de 1/7/30 días; y debajo el campo de
 * precio con Guardar y Quitar, que se aplican al mercado y la calidad de la
 * pantalla (la ciudad elegida en la rejilla manda para esas acciones, el
 * favorito y el aviso).</p>
 *
 * <p>Vivía dentro de {@link MarketPage} y leía sus campos privados (calidad
 * activa, mercado de la pantalla, mapas de precios y el adaptador). Ahora
 * recibe Activity, Repository, Item y un {@link Host} con las pocas respuestas
 * que sí dependen de la página: qué calidad se está mostrando, qué mercado hay
 * activo, con qué etiqueta se llama cada calidad y los dos avisos con los que
 * la fila de la lista se entera de un guardado o de un borrado. Así el diálogo
 * entero se lee sin saltar a la página.</p>
 *
 * <p>Toda la E/S y la red van fuera del hilo principal; los errores de datos se
 * reducen a un Toast y nunca cierran la pantalla.</p>
 */
final class MarketItemDialog {

    /**
     * Celdas de mercado de la rejilla 3x3 del diálogo: las ocho primeras para
     * los mercados y la novena para el botón "Sincronizar objeto".
     */
    private static final int GRID_CELLS = 8;

    /**
     * Edad máxima de un precio guardado para no volver a descargarlo desde la
     * ficha (ms): 10 minutos, la misma ventana que usa el resto de la app.
     */
    private static final long SYNC_FRESH_MS = 10L * 60L * 1000L;

    /**
     * Pausa entre mercados al sincronizar un objeto desde el diálogo (ms):
     * el mismo ritmo que el diálogo del Catálogo.
     */
    private static final long SYNC_ITEM_PAUSE_MS = 200L;

    /**
     * Lo que la ficha necesita de la página, y nada más.
     *
     * <p>Son getters y avisos de una línea; el estado de la pantalla sigue
     * viviendo en {@link MarketPage}. Se prefiere esto a pasar la página entera
     * para que el diálogo no pueda tocar campos que no le tocan.</p>
     */
    interface Host {

        /** Calidad activa de la pantalla (0 = "Todas"). */
        int qualityFilter();

        /** Calidad real del objeto: la del filtro o la del precio mostrado. */
        int qualityOf(Item item);

        /** Etiqueta de una calidad 1..5 ("Normal".."Obra Maestra"). */
        String qualityLabel(int value);

        /**
         * Claves de mercado en el orden de {@link Repository#markets()}; son
         * las celdas de la rejilla.
         */
        String[] markets();

        /** Mercado concreto de la pantalla, o {@code null} con "Todos". */
        String screenMarket();

        /** Índice acotado del mercado de la pantalla dentro de {@link #markets()}. */
        int screenMarketIndex();

        /** Oferta más barata guardada del objeto (ciudad, precio y calidad). */
        Repository.Deal cheapestOf(String itemId);

        /** La página sigue viva para tocar sus vistas. */
        boolean alive();

        /**
         * Un precio se guardó a mano desde la ficha: la fila de la lista debe
         * enseñarlo (si el mercado guardado es el que la fila pinta).
         */
        void onPriceEdited(Item item, String market, long value);

        /**
         * La sincronización de la ficha trajo un precio nuevo: la fila de la
         * lista se repinta sin recargar todo.
         */
        void onPriceSynced(Item item, long value);

        /** Un precio se borró: la fila deja de enseñarlo y se recalcula la oferta. */
        void onPriceRemoved(Item item);
    }

    private final Activity activity;

    private final Repository repository;

    /** Objeto de la ficha: no cambia mientras el diálogo está abierto. */
    private final Item item;

    private final Host host;

    /** Diálogo abierto; {@code null} antes de {@link #show()} y al cerrarse. */
    private AlertDialog dialog;

    /** Diálogo de "crear aviso" abierto desde la ficha; también se cierra al salir. */
    private AlertDialog alertDialog;

    /** Ciudad elegida en la rejilla; manda para guardar, favorito y aviso. */
    private String dialogMarketSel;

    /** Descarta lecturas antiguas de la lista de precios del diálogo. */
    private int priceToken;

    /** Descarta lecturas antiguas del favorito (ciudad o toque de la estrella). */
    private int favoriteToken;

    /**
     * Estado optimista de la estrella para la ciudad elegida: lo comparten la
     * lectura inicial, la recarga al cambiar de ciudad y el toque del usuario.
     */
    private boolean favorite;

    /** Descarta series de histórico antiguas (cambio de ciudad). */
    private int historyToken;

    /** Días de histórico: siempre los últimos 31 (el máximo de la API). */
    private static final int HISTORY_DAYS = 31;

    /** Días de la última serie de histórico pedida: se recarga al cambiar de ciudad. */
    private int historyDays = HISTORY_DAYS;

    /** Gráfica del histórico, para recargarla con la ciudad elegida. */
    private GoldChart historyChart;

    /** Se activa al cerrar el diálogo o la vista: no se toca ninguna vista más. */
    private boolean closed;

    /** Aviso de error de datos: se reduce a {@code err_storage}, nunca cierra. */
    private final Runnable errorToast = new Runnable() {
        @Override
        public void run() {
            if (!alive()) {
                return;
            }
            Ui.toast(activity, R.string.err_storage);
        }
    };

    MarketItemDialog(Activity activity, Repository repository, Item item, Host host) {
        this.activity = activity;
        this.repository = repository;
        this.item = item;
        this.host = host;
    }

    /** Cierra la ficha; a partir de aquí sus cargas en vuelo no pintan nada. */
    void dismiss() {
        closed = true;
        MarketPage.dismiss(dialog);
        dialog = null;
        // El aviso se abre encima de la ficha: si la vista muere con él abierto,
        // su ventana también quedaría sobre la Activity destruida.
        MarketPage.dismiss(alertDialog);
        alertDialog = null;
    }

    /**
     * Abre {@code dialog_price} y lo rellena.
     *
     * <p>Se muestra antes de cargar nada; cualquier fallo al rellenarlo cierra
     * el diálogo y avisa con un Toast, para no dejar la pantalla sin
     * respuesta.</p>
     */
    void show() {
        // Hueco para cerrar el diálogo desde el catch, igual que el Catálogo.
        final AlertDialog[] created = new AlertDialog[1];
        try {
            final View content = LayoutInflater.from(activity).inflate(R.layout.dialog_price, null);
            final TextView title = (TextView) content.findViewById(R.id.mk_dialog_title);

            final ImageView mk_pic = (ImageView) content.findViewById(R.id.mk_dialog_image);
            if (mk_pic != null) {
                Icons.load(mk_pic, item.id(), 128, host.qualityOf(item));
                // El icono es pulsable: se anuncia con el nombre del objeto.
                mk_pic.setContentDescription(MarketPage.displayName(item));
                mk_pic.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        // Sin vista ampliada: la ficha ya muestra el icono.
                    }
                });
            }
            final TextView meta = (TextView) content.findViewById(R.id.mk_dialog_meta);
            final TextView loading = (TextView) content.findViewById(R.id.mk_dialog_loading);
            final LinearLayout grid =
                    (LinearLayout) content.findViewById(R.id.mk_dialog_grid);
            dialogMarketSel = null;
            dialogMarketSel = dialogMarket(item);
            final TextView current = (TextView) content.findViewById(R.id.mk_dialog_current);
            final TextView editLabel =
                    (TextView) content.findViewById(R.id.mk_dialog_edit_label);
            final EditText input = (EditText) content.findViewById(R.id.mk_dialog_price);
            final Button save = (Button) content.findViewById(R.id.mk_dialog_save);
            final TextView closeX = (TextView) content.findViewById(R.id.mk_dialog_close_x);
            final TextView alertButton = (TextView) content.findViewById(R.id.mk_dialog_alert);
            if (alertButton != null) {
                alertButton.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        showAlertDialog(item);
                    }
                });
            }
            final TextView fav = (TextView) content.findViewById(R.id.mk_dialog_fav);
            if (fav != null) {
                // Favoritos va al hilo de datos: eran tres consultas SQLite en
                // el hilo de interfaz nada más abrir la ficha (y una escritura
                // en cada toque).
                final int favQuality = host.qualityOf(item);
                final String favMarket = dialogMarket(item);
                final Repository repoFav = repository;
                // La lectura inicial no puede pisar un toque rápido del usuario:
                // el toque incrementa el token y esta respuesta se descarta.
                final int favToken = ++favoriteToken;
                fav.setText("☆");
                DataThread.run(new Runnable() {
                    @Override
                    public void run() {
                        // La consulta no toca vistas: la vida de la ficha se
                        // comprueba ya en el hilo principal, al publicar.
                        final boolean saved;
                        try {
                            saved = repoFav.isFavorite(item.id(), favMarket, favQuality);
                        } catch (RuntimeException error) {
                            AppLog.failure("MarketItemDialog", "MarketItemDialog#run", error);
                            return;
                        }
                        DataThread.post(new Runnable() {
                            @Override
                            public void run() {
                                if (!alive() || favToken != favoriteToken) {
                                    return;
                                }
                                favorite = saved;
                                fav.setText(saved ? "★" : "☆");
                            }
                        });
                    }
                });
                fav.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        // La estrella responde al instante; la base va detrás.
                        // El toque invalida la lectura que estuviera en vuelo.
                        favoriteToken++;
                        favorite = !favorite;
                        final boolean nowFav = favorite;
                        // La escritura va a la ciudad elegida ahora, no a la que
                        // estaba al abrir la ficha: el javadoc de la clase ya
                        // dice que el favorito sigue a la ciudad de la rejilla.
                        final String wanted = dialogMarket(item);
                        fav.setText(nowFav ? "★" : "☆");
                        DataThread.run(new Runnable() {
                            @Override
                            public void run() {
                                // Cerrar la ficha deja el Repository de la
                                // página cerrado: no se toca desde aquí.
                                if (!alive()) {
                                    return;
                                }
                                final int count;
                                try {
                                    repoFav.setFavorite(item.id(), wanted, favQuality, nowFav);
                                    count = repoFav.favoritesCount();
                                } catch (RuntimeException error) {
                                    AppLog.failure("MarketItemDialog",
                                            "MarketItemDialog#run", error);
                                    // La estrella era optimista: si la escritura
                                    // falla se revierte para que no mienta.
                                    DataThread.post(new Runnable() {
                                        @Override
                                        public void run() {
                                            if (!alive() || favorite != nowFav) {
                                                return;
                                            }
                                            favorite = !nowFav;
                                            fav.setText(favorite ? "★" : "☆");
                                        }
                                    });
                                    return;
                                }
                                DataThread.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (!alive()) {
                                            return;
                                        }
                                        Ui.toast(activity, nowFav
                                                ? R.string.favorites_added
                                                : R.string.favorites_removed);
                                        TextView chip =
                                                (TextView) activity.findViewById(R.id.mk_fav_chip);
                                        if (chip != null) {
                                            chip.setText(activity.getString(
                                                    R.string.mk_fav_chip_n, count));
                                        }
                                    }
                                });
                            }
                        });
                    }
                });
            }
            final GoldChart history = (GoldChart) content.findViewById(R.id.mk_dialog_history);
            if (history != null) {
                // Se guarda para poder recargar la gráfica al cambiar de ciudad.
                historyChart = history;
                // Detalle 6: sin selector 1D/7D/30D; siempre los últimos 31
                // días (el máximo que ofrece la API).
                loadHistory(item, history, HISTORY_DAYS);
            }

            final AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                    .setView(content)
                    .create();
            created[0] = dialog;
            this.dialog = dialog;
            // Se muestra antes de tocar ningún dato ni lanzar ninguna carga.
            dialog.show();

            // «Quitar» lo decide solo refreshPrices (con su token): así una
            // lectura inicial antigua no puede dejar el botón visible para una
            // ciudad que ya no es la elegida. A partir de aquí solo se rellena
            // un diálogo ya visible.
            title.setText(MarketPage.displayName(item));
            meta.setText(activity.getString(R.string.mk_dialog_subtitle, item.tierLabel(),
                    qualityLabel(host.qualityOf(item)), MarketPage.safe(item.localizedLineName())));
            editLabel.setText(activity.getString(R.string.mk_dialog_edit_label, dialogMarket(item),
                    qualityLabel(host.qualityOf(item))));

            final Cells cells = buildGrid(activity, grid, host.markets(),
                    item, dialog, loading, current, input);

            closeX.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    // Cierre propio: marca la ficha como cerrada para que sus
                    // cargas en vuelo no sigan pintando el diálogo.
                    MarketItemDialog.this.dismiss();
                }
            });
            save.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    long value = parsePrice(input.getText());
                    if (value < 0L) {
                        Ui.toast(activity, R.string.mk_bad_price);
                        input.requestFocus();
                        return;
                    }
                    savePrice(item, dialog, cells, current, input, value);
                }
            });
            input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
                @Override
                public boolean onEditorAction(TextView view, int actionId, KeyEvent event) {
                    if (actionId != EditorInfo.IME_ACTION_DONE) {
                        return false;
                    }
                    long value = parsePrice(input.getText());
                    if (value < 0L) {
                        Ui.toast(activity, R.string.mk_bad_price);
                        return true;
                    }
                    savePrice(item, dialog, cells, current, input, value);
                    return true;
                }
            });

            // La carga de precios es asíncrona y va al final, con el diálogo ya visible.
            refreshPrices(item, dialog, cells, current, input, true);
        } catch (RuntimeException error) {
            AlertDialog failed = created[0];
            MarketPage.dismiss(failed);
            if (dialog == failed) {
                dialog = null;
            }
            Ui.toast(activity, R.string.mk_dialog_error);
        }
    }

    /**
     * Construye la rejilla 3x3 dentro de {@code grid}: tres filas
     * {@link LinearLayout} con tres celdas de peso {@code 1} cada una. Las ocho
     * primeras son mercados; la novena es el botón "Sincronizar objeto", con el
     * mismo comportamiento que en el Catálogo (ocho mercados, cinco calidades y
     * pausa entre mercados). El botón recibe además la fila y los controles de
     * edición para que, al terminar, se repinten también "Precio actual" y el
     * campo con el mercado de la pantalla.
     *
     * @return las celdas creadas, para poder repintarlas sin reinflar nada
     */
    private Cells buildGrid(final Activity activity, final LinearLayout grid,
                            final String[] markets, final Item item,
                            final AlertDialog dialog, final TextView loading,
                            final TextView current, final EditText input) {
        grid.removeAllViews();
        final Cells cells = new Cells(markets, loading);

        final View[] cellViews = new View[GRID_CELLS + 1];
        for (int i = 0; i < GRID_CELLS; i++) {
            final int index = i;
            cellViews[i] = createMarketCell(activity, cells, i);
            cellViews[i].setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    // Elegir la ciudad de la ficha: «Precio actual», Guardar,
                    // Quitar, favorito y aviso pasan a apuntar a ella.
                    dialogMarketSel = cells.markets[index];
                    for (int c = 0; c < GRID_CELLS; c++) {
                        if (cellViews[c] != null) {
                            cellViews[c].setBackgroundResource(c == index
                                    ? R.drawable.bg_card_slot_selected : R.drawable.bg_input);
                        }
                    }
                    TextView label = (TextView) dialog.findViewById(R.id.mk_dialog_edit_label);
                    if (label != null) {
                        label.setText(activity.getString(R.string.mk_dialog_edit_label,
                                dialogMarketSel, qualityLabel(host.qualityOf(item))));
                    }
                    refreshPrices(item, dialog, cells, current, input, true);
                    refreshFavorite(dialog, item);
                    // La gráfica también es de la ciudad elegida: se recarga
                    // con la nueva y su propio token (M-13).
                    loadHistory(item, historyChart, historyDays);
                }
            });
        }
        Button sync = createSyncButton(activity, R.string.mk_dialog_sync);
        cellViews[GRID_CELLS] = sync;
        sync.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                syncItem(item, dialog, cells, current, input, (Button) view);
            }
        });

        for (int gridRow = 0; gridRow < 3; gridRow++) {
            LinearLayout line = new LinearLayout(activity);
            line.setOrientation(LinearLayout.HORIZONTAL);
            line.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            for (int col = 0; col < 3; col++) {
                View cell = cellViews[gridRow * 3 + col];
                // weight = 1: el ancho del diálogo se reparte a partes iguales.
                // Alto wrap_content (mínimo 72dp en la celda): con letra grande
                // el precio y la fecha necesitan más alto y antes se recortaban.
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                params.setMargins(dp(2), dp(2), dp(2), dp(2));
                cell.setLayoutParams(params);
                line.addView(cell);
            }
            grid.addView(line);
        }
        cells.showLoading();
        return cells;
    }

    /**
     * Celda de mercado: ciudad en blanco (12sp), precio en oro (16sp) y, debajo
     * en gris (9sp), "17/11 16h05 · hace 12 min"; sin dato, "—" y "sin datos".
     */
    private View createMarketCell(Activity activity, Cells cells, int index) {
        LinearLayout cell = new LinearLayout(activity);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setBackgroundResource(R.drawable.bg_input);
        cell.setPadding(dp(5), dp(5), dp(5), dp(5));
        cell.setMinimumHeight(dp(72));
        cell.setClickable(true);
        cell.setFocusable(true);
        if (marketIsSelected(cells.markets[index])) {
            cell.setBackgroundResource(R.drawable.bg_card_slot_selected);
        }

        TextView city = new TextView(activity);
        city.setText(MarketPage.safe(cells.markets[index]));
        city.setTextColor(activity.getColor(R.color.white));
        city.setTextSize(12f);
        city.setMaxLines(1);
        city.setEllipsize(TextUtils.TruncateAt.END);
        cell.addView(city);

        TextView price = new TextView(activity);
        price.setTextColor(activity.getColor(R.color.gold));
        price.setTextSize(16f);
        price.setTypeface(null, Typeface.BOLD);
        price.setMaxLines(1);
        cell.addView(price);

        TextView when = new TextView(activity);
        when.setTextColor(activity.getColor(R.color.text_muted));
        when.setTextSize(10f);
        when.setMaxLines(2);
        cell.addView(when);

        cells.prices[index] = price;
        cells.whens[index] = when;
        return cell;
    }

    /** Relee el favorito de la ciudad elegida y pinta la estrella. */
    private void refreshFavorite(final AlertDialog dialog, final Item item) {
        final TextView star = (TextView) dialog.findViewById(R.id.mk_dialog_fav);
        final Repository repo = repository;
        if (star == null || repo == null) {
            return;
        }
        final String market = dialogMarket(item);
        final int quality = host.qualityOf(item);
        final String itemId = item.id();
        final int token = ++favoriteToken;
        DataThread.run(new Runnable() {
            @Override
            public void run() {
                final boolean saved;
                try {
                    saved = repo.isFavorite(itemId, market, quality);
                } catch (RuntimeException error) {
                    return;
                }
                DataThread.post(new Runnable() {
                    @Override
                    public void run() {
                        // Si entretanto se eligió otra ciudad o se tocó la
                        // estrella, esta lectura ya no vale.
                        if (alive() && dialog.isShowing()
                                && token == favoriteToken) {
                            favorite = saved;
                            star.setText(saved ? "★" : "☆");
                        }
                    }
                });
            }
        });
    }

    /** ¿Esta ciudad es la elegida ahora en la ficha? */
    private boolean marketIsSelected(String market) {
        return dialogMarketSel != null && dialogMarketSel.equals(market);
    }

    /** Botón de la novena celda, con el mismo aspecto que el resto de la app. */
    private Button createSyncButton(Activity activity, int textRes) {
        Button button = new Button(activity);
        button.setText(textRes);
        button.setAllCaps(false);
        button.setTextSize(11f);
        button.setTypeface(null, Typeface.BOLD);
        button.setTextColor(activity.getColor(R.color.text_secondary));
        button.setBackgroundResource(R.drawable.btn_secondary);
        button.setPadding(dp(4), dp(4), dp(4), dp(4));
        button.setMinHeight(dp(72));
        return button;
    }

    /**
     * Lee en un hilo de fondo el precio y la fecha del objeto en cada mercado
     * para la calidad activa y pinta la rejilla. Con {@code fillInput} precarga
     * el campo con el precio del mercado de la pantalla.
     */
    private void refreshPrices(final Item item, final AlertDialog dialog,
                               final Cells cells, final TextView current,
                               final EditText input, final boolean fillInput) {
        final Repository repo = repository;
        if (repo == null || item == null || cells == null) {
            return;
        }
        final int token = ++priceToken;
        final int q = host.qualityFilter();
        final int selected = host.screenMarketIndex();
        final String itemId = item.id();
        final String[] markets = cells.markets;
        // El diálogo edita ESTE mercado y ESTA calidad (con «Todos» el de la
        // pantalla es null y la etiqueta «Precio actual» salía siempre «—»
        // aunque el mercado del título sí tuviera precio).
        final String dialogMarketName = dialogMarket(item);
        final int dialogQualityValue = host.qualityOf(item);

        DataThread.run(new Runnable() {
            @Override
            public void run() {
                final long[] values = new long[markets.length];
                final long[] updated = new long[markets.length];
                try {
                    List<String> ids = Collections.singletonList(itemId);
                    for (int i = 0; i < markets.length; i++) {
                        if (markets[i] == null || markets[i].length() == 0) {
                            continue;
                        }
                        // Calidad de la fila cuyo precio se pinta: con «Todas»
                        // es la del precio más barato, no siempre la 1. La
                        // fecha se lee de ESA misma fila.
                        int rowQuality = q;
                        if (q == 0) {
                            Map<String, Repository.Deal> deals =
                                    repo.cheapestWithQuality(markets[i], ids);
                            Repository.Deal deal =
                                    deals == null ? null : deals.get(itemId);
                            rowQuality = deal == null ? 0 : deal.quality;
                            values[i] = deal == null ? 0L : deal.price;
                        } else {
                            Map<String, Long> found = repo.pricesFor(markets[i], q, ids);
                            Long value = found == null ? null : found.get(itemId);
                            values[i] = value == null ? 0L : value.longValue();
                        }
                        if (rowQuality < 1 || rowQuality > 5) {
                            // Sin fila de precio no hay fecha que enseñar.
                            updated[i] = 0L;
                            continue;
                        }
                        Map<String, Long> stamps =
                                repo.priceUpdatedFor(markets[i], ids, rowQuality);
                        Long stamp = stamps == null ? null : stamps.get(itemId);
                        updated[i] = stamp == null ? 0L : stamp.longValue();
                    }
                } catch (RuntimeException error) {
                    activity.runOnUiThread(errorToast);
                    return;
                }
                long dialogStored = 0L;
                try {
                    dialogStored = repo.price(dialogMarketName, itemId, dialogQualityValue);
                } catch (RuntimeException error) {
                    AppLog.failure("MarketItemDialog", "MarketItemDialog#run", error);
                    dialogStored = 0L;
                }
                final long dialogValue = dialogStored;
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!alive()
                                || token != priceToken || !dialog.isShowing()) {
                            return;
                        }
                        try {
                            cells.render(values, updated);
                            long selectedValue = dialogValue > 0L ? dialogValue
                                    : (selected >= 0 && selected < values.length
                                            ? values[selected] : 0L);
                            if (current != null) {
                                current.setText(activity.getString(R.string.mk_dialog_current,
                                        priceText(selectedValue)));
                            }
                            Button rem = (Button) dialog.findViewById(R.id.mk_dialog_remove);
                            if (rem != null) {
                                // «Quitar» exige fila en la ciudad y calidad del
                                // diálogo: si no, borraría nada (o la de otra
                                // ciudad) y avisaría de un borrado inexistente.
                                rem.setVisibility(dialogValue > 0L
                                        ? View.VISIBLE : View.GONE);
                                rem.setOnClickListener(new View.OnClickListener() {
                                    @Override
                                    public void onClick(View view) {
                                        deletePrice(item, dialog);
                                    }
                                });
                            }
                            if (fillInput && input != null) {
                                input.setText(selectedValue > 0L
                                        ? String.valueOf(selectedValue) : "");
                                input.setSelection(input.length());
                            }
                        } catch (RuntimeException error) {
                            MarketPage.dismiss(dialog);
                            if (MarketItemDialog.this.dialog == dialog) {
                                MarketItemDialog.this.dialog = null;
                            }
                            Ui.toast(activity, R.string.mk_dialog_error);
                        }
                    }
                });
            }
        });
    }

    /** Celdas de la rejilla: ciudad ya pintada y los textos que se actualizan. */
    private final class Cells {

        /** Mercados de la rejilla, en el orden de {@link Repository#markets()}. */
        final String[] markets = new String[GRID_CELLS];

        final TextView[] prices = new TextView[GRID_CELLS];
        final TextView[] whens = new TextView[GRID_CELLS];

        private final TextView loading;

        Cells(String[] source, TextView loadingView) {
            loading = loadingView;
            int size = source == null ? 0 : source.length;
            for (int i = 0; i < GRID_CELLS; i++) {
                markets[i] = i < size ? MarketPage.safe(source[i]) : "";
            }
        }

        /** Mientras se leen los precios: guion, sin fecha y el aviso de carga. */
        void showLoading() {
            if (loading != null) {
                loading.setVisibility(View.VISIBLE);
            }
            for (int i = 0; i < GRID_CELLS; i++) {
                if (prices[i] != null) {
                    prices[i].setText(R.string.mk_no_price);
                }
                if (whens[i] != null) {
                    whens[i].setText("");
                }
            }
        }

        /** Pinta precio y "dd/MM HHhmm · hace N min" de cada mercado. */
        void render(long[] values, long[] updated) {
            if (loading != null) {
                loading.setVisibility(View.GONE);
            }
            long now = System.currentTimeMillis();
            for (int i = 0; i < GRID_CELLS; i++) {
                if (whens[i] == null) {
                    continue;
                }
                long value = values != null && i < values.length ? values[i] : 0L;
                long at = updated != null && i < updated.length ? updated[i] : 0L;
                if (prices[i] != null) {
                    // Sin sufijo "s": en una celda de un tercio de ancho el
                    // número completo tiene que caber a 16sp.
                    prices[i].setText(value > 0L
                            ? Ui.number(value) : activity.getString(R.string.mk_no_price));
                }
                whens[i].setText(at > 0L
                        ? activity.getString(R.string.mk_cell_when,
                                formatStamp(at), relativeStamp(at, now))
                        : activity.getString(R.string.mk_price_no_data));
            }
        }
    }

    /** "17/11 16h05" en el idioma activo. */
    private static String formatStamp(long millis) {
        SimpleDateFormat format = new SimpleDateFormat("dd/MM HH'h'mm", Locale.getDefault());
        return format.format(new Date(millis));
    }

    /**
     * Tiempo relativo de la fecha del dato: "ahora" (menos de un minuto,
     * incluida una fecha futura por desfase del reloj), "hace N min",
     * "hace N h" o "hace N días".
     */
    private String relativeStamp(long millis, long now) {
        long diff = now - millis;
        if (diff < 60000L) {
            return activity.getString(R.string.mk_ago_now);
        }
        long minutes = diff / 60000L;
        if (minutes < 60L) {
            return activity.getString(R.string.mk_ago_min, minutes);
        }
        long hours = diff / 3600000L;
        if (hours < 24L) {
            return activity.getString(R.string.mk_ago_hour, hours);
        }
        long days = diff / 86400000L;
        return activity.getResources().getQuantityString(R.plurals.mk_ago_days,
                (int) Math.min(days, Integer.MAX_VALUE), days);
    }

    /** Densidad a píxeles (la misma cuenta que hace la página). */
    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    /**
     * Descarga de AODP el objeto en los ocho mercados y las cinco calidades,
     * guarda las cotizaciones con {@link Repository#applyQuotes} (que apunta la
     * fecha real del dato en {@code updated_at}) y repinta la rejilla y la
     * fila de la pantalla. Mismo comportamiento que el botón del diálogo del
     * Catálogo.
     *
     * <p>Cada mercado va en su propio {@code try/catch}: el que falla se cuenta
     * y se sigue con el siguiente, nunca se aborta la tanda. Antes de llamar a
     * AODP se filtra con {@link Repository#idsStaleFor} (10 min): los mercados
     * con el precio fresco no gastan red. El Toast final resume "N precios
     * actualizados · M mercados sin datos", o "Precios al día" si no hubo nada
     * que descargar.</p>
     */
    private void syncItem(final Item item, final AlertDialog dialog,
                          final Cells cells, final TextView current,
                          final EditText input, final Button sync) {
        final Repository repo = repository;
        if (repo == null || item == null
                || sync == null || cells == null) {
            return;
        }
        if (PriceApi.inCooldown()) {
            // AODP limitó las peticiones hace poco: no se toca la red.
            Ui.toast(activity, MarketSync.cooldownText(activity));
            return;
        }
        sync.setEnabled(false);
        sync.setText(R.string.mk_dialog_syncing);
        final String[] markets = cells.markets;
        final List<String> ids = Collections.singletonList(item.id());
        final String screenMarket = host.screenMarket();
        // Calidad real de la ficha: con "Todas" no hay calidad 0 que pedir.
        final int screenQuality = host.qualityOf(item);

        DataThread.run(new Runnable() {
            @Override
            public void run() {
                int changed = 0;
                int failedMarkets = 0;
                int total = 0;
                // Una tanda para el barrido de los ocho mercados de este objeto.
                long priceRun = Repository.newPriceRunId();
                PriceApi api = new PriceApi();
                for (int i = 0; i < markets.length; i++) {
                    if (markets[i] == null || markets[i].length() == 0) {
                        continue;
                    }
                    if (PriceApi.inCooldown()) {
                        // Un mercado anterior agotó los reintentos: no se insiste.
                        break;
                    }
                    // Solo se pide el mercado cuyo precio falta o tiene más de
                    // 10 minutos; si ya está fresco no se toca la red.
                    List<String> stale;
                    try {
                        stale = repo.idsStaleFor(markets[i], screenQuality, ids,
                                SYNC_FRESH_MS);
                    } catch (RuntimeException error) {
                        AppLog.failure("MarketItemDialog", "MarketItemDialog#run", error);
                        stale = null; // sin dato de frescura se descarga igual
                    }
                    if (stale != null && stale.isEmpty()) {
                        continue;
                    }
                    total++;
                    if (total > 1) {
                        sleepQuietly(SYNC_ITEM_PAUSE_MS);
                    }
                    if (Thread.currentThread().isInterrupted()) {
                        break;
                    }
                    // Un mercado caído no cancela la tanda: se cuenta y se sigue.
                    try {
                        List<PriceApi.Quote> quotes =
                                api.fetch(stale == null ? ids : stale,
                                        markets[i], MarketSync.SYNC_QUALITIES);
                        changed += repo.applyQuotes(quotes, priceRun);
                        if (api.lastFailedBatches() > 0) {
                            failedMarkets++;
                        }
                    } catch (PriceApiException failure) {
                        failedMarkets++;
                    } catch (RuntimeException failure) {
                        failedMarkets++;
                    }
                }
                // El precio que muestra la fila de la pantalla, ya con lo descargado.
                long stored = 0L;
                try {
                    stored = repo.price(screenMarket, item.id(), screenQuality);
                } catch (RuntimeException error) {
                    AppLog.failure("MarketItemDialog", "MarketItemDialog#run", error);
                    stored = 0L;
                }
                final long screenValue = stored;
                final int updatedCount = changed;
                final int failedCount = failedMarkets;
                final int marketCount = total;
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!alive()) {
                            return;
                        }
                        sync.setEnabled(true);
                        sync.setText(R.string.mk_dialog_sync);
                        host.onPriceSynced(item, screenValue);
                        toastSyncResult(updatedCount, failedCount, marketCount);
                        refreshPrices(item, dialog, cells, current, input, false);
                        AlertCheck.check(activity);
                    }
                });
            }
        });
    }

    /**
     * Diálogo para crear un aviso de precio en el mercado actual: objeto con
     * su ciudad, precio objetivo, condición segmentada y atajos de porcentaje
     * cuando la base tiene un precio de referencia.
     */
    private void showAlertDialog(final Item item) {
        if (item == null) {
            return;
        }
        final int alertQuality = host.qualityOf(item);
        final String alertMarket = dialogMarket(item);
        final View content = LayoutInflater.from(activity)
                .inflate(R.layout.dialog_price_alert, null);
        final ImageView image = (ImageView) content.findViewById(R.id.alert_item_image);
        final TextView name = (TextView) content.findViewById(R.id.alert_item_name);
        final TextView meta = (TextView) content.findViewById(R.id.alert_item_meta);
        final EditText target = (EditText) content.findViewById(R.id.alert_target_input);
        final MaterialButtonToggleGroup group =
                (MaterialButtonToggleGroup) content.findViewById(R.id.alert_condition_group);
        final LinearLayout quick =
                (LinearLayout) content.findViewById(R.id.alert_quick_row);
        final TextView cancel = (TextView) content.findViewById(R.id.alert_cancel);
        final Button confirm = (Button) content.findViewById(R.id.alert_confirm);

        Icons.load(image, item.id(), 128, alertQuality);
        // El nombre del objeto también describe su icono para TalkBack.
        image.setContentDescription(MarketPage.displayName(item));
        name.setText(MarketPage.displayName(item));
        final String baseMeta = activity.getString(R.string.alert_item_meta_fmt,
                qualityLabel(alertQuality), alertMarket);
        meta.setText(baseMeta);
        group.check(R.id.alert_condition_below);

        final AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setView(content)
                .create();
        alertDialog = dialog;
        dialog.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(android.content.DialogInterface d) {
                if (alertDialog == dialog) {
                    alertDialog = null;
                }
            }
        });
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                dialog.dismiss();
            }
        });
        confirm.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                submitAlert(item, target, group, dialog, alertMarket, alertQuality);
            }
        });
        dialog.show();
        loadAlertReference(dialog, quick, target, meta, baseMeta,
                alertMarket, item, alertQuality);
    }

    /** Precio de referencia de la ciudad y calidad elegidas, si existe. */
    private void loadAlertReference(final AlertDialog dialog, final LinearLayout quick,
                                    final EditText target, final TextView meta,
                                    final String baseMeta, final String market,
                                    final Item item, final int quality) {
        final Repository repo = repository;
        if (repo == null) {
            return;
        }
        DataThread.run(new Runnable() {
            @Override
            public void run() {
                final long reference;
                try {
                    reference = repo.price(market, item.id(), quality);
                } catch (RuntimeException error) {
                    // Sin referencia no se enseñan los atajos.
                    return;
                }
                if (reference <= 0L) {
                    return;
                }
                DataThread.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!alive() || alertDialog != dialog || !dialog.isShowing()) {
                            return;
                        }
                        meta.setText(baseMeta + " · " + activity.getString(
                                R.string.alert_ref_now_fmt, Ui.number(reference)));
                        quick.setVisibility(View.VISIBLE);
                        TextView minus10 = (TextView) dialog
                                .findViewById(R.id.alert_chip_minus10);
                        TextView minus5 = (TextView) dialog
                                .findViewById(R.id.alert_chip_minus5);
                        TextView atMarket = (TextView) dialog
                                .findViewById(R.id.alert_chip_market);
                        if (minus10 != null) {
                            minus10.setOnClickListener(new View.OnClickListener() {
                                @Override
                                public void onClick(View view) {
                                    setTarget(target, Math.max(1L,
                                            Math.round(reference * 0.90d)));
                                }
                            });
                        }
                        if (minus5 != null) {
                            minus5.setOnClickListener(new View.OnClickListener() {
                                @Override
                                public void onClick(View view) {
                                    setTarget(target, Math.max(1L,
                                            Math.round(reference * 0.95d)));
                                }
                            });
                        }
                        if (atMarket != null) {
                            atMarket.setOnClickListener(new View.OnClickListener() {
                                @Override
                                public void onClick(View view) {
                                    setTarget(target, reference);
                                }
                            });
                        }
                    }
                });
            }
        });
    }

    /** Valida y guarda el aviso; si el precio no vale, el diálogo sigue abierto. */
    private void submitAlert(final Item item, final EditText target,
                             final MaterialButtonToggleGroup group,
                             final AlertDialog dialog, final String market,
                             final int quality) {
        final long value = parsePrice(target.getText());
        if (value <= 0L) {
            Ui.toast(activity, R.string.alert_bad_price);
            target.requestFocus();
            return;
        }
        final String direction = group.getCheckedButtonId() == R.id.alert_condition_above
                ? "above" : "below";
        // La escritura del aviso también va al hilo de datos.
        final Repository repoAlert = repository;
        dialog.dismiss();
        if (alertDialog == dialog) {
            alertDialog = null;
        }
        DataThread.run(new Runnable() {
            @Override
            public void run() {
                if (repoAlert == null) {
                    return;
                }
                // SA3-01: si la escritura falla, se registra y NO se avisa de
                // un aviso que no existe.
                boolean created;
                try {
                    repoAlert.addAlert(item.id(), market, quality, direction, value);
                    created = true;
                } catch (RuntimeException error) {
                    AppLog.failure("MarketItemDialog",
                            "MarketItemDialog#addAlert", error);
                    created = false;
                }
                final boolean saved = created;
                DataThread.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!alive()) {
                            return;
                        }
                        Ui.toast(activity, saved
                                ? R.string.alert_created
                                : R.string.err_storage);
                    }
                });
            }
        });
    }

    /** Escribe el precio elegido en el campo y deja el cursor al final. */
    private static void setTarget(EditText input, long value) {
        if (input == null) {
            return;
        }
        input.setText(String.valueOf(value));
        input.setSelection(input.length());
    }

    /** Carga el histórico del objeto en el mercado y calidad de la pantalla. */
    private void loadHistory(final Item item, final GoldChart chart, final int days) {
        if (item == null || chart == null) {
            return;
        }
        historyDays = days;
        // Cada petición invalida la anterior: pulsar 1D y enseguida 30D no
        // puede acabar pintando la serie de 1D.
        final int token = ++historyToken;
        final int requestedDays = days;
        final View root = (View) chart.getParent();
        final TextView empty = root == null ? null
                : (TextView) root.findViewById(R.id.mk_history_empty);
        DataThread.run(new Runnable() {
            @Override
            public void run() {
                final PriceApi.History data;
                try {
                    PriceApi api = new PriceApi();
                    int q = host.qualityOf(item);
                    data = api.fetchHistory(item.id(), dialogMarket(item), q, days >= 30 ? 24 : 1);
                } catch (RuntimeException error) {
                    return;
                }
                // fetchHistory puede devolver null: sin datos no hay gráfica.
                if (data == null) {
                    return;
                }
                final long from = System.currentTimeMillis() - days * 24L * 60L * 60L * 1000L;
                int count = 0;
                for (int i = 0; i < data.times.length; i++) {
                    if (data.times[i] >= from) {
                        count++;
                    }
                }
                final float[] values = new float[count];
                final long[] times = new long[count];
                int at = 0;
                for (int i = 0; i < data.times.length; i++) {
                    if (data.times[i] >= from) {
                        times[at] = data.times[i];
                        values[at] = data.prices[i];
                        at++;
                    }
                }
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!alive() || token != historyToken
                                || requestedDays != historyDays) {
                            return;
                        }
                        if (chart != null) {
                            chart.setValues(values, times);
                            // Sin datos no se deja la gráfica en blanco con sus
                            // líneas guía: se oculta y queda solo el aviso.
                            chart.setVisibility(values.length == 0
                                    ? View.GONE : View.VISIBLE);
                        }
                        if (empty != null) {
                            empty.setVisibility(values.length == 0
                                    ? View.VISIBLE : View.GONE);
                        }
                    }
                });
            }
        });
    }

    private void toastSyncResult(int updated, int failed, int total) {
        if (total == 0) {
            // Ningún mercado tenía nada obsoleto: no se tocó la red.
            Ui.toast(activity, R.string.mk_dialog_sync_uptodate);
        } else if (failed >= total) {
            Ui.toast(activity, R.string.mk_dialog_sync_error);
        } else if (failed > 0) {
            Ui.toast(activity, activity.getResources().getQuantityString(
                    R.plurals.mk_dialog_sync_done_failed, failed, updated, failed));
        } else if (updated > 0) {
            Ui.toast(activity,
                    activity.getString(R.string.mk_dialog_sync_done, updated));
        } else {
            Ui.toast(activity, R.string.mk_dialog_sync_uptodate);
        }
    }

    /**
     * Guarda el precio de la ciudad elegida (no hay selector de ciudad dentro
     * del diálogo) para la calidad activa, repinta la rejilla y avisa a la fila.
     */
    private void savePrice(final Item item, final AlertDialog dialog,
                           final Cells cells, final TextView current,
                           final EditText input, final long value) {
        final Repository repo = repository;
        if (repo == null || item == null) {
            return;
        }
        // La ciudad del diálogo, no la de la pantalla: con el filtro en "Todos"
        // currentMarket() es null y setPrice lanza "city vacía", así que el
        // botón Guardar no hacía nada y salía err_storage. El título del
        // diálogo ya usa dialogMarket(), así que ahora coinciden.
        final String market = dialogMarket(item);
        final int q = host.qualityOf(item);
        DataThread.run(new Runnable() {
            @Override
            public void run() {
                try {
                    repo.setPrice(market, item.id(), q, value);
                } catch (RuntimeException error) {
                    activity.runOnUiThread(errorToast);
                    return;
                }
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!alive()) {
                            return;
                        }
                        host.onPriceEdited(item, market, value);
                        Ui.toast(activity, R.string.mk_saved);
                        refreshPrices(item, dialog, cells, current, input, true);
                    }
                });
            }
        });
    }

    /**
     * Borra el precio guardado del mercado y la calidad del diálogo.
     *
     * <p>Hasta ahora no había forma de quitar un precio desde la interfaz:
     * {@code Repository.removePrice} solo lo usaba una prueba, así que un precio
     * mal puesto se quedaba para siempre salvo sobrescribiéndolo.</p>
     */
    private void deletePrice(final Item item, final AlertDialog dialog) {
        final Repository repo = repository;
        if (repo == null || item == null) {
            return;
        }
        final String market = dialogMarket(item);
        final int q = host.qualityOf(item);
        DataThread.run(new Runnable() {
            @Override
            public void run() {
                boolean done;
                try {
                    // Solo hay borrado si la fila existía y deja de existir:
                    // removePrice es idempotente y no devuelve filas afectadas,
                    // así que sin esta comprobación se avisaba de un borrado
                    // que no había ocurrido.
                    long before = repo.price(market, item.id(), q);
                    repo.removePrice(market, item.id(), q);
                    done = before > 0L && repo.price(market, item.id(), q) <= 0L;
                } catch (RuntimeException error) {
                    done = false;
                }
                final boolean removed = done;
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!alive()) {
                            return;
                        }
                        if (!removed) {
                            Ui.toast(activity, R.string.err_storage);
                            return;
                        }
                        host.onPriceRemoved(item);
                        // Cierre propio: el diálogo guardado es este mismo, así
                        // que la ficha queda marcada como cerrada.
                        if (MarketItemDialog.this.dialog == dialog) {
                            MarketItemDialog.this.dismiss();
                        }
                        Ui.toast(activity, R.string.mk_removed);
                    }
                });
            }
        });
    }

    /**
     * Mercado concreto para las acciones de la ficha (favorito, aviso, precio
     * a mano). Con "Todos" no hay uno: se usa la ciudad más barata del objeto y,
     * si no hay, el Mercado Negro. Evita los null que rompían el diálogo.
     */
    private String dialogMarket(Item item) {
        if (dialogMarketSel != null && dialogMarketSel.length() > 0) {
            return dialogMarketSel;
        }
        String selected = host.screenMarket();
        if (selected != null) {
            return selected;
        }
        if (item != null) {
            Repository.Deal deal = host.cheapestOf(item.id());
            if (deal != null && deal.city != null && deal.city.length() > 0) {
                return deal.city;
            }
        }
        return Repository.MARKET_BLACK;
    }

    /** Etiqueta de la calidad 1..5 ("Normal".."Obra Maestra"). */
    private String qualityLabel(int value) {
        return host.qualityLabel(value);
    }

    private String priceText(long value) {
        return value > 0L ? Ui.money(value) : activity.getString(R.string.mk_no_price);
    }

    /** Precio en dígitos con separador de miles válido; -1 si es inválido. */
    private static long parsePrice(CharSequence raw) {
        if (raw == null) {
            return -1L;
        }
        return Ui.parseSilver(raw.toString());
    }

    /** Espera sin propagar la interrupción (la sincronización se corta sola). */
    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /** El diálogo sigue abierto y la página viva: se puede tocar la vista. */
    private boolean alive() {
        return !closed && host.alive();
    }
}

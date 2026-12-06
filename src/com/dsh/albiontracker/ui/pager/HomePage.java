package com.dsh.albiontracker.ui.pager;

import com.dsh.albiontracker.AppLog;

import android.app.Activity;
import androidx.fragment.app.Fragment;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.data.Order;
import com.dsh.albiontracker.data.Repository;
import com.dsh.albiontracker.data.Settings;
import com.dsh.albiontracker.data.Stats;
import com.dsh.albiontracker.data.Tax;
import com.dsh.albiontracker.data.UpdateChecker;
import com.dsh.albiontracker.ui.CalculatorActivity;
import com.dsh.albiontracker.ui.Ui;
import com.dsh.albiontracker.ui.DateDialog;
import com.dsh.albiontracker.ui.GoldChart;
import com.dsh.albiontracker.ui.UpdatePrompt;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.datepicker.MaterialDatePicker;

import java.util.Calendar;
import java.util.List;

/**
 * Página Inicio dentro del {@link PagerActivity}.
 *
 * <p>Es la misma lógica que {@code MainActivity} (resumen del negocio, KPI en
 * rejilla, tarjeta de resumen rápido, impuesto de venta premium y contador de
 * días) pero como {@link Fragment} del framework: la vista es
 * {@code R.layout.activity_main}, los {@code findViewById} se hacen sobre el
 * {@code root} de {@link #onCreateView} y el contexto es {@link #getActivity()}.</p>
 *
 * <p>La barra {@code appbar} del layout se oculta porque el pager ya pinta la
 * suya (igual que {@link SettingsPage}). El {@code Repository} es propio de la
 * página y se cierra en {@link #onDestroyView}; el de {@code MainActivity} no
 * se toca.</p>
 *
 * <p>{@code MainActivity} no se toca: sigue funcionando igual.</p>
 */
public class HomePage extends BasePage {

    private Repository repository;
    private Settings settings;

    /** Calendario de la fecha de inicio abierto (se cierra con la vista). */
    private MaterialDatePicker<Long> dateDialog;

    private TextView dayPill;
    /** Recuadro compacto «Actualización disponible / vX.Y.Z» de la fila del día. */
    private View updateBanner;
    /** Línea de la versión dentro del recuadro de actualización. */
    private TextView updateVersion;
    /** Aviso de actualización: se quita en {@link #onDestroyView()}. */
    private UpdatePrompt.Listener updateListener;
    private TextView kpiMarket;
    private TextView kpiWarehouse;
    private TextView kpiEstimated;
    private TextView kpiReal;
    private TextView summaryOrders;
    private TextView summaryStock;
    private TextView summaryEstimated;
    private GoldChart chart;
    private TextView goldPrice;
    private View welcomeCard;

    /** En tablet/ventana ancha los cuatro KPI caben en una sola fila. */
    private void applyAdaptiveKpis(View root, Activity activity) {
        if (!com.dsh.albiontracker.ui.WindowSize.isAtLeastMedium(activity)) {
            return;
        }
        android.widget.LinearLayout row1 =
                (android.widget.LinearLayout) root.findViewById(R.id.main_kpi_row1);
        android.widget.LinearLayout row2 =
                (android.widget.LinearLayout) root.findViewById(R.id.main_kpi_row2);
        if (row1 == null || row2 == null) {
            return;
        }
        while (row2.getChildCount() > 0) {
            View child = row2.getChildAt(0);
            row2.removeViewAt(0);
            row1.addView(child);
        }
        row2.setVisibility(View.GONE);
    }

    /** Descarta respuestas de recargas antiguas que llegan tarde. */
    private int reloadToken;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        final View root = inflater.inflate(R.layout.activity_main, container, false);

        final Activity activity = getActivity();
        if (activity == null) {
            return root;
        }
        repository = new Repository(activity);
        settings = new Settings(activity);

        dayPill = (TextView) root.findViewById(R.id.main_day_pill);
        updateBanner = root.findViewById(R.id.main_update_banner);
        updateVersion = (TextView) root.findViewById(R.id.main_update_version);
        if (updateBanner != null) {
            updateBanner.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    final Activity host = getActivity();
                    if (host != null) {
                        UpdatePrompt.showAvailable(host);
                    }
                }
            });
        }
        // La comprobación de arranque es en segundo plano: cuando termina
        // avisa aquí, y si la vista ya no está el oyente se quitó antes.
        updateListener = new UpdatePrompt.Listener() {
            @Override
            public void onUpdateStateChanged(UpdateChecker.Update update) {
                bindUpdateBanner();
            }
        };
        UpdatePrompt.addListener(updateListener);
        bindUpdateBanner();
        kpiMarket = (TextView) root.findViewById(R.id.main_kpi_market);
        kpiWarehouse = (TextView) root.findViewById(R.id.main_kpi_warehouse);
        kpiEstimated = (TextView) root.findViewById(R.id.main_kpi_estimated);
        kpiReal = (TextView) root.findViewById(R.id.main_kpi_real);
        summaryOrders = (TextView) root.findViewById(R.id.main_summary_orders);
        summaryStock = (TextView) root.findViewById(R.id.main_summary_stock);
        summaryEstimated = (TextView) root.findViewById(R.id.main_summary_estimated);
        welcomeCard = root.findViewById(R.id.main_welcome);
        applyAdaptiveKpis(root, activity);
        chart = (GoldChart) root.findViewById(R.id.main_gold_chart);
        goldPrice = (TextView) root.findViewById(R.id.main_gold_price);
        bindGoldRange(root);
        loadGold(24, 1);

        final View calculator = root.findViewById(R.id.main_calc);
        if (calculator != null) {
            calculator.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    final Activity host = getActivity();
                    if (host != null) {
                        host.startActivity(new Intent(host, CalculatorActivity.class));
                    }
                }
            });
        }

        final View pickDate = root.findViewById(R.id.main_pick_date);
        if (pickDate != null) {
            pickDate.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    showDatePicker();
                }
            });
        }

        return root;
    }

    @Override
    public void onDestroyView() {
        // Primero se desengancha el aviso: una comprobación que termine ahora
        // no puede tocar un TextView de una vista destruida.
        UpdatePrompt.removeListener(updateListener);
        updateListener = null;
        if (repository != null) {
            try {
                repository.close();
            } catch (RuntimeException error) {
                AppLog.failure("HomePage", "HomePage#onDestroyView", error);
                // La vista ya no está: no hay dónde mostrar el aviso.
            }
            repository = null;
        }
        settings = null;
        if (dateDialog != null) {
            dateDialog.dismiss();
            dateDialog = null;
        }
        dayPill = null;
        updateBanner = null;
        updateVersion = null;
        kpiMarket = null;
        kpiWarehouse = null;
        kpiEstimated = null;
        kpiReal = null;
        summaryOrders = null;
        summaryStock = null;
        summaryEstimated = null;
        chart = null;
        goldPrice = null;
        welcomeCard = null;
        super.onDestroyView();
    }

    private void showDatePicker() {
        final androidx.fragment.app.FragmentActivity activity = getActivity();
        if (activity == null) {
            return;
        }
        // Si ya había uno abierto se cierra: uno solo y cerrado en onDestroyView.
        if (dateDialog != null) {
            dateDialog.dismiss();
            dateDialog = null;
        }
        // Se abre con la fecha ya guardada; antes pasaba 0L (enero de 1970).
        final Settings prefs = settings;
        final long current = prefs == null ? 0L : prefs.startDate();
        dateDialog = DateDialog.show(activity, R.string.main_pick_date_title, current,
                new DateDialog.OnDatePicked() {
                    @Override
                    public void onDatePicked(long millis) {
                        saveStartDate(millis);
                    }
                });
    }

    private void saveStartDate(final long millis) {
        final Settings prefs = settings;
        final Activity activity = getActivity();
        if (prefs == null || activity == null) {
            return;
        }
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                try {
                    prefs.setStartDate(millis);
                } catch (RuntimeException e) {
                    toastError(activity);
                    return;
                }
                // reload() toca el fragmento: vuelve al hilo principal.
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (alive()) {
                            reload();
                        }
                    }
                });
            }
        });
    }

    /** Segmentado 1D / 7D / 31D del precio del oro (modelo de la maqueta). */
    private void bindGoldRange(View root) {
        final MaterialButtonToggleGroup group =
                (MaterialButtonToggleGroup) root.findViewById(R.id.main_gold_ranges);
        final MaterialButton day = (MaterialButton) root.findViewById(R.id.main_gold_1d);
        final MaterialButton week = (MaterialButton) root.findViewById(R.id.main_gold_7d);
        final MaterialButton month = (MaterialButton) root.findViewById(R.id.main_gold_30d);
        if (group == null || day == null || week == null || month == null) {
            return;
        }
        final MaterialButton[] buttons = {day, week, month};
        // La API de oro devuelve SIEMPRE un punto por hora y el histórico guarda
        // como mucho ~742 puntos (~31 días): no hay más que pedir. Por eso el
        // tercer botón es 31D con el máximo disponible y ya no hay «Todo»: el
        // botón enseñaba exactamente lo mismo y confundía.
        final int[][] ranges = {{24, 1}, {168, 1}, {742, 1}};
        group.check(day.getId());
        group.addOnButtonCheckedListener(
                new MaterialButtonToggleGroup.OnButtonCheckedListener() {
                    @Override
                    public void onButtonChecked(MaterialButtonToggleGroup source,
                                                int checkedId, boolean isChecked) {
                        if (!isChecked) {
                            return;
                        }
                        for (int i = 0; i < buttons.length; i++) {
                            if (buttons[i].getId() == checkedId) {
                                loadGold(ranges[i][0], ranges[i][1]);
                                return;
                            }
                        }
                    }
                });
    }

    private int goldCount = 24;
    private int goldScale = 1;
    private long goldLoadedAt;
    /** Descarta respuestas de oro viejas cuando se tocan dos chips seguidas. */
    private int goldToken;

    private void loadGold(final int count, final int scale) {
        goldCount = count;
        goldScale = scale;
        goldLoadedAt = System.currentTimeMillis();
        final int token = ++goldToken;
        // La Activity se toma en el hilo principal, antes de lanzar la tarea:
        // getActivity() no se puede llamar desde el hilo de datos.
        final Activity host = getActivity();
        if (host == null) {
            return;
        }
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                float[] values = null;
                long[] stamps = null;
                long last = 0L;
                try {
                    java.net.URL url = new java.net.URL(
                            com.dsh.albiontracker.data.PriceApi.goldUrl(count, scale));
                    java.net.HttpURLConnection connection =
                            (java.net.HttpURLConnection) url.openConnection();
                    connection.setConnectTimeout(8000);
                    connection.setReadTimeout(10000);
                    if (connection.getResponseCode() == java.net.HttpURLConnection.HTTP_OK) {
                        java.io.InputStream in = connection.getInputStream();
                        try {
                            java.io.ByteArrayOutputStream buffer =
                                    new java.io.ByteArrayOutputStream();
                            byte[] chunk = new byte[4096];
                            int read;
                            while ((read = in.read(chunk)) > 0) {
                                buffer.write(chunk, 0, read);
                            }
                            org.json.JSONArray array = new org.json.JSONArray(
                                    new String(buffer.toByteArray(), "UTF-8"));
                            java.util.ArrayList<Float> list = new java.util.ArrayList<Float>();
                            java.util.ArrayList<Long> when = new java.util.ArrayList<Long>();
                            java.text.SimpleDateFormat iso =
                                    new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss");
                            iso.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
                            // La API devuelve el punto MÁS RECIENTE primero
                            // (comprobado: 16:00, 15:00, 14:00…), así que se
                            // recorre al revés para que values[0] sea el más
                            // ANTIGUO y la gráfica se dibuje de pasado a
                            // presente. Recorrerlo al derecho (lo que se hizo en
                            // la primera pasada de esta revisión) dejaba la
                            // serie espejada.
                            for (int i = array.length() - 1; i >= 0; i--) {
                                org.json.JSONObject row = array.optJSONObject(i);
                                if (row != null && row.optLong("price") > 0L) {
                                    list.add(Float.valueOf(row.optLong("price")));
                                    long at = 0L;
                                    try {
                                        at = iso.parse(row.optString("timestamp")).getTime();
                                    } catch (Exception error) {
                                        AppLog.failure("HomePage", "HomePage#run", error);
                                        at = 0L;
                                    }
                                    when.add(Long.valueOf(at));
                                }
                            }
                            if (!when.isEmpty()) {
                                stamps = new long[when.size()];
                                for (int i = 0; i < when.size(); i++) {
                                    stamps[i] = when.get(i).longValue();
                                }
                            }
                            if (!list.isEmpty()) {
                                values = new float[list.size()];
                                for (int i = 0; i < list.size(); i++) {
                                    values[i] = list.get(i).floatValue();
                                }
                                // El precio "actual" es el último punto de la
                                // serie (el más reciente), que ahora es el
                                // último elemento del array.
                                last = (long) values[values.length - 1];
                            }
                        } finally {
                            in.close();
                        }
                    }
                } catch (Exception error) {
                    AppLog.failure("HomePage", "HomePage#run", error);
                    values = null;
                }
                final float[] data = values;
                final long[] marks = stamps;
                final long price = last;
                host.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!alive() || token != goldToken) {
                            // Respuesta de un chip que el usuario ya cambió.
                            return;
                        }
                        if (chart != null) {
                            chart.setValues(data, marks);
                        }
                        if (goldPrice != null && price > 0L) {
                            long min = price;
                            long max = price;
                            if (data != null) {
                                for (int i = 0; i < data.length; i++) {
                                    min = Math.min(min, (long) data[i]);
                                    max = Math.max(max, (long) data[i]);
                                }
                            }
                            goldPrice.setText(getString(R.string.main_gold_price_fmt,
                                    Ui.number(price)));
                        }
                    }
                });
            }
        });
    }

    /** Al volver a esta página, los totales se recalculan (pudieron cambiar). */
    @Override
    protected void onPageEnter() {
        reload();
        bindUpdateBanner();
        // El oro se refresca al volver a Inicio, pero sin abusar de la API.
        if (System.currentTimeMillis() - goldLoadedAt > 5L * 60L * 1000L) {
            loadGold(goldCount, goldScale);
        }
    }

    /**
     * Pinta el recuadro de actualización: visible solo si hay una versión nueva
     * guardada y la vista sigue viva. Si la comprobación deja de encontrar
     * actualización, {@link UpdatePrompt} avisa con {@code null} y se oculta.
     */
    private void bindUpdateBanner() {
        final View banner = updateBanner;
        final TextView version = updateVersion;
        final Activity activity = getActivity();
        if (banner == null || activity == null || !alive()) {
            return;
        }
        UpdateChecker.Update update = UpdatePrompt.available(activity);
        if (update == null
                || !UpdateChecker.isAvailable(versionName(activity), update.version)) {
            banner.setVisibility(View.GONE);
            return;
        }
        if (version != null) {
            version.setText(getString(R.string.main_update_version, update.version));
        }
        banner.setVisibility(View.VISIBLE);
    }

    /** Versión instalada, leída del paquete (nunca inventada). */
    private static String versionName(Activity activity) {
        try {
            String name = activity.getPackageManager()
                    .getPackageInfo(activity.getPackageName(), 0).versionName;
            return name == null ? "0" : name;
        } catch (android.content.pm.PackageManager.NameNotFoundException wrong) {
            return "0";
        }
    }

    private void reload() {
        final Repository repo = repository;
        final Settings prefs = settings;
        final Activity activity = getActivity();
        if (repo == null || prefs == null || activity == null) {
            return;
        }
        final int token = ++reloadToken;
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                try {
                    final boolean premium = prefs.isPremium();
                    final int day = prefs.dayNumber();
                    final boolean needsStart = prefs.startDate() == 0L;
                    final int saleTaxBp = premium ? Tax.SALE_TAX_PREMIUM_BP : Tax.SALE_TAX_FREE_BP;
                    final Stats stats = repo.stats(saleTaxBp);
                    final long market = stats == null ? 0L : stats.marketInvestment();
                    final long warehouse = stats == null ? 0L : stats.warehouseInvestment();
                    final long estimated = stats == null ? 0L : stats.estimatedProfit();
                    final long real = stats == null ? 0L : stats.realProfit();
                    final int openOrders = countOpenOrders(repo);
                    activity.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (token != reloadToken) {
                                return;
                            }
                            publish(premium, day, needsStart, market, warehouse,
                                    estimated, real, openOrders);
                        }
                    });
                } catch (RuntimeException e) {
                    toastError(activity);
                }
            }
        });
    }

    /**
     * Órdenes abiertas con unidades pendientes de recibir.
     *
     * <p>Desde la 9.4.0 completar o cancelar no borra la fila (Operaciones
     * necesita el historial), así que además de quedar pendiente hay que
     * comprobar que el estado siga siendo {@code open}.</p>
     */
    private static int countOpenOrders(Repository repo) {
        List<Order> orders = repo.listOrders(null);
        if (orders == null) {
            return 0;
        }
        int open = 0;
        for (int i = 0; i < orders.size(); i++) {
            Order order = orders.get(i);
            if (order != null && order.isOpen() && order.remaining() > 0) {
                open++;
            }
        }
        return open;
    }

    private void publish(boolean premium, int day, boolean needsStart,
                         long market, long warehouse, long estimated, long real,
                         int openOrders) {
        if (!alive()) {
            return;
        }

        dayPill.setText(getString(R.string.day_counter, day));
        kpiMarket.setText(Ui.money(market));
        kpiWarehouse.setText(Ui.money(warehouse));
        kpiEstimated.setText(Ui.money(estimated));
        kpiReal.setText(Ui.money(real));

        summaryOrders.setText(Ui.number(openOrders));
        summaryStock.setText(Ui.money(warehouse));
        summaryEstimated.setText(Ui.money(estimated));

        welcomeCard.setVisibility(needsStart ? View.VISIBLE : View.GONE);
    }

    /** El fragmento sigue vivo y con Activity? (sustituye a isFinishing/isDestroyed). */
    private boolean alive() {
        final Activity activity = getActivity();
        return isAdded() && activity != null
                && !activity.isFinishing() && !activity.isDestroyed();
    }

    private void toastError(final Activity activity) {
        if (activity == null) {
            return;
        }
        activity.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (alive()) {
                    Ui.toast(activity, R.string.err_storage);
                }
            }
        });
    }
}

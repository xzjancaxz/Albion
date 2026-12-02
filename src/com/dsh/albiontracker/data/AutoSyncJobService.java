package com.dsh.albiontracker.data;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Trabajo pesado de la sincronización automática de precios.
 *
 * <p>Es un {@link JobService} (API de plataforma, minSdk 26): el sistema le da
 * un tiempo de ejecución propio y sabe cuándo la pasada sigue viva, así que no
 * la mata a mitad como podía pasar con el hilo de {@code goAsync()} de un
 * receptor de broadcast. {@link AutoSyncReceiver} solo comprueba el
 * interruptor y encola este trabajo.</p>
 *
 * <p>La lógica de la pasada no cambia: se leen los mercados del repositorio y,
 * por cada uno, se refrescan 600 precios viejos rotando el punto de partida y
 * se prueban 120 objetos sin precio, con el mismo ritmo de 350 ms entre lotes
 * de 100 y la misma reprogramación de la alarma al terminar.</p>
 */
public final class AutoSyncJobService extends JobService {

    /** Un solo trabajo: reprogramarlo reemplaza la pasada pendiente. */
    private static final int JOB_ID = 7311;

    /**
     * Objetos con precio que se refrescan por pasada y mercado.
     *
     * <p>Con la cadencia de una hora, 600 por mercado y 7 mercados son 4.200
     * precios/hora: el catálogo completo (78.652 pares objeto·mercado) da la
     * vuelta en ~19 horas, y lo que más viejo está va primero. A 50 por
     * petición son 84 peticiones por hora, un ritmo que AODP aguanta.</p>
     */
    private static final int STALE_PER_MARKET = 600;

    /** Objetos sin precio que se prueban por pasada y mercado. */
    private static final int NEW_PER_MARKET = 120;

    /**
     * Un único hilo para toda la app: si el sistema repite el trabajo, las dos
     * pasadas no se solapan ni compiten por la base.
     */
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();

    /**
     * Preferencias donde se guarda por qué punto del catálogo va cada mercado.
     *
     * <p>{@code applyQuotes} no toca {@code updated_at} cuando el precio no
     * cambia, así que los mismos 600 «más viejos» volverían a salir en cada
     * pasada. Con este cursor cada pasada empieza donde terminó la anterior y
     * el catálogo entero termina rotando.</p>
     */
    private static final String ROTATION_PREFS = "auto_sync_rotation";

    /** Lo activa {@link #onStopJob} para que el hilo deje de pedir lotes. */
    private volatile boolean stopped;

    /**
     * Encola una pasada inmediata.
     *
     * @return {@code false} si el sistema no la acepta (sin JobScheduler)
     */
    static boolean schedule(Context context) {
        Context app = context.getApplicationContext();
        if (app == null) {
            app = context;
        }
        JobScheduler scheduler =
                (JobScheduler) app.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (scheduler == null) {
            return false;
        }
        JobInfo.Builder builder = new JobInfo.Builder(JOB_ID,
                new ComponentName(app, AutoSyncJobService.class));
        // Sin restricción de red y con vencimiento inmediato: si no hay
        // conexión, la pasada falla rápido y la próxima alarma la reintenta,
        // igual que hacía el hilo del receptor.
        builder.setOverrideDeadline(0L);
        return scheduler.schedule(builder.build()) == JobScheduler.RESULT_SUCCESS;
    }

    @Override
    public boolean onStartJob(final JobParameters params) {
        Context base = getApplicationContext();
        Context target = base != null ? base : this;
        // M-20: este trabajo corre sin Activity y el idioma de la app solo se
        // aplica en attachBaseContext; sin envolver el contexto, el título y el
        // detalle de la campana salían en el idioma del móvil. Todo el trabajo
        // de la pasada usa este contexto ya envuelto.
        Context wrapped = com.dsh.albiontracker.ui.LocaleHelper.wrap(target);
        final Context app = wrapped != null ? wrapped : target;
        stopped = false;
        Settings settings = new Settings(app);
        if (!settings.autoSyncEnabled()) {
            // El interruptor se apagó entre la alarma y la ejecución: no se
            // hace ninguna pasada ni se rearma el ciclo. Devolver false ya da
            // el trabajo por terminado (no se llama a jobFinished).
            SyncScheduler.apply(app, false);
            return false;
        }
        if (!settings.syncEnabled()) {
            // La sincronización pública está apagada: no se toca la red ni la
            // base, pero la cadencia sigue viva para cuando se vuelva a
            // encender.
            SyncScheduler.afterRun(app, true);
            return false;
        }
        // El trabajo va fuera del hilo principal: onStartJob no puede quedarse
        // esperando a la red. Se devuelve true porque sigue en marcha y se
        // llama a jobFinished() pase lo que pase.
        WORKER.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    int changed = runSync(app);
                    if (changed > 0) {
                        com.dsh.albiontracker.ui.Notices.init(app);
                        com.dsh.albiontracker.ui.Notices.add(
                                app.getString(com.dsh.albiontracker.R.string.auto_sync_title),
                                app.getString(com.dsh.albiontracker.R.string.auto_sync_detail,
                                        String.valueOf(changed)), false);
                    }
                } catch (RuntimeException error) {
                    // Sin red o sin datos: la próxima alarma lo reintenta, pero
                    // queda constancia (antes el catch estaba mudo y una
                    // sincronización rota era indistinguible de "no había nada
                    // que actualizar").
                    com.dsh.albiontracker.AppLog.log("AutoSync",
                            "pasada fallida: " + error);
                } finally {
                    // La cadencia la marca el reloj, no la apertura de la app:
                    // la siguiente pasada se programa al terminar esta. Se hace
                    // aquí una sola vez, también si el sistema detuvo el
                    // trabajo, para no reprogramar dos veces.
                    SyncScheduler.afterRun(app, true);
                    if (!stopped) {
                        // SIEMPRE, también si la pasada falló: si no, el
                        // sistema da el trabajo por colgado y no vuelve a
                        // ejecutarlo. Tras onStopJob el sistema ya lo cerró,
                        // así que no se llama sobre un trabajo detenido.
                        jobFinished(params, false);
                    }
                }
            }
        });
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        // El sistema necesita el proceso para otra cosa. Se marca la
        // cancelación y el hilo de la pasada deja de pedir lotes; él mismo
        // reprograma la alarma y cierra el trabajo una sola vez en su finally.
        stopped = true;
        com.dsh.albiontracker.AppLog.log("AutoSync",
                "trabajo detenido por el sistema: la próxima alarma lo reintenta");
        return false;
    }

    /** Una pasada: refresca precios viejos y sondea objetos sin precio. */
    private int runSync(Context context) {
        // Una sola pasada a la vez (la manual también lo comprueba): pedir a
        // AODP desde dos sitios a la vez disparaba el HTTP 429.
        if (!SyncGate.tryStart("auto")) {
            com.dsh.albiontracker.AppLog.log("AutoSync",
                    "pasada omitida: hay otra sincronización en curso");
            return 0;
        }
        int changed = 0;
        com.dsh.albiontracker.ui.Notices.init(context);
        Repository repo = new Repository(context);
        try {
            // MEDIO-07: el host se fija a la pasada con una instancia propia, no
            // con el static global. Antes se llamaba a setHost y cada lote
            // releía el static: si se cambiaba de servidor con la pasada en
            // marcha, los lotes siguientes iban al host nuevo y se guardaban en
            // la base (vieja) de este Repository.
            PriceApi api = new PriceApi(new Settings(context).host());
            SharedPreferences rotation = context.getSharedPreferences(
                    ROTATION_PREFS, Context.MODE_PRIVATE);
            List<String> markets = repo.markets();
            // idsStaleFor espera una DURACIÓN («más viejo que»), no un instante.
            // Antes se le pasaba ahora−6 h y el corte caía en 1970: no había
            // nunca precios viejos que refrescar.
            final long staleMs = SyncScheduler.STALE_MS;
            // Primero se calcula el trabajo total: si no hay nada que pedir, no
            // se publica progreso ni se toca la campana.
            java.util.List<java.util.List<String>> plan = new java.util.ArrayList<>();
            java.util.List<String> planMarkets = new java.util.ArrayList<>();
            int total = 0;
            // El catálogo completo (11.400 ids) se lee UNA vez, no por mercado.
            List<String> allIds = repo.allItemIds();
            for (int m = 0; m < markets.size(); m++) {
                if (stopped) {
                    return changed;
                }
                String market = markets.get(m);
                List<String> stale = repo.idsStaleFor(market, 1, allIds, staleMs);
                List<String> fresh = repo.idsWithoutPrice(market, 1, allIds);
                java.util.ArrayList<String> work = new java.util.ArrayList<>();
                if (stale != null && !stale.isEmpty()) {
                    // idsStaleFor devuelve los más viejos primero, pero
                    // applyQuotes no refresca updated_at cuando el precio no
                    // cambia: sin rotar el cursor se repetirían siempre los
                    // mismos 600. Se toma la ventana desde el punto guardado y
                    // la siguiente pasada empieza donde acaba esta.
                    int size = stale.size();
                    int start = rotation.getInt(rotationKey(market), 0);
                    if (start < 0) {
                        start = 0;
                    }
                    start %= size;
                    List<String> picked = rotate(stale, start, STALE_PER_MARKET);
                    work.addAll(picked);
                    rotation.edit().putInt(rotationKey(market),
                            (start + picked.size()) % size).apply();
                }
                if (fresh != null && !fresh.isEmpty()) {
                    Collections.shuffle(fresh);
                    work.addAll(fresh.subList(0, Math.min(fresh.size(), NEW_PER_MARKET)));
                }
                plan.add(work);
                planMarkets.add(market);
                total += work.size();
            }
            if (total <= 0 || stopped) {
                return 0;
            }
            int done = 0;
            int totalBatches = (total + 99) / 100;
            com.dsh.albiontracker.ui.Notices.setProgress(
                    context.getString(com.dsh.albiontracker.R.string.auto_sync_title),
                    0, totalBatches, 0L);
            // Una sola tanda de precios para toda la pasada: la pestaña Captura
            // la enseña como «la sincronización automática», no como cien lotes.
            long priceRun = Repository.newPriceRunId();
            for (int m = 0; m < plan.size(); m++) {
                java.util.List<String> work = plan.get(m);
                if (work.isEmpty()) {
                    continue;
                }
                int before = done;
                changed += sync(api, repo, planMarkets.get(m), work, work.size(), priceRun);
                done = before + work.size();
                int batchesDone = (done + 99) / 100;
                com.dsh.albiontracker.ui.Notices.setProgress(
                        context.getString(com.dsh.albiontracker.R.string.auto_sync_title),
                        batchesDone, totalBatches, 0L);
            }
            java.util.List<Repository.Alert> hits = repo.takeTriggeredAlerts();
            for (int h = 0; h < hits.size(); h++) {
                Repository.Alert hit = hits.get(h);
                String name = hit.localizedName();
                com.dsh.albiontracker.ui.Notices.add(
                        context.getString(com.dsh.albiontracker.R.string.alert_title),
                        name + " · " + hit.city, false);
            }
            // Ya están en la campana: ahora sí se pueden borrar. Si el bucle
            // falla antes, no se confirman y se reintentan en la próxima.
            repo.confirmTriggeredAlerts();
        } finally {
            SyncGate.finish("auto");
            com.dsh.albiontracker.ui.Notices.clearProgress();
            repo.close();
        }
        return changed;
    }

    /** Clave del punto de rotación de un mercado en {@link #ROTATION_PREFS}. */
    private static String rotationKey(String market) {
        return "offset_" + market;
    }

    /**
     * Toma hasta {@code max} ids de {@code ids} desde {@code start}, dando la
     * vuelta al llegar al final.
     *
     * <p>La ventana rota en cada pasada porque {@code applyQuotes} conserva
     * {@code updated_at} cuando el precio no cambia: sin esto, los mismos ids
     * «más viejos» se pedirían siempre y el resto del catálogo no se tocaría
     * nunca.</p>
     */
    private static List<String> rotate(List<String> ids, int start, int max) {
        List<String> out = new ArrayList<String>();
        int size = ids == null ? 0 : ids.size();
        if (size == 0 || max <= 0) {
            return out;
        }
        int take = Math.min(size, max);
        int from = start % size;
        if (from < 0) {
            from += size;
        }
        for (int i = 0; i < take; i++) {
            out.add(ids.get((from + i) % size));
        }
        return out;
    }

    private int sync(PriceApi api, Repository repo, String market,
                     List<String> ids, int max, long priceRun) {
        int changed = 0;
        int end = Math.min(ids.size(), max);
        List<String> slice = new ArrayList<String>(ids.subList(0, end));
        for (int i = 0; i < slice.size(); i += 100) {
            if (stopped) {
                return changed;
            }
            int to = Math.min(slice.size(), i + 100);
            List<String> batch = slice.subList(i, to);
            try {
                List<PriceApi.Quote> quotes = api.fetch(batch, market, "1,2,3,4,5");
                changed += repo.applyQuotes(quotes, priceRun);
                // Consultados: aunque AODP no devuelva precio, no se repiten
                // en la próxima pasada hasta que pase la ventana.
                try {
                    repo.markChecked(java.util.Collections.singletonList(market), batch,
                            System.currentTimeMillis());
                } catch (RuntimeException ignored) {
                    // Marca de trabajo: su fallo no invalida el precio guardado.
                }
            } catch (PriceApiException error) {
                return changed;
            }
            try {
                Thread.sleep(350L);
            } catch (InterruptedException stop) {
                Thread.currentThread().interrupt();
                return changed;
            }
        }
        return changed;
    }
}

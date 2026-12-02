package com.dsh.albiontracker.data;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

import java.util.ArrayList;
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
 * <p>La pasada es completa: recorre todo el catálogo en lotes de 100 ids contra
 * los ocho mercados a la vez (multi-mercado), así que cada hora se refrescan
 * todos los precios con ~113 peticiones (~1-2 min). Si una pasada falla o queda
 * a medias, se reintenta en 15 minutos.</p>
 */
public final class AutoSyncJobService extends JobService {

    /** Un solo trabajo: reprogramarlo reemplaza la pasada pendiente. */
    private static final int JOB_ID = 7311;

    /**
     * Un único hilo para toda la app: si el sistema repite el trabajo, las dos
     * pasadas no se solapan ni compiten por la base.
     */
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();

    /** Lo activa {@link #onStopJob} para que el hilo deje de pedir lotes. */
    private volatile boolean stopped;

    /** La pasada quedó incompleta: se reintenta en 15 minutos. */
    private volatile boolean needsRetry;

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
                    if (needsRetry) {
                        // Pasada incompleta (fallos, cooldown o trabajo
                        // pendiente): se reintenta en 15 min en vez de esperar
                        // la hora entera. Sustituye a la alarma horaria; al
                        // terminar, afterRun vuelve a la cadencia normal.
                        SyncScheduler.scheduleRetry(app, SyncScheduler.RETRY_DELAY_MS);
                    }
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

    /**
     * Una pasada completa: todo el catálogo en los ocho mercados con una sola
     * petición por lote de 100 ids (multi-mercado).
     *
     * <p>Antes se refrescaban 600 precios viejos + 120 objetos sin precio por
     * mercado y el catálogo tardaba ~19 horas en dar la vuelta. Con el
     * multi-mercado una pasada entera son ~113 peticiones y ~1-2 minutos, así
     * que la promesa de «cada hora» pasa a ser real sin acercarse al límite de
     * AODP. Si una pasada falla o queda a medias, se reintenta en 15 minutos
     * en vez de esperar a la hora siguiente.</p>
     */
    private int runSync(Context context) {
        needsRetry = false;
        // Una sola pasada a la vez (la manual también lo comprueba): pedir a
        // AODP desde dos sitios a la vez disparaba el HTTP 429.
        if (!SyncGate.tryStart("auto")) {
            com.dsh.albiontracker.AppLog.log("AutoSync",
                    "pasada omitida: hay otra sincronización en curso");
            needsRetry = true;
            return 0;
        }
        int changed = 0;
        boolean failed = false;
        com.dsh.albiontracker.ui.Notices.init(context);
        Repository repo = new Repository(context);
        try {
            // MEDIO-07: el host se fija a la pasada con una instancia propia.
            PriceApi api = new PriceApi(new Settings(context).host());
            List<String> markets = repo.markets();
            List<String> allIds = repo.allItemIds();
            if (markets == null || markets.isEmpty()
                    || allIds == null || allIds.isEmpty()) {
                return 0;
            }
            int totalBatches = (allIds.size() + 99) / 100;
            com.dsh.albiontracker.ui.Notices.setProgress(
                    context.getString(com.dsh.albiontracker.R.string.auto_sync_title),
                    0, totalBatches, 0L);
            // Una sola tanda de precios para toda la pasada.
            long priceRun = Repository.newPriceRunId();
            int done = 0;
            int cooldownWaits = 0;
            for (int start = 0; start < allIds.size(); start += 100) {
                if (stopped || SyncGate.cancelRequested()) {
                    needsRetry = true;
                    break;
                }
                if (PriceApi.inCooldown()) {
                    if (cooldownWaits >= 2) {
                        needsRetry = true;
                        break;
                    }
                    cooldownWaits++;
                    long wait = PriceApi.cooldownRemainingMs();
                    if (wait > 0L) {
                        try {
                            Thread.sleep(wait + 250L);
                        } catch (InterruptedException stop) {
                            Thread.currentThread().interrupt();
                            needsRetry = true;
                            break;
                        }
                    }
                    if (PriceApi.inCooldown()) {
                        needsRetry = true;
                        break;
                    }
                }
                int end = Math.min(allIds.size(), start + 100);
                List<String> batch = new ArrayList<String>(allIds.subList(start, end));
                List<PriceApi.Quote> quotes = null;
                boolean ok = false;
                try {
                    quotes = api.fetchMarkets(batch, markets,
                            "1,2,3,4,5", null);
                    if (api.lastFailedBatches() > 0) {
                        failed = true;
                    } else {
                        ok = true;
                    }
                } catch (PriceApiException error) {
                    failed = true;
                }
                if (quotes != null && !quotes.isEmpty()) {
                    changed += repo.applyQuotes(quotes, priceRun);
                }
                if (ok) {
                    try {
                        repo.markChecked(markets, batch, System.currentTimeMillis());
                    } catch (RuntimeException ignored) {
                        // Marca de trabajo: su fallo no invalida el precio.
                    }
                }
                done++;
                com.dsh.albiontracker.ui.Notices.setProgress(
                        context.getString(com.dsh.albiontracker.R.string.auto_sync_title),
                        done, totalBatches, 0L);
                try {
                    Thread.sleep(350L);
                } catch (InterruptedException stop) {
                    Thread.currentThread().interrupt();
                    needsRetry = true;
                    break;
                }
            }
            if (failed || done < totalBatches) {
                needsRetry = true;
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
}

package com.dsh.albiontracker.ui.pager;

import com.dsh.albiontracker.AppLog;

import android.app.Activity;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.content.Context;
import android.content.DialogInterface;
import android.view.View;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.data.PriceApi;
import com.dsh.albiontracker.data.PriceApiException;
import com.dsh.albiontracker.data.Repository;
import com.dsh.albiontracker.data.Settings;
import com.dsh.albiontracker.data.UploadsLog;
import com.dsh.albiontracker.ui.AlertCheck;
import com.dsh.albiontracker.ui.DataThread;
import com.dsh.albiontracker.ui.Notices;
import com.dsh.albiontracker.ui.Ui;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Descarga de precios de AODP de la pestaña Mercado: estado, tandas, guardado
 * lote a lote y avisos de progreso y resultado.
 *
 * <p>Estaba dentro de {@link MarketPage} mezclado con la vista, el estado de la
 * página y el botón. Aquí vive el <b>cuándo y cómo</b> se pide (ventana de
 * frescura, cadencia, cooldown, cancelación) y la página se queda con el hilo y
 * el botón: {@link Host#setBusy(boolean)} y {@link Host#showProgress(int,int)}
 * son lo único que se toca de la interfaz mientras dura la descarga.</p>
 *
 * <p><b>El hilo lo crea la página</b> ({@link ThreadStarter}), no esta clase:
 * la descarga se cancela con {@code interrupt()} al cerrar la vista y el
 * proyecto solo admite hilos propios en {@code MarketPage} (DataThread no
 * interrumpe sus tareas).</p>
 */
final class MarketSync {

    /**
     * Objetos por petición en la descarga manual. Se bajó de 100 a 50: la
     * respuesta es la mitad de grande, el servidor de AODP la sirve antes y un
     * fallo obliga a repetir menos trabajo. Ids por petición: 100 es el máximo
     * que admite AODP.
     */
    static final int SYNC_BATCH = 100;

    /**
     * Veces que la descarga espera a que expire el cooldown de AODP en vez de
     * darse por vencida. Antes un solo 429 abortaba el resto de la pasada y el
     * "reintento automático" (3 s y 8 s) chocaba con el cooldown de 60 s y
     * fallaba siempre.
     */
    private static final int MAX_COOLDOWN_WAITS = 2;

    /** Reanudación programada tras una pasada incompleta. */
    static final long RESUME_DELAY_MS = com.dsh.albiontracker.data.SyncScheduler.RETRY_DELAY_MS;

    /**
     * Pausa entre tandas de la descarga manual (ms). Se subió de 350 ms a
     * 900 ms: AODP agradece el ritmo y la descarga deja de fallar a mitad con
     * la pantalla llena de objetos. El botón dice el avance, así que la espera
     * se ve.
     */
    private static final long SYNC_BATCH_DELAY_MS = 500L;

    /** Calidades que se piden a AODP al actualizar. */
    static final String SYNC_QUALITIES = "1,2,3,4,5";

    /**
     * Lo que la descarga necesita de la página: de dónde leer el estado y a
     * quién avisar. Son getters y dos avisos de interfaz; el estado de la
     * pantalla sigue en {@link MarketPage}.
     */
    interface Host {

        /** Actividad de la página (contexto de recursos y Toasts). */
        Activity activity();

        /** Repositorio propio de la página; {@code null} si ya se liberó. */
        Repository repository();

        /** Claves canónicas de mercado, en el orden de {@link Repository#markets()}. */
        List<String> markets();

        /** Categoría activa; {@code null} = todo el catálogo (pide confirmación). */
        String category();

        /** Subcategoría activa; {@code null} = toda la categoría. */
        String subcategory();

        /** Línea activa ({@code lineId()}); {@code null} = todos los tipos. */
        String lineKey();

        /** Calidad activa de la pantalla (0 = "Todas"). */
        int quality();

        /**
         * Clave de la marca de "cuándo se preguntó" por mercado, calidad y
         * línea; la calcula la página, que es quien conoce el filtro.
         */
        String syncKey(String market, int quality);

        /** La página sigue viva para tocar sus vistas. */
        boolean alive();

        /** Bloquea o libera el botón de sincronizar mientras dura la descarga. */
        void setBusy(boolean busy);

        /** Avance lote a lote para el texto del botón. */
        void showProgress(int done, int total);

        /** La descarga terminó: recargar la lista. */
        void reload();
    }

    /** Crea y arranca el hilo de la descarga; lo hace la página (ver clase). */
    interface ThreadStarter {

        /** Ejecuta el cuerpo de la sincronización en un hilo interrumpible. */
        void start(Runnable body);
    }

    private final Host host;

    private final ThreadStarter starter;

    /** {@code true} mientras hay una descarga de precios de AODP en curso. */
    private boolean syncing;

    /** Confirmación para sincronizar todo el catálogo. */
    private boolean syncAllConfirmed;

    /** Se activa en {@link #cancel()} para cortar los lotes de sincronización. */
    private volatile boolean stopped;

    /** Descarta avisos de progreso y resultados de una sincronización antigua. */
    private int token;

    /** Diálogo de confirmación de "sincronizar todo el catálogo". */
    private AlertDialog syncAllDialog;

    MarketSync(Host host, ThreadStarter starter) {
        this.host = host;
        this.starter = starter;
    }

    /* ¿Hay una descarga en curso? */
    /** Sincronización completa sin el diálogo de confirmación (primera vez). */
    void startAllNow() {
        syncAllConfirmed = true;
        start();
    }

    boolean isSyncing() {
        return syncing;
    }

    /**
     * La vista se recrea: se rearma el corte de los lotes para que la próxima
     * descarga no nazca cancelada.
     */
    void reset() {
        stopped = false;
    }

    /**
     * Corta la sincronización al cerrarse la vista: deja de pedir lotes,
     * invalida los avisos pendientes y cierra la confirmación abierta.
     *
     * @return {@code true} si había una descarga en curso (el llamador debe
     *         avisar de la cancelación en la campana)
     */
    boolean cancel() {
        stopped = true;
        com.dsh.albiontracker.data.SyncGate.requestCancel();
        token++;
        MarketPage.dismiss(syncAllDialog);
        syncAllDialog = null;
        final boolean wasSyncing = syncing;
        syncing = false;
        return wasSyncing;
    }

    /**
     * Arranca la descarga si procede: comprueba la sincronización activada en
     * Ajustes y el cooldown de AODP, pide confirmación si se va a bajar el
     * catálogo entero y, si todo está en orden, lanza el hilo con
     * {@link ThreadStarter}.
     *
     * <p>Descarga los precios de la selección actual (categoría, subcategoría y
     * tipo) para el mercado activo y las cinco calidades y los guarda con
     * {@link Repository#applyQuotes(List)} <b>lote a lote</b>. La selección se
     * pide a {@link PriceApi} en tandas de {@value #SYNC_BATCH} ids y cada
     * tanda se aplica en el mismo hilo de fondo en cuanto llega, de modo que si
     * el usuario sale a mitad de la descarga lo ya descargado queda guardado.
     * Al terminar se hace un último {@code applyQuotes} con lo que quede
     * pendiente y se recarga la lista. Mientras dura, el botón queda bloqueado
     * y muestra el avance lote a lote ({@link PriceApi.Progress}); al final se
     * avisa con el número de precios realmente cambiados y los lotes que se
     * perdieron. Sin sincronización activada no hace red.</p>
     */
    void start() {
        final Repository repo = host.repository();
        final Activity activity = host.activity();
        if (repo == null || activity == null || syncing) {
            // La confirmación solo vale para el arranque que la pidió: si este
            // no llega a descargar, el siguiente toque debe volver a pedirla.
            syncAllConfirmed = false;
            return;
        }
        if (!new Settings(activity).syncEnabled()) {
            syncAllConfirmed = false;
            Ui.toast(activity, R.string.mk_sync_disabled);
            return;
        }
        if (PriceApi.inCooldown()) {
            // AODP limitó las peticiones hace poco: ni una llamada a la red.
            syncAllConfirmed = false;
            Ui.toast(activity, cooldownText(activity));
            return;
        }
        final String category = host.category();
        final String subcategory = host.subcategory();
        final String lineKey = host.lineKey();
        final int screenQuality = host.quality();
        final int syncQuality = screenQuality <= 0 ? 1 : screenQuality;
        if (category == null && !syncAllConfirmed) {
            // Confirmación explícita: hasta que no se pulse "Sincronizar" no se
            // toca la red ni se pone syncing en true.
            confirmSyncAll(repo);
            return;
        }
        syncAllConfirmed = false;
        // Una sola pasada a la vez: la automática y la manual se sumaban y
        // provocaban el HTTP 429 de AODP.
        if (!com.dsh.albiontracker.data.SyncGate.tryStart("manual")) {
            Ui.toast(activity, R.string.mk_sync_busy);
            return;
        }

        // La marca de "cuándo se preguntó" sale de syncKey(), que con el
        // buscador lee el EditText: se calcula aquí, en el hilo de la interfaz,
        // y el hilo de sincronización solo lee los mapas ya hechos. La lista de
        // mercados se copia por el mismo motivo: es estado de la página.
        final ArrayList<String> marketKeys = new ArrayList<String>();
        final List<String> loadedMarkets = host.markets();
        if (loadedMarkets != null) {
            marketKeys.addAll(loadedMarkets);
        }
        final Map<String, String> syncKeys = new LinkedHashMap<String, String>();
        for (int i = 0; i < marketKeys.size(); i++) {
            final String one = marketKeys.get(i);
            syncKeys.put(one, host.syncKey(one, syncQuality));
        }

        final int runToken = ++token;
        syncing = true;
        host.setBusy(true);
        // Aviso vivo en la campana desde el primer momento (total aún desconocido).
        Notices.setProgress(activity.getString(R.string.shell_sync_progress_title), 0, 0, 0L);

        starter.start(new Runnable() {
            @Override
            public void run() {
                final long syncStart = System.currentTimeMillis();
                // Una sola tanda de precios para toda la sincronización.
                final long priceRun = Repository.newPriceRunId();
                final android.content.SharedPreferences syncPrefs = activity
                        .getSharedPreferences("sync_state", Context.MODE_PRIVATE);
                final ArrayList<String> ids = new ArrayList<String>();
                int requestedItems = 0;
                int pendingItems = 0;
                int changed = 0;
                int failure = 0;
                int failedBatches = 0;
                boolean hadIds = false;
                boolean cooldownWaited = false;
                // Lotes fallidos (ids) para reintentarlos al final.
                final ArrayList<List<String>> failedList = new ArrayList<List<String>>();
                try {
                    List<String> loaded = repo.itemIdsIn(category, subcategory);
                    if (loaded != null) {
                        for (int i = 0; i < loaded.size(); i++) {
                            String itemId = loaded.get(i);
                            if (itemId == null || itemId.length() == 0) {
                                continue;
                            }
                            if (lineKey != null && !lineKey.equals(MarketPage.lineKeyOf(itemId))) {
                                continue;
                            }
                            ids.add(itemId);
                        }
                    }
                    hadIds = !ids.isEmpty();
                    pendingItems = ids.size();
                    final int totalBatches = hadIds
                            ? (ids.size() + SYNC_BATCH - 1) / SYNC_BATCH : 0;

                    if (totalBatches > 0 && !isCancelled()) {
                        postProgress(runToken, 0, totalBatches, 0L);
                        final PriceApi api = new PriceApi();
                        int doneBatches = 0;
                        int cooldownWaits = 0;
                        for (int start = 0; start < ids.size(); start += SYNC_BATCH) {
                            if (isCancelled()) {
                                break;
                            }
                            if (PriceApi.inCooldown()) {
                                if (cooldownWaits >= MAX_COOLDOWN_WAITS) {
                                    break;
                                }
                                cooldownWaits++;
                                cooldownWaited = true;
                                // Antes se abortaba la pasada entera y el
                                // reintento de 3 s/8 s chocaba con el cooldown
                                // de 60 s: se espera de verdad y se sigue.
                                waitCooldown();
                                if (isCancelled()) {
                                    break;
                                }
                            }
                            if (doneBatches > 0 && !sleepQuietly(SYNC_BATCH_DELAY_MS)) {
                                break;
                            }
                            int stopAt = Math.min(ids.size(), start + SYNC_BATCH);
                            final List<String> batch = new ArrayList<String>(
                                    ids.subList(start, stopAt));
                            List<PriceApi.Quote> quotes = null;
                            boolean batchFailed = false;
                            try {
                                // MULTI-MERCADO: una petición trae los ocho
                                // mercados del lote (~8 veces menos llamadas).
                                quotes = api.fetchMarkets(batch, marketKeys,
                                        SYNC_QUALITIES, null);
                                int innerFailed = api.lastFailedBatches();
                                if (innerFailed > 0) {
                                    failedBatches += innerFailed;
                                    batchFailed = true;
                                }
                            } catch (PriceApiException error) {
                                failedBatches++;
                                batchFailed = true;
                                AppLog.log("Sync", "lote fallido ("
                                        + batch.size() + " ids): " + error);
                            }
                            if (quotes != null && !quotes.isEmpty()) {
                                changed += repo.applyQuotes(quotes, priceRun);
                            }
                            if (batchFailed) {
                                failedList.add(batch);
                            } else {
                                try {
                                    repo.markChecked(marketKeys, batch,
                                            System.currentTimeMillis());
                                } catch (RuntimeException error) {
                                    AppLog.failure("Sync", "markChecked", error);
                                }
                            }
                            requestedItems += batch.size();
                            pendingItems -= batch.size();
                            doneBatches++;
                            long elapsed = System.currentTimeMillis() - syncStart;
                            long eta = doneBatches > 0
                                    ? (elapsed / (long) doneBatches)
                                            * (long) (totalBatches - doneBatches)
                                    : 0L;
                            postProgress(runToken, doneBatches, totalBatches, eta);
                        }

                        // Reintento de los lotes fallidos: espera creciente y,
                        // si AODP pidió esperar, se espera al cooldown real.
                        if (!failedList.isEmpty() && !isCancelled()) {
                            final long[] waits = {3000L, 8000L, 15000L};
                            for (int round = 0; round < waits.length
                                    && !failedList.isEmpty() && !isCancelled(); round++) {
                                long wait = waits[round];
                                if (PriceApi.inCooldown()) {
                                    cooldownWaited = true;
                                    wait = Math.max(wait,
                                            PriceApi.cooldownRemainingMs() + 1500L);
                                }
                                if (!sleepQuietly(wait) || isCancelled()) {
                                    break;
                                }
                                int recovered = 0;
                                java.util.Iterator<List<String>> pending = failedList.iterator();
                                while (pending.hasNext() && !isCancelled()) {
                                    if (PriceApi.inCooldown()) {
                                        cooldownWaited = true;
                                        waitCooldown();
                                        if (PriceApi.inCooldown() || isCancelled()) {
                                            break;
                                        }
                                    }
                                    List<String> batch = pending.next();
                                    try {
                                        List<PriceApi.Quote> quotes = api.fetchMarkets(
                                                batch, marketKeys, SYNC_QUALITIES, null);
                                        if (quotes != null && !quotes.isEmpty()) {
                                            changed += repo.applyQuotes(quotes, priceRun);
                                        }
                                        if (api.lastFailedBatches() == 0) {
                                            try {
                                                repo.markChecked(marketKeys, batch,
                                                        System.currentTimeMillis());
                                            } catch (RuntimeException ignored) {
                                                // Marca de trabajo, no dato de precio.
                                            }
                                            failedBatches = Math.max(0, failedBatches - 1);
                                            pending.remove();
                                            recovered++;
                                        }
                                    } catch (PriceApiException error) {
                                        // Sigue pendiente para la ronda siguiente.
                                    }
                                    if (!sleepQuietly(SYNC_BATCH_DELAY_MS)) {
                                        break;
                                    }
                                }
                                AppLog.log("Sync", "reintento " + (round + 1) + "/"
                                        + waits.length + ": recuperados=" + recovered
                                        + " pendientes=" + failedList.size());
                            }
                        }
                        // Marca de "cuándo se preguntó" por mercado, solo si la
                        // pasada quedó completa.
                        if (failedBatches == 0 && pendingItems <= 0) {
                            long now = System.currentTimeMillis();
                            for (int i = 0; i < marketKeys.size(); i++) {
                                String syncKey = syncKeys.get(marketKeys.get(i));
                                if (syncKey != null) {
                                    syncPrefs.edit().putLong(syncKey, now).apply();
                                }
                            }
                        }
                    }
                } catch (RuntimeException error) {
                    failure = R.string.err_storage;
                } finally {
                    com.dsh.albiontracker.data.SyncGate.finish("manual");
                }

                final int count = changed;
                final int errorRes = failure;
                final int failed = failedBatches;
                final boolean allFresh = hadIds && requestedItems == 0
                        && failedBatches == 0 && pendingItems == 0;
                final boolean noneSelected = !hadIds;
                final int leftItems = Math.max(0, pendingItems);
                final boolean waitedCooldown = cooldownWaited;
                final boolean scheduleResume = !noneSelected && (failed > 0 || leftItems > 0);
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (runToken != token) {
                            return;
                        }
                        Notices.clearProgress();
                        if (errorRes != 0) {
                            Notices.add(activity.getString(R.string.shell_sync_error_title),
                                    activity.getString(errorRes), true);
                        } else if (!noneSelected && !allFresh) {
                            Notices.add(activity.getString(R.string.shell_sync_done_title),
                                    doneText(activity, count, failed, leftItems,
                                            waitedCooldown), false);
                        }
                        if (!host.alive()) {
                            return;
                        }
                        syncing = false;
                        host.setBusy(false);
                        if (errorRes != 0) {
                            Ui.toast(activity, errorRes);
                        } else if (noneSelected) {
                            Ui.toast(activity, R.string.mk_sync_empty);
                        } else if (allFresh) {
                            Ui.toast(activity, R.string.mk_dialog_sync_uptodate);
                        } else {
                            Ui.toast(activity, doneText(activity, count, failed, leftItems,
                                    waitedCooldown));
                            AppLog.log("Sync", "fallidos=" + failed
                                    + " pendientes=" + leftItems
                                    + " cooldown=" + waitedCooldown);
                            UploadsLog.add(activity.getApplicationContext(),
                                    "Prices → AODP", count + " precios · " + failed
                                            + " fallidos",
                                    failed == 0 && leftItems == 0 ? "OK" : "Parcial");
                        }
                        // Pasada incompleta: se reanuda sola en unos minutos,
                        // sin que el usuario tenga que volver a pulsar.
                        if (scheduleResume) {
                            com.dsh.albiontracker.data.SyncScheduler.scheduleRetry(activity.getApplicationContext(),
                                    RESUME_DELAY_MS);
                        }
                        host.reload();
                        AlertCheck.check(activity);
                    }
                });
            }
        });
    }

    /**
     * Diálogo de confirmación antes de sincronizar todo el catálogo.
     *
     * <p>Cancelar, tocar fuera o el botón atrás cierran el diálogo y <b>no</b>
     * descargan nada: {@code syncing} solo se activa cuando se pulsa
     * "Sincronizar". El botón negativo únicamente cierra; el positivo cierra el
     * diálogo y relanza la descarga con la confirmación ya dada. Antes de
     * mostrarlo se llama a {@link #closeShellPanels()}, el sustituto local de
     * {@code AppShell.closePanels}: la barra del pager no tiene cajón ni campana
     * que cerrar, pero el guion se conserva.</p>
     */
    private void confirmSyncAll(final Repository repo) {
        final Activity activity = host.activity();
        if (activity == null || repo == null) {
            return;
        }
        closeShellPanels();
        MarketPage.dismiss(syncAllDialog);
        syncAllDialog = null;

        // El recuento del catálogo se consulta fuera del hilo principal.
        final int runToken = token;
        DataThread.run(new Runnable() {
            @Override
            public void run() {
                if (runToken != token || !host.alive()) {
                    return;
                }
                final int count;
                try {
                    count = repo.itemCount();
                } catch (RuntimeException error) {
                    // Si se salió de Mercado el Repository ya está cerrado.
                    AppLog.failure("MarketSync", "MarketSync#confirmSyncAll", error);
                    return;
                }
                final Activity hostActivity = host.activity();
                if (hostActivity == null || runToken != token || !host.alive()) {
                    return;
                }
                hostActivity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (runToken != token || !host.alive()) {
                            return;
                        }
                        showSyncAllDialog(repo, count);
                    }
                });
            }
        });
    }

    /** Muestra la confirmación de "sincronizar todo" con el recuento ya leído. */
    private void showSyncAllDialog(final Repository repo, final int count) {
        final Activity activity = host.activity();
        if (!host.alive() || activity == null) {
            return;
        }
        // Con la cadencia nueva (50 por tanda y 900 ms entre tandas) el
        // catálogo completo son ~25 minutos: se dice antes de empezar.
        int minutes = (int) Math.ceil(
                (double) count * 7L * SYNC_BATCH_DELAY_MS
                        / ((double) SYNC_BATCH * 1000.0 * 60.0));
        if (minutes < 1) {
            minutes = 1;
        }
        // Los mercados salen de Repository.markets(): el mensaje no lleva un
        // número escrito a mano que se quede viejo al añadir una ciudad.
        int marketCount = 0;
        final List<String> knownMarkets = host.markets();
        if (knownMarkets != null) {
            marketCount = knownMarkets.size();
        }
        if (marketCount < 1) {
            marketCount = 1;
        }
        final AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.mk_sync_all_title)
                .setMessage(activity.getString(R.string.mk_sync_all_message,
                        count, minutes, marketCount))
                .setCancelable(true)
                .setNegativeButton(R.string.cancel, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        // Cancelar solo cierra: no descarga ni marca syncing.
                        d.dismiss();
                    }
                })
                .setPositiveButton(R.string.mk_sync_all_ok, null)
                .create();
        dialog.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override
            public void onCancel(DialogInterface d) {
                // Toque fuera o atrás: la confirmación pendiente queda desarmada.
                syncAllConfirmed = false;
            }
        });
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                syncAllConfirmed = false;
            }
        });
        dialog.show();
        // Un botón positivo sin listener no arranca nada por sí solo.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(
                new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        dialog.dismiss();
                        syncAllConfirmed = true;
                        start();
                    }
                });
        syncAllDialog = dialog;
    }

    /**
     * Publica el avance en la campana (entrada viva de {@link Notices}) y en el
     * botón. El aviso se actualiza también si la pantalla ya se está cerrando,
     * para no dejar una barra de progreso colgada; el botón, no.
     */
    private void postProgress(final int runToken, final int done, final int total,
                              final long etaMs) {
        final Activity activity = host.activity();
        if (activity == null) {
            return;
        }
        activity.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (runToken != token) {
                    return;
                }
                Notices.setProgress(activity.getString(R.string.shell_sync_progress_title),
                        done, total, etaMs);
                if (!host.alive() || !syncing) {
                    return;
                }
                host.showProgress(done, total);
            }
        });
    }

    /**
     * Aviso del cooldown global de AODP: "Espera N s antes de volver a
     * sincronizar", con los segundos restantes redondeados hacia arriba. El
     * texto sale de recursos para que cambie con el idioma de la app.
     */
    static String cooldownText(Activity activity) {
        long seconds = (PriceApi.cooldownRemainingMs() + 999L) / 1000L;
        if (seconds < 1L) {
            seconds = 1L;
        }
        return activity.getString(R.string.mk_sync_cooldown, seconds);
    }

    /**
     * Texto del resultado: "{n} precios actualizados" y, si algún lote agotó
     * sus reintentos, " · N lotes fallidos" para que nada se dé por perdido en
     * silencio.
     */
    /** ¿Se pidió cancelar la pasada (botón Detener o vista destruida)? */
    private boolean isCancelled() {
        return stopped
                || Thread.currentThread().isInterrupted()
                || com.dsh.albiontracker.data.SyncGate.cancelRequested();
    }

    /** Espera sin propagar la interrupción como error. */
    private static boolean sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
            return true;
        } catch (InterruptedException stop) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** Espera a que expire el cooldown global de AODP (máximo ~65 s). */
    private static void waitCooldown() {
        long wait = com.dsh.albiontracker.data.PriceApi.cooldownRemainingMs();
        if (wait > 0L) {
            sleepQuietly(wait + 250L);
        }
    }

    private static String doneText(Activity activity, int count, int failedBatches,
                                   int pending, boolean cooldown) {
        String message = activity.getString(R.string.mk_sync_done, count);
        if (failedBatches > 0) {
            message = message + " · " + activity.getResources().getQuantityString(
                    R.plurals.mk_sync_failed_batches, failedBatches, failedBatches);
        }
        if (pending > 0) {
            message = message + " · " + activity.getString(R.string.mk_sync_pending, pending);
            if (cooldown) {
                message = message + " · "
                        + activity.getString(R.string.mk_sync_cooldown_pending);
            }
        }
        return message;
    }

    /**
     * Sustituto local de {@code AppShell.closePanels(Activity)}: el pager pinta
     * su propia barra y no tiene cajón lateral ni campana que cerrar, así que no
     * hay ningún panel que ocultar antes de abrir el diálogo.
     */
    private void closeShellPanels() {
        // Sin cajón ni campana en el pager: no hay nada que cerrar.
    }
}

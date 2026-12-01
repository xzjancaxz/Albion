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
                // Una tanda de precios para TODA la sincronización: los ocho
                // mercados se piden en lotes con pausas, y la pestaña Captura
                // tiene que enseñarlos como una sola actualización.
                final long priceRun = Repository.newPriceRunId();
                final android.content.SharedPreferences syncPrefs = activity
                        .getSharedPreferences("sync_state", Context.MODE_PRIVATE);
                final ArrayList<String> ids = new ArrayList<String>();
                final int[] processedBatches = new int[]{0};
                // Objetos que no llegaron a pedirse (corte, cooldown o error):
                // se cuentan por mercado, no restando lotes del total de ids.
                int pendingItems = 0;
                int changed = 0;
                int failure = 0;
                int failedBatches = 0;
                boolean hadIds = false;
                // Lotes (mercado + ids) que fallaron, para reintentarlos solos
                // al final de la pasada, sin que haya que pulsar el botón.
                final java.util.ArrayList<java.util.Map.Entry<String, List<String>>>
                        failedTodos =
                        new java.util.ArrayList<java.util.Map.Entry<String, List<String>>>();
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
                    // Se sincronizan TODOS los mercados: el selector de la
                    // pantalla solo filtra la vista. Cada mercado aporta sus
                    // propios lotes y un fallo en uno no detiene a los demás.
                    final LinkedHashMap<String, List<String>> byMarket =
                            new LinkedHashMap<String, List<String>>();
                    int totalBatches = 0;
                    if (hadIds && !stopped) {
                        for (int i = 0; i < marketKeys.size(); i++) {
                            final String one = marketKeys.get(i);
                            // Si a este mercado se le preguntó hace menos de la
                            // ventana no se vuelve a pedir. Sin esto se repetía la
                            // descarga entera: updated_at guarda la fecha del DATO
                            // de AODP, y un precio que no cambia conserva la fecha
                            // vieja, así que parecía obsoleto para siempre.
                            List<String> stale = null;
                            try {
                                // Manual = ahora. Se pide TODO lo de la línea
                                // (0 = sin ventana de antigüedad) en vez de
                                // saltarse lo descargado hace menos de 10 min:
                                // el usuario ha pulsado «Actualizar precios» y
                                // espera que se actualice todo lo que AODP
                                // tenga de esos objetos.
                                // Todo (sin ventana) y de más viejo a más nuevo:
                                // así una pasada larga se puede cortar y retomar sin
                                // repetir siempre el mismo principio.
                                stale = repo.idsStaleFor(one, syncQuality, ids, 1L);
                            } catch (RuntimeException error) {
                                AppLog.failure("MarketSync", "MarketSync#run", error);
                                stale = null; // sin dato de frescura se pide igual
                            }
                            if (stale == null) {
                                stale = new ArrayList<String>(ids);
                            }
                            if (stale.isEmpty()) {
                                continue;
                            }
                            byMarket.put(one, stale);
                            totalBatches += (stale.size() + SYNC_BATCH - 1) / SYNC_BATCH;
                        }
                        // Todo lo que hay que pedir, por mercado: lo que no se
                        // llegue a pedir al final será lo "sin actualizar".
                        for (List<String> todo : byMarket.values()) {
                            pendingItems += todo.size();
                        }
                    }

                    if (totalBatches > 0 && !stopped) {
                        postProgress(runToken, 0, totalBatches, 0L);
                        final PriceApi api = new PriceApi();
                        int doneBatches = 0;
                        for (Map.Entry<String, List<String>> entry : byMarket.entrySet()) {
                            if (stopped || Thread.currentThread().isInterrupted()) {
                                break;
                            }
                            final String one = entry.getKey();
                            int failsBefore = failedBatches;
                            List<String> todo = entry.getValue();
                            for (int start = 0; start < todo.size(); start += SYNC_BATCH) {
                                if (stopped || Thread.currentThread().isInterrupted()) {
                                    break;
                                }
                                if (PriceApi.inCooldown()) {
                                    break; // AODP pidió esperar: se corta aquí
                                }
                                if (doneBatches > 0) {
                                    Thread.sleep(SYNC_BATCH_DELAY_MS);
                                }
                                int stopAt = Math.min(todo.size(), start + SYNC_BATCH);
                                List<String> batch =
                                        new ArrayList<String>(todo.subList(start, stopAt));
                                List<PriceApi.Quote> quotes = null;
                                boolean batchFailed = false;
                                try {
                                    quotes = api.fetch(batch, one, SYNC_QUALITIES, null);
                                    int innerFailed = api.lastFailedBatches();
                                    if (innerFailed > 0) {
                                        failedBatches += innerFailed;
                                        batchFailed = true;
                                    }
                                } catch (PriceApiException error) {
                                    // Un lote que no se puede leer (4xx no
                                    // reintentable, respuesta rara) se cuenta y
                                    // se sigue con el siguiente: antes una sola
                                    // tanda abortaba los siete mercados.
                                    failedBatches++;
                                    batchFailed = true;
                                    AppLog.log("Sync", "lote fallido en " + one + ": " + error);
                                    quotes = null;
                                }
                                if (batchFailed) {
                                    failedTodos.add(new java.util.AbstractMap.SimpleEntry
                                            <String, List<String>>(one,
                                            new ArrayList<String>(batch)));
                                }
                                if (quotes != null && !quotes.isEmpty()) {
                                    changed += repo.applyQuotes(quotes, priceRun);
                                }
                                // Este lote ya se pidió: deja de contar como
                                // pendiente, aunque haya fallado (para eso está
                                // el reintento y el contador de fallidos).
                                pendingItems -= batch.size();
                                doneBatches++;
                                processedBatches[0]++;
                                long elapsed = System.currentTimeMillis() - syncStart;
                                long eta = doneBatches > 0
                                        ? (elapsed / (long) doneBatches)
                                                * (long) (totalBatches - doneBatches)
                                        : 0L;
                                postProgress(runToken, doneBatches, totalBatches, eta);
                            }
                            // Se apunta solo si ese mercado bajó sin fallos.
                            if (failedBatches == failsBefore) {
                                final String syncKey = syncKeys.get(one);
                                if (syncKey != null) {
                                    syncPrefs.edit().putLong(syncKey,
                                            System.currentTimeMillis()).apply();
                                }
                            }
                        }
                        // Reintento automático SOLO de los lotes fallidos: dos
                        // rondas con espera creciente. Antes había que volver a
                        // pulsar «Actualizar precios» y se pedía el catálogo
                        // entero otra vez.
                        if (!failedTodos.isEmpty() && !stopped
                                && !Thread.currentThread().isInterrupted()) {
                            final long[] waits = {3000L, 8000L};
                            for (int round = 0; round < waits.length
                                    && !failedTodos.isEmpty() && !stopped; round++) {
                                try {
                                    Thread.sleep(waits[round]);
                                } catch (InterruptedException stop) {
                                    Thread.currentThread().interrupt();
                                    break;
                                }
                                if (stopped || Thread.currentThread().isInterrupted()) {
                                    break;
                                }
                                int recovered = 0;
                                java.util.Iterator<java.util.Map.Entry<String, List<String>>>
                                        pending = failedTodos.iterator();
                                while (pending.hasNext() && !stopped) {
                                    java.util.Map.Entry<String, List<String>> failed =
                                            pending.next();
                                    List<String> batch = failed.getValue();
                                    try {
                                        List<PriceApi.Quote> quotes = api.fetch(
                                                batch, failed.getKey(), SYNC_QUALITIES, null);
                                        if (quotes != null && !quotes.isEmpty()) {
                                            changed += repo.applyQuotes(quotes, priceRun);
                                        }
                                        if (api.lastFailedBatches() == 0) {
                                            failedBatches = Math.max(0, failedBatches - 1);
                                            pending.remove();
                                            recovered++;
                                        }
                                    } catch (PriceApiException error) {
                                        // Sigue pendiente para la ronda siguiente.
                                    }
                                    try {
                                        Thread.sleep(SYNC_BATCH_DELAY_MS);
                                    } catch (InterruptedException stop) {
                                        Thread.currentThread().interrupt();
                                        break;
                                    }
                                }
                                AppLog.log("Sync", "reintento " + (round + 1) + "/"
                                        + waits.length + ": recuperados=" + recovered
                                        + " pendientes=" + failedTodos.size());
                            }
                        }
                    }
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                } catch (RuntimeException error) {
                    failure = R.string.err_storage;
                }

                final int count = changed;
                final int errorRes = failure;
                final int failed = failedBatches;
                // Nada que pedir = todos los mercados se saltaron por recientes.
                // Si no se pidió ningún lote y tampoco quedaba nada pendiente, es
                // que todo estaba reciente; un corte antes de la primera tanda
                // deja pendientes y no debe decir "Precios al día".
                final boolean allFresh = hadIds && processedBatches[0] == 0
                        && failedBatches == 0 && pendingItems == 0;
                // Pendientes = objetos de todos los mercados que no llegaron a
                // pedirse. Antes se restaban los lotes al total de ids y con
                // ocho mercados el contador caía a 0 aunque faltaran tandas.
                final int leftItems = allFresh ? 0 : Math.max(0, pendingItems);
                final boolean noneSelected = !hadIds;
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (runToken != token) {
                            return;
                        }
                        // El aviso queda en la campana aunque el panel esté cerrado.
                        Notices.clearProgress();
                        if (errorRes != 0) {
                            Notices.add(activity.getString(R.string.shell_sync_error_title),
                                    activity.getString(errorRes), true);
                        } else if (!noneSelected && !allFresh) {
                            Notices.add(activity.getString(R.string.shell_sync_done_title),
                                    doneText(activity, count, failed, leftItems), false);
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
                            // Todo dentro de la ventana de 10 min: sin red.
                            Ui.toast(activity, R.string.mk_dialog_sync_uptodate);
                        } else {
                            Ui.toast(activity, doneText(activity, count, failed, leftItems));
                            AppLog.log("Sync", "lotes=" + count
                                    + " fallidos=" + failed + " pendientes=" + leftItems);
                            UploadsLog.add(activity.getApplicationContext(),
                                    "Prices → AODP", count + " lotes · " + failed + " fallidos",
                                    failed == 0 ? "OK" : "Parcial");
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
    private static String doneText(Activity activity, int count, int failedBatches,
                                   int pending) {
        String message = activity.getString(R.string.mk_sync_done, count);
        if (failedBatches > 0) {
            message = message + " · " + activity.getResources().getQuantityString(
                    R.plurals.mk_sync_failed_batches, failedBatches, failedBatches);
        }
        if (pending > 0) {
            message = message + " · " + activity.getString(R.string.mk_sync_pending, pending);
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

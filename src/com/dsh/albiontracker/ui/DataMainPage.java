package com.dsh.albiontracker.ui;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.result.ActivityResultCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.fragment.app.Fragment;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.data.CaptureControl;
import com.dsh.albiontracker.data.CaptureReceiver;
import com.dsh.albiontracker.data.Settings;
import com.google.android.material.progressindicator.LinearProgressIndicator;

/** Página Captura (control de captura) dentro del pager de Datos. */
public final class DataMainPage extends Fragment
        implements com.dsh.albiontracker.ui.pager.PageShown {

    private LinearLayout content;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean ticking;

    /**
     * Petición del permiso de notificaciones (Android 13+) con la API de
     * resultados: el framework ya no entrega estos permisos por
     * {@code onRequestPermissionsResult}.
     */
    private final ActivityResultLauncher<String> notificationPermission =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(),
                    new ActivityResultCallback<Boolean>() {
                        @Override
                        public void onActivityResult(Boolean granted) {
                            if (Boolean.TRUE.equals(granted)) {
                                beginCapture();
                            }
                        }
                    });

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle state) {
        // Panel único: la página entera (tarjetas y sus scroll) vive dentro de
        // una superficie redondeada con el hueco de 8dp sobre la navegación.
        LinearLayout root = ClientUi.pageRoot(getActivity());
        LinearLayout panel = ClientUi.panel(getActivity(), root);
        ScrollView scroll = new ScrollView(getActivity());
        scroll.setFillViewport(true);
        content = new LinearLayout(getActivity());
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = ClientUi.dp(getActivity(), 12);
        content.setPadding(pad, pad, pad, pad);
        scroll.addView(content);
        panel.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT));
        render();
        return root;
    }

    private void render() {
        if (content == null) {
            return;
        }
        content.removeAllViews();
        boolean capturing = CaptureControl.vpnActive(getActivity())
                || CaptureReceiver.hasClient();
        boolean traffic = capturing && CaptureReceiver.receivedBytes() > 0L;
        boolean installed = CaptureControl.installed(getActivity());

        LinearLayout head = ClientUi.card(getActivity(), content);
        LinearLayout titleRow = new LinearLayout(getActivity());
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        // Misma píldora de estado que la pantalla Actividad: antes aquí había
        // un punto suelto con un título de 18sp, y en Actividad una píldora.
        TextView state = new TextView(getActivity());
        // Mismas cadenas que la pantalla Actividad: así las dos pantallas
        // dicen exactamente lo mismo ("● Capturando" / "● En espera").
        state.setText(getString(capturing
                ? R.string.dt_activity_recording : R.string.dt_activity_idle));
        state.setTextSize(12f);
        state.setTextColor(getResources().getColor(
                capturing ? R.color.green : R.color.text_muted, null));
        state.setBackgroundResource(R.drawable.bg_chip);
        int sp = ClientUi.dp(getActivity(), 10);
        int sv = ClientUi.dp(getActivity(), 4);
        state.setPadding(sp, sv, sp, sv);
        titleRow.addView(state, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        titleRow.setPadding(0, 0, 0, ClientUi.dp(getActivity(), 8));
        TextView title = new TextView(getActivity());
        title.setTextSize(18f);
        title.setPadding(ClientUi.dp(getActivity(), 10), ClientUi.dp(getActivity(), 8), 0, 0);
        titleRow.addView(title, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(titleRow);

        TextView body = new TextView(getActivity());
        body.setTextSize(13f);
        body.setTextColor(getResources().getColor(R.color.text_secondary, null));
        body.setPadding(0, ClientUi.dp(getActivity(), 8), 0, ClientUi.dp(getActivity(), 10));
        head.addView(body);

        // Maqueta E3: mientras la captura está activa y llega tráfico del
        // juego se pinta una barra indeterminada; apagada o esperando no hay
        // barra, para no simular trabajo que no existe.
        if (traffic) {
            LinearProgressIndicator progress = new LinearProgressIndicator(getActivity());
            progress.setIndeterminate(true);
            progress.setIndicatorColor(getResources().getColor(R.color.m3_primary, null));
            progress.setTrackColor(getResources().getColor(
                    R.color.m3_surface_container_high, null));
            progress.setTrackThickness(ClientUi.dp(getActivity(), 6));
            progress.setTrackCornerRadius(ClientUi.dp(getActivity(), 3));
            LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            progressParams.bottomMargin = ClientUi.dp(getActivity(), 10);
            head.addView(progress, progressParams);
        }

        TextView action = new TextView(getActivity());
        action.setGravity(Gravity.CENTER);
        action.setTextSize(14f);
        action.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        action.setPadding(0, ClientUi.dp(getActivity(), 13), 0, ClientUi.dp(getActivity(), 13));
        head.addView(action);

        if (!installed) {
            title.setText(getString(R.string.dt_main_missing_title));
            body.setText(getString(R.string.dt_main_missing_body));
            action.setVisibility(View.GONE);
        } else if (!capturing) {
            title.setText(getString(R.string.dt_main_off_title));
            body.setText(getString(R.string.dt_main_off_body));
            action.setText(getString(R.string.dt_main_start));
            action.setBackgroundResource(R.drawable.bg_btn_primary);
            action.setTextColor(getResources().getColor(R.color.black, null));
            action.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    startCaptureWithPermission();
                }
            });
        } else {
            title.setText(traffic ? getString(R.string.dt_main_on_title)
                    : getString(R.string.dt_main_wait_title));
            body.setText(traffic
                    ? getString(R.string.dt_main_on_body)
                    : getString(R.string.dt_main_wait_body));
            action.setText(getString(R.string.dt_main_stop));
            action.setBackgroundResource(R.drawable.bg_btn_secondary);
            action.setTextColor(getResources().getColor(R.color.text_primary, null));
            action.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    CaptureControl.stopFromActivity(getActivity());
                    com.dsh.albiontracker.data.CaptureService.stop(getActivity());
                    render();
                }
            });
        }

        LinearLayout setup = ClientUi.card(getActivity(), content);
        LinearLayout header = new LinearLayout(getActivity());
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = new TextView(getActivity());
        label.setText(getString(R.string.dt_main_setup_label));
        label.setTextSize(12f);
        label.setLetterSpacing(0.12f);
        label.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        label.setTextColor(getResources().getColor(R.color.text_muted, null));
        header.addView(label, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView count = new TextView(getActivity());
        count.setTextSize(12f);
        count.setTextColor(getResources().getColor(R.color.text_muted, null));
        header.addView(count);
        setup.addView(header);

        String server = "east".equals(new Settings(getActivity()).server())
                ? getString(R.string.dt_main_server_east)
                : "europe".equals(new Settings(getActivity()).server())
                ? getString(R.string.dt_main_server_europe)
                : getString(R.string.dt_main_server_west);
        String character = capturing ? CaptureReceiver.stream().character() : "";
        String locationId = capturing ? CaptureReceiver.stream().location() : "";
        String locationName = com.dsh.albiontracker.data.MapIndex.name(getActivity(), locationId);
        // El juego manda el id del mapa; se enseña su nombre («Whitebank Stream»).
        String location = locationName != null && locationName.length() > 0
                ? locationName : locationId;
        int done = 0;
        done += row(setup, getString(R.string.dt_main_row_capture),
                capturing ? getString(R.string.dt_main_state_on)
                        : getString(R.string.dt_main_state_off), capturing);
        done += row(setup, getString(R.string.dt_main_row_traffic),
                traffic ? (CaptureReceiver.receivedBytes() / 1024L) + " KB"
                        : getString(R.string.dt_main_waiting),
                traffic);
        boolean detected = capturing
                && (traffic || character.length() > 0 || location.length() > 0);
        done += row(setup, getString(R.string.dt_main_row_server),
                detected ? server : getString(R.string.dt_main_waiting), detected);
        Boolean premiumKnown = premiumKnown();
        boolean premium = premiumKnown != null
                ? premiumKnown.booleanValue()
                : new Settings(getActivity()).isPremium();
        done += characterRow(setup,
                character.length() > 0 ? character : getString(R.string.dt_main_waiting),
                character.length() > 0, premium);
        done += row(setup, getString(R.string.dt_main_row_location),
                location.length() > 0 ? location
                        : getString(R.string.dt_main_waiting),
                location.length() > 0);
        count.setText(getString(R.string.dt_main_checks_fmt, done));
    }

    private int row(LinearLayout card, String name, String state, boolean ok) {
        LinearLayout row = new LinearLayout(getActivity());
        row.setPadding(0, ClientUi.dp(getActivity(), 7), 0, ClientUi.dp(getActivity(), 7));
        TextView left = new TextView(getActivity());
        left.setText(name);
        left.setTextSize(14f);
        left.setTextColor(getResources().getColor(R.color.text_primary, null));
        row.addView(left, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView right = new TextView(getActivity());
        right.setText(state);
        right.setTextSize(13f);
        right.setTextColor(getResources().getColor(
                ok ? R.color.green : R.color.text_muted, null));
        row.addView(right);
        card.addView(row);
        return ok ? 1 : 0;
    }

    /** Fila de personaje con la corona de premium al lado del nombre. */
    private int characterRow(LinearLayout card, String state, boolean ok, boolean premium) {
        LinearLayout row = new LinearLayout(getActivity());
        row.setPadding(0, ClientUi.dp(getActivity(), 7), 0, ClientUi.dp(getActivity(), 7));
        TextView left = new TextView(getActivity());
        left.setText(getString(R.string.dt_main_row_character));
        left.setTextSize(14f);
        left.setTextColor(getResources().getColor(R.color.text_primary, null));
        row.addView(left, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView right = new TextView(getActivity());
        right.setText(state);
        right.setTextSize(13f);
        right.setTextColor(getResources().getColor(
                ok ? R.color.green : R.color.text_muted, null));
        if (ok) {
            android.graphics.drawable.Drawable crown = getResources()
                    .getDrawable(R.drawable.ic_albion_premium, null).mutate();
            int size = ClientUi.dp(getActivity(), 16);
            crown.setBounds(0, 0, size, size);
            if (!premium) {
                android.graphics.ColorMatrix matrix = new android.graphics.ColorMatrix();
                matrix.setSaturation(0f);
                crown.setColorFilter(new android.graphics.ColorMatrixColorFilter(matrix));
                crown.setAlpha(170);
            }
            right.setCompoundDrawables(null, null, crown, null);
            right.setCompoundDrawablePadding(ClientUi.dp(getActivity(), 5));
        }
        row.addView(right);
        card.addView(row);
        return ok ? 1 : 0;
    }

    /** Premium detectado por la captura, o {@code null} si aún no se sabe. */
    private Boolean premiumKnown() {
        try {
            com.dsh.albiontracker.data.activity.ActivitySession live =
                    CaptureReceiver.stream().activity();
            return live == null ? null : live.premiumKnown();
        } catch (RuntimeException error) {
            return null;
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        ticking = true;
        handler.removeCallbacks(tick);
        handler.postDelayed(tick, 2000L);
    }

    /**
     * La página vuelve a ser la visible: las doce del pager viven a la vez y
     * cambiar de página no dispara {@code onPause}, así que el tick se paró
     * solo y hay que reanudarlo aquí.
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
        handler.removeCallbacks(firstRender);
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

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!ticking) {
                return;
            }
            if (!isPageVisible()) {
                // Se dejó de ver (otra página del pager): se detiene y
                // onPageShown lo reanuda al volver, en vez de repintar una
                // vista oculta cada 2 s.
                ticking = false;
                return;
            }
            // Solo se repinta cuando cambia algo: antes reconstruía toda la
            // vista cada 2 s (removeAllViews), lo que impedía hacer scroll y
            // generaba GC constante. Ahora que no está el contador de eventos,
            // los cambios llegan con el personaje, la zona y el tráfico.
            boolean capturing = CaptureControl.vpnActive(getActivity())
                || CaptureReceiver.hasClient();
            boolean traffic = capturing && CaptureReceiver.receivedBytes() > 0L;
            String character = capturing ? CaptureReceiver.stream().character() : "";
            String location = capturing ? CaptureReceiver.stream().location() : "";
            Boolean premium = premiumKnown();
            long kilobytes = capturing ? CaptureReceiver.receivedBytes() / 1024L : 0L;
            if (capturing != lastCapturing || traffic != lastTraffic
                    || !character.equals(lastCharacter)
                    || !location.equals(lastLocation)
                    || (premium == null ? lastPremium != null : !premium.equals(lastPremium))
                    || Math.abs(kilobytes - lastKilobytes) >= 256L) {
                lastCapturing = capturing;
                lastTraffic = traffic;
                lastCharacter = character;
                lastLocation = location;
                lastPremium = premium;
                lastKilobytes = kilobytes;
                render();
            }
            handler.postDelayed(this, 2000L);
        }
    };

    private Boolean lastPremium;
    private boolean lastCapturing;
    private boolean lastTraffic;
    private String lastCharacter = "";
    private String lastLocation = "";
    private long lastKilobytes = -1L;

    /** Pide el permiso de notificaciones (Android 13+) antes de capturar. */
    private void startCaptureWithPermission() {
        android.app.Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        if (android.os.Build.VERSION.SDK_INT >= 33
                && activity.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS);
        } else {
            beginCapture();
        }
    }

    private void beginCapture() {
        android.app.Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        CaptureControl.startFromActivity(activity);
        com.dsh.albiontracker.data.CaptureService.start(activity);
        Ui.toast(activity, getString(R.string.dt_main_pcap_toast));
        // Referencia guardada para poder cancelarlo: si la pantalla se va antes
        // de los 1,2 s, el render diferido tocaba vistas ya destruidas.
        handler.removeCallbacks(firstRender);
        handler.postDelayed(firstRender, 1200L);
    }

    /** Repintado único tras arrancar la captura. */
    private final Runnable firstRender = new Runnable() {
        @Override
        public void run() {
            if (getActivity() == null) {
                return;
            }
            render();
        }
    };
}

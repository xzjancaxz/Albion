package com.dsh.albiontracker.ui;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;
import android.view.animation.AlphaAnimation;
import android.view.animation.Animation;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.TranslateAnimation;

import androidx.activity.OnBackPressedCallback;

import com.dsh.albiontracker.R;

/**
 * Pantalla de arranque: muestra el emblema mientras se prepara la principal.
 * Sin trabajo pesado aquí; solo transición visual.
 */
public class SplashActivity extends BaseActivity {

    private static final long HOLD_MS = 850L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView subtitleView;
    private boolean dbReady;
    private boolean holdDone;
    private boolean launched;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Durante el arranque el retroceso se ignora: el callback lo consume
        // sin hacer nada y no deja salir de la pantalla.
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                // Ignora el retroceso durante el arranque.
            }
        });
        setContentView(R.layout.activity_splash);

        View logo = findViewById(R.id.splash_logo);
        View title = findViewById(R.id.splash_title);
        View subtitle = findViewById(R.id.splash_subtitle);

        AlphaAnimation fade = new AlphaAnimation(0f, 1f);
        fade.setDuration(500L);
        fade.setInterpolator(new DecelerateInterpolator());
        logo.startAnimation(fade);

        TranslateAnimation rise = new TranslateAnimation(0f, 0f, 24f, 0f);
        rise.setDuration(600L);
        rise.setStartOffset(120L);
        rise.setInterpolator(new DecelerateInterpolator());
        rise.setFillAfter(true);
        title.startAnimation(rise);
        subtitle.startAnimation(rise);

        subtitleView = (TextView) subtitle;
        // La primera vez (o tras un cambio de esquema) crear la base e
        // importar el catálogo tarda unos segundos: se hace aquí, mostrando
        // «Preparando datos…», y las páginas ya la encuentran lista.
        prewarm();

        final Handler handler = this.handler;
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                holdDone = true;
                maybeOpen();
            }
        }, HOLD_MS);
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!dbReady && !launched && subtitleView != null) {
                    subtitleView.setText(R.string.splash_preparing);
                }
            }
        }, 400L);
    }

    /** Crea/abre la base en segundo plano; al terminar continúa el arranque. */
    private void prewarm() {
        final android.content.Context app = getApplicationContext();
        // DataThread: el hilo de datos de la app (las reglas del proyecto no
        // dejan crear hilos propios desde la interfaz).
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                com.dsh.albiontracker.data.Repository repo = null;
                try {
                    repo = new com.dsh.albiontracker.data.Repository(app);
                    repo.prepare();
                } catch (RuntimeException error) {
                    com.dsh.albiontracker.AppLog.failure("Splash", "Splash#prewarm", error);
                } finally {
                    if (repo != null) {
                        repo.close();
                    }
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            dbReady = true;
                            maybeOpen();
                        }
                    });
                }
            }
        });
    }

    private void maybeOpen() {
        if (launched || !dbReady || !holdDone || isFinishing() || isDestroyed()) {
            return;
        }
        launched = true;
        startActivity(new Intent(SplashActivity.this,
                        com.dsh.albiontracker.ui.pager.PagerActivity.class),
                android.app.ActivityOptions.makeCustomAnimation(
                        this, android.R.anim.fade_in, android.R.anim.fade_out)
                        .toBundle());
        finish();
    }

    @Override
    protected void onDestroy() {
        // Sin callbacks pendientes si la Activity muere antes del salto.
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}

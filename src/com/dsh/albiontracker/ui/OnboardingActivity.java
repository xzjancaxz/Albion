package com.dsh.albiontracker.ui;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;

import androidx.activity.result.ActivityResultCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.data.CaptureControl;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;

/** Bienvenida de primera instalación: idioma, permisos y consejos de swipe. */
public final class OnboardingActivity extends BaseActivity {

    private static final String PREFS = "albion_trading_prefs";
    private static final String DONE = "onboarding_done";
    private static final String LAST_VERSION = "last_seen_version";

    private MaterialButton notifications;
    private MaterialButton battery;
    private MaterialButtonToggleGroup languageGroup;
    private boolean bindingLanguage;

    private final ActivityResultLauncher<String> notificationPermission =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(),
                    new ActivityResultCallback<Boolean>() {
                        @Override
                        public void onActivityResult(Boolean granted) {
                            refresh();
                        }
                    });

    /** ¿Hay que enseñar la bienvenida? Los usuarios ya existentes no la ven. */
    public static boolean shouldShow(Context context) {
        if (context == null) {
            return false;
        }
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (prefs.getBoolean(DONE, false)) {
            return false;
        }
        if (prefs.getString(LAST_VERSION, "").length() > 0) {
            // Instalación que viene de una versión anterior: no se le vuelve a pedir.
            prefs.edit().putBoolean(DONE, true).apply();
            return false;
        }
        return true;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_onboarding);
        notifications = (MaterialButton) findViewById(R.id.onboarding_notifications);
        battery = (MaterialButton) findViewById(R.id.onboarding_battery);
        languageGroup = (MaterialButtonToggleGroup) findViewById(
                R.id.onboarding_language_group);

        notifications.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                askNotifications();
            }
        });
        battery.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                askBattery();
            }
        });
        findViewById(R.id.onboarding_pcap).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (CaptureControl.installed(OnboardingActivity.this)) {
                    CaptureControl.open(OnboardingActivity.this);
                } else {
                    Ui.toast(OnboardingActivity.this, R.string.onboarding_pcap_missing);
                }
            }
        });
        findViewById(R.id.onboarding_start).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                finishOnboarding();
            }
        });

        languageGroup.addOnButtonCheckedListener(
                new MaterialButtonToggleGroup.OnButtonCheckedListener() {
                    @Override
                    public void onButtonChecked(MaterialButtonToggleGroup group,
                                                int checkedId, boolean isChecked) {
                        if (!isChecked || bindingLanguage) {
                            return;
                        }
                        String lang = checkedId == R.id.onboarding_lang_en
                                ? LocaleHelper.LANG_EN : LocaleHelper.LANG_ES;
                        if (!lang.equals(LocaleHelper.current(OnboardingActivity.this))) {
                            LocaleHelper.setLanguage(OnboardingActivity.this, lang);
                            recreate();
                        }
                    }
                });
        bindLanguage();
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void bindLanguage() {
        bindingLanguage = true;
        languageGroup.check(LocaleHelper.LANG_EN.equals(LocaleHelper.current(this))
                ? R.id.onboarding_lang_en : R.id.onboarding_lang_es);
        bindingLanguage = false;
    }

    private void askNotifications() {
        if (Build.VERSION.SDK_INT < 33
                || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            refresh();
            return;
        }
        notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS);
    }

    private void askBattery() {
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        if (power != null && power.isIgnoringBatteryOptimizations(getPackageName())) {
            refresh();
            return;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            intent.setData(Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (RuntimeException error) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (RuntimeException ignored) {
                Ui.toast(this, R.string.err_storage);
            }
        }
    }

    private void refresh() {
        boolean notified = Build.VERSION.SDK_INT < 33
                || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
        notifications.setText(notified ? R.string.onboarding_allowed : R.string.onboarding_allow);
        notifications.setEnabled(!notified);

        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        boolean batteryOk = power == null
                || power.isIgnoringBatteryOptimizations(getPackageName());
        battery.setText(batteryOk ? R.string.onboarding_allowed : R.string.onboarding_allow);
        battery.setEnabled(!batteryOk);
    }

    private void finishOnboarding() {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        String version = "";
        try {
            version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) {
            // sin versión: no pasa nada
        }
        prefs.edit()
                .putBoolean(DONE, true)
                .putString(LAST_VERSION, version == null ? "" : version)
                .apply();
        startActivity(new Intent(this, com.dsh.albiontracker.ui.pager.PagerActivity.class));
        finish();
    }
}

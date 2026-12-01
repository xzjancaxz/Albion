package com.dsh.albiontracker.ui;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.ui.pager.SwipePager;

/** Pager propio de la sección Datos (empezando por Resumen). */
public final class DataPagerActivity extends BaseActivity implements SwipePager.OnPageChangedListener {

    /** Páginas disponibles; crecerá una por una. */
    private static final int PAGE_COUNT = 5;
    private static final int BASE_ID = 0x7100;
    /** Títulos de las páginas (mismos recursos que el pager principal). */
    private static final int[] TITLES = {
            R.string.tab_data_main, R.string.tab_data_activity, R.string.tab_data_trades,
            R.string.tab_data_capture, R.string.tab_data_settings
    };

    public static final String EXTRA_PAGE = "page";

    /** Página activa en {@link #onSaveInstanceState}, para sobrevivir a la rotación. */
    private static final String STATE_PAGE = "data_pager.page";

    private SwipePager pager;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_data_pager);
        // El título de la página vive en data_header: antes se ocultaba el
        // header y updateTitle escribía en una vista invisible.
        pager = (SwipePager) findViewById(R.id.data_pager);
        pager.setOnPageChangedListener(this);
        buildPages();
        ClientNav.setup(this, 0);
        wireNav();
        final int start = Math.max(0, Math.min(PAGE_COUNT - 1,
                savedInstanceState != null
                        ? savedInstanceState.getInt(STATE_PAGE, 0)
                        : getIntent().getIntExtra(EXTRA_PAGE, 0)));
        pager.post(new Runnable() {
            @Override
            public void run() {
                if (start > 0) {
                    pager.setCurrentItem(start, false);
                }
                updateTitle(start);
            }
        });
        updateTitle(start);
    }

    /** Dentro del pager, la barra inferior cambia de página en vez de abrir otra pantalla. */
    private void wireNav() {
        int[] ids = {R.id.nav_main, R.id.nav_activity, R.id.nav_trades,
                R.id.nav_capture, R.id.nav_settings};
        for (int i = 0; i < ids.length; i++) {
            final int index = i;
            View item = findViewById(ids[i]);
            if (item == null) {
                continue;
            }
            item.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    pager.setCurrentItem(index, true);
                }
            });
        }
    }

    private void buildPages() {
        FragmentManager manager = getSupportFragmentManager();
        for (int i = 0; i < PAGE_COUNT; i++) {
            FrameLayout container = new FrameLayout(this);
            container.setId(BASE_ID + i);
            pager.addView(container, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            // Tras una recreación los fragmentos ya están restaurados por el
            // FragmentManager: no se vuelven a añadir (evita
            // "Fragment already added").
            if (manager.findFragmentByTag("data" + i) != null) {
                continue;
            }
            Fragment page = i == 0 ? new DataMainPage()
                    : i == 1 ? new DataActivityPage()
                    : i == 2 ? new DataTradesPage()
                    : i == 3 ? new DataCapturePage()
                    : new DataSettingsPage();
            manager.beginTransaction()
                    .add(BASE_ID + i, page, "data" + i)
                    .commitAllowingStateLoss();
        }
        manager.executePendingTransactions();
    }

    private void updateTitle(int index) {
        TextView title = (TextView) findViewById(R.id.client_title);
        if (title != null) {
            title.setText(getString(TITLES[Math.max(0, Math.min(TITLES.length - 1, index))]));
        }
        int[] ids = {R.id.nav_main, R.id.nav_activity, R.id.nav_trades,
                R.id.nav_capture, R.id.nav_settings};
        for (int i = 0; i < ids.length; i++) {
            TextView item = (TextView) findViewById(ids[i]);
            if (item != null) {
                item.setTextColor(getResources().getColor(
                        i == index ? R.color.purple : R.color.text_muted, null));
            }
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        // Al recrear (rotación), onCreate lee esta página en vez de EXTRA_PAGE.
        outState.putInt(STATE_PAGE, pager == null ? 0 : pager.getCurrentItem());
    }

    @Override
    public void onPageChanged(int index) {
        updateTitle(index);
    }
}

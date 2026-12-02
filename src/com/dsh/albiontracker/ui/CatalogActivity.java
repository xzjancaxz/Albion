package com.dsh.albiontracker.ui;

import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.fragment.app.Fragment;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.data.Item;
import com.dsh.albiontracker.ui.pager.CatalogPage;

/**
 * Selector de objeto del catálogo.
 *
 * <p>Ya no dibuja su propio catálogo: aloja la misma
 * {@link CatalogPage} del paginador en modo selector. Así el buscador, el
 * árbol de categorías, los filtros y la lista existen una sola vez (antes
 * esta pantalla duplicaba las 1.200 líneas de la página).</p>
 *
 * <p>Con {@link #EXTRA_PICK} la pantalla devuelve el objeto tocado en el
 * {@code Intent} de resultado con {@link #EXTRA_ITEM_ID},
 * {@link #EXTRA_ITEM_NAME} y {@link #EXTRA_ITEM_QUALITY}; sin él se comporta
 * como un catálogo normal (abre la ficha del objeto).</p>
 */
public final class CatalogActivity extends BaseActivity
        implements CatalogPage.ItemPickedListener {

    /** Si es true, la pantalla actúa como selector de objeto y devuelve el elegido. */
    public static final String EXTRA_PICK = "com.dsh.albiontracker.extra.CATALOG_PICK";

    /** Id del objeto devuelto en modo selección. */
    public static final String EXTRA_ITEM_ID = "com.dsh.albiontracker.extra.ITEM_ID";

    /** Nombre visible del objeto devuelto en modo selección. */
    public static final String EXTRA_ITEM_NAME = "com.dsh.albiontracker.extra.ITEM_NAME";

    /** Calidad de la fila elegida en el selector. */
    public static final String EXTRA_ITEM_QUALITY = "com.dsh.albiontracker.extra.ITEM_QUALITY";

    /**
     * Etiqueta del fragmento alojado. El FragmentManager lo restaura al
     * recrear la Activity; se busca por etiqueta para no añadir otro encima.
     */
    private static final String TAG_CATALOG = "catalog_page";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        boolean pickMode = getIntent().getBooleanExtra(EXTRA_PICK, false);

        // Cabecera propia y mínima: título y flecha de volver. El paginador no
        // está aquí, así que la página oculta su barra (la pinta el pager) y
        // esta pantalla pone la suya, sin duplicar nada del catálogo.
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        int pad = dp(6);
        bar.setPadding(pad, pad, pad, pad);

        TextView back = new TextView(this);
        back.setText(getString(R.string.flip_back));
        back.setContentDescription(getString(R.string.back));
        back.setTextSize(18f);
        back.setTextColor(getResources().getColor(R.color.text_primary, getTheme()));
        // Zona pulsable de 48dp y nombre para el lector de pantalla; el texto
        // conserva su tamaño.
        back.setContentDescription(getString(R.string.back));
        back.setGravity(Gravity.CENTER_VERTICAL);
        back.setMinWidth(dp(48));
        back.setMinHeight(dp(48));
        back.setPadding(dp(10), dp(6), dp(10), dp(6));
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                finish();
            }
        });
        bar.addView(back, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(this);
        title.setText(getString(R.string.cat_title));
        title.setTextSize(18f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(getResources().getColor(R.color.text_primary, getTheme()));
        bar.addView(title, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        root.addView(bar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        FrameLayout container = new FrameLayout(this);
        // Id fijo de recurso: generateViewId() cambia en cada creación y el
        // FragmentManager restaurado busca su contenedor por el id guardado.
        container.setId(R.id.catalog_fragment_container);
        // Mismo panel redondeado que las páginas del paginador (detalle 3):
        // antes la ficha del catálogo iba a pelo sobre el fondo.
        container.setBackgroundResource(R.drawable.bg_panel);
        container.setClipToOutline(true);
        LinearLayout.LayoutParams containerParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        containerParams.leftMargin = dp(12);
        containerParams.rightMargin = dp(12);
        containerParams.bottomMargin = dp(8);
        root.addView(container, containerParams);
        setContentView(root);

        Fragment restored = getSupportFragmentManager().findFragmentByTag(TAG_CATALOG);
        if (restored != null) {
            // El FragmentManager ya engancha la página restaurada a este id;
            // solo hay que devolverle el oyente que no viaja en el estado.
            if (pickMode && restored instanceof CatalogPage) {
                ((CatalogPage) restored).setItemPickedListener(this);
            }
            return;
        }

        CatalogPage page = new CatalogPage();
        if (pickMode) {
            page.setItemPickedListener(this);
        }
        getSupportFragmentManager().beginTransaction()
                .add(R.id.catalog_fragment_container, page, TAG_CATALOG)
                .commit();
    }

    /** El usuario tocó una fila: se devuelve el objeto a quien abrió el selector. */
    @Override
    public void onItemPicked(Item item, int quality) {
        if (item == null) {
            return;
        }
        Intent result = new Intent();
        result.putExtra(EXTRA_ITEM_ID, item.id());
        result.putExtra(EXTRA_ITEM_NAME, displayName(item));
        result.putExtra(EXTRA_ITEM_QUALITY, quality <= 0 ? 1 : quality);
        setResult(RESULT_OK, result);
        finish();
    }

    /** Nombre visible del objeto (traducido si lo hay). */
    private static String displayName(Item item) {
        if (item == null) {
            return "";
        }
        String display = item.localizedName();
        if (display == null || display.length() == 0) {
            display = item.name();
        }
        return display == null ? "" : display;
    }

    /** Píxeles desde dp para los rellenos de la cabecera. */
    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}

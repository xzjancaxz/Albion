package com.dsh.albiontracker.ui;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import androidx.activity.result.ActivityResultLauncher;

import android.text.Editable;
import android.text.TextWatcher;
import android.widget.EditText;

import com.dsh.albiontracker.R;

/**
 * Piezas comunes de los formularios de operación (Calculadora y nueva orden).
 *
 * <p>Las dos pantallas montan el mismo tipo de formulario —objeto elegido en el
 * catálogo, precios y cantidades escritos a mano— y tenían copiadas línea por
 * línea las mismas utilidades, incluido el rechazo de importes mal escritos.
 * Aquí viven una sola vez: lo que se corrige en un formulario ya no se queda
 * sin corregir en el otro, que es exactamente lo que pasaba antes.</p>
 *
 * <p>Solo se movió lo que no depende del estado de la pantalla. Los impuestos,
 * los cálculos y la selección de mercado siguen en cada formulario porque no
 * son iguales. La pantalla se pasa como parámetro porque también es el dueño de
 * los avisos y del resultado del selector.</p>
 */
public final class TradeFormSupport {

    private TradeFormSupport() {
    }

    /**
     * Ruta actualizada que dejó el selector de objetos al volver al formulario.
     *
     * <p>Se lee en {@code onActivityResult}, antes de comprobar la petición: el
     * selector puede haber cambiado de categoría aunque el usuario cancele.
     * Devuelve {@code null} cuando no hay ruta y el catálogo debe abrirse desde
     * su raíz.</p>
     */
    public static String[] ownRoute() {
        if (SelectionState.category() == null && SelectionState.subcategory() == null
                && SelectionState.line() == null) {
            return null;
        }
        return new String[]{SelectionState.category(), SelectionState.subcategory(),
                SelectionState.line(), SelectionState.lineName()};
    }

    /** Filtros (tier, encantamiento, calidad) que dejó el selector de objetos. */
    public static int[] ownFilters() {
        return new int[]{SelectionState.tier(), SelectionState.enchant(),
                SelectionState.quality()};
    }

    /**
     * Abre el catálogo en modo selección y devuelve el objeto elegido.
     *
     * <p>Cada pantalla tiene su propia ruta y sus filtros: se aplican justo
     * antes de abrir para que el selector no arrastre la selección de otra
     * pantalla. Si el catálogo no está disponible se avisa con el texto propio
     * de la pantalla ({@code errorRes}), sin inventar uno común.</p>
     *
     * @param activity    pantalla dueña del lanzador y de los avisos
     * @param launcher    lanzador de la API moderna de resultados de la pantalla
     * @param errorRes    aviso si el catálogo no se puede abrir
     * @param ownRoute    ruta propia (puede ser {@code null})
     * @param ownFilters  filtros propios de la pantalla
     */
    public static void openItemPicker(Activity activity, ActivityResultLauncher<Intent> launcher,
                                      int errorRes, String[] ownRoute, int[] ownFilters) {
        if (activity == null || launcher == null) {
            return;
        }
        final int[] filters = ownFilters != null && ownFilters.length >= 3
                ? ownFilters : new int[]{-1, -1, -1};
        if (ownRoute == null) {
            SelectionState.clear();
        } else if (ownRoute.length >= 4) {
            SelectionState.set(ownRoute[0], ownRoute[1], ownRoute[2], ownRoute[3]);
        } else {
            SelectionState.clear();
        }
        SelectionState.setFilters(filters[0], filters[1], filters[2]);
        try {
            Intent intent = new Intent(activity, CatalogActivity.class);
            intent.putExtra(CatalogActivity.EXTRA_PICK, true);
            launcher.launch(intent);
        } catch (ActivityNotFoundException e) {
            Ui.toast(activity, errorRes);
        }
    }

    /**
     * Aviso de «no se pudo leer el almacenamiento» desde cualquier hilo.
     *
     * <p>Las consultas que fallan llegan desde {@code DataThread}; el aviso se
     * publica en el hilo de la interfaz y solo si la pantalla sigue viva.</p>
     */
    public static void toastStorage(final Activity activity) {
        if (activity == null) {
            return;
        }
        activity.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (!activity.isFinishing() && !activity.isDestroyed()) {
                    Ui.toast(activity, R.string.err_storage);
                }
            }
        });
    }

    /** Importe escrito en un campo; -1 si está vacío o mal escrito. */
    public static long parseAmount(EditText input) {
        if (input == null) {
            return -1L;
        }
        return Ui.parseSilver(input.getText().toString());
    }

    /** Texto del campo, nunca {@code null}. */
    public static String safe(String value) {
        return value == null ? "" : value;
    }

    /**
     * Engancha un vigilante de texto que solo avisa al final del cambio.
     *
     * <p>Los formularios no reaccionan a los avisos intermedios, así que los
     * vacíos se declaran una vez aquí en vez de repetir el {@link TextWatcher}
     * entero en cada campo.</p>
     */
    public static void watch(EditText input, final Runnable afterChange) {
        if (input == null || afterChange == null) {
            return;
        }
        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                // sin acción
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                // sin acción
            }

            @Override
            public void afterTextChanged(Editable s) {
                afterChange.run();
            }
        });
    }
}

package com.dsh.albiontracker.ui.pager;

import android.app.Activity;
import android.content.Context;
import android.view.View;
import android.widget.EditText;

import androidx.fragment.app.Fragment;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.ui.Ui;

/**
 * Piezas comunes de las páginas con lista (Órdenes y Almacén).
 *
 * <p>Las dos son {@link Fragment} de AndroidX con la misma armadura: ocultan
 * la barra del layout porque el pager ya pinta la suya, avisan de los errores
 * de almacenamiento solo si la página sigue viva, leen los importes escritos a
 * mano con la misma regla y traducen la calidad del objeto igual. Todo estaba
 * copiado en las dos páginas y se mantenía a medias; aquí vive una sola vez.</p>
 *
 * <p>Se pasa el fragmento porque {@code getActivity()} devuelve {@code null}
 * justo cuando su vista ya no sirve: la comprobación de vida tiene que ser la
 * misma en las dos páginas para no dejar avisos en una pantalla muerta.</p>
 */
public final class ListRowSupport {

    private ListRowSupport() {
    }

    /** El fragmento sigue vivo y con Activity? (sustituye a isFinishing/isDestroyed). */
    public static boolean alive(Fragment page) {
        final Activity activity = page == null ? null : page.getActivity();
        return page != null && page.isAdded() && activity != null
                && !activity.isFinishing() && !activity.isDestroyed();
    }

    /** Aviso de almacenamiento ilegible, solo si la página sigue viva. */
    public static void toastStorage(final Fragment page) {
        final Activity activity = page == null ? null : page.getActivity();
        if (activity == null) {
            return;
        }
        activity.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (alive(page)) {
                    Ui.toast(activity, R.string.err_storage);
                }
            }
        });
    }

    /**
     * Etiqueta de calidad a partir de {@code R.array.qualities}.
     *
     * <p>Si el array no está (la vista ya se liberó) o la calidad queda fuera de
     * rango se muestra el número: antes se devolvía el valor crudo y era la
     * única salida razonable sin recursos.</p>
     */
    public static String qualityLabel(String[] qualities, int quality) {
        if (qualities == null || qualities.length == 0) {
            return String.valueOf(quality);
        }
        int index = quality - 1;
        if (index < 0 || index >= qualities.length) {
            return String.valueOf(quality);
        }
        return qualities[index];
    }

    /** Texto nunca {@code null}. */
    public static String safe(String value) {
        return value == null ? "" : value;
    }

    /** Importe escrito en un campo; -1 si está vacío o mal escrito. */
    public static long parseAmount(EditText input) {
        if (input == null) {
            return -1L;
        }
        return Ui.parseSilver(input.getText().toString());
    }

    /**
     * Oculta la barra del layout de la página: el pager ya pinta la superior de
     * la app y dos barras seguidas se veían duplicadas.
     */
    public static void hideAppbar(View root) {
        if (root == null) {
            return;
        }
        final View bar = root.findViewById(R.id.appbar);
        if (bar != null) {
            bar.setVisibility(View.GONE);
        }
    }

    /**
     * Opciones de un filtro de mercado: «Todos» seguido de {@code R.array.markets}.
     *
     * <p>El índice 0 es el comodín sin filtro que comparten {@link #marketIndex}
     * y los desplegables; por eso la etiqueta y la lista se construyen juntas y
     * nunca se desalinean.</p>
     */
    public static String[] withAllLabel(Context context, String[] markets) {
        String[] list = markets == null ? new String[0] : markets;
        String[] options = new String[list.length + 1];
        options[0] = context == null ? "" : context.getString(R.string.all);
        System.arraycopy(list, 0, options, 1, list.length);
        return options;
    }

    /**
     * Posición del mercado activo dentro de las opciones, empezando en 1: el 0
     * es «Todos» y también lo que se devuelve cuando no hay filtro o el mercado
     * ya no está en la lista.
     */
    public static int marketIndex(String[] options, String market) {
        if (options == null || market == null) {
            return 0;
        }
        for (int i = 1; i < options.length; i++) {
            if (market.equals(options[i])) {
                return i;
            }
        }
        return 0;
    }
}

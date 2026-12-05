package com.dsh.albiontracker.ui;

import android.content.Context;
import android.view.View;
import android.widget.Toast;

import com.dsh.albiontracker.R;
import com.google.android.material.snackbar.Snackbar;

import java.lang.ref.WeakReference;
import java.text.NumberFormat;
import java.util.Locale;

/** Utilidades de formato y avisos compartidas por la interfaz. */
public final class Ui {

    /**
     * Idioma de la app para los números. No se usa {@code Locale.getDefault()}
     * porque una pantalla podía quedarse con el idioma del sistema: los
     * importes salían con comas ("5,000,000") mientras el resto usaba puntos
     * ("5.000.000"). {@link LocaleHelper#wrap} lo fija al arrancar.
     */
    private static volatile Locale locale = Locale.getDefault();

    /** Fija el idioma de formato (lo llama {@link LocaleHelper#wrap}). */
    static void setLocale(Locale value) {
        if (value != null) {
            locale = value;
        }
    }

    /** Formateador del idioma activo (se crea por llamada: el locale cambia en caliente). */
    private static NumberFormat grouped() {
        return NumberFormat.getIntegerInstance(locale);
    }

    /**
     * Decimal con el separador del idioma activo: "6,5" en español y "6.5" en
     * inglés. Sin separador de miles. Se crea el formateador por llamada porque
     * el locale cambia en caliente.
     *
     * @param minDigits decimales mínimos
     * @param maxDigits decimales máximos
     */
    public static String decimal(double value, int minDigits, int maxDigits) {
        NumberFormat format = NumberFormat.getNumberInstance(locale);
        format.setGroupingUsed(false);
        format.setMinimumFractionDigits(minDigits);
        format.setMaximumFractionDigits(maxDigits);
        return format.format(value);
    }

    private Ui() {
    }

    /** "1.234.567" sin sufijo. */
    public static String number(long value) {
        return grouped().format(value);
    }

    /** "1.234.567 s". */
    public static String money(long silver) {
        return grouped().format(silver) + " s";
    }

    /** "+1.234 s" o "-1.234 s". */
    public static String signed(long silver) {
        return (silver >= 0 ? "+" : "") + grouped().format(silver) + " s";
    }

    /**
     * Interpreta un importe escrito a mano: dígitos con separador de miles
     * bien puesto ("1.234" o "1.234.567", con punto o coma). Devuelve -1 si el
     * texto es inválido.
     *
     * <p>Antes cada pantalla borraba en silencio todo lo que no fuera dígito:
     * "1,5" se guardaba como 15 y "10.5" como 105 (errores 10x/100x). Ahora
     * los decimales y los separadores mal puestos se rechazan.</p>
     */
    public static long parseSilver(String raw) {
        if (raw == null) {
            return -1L;
        }
        String text = raw.trim();
        int length = text.length();
        if (length == 0 || length > 20) {
            return -1L;
        }
        char first = text.charAt(0);
        char last = text.charAt(length - 1);
        if (first == '.' || first == ',' || last == '.' || last == ',') {
            return -1L;
        }
        int digits = 0;
        boolean afterSeparator = false;
        for (int i = length - 1; i >= 0; i--) {
            char ch = text.charAt(i);
            if (ch >= '0' && ch <= '9') {
                digits++;
                afterSeparator = false;
            } else if (ch == '.' || ch == ',') {
                // El separador solo vale si a su derecha hay exactamente un
                // múltiplo de 3 dígitos y no viene otro separador pegado.
                if (afterSeparator || digits == 0 || digits % 3 != 0) {
                    return -1L;
                }
                afterSeparator = true;
            } else {
                return -1L;
            }
        }
        if (digits == 0 || digits > 12) {
            return -1L;
        }
        StringBuilder clean = new StringBuilder(digits);
        for (int i = 0; i < length; i++) {
            char ch = text.charAt(i);
            if (ch >= '0' && ch <= '9') {
                clean.append(ch);
            }
        }
        try {
            return Long.parseLong(clean.toString());
        } catch (NumberFormatException invalid) {
            return -1L;
        }
    }

    /** Última vez que se mostró el aviso genérico de datos guardados. */
    private static long lastStorageToast;

    public static void toast(Context context, int stringRes) {
        // Sin contexto (una pantalla ya cerrada) no hay dónde mostrar el aviso:
        // antes se lanzaba un NPE desde Toast.makeText.
        if (context == null) {
            return;
        }
        // La primera vez que se crea la base varias pantallas pueden fallar a
        // la vez: el mismo aviso cinco veces seguidas no ayuda a nadie.
        if (stringRes == com.dsh.albiontracker.R.string.err_storage) {
            synchronized (Ui.class) {
                long now = System.currentTimeMillis();
                if (now - lastStorageToast < 8_000L) {
                    return;
                }
                lastStorageToast = now;
            }
        }
        Toast.makeText(context, stringRes, Toast.LENGTH_SHORT).show();
    }

    public static void toast(Context context, String message) {
        if (context == null) {
            return;
        }
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show();
    }

    /** Acción opcional del snackbar. */
    public interface SnackAction {
        void run();
    }

    /** Snackbar visible ahora mismo (se cierra antes de abrir otro). */
    private static WeakReference<Snackbar> currentSnackbar;

    /**
     * Aviso de confirmación sobre la vista raíz de la pantalla actual.
     *
     * <p>La maqueta aprobada cambia los toasts de éxito por snackbars. El
     * helper comprueba que la vista siga enganchada a una ventana antes de
     * mostrarlo: una respuesta lenta no puede abrir un snackbar sobre una
     * pantalla ya destruida. Solo hay uno a la vez.</p>
     *
     * @param root        vista raíz de la pantalla (Activity o Fragment)
     * @param messageRes  texto del aviso
     * @param actionRes   texto de la acción, o 0 si no lleva
     * @param action      qué hace la acción; se ignora si {@code actionRes} es 0
     */
    public static void snackbar(View root, int messageRes, int actionRes,
                                SnackAction action) {
        if (root == null || messageRes == 0) {
            return;
        }
        Context context = root.getContext();
        if (context == null) {
            return;
        }
        snackbar(root, context.getString(messageRes), actionRes, action);
    }

    /** Igual que el anterior con el texto ya resuelto. */
    public static void snackbar(View root, CharSequence message, int actionRes,
                                SnackAction action) {
        if (root == null || message == null
                || root.getWindowToken() == null || !root.isAttachedToWindow()) {
            return;
        }
        dismissSnackbar();
        Snackbar bar = Snackbar.make(root, message, Snackbar.LENGTH_SHORT);
        // Estilo de la app: superficie oscura con texto claro y acción lila,
        // en vez del gris claro por defecto de Material.
        bar.setBackgroundTint(root.getContext().getColor(R.color.m3_surface_container_high));
        bar.setTextColor(root.getContext().getColor(R.color.m3_on_surface));
        bar.setActionTextColor(root.getContext().getColor(R.color.m3_primary));
        if (actionRes != 0 && action != null) {
            bar.setAction(actionRes, new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    action.run();
                }
            });
        }
        currentSnackbar = new WeakReference<Snackbar>(bar);
        bar.show();
    }

    /**
     * Snackbar de error (rojo de Material) para un formulario que no debe
     * cerrarse: el usuario corrige y vuelve a intentarlo.
     *
     * <p>Se comprueba que la vista siga enganchada, igual que el snackbar
     * normal, para que una respuesta lenta no abra un aviso sobre una pantalla
     * ya destruida.</p>
     */
    public static void errorSnackbar(View root, CharSequence message) {
        if (root == null || message == null
                || root.getWindowToken() == null || !root.isAttachedToWindow()) {
            return;
        }
        dismissSnackbar();
        Snackbar bar = Snackbar.make(root, message, Snackbar.LENGTH_LONG);
        bar.setBackgroundTint(root.getContext().getColor(R.color.m3_error_container));
        bar.setTextColor(root.getContext().getColor(R.color.m3_on_error_container));
        currentSnackbar = new WeakReference<Snackbar>(bar);
        bar.show();
    }

    /** Cierra el snackbar abierto, si queda alguno. */
    private static void dismissSnackbar() {
        Snackbar bar = currentSnackbar == null ? null : currentSnackbar.get();
        currentSnackbar = null;
        if (bar != null && bar.isShown()) {
            bar.dismiss();
        }
    }
}

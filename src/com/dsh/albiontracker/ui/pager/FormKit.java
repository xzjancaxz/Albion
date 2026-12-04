package com.dsh.albiontracker.ui.pager;

import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.ui.Ui;

/**
 * Piezas comunes de los formularios de diálogo de Órdenes y Almacén.
 *
 * <p>La maqueta aprobada pide los mismos tres controles en todos los
 * formularios: un campo numérico con botones − / +, chips rápidos que fijan un
 * valor y un resumen que se recalcula en vivo. Sin esta clase, cada diálogo
 * llevaría su propia copia del vigilante de texto y del estado de los chips.</p>
 *
 * <p>No toca la base de datos ni conoce el dominio: solo lee y escribe el
 * campo, estiliza los chips y avisa de cada cambio para que la página pinte
 * los importes con {@link com.dsh.albiontracker.data.OrderCycle} o
 * {@link com.dsh.albiontracker.data.SellListing}.</p>
 */
public final class FormKit {

    /** Importe máximo que admite un campo: 12 dígitos, como {@link Ui#parseSilver}. */
    public static final long MAX_AMOUNT = 999_999_999_999L;

    /** Aviso de que el valor de un campo ha cambiado (también al usar − / +). */
    public interface OnAmount {
        void changed(long value);
    }

    private FormKit() {
    }

    /** Importe escrito en el campo; -1 si está vacío o mal escrito. */
    public static long value(EditText input) {
        return ListRowSupport.parseAmount(input);
    }

    /** Escribe un importe con el formato del idioma y deja el cursor al final. */
    public static void setValue(EditText input, long value) {
        if (input == null) {
            return;
        }
        long safe = value < 0L ? 0L : value;
        input.setText(Ui.number(safe));
        input.setSelection(input.getText().length());
    }

    /** Observa el campo: el aviso llega en cada cambio, venga del teclado o de − / +. */
    public static void watch(EditText input, final OnAmount change) {
        if (input == null) {
            return;
        }
        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {
                // sin acción
            }

            @Override
            public void onTextChanged(CharSequence text, int start, int before, int count) {
                // sin acción
            }

            @Override
            public void afterTextChanged(Editable text) {
                if (change != null) {
                    change.changed(value(input));
                }
            }
        });
    }

    /**
     * Engancha los botones − / + de un campo.
     *
     * <p>Si el campo está vacío o mal escrito, el primer toque lo lleva al
     * mínimo; después cada toque suma o resta {@code step} sin salirse de
     * {@code [min, max]}. El resumen se entera por el vigilante de texto.</p>
     */
    public static void stepper(final EditText input, View minus, View plus,
                               final long step, final long min, final long max) {
        if (input == null) {
            return;
        }
        final long safeStep = step <= 0L ? 1L : step;
        final long floor = min < 0L ? 0L : min;
        final long ceiling = max < floor ? floor : max;
        if (minus != null) {
            minus.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    long current = value(input);
                    if (current < 0L) {
                        setValue(input, floor);
                        return;
                    }
                    long next = current - safeStep;
                    setValue(input, next < floor ? floor : next);
                }
            });
        }
        if (plus != null) {
            plus.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    long current = value(input);
                    if (current < 0L) {
                        setValue(input, floor);
                        return;
                    }
                    long next = current + safeStep;
                    if (next > ceiling) {
                        next = ceiling;
                    }
                    setValue(input, next);
                }
            });
        }
    }

    /** Pinta un chip como activo o inactivo con los colores de la app. */
    public static void chip(TextView chip, boolean active) {
        if (chip == null) {
            return;
        }
        chip.setBackgroundResource(active
                ? R.drawable.bg_pill_selected : R.drawable.bg_pill);
        chip.setTextColor(chip.getContext().getColor(active
                ? R.color.m3_on_surface : R.color.m3_on_surface_variant));
    }

    /**
     * Marca como activo el chip cuyo valor coincide con el actual.
     *
     * @param chips  chips en el mismo orden que {@code values}
     * @param values valor que fija cada chip
     * @param actual importe actual del campo
     */
    public static void markChips(TextView[] chips, long[] values, long actual) {
        if (chips == null || values == null) {
            return;
        }
        for (int i = 0; i < chips.length; i++) {
            boolean active = i < values.length && actual >= 0L && values[i] == actual;
            chip(chips[i], active);
        }
    }
}

package com.dsh.albiontracker.ui;

import androidx.fragment.app.FragmentActivity;

import com.dsh.albiontracker.R;
import com.google.android.material.datepicker.CalendarConstraints;
import com.google.android.material.datepicker.MaterialDatePicker;
import com.google.android.material.datepicker.MaterialPickerOnPositiveButtonClickListener;

import java.util.Calendar;
import java.util.TimeZone;

/**
 * Selector de fecha de inicio con el calendario Material 3.
 *
 * <p>Sustituye al antiguo {@code DatePicker} dentro de un diálogo propio. El
 * picker devuelve el día elegido como milisegundos UTC a medianoche; aquí se
 * convierte a la medianoche LOCAL de ese mismo día para que el contador de
 * jornadas no se desplace un día en zonas negativas (América) ni positivas.</p>
 */
public final class DateDialog {

    /** Aviso de fecha elegida. */
    public interface OnDatePicked {
        void onDatePicked(long millis);
    }

    /** Etiqueta del fragmento del calendario en el FragmentManager. */
    private static final String TAG = "start-date-picker";

    private DateDialog() {
    }

    /**
     * Muestra el calendario Material sobre {@code activity} con la fecha
     * {@code initial} (milisegundos locales) ya seleccionada.
     *
     * @return el picker mostrado, para cerrarlo al destruir la vista;
     *         {@code null} si no se pudo abrir
     */
    public static MaterialDatePicker<Long> show(final FragmentActivity activity,
                                                int titleRes, long initial,
                                                final OnDatePicked callback) {
        return show(activity, titleRes, initial, 0L, callback);
    }

    /**
     * Igual que {@link #show(FragmentActivity, int, long, OnDatePicked)} pero
     * con un día máximo seleccionable.
     *
     * <p>Lo usa Operaciones para no dejar elegir un día futuro: las cifras y
     * la lista de un día que aún no ha llegado estarían siempre vacías.</p>
     *
     * @param maxLocalDay medianoche local del último día permitido;
     *                    {@code <= 0} deja el calendario sin tope
     */
    public static MaterialDatePicker<Long> show(final FragmentActivity activity,
                                                int titleRes, long initial,
                                                long maxLocalDay,
                                                final OnDatePicked callback) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return null;
        }
        if (activity.getSupportFragmentManager().isStateSaved()) {
            // La Activity ya guardó su estado: mostrar el DialogFragment ahora
            // lanzaría IllegalStateException.
            return null;
        }
        MaterialDatePicker.Builder<Long> builder = MaterialDatePicker.Builder.datePicker();
        if (titleRes != 0) {
            String title = activity.getString(titleRes).trim();
            if (title.length() > 0) {
                builder.setTitleText(title);
            }
        }
        // El picker trabaja en UTC: se le pasa el mismo día a medianoche UTC.
        builder.setSelection(toUtcDate(initial));
        if (maxLocalDay > 0L) {
            CalendarConstraints.Builder constraints = new CalendarConstraints.Builder();
            constraints.setEnd(toUtcDate(maxLocalDay));
            builder.setCalendarConstraints(constraints.build());
        }
        builder.setPositiveButtonText(R.string.date_picker_accept);
        builder.setNegativeButtonText(R.string.cancel);
        builder.setInputMode(MaterialDatePicker.INPUT_MODE_CALENDAR);

        final MaterialDatePicker<Long> picker = builder.build();
        picker.addOnPositiveButtonClickListener(
                new MaterialPickerOnPositiveButtonClickListener<Long>() {
                    @Override
                    public void onPositiveButtonClick(Long selection) {
                        if (selection == null || callback == null) {
                            return;
                        }
                        callback.onDatePicked(toLocalDate(selection.longValue()));
                    }
                });
        picker.show(activity.getSupportFragmentManager(), TAG);
        return picker;
    }

    /**
     * Día local (se leen año, mes y día; la hora no importa) a medianoche UTC
     * del MISMO día. Si no hay fecha guardada ({@code <= 0}) se usa hoy.
     */
    public static long toUtcDate(long localMillis) {
        Calendar local = Calendar.getInstance();
        if (localMillis > 0L) {
            local.setTimeInMillis(localMillis);
        }
        Calendar utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        utc.clear();
        utc.set(local.get(Calendar.YEAR), local.get(Calendar.MONTH),
                local.get(Calendar.DAY_OF_MONTH), 0, 0, 0);
        return utc.getTimeInMillis();
    }

    /**
     * Medianoche UTC del picker a medianoche LOCAL del mismo día. Se leen los
     * campos UTC (el picker no devuelve otra cosa) y se construye la fecha con
     * la zona del móvil; así no aparece el día anterior en América.
     */
    public static long toLocalDate(long utcMillis) {
        Calendar utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        utc.setTimeInMillis(utcMillis);
        Calendar local = Calendar.getInstance();
        local.clear();
        local.set(utc.get(Calendar.YEAR), utc.get(Calendar.MONTH),
                utc.get(Calendar.DAY_OF_MONTH), 0, 0, 0);
        return local.getTimeInMillis();
    }
}

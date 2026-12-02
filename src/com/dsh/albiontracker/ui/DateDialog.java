package com.dsh.albiontracker.ui;

import android.app.Activity;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.content.DialogInterface;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.DatePicker;
import android.widget.TextView;

import com.dsh.albiontracker.R;

import java.util.Calendar;

/**
 * Diálogo de fecha con el aspecto de la app (tarjeta oscura y botones propios)
 * en lugar del {@code DatePickerDialog} del sistema, que rompía el estilo.
 */
public final class DateDialog {

    /** Aviso de fecha elegida. */
    public interface OnDatePicked {
        void onDatePicked(long millis);
    }

    private DateDialog() {
    }

    /**
     * Muestra el calendario sobre {@code activity} con la fecha {@code initial}.
     *
     * @return el diálogo mostrado, para que la pantalla lo cierre al destruir su
     *         vista; {@code null} si no se pudo abrir
     */
    public static AlertDialog show(final Activity activity, int titleRes, long initial,
                                   final OnDatePicked callback) {
        if (activity == null || activity.isFinishing()) {
            return null;
        }
        final View content = LayoutInflater.from(activity).inflate(R.layout.dialog_date, null);
        final TextView title = (TextView) content.findViewById(R.id.date_title);
        final DatePicker picker = (DatePicker) content.findViewById(R.id.date_picker);
        final Button cancel = (Button) content.findViewById(R.id.date_cancel);
        final Button ok = (Button) content.findViewById(R.id.date_ok);

        if (title != null && titleRes != 0) {
            title.setText(titleRes);
        }
        Calendar calendar = Calendar.getInstance();
        if (initial > 0L) {
            calendar.setTimeInMillis(initial);
        }
        if (picker != null) {
            picker.init(calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH),
                    calendar.get(Calendar.DAY_OF_MONTH), null);
        }

        final AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setView(content)
                .create();
        if (cancel != null) {
            cancel.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    dialog.dismiss();
                }
            });
        }
        if (ok != null) {
            ok.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    Calendar picked = Calendar.getInstance();
                    if (picker != null) {
                        picked.set(picker.getYear(), picker.getMonth(), picker.getDayOfMonth(),
                                0, 0, 0);
                        picked.set(Calendar.MILLISECOND, 0);
                    }
                    dialog.dismiss();
                    if (callback != null) {
                        callback.onDatePicked(picked.getTimeInMillis());
                    }
                }
            });
        }
        dialog.show();
        // Ancho ajustado al calendario: sin franjas vacías a los lados.
        if (dialog.getWindow() != null) {
            int screen = activity.getResources().getDisplayMetrics().widthPixels;
            int max = (int) (340f * activity.getResources().getDisplayMetrics().density);
            int width = Math.min((int) (screen * 0.92f), max);
            dialog.getWindow().setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        return dialog;
    }
}

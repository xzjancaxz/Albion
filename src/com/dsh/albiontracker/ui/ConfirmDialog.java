package com.dsh.albiontracker.ui;

import android.app.Activity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.dsh.albiontracker.R;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/**
 * Confirmación única de las acciones de borrado de Ajustes.
 *
 * <p>Misma pieza para el borrado total, los borrados parciales y la caché:
 * icono, título, consecuencia y acción. El resumen y la casilla son opcionales;
 * cuando la casilla es obligatoria el botón nace deshabilitado y solo se
 * activa al marcarla. El color del botón lo decide {@code danger}: rojo para
 * lo que borra datos del usuario y normal para la caché.</p>
 */
public final class ConfirmDialog {

    /** Qué hacer cuando el usuario confirma. */
    public interface OnConfirmed {
        void onConfirmed();
    }

    private ConfirmDialog() {
    }

    /**
     * Muestra el diálogo con el patrón común de las confirmaciones.
     *
     * @param danger         pinta la acción en rojo (borra datos del usuario)
     * @param requireCheck   exige marcar «Entiendo que…» antes de confirmar
     * @return el diálogo mostrado, para poder actualizar su resumen después o
     *         cerrarlo al salir la vista; {@code null} si no se pudo abrir
     */
    public static AlertDialog show(Activity activity, CharSequence title,
                                   CharSequence message, boolean danger,
                                   CharSequence positiveText, boolean requireCheck,
                                   final OnConfirmed onConfirmed) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return null;
        }
        final View content = LayoutInflater.from(activity)
                .inflate(R.layout.dialog_confirm_danger, null);
        final TextView titleView = (TextView) content.findViewById(R.id.dlg_confirm_title);
        final TextView messageView = (TextView) content.findViewById(R.id.dlg_confirm_message);
        final CheckBox check = (CheckBox) content.findViewById(R.id.dlg_confirm_check);
        final TextView cancel = (TextView) content.findViewById(R.id.dlg_confirm_cancel);
        final Button positive = (Button) content.findViewById(R.id.dlg_confirm_positive);

        titleView.setText(title);
        messageView.setText(message);
        positive.setText(positiveText);
        if (danger) {
            positive.setBackgroundResource(R.drawable.bg_btn_danger);
            positive.setTextColor(activity.getResources().getColor(R.color.white, null));
        }
        positive.setBackgroundTintList(null);

        final AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setView(content)
                .create();

        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                dialog.dismiss();
            }
        });

        if (requireCheck) {
            check.setVisibility(View.VISIBLE);
            // Sin marcar no hay acción posible: el botón rojo no se puede
            // pulsar por accidente, y la casilla es la que lo habilita.
            positive.setEnabled(false);
            positive.setAlpha(0.5f);
            check.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton button, boolean checked) {
                    positive.setEnabled(checked);
                    positive.setAlpha(checked ? 1f : 0.5f);
                }
            });
            check.setChecked(false);
        } else {
            check.setVisibility(View.GONE);
            positive.setEnabled(true);
        }

        positive.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (requireCheck && !check.isChecked()) {
                    return;
                }
                dialog.dismiss();
                if (onConfirmed != null) {
                    onConfirmed.onConfirmed();
                }
            }
        });
        dialog.show();
        return dialog;
    }

    /** Añade una fila al resumen opcional (1 o 2). */
    public static void setSummary(AlertDialog dialog, int row,
                                  CharSequence label, CharSequence value) {
        View rowView = rowView(dialog, row);
        if (rowView == null) {
            return;
        }
        rowView.setVisibility(View.VISIBLE);
        TextView labelView = (TextView) rowView.findViewById(row == 2
                ? R.id.dlg_confirm_summary_label2 : R.id.dlg_confirm_summary_label1);
        TextView valueView = (TextView) rowView.findViewById(row == 2
                ? R.id.dlg_confirm_summary_value2 : R.id.dlg_confirm_summary_value1);
        if (labelView != null) {
            labelView.setText(label);
        }
        if (valueView != null) {
            valueView.setText(value);
        }
        View summary = dialog == null ? null : dialog.findViewById(R.id.dlg_confirm_summary);
        if (summary != null) {
            summary.setVisibility(View.VISIBLE);
        }
    }

    /** Actualiza solo el valor de una fila (por ejemplo, al terminar de contar). */
    public static void setSummaryValue(AlertDialog dialog, int row, CharSequence value) {
        View rowView = rowView(dialog, row);
        if (rowView == null) {
            return;
        }
        TextView valueView = (TextView) rowView.findViewById(row == 2
                ? R.id.dlg_confirm_summary_value2 : R.id.dlg_confirm_summary_value1);
        if (valueView != null) {
            valueView.setText(value);
        }
    }

    private static View rowView(AlertDialog dialog, int row) {
        if (dialog == null) {
            return null;
        }
        return dialog.findViewById(row == 2
                ? R.id.dlg_confirm_summary_row2 : R.id.dlg_confirm_summary_row1);
    }
}

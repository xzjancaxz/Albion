package com.dsh.albiontracker.ui;

import android.app.Activity;
import android.content.Context;
import android.content.DialogInterface;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.dsh.albiontracker.R;
import com.google.android.material.bottomsheet.BottomSheetDialog;

/**
 * Hoja inferior de opciones compartida (maqueta aprobada, secciones C y D).
 *
 * <p>Sustituye a los menús desplegables en los selectores cortos: el impuesto
 * de compra de «Nueva orden» y los menús de mercado/ciudad del Almacén, de
 * Órdenes y de «Nueva orden». No lleva buscador —son listas de dos a ocho
 * opciones— y marca la activa con ✓ y una fila resaltada, como en la
 * maqueta.</p>
 *
 * <p>El llamador pasa las etiquetas ya resueltas y el índice activo; al elegir
 * una fila se cierra la hoja y se devuelve ese índice. La hoja se ata al campo
 * que la abre y se cierra sola si la vista se destruye (rotación o salida),
 * para no dejar una ventana flotante sobre una pantalla muerta.</p>
 */
public final class ChoiceSheet {

    /** Devuelve el índice de la opción elegida. */
    public interface OnPick {
        void pick(int index);
    }

    private static final String CHECK = "✓";

    private ChoiceSheet() {
    }

    /**
     * Abre la hoja debajo de la pantalla.
     *
     * @param anchor   campo que abre la hoja (sirve para cerrarla con la vista)
     * @param titleRes título de la hoja
     * @param options  etiquetas de cada opción
     * @param details  segunda línea de cada opción, o {@code null}
     * @param selected índice de la opción activa
     * @param pick     recibe el índice elegido
     */
    public static void show(final View anchor, int titleRes, String[] options,
                            String[] details, int selected, final OnPick pick) {
        if (anchor == null || options == null || options.length == 0) {
            return;
        }
        final Activity activity = findActivity(anchor.getContext());
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }

        final BottomSheetDialog dialog = new BottomSheetDialog(activity);
        final View content = LayoutInflater.from(activity)
                .inflate(R.layout.sheet_choice, null);
        final TextView title = (TextView) content.findViewById(R.id.sheet_choice_title);
        final LinearLayout list = (LinearLayout) content.findViewById(R.id.sheet_choice_list);
        final View close = content.findViewById(R.id.sheet_choice_close);

        if (title != null) {
            if (titleRes == 0) {
                title.setVisibility(View.GONE);
            } else {
                title.setText(titleRes);
            }
        }

        for (int i = 0; i < options.length; i++) {
            final int index = i;
            final boolean active = i == selected;
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(activity, 48));
            row.setPadding(dp(activity, 12), dp(activity, 9),
                    dp(activity, 12), dp(activity, 9));
            row.setBackgroundResource(active
                    ? R.drawable.bg_option_selected : R.drawable.bg_option);
            row.setClickable(true);
            row.setFocusable(true);

            TextView check = new TextView(activity);
            check.setText(CHECK);
            check.setTextSize(16f);
            check.setTextColor(activity.getColor(R.color.m3_primary));
            check.setGravity(Gravity.CENTER);
            check.setVisibility(active ? View.VISIBLE : View.INVISIBLE);
            row.addView(check, new LinearLayout.LayoutParams(
                    dp(activity, 28), LinearLayout.LayoutParams.WRAP_CONTENT));

            LinearLayout text = new LinearLayout(activity);
            text.setOrientation(LinearLayout.VERTICAL);

            TextView label = new TextView(activity);
            label.setText(options[i]);
            label.setTextSize(13f);
            label.setTextColor(activity.getColor(active
                    ? R.color.m3_on_surface : R.color.m3_on_surface_variant));
            text.addView(label, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));

            String detail = details == null || i >= details.length ? null : details[i];
            if (detail != null && detail.length() > 0) {
                TextView help = new TextView(activity);
                help.setText(detail);
                help.setTextSize(11f);
                help.setTextColor(activity.getColor(R.color.m3_on_surface_variant));
                LinearLayout.LayoutParams helpParams = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                helpParams.topMargin = dp(activity, 2);
                text.addView(help, helpParams);
            }
            row.addView(text, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    dialog.dismiss();
                    if (pick != null) {
                        pick.pick(index);
                    }
                }
            });
            list.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        final View.OnAttachStateChangeListener detach =
                new View.OnAttachStateChangeListener() {
                    @Override
                    public void onViewAttachedToWindow(View view) {
                        // La hoja ya está abierta cuando se engancha.
                    }

                    @Override
                    public void onViewDetachedFromWindow(View view) {
                        if (dialog.isShowing()) {
                            dialog.dismiss();
                        }
                    }
                };
        anchor.addOnAttachStateChangeListener(detach);
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface dismissed) {
                anchor.removeOnAttachStateChangeListener(detach);
            }
        });
        if (close != null) {
            close.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    dialog.dismiss();
                }
            });
        }
        dialog.setContentView(content);
        dialog.show();
    }

    /** Desenvuelve el contexto hasta la Activity (los diálogos envuelven). */
    private static Activity findActivity(Context context) {
        Context current = context;
        while (current instanceof android.content.ContextWrapper) {
            if (current instanceof Activity) {
                return (Activity) current;
            }
            current = ((android.content.ContextWrapper) current).getBaseContext();
        }
        return current instanceof Activity ? (Activity) current : null;
    }

    private static int dp(Context context, int value) {
        return (int) (context.getResources().getDisplayMetrics().density * value);
    }
}

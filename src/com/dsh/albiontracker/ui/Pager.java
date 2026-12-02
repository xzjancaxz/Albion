package com.dsh.albiontracker.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.DialogInterface;
import android.graphics.Typeface;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleEventObserver;
import androidx.lifecycle.LifecycleOwner;

import com.dsh.albiontracker.R;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * Barra de paginación numerada compartida por Catálogo, Mercado y el historial
 * de ventas del Almacén.
 *
 * <p>Se monta sobre {@code view_pager.xml}: {@code ‹} (anterior), el contenedor
 * {@code pager_numbers} con los números y {@code ›} (siguiente), más una
 * etiqueta central opcional "Página X de Y" que abre un diálogo para saltar a
 * una página concreta.</p>
 *
 * <p>La ventana de números muestra como máximo {@value #MAX_NUMBERS} páginas:
 * siempre la primera y la última, y las cercanas a la activa; los huecos se
 * pintan con {@code …}. El número activo va en {@code purple} con el fondo
 * {@code bg_chip} y el resto en {@code text_secondary}. {@code ‹}/{@code ›} se
 * deshabilitan en los extremos.</p>
 *
 * <p>La clase no guarda estado: cada {@link #render} reconstruye la barra con
 * los datos que recibe, así que la pantalla dueña solo tiene que recordar la
 * página actual y volver a llamar cuando cambie.</p>
 */
public final class Pager {

    /** Aviso de cambio de página: la pantalla decide si repinta la lista. */
    public interface OnPage {
        void onPage(int page);
    }

    /** Números visibles como máximo, sin contar los puntos suspensivos. */
    private static final int MAX_NUMBERS = 5;

    /** Marca interna de hueco: se pinta como {@code …}, no como número. */
    private static final int GAP = 0;

    private static final String ELLIPSIS = "…";

    private Pager() {
    }

    /**
     * Pinta la barra con la página activa y el total.
     *
     * @param bar        raíz de {@code view_pager.xml} (o la propia
     *                   {@code pager_bar}); se buscan los hijos por id
     * @param page       página activa, base 1
     * @param totalPages total de páginas; menor que 1 se trata como 1
     * @param callback   recibe la página tocada; puede ser {@code null}
     */
    public static void render(LinearLayout bar, int page, int totalPages, final OnPage callback) {
        if (bar == null) {
            return;
        }
        final int total = totalPages < 1 ? 1 : totalPages;
        final int current = page < 1 ? 1 : (page > total ? total : page);
        final Context context = bar.getContext();

        final View prev = bar.findViewById(R.id.pager_prev);
        final View next = bar.findViewById(R.id.pager_next);
        final LinearLayout numbers = asLayout(bar.findViewById(R.id.pager_numbers));
        final TextView label = asText(bar.findViewById(R.id.pager_label));

        final boolean canPrev = current > 1;
        final boolean canNext = current < total;

        if (prev != null) {
            prev.setEnabled(canPrev);
            prev.setAlpha(canPrev ? 1f : 0.35f);
            prev.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    if (canPrev && callback != null) {
                        callback.onPage(current - 1);
                    }
                }
            });
        }

        if (next != null) {
            next.setEnabled(canNext);
            next.setAlpha(canNext ? 1f : 0.35f);
            next.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    if (canNext && callback != null) {
                        callback.onPage(current + 1);
                    }
                }
            });
        }

        if (numbers != null) {
            numbers.removeAllViews();
            int[] slots = slots(current, total);
            for (int i = 0; i < slots.length; i++) {
                int value = slots[i];
                if (value == GAP) {
                    numbers.addView(gapView(context));
                } else {
                    numbers.addView(cellView(context, value, value == current, callback));
                }
            }
        }

        if (label != null) {
            label.setText(context.getString(R.string.pager_label, current, total));
            label.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    jump(context, current, total, callback);
                }
            });
        }
    }

    /**
     * Ventana de páginas: primera, última y las cercanas a la activa, hasta
     * {@value #MAX_NUMBERS} números. Los huecos se rellenan con {@link #GAP}.
     */
    private static int[] slots(int current, int total) {
        SortedSet<Integer> pages = new TreeSet<Integer>();
        pages.add(Integer.valueOf(1));
        pages.add(Integer.valueOf(total));
        pages.add(Integer.valueOf(current));
        for (int span = 1; pages.size() < MAX_NUMBERS; span++) {
            int before = pages.size();
            int left = current - span;
            int right = current + span;
            if (left >= 1 && pages.size() < MAX_NUMBERS) {
                pages.add(Integer.valueOf(left));
            }
            if (right <= total && pages.size() < MAX_NUMBERS) {
                pages.add(Integer.valueOf(right));
            }
            if (pages.size() == before) {
                break;
            }
        }

        ArrayList<Integer> out = new ArrayList<Integer>();
        int previous = 0;
        for (Iterator<Integer> it = pages.iterator(); it.hasNext(); ) {
            int value = it.next().intValue();
            if (previous > 0 && value - previous > 1) {
                out.add(Integer.valueOf(GAP));
            }
            out.add(Integer.valueOf(value));
            previous = value;
        }
        int[] result = new int[out.size()];
        for (int i = 0; i < result.length; i++) {
            result[i] = out.get(i).intValue();
        }
        return result;
    }

    /** Celda de una página: activa en morado con chip, el resto en secundario. */
    private static TextView cellView(final Context context, final int value, boolean active,
                                     final OnPage callback) {
        TextView cell = new TextView(context);
        // 48dp de alto de zona pulsable (el número conserva su tamaño). El ancho
        // sigue el del número: cinco celdas de 48dp de ancho no caben entre las
        // flechas en pantallas estrechas, y la fila entera es una tira continua.
        int height = dp(context, 48f);
        int width = dp(context, 30f);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, height);
        int margin = dp(context, 1f);
        params.setMargins(margin, 0, margin, 0);
        cell.setLayoutParams(params);
        cell.setMinWidth(width);
        cell.setGravity(Gravity.CENTER);
        cell.setPadding(dp(context, 4f), 0, dp(context, 4f), 0);
        cell.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        cell.setText(String.valueOf(value));
        cell.setContentDescription(context.getString(R.string.pager_go, value));
        if (active) {
            cell.setBackgroundResource(R.drawable.bg_chip);
            cell.setTextColor(context.getColor(R.color.purple));
            cell.setTypeface(cell.getTypeface(), Typeface.BOLD);
        } else {
            cell.setBackgroundResource(android.R.color.transparent);
            cell.setTextColor(context.getColor(R.color.text_secondary));
        }
        cell.setClickable(true);
        cell.setFocusable(true);
        cell.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (callback != null) {
                    callback.onPage(value);
                }
            }
        });
        return cell;
    }

    /** Puntos suspensivos de un hueco de la ventana. */
    private static TextView gapView(Context context) {
        TextView dots = new TextView(context);
        // Misma altura que las celdas para que la fila quede alineada.
        dots.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(context, 48f)));
        dots.setGravity(Gravity.CENTER);
        dots.setPadding(dp(context, 2f), 0, dp(context, 2f), 0);
        dots.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        dots.setText(ELLIPSIS);
        dots.setTextColor(context.getColor(R.color.text_muted));
        dots.setContentDescription(null);
        return dots;
    }

    /** Diálogo "Ir a la página": campo numérico, cancelar y confirmar. */
    private static void jump(final Context context, final int current, final int total,
                             final OnPage callback) {
        if (callback == null) {
            return;
        }
        final EditText input = new EditText(context);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setGravity(Gravity.CENTER);
        input.setHint(R.string.pager_jump_hint);
        input.setText(String.valueOf(current));
        input.setSelection(input.length());

        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(context, 18f);
        box.setPadding(pad, dp(context, 4f), pad, 0);
        box.addView(input, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        final AlertDialog dialog = new AlertDialog.Builder(context, R.style.AppDialog)
                .setTitle(context.getString(R.string.pager_jump_title, total))
                .setView(box)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.confirm, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        int target = parse(input.getText());
                        if (target < 1) {
                            target = 1;
                        }
                        if (target > total) {
                            target = total;
                        }
                        if (target != current) {
                            callback.onPage(target);
                        }
                    }
                })
                .create();
        // El diálogo pertenece a la Activity que aloja la barra: si esa
        // Activity se destruye (rotación, cierre), su ventana no puede quedar
        // viva sobre una jerarquía muerta. El observador se quita en cuanto el
        // diálogo se cierra, no solo al morir la Activity: antes cada apertura
        // dejaba un observador retenido hasta ON_DESTROY.
        final LifecycleOwner owner = lifecycleOwnerOf(context);
        if (owner != null) {
            final Lifecycle lifecycle = owner.getLifecycle();
            final LifecycleEventObserver observer = new LifecycleEventObserver() {
                @Override
                public void onStateChanged(LifecycleOwner source, Lifecycle.Event event) {
                    if (event == Lifecycle.Event.ON_DESTROY) {
                        dialog.dismiss();
                        lifecycle.removeObserver(this);
                    }
                }
            };
            lifecycle.addObserver(observer);
            dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
                @Override
                public void onDismiss(DialogInterface dismissed) {
                    lifecycle.removeObserver(observer);
                }
            });
        }
        dialog.show();
    }

    /**
     * Activity (o envoltorio de contexto) dueña del diálogo, si la hay.
     *
     * <p>Los {@code Context} de tema envuelven la Activity en varios
     * {@link ContextWrapper}; se recorre la cadena hasta encontrar uno que sea
     * {@link LifecycleOwner}.</p>
     */
    private static LifecycleOwner lifecycleOwnerOf(Context context) {
        Context current = context;
        while (current != null) {
            if (current instanceof LifecycleOwner) {
                return (LifecycleOwner) current;
            }
            if (!(current instanceof ContextWrapper)) {
                return null;
            }
            Context base = ((ContextWrapper) current).getBaseContext();
            if (base == null || base == current) {
                return null;
            }
            current = base;
        }
        return null;
    }

    /** Página escrita en el campo; -1 si está vacía o no es un número. */
    private static int parse(CharSequence raw) {
        if (raw == null) {
            return -1;
        }
        String text = raw.toString().trim();
        if (text.length() == 0 || text.length() > 9) {
            return -1;
        }
        int value = 0;
        for (int i = 0; i < text.length(); i++) {
            char character = text.charAt(i);
            if (character < '0' || character > '9') {
                return -1;
            }
            value = value * 10 + (character - '0');
        }
        return value;
    }

    private static LinearLayout asLayout(View view) {
        return view instanceof LinearLayout ? (LinearLayout) view : null;
    }

    private static TextView asText(View view) {
        return view instanceof TextView ? (TextView) view : null;
    }

    private static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}

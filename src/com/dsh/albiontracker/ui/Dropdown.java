package com.dsh.albiontracker.ui;

import android.app.Activity;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.MotionEvent;
import android.view.ViewParent;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.dsh.albiontracker.R;

import java.lang.ref.WeakReference;

/**
 * Menú desplegable con el estilo de la app.
 *
 * <p>Se dibuja como una ventana <b>superpuesta</b> justo debajo del campo que se
 * pulsa: tapa lo que hay debajo en vez de empujarlo, y se cierra al elegir una
 * opción, al tocar fuera o con Atrás. Solo puede haber uno abierto a la vez.</p>
 *
 * <p>La opción activa va en naranja y negrita.</p>
 */
public final class Dropdown {

    /** Callback con el índice elegido. */
    public interface OnPick {
        void pick(int index);
    }

    /** Opciones que se piden al abrir (pueden rellenarse después de cablear). */
    public interface Items {
        String[] get();
    }

    /** Índice marcado, consultado al abrir. */
    public interface CurrentIndex {
        int get();
    }

    /** Filas visibles antes de que la lista se pueda desplazar. */
    private static final int MAX_ROWS = 8;

    /**
     * La lista abierta, para cerrarla antes de abrir otra. Es una referencia
     * débil: si la Activity muere con el menú abierto, su contexto no queda
     * retenido por este campo estático.
     */
    private static WeakReference<View> open;

    /** Campo que abrió la capa abierta (para el interruptor), también débil. */
    private static WeakReference<View> openAnchor;

    private Dropdown() {
    }

    /**
     * Engancha el desplegable a un campo: al pulsarlo se abre la lista encima
     * del contenido, sin moverlo.
     */
    public static void attach(View anchor, final String[] items, final int selected,
                              final OnPick pick) {
        final String[] snapshot = items;
        // El índice se recuerda aquí y se ACTUALIZA al elegir. Antes era una
        // copia fija del valor del primer enganche: el selector abría siempre
        // resaltado en la opción inicial (p. ej. Thetford aunque eligieras otra
        // ciudad) hasta volver a crear la pantalla.
        final int[] state = {selected};
        attach(anchor, new Items() {
            @Override
            public String[] get() {
                return snapshot;
            }
        }, new CurrentIndex() {
            @Override
            public int get() {
                return state[0];
            }
        }, new OnPick() {
            @Override
            public void pick(int index) {
                state[0] = index;
                pick.pick(index);
            }
        });
    }

    /* Igual que el anterior, leyendo las opciones y el índice al abrir. */
    /*
     * Engancha el campo y abre la lista en el acto.
     *
     * <p>Para los campos cuyo toque se atiende a mano: sin esto el primer toque
     * solo instalaba el escuchador y el desplegable no aparecía hasta el
     * segundo, que es justo lo que se notaba como «hay que tocar varias
     * veces».</p>
     */
    /**
     * Marca un campo como selector sin abrirlo.
     *
     * <p>Hace falta marcarlo desde que se monta la pantalla: si solo se marcara
     * al engancharlo (primer toque), saltar de otro desplegable a este no
     * funcionaría hasta haberlo tocado una vez.</p>
     */
    public static void register(View anchor) {
        if (anchor != null) {
            anchor.setTag(R.id.inline_menu_anchor, Boolean.TRUE);
        }
    }

    public static void attachAndOpen(final View anchor, final Items items,
                                     final CurrentIndex current, final OnPick pick) {
        attach(anchor, items, current, pick);
        String[] options = items.get();
        if (options == null || options.length == 0) {
            Context context = anchor == null ? null : anchor.getContext();
            if (context != null) {
                Ui.toast(context, R.string.ui_no_options);
            }
            return;
        }
        open(anchor, options, current.get(), pick);
    }

    /** Igual, con la lista fija. */
    public static void attachAndOpen(View anchor, String[] options, int selected,
                                     OnPick pick) {
        attachAndOpen(anchor, new Items() {
            @Override
            public String[] get() {
                return options;
            }
        }, new CurrentIndex() {
            @Override
            public int get() {
                return selected;
            }
        }, pick);
    }

    public static void attach(final View anchor, final Items items,
                              final CurrentIndex current, final OnPick pick) {
        if (anchor == null || items == null || current == null) {
            return;
        }
        // Marca el campo para reconocerlo si el toque de fuera cae sobre otro
        // selector: ahí sí queremos que el toque siga y abra el suyo.
        anchor.setTag(R.id.inline_menu_anchor, Boolean.TRUE);
        anchor.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                String[] options = items.get();
                if (options == null || options.length == 0) {
                    Context context = anchor.getContext();
                    if (context != null) {
                        Ui.toast(context, R.string.ui_no_options);
                    }
                    return;
                }
                open(anchor, options, current.get(), pick);
            }
        });
    }

    /**
     * Abre la lista superpuesta bajo {@code anchor} <b>dentro de la ventana de
     * la app</b>. Así el toque de fuera cierra la lista y además sigue su
     * camino hasta el control de debajo: cambiar de un filtro a otro se hace
     * con un solo toque.
     */
    private static void open(final View anchor, String[] items, int selected,
                             final OnPick pick) {
        final Activity activity = findActivity(anchor.getContext());
        if (activity == null) {
            return;
        }
        dismiss();

        // La capa va en la MISMA ventana que el campo: si el selector vive en un
        // diálogo, su raíz es la del diálogo (si no, quedaría detrás de él).
        final ViewGroup root = rootFor(anchor);
        if (root == null) {
            return;
        }

        final LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(activity, 6);
        column.setPadding(pad, pad, pad, pad);
        column.setBackgroundResource(R.drawable.bg_input);
        column.setElevation(dp(activity, 8));

        android.util.TypedValue touch = new android.util.TypedValue();
        activity.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, touch, true);

        for (int i = 0; i < items.length; i++) {
            final int index = i;
            TextView row = new TextView(activity);
            row.setText(items[i]);
            row.setTextSize(15f);
            row.setPadding(dp(activity, 12), dp(activity, 11), dp(activity, 12), dp(activity, 11));
            boolean active = i == selected;
            row.setTextColor(activity.getResources().getColor(
                    active ? R.color.purple : R.color.text_primary, null));
            row.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            if (touch.resourceId != 0) {
                row.setBackgroundResource(touch.resourceId);
            }
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    dismiss();
                    if (pick != null) {
                        pick.pick(index);
                    }
                }
            });
            column.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        final FrameLayout overlay = new FrameLayout(activity);
        overlay.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        // El velo NO consume: devuelve false, así el toque llega al control que
        // hay debajo y este puede abrir su propio desplegable.
        final ViewGroup rootRef = root;
        overlay.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, MotionEvent event) {
                if (event == null || event.getActionMasked() != MotionEvent.ACTION_DOWN) {
                    return false;
                }
                // ¿El toque cae sobre OTRO campo con desplegable? Entonces se
                // deja pasar para que abra el suyo; si no, solo cierra.
                int[] origin = new int[2];
                rootRef.getLocationOnScreen(origin);
                float localX = event.getRawX() - origin[0];
                float localY = event.getRawY() - origin[1];
                View hit = anchorAt(rootRef, localX, localY);
                View anchorView = openAnchor == null ? null : openAnchor.get();
                boolean same = hit != null && hit == anchorView;
                boolean other = hit != null && hit != anchorView;
                dismiss();
                // Mismo campo: se cierra y NO se reabre (interruptor).
                // Otro campo: el toque sigue y abre el suyo.
                return !other;
            }
        });

        // Se mide y se coloca ANTES de añadirlo a la ventana: si se añade sin
        // posición y se corrige después, se ve un fotograma en la esquina (el
        // "parpadeo" que parecía una carga).
        int width = anchor.getWidth();
        column.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int height = column.getMeasuredHeight();

        int[] anchorPos = new int[2];
        anchor.getLocationInWindow(anchorPos);
        int[] rootPos = new int[2];
        root.getLocationInWindow(rootPos);
        int x = anchorPos[0] - rootPos[0];
        int y = anchorPos[1] - rootPos[1];
        int gap = dp(activity, 4);
        int anchorHeight = anchor.getHeight();

        // Detalle 5: en un diálogo con el campo abajo, la lista de 8 filas no
        // cabe ni encima ni debajo. Antes se abría hacia arriba y, al no caber,
        // se quedaba pegada al borde superior tapando el título y cortada por
        // abajo. Ahora se elige el lado con más hueco y, si aun así no cabe, la
        // lista se desplaza dentro de ese hueco.
        int rootHeight = root.getHeight();
        int spaceAbove = rootHeight > 0 ? Math.max(0, y - gap * 2) : height;
        int spaceBelow = rootHeight > 0
                ? Math.max(0, rootHeight - y - anchorHeight - gap * 2) : height;
        boolean dropUp = rootHeight > 0 && height > spaceBelow && spaceAbove >= spaceBelow;
        int visibleHeight = height;
        if (rootHeight > 0) {
            int available = Math.max(spaceAbove, spaceBelow);
            visibleHeight = Math.min(height, available);
            if (visibleHeight < dp(activity, 48)) {
                // Queda muy poco hueco: se usa el máximo disponible aunque sea
                // pequeño, para no tapar el campo entero.
                visibleHeight = Math.min(height, Math.max(dp(activity, 48), available));
            }
        }

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(width, visibleHeight);
        lp.leftMargin = x;
        int top = dropUp ? y - visibleHeight - gap : y + anchorHeight + gap;
        if (top < gap) {
            top = gap;
        }
        if (rootHeight > 0 && top + visibleHeight > rootHeight - gap) {
            top = Math.max(gap, rootHeight - gap - visibleHeight);
        }
        lp.topMargin = top;

        // La lista puede ser más alta que el hueco: se desplaza, en vez de
        // salirse del diálogo. Con hueco de sobra no hay cambio de aspecto.
        ScrollView scroller = new ScrollView(activity);
        scroller.setFillViewport(false);
        scroller.setVerticalScrollBarEnabled(false);
        scroller.addView(column, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));
        overlay.addView(scroller, lp);

        // Ninguna capa anterior puede sobrevivir a esta.
        clearOverlays(root);
        overlay.setTag(R.id.inline_menu_tag, Boolean.TRUE);
        root.addView(overlay);
        open = new WeakReference<View>(overlay);
        openAnchor = new WeakReference<View>(anchor);
    }

    /**
     * Raíz donde se cuelga la capa: la MISMA ventana que el campo (en un
     * diálogo, la del diálogo). TreePicker y Dropdown tienen que usar esta
     * misma raíz, o la limpieza de capas viejas no las encuentra y se quedan
     * pegadas en pantalla.
     */
    static ViewGroup rootFor(View anchor) {
        if (anchor == null) {
            return null;
        }
        View top = anchor.getRootView();
        if (top instanceof ViewGroup) {
            return (ViewGroup) top;
        }
        return null;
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

    /** ¿Hay un campo con desplegable en esa posición? (coordenadas locales) */
    static View anchorAt(ViewGroup group, float x, float y) {
        for (int i = group.getChildCount() - 1; i >= 0; i--) {
            View child = group.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE) {
                continue;
            }
            if (child.getTag(R.id.inline_menu_tag) != null) {
                continue;
            }
            float cx = child.getX();
            float cy = child.getY();
            if (x < cx || x > cx + child.getWidth() || y < cy || y > cy + child.getHeight()) {
                continue;
            }
            if (child.getTag(R.id.inline_menu_anchor) != null) {
                return child;
            }
            if (child instanceof ViewGroup) {
                // Hay que descontar el desplazamiento del contenedor: si la
                // página está bajada (ScrollView), las coordenadas de sus hijos
                // van en el contenido, no en la pantalla. Sin esto el toque no
                // encontraba el campo y el primer toque solo cerraba la lista,
                // así que cambiar de un filtro a otro costaba dos o tres toques.
                View found = anchorAt((ViewGroup) child,
                        x - cx + child.getScrollX(),
                        y - cy + child.getScrollY());
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * Quita del contenedor cualquier capa de desplegable que haya quedado
     * abierta (de esta instancia o de una anterior). Sin esto, abrir dos veces
     * apilaba dos listas y la vieja se quedaba pegada en la pantalla.
     */
    static void clearOverlays(ViewGroup root) {
        if (root == null) {
            return;
        }
        for (int i = root.getChildCount() - 1; i >= 0; i--) {
            View child = root.getChildAt(i);
            if (child.getTag(R.id.inline_menu_tag) != null) {
                root.removeView(child);
            }
        }
    }

    /** Registra el campo dueño de la capa (lo usa también TreePicker). */
    static void markAnchor(View anchor) {
        openAnchor = anchor == null ? null : new WeakReference<View>(anchor);
    }

    /** Cierra la lista abierta, si hay alguna. */
    public static void dismiss() {
        View current = open == null ? null : open.get();
        open = null;
        openAnchor = null;
        if (current == null) {
            return;
        }
        android.view.ViewParent parent = current.getParent();
        if (parent instanceof ViewGroup) {
            ((ViewGroup) parent).removeView(current);
        }
    }

    private static int dp(Context context, int value) {
        return (int) (context.getResources().getDisplayMetrics().density * value);
    }
}

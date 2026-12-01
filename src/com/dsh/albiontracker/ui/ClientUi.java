package com.dsh.albiontracker.ui;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.materialswitch.MaterialSwitch;
import android.widget.TextView;

import com.dsh.albiontracker.R;

/** Piezas visuales de las pantallas de datos (mismo estilo que el diseño AFM). */
public final class ClientUi {

    private ClientUi() {
    }

    public static int dp(Activity activity, int value) {
        return (int) (activity.getResources().getDisplayMetrics().density * value);
    }

    /** Tarjeta gris redondeada; devuelve su interior vertical. */
    static LinearLayout card(Activity activity, LinearLayout parent) {
        // Relleno y hueco salen de dimens.xml: en pantallas estrechas o bajas
        // son más pequeños y el contenido cabe sin desplazar.
        float density = activity.getResources().getDisplayMetrics().density;
        int padDp = Math.round(activity.getResources().getDimension(R.dimen.card_pad) / density);
        int gapDp = Math.round(activity.getResources().getDimension(R.dimen.card_gap) / density);
        return card(activity, parent, padDp, gapDp);
    }

    /**
     * Tarjeta gris con el relleno y la separación a medida.
     *
     * <p>Existe por la pestaña Actividad: con el aire de siempre no cabía en
     * una pantalla y había que desplazar. Las demás pantallas siguen usando
     * {@link #card(Activity, LinearLayout)} y no cambian.</p>
     *
     * @param padDp relleno interior
     * @param gapDp separación con la tarjeta siguiente
     */
    static LinearLayout card(Activity activity, LinearLayout parent, int padDp, int gapDp) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card);
        int pad = dp(activity, padDp);
        card.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(activity, gapDp);
        card.setLayoutParams(lp);
        parent.addView(card);
        return card;
    }

    /**
     * Raíz de una página con panel: deja el hueco exterior del panel (12dp a
     * los lados y 8dp arriba y abajo) sobre el fondo negro de la app.
     *
     * <p>Se usa padding y no márgenes a propósito: las páginas viven dentro de
     * {@code SwipePager}, que mide a cada hija EXACTAMENTE con el tamaño del
     * paginador e ignora los {@code layout_margin} de la raíz del fragmento.</p>
     */
    static LinearLayout pageRoot(Activity activity) {
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        int side = Math.round(activity.getResources().getDimension(R.dimen.panel_margin));
        int gap = Math.round(activity.getResources().getDimension(R.dimen.panel_gap));
        root.setPadding(side, gap, side, gap);
        return root;
    }

    /**
     * Panel único de la página: superficie redondeada sobre la que va TODO el
     * contenido (incluido su scroll), con el mismo aspecto que la tarjeta de
     * Mercado. Se añade a {@code root} ocupando el hueco que este deja.
     */
    static LinearLayout panel(Activity activity, LinearLayout root) {
        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundResource(R.drawable.bg_panel);
        // Recorta el contenido a las esquinas redondeadas al desplazarse.
        panel.setClipToOutline(true);
        root.addView(panel, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT));
        return panel;
    }

    static TextView section(Activity activity, LinearLayout parent, String text) {
        return section(activity, parent, text, 8, 8);
    }

    /** Sección con los márgenes verticales a medida (ver {@link #card(Activity, LinearLayout, int, int)}). */
    static TextView section(Activity activity, LinearLayout parent, String text,
                            int topDp, int bottomDp) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextSize(12f);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setTextColor(activity.getResources().getColor(R.color.m3_on_surface_variant, null));
        view.setLetterSpacing(0.12f);
        view.setAllCaps(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(activity, topDp);
        lp.bottomMargin = dp(activity, bottomDp);
        view.setLayoutParams(lp);
        parent.addView(view);
        return view;
    }

    /*
     * Fila dentro de la tarjeta de un bloque: contenedor vertical con un poco
     * de aire arriba y abajo.
     *
     * <p>La tarjeta es del bloque, no de la fila: así una lista de veinte
     * precios se lee como una sola pieza y no como veinte cajas sueltas.</p>
     */
    /**
     * Bloque SIN fondo, para cuando la tarjeta la pone el contenedor.
     *
     * <p>Sirve para apilar secciones dentro de una sola tarjeta con scroll
     * interno (Captura, Trades): el fondo y las esquinas los pinta el padre.</p>
     */
    static LinearLayout plain(Activity activity, LinearLayout parent) {
        LinearLayout block = new LinearLayout(activity);
        block.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(activity, 10);
        parent.addView(block, lp);
        return block;
    }

    /**
     * Pone una «✕» DENTRO del buscador (a la derecha) para borrar su texto.
     *
     * <p>Se dibuja como icono del propio campo y solo aparece cuando hay algo
     * escrito; al tocarla se vacía el texto y el filtro se refresca solo porque
     * el borrado pasa por el mismo watcher que la escritura.</p>
     */
    public static void clearButton(final Activity activity, final EditText field) {
        if (activity == null || field == null) {
            return;
        }
        final float density = activity.getResources().getDisplayMetrics().density;
        final Drawable clear = activity.getResources().getDrawable(R.drawable.ic_clear, null);
        int size = (int) (18 * density);
        clear.setBounds(0, 0, size, size);
        final Runnable update = new Runnable() {
            @Override
            public void run() {
                boolean empty = field.getText() == null || field.getText().length() == 0;
                field.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null,
                        empty ? null : clear, null);
            }
        };
        field.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                // nada
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                update.run();
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                // nada
            }
        });
        field.setOnTouchListener(new android.view.View.OnTouchListener() {
            @Override
            public boolean onTouch(android.view.View view, android.view.MotionEvent event) {
                if (event.getAction() == android.view.MotionEvent.ACTION_UP
                        && field.getCompoundDrawablesRelative()[2] != null
                        && event.getX() >= field.getWidth() - field.getTotalPaddingRight()) {
                    field.setText("");
                    return true;
                }
                return false;
            }
        });
        update.run();
    }

    static LinearLayout row(Activity activity, LinearLayout parent) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(activity, 6);
        row.setPadding(0, pad, 0, pad);
        parent.addView(row);
        return row;
    }

    static TextView title(Activity activity, LinearLayout parent, String text, float size) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextSize(size);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setTextColor(activity.getResources().getColor(R.color.m3_on_surface, null));
        parent.addView(view);
        return view;
    }

    static TextView body(Activity activity, LinearLayout parent, String text) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextSize(13f);
        view.setTextColor(activity.getResources().getColor(R.color.m3_on_surface_variant, null));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(activity, 4);
        view.setLayoutParams(lp);
        parent.addView(view);
        return view;
    }

    /** Escucha simple de un interruptor. */
    interface Toggle {
        void onChange(boolean on);
    }

    /** Fila con título, descripción y un interruptor. */
    static void switchRow(Activity activity, LinearLayout parent, String name,
                          String detail, boolean checked) {
        switchRow(activity, parent, name, detail, checked, null);
    }

    /**
     * Estado vacío de una lista: icono, título y explicación, centrados.
     *
     * <p>Unifica el patrón que ya usaban Órdenes y Almacén; Trades solo tenía
     * texto y quedaba distinto.</p>
     */
    static void empty(Activity activity, LinearLayout parent, int iconRes,
                      String title, String hint) {
        if (activity == null || parent == null) {
            return;
        }
        android.widget.ImageView icon = new android.widget.ImageView(activity);
        icon.setImageResource(iconRes);
        icon.setColorFilter(activity.getResources().getColor(R.color.m3_on_surface_variant, null));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        ilp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
        ilp.topMargin = dp(activity, 20);
        parent.addView(icon, ilp);

        TextView titleView = new TextView(activity);
        titleView.setText(title);
        titleView.setTextSize(15f);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setTextColor(activity.getResources().getColor(R.color.m3_on_surface, null));
        titleView.setGravity(android.view.Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(activity, 10);
        parent.addView(titleView, tlp);

        if (hint != null && hint.length() > 0) {
            TextView hintView = new TextView(activity);
            hintView.setText(hint);
            hintView.setTextSize(13f);
            hintView.setTextColor(activity.getResources().getColor(R.color.m3_on_surface_variant, null));
            hintView.setGravity(android.view.Gravity.CENTER);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            hlp.topMargin = dp(activity, 6);
            int side = dp(activity, 20);
            hlp.leftMargin = side;
            hlp.rightMargin = side;
            parent.addView(hintView, hlp);
        }
    }

    /*
     * Selector que despliega la lista DENTRO de la misma tarjeta, en vez de
     * abrir una ventana encima. Al pulsar, la lista aparece justo debajo y el
     * contenido de abajo baja; al elegir, se cierra.
     *
     * @param card    contenedor vertical donde se inserta la lista
     * @param anchor  vista que se pulsa (la fila con el valor y la flecha)
     */
    /* Índice del hijo de {@code parent} que contiene {@code view} (o el suyo). */
    /** Fila con interruptor funcional (o inerte si {@code toggle} es null). */
    static void switchRow(Activity activity, LinearLayout parent, String name,
                          String detail, boolean checked, final Toggle toggle) {
        int pad = dp(activity, 8);
        LinearLayout outer = new LinearLayout(activity);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(0, pad, 0, pad);

        // El interruptor va en la línea del TÍTULO, no centrado en toda la
        // fila: con una descripción de dos líneas quedaba a la altura del
        // texto de detalle y parecía pertenecer a otra opción.
        LinearLayout head = new LinearLayout(activity);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);

        TextView titleView = title(activity, head, name, 15f);
        // title() añade la vista al padre con parámetros por defecto; aquí se
        // le da el peso para que empuje el interruptor al extremo derecho.
        titleView.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        MaterialSwitch control = new MaterialSwitch(activity);
        control.setShowText(false);
        // TalkBack tiene que decir de qué es el interruptor: antes era un
        // control sin nombre ("interruptor, activado").
        control.setContentDescription(name);
        control.setChecked(checked);
        if (toggle == null) {
            control.setClickable(false);
            control.setEnabled(false);
        } else {
            control.setOnCheckedChangeListener(
                    new android.widget.CompoundButton.OnCheckedChangeListener() {
                        @Override
                        public void onCheckedChanged(android.widget.CompoundButton button,
                                                     boolean isChecked) {
                            toggle.onChange(isChecked);
                        }
                    });
        }
        LinearLayout.LayoutParams controlParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        // Si el título es largo y queda pegado, se separa.
        controlParams.leftMargin = dp(activity, 8);
        head.addView(control, controlParams);

        outer.addView(head);
        if (detail != null && detail.length() > 0) {
            // La descripción ocupa todo el ancho: en inglés es más larga.
            body(activity, outer, detail);
        }
        parent.addView(outer);
    }

    /** Botón grande naranja. */
    static TextView primary(Activity activity, LinearLayout parent, String text) {
        MaterialButton button = new MaterialButton(activity);
        button.setText(text);
        button.setTextSize(14f);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setGravity(android.view.Gravity.CENTER);
        button.setAllCaps(false);
        button.setTextColor(activity.getResources().getColor(R.color.m3_on_primary, null));
        button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                activity.getResources().getColor(R.color.m3_primary, null)));
        button.setCornerRadius(dp(activity, 24));
        int pad = dp(activity, 12);
        button.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(activity, 8);
        button.setLayoutParams(lp);
        parent.addView(button);
        return button;
    }

    /** Dos cajas translúcidas tipo PUBLIC / PRIVATE. */
    static LinearLayout statRow(Activity activity, LinearLayout parent) {
        return statRow(activity, parent, 8);
    }

    /** Fila de dos cajas con la separación vertical a medida (Actividad, ver {@link #card}). */
    static LinearLayout statRow(Activity activity, LinearLayout parent, int gapDp) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(activity, gapDp);
        lp.bottomMargin = dp(activity, gapDp);
        row.setLayoutParams(lp);
        parent.addView(row);
        return row;
    }

    static LinearLayout statBox(Activity activity, LinearLayout row, String title,
                                String value, String caption, String colorName) {
        return statBox(activity, row, title, value, caption, colorName, false);
    }

    /**
     * Caja de estadística.
     *
     * @param dense reduce relleno, cifra y leyenda: es lo que necesita una
     *              pantalla que tiene que caber entera sin desplazar
     *              (Actividad). Las demás siguen con el aire de siempre.
     */
    static LinearLayout statBox(Activity activity, LinearLayout row, String title,
                                String value, String caption, String colorName,
                                boolean dense) {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.bg_stat);
        int pad = dp(activity, dense ? 8 : 12);
        box.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = dp(activity, 8);
        box.setLayoutParams(lp);
        row.addView(box);
        section(activity, box, title, dense ? 2 : 6, dense ? 2 : 6);
        TextView valueView = new TextView(activity);
        valueView.setText(value);
        valueView.setTextSize(dense ? 20f : 24f);
        valueView.setTypeface(Typeface.DEFAULT_BOLD);
        valueView.setTextColor(activity.getResources().getColor(
                "green".equals(colorName) ? R.color.green
                        : "danger".equals(colorName) ? R.color.danger
                        : "gold".equals(colorName) ? R.color.gold
                        : R.color.purple, null));
        box.addView(valueView);
        TextView captionView = body(activity, box, caption);
        if (dense) {
            // La leyenda («objetos», «Una por mapa», el «—» del por hora) baja
            // un punto y se pega a su cifra: es la línea que sobraba.
            captionView.setTextSize(11f);
            LinearLayout.LayoutParams clp =
                    (LinearLayout.LayoutParams) captionView.getLayoutParams();
            clp.topMargin = dp(activity, 2);
            captionView.setLayoutParams(clp);
        }
        return box;
    }
}

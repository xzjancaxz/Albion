package com.dsh.albiontracker.ui;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.data.Item;
import com.dsh.albiontracker.data.ItemFacts;

import java.util.ArrayList;
import java.util.List;

/**
 * Ficha técnica del objeto en el diálogo del catálogo, con el aspecto del juego:
 * icono grande con el anillo de la calidad, el tier en un círculo romano, los
 * cuatro diamantes del encantamiento, los datos en tarjetas y las habilidades
 * repartidas en sus filas (Q, W, E, activas y pasivas).
 *
 * <p>Vive aparte porque el diálogo lo usan las dos pantallas de catálogo y no
 * conviene tener dos copias que se separen.</p>
 */
public final class ItemCardFacts {

    /** Colores de calidad de Albion: normal, buena, notable, sobresaliente, obra maestra. */
    private static final int[] QUALITY_COLOR = {
            0xFF9AA7B4, 0xFF4CAF50, 0xFF3F8ECB, 0xFFA855F7, 0xFFF0B429
    };

    /**
     * Colores de encantamiento de Albion: apagado, .1 verde, .2 azul, .3 dorado.
     * El .4 existe en el catálogo (no en todos los objetos) y va en blanco.
     */
    private static final int[] ENCHANT_COLOR = {
            0xFF2B333D, 0xFF4CAF50, 0xFF4AA3FF, 0xFFF0B429, 0xFFE8F1F8
    };

    /**
     * Filas de la ficha, en el orden en que se pintan. La fila de cada hechizo
     * la trae el asset ya resuelta ({@link ItemFacts#ROW_Q}…): Q/W/E solo
     * existen en las armas, ACTIVA y PASIVA en armaduras, capas, bolsas y
     * consumibles.
     */
    private static final int[] ROW_ORDER = {
            ItemFacts.ROW_Q, ItemFacts.ROW_W, ItemFacts.ROW_E,
            ItemFacts.ROW_ACTIVE, ItemFacts.ROW_PASSIVE};
    private static final String[] ROW_LABEL = {"Q", "W", "E"};

    /**
     * Texto de la etiqueta de una fila: Q/W/E son fijas del juego; activas y
     * pasivas se traducen con los recursos de la app.
     */
    private static String rowLabel(Context context, int index) {
        if (ROW_ORDER[index] == ItemFacts.ROW_ACTIVE) {
            return context.getString(R.string.item_row_active);
        }
        if (ROW_ORDER[index] == ItemFacts.ROW_PASSIVE) {
            return context.getString(R.string.item_row_passive);
        }
        return ROW_LABEL[index];
    }

    private static final String[] ROMAN =
            {"0", "I", "II", "III", "IV", "V", "VI", "VII", "VIII"};

    /** Un hechizo ya resuelto para pintar. */
    private static final class Slot {
        String id;
        String name;
        String numbers;
        String description;
        int row;
        View view;
    }

    private ItemCardFacts() {
    }

    /** Rellena la ficha si el objeto está en la tabla empaquetada. */
    public static void fill(Context context, Item item, View content, int quality) {
        ItemFacts.Item facts;
        try {
            // M-08: no se parsea el asset en el hilo de interfaz. Si el
            // precargado de arranque (un hilo de datos) aún no ha terminado,
            // la ficha se pinta sin datos y el diálogo conserva su contenido
            // de siempre; congelar la pantalla ~1,2 s para leer ~2 MB era el
            // fallo.
            facts = ItemFacts.isLoaded() ? ItemFacts.item(context, item.id()) : null;
        } catch (RuntimeException noFacts) {
            facts = null;
        }
        if (facts == null || content == null) {
            return;
        }
        View hostView = content.findViewById(R.id.cat_card_facts);
        if (!(hostView instanceof LinearLayout)) {
            return;
        }
        LinearLayout host = (LinearLayout) hostView;
        int qualityIndex = Math.max(1, Math.min(5, quality));
        int qualityColor = QUALITY_COLOR[qualityIndex - 1];
        int enchant = item.enchant();
        int enchantColor = ENCHANT_COLOR[Math.max(0, Math.min(4, enchant))];

        host.removeAllViews();
        host.setVisibility(View.VISIBLE);
        // El título y el icono de siempre quedan tapados por esta ficha.
        hide(content, R.id.cat_dialog_title);
        hide(content, R.id.cat_dialog_image);
        hide(content, R.id.cat_dialog_meta);
        hide(content, R.id.cat_dialog_stats);

        // Los datos ampliados salen de otro asset: se pide solo si ya está
        // cargado, por el mismo motivo (M-08).
        com.dsh.albiontracker.data.ItemExtras.Extra extras =
                com.dsh.albiontracker.data.ItemExtras.isLoaded()
                        ? com.dsh.albiontracker.data.ItemExtras.get(context, item.id())
                        : null;
        host.addView(header(context, item, facts, qualityIndex, qualityColor, enchant,
                enchantColor));
        if (extras != null) {
            String description = "en".equals(
                    context.getResources().getConfiguration().getLocales().get(0).getLanguage())
                    ? extras.descEn : extras.descEs;
            if (description == null || description.length() == 0) {
                description = extras.descEs;
            }
            if (description != null && description.length() > 0) {
                host.addView(description(context,
                        com.dsh.albiontracker.data.ItemFacts.clean(description)));
            }
        }
        host.addView(statsGrid(context, facts, enchant, extras));
        if (extras != null && !extras.attrs.isEmpty()) {
            host.addView(attributes(context, extras));
        }
        if (extras != null && (extras.value > 0 || extras.travel.length() > 0)) {
            host.addView(valueLine(context, extras));
        }
        host.addView(spellsSection(context, facts));
        if (extras != null) {
            View recipes = recipes(context, extras, enchant);
            if (recipes != null) {
                host.addView(recipes);
            }
            java.util.List<com.dsh.albiontracker.data.ItemExtras.Material> users =
                    com.dsh.albiontracker.data.ItemExtras.usedFor(context, extras.id);
            if (!users.isEmpty()) {
                host.addView(materialGrid(context, users,
                        context.getString(R.string.item_used_for_title)));
            }
        }
        if (facts.durability > 0L) {
            host.addView(durabilityBar(context, facts));
        }

        // El contenedor vive dentro de un ScrollView con altura fija: hay que
        // abrirlo o las filas de habilidades quedarían fuera de la pantalla.
        // Sin scroll interno: la tarjeta ocupa lo que necesite y el diálogo
        // crece con ella. Si el objeto trae muchas filas, el propio diálogo se
        // desplaza en la ventana.
        View scrollView = content.findViewById(R.id.cat_dialog_scroll);
        if (scrollView instanceof ScrollView) {
            ScrollView scroll = (ScrollView) scrollView;
            scroll.getLayoutParams().height = LinearLayout.LayoutParams.WRAP_CONTENT;
            scroll.setVisibility(View.VISIBLE);
        }
    }

    private static void hide(View content, int id) {
        View view = content.findViewById(id);
        if (view != null) {
            view.setVisibility(View.GONE);
        }
    }

    // ------------------------------------------------------------------ cabecera
    private static View header(Context context, Item item, ItemFacts.Item facts,
                               int qualityIndex, int qualityColor, int enchant,
                               int enchantColor) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(context, 8), dp(context, 44), dp(context, 4));

        // Icono con anillo del color de la calidad y los diamantes debajo.
        android.widget.FrameLayout socketBox = new android.widget.FrameLayout(context);
        LinearLayout.LayoutParams boxParams =
                new LinearLayout.LayoutParams(dp(context, 116), dp(context, 116));
        socketBox.setLayoutParams(boxParams);

        ImageView image = new ImageView(context);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setContentDescription(item.id());
        Icons.load(image, item.id(), 128, QualityOf.clamp(qualityIndex));
        android.widget.FrameLayout.LayoutParams imageParams = new android.widget.FrameLayout.LayoutParams(
                dp(context, 116), dp(context, 116));
        imageParams.gravity = Gravity.CENTER;
        socketBox.addView(image, imageParams);

        row.addView(socketBox);

        // Nombre y etiquetas.
        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textsParams = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        textsParams.leftMargin = dp(context, 14);
        row.addView(texts, textsParams);

        TextView name = new TextView(context);
        name.setText(labelOf(context, item));
        name.setTextSize(18f);
        name.setTextColor(0xFFF2F5F8);
        name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        texts.addView(name);

        com.google.android.material.chip.ChipGroup chips =
                new com.google.android.material.chip.ChipGroup(context);
        chips.setSingleLine(false);
        chips.setChipSpacingHorizontal(dp(context, 6));
        chips.setChipSpacingVertical(dp(context, 4));
        chips.setPadding(0, dp(context, 8), 0, 0);
        chips.addView(chip(context, qualityName(context, qualityIndex), qualityColor, true));
        String slot = slotName(context, facts.slot);
        if (slot.length() > 0) {
            chips.addView(chip(context, slot, 0x33FFFFFF, false));
        }
        if (facts.twoHanded) {
            chips.addView(chip(context, context.getString(R.string.item_two_handed),
                    0x33FFFFFF, false));
        }
        texts.addView(chips);

        TextView line = new TextView(context);
        line.setText(item.localizedLineName());
        line.setTextSize(12f);
        line.setTextColor(0xFF98A4B3);
        line.setPadding(0, dp(context, 6), 0, 0);
        texts.addView(line);
        return row;
    }

    private static com.google.android.material.chip.Chip chip(
            Context context, String text, int color, boolean strong) {
        com.google.android.material.chip.Chip chip =
                new com.google.android.material.chip.Chip(context);
        chip.setText(text);
        chip.setTextSize(11f);
        chip.setCheckable(false);
        chip.setClickable(false);
        chip.setEnsureMinTouchTargetSize(false);
        chip.setTextColor(strong ? 0xFFF2DFA9 : 0xFFCFD8E3);
        chip.setChipBackgroundColor(android.content.res.ColorStateList.valueOf(color));
        chip.setChipStrokeWidth(0f);
        return chip;
    }

    // ------------------------------------------------------------------ datos
    /** Descripción del objeto, tal cual la da el juego. */
    private static View description(Context context, String text) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextSize(13f);
        view.setTextColor(0xFFC6D0DA);
        view.setPadding(0, dp(context, 6), 0, dp(context, 8));
        return view;
    }

    /** Atributos con su nombre legible y el signo delante. */
    private static View attributes(Context context, com.dsh.albiontracker.data.ItemExtras.Extra extras) {
        LinearLayout section = new LinearLayout(context);
        section.setOrientation(LinearLayout.VERTICAL);
        section.setPadding(0, dp(context, 10), 0, dp(context, 2));

        TextView head = new TextView(context);
        head.setText(context.getString(R.string.item_attributes_title));
        head.setTextSize(11f);
        head.setLetterSpacing(0.08f);
        head.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        head.setTextColor(0xFF93A1B1);
        section.addView(head);

        for (java.util.Map.Entry<String, String> entry : extras.attrs.entrySet()) {
            Integer labelId = ATTR_LABEL.get(entry.getKey());
            if (labelId == null) {
                continue;
            }
            float raw = floatOf(entry.getValue());
            if (raw == 0f) {
                continue;
            }
            LinearLayout line = new LinearLayout(context);
            line.setOrientation(LinearLayout.HORIZONTAL);
            line.setPadding(0, dp(context, 3), 0, 0);
            TextView name = new TextView(context);
            name.setText(context.getString(labelId.intValue()));
            name.setTextSize(13f);
            name.setTextColor(0xFF98A4B3);
            line.addView(name, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            TextView value = new TextView(context);
            value.setText(percentOf(raw));
            value.setTextSize(13f);
            value.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            value.setTextColor(0xFFF2F5F8);
            line.addView(value);
            section.addView(line);
        }
        return section;
    }

    /** «Valor de objeto 736 · Coste de viaje 2». */
    private static View valueLine(Context context, com.dsh.albiontracker.data.ItemExtras.Extra extras) {
        StringBuilder text = new StringBuilder();
        if (extras.value > 0f) {
            text.append(context.getString(R.string.item_value, valueOf(extras.value)));
        }
        // El coste de viaje solo se enseña cuando de verdad encarece el viaje
        // (los materiales): en un arma vale 1 y no aporta nada.
        float travel = floatOf(extras.travel);
        if (travel > 1f) {
            if (text.length() > 0) {
                text.append("  ·  ");
            }
            text.append(context.getString(R.string.item_travel, "×" + valueOf(travel)));
        }
        TextView view = new TextView(context);
        view.setText(text.toString());
        view.setTextSize(12f);
        view.setTextColor(0xFF98A4B3);
        view.setPadding(0, dp(context, 8), 0, 0);
        return view;
    }

    /** Recetas: icono y cantidad de cada material. */
    private static View recipes(Context context, com.dsh.albiontracker.data.ItemExtras.Extra extras,
                                int enchant) {
        java.util.List<com.dsh.albiontracker.data.ItemExtras.Material> list =
                extras.recipeByLevel.get(Integer.valueOf(enchant));
        if (list == null || list.isEmpty()) {
            list = extras.recipeBase;
        }
        if (list == null || list.isEmpty()) {
            return null;
        }
        return materialGrid(context, list, context.getString(R.string.item_recipes_title));
    }

    /** Rejilla de iconos con su cantidad, con un título encima. */
    private static View materialGrid(Context context,
                                     java.util.List<com.dsh.albiontracker.data.ItemExtras.Material> list,
                                     String title) {
        LinearLayout section = new LinearLayout(context);
        section.setOrientation(LinearLayout.VERTICAL);
        section.setPadding(0, dp(context, 12), 0, dp(context, 2));

        TextView head = new TextView(context);
        head.setText(title);
        head.setTextSize(11f);
        head.setLetterSpacing(0.08f);
        head.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        head.setTextColor(0xFF93A1B1);
        section.addView(head);

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(context, 8), 0, 0);
        for (int i = 0; i < list.size() && i < 6; i++) {
            com.dsh.albiontracker.data.ItemExtras.Material material = list.get(i);
            LinearLayout cell = new LinearLayout(context);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            LinearLayout.LayoutParams cellParams = new LinearLayout.LayoutParams(
                    dp(context, 52), LinearLayout.LayoutParams.WRAP_CONTENT);
            cellParams.rightMargin = dp(context, 10);
            cell.setLayoutParams(cellParams);

            ImageView icon = new ImageView(context);
            int size = dp(context, 40);
            icon.setLayoutParams(new LinearLayout.LayoutParams(size, size));
            icon.setBackgroundResource(R.drawable.bg_card_slot);
            icon.setPadding(dp(context, 3), dp(context, 3), dp(context, 3), dp(context, 3));
            Icons.load(icon, material.id, 64);
            cell.addView(icon);

            TextView count = new TextView(context);
            count.setText("×" + material.count);
            count.setTextSize(11f);
            count.setTextColor(0xFFCFD8E3);
            count.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.addView(count);
            row.addView(cell);
        }
        section.addView(row);
        return section;
    }

    /** Etiquetas de los atributos, por su clave corta. */
    private static final java.util.Map<String, Integer> ATTR_LABEL =
            new java.util.HashMap<String, Integer>();

    static {
        ATTR_LABEL.put("hp", Integer.valueOf(R.string.attr_hp));
        ATTR_LABEL.put("energy", Integer.valueOf(R.string.attr_energy));
        ATTR_LABEL.put("load", Integer.valueOf(R.string.attr_load));
        ATTR_LABEL.put("armor", Integer.valueOf(R.string.attr_armor));
        ATTR_LABEL.put("mres", Integer.valueOf(R.string.attr_mres));
        ATTR_LABEL.put("energycost", Integer.valueOf(R.string.attr_energycost));
        ATTR_LABEL.put("defplayers", Integer.valueOf(R.string.attr_defplayers));
        ATTR_LABEL.put("defmobs", Integer.valueOf(R.string.attr_defmobs));
        ATTR_LABEL.put("threat", Integer.valueOf(R.string.attr_threat));
        ATTR_LABEL.put("ccdur", Integer.valueOf(R.string.attr_ccdur));
        ATTR_LABEL.put("ccdurmobs", Integer.valueOf(R.string.attr_ccdurmobs));
        ATTR_LABEL.put("cooldown", Integer.valueOf(R.string.attr_cooldown));
        ATTR_LABEL.put("casttime", Integer.valueOf(R.string.attr_casttime));
        ATTR_LABEL.put("aspd", Integer.valueOf(R.string.attr_aspd));
        ATTR_LABEL.put("mspd", Integer.valueOf(R.string.attr_mspd));
        ATTR_LABEL.put("heal", Integer.valueOf(R.string.attr_heal));
        ATTR_LABEL.put("healmod", Integer.valueOf(R.string.attr_healmod));
        ATTR_LABEL.put("atkphys", Integer.valueOf(R.string.attr_atkphys));
        ATTR_LABEL.put("atkmag", Integer.valueOf(R.string.attr_atkmag));
        ATTR_LABEL.put("spelldmgphys", Integer.valueOf(R.string.attr_spelldmgphys));
        ATTR_LABEL.put("spelldmgmag", Integer.valueOf(R.string.attr_spelldmgmag));
        ATTR_LABEL.put("ccres", Integer.valueOf(R.string.attr_ccres));
    }

    /** Valor de objeto: entero si lo es, con un decimal si viene con fracción. */
    private static String valueOf(float value) {
        if (Math.abs(value - Math.round(value)) < 0.001f) {
            return Ui.number((long) value);
        }
        // El separador decimal lo pone el idioma de la app (antes se forzaba
        // la coma y en inglés salía "1,50").
        return Ui.decimal(value, 2, 2);
    }

    private static float floatOf(String text) {
        try {
            return Float.parseFloat(text.trim());
        } catch (RuntimeException notNumber) {
            return 0f;
        }
    }

    /** Enteros con signo; los menores que 1, en porcentaje. */
    private static String percentOf(float value) {
        String sign = value > 0 ? "+" : "";
        if (Math.abs(value) < 1f) {
            // Separador decimal del idioma activo, no la coma a mano.
            return sign + Ui.decimal(value * 100f, 1, 1) + " %";
        }
        return sign + String.valueOf((int) value);
    }

    private static View statsGrid(Context context, ItemFacts.Item facts, int enchant,
                                  com.dsh.albiontracker.data.ItemExtras.Extra extras) {
        LinearLayout grid = new LinearLayout(context);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setPadding(0, dp(context, 12), 0, dp(context, 4));

        List<String[]> cells = new ArrayList<String[]>();
        // Poder exacto del nivel si el volcado lo trae; si no, la regla de
        // +100 por encantamiento.
        int power = com.dsh.albiontracker.data.ItemExtras.powerAt(extras, enchant);
        if (power <= 0) {
            power = facts.itemPower + enchant * 100;
        }
        if (power > 0) {
            cells.add(new String[]{String.valueOf(power), context.getString(R.string.item_cell_power)});
        }
        if (facts.attackDamage > 0) {
            cells.add(new String[]{String.valueOf(facts.attackDamage),
                    context.getString(R.string.item_cell_damage)});
        }
        if (facts.attackSpeed.length() > 0) {
            cells.add(new String[]{facts.attackSpeed,
                    context.getString(R.string.item_cell_speed)});
        }
        if (facts.attackRange.length() > 0) {
            cells.add(new String[]{facts.attackRange + " m",
                    context.getString(R.string.item_cell_range)});
        }
        if (facts.abilityPower > 0) {
            cells.add(new String[]{String.valueOf(facts.abilityPower),
                    context.getString(R.string.item_cell_ability)});
        }
        if (facts.weight.length() > 0) {
            cells.add(new String[]{facts.weight + " kg",
                    context.getString(R.string.item_cell_weight)});
        }
        if (facts.nutrition > 0) {
            cells.add(new String[]{String.valueOf(facts.nutrition),
                    context.getString(R.string.item_cell_nutrition)});
        }
        if (facts.maxStack > 1) {
            cells.add(new String[]{String.valueOf(facts.maxStack),
                    context.getString(R.string.item_cell_stack)});
        }

        for (int i = 0; i < cells.size(); i += 3) {
            LinearLayout line = new LinearLayout(context);
            line.setOrientation(LinearLayout.HORIZONTAL);
            for (int j = i; j < i + 3 && j < cells.size(); j++) {
                line.addView(cell(context, cells.get(j)[0], cells.get(j)[1]), cellParams(context));
            }
            for (int j = cells.size(); j < i + 3; j++) {
                View gap = new View(context);
                gap.setLayoutParams(cellParams(context));
                line.addView(gap);
            }
            grid.addView(line);
        }
        return grid;
    }

    private static LinearLayout.LayoutParams cellParams(Context context) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        params.rightMargin = dp(context, 8);
        params.bottomMargin = dp(context, 8);
        return params;
    }

    private static View cell(Context context, String value, String label) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.bg_card_cell);
        box.setPadding(dp(context, 10), dp(context, 9), dp(context, 10), dp(context, 9));
        TextView number = new TextView(context);
        number.setText(value);
        number.setTextSize(16f);
        number.setTextColor(0xFFFFFFFF);
        number.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        box.addView(number);
        TextView caption = new TextView(context);
        caption.setText(label.toUpperCase(java.util.Locale.getDefault()));
        caption.setTextSize(10f);
        caption.setTextColor(0xFF98A4B3);
        box.addView(caption);
        return box;
    }

    /**
     * Barra de durabilidad del pie: verde llena y la cifra al lado.
     *
     * <p>Se pinta llena porque lo que sabemos es la durabilidad <b>máxima</b>
     * del objeto; el porcentaje real depende de tu inventario, y fingir un
     * valor sería peor que no enseñarlo.</p>
     */
    private static View durabilityBar(Context context, ItemFacts.Item facts) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(context, 14), 0, dp(context, 4));

        // Carril con el relleno dentro: así el verde respeta las esquinas.
        android.widget.FrameLayout track = new android.widget.FrameLayout(context);
        track.setBackgroundResource(R.drawable.bg_card_bar_track);
        View fill = new View(context);
        fill.setBackgroundResource(R.drawable.bg_card_bar_fill);
        track.addView(fill, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams trackParams = new LinearLayout.LayoutParams(0,
                dp(context, 10), 1f);
        trackParams.rightMargin = dp(context, 10);
        row.addView(track, trackParams);

        TextView value = new TextView(context);
        value.setText(Ui.number(facts.durability));
        value.setTextSize(12f);
        value.setTextColor(0xFFCFD8E3);
        row.addView(value);
        return row;
    }

    // ------------------------------------------------------------------ habilidades
    private static View spellsSection(Context context, ItemFacts.Item facts) {
        LinearLayout section = new LinearLayout(context);
        section.setOrientation(LinearLayout.VERTICAL);
        section.setPadding(0, dp(context, 10), 0, dp(context, 4));

        List<Slot> all = new ArrayList<Slot>();
        for (int i = 0; i < facts.spellIds.size(); i++) {
            int row = i < facts.spellRows.size() ? facts.spellRows.get(i).intValue() : 0;
            Slot slot = slotOf(context, facts.spellIds.get(i), row);
            if (slot != null) {
                all.add(slot);
            }
        }
        if (all.isEmpty()) {
            return section;
        }

        TextView head = new TextView(context);
        head.setText(context.getString(R.string.item_abilities_title));
        head.setTextSize(11f);
        head.setLetterSpacing(0.08f);
        head.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        head.setTextColor(0xFF93A1B1);
        section.addView(head);

        // Detalle: se rellena al tocar un icono (y al abrir, con el primero).
        final TextView detail = new TextView(context);
        detail.setTextSize(13f);
        detail.setTextColor(0xFFC6D0DA);
        detail.setBackgroundResource(R.drawable.bg_card_cell);
        detail.setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10));
        LinearLayout.LayoutParams detailParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        detailParams.topMargin = dp(context, 10);
        detail.setLayoutParams(detailParams);

        final Slot[] selected = new Slot[1];
        for (int r = 0; r < ROW_ORDER.length; r++) {
            final List<Slot> rowSlots = new ArrayList<Slot>();
            for (int i = 0; i < all.size(); i++) {
                if (all.get(i).row == ROW_ORDER[r]) {
                    rowSlots.add(all.get(i));
                }
            }
            if (rowSlots.isEmpty()) {
                continue;
            }
            LinearLayout line = new LinearLayout(context);
            line.setOrientation(LinearLayout.HORIZONTAL);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(0, dp(context, 8), 0, 0);

            TextView label = new TextView(context);
            label.setText(rowLabel(context, r));
            label.setTextSize(11f);
            label.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            label.setTextColor(0xFF93A1B1);
            LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                    dp(context, 46), LinearLayout.LayoutParams.WRAP_CONTENT);
            line.addView(label, labelParams);

            for (int i = 0; i < rowSlots.size(); i++) {
                final Slot slot = rowSlots.get(i);
                ImageView icon = new ImageView(context);
                int size = dp(context, 46);
                LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(size, size);
                iconParams.rightMargin = dp(context, 8);
                icon.setLayoutParams(iconParams);
                icon.setBackgroundResource(R.drawable.bg_card_slot);
                icon.setPadding(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 4));
                icon.setContentDescription(slot.name);
                MobIcons.loadSpell(icon, slot.id, 64);
                slot.view = icon;
                icon.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        selectSlot(selected, slot);
                        detail.setText(detailOf(slot));
                        detail.setVisibility(View.VISIBLE);
                    }
                });
                line.addView(icon);
            }
            section.addView(line);

            if (selected[0] == null) {
                // La primera de la primera fila sale elegida, como en el juego.
                selectSlot(selected, rowSlots.get(0));
                detail.setText(detailOf(rowSlots.get(0)));
            }
        }
        section.addView(detail);
        return section;
    }

    private static void selectSlot(Slot[] selected, Slot slot) {
        if (selected[0] != null && selected[0].view != null) {
            selected[0].view.setSelected(false);
            selected[0].view.setBackgroundResource(R.drawable.bg_card_slot);
        }
        selected[0] = slot;
        if (slot.view != null) {
            slot.view.setSelected(true);
            slot.view.setBackgroundResource(R.drawable.bg_card_slot_selected);
        }
    }

    private static Slot slotOf(Context context, String id, int row) {
        ItemFacts.Spell spell = ItemFacts.spell(context, id);
        Slot slot = new Slot();
        slot.id = id;
        // La fila viene del asset (tipo de objeto + ranura del volcado). Solo si
        // llegara fuera de rango se clasifica por el nombre, y aun así sin
        // inventar Q/W/E.
        if (row >= ItemFacts.ROW_Q && row <= ItemFacts.ROW_PASSIVE) {
            slot.row = row;
        } else {
            slot.row = id.startsWith("PASSIVE_") ? ItemFacts.ROW_PASSIVE : ItemFacts.ROW_ACTIVE;
        }
        boolean english = "en".equals(
                context.getResources().getConfiguration().getLocales().get(0).getLanguage());
        if (spell == null) {
            slot.name = id;
            slot.numbers = "";
            slot.description = "";
            return slot;
        }
        String name = english ? spell.nameEn : spell.nameEs;
        if (name == null || name.length() == 0) {
            name = english ? spell.nameEs : spell.nameEn;
        }
        slot.name = name == null || name.length() == 0 ? id : name;
        StringBuilder numbers = new StringBuilder();
        if (spell.energy.length() > 0 && !"0".equals(spell.energy)) {
            numbers.append(spell.energy).append(' ')
                    .append(context.getString(R.string.item_energy));
        }
        if (spell.cooldown.length() > 0 && !"0".equals(spell.cooldown)) {
            if (numbers.length() > 0) {
                numbers.append(" · ");
            }
            numbers.append(spell.cooldown).append(' ')
                    .append(context.getString(R.string.item_seconds));
        }
        slot.numbers = numbers.toString();
        String description = english ? spell.descEn : spell.descEs;
        if (description == null || description.length() == 0) {
            description = english ? spell.descEs : spell.descEn;
        }
        slot.description = description == null ? "" : description;
        return slot;
    }

    private static String detailOf(Slot slot) {
        StringBuilder out = new StringBuilder(slot.name);
        if (slot.numbers.length() > 0) {
            out.append("\n").append(slot.numbers);
        }
        if (slot.description.length() > 0) {
            out.append("\n\n").append(slot.description);
        }
        return out.toString();
    }

    // ------------------------------------------------------------------ ayudas
    private static String labelOf(Context context, Item item) {
        String name = item.localizedName();
        return name == null || name.length() == 0 ? item.localizedLineName() : name;
    }

    private static String qualityName(Context context, int quality) {
        int[] labels = {
                R.string.quality_normal, R.string.quality_good, R.string.quality_outstanding,
                R.string.quality_excellent, R.string.quality_masterpiece
        };
        return context.getString(labels[Math.max(0, Math.min(4, quality - 1))]);
    }

    private static String slotName(Context context, String slot) {
        if (slot == null) {
            return "";
        }
        if ("mainhand".equals(slot)) {
            return context.getString(R.string.item_slot_mainhand);
        }
        if ("offhand".equals(slot)) {
            return context.getString(R.string.item_slot_offhand);
        }
        if ("shoes".equals(slot)) {
            return context.getString(R.string.item_slot_shoes);
        }
        if ("head".equals(slot)) {
            return context.getString(R.string.item_slot_head);
        }
        if ("armor".equals(slot)) {
            return context.getString(R.string.item_slot_armor);
        }
        if ("cape".equals(slot)) {
            return context.getString(R.string.item_slot_cape);
        }
        if ("bag".equals(slot)) {
            return context.getString(R.string.item_slot_bag);
        }
        if ("mount".equals(slot)) {
            return context.getString(R.string.item_slot_mount);
        }
        if ("potion".equals(slot)) {
            return context.getString(R.string.item_slot_potion);
        }
        if ("food".equals(slot)) {
            return context.getString(R.string.item_slot_food);
        }
        return "";
    }

    private static int dp(Context context, int value) {
        return (int) (value * context.getResources().getDisplayMetrics().density);
    }
}

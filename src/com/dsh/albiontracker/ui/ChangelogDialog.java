package com.dsh.albiontracker.ui;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.dsh.albiontracker.R;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.List;

/**
 * Diálogo de novedades de una versión (rediseño de la maqueta aprobada).
 *
 * <p>En vez de un texto con secciones de colores fuertes, se monta una
 * tarjeta con icono tonal, título, subtítulo y secciones discretas: etiqueta
 * en mayúsculas con punto de color y viñetas en el color de texto normal. El
 * cuerpo va en un ScrollView para que una versión larga no desborde.</p>
 */
public final class ChangelogDialog {

    private ChangelogDialog() {
    }

    /** Muestra las novedades de {@code version}, si existen. */
    public static void show(Activity activity, String version) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        List<Changelog.Entry> all = Changelog.read(activity);
        Changelog.Entry entry = null;
        for (int i = 0; i < all.size(); i++) {
            Changelog.Entry candidate = all.get(i);
            if (version != null && version.equals(candidate.version)) {
                entry = candidate;
                break;
            }
        }
        if (entry == null) {
            return;
        }

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(activity, 24), dp(activity, 20),
                dp(activity, 24), dp(activity, 8));

        TextView icon = new TextView(activity);
        icon.setText("✦");
        icon.setTextSize(22f);
        icon.setGravity(Gravity.CENTER);
        icon.setTextColor(color(activity, R.color.m3_primary));
        icon.setBackground(circle(activity, R.color.m3_surface_container_high));
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(
                dp(activity, 48), dp(activity, 48));
        iconParams.gravity = Gravity.CENTER_HORIZONTAL;
        root.addView(icon, iconParams);

        TextView title = new TextView(activity);
        title.setText(activity.getString(R.string.whats_new_title, version));
        title.setTextSize(20f);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(color(activity, R.color.m3_on_surface));
        title.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleParams.topMargin = dp(activity, 12);
        root.addView(title, titleParams);

        if (entry.title != null && entry.title.length() > 0) {
            TextView subtitle = new TextView(activity);
            subtitle.setText(entry.title);
            subtitle.setTextSize(13f);
            subtitle.setTextColor(color(activity, R.color.m3_on_surface_variant));
            subtitle.setGravity(Gravity.CENTER_HORIZONTAL);
            LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            subParams.topMargin = dp(activity, 4);
            root.addView(subtitle, subParams);
        }

        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(activity, 12), 0, dp(activity, 4));
        scroll.addView(body, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        addSection(activity, body, entry, 'N', R.string.changelog_new, R.color.green);
        addSection(activity, body, entry, 'M', R.string.changelog_improved, R.color.purple_soft);
        addSection(activity, body, entry, 'C', R.string.changelog_fixed, R.color.danger);

        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scrollParams.topMargin = dp(activity, 4);
        root.addView(scroll, scrollParams);

        TextView close = new TextView(activity);
        close.setText(R.string.settings_changelog_close);
        close.setTextSize(14f);
        close.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        close.setTextColor(color(activity, R.color.m3_on_primary));
        close.setGravity(Gravity.CENTER);
        close.setBackground(rounded(activity, R.color.m3_primary, 22));
        close.setClickable(true);
        close.setFocusable(true);
        LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 48));
        closeParams.topMargin = dp(activity, 12);
        closeParams.bottomMargin = dp(activity, 12);
        root.addView(close, closeParams);

        final androidx.appcompat.app.AlertDialog dialog =
                new MaterialAlertDialogBuilder(activity)
                        .setView(root)
                        .create();
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                dialog.dismiss();
            }
        });
        dialog.show();
    }

    private static void addSection(Activity activity, LinearLayout body, Changelog.Entry entry,
                                   char kind, int titleRes, int colorRes) {
        List<String> notes = entry.grouped().get(Character.valueOf(kind));
        if (notes == null || notes.isEmpty()) {
            return;
        }
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams headerParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        headerParams.topMargin = dp(activity, 12);
        body.addView(header, headerParams);

        TextView dot = new TextView(activity);
        dot.setText("●");
        dot.setTextSize(10f);
        dot.setTextColor(color(activity, colorRes));
        header.addView(dot, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView label = new TextView(activity);
        label.setText(activity.getString(titleRes).toUpperCase(
                java.util.Locale.getDefault()));
        label.setTextSize(11f);
        label.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        label.setLetterSpacing(0.08f);
        label.setTextColor(color(activity, colorRes));
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        labelParams.leftMargin = dp(activity, 7);
        header.addView(label, labelParams);

        for (int i = 0; i < notes.size(); i++) {
            TextView item = new TextView(activity);
            item.setText("•  " + notes.get(i));
            item.setTextSize(13f);
            item.setLineSpacing(dp(activity, 2), 1f);
            item.setTextColor(color(activity, R.color.m3_on_surface));
            LinearLayout.LayoutParams itemParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            itemParams.topMargin = dp(activity, 5);
            body.addView(item, itemParams);
        }
    }

    private static GradientDrawable circle(Activity activity, int colorRes) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.OVAL);
        drawable.setColor(color(activity, colorRes));
        return drawable;
    }

    private static GradientDrawable rounded(Activity activity, int colorRes, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setCornerRadius(dp(activity, radiusDp));
        drawable.setColor(color(activity, colorRes));
        return drawable;
    }

    private static int color(Activity activity, int colorRes) {
        return activity.getResources().getColor(colorRes, null);
    }

    private static int dp(Activity activity, int value) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP,
                value, activity.getResources().getDisplayMetrics());
    }
}

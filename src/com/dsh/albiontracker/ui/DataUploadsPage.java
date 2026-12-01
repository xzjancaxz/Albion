package com.dsh.albiontracker.ui;

import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.fragment.app.Fragment;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.data.UploadsLog;

import java.util.List;

/**
 * Antigua página Uploads del pager de Datos.
 *
 * <p>Ya no se monta: la pestaña es ahora <b>Captura</b>
 * ({@link DataCapturePage}) y enseña precios y sesiones de captura, porque no
 * hay ninguna subida a un servidor. El archivo se conserva (en este proyecto no
 * se borran archivos) y sigue compilando; si algún día se retira del todo, sus
 * textos {@code dt_uploads_*} de los dos idiomas se van con él.</p>
 */
public final class DataUploadsPage extends Fragment {

    private LinearLayout content;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle state) {
        ScrollView scroll = new ScrollView(getActivity());
        scroll.setFillViewport(true);
        content = new LinearLayout(getActivity());
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = ClientUi.dp(getActivity(), 12);
        content.setPadding(pad, pad, pad, pad);
        scroll.addView(content);
        render();
        return scroll;
    }

    @Override
    public void onResume() {
        super.onResume();
        render();
    }

    private void render() {
        if (content == null) {
            return;
        }
        content.removeAllViews();
        ClientUi.body(getActivity(), content, getString(R.string.dt_uploads_intro));
        List<String[]> entries = UploadsLog.list(getActivity(), 100);
        if (entries.isEmpty()) {
            LinearLayout empty = ClientUi.card(getActivity(), content);
            ClientUi.empty(getActivity(), empty, android.R.drawable.ic_menu_search,
                    getString(R.string.dt_uploads_empty_title),
                    getString(R.string.dt_uploads_empty_hint));
            return;
        }
        // Una tarjeta por subida, como en Mercado y Catálogo: una sola tarjeta
        // con todas las filas dentro parecía un bloque y no dejaba distinguir
        // una subida de otra.
        for (int i = 0; i < entries.size(); i++) {
            String[] entry = entries.get(i);
            LinearLayout card = ClientUi.card(getActivity(), content);
            addRow(card, entry[0], entry[1], entry[2], entry[3]);
        }
    }

    private void addRow(LinearLayout parent, String time, String title,
                        String detail, String status) {
        LinearLayout row = new LinearLayout(getActivity());
        row.setGravity(Gravity.TOP);
        row.setPadding(0, ClientUi.dp(getActivity(), 10), 0, ClientUi.dp(getActivity(), 10));
        parent.addView(row);
        TextView dot = new TextView(getActivity());
        dot.setText("●");
        dot.setTextSize(11f);
        dot.setTextColor(getResources().getColor(
                isSaved(status) ? R.color.purple : R.color.text_muted, null));
        row.addView(dot);
        LinearLayout texts = new LinearLayout(getActivity());
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = ClientUi.dp(getActivity(), 10);
        row.addView(texts, lp);
        TextView name = new TextView(getActivity());
        name.setText(title);
        name.setTextSize(15f);
        name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        name.setTextColor(getResources().getColor(R.color.text_primary, null));
        texts.addView(name);
        TextView sub = new TextView(getActivity());
        sub.setText(detail);
        sub.setTextSize(13f);
        sub.setTextColor(getResources().getColor(R.color.text_secondary, null));
        texts.addView(sub);
        // Hora y estado en una columna a la derecha: antes el estado caía
        // debajo del detalle y la hora quedaba suelta al otro extremo.
        LinearLayout right = new LinearLayout(getActivity());
        right.setOrientation(LinearLayout.VERTICAL);
        right.setGravity(Gravity.END);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.leftMargin = ClientUi.dp(getActivity(), 10);
        row.addView(right, rlp);
        TextView clock = new TextView(getActivity());
        clock.setText(time);
        clock.setTextSize(12f);
        clock.setTextColor(getResources().getColor(R.color.text_muted, null));
        right.addView(clock);
        TextView state = new TextView(getActivity());
        state.setText(labelOf(status));
        state.setTextSize(12f);
        state.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        state.setTextColor(getResources().getColor(
                isSaved(status) ? R.color.green : R.color.text_muted, null));
        right.addView(state);
    }

    /**
     * ¿La subida se guardó?
     *
     * <p>Los estados los escriben tres sitios distintos con literales suyos
     * («Guardado», «OK», «Parcial», «Skipped»). Comparar solo con «Guardado»
     * dejaba en gris las subidas que Mercado guardaba con «OK».</p>
     */
    private static boolean isSaved(String status) {
        if (status == null) {
            return false;
        }
        String value = status.trim().toLowerCase(java.util.Locale.US);
        return value.equals("guardado") || value.equals("ok") || value.equals("saved");
    }

    /** Texto del estado en el idioma de la app (el guardado es un literal). */
    private String labelOf(String status) {
        if (status == null) {
            return "";
        }
        String value = status.trim();
        if (value.equalsIgnoreCase("guardado") || value.equalsIgnoreCase("ok")
                || value.equalsIgnoreCase("saved")) {
            return getString(R.string.dt_uploads_saved);
        }
        if (value.equalsIgnoreCase("parcial")) {
            return getString(R.string.dt_uploads_partial);
        }
        if (value.equalsIgnoreCase("skipped")) {
            return getString(R.string.dt_uploads_skipped);
        }
        return value;
    }
}

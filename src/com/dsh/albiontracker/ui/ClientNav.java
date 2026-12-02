package com.dsh.albiontracker.ui;

import android.app.Activity;
import android.widget.TextView;

import com.dsh.albiontracker.R;

/**
 * Barra inferior de la sección Datos. Solo pinta el elemento activo: la
 * navegación real la hace el pager principal ({@code PagerActivity}). Antes
 * aquí se abrían las actividades {@code Client*} del shell antiguo, ya
 * eliminadas.
 */
final class ClientNav {

    private ClientNav() {
    }

    static void setup(final Activity activity, int current) {
        int[] ids = {R.id.nav_main, R.id.nav_activity, R.id.nav_trades,
                R.id.nav_capture, R.id.nav_settings};
        for (int i = 0; i < ids.length; i++) {
            TextView item = (TextView) activity.findViewById(ids[i]);
            if (item == null) {
                continue;
            }
            boolean active = i == current;
            item.setTextColor(activity.getResources().getColor(
                    active ? R.color.purple : R.color.text_muted, null));
        }
    }
}

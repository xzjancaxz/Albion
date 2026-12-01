package com.dsh.albiontracker.ui;

import android.app.Activity;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.content.DialogInterface;
import android.view.ViewGroup;
import android.widget.ImageView;

import com.dsh.albiontracker.R;

/** Vista ampliada de la imagen de un objeto, desde su ficha. */
public final class ImagePreview {

    private ImagePreview() {
    }

    /** Abre el icono del objeto a tamaño grande (se toca fuera para cerrar). */
    public static void show(final Activity activity, final String itemId, String title) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()
                || itemId == null) {
            return;
        }
        final ImageView image = new ImageView(activity);
        int size = Math.round(280f * activity.getResources().getDisplayMetrics().density);
        image.setLayoutParams(new ViewGroup.LayoutParams(size, size));
        image.setAdjustViewBounds(true);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setContentDescription(title);
        Icons.load(image, itemId, 217);

        new MaterialAlertDialogBuilder(activity)
                .setTitle(title)
                .setView(image)
                .setPositiveButton(R.string.close, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        dialog.dismiss();
                    }
                })
                .show();
    }
}

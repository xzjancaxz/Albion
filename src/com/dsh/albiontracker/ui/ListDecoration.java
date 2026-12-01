package com.dsh.albiontracker.ui;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.View;

import androidx.recyclerview.widget.RecyclerView;

/**
 * Separación entre filas de un {@link RecyclerView}, con el mismo aspecto que
 * daba el {@code ListView} antiguo: un hueco transparente o una línea fina.
 *
 * <p>Se usa en las listas migradas de la Fase 2 para que el cambio de
 * componente no se note en pantalla.</p>
 */
public final class ListDecoration extends RecyclerView.ItemDecoration {

    /** Espacio inferior de cada fila, en píxeles. */
    private final int space;

    /** Color de la línea; {@code 0} para un hueco transparente. */
    private final int lineColor;

    private final Paint paint = new Paint();

    private ListDecoration(int spacePx, int color) {
        this.space = spacePx;
        this.lineColor = color;
        if (color != 0) {
            paint.setColor(color);
            paint.setStrokeWidth(spacePx);
        }
    }

    /** Hueco transparente de {@code dp} entre filas (equivalente a dividerHeight). */
    public static ListDecoration gap(int dp) {
        return new ListDecoration(dp, 0);
    }

    /** Línea de {@code dp} píxeles de alto del color indicado. */
    public static ListDecoration line(int dp, int color) {
        return new ListDecoration(dp, color);
    }

    @Override
    public void getItemOffsets(Rect outRect, View view, RecyclerView parent,
                               RecyclerView.State state) {
        outRect.bottom = space;
    }

    @Override
    public void onDraw(Canvas canvas, RecyclerView parent, RecyclerView.State state) {
        if (lineColor == 0) {
            return;
        }
        int left = parent.getPaddingLeft();
        int right = parent.getWidth() - parent.getPaddingRight();
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            int bottom = child.getBottom() + space;
            canvas.drawLine(left, bottom, right, bottom, paint);
        }
    }
}

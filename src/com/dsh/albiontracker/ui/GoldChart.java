package com.dsh.albiontracker.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import com.dsh.albiontracker.R;

/**
 * Gráfica del precio del oro: área, línea, puntos y lectura del punto tocado.
 * Tocar (o arrastrar) selecciona la muestra más cercana y muestra su valor.
 */
public final class GoldChart extends View {

    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint guide = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bubble = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cross = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    // Pinceles y formateadores reutilizados: antes se creaban en cada frame
    // de onDraw (GC continuo mientras se arrastraba la gráfica).
    private final Paint small = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final java.text.SimpleDateFormat fmtDay =
            new java.text.SimpleDateFormat("dd/MM");
    private final java.text.SimpleDateFormat fmtHour =
            new java.text.SimpleDateFormat("HH:mm");
    private float[] values = new float[0];
    private long[] times = new long[0];
    private int selected = -1;

    public GoldChart(Context context) {
        super(context);
        init(context);
    }

    public GoldChart(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    private void init(Context context) {
        float density = getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(2.2f * density);
        line.setColor(context.getResources().getColor(R.color.gold, context.getTheme()));
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(0x2EEAB308);
        guide.setStyle(Paint.Style.STROKE);
        guide.setStrokeWidth(1f);
        guide.setColor(0x22FFFFFF);
        text.setColor(context.getResources().getColor(R.color.text_muted, context.getTheme()));
        text.setTextSize(9.5f * density);
        small.set(text);
        small.setColor(0x66FFFFFF);
        dot.setColor(0x00000000);
        bubble.setStyle(Paint.Style.FILL);
        bubble.setColor(0xE6120E22);
        cross.setStyle(Paint.Style.STROKE);
        cross.setStrokeWidth(1f);
        cross.setColor(0x88EAB308);
        cross.setPathEffect(new DashPathEffect(new float[]{6f, 6f}, 0f));
    }

    public void setValues(float[] data) {
        setValues(data, null);
    }

    public void setValues(float[] data, long[] stamps) {
        values = data == null ? new float[0] : data;
        times = stamps == null ? new long[0] : stamps;
        selected = -1;

        // El gráfico es un dibujo: sin esto TalkBack no dice nada.
        updateDescription();
        invalidate();
    }

    @Override
    @SuppressWarnings("fallthrough") // ACTION_DOWN sigue en ACTION_MOVE a propósito
    public boolean onTouchEvent(MotionEvent event) {
        if (values.length < 2) {
            return false;
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                // El dedo manda sobre la gráfica: el pager no debe cambiar de
                // pantalla mientras se recorre la serie.
                getParent().requestDisallowInterceptTouchEvent(true);
                // fall through
            case MotionEvent.ACTION_MOVE: {
                int index = Math.round(event.getX() / getWidth() * (values.length - 1));
                index = Math.max(0, Math.min(values.length - 1, index));
                if (index != selected) {
                    selected = index;
                    invalidate();
                }
                return true;
            }
            default:
                getParent().requestDisallowInterceptTouchEvent(false);
                return true;
        }
    }

    private float yFor(int i, float min, float span, int h) {
        return h - (values[i] - min) / span * (h - 10f) - 5f;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        for (int i = 1; i < 4; i++) {
            float y = h * i / 4f;
            canvas.drawLine(0, y, w, y, guide);
        }
        if (values.length < 2) {
            return;
        }
        float min = values[0];
        float max = values[0];
        for (float v : values) {
            min = Math.min(min, v);
            max = Math.max(max, v);
        }
        float span = Math.max(1f, max - min);

        path.reset();
        for (int i = 0; i < values.length; i++) {
            float x = w * i / (float) (values.length - 1);
            float y = yFor(i, min, span, h);
            if (i == 0) {
                path.moveTo(x, y);
            } else {
                path.lineTo(x, y);
            }
        }
        Path area = new Path(path);
        area.lineTo(w, h);
        area.lineTo(0, h);
        area.close();
        canvas.drawPath(area, fill);
        canvas.drawPath(path, line);

        // Etiquetas de máximo y mínimo dentro de la gráfica.
        canvas.drawText(Ui.number((long) max), 2f, small.getTextSize() + 2f, small);
        canvas.drawText(Ui.number((long) min), 2f, h - 3f, small);

        // Puntos de muestra (se saltan si hay demasiados).
        dot.setColor(line.getColor());
        int step = Math.max(1, values.length / 48);
        for (int i = 0; i < values.length; i += step) {
            float x = w * i / (float) (values.length - 1);
            canvas.drawCircle(x, yFor(i, min, span, h), 2.2f, dot);
        }

        if (selected >= 0 && selected < values.length) {
            float x = w * selected / (float) (values.length - 1);
            float y = yFor(selected, min, span, h);
            canvas.drawLine(x, 0, x, h, cross);
            canvas.drawCircle(x, y, 4.5f, dot);
            String label = Ui.number((long) values[selected]);
            if (selected < times.length && times[selected] > 0L) {
                long range = times.length > 1 ? times[times.length - 1] - times[0] : 0L;
                java.text.SimpleDateFormat formatter =
                        range > 2L * 24L * 60L * 60L * 1000L ? fmtDay : fmtHour;
                label = label + " · " + formatter.format(
                        new java.util.Date(times[selected]));
            }
            float tw = text.measureText(label);
            float bx = Math.min(w - tw - 16f, Math.max(2f, x - tw / 2f - 8f));
            float by = Math.max(0f, y - 30f);
            canvas.drawRoundRect(bx, by, bx + tw + 16f, by + 22f, 6f, 6f, bubble);
            canvas.drawText(label, bx + 8f, by + 15f, text);
        }
    }

    /** Texto accesible del gráfico: precio actual y rango visible. */
    private void updateDescription() {
        Context context = getContext();
        if (context == null) {
            return;
        }
        if (values.length == 0) {
            setContentDescription(context.getString(R.string.main_gold_loading));
            return;
        }
        float min = values[0];
        float max = values[0];
        for (int i = 1; i < values.length; i++) {
            if (values[i] < min) {
                min = values[i];
            }
            if (values[i] > max) {
                max = values[i];
            }
        }
        setContentDescription(context.getString(R.string.main_gold_price_range,
                Ui.money((long) values[values.length - 1]),
                Ui.money((long) min), Ui.money((long) max)));
    }
}

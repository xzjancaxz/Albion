package com.dsh.albiontracker.ui.pager;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.Scroller;

import com.dsh.albiontracker.R;

/**
 * Pager horizontal propio, sin AndroidX.
 *
 * <p>Cada hijo directo es una página y ocupa exactamente el tamaño del pager:
 * la página {@code i} vive en la franja de coordenadas
 * {@code [i * width, (i + 1) * width)}. El desplazamiento real se lleva en el
 * scroll del {@link ViewGroup} ({@code mScrollX}), que es lo que {@code View}
 * aplica al dibujar los hijos; por eso {@link #onLayout} coloca cada página en
 * {@code i * width} y no vuelve a restar {@code getScrollX()} (restarlo ahí
 * aplicaría el desplazamiento dos veces).</p>
 *
 * <p>El arrastre sigue al dedo con la fórmula clásica
 * {@code scrollTo(startScroll - dx)}; en los extremos solo se recorre la mitad
 * de lo que pide el dedo (resistencia elástica). Al soltar, un fling de más de
 * {@value #FLING_VELOCITY_PX} px/s o un arrastre de más del
 * {@value #SNAP_FRACTION}% del ancho saltan a la página vecina; en cualquier
 * otro caso se vuelve a la actual. El asentamiento lo anima un {@link Scroller}
 * en {@link #computeScroll()}.</p>
 *
 * <p>El fondo se pinta con {@code @color/bg} para que al arrastrar entre
 * páginas no aparezca el negro de la ventana.</p>
 */
public final class SwipePager extends ViewGroup {

    /** Aviso de que la página activa ha cambiado. */
    public interface OnPageChangedListener {

        /**
         * @param index índice (base 0) de la página que pasa a estar activa
         */
        void onPageChanged(int index);
    }

    /** Duración de la animación de asentamiento. */
    private static final int SNAP_DURATION_MS = 250;

    /** Velocidad (px/s) a partir de la cual un fling cambia de página. */
    private static final float FLING_VELOCITY_PX = 600f;

    /** Fracción del ancho arrastrada que basta para cambiar de página. */
    private static final float SNAP_FRACTION = 0.25f;

    private final Scroller scroller;
    private final int touchSlop;

    private OnPageChangedListener pageChangedListener;
    private VelocityTracker velocityTracker;

    /** Página activa; se actualiza en cuanto empieza el asentamiento. */
    private int currentItem;
    /** Última página del primer bloque; el gesto no cruza hacia el segundo. */
    private int barrier = -1;
    /**
     * Rangos {inicio, fin} de los grupos de páginas. El deslizamiento se queda
     * dentro del grupo de la página actual: en Inicio se pasa de Resumen a
     * Catálogo y para ahí, y lo mismo en Datos. Sin esto, deslizar desde
     * Catálogo caía en Ajustes, que no pertenece al grupo.
     */
    private int[][] groups;
    private final android.graphics.Paint boundaryPaint = new android.graphics.Paint();

    private float downX;
    private float downY;
    private int startScrollX;
    private boolean dragging;

    public SwipePager(Context context) {
        this(context, null);
    }

    public SwipePager(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public SwipePager(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        scroller = new Scroller(context, new DecelerateInterpolator());
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        // Sin fondo, entre dos páginas se ve el negro de la ventana.
        setBackgroundColor(android.graphics.Color.TRANSPARENT);
    }

    // ------------------------------------------------------------------
    // API pública
    // ------------------------------------------------------------------

    /**
     * Cambia de página.
     *
     * @param item    índice destino (se ajusta al rango válido)
     * @param animate {@code true} para deslizar; {@code false} para saltar
     */
    public void setCurrentItem(int item, boolean animate) {
        settleTo(item, animate);
    }

    /** Página activa (base 0). */
    public int getCurrentItem() {
        return currentItem;
    }

    /** Impide que el gesto cruce entre los bloques separados por {@code index}. */
    public void setBarrier(int index) {
        barrier = index;
    }

    /* Define dos bloques de páginas entre los que el gesto no puede pasar. */
    /** Define los grupos: cada rango {inicio, fin} es un bloque de deslizamiento. */
    public void setGroups(int[][] ranges) {
        this.groups = ranges;
    }

    /** Rango del grupo que contiene {@code page}, o {@code null} si no hay. */
    private int[] groupOf(int page) {
        if (groups == null) {
            return null;
        }
        for (int i = 0; i < groups.length; i++) {
            if (page >= groups[i][0] && page <= groups[i][1]) {
                return groups[i];
            }
        }
        return null;
    }

    /** Registra el aviso de cambio de página; {@code null} para quitarlo. */
    public void setOnPageChangedListener(OnPageChangedListener listener) {
        pageChangedListener = listener;
    }

    // ------------------------------------------------------------------
    // Medida y colocación
    // ------------------------------------------------------------------

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int width = MeasureSpec.getSize(widthMeasureSpec);
        final int height = MeasureSpec.getSize(heightMeasureSpec);
        setMeasuredDimension(resolveSize(width, widthMeasureSpec),
                resolveSize(height, heightMeasureSpec));

        // Cada página se mide EXACTAMENTE con el tamaño del pager.
        final int childWidth = MeasureSpec.makeMeasureSpec(getMeasuredWidth(), MeasureSpec.EXACTLY);
        final int childHeight = MeasureSpec.makeMeasureSpec(getMeasuredHeight(), MeasureSpec.EXACTLY);
        final int count = getChildCount();
        for (int i = 0; i < count; i++) {
            final View child = getChildAt(i);
            if (child != null) {
                child.measure(childWidth, childHeight);
            }
        }
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        final int width = getWidth();
        final int height = getHeight();
        final int count = getChildCount();
        for (int i = 0; i < count; i++) {
            final View child = getChildAt(i);
            if (child == null || child.getVisibility() == View.GONE) {
                continue;
            }
            // La página i va en su franja; el scroll lo aplica View al dibujar
            // (ver el comentario de la clase).
            final int x = i * width;
            child.layout(x, 0, x + width, height);
        }
        // Tras el primer layout o un cambio de tamaño, deja alineada la página
        // activa (setCurrentItem puede haberse llamado antes de tener ancho).
        // Mientras el dedo arrastra o el paginador va a medio asentar, NO se
        // recoloca: un requestLayout() de un hijo (imagen que carga, texto que
        // cambia) saltaba la página en mitad del gesto o cortaba en seco la
        // animación de asentamiento.
        final int target = currentItem * width;
        if (width > 0 && !dragging && scroller.isFinished() && target != getScrollX()) {
            scrollTo(target, 0);
        }
    }

    // ------------------------------------------------------------------
    // Toques
    // ------------------------------------------------------------------

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        final int action = event.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                startScrollX = getScrollX();
                dragging = false;
                trackDown(event);
                return false;
            case MotionEvent.ACTION_MOVE: {
                if (dragging) {
                    return true;
                }
                final float dx = event.getX() - downX;
                final float dy = event.getY() - downY;
                if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy)) {
                    startDragging(event, dx);
                    return true;
                }
                return false;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (!dragging) {
                    releaseTracker();
                }
                return dragging;
            default:
                return dragging;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        final int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downX = event.getX();
            downY = event.getY();
            startScrollX = getScrollX();
            dragging = false;
            trackDown(event);
            return true;
        }
        trackMove(event);

        switch (action) {
            case MotionEvent.ACTION_MOVE: {
                final float dx = event.getX() - downX;
                final float dy = event.getY() - downY;
                if (!dragging) {
                    if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy)) {
                        startDragging(event, dx);
                    }
                } else {
                    dragTo(event);
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
                if (dragging) {
                    finishDrag(event);
                } else {
                    releaseTracker();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                releaseTracker();
                settleTo(currentItem, true);
                return true;
            default:
                return true;
        }
    }

    /** Empieza el arrastre: aborta animaciones y compensa el slop ya recorrido. */
    private void startDragging(MotionEvent event, float dx) {
        dragging = true;
        scroller.abortAnimation();
        // Al interceptar, el dedo ya se movió el slop: se corrige el origen para
        // que la página no dé un salto (scrollTo(startScroll - dx) = scroll actual).
        startScrollX = getScrollX() + Math.round(dx);
        dragTo(event);
    }

    /** Lleva el scroll con el dedo, con resistencia en los dos extremos. */
    private void dragTo(MotionEvent event) {
        final int width = getWidth();
        final int count = getChildCount();
        if (width <= 0 || count <= 0) {
            return;
        }
        int target = startScrollX - Math.round(event.getX() - downX);
        int min = 0;
        int max = (count - 1) * width;
        final int[] group = groupOf(currentItem);
        if (group != null) {
            min = group[0] * width;
            max = group[1] * width;
        }
        // Tope firme: la página no se mueve más allá del borde de su bloque,
        // así nunca se dibuja la vecina y no hay parpadeo.
        if (target < min) {
            target = min;
        } else if (target > max) {
            target = max;
        }
        scrollTo(target, 0);
        // Fuerza el dibujado de la página que entra: si aún no se había pintado
        // se veía el fondo negro hasta que terminaba el gesto.
        int page = Math.round(target / (float) width);
        int from = 0;
        int to = count - 1;
        if (group != null) {
            from = group[0];
            to = group[1];
        }
        for (int i = Math.max(from, page - 1); i <= Math.min(to, page + 1); i++) {
            if (i >= 0 && i < count) {
                View child = getChildAt(i);
                if (child != null) {
                    child.invalidate();
                }
            }
        }
    }

    /** Decide la página destino al soltar y anima el asentamiento. */
    private void finishDrag(MotionEvent event) {
        final int width = getWidth();
        final int count = getChildCount();
        int target = currentItem;

        float velocityX = 0f;
        if (velocityTracker != null) {
            velocityTracker.computeCurrentVelocity(1000);
            velocityX = velocityTracker.getXVelocity();
        }
        final int from = currentItem;
        if (velocityX <= -FLING_VELOCITY_PX) {
            target = from + 1;
        } else if (velocityX >= FLING_VELOCITY_PX) {
            target = from - 1;
        } else if (width > 0) {
            // Sin fling: manda el desplazamiento acumulado (> 25 % del ancho).
            final int scrolled = getScrollX() - from * width;
            if (scrolled > width * SNAP_FRACTION) {
                target = from + 1;
            } else if (scrolled < -width * SNAP_FRACTION) {
                target = from - 1;
            }
        }
        if (target < 0) {
            target = 0;
        } else if (target > count - 1) {
            target = count - 1;
        }
        final int[] range = groupOf(from);
        if (range != null) {
            // Dentro de un grupo el deslizamiento no sale de él: al llegar al
            // borde se queda en la última (o primera) página del grupo.
            target = Math.max(range[0], Math.min(range[1], target));
        } else if (barrier >= 0) {
            if (from <= barrier && target > barrier) {
                target = barrier;
            } else if (from > barrier && target <= barrier) {
                target = barrier + 1;
            }
        }

        dragging = false;
        releaseTracker();
        settleTo(target, true);
    }

    /**
     * Asienta la página {@code item}: salta o anima hasta
     * {@code item * width} y avisa del cambio.
     */
    private void settleTo(int item, boolean animate) {
        final int count = getChildCount();
        if (count <= 0) {
            return;
        }
        final int target = Math.max(0, Math.min(count - 1, item));
        final boolean changed = target != currentItem;
        final boolean bounce = target == currentItem;
        currentItem = target;

        // Primero se avisa del cambio y luego se desplaza: la página destino
        // tiene que estar montada ANTES de que se vea. Al revés, un salto desde
        // el cajón (o el asentamiento de un gesto) enseñaba la franja vacía
        // durante un fotograma y aparecía un destello negro.
        if (changed && pageChangedListener != null) {
            pageChangedListener.onPageChanged(target);
        }

        final int targetX = target * getWidth();
        if (targetX == getScrollX()) {
            scroller.abortAnimation();
        } else if (animate && bounce && Math.abs(targetX - getScrollX()) < getWidth() / 3) {
            // Rebote de tope: volver sin animación evita el parpadeo de la página vecina.
            scroller.abortAnimation();
            scrollTo(targetX, 0);
        } else if (animate) {
            scroller.startScroll(getScrollX(), 0, targetX - getScrollX(), 0, SNAP_DURATION_MS);
            invalidate();
        } else {
            scroller.abortAnimation();
            scrollTo(targetX, 0);
        }
    }

    /** Avanza la animación del {@link Scroller} (lo llama el padre al dibujar). */
    @Override
    public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollTo(scroller.getCurrX(), 0);
            postInvalidateOnAnimation();
        }
    }

    // ------------------------------------------------------------------
    // VelocityTracker
    // ------------------------------------------------------------------

    private void trackDown(MotionEvent event) {
        if (velocityTracker == null) {
            velocityTracker = VelocityTracker.obtain();
        } else {
            velocityTracker.clear();
        }
        velocityTracker.addMovement(event);
    }

    private void trackMove(MotionEvent event) {
        if (velocityTracker != null) {
            velocityTracker.addMovement(event);
        }
    }

    private void releaseTracker() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }
}

package com.dsh.albiontracker.ui;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import androidx.core.graphics.Insets;
import androidx.core.view.OnApplyWindowInsetsListener;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

/**
 * Base de todas las pantallas: aplica el idioma elegido en Ajustes antes de
 * crear recursos y vistas.
 *
 * <p>Extiende {@link AppCompatActivity} (que a su vez es un {@code FragmentActivity}) para que las pantallas puedan alojar
 * fragmentos AndroidX con {@code getSupportFragmentManager()}. No requiere
 * registro en el manifest ni cambios en las clases hijas: basta con que
 * extiendan {@code BaseActivity} en lugar de {@code Activity}.</p>
 *
 * <p>Aquí vive también el <b>deslizamiento horizontal</b> entre secciones: el
 * gesto se observa en {@link #dispatchTouchEvent(MotionEvent)} con un
 * {@link GestureDetector} que nunca consume eventos, y la decisión de navegar
 * la toma el {@link AppShell}, que se registra con
 * {@link #setSwipeListener(SwipeListener)}. La jerarquía de vistas no se toca:
 * el scroll vertical y los toques de las listas siguen llegando a su destino
 * normal.</p>
 */
public class BaseActivity extends AppCompatActivity {

    /** Desplazamiento horizontal mínimo, en píxeles, para aceptar un gesto. */
    protected static final float SWIPE_MIN_PX = 120f;

    /**
     * Aviso de deslizamiento horizontal ya validado. Lo registra el shell; una
     * pantalla que no es sección (Calculadora, Nueva orden) nunca lo recibe.
     */
    public interface SwipeListener {

        /**
         * @param toRight {@code true} si el dedo fue de izquierda a derecha
         *                (sección anterior); {@code false} si fue al revés
         *                (sección siguiente)
         */
        void onSwipe(boolean toRight);
    }

    /** Resultado del selector de objetos que abrió una hoja. */
    public interface ItemPickCallback {
        void onItemPicked(String id, String name, int quality);

        void onItemPickCancelled();
    }

    /** Lanzador del catálogo en modo selección, registrado una vez por pantalla. */
    private ActivityResultLauncher<Intent> itemPickLauncher;

    /** Quién espera el objeto elegido; se limpia al recibir el resultado. */
    private ItemPickCallback pendingItemPick;

    protected GestureDetector swipeDetector;
    private SwipeListener swipeListener;

    /** La ventana ya se pasó a borde a borde. */
    private boolean edgeToEdge;

    /** Estado del teclado en pantalla (para ocultar la barra inferior). */
    private boolean imeVisible;

    /** Relleno original de la vista raíz, antes de sumarle los insets. */
    private int edgeLeft;
    private int edgeTop;
    private int edgeRight;
    private int edgeBottom;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        itemPickLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                new ActivityResultCallback<ActivityResult>() {
                    @Override
                    public void onActivityResult(ActivityResult result) {
                        ItemPickCallback callback = pendingItemPick;
                        pendingItemPick = null;
                        if (callback == null) {
                            return;
                        }
                        Intent data = result == null ? null : result.getData();
                        String id = data == null ? null
                                : data.getStringExtra(CatalogActivity.EXTRA_ITEM_ID);
                        if (result == null || result.getResultCode() != RESULT_OK
                                || id == null || id.length() == 0) {
                            callback.onItemPickCancelled();
                            return;
                        }
                        String name = data.getStringExtra(CatalogActivity.EXTRA_ITEM_NAME);
                        int quality = Math.max(1, Math.min(5,
                                data.getIntExtra(CatalogActivity.EXTRA_ITEM_QUALITY, 0)));
                        callback.onItemPicked(id, name, quality);
                    }
                });
        swipeDetector = new GestureDetector(this, new SwipeGesture());
        // El gesto es solo un fling: mantener pulsado sigue siendo de las vistas.
        swipeDetector.setIsLongpressEnabled(false);
    }

    // ------------------------------------------------------------------
    // Borde a borde (Android 15+ lo impone con targetSdk 35+)
    // ------------------------------------------------------------------

    /*
     * Desde Android 15, una app con targetSdk 35 o superior dibuja detrás de
     * las barras del sistema y ya no puede desactivarlo. Antes la app dependía
     * de que la ventana recortara las barras; ahora el relleno se calcula con
     * los insets reales sobre la vista raíz, cuyo fondo sigue llenando toda la
     * ventana. Se aplica siempre (también en Android 14), así el mismo código
     * es el que se prueba en el móvil y el que correrá en Android 15/16.
     */
    @Override
    public void setContentView(int layoutResID) {
        super.setContentView(layoutResID);
        installEdgeToEdge();
    }

    @Override
    public void setContentView(View view) {
        super.setContentView(view);
        installEdgeToEdge();
    }

    @Override
    public void setContentView(View view, ViewGroup.LayoutParams params) {
        super.setContentView(view, params);
        installEdgeToEdge();
    }

    private void installEdgeToEdge() {
        if (edgeToEdge) {
            return;
        }
        ViewGroup content = (ViewGroup) findViewById(android.R.id.content);
        if (content == null || content.getChildCount() == 0) {
            return;
        }
        final View root = content.getChildAt(0);
        if (root == null) {
            return;
        }
        edgeToEdge = true;
        edgeLeft = root.getPaddingLeft();
        edgeTop = root.getPaddingTop();
        edgeRight = root.getPaddingRight();
        edgeBottom = root.getPaddingBottom();
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        ViewCompat.setOnApplyWindowInsetsListener(root, new OnApplyWindowInsetsListener() {
            @Override
            public WindowInsetsCompat onApplyWindowInsets(View view, WindowInsetsCompat insets) {
                Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
                Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
                // Con el teclado abierto manda el inset del IME (es mayor que
                // la barra de navegación); nunca se suman los dos.
                int bottom = Math.max(bars.bottom, ime.bottom);
                view.setPadding(edgeLeft + bars.left, edgeTop + bars.top,
                        edgeRight + bars.right, edgeBottom + bottom);
                boolean visible = insets.isVisible(WindowInsetsCompat.Type.ime());
                if (visible != imeVisible) {
                    imeVisible = visible;
                    onImeVisibilityChanged(visible);
                }
                return insets;
            }
        });
        ViewCompat.requestApplyInsets(root);
    }

    /** Aviso para que las pantallas ajusten su barra inferior con el teclado. */
    protected void onImeVisibilityChanged(boolean visible) {
        // Por defecto no hace nada.
    }

    @Override
    protected void attachBaseContext(Context base) {
        Context wrapped = LocaleHelper.wrap(base);
        super.attachBaseContext(wrapped != null ? wrapped : base);
    }

    /**
     * Registra quién atiende el deslizamiento (normalmente el {@link AppShell}).
     * Sin registro, el gesto se observa pero no hace nada.
     */
    public void setSwipeListener(SwipeListener listener) {
        swipeListener = listener;
    }

    /**
     * Alimenta el detector con cada evento de la ventana y reparte el evento
     * normal: nunca devuelve {@code true} por el gesto, así que no roba toques
     * ni scroll.
     */
    private float swipeDownX;
    private float swipeDownY;
    private boolean following;
    private boolean navigating;

    /**
     * Arrastre horizontal con seguimiento del dedo. Se desplaza el contenido
     * (con {@code scrollTo}, que repinta de verdad) y no la ventana: mover el
     * decor dejaba restos del fotograma anterior a la vista.
     */
    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (swipeListener == null) {
            return super.dispatchTouchEvent(event);
        }
        final float slop = swipeDp(18);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                swipeDownX = event.getX();
                swipeDownY = event.getY();
                following = false;
                navigating = false;
                break;
            case MotionEvent.ACTION_MOVE: {
                if (navigating) {
                    return true;
                }
                if (!following) {
                    float dx = event.getX() - swipeDownX;
                    float dy = event.getY() - swipeDownY;
                    if (Math.abs(dx) > slop && Math.abs(dx) > 1.6f * Math.abs(dy)) {
                        following = true;
                        MotionEvent cancel = MotionEvent.obtain(event);
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        super.dispatchTouchEvent(cancel);
                        cancel.recycle();
                    }
                }
                if (following) {
                    float dx = event.getX() - swipeDownX;
                    scrollContentTo((int) (dx * 0.55f));
                    return true;
                }
                break;
            }
            case MotionEvent.ACTION_UP: {
                if (!following || navigating) {
                    following = false;
                    break;
                }
                float dx = event.getX() - swipeDownX;
                float width = getResources().getDisplayMetrics().widthPixels;
                following = false;
                if (Math.abs(dx) > width * 0.18f) {
                    navigating = true;
                    final boolean toRight = dx > 0;
                    final float target = (toRight ? 0.35f : -0.35f) * width;
                    animateScrollTo((int) target, new Runnable() {
                        @Override
                        public void run() {
                            scrollContentTo(0);
                            swipeListener.onSwipe(toRight);
                        }
                    });
                } else {
                    animateScrollTo(0, null);
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                if (following) {
                    following = false;
                    animateScrollTo(0, null);
                    return true;
                }
                break;
            default:
                break;
        }
        return super.dispatchTouchEvent(event);
    }

    /** Mueve el contenido de la pantalla en horizontal, repintando la ventana. */
    private void scrollContentTo(int dx) {
        View content = findViewById(android.R.id.content);
        if (content != null) {
            content.scrollTo(-dx, 0);
        }
    }

    /** Lleva el contenido a {@code dx} con una animación corta. */
    private void animateScrollTo(final int dx, final Runnable done) {
        final View content = findViewById(android.R.id.content);
        if (content == null) {
            if (done != null) {
                done.run();
            }
            return;
        }
        final int from = -content.getScrollX();
        android.animation.ValueAnimator animator =
                android.animation.ValueAnimator.ofInt(from, dx);
        animator.setDuration(140L);
        animator.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(android.animation.ValueAnimator animation) {
                scrollContentTo((Integer) animation.getAnimatedValue());
            }
        });
        animator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                if (done != null) {
                    done.run();
                }
            }
        });
        animator.start();
    }

    /**
     * Abre el catálogo en modo selección y devuelve el objeto elegido a la
     * hoja que lo pidió. El lanzador vive en la Activity anfitriona porque es
     * la única que puede registrar Activity Result antes de arrancar; así el
     * selector sigue siendo una pantalla completa y no se abre una segunda
     * hoja de Nueva orden.
     */
    public void pickCatalogItem(int errorRes, String[] ownRoute, int[] ownFilters,
                                ItemPickCallback callback) {
        if (callback == null) {
            return;
        }
        pendingItemPick = callback;
        TradeFormSupport.openItemPicker(this, itemPickLauncher, errorRes,
                ownRoute, ownFilters);
    }

    @Override
    protected void onDestroy() {
        // Las hojas modales viven en la ventana de esta pantalla: se cierran
        // antes de soltarla para no dejar una ventana (y su repositorio)
        // colgando de una Activity muerta.
        NewOrderSheet.dismissFor(this);
        EditOperationSheet.dismissFor(this);
        Dropdown.dismissFor(this);
        super.onDestroy();
    }

    /** Convierte dp en píxeles con la densidad de la pantalla. */
    protected int swipeDp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /** Traduce el {@code onFling} del detector en un aviso horizontal. */
    private final class SwipeGesture extends GestureDetector.SimpleOnGestureListener {

        @Override
        public boolean onFling(MotionEvent first, MotionEvent last,
                               float velocityX, float velocityY) {
            if (first == null || last == null) {
                return false;
            }
            float dx = last.getX() - first.getX();
            float dy = last.getY() - first.getY();
            // Ni un desplazamiento corto ni un gesto más vertical que horizontal.
            if (Math.abs(dx) <= SWIPE_MIN_PX) {
                return false;
            }
            if (Math.abs(dx) <= 2f * Math.abs(dy)) {
                return false;
            }
            SwipeListener listener = swipeListener;
            if (listener != null) {
                listener.onSwipe(dx > 0f);
            }
            return false;
        }
    }
}

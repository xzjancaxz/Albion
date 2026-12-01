package com.dsh.albiontracker.ui.pager;

/**
 * Base común de las páginas del paginador.
 *
 * <p>Al entrar en una página llegan dos avisos: {@code onResume} del fragmento
 * y {@link PageShown#onPageShown()} del paginador. Antes cada página repetía a
 * mano la carga en los dos métodos y se protegía con una guarda temporal
 * duplicada; aquí se funden en una sola llamada a {@link #onPageEnter()} con
 * esa misma guarda, evitando las lecturas dobles de la base.</p>
 *
 * <p>Las subclases solo implementan {@link #onPageEnter()} y, si su recarga es
 * más lenta por diseño (por ejemplo los precios del mercado), pueden ampliar
 * el intervalo con {@link #enterGuardMs()}.</p>
 */
public abstract class BasePage extends androidx.fragment.app.Fragment implements PageShown {

    /** Ventana mínima entre dos entradas reales (250 ms). */
    private static final long DEFAULT_ENTER_GUARD_MS = 250L;

    private long lastEnterAt;

    /**
     * Milisegundos mínimos entre dos cargas de entrada.
     *
     * <p>Las páginas que releen datos caros (precios) lo suben a 3 s: el
     * paginador y {@code onResume} avisan seguidos y no tiene sentido repetir
     * la consulta al instante.</p>
     */
    protected long enterGuardMs() {
        return DEFAULT_ENTER_GUARD_MS;
    }

    /** Aviso del paginador: la página pasa a estar visible. */
    @Override
    public final void onPageShown() {
        enter();
    }

    /** Aviso de Android: el fragmento vuelve a primer plano. */
    @Override
    public void onResume() {
        super.onResume();
        enter();
    }

    /** La página acaba de entrar en pantalla: recargar aquí sus datos. */
    protected abstract void onPageEnter();

    /** Funde los dos avisos de entrada y aplica la guarda temporal. */
    private void enter() {
        long now = System.currentTimeMillis();
        if (now - lastEnterAt < enterGuardMs()) {
            return;
        }
        lastEnterAt = now;
        com.dsh.albiontracker.data.CaptureKeepAlive.ensure(getActivity());
        onPageEnter();
    }
}

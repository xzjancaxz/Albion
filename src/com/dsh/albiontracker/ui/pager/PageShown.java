package com.dsh.albiontracker.ui.pager;

/**
 * Página que quiere saber cuándo vuelve a estar en pantalla.
 *
 * <p>Las doce páginas viven a la vez dentro del paginador: un fragmento que ya
 * se creó no recibe {@code onResume} al volver a él, así que si los datos
 * cambiaron desde otra pantalla (recibir una orden, vender, importar una copia)
 * seguía enseñando lo viejo hasta reiniciar la app. {@link PagerActivity} avisa
 * a la página que pasa a estar visible y ella decide si recarga.</p>
 */
public interface PageShown {

    /** La página acaba de pasar a ser la visible. */
    void onPageShown();
}

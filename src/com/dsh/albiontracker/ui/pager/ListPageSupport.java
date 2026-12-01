package com.dsh.albiontracker.ui.pager;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.fragment.app.Fragment;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.data.Item;
import com.dsh.albiontracker.data.Repository;
import com.dsh.albiontracker.ui.Dropdown;
import com.dsh.albiontracker.ui.Pager;
import com.dsh.albiontracker.ui.TreePicker;

import java.util.ArrayList;
import java.util.List;

/**
 * Piezas comunes de las páginas con lista grande (Catálogo y Mercado).
 *
 * <p>Las dos páginas tienen la misma armadura: un buscador con espera antes de
 * consultar, una barra de páginas que se monta con {@link Pager}, los campos
 * de tier y encantamiento, el selector jerárquico de categorías y la carga de
 * la lista fija de mercados. Todo eso estaba copiado en las dos y se mantenía
 * a medias; aquí vive una sola vez.</p>
 *
 * <p>Solo se ha movido lo <b>idéntico</b>. La lista en sí (filtros propios,
 * tokens de petición, adaptador y orden) sigue en cada página: sus datos y su
 * ciclo de vida no son iguales y pasarlos por aquí habría añadido más
 * indirección que ahorro.</p>
 *
 * <p>Se pasa el {@link Fragment} en los métodos que necesitan la Activity
 * porque {@code getActivity()} devuelve {@code null} en cuanto la vista deja
 * de servir, y las dos páginas tienen que hacer la misma comprobación.</p>
 */
public final class ListPageSupport {

    /** Espera del buscador antes de consultar (ms). */
    private static final long SEARCH_DEBOUNCE_MS = 250L;

    /** Tiers del catálogo: T1 (objetos de principiante) a T8. */
    private static final int T1 = 1;
    private static final int T8 = 8;

    private ListPageSupport() {
    }

    /** Aviso de que el usuario eligió un valor en un filtro numérico. */
    public interface OnFilterPick {
        void onFilterPick(int value);
    }

    /** Aviso de que el usuario eligió una rama del árbol de categorías. */
    public interface OnTreePicked {
        void onTreePicked(String category, String subcategory, String line, String lineName);
    }

    // ------------------------------------------------------------------
    // Buscador
    // ------------------------------------------------------------------

    /**
     * Engancha el buscador: mientras se escribe, la recarga se aplaza
     * {@value #SEARCH_DEBOUNCE_MS} ms; al confirmar, se hace al momento y se
     * oculta el teclado.
     *
     * <p>La recarga se pide con el mismo {@code Runnable} que usa el aplazado:
     * en las dos páginas ese runnable llama a {@code reloadItems()}, así que el
     * efecto es el mismo que invocarlo directamente y no hace falta un segundo
     * parámetro.</p>
     */
    public static void setupSearch(final Fragment page, EditText input,
                                   final Handler handler, final Runnable searchReload) {
        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence text, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable text) {
                handler.removeCallbacks(searchReload);
                handler.postDelayed(searchReload, SEARCH_DEBOUNCE_MS);
            }
        });
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView view, int actionId, KeyEvent event) {
                if (actionId != EditorInfo.IME_ACTION_SEARCH
                        && actionId != EditorInfo.IME_ACTION_DONE) {
                    return false;
                }
                handler.removeCallbacks(searchReload);
                searchReload.run();
                hideKeyboard(page, view);
                return true;
            }
        });
    }

    /** Texto del buscador sin espacios en los extremos, nunca {@code null}. */
    public static String searchText(TextView input) {
        if (input == null) {
            return "";
        }
        CharSequence text = input.getText();
        return text == null ? "" : text.toString().trim();
    }

    /** Oculta el teclado con el servicio de la Activity (no hay uno propio). */
    private static void hideKeyboard(Fragment page, View view) {
        final Activity activity = page == null ? null : page.getActivity();
        if (view == null || activity == null) {
            return;
        }
        InputMethodManager manager =
                (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (manager != null) {
            manager.hideSoftInputFromWindow(view.getWindowToken(), 0);
        }
    }

    // ------------------------------------------------------------------
    // Paginación
    // ------------------------------------------------------------------

    /**
     * Pinta la barra numerada y la oculta cuando todo cabe en una página.
     *
     * <p>La barra no guarda estado: hay que reconstruirla en cada repintado,
     * por eso este método se llama desde el mismo sitio que repinta la lista.</p>
     */
    public static void updatePager(LinearLayout pagerBar, int page, int totalPages,
                                   Pager.OnPage onPage) {
        if (pagerBar == null) {
            return;
        }
        boolean visible = totalPages > 1;
        pagerBar.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (!visible) {
            return;
        }
        Pager.render(pagerBar, page, totalPages, onPage);
    }

    /** Página acotada a [1, totalPages]; el estado sigue viviendo en la página. */
    public static int clampPage(int page, int totalPages) {
        if (page < 1) {
            return 1;
        }
        return page > totalPages ? totalPages : page;
    }

    // ------------------------------------------------------------------
    // Campos de filtro
    // ------------------------------------------------------------------

    /** Pinta el campo del tier con "Todos" o "T4".."T8". */
    public static void renderTierField(Context context, TextView field, int tierFilter) {
        if (context == null || field == null) {
            return;
        }
        String label = tierFilter == 0
                ? context.getString(R.string.filter_tier_all)
                : context.getString(R.string.filter_tier_value, tierFilter);
        field.setText(context.getString(R.string.filter_tier_field, label));
    }

    /** Pinta el campo del encantamiento con "Todos" o ".0"..".3". */
    public static void renderEnchantField(Context context, TextView field, int enchantFilter) {
        if (context == null || field == null) {
            return;
        }
        String label = enchantFilter < 0
                ? context.getString(R.string.filter_enchant_all)
                : context.getString(R.string.filter_enchant_value, enchantFilter);
        field.setText(context.getString(R.string.filter_enchant_field, label));
    }

    /** "Todo el catálogo" o "Armas › Hacha › Hacha de guerra". */
    public static String treePath(Context context, String category, String subcategory,
                                  String line, String lineLabel) {
        if (category == null) {
            return context.getString(R.string.tree_all_catalog);
        }
        String path = category;
        if (subcategory != null) {
            path = context.getString(R.string.tree_path, path,
                    subcategoryLabel(context, subcategory));
        }
        if (line != null) {
            String label = lineLabel == null || lineLabel.length() == 0 ? line : lineLabel;
            path = context.getString(R.string.tree_path, path, label);
        }
        return path;
    }

    /** Nombre visible de la subcategoría, o su aviso de vacío. */
    public static String subcategoryLabel(Context context, String value) {
        String text = ListRowSupport.safe(value);
        return text.length() == 0 ? context.getString(R.string.tree_no_subcategory) : text;
    }

    /** Menú del tier: "Todos" y T4..T8. */
    public static void showTierMenu(Activity activity, View field, final int current,
                                    final OnFilterPick pick) {
        if (activity == null) {
            return;
        }
        // El catálogo tiene objetos desde T1 (los de principiante) hasta T8.
        String[] items = new String[T8 - T1 + 2];
        items[0] = activity.getString(R.string.filter_tier_all);
        for (int i = 1; i < items.length; i++) {
            items[i] = activity.getString(R.string.filter_tier_value, T1 + i - 1);
        }
        int selected = current < T1 ? 0 : Math.min(T8, current) - T1 + 1;
        Dropdown.attachAndOpen(field, items, selected,
                new Dropdown.OnPick() {
                    @Override
                    public void pick(int index) {
                        int next = index <= 0 ? 0 : T1 + index - 1;
                        if (next == current) {
                            return;
                        }
                        pick.onFilterPick(next);
                    }
                });
    }

    /** Menú del encantamiento: "Todos" y .0 .1 .2 .3 .4 (seis opciones). */
    public static void showEnchantMenu(Activity activity, View field, final int current,
                                       final OnFilterPick pick) {
        if (activity == null) {
            return;
        }
        String[] items = new String[6];
        items[0] = activity.getString(R.string.filter_enchant_all);
        for (int i = 1; i < items.length; i++) {
            items[i] = activity.getString(R.string.filter_enchant_value, i - 1);
        }
        int selected = current < 0 ? 0 : current + 1;
        Dropdown.attachAndOpen(field, items, selected,
                new Dropdown.OnPick() {
                    @Override
                    public void pick(int index) {
                        int next = index <= 0 ? -1 : index - 1;
                        if (next == current) {
                            return;
                        }
                        pick.onFilterPick(next);
                    }
                });
    }

    /**
     * Abre el diálogo jerárquico {@link TreePicker} con la selección actual.
     *
     * <p>Si se elige "Todo el catálogo" el árbol devuelve {@code null} en la
     * categoría y la subcategoría y el tipo dejan de tener sentido; ese
     * vaciado es igual en las dos páginas y por eso se hace aquí, antes de
     * devolver la selección.</p>
     */
    public static void openTreePicker(Activity activity, View anchor, Repository repository,
                                      String category, String subcategory, String line,
                                      String lineName, final OnTreePicked picked) {
        if (activity == null || repository == null) {
            return;
        }
        TreePicker.show(activity, anchor, repository, category, subcategory,
                line, lineName, new TreePicker.OnPick() {
                    @Override
                    public void pick(String nextCategory, String nextSubcategory,
                                     String nextLine, String nextLineName) {
                        if (nextCategory == null) {
                            nextSubcategory = null;
                            nextLine = null;
                            nextLineName = null;
                        }
                        picked.onTreePicked(nextCategory, nextSubcategory, nextLine, nextLineName);
                    }
                });
    }

    // ------------------------------------------------------------------
    // Lista y filas
    // ------------------------------------------------------------------

    /**
     * Muestra la lista o el hueco vacío, nunca los dos.
     *
     * <p>El texto del hueco depende de cada página (cargando, sin resultados,
     * sin precios), pero la alternancia de visibilidad es la misma.</p>
     */
    public static void setEmptyState(View listView, View emptyView, boolean empty) {
        if (listView == null || emptyView == null) {
            return;
        }
        listView.setVisibility(empty ? View.GONE : View.VISIBLE);
        emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
    }

    /** Nombre visible del objeto: el español si la app está en español. */
    public static String displayName(Item item) {
        if (item == null) {
            return "";
        }
        String display = item.localizedName();
        if (display == null || display.length() == 0) {
            display = item.name();
        }
        return display == null ? "" : display;
    }

    /** 0 = todos; si no, el tier 4..8. */
    public static int clampTier(int value) {
        if (value < 1) {
            return 0;
        }
        return value > 8 ? 8 : value;
    }

    /** -1 = todos; si no, el encantamiento 0..4. */
    public static int clampEnchant(int value) {
        if (value < 0) {
            return -1;
        }
        return value > 4 ? 4 : value;
    }

    /**
     * Copia la lista fija de mercados; si algo falla, deja el Mercado Negro.
     *
     * <p>Mercado necesita después ajustar su índice a la lista resultante; esa
     * parte se queda en la página porque depende de su propio estado.</p>
     */
    public static void loadMarketKeys(ArrayList<String> target, Repository repository) {
        if (target == null) {
            return;
        }
        target.clear();
        List<String> loaded = null;
        if (repository != null) {
            try {
                loaded = repository.markets();
            } catch (RuntimeException error) {
                loaded = null;
            }
        }
        if (loaded != null) {
            for (int i = 0; i < loaded.size(); i++) {
                String value = loaded.get(i);
                if (value != null && value.length() > 0) {
                    target.add(value);
                }
            }
        }
        if (target.isEmpty()) {
            target.add(Repository.MARKET_BLACK);
        }
    }
}

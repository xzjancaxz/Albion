package com.dsh.albiontracker.ui;

import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.content.DialogInterface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.fragment.app.Fragment;

import com.dsh.albiontracker.AppLog;
import com.dsh.albiontracker.R;
import com.dsh.albiontracker.data.Repository;

import java.util.List;

/** Página Trades dentro del pager de Datos. */
public final class DataTradesPage extends Fragment
        implements com.dsh.albiontracker.ui.pager.PageShown {

    private static final String[] MARKETS = {"Black Market", "Caerleon", "Bridgewatch",
            "Fort Sterling", "Lymhurst", "Martlock", "Thetford", "Brecilien"};

    private Repository repository;
    private LinearLayout content;
    private LinearLayout listContainer;
    private String kindFilter;
    private String query = "";

    /** Diálogo de alta de trade abierto (se cierra con la vista). */
    private AlertDialog addTradeDialog;

    /** Descarta resultados de consultas ya superadas por un filtro más nuevo. */
    private int renderToken;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle state) {
        // Igual que Captura, Mercado y Catálogo: un panel único que se queda
        // con el resto de la pantalla y desplaza SU contenido.
        LinearLayout root = ClientUi.pageRoot(getActivity());
        LinearLayout card = ClientUi.panel(getActivity(), root);
        int pad = ClientUi.dp(getActivity(), 12);
        card.setPadding(pad, pad, pad, pad);
        ScrollView scroll = new ScrollView(getActivity());
        scroll.setFillViewport(true);
        content = new LinearLayout(getActivity());
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content);
        card.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT));
        repository = new Repository(getActivity());
        render();
        return root;
    }

    @Override
    public void onPageShown() {
        // Las páginas del paginador viven todas a la vez: al volver a esta
        // pestaña no hay onResume, así que los trades nuevos no aparecían.
        render();
    }

    @Override
    public void onDestroyView() {
        // Los pintados y las listas en vuelo quedan descartados antes de soltar
        // la vista: sus resultados ya no pueden tocar esta pantalla, donde
        // getActivity() es null.
        renderToken++;
        if (repository != null) {
            try {
                repository.close();
            } catch (RuntimeException error) {
                AppLog.failure("DataTradesPage", "DataTradesPage#onDestroyView", error);
                // La vista ya se está desmontando: no hay dónde mostrar el aviso.
            }
            repository = null;
        }
        // El diálogo de alta no puede sobrevivir a la vista.
        if (addTradeDialog != null) {
            addTradeDialog.dismiss();
            addTradeDialog = null;
        }
        super.onDestroyView();
    }

    private void render() {
        if (content == null || repository == null) {
            return;
        }
        // Los resúmenes y la lista salen de SQLite: se consultan fuera del
        // hilo principal y la vista se pinta con los datos ya leídos.
        final Repository repo = repository;
        final String filter = kindFilter;
        final String text = query;
        // Token de generación: si el usuario cambia el filtro o escribe mientras
        // la consulta anterior está en vuelo, la respuesta vieja no pisa a la
        // nueva (antes se veían los trades de un filtro con la etiqueta de otro).
        final int token = ++renderToken;
        // El host se toma en el hilo principal, ANTES de lanzar la tarea: dentro
        // del Runnable getActivity() podía ser null o una Activity desmontada.
        final android.app.Activity host = getActivity();
        if (host == null) {
            return;
        }
        content.removeAllViews();
        TextView loading = new TextView(getActivity());
        loading.setText("…");
        loading.setTextSize(15f);
        loading.setGravity(Gravity.CENTER);
        loading.setTextColor(getResources().getColor(R.color.text_muted, null));
        loading.setPadding(0, ClientUi.dp(getActivity(), 24), 0, 0);
        content.addView(loading);
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                final long[] bought;
                final long[] sold;
                final java.util.List<Repository.Trade> trades;
                final boolean hasAny;
                try {
                    bought = repo.tradesSummary("buy");
                    sold = repo.tradesSummary("sell");
                    trades = repo.trades(filter, text);
                    hasAny = repo.tradesSummary(null)[0] > 0;
                } catch (RuntimeException error) {
                    // onDestroyView pudo cerrar la base con la consulta en
                    // vuelo: el resultado ya no interesa y no puede tumbar la app.
                    AppLog.failure("DataTradesPage", "DataTradesPage#render", error);
                    return;
                }
                host.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (token != renderToken || getActivity() == null) {
                            // Llegó tarde: hay otra consulta más nueva en curso.
                            return;
                        }
                        renderWith(host, bought, sold, trades, hasAny);
                    }
                });
            }
        });
    }

    /* Pinta la página con los datos ya leídos en segundo plano. */
    /** Chips de filtro vivos, para actualizarlos sin reconstruir la pantalla. */
    private final java.util.List<TextView> chipViews = new java.util.ArrayList<TextView>();
    private final java.util.List<String> chipValues = new java.util.ArrayList<String>();

    private void renderWith(android.app.Activity activity, long[] bought, long[] sold,
                            java.util.List<Repository.Trade> trades, boolean hasAny) {
        if (content == null) {
            return;
        }
        content.removeAllViews();
        LinearLayout stats = ClientUi.statRow(getActivity(), content);
        ClientUi.statBox(getActivity(), stats, getString(R.string.dt_trades_bought),
                String.valueOf(bought[0]),
                getActivity().getResources().getQuantityString(R.plurals.dt_trades_count,
                        (int) bought[0], bought[0]), "danger");
        ClientUi.statBox(getActivity(), stats, getString(R.string.dt_trades_sold),
                String.valueOf(sold[0]),
                getActivity().getResources().getQuantityString(R.plurals.dt_trades_count,
                        (int) sold[0], sold[0]), "green");

        LinearLayout chips = new LinearLayout(getActivity());
        chips.setPadding(0, ClientUi.dp(getActivity(), 6), 0, ClientUi.dp(getActivity(), 6));
        chipViews.clear();
        chipValues.clear();
        String[][] options = {{null, getString(R.string.dt_trades_filter_all)},
                {"buy", getString(R.string.dt_trades_bought)},
                {"sell", getString(R.string.dt_trades_sold)}};
        for (int i = 0; i < options.length; i++) {
            boolean active = options[i][0] == null
                    ? kindFilter == null : options[i][0].equals(kindFilter);
            TextView chip = new TextView(getActivity());
            chip.setText(options[i][1]);
            chip.setTextSize(13f);
            chip.setGravity(Gravity.CENTER);
            chip.setTypeface(active ? android.graphics.Typeface.DEFAULT_BOLD : null);
            chip.setPadding(ClientUi.dp(getActivity(), 16), ClientUi.dp(getActivity(), 8),
                    ClientUi.dp(getActivity(), 16), ClientUi.dp(getActivity(), 8));
            chip.setBackgroundResource(active
                    ? R.drawable.bg_chip_selected : R.drawable.bg_chip);
            chip.setTextColor(getResources().getColor(
                    active ? R.color.text_primary : R.color.text_secondary, null));
            final String value = options[i][0];
            chipViews.add(chip);
            chipValues.add(value);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    // Solo cambia el filtro: se repintan los chips y la lista.
                    // Antes se llamaba a render(), que reconstruía toda la
                    // pantalla (estadísticas, buscador y botón) y parpadeaba.
                    kindFilter = value;
                    refreshChips();
                    renderList();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = ClientUi.dp(getActivity(), 8);
            chips.addView(chip, lp);
        }
        content.addView(chips);

        LinearLayout searchRow = new LinearLayout(getActivity());
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        searchRow.setBackgroundResource(R.drawable.bg_input);
        int sp = ClientUi.dp(getActivity(), 8);
        searchRow.setPadding(ClientUi.dp(getActivity(), 12), sp, sp, sp);
        searchRow.setMinimumHeight(ClientUi.dp(getActivity(), 44));
        final EditText search = new EditText(getActivity());
        search.setHint(getString(R.string.dt_trades_search_hint));
        search.setText(query);
        search.setSingleLine(true);
        search.setBackground(null);
        // Misma lupa que el buscador del Mercado y del Catálogo.
        android.graphics.drawable.Drawable icon = getResources()
                .getDrawable(android.R.drawable.ic_menu_search, null);
        if (icon != null) {
            icon.setTint(getResources().getColor(R.color.text_muted, null));
            search.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null);
            search.setCompoundDrawablePadding(ClientUi.dp(getActivity(), 8));
        }
        search.setTextSize(14f);
        search.setTextColor(getResources().getColor(R.color.text_primary, null));
        search.setHintTextColor(getResources().getColor(R.color.text_muted, null));
        searchRow.addView(search, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        final TextView clear = new TextView(getActivity());
        clear.setText("✕");
        clear.setTextSize(16f);
        clear.setTextColor(getResources().getColor(R.color.text_muted, null));
        clear.setPadding(ClientUi.dp(getActivity(), 8), ClientUi.dp(getActivity(), 4),
                ClientUi.dp(getActivity(), 8), ClientUi.dp(getActivity(), 4));
        // 48dp de zona pulsable y nombre para el lector de pantalla: el glifo
        // ✕ no se anuncia como una acción legible.
        clear.setContentDescription(getString(R.string.dt_trades_clear_search));
        clear.setGravity(Gravity.CENTER);
        clear.setMinWidth(ClientUi.dp(getActivity(), 48));
        clear.setMinHeight(ClientUi.dp(getActivity(), 48));
        clear.setVisibility(query.length() > 0 ? View.VISIBLE : View.GONE);
        clear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                // Vaciar el campo dispara el vigilante, que actualiza la
                // consulta, la X y repinta la lista una sola vez.
                search.setText("");
            }
        });
        searchRow.addView(clear);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.topMargin = ClientUi.dp(getActivity(), 6);
        content.addView(searchRow, slp);
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(android.text.Editable editable) {
                query = editable.toString().trim();
                clear.setVisibility(query.length() > 0 ? View.VISIBLE : View.GONE);
                renderList();
            }
        });

        TextView add = ClientUi.primary(getActivity(), content,
                getString(R.string.dt_trades_add));
        add.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                addDialog();
            }
        });
        listContainer = new LinearLayout(getActivity());
        listContainer.setOrientation(LinearLayout.VERTICAL);
        content.addView(listContainer);
        renderList();
    }

    /** Repinta el estado activo de los chips sin recrear las vistas. */
    private void refreshChips() {
        for (int i = 0; i < chipViews.size(); i++) {
            String value = chipValues.get(i);
            boolean active = value == null ? kindFilter == null : value.equals(kindFilter);
            TextView chip = chipViews.get(i);
            chip.setBackgroundResource(active
                    ? R.drawable.bg_chip_selected : R.drawable.bg_chip);
            chip.setTypeface(active ? android.graphics.Typeface.DEFAULT_BOLD : null);
            chip.setTextColor(getResources().getColor(
                    active ? R.color.text_primary : R.color.text_secondary, null));
        }
    }

    private void renderList() {
        if (listContainer == null || repository == null) {
            return;
        }
        // La lista también se consulta fuera del hilo principal.
        final Repository repo = repository;
        final String filter = kindFilter;
        final String text = query;
        // Mismo token que render(): una lista (o un repintado completo) más
        // nuevo invalida cualquier consulta anterior que llegue tarde.
        final int token = ++renderToken;
        // Igual que render(): el host se captura en el hilo principal.
        final android.app.Activity host = getActivity();
        if (host == null) {
            return;
        }
        listContainer.removeAllViews();
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                final java.util.List<Repository.Trade> trades;
                final boolean hasAny;
                try {
                    trades = repo.trades(filter, text);
                    hasAny = repo.tradesSummary(null)[0] > 0;
                } catch (RuntimeException error) {
                    // onDestroyView pudo cerrar la base con la consulta en
                    // vuelo: el resultado ya no interesa y no puede tumbar la app.
                    AppLog.failure("DataTradesPage", "DataTradesPage#renderList", error);
                    return;
                }
                host.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        paintList(token, trades, hasAny);
                    }
                });
            }
        });
    }

    private void paintList(int token, java.util.List<Repository.Trade> trades, boolean hasAny) {
        if (token != renderToken) {
            // Llegó tarde: hay otra lista (o un repintado completo) más nueva.
            return;
        }
        android.app.Activity activity = getActivity();
        if (listContainer == null || activity == null || !isAdded()) {
            // onDestroyView ya desmontó la vista: no hay contenedor ni Activity
            // donde pintar (ClientUi con un Activity null lanzaba NPE).
            return;
        }
        listContainer.removeAllViews();
        if (trades.isEmpty()) {
            LinearLayout emptyCard = ClientUi.card(activity, listContainer);
            ClientUi.empty(activity, emptyCard, android.R.drawable.ic_menu_search,
                    hasAny ? getString(R.string.dt_trades_no_match)
                            : getString(R.string.dt_trades_empty),
                    hasAny ? getString(R.string.dt_trades_no_match_hint)
                            : getString(R.string.dt_trades_empty_hint));
            return;
        }
        ClientUi.section(activity, listContainer,
                getString(R.string.dt_trades_movements));
        for (int i = 0; i < trades.size(); i++) {
            final Repository.Trade trade = trades.get(i);
            LinearLayout card = ClientUi.card(getActivity(), listContainer);
            boolean buy = "buy".equals(trade.kind);
            LinearLayout top = new LinearLayout(getActivity());
            TextView name = new TextView(getActivity());
            name.setText(trade.itemName);
            name.setTextSize(15f);
            name.setTextColor(getResources().getColor(R.color.text_primary, null));
            top.addView(name, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            TextView total = new TextView(getActivity());
            total.setText(Ui.money(trade.price * trade.quantity));
            total.setTextSize(15f);
            total.setTextColor(getResources().getColor(
                    buy ? R.color.danger : R.color.green, null));
            top.addView(total);
            card.addView(top);
            ClientUi.body(getActivity(), card,
                    (buy ? getString(R.string.dt_trades_kind_buy)
                            : getString(R.string.dt_trades_kind_sell))
                            + " · " + trade.market + " · " + trade.quantity
                            + " × " + Ui.number(trade.price) + " s");
            TextView remove = new TextView(getActivity());
            remove.setText(getString(R.string.dt_trades_remove));
            remove.setTextSize(12f);
            remove.setTextColor(getResources().getColor(R.color.text_muted, null));
            remove.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    // Escritura en SQLite: fuera del hilo principal.
                    final Repository repo = repository;
                    if (repo == null) {
                        return;
                    }
                    // El host se captura en el hilo principal antes de lanzar.
                    final android.app.Activity host = getActivity();
                    if (host == null) {
                        return;
                    }
                    com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
                        @Override
                        public void run() {
                            // La escritura se protege como en Órdenes y
                            // Almacén: si falla, no se repinta una UI que ya no
                            // coincide con la base (SA3-01).
                            try {
                                repo.removeTrade(trade.id);
                            } catch (RuntimeException error) {
                                AppLog.failure("DataTradesPage",
                                        "DataTradesPage#removeTrade", error);
                                return;
                            }
                            host.runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    if (getActivity() == null) {
                                        return;
                                    }
                                    render();
                                }
                            });
                        }
                    });
                }
            });
            card.addView(remove);
        }
    }

    /** Campo de texto M3 con etiqueta, dentro del formulario del diálogo. */
    private TextInputEditText field(LinearLayout parent, String hint, int inputType) {
        TextInputLayout box = new TextInputLayout(getActivity());
        box.setBoxBackgroundMode(TextInputLayout.BOX_BACKGROUND_OUTLINE);
        box.setBoxBackgroundColor(android.graphics.Color.TRANSPARENT);
        box.setBoxStrokeColor(getResources().getColor(R.color.m3_outline_variant, null));
        box.setBoxStrokeWidth(ClientUi.dp(getActivity(), 1));
        box.setBoxStrokeWidthFocused(ClientUi.dp(getActivity(), 2));
        box.setHintTextColor(android.content.res.ColorStateList.valueOf(
                getResources().getColor(R.color.m3_on_surface_variant, null)));
        box.setHint(hint);
        TextInputEditText input = new TextInputEditText(getActivity());
        input.setInputType(inputType);
        box.addView(input);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = ClientUi.dp(getActivity(), 10);
        parent.addView(box, lp);
        return input;
    }

    private void addDialog() {
        LinearLayout box = new LinearLayout(getActivity());
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = ClientUi.dp(getActivity(), 16);
        box.setPadding(pad, pad, pad, pad);
        final TextInputEditText name = field(box,
                getString(R.string.dt_trades_item_hint),
                android.text.InputType.TYPE_CLASS_TEXT);
        final TextInputEditText price = field(box,
                getString(R.string.dt_trades_price_hint),
                android.text.InputType.TYPE_CLASS_NUMBER);
        final TextInputEditText qty = field(box,
                getString(R.string.dt_trades_qty_hint),
                android.text.InputType.TYPE_CLASS_NUMBER);
        final String[] market = {MARKETS[0]};
        final TextView marketField = new TextView(getActivity());
        marketField.setText(getString(R.string.dt_trades_market_fmt, market[0]) + "  ▾");
        marketField.setTextColor(getResources().getColor(R.color.m3_on_surface, null));
        marketField.setTextSize(14f);
        marketField.setGravity(android.view.Gravity.CENTER_VERTICAL);
        marketField.setMinHeight(ClientUi.dp(getActivity(), 52));
        marketField.setBackgroundResource(R.drawable.bg_input);
        marketField.setPadding(ClientUi.dp(getActivity(), 14), 0,
                ClientUi.dp(getActivity(), 14), 0);
        LinearLayout.LayoutParams marketParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        marketParams.topMargin = ClientUi.dp(getActivity(), 10);
        box.addView(marketField, marketParams);
        final TextView marketView = marketField;
        // Detalle 5: dentro de este diálogo el desplegable se abría encima del
        // formulario (tapaba el título y se cortaba). Un selector modal de una
        // sola elección se ve entero y no tapa nada: se toca "Mercado", sale la
        // lista y al elegir se cierra.
        marketField.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                int selected = 0;
                for (int i = 0; i < MARKETS.length; i++) {
                    if (MARKETS[i].equals(market[0])) {
                        selected = i;
                        break;
                    }
                }
                new MaterialAlertDialogBuilder(getActivity())
                        .setTitle(getString(R.string.dt_trades_market_title))
                        .setSingleChoiceItems(MARKETS, selected,
                                new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface picker, int which) {
                                        market[0] = MARKETS[which];
                                        marketView.setText(getString(
                                                R.string.dt_trades_market_fmt, market[0]));
                                        picker.dismiss();
                                    }
                                })
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
            }
        });
        final boolean[] buy = {true};
        final MaterialButton kind = new MaterialButton(getActivity(), null,
                com.google.android.material.R.attr.materialButtonTonalStyle);
        kind.setAllCaps(false);
        kind.setTextSize(13f);
        LinearLayout.LayoutParams kindParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        kindParams.topMargin = ClientUi.dp(getActivity(), 10);
        kind.setText(getString(R.string.dt_trades_type_fmt,
                getString(R.string.dt_trades_kind_buy)));
        kind.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                buy[0] = !buy[0];
                kind.setText(buy[0]
                        ? getString(R.string.dt_trades_type_fmt,
                                getString(R.string.dt_trades_kind_buy))
                        : getString(R.string.dt_trades_type_fmt,
                                getString(R.string.dt_trades_kind_sell)));
            }
        });
        box.addView(kind, kindParams);
        final AlertDialog dialog = new MaterialAlertDialogBuilder(getActivity())
                .setTitle(getString(R.string.dt_trades_new))
                .setView(box)
                .setPositiveButton(android.R.string.ok, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        addTradeDialog = dialog;
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface ignored) {
                if (addTradeDialog == dialog) {
                    addTradeDialog = null;
                }
            }
        });
        // El botón por defecto cierra el diálogo aunque la validación falle y
        // se pierde lo escrito. Se sustituye para validar antes de cerrar.
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface ignored) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                        .setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        String item = name.getText().toString().trim();
                        // El mismo parser de importes que el resto de la app:
                        // "1,5" se rechaza en vez de guardarse como 15.
                        long unit = Ui.parseSilver(price.getText().toString());
                        if (item.length() == 0 || unit <= 0L) {
                            Ui.toast(getActivity(),
                                    getString(R.string.dt_trades_need_item_price));
                            return;
                        }
                        long rawCount = Ui.parseSilver(qty.getText().toString());
                        if (rawCount <= 0L) {
                            // Cantidad vacía, no numérica o 0: parseSilver
                            // devuelve -1/0 y antes se guardaba un 1 en
                            // silencio. Ahora se avisa y no se guarda nada.
                            Ui.toast(getActivity(),
                                    getString(R.string.orders_err_requested));
                            return;
                        }
                        final int count = (int) Math.min(Integer.MAX_VALUE, rawCount);
                        final String tradeItem = item;
                        final String tradeMarket = market[0];
                        final String tradeKind = buy[0] ? "buy" : "sell";
                        final Repository repo = repository;
                        if (repo == null) {
                            return;
                        }
                        // El host se captura antes de lanzar la tarea de datos.
                        final android.app.Activity host = getActivity();
                        if (host == null) {
                            return;
                        }
                        // Alta en SQLite: fuera del hilo principal.
                        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
                            @Override
                            public void run() {
                                // Igual que el borrado: error registrado y sin
                                // volver a pintar una lista que no cambió.
                                try {
                                    repo.addTrade(null, tradeItem, tradeMarket, tradeKind,
                                            unit, count);
                                } catch (RuntimeException error) {
                                    AppLog.failure("DataTradesPage",
                                            "DataTradesPage#addTrade", error);
                                    return;
                                }
                                host.runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (getActivity() == null) {
                                            return;
                                        }
                                        render();
                                    }
                                });
                            }
                        });
                        dialog.dismiss();
                    }
                });
            }
        });
        dialog.show();
    }

    private static long parse(String text) {
        try {
            return Long.parseLong(text.trim());
        } catch (NumberFormatException error) {
            return 0L;
        }
    }
}

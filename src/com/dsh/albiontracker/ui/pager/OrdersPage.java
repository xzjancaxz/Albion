package com.dsh.albiontracker.ui.pager;

import com.dsh.albiontracker.AppLog;

import android.app.Activity;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import android.widget.TextView;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.data.Operation;
import com.dsh.albiontracker.data.OrderCycle;
import com.dsh.albiontracker.data.Repository;
import com.dsh.albiontracker.ui.ChoiceSheet;
import com.dsh.albiontracker.ui.Icons;
import com.dsh.albiontracker.ui.NewOrderActivity;
import com.dsh.albiontracker.ui.Ui;
import com.google.android.material.button.MaterialButtonToggleGroup;

import java.util.ArrayList;
import java.util.List;

/**
 * Página Órdenes dentro del {@link PagerActivity} (9.4.0).
 *
 * <p>Tiene el segmentado <b>Compras | Ventas</b> y la acción <b>Nueva</b>. Compras enseña las
 * órdenes de compra abiertas ({@code orders.status='open'}) y Ventas las
 * órdenes de venta en cualquiera de sus estados (abiertas, completadas y
 * canceladas). «Nueva» abre {@link NewOrderActivity}.</p>
 *
 * <p>La fila copia la de la app instalada: icono, nombre con su etiqueta
 * {@code qN}, «item_id · calidad · ciudad · precio c/u», el importe total con
 * su impuesto (o su tasa, en las órdenes de venta), «Llenadas/Vendidas x de y»
 * con el porcentaje al lado y las acciones solo en las órdenes abiertas:
 * «Recibir N», «Modificar» y «Cancelar» (o «Cancelar oferta»). Las cerradas
 * enseñan su estado en el hueco de las acciones.</p>
 *
 * <p>Modificar y Recibir son dos diálogos distintos, como en la 9.4.0:
 * modificar pide precio y cantidad; recibir solo la cantidad pendiente, con su
 * máximo. El ciclo de vida vive en el repositorio: publicar cobra la tasa,
 * modificar cobra la modificación completa sobre el valor nuevo y cancelar
 * cierra la fila sin borrarla. La página solo pide la operación y refresca;
 * nunca toca SQLite desde el hilo principal.</p>
 *
 * <p>La barra {@code appbar} del layout se oculta porque el pager ya pinta la
 * suya (igual que {@link SettingsPage}). Los diálogos usan la Activity como
 * contexto y el {@code Repository} propio de la página se cierra en
 * {@link #onDestroyView}.</p>
 */
public class OrdersPage extends BasePage {

    /** Resolución de descarga del icono de fila (40dp). */
    private static final int ICON_PX = 96;

    /** Pestaña de órdenes de compra. */
    private static final int TAB_BUY = 0;
    /** Pestaña de órdenes de venta. */
    private static final int TAB_SELL = 1;

    private Repository repository;
    /** Raíz de la página: los snackbars se muestran sobre ella. */
    private View pageRoot;
    private RecyclerView listView;
    private View emptyView;
    private TextView emptyText;
    private TextView countView;
    private TextView noteView;
    private View filterRow;
    private TextView filterValue;
    private MaterialButtonToggleGroup tabsGroup;
    private Button tabBuy;
    private Button tabSell;
    private Button newButton;
    private OrderAdapter adapter;

    /** Claves canónicas de mercado, en el orden de {@link Repository#markets()}. */
    private String[] marketKeys = new String[0];
    /** Nombres visibles de {@link #marketKeys}, en el mismo orden. */
    private String[] markets;
    /** Opciones del filtro: «Todos» + {@link #markets}. */
    private String[] filterOptions;
    private String[] qualities;
    /** null = todos los mercados. */
    private String currentMarket;

    /** Descarta respuestas antiguas cuando el filtro o la pestaña cambian. */
    private int reloadToken;
    /** Pestaña activa: {@link #TAB_BUY} o {@link #TAB_SELL}. */
    private int tab = TAB_BUY;

    /** Diálogo de una orden abierto (se cierra con la vista). */
    private AlertDialog orderDialog;

    /** Confirmación de cancelación abierta (se cierra con la vista). */
    private AlertDialog confirmDialog;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        final View root = inflater.inflate(R.layout.activity_orders, container, false);
        pageRoot = root;

        // El pager ya pinta la barra superior de la app: la del layout sobra.
        ListRowSupport.hideAppbar(root);
        // En horizontal la cabecera se come la altura y la lista queda a 0dp:
        // con la página baja, la columna entera pasa a desplazarse.
        com.dsh.albiontracker.ui.AdaptivePanes.watchLowHeight(
                root, R.id.orders_header, R.id.orders_results);

        final Activity activity = getActivity();
        if (activity == null) {
            return root;
        }
        repository = new Repository(activity);
        // Mercados del repositorio (incluye Mercado Negro y Caerleon), no la
        // lista fija de seis ciudades: esos lotes solo se veían con "Todos".
        loadMarketOptions();
        qualities = getResources().getStringArray(R.array.qualities);

        listView = (RecyclerView) root.findViewById(R.id.orders_list);
        listView.setLayoutManager(new LinearLayoutManager(getActivity()));
        emptyView = root.findViewById(R.id.orders_empty);
        emptyText = (TextView) root.findViewById(R.id.orders_empty_text);
        countView = (TextView) root.findViewById(R.id.orders_count);
        noteView = (TextView) root.findViewById(R.id.orders_note);
        filterRow = root.findViewById(R.id.orders_filter);
        filterValue = (TextView) root.findViewById(R.id.orders_filter_value);
        tabsGroup = (MaterialButtonToggleGroup) root.findViewById(R.id.orders_tabs_group);
        tabBuy = (Button) root.findViewById(R.id.orders_tab_buy);
        tabSell = (Button) root.findViewById(R.id.orders_tab_sell);
        newButton = (Button) root.findViewById(R.id.orders_new);

        filterOptions = ListRowSupport.withAllLabel(activity, markets);
        updateFilterLabel();
        if (filterRow != null) {
            filterRow.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    showMarketMenu(view);
                }
            });
        }

        if (newButton != null) {
            // orders_new conserva el espacio que separa «Órdenes Nueva»; como
            // chip va sin él (la instalada dice «Nueva»).
            newButton.setText(getString(R.string.orders_new).trim());
            newButton.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    final Activity host = getActivity();
                    if (host != null) {
                        host.startActivity(new Intent(host, NewOrderActivity.class));
                    }
                }
            });
        }

        // Acción del estado vacío: la maqueta pide un botón «Nueva» que abra
        // el alta de orden, sin depender del chip de la cabecera.
        final View emptyAction = root.findViewById(R.id.orders_empty_action);
        if (emptyAction != null) {
            emptyAction.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    final Activity host = getActivity();
                    if (host != null) {
                        host.startActivity(new Intent(host, NewOrderActivity.class));
                    }
                }
            });
        }

        adapter = new OrderAdapter();
        listView.setAdapter(adapter);
        // RecyclerView no tiene setEmptyView: se alternan a mano.
        listView.setVisibility(emptyView != null && adapter.getItemCount() == 0
                ? View.GONE : View.VISIBLE);
        // Pinta el segmentado y el texto de ayuda sin lanzar todavía la
        // consulta: onPageEnter() es quien carga la lista al entrar. El
        // escuchador se engancha después de marcar la pestaña inicial para no
        // provocar una carga extra al crear la vista.
        applyTab(TAB_BUY, false);
        if (tabsGroup != null) {
            tabsGroup.addOnButtonCheckedListener(
                    new MaterialButtonToggleGroup.OnButtonCheckedListener() {
                        @Override
                        public void onButtonChecked(MaterialButtonToggleGroup source,
                                                    int checkedId, boolean isChecked) {
                            if (!isChecked) {
                                return;
                            }
                            applyTab(checkedId == R.id.orders_tab_sell
                                    ? TAB_SELL : TAB_BUY, true);
                        }
                    });
        }
        return root;
    }

    @Override
    public void onDestroyView() {
        if (repository != null) {
            try {
                repository.close();
            } catch (RuntimeException error) {
                AppLog.failure("OrdersPage", "OrdersPage#onDestroyView", error);
                // La vista ya no está: no hay dónde mostrar el aviso.
            }
            repository = null;
        }
        // Los diálogos de la orden no pueden sobrevivir a la vista.
        if (orderDialog != null) {
            orderDialog.dismiss();
            orderDialog = null;
        }
        if (confirmDialog != null) {
            confirmDialog.dismiss();
            confirmDialog = null;
        }
        listView = null;
        emptyView = null;
        emptyText = null;
        countView = null;
        noteView = null;
        filterRow = null;
        filterValue = null;
        tabsGroup = null;
        tabBuy = null;
        tabSell = null;
        newButton = null;
        filterOptions = null;
        pageRoot = null;
        adapter = null;
        super.onDestroyView();
    }

    // ------------------------------------------------------------------
    // Pestañas y carga de la lista
    // ------------------------------------------------------------------

    /** Cambia de pestaña, actualiza el segmentado/ayuda y (opcionalmente) recarga. */
    private void applyTab(int next, boolean load) {
        tab = next == TAB_SELL ? TAB_SELL : TAB_BUY;
        if (tabsGroup != null) {
            int target = tab == TAB_BUY ? R.id.orders_tab_buy : R.id.orders_tab_sell;
            if (tabsGroup.getCheckedButtonId() != target) {
                tabsGroup.check(target);
            }
        }
        if (noteView != null) {
            noteView.setText(tab == TAB_BUY
                    ? R.string.ord_note_buy : R.string.ord_note_sell);
        }
        if (emptyText != null) {
            emptyText.setText(tab == TAB_BUY
                    ? R.string.ord_empty_buy : R.string.ord_empty_sell);
        }
        if (load) {
            reload();
        }
    }

    /** Texto del filtro: "Todos" o el mercado activo. */
    private void updateFilterLabel() {
        if (filterValue == null) {
            return;
        }
        filterValue.setText(currentMarket == null
                ? getString(R.string.all) : marketLabel(currentMarket));
    }

    /** Abre el menú de mercado como hoja inferior, sin buscador. */
    private void showMarketMenu(View field) {
        if (filterOptions == null || filterOptions.length == 0) {
            return;
        }
        ChoiceSheet.show(field, R.string.orders_filter_label, filterOptions, null,
                marketFilterIndex(), new ChoiceSheet.OnPick() {
                    @Override
                    public void pick(int index) {
                        String next = index <= 0 || index > marketKeys.length
                                ? null : marketKeys[index - 1];
                        if (next == null ? currentMarket == null
                                : next.equals(currentMarket)) {
                            return;
                        }
                        currentMarket = next;
                        updateFilterLabel();
                        reload();
                    }
                });
    }

    /** Índice de «Todos»/mercado activo dentro de {@link #filterOptions}. */
    private int marketFilterIndex() {
        if (currentMarket == null || marketKeys == null) {
            return 0;
        }
        for (int i = 0; i < marketKeys.length; i++) {
            if (currentMarket.equals(marketKeys[i])) {
                return i + 1;
            }
        }
        return 0;
    }

    /**
     * Ciudades del selector desde {@code R.array.markets}: las siete de
     * almacenamiento, sin Mercado Negro.
     */
    private void loadMarketOptions() {
        marketKeys = getResources().getStringArray(R.array.markets);
        markets = new String[marketKeys.length];
        for (int i = 0; i < marketKeys.length; i++) {
            markets[i] = marketLabel(marketKeys[i]);
        }
    }

    /** Nombre visible del mercado: traduce el Mercado Negro, el resto se mantiene. */
    private String marketLabel(String key) {
        if (key == null) {
            return null;
        }
        if (Repository.MARKET_BLACK.equals(key)) {
            return getString(R.string.market_black);
        }
        return key;
    }

    /** Al volver a esta página, la lista se relee (pudieron cambiar órdenes). */
    @Override
    protected void onPageEnter() {
        reload();
    }

    private void reload() {
        final Repository repo = repository;
        final Activity activity = getActivity();
        if (repo == null || activity == null) {
            return;
        }
        final String market = currentMarket;
        final int currentTab = tab;
        final int token = reloadToken + 1;
        reloadToken = token;
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                final ArrayList<Operation> computed = new ArrayList<Operation>();
                try {
                    List<Operation> operations = currentTab == TAB_SELL
                            ? repo.listSellOrderOperations(market)
                            : repo.listOpenOrderOperations(market);
                    if (operations != null) {
                        for (int i = 0; i < operations.size(); i++) {
                            Operation operation = operations.get(i);
                            if (operation != null) {
                                computed.add(operation);
                            }
                        }
                    }
                } catch (RuntimeException error) {
                    ListRowSupport.toastStorage(OrdersPage.this);
                    return;
                }
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!ListRowSupport.alive(OrdersPage.this) || token != reloadToken) {
                            return;
                        }
                        final OrderAdapter current = adapter;
                        if (current == null || countView == null) {
                            return;
                        }
                        current.setData(computed);
                        int open = current.openCount();
                        countView.setText(getString(currentTab == TAB_SELL
                                ? R.string.ord_summary_sell : R.string.ord_summary_buy, open));
                        if (emptyView != null) {
                            emptyView.setVisibility(current.getItemCount() == 0
                                    ? View.VISIBLE : View.GONE);
                        }
                        if (listView != null) {
                            listView.setVisibility(current.getItemCount() == 0
                                    ? View.GONE : View.VISIBLE);
                        }
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------------
    // Diálogo «Modificar orden»: precio y cantidad
    // ------------------------------------------------------------------

    private void showModifyDialog(final Operation order) {
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        final View content = LayoutInflater.from(activity)
                .inflate(R.layout.dialog_order, null);

        final EditText priceInput = (EditText) content.findViewById(R.id.dlg_price);
        final EditText requestedInput = (EditText) content.findViewById(R.id.dlg_qty);
        final TextView totalValue = (TextView) content.findViewById(R.id.dlg_total_value);
        final TextView feeValue = (TextView) content.findViewById(R.id.dlg_fee_value);
        final TextView support = (TextView) content.findViewById(R.id.dlg_support);
        final TextView cancelButton = (TextView) content.findViewById(R.id.dlg_cancel);
        final Button saveButton = (Button) content.findViewById(R.id.dlg_save);

        support.setText(getString(R.string.ord_modify_support,
                order.itemName, order.quality,
                ListRowSupport.safe(marketLabel(order.market))));

        // Atajos calculados sobre el precio actual de la orden (redondeo al sol).
        final long[] chipPrices = {
                OrderCycle.percentPrice(order.unitPrice, 95),
                order.unitPrice,
                OrderCycle.percentPrice(order.unitPrice, 105)
        };
        final TextView[] priceChips = {
                (TextView) content.findViewById(R.id.dlg_price_low),
                (TextView) content.findViewById(R.id.dlg_price_current),
                (TextView) content.findViewById(R.id.dlg_price_high)
        };

        FormKit.setValue(priceInput, order.unitPrice);
        FormKit.setValue(requestedInput, order.target);

        final AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setView(content)
                .create();
        orderDialog = dialog;
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                if (orderDialog == dialog) {
                    orderDialog = null;
                }
            }
        });

        FormKit.OnAmount refresh = new FormKit.OnAmount() {
            @Override
            public void changed(long value) {
                refreshModifySummary(priceInput, requestedInput, totalValue, feeValue,
                        priceChips, chipPrices);
            }
        };
        FormKit.watch(priceInput, refresh);
        FormKit.watch(requestedInput, refresh);
        FormKit.stepper(priceInput, content.findViewById(R.id.dlg_price_minus),
                content.findViewById(R.id.dlg_price_plus), 1L, 1L, FormKit.MAX_AMOUNT);
        FormKit.stepper(requestedInput, content.findViewById(R.id.dlg_qty_minus),
                content.findViewById(R.id.dlg_qty_plus), 1L, 1L, Integer.MAX_VALUE);

        priceChips[0].setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                FormKit.setValue(priceInput, chipPrices[0]);
            }
        });
        priceChips[1].setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                FormKit.setValue(priceInput, chipPrices[1]);
            }
        });
        priceChips[2].setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                FormKit.setValue(priceInput, chipPrices[2]);
            }
        });
        cancelButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                dialog.dismiss();
            }
        });
        saveButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                modifyOrder(dialog, order, priceInput, requestedInput,
                        saveButton, cancelButton);
            }
        });

        refreshModifySummary(priceInput, requestedInput, totalValue, feeValue,
                priceChips, chipPrices);
        dialog.show();
    }

    /**
     * Pinta el resumen en vivo: total = precio × cantidad y tasa de
     * modificación = 2,5 % de ese total. Se llama en cada cambio del teclado,
     * de los botones − / + y de los chips, sin cerrar el diálogo.
     */
    private void refreshModifySummary(EditText priceInput, EditText requestedInput,
                                      TextView totalValue, TextView feeValue,
                                      TextView[] chips, long[] chipPrices) {
        long price = FormKit.value(priceInput);
        long quantity = FormKit.value(requestedInput);
        long safePrice = price < 0L ? 0L : price;
        long safeQuantity = quantity < 0L ? 0L : quantity;
        if (safeQuantity > Integer.MAX_VALUE) {
            safeQuantity = Integer.MAX_VALUE;
        }
        int units = (int) safeQuantity;
        if (totalValue != null) {
            totalValue.setText(Ui.money(OrderCycle.total(units, safePrice)));
        }
        if (feeValue != null) {
            feeValue.setText(Ui.money(OrderCycle.fee(units, safePrice)));
        }
        FormKit.markChips(chips, chipPrices, safePrice);
    }

    /**
     * Guarda la modificación: precio y/o cantidad. El repositorio cobra la
     * tasa completa del valor nuevo (2,5 %) y la acumula en {@code fee_paid}.
     */
    private void modifyOrder(final AlertDialog dialog, final Operation order,
                             EditText priceInput, EditText requestedInput,
                             final Button saveButton, final View cancelButton) {
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        final long price = ListRowSupport.parseAmount(priceInput);
        if (price <= 0L) {
            Ui.toast(activity, R.string.orders_err_price);
            return;
        }
        final long requested = ListRowSupport.parseAmount(requestedInput);
        if (requested <= 0L || requested > Integer.MAX_VALUE) {
            Ui.toast(activity, R.string.ord_err_qty);
            return;
        }
        if (requested < order.filled) {
            Ui.toast(activity, R.string.orders_err_below_received);
            return;
        }
        if (price == order.unitPrice && requested == order.target) {
            // Sin cambios no hay modificación ni cargo nuevo.
            dialog.dismiss();
            return;
        }

        final Repository repo = repository;
        if (repo == null) {
            Ui.toast(activity, R.string.err_storage);
            return;
        }
        setBusy(saveButton, cancelButton, true);
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                long fee;
                try {
                    fee = repo.modifyOrder(order.id, price, (int) requested);
                } catch (RuntimeException error) {
                    fee = -1L;
                }
                final long charged = fee;
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!ListRowSupport.alive(OrdersPage.this)) {
                            return;
                        }
                        if (charged >= 0L) {
                            dialog.dismiss();
                            Ui.snackbar(pageRoot, R.string.orders_saved, 0, null);
                            reload();
                        } else {
                            setBusy(saveButton, cancelButton, false);
                            Ui.toast(activity, R.string.err_storage);
                        }
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------------
    // Diálogo «Recibir unidades»: solo la cantidad pendiente
    // ------------------------------------------------------------------

    private void showReceiveDialog(final Operation order) {
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        final int remaining = Math.max(0, order.target - order.filled);
        if (remaining <= 0) {
            // Ya no queda nada por recibir: la fila no ofrece «Recibir N».
            return;
        }
        final View content = LayoutInflater.from(activity)
                .inflate(R.layout.dialog_order_receive, null);

        final EditText quantityInput =
                (EditText) content.findViewById(R.id.dlg_receive_qty);
        final TextView support = (TextView) content.findViewById(R.id.dlg_receive_support);
        final TextView unitsValue = (TextView) content.findViewById(R.id.dlg_receive_units);
        final TextView costValue = (TextView) content.findViewById(R.id.dlg_receive_cost);
        final TextView cancelButton =
                (TextView) content.findViewById(R.id.dlg_receive_cancel);
        final Button receiveButton = (Button) content.findViewById(R.id.dlg_receive_ok);
        final TextView oneChip = (TextView) content.findViewById(R.id.dlg_receive_one);
        final TextView threeChip = (TextView) content.findViewById(R.id.dlg_receive_three);
        final TextView allChip = (TextView) content.findViewById(R.id.dlg_receive_all);

        support.setText(getString(R.string.ord_receive_support, remaining,
                ListRowSupport.safe(marketLabel(order.market))));
        allChip.setText(getString(R.string.qty_chip_all, remaining));
        // Los atajos que no aportan (1 con un pendiente, 3 con dos) se ocultan.
        oneChip.setVisibility(remaining > 1 ? View.VISIBLE : View.GONE);
        threeChip.setVisibility(remaining >= 3 ? View.VISIBLE : View.GONE);

        final long[] chipValues = {1L, 3L, remaining};
        final TextView[] quantityChips = {oneChip, threeChip, allChip};

        // Precargado con lo pendiente y con ese mismo tope, como la 9.4.0.
        FormKit.setValue(quantityInput, remaining);
        quantityInput.setHint(getString(R.string.ord_receive_hint, remaining));

        final AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setView(content)
                .create();
        orderDialog = dialog;
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                if (orderDialog == dialog) {
                    orderDialog = null;
                }
            }
        });

        FormKit.OnAmount refresh = new FormKit.OnAmount() {
            @Override
            public void changed(long value) {
                refreshReceiveSummary(quantityInput, remaining, order, receiveButton,
                        unitsValue, costValue, quantityChips, chipValues);
            }
        };
        FormKit.watch(quantityInput, refresh);
        FormKit.stepper(quantityInput, content.findViewById(R.id.dlg_receive_minus),
                content.findViewById(R.id.dlg_receive_plus), 1L, 1L, remaining);

        oneChip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                FormKit.setValue(quantityInput, 1L);
            }
        });
        threeChip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                FormKit.setValue(quantityInput, 3L);
            }
        });
        allChip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                FormKit.setValue(quantityInput, remaining);
            }
        });
        cancelButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                dialog.dismiss();
            }
        });
        receiveButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                receiveOrder(dialog, order, quantityInput, remaining,
                        receiveButton, cancelButton);
            }
        });

        refreshReceiveSummary(quantityInput, remaining, order, receiveButton,
                unitsValue, costValue, quantityChips, chipValues);
        dialog.show();
    }

    /**
     * Resumen y botón en vivo de «Recibir»: cuántas entran al Almacén, a qué
     * coste unitario y el texto «Recibir N» con la cantidad elegida.
     */
    private void refreshReceiveSummary(EditText quantityInput, int remaining,
                                       Operation order, Button receiveButton,
                                       TextView unitsValue, TextView costValue,
                                       TextView[] chips, long[] chipValues) {
        long quantity = FormKit.value(quantityInput);
        long safe = quantity < 0L ? 0L : quantity;
        if (safe > remaining) {
            safe = remaining;
        }
        if (unitsValue != null) {
            unitsValue.setText(getString(R.string.qty_units, safe));
        }
        if (costValue != null) {
            costValue.setText(Ui.money(order.unitPrice));
        }
        if (receiveButton != null) {
            boolean valid = quantity >= 1L && quantity <= remaining;
            receiveButton.setText(valid
                    ? getString(R.string.ord_receive_btn, safe)
                    : getString(R.string.ord_receive_btn_plain));
        }
        FormKit.markChips(chips, chipValues, quantity);
    }

    private void receiveOrder(final AlertDialog dialog, final Operation order,
                              EditText quantityInput, int remaining,
                              final Button receiveButton, final View cancelButton) {
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        final long quantity = ListRowSupport.parseAmount(quantityInput);
        if (quantity <= 0L || quantity > remaining) {
            Ui.toast(activity, R.string.ord_err_qty);
            return;
        }
        final Repository repo = repository;
        if (repo == null) {
            Ui.toast(activity, R.string.err_storage);
            return;
        }
        final int units = (int) quantity;
        setBusy(receiveButton, cancelButton, true);
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                boolean ok;
                try {
                    repo.receive(order.id, units);
                    ok = true;
                } catch (RuntimeException error) {
                    ok = false;
                }
                final boolean success = ok;
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!ListRowSupport.alive(OrdersPage.this)) {
                            return;
                        }
                        if (success) {
                            dialog.dismiss();
                            Ui.snackbar(pageRoot, R.string.orders_received_ok, 0, null);
                            reload();
                        } else {
                            setBusy(receiveButton, cancelButton, false);
                            Ui.toast(activity, R.string.err_storage);
                        }
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------------
    // Cancelación
    // ------------------------------------------------------------------

    /**
     * Pide confirmación antes de cancelar. La orden no se borra: queda
     * {@code cancelled} con {@code fee_lost = fee_paid} para Operaciones.
     *
     * <p>La maqueta pide una confirmación destructiva: icono de aviso, los
     * textos legales de siempre como apoyo, lo que vuelve al Almacén, la tasa
     * que se pierde y el botón de cancelar separado del «Volver».</p>
     */
    private void confirmCancelBuyOrder(final Operation order) {
        showCancelDialog(order, false);
    }

    /**
     * Orden de venta abierta: cancelar la oferta y devolver las unidades no
     * vendidas al Almacén con su coste original.
     */
    private void confirmCancelSellOrder(final Operation order) {
        showCancelDialog(order, true);
    }

    private void showCancelDialog(final Operation order, final boolean sell) {
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        final View content = LayoutInflater.from(activity)
                .inflate(R.layout.dialog_cancel_confirm, null);
        final TextView title = (TextView) content.findViewById(R.id.dlg_cancel_title);
        final TextView support = (TextView) content.findViewById(R.id.dlg_cancel_support);
        final TextView unitsLabel =
                (TextView) content.findViewById(R.id.dlg_cancel_units_label);
        final TextView unitsValue =
                (TextView) content.findViewById(R.id.dlg_cancel_units_value);
        final TextView feeValue = (TextView) content.findViewById(R.id.dlg_cancel_fee_value);
        final TextView backButton = (TextView) content.findViewById(R.id.dlg_cancel_back);
        final TextView actionButton =
                (TextView) content.findViewById(R.id.dlg_cancel_action);

        title.setText(sell
                ? R.string.ord_cancel_sell_title : R.string.ord_cancel_title);
        // Se mantienen los textos legales aprobados de la 9.4.0.
        support.setText(sell
                ? R.string.ord_cancel_sell_message : R.string.ord_cancel_message);
        unitsLabel.setText(sell
                ? R.string.ord_cancel_units_back : R.string.ord_cancel_units_kept);
        int units = sell
                ? OrderCycle.unsoldUnits(order.target, order.filled) : order.filled;
        unitsValue.setText(getString(R.string.qty_units, units));
        feeValue.setText(Ui.money(OrderCycle.lossOnCancel(order.tax)));
        actionButton.setText(sell
                ? R.string.ord_cancel_offer : R.string.ord_cancel_order_action);

        final AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setView(content)
                .create();
        confirmDialog = dialog;
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                if (confirmDialog == dialog) {
                    confirmDialog = null;
                }
            }
        });
        backButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                dialog.dismiss();
            }
        });
        actionButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                dialog.dismiss();
                if (sell) {
                    cancelSellOrder(order);
                } else {
                    cancelBuyOrder(order);
                }
            }
        });
        dialog.show();
    }

    private void cancelBuyOrder(final Operation order) {
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        final Repository repo = repository;
        if (repo == null) {
            Ui.toast(activity, R.string.err_storage);
            return;
        }
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                boolean ok;
                try {
                    repo.cancelOrder(order.id);
                    ok = true;
                } catch (RuntimeException error) {
                    ok = false;
                }
                final boolean success = ok;
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!ListRowSupport.alive(OrdersPage.this)) {
                            return;
                        }
                        if (success) {
                            Ui.snackbar(pageRoot, R.string.ord_cancelled, 0, null);
                            reload();
                        } else {
                            Ui.toast(activity, R.string.err_storage);
                        }
                    }
                });
            }
        });
    }

    private void cancelSellOrder(final Operation order) {
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        final Repository repo = repository;
        if (repo == null) {
            Ui.toast(activity, R.string.err_storage);
            return;
        }
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                boolean ok;
                try {
                    repo.cancelSellOrder(order.id);
                    ok = true;
                } catch (RuntimeException error) {
                    ok = false;
                }
                final boolean success = ok;
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!ListRowSupport.alive(OrdersPage.this)) {
                            return;
                        }
                        if (success) {
                            Ui.snackbar(pageRoot, R.string.ord_offer_cancelled, 0, null);
                            reload();
                        } else {
                            Ui.toast(activity, R.string.err_storage);
                        }
                    }
                });
            }
        });
    }

    /** Deshabilita los dos botones mientras hay una operación de E/S en curso. */
    private static void setBusy(View first, View second, boolean busy) {
        if (first != null) {
            first.setEnabled(!busy);
        }
        if (second != null) {
            second.setEnabled(!busy);
        }
    }

    // ------------------------------------------------------------------
    // Fila y adaptador
    // ------------------------------------------------------------------

    private final class OrderAdapter extends RecyclerView.Adapter<OrderHolder> {

        private final List<Operation> items = new ArrayList<Operation>();
        private final LayoutInflater inflater;

        OrderAdapter() {
            inflater = LayoutInflater.from(getActivity());
        }

        void setData(List<Operation> data) {
            items.clear();
            if (data != null) {
                items.addAll(data);
            }
            notifyDataSetChanged();
        }

        /** Filas abiertas: es lo que cuenta el resumen «Abiertas: n». */
        int openCount() {
            int open = 0;
            for (int i = 0; i < items.size(); i++) {
                if (OrderCycle.STATUS_OPEN.equals(items.get(i).status)) {
                    open++;
                }
            }
            return open;
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        @Override
        public OrderHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            View view = inflater.inflate(R.layout.row_order, parent, false);
            return new OrderHolder(view);
        }

        @Override
        public long getItemId(int position) {
            return items.get(position).id;
        }

        @Override
        public void onBindViewHolder(OrderHolder holder, int position) {
            final Operation operation = items.get(position);

            Icons.load(holder.icon, operation.itemId, ICON_PX, operation.quality);
            holder.title.setText(operation.itemName);
            holder.quality.setText("q" + operation.quality);
            holder.meta.setText(getString(R.string.ord_meta,
                    itemCode(operation),
                    ListRowSupport.qualityLabel(qualities, operation.quality),
                    ListRowSupport.safe(marketLabel(operation.market)),
                    Ui.money(operation.unitPrice)));
            // Importe total de la orden (valor de lo pedido o publicado).
            holder.price.setText(Ui.money(operation.total));
            // La orden de compra paga «Impuesto»; la de venta, «Tasa».
            final long fee = operation.tax > 0L ? operation.tax : operation.lost;
            holder.tax.setText(getString(operation.isSellOrder()
                    ? R.string.ord_listing_fee_label : R.string.ord_fee_label,
                    Ui.money(fee)));
            holder.received.setText(getString(operation.isSellOrder()
                    ? R.string.ord_progress_sold : R.string.ord_progress_filled,
                    operation.filled, operation.target));
            holder.percent.setText(getString(R.string.ord_percent,
                    OrderCycle.progressPercent(operation.filled, operation.target)));
            bindActions(holder, operation);
        }

        /** Acciones solo en órdenes abiertas; en las cerradas, su estado. */
        private void bindActions(OrderHolder holder, final Operation operation) {
            final boolean open = OrderCycle.STATUS_OPEN.equals(operation.status);
            final boolean sell = operation.isSellOrder();
            final int remaining = Math.max(0, operation.target - operation.filled);

            holder.receive.setVisibility(open && !sell && remaining > 0
                    ? View.VISIBLE : View.GONE);
            holder.modify.setVisibility(open && !sell ? View.VISIBLE : View.GONE);
            holder.cancel.setVisibility(open ? View.VISIBLE : View.GONE);
            holder.status.setVisibility(open ? View.GONE : View.VISIBLE);
            holder.status.setText(statusLabel(operation.status));
            holder.cancel.setText(sell ? R.string.ord_cancel_offer : R.string.ord_cancel);
            holder.receive.setText(getString(R.string.ord_receive_btn, remaining));

            holder.receive.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    showReceiveDialog(operation);
                }
            });
            holder.modify.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    showModifyDialog(operation);
                }
            });
            holder.cancel.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    if (sell) {
                        confirmCancelSellOrder(operation);
                    } else {
                        confirmCancelBuyOrder(operation);
                    }
                }
            });
        }
    }

    /** Id del catálogo para la línea del objeto; el nombre si no lo hay. */
    private static String itemCode(Operation operation) {
        String id = ListRowSupport.safe(operation.itemId);
        return id.length() == 0 ? operation.itemName : id;
    }

    /** Texto visible del estado de la orden. */
    private String statusLabel(String status) {
        if (OrderCycle.STATUS_FILLED.equals(status)) {
            return getString(R.string.ord_status_filled);
        }
        if (OrderCycle.STATUS_CANCELLED.equals(status)) {
            return getString(R.string.ord_status_cancelled);
        }
        return getString(R.string.ord_status_open);
    }

    /** Vistas de una fila de pedido, buscadas una sola vez. */
    private static final class OrderHolder extends RecyclerView.ViewHolder {
        final ImageView icon;
        final TextView title;
        final TextView quality;
        final TextView meta;
        final TextView price;
        final TextView tax;
        final TextView received;
        final TextView percent;
        final TextView receive;
        final TextView modify;
        final TextView cancel;
        final TextView status;

        OrderHolder(View view) {
            super(view);
            icon = (ImageView) view.findViewById(R.id.order_icon);
            title = (TextView) view.findViewById(R.id.order_item);
            quality = (TextView) view.findViewById(R.id.order_quality);
            meta = (TextView) view.findViewById(R.id.order_meta);
            price = (TextView) view.findViewById(R.id.order_price);
            tax = (TextView) view.findViewById(R.id.order_tax);
            received = (TextView) view.findViewById(R.id.order_received);
            percent = (TextView) view.findViewById(R.id.order_percent);
            receive = (TextView) view.findViewById(R.id.order_receive);
            modify = (TextView) view.findViewById(R.id.order_modify);
            cancel = (TextView) view.findViewById(R.id.order_cancel);
            status = (TextView) view.findViewById(R.id.order_status);
        }
    }
}

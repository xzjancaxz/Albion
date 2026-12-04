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
import com.dsh.albiontracker.data.Item;
import com.dsh.albiontracker.data.Operation;
import com.dsh.albiontracker.data.OrderCycle;
import com.dsh.albiontracker.data.Repository;
import com.dsh.albiontracker.ui.Dropdown;
import com.dsh.albiontracker.ui.Icons;
import com.dsh.albiontracker.ui.NewOrderActivity;
import com.dsh.albiontracker.ui.Ui;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Página Órdenes dentro del {@link PagerActivity} (9.4.0).
 *
 * <p>Tiene los chips <b>Compras | Ventas | Nueva</b>. Compras enseña las
 * órdenes de compra abiertas ({@code orders.status='open'}) y Ventas las
 * órdenes de venta en cualquiera de sus estados (abiertas, completadas y
 * canceladas). Cada fila enseña objeto, calidad, mercado, precio, estado y su
 * progreso («Llenadas x de y» o «Vendidas x de y»). «Nueva» abre
 * {@link NewOrderActivity}.</p>
 *
 * <p>El ciclo de vida vive en el repositorio: publicar cobra la tasa, modificar
 * cobra la modificación completa sobre el valor nuevo y cancelar cierra la fila
 * sin borrarla. La página solo pide la operación y refresca; nunca toca SQLite
 * desde el hilo principal.</p>
 *
 * <p>La barra {@code appbar} del layout se oculta porque el pager ya pinta la
 * suya (igual que {@link SettingsPage}). El diálogo de detalle usa la Activity
 * como contexto y el {@code Repository} propio de la página se cierra en
 * {@link #onDestroyView}.</p>
 */
public class OrdersPage extends BasePage {

    /** Resolución de descarga del icono de fila (40dp). */
    private static final int ICON_PX = 96;

    private static final String DATE_PATTERN = "dd/MM/yy";

    /** Pestaña de órdenes de compra. */
    private static final int TAB_BUY = 0;
    /** Pestaña de órdenes de venta. */
    private static final int TAB_SELL = 1;

    private Repository repository;
    private RecyclerView listView;
    private View emptyView;
    private TextView emptyText;
    private TextView countView;
    private TextView noteView;
    private View filterRow;
    private TextView filterValue;
    private Button tabBuy;
    private Button tabSell;
    private Button newButton;
    private OrderAdapter adapter;

    /** Claves canónicas de mercado, en el orden de {@link Repository#markets()}. */
    private String[] marketKeys = new String[0];
    /** Nombres visibles de {@link #marketKeys}, en el mismo orden. */
    private String[] markets;
    private String[] qualities;
    /** null = todos los mercados. */
    private String currentMarket;

    private SimpleDateFormat dateFormat;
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
        dateFormat = new SimpleDateFormat(DATE_PATTERN, Locale.getDefault());

        listView = (RecyclerView) root.findViewById(R.id.orders_list);
        listView.setLayoutManager(new LinearLayoutManager(getActivity()));
        emptyView = root.findViewById(R.id.orders_empty);
        emptyText = (TextView) root.findViewById(R.id.orders_empty_text);
        countView = (TextView) root.findViewById(R.id.orders_count);
        noteView = (TextView) root.findViewById(R.id.orders_note);
        filterRow = root.findViewById(R.id.orders_filter);
        filterValue = (TextView) root.findViewById(R.id.orders_filter_value);
        tabBuy = (Button) root.findViewById(R.id.orders_tab_buy);
        tabSell = (Button) root.findViewById(R.id.orders_tab_sell);
        newButton = (Button) root.findViewById(R.id.orders_new);

        final String[] filterValues = ListRowSupport.withAllLabel(activity, markets);
        updateFilterLabel();
        if (filterRow != null) {
            Dropdown.attach(filterRow, new Dropdown.Items() {
                @Override
                public String[] get() {
                    return filterValues;
                }
            }, new Dropdown.CurrentIndex() {
                @Override
                public int get() {
                    return ListRowSupport.marketIndex(filterValues, marketLabel(currentMarket));
                }
            }, new Dropdown.OnPick() {
                @Override
                public void pick(int index) {
                    String next = index <= 0 || index > marketKeys.length
                            ? null : marketKeys[index - 1];
                    if (next == null ? currentMarket == null : next.equals(currentMarket)) {
                        return;
                    }
                    currentMarket = next;
                    updateFilterLabel();
                    reload();
                }
            });
        }

        if (tabBuy != null) {
            tabBuy.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    applyTab(TAB_BUY, true);
                }
            });
        }
        if (tabSell != null) {
            tabSell.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    applyTab(TAB_SELL, true);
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

        adapter = new OrderAdapter();
        listView.setAdapter(adapter);
        // RecyclerView no tiene setEmptyView: se alternan a mano.
        listView.setVisibility(emptyView != null && adapter.getItemCount() == 0
                ? View.GONE : View.VISIBLE);
        // Pinta los chips y el texto de ayuda sin lanzar todavía la consulta:
        // onPageEnter() es quien carga la lista al entrar.
        applyTab(TAB_BUY, false);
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
        tabBuy = null;
        tabSell = null;
        newButton = null;
        adapter = null;
        super.onDestroyView();
    }

    // ------------------------------------------------------------------
    // Pestañas y carga de la lista
    // ------------------------------------------------------------------

    /** Cambia de pestaña, actualiza chips/ayuda y (opcionalmente) recarga. */
    private void applyTab(int next, boolean load) {
        tab = next == TAB_SELL ? TAB_SELL : TAB_BUY;
        styleTab(tabBuy, tab == TAB_BUY);
        styleTab(tabSell, tab == TAB_SELL);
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

    /** Chip activo con el color primario; el resto, fondo de chip. */
    private void styleTab(Button button, boolean active) {
        if (button == null) {
            return;
        }
        button.setBackgroundResource(active
                ? R.drawable.bg_btn_primary : R.drawable.bg_chip);
        final android.content.Context context = getContext();
        if (context != null) {
            button.setTextColor(context.getColor(active
                    ? R.color.white : R.color.text_secondary));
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

    /**
     * Opciones del filtro desde {@link Repository#markets()}: así aparecen los
     * ocho mercados (Mercado Negro y Caerleon incluidos) y no una lista fija.
     */
    private void loadMarketOptions() {
        final ArrayList<String> keys = new ArrayList<String>();
        ListPageSupport.loadMarketKeys(keys, repository);
        marketKeys = keys.toArray(new String[keys.size()]);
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
                final ArrayList<OperationRow> computed = new ArrayList<OperationRow>();
                try {
                    List<Operation> operations = currentTab == TAB_SELL
                            ? repo.listSellOrderOperations(market)
                            : repo.listOpenOrderOperations(market);
                    if (operations != null && !operations.isEmpty()) {
                        // Una sola consulta por lotes en vez de una por fila (N+1).
                        ArrayList<String> ids = new ArrayList<String>();
                        for (int i = 0; i < operations.size(); i++) {
                            Operation operation = operations.get(i);
                            if (operation != null) {
                                ids.add(operation.itemId);
                            }
                        }
                        java.util.Map<String, Item> items = repo.itemsFor(ids);
                        for (int i = 0; i < operations.size(); i++) {
                            Operation operation = operations.get(i);
                            if (operation == null) {
                                continue;
                            }
                            Item item = items.get(operation.itemId);
                            String tier = item != null
                                    ? item.tierLabel() : operation.itemName;
                            computed.add(new OperationRow(operation,
                                    ListRowSupport.safe(tier)));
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
                        if (current == null) {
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
    // Diálogo de una orden de compra: modificar, recibir o cancelar
    // ------------------------------------------------------------------

    private void showBuyOrderDialog(final Operation order) {
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        View content = LayoutInflater.from(activity).inflate(R.layout.dialog_order, null);

        final EditText priceInput = (EditText) content.findViewById(R.id.dlg_price);
        final EditText requestedInput = (EditText) content.findViewById(R.id.dlg_qty);
        final EditText receiveInput = (EditText) content.findViewById(R.id.dlg_receive);
        final Button saveButton = (Button) content.findViewById(R.id.dlg_save);
        final Button receiveButton = (Button) content.findViewById(R.id.dlg_receive_btn);
        final Button cancelButton = (Button) content.findViewById(R.id.dlg_cancel);

        priceInput.setText(Ui.number(order.unitPrice));
        priceInput.setSelection(priceInput.getText().length());
        requestedInput.setText(Ui.number(order.target));
        final int remaining = Math.max(0, order.target - order.filled);
        receiveInput.setHint(getString(R.string.orders_dlg_receive_hint, remaining));
        if (remaining <= 0) {
            receiveButton.setEnabled(false);
        }

        final AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(order.itemName)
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

        saveButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                modifyOrder(dialog, order, priceInput, requestedInput,
                        saveButton, receiveButton, cancelButton);
            }
        });
        receiveButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                receiveOrder(dialog, order, receiveInput,
                        saveButton, receiveButton, cancelButton);
            }
        });
        cancelButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                confirmCancelBuyOrder(dialog, order);
            }
        });

        dialog.show();
    }

    /**
     * Guarda la modificación: precio y/o cantidad. El repositorio cobra la
     * tasa completa del valor nuevo (2,5 %) y la acumula en {@code fee_paid}.
     */
    private void modifyOrder(final AlertDialog dialog, final Operation order,
                             EditText priceInput, EditText requestedInput,
                             final Button saveButton, final Button receiveButton,
                             final Button cancelButton) {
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
        if (requested <= 0L) {
            Ui.toast(activity, R.string.orders_err_requested);
            return;
        }
        if (requested > Integer.MAX_VALUE) {
            Ui.toast(activity, R.string.orders_err_number);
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
        final int remaining = Math.max(0, order.target - order.filled);
        setBusy(saveButton, receiveButton, cancelButton, true, remaining);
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
                            Ui.toast(activity, getString(R.string.ord_fee_label,
                                    Ui.money(charged)));
                            reload();
                        } else {
                            setBusy(saveButton, receiveButton, cancelButton,
                                    false, remaining);
                            Ui.toast(activity, R.string.err_storage);
                        }
                    }
                });
            }
        });
    }

    private void receiveOrder(final AlertDialog dialog, final Operation order,
                              EditText receiveInput, final Button saveButton,
                              final Button receiveButton, final Button cancelButton) {
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        final int remaining = Math.max(0, order.target - order.filled);
        final long quantity = ListRowSupport.parseAmount(receiveInput);
        if (quantity <= 0L || quantity > remaining) {
            Ui.toast(activity, R.string.orders_err_receive);
            return;
        }
        final Repository repo = repository;
        if (repo == null) {
            Ui.toast(activity, R.string.err_storage);
            return;
        }
        final int units = (int) quantity;
        setBusy(saveButton, receiveButton, cancelButton, true, remaining);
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
                            Ui.toast(activity, R.string.orders_received_ok);
                            reload();
                        } else {
                            setBusy(saveButton, receiveButton, cancelButton,
                                    false, remaining);
                            Ui.toast(activity, R.string.err_storage);
                        }
                    }
                });
            }
        });
    }

    /**
     * Pide confirmación antes de cancelar. La orden no se borra: queda
     * {@code cancelled} con {@code fee_lost = fee_paid} para Operaciones.
     */
    private void confirmCancelBuyOrder(final AlertDialog dialog, final Operation order) {
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        confirmDialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.ord_cancel_title)
                .setMessage(R.string.ord_cancel_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.ord_cancel,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface confirm, int which) {
                                cancelBuyOrder(dialog, order);
                            }
                        })
                .show();
    }

    private void cancelBuyOrder(final AlertDialog dialog, final Operation order) {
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
                            dialog.dismiss();
                            Ui.toast(activity, R.string.ord_cancelled);
                            reload();
                        } else {
                            Ui.toast(activity, R.string.err_storage);
                        }
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------------
    // Orden de venta: cancelar y devolver las unidades al Almacén
    // ------------------------------------------------------------------

    private void showSellOrderDialog(final Operation order) {
        if (!OrderCycle.STATUS_OPEN.equals(order.status)) {
            // Completadas y canceladas son historial: no admiten acciones.
            return;
        }
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        confirmDialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.ord_cancel_sell_title)
                .setMessage(R.string.ord_cancel_sell_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.ord_cancel_offer,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface confirm, int which) {
                                cancelSellOrder(order);
                            }
                        })
                .show();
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
                            Ui.toast(activity, R.string.ord_offer_cancelled);
                            reload();
                        } else {
                            Ui.toast(activity, R.string.err_storage);
                        }
                    }
                });
            }
        });
    }

    /** Deshabilita los botones mientras hay una operación de E/S en curso. */
    private static void setBusy(Button save, Button receive, Button cancel,
                                boolean busy, int remaining) {
        save.setEnabled(!busy);
        receive.setEnabled(!busy && remaining > 0);
        cancel.setEnabled(!busy);
    }

    // ------------------------------------------------------------------
    // Fila y adaptador
    // ------------------------------------------------------------------

    /** Operación ya resuelta contra el catálogo para pintar la fila. */
    private static final class OperationRow {
        final Operation operation;
        final String tierLabel;

        OperationRow(Operation operation, String tierLabel) {
            this.operation = operation;
            this.tierLabel = tierLabel;
        }
    }

    private final class OrderAdapter extends RecyclerView.Adapter<OrderHolder> {

        private final List<OperationRow> items = new ArrayList<OperationRow>();
        private final LayoutInflater inflater;

        OrderAdapter() {
            inflater = LayoutInflater.from(getActivity());
        }

        void setData(List<OperationRow> data) {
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
                if (OrderCycle.STATUS_OPEN.equals(items.get(i).operation.status)) {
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
            return items.get(position).operation.id;
        }

        @Override
        public void onBindViewHolder(OrderHolder holder, int position) {
            OperationRow row = items.get(position);
            final Operation operation = row.operation;

            Icons.load(holder.icon, operation.itemId, ICON_PX, operation.quality);
            holder.title.setText(operation.itemName);
            holder.meta.setText(getString(R.string.orders_row_meta,
                    ListRowSupport.safe(row.tierLabel),
                    ListRowSupport.qualityLabel(qualities, operation.quality)));
            holder.subtitle.setText(getString(R.string.orders_row_sub,
                    operation.market, dateFormat.format(new Date(operation.at))));
            holder.price.setText(Ui.money(operation.unitPrice));
            holder.tax.setText(statusLabel(operation.status));
            holder.received.setText(getString(
                    Operation.KIND_SELL_ORDER.equals(operation.kind)
                            ? R.string.ord_progress_sold : R.string.ord_progress_filled,
                    operation.filled, operation.target));
            holder.itemView.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    if (Operation.KIND_SELL_ORDER.equals(operation.kind)) {
                        showSellOrderDialog(operation);
                    } else {
                        showBuyOrderDialog(operation);
                    }
                }
            });
        }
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
        final TextView meta;
        final TextView subtitle;
        final TextView price;
        final TextView tax;
        final TextView received;

        OrderHolder(View view) {
            super(view);
            icon = (ImageView) view.findViewById(R.id.order_icon);
            title = (TextView) view.findViewById(R.id.order_item);
            meta = (TextView) view.findViewById(R.id.order_meta);
            subtitle = (TextView) view.findViewById(R.id.order_sub);
            price = (TextView) view.findViewById(R.id.order_price);
            tax = (TextView) view.findViewById(R.id.order_tax);
            received = (TextView) view.findViewById(R.id.order_received);
        }
    }
}

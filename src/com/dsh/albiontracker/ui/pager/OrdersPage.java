package com.dsh.albiontracker.ui.pager;

import com.dsh.albiontracker.AppLog;

import android.app.Activity;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import androidx.fragment.app.Fragment;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import android.widget.Spinner;
import android.widget.TextView;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.data.Item;
import com.dsh.albiontracker.data.Order;
import com.dsh.albiontracker.data.Repository;
import com.dsh.albiontracker.ui.ClientUi;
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
 * Página Órdenes dentro del {@link PagerActivity}.
 *
 * <p>Es la misma lógica que {@code OrdersActivity} (filtro por mercado, lista
 * con icono real del objeto y diálogo de detalle para editar precio/cantidad,
 * recibir unidades al almacén o borrar la orden) pero como {@link Fragment} del
 * framework: la vista es {@code R.layout.activity_orders}, los
 * {@code findViewById} se hacen sobre el {@code root} de {@link #onCreateView}
 * y el contexto es {@link #getActivity()}.</p>
 *
 * <p>La barra {@code appbar} del layout se oculta porque el pager ya pinta la
 * suya (igual que {@link SettingsPage}). El diálogo de detalle usa la Activity
 * como contexto y el {@code Repository} propio de la página se cierra en
 * {@link #onDestroyView}.</p>
 *
 * <p>{@code OrdersActivity} no se toca: sigue funcionando igual.</p>
 */
public class OrdersPage extends BasePage {

    /** Resolución de descarga del icono de fila (40dp). */
    private static final int ICON_PX = 96;

    private static final String DATE_PATTERN = "dd/MM/yy";

    private Repository repository;
    private RecyclerView listView;
    private View emptyView;
    private TextView countView;
    private View filterRow;
    private TextView filterValue;
    private OrderAdapter adapter;

    /** Claves canónicas de mercado, en el orden de {@link Repository#markets()}. */
    private String[] marketKeys = new String[0];
    /** Nombres visibles de {@link #marketKeys}, en el mismo orden. */
    private String[] markets;
    private String[] qualities;
    /** null = todos los mercados. */
    private String currentMarket;

    private SimpleDateFormat dateFormat;
    /** Descarta respuestas antiguas cuando el filtro cambia rápido. */
    private int reloadToken;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        final View root = inflater.inflate(R.layout.activity_orders, container, false);

        // El pager ya pinta la barra superior de la app: la del layout sobra.
        ListRowSupport.hideAppbar(root);
        // En horizontal la tarjeta de filtros se come la altura y la lista
        // queda a 0dp: con la página baja, la columna pasa a desplazarse.
        com.dsh.albiontracker.ui.AdaptivePanes.watchLowHeight(
                root, R.id.orders_filters, R.id.orders_results);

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
        // Misma línea de 1dp que daba el divider del ListView.
        listView.addItemDecoration(com.dsh.albiontracker.ui.ListDecoration.line(
                Math.max(1, (int) (getResources().getDisplayMetrics().density * 1f)),
                getResources().getColor(R.color.border_soft, null)));
        emptyView = root.findViewById(R.id.orders_empty);
        countView = (TextView) root.findViewById(R.id.orders_count);
        filterRow = root.findViewById(R.id.orders_filter);
        filterValue = (TextView) root.findViewById(R.id.orders_filter_value);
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

        final View newOrder = root.findViewById(R.id.orders_new);
        if (newOrder != null) {
            newOrder.setOnClickListener(new View.OnClickListener() {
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
        // El diálogo de la orden no puede sobrevivir a la vista.
        if (orderDialog != null) {
            orderDialog.dismiss();
            orderDialog = null;
        }
        // La confirmación de borrado también es un diálogo modal de la página.
        if (confirmDialog != null) {
            confirmDialog.dismiss();
            confirmDialog = null;
        }
        listView = null;
        emptyView = null;
        countView = null;
        filterRow = null;
        filterValue = null;
        adapter = null;
        super.onDestroyView();
    }

    // ------------------------------------------------------------------
    // Carga de la lista
    // ------------------------------------------------------------------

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

    /** Diálogo de orden abierto (se cierra con la vista). */
    private AlertDialog orderDialog;

    /** Confirmación de borrado abierta (se cierra con la vista). */
    private AlertDialog confirmDialog;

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
        final int token = reloadToken + 1;
        reloadToken = token;
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                final ArrayList<OrderRow> computed = new ArrayList<OrderRow>();
                try {
                    List<Order> orders = repo.listOrders(market);
                    if (orders != null && !orders.isEmpty()) {
                        // Una sola consulta por lotes en vez de una por fila (N+1).
                        java.util.ArrayList<String> ids = new java.util.ArrayList<String>();
                        for (int i = 0; i < orders.size(); i++) {
                            Order order = orders.get(i);
                            if (order != null) {
                                ids.add(order.itemId());
                            }
                        }
                        java.util.Map<String, Item> items = repo.itemsFor(ids);
                        for (int i = 0; i < orders.size(); i++) {
                            Order order = orders.get(i);
                            if (order == null) {
                                continue;
                            }
                            Item item = items.get(order.itemId());
                            String tier = item != null ? item.tierLabel() : order.itemName();
                            computed.add(new OrderRow(order, ListRowSupport.safe(tier)));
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
                        countView.setText(Ui.number(current.getItemCount()));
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
    // Diálogo de detalle
    // ------------------------------------------------------------------

    private void showOrderDialog(final Order order) {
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
        final Button deleteButton = (Button) content.findViewById(R.id.dlg_delete);

        priceInput.setText(Ui.number(order.basePrice()));
        priceInput.setSelection(priceInput.getText().length());
        requestedInput.setText(Ui.number(order.requested()));
        receiveInput.setHint(getString(R.string.orders_dlg_receive_hint, order.remaining()));

        final int remaining = order.remaining();
        if (remaining <= 0) {
            receiveButton.setEnabled(false);
        }

        final AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(order.itemName())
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
                saveOrder(dialog, order, priceInput, requestedInput,
                        saveButton, receiveButton, deleteButton);
            }
        });
        receiveButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                receiveOrder(dialog, order, receiveInput,
                        saveButton, receiveButton, deleteButton);
            }
        });
        deleteButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                confirmDeleteOrder(dialog, order, saveButton, receiveButton, deleteButton);
            }
        });

        dialog.show();
    }

    private void saveOrder(final AlertDialog dialog, final Order order,
                           EditText priceInput, EditText requestedInput,
                           final Button saveButton, final Button receiveButton,
                           final Button deleteButton) {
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
        if (requested < order.received()) {
            Ui.toast(activity, R.string.orders_err_below_received);
            return;
        }

        final Repository repo = repository;
        if (repo == null) {
            Ui.toast(activity, R.string.err_storage);
            return;
        }
        final Order updated = order.withPrice(price).withRequested((int) requested);
        setBusy(saveButton, receiveButton, deleteButton, true, order.remaining());
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                boolean ok;
                try {
                    repo.updateOrder(updated);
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
                            Ui.toast(activity, R.string.orders_saved);
                            reload();
                        } else {
                            setBusy(saveButton, receiveButton, deleteButton,
                                    false, order.remaining());
                            Ui.toast(activity, R.string.err_storage);
                        }
                    }
                });
            }
        });
    }

    private void receiveOrder(final AlertDialog dialog, final Order order,
                              EditText receiveInput, final Button saveButton,
                              final Button receiveButton, final Button deleteButton) {
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        final long quantity = ListRowSupport.parseAmount(receiveInput);
        if (quantity <= 0L || quantity > order.remaining()) {
            Ui.toast(activity, R.string.orders_err_receive);
            return;
        }
        final Repository repo = repository;
        if (repo == null) {
            Ui.toast(activity, R.string.err_storage);
            return;
        }
        final int units = (int) quantity;
        setBusy(saveButton, receiveButton, deleteButton, true, order.remaining());
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                boolean ok;
                try {
                    repo.receive(order.id(), units);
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
                            setBusy(saveButton, receiveButton, deleteButton,
                                    false, order.remaining());
                            Ui.toast(activity, R.string.err_storage);
                        }
                    }
                });
            }
        });
    }

    /**
     * Pide confirmación antes de borrar: el botón «Eliminar» está junto a
     * «Recibir» y el borrado es definitivo, así que un solo toque no puede
     * ejecutarlo (Almacén ya lo confirmaba así).
     */
    private void confirmDeleteOrder(final AlertDialog dialog, final Order order,
                                    final Button saveButton, final Button receiveButton,
                                    final Button deleteButton) {
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        confirmDialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.delete_confirm_title)
                .setMessage(R.string.delete_confirm_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface confirmDialog, int which) {
                        deleteOrder(dialog, order, saveButton, receiveButton, deleteButton);
                    }
                })
                .show();
    }

    private void deleteOrder(final AlertDialog dialog, final Order order,
                             final Button saveButton, final Button receiveButton,
                             final Button deleteButton) {
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        final Repository repo = repository;
        if (repo == null) {
            Ui.toast(activity, R.string.err_storage);
            return;
        }
        setBusy(saveButton, receiveButton, deleteButton, true, order.remaining());
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                boolean ok;
                try {
                    repo.deleteOrder(order.id());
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
                            Ui.toast(activity, R.string.orders_deleted);
                            reload();
                        } else {
                            setBusy(saveButton, receiveButton, deleteButton,
                                    false, order.remaining());
                            Ui.toast(activity, R.string.err_storage);
                        }
                    }
                });
            }
        });
    }

    /** Deshabilita los botones mientras hay una operación de E/S en curso. */
    private static void setBusy(Button save, Button receive, Button delete,
                                boolean busy, int remaining) {
        save.setEnabled(!busy);
        receive.setEnabled(!busy && remaining > 0);
        delete.setEnabled(!busy);
    }

    // ------------------------------------------------------------------
    // Fila y adaptador
    // ------------------------------------------------------------------

    /** Orden ya resuelta contra el catálogo para pintar la fila. */
    private static final class OrderRow {
        final Order order;
        final String tierLabel;

        OrderRow(Order order, String tierLabel) {
            this.order = order;
            this.tierLabel = tierLabel;
        }
    }

    private final class OrderAdapter extends RecyclerView.Adapter<OrderHolder> {

        private final List<OrderRow> items = new ArrayList<OrderRow>();
        private final LayoutInflater inflater;

        OrderAdapter() {
            inflater = LayoutInflater.from(getActivity());
        }

        void setData(List<OrderRow> data) {
            items.clear();
            if (data != null) {
                items.addAll(data);
            }
            notifyDataSetChanged();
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

        OrderRow getItem(int position) {
            return position >= 0 && position < items.size() ? items.get(position) : null;
        }

        @Override
        public long getItemId(int position) {
            return items.get(position).order.id();
        }

        @Override
        public void onBindViewHolder(OrderHolder holder, int position) {
            OrderRow row = items.get(position);
            Order order = row.order;

            ImageView icon = holder.icon;
            TextView title = holder.title;
            TextView meta = holder.meta;
            TextView subtitle = holder.subtitle;
            TextView price = holder.price;
            TextView tax = holder.tax;
            TextView received = holder.received;

            Icons.load(icon, order.itemId(), ICON_PX);
            title.setText(order.itemName());
            meta.setText(getString(R.string.orders_row_meta,
                    ListRowSupport.safe(row.tierLabel),
                    ListRowSupport.qualityLabel(qualities, order.quality())));
            subtitle.setText(getString(R.string.orders_row_sub, order.market(),
                    dateFormat.format(new Date(order.createdAt()))));
            price.setText(Ui.money(order.basePrice()));

            long unitTax = order.priceWithTax() - order.basePrice();
            if (unitTax < 0L) {
                unitTax = 0L;
            }
            long totalTax = unitTax * (long) order.remaining();
            tax.setText(getString(R.string.orders_tax, Ui.money(totalTax)));
            received.setText(getString(R.string.orders_received,
                    order.received(), order.requested()));
            holder.itemView.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    showOrderDialog(order);
                }
            });
        }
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

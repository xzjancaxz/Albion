package com.dsh.albiontracker.ui.pager;

import android.app.Activity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.data.Item;
import com.dsh.albiontracker.data.Repository;
import com.dsh.albiontracker.ui.Icons;
import com.dsh.albiontracker.ui.Ui;

import java.util.HashMap;
import java.util.Map;

/**
 * Adaptador de las filas del Mercado: icono de 44dp, nombre, "nivel y tipo" y
 * las dos líneas de precio (compra en el mercado y la calidad activos, venta
 * en el Mercado Negro).
 *
 * <p>Estaba anidado dentro de {@link MarketPage} y leía sus campos privados
 * ({@code rows}, {@code cheapest}, {@code blackMarket}, {@code prices}…). Se
 * sacó aquí para que la página se quede como coordinadora —vida, filtros,
 * paginación— y el adaptador solo pinte lo que le dan. Lo que necesita leer se
 * pide por {@link Data} y el toque de fila sale por {@link Listener}: así el
 * adaptador no sabe nada de diálogos, de AODP ni de la base.</p>
 *
 * <p>Los precios son <b>instantáneas</b> que la página publica completas desde
 * el hilo de datos con {@link #setPrices(Map)}: pintar una fila nunca consulta
 * la base. {@link #putPrice(String, long)} refleja un guardado sin recargar
 * toda la lista.</p>
 */
final class MarketListAdapter extends RecyclerView.Adapter<MarketListAdapter.Holder> {

    /** Resolución de descarga de los iconos de fila (44dp). */
    static final int ICON_PX = 64;

    /** Lo que el adaptador necesita <b>leer</b> de la página para pintar. */
    interface Data {

        /** Filas de la página activa. */
        int rowCount();

        /** Objeto de la fila; {@code null} si la posición ya no existe. */
        Item rowAt(int position);

        /** Oferta más barata guardada del objeto (ciudad, precio y calidad). */
        Repository.Deal cheapestOf(String itemId);

        /** Precio del Mercado Negro del objeto, o {@code null} si no hay. */
        Long blackMarketOf(String itemId);

        /** Mercado concreto de la pantalla; {@code null} con el filtro en "Todos". */
        String currentMarket();

        /** Calidad con la que se pinta el icono (1 si no hay dato). */
        int iconQuality(String itemId);

        /** Nombre visible del objeto (en español cuando la app está en español). */
        String displayName(Item item);

        /** Línea "nivel · tipo" de la fila. */
        String metaText(Item item);
    }

    /** Aviso de que el usuario tocó una fila. */
    interface Listener {

        /** La fila completa abre la ficha del objeto. */
        void onRowClick(Item item);
    }

    private final Activity activity;

    /** Inflador de las filas; lo entrega {@link MarketPage#onCreateView}. */
    private final LayoutInflater inflater;

    private final Data data;

    private final Listener listener;

    /**
     * Precio por objeto de la última carga ({@code item_id -> precio}), tal y
     * como lo devolvió {@link Repository#pricesFor}. El adaptador solo lee de
     * aquí: pintar una fila nunca consulta la base.
     */
    private Map<String, Long> prices = new HashMap<String, Long>();

    MarketListAdapter(Activity activity, LayoutInflater inflater, Data data,
                      Listener listener) {
        this.activity = activity;
        this.inflater = inflater;
        this.data = data;
        this.listener = listener;
    }

    /** Instala el mapa de la carga recién terminada (nunca {@code null}). */
    void setPrices(Map<String, Long> values) {
        prices = values == null ? new HashMap<String, Long>() : values;
    }

    /** Actualiza en memoria el precio de un objeto ya pintado. */
    void putPrice(String itemId, long value) {
        if (itemId != null) {
            prices.put(itemId, Long.valueOf(value));
        }
    }

    /** Precio del mapa; si el objeto no tiene fila, el de respaldo. */
    private long priceOf(Item item, long fallback) {
        Long found = item == null ? null : prices.get(item.id());
        return found == null ? fallback : found.longValue();
    }

    @Override
    public int getItemCount() {
        return data.rowCount();
    }

    @Override
    public long getItemId(int position) {
        Item item = data.rowAt(position);
        if (item == null) {
            return position;
        }
        // Id estable derivado del objeto (no de la posición en la lista).
        return item.id().hashCode();
    }

    @Override
    public Holder onCreateViewHolder(ViewGroup parent, int viewType) {
        View row = inflater.inflate(R.layout.row_market_item, parent, false);
        Holder holder = new Holder(row);
        holder.icon = (ImageView) row.findViewById(R.id.mk_item_icon);
        holder.name = (TextView) row.findViewById(R.id.mk_item_name);
        holder.meta = (TextView) row.findViewById(R.id.mk_item_meta);
        holder.buy = (TextView) row.findViewById(R.id.mk_item_buy);
        holder.sell = (TextView) row.findViewById(R.id.mk_item_sell);
        return holder;
    }

    @Override
    public void onBindViewHolder(Holder holder, int position) {

        final Item item = data.rowAt(position);
        if (item == null) {
            // Fila reciclada sin objeto: se limpia todo o se vería el anterior.
            holder.name.setText(null);
            holder.meta.setText(null);
            holder.buy.setText(null);
            holder.buy.setVisibility(View.GONE);
            holder.sell.setText(null);
            holder.sell.setVisibility(View.GONE);
            holder.icon.setImageDrawable(null);
            holder.root.setOnClickListener(null);
            return;
        }

        holder.name.setText(data.displayName(item));
        holder.meta.setText(data.metaText(item));

        // Compra: el precio del mercado y la calidad activos, que es el
        // mismo valor por el que ordena «Precio». Con «Todos» no hay un
        // mercado concreto: se enseña la ciudad más barata, que es lo que
        // ordena en ese caso. Antes la fila enseñaba SIEMPRE la ciudad más
        // barata aunque el filtro fuera otro, así que el precio visible no
        // era el del mercado elegido y el orden parecía aleatorio.
        Repository.Deal deal = data.cheapestOf(item.id());
        Long filtered = prices.get(item.id());
        String filteredMarket = data.currentMarket();
        if (filteredMarket != null) {
            if (filtered != null && filtered.longValue() > 0L) {
                holder.buy.setText(activity.getString(R.string.mk_row_buy_fmt, filteredMarket,
                        Ui.money(filtered.longValue())));
                holder.buy.setTextColor(activity.getColor(R.color.gain));
                holder.buy.setVisibility(View.VISIBLE);
            } else {
                // Sin precio EN ESE mercado: se dice cuál falta (no que el
                // objeto no tenga precio en ningún sitio).
                holder.buy.setText(activity.getString(R.string.mk_row_no_filter_price,
                        filteredMarket));
                holder.buy.setTextColor(activity.getColor(R.color.text_muted));
                holder.buy.setVisibility(View.VISIBLE);
            }
        } else if (deal != null && deal.price > 0L) {
            holder.buy.setText(activity.getString(R.string.mk_row_buy_fmt, deal.city,
                    Ui.money(deal.price)));
            holder.buy.setTextColor(activity.getColor(R.color.gain));
            holder.buy.setVisibility(View.VISIBLE);
        } else {
            // Sin ciudad de compra: se avisa, no se oculta la línea.
            holder.buy.setText(R.string.mk_row_no_buy);
            holder.buy.setTextColor(activity.getColor(R.color.text_muted));
            holder.buy.setVisibility(View.VISIBLE);
        }

        // Venta: precio del Mercado Negro, si lo hay.
        Long sellPrice = data.blackMarketOf(item.id());
        if (sellPrice != null && sellPrice.longValue() > 0L) {
            holder.sell.setText(activity.getString(R.string.mk_row_sell_fmt, "",
                    Ui.money(sellPrice.longValue())));
            holder.sell.setTextColor(activity.getColor(R.color.gold));
            holder.sell.setVisibility(View.VISIBLE);
        } else {
            holder.sell.setVisibility(View.GONE);
        }
        holder.icon.setImageDrawable(null);
        Icons.load(holder.icon, item.id(), ICON_PX, data.iconQuality(item.id()));
        // RecyclerView no tiene onItemClick: la fila entera abre la ficha.
        holder.root.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (listener != null) {
                    listener.onRowClick(item);
                }
            }
        });
    }

    /** Vistas de una fila reciclada. */
    static final class Holder extends RecyclerView.ViewHolder {
        final View root;

        Holder(View row) {
            super(row);
            root = row;
        }

        ImageView icon;
        TextView name;
        TextView meta;
        TextView buy;
        TextView sell;
    }
}

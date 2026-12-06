package com.dsh.albiontracker.ui;

import android.app.Activity;
import android.content.DialogInterface;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.data.Item;
import com.dsh.albiontracker.data.Order;
import com.dsh.albiontracker.data.Repository;
import com.dsh.albiontracker.data.Tax;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;

import java.lang.ref.WeakReference;

/**
 * Hoja inferior reutilizable «Nueva orden».
 *
 * <p>Sustituye a la antigua pantalla completa: se abre sobre la pantalla
 * actual desde el cajón, el botón «Nueva» de Órdenes, «Registrar compra» del
 * Almacén y el estado vacío de Operaciones. Conserva objeto, mercado,
 * impuesto, precio, cantidad, paso, total estimado y «Colocar orden», además
 * de los avisos de éxito.</p>
 *
 * <p>El objeto se elige en la pantalla de catálogo de siempre. El resultado lo
 * recibe la Activity anfitriona ({@link BaseActivity#pickCatalogItem}) y esta
 * hoja lo aplica al formulario: no se abre una segunda Nueva orden.</p>
 */
public final class NewOrderSheet {

    /** Paso aplicado por los botones - / +. */
    private static final long[] STEP_VALUES = new long[] {
            1L, 10L, 100L, 1000L, 10000L, 100000L
    };

    /** Resolución de descarga del icono de la tarjeta (56dp). */
    private static final int ICON_PX = 112;

    private final BaseActivity host;
    private final View anchor;
    private final Runnable onCreated;

    private Repository repository;
    private BottomSheetDialog dialog;

    /** Hoja viva y su pantalla, para cerrarla si la pantalla se destruye. */
    private static WeakReference<BaseActivity> liveOwner;
    private static WeakReference<BottomSheetDialog> liveDialog;

    private TextView marketField;
    private TextView taxField;
    private EditText priceInput;
    private EditText quantityInput;
    private ImageView iconView;
    private TextView itemNameView;
    private TextView itemMetaView;
    private TextView totalView;
    private Button placeButton;
    private final Button[] stepButtons = new Button[STEP_VALUES.length];

    private String itemId;
    private String itemName;

    private String[] markets = new String[0];
    private String[] qualityLabels = new String[0];
    private String[] taxLabels = new String[0];

    private int marketIndex;
    private int taxIndex;
    private int qualityIndex;

    private int taxBp = Tax.ORDER_TAX_BP;
    private long step = STEP_VALUES[0];

    private int stepIndex;

    /** Descarta autorrellenos de precio ya obsoletos. */
    private int priceToken;
    /** El usuario ya escribió el precio: el autorrelleno no puede pisarlo. */
    private boolean priceTouched;
    /** El texto del precio lo está escribiendo la propia pantalla. */
    private boolean applyingPrice;

    private String[] ownRoute;
    private int[] ownFilters = new int[]{-1, -1, -1};

    private NewOrderSheet(BaseActivity host, View anchor, Runnable onCreated) {
        this.host = host;
        this.anchor = anchor;
        this.onCreated = onCreated;
    }

    /**
     * Abre la hoja sobre la pantalla actual.
     *
     * @param activity pantalla anfitriona (tiene que ser {@link BaseActivity})
     * @param anchor   vista sobre la que se muestra el snackbar de éxito; si es
     *                 {@code null} se usa el contenido de la pantalla
     * @param onCreated aviso opcional para recargar la lista de origen
     */
    public static void show(Activity activity, View anchor, Runnable onCreated) {
        if (!(activity instanceof BaseActivity)) {
            return;
        }
        final BaseActivity host = (BaseActivity) activity;
        if (host.isFinishing() || host.isDestroyed()) {
            return;
        }
        BottomSheetDialog existing = liveDialog == null ? null : liveDialog.get();
        if (existing != null && existing.isShowing()
                && liveOwner != null && liveOwner.get() == host) {
            return;
        }
        new NewOrderSheet(host, anchor, onCreated).open();
    }

    private void open() {
        repository = new Repository(host);
        markets = host.getResources().getStringArray(R.array.markets);
        qualityLabels = host.getResources().getStringArray(R.array.qualities);
        taxLabels = new String[] {
                host.getString(R.string.tax_order_25), host.getString(R.string.tax_direct_0)
        };

        final View content = LayoutInflater.from(host)
                .inflate(R.layout.activity_new_order, null);
        // La hoja mide lo que mide su contenido: el formulario no se estira a
        // pantalla completa. Solo si el contenido (o el teclado) no cabe, el
        // ScrollView interior se recorta y desplaza.
        content.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        marketField = (TextView) content.findViewById(R.id.new_market);
        taxField = (TextView) content.findViewById(R.id.new_tax);
        priceInput = (EditText) content.findViewById(R.id.new_price);
        quantityInput = (EditText) content.findViewById(R.id.new_qty);
        iconView = (ImageView) content.findViewById(R.id.new_order_icon);
        itemNameView = (TextView) content.findViewById(R.id.new_order_item_name);
        itemMetaView = (TextView) content.findViewById(R.id.new_order_item_meta);
        totalView = (TextView) content.findViewById(R.id.new_order_total);
        placeButton = (Button) content.findViewById(R.id.new_place);

        View pick = content.findViewById(R.id.new_order_pick);
        if (pick != null) {
            pick.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    openPicker();
                }
            });
        }

        if (marketField != null) {
            marketField.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    showMarketMenu(view);
                }
            });
        }
        if (taxField != null) {
            taxField.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    showTaxMenu(view);
                }
            });
        }

        renderFields();

        int[] stepIds = new int[] {
                R.id.mult_1, R.id.mult_10, R.id.mult_100,
                R.id.mult_1k, R.id.mult_10k, R.id.mult_100k
        };
        for (int i = 0; i < stepIds.length; i++) {
            final int index = i;
            stepButtons[i] = (Button) content.findViewById(stepIds[i]);
            if (stepButtons[i] != null) {
                stepButtons[i].setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        selectStep(index);
                    }
                });
            }
        }
        selectStep(0);

        if (priceInput != null) {
            priceInput.setText(Ui.number(0L));
        }
        if (quantityInput != null) {
            quantityInput.setText(Ui.number(1L));
        }

        TradeFormSupport.watch(priceInput, new Runnable() {
            @Override
            public void run() {
                if (!applyingPrice) {
                    priceTouched = true;
                }
                updateTotal();
            }
        });
        TradeFormSupport.watch(quantityInput, new Runnable() {
            @Override
            public void run() {
                updateTotal();
            }
        });

        View priceMinus = content.findViewById(R.id.new_price_minus);
        if (priceMinus != null) {
            priceMinus.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    bumpPrice(-1);
                }
            });
        }
        View pricePlus = content.findViewById(R.id.new_price_plus);
        if (pricePlus != null) {
            pricePlus.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    bumpPrice(1);
                }
            });
        }
        View qtyMinus = content.findViewById(R.id.new_qty_minus);
        if (qtyMinus != null) {
            qtyMinus.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    bumpQuantity(-1);
                }
            });
        }
        View qtyPlus = content.findViewById(R.id.new_qty_plus);
        if (qtyPlus != null) {
            qtyPlus.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    bumpQuantity(1);
                }
            });
        }

        if (placeButton != null) {
            placeButton.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    placeOrder();
                }
            });
        }

        showEmptySelection();
        updateTotal();

        dialog = new BottomSheetDialog(host);
        liveOwner = new WeakReference<BaseActivity>(host);
        liveDialog = new WeakReference<BottomSheetDialog>(dialog);
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface dismissed) {
                Dropdown.dismissFor(host);
                closeRepository();
                if (liveDialog != null && liveDialog.get() == dialog) {
                    liveOwner = null;
                    liveDialog = null;
                }
                dialog = null;
            }
        });
        dialog.setContentView(content);
        resizeForKeyboard(dialog);
        dialog.show();
        BottomSheetBehavior<?> behavior = dialog.getBehavior();
        // Ajustada al contenido: con fitToContents el alto de la hoja es el del
        // contenido (anclado abajo). El tope de altura deja un margen arriba y,
        // si el teclado reduce la ventana, BottomSheetBehavior vuelve a medir y
        // el ScrollView interior se desplaza sin dejar hueco.
        behavior.setFitToContents(true);
        behavior.setSkipCollapsed(true);
        behavior.setMaxHeight(maxSheetHeight());
        behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
    }

    /** Altura máxima de la hoja: la pantalla menos el margen superior. */
    private int maxSheetHeight() {
        int screen = host.getResources().getDisplayMetrics().heightPixels;
        int margin = swipeDp(32);
        return screen > margin ? screen - margin : screen;
    }

    /** Cierra la hoja si sigue abierta en esa pantalla (al destruirla). */
    public static void dismissFor(BaseActivity activity) {
        if (activity == null || liveOwner == null || liveOwner.get() != activity) {
            return;
        }
        BottomSheetDialog current = liveDialog == null ? null : liveDialog.get();
        liveOwner = null;
        liveDialog = null;
        if (current != null && current.isShowing()) {
            current.dismiss();
        }
    }

    private void closeRepository() {
        if (repository != null) {
            repository.close();
            repository = null;
        }
    }

    private void openPicker() {
        // Se usa la ruta propia de esta hoja (no la última que dejara otra
        // pantalla): al abrir por primera vez se parte de la raíz del catálogo.
        host.pickCatalogItem(R.string.new_order_pick_failed, ownRoute, ownFilters,
                new BaseActivity.ItemPickCallback() {
                    @Override
                    public void onItemPicked(String id, String name, int quality) {
                        if (dialog == null) {
                            return;
                        }
                        ownRoute = TradeFormSupport.ownRoute();
                        ownFilters = TradeFormSupport.ownFilters();
                        qualityIndex = Math.max(0, Math.min(qualityLabels.length - 1,
                                quality - 1));
                        applySelection(id, name);
                    }

                    @Override
                    public void onItemPickCancelled() {
                        // La ruta que haya quedado en el selector es la de esta
                        // pantalla, aunque el usuario cancele.
                        ownRoute = TradeFormSupport.ownRoute();
                        ownFilters = TradeFormSupport.ownFilters();
                    }
                });
    }

    // ------------------------------------------------------------------
    // Estado del objeto seleccionado
    // ------------------------------------------------------------------

    private void showEmptySelection() {
        if (itemNameView != null) {
            itemNameView.setText(R.string.new_order_choose_item);
        }
        if (itemMetaView != null) {
            itemMetaView.setText("");
            itemMetaView.setVisibility(View.GONE);
        }
        if (iconView != null) {
            iconView.setVisibility(View.GONE);
            iconView.setImageDrawable(null);
        }
    }

    private void applySelection(String id, String name) {
        if (id == null || id.length() == 0) {
            return;
        }
        itemId = id;
        itemName = name;
        if (itemNameView != null) {
            itemNameView.setText(TradeFormSupport.safe(itemName));
        }
        if (itemMetaView != null) {
            itemMetaView.setText("");
            itemMetaView.setVisibility(View.GONE);
        }
        if (iconView != null) {
            iconView.setVisibility(View.VISIBLE);
            iconView.setImageDrawable(null);
            Icons.load(iconView, itemId, ICON_PX, currentQuality());
        }
        // Nueva selección: el autorrelleno vuelve a mandar sobre el precio.
        priceTouched = false;
        refreshItemAndPrice();
    }

    private void onPriceSourceChanged() {
        if (itemId == null) {
            updateTotal();
            return;
        }
        priceTouched = false;
        refreshItemAndPrice();
    }

    private void refreshItemAndPrice() {
        final Repository repo = repository;
        final String id = itemId;
        if (repo == null || id == null) {
            return;
        }
        final String market = currentMarket();
        if (market == null) {
            return;
        }
        final int quality = currentQuality();
        final int token = ++priceToken;
        DataThread.run(new Runnable() {
            @Override
            public void run() {
                try {
                    final Item item = repo.item(id);
                    final long price = repo.price(market, id, quality);
                    host.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (dialog == null || host.isFinishing()
                                    || host.isDestroyed() || token != priceToken) {
                                return;
                            }
                            showItemMeta(item);
                            if (!priceTouched) {
                                setPrice(price);
                            }
                            updateTotal();
                        }
                    });
                } catch (RuntimeException error) {
                    TradeFormSupport.toastStorage(host);
                }
            }
        });
    }

    private void showItemMeta(Item item) {
        if (item == null || itemMetaView == null) {
            return;
        }
        String[] qualities = host.getResources().getStringArray(R.array.qualities);
        int q = Math.max(1, Math.min(qualities.length, currentQuality()));
        itemMetaView.setText(host.getString(R.string.new_order_item_meta,
                TradeFormSupport.safe(item.tierLabel()), qualities[q - 1],
                TradeFormSupport.safe(item.category())));
        itemMetaView.setVisibility(View.VISIBLE);
        if (itemName == null || itemName.length() == 0) {
            itemName = TradeFormSupport.safe(item.name());
            if (itemNameView != null) {
                itemNameView.setText(itemName);
            }
        }
    }

    // ------------------------------------------------------------------
    // Precio, cantidad y total
    // ------------------------------------------------------------------

    private void setPrice(long value) {
        if (priceInput == null) {
            return;
        }
        applyingPrice = true;
        priceInput.setText(Ui.number(value));
        priceInput.setSelection(priceInput.getText().length());
        applyingPrice = false;
    }

    private void bumpPrice(int direction) {
        priceTouched = true;
        long current = TradeFormSupport.parseAmount(priceInput);
        if (current < 0L) {
            current = 0L;
        }
        current += direction * step;
        if (current < 0L) {
            current = 0L;
        }
        setPrice(current);
        updateTotal();
    }

    private void bumpQuantity(int direction) {
        long current = TradeFormSupport.parseAmount(quantityInput);
        if (current < 1L) {
            current = 1L;
        }
        current += direction * step;
        if (current < 1L) {
            current = 1L;
        }
        if (current > Integer.MAX_VALUE) {
            current = Integer.MAX_VALUE;
        }
        if (quantityInput != null) {
            quantityInput.setText(Ui.number(current));
            quantityInput.setSelection(quantityInput.getText().length());
        }
        updateTotal();
    }

    private void updateTotal() {
        if (totalView == null) {
            return;
        }
        long price = TradeFormSupport.parseAmount(priceInput);
        if (price < 0L) {
            price = 0L;
        }
        long quantity = TradeFormSupport.parseAmount(quantityInput);
        if (quantity < 1L) {
            quantity = 1L;
        }
        long unit = Tax.withTax(price, taxBp);
        long total;
        if (unit > 0L && quantity > Long.MAX_VALUE / unit) {
            totalView.setText(R.string.new_order_total_overflow);
            return;
        }
        total = unit * quantity;
        totalView.setText(host.getString(R.string.new_order_total, Ui.money(total)));
    }

    private void selectStep(int index) {
        stepIndex = index;
        step = STEP_VALUES[index];
        for (int i = 0; i < stepButtons.length; i++) {
            Button button = stepButtons[i];
            if (button == null) {
                continue;
            }
            if (i == index) {
                button.setBackgroundResource(R.drawable.bg_btn_primary);
                button.setTextColor(host.getColor(R.color.white));
            } else {
                button.setBackgroundResource(R.drawable.bg_chip);
                button.setTextColor(host.getColor(R.color.text_secondary));
            }
        }
    }

    // ------------------------------------------------------------------
    // Alta de la operación
    // ------------------------------------------------------------------

    private void placeOrder() {
        if (itemId == null) {
            Ui.toast(host, R.string.new_order_err_item);
            return;
        }
        final String market = currentMarket();
        if (market == null) {
            Ui.toast(host, R.string.new_order_err_market);
            return;
        }
        long price = TradeFormSupport.parseAmount(priceInput);
        if (price <= 0L) {
            Ui.toast(host, R.string.new_order_err_price);
            return;
        }
        long quantity = TradeFormSupport.parseAmount(quantityInput);
        if (quantity < 1L || quantity > Integer.MAX_VALUE) {
            Ui.toast(host, R.string.new_order_err_quantity);
            return;
        }

        final Repository repo = repository;
        if (repo == null) {
            Ui.toast(host, R.string.err_storage);
            return;
        }

        final boolean direct = taxBp == Tax.DIRECT_TAX_BP;
        final String name = TradeFormSupport.safe(itemName);
        final int quality = currentQuality();
        final int units = (int) quantity;
        final long now = System.currentTimeMillis();
        final Order order = direct ? null
                : new Order(market, itemId, name, quality, price, taxBp, units);
        if (placeButton != null) {
            placeButton.setEnabled(false);
        }
        DataThread.run(new Runnable() {
            @Override
            public void run() {
                boolean ok;
                try {
                    if (direct) {
                        repo.recordManualPurchase(itemId, name, market, quality,
                                price, units, now);
                    } else {
                        repo.placeBuyOrder(order);
                    }
                    ok = true;
                } catch (RuntimeException error) {
                    ok = false;
                }
                final boolean success = ok;
                host.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (dialog == null || host.isFinishing() || host.isDestroyed()) {
                            return;
                        }
                        if (success) {
                            finishWithSnackbar(direct
                                    ? R.string.ops_purchase_ok : R.string.new_order_ok);
                        } else {
                            if (placeButton != null) {
                                placeButton.setEnabled(true);
                            }
                            Ui.toast(host, R.string.err_storage);
                        }
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------------
    // Campos con menú anclado
    // ------------------------------------------------------------------

    /** Menú de mercado: 7 ciudades de almacenamiento, sin buscador. */
    private void showMarketMenu(View field) {
        if (markets.length == 0) {
            return;
        }
        Dropdown.attachAndOpen(field, new Dropdown.Items() {
            @Override
            public String[] get() {
                return markets;
            }
        }, new Dropdown.CurrentIndex() {
            @Override
            public int get() {
                return marketIndex;
            }
        }, new Dropdown.OnPick() {
            @Override
            public void pick(int index) {
                if (index < 0 || index >= markets.length || index == marketIndex) {
                    return;
                }
                marketIndex = index;
                renderFields();
                onPriceSourceChanged();
            }
        });
    }

    /**
     * Menú de impuesto: las dos opciones explican su efecto. La elegida decide
     * el modo y se refleja en el total al instante.
     */
    private void showTaxMenu(View field) {
        if (taxLabels.length == 0) {
            return;
        }
        final String[] details = new String[] {
                host.getString(R.string.tax_order_25_desc),
                host.getString(R.string.tax_direct_0_desc)
        };
        Dropdown.attachAndOpen(field, taxLabels, details, taxIndex,
                new Dropdown.OnPick() {
                    @Override
                    public void pick(int index) {
                        if (index == taxIndex) {
                            return;
                        }
                        taxIndex = index;
                        taxBp = index == 1 ? Tax.DIRECT_TAX_BP : Tax.ORDER_TAX_BP;
                        renderFields();
                        updateTotal();
                    }
                });
    }

    /**
     * Confirma el alta con snackbar sobre la pantalla de origen y cierra la
     * hoja. La vista y la Activity se comprueban antes de tocar nada.
     */
    private void finishWithSnackbar(int messageRes) {
        View target = anchor;
        if (target == null) {
            target = host.findViewById(android.R.id.content);
        }
        if (dialog != null) {
            dialog.dismiss();
        }
        if (target != null && target.isAttachedToWindow()
                && !host.isFinishing() && !host.isDestroyed()) {
            Ui.snackbar(target, messageRes, 0, null);
        } else {
            Ui.toast(host, messageRes);
        }
        if (onCreated != null) {
            onCreated.run();
        }
    }

    /** Pinta "Mercado: … ▾" y "Impuesto: … ▾". */
    private void renderFields() {
        if (marketField != null) {
            String market = currentMarket();
            marketField.setText(host.getString(R.string.new_order_field_market,
                    market == null ? "" : market));
        }
        if (taxField != null) {
            taxField.setText(host.getString(R.string.new_order_field_tax,
                    labelAt(taxLabels, taxIndex)));
        }
    }

    private String currentMarket() {
        if (markets.length == 0) {
            return null;
        }
        int index = marketIndex < 0 ? 0 : marketIndex;
        if (index >= markets.length) {
            index = markets.length - 1;
        }
        return markets[index];
    }

    private int currentQuality() {
        return QualityOf.clamp(qualityIndex + 1);
    }

    private int swipeDp(int value) {
        return Math.round(host.getResources().getDisplayMetrics().density * value);
    }

    private static String labelAt(String[] values, int index) {
        if (values == null || values.length == 0) {
            return "";
        }
        int position = index < 0 ? 0 : index;
        if (position >= values.length) {
            position = values.length - 1;
        }
        return values[position];
    }

    /**
     * La ventana del diálogo no hereda el adjustResize de la Activity: se fija
     * aquí para que el formulario se desplace con el teclado abierto.
     */
    @SuppressWarnings("deprecation")
    private static void resizeForKeyboard(BottomSheetDialog dialog) {
        if (dialog != null && dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
    }
}

package com.dsh.albiontracker.ui;

import android.app.Activity;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.dsh.albiontracker.R;
import com.dsh.albiontracker.data.Settings;
import com.dsh.albiontracker.data.Repository;

import java.util.List;

/** Oportunidades de compra y venta entre mercados. */
public final class FlipsActivity extends BaseActivity {

    /** Ciudades donde se puede comprar (Black Market queda fuera). */
    private static final String[] BUY_CITIES = {
            "Caerleon", "Bridgewatch", "Fort Sterling", "Lymhurst",
            "Martlock", "Thetford", "Brecilien"};

    private static final String[] SELL_MARKETS = {
            "Black Market", "Caerleon", "Bridgewatch", "Fort Sterling",
            "Lymhurst", "Martlock", "Thetford", "Brecilien"};

    private Repository repository;
    private LinearLayout list;
    private TextView empty;
    private TextView originField;
    private TextView marketField;
    private TextView qualityField;
    private TextView tierField;
    private TextView enchantField;
    private TextView taxField;

    private String origin;
    private String market = "Black Market";
    private int quality = 1;
    private int tier;
    private int enchant = -1;
    private boolean profitOnly = true;
    private int taxPercent;
    /** Diálogo de detalle abierto; se cierra con la Activity. */
    private AlertDialog detailDialog;
    /** Descarta resultados de consultas ya superadas por un filtro más nuevo. */
    private int loadToken;

    /** Claves del Bundle: los filtros sobreviven a la rotación. */
    private static final String STATE_ORIGIN = "flip_origin";
    private static final String STATE_MARKET = "flip_market";
    private static final String STATE_QUALITY = "flip_quality";
    private static final String STATE_TIER = "flip_tier";
    private static final String STATE_ENCHANT = "flip_enchant";
    private static final String STATE_TAX = "flip_tax";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_flips);
        repository = new Repository(this);
        list = (LinearLayout) findViewById(R.id.flip_list);
        empty = (TextView) findViewById(R.id.flip_empty);
        originField = (TextView) findViewById(R.id.flip_origin);
        marketField = (TextView) findViewById(R.id.flip_market);
        qualityField = (TextView) findViewById(R.id.flip_quality);
        tierField = (TextView) findViewById(R.id.flip_tier);
        enchantField = (TextView) findViewById(R.id.flip_enchant);
        taxField = (TextView) findViewById(R.id.flip_tax);

        Settings prefs = new Settings(this);
        taxPercent = prefs.isPremium() ? 4 : 8;
        if (savedInstanceState != null) {
            // Sin esto, rotar la pantalla devolvía todos los selectores a sus
            // valores iniciales mientras la lista seguía con los viejos.
            origin = savedInstanceState.getString(STATE_ORIGIN);
            String savedMarket = savedInstanceState.getString(STATE_MARKET);
            if (savedMarket != null) {
                market = savedMarket;
            }
            quality = savedInstanceState.getInt(STATE_QUALITY, quality);
            tier = savedInstanceState.getInt(STATE_TIER, tier);
            enchant = savedInstanceState.getInt(STATE_ENCHANT, enchant);
            taxPercent = savedInstanceState.getInt(STATE_TAX, taxPercent);
            if (!originValid()) {
                origin = null;
            }
        }

        findViewById(R.id.flip_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                finish();
            }
        });
        // Los seis selectores usan el desplegable superpuesto de la app: la
        // lista se abre encima del contenido, sin empujarlo, y solo puede haber
        // uno abierto a la vez.
        Dropdown.attach(originField, new Dropdown.Items() {
            @Override
            public String[] get() {
                return originOptions();
            }
        }, new Dropdown.CurrentIndex() {
            @Override
            public int get() {
                String[] options = originOptions();
                for (int i = 1; i < options.length; i++) {
                    if (options[i].equals(origin)) {
                        return i;
                    }
                }
                return 0;
            }
        }, new Dropdown.OnPick() {
            @Override
            public void pick(int index) {
                origin = index == 0 ? null : originOptions()[index];
                updateFields();
                load();
            }
        });

        Dropdown.attach(marketField, SELL_MARKETS, marketIndex(), new Dropdown.OnPick() {
            @Override
            public void pick(int index) {
                market = SELL_MARKETS[index];
                if (!originValid()) {
                    // El origen guardado era el mismo mercado: dejarlo haría
                    // consultar el destino como origen mostrando "Cualquiera".
                    origin = null;
                }
                updateFields();
                load();
            }
        });

        final String[] qualities = getResources().getStringArray(R.array.qualities);
        Dropdown.attach(qualityField, qualities, Math.max(0, quality - 1),
                new Dropdown.OnPick() {
                    @Override
                    public void pick(int index) {
                        quality = index + 1;
                        updateFields();
                        load();
                    }
                });

        Dropdown.attach(tierField, new Dropdown.Items() {
            @Override
            public String[] get() {
                return tierOptions();
            }
        }, new Dropdown.CurrentIndex() {
            @Override
            public int get() {
                return tier;
            }
        }, new Dropdown.OnPick() {
            @Override
            public void pick(int index) {
                tier = index;
                updateFields();
                load();
            }
        });

        Dropdown.attach(enchantField, new Dropdown.Items() {
            @Override
            public String[] get() {
                return enchantOptions();
            }
        }, new Dropdown.CurrentIndex() {
            @Override
            public int get() {
                return enchant + 1;
            }
        }, new Dropdown.OnPick() {
            @Override
            public void pick(int index) {
                enchant = index - 1;
                updateFields();
                load();
            }
        });

        Dropdown.attach(taxField, new Dropdown.Items() {
            @Override
            public String[] get() {
                return taxOptions();
            }
        }, new Dropdown.CurrentIndex() {
            @Override
            public int get() {
                return taxPercent == 8 ? 1 : 0;
            }
        }, new Dropdown.OnPick() {
            @Override
            public void pick(int index) {
                taxPercent = index == 1 ? 8 : 4;
                updateFields();
                load();
            }
        });

        final TextView profitChip = (TextView) findViewById(R.id.flip_profit_only);
        if (profitChip != null) {
            paintProfitChip(profitChip);
            profitChip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    profitOnly = !profitOnly;
                    paintProfitChip(profitChip);
                    load();
                }
            });
        }
        updateFields();
        // La carga inicial la hace onResume() (siempre llega después de
        // onCreate): aquí solo se pintan los filtros. Antes se lanzaba dos
        // veces la misma consulta completa (B-06).
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Primera carga y, después, precios que hayan cambiado mientras la
        // pantalla estaba en segundo plano.
        load();
    }

    /**
     * Marca una fila como desplegable. La app usa el carácter "▾" al final del
     * texto (como "Idioma: Español ▾"); antes estas seis filas abrían un menú
     * pero no lo parecían.
     */
    private String menu(String label) {
        return label + " " + getString(R.string.chevron_down);
    }

    /** Marca "Solo ganancia" como chip activo o inactivo (nada de texto dorado). */
    private void paintProfitChip(TextView chip) {
        chip.setBackgroundResource(profitOnly
                ? R.drawable.bg_chip_selected : R.drawable.bg_input);
        chip.setTextColor(getResources().getColor(
                profitOnly ? R.color.text_primary : R.color.text_secondary, null));
        chip.setTypeface(profitOnly
                ? android.graphics.Typeface.DEFAULT_BOLD
                : android.graphics.Typeface.DEFAULT);
    }

    private void updateFields() {
        originField.setText(menu(origin == null
                ? getString(R.string.flip_origin_any)
                : getString(R.string.flip_origin_fmt, origin)));
        marketField.setText(menu(getString(R.string.flip_market_fmt, market)));
        String[] qualities = getResources().getStringArray(R.array.qualities);
        qualityField.setText(menu(getString(R.string.flip_quality_fmt,
                qualities[Math.max(0, Math.min(4, quality - 1))])));
        tierField.setText(menu(tier <= 0 ? getString(R.string.flip_tier_all)
                : getString(R.string.flip_tier_fmt, tier)));
        enchantField.setText(menu(enchant < 0 ? getString(R.string.flip_enchant_all)
                : getString(R.string.flip_enchant_fmt, enchant)));
        taxField.setText(menu(getString(R.string.flip_tax_fmt, taxPercent)));
    }

    /** Ciudades de origen posibles: todas menos el destino. */
    private String[] originOptions() {
        java.util.ArrayList<String> cities = new java.util.ArrayList<String>();
        for (int i = 0; i < BUY_CITIES.length; i++) {
            if (!BUY_CITIES[i].equals(market)) {
                cities.add(BUY_CITIES[i]);
            }
        }
        String[] options = new String[cities.size() + 1];
        options[0] = getString(R.string.flip_origin_any);
        for (int i = 0; i < cities.size(); i++) {
            options[i + 1] = cities.get(i);
        }
        return options;
    }

    /** ¿El origen actual sigue siendo una ciudad válida para el destino? */
    private boolean originValid() {
        if (origin == null) {
            return true;
        }
        String[] options = originOptions();
        for (int i = 1; i < options.length; i++) {
            if (options[i].equals(origin)) {
                return true;
            }
        }
        return false;
    }

    /** Índice del destino actual. */
    private int marketIndex() {
        for (int i = 0; i < SELL_MARKETS.length; i++) {
            if (SELL_MARKETS[i].equals(market)) {
                return i;
            }
        }
        return 0;
    }

    /** Todos los tiers con "Todos" delante. */
    private String[] tierOptions() {
        String[] tiers = new String[9];
        tiers[0] = getString(R.string.filter_tier_all);
        for (int i = 1; i < tiers.length; i++) {
            tiers[i] = getString(R.string.filter_tier_value, i);
        }
        return tiers;
    }

    /** Todos los encantamientos con "Todos" delante. */
    private String[] enchantOptions() {
        String[] options = new String[6];
        options[0] = getString(R.string.filter_enchant_all);
        for (int i = 0; i < 5; i++) {
            options[i + 1] = getString(R.string.filter_enchant_value, i);
        }
        return options;
    }

    /** Impuesto según la cuenta. */
    private String[] taxOptions() {
        return new String[] {getString(R.string.flip_tax_premium),
                getString(R.string.flip_tax_normal)};
    }

    private void load() {
        list.removeAllViews();
        empty.setVisibility(View.GONE);
        final String target = market;
        final String from = origin;
        final int q = quality;
        final int t = tier;
        final int e = enchant;
        final double rate = taxPercent / 100.0;
        final int token = ++loadToken;
        // Se captura el repositorio AHORA: onDestroy lo pone a null y el hilo
        // de fondo lo usaba después → NullPointer sin capturar (cierre de la
        // app) si se salía durante la consulta.
        final Repository repo = repository;
        com.dsh.albiontracker.ui.DataThread.run(new Runnable() {
            @Override
            public void run() {
                final List<Repository.Flip> flips;
                try {
                    flips = repo == null ? null : repo.findFlips(from, target, q, t, e, rate);
                } catch (RuntimeException error) {
                    com.dsh.albiontracker.AppLog.log("Oportunidades",
                            "consulta fallida: " + error);
                    return;
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        // Una consulta vieja que llega tarde no pinta precios
                        // de un filtro que el usuario ya cambió.
                        if (token != loadToken || isFinishing() || isDestroyed()) {
                            return;
                        }
                        if (flips == null) {
                            return;
                        }
                        render(flips);
                    }
                });
            }
        });
    }

    private void render(List<Repository.Flip> flips) {
        list.removeAllViews();
        if (flips == null || flips.isEmpty()) {
            empty.setVisibility(View.VISIBLE);
            return;
        }
        int pad = (int) (getResources().getDisplayMetrics().density * 10);
        int eligible = 0;
        for (int i = 0; i < flips.size(); i++) {
            if (!profitOnly || flips.get(i).profit > 0L) {
                eligible++;
            }
        }
        int shown = 0;
        for (int i = 0; i < flips.size() && shown < 120; i++) {
            final Repository.Flip flip = flips.get(i);
            if (profitOnly && flip.profit <= 0L) {
                continue;
            }
            shown++;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setBackgroundResource(R.drawable.bg_card);
            row.setPadding(pad, pad, pad, pad);
            android.widget.LinearLayout.LayoutParams lp =
                    new android.widget.LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = pad;
            row.setLayoutParams(lp);

            android.widget.ImageView icon = new android.widget.ImageView(this);
            int iconSize = (int) (getResources().getDisplayMetrics().density * 52);
            row.addView(icon, new LinearLayout.LayoutParams(iconSize, iconSize));
            Icons.load(icon, flip.itemId, 96, quality);

            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            android.widget.LinearLayout.LayoutParams textLp =
                    new android.widget.LinearLayout.LayoutParams(0,
                            LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            textLp.leftMargin = pad;
            row.addView(texts, textLp);

            TextView title = new TextView(this);
            // M-19: el nombre lo resuelve el modelo según el idioma activo;
            // antes se prefería el español aunque la app estuviera en inglés.
            String name = flip.localizedName();
            title.setText(name + "  T" + flip.tier + (flip.enchant > 0 ? "." + flip.enchant : ""));
            title.setTextColor(getResources().getColor(R.color.text_primary, getTheme()));
            title.setTextSize(14f);
            texts.addView(title);

            TextView meta = new TextView(this);
            String age = "";
            if (flip.sellAt > 0L) {
                long minutes = Math.max(0L,
                        (System.currentTimeMillis() - flip.sellAt) / 60000L);
                age = " · " + (minutes < 60L
                        ? getString(R.string.flip_age_min, String.valueOf(minutes))
                        : getString(R.string.flip_age_h, String.valueOf(minutes / 60L)));
            }
            meta.setText(getString(R.string.flip_row_buy, flip.buyCity, Ui.number(flip.buyPrice))
                    + "  →  " + getString(R.string.flip_row_sell, market,
                    Ui.number(flip.sellPrice)) + age);
            meta.setTextColor(getResources().getColor(R.color.text_muted, getTheme()));
            meta.setTextSize(11f);
            texts.addView(meta);

            TextView money = new TextView(this);
            // Un ROI de millones por ciento sale de anuncios basura de AODP
            // (compra 13, venta 5.000.000): se acota a ">999 %" para que la
            // fila siga siendo legible.
            long pct = Math.round(flip.roi * 100.0);
            String pctText = pct > 999L ? ">999 %" : Ui.number(pct) + " %";
            money.setText((flip.profit >= 0 ? "+" : "") + Ui.number(flip.profit)
                    + " s   (" + pctText + ")");
            money.setTextColor(getResources().getColor(
                    flip.profit >= 0 ? R.color.green : R.color.danger, getTheme()));
            money.setTextSize(13f);
            texts.addView(money);

            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    showDetail(flip, taxPercent / 100.0);
                }
            });
            list.addView(row);
        }
        if (eligible > shown) {
            TextView more = new TextView(this);
            more.setText(getString(R.string.flip_showing, shown, eligible));
            more.setTextSize(11f);
            more.setTextColor(getResources().getColor(R.color.text_muted, getTheme()));
            more.setPadding(0, pad, 0, pad);
            list.addView(more);
        }
    }

    /** Detalle: compra, venta, impuesto, cantidad y beneficio total. */
    private void showDetail(final Repository.Flip flip, final double rate) {
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (getResources().getDisplayMetrics().density * 16);
        box.setPadding(pad, pad, pad, pad);

        TextView info = new TextView(this);
        info.setTextSize(13f);
        info.setTextColor(getResources().getColor(R.color.text_primary, getTheme()));
        info.setText(getString(R.string.flip_buy_fmt, flip.buyCity, Ui.number(flip.buyPrice))
                + "\n" + getString(R.string.flip_sell_fmt, market, Ui.number(flip.sellPrice))
                + "\n" + getString(R.string.flip_tax_line, String.valueOf(taxPercent),
                Ui.number(Math.round(flip.sellPrice * rate))));
        box.addView(info);

        final EditText qty = new EditText(this);
        qty.setHint(getString(R.string.flip_qty));
        qty.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        box.addView(qty);

        final TextView total = new TextView(this);
        total.setTextSize(14f);
        total.setTextColor(getResources().getColor(R.color.green, getTheme()));
        box.addView(total);
        scroll.addView(box);

        // El campo de cantidad y el total estaban muertos: ahora el total
        // refleja unidades × beneficio unitario al escribir.
        qty.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                long units = Ui.parseSilver(s.toString());
                if (units <= 0L) {
                    total.setText("");
                    return;
                }
                if (units > 1000000L) {
                    units = 1000000L;
                }
                long profit = flip.profit * units;
                total.setText(getString(R.string.flip_total_fmt, Ui.signed(profit)));
            }
        });

        detailDialog = new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.flip_detail_title))
                .setView(scroll)
                .setPositiveButton(R.string.settings_changelog_close, null)
                .show();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        // Los seis filtros se guardan: al rotar la pantalla la selección y la
        // consulta en curso deben seguir siendo las mismas.
        outState.putString(STATE_ORIGIN, origin);
        outState.putString(STATE_MARKET, market);
        outState.putInt(STATE_QUALITY, quality);
        outState.putInt(STATE_TIER, tier);
        outState.putInt(STATE_ENCHANT, enchant);
        outState.putInt(STATE_TAX, taxPercent);
    }

    @Override
    protected void onDestroy() {
        // Un detalle abierto al salir dejaba su ventana sobre la Activity muerta.
        if (detailDialog != null) {
            detailDialog.dismiss();
            detailDialog = null;
        }
        // El repositorio abría una conexión SQLite que nadie cerraba.
        if (repository != null) {
            repository.close();
            repository = null;
        }
        super.onDestroy();
    }
}

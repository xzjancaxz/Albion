package com.dsh.albiontracker.data.photon;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Extrae ofertas de mercado de los textos JSON que manda el juego. */
public final class MarketScanner {

    private static final Pattern ORDER = Pattern.compile("\\{[^{}]*\"UnitPriceSilver\"[^{}]*\\}");
    private static final Pattern PRICE = Pattern.compile("\"UnitPriceSilver\"\\s*:\\s*(\\d+)");
    private static final Pattern ITEM = Pattern.compile("\"ItemTypeId\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern QUALITY = Pattern.compile("\"QualityLevel\"\\s*:\\s*(\\d+)");
    private static final Pattern AMOUNT = Pattern.compile("\"Amount\"\\s*:\\s*(\\d+)");
    private static final Pattern TYPE = Pattern.compile("\"AuctionType\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern ID = Pattern.compile("\"Id\"\\s*:\\s*(\\d+)");

    private MarketScanner() {
    }

    /** Ofertas completas encontradas en un bloque de bytes. */
    public static List<Map<String, Object>> scan(byte[] payload) {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        if (payload == null || payload.length < 80) {
            return out;
        }
        String text = new String(payload, java.nio.charset.StandardCharsets.ISO_8859_1);
        if (text.indexOf("UnitPriceSilver") < 0) {
            return out;
        }
        Matcher matcher = ORDER.matcher(text);
        while (matcher.find() && out.size() < 200) {
            String json = matcher.group();
            Map<String, Object> order = parse(json);
            if (order != null) {
                out.add(order);
            }
        }
        return out;
    }

    private static Map<String, Object> parse(String json) {
        Matcher item = ITEM.matcher(json);
        Matcher price = PRICE.matcher(json);
        if (!item.find() || !price.find()) {
            return null;
        }
        Map<String, Object> order = new LinkedHashMap<String, Object>();
        order.put("itemId", item.group(1));
        order.put("price", safeLong(price.group(1)));
        Matcher quality = QUALITY.matcher(json);
        order.put("quality", quality.find() ? (int) safeLong(quality.group(1)) : 1);
        Matcher amount = AMOUNT.matcher(json);
        order.put("amount", amount.find() ? (int) safeLong(amount.group(1)) : 0);
        Matcher type = TYPE.matcher(json);
        order.put("type", type.find() ? type.group(1) : "offer");
        Matcher id = ID.matcher(json);
        order.put("id", id.find() ? safeLong(id.group(1)) : 0L);
        return order;
    }

    private static long safeLong(String text) {
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException error) {
            return 0L;
        }
    }
}

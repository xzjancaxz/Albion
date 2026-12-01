package com.dsh.albiontracker.data.activity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Resumen guardado de una sesión de actividad terminada.
 *
 * <p>Se guarda al pulsar «Terminar sesión» para poder abrirla después en la
 * misma pantalla de Actividad. Formato de una línea, sin dependencias:
 * {@code 1|inicio|duración|plata|fama|loot|recogido|mobs|kills|muertes|runs|mapa|recogido:...|loot:...|mobs:...|fichas:...}.
 * Los mapas de objetos y las fichas de mob van acotados: es un resumen, no un
 * registro completo.</p>
 */
public final class SessionRecord {

    /** Versión del formato: si cambia, las líneas viejas se ignoran. */
    private static final String VERSION = "1";

    private static final int MAX_ITEMS = 12;
    private static final int MAX_TYPES = 20;
    private static final int MAX_KILLS = 120;

    public final long startMillis;
    public final long durationSeconds;
    public final long silver;
    public final long fame;
    public final int lootUnits;
    public final int gatheredUnits;
    public final int mobs;
    public final int kills;
    public final int deaths;
    public final int runs;
    public final String mapName;
    public final Map<Integer, Integer> gathered;
    public final Map<Integer, Integer> loot;
    public final Map<Integer, Integer> mobsByType;
    public final List<ActivitySession.MobKill> mobKills;

    private SessionRecord(long startMillis, long durationSeconds, long silver, long fame,
                          int lootUnits, int gatheredUnits, int mobs, int kills, int deaths,
                          int runs, String mapName, Map<Integer, Integer> gathered,
                          Map<Integer, Integer> loot, Map<Integer, Integer> mobsByType,
                          List<ActivitySession.MobKill> mobKills) {
        this.startMillis = startMillis;
        this.durationSeconds = durationSeconds;
        this.silver = silver;
        this.fame = fame;
        this.lootUnits = lootUnits;
        this.gatheredUnits = gatheredUnits;
        this.mobs = mobs;
        this.kills = kills;
        this.deaths = deaths;
        this.runs = runs;
        this.mapName = mapName == null ? "" : mapName;
        this.gathered = gathered;
        this.loot = loot;
        this.mobsByType = mobsByType;
        this.mobKills = mobKills;
    }

    /** Crea el resumen de una sesión que acaba de terminar. */
    public static SessionRecord of(ActivitySession.Snapshot snap, String mapName,
                                   long startMillis, long endMillis) {
        long duration = Math.max(0L, (endMillis - startMillis) / 1000L);
        return new SessionRecord(startMillis, duration,
                snap == null ? 0L : snap.silver(),
                snap == null ? 0L : snap.fame(),
                snap == null ? 0 : snap.lootUnits(),
                snap == null ? 0 : snap.gatheredUnits(),
                snap == null ? 0 : snap.mobs(),
                snap == null ? 0 : snap.kills(),
                snap == null ? 0 : snap.deaths(),
                snap == null ? 0 : snap.runs(),
                mapName,
                top(snap == null ? null : snap.gathered(), MAX_ITEMS),
                top(snap == null ? null : snap.loot(), MAX_ITEMS),
                top(snap == null ? null : snap.mobsByType(), MAX_TYPES),
                tail(snap == null ? null : snap.mobKills(), MAX_KILLS));
    }

    /** Cifra por hora de la sesión, o -1 si duró menos de un minuto. */
    public long silverPerHour() {
        return durationSeconds < 60L ? -1L : silver * 3600L / durationSeconds;
    }

    /** Fama por hora de la sesión, o -1 si duró menos de un minuto. */
    public long famePerHour() {
        return durationSeconds < 60L ? -1L : fame * 3600L / durationSeconds;
    }

    // ------------------------------------------------------------------
    // Serialización (una línea por sesión)
    // ------------------------------------------------------------------

    public String encode() {
        StringBuilder out = new StringBuilder();
        out.append(VERSION)
                .append('|').append(startMillis)
                .append('|').append(durationSeconds)
                .append('|').append(silver)
                .append('|').append(fame)
                .append('|').append(lootUnits)
                .append('|').append(gatheredUnits)
                .append('|').append(mobs)
                .append('|').append(kills)
                .append('|').append(deaths)
                .append('|').append(runs)
                .append('|').append(field(mapName))
                .append('|').append(items(gathered))
                .append('|').append(items(loot))
                .append('|').append(items(mobsByType))
                .append('|').append(kills(mobKills));
        return out.toString();
    }

    /** Lee una línea; devuelve {@code null} si está corrupta o es de otra versión. */
    public static SessionRecord decode(String line) {
        if (line == null || line.trim().length() == 0) {
            return null;
        }
        String[] parts = line.split("\\|", -1);
        if (parts.length < 16 || !VERSION.equals(parts[0].trim())) {
            return null;
        }
        try {
            return new SessionRecord(
                    Long.parseLong(parts[1].trim()),
                    Long.parseLong(parts[2].trim()),
                    Long.parseLong(parts[3].trim()),
                    Long.parseLong(parts[4].trim()),
                    Integer.parseInt(parts[5].trim()),
                    Integer.parseInt(parts[6].trim()),
                    Integer.parseInt(parts[7].trim()),
                    Integer.parseInt(parts[8].trim()),
                    Integer.parseInt(parts[9].trim()),
                    Integer.parseInt(parts[10].trim()),
                    parts[11],
                    readItems(parts[12]),
                    readItems(parts[13]),
                    readItems(parts[14]),
                    readKills(parts[15]));
        } catch (NumberFormatException wrong) {
            return null;
        }
    }

    /** El campo de texto no puede llevar el separador. */
    private static String field(String value) {
        return value == null ? "" : value.replace('|', '·').replace('\n', ' ').trim();
    }

    /** Los {@code n} valores mayores de un mapa, como {@code id:veces}. */
    private static Map<Integer, Integer> top(Map<Integer, Integer> source, int limit) {
        Map<Integer, Integer> out = new LinkedHashMap<Integer, Integer>();
        if (source == null || source.isEmpty()) {
            return out;
        }
        List<Map.Entry<Integer, Integer>> ordered =
                new ArrayList<Map.Entry<Integer, Integer>>(source.entrySet());
        java.util.Collections.sort(ordered, new java.util.Comparator<Map.Entry<Integer, Integer>>() {
            @Override
            public int compare(Map.Entry<Integer, Integer> left, Map.Entry<Integer, Integer> right) {
                return right.getValue().compareTo(left.getValue());
            }
        });
        for (int i = 0; i < ordered.size() && i < limit; i++) {
            out.put(ordered.get(i).getKey(), ordered.get(i).getValue());
        }
        return out;
    }

    private static List<ActivitySession.MobKill> tail(List<ActivitySession.MobKill> source,
                                                      int limit) {
        List<ActivitySession.MobKill> out = new ArrayList<ActivitySession.MobKill>();
        if (source == null || source.isEmpty()) {
            return out;
        }
        int from = Math.max(0, source.size() - limit);
        for (int i = from; i < source.size(); i++) {
            out.add(source.get(i));
        }
        return out;
    }

    private static String items(Map<Integer, Integer> values) {
        if (values == null || values.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (Map.Entry<Integer, Integer> entry : values.entrySet()) {
            if (out.length() > 0) {
                out.append(',');
            }
            out.append(entry.getKey()).append(':').append(entry.getValue());
        }
        return out.toString();
    }

    private static Map<Integer, Integer> readItems(String text) {
        Map<Integer, Integer> out = new LinkedHashMap<Integer, Integer>();
        if (text == null || text.trim().length() == 0) {
            return out;
        }
        String[] entries = text.split(",");
        for (int i = 0; i < entries.length; i++) {
            int colon = entries[i].indexOf(':');
            if (colon <= 0) {
                continue;
            }
            try {
                out.put(Integer.valueOf(entries[i].substring(0, colon).trim()),
                        Integer.valueOf(entries[i].substring(colon + 1).trim()));
            } catch (NumberFormatException wrong) {
                // entrada corrupta: se salta
            }
        }
        return out;
    }

    private static String kills(List<ActivitySession.MobKill> values) {
        if (values == null || values.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            ActivitySession.MobKill kill = values.get(i);
            if (out.length() > 0) {
                out.append(';');
            }
            out.append(kill.index).append(',')
                    .append(kill.maxHealth).append(',')
                    .append(kill.damage).append(',')
                    .append(kill.hits);
            if (kill.sources != null && !kill.sources.isEmpty()) {
                out.append(',');
                for (int j = 0; j < kill.sources.size(); j++) {
                    if (j > 0) {
                        out.append('+');
                    }
                    ActivitySession.MobKill.Source source = kill.sources.get(j);
                    out.append(source.objectId).append(':')
                            .append(sourceName(source.name)).append(':')
                            .append(source.damage).append(':')
                            .append(source.hits).append(':')
                            .append(source.self ? '1' : '0');
                }
            }
        }
        return out.toString();
    }

    /** El nombre no puede llevar los separadores del formato. */
    private static String sourceName(String name) {
        if (name == null) {
            return "";
        }
        String value = name.replace(':', ' ').replace('+', ' ')
                .replace(',', ' ').replace(';', ' ').replace('|', ' ').trim();
        return value.length() > 40 ? value.substring(0, 40) : value;
    }

    private static List<ActivitySession.MobKill> readKills(String text) {
        List<ActivitySession.MobKill> out = new ArrayList<ActivitySession.MobKill>();
        if (text == null || text.trim().length() == 0) {
            return out;
        }
        String[] entries = text.split(";");
        for (int i = 0; i < entries.length; i++) {
            String[] parts = entries[i].split(",", -1);
            if (parts.length < 4) {
                continue;
            }
            try {
                java.util.List<ActivitySession.MobKill.Source> sources =
                        new java.util.ArrayList<ActivitySession.MobKill.Source>();
                if (parts.length >= 5 && parts[4].trim().length() > 0) {
                    String[] rawSources = parts[4].split("\\+");
                    for (int j = 0; j < rawSources.length; j++) {
                        String[] source = rawSources[j].split(":", -1);
                        if (source.length < 5) {
                            continue;
                        }
                        sources.add(new ActivitySession.MobKill.Source(
                                Long.parseLong(source[0].trim()),
                                source[1],
                                Long.parseLong(source[2].trim()),
                                Integer.parseInt(source[3].trim()),
                                "1".equals(source[4].trim())));
                    }
                }
                out.add(new ActivitySession.MobKill(
                        Integer.parseInt(parts[0].trim()),
                        Integer.parseInt(parts[1].trim()),
                        Long.parseLong(parts[2].trim()),
                        Integer.parseInt(parts[3].trim()),
                        sources));
            } catch (NumberFormatException wrong) {
                // entrada corrupta: se salta
            }
        }
        return out;
    }
}

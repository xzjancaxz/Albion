package com.dsh.albiontracker.data.activity;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Acumuladores de una sesión de actividad: lo que pasa entre dos cambios de zona.
 *
 * <p>Los importes se guardan en crudo (escala 1/10000 en plata y fama) y se
 * convierten al pintarlos: así no se pierden decimales al ir sumando.</p>
 */
public final class ActivitySession {

    /** Escala de los importes que llegan en los paquetes. */
    public static final int SCALE = 10000;

    private long startedAt;
    private long silverRaw;
    private double fame;
    private int mobs;
    private int kills;
    private int deaths;
    /** Objetos recogidos: id numérico del juego → unidades. */
    private final Map<Integer, Integer> gathered = new LinkedHashMap<Integer, Integer>();
    /** Objetos de botín: id numérico del juego → unidades. */
    private final Map<Integer, Integer> loot = new LinkedHashMap<Integer, Integer>();
    /** Mobs matados: índice numérico del juego → veces. */
    private final Map<Integer, Integer> mobsById =
            new LinkedHashMap<Integer, Integer>();
    /** Mobs vivos de la sesión: objectId → índice, vida y daño que les hice. */
    private final Map<Long, MobState> mobStates =
            new LinkedHashMap<Long, MobState>();
    /**
     * Mobs ya contados como muertos (no se cuentan dos veces).
     *
     * <p>LinkedHashSet para acotarlo como cola FIFO: al pasar del tope se
     * descarta solo el id más viejo. Antes se hacía {@code clear()} y las
     * muertes ya contadas volvían a sumar en sesiones largas.</p>
     */
    private final Set<Long> mobsKilled = new LinkedHashSet<Long>();
    /** Ficha de cada muerte, para abrirla al tocar el mob en la pantalla. */
    private final java.util.List<MobKill> mobKillLog =
            new java.util.ArrayList<MobKill>();
    /** ObjectId → nombre de los personajes vistos en la zona (para el daño). */
    private final Map<Long, String> characterNames =
            new LinkedHashMap<Long, String>();

    /** Tope de mobs vivos recordados (ids por mapa; se vacían al cambiar). */
    private static final int MAX_MOB_STATES = 1500;
    /** Tope de fichas de muerte guardadas por sesión. */
    private static final int MAX_MOB_KILLS_SAVED = 400;

    /** {@code true} mientras hay sesión en curso (empezó al salir de ciudad). */
    private boolean active;
    /** Cuándo empezó la sesión en curso; con esto se calculan las cifras por hora. */
    private long activeSince;
    /** Mapas visitados dentro de la sesión. */
    private int runs;
    /** Último mapa visto (id de cluster que manda el juego). */
    private String zone = "";
    /**
     * Premium detectado en los eventos ({@code null} = todavía no se sabe).
     *
     * <p>La fama (evento 82, clave 5) y la plata (evento 62, clave 7) dicen si
     * el premio aplicó el bonus premium: eso identifica la cuenta sin que el
     * usuario tenga que decírselo a la app.</p>
     */
    private Boolean premium;

    /**
     * ObjectId de mi personaje en el mapa actual ({@code 0} = desconocido).
     *
     * <p>Lo pone {@code PcapStream} con cada {@code Join}: el juego cambia el
     * id en cada mapa. Sirve para no sumar la plata, la fama o la recolección
     * de otros jugadores que también llegan en los paquetes.</p>
     */
    private long objectId;

    /** Nombre del personaje, tal cual lo mandó la respuesta de Join. */
    private String characterName = "";

    public ActivitySession(long startedAt) {
        this.startedAt = startedAt;
    }

    /** Guarda el estado premium que reveló un evento (fama o plata). */
    public synchronized void setPremium(boolean value) {
        premium = Boolean.valueOf(value);
    }

    /**
     * Fija la identidad del personaje en el mapa actual.
     *
     * @param id   ObjectId del Join (0 = se olvida)
     * @param name nombre del Join (puede venir vacío)
     */
    public synchronized void setCharacter(long id, String name) {
        objectId = id > 0L ? id : 0L;
        characterName = name == null ? "" : name;
    }

    /** ObjectId de mi personaje en el mapa actual; 0 si aún no se conoce. */
    public synchronized long objectId() {
        return objectId;
    }

    /** Nombre del personaje según el Join; vacío si aún no se conoce. */
    public synchronized String characterName() {
        return characterName;
    }

    /** Premium detectado en esta sesión, o {@code null} si aún no se sabe. */
    public synchronized Boolean premiumKnown() {
        return premium;
    }

    /**
     * Plata en crudo (escala 1/10000): es como llega en los eventos.
     *
     * <p>Hoy la plata se suma solo desde {@code TakeSilver}, que es el evento
     * con impuestos y neto. {@code OtherGrabbedLoot} trae el mismo importe en
     * el mismo instante, así que se ignora para no duplicarlo. Antes existía
     * {@code addSilverUnits}, que multiplicaba por 10.000 creyendo que ese
     * botín venía en unidades: inflaba la cifra 10.000 veces.</p>
     */
    public synchronized void addSilverRaw(long raw) {
        if (raw > 0) {
            silverRaw += raw;
        }
    }

    public synchronized void addFame(double amount) {
        if (amount > 0 && !Double.isNaN(amount) && !Double.isInfinite(amount)) {
            fame += amount;
        }
    }

    public synchronized void addGathered(int itemId, int quantity) {
        if (itemId > 0 && quantity > 0) {
            Integer previous = gathered.get(Integer.valueOf(itemId));
            gathered.put(Integer.valueOf(itemId),
                    Integer.valueOf((previous == null ? 0 : previous.intValue()) + quantity));
        }
    }

    public synchronized void addLoot(int itemId, int quantity) {
        if (itemId > 0 && quantity > 0) {
            Integer previous = loot.get(Integer.valueOf(itemId));
            loot.put(Integer.valueOf(itemId),
                    Integer.valueOf((previous == null ? 0 : previous.intValue()) + quantity));
        }
    }

    /**
     * Anota un mob que aparece en el mapa (evento NewMob).
     *
     * <p>No cuenta como nada: guarda que ese objectId es un mob, su índice y su
     * vida, para la ficha que se abre al tocar el mob. La muerte llega después
     * en un {@code HealthUpdate}.</p>
     *
     * @param health    vida actual, o negativo si el paquete no la trae
     * @param maxHealth vida máxima, o negativo si no se conoce
     */
    public synchronized void seeMob(long objectId, int mobIndex,
                                    double health, double maxHealth) {
        if (objectId <= 0L) {
            return;
        }
        if (mobStates.size() > MAX_MOB_STATES) {
            java.util.Iterator<Long> eldest = mobStates.keySet().iterator();
            if (eldest.hasNext()) {
                eldest.next();
                eldest.remove();
            }
        }
        Long key = Long.valueOf(objectId);
        MobState state = mobStates.get(key);
        if (state == null) {
            state = new MobState(mobIndex);
            mobStates.put(key, state);
        } else if (mobIndex > 0) {
            state.index = mobIndex;
        }
        if (maxHealth > 0d) {
            state.maxHealth = maxHealth;
        }
        if (health >= 0d) {
            state.health = health;
        }
    }

    /**
     * Apunta el nombre de un personaje visto en la zona ({@code NewCharacter}).
     *
     * <p>Sirve para poner nombre a quien hace daño en la ficha del mob.</p>
     */
    public synchronized void noteCharacter(long objectId, String name) {
        if (objectId <= 0L) {
            return;
        }
        String value = name == null ? "" : name.trim();
        if (value.length() == 0) {
            return;
        }
        if (value.length() > 40) {
            value = value.substring(0, 40);
        }
        if (characterNames.size() > 250) {
            java.util.Iterator<Long> eldest = characterNames.keySet().iterator();
            if (eldest.hasNext()) {
                eldest.next();
                eldest.remove();
            }
        }
        characterNames.put(Long.valueOf(objectId), value);
    }

    /** Nombre del personaje si se ha visto, o {@code null}. */
    public synchronized String characterName(long objectId) {
        String value = characterNames.get(Long.valueOf(objectId));
        return value == null || value.length() == 0 ? null : value;
    }

    /** ¿Ese objectId es un mob que ya hemos visto aparecer? */
    public synchronized boolean knowsMob(long objectId) {
        return mobStates.containsKey(Long.valueOf(objectId));
    }

    /**
     * Acumula daño a un mob, con quién lo hizo.
     *
     * <p>El daño de todos los que aparezcan se guarda para el desglose de la
     * ficha; el de mi personaje se guarda aparte porque es el que se enseña
     * como «daño que le hiciste».</p>
     *
     * @param causerId quién causó el golpe (objectId)
     * @param self     {@code true} si el que golpea es mi personaje
     */
    public synchronized void damageMob(long objectId, long causerId, double amount,
                                       boolean self) {
        if (objectId <= 0L || !(amount > 0d)) {
            return;
        }
        MobState state = mobStates.get(Long.valueOf(objectId));
        if (state == null) {
            return;
        }
        long damage = Math.round(amount);
        if (self) {
            state.damage += damage;
            state.hits++;
        }
        if (causerId <= 0L) {
            return;
        }
        if (state.byCauser.size() > 12 && !state.byCauser.containsKey(Long.valueOf(causerId))) {
            return; // tope defensivo por mob
        }
        Damage entry = state.byCauser.get(Long.valueOf(causerId));
        if (entry == null) {
            entry = new Damage();
            state.byCauser.put(Long.valueOf(causerId), entry);
        }
        entry.amount += damage;
        entry.hits++;
        entry.self = entry.self || self;
    }

    /** ¿Le había hecho daño antes de este golpe? */
    public synchronized boolean damagedMob(long objectId) {
        MobState state = mobStates.get(Long.valueOf(objectId));
        return state != null && state.damage > 0L;
    }

    /**
     * Anota la muerte de un mob.
     *
     * <p>Solo cuenta si es un mob que se vio aparecer y no se había contado ya:
     * el mismo objectId llega varias veces (último golpe, muerte, etc.).</p>
     *
     * @return {@code true} si la muerte suma
     */
    public synchronized boolean addMobKill(long objectId) {
        MobState state = mobStates.get(Long.valueOf(objectId));
        if (objectId <= 0L || state == null) {
            return false;
        }
        if (!mobsKilled.add(Long.valueOf(objectId))) {
            return false;
        }
        if (mobsKilled.size() > 4000) {
            // Tope defensivo: los ids son por mapa y se vacían al cambiar.
            // Se descarta solo el más viejo para no volver a contar los demás.
            java.util.Iterator<Long> eldest = mobsKilled.iterator();
            if (eldest.hasNext()) {
                eldest.next();
                eldest.remove();
            }
        }
        mobs++;
        if (state.index > 0 && mobsById.size() <= 400) {
            Integer key = Integer.valueOf(state.index);
            Integer previous = mobsById.get(key);
            mobsById.put(key, Integer.valueOf(previous == null ? 1 : previous.intValue() + 1));
        }
        if (mobKillLog.size() >= MAX_MOB_KILLS_SAVED) {
            mobKillLog.remove(0);
        }
        mobKillLog.add(new MobKill(state.index,
                state.maxHealth > 0d ? (int) Math.round(state.maxHealth) : -1,
                state.damage, state.hits, sources(state)));
        return true;
    }

    /**
     * Mobs vistos: índice del juego → veces.
     *
     * <p>Es una copia: la pantalla la recorre mientras el hilo de captura sigue
     * sumando, y devolver el mapa vivo provocaba
     * {@link java.util.ConcurrentModificationException}.</p>
     */
    public synchronized Map<Integer, Integer> mobsByType() {
        return new LinkedHashMap<Integer, Integer>(mobsById);
    }

    /** Fichas de las muertes de la sesión (copia). */
    public synchronized java.util.List<MobKill> mobKills() {
        return new java.util.ArrayList<MobKill>(mobKillLog);
    }

    /**
     * Deja los acumuladores a cero sin tocar la identidad del personaje.
     *
     * <p>Se usa al terminar una sesión: las cifras de la siguiente empiezan
     * limpias, pero el ObjectId del mapa y el premium se conservan (los pone el
     * Join, no la sesión).</p>
     */
    public synchronized void clearCounters() {
        silverRaw = 0L;
        fame = 0d;
        mobs = 0;
        kills = 0;
        deaths = 0;
        gathered.clear();
        loot.clear();
        mobsById.clear();
        mobStates.clear();
        mobsKilled.clear();
        mobKillLog.clear();
        runs = 0;
    }

    /** Estado de un mob vivo: índice, vida, daño mío y daño por causante. */
    private static final class MobState {
        int index;
        double health = -1d;
        double maxHealth = -1d;
        long damage;
        int hits;
        final Map<Long, Damage> byCauser = new LinkedHashMap<Long, Damage>();

        MobState(int index) {
            this.index = index;
        }
    }

    /** Daño acumulado de un causante sobre un mob. */
    private static final class Damage {
        long amount;
        int hits;
        boolean self;
    }

    /** Convierte el daño por causante en la lista de la ficha, de mayor a menor. */
    private java.util.List<MobKill.Source> sources(MobState state) {
        java.util.List<MobKill.Source> out = new java.util.ArrayList<MobKill.Source>();
        for (Map.Entry<Long, Damage> entry : state.byCauser.entrySet()) {
            long id = entry.getKey().longValue();
            Damage damage = entry.getValue();
            String name = characterNames.get(entry.getKey());
            out.add(new MobKill.Source(id, name == null ? "" : name,
                    damage.amount, damage.hits, damage.self));
        }
        java.util.Collections.sort(out, new java.util.Comparator<MobKill.Source>() {
            @Override
            public int compare(MobKill.Source left, MobKill.Source right) {
                return Long.compare(right.damage, left.damage);
            }
        });
        if (out.size() > 8) {
            return new java.util.ArrayList<MobKill.Source>(out.subList(0, 8));
        }
        return out;
    }

    /** Ficha de una muerte: vida máxima, daño mío y desglose por causante. */
    public static final class MobKill {
        public final int index;
        /** Vida máxima del mob; -1 si el paquete no la traía. */
        public final int maxHealth;
        /** Daño que le hice yo (suma de golpes). */
        public final long damage;
        public final int hits;
        /** Daño de cada personaje que le pegó, de mayor a menor. */
        public final java.util.List<Source> sources;

        MobKill(int index, int maxHealth, long damage, int hits,
                java.util.List<Source> sources) {
            this.index = index;
            this.maxHealth = maxHealth;
            this.damage = damage;
            this.hits = hits;
            this.sources = sources;
        }

        /** Daño de un personaje (o de quien sea) sobre el mob. */
        public static final class Source {
            public final long objectId;
            /** Nombre si se vio al personaje; vacío si no. */
            public final String name;
            public final long damage;
            public final int hits;
            /** {@code true} si es mi personaje. */
            public final boolean self;

            public Source(long objectId, String name, long damage, int hits, boolean self) {
                this.objectId = objectId;
                this.name = name == null ? "" : name;
                this.damage = damage;
                this.hits = hits;
                this.self = self;
            }
        }
    }

    public synchronized void addKill() {
        kills++;
    }

    public synchronized void addDeath() {
        deaths++;
    }

    public synchronized long startedAt() {
        return startedAt;
    }

    /**
     * Vacía los acumuladores y fija un inicio nuevo.
     *
     * <p>La instancia vive todo el proceso, así que sin esto la "actividad de
     * esta captura" sumaba también las anteriores y la pantalla de Actividad
     * enseñaba el personaje y la zona de la sesión previa.</p>
     */
    public synchronized void reset(long newStartedAt) {
        startedAt = newStartedAt;
        silverRaw = 0L;
        fame = 0d;
        mobs = 0;
        kills = 0;
        deaths = 0;
        gathered.clear();
        loot.clear();
        mobsById.clear();
        mobStates.clear();
        mobsKilled.clear();
        mobKillLog.clear();
        active = false;
        activeSince = 0L;
        runs = 0;
        zone = "";
        premium = null;
        // objectId/characterName NO se tocan: «Nueva sesión» se pulsa en mitad
        // del mapa y sin identidad dejarían de contarse plata y fama.
    }

    /* Plata neta (ya dividida). */
    // ------------------------------------------------------------------
    // Sesión, runs y por hora
    // ------------------------------------------------------------------

    /**
     * Abre la sesión si no estaba abierta.
     *
     * <p>El juego dice cuándo sales de ciudad (operación {@code ChangeCluster}):
     * ahí empieza la sesión sola, como en el cliente de referencia. Los mapas
     * seguidos cuentan como un run cada uno mientras la sesión está viva.</p>
     *
     * @return {@code true} si la ha abierto ahora (no estaba)
     */
    public synchronized boolean startSession(long now) {
        if (active) {
            return false;
        }
        active = true;
        activeSince = now > 0L ? now : System.currentTimeMillis();
        runs = 0;
        return true;
    }

    /** Cierra la sesión (sin borrar las cifras: se guardan al cerrar). */
    public synchronized boolean endSession() {
        if (!active) {
            return false;
        }
        active = false;
        return true;
    }

    public synchronized boolean active() {
        return active;
    }

    /** Cuándo empezó la sesión en curso (0 si no hay). */
    public synchronized long activeSince() {
        return active ? activeSince : 0L;
    }

    /** Segundos que lleva viva la sesión en curso. */
    public synchronized long activeSeconds(long now) {
        if (!active || activeSince <= 0L) {
            return 0L;
        }
        long millis = (now > 0L ? now : System.currentTimeMillis()) - activeSince;
        return millis > 0L ? millis / 1000L : 0L;
    }

    /**
     * Registra el mapa en el que se acaba de entrar.
     *
     * @param clusterId id de la zona tal cual lo manda el juego
     * @param town      {@code true} si es ciudad, isla o refugio (no cuenta run)
     * @return {@code true} si cuenta como run nuevo (zona distinta, sesión viva y
     *         no es ciudad)
     */
    public synchronized boolean enterZone(String clusterId, boolean town) {
        String value = clusterId == null ? "" : clusterId.trim();
        if (value.length() == 0 || value.equals(zone)) {
            return false;
        }
        zone = value;
        // Los objectId son ataduras del mapa: al cambiar, los viejos dejan de
        // valer y podrían coincidir con otra entidad del mapa nuevo. Ojo: las
        // fichas ya conseguidas (mobKillLog) NO se tocan, son de la sesión.
        mobStates.clear();
        mobsKilled.clear();
        if (!active || town) {
            // En ciudad no se cuenta run: la sesión sigue viva si ya estaba,
            // pero pasar por pueblo no suma mapas.
            return false;
        }
        runs++;
        return true;
    }

    public synchronized String zone() {
        return zone;
    }

    /**
     * Aplica un cambio de zona del juego (operación {@code ChangeCluster}).
     *
     * <p>Es el punto único del flujo automático: si el destino no es ciudad,
     * abre la sesión sola (como en el cliente de referencia) y registra el
     * mapa como run; si es ciudad, isla o refugio, solo registra la zona y no
     * cuenta run. Sin Android ni acceso a paquetes, para poder probarlo con
     * parámetros explícitos.</p>
     *
     * @param location id de la zona tal cual lo manda el juego
     * @param town     {@code true} si es ciudad, isla o refugio
     * @param now      instante del cambio en ms; {@code <= 0} usa la hora actual
     * @return {@code true} si la sesión se ha abierto ahora (salida de ciudad);
     *         {@code false} si ya estaba abierta, si era ciudad o si la zona
     *         viene vacía
     */
    public synchronized boolean applyClusterChange(String location, boolean town, long now) {
        String value = location == null ? "" : location.trim();
        if (value.length() == 0) {
            return false;
        }
        if (town) {
            enterZone(value, true);
            return false;
        }
        boolean opened = startSession(now);
        enterZone(value, false);
        return opened;
    }

    public synchronized int runs() {
        return runs;
    }

    /**
     * Cifra por hora de lo acumulado.
     *
     * <p>Con menos de un minuto de sesión no se calcula: dividir por casi cero
     * daría cifras absurdas.</p>
     */
    public synchronized long perHour(long total, long now) {
        long seconds = activeSeconds(now);
        if (seconds < 60L) {
            return -1L;
        }
        return total * 3600L / seconds;
    }

    public synchronized long silver() {
        return silverRaw / SCALE;
    }

    /** Fama ganada (ya redondeada a unidades). */
    public synchronized long fameTotal() {
        return Math.round(fame);
    }

    public synchronized int mobs() {
        return mobs;
    }

    public synchronized int kills() {
        return kills;
    }

    public synchronized int deaths() {
        return deaths;
    }

    /**
     * Objetos recogidos: índice numérico del juego → unidades (copia).
     *
     * <p>Copia y no el mapa vivo: la UI itera mientras el capturador añade.</p>
     */
    public synchronized Map<Integer, Integer> gathered() {
        return new LinkedHashMap<Integer, Integer>(gathered);
    }

    /** Objetos de botín: índice numérico del juego → unidades (copia). */
    public synchronized Map<Integer, Integer> loot() {
        return new LinkedHashMap<Integer, Integer>(loot);
    }

    /** Unidades recogidas en total. */
    public synchronized int gatheredUnits() {
        int total = 0;
        for (Integer units : gathered.values()) {
            total += units.intValue();
        }
        return total;
    }

    /** Unidades de botín en total. */
    public synchronized int lootUnits() {
        int total = 0;
        for (Integer units : loot.values()) {
            total += units.intValue();
        }
        return total;
    }

    /** ¿Hay algo que valga la pena guardar? */
    public synchronized boolean isEmpty() {
        return silverRaw == 0 && fame <= 0 && mobs == 0 && kills == 0 && deaths == 0
                && gathered.isEmpty() && loot.isEmpty();
    }

    /**
     * Copia inmutable de las cifras, lista para pintar.
     *
     * <p>La pantalla de Actividad la lee desde el hilo de interfaz mientras el
     * hilo de captura sigue sumando: sin esta copia habría que leer campo a
     * campo un objeto que está cambiando.</p>
     */
    public synchronized Snapshot snapshot() {
        return new Snapshot(silverRaw, fame, mobs, kills, deaths,
                gatheredUnits(), lootUnits(), startedAt, active, activeSince, runs, zone,
                new java.util.LinkedHashMap<Integer, Integer>(gathered),
                new java.util.LinkedHashMap<Integer, Integer>(loot),
                new java.util.LinkedHashMap<Integer, Integer>(mobsById),
                new java.util.ArrayList<MobKill>(mobKillLog));
    }

    /** Cifras de una sesión, congeladas. */
    public static final class Snapshot {
        private final long silverRaw;
        private final double fame;
        private final int mobs;
        private final int kills;
        private final int deaths;
        private final int gatheredUnits;
        private final int lootUnits;
        private final long startedAt;
        private final boolean active;
        private final long activeSince;
        private final int runs;
        private final String zone;
        private final java.util.Map<Integer, Integer> gathered;
        private final java.util.Map<Integer, Integer> loot;
        private final java.util.Map<Integer, Integer> mobsByType;
        private final java.util.List<MobKill> mobKills;

        Snapshot(long silverRaw, double fame, int mobs, int kills, int deaths,
                 int gatheredUnits, int lootUnits, long startedAt, boolean active,
                 long activeSince, int runs, String zone,
                 java.util.Map<Integer, Integer> gathered,
                 java.util.Map<Integer, Integer> loot,
                 java.util.Map<Integer, Integer> mobsByType,
                 java.util.List<MobKill> mobKills) {
            this.silverRaw = silverRaw;
            this.fame = fame;
            this.mobs = mobs;
            this.kills = kills;
            this.deaths = deaths;
            this.gatheredUnits = gatheredUnits;
            this.lootUnits = lootUnits;
            this.startedAt = startedAt;
            this.active = active;
            this.activeSince = activeSince;
            this.runs = runs;
            this.zone = zone;
            this.gathered = gathered;
            this.loot = loot;
            this.mobsByType = mobsByType;
            this.mobKills = mobKills;
        }

        public boolean active() {
            return active;
        }

        public int runs() {
            return runs;
        }

        /** Objetos recogidos: índice numérico del juego → unidades. */
        public java.util.Map<Integer, Integer> gathered() {
            return gathered;
        }

        /** Objetos de botín: índice numérico del juego → unidades. */
        public java.util.Map<Integer, Integer> loot() {
            return loot;
        }

        /** Mobs vistos: índice del juego → veces. */
        public java.util.Map<Integer, Integer> mobsByType() {
            return mobsByType;
        }

        /** Ficha de cada muerte (vida máxima, daño mío y golpes). */
        public java.util.List<MobKill> mobKills() {
            return mobKills;
        }

        public String zone() {
            return zone;
        }

        /** Plata acumulada, ya en unidades (no en crudo). */
        public long silver() {
            return silverRaw / SCALE;
        }

        /**
         * Fama acumulada, redondeada igual que {@link ActivitySession#fameTotal()}.
         *
         * <p>Antes truncaba aquí mientras la sesión redondeaba: el resumen
         * guardado podía diferir en 1 de lo que enseñaba la pantalla.</p>
         */
        public long fame() {
            return fame <= 0d ? 0L : Math.round(fame);
        }

        public int mobs() {
            return mobs;
        }

        public int kills() {
            return kills;
        }

        public int deaths() {
            return deaths;
        }

        public int gatheredUnits() {
            return gatheredUnits;
        }

        public int lootUnits() {
            return lootUnits;
        }

        public long startedAt() {
            return startedAt;
        }

        /** Segundos de sesión en curso (0 si no hay). */
        public long activeSeconds(long now) {
            if (!active || activeSince <= 0L) {
                return 0L;
            }
            long seconds = ((now > 0L ? now : System.currentTimeMillis()) - activeSince) / 1000L;
            return seconds > 0L ? seconds : 0L;
        }

        /**
         * Plata por hora de la sesión en curso, o -1 si aún no hay un minuto.
         *
         * <p>Con menos de un minuto la división daría cifras absurdas.</p>
         */
        public long silverPerHour(long now) {
            long seconds = activeSeconds(now);
            return seconds < 60L ? -1L : silver() * 3600L / seconds;
        }

        /** Fama por hora de la sesión en curso, o -1 si aún no hay un minuto. */
        public long famePerHour(long now) {
            long seconds = activeSeconds(now);
            return seconds < 60L ? -1L : fame() * 3600L / seconds;
        }

        /** {@code true} si no ha llegado ningún evento todavía. */
        public boolean isEmpty() {
            return silverRaw <= 0L && fame <= 0d && mobs <= 0 && kills <= 0
                    && deaths <= 0 && gatheredUnits <= 0 && lootUnits <= 0;
        }
    }
}

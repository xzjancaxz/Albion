package com.dsh.albiontracker.data.activity;

import com.dsh.albiontracker.AppLog;
import com.dsh.albiontracker.data.photon.PhotonMessage;

import java.util.Map;

/**
 * Traduce los eventos Photon de Albion a acumuladores de {@link ActivitySession}.
 *
 * <p>Los códigos y las claves de parámetro están tomados del proyecto
 * AFMDataClientCore (público): {@code EventCodes.cs} para los números y las
 * clases de {@code Packets/Events} para el significado de cada clave.</p>
 *
 * <p>La plata y la fama llegan en escala 1/10000 y con campos opcionales: un
 * campo ausente no es un cero, es "no se sabe", y en ese caso el evento no se
 * cuenta (mejor no sumar que sumar mal).</p>
 *
 * <p><b>Diagnóstico:</b> solo quedan avisos únicos (por ejemplo, sin ObjectId
 * propio) y una línea al contar la muerte de un mob. No se escribe una línea
 * con todos los parámetros por evento: eso saturaba AppLog/logcat y frenaba el
 * hilo de captura.</p>
 */
public final class ActivityEvents {

    /** Etiqueta del registro de diagnóstico (temporal). */
    private static final String DIAG = "DIAG-Actividad";

    public static final int LEAVE = 1;
    /** Daño o curación a una entidad: es donde llega la muerte de un mob. */
    public static final int HEALTH_UPDATE = 6;
    public static final int NEW_CHARACTER = 29;
    public static final int HARVEST_FINISHED = 61;
    public static final int TAKE_SILVER = 62;
    public static final int UPDATE_FAME = 82;
    public static final int NEW_LOOT = 98;
    public static final int NEW_MOB = 123;
    public static final int KILLED_PLAYER = 163;
    public static final int DIED = 164;
    public static final int OTHER_GRABBED_LOOT = 278;

    private ActivityEvents() {
    }

    /**
     * Aplica el evento a la sesión.
     *
     * @return {@code true} si era un evento de actividad y se ha contado
     */
    public static boolean apply(PhotonMessage message, ActivitySession session) {
        if (message == null || session == null) {
            return false;
        }
        if (!session.active()) {
            // Sin sesión en curso no se suma nada: al terminar una sesión las
            // cifras quedan a cero y no se llenan por detrás.
            return false;
        }
        int code = message.eventCode;
        if (message.params == null) {
            return false;
        }
        try {
            switch (code) {
                case TAKE_SILVER:
                    return applySilver(message.params, session);
                case UPDATE_FAME:
                    return applyFame(message.params, session);
                case NEW_MOB:
                    return applyMob(message.params, session);
                case HEALTH_UPDATE:
                    return applyHealth(message.params, session);
                case HARVEST_FINISHED:
                    return applyHarvest(message.params, session);
                case OTHER_GRABBED_LOOT:
                    return applyGrabbedLoot(message.params, session);
                case KILLED_PLAYER:
                    // Clave 0 = asesino, 1 = víctima.
                    if (!isMine(code, session, message.params, 0)) {
                        return false;
                    }
                    session.addKill();
                    return true;
                case DIED:
                    // Clave 0 no es el actor: en Died la víctima es la 1 y el
                    // asesino la 9.
                    if (!isMine(code, session, message.params, 1)) {
                        return false;
                    }
                    session.addDeath();
                    return true;
                default:
                    return false;
            }
        } catch (RuntimeException error) {
            AppLog.failure("Actividad", "ActivityEvents#" + code, error);
            return false;
        }
    }

    /**
     * Plata: bruto menos impuestos de zona, guild y alianza.
     *
     * <p>Claves: 0 actor, 3 bruto, 4 zona, 5 guild, 6 alianza, 7 premium,
     * 8 multiplicador. Un impuesto ausente es cero; si el bruto no se puede
     * leer, el evento no cuenta. Todo viene en escala 1/10000.</p>
     */
    private static boolean applySilver(Map<Integer, Object> params, ActivitySession session) {
        if (!isMine(TAKE_SILVER, session, params, 0)) {
            return false;
        }
        Object premiumFlag = params.get(Integer.valueOf(7));
        if (premiumFlag instanceof Boolean) {
            session.setPremium(((Boolean) premiumFlag).booleanValue());
        }
        Long gross = longValue(params, 3);
        if (gross == null || gross.longValue() < 0) {
            return false;
        }
        long cluster = orZero(longValue(params, 4));
        long guild = orZero(longValue(params, 5));
        long alliance = orZero(longValue(params, 6));
        long net = gross.longValue() - cluster - guild - alliance;
        if (net <= 0) {
            return false;
        }
        session.addSilverRaw(net);
        return true;
    }

    /**
     * Fama: {@code (zona + premium + bolsa) × (1 + factor)}.
     *
     * <p>Claves: 0 actor, 2 fama de zona con su multiplicador, 3 fama de zona
     * sin multiplicar, 5 premium, 10 bolsa, 17 factor de bonus. La clave 1 es
     * un acumulado histórico del personaje y NO se usa como ganancia.</p>
     *
     * <p>El 50 % de premium se calcula sobre la <b>fama de zona sin
     * multiplicar</b> (clave 3), no sobre la clave 2: la 2 ya lleva el
     * multiplicador de zona, así que usarla de base inflaba el bonus. Si el
     * paquete no trae la clave 3 se usa la 2 como respaldo (comportamiento
     * anterior a leer la 3).</p>
     */
    private static boolean applyFame(Map<Integer, Object> params, ActivitySession session) {
        if (!isMine(UPDATE_FAME, session, params, 0)) {
            return false;
        }
        // MEDIO-04: la clave 5 es opcional y «ausente» significa «no se sabe»,
        // no «no premium». Antes booleanValue() devolvía false cuando faltaba y
        // ese false se propagaba a Ajustes (cambiaba el impuesto 4%/8%). Solo se
        // aplica si la clave viene con Boolean o Number.
        Object premiumFlag = params.get(Integer.valueOf(5));
        if (premiumFlag instanceof Boolean || premiumFlag instanceof Number) {
            session.setPremium(booleanValue(params, 5));
        }
        Long withMultiplier = longValue(params, 2);
        if (withMultiplier == null || withMultiplier.longValue() < 0) {
            return false;
        }
        double zone = withMultiplier.longValue() / (double) ActivitySession.SCALE;
        // Clave 3 = fama de zona sin el multiplicador: es la base correcta
        // para el 50 % de premium.
        Long zoneBase = longValue(params, 3);
        double premiumBase = zoneBase != null && zoneBase.longValue() >= 0
                ? zoneBase.longValue() / (double) ActivitySession.SCALE : zone;
        Double sack = doubleValue(params, 10);
        // «Clave 5 ausente» significa «no se sabe», no «no premium». Si el
        // paquete no la trae se usa lo que la sesión ya sepa (por ejemplo, de
        // un TakeSilver anterior); solo es false si algún evento lo dijo o si
        // todavía no se sabe nada.
        boolean premium;
        if (premiumFlag instanceof Boolean || premiumFlag instanceof Number) {
            premium = booleanValue(params, 5);
        } else {
            Boolean known = session.premiumKnown();
            premium = known != null && known.booleanValue();
        }
        Double factor = doubleValue(params, 17);
        double premiumFame = premium ? premiumBase * 0.5d : 0d;
        // La bolsa (clave 10) llega en crudo, igual que la fama de zona.
        double sackFame = sack == null ? 0d : sack.doubleValue() / ActivitySession.SCALE;
        double bonusFactor = 1d + (factor == null ? 0d : factor.doubleValue());
        double award = (zone + premiumFame + sackFame) * bonusFactor;
        if (!(award > 0)) {
            return false;
        }
        session.addFame(award);
        return true;
    }

    /**
     * Mobs: se apunta el mob que aparece, pero <b>no</b> se cuenta.
     *
     * <p>NewMob (123) es «el mob apareció en tu vista», no «lo mataste»: en una
     * sesión de 3 minutos llegaban 20 apariciones (y 5 repetidas) con 4-5
     * muertes reales. El contador de mobs cuenta solo las muertes, que llegan
     * en {@code HealthUpdate} (ver {@link #applyHealth}).</p>
     */
    private static boolean applyMob(Map<Integer, Object> params, ActivitySession session) {
        long objectId = orZero(longValue(params, 0));
        int index = (int) orZero(longValue(params, 1));
        Double health = doubleValue(params, 13);
        Double maxHealth = doubleValue(params, 14);
        session.seeMob(objectId, index,
                health == null ? -1d : health.doubleValue(),
                maxHealth == null ? -1d : maxHealth.doubleValue());
        return false;
    }

    /**
     * Daño (evento 6): detecta la muerte de un mob y si es mía o de otro.
     *
     * <p>Claves: 0 objetivo, 2 daño (negativo), 3 vida resultante (puede
     * faltar en el golpe final), 6 quién lo causa. Un mob cuenta como matado
     * si es un mob que vimos aparecer y:
     * <ul>
     *   <li>la vida resultante llega a 0, o</li>
     *   <li>el golpe viene sin vida resultante y ya le habíamos pegado (así
     *       marca el juego el último golpe),</li>
     * </ul>
     * y además el golpe es mío o le había hecho daño antes. La muerte de un
     * mob de otro jugador no se cuenta.</p>
     */
    private static boolean applyHealth(Map<Integer, Object> params, ActivitySession session) {
        long target = orZero(longValue(params, 0));
        if (target <= 0L) {
            return false;
        }
        Double delta = doubleValue(params, 2);
        if (delta == null) {
            return false;
        }
        Double result = doubleValue(params, 3);
        long causer = orZero(longValue(params, 6));
        long mine = session.objectId();
        boolean wasDamaged = session.damagedMob(target);
        if (!session.knowsMob(target)) {
            return false; // un jugador u otra entidad: aquí no es un mob
        }
        if (delta.doubleValue() < 0d) {
            // Se apunta el daño de todos (para el desglose por personaje) y se
            // marca si el que golpea soy yo.
            session.damageMob(target, causer, -delta.doubleValue(),
                    mine > 0L && causer == mine);
        }
        boolean terminal = result != null
                ? result.doubleValue() <= 0d
                : delta.doubleValue() < 0d && wasDamaged;
        if (!terminal) {
            return false;
        }
        if (mine <= 0L) {
            warnOnce("sin-objectid-mob", "EventCode=6 (HealthUpdate): muerte de mob sin contar:"
                    + " el ObjectId propio es desconocido (cambia de mapa una vez)");
            return false;
        }
        if (causer != mine && !wasDamaged) {
            return false; // lo mató otro y no participe
        }
        boolean counted = session.addMobKill(target);
        if (counted) {
            console("mob matado · " + paramLine(params));
        }
        return counted;
    }

    /**
     * Recolección: clave 0 actor, 3 recurso, 4 objeto, 5 estándar, 6 bonus de
     * recolección, 7 bonus premium. Se suman las tres cantidades.
     */
    private static boolean applyHarvest(Map<Integer, Object> params, ActivitySession session) {
        if (!isMine(HARVEST_FINISHED, session, params, 0)) {
            return false;
        }
        Long item = longValue(params, 4);
        if (item == null || item.longValue() <= 0) {
            return false;
        }
        int quantity = (int) (orZero(longValue(params, 5))
                + orZero(longValue(params, 6))
                + orZero(longValue(params, 7)));
        if (quantity <= 0) {
            return false;
        }
        session.addGathered(item.intValue(), quantity);
        return true;
    }

    /**
     * Botín cogido (OtherGrabbedLoot): claves 0 actor, 4 objeto, 5 cantidad y
     * 3 es plata. Las claves 1 y 2 son los nombres del cuerpo y del jugador,
     * no el objeto.
     *
     * <p>El evento NewLoot (98) no lleva objeto ni cantidad (solo el id del
     * cuerpo y su nombre), así que el botín se cuenta únicamente aquí.</p>
     *
     * <p>La plata del suelo (clave 3 = {@code true}) no se suma: el juego
     * manda también un TakeSilver con el mismo importe en el mismo instante
     * (en las capturas reales hay exactamente los mismos 278 que 62), así que
     * sumar los dos duplicaría la cifra. TakeSilver es la fuente buena porque
     * trae impuestos y neto. Antes además se multiplicaba por 10.000, con lo
     * que la plata del suelo salía 10.000 veces más grande.</p>
     */
    private static boolean applyGrabbedLoot(Map<Integer, Object> params, ActivitySession session) {
        if (!isMine(OTHER_GRABBED_LOOT, session, params, 0)) {
            return false;
        }
        Long amount = longValue(params, 5);
        if (amount == null || amount.longValue() <= 0) {
            return false;
        }
        boolean silver = booleanValue(params, 3);
        if (silver) {
            // Ya llega como TakeSilver (62): contarlo aquí lo sumaría dos veces.
            return false;
        }
        Long item = longValue(params, 4);
        if (item == null || item.longValue() <= 0) {
            return false;
        }
        session.addLoot(item.intValue(), amount.intValue());
        return true;
    }

    /**
     * ¿El evento es de mi personaje?
     *
     * <p>Compara el ObjectId del actor con el mío (el del último Join). Sin
     * ObjectId propio todavía no se cuenta nada: si la app se abrió con el
     * personaje ya dentro del mapa, los paquetes traen la plata y el botín de
     * todos los jugadores de la zona (en una captura real, 19 eventos de plata
     * de otros antes del primer Join) y sumarlos daría una cifra falsa. Se
     * avisa una vez por código; el Join del siguiente cambio de mapa lo
     * arregla. Si el parámetro del actor no viene en la tabla, el evento
     * tampoco se cuenta: sin actor no se puede saber de quién es.</p>
     *
     * @param code     código del evento (solo para el aviso)
     * @param actorKey clave del parámetro que lleva el ObjectId del actor
     */
    private static boolean isMine(int code, ActivitySession session,
                                  Map<Integer, Object> params, int actorKey) {
        long mine = session.objectId();
        Long actor = longValue(params, actorKey);
        if (mine <= 0L) {
            warnOnce("sin-objectid-" + code, "EventCode=" + code + " (" + name(code)
                    + "): NO se cuenta todavía porque el ObjectId propio es desconocido."
                    + " Abriste la app con el personaje ya dentro del mapa: cambia de mapa"
                    + " una vez (o inicia la captura antes de entrar) para que llegue el Join");
            return false;
        }
        if (actor == null) {
            // Sin la clave del actor no se puede saber de quién es el evento:
            // una tabla de parámetros incompleta no debe atribuir plata, fama,
            // kills ni muertes al personaje propio.
            return false;
        }
        if (actor.longValue() != mine) {
            // Evento de otro jugador: no se cuenta y no se deja una línea por
            // evento (saturaba AppLog/logcat en el hilo de captura).
            return false;
        }
        return true;
    }

    private static long orZero(Long value) {
        return value == null ? 0L : value.longValue();
    }

    /** Número entero del parámetro, o {@code null} si falta o no es número. */
    static Long longValue(Map<Integer, Object> params, int key) {
        Object value = params.get(Integer.valueOf(key));
        if (value instanceof Number) {
            return Long.valueOf(((Number) value).longValue());
        }
        if (value instanceof Boolean) {
            return Long.valueOf(((Boolean) value).booleanValue() ? 1L : 0L);
        }
        return null;
    }

    static Double doubleValue(Map<Integer, Object> params, int key) {
        Object value = params.get(Integer.valueOf(key));
        if (value instanceof Number) {
            return Double.valueOf(((Number) value).doubleValue());
        }
        return null;
    }

    static boolean booleanValue(Map<Integer, Object> params, int key) {
        Object value = params.get(Integer.valueOf(key));
        if (value instanceof Boolean) {
            return ((Boolean) value).booleanValue();
        }
        if (value instanceof Number) {
            return ((Number) value).doubleValue() != 0d;
        }
        return false;
    }

    // ------------------------------------------------------------------
    // Diagnóstico: solo avisos únicos y una línea al contar la muerte de un
    // mob. No se vuelca una línea con todos los parámetros por evento: eso
    // saturaba el registro en el hilo de captura.
    // ------------------------------------------------------------------

    /** Todos los parámetros ordenados por clave, con el tipo Java de cada uno. */
    private static String paramLine(Map<Integer, Object> params) {
        if (params == null) {
            return "params=null";
        }
        java.util.List<Integer> keys =
                new java.util.ArrayList<Integer>(params.keySet());
        java.util.Collections.sort(keys);
        StringBuilder out = new StringBuilder("params{");
        for (int i = 0; i < keys.size(); i++) {
            Integer key = keys.get(i);
            Object value = params.get(key);
            if (i > 0) {
                out.append(", ");
            }
            out.append(key).append('(').append(type(value)).append(")=").append(text(value));
        }
        return out.append('}').toString();
    }

    /** Tipo Java del valor: Long, Integer, Short, byte[]… delata un long mal tratado. */
    private static String type(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof byte[]) {
            return "byte[" + ((byte[]) value).length + "]";
        }
        return value.getClass().getSimpleName();
    }

    private static String text(Object value) {
        if (value instanceof byte[]) {
            return "buf(" + ((byte[]) value).length + ")";
        }
        String valueText = String.valueOf(value);
        return valueText.length() > 80 ? valueText.substring(0, 80) + "…" : valueText;
    }

    private static String name(int code) {
        switch (code) {
            case LEAVE: return "Leave";
            case HEALTH_UPDATE: return "HealthUpdate";
            case NEW_CHARACTER: return "NewCharacter";
            case HARVEST_FINISHED: return "HarvestFinished";
            case TAKE_SILVER: return "TakeSilver";
            case UPDATE_FAME: return "UpdateFame";
            case NEW_LOOT: return "NewLoot";
            case NEW_MOB: return "NewMob";
            case KILLED_PLAYER: return "KilledPlayer";
            case DIED: return "Died";
            case OTHER_GRABBED_LOOT: return "OtherGrabbedLoot";
            default: return "evento " + code;
        }
    }

    /** Avisos que solo interesan una vez (el registro no debe inundarse). */
    private static final java.util.Set<String> WARNED =
            new java.util.HashSet<String>();

    private static void warnOnce(String key, String line) {
        synchronized (WARNED) {
            if (WARNED.size() > 64) {
                WARNED.clear();
            }
            if (!WARNED.add(key)) {
                return;
            }
        }
        console(line);
    }

    /** Escribe en el registro de la app y, en el móvil, también en logcat. */
    private static void console(String line) {
        AppLog.log(DIAG, line);
        if (AppLog.installed()) {
            try {
                android.util.Log.i(DIAG, line);
            } catch (RuntimeException ignored) {
                // sin logcat (por ejemplo, en las pruebas sobre la JVM)
            }
        }
    }
}

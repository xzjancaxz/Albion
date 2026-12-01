package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.data.activity.ActivityEvents;
import com.dsh.albiontracker.data.activity.ActivitySession;
import com.dsh.albiontracker.data.photon.PhotonMessage;

import java.util.HashMap;
import java.util.Map;

/**
 * Traducción de eventos de actividad (plata, fama, recolección, botín, muertes).
 *
 * <p>Los casos reproducen las fórmulas documentadas en AFMDataClientCore:
 * {@code TakeSilver} = bruto − impuestos, y {@code UpdateFame} =
 * (zona + premium + bolsa) × (1 + factor), todo en escala 1/10000.</p>
 */
final class ActivityEventsTest {

    private ActivityEventsTest() {
    }

    static void run() {
        Check.group("Actividad — eventos");

        // --- Plata -------------------------------------------------------
        ActivitySession silver = session();
        Check.ok(ActivityEvents.apply(event(ActivityEvents.TAKE_SILVER, map(
                0, 1L, 3, 1_000_000L, 4, 5_000L, 5, 2_000L, 6, 1_000L)), silver),
                "el evento de plata se aplica");
        Check.eqNum("plata neta: 100 − 0,5 − 0,2 − 0,1 = 99", 99L, silver.silver());

        ActivitySession noTax = session();
        ActivityEvents.apply(event(ActivityEvents.TAKE_SILVER,
                map(0, 1L, 3, 250_000L)), noTax);
        Check.eqNum("sin impuestos: 250.000 crudos = 25", 25L, noTax.silver());

        ActivitySession brokenSilver = session();
        Check.ok(!ActivityEvents.apply(event(ActivityEvents.TAKE_SILVER,
                map(0, 1L, 4, 10L)), brokenSilver),
                "plata sin importe bruto no se cuenta");

        ActivitySession negative = session();
        Check.ok(!ActivityEvents.apply(event(ActivityEvents.TAKE_SILVER,
                map(0, 1L, 3, 100L, 4, 200L)), negative),
                "plata con impuestos mayores que el bruto no se cuenta");

        // --- Fama --------------------------------------------------------
        ActivitySession fame = session();
        Check.ok(ActivityEvents.apply(event(ActivityEvents.UPDATE_FAME,
                map(0, 1L, 2, 50_000L)), fame),
                "el evento de fama se aplica");
        Check.eqNum("fama base: 5,0", 5L, fame.fameTotal());

        ActivitySession famePremium = session();
        ActivityEvents.apply(event(ActivityEvents.UPDATE_FAME, map(
                0, 1L, 2, 50_000L, 5, Boolean.TRUE)), famePremium);
        Check.eqNum("con premium: 5 + 2,5 = 7,5 → 8", 8L, famePremium.fameTotal());

        // El 50 % de premium se calcula sobre la fama de zona SIN multiplicador
        // (clave 3), no sobre la clave 2. Con la fórmula vieja (base = clave 2)
        // saldrían 15 en vez de 13.
        ActivitySession famePremiumBase = session();
        Check.ok(ActivityEvents.apply(event(ActivityEvents.UPDATE_FAME, map(
                0, 1L, 2, 100_000L, 3, 50_000L, 5, Boolean.TRUE)), famePremiumBase),
                "la fama premium con clave 3 se aplica");
        Check.eqNum("premium sobre la fama sin multiplicar: 10 + 2,5 = 12,5 → 13",
                13L, famePremiumBase.fameTotal());

        ActivitySession fameBonus = session();
        ActivityEvents.apply(event(ActivityEvents.UPDATE_FAME, map(
                0, 1L, 2, 50_000L, 17, 1.0d)), fameBonus);
        Check.eqNum("con bonus del 100 %: 5 × 2 = 10", 10L, fameBonus.fameTotal());

        ActivitySession fameSack = session();
        ActivityEvents.apply(event(ActivityEvents.UPDATE_FAME, map(
                0, 1L, 2, 50_000L, 10, 10_000L)), fameSack);
        Check.eqNum("con bolsa de 1,0: 5 + 1 = 6", 6L, fameSack.fameTotal());

        ActivitySession noFame = session();
        Check.ok(!ActivityEvents.apply(event(ActivityEvents.UPDATE_FAME,
                map(0, 1L, 1, 999L)), noFame),
                "la clave 1 (acumulado histórico) no cuenta como ganancia");

        // --- Recolección -------------------------------------------------
        ActivitySession harvest = session();
        Check.ok(ActivityEvents.apply(event(ActivityEvents.HARVEST_FINISHED, map(
                0, 1L, 4, 1234L, 5, 3L, 6, 1L, 7, 0L)), harvest),
                "la recolección se aplica");
        Check.eqNum("unidades recogidas: 3 + 1 + 0", 4L, harvest.gatheredUnits());
        Check.eqNum("un objeto distinto recogido", 1L, harvest.gathered().size());

        ActivitySession harvestTwice = session();
        ActivityEvents.apply(event(ActivityEvents.HARVEST_FINISHED,
                map(0, 1L, 4, 1234L, 5, 2L)), harvestTwice);
        ActivityEvents.apply(event(ActivityEvents.HARVEST_FINISHED,
                map(0, 1L, 4, 1234L, 5, 3L)), harvestTwice);
        Check.eqNum("dos recolecciones del mismo objeto se suman", 5L, harvestTwice.gatheredUnits());

        ActivitySession harvestBad = session();
        Check.ok(!ActivityEvents.apply(event(ActivityEvents.HARVEST_FINISHED,
                map(0, 1L, 5, 9L)), harvestBad),
                "recolección sin objeto no se cuenta");

        // --- Contadores --------------------------------------------------
        ActivitySession counters = session();
        ActivityEvents.apply(event(ActivityEvents.NEW_MOB, map(0, 5_000L, 1, 100L)), counters);
        ActivityEvents.apply(event(ActivityEvents.HEALTH_UPDATE,
                map(0, 5_000L, 2, -10L, 3, 0L, 6, 1L)), counters);
        ActivityEvents.apply(event(ActivityEvents.KILLED_PLAYER, map(0, 1L)), counters);
        ActivityEvents.apply(event(ActivityEvents.DIED, map(1, 1L)), counters);
        Check.eqNum("mobs (solo muertes)", 1L, counters.mobs());
        Check.eqNum("kills", 1L, counters.kills());
        Check.eqNum("muertes", 1L, counters.deaths());

        // Sin la clave del actor no se puede atribuir el evento al personaje:
        // una tabla incompleta no debe contar plata, fama, kills ni muertes.
        ActivitySession noActor = session();
        Check.ok(!ActivityEvents.apply(event(ActivityEvents.TAKE_SILVER,
                map(3, 1_000_000L)), noActor),
                "plata sin la clave del actor no se cuenta");
        Check.eqNum("y no suma plata", 0L, noActor.silver());
        Check.ok(!ActivityEvents.apply(event(ActivityEvents.KILLED_PLAYER, map()), noActor),
                "kill sin la clave del actor no se cuenta");
        Check.ok(!ActivityEvents.apply(event(ActivityEvents.DIED, map()), noActor),
                "muerte sin la clave del actor no se cuenta");
        Check.eqNum("ni kills ni muertes", 0L, noActor.kills() + noActor.deaths());

        // --- Ruido -------------------------------------------------------
        ActivitySession noise = session();
        Check.ok(!ActivityEvents.apply(event(ActivityEvents.LEAVE, map()), noise),
                "Leave no toca la sesión");
        Check.ok(!ActivityEvents.apply(event(3, map()), noise), "Move no toca la sesión");
        Check.ok(noise.isEmpty(), "una sesión sin actividad está vacía");

        // --- Valores raros -----------------------------------------------
        ActivitySession weird = session();
        ActivityEvents.apply(event(ActivityEvents.UPDATE_FAME,
                map(0, 1L, 2, "no es un número")), weird);
        Check.eqNum("un valor no numérico no rompe ni suma", 0L, weird.fameTotal());

        // --- ObjectId: solo cuenta lo de mi personaje --------------------
        ActivitySession mine = session();
        mine.setCharacter(111L, "Yo");
        Check.ok(ActivityEvents.apply(event(ActivityEvents.TAKE_SILVER,
                map(0, 111L, 3, 1_000_000L)), mine), "la plata de mi personaje se cuenta");
        Check.ok(!ActivityEvents.apply(event(ActivityEvents.TAKE_SILVER,
                map(0, 222L, 3, 1_000_000L)), mine), "la plata de otro jugador se descarta");
        Check.eqNum("solo suma la mía", 100L, mine.silver());

        ActivitySession anotherFame = session();
        anotherFame.setCharacter(111L, "Yo");
        Check.ok(!ActivityEvents.apply(event(ActivityEvents.UPDATE_FAME,
                map(0, 222L, 2, 50_000L)), anotherFame),
                "la fama de otro jugador se descarta");
        Check.eqNum("su fama no suma", 0L, anotherFame.fameTotal());

        ActivitySession unknown = new ActivitySession(0L);
        unknown.startSession(1000L);
        Check.ok(!ActivityEvents.apply(event(ActivityEvents.TAKE_SILVER,
                map(0, 999L, 3, 1_000_000L)), unknown),
                "sin ObjectId propio no se cuenta: podría ser de otro jugador");
        Check.eqNum("y no suma nada", 0L, unknown.silver());

        // La plata del suelo llega también como TakeSilver: no se suma dos veces.
        ActivitySession silverLoot = session();
        silverLoot.setCharacter(111L, "Yo");
        Check.ok(!ActivityEvents.apply(event(ActivityEvents.OTHER_GRABBED_LOOT,
                map(0, 111L, 3, Boolean.TRUE, 5, 250_000L)), silverLoot),
                "la plata de OtherGrabbedLoot no se suma aparte");
        Check.eqNum("no duplica el TakeSilver", 0L, silverLoot.silver());

        // Botín de un objeto (clave 3 = false): sí suma unidades. Antes solo se
        // probaba la rama que descarta la plata, así que la rama del objeto
        // (ActivityEvents.applyGrabbedLoot) nunca se ejecutaba.
        ActivitySession loot = session();
        Check.ok(ActivityEvents.apply(event(ActivityEvents.OTHER_GRABBED_LOOT,
                map(0, 1L, 3, Boolean.FALSE, 4, 1234L, 5, 2L)), loot),
                "el botín de un objeto se aplica");
        Check.eqNum("botín: 2 unidades", 2L, loot.lootUnits());

        ActivitySession lootNoItem = session();
        Check.ok(!ActivityEvents.apply(event(ActivityEvents.OTHER_GRABBED_LOOT,
                map(0, 1L, 3, Boolean.FALSE, 5, 2L)), lootNoItem),
                "botín sin objeto (clave 4 ausente) no se cuenta");
        Check.ok(!ActivityEvents.apply(event(ActivityEvents.OTHER_GRABBED_LOOT,
                map(0, 1L, 3, Boolean.FALSE, 4, 0L, 5, 2L)), lootNoItem),
                "botín con objeto 0 no se cuenta");
        Check.eqNum("y no suma botín", 0L, lootNoItem.lootUnits());

        // Mobs: verlo (NewMob) no es matarlo; la muerte llega en HealthUpdate.
        ActivitySession mobs = session();
        Check.ok(!ActivityEvents.apply(event(ActivityEvents.NEW_MOB,
                map(0, 66_278L, 1, 2510L, 13, 1200d, 14, 1200d)), mobs),
                "ver un mob no cuenta como muerte");
        Check.eqNum("todavía 0 mobs", 0L, mobs.mobs());
        Check.ok(!ActivityEvents.apply(event(ActivityEvents.HEALTH_UPDATE,
                map(0, 66_278L, 2, -50L, 3, 20L, 6, 1L)), mobs),
                "herirlo tampoco cuenta");
        Check.ok(ActivityEvents.apply(event(ActivityEvents.HEALTH_UPDATE,
                map(0, 66_278L, 2, -30L, 3, 0L, 6, 1L)), mobs),
                "matarlo sí cuenta");
        Check.eqNum("un mob muerto", 1L, mobs.mobs());
        Check.eqNum("y se registra su índice",
                1L, mobs.mobsByType().get(Integer.valueOf(2510)).intValue());
        Check.eqNum("la ficha guarda la vida máxima",
                1200L, mobs.mobKills().get(0).maxHealth);
        Check.eqNum("la ficha suma el daño que le hice",
                80L, mobs.mobKills().get(0).damage);
        Check.eqNum("la ficha cuenta los golpes",
                2L, mobs.mobKills().get(0).hits);
        Check.ok(!ActivityEvents.apply(event(ActivityEvents.HEALTH_UPDATE,
                map(0, 66_278L, 2, -30L, 3, 0L, 6, 1L)), mobs),
                "la muerte repetida no suma");
        Check.eqNum("sigue 1", 1L, mobs.mobs());

        // Muerte de un mob de otro jugador: no cuenta.
        ActivityEvents.apply(event(ActivityEvents.NEW_MOB, map(0, 77_777L, 1, 385L)), mobs);
        Check.ok(!ActivityEvents.apply(event(ActivityEvents.HEALTH_UPDATE,
                map(0, 77_777L, 2, -30L, 3, 0L, 6, 2L)), mobs),
                "un mob matado por otro no cuenta");

        // Golpe final sin vida resultante, tras haberle pegado: sí cuenta.
        ActivityEvents.apply(event(ActivityEvents.NEW_MOB, map(0, 88_888L, 1, 482L)), mobs);
        ActivityEvents.apply(event(ActivityEvents.HEALTH_UPDATE,
                map(0, 88_888L, 2, -20L, 3, 10L, 6, 1L)), mobs);
        Check.ok(ActivityEvents.apply(event(ActivityEvents.HEALTH_UPDATE,
                map(0, 88_888L, 2, -40L, 6, 1L)), mobs),
                "golpe final sin vida resultante cuenta");
        Check.eqNum("dos mobs muertos", 2L, mobs.mobs());
    }

    /** Sesión con identidad: los eventos solo cuentan si son de mi personaje. */
    private static ActivitySession session() {
        ActivitySession session = new ActivitySession(0L);
        session.setCharacter(1L, "Yo");
        // Sin sesión abierta los eventos no se acumulan.
        session.startSession(1000L);
        return session;
    }

    private static PhotonMessage event(int code, Map<Integer, Object> params) {
        PhotonMessage message = new PhotonMessage();
        message.type = 4;
        message.eventCode = code;
        message.params = params;
        return message;
    }

    /** Mapa de parámetros con claves enteras, como los entrega Protocol18. */
    private static Map<Integer, Object> map(Object... pairs) {
        Map<Integer, Object> out = new HashMap<Integer, Object>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            out.put(Integer.valueOf(((Integer) pairs[i]).intValue()), pairs[i + 1]);
        }
        return out;
    }
}

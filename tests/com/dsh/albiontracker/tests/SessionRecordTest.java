package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.data.activity.ActivitySession;
import com.dsh.albiontracker.data.activity.SessionRecord;

/**
 * Resumen de sesión que se guarda al terminar y se abre después.
 *
 * <p>Se guarda en una línea de texto (preferencias) y tiene que volver intacto:
 * cifras, mapa, desglose de loot/recolección, mobs y fichas de cada muerte.</p>
 */
final class SessionRecordTest {

    private SessionRecordTest() {
    }

    static void run() {
        Check.group("Sesión guardada (recientes)");

        ActivitySession session = new ActivitySession(0L);
        session.startSession(1000L);
        session.setCharacter(7L, "Yo");
        session.addSilverRaw(1_234_500L);          // 123 plata
        session.addFame(12.5d);
        session.seeMob(1L, 2510, 1200d, 1200d);
        session.noteCharacter(7L, "Yo");
        session.noteCharacter(42L, "Fulano");
        session.damageMob(1L, 7L, 300d, true);
        session.damageMob(1L, 42L, 150d, false);
        session.damageMob(1L, 7L, 200d, true);
        session.addMobKill(1L);
        session.addGathered(1234, 5);
        session.addLoot(5678, 2);
        session.addKill();
        session.addDeath();
        session.enterZone("4308", false);          // 1 run

        SessionRecord record = SessionRecord.of(session.snapshot(),
                "Whitebank Stream", 1000L, 1000L + 3L * 60_000L);
        Check.eqNum("plata guardada", 123L, record.silver);
        Check.eqNum("fama guardada", 13L, record.fame);
        Check.eqNum("duración en segundos", 180L, record.durationSeconds);
        Check.eqNum("mobs matados", 1L, record.mobs);
        Check.eqNum("kills PvP + muertes", 2L, record.kills + record.deaths);
        Check.eqNum("runs", 1L, record.runs);
        Check.ok("Whitebank Stream".equals(record.mapName), "mapa guardado");
        Check.eqNum("desglose de mobs", 1L,
                record.mobsByType.get(Integer.valueOf(2510)).intValue());
        Check.eqNum("ficha de la muerte", 1L, record.mobKills.size());
        Check.eqNum("vida del mob en la ficha", 1200L, record.mobKills.get(0).maxHealth);
        Check.eqNum("daño mío en la ficha", 500L, record.mobKills.get(0).damage);
        Check.eqNum("desglose por personaje", 2L, record.mobKills.get(0).sources.size());
        Check.eqNum("el que más pegó (yo)", 500L, record.mobKills.get(0).sources.get(0).damage);
        Check.ok(record.mobKills.get(0).sources.get(0).self, "la fuente va marcada como mía");
        Check.ok("Fulano".equals(record.mobKills.get(0).sources.get(1).name),
                "el nombre del otro se guarda");
        Check.eqNum("plata por hora", 2460L, record.silverPerHour());

        SessionRecord back = SessionRecord.decode(record.encode());
        Check.ok(back != null, "la línea se vuelve a leer");
        Check.eqNum("la plata vuelve igual", 123L, back.silver);
        Check.eqNum("la duración vuelve igual", 180L, back.durationSeconds);
        Check.eq("el mapa vuelve igual", "Whitebank Stream", back.mapName);
        Check.eqNum("el desglose de loot vuelve", 2L,
                back.loot.get(Integer.valueOf(5678)).intValue());
        Check.eqNum("la ficha vuelve con su daño", 500L, back.mobKills.get(0).damage);
        Check.eqNum("el desglose vuelve", 2L, back.mobKills.get(0).sources.size());
        Check.ok("Fulano".equals(back.mobKills.get(0).sources.get(1).name),
                "el nombre vuelve tras codificar");

        Check.ok(SessionRecord.decode("basura") == null, "una línea corrupta se ignora");
        Check.ok(SessionRecord.decode("") == null, "una línea vacía se ignora");

        // Terminar sesión deja las cifras a cero pero conserva la identidad.
        session.clearCounters();
        Check.eqNum("clearCounters deja la plata a cero", 0L, session.silver());
        Check.eqNum("clearCounters deja los mobs a cero", 0L, session.mobs());
        Check.eqNum("clearCounters conserva el ObjectId", 7L, session.objectId());
        Check.eqNum("clearCounters deja los runs a cero", 0L, session.runs());
    }
}

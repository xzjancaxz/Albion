package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.data.activity.ActivitySession;
import com.dsh.albiontracker.data.activity.Zones;

/**
 * Reloj de sesión, runs y cifras por hora.
 *
 * <p>La sesión se abre sola al salir de ciudad (operación ChangeCluster) y cada
 * mapa nuevo cuenta como run. Se prueba con tiempos fijos para que no dependa
 * del reloj de la máquina.</p>
 */
final class ActivitySessionTest {

    private static final long MINUTE = 60L * 1000L;

    private ActivitySessionTest() {
    }

    static void run() {
        Check.group("Actividad: sesión, runs y por hora");
        towns();
        sessionClock();
        changeClusterOpensSession();
        runsAndZones();
        perHour();
        resetClearsSession();
    }

    private static void towns() {
        // Los ids de ciudad del volcado oficial: 3003 es Caerleon (3005 es su
        // mercado, que no es una zona de juego sino una ubicación de subasta).
        Check.ok(Zones.isTown("3003", "", false), "3003 (Caerleon) es ciudad");
        Check.ok(Zones.isTown("3005", "", false), "3005 (mercado de Caerleon) también");
        Check.ok(Zones.isTown("3013-Auction2", "", false), "la subasta de Caerleon también");
        Check.ok(Zones.isTown("0000", "", false), "0000 (Thetford) es ciudad");
        Check.ok(Zones.isTown("0", "", false), "0 con ceros implícitos es Thetford");
        Check.ok(Zones.isTown("Caerleon", "", false), "el nombre también vale");
        Check.ok(Zones.isTown("4872", "ISLAND-PLAYER-0001a", false),
                "una isla no abre sesión");
        Check.ok(Zones.isTown("4872", "HIDEOUT-123", false),
                "un refugio no abre sesión");
        Check.ok(!Zones.isTown("4872", "", false), "el mundo abierto no es ciudad");
        Check.ok(!Zones.isTown("1300", "", true), "una mazmorra no es ciudad");
        Check.ok(!Zones.isTown("", "", false), "sin destino no se asume ciudad");
        Check.eq("ciudad resuelta por id", "Caerleon", Zones.cityName("3003", "", false));
        Check.eq("ciudad resuelta por nombre", "Martlock",
                Zones.cityName("Martlock", "", false));
        Check.eq("sin ciudad: null", null, Zones.cityName("4872", "", false));
    }

    private static void sessionClock() {
        ActivitySession session = new ActivitySession(0L);
        Check.ok(!session.active(), "al empezar no hay sesión");
        Check.ok(session.startSession(1000L), "la primera vez se abre");
        Check.ok(session.active(), "queda abierta");
        Check.ok(!session.startSession(2000L), "abrirla otra vez no reinicia nada");
        Check.eqNum("el inicio no se pisa", 1000L, session.activeSince());
        Check.eqNum("a los 5 minutos: 300 segundos", 300L,
                session.activeSeconds(1000L + 5 * MINUTE));
        Check.ok(session.endSession(), "se puede cerrar");
        Check.ok(!session.endSession(), "cerrar dos veces no hace nada");
        Check.eqNum("cerrada: 0 segundos", 0L, session.activeSeconds(1000L + 10 * MINUTE));
    }

    /**
     * ChangeCluster es el evento que abre la sesión sin que nadie llame a
     * startSession: se comprueba el flujo automático tal cual lo usa la app.
     */
    private static void changeClusterOpensSession() {
        ActivitySession session = new ActivitySession(0L);
        Check.ok(!session.active(), "ChangeCluster: al empezar no hay sesión");
        Check.ok(session.applyClusterChange("4872", false, 1000L),
                "ChangeCluster a zona abierta abre la sesión solo");
        Check.ok(session.active(), "ChangeCluster a zona abierta deja la sesión activa");
        Check.eqNum("ChangeCluster fija el inicio", 1000L, session.activeSince());
        Check.eq("ChangeCluster recuerda la zona", "4872", session.zone());
        // El mismo evento en ciudad no abre sesión: solo apunta la zona.
        ActivitySession town = new ActivitySession(0L);
        Check.ok(!town.applyClusterChange("3005", true, 2000L),
                "ChangeCluster en ciudad no abre la sesión");
        Check.ok(!town.active(), "ChangeCluster en ciudad deja la sesión cerrada");
        Check.eq("en ciudad la zona sí se recuerda", "3005", town.zone());
    }

    private static void runsAndZones() {
        ActivitySession session = new ActivitySession(0L);
        // En ciudad sin sesión: la zona se apunta pero no cuenta run.
        session.enterZone("3005", true);
        Check.eqNum("en ciudad no hay runs", 0L, session.runs());
        Check.eq("la zona sí se recuerda", "3005", session.zone());
        // Sale al mundo: se abre sesión y cuenta el primer mapa.
        session.startSession(1000L);
        Check.ok(session.enterZone("4872", false), "primer mapa: run nuevo");
        Check.ok(!session.enterZone("4872", false), "el mismo mapa no suma dos veces");
        Check.ok(session.enterZone("1300", false), "segundo mapa: otro run");
        Check.eqNum("dos runs", 2L, session.runs());
        Check.ok(!session.enterZone("3005", true), "volver a ciudad no cuenta run");
        Check.eqNum("siguen dos runs", 2L, session.runs());
        Check.ok(session.enterZone("4872", false), "y al volver al mundo, otro");
        Check.eqNum("tres runs", 3L, session.runs());
    }

    private static void perHour() {
        ActivitySession session = new ActivitySession(0L);
        session.startSession(1000L);
        session.addSilverRaw(30000L * ActivitySession.SCALE); // 30.000 de plata
        session.addFame(600d);
        long now = 1000L + 30L * MINUTE;
        long snapshotHour = session.snapshot().silverPerHour(now);
        Check.eqNum("plata por hora a los 30 minutos", 60000L, snapshotHour);
        Check.eqNum("fama por hora a los 30 minutos", 1200L,
                session.snapshot().famePerHour(now));
        long early = 1000L + 10L * 1000L; // 10 segundos
        Check.eqNum("con menos de un minuto no se calcula", -1L,
                session.snapshot().silverPerHour(early));
        session.endSession();
        Check.eqNum("sin sesión no se calcula", -1L,
                session.snapshot().silverPerHour(now + MINUTE));
    }

    private static void resetClearsSession() {
        ActivitySession session = new ActivitySession(0L);
        session.startSession(1000L);
        session.enterZone("4872", false);
        session.seeMob(1L, 0, 100d, 100d);
        session.addMobKill(1L);
        session.reset(5000L);
        Check.ok(!session.active(), "reset cierra la sesión");
        Check.eqNum("reset deja los runs a cero", 0L, session.runs());
        Check.eqNum("reset deja los mobs a cero", 0L, session.mobs());
        Check.eq("reset vacía la zona", "", session.zone());
    }
}

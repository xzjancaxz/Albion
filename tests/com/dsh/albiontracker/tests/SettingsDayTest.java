package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.data.Settings;

import java.lang.reflect.Method;
import java.util.Calendar;
import java.util.TimeZone;

/**
 * Día de operación y límites del día en {@link Settings}.
 *
 * <p>{@code Settings} necesita un {@code Context} con {@code SharedPreferences},
 * que no existe en la JVM de la batería. Por eso se prueban sus piezas puras:
 * {@code dayNumber(nowMillis, startMillis)} (la misma cuenta que usa la app,
 * que delega en ella), la conversión a días civiles ({@code daysFromCivil}) y
 * el índice de día local ({@code civilDayIndex}). Sin ese cálculo, un cambio
 * de hora desplazaba el corte de jornada.</p>
 */
final class SettingsDayTest {

    private SettingsDayTest() {
    }

    static void run() {
        Check.group("Ajustes: día de operación y cambio de hora");
        try {
            daysFromCivil();
            civilDayAcrossDst();
            localDayBounds();
        } catch (Exception error) {
            Check.ok(false, "no se pudo invocar el calendario de Settings: " + error);
        }
    }

    private static void daysFromCivil() throws Exception {
        Method method = method("daysFromCivil", long.class, long.class, long.class);
        Check.eqNum("1970-01-01 es el día civil 0", 0L, number(method, 1970L, 1L, 1L));
        Check.eqNum("1999-12-31 es el día 10956", 10956L, number(method, 1999L, 12L, 31L));
        Check.eqNum("2000-01-01 es el día 10957", 10957L, number(method, 2000L, 1L, 1L));
        Check.eqNum("2024-02-29 (año bisiesto)", 19782L, number(method, 2024L, 2L, 29L));
        Check.eqNum("2024-03-10 (cambio de hora en EE. UU.)", 19792L,
                number(method, 2024L, 3L, 10L));
        Check.eqNum("2024-03-11, un día más", 19793L, number(method, 2024L, 3L, 11L));
        Check.eqNum("2024-11-03 (vuelta a la hora estándar)", 20030L,
                number(method, 2024L, 11L, 3L));
        Check.eqNum("2024-11-04, un día más", 20031L, number(method, 2024L, 11L, 4L));
    }

    /** Un día de 23 o 25 horas sigue siendo UN día de calendario. */
    private static void civilDayAcrossDst() throws Exception {
        TimeZone original = TimeZone.getDefault();
        Method method = method("civilDayIndex", long.class);
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"));

            // 01:30 EST = 06:30 UTC; 03:30 EDT = 07:30 UTC (el 10 de marzo).
            long springOne = civil(method, utc(2024, Calendar.MARCH, 10, 6, 30));
            long springThree = civil(method, utc(2024, Calendar.MARCH, 10, 7, 30));
            Check.eqNum("01:30 y 03:30 del 10 de marzo son el mismo día civil",
                    springOne, springThree);

            // 12:00 del 9 (EST) y 12:00 del 10 (EDT): 23 horas reales.
            long springStart = utc(2024, Calendar.MARCH, 9, 17, 0);
            long springBefore = civil(method, springStart);
            long springAfter = civil(method, utc(2024, Calendar.MARCH, 10, 16, 0));
            Check.eqNum("del 9 al 10 de marzo hay un día (no menos por las 23 h)",
                    1L, springAfter - springBefore);
            // Contrato real de Settings.dayNumber(): el día 1 es el de inicio
            // y el corte va por fecha civil, no por horas transcurridas.
            long springLater = utc(2024, Calendar.MARCH, 11, 16, 0);
            Check.eqNum("con inicio el 9, el 11 es el día de operación 3",
                    3L, Settings.dayNumber(springLater, springStart));
            Check.eqNum("una fecha de inicio futura se queda en el día 1",
                    1L, Settings.dayNumber(springStart, springLater));

            // 01:30 ocurre dos veces el 3 de noviembre: 05:30 y 06:30 UTC.
            long fallOne = civil(method, utc(2024, Calendar.NOVEMBER, 3, 5, 30));
            long fallOneAgain = civil(method, utc(2024, Calendar.NOVEMBER, 3, 6, 30));
            Check.eqNum("la hora repetida del 3 de noviembre es el mismo día civil",
                    fallOne, fallOneAgain);

            // 12:00 del 2 (EDT) y 12:00 del 3 (EST): 25 horas reales.
            long fallBefore = civil(method, utc(2024, Calendar.NOVEMBER, 2, 16, 0));
            long fallAfter = civil(method, utc(2024, Calendar.NOVEMBER, 3, 17, 0));
            Check.eqNum("del 2 al 3 de noviembre hay un día pese a las 25 h",
                    1L, fallAfter - fallBefore);
        } finally {
            TimeZone.setDefault(original);
        }
    }

    /** La medianoche local conserva el día civil y el día dura 23/25 h. */
    private static void localDayBounds() throws Exception {
        TimeZone original = TimeZone.getDefault();
        Method method = method("startOfLocalDay", long.class);
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"));

            long springNoon = local(2024, Calendar.MARCH, 10, 12, 0);
            long springStart = number(method, springNoon);
            long springNext = number(method,
                    local(2024, Calendar.MARCH, 11, 12, 0));
            Check.eqNum("el 10 de marzo de 2024 dura 23 h",
                    23L * 3_600_000L, springNext - springStart);

            long fallNoon = local(2024, Calendar.NOVEMBER, 3, 12, 0);
            long fallStart = number(method, fallNoon);
            long fallNext = number(method,
                    local(2024, Calendar.NOVEMBER, 4, 12, 0));
            Check.eqNum("el 3 de noviembre de 2024 dura 25 h",
                    25L * 3_600_000L, fallNext - fallStart);

            Calendar midnight = Calendar.getInstance();
            midnight.setTimeInMillis(fallStart);
            Check.eqNum("dayStart cae a las 00:00", 0,
                    midnight.get(Calendar.HOUR_OF_DAY));
            Check.eqNum("dayStart cae al minuto 0", 0, midnight.get(Calendar.MINUTE));
            Check.eqNum("dayStart conserva el día del mes", 3,
                    midnight.get(Calendar.DAY_OF_MONTH));
        } finally {
            TimeZone.setDefault(original);
        }
    }

    /** Instante de una hora local (con la zona por defecto ya fijada). */
    private static long local(int year, int month, int day, int hour, int minute) {
        Calendar cal = Calendar.getInstance();
        cal.clear();
        cal.set(year, month, day, hour, minute, 0);
        return cal.getTimeInMillis();
    }

    /** Instante UTC (para fijar sin ambigüedad las dos horas del cambio). */
    private static long utc(int year, int month, int day, int hour, int minute) {
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        cal.clear();
        cal.set(year, month, day, hour, minute, 0);
        return cal.getTimeInMillis();
    }

    private static Method method(String name, Class<?>... types) throws Exception {
        Method method = Settings.class.getDeclaredMethod(name, types);
        method.setAccessible(true);
        return method;
    }

    private static long number(Method method, long... args) throws Exception {
        Object[] boxed = new Object[args.length];
        for (int i = 0; i < args.length; i++) {
            boxed[i] = Long.valueOf(args[i]);
        }
        return ((Long) method.invoke(null, boxed)).longValue();
    }

    private static long civil(Method method, long millis) throws Exception {
        return ((Long) method.invoke(null, Long.valueOf(millis))).longValue();
    }
}

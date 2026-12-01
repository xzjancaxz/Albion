package com.dsh.albiontracker.tests;

import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Cierre seguro de la conexión SQLite (SA2-04).
 *
 * <p>{@code Repository.close()} cerraba la conexión que otros hilos estaban
 * usando y la lectura fallaba con {@code IllegalStateException}. La
 * coordinación vive en {@code ReaderGate}, una clase pura: esta batería la
 * prueba con dos hilos de verdad, sin emulador.</p>
 */
final class ReaderGateTest {

    private static final String SRC = "src/com/dsh/albiontracker/data";

    /** Recurso de mentira: cuenta cuántas veces se cierra. */
    private static final class Resource {
        final AtomicInteger closes = new AtomicInteger();

        void close() {
            closes.incrementAndGet();
        }
    }

    private ReaderGateTest() {
    }

    static void run() {
        Check.group("Cierre de la conexión con lectores (ReaderGate)");
        try {
            Class<?> type = Class.forName("com.dsh.albiontracker.data.ReaderGate");
            final Method acquire = type.getDeclaredMethod("acquire");
            final Method release = type.getDeclaredMethod("release");
            Method requestClose = type.getDeclaredMethod("requestClose", Object.class);
            Method active = type.getDeclaredMethod("active");
            java.lang.reflect.Constructor<?> ctor = type.getDeclaredConstructor();
            acquire.setAccessible(true);
            release.setAccessible(true);
            requestClose.setAccessible(true);
            active.setAccessible(true);
            ctor.setAccessible(true);

            // 1. Sin lectores, el cierre es inmediato.
            Object gate = ctor.newInstance();
            Resource solo = new Resource();
            List<?> now = (List<?>) requestClose.invoke(gate, solo);
            Check.eqNum("sin lectores el cierre no se aplaza", 1L, now.size());
            closeAll(now);
            assertEquals("sin lectores se cierra una vez", 1, solo.closes.get());

            // 2. Con un lector activo, el cierre se aplaza hasta su release.
            gate = ctor.newInstance();
            Resource aplazado = new Resource();
            acquire.invoke(gate);
            now = (List<?>) requestClose.invoke(gate, aplazado);
            Check.ok(now.isEmpty(), "con un lector activo el cierre se aplaza");
            assertEquals("mientras hay lector no se cierra", 0, aplazado.closes.get());
            now = (List<?>) release.invoke(gate);
            Check.eqNum("el último lector devuelve el cierre aplazado", 1L, now.size());
            closeAll(now);
            assertEquals("el recurso se cierra una sola vez", 1, aplazado.closes.get());
            now = (List<?>) release.invoke(gate);
            Check.ok(now.isEmpty(), "no queda ningún cierre pendiente");

            // 3. Dos hilos lectores: el cierre espera al último.
            gate = ctor.newInstance();
            Resource compartido = new Resource();
            final Object gateRef = gate;
            final CountDownLatch inside = new CountDownLatch(2);
            final CountDownLatch go = new CountDownLatch(1);
            Thread[] workers = new Thread[2];
            for (int i = 0; i < workers.length; i++) {
                workers[i] = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            acquire.invoke(gateRef);
                            inside.countDown();
                            go.await();
                        } catch (Exception error) {
                            inside.countDown();
                        } finally {
                            try {
                                closeAll((List<?>) release.invoke(gateRef));
                            } catch (Exception ignored) {
                                // La prueba principal ya informa del fallo.
                            }
                        }
                    }
                });
                workers[i].start();
            }
            inside.await();
            assertEquals("dos hilos están leyendo", 2,
                    ((Integer) active.invoke(gate)).intValue());
            now = (List<?>) requestClose.invoke(gate, compartido);
            Check.ok(now.isEmpty(), "con dos lectores el cierre se aplaza");
            closeAll(now);
            go.countDown();
            for (int i = 0; i < workers.length; i++) {
                workers[i].join();
            }
            assertEquals("el recurso compartido se cierra exactamente una vez",
                    1, compartido.closes.get());
            assertEquals("no quedan lectores activos",
                    0, ((Integer) active.invoke(gate)).intValue());

            // 4. Los cinco repositorios reservan y sueltan por igual.
            String[] files = {"TradeRepository.java", "ItemRepository.java",
                    "PriceRepository.java", "AlertRepository.java",
                    "CaptureRepository.java"};
            for (int i = 0; i < files.length; i++) {
                String text = Fs.read(SRC + "/" + files[i]);
                int acquires = count(text, "repository.acquireReader()");
                int releases = count(text, "repository.releaseReader()");
                Check.ok(acquires > 0, files[i] + " reserva lector en SQLite");
                Check.eqNum(files[i] + ": cada reserva se suelta", acquires, releases);
            }
        } catch (Exception error) {
            Check.ok(false, "no se pudo probar ReaderGate: " + error);
        }
    }

    /** Cierra los recursos que devuelve la puerta (el dueño los cierra). */
    private static void closeAll(List<?> resources) {
        for (int i = 0; i < resources.size(); i++) {
            Object resource = resources.get(i);
            if (resource instanceof Resource) {
                ((Resource) resource).close();
            }
        }
    }

    private static int count(String text, String needle) {
        int total = 0;
        int at = text.indexOf(needle);
        while (at >= 0) {
            total++;
            at = text.indexOf(needle, at + needle.length());
        }
        return total;
    }

    private static void assertEquals(String what, int expected, int actual) {
        Check.eqNum(what, expected, actual);
    }
}

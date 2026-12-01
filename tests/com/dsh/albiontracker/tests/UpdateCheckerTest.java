package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.data.UpdateChecker;

/** Comprobación de versiones del aviso de actualización. */
public final class UpdateCheckerTest {

    private UpdateCheckerTest() {
    }

    public static void run() {
        Check.group("Actualizaciones");
        Check.eq("tag con v", "8.40.0", UpdateChecker.normalize("v8.40.0"));
        Check.eq("tag con espacios", "8.40.0", UpdateChecker.normalize(" 8.40.0 "));
        Check.eq("tag nulo", "", UpdateChecker.normalize(null));

        Check.ok(UpdateChecker.isNewer("8.39.0", "8.40.0"), "8.40.0 es más nueva");
        Check.ok(UpdateChecker.isNewer("8.39.0", "8.39.1"), "8.39.1 es más nueva");
        Check.ok(UpdateChecker.isNewer("8.39.0", "9.0.0"), "9.0.0 es más nueva");
        Check.ok(!UpdateChecker.isNewer("8.40.0", "8.40.0"), "la misma no es nueva");
        Check.ok(!UpdateChecker.isNewer("8.40.0", "8.39.9"), "una menor no es nueva");
        Check.ok(!UpdateChecker.isNewer("8.40.0", "8.40"), "8.40 no supera a 8.40.0");
    }
}

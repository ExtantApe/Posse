package com.extantape.posse;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** D401: nobody plays without Posse's rules. */
class DisableGuardTest {
    private final List<String> steps = new ArrayList<>();

    private boolean disable(boolean stopping) {
        return DisableGuard.onDisable(() -> stopping, () -> steps.add("shutdown"), () -> steps.add("disconnect"),
                line -> steps.add("log: " + line));
    }

    private static Runnable fails() {
        return () -> {
            throw new IllegalStateException("made up");
        };
    }

    @Test
    void disabledWhileRunningShutsDownThenDisconnectsEveryoneThenSaysWhy() {
        assertTrue(disable(false));
        assertEquals(List.of("shutdown", "disconnect", "log: " + DisableGuard.STOPPING), steps);
    }

    @Test
    void aServerAlreadyStoppingIsLeftAlone() {
        assertFalse(disable(true));
        assertEquals(List.of(), steps);
    }

    @Test
    void ifTheServerCannotSayWhetherItIsStoppingItIsTreatedAsRunning() {
        assertTrue(DisableGuard.onDisable(() -> {
            throw new IllegalStateException("made up");
        }, () -> steps.add("shutdown"), () -> steps.add("disconnect"), line -> steps.add("log")));
        assertEquals(List.of("shutdown", "disconnect", "log"), steps);
    }

    @Test
    void aShutdownThatFailsStillDisconnectsEveryoneAndIsReported() {
        assertTrue(DisableGuard.onDisable(() -> false, fails(), () -> steps.add("disconnect"),
                line -> steps.add("log: " + line)));
        assertEquals(List.of("disconnect", "log: " + DisableGuard.SHUTDOWN_FAILED), steps);
    }

    @Test
    void aDisconnectThatFailsCannotUndoTheShutdownOrTheLogLine() {
        assertTrue(DisableGuard.onDisable(() -> false, () -> steps.add("shutdown"), fails(),
                line -> steps.add("log: " + line)));
        assertEquals(List.of("shutdown", "log: " + DisableGuard.STOPPING), steps);
    }

    @Test
    void aLoggerThatFailsCannotUndoTheShutdown() {
        assertTrue(DisableGuard.onDisable(() -> false, () -> steps.add("shutdown"), () -> steps.add("disconnect"),
                line -> {
                    throw new IllegalStateException("made up");
                }));
        assertEquals(List.of("shutdown", "disconnect"), steps);
    }

    @Test
    void theMessagesSayWhatHappenedAndWhatToDo() {
        assertTrue(DisableGuard.STOPPING.contains("safety rules no longer apply"));
        assertTrue(DisableGuard.STOPPING.contains("Start it again"));
        assertTrue(DisableGuard.SHUTDOWN_FAILED.contains("Stop it now"));
        assertTrue(DisableGuard.DISCONNECTED.contains("come back later"));
    }
}

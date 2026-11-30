package com.extantape.posse;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A start that goes wrong must never leave joins open. */
class StartupTest {
    private final Startup startup = new Startup();
    private final List<String> steps = new ArrayList<>();
    private final List<Throwable> reported = new ArrayList<>();

    private void run(Runnable guard, Runnable rest) {
        startup.run(guard, rest, cause -> {
            steps.add("report");
            reported.add(cause);
        }, () -> steps.add("shutdown"));
    }

    private static Runnable fails(Error error) {
        return () -> {
            throw error;
        };
    }

    private static Runnable fails(RuntimeException error) {
        return () -> {
            throw error;
        };
    }

    @Test
    void aGoodStartIsComplete() {
        assertFalse(startup.complete(), "not before it has run");
        run(() -> steps.add("guard"), () -> {
            assertFalse(startup.complete(), "still paused while the rest starts");
            steps.add("rest");
        });
        assertTrue(startup.complete());
        assertFalse(startup.failed());
        assertEquals(List.of("guard", "rest"), steps);
    }

    @Test
    void ifJoinsCannotBeGuardedTheServerShutsDownFirstAndNothingElseStarts() {
        RuntimeException broken = new IllegalStateException("made up");
        run(fails(broken), () -> steps.add("rest"));
        assertFalse(startup.complete());
        assertTrue(startup.failed());
        assertEquals(List.of("shutdown", "report"), steps);
        assertEquals(List.of(broken), reported);
    }

    @Test
    void anExceptionLaterLeavesTheStartIncompleteAndTheServerRunning() {
        RuntimeException broken = new IllegalStateException("made up");
        run(() -> steps.add("guard"), fails(broken));
        assertFalse(startup.complete());
        assertTrue(startup.failed());
        assertEquals(List.of("guard", "report"), steps);
        assertEquals(List.of(broken), reported);
    }

    @Test
    void anErrorSuchAsAMissingClassIsCaughtToo() {
        Error missing = new NoClassDefFoundError("made up");
        run(() -> steps.add("guard"), fails(missing));
        assertTrue(startup.failed());
        assertEquals(List.of(missing), reported);
    }

    @Test
    void aReportThatFailsDoesNotEscape() {
        startup.run(() -> { }, fails(new IllegalStateException("made up")), cause -> {
            throw new IllegalStateException("the report broke too");
        }, () -> steps.add("shutdown"));
        assertTrue(startup.failed());
        assertFalse(startup.complete());
        assertTrue(steps.isEmpty());
    }
}

package com.extantape.posse;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * What happens when Posse is disabled (D401). A disabled plugin's listeners stop working, so every rule Posse keeps
 * (home worlds, circles, chat and the join pause) would lift while players stay on. Unless the server is already
 * stopping, Posse shuts it down, so nobody plays without the rules.
 *
 * <p>Paper's shutdown only asks the main loop to stop. The stop then disables every other plugin before it disconnects
 * anyone, and chat runs on its own thread, so players could still reach each other for that whole time. Posse therefore
 * disconnects everyone itself, while its own listeners are still in place.
 *
 * <p>This can't help if the jar is removed, the plugin never loads, the process is killed, or another plugin
 * unregisters Posse's listeners without disabling it.
 */
final class DisableGuard {
    static final String STOPPING =
            "Posse was disabled while the server was running, so its safety rules no longer apply. Shutting the server down. Start it again to bring the rules back.";

    static final String SHUTDOWN_FAILED =
            "Posse was disabled while the server was running, so its safety rules no longer apply, and the server couldn't be shut down. Stop it now.";

    /** What each player sees when they are disconnected. Kept plain, since many players are children. */
    static final String DISCONNECTED = "The server is stopping for a moment. Please come back later.";

    private DisableGuard() {
    }

    /**
     * Unless the server is already stopping: asks it to shut down, disconnects everyone, then logs why. Each step runs
     * even if the one before it failed, and nothing escapes. If the server can't say whether it is stopping, it is
     * treated as running. Returns true if a shutdown was asked for.
     */
    static boolean onDisable(BooleanSupplier serverStopping, Runnable shutDown, Runnable disconnectEveryone,
                             Consumer<String> log) {
        boolean stopping;
        try {
            stopping = serverStopping.getAsBoolean();
        } catch (Throwable t) {
            stopping = false;
        }
        if (stopping) return false;
        String message = STOPPING;
        try {
            shutDown.run();
        } catch (Throwable t) {
            message = SHUTDOWN_FAILED;
        }
        try {
            disconnectEveryone.run();
        } catch (Throwable ignored) {
            // The server's own stop disconnects anyone left.
        }
        try {
            log.accept(message);
        } catch (Throwable ignored) {
            // Nothing may escape onDisable before the rest of the clean-up runs.
        }
        return true;
    }
}

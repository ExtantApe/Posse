package com.extantape.posse;

import java.util.function.Consumer;

/**
 * Starts the plugin so that a failure leaves the door shut. Paper disables a plugin whose {@code onEnable} throws, and
 * a disabled plugin's listeners stop working, so nothing may escape. The join guard goes in first. If anything after it
 * fails, the plugin stays enabled with joins paused. If the guard itself can't go in, the server is shut down, because
 * nothing would be left to keep players out.
 */
final class Startup {
    private volatile boolean complete;
    private volatile boolean failed;

    /** True only once every step has finished. */
    boolean complete() {
        return complete;
    }

    boolean failed() {
        return failed;
    }

    void run(Runnable guard, Runnable rest, Consumer<Throwable> onFailed, Runnable shutDown) {
        try {
            guard.run();
        } catch (Throwable t) {
            failed = true;
            // The shutdown comes first, so a failure while reporting can't stop it.
            shutDown.run();
            report(onFailed, t);
            return;
        }
        try {
            rest.run();
            complete = true;
        } catch (Throwable t) {
            failed = true;
            report(onFailed, t);
        }
    }

    private static void report(Consumer<Throwable> onFailed, Throwable cause) {
        try {
            onFailed.accept(cause);
        } catch (Throwable again) {
            // Nothing may escape. Joins stay paused because the startup never completed.
            again.printStackTrace();
        }
    }
}

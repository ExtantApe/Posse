package com.extantape.posse;

import com.extantape.posse.rules.Reach;

import java.util.function.Supplier;

/**
 * The answer behind {@link com.extantape.posse.api.ReachService#circlesSetUp()}, kept apart from the plugin so it can
 * be tested. Other plugins use it to fail closed: no circles means nobody has a circle to share (K998).
 */
final class CirclesSetUp {
    private CirclesSetUp() {
    }

    /**
     * True only when Posse is enabled, has finished starting with working rules, and has at least one circle. False
     * with no circles, while paused or disabled, and if anything goes wrong while asking.
     *
     * @param enabled whether the plugin is enabled
     * @param paused  whether Posse is paused (startup not finished, or a config it couldn't read)
     * @param reach   the current rules, or null while paused
     */
    static boolean answer(boolean enabled, boolean paused, Supplier<Reach> reach) {
        if (!enabled || paused || reach == null) return false;
        try {
            Reach rules = reach.get();
            return rules != null && rules.active() && !rules.circles().isEmpty();
        } catch (RuntimeException e) {
            return false;
        }
    }
}

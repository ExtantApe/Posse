package com.extantape.posse;

import com.extantape.posse.rules.HomeWorlds;
import com.extantape.posse.rules.Reach;

import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The answer behind {@link com.extantape.posse.api.ReachService#mayBeIn}, kept apart from the plugin so it can be
 * tested. The web map asks it before listing a world's map, so it fails closed (K907).
 */
final class MayBeIn {
    private MayBeIn() {
    }

    /** One reading of the rules, so a reload can't mix old circles with new home worlds. */
    record Rules(Reach reach, HomeWorlds homeWorlds) {
    }

    /**
     * Whether a viewer with these permissions may be in {@code world}. False while Posse is disabled or paused, with no
     * rules, for a missing world or permission check, and if anything goes wrong while asking.
     */
    static boolean answer(boolean enabled, boolean paused, Supplier<Rules> rules, Predicate<String> viewerHas, String world) {
        if (!enabled || paused || rules == null || viewerHas == null || world == null) return false;
        try {
            Rules r = rules.get();
            if (r == null || r.reach() == null || r.homeWorlds() == null) return false;
            return r.homeWorlds().mayBeIn(r.reach(), viewerHas, world);
        } catch (RuntimeException e) {
            return false;
        }
    }
}

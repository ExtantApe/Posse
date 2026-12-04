package com.extantape.posse;

import com.extantape.posse.rules.HomeWorlds;
import com.extantape.posse.rules.Reach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** K907: the plugin-level answer fails closed whenever Posse isn't running with working rules. */
class MayBeInTest {
    private static final Reach REACH = new Reach(List.of("kids", "adults"), Set.of(), Map.of(), List.of());
    private static final HomeWorlds HOME = new HomeWorlds(Map.of(
            "kids", new HomeWorlds.Entry(Set.of("kidland"), null),
            "adults", HomeWorlds.Entry.noLimits()), null, "kidland");
    private static final MayBeIn.Rules RULES = new MayBeIn.Rules(REACH, HOME);
    private static final Predicate<String> ADULT = (Reach.CIRCLE_PERMISSION + "adults")::equals;
    private static final Predicate<String> KID = (Reach.CIRCLE_PERMISSION + "kids")::equals;

    @Test
    void runningPosseAnswersByHomeWorlds() {
        assertTrue(MayBeIn.answer(true, false, () -> RULES, ADULT, "grownups"));
        assertTrue(MayBeIn.answer(true, false, () -> RULES, KID, "kidland"));
        assertFalse(MayBeIn.answer(true, false, () -> RULES, KID, "grownups"));
    }

    @Test
    void pausedOrDisabledIsANoEvenForAnUnlimitedCircle() {
        assertFalse(MayBeIn.answer(true, true, () -> RULES, ADULT, "grownups"));
        assertFalse(MayBeIn.answer(false, false, () -> RULES, ADULT, "grownups"));
    }

    @Test
    void missingRulesOrAFailureWhileAskingIsANo() {
        assertFalse(MayBeIn.answer(true, false, null, ADULT, "grownups"));
        assertFalse(MayBeIn.answer(true, false, () -> null, ADULT, "grownups"));
        assertFalse(MayBeIn.answer(true, false, () -> new MayBeIn.Rules(null, HOME), ADULT, "grownups"));
        assertFalse(MayBeIn.answer(true, false, () -> new MayBeIn.Rules(REACH, null), ADULT, "grownups"));
        assertFalse(MayBeIn.answer(true, false, () -> { throw new IllegalStateException("made up"); }, ADULT, "grownups"));
        assertFalse(MayBeIn.answer(true, false, () -> RULES, null, "grownups"));
        assertFalse(MayBeIn.answer(true, false, () -> RULES, ADULT, null));
    }
}

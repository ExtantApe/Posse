package com.extantape.posse;

import com.extantape.posse.rules.Reach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** K998: other plugins ask whether circles are set up, so no circles can mean nobody is shown. */
class CirclesSetUpTest {
    private static Reach rules(String... circles) {
        return new Reach(List.of(circles), Set.of(), Map.of(), List.of("_nether", "_the_end"));
    }

    @Test
    void withCirclesAndPosseRunningTheAnswerIsYes() {
        assertTrue(CirclesSetUp.answer(true, false, () -> rules("red", "blue")));
        assertTrue(CirclesSetUp.answer(true, false, () -> rules("red")));
    }

    @Test
    void withNoCirclesTheAnswerIsNo() {
        assertFalse(CirclesSetUp.answer(true, false, CirclesSetUpTest::rules));
    }

    @Test
    void whilePausedTheAnswerIsNoEvenWithCircles() {
        assertFalse(CirclesSetUp.answer(true, true, () -> rules("red")));
        assertFalse(CirclesSetUp.answer(true, true, () -> null), "a config that couldn't be read leaves no rules");
    }

    @Test
    void whenDisabledTheAnswerIsNo() {
        assertFalse(CirclesSetUp.answer(false, false, () -> rules("red")));
    }

    @Test
    void noRulesOrAFailureWhileAskingIsANo() {
        assertFalse(CirclesSetUp.answer(true, false, () -> null));
        assertFalse(CirclesSetUp.answer(true, false, null));
        assertFalse(CirclesSetUp.answer(true, false, () -> {
            throw new IllegalStateException("made up");
        }));
    }
}

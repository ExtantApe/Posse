package com.extantape.posse.rules;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** K907: the web map asks whether a viewer may be in a world under home worlds, before it lists that world's map. */
class MayBeInTest {
    private static final Reach REACH = new Reach(List.of("kids", "adults", "newcircle"), Set.of(), Map.of(), List.of("_nether", "_the_end"));

    private static HomeWorlds rules() {
        Map<String, HomeWorlds.Entry> by = new LinkedHashMap<>();
        by.put("kids", new HomeWorlds.Entry(Set.of("kidland", "kidland_nether", "station"), "Hello kid"));
        by.put("adults", HomeWorlds.Entry.noLimits());
        return new HomeWorlds(by, new HomeWorlds.Entry(Set.of("station"), null), "station");
    }

    private static Predicate<String> has(String... circles) {
        Set<String> nodes = new java.util.HashSet<>();
        for (String c : circles) nodes.add(Reach.CIRCLE_PERMISSION + c);
        return nodes::contains;
    }

    @Test
    void aKidMaySeeOnlyTheWorldsTheirCircleLists() {
        HomeWorlds h = rules();
        assertTrue(h.mayBeIn(REACH, has("kids"), "kidland"));
        assertTrue(h.mayBeIn(REACH, has("kids"), "kidland_nether"));
        assertTrue(h.mayBeIn(REACH, has("kids"), "station"));
        assertFalse(h.mayBeIn(REACH, has("kids"), "grownups"), "an adult world their circle doesn't list");
        assertFalse(h.mayBeIn(REACH, has("kids"), "kidland_the_end"), "a dimension counts only when it's listed");
    }

    @Test
    void anUnlimitedCircleMeansEveryWorld() {
        HomeWorlds h = rules();
        assertTrue(h.mayBeIn(REACH, has("adults"), "grownups"));
        assertTrue(h.mayBeIn(REACH, has("adults"), "kidland"));
        assertTrue(h.mayBeIn(REACH, has("kids", "adults"), "grownups"), "an unlimited circle wins over a limited one");
    }

    @Test
    void noCircleOrACircleWithNoEntryGetsTheNoCircleWorlds() {
        HomeWorlds h = rules();
        assertTrue(h.mayBeIn(REACH, has(), "station"));
        assertFalse(h.mayBeIn(REACH, has(), "kidland"));
        assertFalse(h.mayBeIn(REACH, has(), "grownups"));
        assertFalse(h.mayBeIn(REACH, has("newcircle"), "grownups"), "a circle with no entry lifts nothing");
        assertTrue(h.mayBeIn(REACH, has("newcircle"), "station"));
    }

    @Test
    void withNoNoCircleEntryOnlyTheLobbyCounts() {
        Map<String, HomeWorlds.Entry> by = new LinkedHashMap<>();
        by.put("kids", new HomeWorlds.Entry(Set.of("kidland"), null));
        assertTrue(new HomeWorlds(by, null, "station").mayBeIn(REACH, has(), "station"));
        assertFalse(new HomeWorlds(by, null, "station").mayBeIn(REACH, has(), "grownups"));
        assertFalse(new HomeWorlds(by, null, "").mayBeIn(REACH, has(), "station"), "no lobby and no entry: no world at all");
    }

    @Test
    void homeWorldsOffOrNoCirclesMeansNoLimitFromPosse() {
        assertTrue(HomeWorlds.OFF.mayBeIn(REACH, has(), "grownups"), "home worlds off: Posse puts no limit on worlds");
        Reach none = new Reach(List.of(), Set.of(), Map.of(), List.of());
        assertTrue(rules().mayBeIn(none, has(), "grownups"), "no circles: home worlds can't apply, as in game");
    }

    @Test
    void bypassDoesNotLiftHomeWorlds() {
        Predicate<String> mod = has("kids").or(Reach.BYPASS::equals);
        assertFalse(rules().mayBeIn(REACH, mod, "grownups"));
    }

    @Test
    void aMissingWorldOrPermissionCheckOrAFailureIsANo() {
        HomeWorlds h = rules();
        assertFalse(h.mayBeIn(REACH, null, "kidland"));
        assertFalse(h.mayBeIn(REACH, has("adults"), null));
        assertFalse(h.mayBeIn(REACH, has("adults"), ""));
        assertFalse(h.mayBeIn(REACH, node -> { throw new IllegalStateException("made up"); }, "kidland"));
    }
}

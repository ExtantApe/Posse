package com.extantape.posse.rules;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import static com.extantape.posse.rules.Players.circle;
import static com.extantape.posse.rules.Players.player;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HomeWorldsTest {
    private static final Set<String> WORLDS = Set.of("main", "kidland", "kidland_nether", "kidland_the_end", "grownups", "station", "cave");
    private static final Predicate<String> EXISTS = WORLDS::contains;
    private static final Reach REACH = new Reach(List.of("kids", "adults"), Set.of(), Map.of(), List.of("_nether", "_the_end"));

    private static HomeWorlds configured() {
        Map<String, HomeWorlds.Entry> by = new LinkedHashMap<>();
        by.put("kids", new HomeWorlds.Entry(Set.of("kidland", "kidland_nether", "kidland_the_end"), "kidland", "Hello kid"));
        return new HomeWorlds(by, new HomeWorlds.Entry(Set.of(), "station", null));
    }

    private static HomeWorlds.Move decide(HomeWorlds h, Subject s) {
        return h.decide(REACH, s, s.world(), EXISTS);
    }

    @Test
    void aKidInAKidsWorldStays() {
        for (String w : List.of("kidland", "kidland_nether", "kidland_the_end")) {
            assertNull(decide(configured(), player("Kit", w, circle("kids"))), w);
        }
    }

    @Test
    void aKidInTheAdultsWorldTheStationOrACaveIsMovedToTheirFallback() {
        for (String w : List.of("grownups", "station", "cave", "main")) {
            HomeWorlds.Move m = decide(configured(), player("Kit", w, circle("kids")));
            assertEquals("kidland", m.world(), w);
            assertFalse(m.disconnect());
            assertEquals(HomeWorlds.Kind.CIRCLE, m.kind());
            assertEquals("Hello kid", m.message());
        }
    }

    @Test
    void theVisitorInBothCirclesIsNeverMoved() {
        assertNull(decide(configured(), player("Vee", "grownups", circle("kids"), circle("adults"))));
        assertNull(decide(configured(), player("Vee", "station", circle("kids"), circle("adults"))));
    }

    @Test
    void anAdultIsNeverMoved() {
        assertNull(decide(configured(), player("Ada", "grownups", circle("adults"))));
        assertNull(decide(configured(), player("Ada", "kidland", circle("adults"))));
    }

    @Test
    void someoneWithNoCircleGoesToTheStationUnlessAlreadyThere() {
        HomeWorlds.Move m = decide(configured(), player("New", "grownups"));
        assertEquals("station", m.world());
        assertEquals(HomeWorlds.Kind.NO_CIRCLE, m.kind());
        assertNull(m.message());
        assertNull(decide(configured(), player("New", "station")));
    }

    private static Predicate<String> without(String world) {
        return w -> !w.equals(world) && EXISTS.test(w);
    }

    private static void assertDisconnect(HomeWorlds.Move m, String wanted) {
        assertEquals(HomeWorlds.Kind.DISCONNECT, m.kind());
        assertTrue(m.disconnect());
        assertNull(m.world(), "a disconnect names no world to send them to");
        assertEquals(wanted, m.wanted());
    }

    @Test
    void aMissingFallbackDisconnectsAKidWhereverTheyAreThatIsNotAllowed() {
        for (String w : List.of("grownups", "station", "cave")) {
            assertDisconnect(configured().decide(REACH, player("Kit", w, circle("kids")), w, without("kidland")), "kidland");
        }
    }

    @Test
    void aMissingFallbackDisconnectsAKidAlreadyInTheMainWorld() {
        assertDisconnect(configured().decide(REACH, player("Kit", "main", circle("kids")), "main", without("kidland")), "kidland");
    }

    @Test
    void aMissingFallbackLeavesAKidInAnotherAllowedWorld() {
        assertNull(configured().decide(REACH, player("Kit", "kidland_nether", circle("kids")), "kidland_nether", without("kidland")));
    }

    @Test
    void aMissingNoCircleFallbackDisconnectsSomeoneWithNoCircle() {
        for (String w : List.of("grownups", "main")) {
            assertDisconnect(configured().decide(REACH, player("New", w), w, without("station")), "station");
        }
    }

    @Test
    void withNoWorldLoadedAtAllTheAnswerIsStillDisconnect() {
        assertDisconnect(configured().decide(REACH, player("Kit", "main", circle("kids")), "main", w -> false), "kidland");
    }

    @Test
    void withSeveralCirclesTheFirstEntrysFallbackIsTheOnlyOneUsed() {
        Map<String, HomeWorlds.Entry> by = new LinkedHashMap<>();
        by.put("kids", new HomeWorlds.Entry(Set.of("kidland"), "kidland", null));
        by.put("adults", new HomeWorlds.Entry(Set.of("grownups"), "grownups", null));
        HomeWorlds both = new HomeWorlds(by, null);
        Subject vee = player("Vee", "cave", circle("adults"), circle("kids"));
        assertEquals("kidland", both.decide(REACH, vee, "cave", EXISTS).world());
        // The second entry's fallback exists, and still doesn't stand in for the first one's.
        assertDisconnect(both.decide(REACH, vee, "cave", without("kidland")), "kidland");
    }

    @Test
    void aMoveTurnedIntoADisconnectKeepsTheWorldItWanted() {
        HomeWorlds.Move move = decide(configured(), player("Kit", "grownups", circle("kids")));
        assertFalse(move.disconnect());
        assertDisconnect(move.asDisconnect(), "kidland");
    }

    @Test
    void aKidWhoHoldsOnlyKidsCirclesAcrossTwoEntriesMayBeInEitherSet() {
        Map<String, HomeWorlds.Entry> by = new LinkedHashMap<>();
        by.put("kids", new HomeWorlds.Entry(Set.of("kidland"), "kidland", null));
        by.put("adults", new HomeWorlds.Entry(Set.of("grownups"), "grownups", null));
        HomeWorlds both = new HomeWorlds(by, null);
        assertNull(decide(both, player("Vee", "grownups", circle("kids"), circle("adults"))));
        assertEquals("kidland", decide(both, player("Vee", "cave", circle("kids"), circle("adults"))).world());
    }

    @Test
    void theRespawnPointIsCheckedNotTheCurrentWorld() {
        Subject kid = player("Kit", "kidland", circle("kids"));
        assertEquals("kidland", configured().decide(REACH, kid, "grownups", EXISTS).world());
    }

    @Test
    void offMovesNobody() {
        assertFalse(HomeWorlds.OFF.enabled());
        assertNull(decide(HomeWorlds.OFF, player("Kit", "grownups", circle("kids"))));
        assertNull(decide(HomeWorlds.OFF, player("New", "grownups")));
    }

    @Test
    void withNoCirclesInUseNobodyIsMoved() {
        Reach none = new Reach(List.of(), Set.of(), Map.of(), List.of());
        assertNull(configured().decide(none, player("New", "grownups"), "grownups", EXISTS));
    }

    @Test
    void namedWorldsListsEveryWorldTheSectionMentions() {
        assertEquals(Set.of("kidland", "kidland_nether", "kidland_the_end", "station"), configured().namedWorlds());
    }

    @Test
    void aFirstJoinWaitsForPlacementAndAReturningPlayerDoesNot() {
        assertEquals(20, HomeWorlds.joinDelayTicks(false));
        assertEquals(0, HomeWorlds.joinDelayTicks(true));
    }

    /** Kids may use their own world or the station; people in no circle the cave, where they wait, or the station. */
    private static HomeWorlds withLobby(String lobby) {
        Map<String, HomeWorlds.Entry> by = new LinkedHashMap<>();
        by.put("kids", new HomeWorlds.Entry(Set.of("kidland", "station"), "kidland", "Hello kid"));
        return new HomeWorlds(by, new HomeWorlds.Entry(Set.of("cave", "station"), "cave", "Wait here"), lobby);
    }

    private static HomeWorlds.Move without(HomeWorlds h, Subject s, String... missing) {
        Set<String> gone = Set.of(missing);
        return h.decide(REACH, s, s.world(), w -> EXISTS.test(w) && !gone.contains(w));
    }

    @Test
    void theLobbyIsNotUsedWhileTheHomeWorldIsLoaded() {
        assertEquals("kidland", decide(withLobby("station"), player("Kit", "grownups", circle("kids"))).world());
    }

    @Test
    void withNoHomeWorldAnAllowedLoadedLobbyTakesThemWithoutTheEntrysOwnLine() {
        HomeWorlds.Move m = without(withLobby("station"), player("Kit", "grownups", circle("kids")), "kidland");
        assertEquals("station", m.world());
        assertEquals("kidland", m.wanted());
        assertEquals(HomeWorlds.Kind.LOBBY, m.kind());
        assertNull(m.message());
        assertFalse(m.disconnect());
    }

    @Test
    void someoneAlreadyInTheAllowedLobbyStays() {
        assertNull(without(withLobby("station"), player("Kit", "station", circle("kids")), "kidland"));
        assertNull(without(withLobby("station"), player("New", "station"), "cave"));
    }

    @Test
    void aLobbyTheirGroupMayNotBeInDisconnects() {
        assertDisconnect(without(withLobby("grownups"), player("Kit", "main", circle("kids")), "kidland"), "kidland");
        assertDisconnect(without(withLobby("kidland"), player("New", "main"), "cave"), "cave");
    }

    @Test
    void aLobbyThatIsNotLoadedDisconnects() {
        assertDisconnect(without(withLobby("station"), player("Kit", "grownups", circle("kids")), "kidland", "station"), "kidland");
        assertDisconnect(without(withLobby("station"), player("New", "grownups"), "cave", "station"), "cave");
    }

    @Test
    void withNoLobbyNamedAMissingHomeWorldDisconnects() {
        for (String none : new String[]{"", null}) {
            assertDisconnect(without(withLobby(none), player("Kit", "grownups", circle("kids")), "kidland"), "kidland");
        }
    }

    @Test
    void peopleInNoCircleFollowTheSameRuleUsingTheirOwnList() {
        HomeWorlds.Move m = without(withLobby("station"), player("New", "grownups"), "cave");
        assertEquals("station", m.world());
        assertEquals(HomeWorlds.Kind.LOBBY, m.kind());
    }

    @Test
    void aNoCircleListLetsThemStayInAnyWorldOnIt() {
        assertNull(decide(withLobby(""), player("New", "station")));
        assertNull(decide(withLobby(""), player("New", "cave")));
        assertEquals("cave", decide(withLobby(""), player("New", "main")).world());
    }

    @Test
    void theMainWorldIsUsedOnlyWhenItIsTheNamedAllowedLobby() {
        assertDisconnect(without(withLobby(""), player("Kit", "grownups", circle("kids")), "kidland"), "kidland");
        assertDisconnect(without(withLobby("main"), player("Kit", "grownups", circle("kids")), "kidland"), "kidland");
        Map<String, HomeWorlds.Entry> by = new LinkedHashMap<>();
        by.put("kids", new HomeWorlds.Entry(Set.of("kidland", "main"), "kidland", null));
        HomeWorlds mainIsLobby = new HomeWorlds(by, null, "main");
        assertEquals("main", without(mainIsLobby, player("Kit", "grownups", circle("kids")), "kidland").world());
    }

    @Test
    void aHomeWorldTheGroupMayNotBeInDisconnectsEvenWithAnAllowedLobby() {
        Map<String, HomeWorlds.Entry> by = new LinkedHashMap<>();
        by.put("kids", new HomeWorlds.Entry(Set.of("station"), "kidland", null));
        HomeWorlds wrong = new HomeWorlds(by, null, "station");
        assertDisconnect(decide(wrong, player("Kit", "grownups", circle("kids"))), "kidland");
    }

    @Test
    void theLobbyCountsAsANamedWorldOnlyWhileTheRulesAreOn() {
        assertEquals(Set.of("cave", "kidland", "station"), withLobby("station").namedWorlds());
        assertTrue(new HomeWorlds(Map.of(), null, "station").namedWorlds().isEmpty());
        assertTrue(new HomeWorlds(Map.of(), null, "station").problems(w -> false).isEmpty());
    }

    @Test
    void aMissingWorldSaysWhatHappensMeanwhile() {
        assertTrue(withLobby("station").problems(EXISTS).isEmpty());
        assertEquals(List.of("home-worlds: the world \"kidland\" doesn't exist, so players who need it go to the lobby "
                        + "if their group may be there, and are disconnected if not."),
                withLobby("station").problems(w -> !w.equals("kidland")));
        assertEquals(List.of("home-worlds: the world \"kidland\" doesn't exist, so players who need it are disconnected "
                        + "until it does."),
                withLobby("").problems(w -> !w.equals("kidland")));
        assertEquals(List.of("home-worlds: the lobby world \"main\" doesn't exist, so a player whose home world can't "
                        + "be used is disconnected."),
                withLobby("main").problems(w -> !w.equals("main")));
        assertEquals(List.of("home-worlds: the world \"cave\" doesn't exist, so players who need it are disconnected "
                        + "until it does."),
                withLobby("cave").problems(w -> !w.equals("cave")));
    }

    @Test
    void aKidPlacedInAnAllowedLobbyStaysAndOneInADisallowedWorldIsMoved() {
        Map<String, HomeWorlds.Entry> by = new LinkedHashMap<>();
        by.put("kids", new HomeWorlds.Entry(Set.of("kidland", "cave"), "kidland", null));
        HomeWorlds lobbyAllowed = new HomeWorlds(by, null);
        assertNull(decide(lobbyAllowed, player("Kit", "cave", circle("kids"))));
        assertEquals("kidland", decide(lobbyAllowed, player("Kit", "grownups", circle("kids"))).world());
    }
}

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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HomeWorldsTest {
    private static final Set<String> WORLDS = Set.of("main", "kidland", "kidland_nether", "kidland_the_end", "grownups", "station", "cave");
    private static final Predicate<String> EXISTS = WORLDS::contains;
    private static final Reach REACH = new Reach(List.of("kids", "adults"), Set.of(), Map.of(), List.of("_nether", "_the_end"));

    /** Kids may be in their own worlds or the station, people with no circle only the station. The station is the lobby. */
    private static HomeWorlds configured() {
        return withLobby("station");
    }

    private static HomeWorlds withLobby(String lobby) {
        Map<String, HomeWorlds.Entry> by = new LinkedHashMap<>();
        by.put("kids", new HomeWorlds.Entry(Set.of("kidland", "kidland_nether", "kidland_the_end", "station"), "Hello kid"));
        by.put("adults", HomeWorlds.Entry.noLimits());
        return new HomeWorlds(by, new HomeWorlds.Entry(Set.of("station"), "Wait here"), lobby);
    }

    private static HomeWorlds.Move decide(HomeWorlds h, Subject s) {
        return h.decide(REACH, s, s.world(), EXISTS);
    }

    private static HomeWorlds.Move without(HomeWorlds h, Subject s, String... missing) {
        Set<String> gone = Set.of(missing);
        return h.decide(REACH, s, s.world(), w -> EXISTS.test(w) && !gone.contains(w));
    }

    private static void assertDisconnect(HomeWorlds.Move m, String why) {
        assertEquals(HomeWorlds.Kind.DISCONNECT, m.kind());
        assertTrue(m.disconnect());
        assertNull(m.world(), "a disconnect names no world to send them to");
        assertNull(m.message());
        assertEquals(why, m.why());
    }

    private static final String UNSET = "no lobby-world is set";

    private static String closed(String lobby) {
        return "the lobby \"" + lobby + "\" isn't open to their group";
    }

    private static String unloaded(String lobby) {
        return "the lobby \"" + lobby + "\" isn't loaded";
    }

    @Test
    void aKidInAKidsWorldStays() {
        for (String w : List.of("kidland", "kidland_nether", "kidland_the_end", "station")) {
            assertNull(decide(configured(), player("Kit", w, circle("kids"))), w);
        }
    }

    @Test
    void aKidOutsideTheirWorldsGoesToTheLobbyAlthoughTheirOtherWorldsAreLoaded() {
        for (String w : List.of("grownups", "cave", "main")) {
            HomeWorlds.Move m = decide(configured(), player("Kit", w, circle("kids")));
            assertEquals("station", m.world(), w);
            assertFalse(m.disconnect());
            assertEquals(HomeWorlds.Kind.LOBBY, m.kind());
            assertEquals("Hello kid", m.message());
            assertNull(m.why());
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
    void someoneWithNoCircleGoesToTheLobbyUnlessAlreadyInAWorldOnTheirList() {
        HomeWorlds.Move m = decide(configured(), player("New", "grownups"));
        assertEquals("station", m.world());
        assertEquals(HomeWorlds.Kind.NO_CIRCLE, m.kind());
        assertEquals("Wait here", m.message());
        assertNull(decide(configured(), player("New", "station")));
    }

    @Test
    void withNoLobbySetEveryoneOutsideTheirWorldsIsDisconnected() {
        for (String none : new String[]{"", null}) {
            assertDisconnect(decide(withLobby(none), player("Kit", "grownups", circle("kids"))), UNSET);
            assertDisconnect(decide(withLobby(none), player("New", "kidland")), UNSET);
        }
    }

    @Test
    void aLobbyTheirGroupMayNotBeInDisconnects() {
        assertDisconnect(decide(withLobby("grownups"), player("Kit", "main", circle("kids"))), closed("grownups"));
        // Open to kids, and not on the no-circle list.
        assertDisconnect(decide(withLobby("kidland"), player("New", "main")), closed("kidland"));
    }

    @Test
    void aLobbyThatIsNotLoadedDisconnectsAndNoOtherAllowedWorldStandsIn() {
        assertDisconnect(without(configured(), player("Kit", "grownups", circle("kids")), "station"), unloaded("station"));
        assertDisconnect(without(configured(), player("New", "grownups"), "station"), unloaded("station"));
        assertDisconnect(configured().decide(REACH, player("Kit", "main", circle("kids")), "main", w -> false),
                unloaded("station"));
    }

    @Test
    void someoneAlreadyInAnAllowedWorldStaysWhateverTheLobbyIsDoing() {
        assertNull(without(configured(), player("Kit", "kidland_nether", circle("kids")), "station"));
        assertNull(decide(withLobby(""), player("Kit", "kidland", circle("kids"))));
        assertNull(decide(withLobby(""), player("New", "station")));
    }

    @Test
    void theNoCircleListMayHoldSeveralWorlds() {
        HomeWorlds two = new HomeWorlds(Map.of(), new HomeWorlds.Entry(Set.of("cave", "station"), null), "station");
        assertNull(decide(two, player("New", "cave")));
        assertEquals("station", decide(two, player("New", "main")).world());
    }

    @Test
    void theMainWorldIsUsedOnlyWhenItIsTheNamedAllowedLobby() {
        assertDisconnect(decide(withLobby(""), player("Kit", "grownups", circle("kids"))), UNSET);
        assertDisconnect(decide(withLobby("main"), player("Kit", "grownups", circle("kids"))), closed("main"));
        Map<String, HomeWorlds.Entry> by = new LinkedHashMap<>();
        by.put("kids", new HomeWorlds.Entry(Set.of("kidland", "main"), null));
        HomeWorlds mainIsLobby = new HomeWorlds(by, null, "main");
        assertEquals("main", decide(mainIsLobby, player("Kit", "grownups", circle("kids"))).world());
    }

    @Test
    void aKidWhoHoldsOnlyKidsCirclesAcrossTwoEntriesMayBeInEitherSetAndInTheLobbyEitherOpens() {
        Map<String, HomeWorlds.Entry> by = new LinkedHashMap<>();
        by.put("kids", new HomeWorlds.Entry(Set.of("kidland"), "First line"));
        by.put("adults", new HomeWorlds.Entry(Set.of("grownups", "station"), "Second line"));
        HomeWorlds both = new HomeWorlds(by, null, "station");
        assertNull(decide(both, player("Vee", "grownups", circle("kids"), circle("adults"))));
        HomeWorlds.Move m = decide(both, player("Vee", "cave", circle("adults"), circle("kids")));
        assertEquals("station", m.world());
        assertEquals("First line", m.message(), "the entry listed first in the config");
        assertDisconnect(decide(both, player("Kit", "cave", circle("kids"))), closed("station"));
    }

    @Test
    void aMoveTurnedIntoADisconnectSaysTheLobbyIsNotLoaded() {
        HomeWorlds.Move move = decide(configured(), player("Kit", "grownups", circle("kids")));
        assertDisconnect(move.asDisconnect(), unloaded("station"));
        HomeWorlds.Move none = decide(withLobby(""), player("Kit", "grownups", circle("kids")));
        assertSame(none, none.asDisconnect());
    }

    @Test
    void theRespawnPointIsCheckedNotTheCurrentWorld() {
        Subject kid = player("Kit", "kidland", circle("kids"));
        assertEquals("station", configured().decide(REACH, kid, "grownups", EXISTS).world());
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

    @Test
    void theLobbyCountsAsANamedWorldOnlyWhileTheRulesAreOn() {
        HomeWorlds elsewhere = new HomeWorlds(Map.of(), new HomeWorlds.Entry(Set.of("cave"), null), "station");
        assertEquals(Set.of("cave", "station"), elsewhere.namedWorlds());
        assertTrue(new HomeWorlds(Map.of(), null, "station").namedWorlds().isEmpty());
        assertTrue(new HomeWorlds(Map.of(), null, "station").problems(w -> false).isEmpty());
    }

    /** Kids have an entry; the config says nothing about players in no circle. */
    private static HomeWorlds noEntry(String lobby) {
        return new HomeWorlds(Map.of("kids", new HomeWorlds.Entry(Set.of("kidland", "station"), "Hello kid")), null, lobby);
    }

    @Test
    void withNoNoCircleEntryAPlayerInNoCircleMayOnlyBeInTheLobby() {
        for (String w : List.of("grownups", "kidland", "main", "cave")) {
            HomeWorlds.Move m = decide(noEntry("station"), player("New", w));
            assertEquals(HomeWorlds.Kind.NO_CIRCLE, m == null ? null : m.kind(), w);
            assertEquals("station", m.world(), w);
            assertNull(m.message(), "the default waiting line");
        }
        assertNull(decide(noEntry("station"), player("New", "station")));
        assertEquals(Set.of("station"), noEntry("station").noCircleWorlds());
    }

    @Test
    void withNoNoCircleEntryAndNoUsableLobbyAPlayerInNoCircleIsDisconnectedEverywhere() {
        for (String w : List.of("station", "kidland", "main")) {
            HomeWorlds.Move m = decide(noEntry(""), player("New", w));
            assertEquals(HomeWorlds.Kind.DISCONNECT, m == null ? null : m.kind(), w);
            assertEquals(UNSET, m.why(), w);
        }
        HomeWorlds.Move gone = without(noEntry("station"), player("New", "main"), "station");
        assertEquals(unloaded("station"), gone == null ? null : gone.why());
        assertEquals(Set.of(), noEntry("").noCircleWorlds());
    }

    @Test
    void withNoNoCircleEntryTheRulesStillCoverAPlayerInNoCircle() {
        for (String lobby : List.of("station", "")) {
            assertTrue(noEntry(lobby).governs(REACH, player("New", "main")), lobby);
        }
        // A circle with no entry is covered the same way (owner, 2026-11-30).
        assertTrue(noEntry("station").governs(REACH, player("Ada", "main", circle("adults"))));
        assertEquals(HomeWorlds.Kind.NO_CIRCLE, decide(noEntry("station"), player("Ada", "main", circle("adults"))).kind());
        assertEquals(Set.of(), HomeWorlds.OFF.noCircleWorlds());
        assertEquals(Set.of(), new HomeWorlds(Map.of(), null, "station").noCircleWorlds(), "off stays off");
    }

    @Test
    void aMissingWorldSaysWhatHappensMeanwhile() {
        assertTrue(configured().problems(EXISTS).isEmpty());
        assertEquals(List.of("home-worlds: the world \"kidland\" doesn't exist. Check its spelling, or load it."),
                configured().problems(w -> !w.equals("kidland")));
        assertEquals(List.of("home-worlds: the lobby world \"station\" doesn't exist, so anyone outside their home worlds "
                        + "is disconnected until it does."),
                configured().problems(w -> !w.equals("station")));
    }
}

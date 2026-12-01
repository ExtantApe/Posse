package com.extantape.posse.config;

import com.extantape.posse.rules.HomeWorlds;
import com.extantape.posse.rules.Subject;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What each circle's home-worlds setting means: a worlds list, no limits, or nothing. */
class HomeWorldsCirclesTest {
    private static final String NO_LIMITS = "adults: { unlimited: true }";

    /** Circles kids, adults and teens. Kids have a list; {@code %s} adds more entries. */
    private static final String CONFIG = """
            circles: [kids, adults, teens]
            lobby-world: hub
            home-worlds:
              kids: { worlds: [kidland, hub] }
              no-circle: { worlds: [station, hub] }
              %s
            """;

    private static SettingsLoader.Result load(String config) {
        SettingsLoader.Result r = new SettingsLoader(n -> SettingsLoader.class.getResourceAsStream("/" + n)).load(config, null, null);
        assertTrue(r.ok(), r.errors().toString());
        return r;
    }

    private static SettingsLoader.Result with(String more) {
        return load(CONFIG.formatted(more));
    }

    private static Subject in(String world, String... circles) {
        Set<String> held = new java.util.HashSet<>();
        for (String circle : circles) held.add("posse.circle." + circle);
        return Subject.of(UUID.randomUUID(), "Made-up", world, held::contains);
    }

    private static HomeWorlds.Move move(SettingsLoader.Result r, String at, String... circles) {
        return r.settings().homeWorlds().decide(r.settings().reach(), in(at, circles), at, w -> true);
    }

    private static boolean governs(SettingsLoader.Result r, String... circles) {
        return r.settings().homeWorlds().governs(r.settings().reach(), in("hub", circles));
    }

    private static String sentTo(HomeWorlds.Move m) {
        return m == null ? "stays" : m.disconnect() ? "disconnected" : m.world();
    }

    @Test
    void aKidAlsoInANewCircleWithNoEntryKeepsTheirLimits() {
        SettingsLoader.Result r = with("");
        assertEquals("hub", sentTo(move(r, "grownups", "kids", "teens")));
        assertEquals("stays", sentTo(move(r, "kidland", "kids", "teens")));
        assertEquals("hub", sentTo(move(r, "station", "kids", "teens")), "the unlisted circle adds no worlds, the no-circle list included");
        assertTrue(governs(r, "kids", "teens"));
    }

    @Test
    void aPlayerWhoseCirclesAllLackEntriesIsHandledLikeNoCircle() {
        SettingsLoader.Result r = with("");
        for (String[] circles : new String[][]{{"teens"}, {"adults"}, {"adults", "teens"}}) {
            assertEquals("hub", sentTo(move(r, "grownups", circles)), String.join(",", circles));
            assertEquals("stays", sentTo(move(r, "station", circles)));
            assertTrue(governs(r, circles));
        }
        assertEquals(HomeWorlds.Kind.NO_CIRCLE, move(r, "grownups", "teens").kind());
    }

    @Test
    void withOnlyUnlistedCirclesAndNoNoCircleEntryItIsTheLobbyOrADisconnect() {
        String config = "circles: [kids, adults]\n%s\nhome-worlds:\n  kids: { worlds: [kidland] }\n";
        SettingsLoader.Result lobby = load(config.formatted("lobby-world: hub"));
        assertEquals("hub", sentTo(move(lobby, "grownups", "adults")));
        assertEquals("hub", sentTo(move(lobby, "kidland", "adults")));
        assertEquals("stays", sentTo(move(lobby, "hub", "adults")));
        SettingsLoader.Result none = load(config.formatted(""));
        for (String w : List.of("hub", "grownups", "kidland")) assertEquals("disconnected", sentTo(move(none, w, "adults")), w);
        HomeWorlds.Move gone = lobby.settings().homeWorlds().decide(lobby.settings().reach(), in("grownups", "adults"), "grownups", w -> false);
        assertEquals("disconnected", sentTo(gone), "the lobby isn't loaded");
    }

    @Test
    void aPlayerInAnyUnlimitedCircleHasNoLimitsEvenWithALimitedOne() {
        SettingsLoader.Result r = with(NO_LIMITS);
        for (String[] circles : new String[][]{{"adults"}, {"adults", "kids"}, {"adults", "teens"}, {"kids", "teens", "adults"}}) {
            assertNull(move(r, "anywhere", circles), String.join(",", circles));
            assertFalse(governs(r, circles), String.join(",", circles));
        }
        assertEquals("hub", sentTo(move(r, "anywhere", "kids")));
        assertEquals("hub", sentTo(move(r, "anywhere", "teens")));
    }

    @Test
    void listedCirclesAddUp() {
        SettingsLoader.Result r = with("teens: { worlds: [teenland, hub] }");
        for (String w : List.of("kidland", "teenland", "hub")) assertEquals("stays", sentTo(move(r, w, "kids", "teens")), w);
        assertEquals("hub", sentTo(move(r, "grownups", "kids", "teens")));
    }

    @Test
    void unlimitedFalseBesideNothingElseAndEveryOtherInvalidFormAddsNothingAndIsNamed() {
        for (String bad : List.of(
                "adults: { worlds: [grownups], unlimited: true }",
                "adults: { worlds: [grownups], unlimited: false }",
                "adults: { unlimited: \"true\" }",
                "adults: { unlimited: 1 }",
                "adults: { unlimited: }",
                "adults: { unlimited: false }",
                "adults: {}",
                "adults: { message: Hi }",
                "adults: { fallback: grownups }",
                "adults: { unlimted: true }",
                "adults: { worlds: [] }",
                "adults: { worlds: grownups }",
                "adults: unlimited",
                "adults: true")) {
            SettingsLoader.Result r = with(bad);
            assertEquals("hub", sentTo(move(r, "grownups", "adults")), bad);
            assertTrue(governs(r, "adults"), bad);
            assertEquals("hub", sentTo(move(r, "grownups", "adults", "kids")), bad);
            assertEquals("stays", sentTo(move(r, "kidland", "adults", "kids")), bad);
            List<String> named = r.warnings().stream().filter(w -> w.contains("home-worlds.adults")).toList();
            assertTrue(named.stream().anyMatch(w -> w.contains("adds no worlds")), bad + " " + r.warnings());
        }
    }

    @Test
    void aSectionWithOnlyInvalidEntriesStaysOn() {
        for (String bad : List.of("kids: {}", "kids: { unlimited: yes please }", "kids: true", "kids:")) {
            SettingsLoader.Result r = load("circles: [kids]\nlobby-world: hub\nhome-worlds:\n  " + bad + "\n");
            assertTrue(r.settings().homeWorlds().enabled(), bad);
            assertEquals("hub", sentTo(move(r, "grownups", "kids")), bad);
            assertEquals("hub", sentTo(move(r, "grownups")), bad);
        }
    }

    @Test
    void oneCircleWrittenTwiceAddsNothing() {
        SettingsLoader.Result r = with("adults: { worlds: [grownups, hub] }\n  Adults: { unlimited: true }");
        assertEquals("hub", sentTo(move(r, "elsewhere", "adults")));
        assertEquals("hub", sentTo(move(r, "grownups", "adults")), "neither of the two is trusted");
        assertTrue(r.warnings().toString().contains("more than one entry"), r.warnings().toString());
    }

    @Test
    void everyCircleWithNoEntryIsNamedInAWarning() {
        List<String> warnings = with("").warnings();
        for (String circle : List.of("adults", "teens")) {
            assertEquals(1, warnings.stream().filter(w -> w.contains("home-worlds." + circle + " is missing")).count(), warnings.toString());
        }
        assertFalse(warnings.toString().contains("home-worlds.kids is missing"), warnings.toString());
        List<String> all = with(NO_LIMITS + "\n  teens: { worlds: [teenland, hub] }").warnings();
        assertTrue(all.isEmpty(), "an unlimited circle needs no lobby in a list: " + all);
        List<String> invalid = with("adults: {}\n  teens: { unlimited: true }").warnings();
        assertEquals(1, invalid.size(), "one warning for a broken entry: " + invalid);
        assertTrue(load("circles: [kids, adults]\n").warnings().isEmpty(), "nothing to say with home worlds off");
    }

    @Test
    void theNoCircleEntryCanNeverBeUnlimited() {
        SettingsLoader.Result r = load("circles: [kids]\nlobby-world: hub\nhome-worlds:\n  kids: { worlds: [hub] }\n  no-circle: { worlds: [hub], unlimited: true }\n");
        assertEquals("hub", sentTo(move(r, "grownups")));
        assertTrue(r.warnings().toString().contains("home-worlds.no-circle can't be unlimited"), r.warnings().toString());
    }
}

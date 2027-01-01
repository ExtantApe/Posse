package com.extantape.posse.config;

import com.extantape.posse.rules.Reach;
import com.extantape.posse.text.Messages;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SettingsLoaderTest {
    private SettingsLoader.Result load(String config, String filter, String quips) {
        return new SettingsLoader(n -> SettingsLoader.class.getResourceAsStream("/" + n)).load(config, filter, quips);
    }

    @Test
    void noConfigIsVanillaChat() {
        SettingsLoader.Result r = load(null, null, null);
        assertTrue(r.ok(), r.errors().toString());
        assertTrue(r.warnings().isEmpty(), r.warnings().toString());
        assertFalse(r.settings().reach().active());
        assertTrue(r.settings().quips().size() >= 50, "a large pool of notes");
    }

    @Test
    void circlesAndGroups() {
        SettingsLoader.Result r = load("""
                circles: [Red, blue]
                circle-only-worlds: [hall]
                world-groups:
                  home: [meadow, meadow_flat]
                blocked-commands:
                  - commands: [sort]
                    message: "<gray>No."
                """, null, null);
        assertTrue(r.ok(), r.errors().toString());
        Reach reach = r.settings().reach();
        assertEquals(java.util.List.of("red", "blue"), reach.circles());
        assertEquals("home", reach.group("meadow_flat"));
        assertTrue(reach.isCircleOnly("hall_nether"));
    }

    @Test
    void brokenYamlIsAnErrorWithNoSettings() {
        SettingsLoader.Result r = load("circles: [red\nfoo: : :", null, null);
        assertFalse(r.ok());
        assertTrue(r.errors().getFirst().startsWith("config.yml: isn't valid YAML"), r.errors().toString());
    }

    @Test
    void unclearRulesAreErrors() {
        assertFalse(load("circles: [\"has space\"]", null, null).ok());
        assertFalse(load("circles: red", null, null).ok());
        assertFalse(load("world-groups:\n  a: [x]\n  b: [x]\n", null, null).ok());
        assertFalse(load("blocked-commands:\n  - commands: [x]\n", null, null).ok());
        assertFalse(load("nobody-heard:\n  enabled: maybe\n", null, null).ok());
        assertFalse(load(null, "words: nope", null).ok());
    }

    @Test
    void smallSlipsAreWarnings() {
        SettingsLoader.Result r = load("circls: [red]\nmessages:\n  chat-pausd: hi\n", null, null);
        assertTrue(r.ok());
        assertEquals(2, r.warnings().size(), r.warnings().toString());
    }

    @Test
    void messagesOverrideDefaults() {
        SettingsLoader.Result r = load("messages:\n  chat-closed-here: \"<gray>Try talking to the guide!\"\n", null, null);
        assertEquals("<gray>Try talking to the guide!", r.settings().messages().get("chat-closed-here"));
        assertTrue(r.settings().messages().get("filtered-chat").contains("Not sent"));
    }

    @Test
    void defaultMessagesShowTheirCommandHintsAsText() {
        Messages messages = new Messages(load(null, null, null).settings().messages());
        String reply = PlainTextComponentSerializer.plainText().serialize(messages.get("reply-nobody"));
        assertEquals("Nobody to reply to. Use /msg <name>.", reply);
    }

    @Test
    void filterCanBeTurnedOff() {
        assertTrue(load(null, "enabled: false", null).settings().filter().isEmpty());
    }

    @Test
    void maskForViewersIsOffByDefaultAndReadFromFilterYml() {
        assertFalse(load(null, null, null).settings().filtered().maskForViewers());
        SettingsLoader.Result on = load(null, "words: [heck]\nmask-for-viewers: true\n", null);
        assertTrue(on.ok(), on.errors().toString());
        assertTrue(on.settings().filtered().maskForViewers());
        assertTrue(on.warnings().isEmpty(), on.warnings().toString());
    }

    @Test
    void presenceDefaultsToEveryone() {
        assertFalse(load(null, null, null).settings().presenceByReach());
    }

    @Test
    void presenceReachIsRead() {
        SettingsLoader.Result r = load("circles: [kids, adults]\npresence: reach\n", null, null);
        assertTrue(r.ok(), r.errors().toString());
        assertTrue(r.settings().presenceByReach());
    }

    @Test
    void presenceWithATypoIsAnError() {
        SettingsLoader.Result r = load("circles: [kids]\npresence: rech\n", null, null);
        assertFalse(r.ok());
        assertTrue(r.errors().toString().contains("presence must be everyone or reach"), r.errors().toString());
    }

    @Test
    void presenceReachWithoutCirclesWarns() {
        SettingsLoader.Result r = load("presence: reach\n", null, null);
        assertTrue(r.ok(), r.errors().toString());
        assertTrue(r.warnings().toString().contains("presence: reach has no effect"), r.warnings().toString());
    }

    private static final String HOME = """
            circles: [kids]
            lobby-world: " hub "
            home-worlds:
              kids: { worlds: [kidland, kidland_nether, hub], message: "Hi" }
              no-circle: { worlds: [station, hub] }
            """;

    @Test
    void homeWorldsAreOffByDefault() {
        SettingsLoader.Result r = load(null, null, null);
        assertFalse(r.settings().homeWorlds().enabled());
        assertEquals("", r.settings().homeWorlds().lobby());
        assertTrue(r.warnings().isEmpty(), r.warnings().toString());
    }

    @Test
    void homeWorldsTheLobbyAndTheNoCircleListAreRead() {
        SettingsLoader.Result r = load(HOME, null, null);
        assertTrue(r.ok(), r.errors().toString());
        assertTrue(r.warnings().isEmpty(), r.warnings().toString());
        var home = r.settings().homeWorlds();
        assertTrue(home.enabled());
        assertEquals("hub", home.lobby());
        assertEquals(java.util.Set.of("kidland", "kidland_nether", "hub"), home.byCircle().get("kids").worlds());
        assertEquals("Hi", home.byCircle().get("kids").message());
        assertEquals(java.util.Set.of("station", "hub"), home.noCircleWorlds());
    }

    @Test
    void homeWorldsMistakesAreErrorsSoNothingHalfAppliesToKids() {
        for (String bad : java.util.List.of(
                "circles: [kids]\nhome-worlds:\n  grown: { worlds: [a] }\n",
                "circles: [kids]\nhome-worlds:\n  no-circle: {}\n",
                "circles: [kids]\nhome-worlds:\n  no-circle: { worlds: [], fallback: station }\n",
                "circles: [kids]\nhome-worlds:\n  no-circle: { fallback: \"\" }\n",
                "circles: [kids]\nhome-worlds: [a]\n",
                "home-worlds:\n  no-circle: { worlds: [station] }\n",
                "circles: [kids]\nlobby-world: [hub]\n",
                "circles: [kids]\nlobby-world: 3\n")) {
            assertFalse(load(bad, null, null).ok(), bad);
        }
    }

    @Test
    void theShippedConfigNamesNoLobby() throws java.io.IOException {
        try (java.io.InputStream in = SettingsLoader.class.getClassLoader().getResourceAsStream("config.yml")) {
            String shipped = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            assertTrue(shipped.contains("\nlobby-world: \"\"\n"), "the default names no world");
        }
    }

    @Test
    void aMissingNoCircleEntryIsNamedWithWhatHappensMeanwhile() {
        SettingsLoader.Result r = load("circles: [kids]\nlobby-world: hub\nhome-worlds:\n  kids: { worlds: [kidland, hub] }\n", null, null);
        assertTrue(r.ok(), r.errors().toString());
        assertEquals(1, r.warnings().size(), r.warnings().toString());
        String line = r.warnings().getFirst();
        assertTrue(line.contains("home-worlds.no-circle is missing"), line);
        assertTrue(line.contains("may only be in the lobby \"hub\""), line);

        SettingsLoader.Result none = load("circles: [kids]\nhome-worlds:\n  kids: { worlds: [kidland] }\n", null, null);
        String all = none.warnings().toString();
        assertTrue(all.contains("home-worlds.no-circle is missing"), all);
        assertTrue(all.contains("players in no circle are disconnected"), all);
    }

    @Test
    void homeWorldsWithNoLobbyWarnThatPlayersWillBeDisconnected() {
        SettingsLoader.Result r = load("circles: [kids]\nhome-worlds:\n  kids: { worlds: [kidland] }\n  no-circle: { worlds: [station] }\n", null, null);
        assertTrue(r.ok(), r.errors().toString());
        assertEquals(1, r.warnings().size(), r.warnings().toString());
        assertTrue(r.warnings().getFirst().contains("lobby-world isn't set"), r.warnings().toString());
        assertTrue(r.warnings().getFirst().contains("is disconnected"), r.warnings().toString());
    }

    @Test
    void aLobbyThatCanNeverBeUsedIsAWarningForEachGroupItIsClosedTo() {
        SettingsLoader.Result off = load("lobby-world: hub\n", null, null);
        assertTrue(off.ok(), off.errors().toString());
        assertTrue(off.warnings().toString().contains("lobby-world has no effect without home-worlds"),
                off.warnings().toString());
        SettingsLoader.Result closed = load("""
                circles: [kids, adults]
                lobby-world: hub
                home-worlds:
                  kids: { worlds: [kidland] }
                  adults: { worlds: [grownups, hub] }
                  no-circle: { worlds: [station] }
                """, null, null);
        assertTrue(closed.ok(), closed.errors().toString());
        String all = closed.warnings().toString();
        assertEquals(2, closed.warnings().size(), all);
        assertTrue(all.contains("isn't in home-worlds.kids.worlds"), all);
        assertTrue(all.contains("isn't in home-worlds.no-circle.worlds"), all);
        assertFalse(all.contains("home-worlds.adults"), all);
    }

    /** An install from before D368, with a fallback in each entry. {@code %s} is the lobby line, or nothing. */
    private static final String OLD = """
            circles: [kids]
            %s
            home-worlds:
              kids: { worlds: [kidland, hub], fallback: kidland, message: "Back in your own world" }
              no-circle: { worlds: [station, hub], fallback: station }
            """;

    private static com.extantape.posse.rules.HomeWorlds.Move moveFrom(SettingsLoader.Result r, String at,
                                                                     String... permissions) {
        java.util.Set<String> held = java.util.Set.of(permissions);
        var who = com.extantape.posse.rules.Subject.of(java.util.UUID.randomUUID(), "Kit", at, held::contains);
        return r.settings().homeWorlds().decide(r.settings().reach(), who, at, w -> true);
    }

    @Test
    void anOldFallbackLoadsWithAClearWarningAndIsNeverADestination() {
        SettingsLoader.Result r = load(OLD.formatted(""), null, null);
        assertTrue(r.ok(), r.errors().toString());
        String all = r.warnings().toString();
        assertTrue(all.contains("home-worlds.kids.fallback is no longer used and never chooses where a player goes"), all);
        assertTrue(all.contains("home-worlds.no-circle.fallback is no longer used"), all);
        assertTrue(all.contains("lobby-world isn't set"), all);
        String kid = "posse.circle.kids";
        assertTrue(moveFrom(r, "grownups", kid).disconnect(), "the fallback is loaded, and still isn't used");
        assertTrue(moveFrom(r, "grownups").disconnect());

        SettingsLoader.Result named = load(OLD.formatted("lobby-world: hub"), null, null);
        assertEquals("hub", moveFrom(named, "grownups", kid).world());
        assertEquals("hub", moveFrom(named, "grownups").world());
        org.junit.jupiter.api.Assertions.assertNull(moveFrom(named, "kidland", kid), "the lists mean what they did");
    }

    @Test
    void anOldEntrysLineIsNotShownWhileItsFallbackIsThere() {
        SettingsLoader.Result r = load(OLD.formatted("lobby-world: hub"), null, null);
        org.junit.jupiter.api.Assertions.assertNull(r.settings().homeWorlds().byCircle().get("kids").message());
        assertTrue(r.warnings().toString().contains("message line was written for the old move"), r.warnings().toString());
    }

    @Test
    void anOldFallbackOutsideTheListAddsNoPermission() {
        SettingsLoader.Result r = load("""
                circles: [kids]
                lobby-world: hub
                home-worlds:
                  kids: { worlds: [kidland, hub], fallback: grownups }
                  no-circle: { worlds: [hub], fallback: station }
                """, null, null);
        assertTrue(r.ok(), r.errors().toString());
        String kid = "posse.circle.kids";
        assertEquals("hub", moveFrom(r, "grownups", kid).world());
        assertEquals("hub", moveFrom(r, "station").world());
    }

    @Test
    void anOldNoCircleEntryWithOnlyAFallbackStillAllowsThatWorldAndSendsNobodyThere() {
        SettingsLoader.Result r = load("""
                circles: [kids]
                lobby-world: hub
                home-worlds:
                  no-circle: { fallback: station }
                """, null, null);
        assertTrue(r.ok(), r.errors().toString());
        assertEquals(java.util.Set.of("station"), r.settings().homeWorlds().noCircleWorlds());
        assertTrue(r.warnings().toString().contains("Write worlds: [station]"), r.warnings().toString());
        org.junit.jupiter.api.Assertions.assertNull(moveFrom(r, "station"));
        var move = moveFrom(r, "grownups");
        assertTrue(move.disconnect(), "the lobby isn't on their list, and station is never somewhere they're sent");
    }

    @Test
    void bookAuthorsAreHiddenByDefault() {
        SettingsLoader.Result r = load(null, null, null);
        assertTrue(r.settings().bookAuthors().hide());
        assertEquals("Unknown", r.settings().bookAuthors().shownAs());
        assertTrue(r.warnings().isEmpty(), r.warnings().toString());
    }

    @Test
    void bookAuthorsCanBeTurnedOffAndRenamed() {
        SettingsLoader.Result r = load("book-authors:\n  hide: false\n  shown-as: Somebody\n", null, null);
        assertTrue(r.ok(), r.errors().toString());
        assertFalse(r.settings().bookAuthors().hide());
        assertEquals("Somebody", r.settings().bookAuthors().shownAs());
    }

    @Test
    void aBlankShownAsFallsBackToUnknownAndATypoIsAnError() {
        assertEquals("Unknown", load("book-authors:\n  shown-as: \"\"\n", null, null).settings().bookAuthors().shownAs());
        SettingsLoader.Result bad = load("book-authors:\n  hide: maybe\n", null, null);
        assertFalse(bad.ok());
        assertTrue(bad.errors().toString().contains("book-authors.hide must be true or false"), bad.errors().toString());
    }
}

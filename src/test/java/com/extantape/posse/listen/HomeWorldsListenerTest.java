package com.extantape.posse.listen;

import com.extantape.posse.rules.HomeWorlds;
import com.extantape.posse.rules.Pending;
import com.extantape.posse.rules.Reach;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What home worlds does to a player, above all when there is nowhere to send them. */
class HomeWorldsListenerTest {
    private final World main = Fakes.world("main");
    private final World kidland = Fakes.world("kidland");
    private final World nether = Fakes.world("kidland_nether");
    private final World grownups = Fakes.world("grownups");
    private final World station = Fakes.world("station");

    private final class Server extends Fakes.Scheduler implements HomeWorldsListener.Host {
        final Map<String, World> worlds = new HashMap<>();
        final List<String> told = new ArrayList<>();
        final List<String> announced = new ArrayList<>();
        boolean paused;
        String lobby = "";
        /** The worlds kids may be in. */
        Set<String> kidWorlds = Set.of("kidland", "kidland_nether");

        Server() {
            for (World w : List.of(main, kidland, nether, grownups, station)) worlds.put(w.getName(), w);
        }

        Fakes.Someone join(String name, World at, String... permissions) {
            return add(new Fakes.Someone(name, at, permissions));
        }

        @Override public HomeWorlds home() {
            if (paused) return null;
            Map<String, HomeWorlds.Entry> by = new LinkedHashMap<>();
            by.put("kids", new HomeWorlds.Entry(kidWorlds, "kidland", null));
            return new HomeWorlds(by, null, lobby);
        }

        @Override public Reach reach() {
            return paused ? null : new Reach(List.of("kids"), Set.of(), Map.of(), List.of());
        }

        @Override public World world(String name) {
            return worlds.get(name);
        }

        @Override public void tell(Player player, String key, Map<String, String> vars) {
            told.add(key);
        }

        @Override public void announce(Player player) {
            announced.add(player.getName());
        }
    }

    private final Server server = new Server();
    private final Eviction eviction = new Eviction(server);
    private final HomeWorldsListener listener = new HomeWorldsListener(server, eviction);
    private static final String KID = "posse.circle.kids";
    private static final String NOWHERE = "A player was disconnected because there was nowhere they may be sent. "
            + "Home world \"kidland\" can't be used, and no loaded lobby is open to their group.";

    @AfterEach
    void forget() {
        Pending.clear();
    }

    private void join(Fakes.Someone s) {
        listener.onJoin(new PlayerJoinEvent(s.player, Component.text("joined")));
    }

    /** Both MONITOR quit handlers. */
    private void quit(Fakes.Someone s) {
        s.online = false;
        PlayerQuitEvent event = new PlayerQuitEvent(s.player, Component.text("left"), PlayerQuitEvent.QuitReason.DISCONNECTED);
        listener.onQuit(event);
        eviction.onQuit(event);
    }

    private PlayerRespawnEvent respawn(Fakes.Someone s, World at) {
        PlayerRespawnEvent event = new PlayerRespawnEvent(s.player, new Location(at, 1, 70, 1), false, false, false,
                PlayerRespawnEvent.RespawnReason.DEATH);
        listener.onRespawn(event);
        return event;
    }

    /** Pending, nothing told, nothing announced, never moved anywhere, and the warning names the world only. */
    private void assertOnTheWayOut(Fakes.Someone s) {
        assertTrue(Pending.has(s.id), "pending before the kick, so no join or leave line goes out");
        assertTrue(s.teleports.isEmpty(), "never moved to a stand-in world");
        assertTrue(s.heard.isEmpty());
        assertTrue(server.told.isEmpty());
        assertTrue(server.announced.isEmpty());
        assertEquals(List.of(NOWHERE), server.warnings);
    }

    private void assertKickedThenCleared(Fakes.Someone s) {
        server.run();
        assertEquals(List.of(HomeWorldsListener.SORRY), s.kicks);
        assertTrue(Pending.has(s.id), "still pending until they have gone");
        quit(s);
        assertFalse(Pending.has(s.id));
        assertTrue(server.announced.isEmpty());
    }

    @Test
    void joinWithNoFallbackIsPendingAtOnceAndKickedOnTheNextTick() {
        server.worlds.remove("kidland");
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        join(kit);
        assertOnTheWayOut(kit);
        assertTrue(kit.kicks.isEmpty(), "not from inside the join event");
        assertKickedThenCleared(kit);
    }

    @Test
    void joinInTheMainWorldWithNoFallbackIsNotLeftThere() {
        server.worlds.remove("kidland");
        Fakes.Someone kit = server.join("Kit", main, KID);
        join(kit);
        assertOnTheWayOut(kit);
        assertKickedThenCleared(kit);
    }

    @Test
    void aFirstJoinWithNoFallbackIsDisconnectedAfterTheWait() {
        server.worlds.remove("kidland");
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        kit.playedBefore = false;
        join(kit);
        assertTrue(Pending.has(kit.id));
        server.run();
        assertEquals(List.of(HomeWorldsListener.SORRY), kit.kicks);
        assertTrue(server.announced.isEmpty());
        assertTrue(kit.teleports.isEmpty());
    }

    @Test
    void aWorldChangeWithNoFallbackIsPendingThenKickedWithNothingTold() {
        server.worlds.remove("kidland");
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        listener.onWorldChange(new PlayerChangedWorldEvent(kit.player, kidland));
        server.run();
        assertOnTheWayOut(kit);
        assertKickedThenCleared(kit);
    }

    @Test
    void aRespawnWithNoFallbackKeepsItsPlaceAndKicksOnTheNextTick() {
        server.worlds.remove("kidland");
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        PlayerRespawnEvent event = respawn(kit, grownups);
        assertEquals("grownups", event.getRespawnLocation().getWorld().getName(),
                "they died somewhere they may not be either, so there is no allowed place to name");
        assertOnTheWayOut(kit);
        assertTrue(kit.kicks.isEmpty());
        assertKickedThenCleared(kit);
    }

    @Test
    void aRespawnWithNowhereToGoIsPointedBackAtAnAllowedDeathWorld() {
        server.worlds.remove("kidland");
        Fakes.Someone kit = server.join("Kit", nether, KID);
        PlayerRespawnEvent event = respawn(kit, grownups);
        assertEquals("kidland_nether", event.getRespawnLocation().getWorld().getName());
        assertTrue(Pending.has(kit.id), "held for the tick all the same");
        server.run();
        assertEquals(List.of(HomeWorldsListener.SORRY), kit.kicks);
    }

    @Test
    void aRespawnKickSkipsSomeoneWhoHasAlreadyLeft() {
        server.worlds.remove("kidland");
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        respawn(kit, grownups);
        quit(kit);
        server.run();
        assertTrue(kit.kicks.isEmpty());
        assertFalse(Pending.has(kit.id));
    }

    @Test
    void aMoveThatFinishesLateNeverAnnouncesSomeoneOnTheirWayOut() {
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        kit.teleport = new CompletableFuture<>();
        kit.kickCancelled = true;
        join(kit);
        server.worlds.remove("kidland");
        respawn(kit, grownups);
        server.run();
        kit.teleport.complete(true);
        server.run();
        assertTrue(Pending.has(kit.id));
        assertTrue(server.announced.isEmpty());
        assertTrue(server.told.isEmpty());
        assertTrue(kit.kicks.contains(HomeWorldsListener.SORRY));
    }

    @Test
    void whenTheFallbackExistsTheyAreMovedToldAndAnnounced() {
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        join(kit);
        assertTrue(Pending.has(kit.id));
        server.run();
        assertEquals("kidland", kit.teleports.getFirst().getWorld().getName());
        assertEquals(List.of("home-moved"), server.told);
        assertEquals(List.of("Kit"), server.announced);
        assertFalse(Pending.has(kit.id));
        assertTrue(kit.kicks.isEmpty());
        assertTrue(server.warnings.isEmpty());
    }

    @Test
    void whenTheFallbackExistsARespawnIsSentThere() {
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        PlayerRespawnEvent event = respawn(kit, grownups);
        assertEquals("kidland", event.getRespawnLocation().getWorld().getName());
        server.run();
        assertTrue(kit.kicks.isEmpty());
    }

    @Test
    void aJoinMoveThatDoesNotGoThroughDisconnects() {
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        kit.teleport = CompletableFuture.completedFuture(false);
        join(kit);
        server.run();
        assertEquals(List.of(HomeWorldsListener.SORRY), kit.kicks);
        assertTrue(Pending.has(kit.id));
        assertTrue(server.announced.isEmpty());
    }

    @Test
    void aJoinMoveThatEndsInAnErrorDisconnects() {
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        kit.teleport = CompletableFuture.failedFuture(new IllegalStateException("made up"));
        join(kit);
        server.run();
        assertEquals(List.of(HomeWorldsListener.SORRY), kit.kicks);
        assertTrue(server.announced.isEmpty());
    }

    @Test
    void aWorldChangeMoveThatEndsInAnErrorDisconnects() {
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        kit.teleport = CompletableFuture.failedFuture(new IllegalStateException("made up"));
        listener.onWorldChange(new PlayerChangedWorldEvent(kit.player, kidland));
        server.run();
        assertEquals(List.of(HomeWorldsListener.SORRY), kit.kicks);
    }

    @Test
    void someoneTheRulesDoNotCoverIsLeftAloneEvenWithNoFallback() {
        server.worlds.remove("kidland");
        Fakes.Someone ada = server.join("Ada", grownups);
        join(ada);
        respawn(ada, grownups);
        listener.onWorldChange(new PlayerChangedWorldEvent(ada.player, main));
        server.run();
        assertTrue(ada.kicks.isEmpty());
        assertFalse(Pending.has(ada.id));
    }

    /** Names a lobby kids may be in. */
    private void openLobby() {
        server.lobby = "station";
        server.kidWorlds = Set.of("kidland", "kidland_nether", "station");
    }

    @Test
    void aJoinWithNoHomeWorldGoesToAnAllowedLobby() {
        openLobby();
        server.worlds.remove("kidland");
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        join(kit);
        server.run();
        assertEquals("station", kit.teleports.getFirst().getWorld().getName());
        assertEquals(List.of("home-lobby"), server.told);
        assertEquals(List.of("Kit"), server.announced);
        assertTrue(kit.kicks.isEmpty());
        assertTrue(server.warnings.isEmpty());
    }

    @Test
    void aRespawnAndAWorldChangeUseTheLobbyToo() {
        openLobby();
        server.worlds.remove("kidland");
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        assertEquals("station", respawn(kit, grownups).getRespawnLocation().getWorld().getName());
        listener.onWorldChange(new PlayerChangedWorldEvent(kit.player, kidland));
        server.run();
        assertEquals("station", kit.teleports.getFirst().getWorld().getName());
        assertTrue(kit.kicks.isEmpty());
    }

    @Test
    void aLobbyTheirGroupMayNotBeInDisconnects() {
        server.lobby = "station";
        server.worlds.remove("kidland");
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        join(kit);
        assertOnTheWayOut(kit);
        assertKickedThenCleared(kit);
    }

    @Test
    void aLobbyThatIsNotLoadedDisconnects() {
        openLobby();
        server.worlds.remove("kidland");
        server.worlds.remove("station");
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        join(kit);
        assertOnTheWayOut(kit);
        assertKickedThenCleared(kit);
    }

    @Test
    void aMoveToTheLobbyThatDoesNotGoThroughDisconnects() {
        openLobby();
        server.worlds.remove("kidland");
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        kit.teleport = CompletableFuture.completedFuture(false);
        join(kit);
        server.run();
        assertEquals(List.of(HomeWorldsListener.SORRY), kit.kicks);
        assertTrue(server.told.isEmpty());
        assertTrue(server.announced.isEmpty());
    }

    @Test
    void aCancelledKickKeepsThemHeldAndIsTriedAgainUntilTheyHaveGone() {
        server.worlds.remove("kidland");
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        kit.kickCancelled = true;
        join(kit);
        server.run();
        server.retry();
        server.retry();
        assertEquals(3, kit.kicks.size());
        assertTrue(eviction.holds(kit.id));
        assertTrue(Pending.has(kit.id));
        assertTrue(server.announced.isEmpty());
        assertEquals(2, server.warnings.size(), "why, then once that the kick didn't go through");
        kit.kickCancelled = false;
        server.retry();
        assertEquals(4, kit.kicks.size());
        quit(kit);
        server.retry();
        assertEquals(4, kit.kicks.size());
        assertTrue(server.retries.isEmpty());
        assertFalse(Pending.has(kit.id));
    }

    @Test
    void aHeldPlayerIsNotCheckedOrReleasedAgain() {
        server.worlds.remove("kidland");
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        kit.kickCancelled = true;
        join(kit);
        server.run();
        server.worlds.put("kidland", kidland);
        listener.onWorldChange(new PlayerChangedWorldEvent(kit.player, kidland));
        join(kit);
        server.run();
        assertTrue(kit.teleports.isEmpty());
        assertTrue(Pending.has(kit.id));
        assertTrue(server.announced.isEmpty());
    }

    @Test
    void whilePausedThisListenerDoesNothingBecauseTheLoginGateKeepsPlayersOut() {
        server.paused = true;
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        join(kit);
        server.run();
        assertTrue(kit.teleports.isEmpty());
        assertTrue(kit.kicks.isEmpty());
    }
}

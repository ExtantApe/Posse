package com.extantape.posse.listen;

import com.extantape.posse.rules.HomeWorlds;
import com.extantape.posse.rules.Pending;
import com.extantape.posse.rules.Reach;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityPortalEvent;
import org.bukkit.event.entity.EntityTeleportEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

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
        /** Home worlds isn't set in the config. */
        boolean off;
        /** The rules can't be read when asked. */
        boolean broken;
        /** How often the player list was asked to catch up. */
        int refreshes;
        /** Who was already pending each time it was. */
        final List<String> hiddenAtRefresh = new ArrayList<>();
        String lobby = "station";
        /** The worlds kids may be in. */
        Set<String> kidWorlds = Set.of("kidland", "kidland_nether", "station");
        /** The lobby unloads straight after it's next looked up. */
        boolean lobbyGoesAfterOneLook;

        Server() {
            for (World w : List.of(main, kidland, nether, grownups, station)) worlds.put(w.getName(), w);
        }

        Fakes.Someone join(String name, World at, String... permissions) {
            return add(new Fakes.Someone(name, at, permissions));
        }

        @Override public HomeWorlds home() {
            if (broken) throw new IllegalStateException("made up");
            if (paused) return null;
            if (off) return HomeWorlds.OFF;
            Map<String, HomeWorlds.Entry> by = new LinkedHashMap<>();
            by.put("kids", new HomeWorlds.Entry(kidWorlds, null));
            by.put("adults", HomeWorlds.Entry.noLimits());
            return new HomeWorlds(by, null, lobby);
        }

        /** Adults are unlimited, so the rules never move them. */
        @Override public Reach reach() {
            return paused ? null : new Reach(List.of("kids", "adults"), Set.of(), Map.of(), List.of());
        }

        /** Messages can't be sent. */
        boolean tellBroken;
        /** The join line can't be sent. */
        boolean announceBroken;

        @Override public World world(String name) {
            World found = worlds.get(name);
            if (lobbyGoesAfterOneLook && name.equals(lobby)) worlds.remove(lobby);
            return found;
        }

        @Override public void tell(Player player, String key, Map<String, String> vars) {
            if (tellBroken) throw new IllegalStateException("made up");
            told.add(key);
        }

        @Override public void announce(Player player) {
            if (announceBroken) throw new IllegalStateException("made up");
            announced.add(player.getName());
        }

        @Override public Collection<? extends Player> online() {
            return super.online.values().stream().filter(s -> s.online).map(s -> s.player).toList();
        }

        @Override public void refresh() {
            refreshes++;
            for (Fakes.Someone s : super.online.values()) if (Pending.has(s.id)) hiddenAtRefresh.add(s.name);
        }
    }

    private final Server server = new Server();
    private final Eviction eviction = new Eviction(server);
    private final HomeWorldsListener listener = new HomeWorldsListener(server, eviction);
    private static final String KID = "posse.circle.kids";
    private static final String ADULT = "posse.circle.adults";
    private static final String DISCONNECTED = "A player outside their home worlds was disconnected because ";
    /** The warning when the named, allowed lobby isn't loaded. */
    private static final String NOWHERE = DISCONNECTED + "the lobby \"station\" isn't loaded.";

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

    /** Pending, nothing told, nothing announced, never moved anywhere, and the warning names the lobby only. */
    private void assertOnTheWayOut(Fakes.Someone s) {
        assertOnTheWayOut(s, NOWHERE);
    }

    private void assertOnTheWayOut(Fakes.Someone s, String warning) {
        assertTrue(Pending.has(s.id), "pending before the kick, so no join or leave line goes out");
        assertTrue(s.teleports.isEmpty(), "never moved to a stand-in world");
        assertTrue(s.heard.isEmpty());
        assertTrue(server.told.isEmpty());
        assertTrue(server.announced.isEmpty());
        assertEquals(List.of(warning), server.warnings);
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
    void joinWithNoLobbyIsPendingAtOnceAndKickedOnTheNextTick() {
        server.worlds.remove("station");
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        join(kit);
        assertOnTheWayOut(kit);
        assertTrue(kit.kicks.isEmpty(), "not from inside the join event");
        assertKickedThenCleared(kit);
    }

    @Test
    void joinInTheMainWorldWithNoLobbyIsNotLeftThere() {
        server.worlds.remove("station");
        Fakes.Someone kit = server.join("Kit", main, KID);
        join(kit);
        assertOnTheWayOut(kit);
        assertKickedThenCleared(kit);
    }

    @Test
    void aFirstJoinWithNoLobbyIsDisconnectedAfterTheWait() {
        server.worlds.remove("station");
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
    void aWorldChangeWithNoLobbyIsPendingThenKickedWithNothingTold() {
        server.worlds.remove("station");
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        listener.onWorldChange(new PlayerChangedWorldEvent(kit.player, kidland));
        server.run();
        assertOnTheWayOut(kit);
        assertKickedThenCleared(kit);
    }

    @Test
    void aRespawnWithNoLobbyKeepsItsPlaceAndKicksOnTheNextTick() {
        server.worlds.remove("station");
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
        server.worlds.remove("station");
        Fakes.Someone kit = server.join("Kit", nether, KID);
        PlayerRespawnEvent event = respawn(kit, grownups);
        assertEquals("kidland_nether", event.getRespawnLocation().getWorld().getName());
        assertTrue(Pending.has(kit.id), "held for the tick all the same");
        server.run();
        assertEquals(List.of(HomeWorldsListener.SORRY), kit.kicks);
    }

    @Test
    void aRespawnKickSkipsSomeoneWhoHasAlreadyLeft() {
        server.worlds.remove("station");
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
        server.worlds.remove("station");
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
    void whenTheLobbyIsOpenTheyAreMovedThereToldAndAnnounced() {
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        join(kit);
        assertTrue(Pending.has(kit.id));
        server.run();
        assertEquals("station", kit.teleports.getFirst().getWorld().getName(),
                "the lobby, although their own worlds are loaded");
        assertEquals(List.of("home-lobby"), server.told);
        assertEquals(List.of("Kit"), server.announced);
        assertFalse(Pending.has(kit.id));
        assertTrue(kit.kicks.isEmpty());
        assertTrue(server.warnings.isEmpty());
    }

    @Test
    void aRespawnAndAWorldChangeGoToTheLobbyToo() {
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        assertEquals("station", respawn(kit, grownups).getRespawnLocation().getWorld().getName());
        listener.onWorldChange(new PlayerChangedWorldEvent(kit.player, kidland));
        server.run();
        assertEquals("station", kit.teleports.getFirst().getWorld().getName());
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
    void someoneTheRulesDoNotCoverIsLeftAloneEvenWithNoLobby() {
        server.worlds.remove("station");
        Fakes.Someone ada = server.join("Ada", grownups, ADULT);
        join(ada);
        respawn(ada, grownups);
        listener.onWorldChange(new PlayerChangedWorldEvent(ada.player, main));
        server.run();
        assertTrue(ada.kicks.isEmpty());
        assertFalse(Pending.has(ada.id));
    }

    /** Their own worlds are loaded and allowed throughout, and are never somewhere they're sent. */
    private void assertDisconnectedOnJoinBecause(String why) {
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        join(kit);
        assertOnTheWayOut(kit, DISCONNECTED + why + ".");
        assertKickedThenCleared(kit);
    }

    @Test
    void withNoLobbySetTheyAreDisconnected() {
        server.lobby = "";
        assertDisconnectedOnJoinBecause("no lobby-world is set");
    }

    @Test
    void aLobbyTheirGroupMayNotBeInDisconnects() {
        server.kidWorlds = Set.of("kidland", "kidland_nether");
        assertDisconnectedOnJoinBecause("the lobby \"station\" isn't open to their group");
    }

    @Test
    void aLobbyThatIsNotLoadedDisconnects() {
        server.worlds.remove("station");
        assertDisconnectedOnJoinBecause("the lobby \"station\" isn't loaded");
    }

    @Test
    void aLobbyThatGoesAfterTheDecisionDisconnects() {
        server.lobbyGoesAfterOneLook = true;
        assertDisconnectedOnJoinBecause("the lobby \"station\" isn't loaded");
    }

    @Test
    void aMoveToTheLobbyThatDoesNotGoThroughTellsThemNothing() {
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
        server.worlds.remove("station");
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
        server.worlds.remove("station");
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        kit.kickCancelled = true;
        join(kit);
        server.run();
        server.worlds.put("station", station);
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

    private void changeWorld(Fakes.Someone s, World from) {
        listener.onWorldChange(new PlayerChangedWorldEvent(s.player, from));
    }

    @Test
    void aWorldChangeIntoAForbiddenWorldIsPendingBeforeTheEventIsOver() {
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        changeWorld(kit, kidland);
        assertTrue(Pending.has(kit.id), "unlisted and unreachable from the moment they arrive, not a tick later");
        assertTrue(kit.teleports.isEmpty(), "the move itself waits for the teleport that brought them to finish");
    }

    @Test
    void aWorldChangeMoveIsPendingUntilItIsDone() {
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        kit.teleport = new CompletableFuture<>();
        changeWorld(kit, kidland);
        server.run();
        assertEquals(1, kit.teleports.size());
        assertTrue(Pending.has(kit.id), "still pending while the move is under way");
        kit.teleport.complete(true);
        server.run();
        assertFalse(Pending.has(kit.id));
        assertEquals(List.of("home-lobby"), server.told);
        assertEquals(List.of("Kit"), server.announced);
        assertTrue(kit.kicks.isEmpty());
    }

    @Test
    void aMoveThatReportsSuccessButLandsSomewhereForbiddenDisconnects() {
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        kit.teleportLandsIn = main;
        join(kit);
        server.run();
        assertEquals(List.of(HomeWorldsListener.SORRY), kit.kicks);
        assertTrue(Pending.has(kit.id));
        assertTrue(server.announced.isEmpty());
    }

    @Test
    void movingBetweenAllowedWorldsDuringAFirstJoinWaitDoesNotEndTheWaitEarly() {
        Fakes.Someone kit = server.join("Kit", kidland, KID);
        kit.playedBefore = false;
        join(kit);
        assertTrue(Pending.has(kit.id));
        kit.at = nether;
        changeWorld(kit, kidland);
        Runnable delayedCheck = server.queued.pollFirst();
        server.run();
        assertTrue(Pending.has(kit.id), "only the delayed check ends it");
        assertTrue(server.announced.isEmpty());
        delayedCheck.run();
        assertFalse(Pending.has(kit.id));
        assertEquals(List.of("Kit"), server.announced);
    }

    @Test
    void aMoveDuringAFirstJoinWaitLeavesThemPendingForTheDelayedCheck() {
        Fakes.Someone kit = server.join("Kit", kidland, KID);
        kit.playedBefore = false;
        join(kit);
        Runnable delayedCheck = server.queued.pollFirst();
        kit.at = grownups;
        changeWorld(kit, kidland);
        server.run();
        assertEquals("station", kit.teleports.getFirst().getWorld().getName());
        assertTrue(Pending.has(kit.id));
        delayedCheck.run();
        assertFalse(Pending.has(kit.id));
    }

    @Test
    void permissionsThatCannotBeReadOnAWorldChangeDisconnect() {
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        kit.permissionsBroken = true;
        changeWorld(kit, kidland);
        server.run();
        assertEquals(List.of(HomeWorldsListener.SORRY), kit.kicks);
        assertTrue(kit.teleports.isEmpty());
        assertTrue(Pending.has(kit.id));
    }

    private PlayerTeleportEvent teleportEvent(Fakes.Someone s, World to) {
        return new PlayerTeleportEvent(s.player, new Location(s.at, 0, 64, 0), new Location(to, 5, 64, 5),
                PlayerTeleportEvent.TeleportCause.PLUGIN);
    }

    private boolean teleportRefused(Fakes.Someone s, World to) {
        PlayerTeleportEvent event = teleportEvent(s, to);
        listener.onTeleport(event);
        return event.isCancelled();
    }

    private boolean portalRefused(Fakes.Someone s, World to) {
        PlayerPortalEvent event = new PlayerPortalEvent(s.player, new Location(s.at, 0, 64, 0), new Location(to, 5, 64, 5));
        listener.onPortal(event);
        return event.isCancelled();
    }

    private boolean vehicleTeleportRefused(Entity vehicle, World to) {
        EntityTeleportEvent event = new EntityTeleportEvent(vehicle, new Location(kidland, 0, 64, 0), new Location(to, 5, 64, 5));
        listener.onEntityTeleport(event);
        return event.isCancelled();
    }

    private boolean vehiclePortalRefused(Entity vehicle, World to) {
        EntityPortalEvent event = new EntityPortalEvent(vehicle, new Location(kidland, 0, 64, 0), new Location(to, 5, 64, 5));
        listener.onEntityPortal(event);
        return event.isCancelled();
    }

    @Test
    void aTeleportIntoAForbiddenWorldIsRefused() {
        Fakes.Someone kit = server.join("Kit", kidland, KID);
        assertTrue(teleportRefused(kit, grownups));
        assertTrue(teleportRefused(kit, main));
        assertFalse(Pending.has(kit.id), "they never left, so nothing about them changes");
        assertTrue(kit.kicks.isEmpty());
    }

    @Test
    void aPortalIntoAForbiddenWorldIsRefused() {
        assertTrue(portalRefused(server.join("Kit", kidland, KID), grownups));
    }

    @Test
    void allowedWorldsAndPossesOwnLobbyMoveAreNotRefused() {
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        assertFalse(teleportRefused(kit, station), "Posse's own move is to the lobby");
        assertFalse(teleportRefused(kit, kidland));
        assertFalse(portalRefused(kit, nether));
    }

    @Test
    void someoneTheRulesDoNotCoverMayTeleportAnywhere() {
        Fakes.Someone ada = server.join("Ada", kidland, ADULT);
        assertFalse(teleportRefused(ada, grownups));
        assertFalse(portalRefused(ada, main));
    }

    @Test
    void withHomeWorldsOffNoTeleportIsRefused() {
        server.off = true;
        assertFalse(teleportRefused(server.join("Kit", kidland, KID), grownups));
    }

    @Test
    void aTeleportThatCannotBeDecidedIsRefused() {
        Fakes.Someone kit = server.join("Kit", kidland, KID);
        kit.permissionsBroken = true;
        assertTrue(teleportRefused(kit, kidland), "permissions can't be read");
        kit.permissionsBroken = false;
        server.broken = true;
        assertTrue(teleportRefused(kit, kidland), "the rules can't be read");
        assertTrue(portalRefused(kit, kidland));
        assertEquals(1, server.warnings.size(), "said once, since a portal asks over and over");
        assertFalse(server.warnings.getFirst().contains("Kit"));
    }

    @Test
    void aTeleportWithNoWorldToCheckIsRefused() {
        Fakes.Someone kit = server.join("Kit", kidland, KID);
        PlayerTeleportEvent event = new PlayerTeleportEvent(kit.player, new Location(kidland, 0, 64, 0),
                new Location(null, 5, 64, 5), PlayerTeleportEvent.TeleportCause.PLUGIN);
        listener.onTeleport(event);
        assertTrue(event.isCancelled());
    }

    @Test
    void whilePausedOnlyBypassMayTeleport() {
        server.paused = true;
        assertTrue(teleportRefused(server.join("Kit", kidland, KID), kidland));
        assertFalse(teleportRefused(server.join("Ada", kidland, "posse.bypass"), grownups));
    }

    @Test
    void aVehicleCarryingSomeoneIntoAForbiddenWorldIsRefused() {
        Fakes.Someone kit = server.join("Kit", kidland, KID);
        assertTrue(vehicleTeleportRefused(Fakes.vehicle(kit.player), grownups));
        assertTrue(vehiclePortalRefused(Fakes.vehicle(kit.player), grownups));
        assertTrue(vehiclePortalRefused(Fakes.vehicle(Fakes.vehicle(kit.player)), grownups), "a rider of a rider");
    }

    @Test
    void anAdultCarryingAKidIsRefusedTooWhicheverTeleportItIs() {
        Fakes.Someone ada = server.join("Ada", kidland, ADULT);
        ada.passengers.add(server.join("Kit", kidland, KID).player);
        assertTrue(teleportRefused(ada, grownups));
        assertTrue(portalRefused(ada, grownups));
    }

    @Test
    void emptyVehiclesAndAllowedRidesAreLeftAlone() {
        Fakes.Someone kit = server.join("Kit", kidland, KID);
        assertFalse(vehicleTeleportRefused(Fakes.vehicle(), grownups));
        assertFalse(vehiclePortalRefused(Fakes.vehicle(kit.player), nether));
        server.broken = true;
        assertFalse(vehiclePortalRefused(Fakes.vehicle(), grownups), "nobody aboard, nothing to decide");
    }

    @Test
    void theTeleportChecksRunLastSoNothingEarlierCanSlipPast() {
        for (String name : List.of("onTeleport", "onPortal", "onEntityTeleport", "onEntityPortal")) {
            Method method = Stream.of(HomeWorldsListener.class.getDeclaredMethods())
                    .filter(m -> m.getName().equals(name)).findFirst().orElseThrow();
            EventHandler handler = method.getAnnotation(EventHandler.class);
            assertEquals(EventPriority.HIGHEST, handler.priority(), name);
            assertTrue(Cancellable.class.isAssignableFrom(method.getParameterTypes()[0]), name);
        }
    }

    @Test
    void aRecheckMovesSomeoneTheRulesNoLongerAllowAndHidesThemFirst() {
        Fakes.Someone kit = server.join("Kit", nether, KID);
        kit.teleport = new CompletableFuture<>();
        server.kidWorlds = Set.of("kidland", "station");
        listener.recheck();
        assertTrue(Pending.has(kit.id));
        assertEquals(List.of("Kit"), server.hiddenAtRefresh, "the player list catches up while they are pending");
        assertEquals("station", kit.teleports.getFirst().getWorld().getName());
        kit.teleport.complete(true);
        server.run();
        assertFalse(Pending.has(kit.id));
        assertEquals(List.of("home-lobby"), server.told);
        assertTrue(kit.kicks.isEmpty());
    }

    @Test
    void aRecheckDisconnectsSomeoneWithNowhereToGo() {
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        server.lobby = "";
        listener.recheck();
        assertOnTheWayOut(kit, DISCONNECTED + "no lobby-world is set.");
        assertKickedThenCleared(kit);
    }

    @Test
    void aRecheckLeavesAllowedAndUncoveredPlayersAloneAndLooksAtEveryone() {
        Fakes.Someone kit = server.join("Kit", kidland, KID);
        Fakes.Someone ada = server.join("Ada", grownups, ADULT);
        Fakes.Someone jo = server.join("Jo", grownups, KID);
        Fakes.Someone lee = server.join("Lee", main, KID);
        listener.recheck();
        server.run();
        assertTrue(kit.teleports.isEmpty() && ada.teleports.isEmpty());
        assertFalse(Pending.has(kit.id));
        assertFalse(Pending.has(ada.id));
        assertEquals(1, jo.teleports.size());
        assertEquals(1, lee.teleports.size());
    }

    @Test
    void oneUnreadablePlayerDoesNotStopTheRecheck() {
        Fakes.Someone jo = server.join("Jo", grownups, KID);
        jo.permissionsBroken = true;
        Fakes.Someone lee = server.join("Lee", main, KID);
        listener.recheck();
        server.run();
        assertEquals(List.of(HomeWorldsListener.SORRY), jo.kicks);
        assertEquals(1, lee.teleports.size());
    }

    @Test
    void aRecheckDoesNotStartASecondMove() {
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        kit.teleport = new CompletableFuture<>();
        join(kit);
        listener.recheck();
        assertEquals(1, kit.teleports.size());
    }

    // A: a server whose config says nothing about players in no circle.

    @Test
    void aPlayerInNoCircleWithNoNoCircleEntryIsSentToTheLobby() {
        Fakes.Someone nia = server.join("Nia", grownups);
        join(nia);
        server.run();
        assertEquals("station", nia.teleports.getFirst().getWorld().getName());
        assertEquals(List.of("home-waiting"), server.told);
        assertEquals(List.of("Nia"), server.announced);
        assertTrue(teleportRefused(nia, grownups));
        assertTrue(teleportRefused(nia, kidland), "a kids' world is not open to someone whose group is unknown");
    }

    @Test
    void aPlayerInNoCircleWithNoNoCircleEntryAndNoLobbyIsDisconnected() {
        server.lobby = "";
        Fakes.Someone nia = server.join("Nia", kidland);
        join(nia);
        assertOnTheWayOut(nia, DISCONNECTED + "no lobby-world is set.");
        assertKickedThenCleared(nia);
    }

    @Test
    void groupsThatCannotBeReadOnJoinDisconnect() {
        Fakes.Someone nia = server.join("Nia", station);
        nia.permissionsBroken = true;
        join(nia);
        server.run();
        assertEquals(List.of(HomeWorldsListener.SORRY), nia.kicks);
        assertTrue(Pending.has(nia.id));
        assertTrue(server.announced.isEmpty());
    }

    // B: nobody sees a player whose move is pending, and every way out ends that.

    @Test
    void aPlayerIsHiddenAndOutOfSeatsAndInventoriesBeforeTheMoveStarts() {
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        kit.teleport = new CompletableFuture<>();
        join(kit);
        assertEquals(List.of("Kit"), server.hiddenAtRefresh);
        assertEquals(1, kit.vehiclesLeft);
        assertEquals(1, kit.inventoriesClosed);
    }

    @Test
    void aFirstJoinWaitAndAWorldChangeHideThemAtOnceToo() {
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        kit.playedBefore = false;
        join(kit);
        assertEquals(List.of("Kit"), server.hiddenAtRefresh);
        quit(kit);
        server.hiddenAtRefresh.clear();
        Fakes.Someone jo = server.join("Jo", grownups, KID);
        changeWorld(jo, kidland);
        assertEquals(List.of("Jo"), server.hiddenAtRefresh);
    }

    @Test
    void aTeleportTheServerWillNotStartDisconnects() {
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        kit.teleportThrows = true;
        join(kit);
        server.run();
        assertEquals(List.of(HomeWorldsListener.SORRY), kit.kicks);
        assertTrue(Pending.has(kit.id));
        assertTrue(server.announced.isEmpty());
    }

    @Test
    void aMoveThatNeverFinishesDisconnectsAfterTheTimeLimit() {
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        kit.teleport = new CompletableFuture<>();
        join(kit);
        server.run();
        assertTrue(kit.kicks.isEmpty());
        server.timeOut();
        assertEquals(List.of(HomeWorldsListener.SORRY), kit.kicks);
        kit.teleport.complete(true);
        server.run();
        assertTrue(Pending.has(kit.id));
        assertTrue(server.announced.isEmpty());
        assertTrue(server.told.isEmpty());
    }

    @Test
    void theTimeLimitDoesNothingToAMoveThatFinished() {
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        join(kit);
        server.run();
        server.timeOut();
        server.run();
        assertTrue(kit.kicks.isEmpty());
        assertFalse(Pending.has(kit.id));
    }

    @Test
    void aMoveLeftOverFromAnEarlierStayDoesNothingToTheNewOne() {
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        CompletableFuture<Boolean> first = new CompletableFuture<>();
        kit.teleport = first;
        join(kit);
        quit(kit);
        kit.online = true;
        kit.teleport = new CompletableFuture<>();
        join(kit);
        first.complete(false);
        server.run();
        assertTrue(kit.kicks.isEmpty(), "the old move's end says nothing about this stay");
        assertTrue(Pending.has(kit.id));
    }

    @Test
    void aMessageThatCannotBeSentStillReleasesThem() {
        server.tellBroken = true;
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        join(kit);
        server.run();
        assertFalse(Pending.has(kit.id), "they are where they may be, so they aren't left frozen");
        assertEquals(List.of("Kit"), server.announced);
        assertTrue(kit.kicks.isEmpty());
    }

    @Test
    void aJoinLineThatCannotBeSentIsWarnedAboutAndBreaksNothing() {
        server.announceBroken = true;
        Fakes.Someone kit = server.join("Kit", grownups, KID);
        join(kit);
        server.run();
        assertFalse(Pending.has(kit.id));
        assertEquals(1, server.warnings.size());
        assertFalse(server.warnings.getFirst().contains("Kit"));
    }

    @Test
    void aRecheckReleasesSomeoneLeftPendingWithNothingComingForThem() {
        Fakes.Someone kit = server.join("Kit", kidland, KID);
        Pending.begin(kit.id);
        listener.recheck();
        assertFalse(Pending.has(kit.id));
    }

    // C: another plugin that takes a refusal back.

    @Test
    void aRefusedTeleportPointsBackAtWhereItStarted() {
        Fakes.Someone kit = server.join("Kit", kidland, KID);
        PlayerTeleportEvent event = teleportEvent(kit, grownups);
        listener.onTeleport(event);
        assertEquals("kidland", event.getTo().getWorld().getName(),
                "so taking the cancel back goes nowhere");
        Entity boat = Fakes.vehicle(kit.player);
        EntityTeleportEvent ride = new EntityTeleportEvent(boat, new Location(kidland, 0, 64, 0), new Location(grownups, 5, 64, 5));
        listener.onEntityTeleport(ride);
        assertEquals("kidland", ride.getTo().getWorld().getName());
        EntityPortalEvent portal = new EntityPortalEvent(boat, new Location(kidland, 0, 64, 0), new Location(grownups, 5, 64, 5));
        listener.onEntityPortal(portal);
        assertEquals("kidland", portal.getTo().getWorld().getName());
    }

    @Test
    void aRefusalAnotherPluginTakesBackIsPutBack() {
        Fakes.Someone kit = server.join("Kit", kidland, KID);
        PlayerTeleportEvent event = teleportEvent(kit, grownups);
        listener.onTeleport(event);
        event.setCancelled(false);
        event.setTo(new Location(grownups, 5, 64, 5));
        listener.onTeleportLast(event);
        assertTrue(event.isCancelled());
        assertEquals("kidland", event.getTo().getWorld().getName());
        assertEquals(1, server.warnings.size());
        assertFalse(server.warnings.getFirst().contains("Kit"));
    }

    @Test
    void aRefusedPortalOrRideAnotherPluginTakesBackIsPutBack() {
        Fakes.Someone kit = server.join("Kit", kidland, KID);
        PlayerPortalEvent portal = new PlayerPortalEvent(kit.player, new Location(kidland, 0, 64, 0), new Location(grownups, 5, 64, 5));
        listener.onPortal(portal);
        portal.setCancelled(false);
        portal.setTo(new Location(grownups, 5, 64, 5));
        listener.onPortalLast(portal);
        assertTrue(portal.isCancelled());
        Entity boat = Fakes.vehicle(kit.player);
        EntityTeleportEvent ride = new EntityTeleportEvent(boat, new Location(kidland, 0, 64, 0), new Location(grownups, 5, 64, 5));
        listener.onEntityTeleport(ride);
        ride.setCancelled(false);
        listener.onEntityTeleportLast(ride);
        assertTrue(ride.isCancelled());
        EntityPortalEvent through = new EntityPortalEvent(boat, new Location(kidland, 0, 64, 0), new Location(grownups, 5, 64, 5));
        listener.onEntityPortal(through);
        through.setCancelled(false);
        listener.onEntityPortalLast(through);
        assertTrue(through.isCancelled());
    }

    @Test
    void aDestinationChangedAfterTheCheckIsRefusedAtTheEnd() {
        Fakes.Someone kit = server.join("Kit", kidland, KID);
        PlayerTeleportEvent event = teleportEvent(kit, nether);
        listener.onTeleport(event);
        assertFalse(event.isCancelled());
        event.setTo(new Location(grownups, 5, 64, 5));
        listener.onTeleportLast(event);
        assertTrue(event.isCancelled());
        assertEquals("kidland", event.getTo().getWorld().getName());
    }

    @Test
    void theLastLookLeavesAllowedTeleportsAndOtherPluginsRefusalsAlone() {
        Fakes.Someone kit = server.join("Kit", kidland, KID);
        PlayerTeleportEvent allowed = teleportEvent(kit, nether);
        listener.onTeleport(allowed);
        listener.onTeleportLast(allowed);
        assertFalse(allowed.isCancelled());
        PlayerTeleportEvent theirs = teleportEvent(kit, nether);
        theirs.setCancelled(true);
        listener.onTeleportLast(theirs);
        assertTrue(theirs.isCancelled());
        assertEquals("kidland_nether", theirs.getTo().getWorld().getName());
        assertTrue(server.warnings.isEmpty());
    }

    @Test
    void theLastLookRunsAfterEveryOtherPriorityEvenOnCancelledEvents() {
        for (String name : List.of("onTeleportLast", "onPortalLast", "onEntityTeleportLast", "onEntityPortalLast")) {
            Method method = Stream.of(HomeWorldsListener.class.getDeclaredMethods())
                    .filter(m -> m.getName().equals(name)).findFirst().orElseThrow();
            EventHandler handler = method.getAnnotation(EventHandler.class);
            assertEquals(EventPriority.MONITOR, handler.priority(), name);
            assertFalse(handler.ignoreCancelled(), name);
        }
    }

    @Test
    void aRecheckDuringAFirstJoinWaitHidesThemAndLeavesTheMoveToTheDelayedCheck() {
        Fakes.Someone jo = server.join("Jo", grownups, KID);
        jo.playedBefore = false;
        join(jo);
        // As if the rules didn't cover them when they joined, and the reload now does.
        Pending.end(jo.id);
        listener.recheck();
        assertTrue(Pending.has(jo.id));
        assertTrue(jo.teleports.isEmpty());
        server.run();
        assertEquals(1, jo.teleports.size());
        assertFalse(Pending.has(jo.id));
    }
}

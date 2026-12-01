package com.extantape.posse.listen;

import com.extantape.posse.rules.Pending;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A player Posse can't let stay is held until they have gone, however long the disconnect takes. */
class EvictionTest {
    private final World main = Fakes.world("main");
    private final Fakes.Scheduler server = new Fakes.Scheduler();
    private final Eviction eviction = new Eviction(server);
    private final Fakes.Someone kit = server.add(new Fakes.Someone("Kit", main));
    private final Fakes.Someone sam = server.add(new Fakes.Someone("Sam", main));
    private static final Component WHY = Component.text("Off you go.");

    @AfterEach
    void forget() {
        Pending.clear();
    }

    private PlayerQuitEvent quit(Fakes.Someone s) {
        s.online = false;
        PlayerQuitEvent event = new PlayerQuitEvent(s.player, Component.text("left"), PlayerQuitEvent.QuitReason.DISCONNECTED);
        eviction.onQuitLine(event);
        eviction.onQuit(event);
        return event;
    }

    @Test
    void nowKicksAtOnceAfterGettingThemOutOfSeatsAndInventories() {
        eviction.now(kit.id, WHY);
        assertEquals(List.of("Off you go."), kit.kicks);
        assertEquals(1, kit.vehiclesLeft);
        assertEquals(1, kit.inventoriesClosed);
        assertTrue(eviction.holds(kit.id));
        assertTrue(Pending.has(kit.id));
        assertTrue(server.warnings.isEmpty(), "the kick went through");
    }

    @Test
    void nextTickHoldsAtOnceAndKicksLater() {
        eviction.nextTick(kit.id, WHY);
        assertTrue(eviction.holds(kit.id));
        assertTrue(kit.kicks.isEmpty());
        server.run();
        assertEquals(1, kit.kicks.size());
    }

    @Test
    void aCancelledKickIsTriedUntilTheyHaveGoneAndWarnsOnce() {
        kit.kickCancelled = true;
        eviction.now(kit.id, WHY);
        for (int i = 0; i < 5; i++) server.retry();
        assertEquals(6, kit.kicks.size());
        assertEquals(1, server.warnings.size());
        assertFalse(server.warnings.getFirst().contains("Kit"));
        quit(kit);
        server.retry();
        assertEquals(6, kit.kicks.size());
        assertTrue(server.retries.isEmpty());
    }

    /** Found on a real server: the player is still listed for a moment after a kick that is going through. */
    @Test
    void aKickThatTakesAMomentIsNotReportedAsCancelled() {
        kit.kickLandsLater = true;
        eviction.now(kit.id, WHY);
        assertTrue(server.warnings.isEmpty(), "too soon to say it didn't go through");
        quit(kit);
        server.retry();
        assertTrue(server.warnings.isEmpty());
        assertEquals(1, kit.kicks.size());
    }

    @Test
    void askingTwiceStartsOnlyOneRoundOfTries() {
        kit.kickCancelled = true;
        eviction.now(kit.id, WHY);
        eviction.now(kit.id, WHY);
        eviction.nextTick(kit.id, WHY);
        server.run();
        assertEquals(1, kit.kicks.size());
        assertEquals(1, server.retries.size());
    }

    @Test
    void aTryLeftOverFromAnEarlierStayDoesNothingAfterTheyRejoin() {
        kit.kickCancelled = true;
        eviction.now(kit.id, WHY);
        quit(kit);
        kit.online = true;
        server.retry();
        assertEquals(1, kit.kicks.size());
        assertFalse(eviction.holds(kit.id));
    }

    @Test
    void quittingEndsTheHoldAndSaysNothingToAnyone() {
        eviction.hold(kit.id);
        assertNull(quit(kit).quitMessage());
        assertFalse(eviction.holds(kit.id));
        assertFalse(Pending.has(kit.id));
        assertNotNull(quit(sam).quitMessage(), "someone who wasn't held keeps their line");
    }

    private static boolean cancelledBy(java.util.function.Consumer<PlayerMoveEvent> handler, PlayerMoveEvent event) {
        handler.accept(event);
        return event.isCancelled();
    }

    @Test
    void aHeldPlayerCannotMoveAndOthersCan() {
        eviction.hold(kit.id);
        Location a = new Location(main, 0, 64, 0);
        Location b = new Location(main, 1, 64, 0);
        assertTrue(cancelledBy(eviction::onMove, new PlayerMoveEvent(kit.player, a, b)));
        assertFalse(cancelledBy(eviction::onMove, new PlayerMoveEvent(sam.player, a, b)));
        PlayerTeleportEvent teleport = new PlayerTeleportEvent(kit.player, a, b);
        eviction.onTeleport(teleport);
        assertTrue(teleport.isCancelled());
    }

    private static <E extends org.bukkit.event.Event & Cancellable> boolean cancels(java.util.function.Consumer<E> handler, E event) {
        handler.accept(event);
        return event.isCancelled();
    }

    @Test
    void aPlayerWhoseMoveIsPendingCannotMoveOrActEvenThoughTheyArentBeingDisconnected() {
        Pending.begin(kit.id);
        Location a = new Location(main, 0, 64, 0);
        Location b = new Location(main, 1, 64, 0);
        org.bukkit.entity.Entity boat = Fakes.vehicle();
        assertTrue(cancels(eviction::onMove, new PlayerMoveEvent(kit.player, a, b)));
        assertTrue(cancels(eviction::onPortal, new org.bukkit.event.player.PlayerPortalEvent(kit.player, a, b)));
        assertTrue(cancels(eviction::onMount, new org.bukkit.event.entity.EntityMountEvent(kit.player, boat)));
        assertTrue(cancels(eviction::onCommand, new org.bukkit.event.player.PlayerCommandPreprocessEvent(kit.player, "/home",
                new java.util.HashSet<>())));
        assertTrue(cancels(eviction::onPreAttack, new io.papermc.paper.event.player.PrePlayerAttackEntityEvent(kit.player, boat, true)));
        assertTrue(cancels(eviction::onChat, new io.papermc.paper.event.player.AsyncChatEvent(false, kit.player,
                new java.util.HashSet<>(), io.papermc.paper.chat.ChatRenderer.defaultRenderer(), Component.text("hi"),
                Component.text("hi"), null)));

        assertFalse(cancels(eviction::onMove, new PlayerMoveEvent(sam.player, a, b)), "others carry on");
        assertFalse(cancels(eviction::onTeleport, new PlayerTeleportEvent(kit.player, a, b)),
                "Posse's own move has to go through; where it may lead is the home-worlds check's business");

        Pending.end(kit.id);
        assertFalse(cancels(eviction::onMove, new PlayerMoveEvent(kit.player, a, b)), "free again once it's over");
        assertFalse(cancels(eviction::onMount, new org.bukkit.event.entity.EntityMountEvent(kit.player, boat)));
    }

    @Test
    void aPendingPlayerWhoQuitsKeepsTheQuitLineForPresenceToDecide() {
        Pending.begin(kit.id);
        assertNotNull(quit(kit).quitMessage());
    }

    @Test
    void holdingSomeoneHidesThemAndEveryFurtherTryHidesThemAgain() {
        kit.kickCancelled = true;
        eviction.hold(kit.id);
        assertEquals(List.of("Kit"), server.concealed);
        server.concealed.clear();
        eviction.now(kit.id, WHY);
        server.concealed.clear();
        server.retry();
        assertEquals(List.of("Kit"), server.concealed);
    }

    /** The server calls these for us, so this pins which events are covered and that each has the last word. */
    @Test
    void everyWayToActIsCoveredAtTheHighestPriority() {
        List<Method> handlers = Stream.of(Eviction.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(EventHandler.class)).toList();
        assertEquals(Set.of("PlayerMoveEvent", "PlayerTeleportEvent", "PlayerPortalEvent", "EntityMountEvent",
                        "PlayerInteractEvent", "PlayerInteractEntityEvent", "PlayerInteractAtEntityEvent",
                        "PlayerArmorStandManipulateEvent", "BlockBreakEvent", "BlockDamageEvent", "BlockPlaceEvent",
                        "PlayerBucketEmptyEvent", "PlayerBucketFillEvent", "PlayerItemConsumeEvent",
                        "ProjectileLaunchEvent", "AsyncChatEvent", "PlayerCommandPreprocessEvent", "SignChangeEvent",
                        "PlayerEditBookEvent", "EntityDamageEvent", "PlayerDropItemEvent", "EntityPickupItemEvent",
                        "PlayerSwapHandItemsEvent", "InventoryOpenEvent", "InventoryClickEvent", "InventoryDragEvent",
                        "PlayerQuitEvent", "PrePlayerAttackEntityEvent", "PlayerPickupArrowEvent"),
                handlers.stream().map(m -> m.getParameterTypes()[0].getSimpleName()).collect(Collectors.toSet()));
        for (Method m : handlers) {
            EventHandler how = m.getAnnotation(EventHandler.class);
            assertFalse(how.ignoreCancelled(), m.getName());
            if (Cancellable.class.isAssignableFrom(m.getParameterTypes()[0])) {
                assertEquals(EventPriority.HIGHEST, how.priority(), m.getName());
            }
        }
    }
}

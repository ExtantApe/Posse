package com.extantape.posse.listen;

import com.extantape.posse.rules.Pending;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerEditBookEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Disconnects players Posse can't let stay, and keeps at it. Another plugin can cancel a kick, so the kick is tried
 * again for as long as the player is here. Until they have gone they are held: they can't move, use or break anything,
 * chat, run commands, deal or take damage, or use an inventory, and being {@link Pending} they reach nobody.
 * <p>
 * A player who is only {@link Pending}, with a move of Posse's still under way, is held back the same way until the
 * move lands (2026-11-30). Teleports are the one difference: the move itself is a teleport, so a pending player may
 * teleport, and the home-worlds check decides where to.
 */
@SuppressWarnings("deprecation")
public final class Eviction implements Listener {
    /** Ticks between tries while the player is still here. */
    static final long RETRY_TICKS = 10;

    /** What this needs from the server, so tests can stand in for it. */
    public interface Host {
        Player player(UUID id);

        void nextTick(Runnable task);

        void later(Runnable task, long ticks);

        void warn(String line);

        /** Takes the player out of everyone's game, and everyone out of theirs. */
        void conceal(Player player);
    }

    /** One stay in the held state, so a retry left over from an earlier stay stops on its own. */
    private static final class Hold {
        boolean trying;
        /** Whether at least one kick has been made. */
        boolean tried;
        boolean warned;
    }

    private final Host host;
    /** Concurrent because chat is checked off the main thread. */
    private final Map<UUID, Hold> held = new ConcurrentHashMap<>();

    public Eviction(Host host) {
        this.host = host;
    }

    /** Holds the player at once. The hold ends only when they quit. */
    public void hold(UUID id) {
        Pending.begin(id);
        held.computeIfAbsent(id, k -> new Hold());
        conceal(id);
    }

    private void conceal(UUID id) {
        quietly(() -> {
            Player player = host.player(id);
            if (player != null) host.conceal(player);
        });
    }

    public boolean holds(UUID id) {
        return held.containsKey(id);
    }

    /** Holds the player and disconnects them now, trying again for as long as they are here. */
    public void now(UUID id, Component reason) {
        hold(id);
        Hold hold = held.get(id);
        if (hold.trying) return;
        hold.trying = true;
        attempt(id, hold, reason);
    }

    /**
     * Holds the player at once and disconnects them on the next tick. A kick from inside the join event would run the
     * quit handlers before the join handlers had finished.
     */
    public void nextTick(UUID id, Component reason) {
        hold(id);
        host.nextTick(() -> {
            if (holds(id)) now(id, reason);
        });
    }

    private void attempt(UUID id, Hold hold, Component reason) {
        if (held.get(id) != hold) return;
        Player player = host.player(id);
        if (player == null) return;
        // The next try is booked first, so nothing that goes wrong below can end the tries.
        host.later(() -> attempt(id, hold, reason), RETRY_TICKS);
        // Still here a whole wait after being kicked. Sooner than that says nothing: a real server can list a player
        // for a moment while a kick is going through.
        if (hold.tried && !hold.warned) {
            hold.warned = true;
            host.warn("A disconnect didn't go through, perhaps because another plugin cancelled it. "
                    + "The player is held in place while Posse keeps trying.");
        }
        hold.tried = true;
        // Again each time, for anyone who has joined since.
        conceal(id);
        quietly(player::leaveVehicle);
        quietly(player::closeInventory);
        quietly(() -> player.kick(reason));
    }

    private static void quietly(Runnable step) {
        try {
            step.run();
        } catch (RuntimeException e) {
            // The player stays held, and the next try is already booked.
        }
    }

    /** Held, or waiting for a move to land. Safe to ask from the chat thread. */
    private boolean frozen(UUID id) {
        return holds(id) || Pending.has(id);
    }

    private void stop(Cancellable event, Entity who) {
        if (who != null && frozen(who.getUniqueId())) event.setCancelled(true);
    }

    /** A held player was never meant to be here, so nobody is told they left. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onQuitLine(PlayerQuitEvent event) {
        if (holds(event.getPlayer().getUniqueId())) event.quitMessage(null);
    }

    /** MONITOR, so the other quit handlers have already seen the player as pending. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        if (held.remove(id) != null) Pending.end(id);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onMove(PlayerMoveEvent event) {
        stop(event, event.getPlayer());
    }

    /** Held players only, because Posse's own move of a pending player is a teleport. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onTeleport(PlayerTeleportEvent event) {
        if (holds(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPortal(PlayerPortalEvent event) {
        stop(event, event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onMount(EntityMountEvent event) {
        stop(event, event.getEntity());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInteract(PlayerInteractEvent event) {
        stop(event, event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        stop(event, event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInteractAtEntity(PlayerInteractAtEntityEvent event) {
        stop(event, event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onArmorStand(PlayerArmorStandManipulateEvent event) {
        stop(event, event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBreak(BlockBreakEvent event) {
        stop(event, event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBlockDamage(BlockDamageEvent event) {
        stop(event, event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlace(BlockPlaceEvent event) {
        stop(event, event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        stop(event, event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBucketFill(PlayerBucketFillEvent event) {
        stop(event, event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onConsume(PlayerItemConsumeEvent event) {
        stop(event, event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onLaunch(ProjectileLaunchEvent event) {
        Projectile projectile = event.getEntity();
        if (projectile.getShooter() instanceof Player shooter) stop(event, shooter);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onChat(AsyncChatEvent event) {
        if (!frozen(event.getPlayer().getUniqueId())) return;
        event.setCancelled(true);
        quietly(() -> event.viewers().clear());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        stop(event, event.getPlayer());
    }

    /** Hitting a painting, an item frame or a vehicle isn't always damage, so the swing is stopped too. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPreAttack(io.papermc.paper.event.player.PrePlayerAttackEntityEvent event) {
        stop(event, event.getPlayer());
    }

    /** Arrows have their own pickup event. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPickupArrow(org.bukkit.event.player.PlayerPickupArrowEvent event) {
        stop(event, event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onSign(SignChangeEvent event) {
        stop(event, event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBook(PlayerEditBookEvent event) {
        stop(event, event.getPlayer());
    }

    /** Both ways: a held player takes no damage and deals none, thrown and shot things included. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDamage(EntityDamageEvent event) {
        stop(event, event.getEntity());
        if (event instanceof EntityDamageByEntityEvent hit) {
            Entity by = hit.getDamager();
            if (by instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) by = shooter;
            stop(event, by);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDrop(PlayerDropItemEvent event) {
        stop(event, event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPickup(EntityPickupItemEvent event) {
        stop(event, event.getEntity());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onSwap(PlayerSwapHandItemsEvent event) {
        stop(event, event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryOpen(InventoryOpenEvent event) {
        stop(event, event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryClick(InventoryClickEvent event) {
        stop(event, event.getWhoClicked());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryDrag(InventoryDragEvent event) {
        stop(event, event.getWhoClicked());
    }
}

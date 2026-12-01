package com.extantape.posse.listen;

import com.extantape.posse.PossePlugin;
import com.extantape.posse.rules.HomeWorlds;
import com.extantape.posse.rules.Pending;
import com.extantape.posse.rules.Reach;
import com.extantape.posse.rules.Subject;
import com.extantape.posse.text.Messages;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPortalEvent;
import org.bukkit.event.entity.EntityTeleportEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Applies {@link HomeWorlds} (D290): on join, on respawn, and to everyone online when the rules are read. A teleport,
 * portal or ride is refused if it leads somewhere a player aboard may not be. After any world change there is a second
 * look, as a safety net. Only the moved player is told anything. A player who must leave a world and has no world they
 * may go to is disconnected through {@link Eviction}, which holds them until they have gone.
 */
public final class HomeWorldsListener implements Listener {
    /** What a disconnected player reads. */
    static final String SORRY = "Sorry, we couldn't get you to your world. Please join again.";

    /** How long a move of Posse's own may take before the player is disconnected: ten seconds. */
    static final long MOVE_TIMEOUT_TICKS = 200;

    /** What this listener needs from the server and from Posse, so tests can stand in for both. */
    interface Host extends Eviction.Host {
        /** The home-worlds rules, or null while Posse is paused. */
        HomeWorlds home();

        Reach reach();

        World world(String name);

        void tell(Player player, String messageKey, Map<String, String> vars);

        /** Sends the player's held join line, if there is one. */
        void announce(Player player);

        Collection<? extends Player> online();

        /** Brings the player list up to date, so someone just made pending drops off it. */
        void refresh();
    }

    private final Host host;
    /** Holds and disconnects players on their way out. Nothing may end their pending state or announce them. */
    private final Eviction eviction;
    /** Players whose delayed first-join check hasn't run. Only that check ends their pending state. */
    private final Set<UUID> waiting = new HashSet<>();
    /**
     * Players with a move of Posse's own under way, each with a token for that one move, so the end of a move from an
     * earlier stay does nothing. The move's end, or its time limit, releases or disconnects them.
     */
    private final Map<UUID, Object> moving = new HashMap<>();
    /** Teleports already refused, so a refusal that is taken back can be told from another plugin's. */
    private final Set<Cancellable> refused = Collections.newSetFromMap(new WeakHashMap<>());
    private boolean warnedUnsure;
    private boolean warnedTakenBack;

    public HomeWorldsListener(PossePlugin plugin, Eviction eviction) {
        this(hostOf(plugin), eviction);
    }

    HomeWorldsListener(Host host, Eviction eviction) {
        this.host = host;
        this.eviction = eviction;
    }

    private static Host hostOf(PossePlugin plugin) {
        return new Host() {
            @Override public HomeWorlds home() {
                PossePlugin.State state = plugin.state();
                return state == null ? null : state.settings().homeWorlds();
            }

            @Override public Reach reach() {
                PossePlugin.State state = plugin.state();
                return state == null ? null : state.settings().reach();
            }

            @Override public World world(String name) {
                return Bukkit.getWorld(name);
            }

            @Override public Player player(UUID id) {
                return Bukkit.getPlayer(id);
            }

            @Override public void nextTick(Runnable task) {
                Bukkit.getScheduler().runTask(plugin, task);
            }

            @Override public void later(Runnable task, long ticks) {
                Bukkit.getScheduler().runTaskLater(plugin, task, ticks);
            }

            @Override public void tell(Player player, String messageKey, Map<String, String> vars) {
                plugin.tell(player, messageKey, vars);
            }

            @Override public void warn(String line) {
                plugin.getLogger().warning(line);
            }

            @Override public void conceal(Player player) {
                plugin.conceal(player);
            }

            @Override public void announce(Player player) {
                if (plugin.presence() != null) plugin.presence().release(player);
            }

            @Override public Collection<? extends Player> online() {
                return Bukkit.getOnlinePlayers();
            }

            @Override public void refresh() {
                if (plugin.presence() != null) plugin.presence().refresh();
            }
        };
    }

    /** {@link #decide}, for a player who is already somewhere: if the question can't be answered, they can't stay. */
    private HomeWorlds.Move judge(Player player, String atWorld) {
        try {
            return decide(player, atWorld);
        } catch (RuntimeException e) {
            return new HomeWorlds.Move(null, null, HomeWorlds.Kind.DISCONNECT, "Posse couldn't check which worlds they may be in");
        }
    }

    /** What this player needs in {@code atWorld}, or null to leave them. Null too while paused or with the feature off. */
    private HomeWorlds.Move decide(Player player, String atWorld) {
        HomeWorlds home = host.home();
        if (home == null || !home.enabled()) return null;
        Subject who = Subject.of(player.getUniqueId(), player.getName(), atWorld, player::hasPermission);
        return home.decide(host.reach(), who, atWorld, w -> host.world(w) != null);
    }

    /** The spawn to send the player to, or null if there is none: a disconnect, or a lobby that has gone since. */
    private Location spawnOf(HomeWorlds.Move move) {
        if (move.disconnect()) return null;
        World world = host.world(move.world());
        return world == null ? null : world.getSpawnLocation();
    }

    private void tell(Player player, HomeWorlds.Move move) {
        String key = move.kind() == HomeWorlds.Kind.NO_CIRCLE ? "home-waiting" : "home-lobby";
        Map<String, String> vars = Map.of("world", move.world());
        if (move.message() != null) {
            if (!move.message().isBlank()) player.sendMessage(Messages.parse(move.message(), vars));
        } else host.tell(player, key, vars);
    }

    /** The warning says what stopped the move, naming a world at most and never the player. */
    private void warnNowhere(HomeWorlds.Move move) {
        host.warn("A player outside their home worlds was disconnected because " + move.asDisconnect().why() + ".");
    }

    /**
     * A player who has never joined is placed by WelcomeWagon or Multiverse's first-spawn after this event, so the
     * check waits {@link HomeWorlds#joinDelayTicks} ticks and then looks at where they ended up (D297). A returning
     * player is checked at once. Until the delayed check runs, a player these rules govern is pending: they reach
     * nobody, and nobody reaches them (see {@link Pending}). The same goes for a returning player while a move is under
     * way. If they quit first there is nothing to do, and if the move doesn't go through they are disconnected, never
     * left in a world they aren't allowed in.
     */
    @EventHandler(priority = EventPriority.LOW)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        long delay = HomeWorlds.joinDelayTicks(player.hasPlayedBefore());
        if (delay <= 0) {
            checkAfterJoin(player, false);
            return;
        }
        UUID id = player.getUniqueId();
        boolean governed = mayBeMoved(player);
        if (governed && !Pending.has(id)) hide(player);
        waiting.add(id);
        // The task keeps the ID, not the Player, so a player who quit and came back is never mistaken for this one.
        host.later(() -> guarded(id, () -> {
            waiting.remove(id);
            Player now = host.player(id);
            if (now == null) {
                Pending.end(id);
                return;
            }
            checkAfterJoin(now, governed);
        }), delay);
    }

    /** Makes a player pending: out of any seat or open inventory, and out of everyone's game (2026-11-30). */
    private void hide(Player player) {
        settle(player);
        quietly(host::refresh);
    }

    /** Pending, and stopped where they are. The caller brings the player list up to date. */
    private void settle(Player player) {
        Pending.begin(player.getUniqueId());
        quietly(player::leaveVehicle);
        quietly(player::closeInventory);
    }

    private static void quietly(Runnable step) {
        try {
            step.run();
        } catch (RuntimeException e) {
            // The player is pending either way, and the list catches up on its timer.
        }
    }

    /** Runs a check. If it breaks, the player is disconnected, never left waiting for something that won't come. */
    private void guarded(UUID id, Runnable check) {
        try {
            check.run();
        } catch (RuntimeException e) {
            host.warn("A home-worlds check failed, so the player was disconnected.");
            moving.remove(id);
            eviction.nextTick(id, Component.text(SORRY));
        }
    }

    /** Whether the rules could ever move this player. If that can't be worked out, they could. */
    private boolean mayBeMoved(Player player) {
        try {
            HomeWorlds home = host.home();
            return home != null && home.governs(host.reach(), Subject.of(player));
        } catch (RuntimeException e) {
            return true;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        // A held player stays pending until Eviction's own quit handler, which also runs at MONITOR.
        UUID id = event.getPlayer().getUniqueId();
        waiting.remove(id);
        moving.remove(id);
        if (!eviction.holds(id)) Pending.end(id);
    }

    /** Ends the pending state and sends the held join line, for where the player is now. Runs on the main thread. */
    private void release(UUID id) {
        if (eviction.holds(id)) return;
        Pending.end(id);
        Player player = host.player(id);
        if (player == null) return;
        try {
            host.announce(player);
        } catch (RuntimeException e) {
            host.warn("A join line held back during a home-worlds check couldn't be sent.");
        }
    }

    private void checkAfterJoin(Player player, boolean alreadyPending) {
        UUID id = player.getUniqueId();
        if (eviction.holds(id) || moving.containsKey(id)) return;
        HomeWorlds.Move move = judge(player, player.getWorld().getName());
        if (move == null) {
            if (alreadyPending || Pending.has(id)) release(id);
            return;
        }
        send(player, move, "on join", true);
    }

    /**
     * Moves a player who can't stay where they are to the lobby, or disconnects them. A player who has to be moved is
     * pending until the move is done (K832). Otherwise their join line, chat and place on the player list would reach
     * whoever can reach the world they must not be in. Nobody hears of them until they are where they may be.
     *
     * @param when     what led to this, for the log
     * @param nextTick whether a disconnect waits a tick, because this runs inside a join or a reload
     */
    private void send(Player player, HomeWorlds.Move move, String when, boolean nextTick) {
        UUID id = player.getUniqueId();
        Location to = spawnOf(move);
        if (to == null) {
            warnNowhere(move);
            if (nextTick) eviction.nextTick(id, Component.text(SORRY));
            else eviction.now(id, Component.text(SORRY));
            return;
        }
        if (!Pending.has(id)) hide(player);
        Object thisMove = new Object();
        moving.put(id, thisMove);
        try {
            host.later(() -> {
                if (!moving.remove(id, thisMove) || host.player(id) == null || eviction.holds(id)) return;
                host.warn("A home-worlds move " + when + " didn't finish in time, so the player was disconnected.");
                eviction.now(id, Component.text(SORRY));
            }, MOVE_TIMEOUT_TICKS);
            // A teleport that ends in an error counts as one that didn't go through.
            player.teleportAsync(to).whenComplete((ok, error) -> host.nextTick(() -> {
                if (moving.remove(id, thisMove)) {
                    guarded(id, () -> arrive(id, move, when, error == null && Boolean.TRUE.equals(ok)));
                }
            }));
        } catch (RuntimeException e) {
            moving.remove(id);
            host.warn(didNotGoThrough(when));
            if (nextTick) eviction.nextTick(id, Component.text(SORRY));
            else eviction.now(id, Component.text(SORRY));
        }
    }

    private static String didNotGoThrough(String when) {
        return "A home-worlds move " + when + " didn't go through, so the player was disconnected instead of being left there.";
    }

    private void arrive(UUID id, HomeWorlds.Move move, String when, boolean landed) {
        Player now = host.player(id);
        if (now == null || eviction.holds(id)) return;
        // Looked at again where they really are, because another plugin may have changed where the move landed.
        if (landed && judge(now, now.getWorld().getName()) == null) {
            try {
                tell(now, move);
            } catch (RuntimeException e) {
                host.warn("A moved player couldn't be told why they were moved.");
            }
            if (!waiting.contains(id)) release(id);
        } else {
            // Fail closed: a player who must not stay here and couldn't be moved is sent off, never left in place.
            host.warn(didNotGoThrough(when));
            eviction.now(id, Component.text(SORRY));
        }
    }

    /**
     * A respawn can't be cancelled, so a player with nowhere to go is held at once and disconnected on the next tick.
     * The server saves where they are when they leave. If the world they died in is one they may be in, the respawn is
     * pointed back there, so a forbidden world isn't saved. If neither world is allowed, the server's respawn point
     * stands, because Posse has no allowed place to name. The join check looks at them again next time.
     */
    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        HomeWorlds.Move move = judge(player, event.getRespawnLocation().getWorld().getName());
        if (move == null) return;
        Location to = spawnOf(move);
        if (to == null) {
            World diedIn = player.getWorld();
            if (host.world(diedIn.getName()) != null && judge(player, diedIn.getName()) == null) {
                event.setRespawnLocation(diedIn.getSpawnLocation());
            }
            warnNowhere(move);
            eviction.nextTick(player.getUniqueId(), Component.text(SORRY));
            return;
        }
        event.setRespawnLocation(to);
        tell(player, move);
    }

    /**
     * The safety net, for anyone who changed world in a way the teleport checks below didn't refuse. A player who
     * arrived where they may not be is pending at once, and this runs before the player list catches up at MONITOR.
     * The move itself waits a tick, so the teleport that brought them has finished. The later look also catches a
     * permissions plugin that changes someone's circles as they change world.
     */
    @EventHandler(priority = EventPriority.LOW)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        if (eviction.holds(id)) return;
        if (judge(player, player.getWorld().getName()) != null && !Pending.has(id)) hide(player);
        host.nextTick(() -> guarded(id, () -> checkAfterWorldChange(id)));
    }

    private void checkAfterWorldChange(UUID id) {
        Player player = host.player(id);
        if (player == null || eviction.holds(id) || moving.containsKey(id)) return;
        HomeWorlds.Move move = judge(player, player.getWorld().getName());
        if (move == null) {
            // Pending from the moment they changed world, and allowed after all. A first-join wait runs its course.
            if (Pending.has(id) && !waiting.contains(id)) release(id);
            return;
        }
        send(player, move, "after a world change", false);
    }

    /**
     * Looks at everyone online again, for when the rules have just been read, so a tighter config applies to people
     * who are already here. Everyone who can't stay is pending, and off the player list, before anyone is moved.
     * Someone still waiting for their first-join check is moved by that check. Runs on the main thread.
     */
    public void recheck() {
        Map<Player, HomeWorlds.Move> leaving = new LinkedHashMap<>();
        boolean hid = false;
        for (Player player : List.copyOf(host.online())) {
            UUID id = player.getUniqueId();
            if (eviction.holds(id) || moving.containsKey(id)) continue;
            HomeWorlds.Move move = judge(player, player.getWorld().getName());
            if (move == null) {
                // Pending with nothing left to end it would leave them frozen.
                if (Pending.has(id) && !waiting.contains(id)) release(id);
                continue;
            }
            if (!Pending.has(id)) settle(player);
            hid = true;
            if (!waiting.contains(id)) leaving.put(player, move);
        }
        if (!hid) return;
        host.refresh();
        leaving.forEach((player, move) -> send(player, move, "after a reload", true));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (forbidden(event.getPlayer(), event.getTo())) {
            refuse(event);
            event.setTo(event.getFrom());
        }
    }

    /** Portals have their own list of listeners, so the teleport check above never hears of them. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPortal(PlayerPortalEvent event) {
        if (forbidden(event.getPlayer(), event.getTo())) {
            refuse(event);
            event.setTo(event.getFrom());
        }
    }

    /** A boat, minecart or mount that takes its riders with it. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityTeleport(EntityTeleportEvent event) {
        if (forbidden(event.getEntity(), event.getTo())) {
            refuse(event);
            event.setTo(event.getFrom());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityPortal(EntityPortalEvent event) {
        if (forbidden(event.getEntity(), event.getTo())) {
            refuse(event);
            event.setTo(event.getFrom());
        }
    }

    /*
     * The last look, after every other priority (2026-11-30). Another plugin can take a refusal back, or change where a
     * teleport leads after the check above. These run even on cancelled events, and put the refusal back along with the
     * starting point. The check after a world change covers a plugin that gets in later still.
     */

    @EventHandler(priority = EventPriority.MONITOR)
    public void onTeleportLast(PlayerTeleportEvent event) {
        if (mustPutBack(event, event.getPlayer(), event.getTo(), event.getFrom())) {
            event.setCancelled(true);
            event.setTo(event.getFrom());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPortalLast(PlayerPortalEvent event) {
        if (mustPutBack(event, event.getPlayer(), event.getTo(), event.getFrom())) {
            event.setCancelled(true);
            event.setTo(event.getFrom());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntityTeleportLast(EntityTeleportEvent event) {
        if (mustPutBack(event, event.getEntity(), event.getTo(), event.getFrom())) {
            event.setCancelled(true);
            event.setTo(event.getFrom());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntityPortalLast(EntityPortalEvent event) {
        if (mustPutBack(event, event.getEntity(), event.getTo(), event.getFrom())) {
            event.setCancelled(true);
            event.setTo(event.getFrom());
        }
    }

    private void refuse(Cancellable event) {
        event.setCancelled(true);
        refused.add(event);
    }

    /** Whether a refusal has to be put back, or a destination changed since the check has to be refused. */
    private boolean mustPutBack(Cancellable event, Entity mover, Location to, Location from) {
        boolean ours = refused.contains(event);
        // Refused here and still exactly as left, or refused by someone else: nothing to do.
        if (event.isCancelled() && (!ours || (to != null && to.equals(from)))) return false;
        if (!ours && !forbidden(mover, to)) return false;
        // Once, because a player standing in a portal asks again and again.
        if (!warnedTakenBack) {
            host.warn("Another plugin changed a teleport after Posse had checked it. Posse refused it again.");
            warnedTakenBack = true;
        }
        return true;
    }

    /** Whether the teleport would take any player aboard somewhere they may not be. */
    private boolean forbidden(Entity mover, Location to) {
        for (Player player : aboard(mover, new ArrayList<>())) {
            if (!mayArrive(player, to)) return true;
        }
        return false;
    }

    /** The mover if it is a player, and every player riding it, however high they are stacked. */
    private static List<Player> aboard(Entity mover, List<Player> found) {
        if (mover instanceof Player player) found.add(player);
        for (Entity rider : mover.getPassengers()) aboard(rider, found);
        return found;
    }

    /**
     * Whether home worlds lets this player arrive there. Anything that stops the question being answered is a no:
     * unreadable rules or permissions, or a destination with no loaded world. While Posse is paused it has no rules,
     * so only a player with posse.bypass may teleport.
     */
    private boolean mayArrive(Player player, Location to) {
        try {
            HomeWorlds home = host.home();
            if (home == null) return player.hasPermission("posse.bypass");
            if (!home.enabled()) return true;
            return decide(player, to.getWorld().getName()) == null;
        } catch (RuntimeException e) {
            // Said once, because a player standing in a portal asks again and again.
            if (!warnedUnsure) host.warn("A teleport was refused because Posse couldn't check where it led.");
            warnedUnsure = true;
            return false;
        }
    }
}

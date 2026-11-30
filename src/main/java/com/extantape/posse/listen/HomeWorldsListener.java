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
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Applies {@link HomeWorlds} (D290): on join, on respawn, and after any world change, as a safety net for a teleport
 * that got past the world plugin. Only the moved player is told anything. A player who must leave a world and has no
 * world to go to is disconnected.
 */
public final class HomeWorldsListener implements Listener {
    /** What a disconnected player reads. */
    static final String SORRY = "Sorry, we couldn't get you to your world. Please join again.";

    /** What this listener needs from the server and from Posse, so tests can stand in for both. */
    interface Host {
        /** The home-worlds rules, or null while Posse is paused. */
        HomeWorlds home();

        Reach reach();

        World world(String name);

        Player player(UUID id);

        void nextTick(Runnable task);

        void later(Runnable task, long ticks);

        void tell(Player player, String messageKey, Map<String, String> vars);

        void warn(String line);

        /** Sends the player's held join line, if there is one. */
        void announce(Player player);
    }

    private final Host host;
    /** Players on their way out. Nothing may end their pending state or announce them before they have gone. */
    private final Set<UUID> leaving = new HashSet<>();

    public HomeWorldsListener(PossePlugin plugin) {
        this(hostOf(plugin));
    }

    HomeWorldsListener(Host host) {
        this.host = host;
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

            @Override public void announce(Player player) {
                if (plugin.presence() != null) plugin.presence().release(player);
            }
        };
    }

    /** What this player needs in {@code atWorld}, or null to leave them. Null too while paused or with the feature off. */
    private HomeWorlds.Move decide(Player player, String atWorld) {
        HomeWorlds home = host.home();
        if (home == null || !home.enabled()) return null;
        Subject who = Subject.of(player.getUniqueId(), player.getName(), atWorld, player::hasPermission);
        return home.decide(host.reach(), who, atWorld, w -> host.world(w) != null);
    }

    /** The spawn to send the player to, or null if there is none: a disconnect, or a world that has gone since. */
    private Location spawnOf(HomeWorlds.Move move) {
        if (move.disconnect()) return null;
        World world = host.world(move.world());
        return world == null ? null : world.getSpawnLocation();
    }

    private void tell(Player player, HomeWorlds.Move move) {
        String key = move.kind() == HomeWorlds.Kind.NO_CIRCLE ? "home-waiting" : "home-moved";
        Map<String, String> vars = Map.of("world", move.world());
        if (move.message() != null) {
            if (!move.message().isBlank()) player.sendMessage(Messages.parse(move.message(), vars));
        } else host.tell(player, key, vars);
    }

    /**
     * Makes the player pending, so no join or leave line about them reaches anyone, and marks them as on the way out.
     * The warning names the missing world and never the player.
     */
    private void markLeaving(UUID id, HomeWorlds.Move move) {
        Pending.begin(id);
        if (leaving.add(id)) {
            host.warn("home-worlds fallback " + move.wanted()
                    + " doesn't exist; a player who couldn't be placed was disconnected");
        }
    }

    /**
     * Disconnects on the next tick. A kick from inside the join event would run the quit handlers before the join
     * handlers had finished, and the join line could then go out after the pending state had ended.
     */
    private void disconnectNextTick(UUID id) {
        host.nextTick(() -> {
            Player now = host.player(id);
            if (now != null) now.kick(Component.text(SORRY));
        });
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
        HomeWorlds home = host.home();
        UUID id = player.getUniqueId();
        boolean governed = home != null && home.governs(host.reach(), Subject.of(player));
        if (governed) Pending.begin(id);
        // The task keeps the ID, not the Player, so a player who quit and came back is never mistaken for this one.
        host.later(() -> {
            Player now = host.player(id);
            if (now == null) {
                Pending.end(id);
                return;
            }
            checkAfterJoin(now, governed);
        }, delay);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        leaving.remove(id);
        Pending.end(id);
    }

    /** Ends the pending state and sends the held join line, for where the player is now. Runs on the main thread. */
    private void release(UUID id) {
        if (leaving.contains(id)) return;
        Pending.end(id);
        Player player = host.player(id);
        if (player != null) host.announce(player);
    }

    private void checkAfterJoin(Player player, boolean alreadyPending) {
        UUID id = player.getUniqueId();
        HomeWorlds.Move move = decide(player, player.getWorld().getName());
        if (move == null) {
            if (alreadyPending) release(id);
            return;
        }
        Location to = spawnOf(move);
        if (to == null) {
            markLeaving(id, move);
            disconnectNextTick(id);
            return;
        }
        // A returning player who has to be moved is pending too, until the move is done (K832). Otherwise their join
        // line would go to whoever can reach the world they must not be in, and so would the leave line if the move
        // fails and they are disconnected. Nobody hears of them until they are where they may be.
        Pending.begin(id);
        // A teleport that ends in an error counts as one that didn't go through.
        player.teleportAsync(to).whenComplete((ok, error) -> host.nextTick(() -> {
            Player now = host.player(id);
            if (error == null && Boolean.TRUE.equals(ok)) {
                if (now != null) tell(now, move);
                release(id);
            } else {
                // Fail closed: a player who must not stay here and couldn't be moved is sent off, never left in place.
                host.warn("A home-worlds move on join didn't go through, so the player was disconnected instead of being left there.");
                if (now != null) now.kick(Component.text(SORRY));
            }
        }));
    }

    /** A respawn can't be cancelled, so a player with nowhere to go keeps their respawn point and is disconnected. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        HomeWorlds.Move move = decide(player, event.getRespawnLocation().getWorld().getName());
        if (move == null) return;
        Location to = spawnOf(move);
        if (to == null) {
            markLeaving(player.getUniqueId(), move);
            disconnectNextTick(player.getUniqueId());
            return;
        }
        event.setRespawnLocation(to);
        tell(player, move);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        // Next tick, so the teleport that caused this has finished before this one starts.
        host.nextTick(() -> {
            if (!player.isOnline()) return;
            HomeWorlds.Move move = decide(player, player.getWorld().getName());
            if (move == null) return;
            Location to = spawnOf(move);
            if (to == null) {
                markLeaving(player.getUniqueId(), move);
                player.kick(Component.text(SORRY));
                return;
            }
            player.teleportAsync(to).whenComplete((ok, error) -> host.nextTick(() -> {
                if (error == null && Boolean.TRUE.equals(ok)) {
                    tell(player, move);
                } else {
                    host.warn("A home-worlds move after a world change didn't go through, so the player was disconnected instead of being left there.");
                    if (player.isOnline()) player.kick(Component.text(SORRY));
                }
            }));
        });
    }
}

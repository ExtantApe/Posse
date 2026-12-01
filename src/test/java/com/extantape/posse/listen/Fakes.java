package com.extantape.posse.listen;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Made-up worlds and players that answer only what the listeners ask. Anything else fails the test. */
final class Fakes {
    private Fakes() {
    }

    static String text(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    @SuppressWarnings("unchecked")
    static <T> T proxy(Class<T> type, String label, InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(Fakes.class.getClassLoader(), new Class<?>[]{type}, (self, method, args) -> {
            switch (method.getName()) {
                case "equals" -> {
                    return self == args[0];
                }
                case "hashCode" -> {
                    return System.identityHashCode(self);
                }
                case "toString" -> {
                    return label;
                }
                default -> {
                    return handler.invoke(self, method, args);
                }
            }
        });
    }

    static World world(String name) {
        Location[] spawn = new Location[1];
        World world = proxy(World.class, name, (self, method, args) -> switch (method.getName()) {
            case "getName" -> name;
            case "getSpawnLocation" -> spawn[0].clone();
            default -> throw new UnsupportedOperationException(method.getName());
        });
        spawn[0] = new Location(world, 0, 64, 0);
        return world;
    }

    /** A made-up vehicle: all it answers is who is aboard. */
    static Entity vehicle(Entity... riders) {
        return proxy(Entity.class, "vehicle", (self, method, args) -> switch (method.getName()) {
            case "getPassengers" -> List.of(riders);
            default -> throw new UnsupportedOperationException(method.getName());
        });
    }

    /** A server with a made-up scheduler: nothing queued runs until the test says so. */
    static class Scheduler implements Eviction.Host {
        final Map<UUID, Someone> online = new HashMap<>();
        final ArrayDeque<Runnable> queued = new ArrayDeque<>();
        /** Further tries at a disconnect, kept apart so that running the queue can't loop for ever. */
        final ArrayDeque<Runnable> retries = new ArrayDeque<>();
        final List<String> warnings = new ArrayList<>();
        /** Checks on a move that may never finish, kept apart so they only run when a test lets that long pass. */
        final ArrayDeque<Runnable> timeouts = new ArrayDeque<>();
        /** Everyone who was hidden from the game, once for each time. */
        final List<String> concealed = new ArrayList<>();

        Someone add(Someone someone) {
            online.put(someone.id, someone);
            return someone;
        }

        void run() {
            while (!queued.isEmpty()) queued.poll().run();
        }

        /** Lets the wait between tries pass once. */
        void retry() {
            List<Runnable> due = new ArrayList<>(retries);
            retries.clear();
            due.forEach(Runnable::run);
        }

        /** Lets a move's time limit pass. */
        void timeOut() {
            List<Runnable> due = new ArrayList<>(timeouts);
            timeouts.clear();
            due.forEach(Runnable::run);
        }

        @Override public void conceal(Player player) {
            concealed.add(player.getName());
        }

        @Override public Player player(UUID id) {
            Someone someone = online.get(id);
            return someone == null || !someone.online ? null : someone.player;
        }

        @Override public void nextTick(Runnable task) {
            queued.add(task);
        }

        @Override public void later(Runnable task, long ticks) {
            if (ticks == HomeWorldsListener.MOVE_TIMEOUT_TICKS) timeouts.add(task);
            else (ticks == Eviction.RETRY_TICKS ? retries : queued).add(task);
        }

        @Override public void warn(String line) {
            warnings.add(line);
        }
    }

    /** A made-up player and a record of what was done to them. */
    static final class Someone {
        final UUID id;
        final String name;
        final Player player;
        World at;
        boolean online = true;
        boolean playedBefore = true;
        boolean permissionsBroken;
        /** Another plugin cancels every kick, so the player stays. */
        boolean kickCancelled;
        /** As on a real server, the kick goes through only after the call has returned. */
        boolean kickLandsLater;
        int vehiclesLeft;
        int inventoriesClosed;
        final List<String> kicks = new ArrayList<>();
        final List<String> heard = new ArrayList<>();
        final List<Location> teleports = new ArrayList<>();
        CompletableFuture<Boolean> teleport = CompletableFuture.completedFuture(true);
        /** Where a teleport really lands, if another plugin changes it; null means where it was sent. */
        World teleportLandsIn;
        final List<Entity> passengers = new ArrayList<>();
        /** The server throws instead of starting a teleport. */
        boolean teleportThrows;

        Someone(String name, World at, String... permissions) {
            this.name = name;
            this.at = at;
            this.id = UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
            Set<String> perms = Set.of(permissions);
            this.player = proxy(Player.class, name, (self, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> id;
                case "getName" -> name;
                case "getWorld" -> this.at;
                case "isOnline" -> online;
                case "hasPlayedBefore" -> playedBefore;
                case "hasPermission" -> {
                    if (permissionsBroken) throw new IllegalStateException("permissions aren't ready");
                    yield perms.contains((String) args[0]);
                }
                case "kick" -> {
                    kicks.add(text((Component) args[0]));
                    if (!kickCancelled && !kickLandsLater) online = false;
                    yield null;
                }
                case "leaveVehicle" -> {
                    vehiclesLeft++;
                    yield false;
                }
                case "closeInventory" -> {
                    inventoriesClosed++;
                    yield null;
                }
                case "sendMessage" -> {
                    heard.add(text((Component) args[0]));
                    yield null;
                }
                case "teleportAsync" -> {
                    if (teleportThrows) throw new IllegalStateException("made up");
                    Location to = (Location) args[0];
                    teleports.add(to);
                    // As on a server, one that goes through has moved them by the time the caller hears of it.
                    yield teleport.thenApply(ok -> {
                        if (ok) this.at = teleportLandsIn != null ? teleportLandsIn : to.getWorld();
                        return ok;
                    });
                }
                case "getPassengers" -> {
                    yield List.copyOf(passengers);
                }
                default -> throw new UnsupportedOperationException(method.getName());
            });
        }
    }
}

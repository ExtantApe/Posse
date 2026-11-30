package com.extantape.posse.listen;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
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
    private static <T> T proxy(Class<T> type, String label, InvocationHandler handler) {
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

    /** A made-up player and a record of what was done to them. */
    static final class Someone {
        final UUID id;
        final String name;
        final Player player;
        World at;
        boolean online = true;
        boolean playedBefore = true;
        boolean permissionsBroken;
        final List<String> kicks = new ArrayList<>();
        final List<String> heard = new ArrayList<>();
        final List<Location> teleports = new ArrayList<>();
        CompletableFuture<Boolean> teleport = CompletableFuture.completedFuture(true);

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
                    yield null;
                }
                case "sendMessage" -> {
                    heard.add(text((Component) args[0]));
                    yield null;
                }
                case "teleportAsync" -> {
                    teleports.add((Location) args[0]);
                    yield teleport;
                }
                default -> throw new UnsupportedOperationException(method.getName());
            });
        }
    }
}

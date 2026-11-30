package com.extantape.posse.rules;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Keeps players in the worlds their circles belong in (D290, 2026-11-25). Players rejoin where they logged out, so
 * this only steps in when that world isn't one their circle allows. Nothing moves unless {@code home-worlds} is set.
 * <p>
 * The rules, in order:
 * <ol>
 *   <li>A player in no circle may be in the worlds of the {@code no-circle} entry.</li>
 *   <li>A player in any circle that has no entry is never moved. That covers the visitor in both a kids' and an adults'
 *       circle, and every adult group.</li>
 *   <li>Otherwise every circle they hold has an entry, and they may be in any of those worlds.</li>
 *   <li>Anywhere else, they go to the server's lobby (D368, 2026-11-30), but only if one is named, it is in the worlds
 *       they may be in, and it is loaded.</li>
 *   <li>Fails closed: otherwise the answer is to disconnect them. No other world is ever chosen, the main world
 *       included unless it is that lobby, and they are never left where they are.</li>
 * </ol>
 */
public final class HomeWorlds {
    /** Where a group's players may be, and an optional line to tell the ones who are moved to the lobby. */
    public record Entry(Set<String> worlds, String message) {
        public Entry {
            worlds = Set.copyOf(worlds);
        }
    }

    /**
     * What happens to a player who can't stay, which picks the message: a circle's player or one in no circle goes to
     * the lobby. {@code DISCONNECT} means there is nowhere to move them.
     */
    public enum Kind { LOBBY, NO_CIRCLE, DISCONNECT }

    /**
     * What to do with a player who can't stay. {@code world} is the lobby whose spawn to use, or null when they must be
     * disconnected; {@code message} is the entry's own line, or null for the default; {@code why} says what stopped a
     * move, for the log, and is null for a move.
     */
    public record Move(String world, String message, Kind kind, String why) {
        /** There is nowhere the player may be sent, so they are disconnected. */
        public boolean disconnect() {
            return kind == Kind.DISCONNECT;
        }

        /** A move turned into a disconnect, for a lobby that stopped being loaded after the decision. */
        public Move asDisconnect() {
            return disconnect() ? this : nowhere(notLoaded(world));
        }

        private static Move nowhere(String why) {
            return new Move(null, null, Kind.DISCONNECT, why);
        }

        private static String notLoaded(String lobby) {
            return "the lobby \"" + lobby + "\" isn't loaded";
        }
    }

    /** How long a first-ever join waits before its world is checked, so first-spawn placement happens first (D297). One second. */
    public static final long FIRST_JOIN_DELAY_TICKS = 20;

    /** Ticks to wait before checking a player's world after they join: 0 for someone who has played here before. */
    public static long joinDelayTicks(boolean playedBefore) {
        return playedBefore ? 0 : FIRST_JOIN_DELAY_TICKS;
    }

    public static final HomeWorlds OFF = new HomeWorlds(Map.of(), null);

    private final Map<String, Entry> byCircle;
    private final List<String> orderedKeys;
    private final Entry noCircle;
    private final String lobby;

    /** The same, on a server that names no lobby. */
    public HomeWorlds(Map<String, Entry> inOrder, Entry noCircle) {
        this(inOrder, noCircle, "");
    }

    /**
     * @param inOrder  circle name to its entry, in config order
     * @param noCircle the entry for players with no circle, or null
     * @param lobby    the server's lobby world, or empty for none
     */
    public HomeWorlds(Map<String, Entry> inOrder, Entry noCircle, String lobby) {
        this.lobby = lobby == null ? "" : lobby;
        this.byCircle = Map.copyOf(inOrder);
        this.orderedKeys = List.copyOf(inOrder.keySet());
        this.noCircle = noCircle;
    }

    public boolean enabled() {
        return !byCircle.isEmpty() || noCircle != null;
    }

    public Map<String, Entry> byCircle() {
        return byCircle;
    }

    public Entry noCircle() {
        return noCircle;
    }

    /** The server's lobby world, or empty when none is named. */
    public String lobby() {
        return lobby;
    }

    /** The worlds players in no circle may be in. Empty when there is no no-circle entry. */
    public Set<String> noCircleWorlds() {
        return noCircle == null ? Set.of() : noCircle.worlds();
    }

    /** One line for each world named here that isn't loaded, saying what to do. Empty when it's off. */
    public List<String> problems(Predicate<String> exists) {
        List<String> out = new java.util.ArrayList<>();
        if (!enabled()) return out;
        for (String world : namedWorlds()) {
            if (exists.test(world)) continue;
            out.add(world.equals(lobby)
                    ? "home-worlds: the lobby world \"" + world + "\" doesn't exist, so anyone outside their home worlds "
                            + "is disconnected until it does."
                    : "home-worlds: the world \"" + world + "\" doesn't exist. Check its spelling, or load it.");
        }
        return out;
    }

    /** Every world named in these rules, the lobby included, for checking they exist. */
    public Set<String> namedWorlds() {
        Set<String> all = new java.util.TreeSet<>();
        for (Entry e : byCircle.values()) all.addAll(e.worlds());
        all.addAll(noCircleWorlds());
        if (enabled() && !lobby.isEmpty()) all.add(lobby);
        return all;
    }

    /**
     * Whether these rules can ever move this player: home worlds are on and either the player is in no circle and
     * there is a no-circle entry, or every circle they hold has an entry. A player in a circle with no entry, such as
     * an adult, is never moved, so there is nothing to wait for.
     */
    public boolean governs(Reach reach, Subject who) {
        if (!enabled() || reach == null || !reach.active()) return false;
        List<String> circles = reach.circlesOf(who);
        if (circles.isEmpty()) return noCircle != null;
        for (String circle : circles) if (!byCircle.containsKey(circle)) return false;
        return true;
    }

    /**
     * Whether a player has to leave a world, and what happens to them.
     *
     * @param who     the player, for their circles
     * @param atWorld the world they're in or about to be in (a respawn point, say)
     * @param exists  whether a world is loaded
     * @return a move or a disconnect, or null to leave them
     */
    public Move decide(Reach reach, Subject who, String atWorld, Predicate<String> exists) {
        if (!enabled() || reach == null || !reach.active()) return null;
        List<String> circles = reach.circlesOf(who);
        if (circles.isEmpty()) {
            if (noCircle == null) return null;
            Set<String> open = noCircleWorlds();
            if (open.contains(atWorld)) return null;
            return move(noCircle.message(), open, exists, Kind.NO_CIRCLE);
        }
        Entry first = null;
        Set<String> allowed = new java.util.HashSet<>();
        for (String circle : orderedKeys) {
            if (circles.contains(circle)) {
                Entry e = byCircle.get(circle);
                if (first == null) first = e;
                allowed.addAll(e.worlds());
            }
        }
        for (String circle : circles) if (!byCircle.containsKey(circle)) return null;
        if (first == null || allowed.contains(atWorld)) return null;
        return move(first.message(), allowed, exists, Kind.LOBBY);
    }

    /** The lobby, if one is named, the player may be there and it's loaded. Else nowhere. */
    private Move move(String message, Set<String> allowed, Predicate<String> exists, Kind kind) {
        if (lobby.isEmpty()) return Move.nowhere("no lobby-world is set");
        if (!allowed.contains(lobby)) return Move.nowhere("the lobby \"" + lobby + "\" isn't open to their group");
        if (!exists.test(lobby)) return Move.nowhere(Move.notLoaded(lobby));
        return new Move(lobby, message, kind, null);
    }
}

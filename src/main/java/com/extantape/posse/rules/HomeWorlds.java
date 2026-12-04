package com.extantape.posse.rules;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Keeps players in the worlds their circles belong in (D290, 2026-11-25). Players rejoin where they logged out, so
 * this only steps in when that world isn't one their circle allows. Nothing moves unless {@code home-worlds} is set.
 * <p>
 * Each circle's entry either lists worlds or says it has no limits (owner, 2026-11-30). The rules, in order:
 * <ol>
 *   <li>A player in any circle with no limits is never moved, whatever their other circles say.</li>
 *   <li>Otherwise they may be in any world listed by any of their circles. A circle with no usable entry adds none.</li>
 *   <li>A player whose circles add nothing, or who is in no circle, may be in the worlds of the {@code no-circle}
 *       entry. With no such entry they may only be in the lobby.</li>
 *   <li>Anywhere else, they go to the server's lobby (D368, 2026-11-30), but only if one is named, it is in the worlds
 *       they may be in, and it is loaded.</li>
 *   <li>Fails closed: otherwise the answer is to disconnect them. No other world is ever chosen, the main world
 *       included unless it is that lobby, and they are never left where they are.</li>
 * </ol>
 */
public final class HomeWorlds {
    /**
     * Where a group's players may be, and an optional line to tell the ones who are moved to the lobby. An unlimited
     * entry lists no worlds: its players are never moved.
     */
    public record Entry(Set<String> worlds, String message, boolean unlimited) {
        public Entry {
            worlds = Set.copyOf(worlds);
        }

        public Entry(Set<String> worlds, String message) {
            this(worlds, message, false);
        }

        public static Entry noLimits() {
            return new Entry(Set.of(), null, true);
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
    private final Set<String> broken;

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
        this(inOrder, noCircle, lobby, Set.of());
    }

    /** @param broken circles whose entry was written and can't be used. They add nothing, and the rules stay on. */
    public HomeWorlds(Map<String, Entry> inOrder, Entry noCircle, String lobby, Set<String> broken) {
        this.broken = Set.copyOf(broken);
        this.lobby = lobby == null ? "" : lobby;
        this.byCircle = Map.copyOf(inOrder);
        this.orderedKeys = List.copyOf(inOrder.keySet());
        this.noCircle = noCircle;
    }

    public boolean enabled() {
        return !byCircle.isEmpty() || noCircle != null || !broken.isEmpty();
    }

    /** Circles whose entry can't be used. */
    public Set<String> broken() {
        return broken;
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

    /**
     * The worlds players in no circle may be in. With no no-circle entry that is the lobby and nowhere else, or no world
     * at all when no lobby is named. Empty when home worlds is off.
     */
    public Set<String> noCircleWorlds() {
        return enabled() ? noCircleEntry().worlds() : Set.of();
    }

    /**
     * The rule for players in no circle, whether or not the config spells it out (2026-11-30). A player whose groups a
     * permissions plugin doesn't report looks the same as one in no group, so leaving the entry out must not open
     * every world to them.
     */
    private Entry noCircleEntry() {
        return noCircle != null ? noCircle : new Entry(lobby.isEmpty() ? Set.of() : Set.of(lobby), null);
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
     * Whether these rules can ever move this player: home worlds are on and none of their circles has no limits. A
     * player with an unlimited circle is never moved, so there is nothing to wait for.
     */
    public boolean governs(Reach reach, Subject who) {
        if (!enabled() || reach == null || !reach.active()) return false;
        return !unlimited(reach.circlesOf(who));
    }

    private boolean unlimited(List<String> circles) {
        for (String circle : circles) {
            Entry e = byCircle.get(circle);
            if (e != null && e.unlimited()) return true;
        }
        return false;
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
        if (unlimited(circles)) return null;
        Entry first = null;
        Set<String> allowed = new java.util.HashSet<>();
        for (String circle : orderedKeys) {
            if (circles.contains(circle)) {
                Entry e = byCircle.get(circle);
                if (e == null) continue;
                if (first == null) first = e;
                allowed.addAll(e.worlds());
            }
        }
        if (first == null) {
            Entry none = noCircleEntry();
            if (none.worlds().contains(atWorld)) return null;
            return move(none.message(), none.worlds(), exists, Kind.NO_CIRCLE);
        }
        if (allowed.contains(atWorld)) return null;
        return move(first.message(), allowed, exists, Kind.LOBBY);
    }

    /**
     * Whether someone with these permissions may be in {@code world} under these rules, for a viewer who isn't standing
     * anywhere, such as someone on the web map (K907, owner 2026-12-03). It's the answer {@link #decide} gives a player
     * standing there: yes when home worlds or circles are off, yes for anyone in an unlimited circle, and otherwise
     * only for a world one of their circles lists, or a no-circle world when their circles list none. The lobby counts
     * only where their group's list names it. Whether the world is loaded doesn't matter here. Fails closed: no world,
     * no permission check or an error is a no.
     *
     * @param has the viewer's permissions; it should answer false for anything it can't check
     */
    public boolean mayBeIn(Reach reach, Predicate<String> has, String world) {
        if (has == null || world == null || world.isEmpty()) return false;
        try {
            Subject viewer = Subject.of(new java.util.UUID(0, 0), "", world, has);
            return decide(reach, viewer, world, w -> true) == null;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** The lobby, if one is named, the player may be there and it's loaded. Else nowhere. */
    private Move move(String message, Set<String> allowed, Predicate<String> exists, Kind kind) {
        if (lobby.isEmpty()) return Move.nowhere("no lobby-world is set");
        if (!allowed.contains(lobby)) return Move.nowhere("the lobby \"" + lobby + "\" isn't open to their group");
        if (!exists.test(lobby)) return Move.nowhere(Move.notLoaded(lobby));
        return new Move(lobby, message, kind, null);
    }
}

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
 *   <li>A player in no circle may be in the worlds of the {@code no-circle} entry: its {@code worlds} list, or just its
 *       fallback when it has no list.</li>
 *   <li>A player in any circle that has no entry is never moved. That covers the visitor in both a kids' and an adults'
 *       circle, and every adult group.</li>
 *   <li>Otherwise every circle they hold has an entry, and they may be in any of those worlds.</li>
 *   <li>Anywhere else, they go to their home world: the fallback of the first of their circles that has an entry.</li>
 *   <li>When that home world isn't loaded, they go to the server's lobby, but only if one is named, it is loaded, and
 *       it is in the worlds they may be in.</li>
 *   <li>Fails closed: otherwise the answer is to disconnect them. A home world their group may not be in is also a
 *       disconnect, lobby or not. No other world stands in, the main world included unless it is that lobby, and they
 *       are never left where they are.</li>
 * </ol>
 */
public final class HomeWorlds {
    /** Where a circle's players may be, where they go otherwise, and an optional line to tell them. */
    public record Entry(Set<String> worlds, String fallback, String message) {
        public Entry {
            worlds = Set.copyOf(worlds);
        }
    }

    /**
     * Why and where a player is moved, so the right message can be used: their circle's home world, the no-circle one,
     * or the lobby. {@code DISCONNECT} means there is nowhere to move them.
     */
    public enum Kind { CIRCLE, NO_CIRCLE, LOBBY, DISCONNECT }

    /**
     * What to do with a player who can't stay. {@code world} is the world whose spawn to use, or null when they must be
     * disconnected; {@code wanted} is the fallback the config names; {@code message} is the entry's own line, or null
     * for the default.
     */
    public record Move(String world, String wanted, String message, Kind kind) {
        /** There is nowhere the player may be sent, so they are disconnected. */
        public boolean disconnect() {
            return kind == Kind.DISCONNECT;
        }

        /** The same answer turned into a disconnect, for a world that stopped existing after the decision. */
        public Move asDisconnect() {
            return new Move(null, wanted, message, Kind.DISCONNECT);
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
        if (noCircle == null) return Set.of();
        return noCircle.worlds().isEmpty() ? Set.of(noCircle.fallback()) : noCircle.worlds();
    }

    /** One line for each world named here that isn't loaded, saying what happens meanwhile. Empty when it's off. */
    public List<String> problems(Predicate<String> exists) {
        List<String> out = new java.util.ArrayList<>();
        if (!enabled()) return out;
        for (String world : namedWorlds()) {
            if (exists.test(world)) continue;
            boolean home = noCircle != null && noCircle.fallback().equals(world)
                    || byCircle.values().stream().anyMatch(e -> e.fallback().equals(world));
            boolean isLobby = world.equals(lobby);
            String effect = "";
            if (home) {
                effect = lobby.isEmpty() || isLobby
                        ? ", so players who need it are disconnected until it does"
                        : ", so players who need it go to the lobby if their group may be there, and are disconnected if not";
            } else if (isLobby) {
                effect = ", so a player whose home world can't be used is disconnected";
            }
            out.add("home-worlds: the " + (isLobby && !home ? "lobby " : "") + "world \"" + world
                    + "\" doesn't exist" + effect + ".");
        }
        return out;
    }

    /** Every world named in these rules, the lobby included, for checking they exist. */
    public Set<String> namedWorlds() {
        Set<String> all = new java.util.TreeSet<>();
        for (Entry e : byCircle.values()) {
            all.addAll(e.worlds());
            all.add(e.fallback());
        }
        if (noCircle != null) {
            all.addAll(noCircle.worlds());
            all.add(noCircle.fallback());
        }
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
     * Whether a player has to leave a world, and where to.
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
            return move(noCircle, open, exists, Kind.NO_CIRCLE);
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
        return move(first, allowed, exists, Kind.CIRCLE);
    }

    /** The home world if the player may be there and it's loaded, else the lobby on the same two terms, else nowhere. */
    private Move move(Entry entry, Set<String> allowed, Predicate<String> exists, Kind kind) {
        Move home = new Move(entry.fallback(), entry.fallback(), entry.message(), kind);
        if (!allowed.contains(entry.fallback())) return home.asDisconnect();
        if (exists.test(entry.fallback())) return home;
        if (!lobby.isEmpty() && allowed.contains(lobby) && exists.test(lobby)) {
            // The entry's own line was written for the home world, so a lobby move uses the lobby message.
            return new Move(lobby, entry.fallback(), null, Kind.LOBBY);
        }
        return home.asDisconnect();
    }
}

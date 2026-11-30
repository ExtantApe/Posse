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
 *   <li>A player in no circle goes to the {@code no-circle} fallback, unless they're already there.</li>
 *   <li>A player in any circle that has no entry is never moved. That covers the visitor in both a kids' and an adults'
 *       circle, and every adult group.</li>
 *   <li>Otherwise every circle they hold has an entry, and they may be in any of those worlds. Anywhere else, they go
 *       to the fallback of the first of their circles that has one.</li>
 *   <li>Fails closed: if that fallback world doesn't exist, the answer is to disconnect them. No other world stands in,
 *       the main world included, and they are never left where they are.</li>
 * </ol>
 */
public final class HomeWorlds {
    /** Where a circle's players may be, where they go otherwise, and an optional line to tell them. */
    public record Entry(Set<String> worlds, String fallback, String message) {
        public Entry {
            worlds = Set.copyOf(worlds);
        }
    }

    /** Why a player is moved, so the right message can be used. {@code DISCONNECT} means there is nowhere to move them. */
    public enum Kind { CIRCLE, NO_CIRCLE, DISCONNECT }

    /**
     * What to do with a player who can't stay. {@code world} is the world whose spawn to use, or null when they must be
     * disconnected; {@code wanted} is the fallback the config names; {@code message} is the entry's own line, or null
     * for the default.
     */
    public record Move(String world, String wanted, String message, Kind kind) {
        /** The fallback doesn't exist, so the player is disconnected instead of moved. */
        public boolean disconnect() {
            return kind == Kind.DISCONNECT;
        }

        /** The same answer turned into a disconnect, for a fallback that stopped existing after the decision. */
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

    /** @param byCircle circle name to its entry, in config order; @param noCircle the entry for players with no circle, or null */
    public HomeWorlds(Map<String, Entry> inOrder, Entry noCircle) {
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

    /** Every world named anywhere in the section, for checking they exist. */
    public Set<String> namedWorlds() {
        Set<String> all = new java.util.TreeSet<>();
        for (Entry e : byCircle.values()) {
            all.addAll(e.worlds());
            all.add(e.fallback());
        }
        if (noCircle != null) all.add(noCircle.fallback());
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
            if (noCircle == null || atWorld.equals(noCircle.fallback())) return null;
            return move(noCircle, exists, Kind.NO_CIRCLE);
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
        return move(first, exists, Kind.CIRCLE);
    }

    private static Move move(Entry entry, Predicate<String> exists, Kind kind) {
        Move there = new Move(entry.fallback(), entry.fallback(), entry.message(), kind);
        return exists.test(entry.fallback()) ? there : there.asDisconnect();
    }
}

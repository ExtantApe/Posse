package com.extantape.posse.api;

import org.bukkit.entity.Player;

/**
 * Posse' answer to "may A reach B?", for other plugins. Get it from Bukkit's services manager:
 * {@code Bukkit.getServicesManager().load(ReachService.class)}. Safe to call from any thread.
 * Answers follow the same rules as chat, including circles, circle-only worlds and posse.bypass, unless a method says
 * it is stricter.
 */
public interface ReachService {
    /** Whether anything {@code from} says or sends can reach {@code to}. Always true for the same player. */
    boolean mayReach(Player from, Player to);

    /** Whether the player may chat at all where they are. False in a circle-only world without a circle, or while chat is paused. */
    boolean maySpeak(Player player);

    /**
     * Whether a viewer who isn't in game, such as someone on the web map, may see {@code to}: only if they share a
     * circle (owner, 2026-11-10, D54). {@code viewerHas} answers the viewer's permissions, read while they're offline;
     * it should answer false for anything it can't check. Safe from any thread.
     */
    boolean sharesCircle(java.util.function.Predicate<String> viewerHas, Player to);

    /**
     * Whether {@code viewer} may know who {@code owner} is from something the owner left in {@code world}, such as a
     * grave's name (D231). Stricter than chat: the owner, either side's bypass, a shared circle, or both standing in
     * that world's group now. An offline owner counts only through a circle or bypass, from what Posse last saw of
     * them. False with no circles set up, for an owner Posse has never seen, or while chat is paused. Call it from
     * the main thread.
     */
    boolean mayKnow(Player viewer, java.util.UUID owner, String world);

    /**
     * Whether {@code viewer} may see something about {@code to} that only circle-mates should, such as their place on a
     * minimap: a shared circle, or either side's posse.bypass. Stricter than {@link #mayReach}: standing in the same
     * world doesn't count. True for the same player, and with no circles set up. False while Posse is paused, for
     * another player while either one is still being placed, and if Posse can't work it out. Call it from the main
     * thread. Added in 0.11.3.
     */
    boolean inSharedCircle(Player viewer, Player to);

    /**
     * Whether circles are set up and Posse is applying them: true only when Posse is running with working rules and at
     * least one circle. False with no circles, while Posse is paused or disabled, and if it can't work it out. A plugin
     * that shows players to each other, such as a minimap, should show nobody when this is false, because
     * {@link #inSharedCircle} answers true for everyone when there are no circles. Safe from any thread. Added in
     * 0.12.0.
     */
    boolean circlesSetUp();

    /**
     * Whether a viewer who isn't in game, such as someone on the web map, may see {@code world}: whether home worlds
     * would let them be there (K907, owner 2026-12-03). Unlimited circles and home worlds that are off mean yes.
     * Otherwise only a world their circles list counts, or a no-circle world when their circles list none.
     * {@code viewerHas} answers the viewer's permissions and should answer false for anything it can't check. False
     * while Posse is paused or disabled, for a missing world or permission check, and if Posse can't work it out. It
     * doesn't check the world's own access permission, such as Multiverse's: callers check that too. Safe from any
     * thread. Added in 0.13.0.
     */
    boolean mayBeIn(java.util.function.Predicate<String> viewerHas, String world);
}

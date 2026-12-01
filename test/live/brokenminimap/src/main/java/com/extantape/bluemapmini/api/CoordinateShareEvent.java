package com.extantape.bluemapmini.api;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/**
 * Test only, and broken on purpose: it has no static getHandlerList(), so the server refuses to register a listener
 * for it with an error that isn't a LinkageError. That is how home-worlds.js makes Posse's startup fail from outside.
 */
public final class CoordinateShareEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }
}

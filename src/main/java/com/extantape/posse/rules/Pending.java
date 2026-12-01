package com.extantape.posse.rules;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Players who aren't settled yet: waiting for the delayed first-join check (D297), for a home-worlds move to land, or
 * for a disconnect to happen. Until then they reach nobody and nobody reaches them: no chat, no private messages, no
 * tab entry, no join line. They aren't seen and can't act (see the Eviction listener). Fails closed. Shared by every
 * rule through {@link Subject#pending()}, and safe to read from the async chat thread.
 */
public final class Pending {
    private static final Set<UUID> WAITING = ConcurrentHashMap.newKeySet();

    private Pending() {}

    public static void begin(UUID id) {
        WAITING.add(id);
    }

    public static void end(UUID id) {
        WAITING.remove(id);
    }

    public static boolean has(UUID id) {
        return WAITING.contains(id);
    }

    public static void clear() {
        WAITING.clear();
    }
}

package com.extantape.posse.listen;

import net.kyori.adventure.text.Component;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerLoginEvent;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Refuses joins while Posse is paused because its config couldn't be read at startup. With no rules, home worlds can't
 * move anyone, so nobody may come in except players with {@code posse.bypass}. There is no setting for this, because a
 * config that can't be read couldn't turn it off or on.
 * <p>
 * This uses {@link PlayerLoginEvent}, which Paper has deprecated, because it is the join check that can ask the player
 * for a permission. Listening to it changes how Paper handles logins, so Posse registers this only while it is paused
 * and removes it after the first reload that works.
 */
@SuppressWarnings("deprecation")
public final class PausedLoginGate implements Listener {
    static final String REFUSAL = "The server's safety rules didn't load, so joining is paused. Please try again later.";
    private static final String BYPASS = "posse.bypass";
    private static final long LOG_EVERY_MILLIS = 60_000;

    private final BooleanSupplier paused;
    private final Consumer<String> log;
    private final LongSupplier clock;
    private long lastLogged;
    private boolean logged;

    public PausedLoginGate(BooleanSupplier paused, Consumer<String> log) {
        this(paused, log, System::currentTimeMillis);
    }

    PausedLoginGate(BooleanSupplier paused, Consumer<String> log, LongSupplier clock) {
        this.paused = paused;
        this.log = log;
        this.clock = clock;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onLogin(PlayerLoginEvent event) {
        // A join that something else has already refused stays refused, with its own message.
        if (!paused.getAsBoolean() || event.getResult() != PlayerLoginEvent.Result.ALLOWED) return;
        boolean bypass;
        try {
            bypass = event.getPlayer().hasPermission(BYPASS);
        } catch (RuntimeException e) {
            bypass = false;
        }
        if (bypass) return;
        event.disallow(PlayerLoginEvent.Result.KICK_OTHER, Component.text(REFUSAL));
        long now = clock.getAsLong();
        if (!logged || now - lastLogged >= LOG_EVERY_MILLIS) {
            logged = true;
            lastLogged = now;
            log.accept("A join was refused because Posse's config couldn't be read. Fix it and run posse reload from the console.");
        }
    }
}

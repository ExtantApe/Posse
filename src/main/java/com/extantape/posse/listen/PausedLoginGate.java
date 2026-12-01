package com.extantape.posse.listen;

import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerLoginEvent;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Refuses joins while Posse is paused because it couldn't load its rules at startup: a config it can't read, or a
 * startup that failed partway. With no rules, home worlds can't move anyone, so nobody may come in except players with
 * {@code posse.bypass}. There is no setting for this, because a config that can't be read couldn't turn it off or on.
 * <p>
 * The login check uses {@link PlayerLoginEvent}. Paper 26.1 to 26.3 mark it deprecated (since 1.21.6, not marked for
 * removal) and warn that listening to it makes the server create the player early. It is still the join check that can
 * ask the player for a permission: Paper's newer login check offers only the connection. Posse therefore registers this
 * at startup and removes it once startup has finished with working rules. Another plugin could allow a login again, and
 * a later Paper could stop calling the event, so the join is checked too: the player is held at once, their join line
 * is dropped, and they are disconnected.
 */
@SuppressWarnings("deprecation")
public final class PausedLoginGate implements Listener {
    static final String REFUSAL = "The server's safety rules didn't load, so joining is paused. Please try again later.";
    private static final String BYPASS = "posse.bypass";
    private static final long LOG_EVERY_MILLIS = 60_000;

    private final BooleanSupplier paused;
    private final Eviction eviction;
    private final Consumer<String> log;
    private final LongSupplier clock;
    private long lastLogged;
    private boolean logged;

    public PausedLoginGate(BooleanSupplier paused, Eviction eviction, Consumer<String> log) {
        this(paused, eviction, log, System::currentTimeMillis);
    }

    PausedLoginGate(BooleanSupplier paused, Eviction eviction, Consumer<String> log, LongSupplier clock) {
        this.paused = paused;
        this.eviction = eviction;
        this.log = log;
        this.clock = clock;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onLogin(PlayerLoginEvent event) {
        // A join that something else has already refused stays refused, with its own message.
        if (event.getResult() != PlayerLoginEvent.Result.ALLOWED || !refused(event.getPlayer())) return;
        event.disallow(PlayerLoginEvent.Result.KICK_OTHER, Component.text(REFUSAL));
        logRefusal();
    }

    /** First, so that every other join handler already sees a player who reaches nobody. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoinFirst(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (refused(player)) eviction.hold(player.getUniqueId());
    }

    /** Late, so a join line another plugin wrote is dropped too. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onJoinLast(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (!eviction.holds(player.getUniqueId()) && !refused(player)) return;
        event.joinMessage(null);
        eviction.nextTick(player.getUniqueId(), Component.text(REFUSAL));
        logRefusal();
    }

    private boolean refused(Player player) {
        return paused.getAsBoolean() && !bypasses(player);
    }

    private static boolean bypasses(Player player) {
        try {
            return player.hasPermission(BYPASS);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void logRefusal() {
        long now = clock.getAsLong();
        if (!logged || now - lastLogged >= LOG_EVERY_MILLIS) {
            logged = true;
            lastLogged = now;
            log.accept("A join was refused because Posse's safety rules aren't loaded. See the earlier errors in the log. "
                    + "Fix a config problem and run posse reload from the console. If Posse didn't start, restart the server.");
        }
    }
}

package com.extantape.posse.listen;

import net.kyori.adventure.text.Component;
import org.bukkit.event.player.PlayerLoginEvent;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** While the config couldn't be read at startup, only posse.bypass gets in. */
@SuppressWarnings("deprecation")
class PausedLoginGateTest {
    private final AtomicBoolean paused = new AtomicBoolean(true);
    private final AtomicLong clock = new AtomicLong(1_000);
    private final List<String> log = new ArrayList<>();
    private final PausedLoginGate gate = new PausedLoginGate(paused::get, log::add, clock::get);

    private PlayerLoginEvent login(Fakes.Someone s) {
        PlayerLoginEvent event = new PlayerLoginEvent(s.player, "localhost", InetAddress.getLoopbackAddress());
        gate.onLogin(event);
        return event;
    }

    private static Fakes.Someone someone(String name, String... permissions) {
        return new Fakes.Someone(name, Fakes.world("main"), permissions);
    }

    private static void assertRefused(PlayerLoginEvent event) {
        assertEquals(PlayerLoginEvent.Result.KICK_OTHER, event.getResult());
        assertEquals("The server's safety rules didn't load, so joining is paused. Please try again later.",
                Fakes.text(event.kickMessage()));
    }

    @Test
    void aPlayerWithoutTheBypassIsRefusedKindly() {
        assertRefused(login(someone("Kit", "posse.circle.kids")));
    }

    @Test
    void adminPermissionAloneDoesNotGetSomeoneIn() {
        assertRefused(login(someone("Ada", "posse.admin")));
    }

    @Test
    void theBypassGetsIn() {
        assertEquals(PlayerLoginEvent.Result.ALLOWED, login(someone("Ada", "posse.bypass")).getResult());
        assertTrue(log.isEmpty());
    }

    @Test
    void permissionsThatCannotBeReadMeanRefused() {
        Fakes.Someone ada = someone("Ada", "posse.bypass");
        ada.permissionsBroken = true;
        assertRefused(login(ada));
    }

    @Test
    void onceTheRulesLoadEveryoneGetsIn() {
        paused.set(false);
        assertEquals(PlayerLoginEvent.Result.ALLOWED, login(someone("Kit")).getResult());
    }

    @Test
    void anotherRefusalIsLeftAsItIs() {
        Fakes.Someone ada = someone("Ada", "posse.bypass");
        PlayerLoginEvent event = new PlayerLoginEvent(ada.player, "localhost", InetAddress.getLoopbackAddress());
        event.disallow(PlayerLoginEvent.Result.KICK_BANNED, Component.text("Not today."));
        gate.onLogin(event);
        assertEquals(PlayerLoginEvent.Result.KICK_BANNED, event.getResult());
        assertEquals("Not today.", Fakes.text(event.kickMessage()));
    }

    @Test
    void theLogSaysSoOnceAMinuteAndNamesNobody() {
        login(someone("Kit"));
        clock.addAndGet(59_999);
        login(someone("Sam"));
        assertEquals(1, log.size());
        clock.addAndGet(1);
        login(someone("Kit"));
        assertEquals(2, log.size());
        assertTrue(log.stream().noneMatch(line -> line.contains("Kit") || line.contains("Sam")));
    }
}

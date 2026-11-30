package com.extantape.posse.listen;

import com.extantape.posse.rules.Pending;
import net.kyori.adventure.text.Component;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerLoginEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** While Posse's rules aren't loaded, only posse.bypass gets in. */
@SuppressWarnings("deprecation")
class PausedLoginGateTest {
    private final AtomicBoolean paused = new AtomicBoolean(true);
    private final AtomicLong clock = new AtomicLong(1_000);
    private final List<String> log = new ArrayList<>();
    private final Fakes.Scheduler server = new Fakes.Scheduler();
    private final Eviction eviction = new Eviction(server);
    private final PausedLoginGate gate = new PausedLoginGate(paused::get, eviction, log::add, clock::get);

    @AfterEach
    void forget() {
        Pending.clear();
    }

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

    private static String refusalText() {
        return "The server's safety rules didn't load, so joining is paused. Please try again later.";
    }

    private PlayerJoinEvent joinAnyway(Fakes.Someone s) {
        server.add(s);
        PlayerJoinEvent event = new PlayerJoinEvent(s.player, Component.text("joined"));
        gate.onJoinFirst(event);
        gate.onJoinLast(event);
        return event;
    }

    @Test
    void aJoinThatGotPastTheLoginCheckIsHeldSilencedAndDisconnected() {
        Fakes.Someone kit = someone("Kit", "posse.circle.kids");
        PlayerJoinEvent event = joinAnyway(kit);
        assertNull(event.joinMessage());
        assertTrue(eviction.holds(kit.id));
        assertTrue(Pending.has(kit.id));
        assertTrue(kit.kicks.isEmpty(), "not from inside the join event");
        server.run();
        assertEquals(List.of(refusalText()), kit.kicks);
        assertEquals(1, log.size());
    }

    @Test
    void aJoinKickThatIsCancelledIsTriedAgainWhileTheyStayHeld() {
        Fakes.Someone kit = someone("Kit");
        kit.kickCancelled = true;
        joinAnyway(kit);
        server.run();
        server.retry();
        assertEquals(2, kit.kicks.size());
        assertTrue(eviction.holds(kit.id));
        assertEquals(1, server.warnings.size());
    }

    @Test
    void theBypassJoinsAsUsual() {
        Fakes.Someone ada = someone("Ada", "posse.bypass");
        PlayerJoinEvent event = joinAnyway(ada);
        assertNotNull(event.joinMessage());
        assertFalse(eviction.holds(ada.id));
        server.run();
        assertTrue(ada.kicks.isEmpty());
    }

    @Test
    void aJoinWithUnreadablePermissionsIsRefused() {
        Fakes.Someone ada = someone("Ada", "posse.bypass");
        ada.permissionsBroken = true;
        joinAnyway(ada);
        assertTrue(eviction.holds(ada.id));
    }

    @Test
    void onceTheRulesLoadAJoinIsLeftAlone() {
        paused.set(false);
        Fakes.Someone kit = someone("Kit");
        assertNotNull(joinAnyway(kit).joinMessage());
        assertFalse(eviction.holds(kit.id));
    }

    @Test
    void theChecksHaveTheLastWordAndTheHoldComesFirst() throws Exception {
        assertEquals(EventPriority.HIGHEST, priority("onLogin", PlayerLoginEvent.class));
        assertEquals(EventPriority.LOWEST, priority("onJoinFirst", PlayerJoinEvent.class));
        assertEquals(EventPriority.HIGHEST, priority("onJoinLast", PlayerJoinEvent.class));
    }

    private static EventPriority priority(String method, Class<?> event) throws NoSuchMethodException {
        return PausedLoginGate.class.getMethod(method, event).getAnnotation(EventHandler.class).priority();
    }
}

package ddsmanager.service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.format.NamedTextColor;
import org.junit.jupiter.api.Test;

import static ddsmanager.service.ServerLifecycleService.State.*;
import static org.junit.jupiter.api.Assertions.*;

class ServerLifecycleServiceTest {
    @Test void heartbeatAndEventShareOneOfflineTransition() {
        Map<String, ServerLifecycleService.State> states = new ConcurrentHashMap<>();
        states.put("mirror", ONLINE);
        assertTrue(ServerLifecycleService.transition(states, "mirror", STOPPING));
        assertTrue(ServerLifecycleService.transition(states, "mirror", OFFLINE));
        assertFalse(ServerLifecycleService.transition(states, "mirror", OFFLINE));
        assertTrue(ServerLifecycleService.transition(states, "mirror", STARTING));
        assertTrue(ServerLifecycleService.transition(states, "mirror", ONLINE));
        assertFalse(ServerLifecycleService.transition(states, "mirror", ONLINE));
        assertTrue(ServerLifecycleService.transition(states, "mirror", OFFLINE));
    }

    @Test void failedStateIsDistinctFromOfflineAndDeduplicated() {
        Map<String, ServerLifecycleService.State> states = new ConcurrentHashMap<>();
        states.put("mirror", OFFLINE);
        assertTrue(ServerLifecycleService.transition(states, "mirror", FAILED));
        assertFalse(ServerLifecycleService.transition(states, "mirror", FAILED));
    }

    @Test void initiatingPlayerReceivesOneNoticeAndNotAnotherCopyOnFailure() {
        assertTrue(ServerLifecycleService.shouldNotify(true, true, false, false));
        assertTrue(ServerLifecycleService.shouldNotify(true, true, true, false));
        assertFalse(ServerLifecycleService.shouldNotify(true, false, false, true));
        assertTrue(ServerLifecycleService.shouldNotify(false, false, false, false));
        assertFalse(ServerLifecycleService.shouldNotify(false, false, true, false));
        assertTrue(ServerLifecycleService.shouldNotify(false, false, true, true));
    }

    @Test void statusColorsEmphasizeOnlyRelevantInformation() {
        assertEquals(NamedTextColor.GREEN, ServerLifecycleService.statusColor("online"));
        assertEquals(NamedTextColor.YELLOW, ServerLifecycleService.statusColor("pending-stop"));
        assertEquals(NamedTextColor.GOLD, ServerLifecycleService.statusColor("stopping"));
        assertEquals(NamedTextColor.RED, ServerLifecycleService.statusColor("failed"));
        assertEquals(NamedTextColor.GRAY, ServerLifecycleService.statusColor("unmanaged"));
    }
}

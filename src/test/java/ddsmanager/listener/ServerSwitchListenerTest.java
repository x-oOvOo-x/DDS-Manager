package ddsmanager.listener;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class ServerSwitchListenerTest {
    @Test
    void onlyActualServerSwitchesProduceArrowNotifications() {
        assertTrue(ServerSwitchListener.shouldBroadcastSwitch(true, true, "survival", "creative"));

        assertFalse(ServerSwitchListener.shouldBroadcastSwitch(true, true, "", "survival"),
                "initial connection must not produce a DM join notice");
        assertFalse(ServerSwitchListener.shouldBroadcastSwitch(true, true, "survival", ""),
                "missing destination must not produce a switch notice");
        assertFalse(ServerSwitchListener.shouldBroadcastSwitch(true, true, "survival", "SURVIVAL"),
                "same server must not produce a switch notice");
        assertFalse(ServerSwitchListener.shouldBroadcastSwitch(false, true, "survival", "creative"),
                "the legacy master toggle must still disable DM presence notices");
        assertFalse(ServerSwitchListener.shouldBroadcastSwitch(true, false, "survival", "creative"),
                "showServerSwitches must still control arrow notices");
        assertFalse(ServerSwitchListener.shouldBroadcastSwitch(true, true, null, "creative"),
                "unknown source must not produce a switch notice");
    }
}

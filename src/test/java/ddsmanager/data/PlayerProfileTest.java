package ddsmanager.data;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class PlayerProfileTest {
    @Test void mentionSettingsSurviveSnapshotsAndLegacyJson() {
        var gson = new com.google.gson.Gson();
        PlayerProfile old = gson.fromJson("{\"username\":\"Steve\"}", PlayerProfile.class);
        assertTrue(old.mentionEnabled); assertTrue(old.mentionSound); assertTrue(old.mentionTitle);
        old.mentionEnabled = false; old.mentionSound = false; old.mentionTitle = false;
        PlayerProfile loaded = gson.fromJson(gson.toJson(old.snapshot()), PlayerProfile.class);
        assertFalse(loaded.mentionEnabled); assertFalse(loaded.mentionSound); assertFalse(loaded.mentionTitle);
    }
    @Test void profileNormalizationKeepsIdentityAndChannelValid() {
        PlayerProfile p = new PlayerProfile(); p.username = ""; p.uuid = " 1234 "; p.channel = "invalid"; p.normalize("Steve", "global");
        assertEquals(3, p.schemaVersion); assertEquals("Steve", p.username); assertEquals("1234", p.uuid); assertEquals("local", p.channel);
    }
}

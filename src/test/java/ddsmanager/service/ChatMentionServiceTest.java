package ddsmanager.service;

import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class ChatMentionServiceTest {
    @Test void parsesCompleteNamesAndPromotesUrgent() {
        assertEquals(Map.of("steve", true, "alex", false, "steve123", false),
                ChatMentionService.parse("@Steve @Alex，@@sTEVE @Steve123 @@@ignored abc@no.com @all @everyone"));
        assertTrue(ChatMentionService.parse("@abcdefghijklmnopq").isEmpty());
        assertTrue(ChatMentionService.parse("@@@Steve").isEmpty());
    }
    @Test void respectsExistingChatScope() {
        assertTrue(ChatMentionService.visible("a", "A", "local", "local", false));
        assertTrue(ChatMentionService.visible("a", "b", "global", "global", true));
        assertFalse(ChatMentionService.visible("a", "b", "global", "local", true));
        assertFalse(ChatMentionService.visible("a", "b", "local", "global", true));
        assertFalse(ChatMentionService.visible("a", "b", "global", "global", false));
        assertFalse(ChatMentionService.visible(null, "b", "global", "global", true));
    }
    @Test void previewRemovesOwnMentionAndTruncatesByCodePoint() {
        assertEquals("hello @Alex", ChatMentionService.preview("@@sTeVe hello @Alex", "Steve"));
        assertEquals("😀".repeat(32) + "…", ChatMentionService.preview("@Steve " + "😀".repeat(40), "Steve"));
    }
}

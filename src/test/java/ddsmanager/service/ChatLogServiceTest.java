package ddsmanager.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

class ChatLogServiceTest {
    @TempDir Path directory;

    @Test
    void writesReadableTimestampMatchingLogDate() throws Exception {
        try (var service = new ChatLogService(directory, LoggerFactory.getLogger(ChatLogServiceTest.class))) {
            service.append("NP-Survival", "player", "global", "hello");
        }
        Path log;
        try (var files = Files.list(directory.resolve("logs"))) {
            log = files.findFirst().orElseThrow();
        }
        String line = Files.readString(log);
        assertTrue(line.matches("\\[\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\] \\[NP-Survival\\] \\[global\\] <player> hello\\R"));
        var timestamp = LocalDateTime.parse(line.substring(1, 20),
                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT));
        assertEquals("chat-" + timestamp.toLocalDate() + ".log", log.getFileName().toString());
    }
}

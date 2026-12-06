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

class AuditLogServiceTest {
    @TempDir Path directory;

    @Test
    void preservesAuditFieldsAndReadableTimestamp() throws Exception {
        try (var service = new AuditLogService(directory, LoggerFactory.getLogger(AuditLogServiceTest.class))) {
            service.recordSystem("RELOAD", "test");
        }
        Path log;
        try (var files = Files.list(directory.resolve("logs"))) {
            log = files.findFirst().orElseThrow();
        }
        String[] fields = Files.readString(log).stripTrailing().split("\\t", -1);
        assertEquals(4, fields.length);
        assertTrue(fields[0].matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}"));
        var timestamp = LocalDateTime.parse(fields[0],
                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT));
        assertEquals("audit-" + timestamp.toLocalDate() + ".log", log.getFileName().toString());
        assertEquals("SYSTEM", fields[1]);
        assertEquals("RELOAD", fields[2]);
        assertEquals("test", fields[3]);
    }
}

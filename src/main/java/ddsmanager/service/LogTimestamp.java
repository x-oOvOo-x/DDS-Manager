package ddsmanager.service;

import java.time.format.DateTimeFormatter;
import java.util.Locale;

final class LogTimestamp {
    static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT);

    private LogTimestamp() {}
}

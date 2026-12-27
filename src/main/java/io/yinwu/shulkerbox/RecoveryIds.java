package io.yinwu.shulkerbox;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

final class RecoveryIds {

    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private RecoveryIds() {
    }

    static String create(ZoneId zoneId) {
        String time = LocalDateTime.now(zoneId).format(FORMATTER);
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 4);
        return "R-" + time + "-" + suffix;
    }
}

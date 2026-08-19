package com.platform.ticket.util;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ThreadLocalRandom;

public final class TicketNoGenerator {
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyyMMdd");

    private TicketNoGenerator() {}

    public static String generate() {
        String date = LocalDateTime.now().format(FMT);
        int rand = ThreadLocalRandom.current().nextInt(1000, 9999);
        return "T" + date + rand;
    }
}

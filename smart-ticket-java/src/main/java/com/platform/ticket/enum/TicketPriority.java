package com.platform.ticket.enums;

import lombok.Getter;
import java.time.Duration;

@Getter
public enum TicketPriority {
    HIGH(4, Duration.ofHours(4)),
    MEDIUM(8, Duration.ofHours(8)),
    LOW(24, Duration.ofHours(24));

    private final int level;
    private final Duration sla;
    TicketPriority(int level, Duration sla) { this.level = level; this.sla = sla; }
}

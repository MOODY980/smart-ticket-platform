package com.platform.ticket.enums;

import lombok.Getter;

@Getter
public enum TicketStatus {
    NEW("新建"),
    ASSIGNED("已分派"),
    REASSIGNED("已转派"),
    PROCESSING("处理中"),
    CLOSED("已关闭");

    private final String desc;
    TicketStatus(String desc) { this.desc = desc; }

    public boolean canTransitionTo(TicketStatus target) {
        return switch (this) {
            case NEW        -> target == ASSIGNED || target == CLOSED;
            case ASSIGNED   -> target == REASSIGNED || target == PROCESSING || target == CLOSED;
            case REASSIGNED -> target == PROCESSING || target == REASSIGNED || target == CLOSED;
            case PROCESSING -> target == REASSIGNED || target == CLOSED;
            case CLOSED     -> false;
        };
    }
}

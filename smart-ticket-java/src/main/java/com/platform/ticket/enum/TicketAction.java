package com.platform.ticket.enums;

import lombok.Getter;

@Getter
public enum TicketAction {
    CREATE("创建"),
    ASSIGN("分派"),
    REASSIGN("转派"),
    PROCESS("开始处理"),
    CLOSE("关闭");

    private final String desc;
    TicketAction(String desc) { this.desc = desc; }
}

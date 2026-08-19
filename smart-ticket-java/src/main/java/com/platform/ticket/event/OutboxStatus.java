package com.platform.ticket.event;

/**
 * Outbox 投递状态机.
 *
 * pending   - 已写入 outbox_event, 等待 Relay 投递
 * published - 已成功发送到 RabbitMQ (publisher confirm 收到 ack)
 * failed    - 达到最大重试次数, 等待人工介入
 */
public enum OutboxStatus {
    PENDING(0),
    PUBLISHED(1),
    FAILED(2);

    private final int code;

    OutboxStatus(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    public static OutboxStatus of(int code) {
        for (OutboxStatus s : values()) {
            if (s.code == code) return s;
        }
        return PENDING;
    }
}
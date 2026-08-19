package com.platform.ticket.event;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Data
@Configuration
@ConfigurationProperties(prefix = "outbox.relay")
public class OutboxRelayProperties {

    /** 是否启用 OutboxRelay 定时任务 */
    private boolean enabled = true;

    /** 轮询间隔 (ms) */
    private long pollIntervalMs = 5000L;

    /** 每批最多拉取多少条 outbox 记录 */
    private int batchSize = 100;

    /** 最大重试次数 (超过则标记为 failed) */
    private int maxAttempts = 10;

    /** 退避基数 (秒), next_attempt_at = now + base * 2^attempts */
    private long baseBackoffSeconds = 5L;
}
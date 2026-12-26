package com.bifos.assistant.mcp.toollist.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * MCP 연결에 도구 목록이 바뀌었다고 알리는 일의 설정이다.
 *
 * @param refreshWait 알린 뒤 이 시간 안에 온 {@code tools/list} 를 알림의 답으로 본다. 안 오면 알림이 사라진 것으로 보고 다시 알린다
 * @param maxRemembered 기억하는 연결 수의 상한
 */
@Validated
@ConfigurationProperties(prefix = "assistant.mcp-tool-list")
public record McpToolListProperties(Duration refreshWait, int maxRemembered) {

    /** Hermes 가 쉬는 연결에 {@code tools/list} 를 보내는 기본 간격이다. Hermes 가 정한 값이라 설정으로 두지 않는다. */
    private static final Duration HERMES_KEEPALIVE = Duration.ofSeconds(180);


    /**
     * 값이 범위를 벗어나면 기동을 멈춘다. 기다리는 시간이 keepalive 간격 이상이면 알림이 사라진 뒤 처음 오는 keepalive 를 알림의 답으로 잘못 보고, 다시 알리지
     * 않는다.
     */
    public McpToolListProperties {
        if (refreshWait == null || !refreshWait.isPositive() || refreshWait.compareTo(HERMES_KEEPALIVE) >= 0) {
            throw new IllegalStateException(
                "assistant.mcp-tool-list.refresh-wait must be positive and shorter than " + HERMES_KEEPALIVE + ": " + refreshWait);
        }
        if (maxRemembered < 1) {
            throw new IllegalStateException("assistant.mcp-tool-list.max-remembered must be at least 1: " + maxRemembered);
        }
    }
}

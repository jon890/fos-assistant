package com.bifos.assistant.task.application.dto;

import java.time.Instant;
import java.util.List;

/**
 * 사용자의 아침 브리핑 설정이다.
 *
 * @param time {@code HH:mm}
 * @param nextFireAt 다음 예정 시각. 꺼졌으면 null
 */
public record BriefingSetting(boolean enabled, String time, Instant nextFireAt,
    List<Connector> connectors) {

    public BriefingSetting(boolean enabled, String time, Instant nextFireAt) {
        this(enabled, time, nextFireAt, null);
    }


    public record Connector(String connectorId, String title, String lineSummary, boolean enabled) {
    }
}

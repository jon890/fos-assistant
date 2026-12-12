package com.bifos.assistant.task.application.dto;

import java.time.Instant;
import java.util.List;

/**
 * 사용자의 아침 브리핑 설정이다.
 *
 * @param time {@code HH:mm}
 * @param nextFireAt 다음 예정 시각. 꺼졌으면 null
 * @param instruction 브리핑 전체 지침. 비었거나 풀지 못했으면 null
 */
public record BriefingSetting(boolean enabled, String time, Instant nextFireAt, String instruction,
    List<Connector> connectors) {

    public BriefingSetting(boolean enabled, String time, Instant nextFireAt, String instruction) {
        this(enabled, time, nextFireAt, instruction, null);
    }


    /**
     * 브리핑에 넣을 수 있는 연결 하나다.
     *
     * @param instruction 그 서비스의 지침. 없으면 빈 글이고, 지침 칸을 풀지 못했으면 null
     */
    public record Connector(String connectorId, String title, String lineSummary, boolean enabled, String instruction) {
    }
}

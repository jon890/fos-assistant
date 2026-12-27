package com.bifos.assistant.task.application.dto;

import java.time.Instant;
import java.util.List;

/**
 * 사용자의 아침 브리핑 설정이다.
 *
 * @param time {@code HH:mm}
 * @param nextFireAt 다음 예정 시각. 꺼졌으면 null
 * @param instruction 브리핑 전체 지침. 비었거나 풀지 못했으면 null
 * @param webServices 브리핑이 내 브라우저로 읽는 웹 서비스. 더한 순서이고 저장된 칸을 풀지 못했으면 null
 */
public record BriefingSetting(boolean enabled, String time, Instant nextFireAt, String instruction,
    List<Connector> connectors, List<WebService> webServices) {

    public BriefingSetting(boolean enabled, String time, Instant nextFireAt, String instruction) {
        this(enabled, time, nextFireAt, instruction, null, null);
    }


    /**
     * 브리핑이 읽는 웹 서비스 하나다.
     *
     * @param read 사용자가 쓴 「무엇을 읽을지」
     * @param loginRequired 마지막 읽기에서 로그인이 풀려 사람이 로그인해야 하는가
     */
    public record WebService(String id, String name, String url, String read, boolean enabled, boolean loginRequired) {
    }

    /**
     * 브리핑에 넣을 수 있는 연결 하나다.
     *
     * @param instruction 그 서비스의 지침. 없으면 빈 글이고, 지침 칸을 풀지 못했으면 null
     * @param reconnectRequired 권한이 만료돼 다시 연결할 때까지 브리핑이 읽지 못하는가
     */
    public record Connector(String connectorId, String title, String lineSummary, boolean enabled, String instruction,
        boolean reconnectRequired) {
    }
}

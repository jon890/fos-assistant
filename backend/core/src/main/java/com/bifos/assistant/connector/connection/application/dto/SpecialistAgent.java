package com.bifos.assistant.connector.connection.application.dto;

import java.util.List;

/**
 * 전문 에이전트를 만든 결과다(docs/features/agent/agent-team/design.md 의 「PR3 마법사」).
 *
 * @param connection 새 에이전트에서 본 그 연결. 붙인 직후라 대개 {@code PENDING} 이다
 * @param detachedFrom 그 연결을 뗀 다른 에이전트들. 떼지 않았으면 빈 목록
 * @param shellEnabled 셸이 필요한 플러그인이라 만들면서 셸 도구를 실제로 켰다(ADR-20261201 / specialist-sandbox). 대화의 붙이기 도구 결과가
 * 이 사실을 알린다
 */
public record SpecialistAgent(
    String agentCode, String agentName, AgentConnectionView connection, List<BoundAgentSummary> detachedFrom,
    boolean shellEnabled) {

    public SpecialistAgent {
        detachedFrom = List.copyOf(detachedFrom);
    }


    /** 셸을 켜지 않은 결과다. */
    public SpecialistAgent(
        String agentCode, String agentName, AgentConnectionView connection, List<BoundAgentSummary> detachedFrom) {
        this(agentCode, agentName, connection, detachedFrom, false);
    }
}

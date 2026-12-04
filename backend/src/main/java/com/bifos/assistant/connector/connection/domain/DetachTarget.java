package com.bifos.assistant.connector.connection.domain;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;

/**
 * 사용자 정리가 profile 에서 뗄 바인딩 하나다(ADR-20261101 / user-purge).
 *
 * <p>엔티티를 읽지 않고 뗄 때 필요한 값만 둔다. 정리는 연결의 칸 값을 풀 필요가 없고, 풀지 못하는 줄이 있어도 정리가 멈추지 않아야 한다.
 *
 * @param bindingId 바인딩 번호
 * @param profile 바인딩한 에이전트의 Hermes profile
 * @param connectorId 연결의 플러그인 ID
 * @param agentId 바인딩한 에이전트 번호
 * @param ownerUserId 에이전트의 주인 번호
 * @param visibility 에이전트의 공개 범위
 */
public record DetachTarget(
    Long bindingId, String profile, String connectorId, Long agentId, Long ownerUserId, AgentVisibility visibility) {

    public String sandboxOwner() {
        return Agent.sandboxOwner(agentId, ownerUserId, visibility);
    }
}

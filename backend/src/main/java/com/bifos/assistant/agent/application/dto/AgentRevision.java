package com.bifos.assistant.agent.application.dto;

import com.bifos.assistant.agent.domain.type.AgentVisibility;

/**
 * 에이전트의 접근 범위와 Hermes 주소를 고칠 때 기능 서비스가 받는 값이다.
 *
 * <p>주인을 바꾸는 필드는 없다(ADR-20261205 / no-owner-change). {@code adminId} 와 {@code evaluationUserId} 는
 * 런타임을 바꿀 수 있는 에이전트인지 볼 때 쓰는 번호이고, 비어 있을 수 있다.
 *
 * @param apiBaseUrl 새 Hermes API 주소. 비어 있으면 지금 값을 그대로 둔다
 * @param proactiveCheckWritesAllowed 먼저 살펴보기에 쓰기 도구를 허용할지의 새 값. 비어 있으면 지금 값을 그대로 둔다(ADR-082)
 * @param runtime 새 런타임의 이름. 비어 있으면 지금 값을 그대로 둔다
 */
public record AgentRevision(
    Boolean enabled,
    AgentVisibility visibility,
    String apiBaseUrl,
    Boolean proactiveCheckWritesAllowed,
    String runtime,
    Long adminId,
    Long evaluationUserId) {
}

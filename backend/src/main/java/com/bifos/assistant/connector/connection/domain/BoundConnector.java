package com.bifos.assistant.connector.connection.domain;

/**
 * 에이전트에 붙은 바인딩 하나가 가리키는 플러그인이다. 상태와 상관없이 모든 바인딩을 센다.
 *
 * <p>플러그인이 카탈로그에서 빠져 쓸 수 없게 된 에이전트를 찾을 때 쓴다(docs/features/agent/agent-team/README.md 「플러그인이 없어진 에이전트」).
 *
 * @param agentId 바인딩의 에이전트 번호
 * @param connectorId 연결의 플러그인 id
 */
public record BoundConnector(Long agentId, String connectorId) {
}

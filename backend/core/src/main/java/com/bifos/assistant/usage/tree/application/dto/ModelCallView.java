package com.bifos.assistant.usage.tree.application.dto;

import java.time.Instant;

/**
 * 관리자 실행 트리의 노드에 싣는 모델 호출 하나다(docs/features/agent/run-trace/spec.md REQ9). 숫자와 session 만 있고 본문은 없다.
 *
 * @param sessionId 모델을 부른 실제 Hermes session
 * @param child 이 실행이 만든 Hermes 내장 하위 에이전트의 호출인가
 * @param subagentName 하위 에이전트의 이름. 루트의 호출이거나 이름을 모르면 null 이고 화면은 session 앞부분을 쓴다
 * @param endedAt 호출이 끝난 시각. 끝을 모르면 시작 시각
 * @param durationMs 걸린 시간. 모르면 null
 * @param inputTokens 캐시를 더한 전체 입력 토큰. 모르면 null
 * @param cacheReadTokens 캐시 읽기 토큰. 모르면 null
 * @param outputTokens 출력 토큰. 모르면 null
 */
public record ModelCallView(
    String sessionId,
    boolean child,
    String subagentName,
    Instant endedAt,
    Long durationMs,
    Long inputTokens,
    Long cacheReadTokens,
    Long outputTokens) {
}

package com.bifos.assistant.usage.execution.domain;

import java.time.Instant;

/**
 * profile 플러그인이 보낸 모델 왕복이나 턴 종료 표식 하나에서 실행 사건 줄에 적을 값이다(hermes/plugins/fos-ctx/README.md 「모델 왕복을 보낸다」).
 *
 * @param sessionId 모델을 부른 실제 Hermes session. 최상위 턴은 루트와 같다
 * @param turnKey Hermes 턴 ID 의 SHA-256 소문자 16진수
 * @param requestKey Hermes 요청 ID 의 SHA-256 소문자 16진수. 종료 표식은 null 이다
 * @param turnEnd 턴 종료 표식인가
 * @param callSequence 턴 안의 왕복 순번. 종료 표식은 null 이다
 * @param expected 종료 표식이 알린 고유 응답 수. 왕복은 null 이다
 * @param durationMs 왕복에 걸린 시간. 모르면 null
 * @param inputTokens 캐시 버킷까지 더한 전체 입력 토큰. 모르면 null
 * @param outputTokens 출력 토큰. 모르면 null
 * @param cacheReadTokens 캐시 읽기 토큰. 모르면 null
 * @param extras 따로 된 칸이 없는 토큰과 도구 설명 읽기 수. 종료 표식은 모두 모름이다
 * @param occurredAt 왕복이 끝난 시각. 종료 표식과 끝을 모르는 왕복은 시작 시각
 */
public record ModelTraceFacts(
    String sessionId,
    String turnKey,
    String requestKey,
    boolean turnEnd,
    Integer callSequence,
    Integer expected,
    Long durationMs,
    Long inputTokens,
    Long outputTokens,
    Long cacheReadTokens,
    ModelCallExtras extras,
    Instant occurredAt) {

    /** 같은 기록인지 가리는 요청 키다. 종료 표식은 {@link ExecutionEvent#MODEL_TURN_END_KEY} 다. */
    public String dedupeKey() {
        return turnEnd ? ExecutionEvent.MODEL_TURN_END_KEY : requestKey;
    }
}

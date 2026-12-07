package com.bifos.assistant.usage.execution.application.dto;

import java.util.List;

/**
 * 실행 하나에서 Hermes session 하나가 보고한 모델 왕복과 그 완전성이다.
 *
 * @param sessionId 모델을 부른 실제 session
 * @param child 등록된 Hermes 하위 에이전트 session 인가. 거짓이면 실행의 루트 session 이다
 * @param calls 중복을 뺀 왕복. 끝난 시각 순이다
 * @param expected 종료 표식이 알린 고유 응답 수의 합. 종료 표식을 받지 못한 턴이 있으면 null 이다(모름)
 * @param complete 모든 턴의 종료 표식을 받았고 턴마다 1부터 예상 수까지의 왕복이 빠짐없이 있는가. 종료 표식이 명시한 0 도 완전하다
 */
public record ModelSessionTrace(String sessionId, boolean child, List<ModelRoundTrip> calls, Integer expected,
    boolean complete) {
}

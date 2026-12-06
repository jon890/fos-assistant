package com.bifos.assistant.connector.handoff.application.dto;

/**
 * 큰 작업 카드 줄 하나의 결과다. 줄을 펼치면 화면이 결과 글을 읽는다(docs/features/agent/multi-task-card/design.md 의 「작업 과정과 조작 수」).
 *
 * @param status 하위 작업의 저장 상태 이름이다. 화면의 줄 상태는 카드 응답이 준다
 * @param text 결과 글. 맡은 에이전트가 쓴 글이라 화면은 바깥 글로 그린다. 비밀값 규칙과 개인 식별 값 형식에 걸린 부분은 가린다. 결과가 없으면 null 이다
 */
public record SubtaskResultView(Long subtaskId, String status, String text) {
}

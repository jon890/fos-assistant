package com.bifos.assistant.usage.execution.application.dto;

/**
 * 하위 작업의 작업 과정 한 줄이다. 그 하위 작업의 실행(손자 포함)이 마친 도구 호출 하나다(docs/features/agent/multi-task-card/design.md 의 「작업 과정과
 * 조작 수」).
 *
 * @param toolName 도구의 등록 이름. 다리 도구 줄은 실제로 부른 도구의 이름이다. 화면이 지금 문구를 고른다
 * @param connector 플러그인 도구면 서비스 이름과 도구 제목이다. 아니면 null 이다
 * @param purpose 맡은 에이전트가 적은 조작 목적. 가린 글이고, 적지 않았거나 플러그인 도구면 null 이다. 모델이 쓴 글이라 화면은 평문으로만 그린다
 * @param detail 도구 줄의 덧붙임(검색어, 읽은 사이트 이름 등). 비서가 한 일의 줄과 같은 규칙으로 고르고 개인 식별 값 형식을 가린다. 없으면 null 이다
 * @param durationMs 도구가 걸린 시간이다. 모르면 null 이다
 * @param failed 도구가 실패했으면 참이다
 * @param blocked Control Plane 이 막아 실행하지 않았으면 참이다
 */
public record SubtaskStepView(
    String toolName,
    ConnectorToolName connector,
    String purpose,
    String detail,
    Long durationMs,
    boolean failed,
    boolean blocked) {
}

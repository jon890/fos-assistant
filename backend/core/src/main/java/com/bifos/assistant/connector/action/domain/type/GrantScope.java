package com.bifos.assistant.connector.action.domain.type;

/**
 * 승인 줄이 승인하면서 함께 준 허락의 범위다(ADR-20261202 / table-drop-steps). 한 승인은 이 가운데 하나만 준다.
 *
 * <p>저장하는 글자 그대로다. 값을 바꾸면 마이그레이션과 {@code data-schema.md} 를 함께 고친다.
 */
public enum GrantScope {
    /** 그 사용자의 그 플러그인 그 도구에 통하는 상시 허락이다(ADR-050). */
    TOOL,
    /** 그 대화의 그 에이전트 실행에서만 그 도구에 통하는 대화 허락이다(ADR-20261012 / conversation-grant). */
    CONVERSATION,
    /** 그 예약 작업의 기본 비서 실행에서 예약 작업에 열린 도구 모두에 통하는 24시간 허용이다. 하위 실행과 다른 예약 작업에는 통하지 않는다. */
    SCHEDULED_TASK
}

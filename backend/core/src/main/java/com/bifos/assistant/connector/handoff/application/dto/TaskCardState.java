package com.bifos.assistant.connector.handoff.application.dto;

/** 맡긴 일 카드의 상태다. 겹치면 확인 필요, 진행 중, 끝 상태 순으로 앞선다. */
public enum TaskCardState {
    NEEDS_ACTION,
    RUNNING,
    SUCCEEDED,
    FAILED,
    STOPPED,
    /**
     * 시작하지 않은 계획 카드다(접힌 것 포함). 계획의 상태는 카드의 {@code plan} 칸이 갖는다. 할 일 셈과 완료한 일 목록이 계획을 세지 않게 다섯 값과 따로 둔다
     * (docs/features/agent/plan-preview/design.md 의 DECISION7).
     */
    PLAN
}

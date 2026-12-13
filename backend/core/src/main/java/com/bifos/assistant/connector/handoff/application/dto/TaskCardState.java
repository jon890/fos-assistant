package com.bifos.assistant.connector.handoff.application.dto;

/** 맡긴 일 카드의 상태다. 겹치면 확인 필요, 진행 중, 끝 상태 순으로 앞선다. */
public enum TaskCardState {
    NEEDS_ACTION,
    RUNNING,
    SUCCEEDED,
    FAILED,
    STOPPED,
    /**
     * 시간이 지났다. 확인 필요와 진행 중인 줄이 없고 시간 지남 줄이 있다. 위 막대의 셈에 들지 않는다
     * (docs/features/agent/multi-task-card/design.md 의 「플러그인 카드 기다림과 단계 보기(2026-12-07)」).
     */
    TIMED_OUT,
    /**
     * 시작하지 않은 계획 카드다(접힌 것 포함). 계획의 상태는 카드의 {@code plan} 칸이 갖는다. 할 일 셈과 완료한 일 목록이 계획을 세지 않게 다섯 값과 따로 둔다
     * (docs/features/agent/plan-preview/design.md 의 DECISION7).
     */
    PLAN,
    /**
     * 카드의 결제를 나중에 하기로 내려 결제 할 일로 옮겼다("나중에 하기로 했어요"). 작업 보드는 이 카드를 작업으로 만들지 않고 결제 할 일 한 장만 보인다
     * (docs/features/connectors/payment-handoff/design.md 의 「맡긴 일 카드와 보드(PR2)」).
     */
    DEFERRED
}

package com.bifos.assistant.task.domain.type;

/** 예약 작업이 여는 실행의 종류다. */
public enum TaskKind {
    /** 일반 예약 대화 turn 이다. */
    TURN,
    /** 에이전트의 먼저 살펴보기 깨우기다. */
    CHECK,
    /** 사용자의 아침 브리핑이다. 사용자마다 하나이고 기본 대화에서 돈다(ADR-20261130 / morning-briefing). */
    BRIEFING
}

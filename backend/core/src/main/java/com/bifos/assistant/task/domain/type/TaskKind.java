package com.bifos.assistant.task.domain.type;

import java.util.Set;

/** 예약 작업이 여는 실행의 종류다. */
public enum TaskKind {
    /** 일반 예약 대화 turn 이다. */
    TURN,
    /** 에이전트의 먼저 살펴보기 깨우기다. */
    CHECK,
    /** 사용자의 아침 브리핑이다. 사용자마다 하나이고 기본 대화에서 돈다(ADR-20261130 / morning-briefing). */
    BRIEFING,
    /** 조건 지켜보기다. 회차마다 살펴보기로 확인하고 새 소식일 때만 알린다(docs/features/proactive/condition-watch/design.md). */
    WATCH;


    /** 사용자가 만들고 예약 작업 화면과 도구에서 다루는 종류다. 작업 수 한도도 함께 센다. */
    public static final Set<TaskKind> USER_KINDS = Set.of(TURN, WATCH);
}

package com.bifos.assistant.connector.action.domain.type;

import java.util.EnumSet;
import java.util.Set;

/**
 * 승인이 필요했던 호출의 승인 줄 상태다(ADR-050). DB 에 이름 그대로 저장되므로 값을 바꾸면 마이그레이션이 필요하다.
 *
 * <p>승인 줄이 아닌 판정 줄은 이 값을 비운다.
 */
public enum ActionStatus {
    PENDING,
    EXECUTING,
    SUCCEEDED,
    FAILED,
    UNKNOWN,
    /**
     * 승인한 실행이 사람이 해야 하는 화면에서 멈춰 사람을 기다린다. 승인은 끝나지 않았고 같은 승인으로 이어 갈 수 있다. 이어 가면
     * {@code EXECUTING}, 수명이 다하면 {@code FAILED} 다(docs/features/browser/browser-cowork/spec.md 의 REQ8, REQ9).
     */
    WAITING,
    REJECTED,
    EXPIRED;


    /**
     * 사람의 답을 기다리는 승인 줄의 상태 묶음이다. 주인이 확인한({@code acknowledged_at} 이 있는) {@code UNKNOWN} 은 부르는 쪽이 뺀다. 다른 대화
     * 승인 자리와 살펴보기 결과 메시지의 승인 줄이 같은 기준으로 센다. 같은 이름의 상태 {@link #WAITING} 과 다른 뜻이다.
     */
    public static final Set<ActionStatus> AWAITING_ANSWER = EnumSet.of(PENDING, UNKNOWN);
}

package com.bifos.assistant.orchestration.application.dto;

import java.time.Instant;
import java.util.List;

/**
 * 하위 작업의 기다림을 실행 끝의 전이와 다시 실행이 읽는 모양으로 줄인 것이다.
 *
 * @param human 사람 손을 기다리는 것이 있다. 열린 넘기기, {@code PENDING} 승인, 주인이 확인하지 않은 {@code UNKNOWN} 승인이다
 * @param executing 승인한 실행({@code EXECUTING})이 돈다. 끝날 때까지 다시 실행하지 않는다
 * @param inputs 기준 실행 뒤에 끝나 다시 실행으로 넘길 글
 * @param timedOut 수명이 지난 고르기 카드나 구매 승인 카드가 있다. 사람이 다시 찾기나 그만두기를 고를 때까지 멈춘다
 * (docs/features/agent/multi-task-card/design.md 의 「플러그인 카드 기다림과 단계 보기(2026-12-07)」)
 * @param picked 기준 실행 뒤에 사람이 고르기 카드에서 골랐다. 답하지 않은 질문이 남아 있어도 고른 것으로 이어 간다
 * (docs/features/agent/delegated-ask/design.md 의 「고르기 카드와 겹친 질문」)
 * @param purchaseChosenAt 결제까지 맡긴 채 아직 끝나지 않은 마지막 선택을 누른 시각. 넘길 글이 없어도 준다. 없으면 null 이다. 답하지 않은 질문을 알리는 글이 그 전에 올라온 질문과 뒤에 올라온 질문을 나눠 적는다
 * @param delivered 서버가 시킨 일의 글을 받은 실행이 이미 끝났다. 새로 넘길 글이 없으면 같은 글로 다시 실행하지 않고 기다린다
 */
public record SubtaskWaitState(boolean human, boolean executing, List<String> inputs, boolean timedOut, boolean picked, Instant purchaseChosenAt, boolean delivered) {


    public static final SubtaskWaitState NONE = new SubtaskWaitState(false, false, List.of());

    public SubtaskWaitState {
        inputs = List.copyOf(inputs);
    }


    public SubtaskWaitState(boolean human, boolean executing, List<String> inputs) {
        this(human, executing, inputs, false, false, null, false);
    }


    /** 다시 실행하지 못하고 기다려야 한다. */
    public boolean blocked() {
        return human || executing || timedOut || delivered && inputs.isEmpty();
    }


    /** 막는 것이 없고 넘길 글이 있다. 바로 다시 실행한다. */
    public boolean resumable() {
        return !blocked() && !inputs.isEmpty();
    }
}

package com.bifos.assistant.orchestration.subtask.application.dto;

import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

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
 * @param pending 이미 한 번 넘겼지만 그 실행이 마치지 않은 지시. 이것만으로는 다시 실행하지 않고, 새로 넘길 글이 생기면 그 앞에 함께 넣는다. 없으면 null 이다
 */
public record SubtaskWaitState(boolean human, boolean executing, List<String> inputs, boolean timedOut, boolean picked, Instant purchaseChosenAt, String pending) {


    public static final SubtaskWaitState NONE = new SubtaskWaitState(false, false, List.of());

    public SubtaskWaitState {
        if (pending != null && !inputs.isEmpty()) {
            inputs = Stream.concat(Stream.of(pending), inputs.stream()).toList();
            pending = null;
        }
        inputs = List.copyOf(inputs);
    }


    public SubtaskWaitState(boolean human, boolean executing, List<String> inputs) {
        this(human, executing, inputs, false, false, null, null);
    }


    /** 다시 실행하지 못하고 기다려야 한다. */
    public boolean blocked() {
        return human || executing || timedOut || pending != null;
    }


    /** 막는 것이 없고 넘길 글이 있다. 바로 다시 실행한다. */
    public boolean resumable() {
        return !blocked() && !inputs.isEmpty();
    }
}

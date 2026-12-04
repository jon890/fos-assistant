package com.bifos.assistant.orchestration.application.dto;

import java.util.List;

/**
 * 하위 작업의 기다림을 실행 끝의 전이와 다시 실행이 읽는 모양으로 줄인 것이다.
 *
 * @param human 사람 손을 기다리는 것이 있다. 열린 넘기기, {@code PENDING} 승인, 주인이 확인하지 않은 {@code UNKNOWN} 승인이다
 * @param executing 승인한 실행({@code EXECUTING})이 돈다. 끝날 때까지 다시 실행하지 않는다
 * @param inputs 기준 실행 뒤에 끝나 다시 실행으로 넘길 글
 */
public record SubtaskWaitState(boolean human, boolean executing, List<String> inputs) {


    public static final SubtaskWaitState NONE = new SubtaskWaitState(false, false, List.of());

    public SubtaskWaitState {
        inputs = List.copyOf(inputs);
    }


    /** 다시 실행하지 못하고 기다려야 한다. */
    public boolean blocked() {
        return human || executing;
    }


    /** 막는 것이 없고 넘길 글이 있다. 바로 다시 실행한다. */
    public boolean resumable() {
        return !blocked() && !inputs.isEmpty();
    }
}

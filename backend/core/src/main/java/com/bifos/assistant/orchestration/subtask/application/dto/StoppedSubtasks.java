package com.bifos.assistant.orchestration.subtask.application.dto;

import java.util.List;

/**
 * 그만두기가 사용자 잠금 안에서 바꾼 줄과, 그 가운데 실행 중이던 줄의 지금 실행이다. 잠금 밖에서 넘기기와 승인을 정리하고 실행을 멈출 때 쓴다.
 *
 * @param subtaskIds 이 호출이 {@code STOPPED} 로 바꾼 하위 작업
 * @param runningExecutionIds 그 가운데 실행 중이던 하위 작업의 지금 실행
 * @param approvedRunning 승인한 실행이 돌아 아무것도 바꾸지 않았다
 * @param sentPayment 비서가 그대로 둬야 하는 보낸 결제다. {@code NONE} 이 아니면 아무것도 바꾸지 않았다
 */
public record StoppedSubtasks(List<Long> subtaskIds, List<Long> runningExecutionIds, boolean approvedRunning, SentPayment sentPayment) {


    /** 바꾼 줄이 없다. */
    public static final StoppedSubtasks NONE = new StoppedSubtasks(List.of(), List.of(), false);
    public static final StoppedSubtasks APPROVED_RUNNING = new StoppedSubtasks(List.of(), List.of(), true);

    public StoppedSubtasks {
        subtaskIds = List.copyOf(subtaskIds);
        runningExecutionIds = List.copyOf(runningExecutionIds);
    }


    public StoppedSubtasks(List<Long> subtaskIds, List<Long> runningExecutionIds, boolean approvedRunning) {
        this(subtaskIds, runningExecutionIds, approvedRunning, SentPayment.NONE);
    }


    /** 보낸 결제가 있어 아무것도 바꾸지 않았다. */
    public static StoppedSubtasks keeping(SentPayment sentPayment) {
        return new StoppedSubtasks(List.of(), List.of(), false, sentPayment);
    }
}

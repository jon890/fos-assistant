package com.bifos.assistant.orchestration.application.dto;

import java.util.List;

/**
 * 일에 하위 작업을 더한 잠금 안 결과다. 부르는 쪽이 잠금 밖에서 그만둔 줄을 정리한다.
 *
 * @param workId 일 번호. 거절이면 null
 * @param subtaskIds 저장한 하위 작업 번호
 * @param stopped {@code replaces} 로 그만둔 줄
 * @param refusal 거절 까닭. 받아들였으면 null
 */
public record WorkSaved(Long workId, List<Long> subtaskIds, StoppedSubtasks stopped, WorkCreated.Refusal refusal) {


    public static final StoppedSubtasks NONE = new StoppedSubtasks(List.of(), List.of(), false);

    public WorkSaved {
        subtaskIds = List.copyOf(subtaskIds);
    }


    public static WorkSaved refused(WorkCreated.Refusal refusal) {
        return new WorkSaved(null, List.of(), NONE, refusal);
    }
}

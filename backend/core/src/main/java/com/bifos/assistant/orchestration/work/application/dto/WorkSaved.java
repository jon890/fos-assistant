package com.bifos.assistant.orchestration.work.application.dto;

import com.bifos.assistant.orchestration.subtask.application.dto.StoppedSubtasks;
import java.util.List;

/**
 * 일에 하위 작업을 더하거나 고친 잠금 안 결과다. 부르는 쪽이 잠금 밖에서 다시 하는 줄의 옛 넘기기와 승인을 정리한다.
 *
 * @param workId 일 번호. 거절이면 null
 * @param subtaskIds 저장하거나 고친 하위 작업 번호
 * @param stopped 다시 하는 줄(고친 줄과 그 뒤에 이어져 함께 다시 하는 줄)과 그 가운데 도는 실행. 정리하고 멈출 대상이다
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

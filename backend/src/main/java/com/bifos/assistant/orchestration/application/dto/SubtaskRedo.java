package com.bifos.assistant.orchestration.application.dto;

import java.util.List;

/**
 * 사람의 고침으로 새 지시로 같은 자리에서 다시 하는 하위 작업 하나다(docs/features/agent/multi-task-card/spec.md 의 DECISION32).
 *
 * @param afterNew 먼저 끝나야 하는, 같은 요청이 더하는 줄의 순번
 * @param afterExisting 먼저 끝나야 하는 같은 일의 하위 작업 번호
 */
public record SubtaskRedo(Long subtaskId, String name, Long agentId, String task, List<Integer> afterNew, List<Long> afterExisting) {

    public SubtaskRedo {
        afterNew = List.copyOf(afterNew);
        afterExisting = List.copyOf(afterExisting);
    }
}

package com.bifos.assistant.orchestration.application.dto;

import java.util.List;

/**
 * 비서가 {@code agent_delegate_steps} 로 넘긴 하위 작업 하나다(docs/features/agent/multi-task-card/design.md 의 「맡기는 도구」).
 *
 * @param key 같은 요청 안에서 이 하위 작업을 가리키는 이름
 * @param name 줄 이름
 * @param agentCode 맡을 에이전트
 * @param task 맡을 에이전트에게 줄 지시
 * @param afterKeys 먼저 끝나야 하는 같은 요청의 {@code key}
 * @param afterSubtasks 먼저 끝나야 하는 같은 일의 하위 작업 번호
 * @param replaces 사람이 고쳐 달라고 해 이 지시로 다시 할 같은 일의 하위 작업 번호. 새 하위 작업이면 null
 */
public record WorkStep(
    String key, String name, String agentCode, String task, List<String> afterKeys, List<Long> afterSubtasks, Long replaces) {

    public WorkStep {
        afterKeys = List.copyOf(afterKeys);
        afterSubtasks = List.copyOf(afterSubtasks);
    }
}

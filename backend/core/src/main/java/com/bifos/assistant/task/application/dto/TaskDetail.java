package com.bifos.assistant.task.application.dto;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.task.domain.Task;

/**
 * 작업 하나와 그 시각과 에이전트다.
 *
 * @param agent 에이전트 행이 없으면 null
 * @param dailyRuns 되풀이하는 작업이 가장 많이 도는 하루의 횟수. 한 번 도는 작업은 null
 * @param lastSeen 지켜보기의 마지막 확인. 보통 작업이거나 아직 확인하지 않았으면 null
 * @param ended 종료일까지 다 돌아 더 발화하지 않는가
 */
public record TaskDetail(Task task, Agent agent, Integer dailyRuns, LastSeen lastSeen, boolean ended) {

    /** 목록에만 싣는 칸이 필요 없는 쪽이 쓴다. */
    public TaskDetail(Task task, Agent agent) {
        this(task, agent, null, null, false);
    }
}

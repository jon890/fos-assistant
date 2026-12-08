package com.bifos.assistant.task.application.dto;

import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import com.bifos.assistant.task.domain.type.TaskRunStatus;

/**
 * 평가 전용 사용자의 즉시 브리핑 발화 한 번의 지금 상태다.
 *
 * @param reason 건너뛰었거나 실패한 까닭. 없으면 null
 * @param conversationId 브리핑이 결과를 남긴 기본 대화. 열기 전이면 null
 */
public record EvaluationBriefingRun(Long runId, TaskRunStatus status, TaskRunReason reason, Long conversationId) {

    public static EvaluationBriefingRun of(TaskRun run) {
        return new EvaluationBriefingRun(run.id(), run.status(), run.reason(), run.conversationId());
    }


    /** 발화가 끝났는가. 기다림과 도는 중이 아니면 끝난 것이다. */
    public boolean ended() {
        return status != TaskRunStatus.QUEUED && status != TaskRunStatus.RUNNING;
    }
}

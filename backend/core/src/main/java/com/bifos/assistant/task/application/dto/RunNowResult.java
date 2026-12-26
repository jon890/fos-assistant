package com.bifos.assistant.task.application.dto;

import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import com.bifos.assistant.task.domain.type.TaskRunStatus;

/**
 * 「지금 실행」 한 번의 결과다.
 *
 * @param reason 돌리지 않은 까닭. {@code SKIPPED} 가 아니면 null
 */
public record RunNowResult(RunNowOutcome outcome, TaskRunReason reason) {

    public static RunNowResult alreadyRunning() {
        return new RunNowResult(RunNowOutcome.ALREADY_RUNNING, null);
    }


    public static RunNowResult skipped(TaskRunReason reason) {
        return new RunNowResult(RunNowOutcome.SKIPPED, reason);
    }


    /** 시작 단계를 거친 회차의 결과다. 시작한 뒤 바로 끝났어도 시작한 것이다. */
    public static RunNowResult of(TaskRun run) {
        if (run.startedAt() != null) {
            return new RunNowResult(RunNowOutcome.STARTED, null);
        }
        return run.status() == TaskRunStatus.QUEUED ? new RunNowResult(RunNowOutcome.WAITING, null) : skipped(run.reason());
    }
}

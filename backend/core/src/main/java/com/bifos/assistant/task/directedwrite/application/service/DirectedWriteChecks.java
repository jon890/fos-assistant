package com.bifos.assistant.task.directedwrite.application.service;

import com.bifos.assistant.connector.approval.application.dto.DirectedGrant;
import com.bifos.assistant.connector.approval.application.port.DirectedWrites;
import com.bifos.assistant.task.directedwrite.application.dto.DirectedWriteScope;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.WriteTarget;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.domain.type.TaskState;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 도는 발화의 지시가 그 쓰기를 시켰는지 답한다(docs/features/proactive/scheduled-write-permission/design.md 의 「판정」).
 *
 * <p>호출마다 새 트랜잭션에서 지금 줄을 읽는다. 작업을 멈추거나 지시를 고치면 다음 호출부터 빈 값이다.
 */
@Component
@RequiredArgsConstructor
class DirectedWriteChecks implements DirectedWrites {

    private final TaskRunRepository runs;
    private final TaskRepository tasks;


    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Optional<DirectedGrant> grant(Long executionId, String hermesTool) {
        Optional<TaskRun> run = runs.findFirstByStatusAndExecutionId(TaskRunStatus.RUNNING, executionId);
        return run.filter(found -> found.directedWrites().contains(hermesTool))
            .flatMap(found -> tasks.findById(found.taskId()).filter(task -> stillDirects(task, found)))
            .map(task -> new DirectedGrant(targetId(task.writeTarget())));
    }


    private static String targetId(WriteTarget target) {
        return target == null ? null : target.id();
    }


    /** 발화가 시작한 뒤에 정한 지시와 쓸 곳은 이 발화의 근거가 아니다. */
    static boolean stillDirects(Task task, TaskRun run) {
        return task.state() == TaskState.ACTIVE && DirectedWriteScope.of(task).directed() && !task.userInstructedAt().isAfter(run.startedAt());
    }
}

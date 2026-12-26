package com.bifos.assistant.task.application;

import com.bifos.assistant.connector.action.application.dto.ScheduledRunRef;
import com.bifos.assistant.connector.action.application.port.ScheduledRuns;
import com.bifos.assistant.followup.application.port.ScheduledStartTexts;
import com.bifos.assistant.mcp.application.port.UnaskedRootRuns;
import com.bifos.assistant.mcp.tool.conversation.application.port.UserTaskRuns;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.infra.TaskRepository;
import com.bifos.assistant.task.infra.TaskRunRepository;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 기억 판정이 예약 작업 turn 을 「사람이 묻지 않은 turn」 에서 빼게 하고(single-chat-ui 스펙 DECISION52), 지난 대화 도구가 사용자의 예약 작업을 알아보게
 * 하고, 할 일 도구가 그 작업에 저장한 시작 글을 찾게 한다. 연결 도구의 판정은 실행에 적힌 발화 번호로 작업과 주인을 찾는다.
 *
 * <p>예약 발화의 실행은 {@code task_run.execution_id} 로 알아본다. turn 이 시작할 때 적으므로 도는 동안에도 알아본다. 적지 못해 번호가
 * 없으면 예약 turn 으로 알아보지 못해 지금처럼 센다. 맡긴 결과를 전하는 자동 turn 은 그대로 센다.
 */
@Component
@RequiredArgsConstructor
public class ScheduledRootRuns implements UnaskedRootRuns, UserTaskRuns, ScheduledStartTexts, ScheduledRuns {

    private final TaskRunRepository runs;
    private final TaskRepository tasks;


    @Override
    @Transactional(readOnly = true)
    public Set<Long> scheduledAmong(Collection<Long> rootIds) {
        return rootIds.isEmpty() ? Set.of() : Set.copyOf(runs.findExecutionIdsIn(rootIds));
    }


    @Override
    @Transactional(readOnly = true)
    public boolean startedByUserTask(Long rootExecutionId) {
        return runs.existsUserTurn(rootExecutionId, TaskKind.TURN);
    }


    /** 도는 발화의 루트 실행에서 예약 작업에 저장한 시작 글을 찾는다. 발화 밖의 실행과 시작 글이 없는 작업은 비어 있다. */
    @Override
    @Transactional(readOnly = true)
    public Optional<String> ofExecution(Long executionId) {
        return runs.findFirstByStatusAndExecutionId(TaskRunStatus.RUNNING, executionId)
            .map(TaskRun::taskId)
            .flatMap(tasks::findById)
            .map(Task::startText);
    }


    @Override
    @Transactional(readOnly = true)
    public Optional<ScheduledRunRef> find(Long runId) {
        return runs.findById(runId).map(run -> new ScheduledRunRef(run.id(), run.taskId(), run.ownerUserId()));
    }
}

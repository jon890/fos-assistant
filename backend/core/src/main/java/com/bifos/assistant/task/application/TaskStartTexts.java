package com.bifos.assistant.task.application;

import com.bifos.assistant.followup.application.port.ScheduledStartTexts;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.infra.TaskRepository;
import com.bifos.assistant.task.infra.TaskRunRepository;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 도는 발화의 루트 실행에서 예약 작업에 저장한 시작 글을 찾는다. 발화 밖의 실행과 시작 글이 없는 작업은 비어 있다. */
@Component
@RequiredArgsConstructor
public class TaskStartTexts implements ScheduledStartTexts {

    private final TaskRunRepository runs;
    private final TaskRepository tasks;


    @Override
    @Transactional(readOnly = true)
    public Optional<String> ofExecution(Long executionId) {
        return runs.findFirstByStatusAndExecutionId(TaskRunStatus.RUNNING, executionId)
            .map(TaskRun::taskId)
            .flatMap(tasks::findById)
            .map(Task::startText);
    }
}

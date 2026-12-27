package com.bifos.assistant.task.directedwrite.application.service;

import com.bifos.assistant.connector.action.application.RunWrites;
import com.bifos.assistant.connector.action.application.dto.RunWrite;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 요청자 본인의 발화가 바깥 서비스에 한 일을 읽는다. 작업을 지운 뒤에도 대화의 답에서 볼 수 있다. */
@Service
@RequiredArgsConstructor
public class TaskRunWrites {

    private final TaskRunRepository runs;
    private final RunWrites writes;


    /** @throws ApiException 없거나 남의 발화면 {@code TASK_NOT_FOUND} */
    @Transactional(readOnly = true)
    public List<RunWrite> of(CurrentUser user, UUID runId) {
        TaskRun run = runs.findByPublicIdAndOwnerUserId(runId, user.id())
            .orElseThrow(() -> new ApiException(ErrorCode.TASK_NOT_FOUND, "this task run does not exist"));
        return writes.of(user.id(), run.executionId());
    }
}

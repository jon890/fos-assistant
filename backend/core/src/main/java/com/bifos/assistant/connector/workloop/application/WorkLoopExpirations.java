package com.bifos.assistant.connector.workloop.application;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.orchestration.application.Subtasks;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 로그인 카드가 만료될 때 그 카드가 멈춘 하위 작업을 함께 끝낸다.
 * 카드 닫기는 호출자가 먼저 조건부로 확정하고, 이 클래스는 그 카드가 만든 현재 하위 작업만 다시 확인해 전이한다.
 */
@Service
@RequiredArgsConstructor
public class WorkLoopExpirations {

    /** 카드 닫기 뒤에 현재 하위 작업에 적용할 결과다. */
    public enum Result {
        EXPIRED,
        NO_SUBTASK,
        STALE_ACTIVE,
        INVALID_TERMINAL
    }


    private final SubtaskExecutionRepository executions;
    private final DelegatedSubtaskRepository subtasks;
    private final Subtasks workSubtasks;


    private List<DelegatedSubtask> waiting(ConnectorAction action) {
        var rows = new ArrayList<>(subtasks.loginFollowers(action.userId(), action.publicId(), action.originExecutionId()));
        Long id = executions.findSubtaskId(action.originExecutionId());
        if (id != null && rows.stream().noneMatch(row -> id.equals(row.id()))) {
            subtasks.findById(id).filter(row -> row.userId().equals(action.userId())).ifPresent(rows::add);
        }
        return rows;
    }


    public Result classify(ConnectorAction action) {
        var rows = waiting(action);
        if (rows.isEmpty()) {
            return Result.NO_SUBTASK;
        }
        if (rows.stream().allMatch(row -> row.status().terminal())) {
            return Result.INVALID_TERMINAL;
        }
        return rows.stream().filter(row -> !row.status().terminal()).allMatch(row -> row.status() == SubtaskStatus.PAUSED
            && (action.originExecutionId().equals(row.currentExecutionId()) || action.publicId().equals(row.loginWaitHandoffId())))
                ? Result.EXPIRED : Result.STALE_ACTIVE;
    }


    @Transactional
    public Result expire(ConnectorAction action, Instant now) {
        for (var row : waiting(action)) {
            if (!row.status().terminal() && !workSubtasks.expireLoginWait(action.userId(), row.id(), row.currentExecutionId(), row.updatedAt())) {
                return Result.STALE_ACTIVE;
            }
        }
        return Result.EXPIRED;
    }
}

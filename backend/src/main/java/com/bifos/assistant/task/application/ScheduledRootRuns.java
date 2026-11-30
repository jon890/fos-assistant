package com.bifos.assistant.task.application;

import com.bifos.assistant.mcp.application.port.UnaskedRootRuns;
import com.bifos.assistant.task.infra.TaskRunRepository;
import java.util.Collection;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 기억 판정이 예약 작업 turn 을 「사람이 묻지 않은 turn」 에서 빼게 한다(single-chat-ui 스펙 DECISION52).
 *
 * <p>예약 발화의 실행은 {@code task_run.execution_id} 로 알아본다. 실행 줄을 만든 뒤 실패한 발화도 그 번호를 적는다. 기동 정리가 닫은
 * 발화처럼 번호가 없으면 예약 turn 으로 알아보지 못해 지금처럼 센다. 맡긴 결과를 전하는 자동 turn 은 그대로 센다.
 */
@Component
@RequiredArgsConstructor
public class ScheduledRootRuns implements UnaskedRootRuns {

    private final TaskRunRepository runs;


    @Override
    @Transactional(readOnly = true)
    public Set<Long> scheduledAmong(Collection<Long> rootIds) {
        return rootIds.isEmpty() ? Set.of() : Set.copyOf(runs.findExecutionIdsIn(rootIds));
    }
}

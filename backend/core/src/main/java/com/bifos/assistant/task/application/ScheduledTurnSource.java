package com.bifos.assistant.task.application;

import com.bifos.assistant.chat.conversation.application.port.ScheduledTurnExecutions;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.infra.TaskRunRepository;
import com.bifos.assistant.usage.execution.application.ExecutionToolOutcomes;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 대화가 예약 작업 발화의 루트 실행을 알아볼 수 있게 한다. 첫 반응 시간 집계에서는 빼고, 결과 보고에는 셸 사용을 붙인다.
 *
 * <p>트랜잭션을 열지 않아 조회 하나가 자기 트랜잭션으로 돈다. 빈 {@code in} 절은 데이터베이스마다 다르게 동작하므로 번호가 비면
 * 읽지 않는다.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class ScheduledTurnSource implements ScheduledTurnExecutions {

    private final TaskRunRepository runs;
    private final AgentExecutionRepository executions;
    private final ExecutionToolOutcomes toolOutcomes;


    @Override
    public Set<Long> scheduledAmong(Collection<Long> executionIds) {
        if (executionIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(runs.findExecutionIdsIn(executionIds));
    }


    @Override
    public String reportShellUse(String answer, Long scheduledId, Collection<Long> delivered) {
        if ((scheduledId == null && delivered.isEmpty()) || answer.isBlank() || TaskRunStarter.NOTHING_TO_REPORT.equals(answer.strip())) {
            return answer;
        }
        try {
            List<Long> roots = scheduledId == null ? reportsAmong(delivered) : List.of(scheduledId);
            StringBuilder report = new StringBuilder(answer);
            for (Long root : roots) {
                long calls = toolOutcomes.shellCalls(root);
                if (calls > 0) {
                    report.append("\n\n셸 명령 ").append(calls)
                        .append("개를 실행했어요 ([실행 기록](/executions/").append(root).append("))");
                }
            }
            return report.toString();
        } catch (RuntimeException ex) {
            log.warn("예약 작업의 셸 사용을 결과 답에 붙이지 못했다 executionId={}", scheduledId, ex);
            return answer;
        }
    }


    private List<Long> reportsAmong(Collection<Long> executionIds) {
        List<Long> roots = executions.findAllById(executionIds).stream().map(AgentExecution::treeRootId).distinct().toList();
        return roots.isEmpty() ? List.of() : runs.findUserTaskExecutionIds(roots, TaskKind.TURN);
    }
}

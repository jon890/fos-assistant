package com.bifos.assistant.usage.execution.application;

import com.bifos.assistant.usage.execution.application.dto.ToolOutcome;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 실행 트리 하나의 도구 사건을 도구 이름마다 성공과 실패로 모은다(docs/features/proactive/check-result-message/design.md 「출처 사실」).
 *
 * <p>트리는 루트 실행과 {@code root_execution_id} 가 그 루트인 자식 실행이다. 도구 이름은 작업 과정과 같이 다리 도구의 실제 이름을
 * 먼저 쓴다. 끝난 사건만 보고, 정책으로 막은 호출과 {@code failed} 가 비어 있는 사건은 어느 쪽으로도 세지 않는다.
 */
@Component
@RequiredArgsConstructor
public class ExecutionToolOutcomes {

    /**
     * 셸 계열 Hermes 도구 이름이다. 원본은 {@code hermes/tests/hermes_contract.py} 의 {@code terminal}, {@code file}, {@code code_execution}
     * toolset 이다. 작업 기록({@code RunWorkLogs})과 셸 사용 알림이 같은 이름을 쓴다.
     */
    public static final Set<String> SHELL_TOOLS = Set.of(
        "terminal", "process_manage", "read_file", "write_file", "patch", "search_files", "execute_code");

    private final AgentExecutionRepository executions;
    private final ExecutionEventRepository events;


    /**
     * 그 트리가 부른 셸 계열 도구 호출 수다. 모델이 부른 호출만 센다. {@code execute_code} 안의 스크립트가 부르는 일은 따로 남지 않을 수
     * 있다. 막은 호출도 시작 사건이 있으면 센다.
     */
    @Transactional(readOnly = true)
    public long shellCalls(Long rootExecutionId) {
        List<Long> ids = treeIds(rootExecutionId);
        return ids.isEmpty() ? 0 : events.countByExecutionIdInAndEventTypeAndToolNameIn(ids, ExecutionEventType.TOOL_STARTED, SHELL_TOOLS);
    }


    /** 루트와 그 자식 실행의 번호다. 루트를 먼저 둔다. */
    @Transactional(readOnly = true)
    public List<Long> treeIds(Long rootExecutionId) {
        if (rootExecutionId == null) {
            return List.of();
        }
        List<Long> ids = new ArrayList<>();
        ids.add(rootExecutionId);
        executions.findByRootExecutionIdIn(List.of(rootExecutionId)).stream()
            .map(AgentExecution::id)
            .filter(id -> !rootExecutionId.equals(id))
            .forEach(ids::add);
        return ids;
    }


    /**
     * 그 트리에 아직 도는 실행이 있는가. 맡긴 하위 실행은 루트보다 늦게 끝날 수 있어, 평가 시나리오가 트리 전체를 판정하기 전에 기다린다.
     */
    @Transactional(readOnly = true)
    public boolean treeRunning(Long rootExecutionId) {
        List<Long> ids = treeIds(rootExecutionId);
        return !ids.isEmpty() && executions.findAllById(ids).stream().anyMatch(execution -> execution.status() == ExecutionStatus.RUNNING);
    }


    /** 도구 이름마다의 결과다. 처음 끝난 차례로 둔다. 차례는 사건의 때, 실행 번호, 순번 순이다. */
    @Transactional(readOnly = true)
    public Map<String, ToolOutcome> ofTree(Long rootExecutionId) {
        List<Long> ids = treeIds(rootExecutionId);
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<ExecutionEvent> completed = events.findByExecutionIdInOrderByExecutionIdAscSequenceAsc(ids).stream()
            .filter(event -> event.eventType() == ExecutionEventType.TOOL_COMPLETED)
            .filter(event -> !event.blockedTool() && event.failed() != null)
            .sorted(Comparator.comparing(ExecutionEvent::occurredAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparingLong(ExecutionEvent::executionId)
                .thenComparingInt(ExecutionEvent::sequence))
            .toList();
        Map<String, int[]> counts = new LinkedHashMap<>();
        for (ExecutionEvent event : completed) {
            String name = nameOf(event);
            if (name == null) {
                continue;
            }
            int[] count = counts.computeIfAbsent(name, unused -> new int[2]);
            count[event.failed() ? 1 : 0]++;
        }
        Map<String, ToolOutcome> outcomes = new LinkedHashMap<>();
        counts.forEach((name, count) -> outcomes.put(name, new ToolOutcome(count[0], count[1])));
        return outcomes;
    }


    /** 다리 도구({@code tool_call}) 줄은 plugin 기록이 본 실제 도구 이름이다. 작업 과정({@code ActivityUse})과 같은 규칙이다. */
    private static String nameOf(ExecutionEvent event) {
        return event.calledToolName() != null ? event.calledToolName() : event.toolName();
    }
}

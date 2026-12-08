package com.bifos.assistant.usage;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.application.ExecutionToolOutcomes;
import com.bifos.assistant.usage.execution.application.dto.ToolOutcome;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 실행 트리의 도구 사건을 도구 이름마다 성공과 실패로 모으는지 실제 DB 로 본다. 모든 값은 합성이다. */
@BackendIntegrationTest
class ExecutionToolOutcomesTest {

    private static final Long USER_ID = 4_611L;
    private static final Instant AT = Instant.parse("2026-12-04T00:00:00Z");

    @Autowired
    ExecutionToolOutcomes outcomes;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository events;


    @Test
    @DisplayName("루트와 자식의 끝난 사건을 다리 도구의 실제 이름으로 모으고, 막은 호출과 failed 가 빈 사건은 세지 않는다")
    void collectsTreeOutcomesByToolName() {
        AgentExecution root = execution(null);
        AgentExecution child = execution(root.id());
        AgentExecution other = execution(null);
        completed(root.id(), 1, "mcp__gmail__search", true, AT);
        completed(root.id(), 2, "mcp__gmail__search", false, AT.plusSeconds(1));
        ExecutionEvent bridge = event(root.id(), 3, "tool_call", false, AT.plusSeconds(2));
        bridge.recordCalledTool("mcp__shop__orders");
        events.save(bridge);
        completed(child.id(), 1, "web_search", false, AT.minusSeconds(5));
        ExecutionEvent blocked = event(root.id(), 4, "mcp__shop__cancel", true, AT.plusSeconds(3));
        blocked.recordToolTrace(null, ExecutionEvent.BLOCKED_ERROR_TYPE, null);
        events.save(blocked);
        completed(root.id(), 5, "mcp__notes__read", null, AT.plusSeconds(4));
        events.save(ExecutionEvent.builder()
            .executionId(root.id()).sequence(6).eventType(ExecutionEventType.TOOL_STARTED)
            .toolName("mcp__notes__read").occurredAt(AT.plusSeconds(5)).build());
        completed(other.id(), 1, "mcp__other__read", false, AT);

        Map<String, ToolOutcome> result = outcomes.ofTree(root.id());

        assertThat(result.keySet()).as("처음 끝난 차례").containsExactly("web_search", "mcp__gmail__search", "mcp__shop__orders");
        assertThat(result.get("mcp__gmail__search")).isEqualTo(new ToolOutcome(1, 1));
        assertThat(result.get("mcp__gmail__search").onlyFailed()).as("실패 뒤 성공은 확인한 것이다").isFalse();
        assertThat(result.get("mcp__shop__orders")).isEqualTo(new ToolOutcome(1, 0));
        assertThat(result.get("web_search")).isEqualTo(new ToolOutcome(1, 0));
        assertThat(outcomes.treeIds(root.id())).containsExactly(root.id(), child.id());
        assertThat(outcomes.ofTree(null)).isEmpty();
    }


    @Test
    @DisplayName("트리에 도는 자식이 있으면 도는 중이고, 자식이 끝나면 도는 중이 아니며, 루트가 없으면 도는 중이 아니다")
    void reportsRunningTree() {
        AgentExecution root = execution(null);
        AgentExecution child = execution(root.id(), ExecutionStatus.RUNNING);

        assertThat(outcomes.treeRunning(root.id())).as("맡긴 하위 실행이 돈다").isTrue();

        child.markFailed("test", AT.plusSeconds(5));
        executions.save(child);

        assertThat(outcomes.treeRunning(root.id())).isFalse();
        assertThat(outcomes.treeRunning(null)).isFalse();
    }


    private AgentExecution execution(Long rootId) {
        return execution(rootId, ExecutionStatus.SUCCEEDED);
    }


    private AgentExecution execution(Long rootId, ExecutionStatus status) {
        return executions.save(AgentExecution.builder()
            .userId(USER_ID)
            .parentExecutionId(rootId)
            .rootExecutionId(rootId)
            .profileName("tool-outcomes")
            .costMode(CostMode.SUBSCRIPTION)
            .status(status)
            .startedAt(AT)
            .build());
    }


    private void completed(Long executionId, int sequence, String toolName, Boolean failed, Instant at) {
        events.save(event(executionId, sequence, toolName, failed, at));
    }


    private static ExecutionEvent event(Long executionId, int sequence, String toolName, Boolean failed, Instant at) {
        return ExecutionEvent.builder()
            .executionId(executionId)
            .sequence(sequence)
            .eventType(ExecutionEventType.TOOL_COMPLETED)
            .toolName(toolName)
            .failed(failed)
            .occurredAt(at)
            .build();
    }
}

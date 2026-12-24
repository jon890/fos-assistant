package com.bifos.assistant.usage;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 실패한 도구 호출의 가린 인자가 막힌 줄에 적히지 않고 대화 삭제로 비워지는지 실제 DB 로 본다. 모든 값은 합성이다. */
@BackendIntegrationTest
class ExecutionFailedArgumentsTest {

    private static final Long USER_ID = 4_612L;
    private static final Instant AT = Instant.parse("2026-12-14T00:00:00Z");
    private static final String ARGUMENTS = "{\"command\":\"ls 합성경로\"}";

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository events;

    @Autowired
    PlatformTransactionManager transactionManager;


    @Test
    @DisplayName("plugin 기록을 옮길 때 실패한 줄에는 가린 인자를 적고, Control Plane 이 막은 줄과 성공한 줄에는 적지 않는다")
    void writesArgumentsOnlyOnFailedUnblockedRow() {
        Long executionId = execution(null).id();
        ExecutionEvent failed = events.save(completed(executionId, 1, true));
        ExecutionEvent succeeded = events.save(completed(executionId, 2, false));
        ExecutionEvent blocked = completed(executionId, 3, true);
        blocked.recordToolTrace(null, ExecutionEvent.BLOCKED_ERROR_TYPE, null);
        blocked = events.save(blocked);

        for (ExecutionEvent event : new ExecutionEvent[] {failed, succeeded, blocked}) {
            Long id = event.id();
            inTransaction(() -> events.recordToolTrace(id, "terminal", null, null, 10L, "tool_error", "실패", ARGUMENTS));
        }

        assertThat(events.findById(failed.id()).orElseThrow().failedArguments()).isEqualTo(ARGUMENTS);
        assertThat(events.findById(succeeded.id()).orElseThrow().failedArguments()).as("성공한 줄").isNull();
        assertThat(events.findById(blocked.id()).orElseThrow().failedArguments()).as("막은 줄").isNull();
    }


    @Test
    @DisplayName("거절한 까닭의 코드가 있는 저장된 줄에 plugin 기록이 늦게 와도 코드는 남고 오류 종류와 가린 인자만 채운다")
    void lateTraceKeepsRefusalCode() {
        Long executionId = execution(null).id();
        ExecutionEvent refused = completed(executionId, 1, true);
        refused.recordToolTrace(null, null, "click_observation:href");
        Long refusedId = events.save(refused).id();
        Long plainId = events.save(completed(executionId, 2, true)).id();

        for (Long id : new Long[] {refusedId, plainId}) {
            inTransaction(() -> events.recordToolTrace(id, "terminal", null, null, 10L, "page_changed", "[오류 글 없음]", ARGUMENTS));
        }

        ExecutionEvent kept = events.findById(refusedId).orElseThrow();
        assertThat(kept.errorSummary()).isEqualTo("click_observation:href");
        assertThat(kept.errorType()).isEqualTo("page_changed");
        assertThat(kept.failedArguments()).isEqualTo(ARGUMENTS);
        assertThat(events.findById(plainId).orElseThrow().errorSummary()).as("코드가 없는 줄은 plugin 요약을 받는다").isEqualTo("[오류 글 없음]");
    }


    @Test
    @DisplayName("막은 줄의 엔티티에 가린 인자를 적으려 해도 적히지 않는다")
    void entityIgnoresArgumentsOnBlockedRow() {
        ExecutionEvent blocked = completed(1L, 1, true);
        blocked.recordToolTrace(null, ExecutionEvent.BLOCKED_ERROR_TYPE, null);

        blocked.recordFailedArguments(ARGUMENTS);

        assertThat(blocked.failedArguments()).isNull();
    }


    @Test
    @DisplayName("대화를 지우면 그 대화 실행의 가린 인자를 비우고 다른 대화의 인자는 남긴다")
    void clearsArgumentsWhenConversationIsDeleted() {
        Long conversationId = 90_001L;
        Long deleted = execution(conversationId).id();
        Long kept = execution(conversationId + 1).id();
        ExecutionEvent deletedRow = completed(deleted, 1, true);
        deletedRow.recordFailedArguments(ARGUMENTS);
        deletedRow = events.save(deletedRow);
        ExecutionEvent keptRow = completed(kept, 1, true);
        keptRow.recordFailedArguments(ARGUMENTS);
        keptRow = events.save(keptRow);
        ExecutionEvent instructions = events.save(ExecutionEvent.instructionsSent(deleted, -1, "{\"hash\":\"가\"}", AT));

        inTransaction(() -> events.clearDetailsOf(conversationId));

        assertThat(events.findById(deletedRow.id()).orElseThrow().failedArguments()).isNull();
        assertThat(events.findById(keptRow.id()).orElseThrow().failedArguments()).isEqualTo(ARGUMENTS);
        assertThat(events.findById(instructions.id()).orElseThrow().detail()).as("본문이 없는 측정 줄은 남긴다").isNotNull();
        assertThat(events.findByExecutionIdInOrderByExecutionIdAscSequenceAsc(List.of(deleted)))
            .extracting(ExecutionEvent::id)
            .doesNotContain(instructions.id());
    }


    private void inTransaction(Runnable work) {
        new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> work.run());
    }


    private AgentExecution execution(Long conversationId) {
        return executions.save(AgentExecution.builder()
            .userId(USER_ID)
            .conversationId(conversationId)
            .profileName("failed-arguments")
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.FAILED)
            .startedAt(AT)
            .build());
    }


    private static ExecutionEvent completed(Long executionId, int sequence, boolean failed) {
        return ExecutionEvent.builder()
            .executionId(executionId)
            .sequence(sequence)
            .eventType(ExecutionEventType.TOOL_COMPLETED)
            .toolName("terminal")
            .failed(failed)
            .occurredAt(AT)
            .build();
    }
}

package com.bifos.assistant.usage;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.application.ModelTraceWriter;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 로그인 상태 유지를 켠 사이트를 실행 사건으로 적는 것을 실제 DB 로 본다(docs/features/browser/login-keep/design.md 「켠 사실의 기록」). 값은 합성이다. */
@BackendIntegrationTest
class LoginKeptEventTest {

    private static final Long USER_ID = 4_812L;
    private static final Instant AT = Instant.parse("2026-12-13T00:00:00Z");

    @Autowired
    ModelTraceWriter writer;
    @Autowired
    AgentExecutionRepository executions;
    @Autowired
    ExecutionEventRepository events;

    private final List<Long> created = new ArrayList<>();


    /** 이 테스트가 만든 실행과 사건만 지운다. 남기면 같은 포크에서 뒤에 도는 테스트가 RUNNING 실행을 함께 읽는다. */
    @AfterEach
    void tearDown() {
        events.deleteAll(events.findAll().stream().filter(event -> created.contains(event.executionId())).toList());
        executions.deleteAllById(created);
    }


    @Test
    @DisplayName("실행 중 양수 순번 사건이 있어도 켠 사이트를 음수 순번으로 사이트마다 한 줄 적고, 그 뒤 실시간 사건 저장이 걸리지 않으며 작업 과정 읽기에는 나오지 않는다")
    void writesNegativeSequenceOutsideTree() {
        AgentExecution running = execution();
        events.save(tool(running.id(), 1));

        writer.kept(USER_ID, running.id(), List.of("coupang.com", "naver.com"));
        events.save(tool(running.id(), 2));

        List<ExecutionEvent> kept = keptOf(running.id());
        assertThat(kept).extracting(ExecutionEvent::sequence).containsExactly(-1, -2);
        assertThat(kept).extracting(ExecutionEvent::detail).containsExactly("{\"site\":\"coupang.com\"}", "{\"site\":\"naver.com\"}");
        assertThat(events.findByExecutionIdInOrderByExecutionIdAscSequenceAsc(List.of(running.id()))).extracting(ExecutionEvent::eventType)
            .containsExactly(ExecutionEventType.TOOL_STARTED, ExecutionEventType.TOOL_STARTED);
        long lastTool = events.findByExecutionIdInOrderByExecutionIdAscSequenceAsc(List.of(running.id())).getLast().id();
        assertThat(events.lastTreeEventId(List.of(running.id()))).isEqualTo(lastTool);
    }


    @Test
    @DisplayName("다른 사용자의 실행이거나 실행이 없으면 적지 않는다")
    void skipsOtherUserOrMissingExecution() {
        AgentExecution running = execution();

        writer.kept(USER_ID + 1, running.id(), List.of("coupang.com"));
        writer.kept(USER_ID, Long.MAX_VALUE, List.of("coupang.com"));

        assertThat(keptOf(running.id())).isEmpty();
    }


    private List<ExecutionEvent> keptOf(Long executionId) {
        return events.findAll().stream().filter(event -> event.executionId().equals(executionId) && event.eventType() == ExecutionEventType.LOGIN_KEPT)
            .sorted((a, b) -> Integer.compare(b.sequence(), a.sequence())).toList();
    }


    private ExecutionEvent tool(Long executionId, int sequence) {
        return ExecutionEvent.builder().executionId(executionId).sequence(sequence).eventType(ExecutionEventType.TOOL_STARTED).toolName("web_search")
            .occurredAt(AT).build();
    }


    private AgentExecution execution() {
        AgentExecution saved = executions.save(AgentExecution.builder()
            .userId(USER_ID)
            .profileName("login-keep")
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(AT)
            .build());
        created.add(saved.id());
        return saved;
    }
}

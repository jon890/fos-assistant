package com.bifos.assistant.usage.execution;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.application.LoginJudgeExecutions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 판단 표시와 지운 때를 실제 쿼리로 적고 읽는지 본다(in-chat-login 설계 「PR8 판단 호출」, 「실패와 일관성」). */
@BackendIntegrationTest
class LoginJudgeExecutionsTest {

    private static final String PROFILE = "login-judge-marks";

    @Autowired
    LoginJudgeExecutions judges;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ExecutionEventRepository events;


    @BeforeEach
    void setUp() {
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
    }


    @Test
    @DisplayName("판단 표시가 있는 session 만 판단 session 이고, 실행 줄의 저장이 표시를 덮지 않는다")
    void markedSessionIsJudgeEvenAfterEntitySave() {
        String session = "login-judge-" + UUID.randomUUID();
        AgentExecution judge = McpCallSigner.running(executions, 1L, null, PROFILE, session);
        String other = "fos-" + UUID.randomUUID();
        McpCallSigner.running(executions, 1L, null, PROFILE, other);

        judges.markJudge(judge.id());
        executions.save(executions.findById(judge.id()).orElseThrow());

        assertThat(judges.judgeSession(PROFILE, session, session)).isTrue();
        assertThat(judges.judgeSession(PROFILE, session, "compressed")).isTrue();
        assertThat(judges.judgeSession(PROFILE, other, other)).isFalse();
        assertThat(judges.judgeSession("someone-else", session, session)).isFalse();
        assertThat(judges.judgeSession(PROFILE, null, session)).as("루트가 빠져도 거절하는 쪽").isTrue();
        assertThat(judges.judgeSession(PROFILE, session, null)).as("도구를 부른 session 이 빠져도 거절하는 쪽").isTrue();
        assertThat(judges.judgeSession(null, session, session)).as("profile 이 빠지면 모든 profile 에서 찾는다").isTrue();
        assertThat(judges.judgeSession(PROFILE, null, null)).isFalse();
    }


    @Test
    @DisplayName("판단의 도구 호출은 이름과 성공 여부만 남기고 같은 호출이 다시 와도 한 줄이다")
    void recordsJudgeToolMetadataOnce() {
        String session = "login-judge-" + UUID.randomUUID();
        AgentExecution judge = McpCallSigner.running(executions, 1L, null, PROFILE, session);
        judges.markJudge(judge.id());
        assertThat(judges.judgeExecutionId(PROFILE, session, session)).contains(judge.id());

        assertThat(judges.recordTool(judge.id(), session, "call-1", "browser_page_read", true, 200L)).isTrue();
        assertThat(judges.recordTool(judge.id(), session, "call-1", "browser_page_read", true, 200L)).isFalse();

        var row = events.findByExecutionIdInOrderByExecutionIdAscSequenceAsc(List.of(judge.id())).getFirst();
        assertThat(row.eventType()).isEqualTo(ExecutionEventType.TOOL_COMPLETED);
        assertThat(row.toolName()).isEqualTo("browser_page_read");
        assertThat(row.failed()).isTrue();
        assertThat(row.detail()).isNull();
        assertThat(row.errorSummary()).isNull();
        assertThat(row.failedArguments()).isNull();
    }


    @Test
    @DisplayName("끝난 지 오래된 판단 줄만 지울 거리이고, 지운 때를 적으면 빠진다")
    void unpurgedListsEndedJudgeRowsUntilMarked() {
        Instant now = Instant.parse("2026-12-04T12:00:00Z");
        AgentExecution ended = McpCallSigner.running(executions, 1L, null, PROFILE, "login-judge-" + UUID.randomUUID());
        AgentExecution recent = McpCallSigner.running(executions, 1L, null, PROFILE, "login-judge-" + UUID.randomUUID());
        AgentExecution running = McpCallSigner.running(executions, 1L, null, PROFILE, "login-judge-" + UUID.randomUUID());
        for (AgentExecution row : List.of(ended, recent, running)) {
            judges.markJudge(row.id());
        }
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED', finished_at = ? WHERE id = ?", now.minusSeconds(300), ended.id());
        jdbc.update("UPDATE agent_execution SET status = 'FAILED', finished_at = ? WHERE id = ?", now.minusSeconds(10), recent.id());

        assertThat(judges.unpurged(now.minusSeconds(60), 100)).contains(ended.id()).doesNotContain(recent.id(), running.id());

        judges.markPurged(ended.id());

        assertThat(judges.unpurged(now.minusSeconds(60), 100)).doesNotContain(ended.id());
    }
}

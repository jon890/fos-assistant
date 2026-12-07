package com.bifos.assistant.usage;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.application.LoginJudgeExecutions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 사용자 실행 한도가 답 중 글 판단 줄은 세지 않고 로그인 판단 줄은 세는지 본다(mid-turn-message 스펙 DECISION21, 설계 DECISION16). */
@BackendIntegrationTest
class MidTurnJudgeLimitTest {

    @Autowired
    private AgentExecutionRepository executions;

    @Autowired
    private LoginJudgeExecutions judges;

    @Autowired
    private AppUserRepository users;

    private Long userId;


    @BeforeEach
    void setUp() {
        executions.deleteAll();
        users.deleteAll();
        userId = users.save(AppUser.of("dad@example.com", "dad", 1L, UserRole.MEMBER)).id();
    }


    private AgentExecution running(Long agentId) {
        return executions.saveAndFlush(AgentExecution.builder().userId(userId).agentId(agentId).profileName("p").costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING).startedAt(Instant.now()).build());
    }


    @Test
    @DisplayName("판단 표시가 있고 에이전트가 없는 답 중 글 판단 줄은 세지 않고, 에이전트가 있는 로그인 판단 줄은 센다")
    void excludesOnlyAgentlessJudgeRows() {
        AgentExecution midTurn = running(null);
        judges.markJudge(midTurn.id());
        AgentExecution login = running(5L);
        judges.markJudge(login.id());
        running(null);

        assertThat(executions.countRunningOutsideTurns(userId, ExecutionStatus.RUNNING))
            .as("로그인 판단 줄과 판단 표시 없는 대화 없는 줄만 센다").isEqualTo(2);
    }
}

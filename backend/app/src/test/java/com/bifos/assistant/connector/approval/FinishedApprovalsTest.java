package com.bifos.assistant.connector.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.approval.application.FinishedApprovals;
import com.bifos.assistant.connector.approval.application.dto.FinishedApproval;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FinishedWorkFixture;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 완료한 일이 읽는 승인해 실행한 줄(todo-screen 스펙 DECISION11, DECISION24). */
@BackendIntegrationTest
class FinishedApprovalsTest {
    private static final Instant FROM = Instant.parse("2026-11-27T15:00:00Z");

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    TestClock clock;

    private FinishedWorkFixture fixture;
    private CurrentUser owner;
    private Agent agent;
    private Conversation room;


    @BeforeEach
    void setUp() {
        clock.set(Instant.parse("2026-12-04T03:00:00Z"));
        fixture = new FinishedWorkFixture(jdbc, users, agents, conversations, executions, messages);
        owner = fixture.user();
        agent = fixture.agent(owner, "비서");
        room = fixture.room(owner, agent, FROM.minusSeconds(86400));
    }


    @AfterEach
    void tearDown() {
        fixture.cleanup();
    }


    private AgentExecution run(Instant at) {
        return fixture.root(owner, agent, room, at, at.plusSeconds(10), ExecutionStatus.SUCCEEDED);
    }


    @Autowired
    FinishedApprovals approvals;


    @Test
    @DisplayName("사람이 승인해 범위 안에 실행이 끝난 끝남, 실패, 결과 모름만 나오고 거절, 만료, 기다림, 범위 앞, 남의 줄은 빠진다")
    void onlyDecidedAndExecuted() {
        AgentExecution origin = run(FROM.plusSeconds(10));
        fixture.action(origin, "gmail", "send_mail", "WRITE", "SUCCEEDED", FROM.plusSeconds(20), FROM.plusSeconds(30));
        fixture.action(origin, "gmail", "send_mail", "WRITE", "FAILED", FROM.plusSeconds(20), FROM.plusSeconds(40));
        fixture.action(origin, "gmail", "send_mail", "WRITE", "UNKNOWN", FROM.plusSeconds(20), FROM.plusSeconds(50));
        fixture.action(origin, "gmail", "send_mail", "WRITE", "REJECTED", FROM.plusSeconds(20), null);
        fixture.action(origin, "gmail", "send_mail", "WRITE", "EXPIRED", null, null);
        fixture.action(origin, "gmail", "send_mail", "WRITE", "PENDING", null, null);
        fixture.action(origin, "gmail", "send_mail", "WRITE", "SUCCEEDED", FROM.minusSeconds(60), FROM.minusMillis(1));
        CurrentUser stranger = fixture.user();
        Agent strangerAgent = fixture.agent(stranger, "남의 비서");
        AgentExecution foreign = fixture.root(stranger, strangerAgent, fixture.room(stranger, strangerAgent, FROM), FROM.plusSeconds(5),
            FROM.plusSeconds(6), ExecutionStatus.SUCCEEDED);
        fixture.action(foreign, "gmail", "send_mail", "WRITE", "SUCCEEDED", FROM.plusSeconds(20), FROM.plusSeconds(30));

        assertThat(approvals.since(owner.id(), FROM))
            .extracting(FinishedApproval::status, FinishedApproval::originExecutionId, FinishedApproval::conversationId,
                FinishedApproval::toolName, FinishedApproval::contentDraft)
            .containsExactly(
                tuple(ActionStatus.SUCCEEDED, origin.id(), room.id(), "send_mail", false),
                tuple(ActionStatus.FAILED, origin.id(), room.id(), "send_mail", false),
                tuple(ActionStatus.UNKNOWN, origin.id(), room.id(), "send_mail", false));
        assertThat(approvals.since(owner.id(), FROM))
            .allSatisfy(approval -> {
                assertThat(approval.title()).isNotBlank();
                assertThat(approval.pluginName()).isNotBlank();
            });
    }
}

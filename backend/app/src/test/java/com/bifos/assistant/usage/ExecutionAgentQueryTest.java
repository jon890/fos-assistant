package com.bifos.assistant.usage;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FinishedWorkFixture;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.application.ExecutionAgentQuery;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.List;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 사람이 있는 루트를 고르는 읽기. 줄이 없는 루트는 사람이 없는 쪽이다. */
@BackendIntegrationTest
class ExecutionAgentQueryTest {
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
    ExecutionAgentQuery query;


    @Test
    @DisplayName("사람이 있는 루트만 남고 사람이 없는 루트와 없는 번호는 빠진다")
    void attendedRoots() {
        AgentExecution attended = run(FROM.plusSeconds(10));
        AgentExecution scheduled = run(FROM.plusSeconds(20));
        fixture.unattended(scheduled);

        assertThat(query.attendedRoots(List.of(attended.id(), scheduled.id(), -1L))).containsExactly(attended.id());
    }
}

package com.bifos.assistant.followup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.followup.application.service.ClosedFollowUps;
import com.bifos.assistant.followup.application.dto.ClosedFollowUp;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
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

/** 완료한 일이 읽는 닫은 할 일(docs/features/chat/todo-screen/design.md 의 「줄이 되는 것과 되지 않는 것(PR1)」). */
@BackendIntegrationTest
class ClosedFollowUpsTest {
    private static final Instant FROM = Instant.parse("2026-11-27T15:00:00Z");
    /** 범위 끝 순간이다. 이 순간에 닫은 줄은 들지 않는다. */
    private static final Instant TO = FROM.plusSeconds(7 * 86400);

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
    ClosedFollowUps closed;


    @Test
    @DisplayName("범위 첫 순간부터 끝 순간 전까지 끝내거나 그만둔 자기 할 일만 닫은 시각 내림차순으로 나오고 끝 순간에 닫은 할 일은 빠진다")
    void onlyClosedSince() {
        AgentExecution answer = run(FROM.plusSeconds(60));
        fixture.followUp(owner, room, answer, "우유 사기", "DONE", FROM.plusSeconds(120));
        fixture.followUp(owner, null, null, "병원 예약", "DROPPED", FROM);
        fixture.followUp(owner, null, null, "범위 앞", "DONE", FROM.minusMillis(1));
        fixture.followUp(owner, null, null, "거절한 제안", "REJECTED", FROM.plusSeconds(300));
        fixture.followUp(owner, null, null, "열린 할 일", "OPEN", null);
        fixture.followUp(owner, null, null, "받기 전 제안", "PROPOSED", null);
        CurrentUser stranger = fixture.user();
        fixture.followUp(stranger, null, null, "남의 할 일", "DONE", FROM.plusSeconds(60));
        fixture.followUp(owner, null, null, "범위 끝에 닫은 할 일", "DONE", TO);

        assertThat(closed.between(owner.id(), FROM, TO))
            .extracting(ClosedFollowUp::title, ClosedFollowUp::status, ClosedFollowUp::proposedByExecutionId)
            .containsExactly(
                tuple("우유 사기", FollowUpStatus.DONE, answer.id()),
                tuple("병원 예약", FollowUpStatus.DROPPED, null));
    }
}

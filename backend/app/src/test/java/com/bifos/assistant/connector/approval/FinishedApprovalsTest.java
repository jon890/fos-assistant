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
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 완료한 일이 읽는 끝난 승인 줄(todo-screen 스펙 DECISION24, work-tree 스펙 DECISION16, DECISION17). */
@BackendIntegrationTest
class FinishedApprovalsTest {
    private static final Instant FROM = Instant.parse("2026-11-27T15:00:00Z");
    /** 범위 끝 순간이다. 이 순간에 끝난 줄은 들지 않는다. */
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
    FinishedApprovals approvals;


    @Test
    @DisplayName("범위 안에 끝난 끝남, 실패, 확인한 결과 모름, 사람이 거절한 줄, 만료, 확인한 실행하지 못한 줄이 끝난 시각 순으로 나오고 확인 전 줄, 열린 넘기기, 새 카드가 닫은 줄, 원고 바뀜, 옛 줄, 범위 밖, 남의 줄은 빠진다")
    void endedRowsOnly() {
        AgentExecution origin = run(FROM.plusSeconds(10));
        UUID done = fixture.action(origin, "gmail", "send_mail", "WRITE", "SUCCEEDED", FROM.plusSeconds(20), FROM.plusSeconds(30));
        UUID failed = fixture.action(origin, "gmail", "send_mail", "WRITE", "FAILED", FROM.plusSeconds(20), FROM.plusSeconds(40));
        UUID unknown = fixture.action(origin, "gmail", "send_mail", "WRITE", "UNKNOWN", FROM.plusSeconds(20), FROM.plusSeconds(50));
        fixture.acknowledge(unknown, FROM.plusSeconds(55));
        fixture.action(origin, "gmail", "send_mail", "WRITE", "UNKNOWN", FROM.plusSeconds(20), FROM.plusSeconds(51));
        UUID declined = fixture.action(origin, "gmail", "send_mail", "WRITE", "REJECTED", FROM.plusSeconds(60), null);
        UUID expired = fixture.action(origin, "gmail", "send_mail", "WRITE", "EXPIRED", FROM.plusSeconds(70), null);
        UUID policy = fixture.action(origin, "gmail", "send_mail", "WRITE", "REJECTED", FROM.plusSeconds(80), null);
        fixture.refuse(policy, "policy_denied", FROM.plusSeconds(90));
        UUID waitingRefusal = fixture.action(origin, "gmail", "send_mail", "WRITE", "REJECTED", FROM.plusSeconds(80), null);
        fixture.refuse(waitingRefusal, "not_executable", null);
        UUID migrated = fixture.action(origin, "gmail", "send_mail", "WRITE", "REJECTED", FROM.plusSeconds(80), null);
        fixture.refuse(migrated, "not_executable", FROM.plusSeconds(80));
        UUID replaced = fixture.action(origin, "gmail", "send_mail", "WRITE", "REJECTED", FROM.plusSeconds(80), null);
        fixture.refuse(replaced, "replaced", null);
        UUID stale = fixture.action(origin, "gmail", "send_mail", "WRITE", "REJECTED", FROM.plusSeconds(80), null);
        fixture.refuse(stale, "draft_stale", null);
        UUID openHandoff = fixture.action(origin, "gmail", "send_mail", "WRITE", "SUCCEEDED", FROM.plusSeconds(20), FROM.plusSeconds(30));
        fixture.handoffOn(openHandoff, FROM.plusSeconds(30), null);
        fixture.action(origin, "gmail", "send_mail", "WRITE", "PENDING", null, null);
        fixture.action(origin, "gmail", "send_mail", "WRITE", "SUCCEEDED", FROM.minusSeconds(60), FROM.minusMillis(1));
        fixture.action(origin, "gmail", "send_mail", "WRITE", "SUCCEEDED", TO.minusSeconds(60), TO);
        CurrentUser stranger = fixture.user();
        Agent strangerAgent = fixture.agent(stranger, "남의 비서");
        AgentExecution foreign = fixture.root(stranger, strangerAgent, fixture.room(stranger, strangerAgent, FROM), FROM.plusSeconds(5),
            FROM.plusSeconds(6), ExecutionStatus.SUCCEEDED);
        fixture.action(foreign, "gmail", "send_mail", "WRITE", "SUCCEEDED", FROM.plusSeconds(20), FROM.plusSeconds(30));

        List<FinishedApproval> found = approvals.between(owner.id(), FROM, TO);

        assertThat(found)
            .extracting(FinishedApproval::publicId, FinishedApproval::status, FinishedApproval::errorCode, FinishedApproval::endedAt)
            .containsExactly(
                tuple(done, ActionStatus.SUCCEEDED, null, FROM.plusSeconds(30)),
                tuple(failed, ActionStatus.FAILED, null, FROM.plusSeconds(40)),
                tuple(unknown, ActionStatus.UNKNOWN, null, FROM.plusSeconds(55)),
                tuple(declined, ActionStatus.REJECTED, null, FROM.plusSeconds(60)),
                tuple(expired, ActionStatus.EXPIRED, null, FROM.plusSeconds(70)),
                tuple(policy, ActionStatus.REJECTED, "policy_denied", FROM.plusSeconds(90)));
        assertThat(found).allSatisfy(approval -> {
            assertThat(approval.title()).isNotBlank();
            assertThat(approval.pluginName()).isNotBlank();
            assertThat(approval.originExecutionId()).isEqualTo(origin.id());
            assertThat(approval.conversationId()).isEqualTo(room.id());
        });
    }


    @Test
    @DisplayName("만든 지 7일이 지난 승인도 범위 안에 확인하거나 넘기기를 닫으면 끝난 시각이 그 시각으로 나온다")
    void lateAcknowledgeAndHandoffClose() {
        AgentExecution origin = run(FROM.minusSeconds(10 * 86400));
        Instant old = FROM.minusSeconds(10 * 86400);
        UUID acknowledged = fixture.action(origin, "gmail", "send_mail", "WRITE", "UNKNOWN", old.plusSeconds(60), old.plusSeconds(70));
        fixture.acknowledge(acknowledged, FROM.plusSeconds(100));
        UUID closed = fixture.action(origin, "naver", "fill_order", "WRITE", "SUCCEEDED", old.plusSeconds(60), old.plusSeconds(80));
        fixture.handoffOn(closed, old.plusSeconds(80), FROM.plusSeconds(200));

        assertThat(approvals.between(owner.id(), FROM, TO))
            .extracting(FinishedApproval::publicId, FinishedApproval::endedAt)
            .containsExactly(tuple(acknowledged, FROM.plusSeconds(100)), tuple(closed, FROM.plusSeconds(200)));
    }
}

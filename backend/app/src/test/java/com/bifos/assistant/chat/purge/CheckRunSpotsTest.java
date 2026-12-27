package com.bifos.assistant.chat.purge;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.purge.application.service.CheckRunSpots;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 정리기가 다 쓴 점검 자리만 지운 것으로 적는지 본다(ADR-20261203 / check-run-spot). 갱신 질의가 MySQL 문법을 지나는지는
 * {@code RepositoryQuerySweepTest} 가 MySQL 에서 본다.
 */
@BackendIntegrationTest
class CheckRunSpotsTest {

    @Autowired
    CheckRunSpots spots;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    TurnCancellation turns;

    @Autowired
    JdbcTemplate jdbc;

    private AppUser user;
    private Agent agent;


    @BeforeEach
    void setUp() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        user = users.save(AppUser.of("spot-" + suffix + "@example.com", "자리", 1L, UserRole.MEMBER));
        agent = agents.save(Agent.of(
            "spot-" + suffix,
            "커리어",
            "spot-" + suffix,
            "http://agent-runtime.test/p/spot-" + suffix,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            user.id()));
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM connector_action WHERE user_id = ?", user.id());
        jdbc.update("DELETE FROM agent_execution WHERE user_id = ?", user.id());
        jdbc.update("DELETE FROM conversation WHERE user_id = ?", user.id());
        agents.deleteById(agent.id());
        users.deleteById(user.id());
    }


    @Test
    @DisplayName("열린 승인과 넘기기, 도는 실행이 없는 점검 자리는 지운 것이 된다")
    void closesSpotWithoutHolds() {
        Conversation spot = spot();

        assertThat(spots.tryClose(spot.id())).isTrue();

        assertThat(deletedAt(spot)).isNotNull();
        assertThat(spots.tryClose(spot.id())).as("이미 지운 자리").isFalse();
    }


    @Test
    @DisplayName("열린 승인이 있으면 남고, 결정한 뒤 다음 turn 으로 전했다고 적어야 지운 것이 된다")
    void keepsSpotUntilApprovalIsDecidedAndDelivered() {
        Conversation spot = agedSpot();
        UUID action = insertAction(spot, "PENDING");

        spots.runScheduled();
        assertThat(deletedAt(spot)).as("열린 승인").isNull();

        jdbc.update("UPDATE connector_action SET status = 'SUCCEEDED' WHERE public_id = ?", bytes(action));
        spots.runScheduled();
        assertThat(deletedAt(spot)).as("결과를 아직 다음 turn 에 전하지 않은 승인").isNull();

        jdbc.update("UPDATE connector_action SET result_delivered_at = ? WHERE public_id = ?",
            Timestamp.from(Instant.now()), bytes(action));
        spots.runScheduled();
        assertThat(deletedAt(spot)).as("결과를 전한 승인").isNotNull();
    }


    @Test
    @DisplayName("정리기는 갓 만들어 아직 turn 잠금을 잡지 않은 자리를 지우지 않는다")
    void scanSkipsFreshSpotBeforeTurnLock() {
        Conversation fresh = spot();
        Conversation aged = agedSpot();

        spots.runScheduled();

        assertThat(deletedAt(fresh)).as("살펴보기가 곧 잠금을 잡을 자리").isNull();
        assertThat(deletedAt(aged)).isNotNull();
    }


    @Test
    @DisplayName("거절된 승인은 기다리지 않는다")
    void doesNotWaitForRejectedApproval() {
        Conversation spot = spot();
        insertAction(spot, "REJECTED");

        assertThat(spots.tryClose(spot.id())).isTrue();
    }


    @Test
    @DisplayName("닫지 않은 넘기기가 있으면 남고 닫으면 지운 것이 된다")
    void keepsSpotWhileHandoffIsOpen() {
        Conversation spot = spot();
        UUID action = insertAction(spot, "REJECTED");
        jdbc.update("UPDATE connector_action SET handoff_need = 'LOGIN', handoff_at = ? WHERE public_id = ?",
            Timestamp.from(Instant.now()), bytes(action));

        assertThat(spots.tryClose(spot.id())).isFalse();

        jdbc.update("UPDATE connector_action SET handoff_closed_at = ? WHERE public_id = ?",
            Timestamp.from(Instant.now()), bytes(action));
        assertThat(spots.tryClose(spot.id())).isTrue();
    }


    @Test
    @DisplayName("도는 실행이 있거나 turn 잠금이 잡혀 있으면 남는다")
    void keepsSpotWhileRunning() {
        Conversation spot = spot();
        AgentExecution running = executions.save(AgentExecution.builder()
            .userId(user.id())
            .conversationId(spot.id())
            .agentId(agent.id())
            .profileName(agent.hermesProfile())
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(Instant.now())
            .build());

        assertThat(spots.tryClose(spot.id())).as("도는 실행").isFalse();

        executions.delete(running);
        TurnHandle handle = turns.openBackground(user.id(), spot.id());
        try {
            assertThat(spots.tryClose(spot.id())).as("잡힌 turn 잠금").isFalse();
        } finally {
            turns.close(handle);
        }
        assertThat(spots.tryClose(spot.id())).isTrue();
    }


    @Test
    @DisplayName("기본 대화와 옛 점검 대화, 보통 대화는 정리기가 지우지 않는다")
    void neverClosesOtherPurposes() {
        Conversation room = conversations.save(Conversation.startedForRoom(user.id(), "기본 대화", agent.id(), Instant.now()));
        Conversation chat = conversations.save(Conversation.startedBy(user.id(), "보통 대화", agent.id(), Instant.now()));
        Conversation oldCheck = conversations.save(Conversation.startedBy(user.id(), "옛 점검", agent.id(), Instant.now()));
        jdbc.update("UPDATE conversation SET purpose = 'CHECK' WHERE id = ?", oldCheck.id());

        spots.runScheduled();

        assertThat(spots.tryClose(room.id())).isFalse();
        assertThat(spots.tryClose(chat.id())).isFalse();
        assertThat(spots.tryClose(oldCheck.id())).isFalse();
        assertThat(deletedAt(room)).isNull();
        assertThat(deletedAt(chat)).isNull();
        assertThat(deletedAt(oldCheck)).isNull();
    }


    @Test
    @DisplayName("쓰지 않은 자리는 잠금 없이 바로 지운 것이 된다")
    void closesUnusedSpot() {
        Conversation spot = spot();

        spots.closeUnused(spot.id());

        assertThat(deletedAt(spot)).isNotNull();
    }


    private Conversation spot() {
        return conversations.save(Conversation.startedForCheckRun(user.id(), "먼저 살펴보기 · 커리어", agent.id(), Instant.now()));
    }


    /** 정리기가 훑는 나이를 넘긴 자리다. */
    private Conversation agedSpot() {
        Conversation spot = spot();
        jdbc.update("UPDATE conversation SET created_at = ? WHERE id = ?",
            Timestamp.from(Instant.now().minus(Duration.ofHours(1))), spot.id());
        return spot;
    }


    private Instant deletedAt(Conversation conversation) {
        return conversations.findById(conversation.id()).orElseThrow().deletedAt();
    }


    /** 그 자리에 그 상태의 승인 줄 하나를 넣는다. 승인 줄을 만드는 길은 커넥터 검사가 본다. */
    private UUID insertAction(Conversation conversation, String status) {
        UUID actionId = UUID.randomUUID();
        jdbc.update(
            """
                INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk,
                    approval_mode, decision, passed, status, origin_execution_id, conversation_id, dedupe_key,
                    args_json, args_sha256, expires_at, created_at)
                VALUES (?, ?, ?, 'demo', 'write_note', 'mcp__demo__write_note', 'WRITE', 'REQUIRED', 'NEEDS_APPROVAL',
                    FALSE, ?, 0, ?, ?, '{"text":"안녕"}', 'sha', ?, ?)
                """,
            bytes(actionId),
            user.id(),
            agent.id(),
            status,
            conversation.id(),
            UUID.randomUUID().toString(),
            Timestamp.from(Instant.now().plusSeconds(3600)),
            Timestamp.from(Instant.now()));
        return actionId;
    }


    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16)
            .putLong(id.getMostSignificantBits())
            .putLong(id.getLeastSignificantBits())
            .array();
    }
}

package com.bifos.assistant.connector.handoff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.handoff.application.ElsewhereWaits;
import com.bifos.assistant.connector.handoff.application.dto.ElsewhereWaiting;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 기본 대화의 맡긴 일 카드 응답에 붙는 다른 대화의 기다리는 것을 본다(docs/features/single-chat-ui/design.md 의 「위 막대 한 줄(PR1)」).
 * 판정 줄은 각 경로가 남기는 모양으로 직접 넣는다.
 */
@BackendIntegrationTest
class ElsewhereWaitsTest {
    private static final String PROFILE = "elsewhere-waits-test";
    private static final String CONNECTOR = "elsewhere-shop";
    private static final Instant NOW = Instant.parse("2026-11-30T00:00:00Z");

    @Autowired
    ElsewhereWaits elsewhere;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    JdbcTemplate jdbc;

    private AppUser owner;
    private Agent agent;
    private Conversation room;


    @BeforeEach
    void setUp() {
        cleanup();
        owner = users.save(AppUser.of("elsewhere-waits@example.com", "주인", 1L, UserRole.MEMBER));
        agent = McpCallSigner.agentFor(agents, PROFILE);
        room = conversations.save(Conversation.startedForRoom(owner.id(), "다른 대화 검사 방", agent.id(), NOW));
    }


    @AfterEach
    void tearDown() {
        cleanup();
    }


    @Test
    @DisplayName("기본 대화를 물으면 보관함 대화마다 기다리는 승인과 열린 넘기기를 세고, 로그인 카드와 끝난 줄, 지운 대화, 기본 대화 자신의 줄은 뺀다")
    void countsArchivedWaiting() {
        Conversation shopping = archived("다른 대화 검사 쇼핑", NOW.minusSeconds(60));
        Conversation mail = archived("다른 대화 검사 메일", NOW.minusSeconds(30));
        Conversation gone = archived("다른 대화 검사 지운 것", NOW);
        action(shopping, "PENDING", null, null);
        action(shopping, "UNKNOWN", null, null);
        action(shopping, null, "LOGIN", null);
        action(shopping, null, "LOGIN", NOW);
        action(shopping, "SUCCEEDED", null, null);
        action(mail, "REJECTED", null, null);
        action(mail, null, "CAPTCHA", null);
        action(gone, "PENDING", null, null);
        action(room, "PENDING", null, null);
        jdbc.update("UPDATE conversation SET deleted_at = ? WHERE id = ?", Timestamp.from(NOW), gone.id());

        List<ElsewhereWaiting> waiting = elsewhere.of(user(), room);

        assertThat(waiting)
            .extracting(ElsewhereWaiting::conversationId, ElsewhereWaiting::title, ElsewhereWaiting::approvals,
                ElsewhereWaiting::handoffs)
            .containsExactly(
                tuple(mail.publicId(), "다른 대화 검사 메일", 0, 1),
                tuple(shopping.publicId(), "다른 대화 검사 쇼핑", 2, 0));
    }


    @Test
    @DisplayName("주인이 확인한 결과를 모르는 승인은 세지 않고, 같은 줄의 열린 넘기기는 넘기기로 센다")
    void skipsAcknowledgedUnknown() {
        Conversation shopping = archived("다른 대화 검사 쇼핑", NOW);
        Conversation mail = archived("다른 대화 검사 메일", NOW.minusSeconds(30));
        action(shopping, "UNKNOWN", null, null);
        acknowledge(action(shopping, "UNKNOWN", "TAB_CHECK", null));
        acknowledge(action(mail, "UNKNOWN", null, null));

        assertThat(elsewhere.of(user(), room))
            .extracting(ElsewhereWaiting::conversationId, ElsewhereWaiting::approvals, ElsewhereWaiting::handoffs)
            .containsExactly(tuple(shopping.publicId(), 1, 1));
    }


    @Test
    @DisplayName("기본 대화가 아닌 대화를 물으면 다른 대화에 기다리는 것이 있어도 비어 있다")
    void emptyForArchived() {
        Conversation shopping = archived("다른 대화 검사 쇼핑", NOW);
        Conversation mail = archived("다른 대화 검사 메일", NOW);
        action(mail, "PENDING", null, null);

        assertThat(elsewhere.of(user(), shopping)).isEmpty();
    }


    private Conversation archived(String title, Instant updatedAt) {
        Conversation conversation = conversations.save(Conversation.startedBy(owner.id(), title, agent.id(), NOW.minusSeconds(600)));
        jdbc.update("UPDATE conversation SET updated_at = ? WHERE id = ?", Timestamp.from(updatedAt), conversation.id());
        return conversations.findById(conversation.id()).orElseThrow();
    }


    private void acknowledge(byte[] publicId) {
        jdbc.update("UPDATE connector_action SET acknowledged_at = ? WHERE public_id = ?", Timestamp.from(NOW), publicId);
    }


    private byte[] action(Conversation conversation, String status, String need, Instant closedAt) {
        AgentExecution origin = executions.save(AgentExecution.builder()
            .userId(owner.id())
            .conversationId(conversation.id())
            .agentId(agent.id())
            .profileName(PROFILE)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .timing(NOW.minusSeconds(120), NOW.minusSeconds(100))
            .build());
        UUID publicId = UUID.randomUUID();
        byte[] bytes = ByteBuffer.allocate(16)
            .putLong(publicId.getMostSignificantBits())
            .putLong(publicId.getLeastSignificantBits())
            .array();
        jdbc.update(
            "INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk, decision,"
                + " passed, status, origin_execution_id, conversation_id, dedupe_key, args_sha256, created_at, handoff_need,"
                + " handoff_at, handoff_closed_at, handoff_outcome)"
                + " VALUES (?, ?, ?, ?, 'search_products', 'mcp__elsewhere_shop__search_products', 'READ',"
                + " 'ALLOWED', TRUE, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            bytes, owner.id(), agent.id(), CONNECTOR, status, origin.id(), conversation.id(), UUID.randomUUID().toString(),
            "0".repeat(64), Timestamp.from(origin.startedAt()), need, need == null ? null : Timestamp.from(origin.startedAt()),
            closedAt == null ? null : Timestamp.from(closedAt), closedAt == null ? null : "STOPPED");
        return bytes;
    }


    private CurrentUser user() {
        return new CurrentUser(owner.id(), owner.email(), "주인", 1L, UserRole.MEMBER);
    }


    private void cleanup() {
        jdbc.update("DELETE FROM connector_action WHERE connector_id = ?", CONNECTOR);
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
        jdbc.update("DELETE FROM conversation WHERE title LIKE '다른 대화 검사%'");
        jdbc.update("DELETE FROM app_user WHERE email = 'elsewhere-waits@example.com'");
    }
}

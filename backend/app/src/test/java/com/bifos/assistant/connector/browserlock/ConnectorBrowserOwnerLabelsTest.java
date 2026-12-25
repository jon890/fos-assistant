package com.bifos.assistant.connector.browserlock;

import com.bifos.assistant.browser.domain.BrowserKey;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.browser.lock.application.dto.BrowserHandedWork;
import com.bifos.assistant.browser.lock.application.dto.BrowserWork;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.browserlock.application.ConnectorBrowserOwnerLabels;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Duration;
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
 * 화면 위 띠에 보일 일의 이름을 고르는지 본다. 규칙은 {@code docs/features/browser/browser-lock/design.md} 의 「띠의 일 이름」 이다.
 */
@BackendIntegrationTest
class ConnectorBrowserOwnerLabelsTest {

    private static final String PROFILE = "owner-labels-test";
    private static final String CONNECTOR = "owner-labels";
    private static final String TITLE = "깃허브 이슈 등록";
    private static final String OTHER_TITLE = "다른 사람의 대화";
    private static final Instant NOW = Instant.parse("2026-12-08T03:00:00Z");
    private static final Instant STARTED = NOW.minus(Duration.ofHours(1));

    @Autowired
    ConnectorBrowserOwnerLabels labels;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock clock;

    private AppUser owner;
    private AppUser other;
    private Agent agent;
    private Conversation conversation;
    private AgentExecution origin;


    @BeforeEach
    void setUp() {
        cleanup();
        clock.set(NOW);
        owner = users.save(AppUser.of("owner-labels@example.com", "주인", 1L, UserRole.MEMBER));
        other = users.save(AppUser.of("owner-labels-other@example.com", "남", 1L, UserRole.MEMBER));
        agent = McpCallSigner.agentFor(agents, PROFILE);
        conversation = conversations.save(Conversation.startedBy(owner.id(), TITLE, agent.id(), NOW));
        origin = run(owner, conversation);
    }


    @Test
    @DisplayName("대화의 답이 쥐었으면 대화 제목과 그 대화의 공개 번호이고, 남의 실행 열쇠는 이름이 없다")
    void turnUsesConversationTitleOnlyForOwner() {
        assertThat(labels.work(new BrowserKey(owner.id(), BrowserTurnKeys.of(origin)), BrowserTurnKeys.of(origin)))
            .contains(new BrowserWork(TITLE, conversation.publicId(), null));

        Conversation theirs = conversations.save(Conversation.startedBy(other.id(), OTHER_TITLE, agent.id(), NOW));
        AgentExecution theirRun = run(other, theirs);
        assertThat(labels.work(new BrowserKey(owner.id(), BrowserTurnKeys.of(theirRun)), BrowserTurnKeys.of(theirRun))).isEmpty();
    }


    @Test
    @DisplayName("먼저 살펴보기의 점검 자리면 「먼저 살펴보기」 이고 열 수 없어 대화 번호가 없다")
    void checkRunHasNoConversationLink() {
        Conversation check = conversations.save(Conversation.startedForCheckRun(owner.id(), TITLE, agent.id(), NOW));
        AgentExecution checkRun = run(owner, check);

        assertThat(labels.work(new BrowserKey(owner.id(), BrowserTurnKeys.of(checkRun)), BrowserTurnKeys.of(checkRun))).contains(new BrowserWork("먼저 살펴보기", null, null));
    }


    @Test
    @DisplayName("승인한 실행이 쥐었으면 그 승인 카드의 이름과 대화이고, 남의 승인 카드는 이름이 없다")
    void approvalUsesCardTitle() {
        UUID mine = card(owner, null, NOW.minusSeconds(10));

        assertThat(labels.work(new BrowserKey(owner.id(), BrowserTurnKeys.action(mine)), BrowserTurnKeys.action(mine))).contains(new BrowserWork(CONNECTOR, conversation.publicId(), null));
        assertThat(labels.work(new BrowserKey(other.id(), BrowserTurnKeys.action(mine)), BrowserTurnKeys.action(mine))).isEmpty();
    }


    @Test
    @DisplayName("부탁받은 차례는 가장 최근 부탁 카드의 사이트와 단계, 그 카드 번호와 남은 카드 수이고 남의 카드는 세지 않는다")
    void handedPicksLatestCardAndCountsRest() {
        card(owner, "LOGIN", NOW.minusSeconds(60));
        UUID latest = card(owner, "PAYMENT", NOW.minusSeconds(30));
        Conversation theirs = conversations.save(Conversation.startedBy(other.id(), OTHER_TITLE, agent.id(), NOW));
        cardIn(other, theirs, run(other, theirs), "CAPTCHA", NOW.minusSeconds(5));

        assertThat(labels.handed(BrowserTurnKeys.browser(origin), STARTED, null))
            .contains(new BrowserHandedWork(new BrowserWork(CONNECTOR + " 결제", conversation.publicId(), latest), 1));
        assertThat(labels.handed(BrowserTurnKeys.browser(origin), NOW, null)).isEmpty();
        assertThat(labels.handed(browser(owner.id(), "subtask:1"), STARTED, null)).as("다른 일의 브라우저에는 이 카드가 보이지 않는다").isEmpty();
    }


    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM connector_action WHERE connector_id = ?", CONNECTOR);
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
        jdbc.update("DELETE FROM conversation WHERE title IN (?, ?)", TITLE, OTHER_TITLE);
        jdbc.update("DELETE FROM app_user WHERE email LIKE 'owner-labels%@example.com'");
    }


    private AgentExecution run(AppUser user, Conversation where) {
        return executions.save(AgentExecution.builder()
            .userId(user.id())
            .conversationId(where.id())
            .agentId(agent.id())
            .profileName(PROFILE)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .timing(NOW.minusSeconds(120), NOW.minusSeconds(60))
            .build());
    }


    private UUID card(AppUser user, String need, Instant at) {
        return cardIn(user, conversation, origin, need, at);
    }


    private UUID cardIn(AppUser user, Conversation where, AgentExecution from, String need, Instant at) {
        UUID publicId = UUID.randomUUID();
        jdbc.update(
            "INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk, decision,"
                + " passed, status, origin_execution_id, conversation_id, dedupe_key, args_sha256, created_at, handoff_need, handoff_at)"
                + " VALUES (?, ?, ?, ?, 'buy', 'mcp__owner_labels__buy', 'READ', 'ALLOWED', TRUE, 'SUCCEEDED', ?, ?, ?, ?, ?, ?, ?)",
            bytes(publicId), user.id(), agent.id(), CONNECTOR, from.id(), where.id(), UUID.randomUUID().toString(), "0".repeat(64),
            Timestamp.from(at), need, need == null ? null : Timestamp.from(at));
        return publicId;
    }


    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }
}

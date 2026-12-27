package com.bifos.assistant.connector.browserlock;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwner;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.payment.domain.PaymentEntry;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import java.util.Set;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import com.bifos.assistant.browser.simpleauth.application.SimpleAuths;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthCardState.Step;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.browserlock.application.ConnectorBrowserHumanCards;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.browser.application.port.BrowserScreenCards;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 열린 브라우저 넘기기 카드가 사람 차지를 만드는지 본다. 규칙은 {@code docs/features/browser/browser-lock/design.md} 의 「주인 판정」 과 스펙
 * DECISION16 이다.
 */
@BackendIntegrationTest
class ConnectorBrowserHumanCardsTest {

    private static final String PROFILE = "human-cards-test";
    private static final String TITLE = "사람 차지 카드 대화";
    private static final Instant NOW = Instant.parse("2026-12-08T03:00:00Z");
    private static final Instant STARTED = NOW.minus(Duration.ofHours(1));

    @Autowired
    ConnectorBrowserHumanCards cards;

    @Autowired
    BrowserScreenCards screens;

    @Autowired
    BrowserOwnership owners;

    @Autowired
    BrowserTurns turns;

    @Autowired
    BrowserLogins logins;

    @Autowired
    SimpleAuths auths;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ConnectorActionRepository actions;

    @Autowired
    PaymentFlowCodec codec;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock clock;

    private AppUser owner;
    private Agent agent;
    private Conversation conversation;
    private AgentExecution origin;


    @BeforeEach
    void setUp() {
        cleanup();
        clock.set(NOW);
        owner = users.save(AppUser.of("human-cards@example.com", "주인", 1L, UserRole.MEMBER));
        agent = McpCallSigner.agentFor(agents, PROFILE);
        conversation = conversations.save(Conversation.startedBy(owner.id(), TITLE, agent.id(), NOW));
        origin = executions.save(AgentExecution.builder()
            .userId(owner.id())
            .conversationId(conversation.id())
            .agentId(agent.id())
            .profileName(PROFILE)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .timing(NOW.minusSeconds(120), NOW.minusSeconds(60))
            .build());
    }


    @Test
    @DisplayName("이번 켜기 뒤에 열린 결제 카드는 사람 차지를 만들고, 닫히면 만들지 않는다")
    void openPaymentCardHolds() {
        UUID card = card("PAYMENT", NOW.minusSeconds(30), null);

        assertThat(cards.holding(owner.id(), STARTED, null)).isNotEmpty();

        jdbc.update("UPDATE connector_action SET handoff_closed_at = ?, handoff_outcome = 'DONE' WHERE public_id = ?",
            Timestamp.from(NOW), bytes(card));
        assertThat(cards.holding(owner.id(), STARTED, null)).isEmpty();
    }


    @Test
    @DisplayName("만료를 확인해 비서가 주문 내역을 읽는 결제 카드는 사람 차지를 만들지 않지만, 다른 카드가 함께 열려 있으면 그 카드가 닫힐 때까지 사람 차지다")
    void otherOpenCardKeepsHumanTurnWhileReadingOrders() {
        UUID expired = card("PAYMENT", NOW.minusSeconds(30), null);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            ConnectorAction first = actions.findByPublicId(expired).orElseThrow();
            first.joinPayment(null);
            var sources = Set.of(PaymentOrderReport.Source.ORDERS);
            codec.seal(first, PaymentFlow.orderSheet(new PaymentFlow.Scope(null, conversation.id()), NOW, null)
                .lookingUp(new PaymentFlow.Lookup(UUID.randomUUID(), sources, PaymentEntry.OPEN, NOW, false)), NOW);
        });
        assertThat(cards.holding(owner.id(), STARTED, null)).isEmpty();

        UUID other = card("CAPTCHA", NOW.minusSeconds(10), null);
        assertThat(cards.holding(owner.id(), STARTED, null)).isNotEmpty();

        jdbc.update("UPDATE connector_action SET handoff_closed_at = ?, handoff_outcome = 'DONE' WHERE public_id = ?",
            Timestamp.from(NOW), bytes(other));
        assertThat(cards.holding(owner.id(), STARTED, null)).isEmpty();
    }


    @Test
    @DisplayName("가져오기의 결과인 사람이 쓰는 중 카드, 연결 카드, 이번 켜기 전의 카드는 사람 차지를 만들지 않는다")
    void ignoresHumanBrowserConnectionAndEarlierCards() {
        card("HUMAN_BROWSER", NOW.minusSeconds(30), null);
        card("CONNECTION", NOW.minusSeconds(30), null);
        card("CAPTCHA", STARTED.minusSeconds(60), null);

        assertThat(cards.holding(owner.id(), STARTED, null)).isEmpty();
    }


    @ParameterizedTest
    @ValueSource(strings = {"LOGIN", "SIMPLE_AUTH"})
    @DisplayName("로그인과 간편인증 카드는 띄운 뒤 10분 동안, 그 뒤에는 최근 원격 화면 입력이 있을 때 사람 차지다")
    void signInCardHoldsForTenMinutes(String need) {
        card(need, NOW.minus(Duration.ofMinutes(5)), null);
        assertThat(cards.holding(owner.id(), STARTED, null)).isNotEmpty();

        clock.set(NOW.plus(Duration.ofMinutes(6)));
        assertThat(cards.holding(owner.id(), STARTED, null)).isEmpty();
        assertThat(cards.holding(owner.id(), STARTED, NOW.plus(Duration.ofMinutes(4)))).isNotEmpty();
    }


    @ParameterizedTest
    @ValueSource(strings = {"LOGIN", "SIMPLE_AUTH"})
    @DisplayName("뜬 지 10분이 지난 로그인과 간편인증 카드도 화면을 열면 사람이 입력할 수 있고, 그 뒤 10분 동안 아무것도 하지 않으면 다시 놓는다")
    void openingScreenOfOldCardAcceptsInput(String need) {
        jdbc.update("INSERT INTO user_browser (user_id, status, profile_key, last_active_at, started_at, created_at, updated_at, version)"
            + " VALUES (?, 'RUNNING', ?, ?, ?, ?, ?, 0)", owner.id(), "d".repeat(64), Timestamp.from(STARTED), Timestamp.from(STARTED),
            Timestamp.from(STARTED), Timestamp.from(STARTED));
        card(need, NOW.minus(Duration.ofMinutes(11)), null);
        assertThat(owners.refreshed(new BrowserSeat(owner.id(), 1))).isEqualTo(BrowserOwner.NONE);

        owners.screenOpened(BrowserKeys.browser(owner.id()));

        assertThat(owners.owner(new BrowserSeat(owner.id(), 1))).as("화면을 열면 바로 입력을 받는다").isEqualTo(BrowserOwner.HUMAN);
        clock.set(NOW.plus(Duration.ofMinutes(9)));
        assertThat(owners.refreshed(new BrowserSeat(owner.id(), 1))).isEqualTo(BrowserOwner.HUMAN);
        clock.set(NOW.plus(Duration.ofMinutes(11)));
        assertThat(owners.refreshed(new BrowserSeat(owner.id(), 1))).isEqualTo(BrowserOwner.NONE);
    }


    @Test
    @DisplayName("오래된 간편인증 카드가 놓은 브라우저를 다른 일이 새로 받은 뒤에는 화면을 열어도 입력을 받지 않고, 넘긴 화면이 이미 없다고 답한다")
    void openingScreenAfterOtherWorkSaysPassed() {
        jdbc.update("INSERT INTO user_browser (user_id, status, profile_key, last_active_at, started_at, created_at, updated_at, version)"
            + " VALUES (?, 'RUNNING', ?, ?, ?, ?, ?, 0)", owner.id(), "d".repeat(64), Timestamp.from(STARTED), Timestamp.from(STARTED),
            Timestamp.from(STARTED), Timestamp.from(STARTED));
        UUID card = card("SIMPLE_AUTH", NOW.minus(Duration.ofMinutes(11)), null);
        assertThat(owners.refreshed(new BrowserSeat(owner.id(), 1))).isEqualTo(BrowserOwner.NONE);
        assertThat(owners.screenPassed(new BrowserSeat(owner.id(), 1), card)).as("다른 일이 받기 전이면 다시 열어 입력할 수 있다").isFalse();

        assertThat(turns.request(owner.id(), "turn:987654321", null, false).granted()).isTrue();
        owners.screenOpened(BrowserKeys.browser(owner.id()));

        assertThat(owners.owner(new BrowserSeat(owner.id(), 1))).as("사람 차지가 되지 않는다").isEqualTo(BrowserOwner.AGENT);
        assertThat(owners.screenPassed(new BrowserSeat(owner.id(), 1), card)).isTrue();
        assertThat(owners.screenPassed(new BrowserSeat(owner.id(), 1), UUID.randomUUID())).as("없는 카드").isFalse();
    }


    @Test
    @DisplayName("서버에 진행 기록이 없는 오래된 로그인 카드를 조회해도 브라우저 차례를 막지 않는다")
    void viewingOldLoginDoesNotHold() {
        UUID key = card("LOGIN", NOW.minus(Duration.ofMinutes(11)), null);

        assertThat(cards.holding(owner.id(), STARTED, null)).isEmpty();
        logins.view(browser(owner.id()), key, null, origin.id());

        assertThat(cards.holding(owner.id(), STARTED, null)).isEmpty();
    }


    @Test
    @DisplayName("오래된 간편인증 카드를 조회하거나 자동 요청이 진행 기록을 만들어도 브라우저 차례를 막지 않는다")
    void viewingOrAutomaticallyRequestingOldSimpleAuthDoesNotHold() {
        UUID key = card("SIMPLE_AUTH", NOW.minus(Duration.ofMinutes(11)), null);
        SimpleAuthPlan plan = new SimpleAuthPlan("example.com", List.of(new SimpleAuthPlan.Target("app", "인증 앱")), List.of(),
            new SimpleAuthPlan.Target("submit", "인증 요청"), null);

        assertThat(cards.holding(owner.id(), STARTED, null)).isEmpty();
        auths.view(browser(owner.id()), key, "example.com", plan);

        assertThat(cards.holding(owner.id(), STARTED, null)).isEmpty();
        assertThat(auths.submit(browser(owner.id()), key, "example.com", plan, null, new SimpleAuthValues(Map.of()), origin.id(), origin.id()).step())
            .isEqualTo(Step.FORM);

        assertThat(cards.holding(owner.id(), STARTED, null)).isEmpty();
    }


    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM connector_action WHERE connector_id = 'human-cards'");
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
        jdbc.update("DELETE FROM user_browser WHERE user_id IN (SELECT id FROM app_user WHERE email LIKE 'human-cards%@example.com')");
        jdbc.update("DELETE FROM conversation WHERE title = ?", TITLE);
        jdbc.update("DELETE FROM app_user WHERE email LIKE 'human-cards%@example.com'");
    }


    @Test
    @DisplayName("원격 화면은 요청자의 열린 카드로만 찾아 그 카드를 띄운 일의 브라우저를 주고, 남의 카드, 닫힌 카드, 없는 카드, 서비스 연결 카드는 주지 않는다")
    void findsScreenOnlyByOwnOpenCard() {
        UUID open = card("LOGIN", NOW, null);

        assertThat(screens.find(owner.id(), open)).contains(BrowserTurnKeys.browser(origin));
        assertThat(screens.find(owner.id() + 1, open)).as("남의 카드").isEmpty();
        assertThat(screens.find(owner.id(), card("LOGIN", NOW, NOW))).as("닫힌 카드").isEmpty();
        assertThat(screens.find(owner.id(), card("CONNECTION", NOW, null))).as("서비스 연결 카드").isEmpty();
        assertThat(screens.find(owner.id(), UUID.randomUUID())).as("없는 카드").isEmpty();
    }


    private UUID card(String need, Instant at, Instant closedAt) {
        UUID publicId = UUID.randomUUID();
        jdbc.update(
            "INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk, decision,"
                + " passed, status, origin_execution_id, conversation_id, dedupe_key, args_sha256, created_at, handoff_need, handoff_at,"
                + " handoff_closed_at)"
                + " VALUES (?, ?, ?, 'human-cards', 'buy', 'mcp__human_cards__buy', 'READ', 'ALLOWED', TRUE, 'SUCCEEDED', ?, ?, ?, ?, ?, ?, ?, ?)",
            bytes(publicId), owner.id(), agent.id(), origin.id(), conversation.id(), UUID.randomUUID().toString(), "0".repeat(64),
            Timestamp.from(at), need, Timestamp.from(at), closedAt == null ? null : Timestamp.from(closedAt));
        return publicId;
    }


    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }
}

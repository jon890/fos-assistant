package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import com.bifos.assistant.orchestration.subtask.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.connector.action.application.port.UnfinishedPayments;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.action.application.port.PaymentWrappingTabs;
import com.bifos.assistant.connector.action.application.ConnectorBrowserKeptTabs;
import com.bifos.assistant.connector.action.infra.ConnectorTabProtectionRepository;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.connector.browserlock.application.BrowserWorkWaits;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.offer.application.SubtaskOfferWaits;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.usage.execution.infra.DelegatedAskRepository;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 브라우저 자동 중지와 자리 정리가 묻는 「그 일이 사람을 기다리는가」 를 실제 판정 줄 쿼리로 본다. 뜻은
 * {@code docs/features/browser/browser-per-subtask/design.md} 가 갖는다.
 */
@BackendIntegrationTest
class BrowserWorkWaitsTest {
    private static final String PROFILE = "browser-wait-test";
    private static final Instant NOW = Instant.parse("2026-11-16T03:00:00Z");
    private static final Instant STARTED = NOW.minus(Duration.ofHours(1));

    @Autowired
    ConnectorHandoffRepository handoffs;

    @Autowired
    DelegatedAskRepository asks;

    @Autowired
    ObjectProvider<SubtaskOfferWaits> offers;

    @Autowired
    ObjectProvider<UnfinishedPayments> payments;

    @Autowired
    ProductOfferRepository offerRows;

    @Autowired
    DelegatedSubtaskRepository subtasks;

    @Autowired
    CardBrowserKeys keys;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ConnectorTabProtectionRepository tabProtections;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    JdbcTemplate jdbc;

    private final ConnectorCatalogCache details = mock(ConnectorCatalogCache.class);
    private BrowserWorkWaits demand;
    private AppUser owner;
    private AppUser stranger;
    private Agent agent;
    private Conversation conversation;
    private AgentExecution run;
    private AgentExecution otherRun;
    private AgentExecution strangerRun;


    @BeforeEach
    void setUp() {
        cleanup();
        owner = users.save(AppUser.of("browser-wait-owner@example.com", "주인", 1L, UserRole.MEMBER));
        stranger = users.save(AppUser.of("browser-wait-stranger@example.com", "남", 1L, UserRole.MEMBER));
        agent = McpCallSigner.agentFor(agents, PROFILE);
        conversation = conversations.save(Conversation.startedBy(owner.id(), "기다림 대화", agent.id(), NOW));
        when(details.find("naver-shopping")).thenReturn(Optional.of(manifest("naver-shopping", true)));
        when(details.find("gmail")).thenReturn(Optional.of(manifest("gmail", false)));
        when(details.find("unreadable")).thenThrow(new IllegalStateException("catalog down"));
        run = running(owner);
        otherRun = running(owner);
        strangerRun = running(stranger);
        demand = new BrowserWorkWaits(executions, handoffs, asks, offers, payments, details, keys, Clock.fixed(NOW, ZoneOffset.UTC));
    }


    @AfterEach
    void tearDown() {
        cleanup();
    }


    @Test
    @DisplayName("그 일이 띄운 열린 넘기기가 있으면 브라우저를 켜기 전에 생겼어도 기다린다")
    void waitsForOpenHandoff() {
        handoff(run, conversation.id(), NOW.minus(Duration.ofMinutes(5)), null);
        assertThat(demand.waiting(work(run), STARTED)).isTrue();

        cleanupActions();
        handoff(run, conversation.id(), STARTED.minus(Duration.ofMinutes(1)), null);
        assertThat(demand.waiting(work(run), STARTED)).isTrue();
        assertThat(demand.waiting(work(run), null)).as("브라우저가 꺼져 있어도 카드는 그 일의 것이다").isTrue();
    }


    @Test
    @DisplayName("닫힌 넘기기, 같은 사용자의 다른 일이 띄운 넘기기, 남의 넘기기는 세지 않는다")
    void ignoresHandoffsThatCannotBeWaitedOn() {
        handoff(run, conversation.id(), NOW.minus(Duration.ofMinutes(5)), NOW.minus(Duration.ofMinutes(1)));
        handoff(otherRun, conversation.id(), NOW.minus(Duration.ofMinutes(5)), null);
        handoff(strangerRun, conversation.id(), NOW.minus(Duration.ofMinutes(5)), null);

        assertThat(demand.waiting(work(run), STARTED)).isFalse();
        assertThat(demand.waiting(work(otherRun), STARTED)).isTrue();
    }


    @Test
    @DisplayName("브라우저 플러그인의 기다리는 승인과 카탈로그를 읽지 못한 기다리는 승인은 기다림이다")
    void waitsForBrowserPluginApproval() {
        pending(run, "naver-shopping", NOW.plus(Duration.ofMinutes(10)));
        assertThat(demand.waiting(work(run), STARTED)).isTrue();

        cleanupActions();
        pending(run, "unreadable", NOW.plus(Duration.ofMinutes(10)));
        assertThat(demand.waiting(work(run), STARTED)).isTrue();
    }


    @Test
    @DisplayName("브라우저를 쓰지 않는 플러그인, 기다리는 시간이 지난 승인, 다른 일과 남의 승인은 기다림이 아니다")
    void ignoresOtherApprovals() {
        pending(run, "gmail", NOW.plus(Duration.ofMinutes(10)));
        pending(run, "naver-shopping", NOW.minus(Duration.ofMinutes(1)));
        pending(otherRun, "naver-shopping", NOW.plus(Duration.ofMinutes(10)));
        pending(strangerRun, "naver-shopping", NOW.plus(Duration.ofMinutes(10)));

        assertThat(demand.waiting(work(run), STARTED)).isFalse();
    }


    @Test
    @DisplayName("이번 켜기 뒤에 생긴 사람 기다림 승인은 기다림이고, 켜기 전에 생긴 것은 이어 갈 화면이 없어 아니다")
    void waitsForWaitingApproval() {
        waiting(run, NOW.minus(Duration.ofMinutes(5)), NOW.plus(Duration.ofMinutes(25)));
        assertThat(demand.waiting(work(run), STARTED)).isTrue();
        assertThat(demand.waiting(work(strangerRun), STARTED)).isFalse();

        cleanupActions();
        waiting(run, STARTED.minus(Duration.ofMinutes(1)), NOW.plus(Duration.ofMinutes(5)));
        assertThat(demand.waiting(work(run), STARTED)).isFalse();
    }


    @Test
    @DisplayName("그 일이 띄운 수명 안의 구매 선택 카드는 기다림이고, 수명이 지났거나 취소한 카드와 다른 일의 카드는 아니다")
    void waitsForOpenPurchaseChoice() {
        var offer = offerRows.save(ProductOffer.forChoice(owner.id(), conversation.id(), run.id(), "browser", null, "wait-offer",
            Instant.now().plus(Duration.ofMinutes(30))));
        assertThat(demand.waiting(work(run), STARTED)).isTrue();
        assertThat(demand.waiting(work(otherRun), STARTED)).as("같은 사용자의 다른 일").isFalse();
        assertThat(demand.waiting(work(strangerRun), STARTED)).as("남의 카드").isFalse();

        jdbc.update("UPDATE product_offer SET expires_at = ? WHERE id = ?", Timestamp.from(Instant.now().minusSeconds(1)), offer.id());
        assertThat(demand.waiting(work(run), STARTED)).as("수명이 지난 카드").isFalse();

        jdbc.update("UPDATE product_offer SET expires_at = ?, status = 'CANCELLED' WHERE id = ?", Timestamp.from(Instant.now().plusSeconds(600)), offer.id());
        assertThat(demand.waiting(work(run), STARTED)).as("취소한 카드").isFalse();
    }


    @ParameterizedTest(name = "{0}")
    @EnumSource(value = PaymentPhase.class, names = {"LOOKUP", "DEFERRED", "UNKNOWN"})
    @DisplayName("넘기기 카드가 닫혀도 결과를 확인하는 중이거나 결과를 모르는 결제는 휴대폰 승인이 남았을 수 있어 그 일의 브라우저를 지킨다")
    void waitsForUnfinishedPayment(PaymentPhase phase) {
        payment(run, NOW.minus(Duration.ofMinutes(31)), phase);

        assertThat(demand.waiting(work(run), STARTED)).isTrue();
        assertThat(demand.waiting(work(otherRun), STARTED)).as("같은 사용자의 다른 일").isFalse();
        assertThat(demand.waiting(work(strangerRun), STARTED)).as("남의 결제").isFalse();
        assertThat(demand.handoffOpen(work(run), STARTED)).as("카드는 닫혀 있다").isFalse();
    }


    @Test
    @DisplayName("끝났거나 그만둔 결제와 브라우저를 켜기 전에 시작한 결제는 기다림이 아니다")
    void ignoresEndedAndEarlierPayments() {
        for (PaymentPhase ended : List.of(PaymentPhase.DONE, PaymentPhase.PAYMENT_CONFIRMED, PaymentPhase.TODO_DONE, PaymentPhase.NOT_SENT,
            PaymentPhase.STOPPED)) {
            payment(run, NOW.minus(Duration.ofMinutes(31)), ended);
            assertThat(demand.waiting(work(run), STARTED)).as(ended.name()).isFalse();
            cleanupActions();
        }
        payment(run, STARTED.minus(Duration.ofMinutes(1)), PaymentPhase.DEFERRED);
        assertThat(demand.waiting(work(run), STARTED)).as("켜기 전").isFalse();
    }


    @Test
    @DisplayName("하위 작업의 답하지 않은 질문은 그 하위 작업의 기다림이고, 고쳐 다시 맡기기 전의 질문과 그만둔 일의 질문은 아니다")
    void waitsForAnswerableQuestionOnly() {
        Instant askedAt = NOW.minus(Duration.ofMinutes(20));
        var line = subtasks.save(DelegatedSubtask.waiting(null, 0, "browser-wait-" + run.id(), owner.id(), conversation.id(), null, null, agent.id(),
            "예매", "예매해 줘", List.of(), "browser-wait-root", null, askedAt));
        jdbc.update("UPDATE delegated_subtask SET work_id = id, status = 'PAUSED' WHERE id = ?", line.id());
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED', subtask_id = ?, asked_at = ?, ask_text = '{}' WHERE id = ?", line.id(),
            Timestamp.from(askedAt), run.id());
        BrowserKey browserKey = new BrowserKey(owner.id(), BrowserTurnKeys.subtask(line.id()));
        assertThat(demand.waiting(browserKey, STARTED)).isTrue();
        assertThat(demand.waiting(work(otherRun), STARTED)).as("다른 일").isFalse();

        jdbc.update("UPDATE delegated_subtask SET status = 'STOPPED' WHERE id = ?", line.id());
        assertThat(demand.waiting(browserKey, STARTED)).as("그만둔 일").isFalse();

        jdbc.update("UPDATE delegated_subtask SET status = 'RUNNING', queued_at = ? WHERE id = ?", Timestamp.from(NOW.minus(Duration.ofMinutes(10))),
            line.id());
        assertThat(demand.waiting(browserKey, STARTED)).as("다시 맡기기 전의 질문").isFalse();
    }


    @Test
    @DisplayName("중계가 닫지 않을 탭은 이번 켜기 뒤의 열린 넘기기와 살아 있는 사람 기다림의 탭뿐이다")
    void keptTabsAreOpenHandoffsAndLiveWaits() {
        var kept = new ConnectorBrowserKeptTabs(tabProtections, Clock.fixed(NOW, ZoneOffset.UTC),
            new StaticListableBeanFactory().getBeanProvider(PaymentWrappingTabs.class));
        handoff(run, conversation.id(), NOW.minus(Duration.ofMinutes(5)), null);
        assertThat(kept.kept(work(run), "TAB1", STARTED)).isTrue();
        assertThat(kept.kept(work(run), "TAB2", STARTED)).isFalse();
        assertThat(kept.kept(work(strangerRun), "TAB1", STARTED)).isFalse();
        assertThat(kept.kept(work(run), "TAB1", NOW)).as("다시 켠 브라우저에는 그 탭이 없다").isFalse();

        cleanupActions();
        handoff(run, conversation.id(), NOW.minus(Duration.ofMinutes(5)), NOW.minus(Duration.ofMinutes(1)));
        assertThat(kept.kept(work(run), "TAB1", STARTED)).as("닫힌 카드의 탭은 다음 탭 열기가 닫는다").isFalse();

        cleanupActions();
        waiting(run, NOW.minus(Duration.ofMinutes(5)), NOW.plus(Duration.ofMinutes(25)));
        assertThat(kept.kept(work(run), "TAB1", STARTED)).as("카드가 닫혀도 이어 가기를 기다리는 탭은 지킨다").isTrue();
    }


    /** 넘기기 카드가 닫힌 결제 묶음의 첫 줄이다. */
    private void payment(AgentExecution by, Instant at, PaymentPhase phase) {
        handoff(by, conversation.id(), at, NOW.minus(Duration.ofMinutes(1)));
        String flow = PaymentFlow.orderSheet(new PaymentFlow.Scope(null, conversation.id()), at, null).withPhase(phase).write();
        jdbc.update("UPDATE connector_action SET payment_root_id = id, payment_flow = ?, payment_wait_since = ?, created_at = ?"
            + " WHERE handoff_at = ? AND user_id = ?",
            flow, phase.timed() ? Timestamp.from(NOW) : null, Timestamp.from(at), Timestamp.from(at), by.userId());
    }


    /** 사람 기다림 승인이다. 사람이 이미 메시지를 보내 카드는 닫혔다. */
    private void waiting(AgentExecution by, Instant since, Instant expiresAt) {
        insert(by, "naver-shopping", "WAITING", expiresAt, conversation.id(), since, NOW.minus(Duration.ofMinutes(1)));
        jdbc.update("UPDATE connector_action SET waiting_since = ?, resume_step = 'product' WHERE handoff_at = ? AND user_id = ?",
            Timestamp.from(since), Timestamp.from(since), by.userId());
    }


    private void handoff(AgentExecution by, Long conversationId, Instant at, Instant closedAt) {
        insert(by, "naver-shopping", null, null, conversationId, at, closedAt);
    }


    private void pending(AgentExecution by, String connectorId, Instant expiresAt) {
        insert(by, connectorId, "PENDING", expiresAt, conversation.id(), null, null);
    }


    private void insert(
        AgentExecution by, String connectorId, String status, Instant expiresAt, Long conversationId, Instant handoffAt,
        Instant closedAt) {
        UUID publicId = UUID.randomUUID();
        byte[] bytes = ByteBuffer.allocate(16)
            .putLong(publicId.getMostSignificantBits())
            .putLong(publicId.getLeastSignificantBits())
            .array();
        jdbc.update(
            "INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk,"
                + " decision, passed, status, origin_execution_id, conversation_id, dedupe_key, args_sha256, expires_at,"
                + " handoff_need, handoff_tab, handoff_at, handoff_closed_at, created_at)"
                + " VALUES (?, ?, ?, ?, 'tool', 'mcp__x__tool', 'WRITE', 'ALLOWED', TRUE, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            bytes,
            by.userId(),
            agent.id(),
            connectorId,
            status,
            by.id(),
            conversationId,
            "wait-" + publicId,
            "0".repeat(64),
            expiresAt == null ? null : Timestamp.from(expiresAt),
            handoffAt == null ? null : "LOGIN",
            handoffAt == null ? null : "TAB1",
            handoffAt == null ? null : Timestamp.from(handoffAt),
            closedAt == null ? null : Timestamp.from(closedAt),
            Timestamp.from(handoffAt == null ? NOW : handoffAt));
    }


    private AgentExecution running(AppUser user) {
        return McpCallSigner.running(executions, agents, user.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
    }


    private static BrowserKey work(AgentExecution execution) {
        return BrowserTurnKeys.browser(execution);
    }


    private static ConnectorManifest manifest(String id, boolean ownerBrowser) {
        ConnectorManifest base = new ConnectorManifest(id, id, "", List.of(), "check", id, 2, List.of());
        return new ConnectorManifest(base.id(), base.title(), base.description(), base.fields(), base.verifyTool(),
            base.mcpServer(), base.schema(), base.tools(), base.skills(), base.appearance(), base.singleBinding(),
            ownerBrowser, base.ownerBrowserLoginUrl(), base.executionGuard(), base.executionGuardManifestSha256(),
            base.snapshot(), base.unknownErrors(), base.defaultToolPolicy(), base.eventWatch());
    }


    private void cleanupActions() {
        jdbc.update("DELETE FROM connector_action WHERE dedupe_key LIKE 'wait-%'");
    }


    private void cleanup() {
        cleanupActions();
        jdbc.update("DELETE FROM product_offer WHERE dedupe_key = 'wait-offer'");
        jdbc.update("DELETE FROM delegated_subtask WHERE create_key LIKE 'browser-wait-%'");
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
        jdbc.update("DELETE FROM conversation WHERE title = '기다림 대화'");
        jdbc.update("DELETE FROM app_user WHERE email IN ('browser-wait-owner@example.com', 'browser-wait-stranger@example.com')");
    }
}

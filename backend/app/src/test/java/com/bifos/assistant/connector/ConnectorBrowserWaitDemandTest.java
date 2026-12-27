package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.action.application.ConnectorBrowserKeptTabs;
import com.bifos.assistant.connector.action.application.port.PaymentWrappingTabs;
import com.bifos.assistant.connector.action.application.port.UnfinishedPayments;
import com.bifos.assistant.connector.action.application.port.YieldedLoginCards;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorTabProtectionRepository;
import com.bifos.assistant.connector.browserlock.application.ConnectorBrowserWaitDemand;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.offer.application.SubtaskOfferWaits;
import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import com.bifos.assistant.connector.payment.domain.ChoicePayment;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.repository.DelegatedAskRepository;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 브라우저 자동 중지가 묻는 「사람을 기다리는가」 를 실제 판정 줄 쿼리로 본다. 뜻은 {@code docs/features/browser/browser-cowork/spec.md} 의
 * REQ1 과 설계의 「PR1 사람을 기다리는 동안 브라우저 유지」 다.
 */
@BackendIntegrationTest
class ConnectorBrowserWaitDemandTest {
    private static final String PROFILE = "browser-wait-test";
    private static final Instant NOW = Instant.parse("2026-11-16T03:00:00Z");
    private static final Instant STARTED = NOW.minus(Duration.ofHours(1));

    @Autowired
    ConnectorActionRepository actions;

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

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    DelegatedSubtaskRepository subtasks;

    @Autowired
    ProductOfferRepository offers;

    @Autowired
    DelegatedAskRepository asks;

    @Autowired
    ObjectProvider<SubtaskOfferWaits> offerWaits;

    @Autowired
    ObjectProvider<UnfinishedPayments> payments;

    private final ConnectorCatalogCache details = mock(ConnectorCatalogCache.class);
    private ConnectorBrowserWaitDemand demand;
    private AppUser owner;
    private AppUser stranger;
    private Agent agent;
    private Conversation conversation;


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
        demand = new ConnectorBrowserWaitDemand(actions, details, asks, offerWaits, payments, Clock.fixed(NOW, ZoneOffset.UTC));
    }


    @AfterEach
    void tearDown() {
        cleanup();
    }


    @Test
    @DisplayName("이번 켜기 뒤에 생긴 대화의 열린 넘기기가 있으면 기다린다")
    void waitsForOpenHandoff() {
        handoff(owner, conversation.id(), NOW.minus(Duration.ofMinutes(5)), null);

        assertThat(demand.waiting(owner.id(), STARTED)).isTrue();
    }


    @Test
    @DisplayName("닫힌 넘기기, 대화 없는 넘기기, 켜기 전의 넘기기, 남의 넘기기는 세지 않는다")
    void ignoresHandoffsThatCannotBeWaitedOn() {
        handoff(owner, conversation.id(), NOW.minus(Duration.ofMinutes(5)), NOW.minus(Duration.ofMinutes(1)));
        handoff(owner, null, NOW.minus(Duration.ofMinutes(5)), null);
        handoff(owner, conversation.id(), STARTED.minus(Duration.ofMinutes(1)), null);
        handoff(stranger, conversation.id(), NOW.minus(Duration.ofMinutes(5)), null);

        assertThat(demand.waiting(owner.id(), STARTED)).isFalse();
    }


    @Test
    @DisplayName("브라우저 플러그인의 기다리는 승인과 카탈로그를 읽지 못한 기다리는 승인은 기다림이다")
    void waitsForBrowserPluginApproval() {
        pending(owner, "naver-shopping", NOW.plus(Duration.ofMinutes(10)));
        assertThat(demand.waiting(owner.id(), STARTED)).isTrue();

        cleanupActions();
        pending(owner, "unreadable", NOW.plus(Duration.ofMinutes(10)));
        assertThat(demand.waiting(owner.id(), STARTED)).isTrue();
    }


    @Test
    @DisplayName("브라우저를 쓰지 않는 플러그인, 기다리는 시간이 지난 승인, 남의 승인은 기다림이 아니다")
    void ignoresOtherApprovals() {
        pending(owner, "gmail", NOW.plus(Duration.ofMinutes(10)));
        pending(owner, "naver-shopping", NOW.minus(Duration.ofMinutes(1)));
        pending(stranger, "naver-shopping", NOW.plus(Duration.ofMinutes(10)));

        assertThat(demand.waiting(owner.id(), STARTED)).isFalse();
    }


    @Test
    @DisplayName("이번 켜기 뒤에 처음 멈춘 살아 있는 사람 기다림 승인은 기다림이고, 수명이 지났거나 켜기 전에 멈춘 것은 아니다")
    void waitsForWaitingApproval() {
        waiting(owner, NOW.minus(Duration.ofMinutes(5)), NOW.plus(Duration.ofMinutes(25)));
        assertThat(demand.waiting(owner.id(), STARTED)).isTrue();
        assertThat(demand.waiting(stranger.id(), STARTED)).isFalse();

        cleanupActions();
        waiting(owner, NOW.minus(Duration.ofMinutes(31)), NOW.minus(Duration.ofMinutes(1)));
        waiting(owner, STARTED.minus(Duration.ofMinutes(1)), NOW.plus(Duration.ofMinutes(5)));
        assertThat(demand.waiting(owner.id(), STARTED)).isFalse();
    }


    @Test
    @DisplayName("중계가 닫지 않을 탭은 이번 켜기 뒤의 열린 넘기기와 살아 있는 사람 기다림의 탭뿐이다")
    void keptTabsAreOpenHandoffsAndLiveWaits() {
        var kept = new ConnectorBrowserKeptTabs(tabProtections, Clock.fixed(NOW, ZoneOffset.UTC),
            new StaticListableBeanFactory().getBeanProvider(PaymentWrappingTabs.class), mock(YieldedLoginCards.class));
        handoff(owner, conversation.id(), NOW.minus(Duration.ofMinutes(5)), null);
        assertThat(kept.kept(owner.id(), "TAB1", STARTED)).isTrue();
        assertThat(kept.kept(owner.id(), "TAB2", STARTED)).isFalse();
        assertThat(kept.kept(stranger.id(), "TAB1", STARTED)).isFalse();
        assertThat(kept.kept(owner.id(), "TAB1", NOW)).as("다시 켠 브라우저에는 그 탭이 없다").isFalse();

        cleanupActions();
        handoff(owner, conversation.id(), NOW.minus(Duration.ofMinutes(5)), NOW.minus(Duration.ofMinutes(1)));
        assertThat(kept.kept(owner.id(), "TAB1", STARTED)).as("닫힌 카드의 탭은 다음 탭 열기가 닫는다").isFalse();

        cleanupActions();
        waiting(owner, NOW.minus(Duration.ofMinutes(5)), NOW.plus(Duration.ofMinutes(25)));
        assertThat(kept.kept(owner.id(), "TAB1", STARTED)).as("카드가 닫혀도 이어 가기를 기다리는 탭은 지킨다").isTrue();
    }


    @Test
    @DisplayName("답하지 않은 질문 카드는 기다림이고, 답했거나 그만둔 일의 질문, 켜기 전의 질문, 남의 질문은 아니다")
    void waitsForOpenQuestion() {
        Long id = question(NOW.minus(Duration.ofMinutes(5)));
        assertThat(demand.waiting(owner.id(), STARTED)).isTrue();
        assertThat(demand.waiting(stranger.id(), STARTED)).as("남의 질문").isFalse();
        assertThat(demand.waiting(owner.id(), NOW)).as("켜기 전의 질문").isFalse();

        jdbc.update("UPDATE delegated_subtask SET status = 'STOPPED' WHERE user_id = ?", owner.id());
        assertThat(demand.waiting(owner.id(), STARTED)).as("그만둔 일의 질문").isFalse();

        jdbc.update("UPDATE delegated_subtask SET status = 'PAUSED' WHERE user_id = ?", owner.id());
        jdbc.update("UPDATE agent_execution SET ask_answered_at = ? WHERE id = ?", Timestamp.from(NOW), id);
        assertThat(demand.waiting(owner.id(), STARTED)).as("답한 질문").isFalse();
    }


    @Test
    @DisplayName("수명 안의 열린 구매 선택 카드는 기다림이고, 수명이 지났거나 취소한 카드와 남의 카드는 아니다")
    void waitsForOpenPurchaseChoice() {
        var offer = offers.save(ProductOffer.forChoice(owner.id(), conversation.id(), 1L, "browser", null, "wait-offer",
            Instant.now().plus(Duration.ofMinutes(30))));
        assertThat(demand.waiting(owner.id(), STARTED)).isTrue();
        assertThat(demand.waiting(stranger.id(), STARTED)).as("남의 카드").isFalse();

        jdbc.update("UPDATE product_offer SET expires_at = ? WHERE id = ?", Timestamp.from(Instant.now().minusSeconds(1)), offer.id());
        assertThat(demand.waiting(owner.id(), STARTED)).as("수명이 지난 카드").isFalse();

        jdbc.update("UPDATE product_offer SET expires_at = ?, status = 'CANCELLED' WHERE id = ?", Timestamp.from(Instant.now().plusSeconds(600)), offer.id());
        assertThat(demand.waiting(owner.id(), STARTED)).as("취소한 카드").isFalse();
    }


    @ParameterizedTest(name = "{0}")
    @EnumSource(value = PaymentPhase.class, names = {"LOOKUP", "DEFERRED", "UNKNOWN"})
    @DisplayName("넘기기 카드가 없어도 결과를 확인하는 중이거나 할 일로 내려갔거나 결과를 모르는 결제는 휴대폰 승인이 남았을 수 있어 기다린다")
    void waitsForUnfinishedPayment(PaymentPhase phase) {
        payment(NOW.minus(Duration.ofMinutes(31)), phase);

        assertThat(demand.waiting(owner.id(), STARTED)).isTrue();
        assertThat(demand.waiting(stranger.id(), STARTED)).as("남의 결제").isFalse();
        assertThat(demand.handoffOpen(owner.id(), STARTED)).as("카드는 닫혀 있다").isFalse();
    }


    @Test
    @DisplayName("끝났거나 그만둔 결제와 브라우저를 켜기 전에 시작한 결제는 기다림이 아니다")
    void ignoresEndedAndEarlierPayments() {
        for (PaymentPhase ended : List.of(PaymentPhase.DONE, PaymentPhase.PAYMENT_CONFIRMED, PaymentPhase.TODO_DONE, PaymentPhase.NOT_SENT,
            PaymentPhase.STOPPED)) {
            payment(NOW.minus(Duration.ofMinutes(31)), ended);
            assertThat(demand.waiting(owner.id(), STARTED)).as(ended.name()).isFalse();
            cleanupActions();
        }
        payment(STARTED.minus(Duration.ofMinutes(1)), PaymentPhase.DEFERRED);
        assertThat(demand.waiting(owner.id(), STARTED)).as("켜기 전").isFalse();
    }


    @Test
    @DisplayName("고쳐 다시 맡긴 일의 옛 질문은 기다림이 아니고, 다시 맡긴 뒤 올린 질문은 기다림이다")
    void ignoresQuestionBeforeRequeue() {
        question(NOW.minus(Duration.ofMinutes(20)));
        jdbc.update("UPDATE delegated_subtask SET status = 'RUNNING', queued_at = ? WHERE user_id = ?",
            Timestamp.from(NOW.minus(Duration.ofMinutes(10))), owner.id());
        assertThat(demand.waiting(owner.id(), STARTED)).as("다시 맡기기 전의 질문").isFalse();

        jdbc.update("UPDATE agent_execution SET asked_at = ? WHERE user_id = ?", Timestamp.from(NOW.minus(Duration.ofMinutes(5))), owner.id());
        assertThat(demand.waiting(owner.id(), STARTED)).as("다시 맡긴 뒤의 질문").isTrue();
    }


    @Test
    @DisplayName("브라우저를 다시 켜기 전에 시작한 결제도 다시 켠 뒤 화면을 새로 넘겼으면 기다린다")
    void waitsForPaymentHandedAgainAfterRestart() {
        Instant first = STARTED.minus(Duration.ofMinutes(20));
        payment(first, PaymentPhase.DEFERRED);
        assertThat(demand.waiting(owner.id(), STARTED)).as("다시 켜기 전의 넘기기뿐").isFalse();

        Instant again = NOW.minus(Duration.ofMinutes(20));
        handoff(owner, conversation.id(), again, NOW.minus(Duration.ofMinutes(1)));
        Long root = jdbc.queryForObject("SELECT payment_root_id FROM connector_action WHERE user_id = ? AND payment_root_id IS NOT NULL", Long.class, owner.id());
        jdbc.update("UPDATE connector_action SET payment_root_id = ? WHERE handoff_at = ? AND user_id = ?", root, Timestamp.from(again), owner.id());

        assertThat(demand.waiting(owner.id(), STARTED)).as("다시 켠 뒤의 넘기기").isTrue();
        assertThat(demand.waiting(owner.id(), again.plusSeconds(1))).as("그 뒤 또 다시 켬").isFalse();
    }


    @Test
    @DisplayName("브라우저를 다시 켠 뒤 다시 제출한 결제는 새 줄이 없어도 제출 시각으로 기다리고, 끝나면 기다리지 않는다")
    void waitsForPaymentSentAgainAfterRestart() {
        Instant first = STARTED.minus(Duration.ofMinutes(20));
        Instant again = NOW.minus(Duration.ofMinutes(20));
        payment(first, PaymentPhase.DEFERRED);
        var flow = PaymentFlow.submitting(new PaymentFlow.Scope(null, conversation.id()), attempt(first)).reapproving().sendingAgain(attempt(again));
        jdbc.update("UPDATE connector_action SET payment_flow = ? WHERE user_id = ?", flow.withPhase(PaymentPhase.UNKNOWN).write(), owner.id());

        assertThat(demand.waiting(owner.id(), STARTED)).as("다시 켠 뒤의 제출").isTrue();
        assertThat(demand.waiting(owner.id(), again.plusSeconds(1))).as("그 뒤 또 다시 켬").isFalse();

        jdbc.update("UPDATE connector_action SET payment_flow = ? WHERE user_id = ?", flow.withPhase(PaymentPhase.DONE).write(), owner.id());
        assertThat(demand.waiting(owner.id(), STARTED)).as("끝난 결제").isFalse();
    }


    private static ChoicePayment.Attempt attempt(Instant sentAt) {
        return new ChoicePayment.Attempt(UUID.randomUUID(), UUID.randomUUID(), 4, sentAt, "컵", "판매처", List.of(), 1, 0, null, "집", 18900, 18900);
    }


    /** 맡은 일이 올린 질문이다. 그 일은 답을 기다리며 멈춰 있다. */
    private Long question(Instant askedAt) {
        Long run = McpCallSigner.save(executions, owner.id(), conversation.id(), PROFILE, "browser-wait-root", ExecutionStatus.SUCCEEDED).id();
        var line = subtasks.save(DelegatedSubtask.waiting(null, 0, "browser-wait-" + run, owner.id(), conversation.id(), null, null, agent.id(),
            "예매", "예매해 줘", List.of(), "browser-wait-root", null, askedAt));
        jdbc.update("UPDATE delegated_subtask SET work_id = id, status = 'PAUSED' WHERE id = ?", line.id());
        jdbc.update("UPDATE agent_execution SET subtask_id = ?, asked_at = ?, ask_text = '{}' WHERE id = ?", line.id(), Timestamp.from(askedAt), run);
        return run;
    }


    /** 넘기기 카드가 닫힌 결제 묶음의 첫 줄이다. */
    private void payment(Instant at, PaymentPhase phase) {
        handoff(owner, conversation.id(), at, NOW.minus(Duration.ofMinutes(1)));
        String flow = PaymentFlow.orderSheet(new PaymentFlow.Scope(null, conversation.id()), at, null).withPhase(phase).write();
        jdbc.update("UPDATE connector_action SET payment_root_id = id, payment_flow = ?, payment_wait_since = ?, created_at = ?"
            + " WHERE handoff_at = ? AND user_id = ?",
            flow, phase.timed() ? Timestamp.from(NOW) : null, Timestamp.from(at), Timestamp.from(at), owner.id());
    }


    /** 사람 기다림 승인이다. 사람이 이미 메시지를 보내 카드는 닫혔다. */
    private void waiting(AppUser user, Instant since, Instant expiresAt) {
        insert(user, "naver-shopping", "WAITING", expiresAt, conversation.id(), since, NOW.minus(Duration.ofMinutes(1)));
        jdbc.update("UPDATE connector_action SET waiting_since = ?, resume_step = 'product' WHERE handoff_at = ? AND user_id = ?",
            Timestamp.from(since), Timestamp.from(since), user.id());
    }


    private void handoff(AppUser user, Long conversationId, Instant at, Instant closedAt) {
        insert(user, "naver-shopping", null, null, conversationId, at, closedAt);
    }


    private void pending(AppUser user, String connectorId, Instant expiresAt) {
        insert(user, connectorId, "PENDING", expiresAt, conversation.id(), null, null);
    }


    private void insert(
        AppUser user, String connectorId, String status, Instant expiresAt, Long conversationId, Instant handoffAt,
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
                + " VALUES (?, ?, ?, ?, 'tool', 'mcp__x__tool', 'WRITE', 'ALLOWED', TRUE, ?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            bytes,
            user.id(),
            agent.id(),
            connectorId,
            status,
            conversationId,
            "wait-" + publicId,
            "0".repeat(64),
            expiresAt == null ? null : Timestamp.from(expiresAt),
            handoffAt == null ? null : "LOGIN",
            handoffAt == null ? null : "TAB1",
            handoffAt == null ? null : Timestamp.from(handoffAt),
            closedAt == null ? null : Timestamp.from(closedAt),
            Timestamp.from(NOW));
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
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
        jdbc.update("DELETE FROM delegated_subtask WHERE create_key LIKE 'browser-wait-%'");
        jdbc.update("DELETE FROM conversation WHERE title = '기다림 대화'");
        jdbc.update("DELETE FROM app_user WHERE email IN ('browser-wait-owner@example.com', 'browser-wait-stranger@example.com')");
    }
}

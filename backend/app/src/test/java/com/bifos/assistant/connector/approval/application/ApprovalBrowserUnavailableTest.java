package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.contentdraft.application.ContentDraftSaveStart;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FakeBrowserRuntime;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 「내 브라우저」 를 쓰는 플러그인의 승인에서 브라우저를 켜지 못하면 줄을 건드리지 않고 거절하는지 실제 승인 서비스와 DB 로 본다.
 * 뜻은 {@code docs/features/browser/browser-cowork/spec.md} 의 REQ2 다. 켜기 실패는 대역 proxy 가 만든다.
 */
@BackendIntegrationTest
@OverrideProperties("assistant.browser.enabled=true")
class ApprovalBrowserUnavailableTest {
    private static final String PROFILE = "approval-browser-test";
    private static final String EMAIL = "approval-browser@example.com";

    @Autowired
    ConnectorActionService service;

    @Autowired
    ContentDraftSaveStart contentDrafts;

    @Autowired
    FakeBrowserRuntime runtime;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    UserBrowserRepository browsers;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository runs;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    Clock clock;

    @Autowired
    ConnectorCatalogCache catalog;

    private AppUser owner;
    private Agent agent;
    private Conversation conversation;


    @BeforeEach
    void setUp() {
        cleanup();
        runtime.reset();
        when(connector.readCatalog()).thenReturn(List.of(
            manifest("sample-shopping", true), manifest("draft-example", true), manifest("gmail", false)));
        resetCatalog();
        clearInvocations(connector);
        owner = users.save(AppUser.of(EMAIL, "주인", 1L, UserRole.MEMBER));
        agent = agents.saveAndFlush(Agent.of(PROFILE, "승인 검사", PROFILE, "http://runtime.test",
            CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, owner.id()));
        conversation = conversations.save(Conversation.startedBy(owner.id(), "승인 브라우저 대화", agent.id(), clock.instant()));
        runtime.failingActions().add("create");
    }


    @AfterEach
    void tearDown() {
        runtime.reset();
        cleanup();
    }


    @Test
    @DisplayName("옛 카탈로그에 쇼핑 플러그인이 있어도 이전 승인 카드는 실행이나 새 권한을 만들지 않는다")
    void retiredApprovalCannotRun() {
        runtime.failingActions().clear();
        when(connector.readCatalog()).thenReturn(List.of(manifest("naver-shopping", true)));
        resetCatalog();
        UUID action = pending("naver-shopping", "PURCHASE", "fill_checkout", "mcp__naver_shopping__fill_checkout");

        assertThatThrownBy(() -> service.approve(user(), action, null, false))
            .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo(ErrorCode.CONNECTOR_ACTION_NOT_FOUND));
        assertThat(status(action)).isEqualTo("PENDING");
        assertThat(executions()).isZero();
        verify(connector, never()).execute(any(), any(), any(), any());
    }


    @Test
    @DisplayName("브라우저 플러그인의 쓰기 줄은 켜지 못하면 거절되고 줄과 피드백이 그대로이며, 켤 수 있게 되면 다시 승인되어 실행한 뒤 자리를 비운다")
    void refusesWriteWithoutTouchingRowAndAllowsRetry() {
        UUID action = pending("sample-shopping", "WRITE", "write_note", "mcp__sample_shopping__write_note");

        assertUnavailable(() -> service.approve(user(), action, null, false));
        assertThat(status(action)).isEqualTo("PENDING");
        assertThat(feedbackRows()).isZero();
        verify(connector, never()).execute(any(), any(), any(), any());

        runtime.failingActions().clear();
        service.approve(user(), action, null, false);

        assertThat(status(action)).isNotEqualTo("PENDING");
        assertThat(browsers.findByUserIdOrderBySeatNoAsc(owner.id())).singleElement()
            .satisfies(seat -> assertThat(seat.workKey()).as("카드 실행이 끝나면 자리를 비운다").isNull());
        assertThat(runtime.removed()).as("승인한 카드의 브라우저를 켰다가 지웠다").isNotEmpty();
    }


    @Test
    @DisplayName("구매 줄도 금융 승인으로 넘기기 전에 거절되고 오늘 구매 합계에 들지 않는다")
    void refusesPurchaseBeforeFinancialApproval() {
        // 사람의 질문까지 이어져야 구매 권한 검사를 통과하고 브라우저 켜기 실패를 확인할 수 있다.
        var question = messages.saveAndFlush(ChatMessage.fromUser(conversation.id(), owner.id(), "주문서를 준비해 주세요.", clock.instant()));
        var run = McpCallSigner.running(runs, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        jdbc.update("UPDATE agent_execution SET question_message_id = ? WHERE id = ?", question.id(), run.id());
        UUID action = pending("sample-shopping", "PURCHASE", "fill_checkout", "mcp__sample_shopping__fill_checkout");
        jdbc.update("UPDATE connector_action SET origin_execution_id = ? WHERE dedupe_key = ?", run.id(), "approval-browser-" + action);

        assertUnavailable(() -> service.approve(user(), action, null, false));

        assertThat(status(action)).isEqualTo("PENDING");
        assertThat(feedbackRows()).isZero();
        assertThat(executions()).isZero();
    }


    @Test
    @DisplayName("원고 저장 시작도 켜지 못하면 거절되고 줄이 그대로다")
    void refusesContentDraftSave() {
        UUID action = pending("draft-example", "WRITE", "save_draft", "mcp__draft_example__save_draft");

        assertUnavailable(() -> contentDrafts.start(user(), action));

        assertThat(status(action)).isEqualTo("PENDING");
    }


    @Test
    @DisplayName("브라우저를 쓰지 않는 플러그인의 줄은 켜지 않는다")
    void skipsPluginWithoutBrowser() {
        UUID action = pending("gmail", "WRITE", "send_mail", "mcp__gmail__send_mail");

        service.approve(user(), action, null, false);

        // 바인딩이 없는 대역 줄이라 실행하지 않고 끝나지만, 켜기 실패 대역에 걸리지 않고 승인 판정까지 갔다
        assertThat(status(action)).isNotEqualTo("PENDING");
        assertThat(browsers.findByUserIdOrderBySeatNoAsc(owner.id())).isEmpty();
    }


    @Test
    @DisplayName("기한을 당긴 예전 상한 변경 카드는 브라우저 없이 만료로 끝난다")
    void expiredLegacyLimitChangeUsesOrdinaryApproval() {
        UUID action = pending("tossinvest", "WRITE", "order_limit_change", "fos_order_limit_change");
        jdbc.update("UPDATE connector_action SET expires_at = created_at WHERE dedupe_key = ?", "approval-browser-" + action);

        assertThat(service.approve(user(), action, null, false).status().name()).isEqualTo("EXPIRED");
        assertThat(status(action)).isEqualTo("EXPIRED");
        assertThat(browsers.findByUserIdOrderBySeatNoAsc(owner.id())).isEmpty();
    }


    private static void assertUnavailable(Runnable approve) {
        assertThatThrownBy(approve::run)
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.CONNECTOR_BROWSER_UNAVAILABLE);
    }


    private UUID pending(String connectorId, String risk, String tool, String hermesTool) {
        UUID publicId = UUID.randomUUID();
        byte[] bytes = ByteBuffer.allocate(16)
            .putLong(publicId.getMostSignificantBits())
            .putLong(publicId.getLeastSignificantBits())
            .array();
        jdbc.update(
            "INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk,"
                + " approval_mode, decision, passed, status, origin_execution_id, conversation_id, dedupe_key,"
                + " args_json, args_sha256, expires_at, created_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, 'REQUIRED', 'NEEDS_APPROVAL', FALSE, 'PENDING', 0, ?, ?, '{}', ?, ?, ?)",
            bytes,
            owner.id(),
            agent.id(),
            connectorId,
            tool,
            hermesTool,
            risk,
            conversation.id(),
            "approval-browser-" + publicId,
            "0".repeat(64),
            Timestamp.from(clock.instant().plus(Duration.ofMinutes(10))),
            Timestamp.from(clock.instant()));
        return publicId;
    }


    private String status(UUID action) {
        return jdbc.queryForObject(
            "SELECT status FROM connector_action WHERE dedupe_key = ?", String.class, "approval-browser-" + action);
    }


    private long feedbackRows() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM decision_feedback_event WHERE user_id = ?", Long.class, owner.id());
    }


    private long executions() {
        return jdbc.queryForObject(
            "SELECT COUNT(*) FROM connector_action_execution e JOIN connector_action a ON a.id = e.action_id WHERE a.user_id = ?",
            Long.class, owner.id());
    }


    private CurrentUser user() {
        return new CurrentUser(owner.id(), owner.email(), "주인", 1L, UserRole.MEMBER);
    }


    private static ConnectorManifest manifest(String id, boolean ownerBrowser) {
        ConnectorManifest base = new ConnectorManifest(id, id, "", List.of(), "check", id, 2,
            List.of(new ConnectorTool("check", "READ", "none", null, null)));
        return new ConnectorManifest(base.id(), base.title(), base.description(), base.fields(), base.verifyTool(),
            base.mcpServer(), base.schema(), base.tools(), base.skills(), base.appearance(), base.singleBinding(),
            ownerBrowser, base.ownerBrowserLoginUrl(), base.executionGuard(), base.executionGuardManifestSha256(),
            base.snapshot(), base.unknownErrors(), base.defaultToolPolicy(), base.eventWatch());
    }


    /** 카탈로그 기억을 비워 이 테스트의 대역 카탈로그를 읽게 한다. 기억은 시험 시계로 재므로 기다려서는 비지 않는다. */
    private void resetCatalog() {
        try {
            var field = ConnectorCatalogCache.class.getDeclaredField("readAt");
            field.setAccessible(true);
            field.set(catalog, null);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }


    private void cleanup() {
        jdbc.update("DELETE FROM decision_feedback_event WHERE user_id IN (SELECT id FROM app_user WHERE email = ?)", EMAIL);
        jdbc.update("DELETE FROM connector_action WHERE dedupe_key LIKE 'approval-browser-%'");
        jdbc.update("DELETE FROM user_browser WHERE user_id IN (SELECT id FROM app_user WHERE email = ?)", EMAIL);
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
        jdbc.update("DELETE FROM chat_message WHERE conversation_id IN (SELECT id FROM conversation WHERE title = '승인 브라우저 대화')");
        jdbc.update("DELETE FROM conversation WHERE title = '승인 브라우저 대화'");
        jdbc.update("DELETE FROM agent WHERE hermes_profile = ?", PROFILE);
        jdbc.update("DELETE FROM app_user WHERE email = ?", EMAIL);
    }
}

package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.approval.application.ConnectorActionResultSource;
import com.bifos.assistant.connector.approval.application.ConnectorActionService;
import com.bifos.assistant.connector.connection.application.ConnectorBindingService;
import com.bifos.assistant.connector.approval.application.ConnectorPolicyService;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionView;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.connection.application.dto.ConnectorPolicyAnswer;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.feedback.application.port.FeedbackConversations;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.dto.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorTool;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.mcp.infra.AgentTokenRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ConnectorCatalogTimes;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 승인 카드의 「이 대화에서 계속 허용」 이 그 대화의 그 에이전트 실행에서만 통하는지 실제 DB 로 확인한다(ADR-20261012 /
 * conversation-grant).
 *
 * <p>계약은 {@code docs/features/connectors/connector-policy/README.md} 의 「대화 허락」 이다. 대시보드의 실행 경로는 대역이 답한다.
 */
@BackendIntegrationTest
class ConnectorConversationGrantTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PROFILE = "conversation-grant-owner";
    /** 같은 주인의 다른 에이전트 profile 이다. 같은 연결을 붙여 같은 대화에서 위임 자식으로 돈다. */
    private static final String OTHER_PROFILE = "conversation-grant-other";

    private static final String DEMO = "demo-notes";
    private static final String WRITE = "write_note";
    /** 상시 허락은 닫았지만 계정 밖으로 나가지 않는 도구다. 네이버 임시저장 글 불러오기와 같은 선언이다. */
    private static final String DRAFT = "read_draft";
    /** 계정 밖의 사람에게 보내는 도구다. */
    private static final String MAIL = "mail_note";
    private static final String ALWAYS = "send_note";
    /** 상시 허락을 닫고 밖으로 나가지 않지만 대화 허락을 선언하지 않은 도구다. Gmail 의 필터 도구와 같은 선언이다. */
    private static final String FILTER = "create_filter";
    private static final String ARGS = "{\"text\":\"안녕\"}";

    private static final ConnectorManifest DECLARING = new ConnectorManifest(
        DEMO,
        "검사용 메모",
        "",
        List.of(),
        "list_scopes",
        "demo",
        2,
        List.of(
            new ConnectorTool("list_scopes", "READ", "none", null, null, List.of(), null, Map.of(), false),
            new ConnectorTool(WRITE, "WRITE", "required", "메모 쓰기", true, List.of(), null, Map.of(), false, true),
            new ConnectorTool(DRAFT, "WRITE", "required", "글 불러오기", false, List.of(), null, Map.of(), false, true),
            new ConnectorTool(MAIL, "WRITE", "required", "메모 보내기", false, List.of(), null, Map.of(), true),
            new ConnectorTool(ALWAYS, "WRITE", "always", null, false, List.of(), null, Map.of(), false),
            new ConnectorTool(FILTER, "WRITE", "required", "필터 만들기", false, List.of(), null, Map.of(), false)));

    @Autowired
    ConnectorPolicyService policies;

    @Autowired
    ConnectorActionService service;

    @Autowired
    ConnectorActionResultSource resultSource;

    @Autowired
    ConnectorBindingService bindingService;

    @Autowired
    ConnectorActionRepository actions;

    @Autowired
    ConnectorConnectionRepository connections;

    @Autowired
    ConnectorBindingRepository bindings;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    AgentTokenRepository tokens;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    FeedbackConversations feedbackConversations;

    @Autowired
    PlatformTransactionManager transactionManager;

    private AppUser owner;
    private CurrentUser me;
    private Agent agent;
    private Agent other;
    private ConnectorConnection connection;
    private Conversation conversation;
    private String root;


    @BeforeEach
    void setUp() {
        deleteRows();
        doReturn(true).when(feedbackConversations).isActive(anyLong());
        ConnectorCatalogTimes.expire();
        when(connector.readCatalog()).thenReturn(List.of(DECLARING));
        when(connector.execute(anyString(), anyString(), anyString(), anyString()))
            .thenReturn(CallResult.success(JSON.readTree("{\"saved\":true}")));

        owner = users.save(AppUser.of("conversation-grant@example.com", "주인", 1L, UserRole.MEMBER));
        me = currentUser(owner);
        agent = agents.save(agent(PROFILE));
        other = agents.save(agent(OTHER_PROFILE));
        Instant connectedAt = Instant.parse("2026-10-01T00:00:00Z");
        ConnectorConnection pending = ConnectorConnection.pending(owner.id(), DEMO, connectedAt);
        pending.ready(connectedAt);
        connection = connections.save(pending);
        bind(agent);
        bind(other);
        conversation = startConversation();
        root = startRun(agent, PROFILE, conversation.id(), null);
    }


    @AfterEach
    void tearDown() {
        deleteRows();
    }


    @Test
    @DisplayName("옛 상시 허락과 대화 허락을 보지 않고 같은 도구를 바로 허용한다")
    void existingGrantsDoNotAffectImmediateWrites() {
        var expires = Instant.now().plus(Duration.ofDays(1));
        long standing = grants().tool(owner.id(), DEMO, WRITE, expires);
        long inConversation = grants().conversation(owner.id(), conversation.id(), agent.id(), DEMO, WRITE, expires);

        assertThat(ask(root, WRITE, ARGS).allowed()).isTrue();
        grants().revoke(standing, Instant.now());
        grants().revoke(inConversation, Instant.now());

        assertThat(ask(root, WRITE, ARGS).allowed()).isTrue();
        assertThat(service.grants(me)).isEmpty();
        assertThat(service.conversationGrants(me, conversation.id())).isEmpty();
    }


    @Test
    @DisplayName("옛 허락을 거두는 요청은 각 허락의 종류를 확인한다")
    void grantIdsDoNotCrossScopes() {
        var expires = Instant.now().plus(Duration.ofDays(1));
        long standing = grants().tool(owner.id(), DEMO, WRITE, expires);
        long inConversation = grants().conversation(owner.id(), conversation.id(), agent.id(), DEMO, WRITE, expires);

        assertCode(() -> service.revokeGrant(me, inConversation), ErrorCode.CONNECTOR_ACTION_NOT_FOUND);
        assertCode(() -> service.revokeConversationGrant(me, conversation.id(), standing), ErrorCode.CONNECTOR_ACTION_NOT_FOUND);
        assertThat(grants().tools()).singleElement().satisfies(row -> assertThat(row.revokedAt()).isNull());
        assertThat(grants().conversations()).singleElement().satisfies(row -> assertThat(row.revokedAt()).isNull());
    }


    @Test
    @DisplayName("허락을 거두기 전에 읽은 승인 줄을 저장해도 거둔 시각을 보존한다")
    void staleActionSaveKeepsRevokedGrant() {
        long grantId = grants().tool(owner.id(), DEMO, WRITE, Instant.now().plus(Duration.ofDays(1)));
        ExecutorService other = Executors.newSingleThreadExecutor();
        try {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                ConnectorAction stale = actions.findById(grantId).orElseThrow();
                try {
                    other.submit(() -> service.revokeGrant(me, grantId)).get();
                } catch (Exception ex) {
                    throw new IllegalStateException(ex);
                }
                stale.markDelivered(Instant.now());
            });
        } finally {
            other.shutdownNow();
        }

        assertThat(grants().tools()).singleElement().satisfies(row -> assertThat(row.revokedAt()).isNotNull());
        assertThat(actions.findById(grantId).orElseThrow().resultDeliveredAt()).isNotNull();
    }


    /** 주인 에이전트의 실행에서 부른 새 호출 하나의 판정을 묻는다. */
    private ConnectorPolicyAnswer ask(String session, String tool, String args) {
        return policies.decide(PROFILE, session, session, "call_" + UUID.randomUUID(), "mcp__demo__" + tool, tool, args);
    }


    private ConnectorActionView listed(UUID actionId) {
        return service.listForConversation(me, conversation.id()).stream()
            .filter(view -> view.actionId().equals(actionId))
            .findFirst()
            .orElseThrow();
    }


    private Agent agent(String profile) {
        return Agent.of(
            "grant-" + UUID.randomUUID(),
            "검사용 메모",
            profile,
            "http://localhost",
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            owner.id());
    }


    private ConnectorBinding bind(Agent target) {
        Instant now = Instant.parse("2026-10-01T00:00:00Z");
        ConnectorBinding binding = ConnectorBinding.pending(target, connection, "demo", now);
        binding.ready(now);
        return bindings.save(binding);
    }


    private Conversation startConversation() {
        return conversations.save(Conversation.startedBy(owner.id(), "대화 허락", agent.id(), Instant.now()));
    }


    /** 그 대화에서 도는 실행 하나를 만들고 루트 session 을 돌려준다. {@code parent} 가 있으면 그 실행의 위임 자식이다. */
    private String startRun(Agent runner, String profile, Long conversationId, AgentExecution parent) {
        String session = "fos-" + UUID.randomUUID();
        var run = AgentExecution.builder()
            .userId(owner.id())
            .agentId(runner.id())
            .conversationId(conversationId)
            .profileName(profile)
            .hermesSessionId(session)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(Instant.parse("2026-10-01T00:00:00Z"));
        if (parent != null) {
            run.parentExecutionId(parent.id()).rootExecutionId(parent.id()).delegationKey("child-" + UUID.randomUUID());
        }
        executions.save(run.build());
        return session;
    }


    private static void assertCode(ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call)
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(expected));
    }


    private static CurrentUser currentUser(AppUser user) {
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    /** 이 검사가 쓰는 표를 비운다. 컨텍스트를 함께 쓰는 다음 검사에 행을 남기지 않게 검사 뒤에도 부른다. */
    private void deleteRows() {
        jdbc.update("DELETE FROM decision_feedback_event");
        jdbc.update("DELETE FROM connector_action");
        bindings.deleteAll();
        connections.deleteAll();
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE, OTHER_PROFILE));
        agents.deleteAll();
        tokens.deleteAll();
        users.deleteAll();
    }


    private GrantRows grants() {
        return new GrantRows(jdbc);
    }
}

package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.approval.application.ConnectorActionService;
import com.bifos.assistant.connector.approval.application.ConnectorPolicyService;
import com.bifos.assistant.connector.connection.application.dto.ConnectorPolicyAnswer;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.feedback.application.port.FeedbackConversations;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorTool;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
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
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import java.util.ArrayList;
import com.bifos.assistant.connector.action.application.ConnectorApprovalRows;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.connection.application.ConnectorToolPolicies;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.shared.util.Sha256;
import java.time.Duration;
import java.time.Instant;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * {@code "pending": "replace"} 를 선언한 도구의 새 승인 줄이 같은 사용자의 같은 도구의 앞 카드를 닫는지 실제 DB 로 확인한다.
 *
 * <p>계약은 {@code docs/features/connectors/connector-policy/README.md} 의 「승인이 필요한 호출」 과 spending-review 설계의 「앞
 * 카드 닫기」 다.
 */
@BackendIntegrationTest
class ConnectorPendingReplaceTest {
    private static final String PROFILE = "pending-replace-owner";
    private static final String DEMO = "demo-notes";
    /** 앞 카드를 닫는다고 선언한 도구다. 고친 목표를 다시 제안하는 저장 도구와 같은 선언이다. */
    private static final String SAVE = "save_goal";
    /** 같은 선언을 한 다른 도구다. */
    private static final String SAVE_OTHER = "save_limit";
    /** 선언하지 않은 도구다. 지출 기록처럼 여러 번 부르는 것이 정상이다. */
    private static final String WRITE = "write_note";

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
            replacing(SAVE, "목표 저장"),
            replacing(SAVE_OTHER, "한도 저장"),
            new ConnectorTool(WRITE, "WRITE", "required", "메모 쓰기", true, List.of(), null, Map.of(), false)));

    @Autowired
    ConnectorPolicyService policies;

    @Autowired
    ConnectorActionService service;

    @Autowired
    ConnectorApprovalRows approvalRows;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    ConnectorActionRepository actions;

    @Autowired
    ConnectorConnectionRepository connections;

    @Autowired
    ConnectorBindingRepository bindings;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    AgentTokenRepository tokens;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ProactiveCheckRepository checks;

    private final List<Long> createdChecks = new ArrayList<>();

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    FeedbackConversations feedbackConversations;

    private AppUser owner;
    private CurrentUser me;
    private Agent agent;
    private ConnectorConnection connection;
    private Conversation conversation;
    private String root;


    @BeforeEach
    void setUp() {
        deleteRows();
        doReturn(true).when(feedbackConversations).isActive(anyLong());
        ConnectorCatalogTimes.expire();
        when(connector.readCatalog()).thenReturn(List.of(DECLARING));

        owner = users.save(AppUser.of("pending-replace@example.com", "주인", 1L, UserRole.MEMBER));
        me = new CurrentUser(owner.id(), owner.email(), owner.displayName(), owner.groupId(), owner.role());
        agent = agents.save(Agent.of(
            "replace-" + UUID.randomUUID(),
            "검사용 메모",
            PROFILE,
            "http://localhost",
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            owner.id()));
        Instant connectedAt = Instant.parse("2026-10-01T00:00:00Z");
        ConnectorConnection pending = ConnectorConnection.pending(owner.id(), DEMO, connectedAt);
        pending.ready(connectedAt);
        connection = connections.save(pending);
        ConnectorBinding binding = ConnectorBinding.pending(agent, connection, "demo", connectedAt);
        binding.ready(connectedAt);
        bindings.save(binding);
        conversation = conversations.save(Conversation.startedBy(owner.id(), "앞 카드 닫기", agent.id(), Instant.now()));
        root = startRun();
    }


    @AfterEach
    void tearDown() {
        deleteRows();
    }


    @Test
    @DisplayName("앞 카드를 닫는 도구의 새 카드는 같은 사용자의 앞 PENDING 카드를 replaced 로 닫고, 닫힌 카드는 승인할 수 없으며 취소 알림 줄이 남는다")
    void newCardClosesThePreviousPendingCard() {
        UUID first = ask(root, SAVE, "{\"food\":300000}").actionId();

        UUID second = ask(root, SAVE, "{\"food\":250000}").actionId();

        assertThat(second).isNotEqualTo(first);
        assertThat(row(first)).satisfies(action -> {
            assertThat(action.status()).isEqualTo(ActionStatus.REJECTED);
            assertThat(action.errorCode()).isEqualTo("replaced");
            assertThat(action.decidedAt()).isNotNull();
        });
        assertThat(row(second).status()).isEqualTo(ActionStatus.PENDING);
        assertThatThrownBy(() -> service.approve(me, first, null, false))
            .isInstanceOfSatisfying(
                ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONNECTOR_ACTION_NOT_PENDING));
        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id()))
            .extracting(ChatMessage::content)
            .containsExactly("새 요청이 와서 앞선 「목표 저장」 요청을 취소했어요");
    }


    @Test
    @DisplayName("다른 실행이 부른 같은 도구의 카드도 닫는다")
    void closesAcrossRuns() {
        UUID first = ask(root, SAVE, "{\"food\":300000}").actionId();

        UUID later = ask(startRun(), SAVE, "{\"food\":200000}").actionId();

        assertThat(row(first).errorCode()).isEqualTo("replaced");
        assertThat(row(later).status()).isEqualTo(ActionStatus.PENDING);
    }


    @Test
    @DisplayName("선언하지 않은 도구와 같은 플러그인의 다른 도구의 카드는 새 카드가 생겨도 PENDING 그대로다")
    void undeclaredAndOtherToolsKeepTheirCards() {
        UUID note = ask(root, WRITE, "{\"text\":\"하나\"}").actionId();
        UUID limit = ask(root, SAVE_OTHER, "{\"food\":100000}").actionId();

        UUID nextNote = ask(root, WRITE, "{\"text\":\"둘\"}").actionId();
        UUID goal = ask(root, SAVE, "{\"food\":300000}").actionId();

        assertThat(List.of(note, nextNote, limit, goal))
            .extracting(id -> row(id).status())
            .containsOnly(ActionStatus.PENDING);
    }


    @Test
    @DisplayName("이미 실행 중인 앞 줄과 다른 사용자의 앞 카드는 닫지 않는다")
    void leavesExecutingAndOtherUsersRows() {
        UUID executing = ask(root, SAVE, "{\"food\":300000}").actionId();
        jdbc.update("UPDATE connector_action SET status = 'EXECUTING' WHERE id = ?", row(executing).id());
        AppUser sibling = users.save(AppUser.of("pending-replace-sibling@example.com", "형제", 1L, UserRole.MEMBER));
        UUID siblings = ask(root, SAVE, "{\"food\":280000}").actionId();
        // 같은 플러그인과 도구의 카드를 다른 사용자의 것으로 옮겨 둔다. 가족의 다른 사람이 띄운 카드와 같다.
        jdbc.update("UPDATE connector_action SET user_id = ? WHERE id = ?", sibling.id(), row(siblings).id());

        UUID mine = ask(root, SAVE, "{\"food\":250000}").actionId();

        assertThat(row(executing).status()).isEqualTo(ActionStatus.EXECUTING);
        assertThat(row(executing).errorCode()).isNull();
        assertThat(row(siblings).status()).isEqualTo(ActionStatus.PENDING);
        assertThat(row(mine).status()).isEqualTo(ActionStatus.PENDING);
    }


    private static ConnectorTool replacing(String name, String title) {
        return new ConnectorTool(name, "WRITE", "required", title, false, List.of(), null, Map.of(), null, false, null, false,
            false, true);
    }


    /** 그 session 의 실행에 배포 전에 만들어진 승인 줄을 준비한다. 지금은 승인 줄을 새로 만드는 판정이 없어 줄을 직접 저장한다. */
    private ConnectorPolicyAnswer ask(String session, String tool, String args) {
        AgentExecution origin = executions.findAll().stream()
            .filter(each -> session.equals(each.hermesSessionId()))
            .findFirst()
            .orElseThrow();
        Instant now = Instant.now();
        var declared = ConnectorToolPolicies.find(DECLARING, tool);
        var decision = new ToolPolicyDecision(ActionDecision.NEEDS_APPROVAL, null, ToolRisk.WRITE, ToolApproval.REQUIRED);
        var row = ConnectorAction.decided(connection, origin.agentId(), origin, "mcp__demo__" + tool, tool,
            decision, false, Sha256.hex(UUID.randomUUID().toString()), Sha256.hex(args), now);
        row.awaitApproval(now.plus(Duration.ofHours(24)));
        ConnectorAction saved = new TransactionTemplate(transactionManager)
            .execute(status -> approvalRows.storePending(row, args, declared, now));
        return new ConnectorPolicyAnswer(false, "", saved.publicId());
    }


    private ConnectorAction row(UUID actionId) {
        return actions.findByPublicId(actionId).orElseThrow();
    }


    /** 그 대화에서 도는 실행 하나를 만들고 루트 session 을 돌려준다. */
    private String startRun() {
        String session = "fos-" + UUID.randomUUID();
        AgentExecution run = executions.save(AgentExecution.builder()
            .userId(owner.id())
            .agentId(agent.id())
            .conversationId(conversation.id())
            .profileName(PROFILE)
            .hermesSessionId(session)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(Instant.parse("2026-10-01T00:00:00Z"))
            .build());
        ProactiveCheck check = ProactiveCheck.started(owner.id(), agent.id(), conversation.id(), CheckTrigger.MANUAL, true, Instant.now());
        check.attachRoot(run.id(), session);
        createdChecks.add(checks.save(check).id());
        return session;
    }


    /** 이 검사가 쓰는 표를 비운다. 컨텍스트를 함께 쓰는 다음 검사에 행을 남기지 않게 검사 뒤에도 부른다. */
    private void deleteRows() {
        checks.deleteAllById(createdChecks);
        createdChecks.clear();
        jdbc.update("DELETE FROM decision_feedback_event");
        jdbc.update("DELETE FROM connector_action");
        bindings.deleteAll();
        connections.deleteAll();
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
        agents.deleteAll();
        tokens.deleteAll();
        users.deleteAll();
    }
}

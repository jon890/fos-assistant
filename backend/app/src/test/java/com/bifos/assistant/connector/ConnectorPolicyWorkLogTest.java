package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.action.application.ConnectorWorkLogs;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.approval.application.ConnectorActionService;
import com.bifos.assistant.connector.approval.application.ConnectorPolicyService;
import com.bifos.assistant.connector.connection.application.dto.ConnectorPolicyAnswer;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.crypto.domain.KeyOwner;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.feedback.application.port.FeedbackConversations;
import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.mcp.infra.AgentTokenRepository;
import com.bifos.assistant.orchestration.trace.application.dto.PluginCallEnded;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.runtime.domain.ToolDetailRedactor;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ConnectorCatalogTimes;
import com.bifos.assistant.usage.execution.application.ExecutionCompletionRecorder;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.worklog.application.WorkLogWriter;
import com.bifos.assistant.worklog.infra.repository.WorkLogRepository;
import com.bifos.assistant.connector.action.application.ConnectorApprovalRows;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.connection.domain.ConnectorToolPolicies;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.shared.util.Sha256;
import java.time.Clock;
import java.time.Duration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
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
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

/**
 * 플러그인 쓰기와 보내기가 실행 전에 작업 기록을 남기고, 기록하지 못하면 실행하지 않으며, 결과를 한 번 채우는지 실제 DB 로 본다(스펙 open-agent-tools
 * REQ12, ADR-20261203 / work-log).
 *
 * <p>일반 쓰기는 바로 허용한다. 승인 카드 경로는 쓰기 허용 살펴보기에서 확인한다.
 */
@BackendIntegrationTest
class ConnectorPolicyWorkLogTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PROFILE = "work-log-owner";
    private static final String DEMO = "demo-notes";
    private static final String WRITE = "write_note";
    private static final String MAIL = "mail_note";
    private static final String SUBMIT = "submit_rows";
    private static final String ARGS = "{\"text\":\"안녕\",\"password\":\"hunter2-secret\"}";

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
            new ConnectorTool(MAIL, "WRITE", "required", "메모 보내기", false, List.of(), null, Map.of(), true),
            new ConnectorTool(SUBMIT, "WRITE", "none", "거래 넣기", null, List.of(), null, Map.of(), null, false, null, false, false, false, false,
                List.of("approvalNumber"))));

    @Autowired
    ConnectorPolicyService policies;
    @Autowired
    ConnectorActionService service;

    @Autowired
    ConnectorApprovalRows approvalRows;

    @Autowired
    PlatformTransactionManager transactionManager;
    @Autowired
    ConnectorWorkLogs workLogs;
    @Autowired
    WorkLogRepository logs;
    @Autowired
    OwnedTextCipher cipher;
    @Autowired
    ExecutionCompletionRecorder completions;
    @Autowired
    ApplicationEventPublisher events;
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
    ProactiveCheckRepository checks;
    @Autowired
    HermesConnectorClient connector;
    @Autowired
    FeedbackConversations feedbackConversations;

    private AppUser owner;
    private CurrentUser me;
    private Agent agent;
    private Conversation conversation;
    private String root;
    private WorkLogWriter realWriter;
    private Long checkId;


    @BeforeEach
    void setUp() {
        deleteRows();
        realWriter = (WorkLogWriter)ReflectionTestUtils.getField(workLogs, "writer");
        doReturn(true).when(feedbackConversations).isActive(anyLong());
        ConnectorCatalogTimes.expire();
        when(connector.readCatalog()).thenReturn(List.of(DECLARING));
        when(connector.execute(anyString(), anyString(), anyString(), anyString()))
            .thenReturn(CallResult.success(JSON.readTree("{\"saved\":true}")));
        owner = users.save(AppUser.of("work-log-policy@example.com", "주인", 1L, UserRole.MEMBER));
        me = new CurrentUser(owner.id(), owner.email(), owner.displayName(), owner.groupId(), owner.role());
        agent = agents.save(Agent.of("work-log-" + UUID.randomUUID(), "기록 비서", PROFILE, "http://localhost", CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, owner.id()));
        Instant connectedAt = Instant.parse("2026-10-01T00:00:00Z");
        ConnectorConnection pending = ConnectorConnection.pending(owner.id(), DEMO, connectedAt);
        pending.ready(connectedAt);
        ConnectorConnection connection = connections.save(pending);
        ConnectorBinding binding = ConnectorBinding.pending(agent, connection, "demo", connectedAt);
        binding.ready(connectedAt);
        bindings.save(binding);
        conversation = conversations.save(Conversation.startedBy(owner.id(), "작업 기록", agent.id(), Instant.now()));
        root = startRun().hermesSessionId();
    }


    @AfterEach
    void tearDown() {
        ReflectionTestUtils.setField(workLogs, "writer", realWriter);
        if (checkId != null) {
            checks.deleteById(checkId);
        }
        deleteRows();
    }


    @Test
    @DisplayName("살펴보기에서 승인한 쓰기는 실행 전에 기록하고 결과를 채우며, 인자는 봉인한다")
    void approvedWriteIsLoggedBeforeExecution() {
        UUID actionId = askForApproval();
        assertThat(rows()).as("승인을 기다리는 동안은 실행하지 않아 줄이 없다").isEmpty();

        when(connector.execute(anyString(), anyString(), anyString(), anyString())).thenAnswer(call -> {
            assertThat(rows()).singleElement().satisfies(row -> assertThat(row.get("result")).isNull());
            return CallResult.success(JSON.readTree("{\"saved\":true}"));
        });
        service.approve(me, actionId, null, false);

        Map<String, Object> row = rows().getFirst();
        assertThat(rows()).hasSize(1);
        assertThat(row.get("kind")).isEqualTo("WRITE");
        assertThat(row.get("target")).isEqualTo("검사용 메모");
        assertThat(row.get("summary")).isEqualTo("검사용 메모에서 메모 쓰기를 했다");
        assertThat(row.get("agent_name")).isEqualTo("기록 비서");
        assertThat(row.get("result")).isEqualTo("DONE");
        String raw = opened(row);
        assertThat(raw).contains("안녕").doesNotContain("hunter2-secret");
    }


    @Test
    @DisplayName("카드 없이 허용한 쓰기는 허용 답 전에 줄이 커밋되고 hook 의 끝 사건이 결과를 한 번만 채운다")
    void allowedWriteIsLoggedAndSettledByHook() {
        String callId = "call_" + UUID.randomUUID();

        ConnectorPolicyAnswer allowed = ask(callId, WRITE);
        assertThat(allowed.allowed()).isTrue();
        assertThat(allowed.actionId()).isNull();
        assertThat(rows()).singleElement().satisfies(row -> {
            assertThat(row.get("kind")).isEqualTo("WRITE");
            assertThat(row.get("result")).isNull();
            assertThat(row.get("summary")).isEqualTo("검사용 메모에서 메모 쓰기를 했다");
            assertThat(opened(row)).contains("안녕").doesNotContain("hunter2-secret");
        });
        ConnectorPolicyAnswer replayed = ask(callId, WRITE);

        assertThat(replayed.allowed()).isTrue();
        List<Map<String, Object>> hooked = rows().stream().filter(row -> ((String)row.get("source_key")).startsWith("hook:")).toList();
        assertThat(hooked).as("같은 호출이 다시 와도 줄은 하나다").hasSize(1);
        assertThat(hooked.getFirst().get("result")).isNull();

        events.publishEvent(new PluginCallEnded(PROFILE, root, root, callId, false, null, false));
        events.publishEvent(new PluginCallEnded(PROFILE, root, root, callId, true, "tool_error", false));

        assertThat(resultOf(hooked.getFirst())).isEqualTo("DONE");
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "{\"rows\":[{\"memo\":\"점심\",\"approvalNumber\":\"00112233\"}]}",
        "{\"memo\":\"점심\",\"transactions[0].approvalNumber\":\"00112233\"}",
        "{\"memo\":\"점심\",\"approvalNumbers\":[\"00112233\"]}"})
    @DisplayName("비밀 인자를 선언한 도구의 쓰기 작업 기록은 이름을 맞게 적었든 틀리게 적었든 값 없이 모양만 남긴다")
    void declaredSecretArgumentIsHiddenInWorkLog(String args) {
        ConnectorPolicyAnswer allowed = policies.decide(PROFILE, root, root, "call_" + UUID.randomUUID(), "mcp__demo__" + SUBMIT, SUBMIT, args);

        assertThat(allowed.allowed()).isTrue();
        assertThat(rows()).singleElement().satisfies(row -> assertThat(opened(row))
            .contains("memo", "approvalNumber", "[가림]").doesNotContain("00112233", "점심"));
    }


    @Test
    @DisplayName("승인 카드로 실행한 쓰기도 원래 인자로 실행하고 작업 기록에는 값 없이 모양만 남긴다")
    void declaredSecretArgumentIsHiddenInApprovedWorkLog() {
        String args = "{\"rows\":[{\"memo\":\"점심\",\"approvalNumber\":\"00112233\"}]}";

        service.approve(me, askForApproval(SUBMIT, args), null, false);

        verify(connector).execute(anyString(), anyString(), anyString(), contains("00112233"));
        assertThat(rows()).singleElement().satisfies(row -> assertThat(opened(row))
            .contains("memo", "approvalNumber", "[가림]").doesNotContain("00112233", "점심"));
    }


    @Test
    @DisplayName("ask 플러그인에서 도구의 원래 이름이 비어도 등록 이름으로 선언을 찾아 가리고, 선언에 없는 도구는 인자를 통째로 가린다")
    void askPluginWithoutToolNameHidesSecretArgument() {
        when(connector.readCatalog()).thenReturn(List.of(new ConnectorManifest(DEMO, "검사용 메모", "", List.of(), "list_scopes", "demo", 2,
            DECLARING.tools(), List.of(), null, false, false, null, null, null, null, null, ConnectorManifest.DEFAULT_TOOL_POLICY_ASK)));
        ConnectorCatalogTimes.expire();
        String args = "{\"rows\":[{\"memo\":\"점심\",\"approvalNumber\":\"00112233\"}]}";

        for (String tool : List.of(SUBMIT, "undeclared_rows")) {
            assertThat(policies.decide(PROFILE, root, root, "call_" + UUID.randomUUID(), "mcp__demo__" + tool, null, args).allowed()).as(tool).isTrue();
        }

        assertThat(rows()).hasSize(2);
        assertThat(opened(rows().get(0))).contains("approvalNumber", "[가림]").doesNotContain("점심", "00112233");
        assertThat(opened(rows().get(1))).contains(ToolDetailRedactor.UNDECLARED_ARGUMENTS_HIDDEN).doesNotContain("점심", "00112233");
    }


    @Test
    @DisplayName("끝난 실행에서 hook 결과가 오지 않은 줄만 결과 모름이 되고 승인 카드 줄은 그대로다")
    void finishedExecutionSettlesOnlyHookRows() {
        UUID card = askForApproval();
        service.approve(me, card, null, false);
        ask("call_" + UUID.randomUUID(), WRITE);
        AgentExecution run = executions.findAll().stream().filter(each -> root.equals(each.hermesSessionId())).findFirst().orElseThrow();

        completions.fail(run, "test_failed");

        assertThat(rows()).extracting(row -> row.get("result")).containsExactlyInAnyOrder("DONE", "UNKNOWN");
    }


    @Test
    @DisplayName("실행하는 동안 기동 정리가 승인 줄을 끝내면 작업 기록도 결과 모름으로 채우고 늦게 온 결과는 덮지 않는다")
    void interruptedApprovalSettlesLog() {
        UUID actionId = askForApproval();
        when(connector.execute(anyString(), anyString(), anyString(), anyString())).thenAnswer(call -> {
            service.markInterrupted(Instant.now());
            return CallResult.success(JSON.readTree("{\"saved\":true}"));
        });

        service.approve(me, actionId, null, false);

        assertThat(actions.findByPublicId(actionId).orElseThrow().status()).isEqualTo(ActionStatus.UNKNOWN);
        assertThat(rows()).singleElement().satisfies(row -> assertThat(row.get("result")).isEqualTo("UNKNOWN"));
    }


    @Test
    @DisplayName("밖으로 보내는 도구는 보내기 종류로 남는다")
    void outboundToolIsSend() {
        ConnectorPolicyAnswer allowed = ask("call_" + UUID.randomUUID(), MAIL);
        assertThat(allowed.allowed()).isTrue();
        assertThat(allowed.actionId()).isNull();

        assertThat(rows()).singleElement().satisfies(row -> {
            assertThat(row.get("kind")).isEqualTo("SEND");
            assertThat(row.get("summary")).isEqualTo("검사용 메모에서 메모 보내기를 했다");
        });
    }


    @Test
    @DisplayName("작업 기록을 쓰지 못하면 카드 없는 쓰기는 막고 판정 줄도 남기지 않으며, 승인 카드는 실행하지 않고 기다리는 채로 둔다")
    void failingLogBlocksExecution() {
        UUID waiting = askForApproval();
        long before = actions.count();
        ReflectionTestUtils.setField(workLogs, "writer", failingWriter());

        ConnectorPolicyAnswer blocked = ask("call_" + UUID.randomUUID(), WRITE);
        assertThatThrownBy(() -> service.approve(me, waiting, null, false))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONNECTOR_UNAVAILABLE));

        assertThat(blocked.allowed()).isFalse();
        assertThat(actions.count()).as("막은 호출의 판정 줄도 되돌려진다").isEqualTo(before);
        assertThat(actions.findByPublicId(waiting).orElseThrow().status()).isEqualTo(ActionStatus.PENDING);
        verify(connector, never()).execute(anyString(), anyString(), anyString(), anyString());
        assertThat(rows()).isEmpty();
    }


    private AgentExecution startRun() {
        return executions.save(AgentExecution.builder().userId(owner.id()).agentId(agent.id()).conversationId(conversation.id()).profileName(PROFILE)
            .hermesSessionId("fos-" + UUID.randomUUID()).costMode(CostMode.SUBSCRIPTION).status(ExecutionStatus.RUNNING)
            .startedAt(Instant.parse("2026-10-01T00:00:00Z")).build());
    }


    private UUID askForApproval() {
        return askForApproval(WRITE, "{\"text\":\"안녕\"}");
    }


    private UUID askForApproval(String tool, String args) {
        AgentExecution run = startRun();
        String session = run.hermesSessionId();
        var check = ProactiveCheck.started(owner.id(), agent.id(), conversation.id(), CheckTrigger.MANUAL, true, Instant.now());
        check.attachRoot(run.id(), session);
        checkId = checks.save(check).id();
        // 지금은 승인 줄을 새로 만드는 판정이 없어 배포 전에 만들어진 승인 줄을 직접 저장한다.
        var connection = connections.findByUserIdAndConnectorId(owner.id(), DEMO).orElseThrow();
        Instant now = Instant.now();
        var decision = new ToolPolicyDecision(ActionDecision.NEEDS_APPROVAL, null, ToolRisk.WRITE, ToolApproval.REQUIRED);
        var row = ConnectorAction.decided(connection, run.agentId(), run, "mcp__demo__" + tool, tool,
            decision, false, Sha256.hex(UUID.randomUUID().toString()), Sha256.hex(args), now);
        row.awaitApproval(now.plus(Duration.ofHours(24)));
        return new TransactionTemplate(transactionManager)
            .execute(status -> approvalRows.storePending(row, args, ConnectorToolPolicies.find(DECLARING, tool), now))
            .publicId();
    }


    private WorkLogWriter failingWriter() {
        OwnedTextCipher broken = mock(OwnedTextCipher.class);
        when(broken.enabled()).thenReturn(true);
        when(broken.seal(any(), anyString(), anyString())).thenThrow(new IllegalStateException("data key"));
        return new WorkLogWriter(logs, broken, Clock.systemUTC());
    }


    private ConnectorPolicyAnswer ask(String callId, String tool) {
        return policies.decide(PROFILE, root, root, callId, "mcp__demo__" + tool, tool, MAIL.equals(tool) ? "{\"text\":\"안녕\"}" : ARGS);
    }


    private List<Map<String, Object>> rows() {
        return jdbc.queryForList("SELECT * FROM work_log WHERE user_id = ? ORDER BY id", owner.id());
    }


    private Object resultOf(Map<String, Object> row) {
        return jdbc.queryForObject("SELECT result FROM work_log WHERE id = ?", String.class, row.get("id"));
    }


    private String opened(Map<String, Object> row) {
        String key = (String)row.get("source_key");
        return cipher.open(((Number)row.get("raw_key_id")).longValue(), KeyOwner.user(owner.id()), WorkLogWriter.aad(owner.id(), key),
            (String)row.get("raw_sealed")).orElseThrow();
    }


    private void deleteRows() {
        jdbc.update("DELETE FROM work_log");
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

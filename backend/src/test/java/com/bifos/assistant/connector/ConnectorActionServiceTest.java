package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.AdditionalAnswers.delegatesTo;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.connector.approval.application.ConnectorActionService;
import com.bifos.assistant.connector.approval.application.ConnectorCheckReportApprovals;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.approval.application.ConnectorPolicyService;
import com.bifos.assistant.connector.action.application.ConnectorActionBodyBackfill;
import com.bifos.assistant.connector.connection.application.ConnectorToolPolicies;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionChanged;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionView;
import com.bifos.assistant.connector.approval.application.dto.ConnectorGrantView;
import com.bifos.assistant.connector.connection.application.dto.ConnectorPolicyAnswer;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.ListedTools;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDenyReason;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.action.domain.type.GrantPeriod;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.feedback.application.port.FeedbackConversations;
import com.bifos.assistant.hermes.application.port.ConnectorExecutionUnknown;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.InstallResult;
import com.bifos.assistant.hermes.application.dto.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorCallError;
import com.bifos.assistant.hermes.application.dto.ConnectorErrorDetail;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorRecovery;
import com.bifos.assistant.hermes.application.dto.ConnectorTool;
import com.bifos.assistant.hermes.application.dto.ConnectorUnknownDetail;
import com.bifos.assistant.hermes.application.dto.ConnectorUnknownErrors;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.mcp.infra.AgentTokenRepository;
import com.bifos.assistant.orchestration.config.DelegationProperties;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ConnectorCatalogTimes;
import com.bifos.assistant.testsupport.ConnectorChangeRecorder;
import com.bifos.assistant.testsupport.ConnectorChangeRecorder.Seen;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

/**
 * 승인 줄을 만들고 승인, 거절, 만료, 상시 허락으로 다루는 흐름을 실제 DB 로 확인한다(ADR-050).
 *
 * <p>계약은 {@code docs/features/connectors/connector-policy/README.md} 의 「플러그인 승인」 이다. 대시보드의 실행 경로는 대역이 답한다. 카탈로그는 보관 시간에
 * 걸리지 않게 검사가 시계를 보관 시간보다 멀리 옮긴다. 컨텍스트 수를 늘리지 않으려고 판정 경로의 끝단 검사와 같은
 * 구성을 쓴다.
 */
@BackendIntegrationTest
class ConnectorActionServiceTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PROFILE = "connector-action-owner";
    /** 같은 주인의 다른 에이전트 profile 이다. 같은 연결을 붙여 그 에이전트에서도 도구를 부른다. */
    private static final String OTHER_PROFILE = "connector-action-other";

    private static final String DEMO = "demo-notes";
    private static final String WRITE = "write_note";
    private static final String MAIL = "mail_note";
    /** 표준 플러그인 검사에서 서버가 읽기 표시를 단 도구다. */
    private static final String STANDARD_READ = "list_notes";
    private static final String ARGS = "{\"text\":\"안녕\",  \"count\":2}";
    private static final String UNKNOWN_CODE = "CAREER_OUTCOME_UNKNOWN";
    private static final String ATTEMPT_ID = "0b7f3c1e-5d2a-4c8e-9f61-2a3b4c5d6e7f";
    private static final long CONVERSATION = 7L;

    /** Gmail 필터 id 처럼 32자 이상의 영숫자 식별자다. 선언하지 않은 칸에서는 가려진다. */
    private static final String LONG_ID = "ANe1BmhXxP8kq3Lr0sT9vUwYzA2bC4dE6fG8hJ";

    /** 화면에서 가려지는 32자 넘는 base64 모양 글이다. */
    private static final String HIDDEN_TOKEN = "QUJDREVGR0hJSktMTU5PUFFSU1RVVldYWVowMTIzNDU2Nzg5";

    /** 승인 방식이 셋 다 있고 상시 허락을 닫은 도구가 하나 있는 커넥터다. MCP 서버 이름이 {@code demo} 라 등록 이름은 {@code mcp__demo__<도구>} 다. */
    private static final ConnectorManifest DECLARING = manifest(List.of(
        new ConnectorTool("list_scopes", "READ", "none", null, null),
        new ConnectorTool(WRITE, "WRITE", "required", "메모 쓰기", null),
        new ConnectorTool("send_note", "WRITE", "always", null, null),
        new ConnectorTool(MAIL, "WRITE", "required", "메모 보내기", Boolean.FALSE)));

    @Autowired
    ConnectorPolicyService policies;

    @Autowired
    ConnectorActionService service;

    @Autowired
    ConnectorConnectionService connectionService;

    @Autowired
    ConnectorActionRepository actions;

    @Autowired
    ConnectorActionBodies bodies;

    @Autowired
    ConnectorActionBodyBackfill bodyBackfill;

    @Autowired
    TextCipher cipher;

    @Autowired
    ConnectorConnectionRepository connections;

    @Autowired
    ConnectorBindingRepository bindings;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    AgentTokenRepository tokens;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    ConnectorChangeRecorder recorder;

    @Autowired
    DelegationProperties delegation;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ProactiveCheckRepository checks;

    @Autowired
    ConnectorCheckReportApprovals reportApprovals;

    @Autowired
    HermesConnectorClient connector;

    /** 이 검사의 대화 번호는 대화 줄 없이 쓰는 고정 값이라, 판단 피드백이 남아 있는 대화로 보게 한다. */
    @Autowired
    FeedbackConversations feedbackConversations;

    private final List<Long> createdChecks = new ArrayList<>();

    private AppUser owner;
    private CurrentUser me;
    private Agent agent;
    private AgentExecution run;
    private String root;


    @Test
    @DisplayName("결과 봉인 중 강제로 flush해도 DB에 평문 결과를 쓰지 않는다")
    void keepsResultPlaintextOutOfMappedColumnsBeforeSealing() {
        UUID actionId = ask(WRITE, ARGS).actionId();
        var action = actions.findByPublicId(actionId).orElseThrow();
        var probing = mock(TextCipher.class, delegatesTo(cipher));
        doAnswer(invocation -> {
            actions.flush();
            assertThat(jdbc.queryForObject("select result_text from connector_action where id = ?", String.class, action.id())).isNull();
            return cipher.seal(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2));
        }).when(probing).seal(anyLong(), anyString(), anyString());
        Object previous = ReflectionTestUtils.getField(bodies, "cipher");
        ReflectionTestUtils.setField(bodies, "cipher", probing);
        try {
            assertThat(service.approve(me, actionId, null).status()).isEqualTo(ActionStatus.SUCCEEDED);
            var saved = actions.findById(action.id()).orElseThrow();
            assertThat(saved.storedResultText()).startsWith("v1.");
            assertThat(saved.resultText()).isEqualTo("{\"saved\":true}");
        } finally {
            ReflectionTestUtils.setField(bodies, "cipher", previous);
        }
    }


    @Test
    @DisplayName("인자 암호화 직전 INSERT는 본문이 비어 있고 암호화 실패는 승인 줄도 롤백한다")
    void rollsBackEmptyInsertWhenArgumentEncryptionFails() {
        long before = actions.count();
        var failing = mock(TextCipher.class);
        when(failing.enabled()).thenReturn(true);
        doAnswer(invocation -> {
            assertThat(jdbc.queryForObject("select args_json from connector_action where user_id = ?", String.class, owner.id())).isNull();
            throw new IllegalStateException("test encryption failure");
        }).when(failing).seal(anyLong(), anyString(), anyString());
        Object previous = ReflectionTestUtils.getField(bodies, "cipher");
        ReflectionTestUtils.setField(bodies, "cipher", failing);
        try {
            assertThatThrownBy(() -> ask(WRITE, ARGS)).isInstanceOf(IllegalStateException.class);
            assertThat(actions.count()).isEqualTo(before);
            verify(connector, never()).execute(anyString(), anyString(), anyString(), anyString());
        } finally {
            ReflectionTestUtils.setField(bodies, "cipher", previous);
        }
    }


    @Test
    @DisplayName("승인 인자와 결과를 암호문으로 저장하고 주인의 조회와 실행에서만 푼다")
    void storesEncryptedBodiesAndExecutesOriginalArguments() {
        UUID actionId = ask(WRITE, ARGS).actionId();
        var before = actions.findByPublicId(actionId).orElseThrow();
        assertThat(before.argsKeyId()).isNotNull();
        assertThat(before.storedArgsJson()).startsWith("v1.").doesNotContain("안녕");
        assertThat(JSON.readTree(service.listForConversation(me, CONVERSATION).getFirst().argsJson())).isEqualTo(JSON.readTree(ARGS));
        assertThat(service.approve(me, actionId, null).status()).isEqualTo(ActionStatus.SUCCEEDED);
        verify(connector).execute(PROFILE, DEMO, "mcp__demo__write_note", ARGS);
        var after = actions.findByPublicId(actionId).orElseThrow();
        assertThat(after.resultKeyId()).isNotNull();
        assertThat(after.storedResultText()).startsWith("v1.").doesNotContain("saved");
        assertThat(after.resultText()).isEqualTo("{\"saved\":true}");
        assertThat(cipher.open(after.argsKeyId(), owner.id() + 1,
            "connector_action:" + after.id() + ":column:args_json:user:" + (owner.id() + 1), after.storedArgsJson())).isEmpty();
        var admin = new CurrentUser(owner.id() + 1, "admin@example.test", "관리자", 1L, UserRole.ADMIN);
        assertThatThrownBy(() -> service.approve(admin, actionId, null)).isInstanceOf(ApiException.class);
    }


    @Test
    @DisplayName("같은 사용자의 승인 암호문을 맞바꿔도 인자를 실행하지 못한다")
    void rejectsArgumentsMovedBetweenActions() {
        var first = actions.findByPublicId(ask(WRITE, ARGS).actionId()).orElseThrow();
        var second = actions.findByPublicId(ask(WRITE, "{\"text\":\"둘째 글\"}").actionId()).orElseThrow();
        jdbc.update("update connector_action set args_json = ? where id = ?", second.storedArgsJson(), first.id());
        jdbc.update("update connector_action set args_json = ? where id = ?", first.storedArgsJson(), second.id());
        for (var row : List.of(first, second)) {
            assertThat(service.approve(me, row.publicId(), null).status()).isEqualTo(ActionStatus.REJECTED);
            assertThat(actions.findById(row.id()).orElseThrow().errorCode()).isEqualTo(ConnectorAction.NOT_EXECUTABLE);
        }
        verify(connector, never()).execute(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("평문 이관은 상태와 원문을 유지하고 두 번 실행해도 암호문을 다시 쓰지 않는다")
    @ExtendWith(OutputCaptureExtension.class)
    void backfillsPlainBodiesIdempotentlyAndPreservesApproval(CapturedOutput output) {
        UUID actionId = ask(WRITE, ARGS).actionId();
        var action = actions.findByPublicId(actionId).orElseThrow();
        jdbc.update("update connector_action set args_json = ?, args_key_id = null where id = ?", ARGS, action.id());
        bodyBackfill.backfill();
        assertThat(output.getOut()).contains("승인 본문 이관 sealed=1 failed=0 remaining=0");
        var sealed = actions.findById(action.id()).orElseThrow();
        assertThat(sealed.storedArgsJson()).startsWith("v1.");
        assertThat(sealed.argsJson()).isEqualTo(ARGS);
        assertThat(sealed.status()).isEqualTo(ActionStatus.PENDING);
        bodyBackfill.backfill();
        assertThat(output.getOut()).contains("승인 본문 이관 sealed=0 failed=0 remaining=0");
        assertThat(actions.findById(action.id()).orElseThrow().storedArgsJson()).isEqualTo(sealed.storedArgsJson());
        service.approve(me, actionId, null);
        jdbc.update("update connector_action set result_text = ?, result_key_id = null where id = ?", "이전 결과", action.id());
        bodyBackfill.backfill();
        var done = actions.findById(action.id()).orElseThrow();
        assertThat(done.resultKeyId()).isNotNull();
        assertThat(done.storedResultText()).startsWith("v1.");
        assertThat(done.resultText()).isEqualTo("이전 결과");
        verify(connector).execute(PROFILE, DEMO, "mcp__demo__write_note", ARGS);
    }


    @Test
    @DisplayName("이관 실패는 평문을 보존하고 실패 건수와 남은 건수를 로그에 남긴다")
    @ExtendWith(OutputCaptureExtension.class)
    void reportsFailedAndRemainingBodyBackfills(CapturedOutput output) {
        UUID actionId = ask(WRITE, ARGS).actionId();
        var action = actions.findByPublicId(actionId).orElseThrow();
        jdbc.update("update connector_action set args_json = ?, args_key_id = null where id = ?", ARGS, action.id());
        var failing = mock(TextCipher.class);
        when(failing.enabled()).thenReturn(true);
        Object previous = ReflectionTestUtils.getField(bodies, "cipher");
        ReflectionTestUtils.setField(bodies, "cipher", failing);
        try {
            bodyBackfill.backfill();
            assertThat(actions.findById(action.id()).orElseThrow().argsKeyId()).isNull();
            assertThat(actions.findById(action.id()).orElseThrow().storedArgsJson()).isEqualTo(ARGS);
            assertThat(output.getOut()).contains("승인 본문 이관 sealed=0 failed=1 remaining=1");
        } finally {
            ReflectionTestUtils.setField(bodies, "cipher", previous);
        }
    }


    @Test
    @DisplayName("읽을 수 없는 결과는 암호문을 노출하지 않고 안내 글로 표시한다")
    void displaysUnreadableResultWithoutLeakingStoredCiphertext() {
        UUID actionId = ask(WRITE, ARGS).actionId();
        service.approve(me, actionId, null);
        var action = actions.findByPublicId(actionId).orElseThrow();
        jdbc.update("update connector_action set result_text = args_json where id = ?", action.id());
        assertThat(actions.findById(action.id()).orElseThrow().resultText()).isEqualTo(ConnectorAction.UNREADABLE_RESULT);
        assertThat(service.listForConversation(me, CONVERSATION).getFirst().resultText()).isEqualTo(ConnectorAction.UNREADABLE_RESULT);
    }


    @Test
    @DisplayName("암호화가 꺼져 있으면 일반 쓰기는 평문 호환으로 저장하고 이관하지 않는다")
    void preservesNonfinancialPlainCompatibilityWhenEncryptionDisabled() {
        var disabled = mock(TextCipher.class);
        Object previous = ReflectionTestUtils.getField(bodies, "cipher");
        ReflectionTestUtils.setField(bodies, "cipher", disabled);
        try {
            UUID actionId = ask(WRITE, ARGS).actionId();
            var action = actions.findByPublicId(actionId).orElseThrow();
            assertThat(action.storedArgsJson()).isEqualTo(ARGS);
            assertThat(action.argsKeyId()).isNull();
            bodyBackfill.backfill();
            assertThat(actions.findById(action.id()).orElseThrow().argsKeyId()).isNull();
            service.approve(me, actionId, null);
            assertThat(actions.findById(action.id()).orElseThrow().resultKeyId()).isNull();
        } finally {
            ReflectionTestUtils.setField(bodies, "cipher", previous);
        }
    }


    @BeforeEach
    void setUp() {
        deleteRows();
        doReturn(true).when(feedbackConversations).isActive(anyLong());
        recorder.start();
        // 앞선 검사가 읽은 카탈로그가 남지 않게 보관 시간보다 멀리 옮긴다.
        ConnectorCatalogTimes.expire();
        when(connector.readCatalog()).thenReturn(List.of(DECLARING));
        when(connector.execute(anyString(), anyString(), anyString(), anyString()))
            .thenReturn(CallResult.success(JSON.readTree("{\"saved\":true}")));

        owner = users.save(AppUser.of("action-owner@example.com", "주인", 1L, UserRole.MEMBER));
        me = currentUser(owner);
        agent = Agent.of(
            "action-" + UUID.randomUUID(),
            "검사용 메모",
            PROFILE,
            "http://localhost",
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            owner.id());

        agent = agents.save(agent);
        root = "fos-" + UUID.randomUUID();
        run = executions.save(AgentExecution.builder()
            .userId(owner.id())
            .agentId(agent.id())
            .conversationId(CONVERSATION)
            .profileName(PROFILE)
            .hermesSessionId(root)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(Instant.parse("2026-10-01T00:00:00Z"))
            .build());
        connect(true);
    }


    @Test
    @DisplayName("보고의 남은 승인은 같은 실행 트리와 사용자의 PENDING 공개 번호만 담는다")
    void reportApprovalsUseActualPendingCardsInTheOwnedTree() {
        UUID rootPending = ask(WRITE, ARGS).actionId();
        UUID rejectedId = ask(WRITE, "{\"text\":\"다른 승인 요청\"}").actionId();
        ConnectorAction rejected = actions.findAll().stream()
            .filter(action -> action.publicId().equals(rejectedId))
            .findFirst()
            .orElseThrow();
        rejected.reject(Instant.now());
        actions.saveAndFlush(rejected);

        UUID childPending = askInWritesAllowedCheck(WRITE, ARGS).actionId();
        ProactiveCheck otherTree = checks.findById(createdChecks.getFirst()).orElseThrow();

        assertThat(reportApprovals.pendingPublicIds(run.id())).containsExactly(rootPending);
        assertThat(reportApprovals.pendingPublicIds(otherTree.rootExecutionId()))
            .containsExactly(childPending);

        jdbc.update("UPDATE connector_action SET user_id = ? WHERE origin_execution_id = ?", owner.id() + 1, run.id());
        assertThat(reportApprovals.pendingPublicIds(run.id())).isEmpty();
    }


    @Test
    @DisplayName("WRITE 도구의 정책 요청은 막고 인자 글자 그대로와 24시간 뒤 만료를 담은 PENDING 줄을 남기며 실행하지 않는다")
    void writeToolRequestIsBlockedAndStoredAsPendingWithArguments() {
        ConnectorPolicyAnswer answer = ask(WRITE, ARGS);

        ConnectorAction row = onlyAction();
        assertThat(answer.allowed()).isFalse();
        assertThat(answer.actionId()).isEqualTo(row.publicId());
        assertThat(answer.message()).contains(row.publicId().toString());
        assertThat(row.status()).isEqualTo(ActionStatus.PENDING);
        assertThat(row.passed()).isFalse();
        assertThat(row.argsJson()).isEqualTo(ARGS);
        assertThat(Duration.between(row.createdAt(), row.expiresAt())).isEqualTo(Duration.ofHours(24));
        verify(connector, never()).execute(anyString(), anyString(), anyString(), anyString());
        // 사건은 줄을 커밋한 뒤에 나간다.
        assertThat(recorder.seen())
            .containsExactly(new Seen(new ConnectorActionChanged(CONVERSATION, row.publicId()), false));
    }


    @Test
    @DisplayName("승인 줄을 보이고 승인해 실행하면 SURFACED, APPROVED, EXECUTION_SUCCEEDED 판단 피드백이 인자 해시와 함께 남는다")
    void recordsDecisionFeedbackForApprovalFlow() {
        UUID actionId = ask(WRITE, ARGS).actionId();

        service.approve(me, actionId, null);

        ConnectorAction row = onlyAction();
        assertThat(feedbackRows())
            .containsExactly(
                tuple("connector_action:" + actionId, "SURFACED", "AGENT", row.argsSha256()),
                tuple("connector_action:" + actionId, "APPROVED", "USER", row.argsSha256()),
                tuple("connector_action:" + actionId, "EXECUTION_SUCCEEDED", "SYSTEM", row.argsSha256()));
        assertThat(jdbc.queryForObject(
            "SELECT COUNT(*) FROM decision_feedback_event WHERE origin_execution_id = ? AND conversation_id = ?",
            Long.class,
            run.id(),
            CONVERSATION))
                .isEqualTo(3L);
    }


    @Test
    @DisplayName("승인 줄을 거절하면 REJECTED 판단 피드백이 남고 실행 결과는 남지 않는다")
    void recordsDecisionFeedbackForRejection() {
        UUID actionId = ask(WRITE, ARGS).actionId();

        service.reject(me, actionId);

        assertThat(feedbackRows()).extracting(row -> row.toList().get(1)).containsExactly("SURFACED", "REJECTED");
    }


    @Test
    @DisplayName("같은 실행이 같은 도구와 같은 인자를 다른 tool_call_id 로 다시 부르면 줄이 하나이고 같은 번호로 답한다")
    void sameToolAndArgumentsInSameRunReuseThePendingAction() {
        ConnectorPolicyAnswer first = ask(WRITE, ARGS);
        ConnectorPolicyAnswer second = ask(WRITE, ARGS);
        ConnectorPolicyAnswer otherArgs = ask(WRITE, "{\"text\":\"다른 글\"}");

        assertThat(second).isEqualTo(first);
        assertThat(otherArgs.actionId()).isNotEqualTo(first.actionId());
        assertThat(actions.findAll()).hasSize(2);
    }


    @Test
    @DisplayName("승인하면 저장한 인자와 값이 같은 인자로 한 번 실행하고 줄이 SUCCEEDED 와 결과를 갖는다")
    void approvalExecutesOnceWithStoredArgumentsAndRecordsResult() {
        UUID actionId = ask(WRITE, ARGS).actionId();
        recorder.clear();

        ConnectorActionView approved = service.approve(me, actionId, null);

        verify(connector, times(1)).execute(PROFILE, DEMO, "mcp__demo__write_note", ARGS);
        assertThat(JSON.readTree(onlyAction().argsJson())).isEqualTo(JSON.readTree("{\"text\":\"안녕\",\"count\":2}"));
        assertThat(approved.status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(approved.title()).isEqualTo("메모 쓰기");
        assertThat(approved.grantAllowed()).isTrue();
        ConnectorAction row = onlyAction();
        assertThat(row.status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(JSON.readTree(row.resultText())).isEqualTo(JSON.readTree("{\"saved\":true}"));
        assertThat(row.decidedAt()).isNotNull();
        assertThat(row.executedAt()).isNotNull();
        assertThat(grants().tools()).isEmpty();
        assertThat(recorder.seen())
            .containsExactly(new Seen(new ConnectorActionChanged(CONVERSATION, actionId), false));
    }


    @AfterEach
    void tearDown() {
        checks.deleteAllById(createdChecks);
        createdChecks.clear();
        deleteRows();
    }


    @Test
    @DisplayName("쓰기를 허용한 살펴보기 트리의 승인 줄을 승인하면 EXECUTING 을 거쳐 저장한 인자로 커넥터 서버에 한 번 닿는다")
    void approvingActionFromWritesAllowedCheckExecutesOnce() {
        UUID actionId = askInWritesAllowedCheck(WRITE, ARGS).actionId();
        assertThat(onlyAction().status()).as("승인 전").isEqualTo(ActionStatus.PENDING);
        AtomicReference<String> statusWhileExecuting = new AtomicReference<>();
        when(connector.execute(anyString(), anyString(), anyString(), anyString()))
            .thenAnswer(call -> {
                statusWhileExecuting.set(jdbc.queryForObject("SELECT status FROM connector_action", String.class));
                return CallResult.success(JSON.readTree("{\"saved\":true}"));
            });

        ConnectorActionView approved = service.approve(me, actionId, null);

        verify(connector, times(1)).execute(PROFILE, DEMO, "mcp__demo__write_note", ARGS);
        assertThat(statusWhileExecuting.get()).as("실행하는 동안의 상태").isEqualTo("EXECUTING");
        assertThat(approved.status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(onlyAction().status()).isEqualTo(ActionStatus.SUCCEEDED);
    }


    @Test
    @DisplayName("살펴보기 트리의 승인 줄은 대화 허락을 선언한 도구여도 대화 허락을 내지 않고, 실어 보내면 VALIDATION_FAILED 다")
    void checkTreeActionCannotTakeConversationGrant() {
        catalogBecomes(manifest(List.of(
            new ConnectorTool("list_scopes", "READ", "none", null, null),
            new ConnectorTool(WRITE, "WRITE", "required", "메모 쓰기", null, List.of(), null, Map.of(), false, true))));
        UUID normal = ask(WRITE, ARGS).actionId();
        UUID inCheck = askInWritesAllowedCheck(WRITE, "{\"text\":\"살펴보기\"}").actionId();

        assertThat(service.listForConversation(me, CONVERSATION))
            .extracting(ConnectorActionView::actionId, ConnectorActionView::conversationGrantAllowed)
            .containsExactlyInAnyOrder(tuple(normal, true), tuple(inCheck, false));
        assertCode(() -> service.approve(me, inCheck, null, true), ErrorCode.VALIDATION_FAILED);
        verify(connector, never()).execute(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("쓰기를 허용한 살펴보기 트리의 READ 와 always 승인 줄은 기간을 실은 승인이 VALIDATION_FAILED 이고 기간 없이 승인하면 한 번 실행한다")
    void grantOnAlwaysReadToolFromCheckIsRejectedAndPlainApprovalExecutes() {
        catalogBecomes(manifest(List.of(
            new ConnectorTool("list_scopes", "READ", "none", null, null),
            new ConnectorTool("peek_scope", "READ", "always", "범위 엿보기", null))));
        UUID actionId = askInWritesAllowedCheck("peek_scope", ARGS).actionId();

        assertThat(actionId).as("승인 줄 번호").isNotNull();
        assertThat(service.listForConversation(me, CONVERSATION))
            .extracting(ConnectorActionView::actionId, ConnectorActionView::grantAllowed)
            .containsExactly(tuple(actionId, false));
        assertCode(() -> service.approve(me, actionId, GrantPeriod.HOUR), ErrorCode.VALIDATION_FAILED);
        assertThat(onlyAction().status()).isEqualTo(ActionStatus.PENDING);
        assertThat(grants().tools()).isEmpty();
        verify(connector, never()).execute(anyString(), anyString(), anyString(), anyString());

        assertThat(service.approve(me, actionId, null).status()).isEqualTo(ActionStatus.SUCCEEDED);
        verify(connector, times(1)).execute(PROFILE, DEMO, "mcp__demo__peek_scope", ARGS);
    }


    @Test
    @DisplayName("같은 승인을 두 번 누르면 둘째는 CONNECTOR_ACTION_NOT_PENDING 이고 실행은 한 번이다")
    void approvingTwiceExecutesOnce() {
        UUID actionId = ask(WRITE, ARGS).actionId();
        service.approve(me, actionId, null);

        assertCode(() -> service.approve(me, actionId, null), ErrorCode.CONNECTOR_ACTION_NOT_PENDING);

        verify(connector, times(1)).execute(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("두 스레드가 동시에 승인해도 실행은 한 번이고 한쪽은 CONNECTOR_ACTION_NOT_PENDING 이다")
    void concurrentApprovalsExecuteOnce() throws Exception {
        UUID actionId = ask(WRITE, ARGS).actionId();
        CountDownLatch start = new CountDownLatch(1);
        when(connector.execute(anyString(), anyString(), anyString(), anyString()))
            .thenAnswer(invocation -> {
                // 실행이 도는 동안 다른 승인이 들어오게 잠시 붙든다.
                Thread.sleep(300);
                return CallResult.success(JSON.readTree("{\"saved\":true}"));
            });
        Callable<Object> approve = () -> {
            start.await();
            try {
                return service.approve(me, actionId, null).status();
            } catch (ApiException ex) {
                return ex.code();
            }
        };
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Object> first = pool.submit(approve);
            Future<Object> second = pool.submit(approve);
            start.countDown();

            assertThat(List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)))
                .containsExactlyInAnyOrder(ActionStatus.SUCCEEDED, ErrorCode.CONNECTOR_ACTION_NOT_PENDING);
        } finally {
            pool.shutdownNow();
        }
        verify(connector, times(1)).execute(anyString(), anyString(), anyString(), anyString());
        assertThat(onlyAction().status()).isEqualTo(ActionStatus.SUCCEEDED);
    }


    @Test
    @DisplayName("다른 트랜잭션이 승인 줄을 잠근 동안 거절은 기다리고, 잠근 쪽이 커밋한 상태를 읽는다")
    void rowLockMakesSecondDecisionWaitForTheFirst() throws Exception {
        UUID actionId = ask(WRITE, ARGS).actionId();
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> holder = pool.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
                ConnectorAction row = actions.findByPublicIdForUpdate(actionId).orElseThrow();
                row.beginExecution(Instant.parse("2026-10-01T00:00:00Z"));
                actions.saveAndFlush(row);
                locked.countDown();
                await(release);
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            Future<Object> rejecting = pool.submit(() -> {
                try {
                    return service.reject(me, actionId).status();
                } catch (ApiException ex) {
                    return ex.code();
                }
            });

            assertThatThrownBy(() -> rejecting.get(700, TimeUnit.MILLISECONDS))
                .as("잠금이 풀리기 전에는 거절이 끝나지 않는다")
                .isInstanceOf(TimeoutException.class);
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);

            assertThat(rejecting.get(10, TimeUnit.SECONDS)).isEqualTo(ErrorCode.CONNECTOR_ACTION_NOT_PENDING);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
        assertThat(onlyAction().status()).isEqualTo(ActionStatus.EXECUTING);
    }


    @Test
    @DisplayName("실행 결과를 알 수 없으면 UNKNOWN 이고 다시 승인해도 실행하지 않는다")
    void unknownExecutionIsNotRetried() {
        UUID actionId = ask(WRITE, ARGS).actionId();
        when(connector.execute(anyString(), anyString(), anyString(), anyString()))
            .thenThrow(new ConnectorExecutionUnknown());

        ConnectorActionView approved = service.approve(me, actionId, null);

        assertThat(approved.status()).isEqualTo(ActionStatus.UNKNOWN);
        assertThat(approved.resultText()).isNull();
        assertCode(() -> service.approve(me, actionId, null), ErrorCode.CONNECTOR_ACTION_NOT_PENDING);
        verify(connector, times(1)).execute(anyString(), anyString(), anyString(), anyString());
        assertThat(onlyAction().status()).isEqualTo(ActionStatus.UNKNOWN);
    }


    @Test
    @DisplayName("결과를 모르는 실행이 선언한 오류 코드와 재시도 식별자를 주면 UNKNOWN 줄에 그것만 저장하고 다시 실행하지 않는다")
    void unknownExecutionKeepsDeclaredCodeAndRetryIdentifier() {
        catalogBecomes(declaringUnknown(DECLARING, UNKNOWN_CODE, "attemptId"));
        UUID actionId = ask(WRITE, ARGS).actionId();
        ConnectorUnknownDetail detail = new ConnectorUnknownDetail(UNKNOWN_CODE, "attemptId", ATTEMPT_ID);
        when(connector.execute(anyString(), anyString(), anyString(), anyString()))
            .thenThrow(new ConnectorExecutionUnknown(detail));

        ConnectorActionView approved = service.approve(me, actionId, null);

        assertThat(approved.status()).isEqualTo(ActionStatus.UNKNOWN);
        assertThat(ConnectorUnknownDetail.fromStored(approved.resultText())).contains(detail);
        assertThat(approved.errorCode()).isNull();
        assertCode(() -> service.approve(me, actionId, null), ErrorCode.CONNECTOR_ACTION_NOT_PENDING);
        verify(connector, times(1)).execute(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("재시도 식별자 없이 선언한 결과 불명 코드로 끝나면 UNKNOWN 에 코드만 남기고 실행 성공·실패 피드백을 남기지 않는다")
    void unknownExecutionWithoutRetryKeyLeavesNoOutcomeFeedback() {
        // 커리어 GitHub 프로필 게시처럼 글로 선언한 `outcome_unknown` 코드다. 카탈로그는 식별자 칸을 빈 글로 읽는다.
        catalogBecomes(declaringUnknown(DECLARING, UNKNOWN_CODE, ""));
        UUID actionId = ask(WRITE, ARGS).actionId();
        when(connector.execute(anyString(), anyString(), anyString(), anyString()))
            .thenThrow(new ConnectorExecutionUnknown(new ConnectorUnknownDetail(UNKNOWN_CODE, null, null)));

        ConnectorActionView approved = service.approve(me, actionId, null);

        assertThat(approved.status()).isEqualTo(ActionStatus.UNKNOWN);
        assertThat(approved.errorCode()).isNull();
        assertThat(ConnectorUnknownDetail.fromStored(approved.resultText()))
            .contains(new ConnectorUnknownDetail(UNKNOWN_CODE, null, null));
        assertThat(feedbackRows()).extracting(row -> row.toList().get(1)).containsExactly("SURFACED", "APPROVED");
        verify(connector, times(1)).execute(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("manifest 가 결과 불명으로 선언하지 않은 코드는 버리고, 선언과 다른 식별자 칸은 식별자만 버린다")
    void unknownDetailIsAdmittedOnlyAsDeclaredInManifest() {
        catalogBecomes(declaringUnknown(DECLARING, UNKNOWN_CODE, "attemptId"));
        when(connector.execute(anyString(), anyString(), anyString(), anyString()))
            .thenThrow(new ConnectorExecutionUnknown(new ConnectorUnknownDetail("OTHER_UNKNOWN", "attemptId", ATTEMPT_ID)))
            .thenThrow(new ConnectorExecutionUnknown(new ConnectorUnknownDetail(UNKNOWN_CODE, "requestId", ATTEMPT_ID)));

        ConnectorActionView undeclared = service.approve(me, ask(WRITE, ARGS).actionId(), null);
        ConnectorActionView otherKey = service.approve(me, ask(WRITE, "{\"text\":\"다른 글\"}").actionId(), null);

        assertThat(undeclared.status()).isEqualTo(ActionStatus.UNKNOWN);
        assertThat(undeclared.resultText()).isNull();
        assertThat(otherKey.status()).isEqualTo(ActionStatus.UNKNOWN);
        assertThat(ConnectorUnknownDetail.fromStored(otherKey.resultText()))
            .contains(new ConnectorUnknownDetail(UNKNOWN_CODE, null, null));
    }


    @Test
    @DisplayName("결과를 모르는 쓰기를 같은 재시도 식별자로 다시 부르면 허락이 없을 때도 상시 허락이 있을 때도 새 승인을 기다린다")
    void resendWithRetryIdentifierAlwaysWaitsForApproval() {
        catalogBecomes(declaringUnknown(DECLARING, UNKNOWN_CODE, "attemptId"));
        when(connector.execute(anyString(), anyString(), anyString(), anyString()))
            .thenThrow(new ConnectorExecutionUnknown(new ConnectorUnknownDetail(UNKNOWN_CODE, "attemptId", ATTEMPT_ID)));
        String resend = "{\"text\":\"안녕\",\"attemptId\":\"" + ATTEMPT_ID + "\"}";

        // 허락 없이 승인한 줄이 결과를 모른다. 다시 부르면 새 승인 줄이다.
        service.approve(me, ask(WRITE, ARGS).actionId(), null);
        ConnectorPolicyAnswer withoutGrant = ask(WRITE, resend);
        assertThat(withoutGrant.allowed()).isFalse();
        assertThat(withoutGrant.actionId()).isNotNull();

        // 상시 허락과 함께 승인한 줄이 결과를 모른다. 허락은 남지만 같은 식별자를 실은 호출에는 통하지 않는다.
        service.approve(me, withoutGrant.actionId(), GrantPeriod.HOUR);
        assertThat(service.grants(me)).extracting(ConnectorGrantView::toolName).containsExactly(WRITE);
        ConnectorPolicyAnswer withGrant = ask(WRITE, resend);
        assertThat(withGrant.allowed()).isFalse();
        assertThat(withGrant.actionId()).isNotNull();
        // 식별자를 싣지 않았거나 다른 식별자를 실은 호출에는 상시 허락이 그대로 통한다.
        assertThat(ask(WRITE, "{\"text\":\"다른 글\"}").allowed()).isTrue();
        assertThat(ask(WRITE, "{\"text\":\"안녕\",\"attemptId\":\"another-attempt\"}").allowed()).isTrue();
        verify(connector, times(2)).execute(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("결과를 모르는 줄을 확인하면 상태는 UNKNOWN 그대로 확인 시각만 남고, 다시 확인해도 처음 시각을 덮지 않는다")
    void acknowledgeKeepsUnknownAndFirstTime() {
        UUID actionId = ask(WRITE, ARGS).actionId();
        when(connector.execute(anyString(), anyString(), anyString(), anyString())).thenThrow(new ConnectorExecutionUnknown());
        service.approve(me, actionId, null);

        ConnectorActionView acknowledged = service.acknowledge(me, actionId);

        assertThat(acknowledged.status()).isEqualTo(ActionStatus.UNKNOWN);
        assertThat(acknowledged.acknowledgedAt()).isNotNull();
        assertThat(onlyAction().status()).isEqualTo(ActionStatus.UNKNOWN);
        assertThat(onlyAction().acknowledgedAt()).isEqualTo(acknowledged.acknowledgedAt());
        Instant first = Instant.parse("2026-11-30T00:00:00Z");
        jdbc.update("UPDATE connector_action SET acknowledged_at = ? WHERE id = ?", Timestamp.from(first), onlyAction().id());
        assertThat(service.acknowledge(me, actionId).acknowledgedAt()).isEqualTo(first);
        assertThat(service.listForConversation(me, CONVERSATION))
            .extracting(ConnectorActionView::acknowledgedAt)
            .containsExactly(first);
        verify(connector, times(1)).execute(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("대화의 승인 줄 목록은 확인하지 않은 결과를 모르는 줄을 끝난 줄 최근 20개 밖이어도 내고, 확인하면 20개 밖의 줄은 내지 않는다")
    void listKeepsUnacknowledgedUnknownBeyondRecent() {
        UUID unknown = ask(WRITE, ARGS).actionId();
        when(connector.execute(anyString(), anyString(), anyString(), anyString())).thenThrow(new ConnectorExecutionUnknown());
        service.approve(me, unknown, null);
        for (int index = 0; index < 20; index++) {
            service.reject(me, ask(WRITE, "{\"text\":\"뒤 요청 " + index + "\"}").actionId());
        }

        assertThat(service.listForConversation(me, CONVERSATION)).hasSize(21)
            .extracting(ConnectorActionView::actionId).contains(unknown);

        service.acknowledge(me, unknown);

        assertThat(service.listForConversation(me, CONVERSATION)).hasSize(20)
            .extracting(ConnectorActionView::actionId).doesNotContain(unknown);
    }


    @Test
    @DisplayName("남의 줄과 관리자, 없는 번호의 확인은 CONNECTOR_ACTION_NOT_FOUND 이고 UNKNOWN 이 아닌 줄의 확인은 CONNECTOR_ACTION_NOT_PENDING 이며 줄은 그대로다")
    void acknowledgeOnlyOwnUnknown() {
        UUID pending = ask(WRITE, ARGS).actionId();
        CurrentUser other = currentUser(users.save(AppUser.of("ack-other@example.com", "다른 사람", 1L, UserRole.MEMBER)));
        CurrentUser admin = currentUser(users.save(AppUser.of("ack-admin@example.com", "관리자", 1L, UserRole.ADMIN)));

        assertCode(() -> service.acknowledge(me, pending), ErrorCode.CONNECTOR_ACTION_NOT_PENDING);
        assertCode(() -> service.acknowledge(me, UUID.randomUUID()), ErrorCode.CONNECTOR_ACTION_NOT_FOUND);
        when(connector.execute(anyString(), anyString(), anyString(), anyString())).thenThrow(new ConnectorExecutionUnknown());
        service.approve(me, pending, null);
        assertCode(() -> service.acknowledge(other, pending), ErrorCode.CONNECTOR_ACTION_NOT_FOUND);
        assertCode(() -> service.acknowledge(admin, pending), ErrorCode.CONNECTOR_ACTION_NOT_FOUND);

        assertThat(onlyAction().status()).isEqualTo(ActionStatus.UNKNOWN);
        assertThat(onlyAction().acknowledgedAt()).isNull();
    }


    @Test
    @DisplayName("확인한 결과를 모르는 쓰기도 같은 재시도 식별자로 다시 부르면 상시 허락이 있어도 새 승인을 기다린다")
    void acknowledgedUnknownStillGuardsResend() {
        catalogBecomes(declaringUnknown(DECLARING, UNKNOWN_CODE, "attemptId"));
        when(connector.execute(anyString(), anyString(), anyString(), anyString()))
            .thenThrow(new ConnectorExecutionUnknown(new ConnectorUnknownDetail(UNKNOWN_CODE, "attemptId", ATTEMPT_ID)));
        UUID actionId = ask(WRITE, ARGS).actionId();
        service.approve(me, actionId, GrantPeriod.HOUR);

        service.acknowledge(me, actionId);

        ConnectorPolicyAnswer resend = ask(WRITE, "{\"text\":\"안녕\",\"attemptId\":\"" + ATTEMPT_ID + "\"}");
        assertThat(resend.allowed()).isFalse();
        assertThat(resend.actionId()).isNotNull();
        verify(connector, times(1)).execute(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("실행 호출이 다른 예외로 끝나도 UNKNOWN 이고 예외를 밖으로 내지 않는다")
    void unexpectedExecutionFailureIsRecordedAsUnknown() {
        UUID actionId = ask(WRITE, ARGS).actionId();
        when(connector.execute(anyString(), anyString(), anyString(), anyString()))
            .thenThrow(new IllegalStateException("remote detail"));

        assertThat(service.approve(me, actionId, null).status()).isEqualTo(ActionStatus.UNKNOWN);
    }


    @Test
    @DisplayName("실행이 실패 결과로 돌아오면 FAILED 와 공통 어휘의 errorCode 를 남긴다")
    void failedExecutionRecordsErrorCode() {
        UUID actionId = ask(WRITE, ARGS).actionId();
        when(connector.execute(anyString(), anyString(), anyString(), anyString()))
            .thenReturn(CallResult.failure(ConnectorCallError.FORBIDDEN));

        ConnectorActionView approved = service.approve(me, actionId, null);

        assertThat(approved.status()).isEqualTo(ActionStatus.FAILED);
        assertThat(approved.errorCode()).isEqualTo("forbidden");
        assertThat(onlyAction().errorCode()).isEqualTo("forbidden");
    }


    @Test
    @DisplayName("실패 결과에 커넥터가 선언한 오류 계약이 있으면 kind 를 붙인 JSON 으로 결과 글에 남긴다")
    void failedExecutionStoresDeclaredErrorDetail() {
        UUID actionId = ask(WRITE, ARGS).actionId();
        when(connector.execute(anyString(), anyString(), anyString(), anyString()))
            .thenReturn(CallResult.failure(
                ConnectorCallError.INVALID_INPUT,
                new ConnectorErrorDetail(
                    "GMAIL_TARGET_COUNT_CHANGED", Map.of("actual_count", 17L), ConnectorRecovery.RECHECK)));

        service.approve(me, actionId, null);

        assertThat(onlyAction().errorCode()).isEqualTo("invalid_input");
        assertThat(JSON.readTree(onlyAction().resultText()))
            .isEqualTo(JSON.readTree("{\"kind\":\"connector_error\",\"code\":\"GMAIL_TARGET_COUNT_CHANGED\","
                + "\"details\":{\"actual_count\":17},\"recovery\":\"recheck\"}"));
    }


    @Test
    @DisplayName("결과 글이 위임 답의 상한보다 길면 상한까지만 남긴다")
    void resultLongerThanOutputLimitIsClipped() {
        UUID actionId = ask(WRITE, ARGS).actionId();
        int max = delegation.outputMaxChars();
        when(connector.execute(anyString(), anyString(), anyString(), anyString()))
            .thenReturn(CallResult.success(JSON.readTree("{\"text\":\"" + "a".repeat(max) + "\"}")));

        service.approve(me, actionId, null);

        assertThat(onlyAction().resultText()).hasSize(max);
    }


    @Test
    @DisplayName("거절하면 REJECTED 이고 실행하지 않으며 그 뒤 승인은 CONNECTOR_ACTION_NOT_PENDING 이다")
    void rejectionDoesNotExecute() {
        UUID actionId = ask(WRITE, ARGS).actionId();
        recorder.clear();

        ConnectorActionView rejected = service.reject(me, actionId);

        assertThat(rejected.status()).isEqualTo(ActionStatus.REJECTED);
        assertThat(onlyAction().decidedAt()).isNotNull();
        assertCode(() -> service.approve(me, actionId, null), ErrorCode.CONNECTOR_ACTION_NOT_PENDING);
        assertCode(() -> service.reject(me, actionId), ErrorCode.CONNECTOR_ACTION_NOT_PENDING);
        verify(connector, never()).execute(anyString(), anyString(), anyString(), anyString());
        assertThat(recorder.seen())
            .containsExactly(new Seen(new ConnectorActionChanged(CONVERSATION, actionId), false));
    }


    @Test
    @DisplayName("다른 사용자와 관리자의 승인과 거절, 없는 번호는 CONNECTOR_ACTION_NOT_FOUND 이고 줄은 PENDING 그대로다")
    void othersAndAdminsCannotDecide() {
        UUID actionId = ask(WRITE, ARGS).actionId();
        CurrentUser other = currentUser(
            users.save(AppUser.of("action-other@example.com", "다른 사람", 1L, UserRole.MEMBER)));
        CurrentUser admin = currentUser(
            users.save(AppUser.of("action-admin@example.com", "관리자", 1L, UserRole.ADMIN)));

        assertCode(() -> service.approve(other, actionId, null), ErrorCode.CONNECTOR_ACTION_NOT_FOUND);
        assertCode(() -> service.approve(admin, actionId, null), ErrorCode.CONNECTOR_ACTION_NOT_FOUND);
        assertCode(() -> service.reject(admin, actionId), ErrorCode.CONNECTOR_ACTION_NOT_FOUND);
        assertCode(() -> service.approve(me, UUID.randomUUID(), null), ErrorCode.CONNECTOR_ACTION_NOT_FOUND);

        assertThat(onlyAction().status()).isEqualTo(ActionStatus.PENDING);
        assertThat(service.listForConversation(admin, CONVERSATION)).isEmpty();
        verify(connector, never()).execute(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("만료 시각이 지난 줄만 EXPIRED 가 되고 그 뒤 승인은 CONNECTOR_ACTION_NOT_PENDING 이다")
    void expireMarksOnlyActionsPastTheirExpiry() {
        UUID actionId = ask(WRITE, ARGS).actionId();
        Instant expiresAt = onlyAction().expiresAt();
        recorder.clear();

        // 만료 시각과 같은 순간은 아직 지난 것이 아니다.
        assertThat(service.expire(expiresAt)).isZero();
        assertThat(onlyAction().status()).isEqualTo(ActionStatus.PENDING);
        assertThat(service.expire(expiresAt.plusMillis(1))).isEqualTo(1);

        assertThat(onlyAction().status()).isEqualTo(ActionStatus.EXPIRED);
        assertThat(service.expire(expiresAt.plusMillis(2))).isZero();
        assertCode(() -> service.approve(me, actionId, null), ErrorCode.CONNECTOR_ACTION_NOT_PENDING);
        verify(connector, never()).execute(anyString(), anyString(), anyString(), anyString());
        assertThat(recorder.seen())
            .containsExactly(new Seen(new ConnectorActionChanged(CONVERSATION, actionId), false));
    }


    @Test
    @DisplayName("만료 정리가 돌기 전이라도 만료 시각이 지난 줄을 승인하면 실행하지 않고 EXPIRED 줄을 오류 없이 돌려준다")
    void approvingAnActionPastItsExpiryExpiresIt() {
        UUID actionId = ask(WRITE, ARGS).actionId();
        jdbc.update("UPDATE connector_action SET expires_at = ?", Instant.parse("2020-01-01T00:00:00Z"));

        ConnectorActionView closed = service.approve(me, actionId, null);

        assertThat(closed.status()).isEqualTo(ActionStatus.EXPIRED);
        assertThat(onlyAction().status()).isEqualTo(ActionStatus.EXPIRED);
        // 이미 끝난 줄을 다시 승인하면 그때는 오류다.
        assertCode(() -> service.approve(me, actionId, null), ErrorCode.CONNECTOR_ACTION_NOT_PENDING);
        verify(connector, never()).execute(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("EXECUTING 으로 남은 줄은 기동 정리가 UNKNOWN 으로 바꾸고 PENDING 은 건드리지 않는다")
    void interruptedExecutionsBecomeUnknown() {
        UUID executing = ask(WRITE, ARGS).actionId();
        UUID pending = ask(WRITE, "{\"text\":\"다른 글\"}").actionId();
        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            ConnectorAction row = actions.findByPublicIdForUpdate(executing).orElseThrow();
            row.beginExecution(Instant.parse("2026-10-01T00:00:00Z"));
            actions.save(row);
        });

        int changed = service.markInterrupted(Instant.parse("2026-10-01T01:00:00Z"));

        assertThat(changed).isEqualTo(1);
        assertThat(actions.findAll())
            .extracting(ConnectorAction::publicId, ConnectorAction::status)
            .containsExactlyInAnyOrder(
                tuple(executing, ActionStatus.UNKNOWN), tuple(pending, ActionStatus.PENDING));
        verify(connector, never()).execute(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("HOUR 허락과 함께 승인하면 같은 도구의 새 호출은 승인 없이 통과하고 ALLOWED 줄을 남긴다")
    void grantLetsLaterCallsOfTheSameToolPass() {
        UUID actionId = ask(WRITE, ARGS).actionId();

        service.approve(me, actionId, GrantPeriod.HOUR);
        ConnectorPolicyAnswer next = ask(WRITE, "{\"text\":\"다음 글\"}");

        assertThat(next.allowed()).isTrue();
        assertThat(next.actionId()).isNull();
        ConnectorAction allowed = actions.findAll().stream()
            .filter(action -> action.status() == null)
            .findFirst()
            .orElseThrow();
        assertThat(allowed.decision()).isEqualTo(ActionDecision.ALLOWED);
        assertThat(allowed.passed()).isTrue();
        assertThat(allowed.argsJson()).isNull();
        List<ConnectorGrantView> mine = service.grants(me);
        assertThat(mine)
            .extracting(ConnectorGrantView::connectorId, ConnectorGrantView::toolName)
            .containsExactly(tuple(DEMO, WRITE));
        GrantRows.Row stored = grants().tools().get(0);
        Instant decidedAt = actions.findByPublicId(actionId).orElseThrow().decidedAt();
        assertThat(stored.expiresAt()).isEqualTo(decidedAt.plus(Duration.ofHours(1)));
    }


    @Test
    @DisplayName("허락의 기간이 지나면 같은 도구의 호출이 다시 PENDING 이 되고 허락 목록에서 빠진다")
    void expiredGrantNoLongerPasses() {
        service.approve(me, ask(WRITE, ARGS).actionId(), GrantPeriod.HOUR);
        jdbc.update("UPDATE connector_action SET grant_expires_at = ? WHERE grant_scope = 'TOOL'",
            Instant.parse("2020-01-01T00:00:00Z"));

        ConnectorPolicyAnswer next = ask(WRITE, "{\"text\":\"다음 글\"}");

        assertThat(next.allowed()).isFalse();
        assertThat(next.actionId()).isNotNull();
        assertThat(service.grants(me)).isEmpty();
    }


    @Test
    @DisplayName("허락을 거두면 같은 도구의 호출이 다시 PENDING 이 되고, 남의 허락을 거두려 하면 CONNECTOR_ACTION_NOT_FOUND 다")
    void revokedGrantNoLongerPasses() {
        service.approve(me, ask(WRITE, ARGS).actionId(), GrantPeriod.DAYS_30);
        Long grantId = service.grants(me).get(0).grantId();
        CurrentUser other = currentUser(
            users.save(AppUser.of("action-other@example.com", "다른 사람", 1L, UserRole.ADMIN)));

        assertCode(() -> service.revokeGrant(other, grantId), ErrorCode.CONNECTOR_ACTION_NOT_FOUND);
        assertCode(() -> service.revokeGrant(me, grantId + 1000), ErrorCode.CONNECTOR_ACTION_NOT_FOUND);
        assertThat(ask(WRITE, "{\"text\":\"거두기 전\"}").allowed()).isTrue();
        service.revokeGrant(me, grantId);

        ConnectorPolicyAnswer next = ask(WRITE, "{\"text\":\"거둔 뒤\"}");
        assertThat(next.allowed()).isFalse();
        assertThat(next.actionId()).isNotNull();
        assertThat(service.grants(me)).isEmpty();
    }


    @Test
    @DisplayName("늘 승인을 받는 도구에 허락을 주려 하면 VALIDATION_FAILED 이고 줄은 PENDING 그대로이며 실행하지 않는다")
    void grantOnAlwaysToolIsRejectedAndActionStaysPending() {
        UUID actionId = ask("send_note", ARGS).actionId();

        assertCode(() -> service.approve(me, actionId, GrantPeriod.HOUR), ErrorCode.VALIDATION_FAILED);

        assertThat(onlyAction().status()).isEqualTo(ActionStatus.PENDING);
        assertThat(grants().tools()).isEmpty();
        verify(connector, never()).execute(anyString(), anyString(), anyString(), anyString());
        // 허락 없이는 승인할 수 있고, 허락이 없으므로 다음 호출은 다시 승인을 기다린다.
        assertThat(service.approve(me, actionId, null).grantAllowed()).isFalse();
        assertThat(ask("send_note", "{\"text\":\"다음 글\"}").allowed()).isFalse();
    }


    @Test
    @DisplayName("네이버 글 불러오기는 READ 전용 실행에서 막히고 정확한 인자로 매번 승인받으며 상시 허락을 줄 수 없다")
    void naverReadDraftRequiresApprovalBeforeExecutingStoredArguments() throws Exception {
        // 실제 manifest 를 읽어 분류가 되돌아가면 승인 경계 검사도 함께 실패하게 한다.
        var spec = JSON.readTree(Files.readString(Path.of("../hermes/connectors/naver-blog/assistant.json")))
            .path("tools")
            .path("read_draft");
        String risk = spec.path("risk").asText();
        ConnectorTool tool = new ConnectorTool(
            "read_draft",
            risk,
            spec.path("approval").asText("READ".equals(risk) ? "none" : "required"),
            spec.path("title").asText(null),
            spec.has("grant") ? spec.path("grant").asBoolean() : null);
        ConnectorManifest declaring = manifest(List.of(new ConnectorTool("list_scopes", "READ", "none", null, null), tool));
        var policy = ConnectorToolPolicies.find(declaring, tool.name());
        for (boolean granted : new boolean[] {false, true}) {
            assertThat(ToolPolicyDecision.decide(
                ConnectionStatus.READY,
                true,
                2,
                policy,
                granted,
                2,
                ToolPolicyDecision.CheckBoundary.READ_ONLY)
                .denyReason())
                    .isEqualTo(ActionDenyReason.READ_ONLY_RUN);
            assertThat(ToolPolicyDecision.decide(
                ConnectionStatus.READY,
                true,
                2,
                policy,
                granted,
                2,
                ToolPolicyDecision.CheckBoundary.NOT_CHECK)
                .decision())
                    .isEqualTo(ActionDecision.NEEDS_APPROVAL);
        }
        assertThat(policy.orElseThrow().risk()).isEqualTo(ToolRisk.WRITE);
        catalogBecomes(declaring);
        String args = "{\"draft_id\":\"123456789\"  }";
        assertThat(askInCheck(tool.name(), args, false).allowed()).isFalse();
        assertThat(onlyAction().decision()).isEqualTo(ActionDecision.DENIED);
        assertThat(onlyAction().denyReason()).isEqualTo(ActionDenyReason.READ_ONLY_RUN);
        verify(connector, never()).execute(anyString(), anyString(), anyString(), anyString());
        ConnectorPolicyAnswer answer = ask(tool.name(), args);
        assertThat(answer.allowed()).isFalse();
        assertThat(actions.findAll().stream()
            .filter(action -> action.publicId().equals(answer.actionId()))
            .findFirst()
            .orElseThrow()
            .argsJson())
                .isEqualTo(args);
        assertThat(service.listForConversation(me, CONVERSATION).getFirst().grantAllowed())
            .isFalse();
        assertCode(() -> service.approve(me, answer.actionId(), GrantPeriod.HOUR), ErrorCode.VALIDATION_FAILED);
        verify(connector, never()).execute(anyString(), anyString(), anyString(), anyString());

        ConnectorActionView approved = service.approve(me, answer.actionId(), null);
        assertThat(approved.status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(approved.title()).isEqualTo("임시저장 글 불러오기");
        verify(connector, times(1)).execute(PROFILE, DEMO, "mcp__demo__read_draft", args);
        assertThat(grants().tools()).isEmpty();
        assertThat(ask(tool.name(), "{\"draft_id\":\"987654321\"}").allowed()).isFalse();
    }


    @Test
    @DisplayName("선언이 상시 허락을 닫은 도구의 승인 줄은 grantAllowed 가 거짓이고 기간을 실은 승인은 VALIDATION_FAILED 이며 줄은 PENDING 그대로다")
    void grantOnToolWithClosedGrantIsRejectedAndActionStaysPending() {
        UUID actionId = ask(MAIL, ARGS).actionId();

        assertThat(service.listForConversation(me, CONVERSATION))
            .extracting(ConnectorActionView::actionId, ConnectorActionView::grantAllowed)
            .containsExactly(tuple(actionId, false));
        assertCode(() -> service.approve(me, actionId, GrantPeriod.HOUR), ErrorCode.VALIDATION_FAILED);

        assertThat(onlyAction().status()).isEqualTo(ActionStatus.PENDING);
        assertThat(grants().tools()).isEmpty();
        verify(connector, never()).execute(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("선언이 상시 허락을 닫은 도구도 기간 없이 승인하면 한 번 실행하고 다음 호출은 다시 승인을 기다린다")
    void toolWithClosedGrantIsApprovedEachTime() {
        UUID actionId = ask(MAIL, ARGS).actionId();

        ConnectorActionView approved = service.approve(me, actionId, null);

        verify(connector, times(1)).execute(PROFILE, DEMO, "mcp__demo__mail_note", ARGS);
        assertThat(approved.status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(approved.title()).isEqualTo("메모 보내기");
        assertThat(approved.grantAllowed()).isFalse();
        assertThat(grants().tools()).isEmpty();
        assertThat(ask(MAIL, "{\"text\":\"다음 글\"}").allowed()).isFalse();
    }


    @ParameterizedTest(name = "{0}")
    @MethodSource("argumentsWithHiddenText")
    @DisplayName("상시 허락을 닫은 도구의 인자에 가려지는 글이 있으면 hiddenArgs 가 참이고 승인해도 실행하지 않고 REJECTED 와 hidden_args 로 끝낸다")
    void closedGrantToolWithHiddenArgumentsIsNotExecuted(String name, String args, GrantPeriod grant) {
        UUID actionId = ask(MAIL, args).actionId();
        recorder.clear();

        assertThat(service.listForConversation(me, CONVERSATION))
            .extracting(ConnectorActionView::actionId, ConnectorActionView::hiddenArgs)
            .containsExactly(tuple(actionId, true));
        ConnectorActionView closed = service.approve(me, actionId, grant);

        assertThat(closed.status()).isEqualTo(ActionStatus.REJECTED);
        assertThat(closed.errorCode()).isEqualTo(ConnectorAction.HIDDEN_ARGS);
        assertThat(closed.hiddenArgs()).as("끝난 줄").isFalse();
        ConnectorAction row = onlyAction();
        assertThat(row.status()).isEqualTo(ActionStatus.REJECTED);
        assertThat(row.errorCode()).isEqualTo("hidden_args");
        assertThat(grants().tools()).isEmpty();
        verify(connector, never()).execute(anyString(), anyString(), anyString(), anyString());
        assertThat(recorder.seen())
            .containsExactly(new Seen(new ConnectorActionChanged(CONVERSATION, actionId), false));
    }


    static Stream<Arguments> argumentsWithHiddenText() {
        return Stream.of(
            Arguments.of(
                "본문 끝의 base64 모양 글",
                "{\"body\":\"회의록입니다\\n" + HIDDEN_TOKEN + "\",\"to\":\"friend@example.com\"}",
                null),
            Arguments.of(
                "기간을 실은 승인",
                "{\"body\":\"회의록입니다\\n" + HIDDEN_TOKEN + "\",\"to\":\"friend@example.com\"}",
                GrantPeriod.HOUR),
            Arguments.of(
                "local part 가 긴 주소", "{\"body\":\"안녕하세요\",\"to\":\"" + HIDDEN_TOKEN + "@example.com\"}", null),
            Arguments.of(
                "password= 모양",
                "{\"body\":\"접속할 때 password=hunter2 를 쓰세요\",\"to\":\"friend@example.com\"}",
                null));
    }


    @Test
    @DisplayName("상시 허락을 닫은 도구라도 가려지는 글이 없는 한글 본문은 hiddenArgs 가 거짓이고 승인하면 저장한 인자로 실행한다")
    void closedGrantToolWithoutHiddenArgumentsIsExecuted() {
        String args = "{\"body\":\"안녕하세요.\\n\\\"내일\\\" 7시에 봬요 😀\\t끝\",  \"subject\":\"저녁 약속 🍜\","
            + "\"to\":\"friend@example.com\"}";
        UUID actionId = ask(MAIL, args).actionId();

        assertThat(service.listForConversation(me, CONVERSATION))
            .extracting(ConnectorActionView::actionId, ConnectorActionView::hiddenArgs)
            .containsExactly(tuple(actionId, false));
        ConnectorActionView approved = service.approve(me, actionId, null);

        assertThat(approved.status()).isEqualTo(ActionStatus.SUCCEEDED);
        verify(connector, times(1)).execute(PROFILE, DEMO, "mcp__demo__mail_note", args);
    }


    @Test
    @DisplayName("현재 도구의 표시 이름만 조회와 승인 및 거절에 전달하며 저장 원문과 해시는 유지한다")
    void displaysCurrentToolLabelsWithoutChangingExecution() {
        UUID approvedId = ask(WRITE, ARGS).actionId();
        UUID rejectedId = ask(MAIL, ARGS).actionId();
        ConnectorAction row = actions.findAll().stream().filter(found -> found.publicId().equals(approvedId))
            .findFirst().orElseThrow();
        String hash = row.argsSha256();
        catalogBecomes(manifest(List.of(
            new ConnectorTool("list_scopes", "READ", "none", null, null),
            new ConnectorTool(WRITE, "WRITE", "required", "메모 쓰기", null, List.of(), null,
                Map.of("text", "메모 내용")),
            new ConnectorTool(MAIL, "WRITE", "required", "메모 보내기", false, List.of(), null,
                Map.of("text", "보낼 내용")))));
        List<ConnectorActionView> listed = service.listForConversation(me, CONVERSATION);
        assertThat(listed).extracting(ConnectorActionView::argLabels)
            .containsExactly(Map.of("text", "메모 내용"), Map.of("text", "보낼 내용"));
        assertThat(service.approve(me, approvedId, null).argLabels()).containsEntry("text", "메모 내용");
        assertThat(service.reject(me, rejectedId).argLabels()).containsEntry("text", "보낼 내용");
        ConnectorAction saved = actions.findAll().stream().filter(found -> found.publicId().equals(approvedId))
            .findFirst().orElseThrow();
        assertThat(saved.argsJson()).isEqualTo(ARGS);
        assertThat(saved.argsSha256()).isEqualTo(hash);
        verify(connector).execute(PROFILE, DEMO, "mcp__demo__write_note", ARGS);
    }


    @Test
    @DisplayName("표시 이름이 있어도 가려진 인자의 승인 금지는 유지한다")
    void keepsHiddenArgumentsBlockedWithLabels() {
        catalogBecomes(manifest(List.of(new ConnectorTool("list_scopes", "READ", "none", null, null),
            new ConnectorTool(MAIL, "WRITE", "required", "메모 보내기", false,
                List.of(), null, Map.of("body", "본문", "token", "접근 키")))));
        UUID actionId = ask(MAIL, "{\"body\":\"" + HIDDEN_TOKEN + "\",\"token\":\"비밀\"}").actionId();
        ConnectorActionView listed = service.listForConversation(me, CONVERSATION).getFirst();
        assertThat(listed.hiddenArgs()).isTrue();
        assertThat(listed.argsJson()).doesNotContain(HIDDEN_TOKEN).contains("[가림]");
        assertThat(listed.grantAllowed()).isFalse();
        assertThat(service.approve(me, actionId, null).errorCode()).isEqualTo(ConnectorAction.HIDDEN_ARGS);
        verify(connector, never()).execute(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("상시 허락을 닫은 도구가 식별자로 선언한 칸의 긴 id 는 가리지 않고 hiddenArgs 가 거짓이며 승인하면 실행한다")
    void declaredIdentifierIsShownAndApproved() {
        catalogBecomes(withMailIdentifiers(List.of("note_id")));
        String args = "{\"note_id\":\"" + LONG_ID + "\",\"text\":\"지울 메모\"}";
        UUID actionId = ask(MAIL, args).actionId();

        ConnectorActionView listed = service.listForConversation(me, CONVERSATION).getFirst();
        assertThat(listed.hiddenArgs()).isFalse();
        assertThat(listed.argsJson()).contains(LONG_ID).doesNotContain("[가림]");
        ConnectorActionView approved = service.approve(me, actionId, null);

        assertThat(approved.status()).isEqualTo(ActionStatus.SUCCEEDED);
        verify(connector, times(1)).execute(PROFILE, DEMO, "mcp__demo__mail_note", args);
    }


    @ParameterizedTest(name = "{0}")
    @MethodSource("argumentsHiddenDespiteIdentifiers")
    @DisplayName("식별자로 선언하지 않은 칸이나 식별자 모양이 아닌 값은 계속 가려 hiddenArgs 가 참이고 승인해도 실행하지 않는다")
    void undeclaredOrMalformedIdentifierStaysHidden(String name, String args) {
        catalogBecomes(withMailIdentifiers(List.of("note_id")));
        UUID actionId = ask(MAIL, args).actionId();

        assertThat(service.listForConversation(me, CONVERSATION))
            .extracting(ConnectorActionView::actionId, ConnectorActionView::hiddenArgs)
            .containsExactly(tuple(actionId, true));
        ConnectorActionView closed = service.approve(me, actionId, null);

        assertThat(closed.status()).isEqualTo(ActionStatus.REJECTED);
        assertThat(closed.errorCode()).isEqualTo(ConnectorAction.HIDDEN_ARGS);
        verify(connector, never()).execute(anyString(), anyString(), anyString(), anyString());
    }


    static Stream<Arguments> argumentsHiddenDespiteIdentifiers() {
        return Stream.of(
            Arguments.of("선언하지 않은 칸의 긴 id", "{\"other_id\":\"" + LONG_ID + "\"}"),
            Arguments.of("식별자 칸 안의 공백 섞인 글", "{\"note_id\":\"본문 " + HIDDEN_TOKEN + "\"}"),
            Arguments.of("식별자 칸의 base64 + 와 / 글", "{\"note_id\":\"" + HIDDEN_TOKEN + "+/==\"}"),
            Arguments.of("식별자 칸의 알려진 접두사 key", "{\"note_id\":\"ghp_" + LONG_ID + "\"}"),
            Arguments.of(
                "식별자 칸 밖 본문의 긴 덩어리", "{\"note_id\":\"" + LONG_ID + "\",\"text\":\"" + HIDDEN_TOKEN + "\"}"));
    }


    @Test
    @DisplayName("상시 허락을 줄 수 있는 도구는 인자에 가려지는 글이 있어도 hiddenArgs 가 거짓이고 승인하면 실행한다")
    void grantableToolWithHiddenArgumentsIsStillApproved() {
        String args = "{\"text\":\"회의록입니다\\n" + HIDDEN_TOKEN + "\"}";
        UUID actionId = ask(WRITE, args).actionId();

        ConnectorActionView listed = service.listForConversation(me, CONVERSATION).getFirst();
        assertThat(listed.hiddenArgs()).isFalse();
        assertThat(listed.argsJson()).as("화면에 내는 글은 그대로 가린다").doesNotContain(HIDDEN_TOKEN);
        ConnectorActionView approved = service.approve(me, actionId, null);

        assertThat(approved.status()).isEqualTo(ActionStatus.SUCCEEDED);
        verify(connector, times(1)).execute(PROFILE, DEMO, "mcp__demo__write_note", args);
    }


    @Test
    @DisplayName("도구를 선언하지 않는 판의 선언 없는 도구는 인자에 가려지는 글이 있어도 hiddenArgs 가 거짓이다")
    void undeclaredToolOfLegacySchemaHasNoHiddenArgs() {
        catalogBecomes(legacyManifest());
        ask(WRITE, "{\"text\":\"" + HIDDEN_TOKEN + "\"}");

        assertThat(service.listForConversation(me, CONVERSATION))
            .extracting(ConnectorActionView::hiddenArgs)
            .containsExactly(false);
    }


    @Test
    @DisplayName("카탈로그를 읽지 못하면 가려지는 글이 있는 줄도 hiddenArgs 가 거짓이고 승인하면 판정하지 못한 줄로 NOT_EXECUTABLE 로 끝난다")
    void unreadableCatalogDoesNotWarnAboutHiddenArguments() {
        UUID hidden = ask(WRITE, "{\"text\":\"" + HIDDEN_TOKEN + "\"}").actionId();
        UUID plain = ask(WRITE, ARGS).actionId();
        ConnectorCatalogTimes.expire();
        when(connector.readCatalog()).thenThrow(new IllegalStateException());

        assertThat(service.listForConversation(me, CONVERSATION))
            .extracting(ConnectorActionView::actionId, ConnectorActionView::hiddenArgs)
            .containsExactly(tuple(hidden, false), tuple(plain, false));
        ConnectorActionView refused = service.approve(me, hidden, null);

        assertThat(refused.status()).isEqualTo(ActionStatus.REJECTED);
        assertThat(refused.errorCode()).isEqualTo(ConnectorAction.NOT_EXECUTABLE);
        verify(connector, never()).execute(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("상시 허락 목록은 지금 선언이 상시 허락을 닫은 도구의 옛 허락 줄을 빼고, 카탈로그를 읽지 못하면 낸다")
    void grantsOmitToolsWhoseDeclarationClosedTheGrant() {
        service.approve(me, ask(WRITE, ARGS).actionId(), GrantPeriod.DAYS_30);
        assertThat(service.grants(me)).extracting(ConnectorGrantView::toolName).containsExactly(WRITE);

        catalogBecomes(manifest(List.of(
            new ConnectorTool("list_scopes", "READ", "none", null, null),
            new ConnectorTool(WRITE, "WRITE", "required", "메모 쓰기", Boolean.FALSE))));
        assertThat(service.grants(me)).as("선언이 상시 허락을 닫았다").isEmpty();
        assertThat(grants().tools()).as("줄은 지우지 않는다").hasSize(1);

        ConnectorCatalogTimes.expire();
        when(connector.readCatalog()).thenThrow(new IllegalStateException());
        assertThat(service.grants(me))
            .as("카탈로그를 읽지 못했다")
            .extracting(ConnectorGrantView::toolName)
            .containsExactly(WRITE);
    }


    @Test
    @DisplayName("선언이 상시 허락을 닫으면 그 도구의 허락 줄을 거두고, 선언이 다시 열려도 되살아나지 않으며 다른 도구의 줄은 그대로다")
    void closedGrantIsRevokedAndStaysRevokedWhenDeclarationReopens() {
        service.approve(me, ask(WRITE, ARGS).actionId(), GrantPeriod.DAYS_30);
        Instant now = Instant.now();
        grants().tool(owner.id(), DEMO, "other_note", now.plus(Duration.ofDays(1)));
        catalogBecomes(manifest(List.of(
            new ConnectorTool("list_scopes", "READ", "none", null, null),
            new ConnectorTool(WRITE, "WRITE", "required", "메모 쓰기", Boolean.FALSE),
            new ConnectorTool("other_note", "WRITE", "required", null, null))));

        assertThat(service.revokeClosedGrants(now)).isEqualTo(1);

        assertThat(grants().tools())
            .extracting(GrantRows.Row::toolName, grant -> grant.revokedAt() != null)
            .containsExactlyInAnyOrder(tuple(WRITE, true), tuple("other_note", false));
        assertThat(service.revokeClosedGrants(now)).as("거둔 줄은 다시 세지 않는다").isZero();

        catalogBecomes(manifest(List.of(
            new ConnectorTool("list_scopes", "READ", "none", null, null),
            new ConnectorTool(WRITE, "WRITE", "required", "메모 쓰기", null),
            new ConnectorTool("other_note", "WRITE", "required", null, null))));
        ConnectorPolicyAnswer reopened = ask(WRITE, "{\"text\":\"다시 열린 뒤\"}");

        assertThat(reopened.allowed()).as("다시 열려도 옛 허락은 되살아나지 않는다").isFalse();
        assertThat(reopened.actionId()).isNotNull();
        assertThat(service.grants(me)).extracting(ConnectorGrantView::toolName).containsExactly("other_note");
    }


    @Test
    @DisplayName("도구가 승인을 늘 받는 것으로 바뀌어 허락을 줄 수 없게 되어도 그 도구의 허락 줄을 거둔다")
    void grantIsRevokedWhenToolBecameAlwaysApproved() {
        service.approve(me, ask(WRITE, ARGS).actionId(), GrantPeriod.DAYS_30);
        catalogBecomes(manifest(List.of(
            new ConnectorTool("list_scopes", "READ", "none", null, null),
            new ConnectorTool(WRITE, "WRITE", "always", null, null))));

        assertThat(service.revokeClosedGrants(Instant.now())).isEqualTo(1);

        assertThat(grants().tools())
            .extracting(grant -> grant.revokedAt() != null)
            .containsExactly(true);
    }


    @Test
    @DisplayName("이미 거두었거나 기간이 지난 줄은 건드리지 않고, 카탈로그를 읽지 못하거나 선언에 없는 도구의 줄은 거두지 않는다")
    void closedGrantSweepLeavesUnknownAndFinishedLinesAlone() {
        // DB 칸이 마이크로초까지라 나노초가 남은 시각은 저장한 뒤 읽으면 달라진다.
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        long revoked = grants().tool(owner.id(), DEMO, MAIL, now.plus(Duration.ofDays(1)));
        Instant earlier = now.minus(Duration.ofHours(1));
        grants().revoke(revoked, earlier);
        grants().tool(owner.id(), DEMO, MAIL, now.minusSeconds(1));
        grants().tool(owner.id(), DEMO, "removed_note", now.plus(Duration.ofDays(1)));
        grants().tool(owner.id(), "other-connector", MAIL, now.plus(Duration.ofDays(1)));

        assertThat(service.revokeClosedGrants(now)).isZero();

        assertThat(grants().tools())
            .filteredOn(grant -> grant.revokedAt() != null)
            .singleElement()
            .extracting(GrantRows.Row::revokedAt)
            .as("처음 거둔 시각을 그대로 둔다")
            .isEqualTo(earlier);

        grants().tool(owner.id(), DEMO, MAIL, now.plus(Duration.ofDays(1)));
        ConnectorCatalogTimes.expire();
        when(connector.readCatalog()).thenThrow(new IllegalStateException());
        assertThat(service.revokeClosedGrants(now)).as("카탈로그를 읽지 못했다").isZero();

        doReturn(List.of(DECLARING)).when(connector).readCatalog();
        ConnectorCatalogTimes.expire();
        assertThat(service.revokeClosedGrants(now)).as("닫은 도구의 유효한 줄 하나").isEqualTo(1);
    }


    @Test
    @DisplayName("승인할 때 그 도구의 선언이 상시 허락을 닫는 것으로 바뀌었으면 허락을 주지 않고 줄은 PENDING 그대로다")
    void grantIsRefusedWhenDeclarationClosedTheGrant() {
        UUID actionId = ask(WRITE, ARGS).actionId();
        catalogBecomes(manifest(List.of(
            new ConnectorTool("list_scopes", "READ", "none", null, null),
            new ConnectorTool(WRITE, "WRITE", "required", null, Boolean.FALSE))));

        assertCode(() -> service.approve(me, actionId, GrantPeriod.TODAY), ErrorCode.VALIDATION_FAILED);

        assertThat(onlyAction().status()).isEqualTo(ActionStatus.PENDING);
        assertThat(grants().tools()).isEmpty();
        verify(connector, never()).execute(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("도구를 선언하지 않는 판의 선언 없는 도구는 승인 줄의 grantAllowed 가 참이고 기간을 실어 승인하면 허락이 생긴다")
    void undeclaredToolOfLegacySchemaCanStillBeGranted() {
        catalogBecomes(legacyManifest());
        UUID actionId = ask(WRITE, ARGS).actionId();
        assertThat(onlyAction().toolName()).isEqualTo(WRITE);

        assertThat(service.listForConversation(me, CONVERSATION))
            .extracting(ConnectorActionView::actionId, ConnectorActionView::grantAllowed)
            .containsExactly(tuple(actionId, true));
        ConnectorActionView approved = service.approve(me, actionId, GrantPeriod.HOUR);

        assertThat(approved.status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(approved.grantAllowed()).isTrue();
        assertThat(service.grants(me))
            .extracting(ConnectorGrantView::connectorId, ConnectorGrantView::toolName)
            .containsExactly(tuple(DEMO, WRITE));
    }


    @Test
    @DisplayName("표준 플러그인은 읽기 표시가 있는 도구만 첫 승인 때 상시 허락을 주고, 그 뒤 그 도구의 호출은 묻지 않고 지난다")
    void standardPluginGrantOpensOnlyForReadOnlyMarkedTools() {
        catalogBecomes(standardManifest());
        markListedTools(Map.of(STANDARD_READ, true, WRITE, false));
        UUID read = ask(STANDARD_READ, "{}").actionId();
        UUID write = ask(WRITE, ARGS).actionId();

        assertThat(service.listForConversation(me, CONVERSATION))
            .extracting(ConnectorActionView::actionId, ConnectorActionView::grantAllowed, ConnectorActionView::conversationGrantAllowed)
            .containsExactly(tuple(read, true, false), tuple(write, false, false));
        assertCode(() -> service.approve(me, write, GrantPeriod.HOUR), ErrorCode.VALIDATION_FAILED);
        when(connector.execute(anyString(), anyString(), anyString(), anyString()))
            .thenReturn(CallResult.success(JSON.readTree("{\"notes\":[]}")).withReadOnly(true));
        assertThat(service.approve(me, read, GrantPeriod.HOUR).status()).isEqualTo(ActionStatus.SUCCEEDED);

        assertThat(ask(STANDARD_READ, "{\"page\":2}").allowed()).isTrue();
        assertThat(ask(WRITE, "{\"text\":\"다른 글\"}").allowed()).isFalse();
        assertThat(grants().tools()).extracting(GrantRows.Row::toolName).containsExactly(STANDARD_READ);
    }


    @Test
    @DisplayName("default_tool_policy: ask 커넥터의 선언하지 않은 도구는 승인 줄이 되고, 읽기 표시가 있는 도구만 첫 승인 때 상시 허락을 준다")
    void askConnectorUndeclaredToolsFollowTheStandardRules() {
        catalogBecomes(askManifest());
        markListedTools(Map.of(STANDARD_READ, true, WRITE, false));
        UUID read = ask(STANDARD_READ, "{}").actionId();
        UUID write = ask(WRITE, ARGS).actionId();

        assertThat(read).isNotNull();
        assertThat(write).isNotNull();
        assertThat(service.listForConversation(me, CONVERSATION))
            .extracting(ConnectorActionView::actionId, ConnectorActionView::grantAllowed, ConnectorActionView::conversationGrantAllowed)
            .containsExactly(tuple(read, true, false), tuple(write, false, false));
        assertCode(() -> service.approve(me, write, GrantPeriod.HOUR), ErrorCode.VALIDATION_FAILED);
        when(connector.execute(anyString(), anyString(), anyString(), anyString()))
            .thenReturn(CallResult.success(JSON.readTree("{\"notes\":[]}")).withReadOnly(true));
        assertThat(service.approve(me, read, GrantPeriod.HOUR).status()).isEqualTo(ActionStatus.SUCCEEDED);

        assertThat(ask(STANDARD_READ, "{\"page\":2}").allowed()).isTrue();
        assertThat(ask(WRITE, "{\"text\":\"다른 글\"}").allowed()).isFalse();
        // 선언한 도구는 선언대로 승인 없이 지난다.
        assertThat(ask("list_scopes", "{}").allowed()).isTrue();
    }


    @Test
    @DisplayName("default_tool_policy 칸이 없는 schema 2 커넥터의 선언하지 않은 도구는 승인 줄 없이 거절된다")
    void declaringConnectorWithoutAskRefusesUndeclaredTools() {
        catalogBecomes(manifest(List.of(new ConnectorTool("list_scopes", "READ", "none", null, null))));
        markListedTools(Map.of(STANDARD_READ, true));

        ConnectorPolicyAnswer answer = ask(STANDARD_READ, "{}");

        assertThat(answer.allowed()).isFalse();
        assertThat(answer.actionId()).isNull();
    }


    @Test
    @DisplayName("표준 플러그인의 승인 실행이 읽기 표시가 거짓이라고 답하면 그 도구의 표시와 상시 허락을 거두고 다음 호출은 다시 승인을 받는다")
    void standardPluginExecutionThatDropsTheMarkRevokesTheGrant() {
        catalogBecomes(standardManifest());
        markListedTools(Map.of(STANDARD_READ, true, "other_read", true));
        Instant now = Instant.now();
        grants().tool(owner.id(), DEMO, "other_read", now.plus(Duration.ofDays(1)));
        when(connector.execute(anyString(), anyString(), anyString(), anyString()))
            .thenReturn(CallResult.success(JSON.readTree("{\"notes\":[]}")).withReadOnly(false));

        service.approve(me, ask(STANDARD_READ, "{}").actionId(), GrantPeriod.HOUR);

        ConnectorConnection connection = connections.findByUserIdAndConnectorId(owner.id(), DEMO).orElseThrow();
        assertThat(connection.readOnlyMarked(STANDARD_READ)).isFalse();
        assertThat(connection.readOnlyMarked("other_read")).isTrue();
        assertThat(grants().tools())
            .extracting(GrantRows.Row::toolName, grant -> grant.revokedAt() != null)
            .containsExactlyInAnyOrder(tuple(STANDARD_READ, true), tuple("other_read", false));
        assertThat(ask(STANDARD_READ, "{\"page\":2}").allowed()).isFalse();
    }


    @Test
    @DisplayName("표준 플러그인의 표시 회수가 사용자 잠금에서 실패해도 그 도구의 상시 허락은 따로 거둬 다음 호출이 승인을 받는다")
    void standardPluginGrantIsRevokedEvenWhenDroppingTheMarkFails() {
        catalogBecomes(standardManifest());
        markListedTools(Map.of(STANDARD_READ, true));
        when(connector.execute(anyString(), anyString(), anyString(), anyString()))
            .thenReturn(CallResult.success(JSON.readTree("{\"notes\":[]}")).withReadOnly(false));
        UUID actionId = ask(STANDARD_READ, "{}").actionId();
        // 승인의 첫 잠금은 지나고, 실행 뒤 표시를 거두는 두 번째 잠금만 실패한다.
        int[] calls = {0};
        doAnswer(invocation -> {
            if (++calls[0] == 2) {
                throw new IllegalStateException("lock timeout");
            }
            jdbc.queryForObject("SELECT id FROM app_user WHERE id = ? FOR UPDATE", Long.class, owner.id());
            return users.findById(owner.id());
        }).when(users).findByIdForUpdate(owner.id());

        assertThat(service.approve(me, actionId, GrantPeriod.HOUR).status()).isEqualTo(ActionStatus.SUCCEEDED);

        // 표시는 남았지만 허락이 없어 판정은 승인으로 돌아간다. 다음 연결 확인이 표시를 바꾼다.
        assertThat(connections.findByUserIdAndConnectorId(owner.id(), DEMO).orElseThrow().readOnlyMarked(STANDARD_READ))
            .isTrue();
        assertThat(grants().tools()).extracting(grant -> grant.revokedAt() != null).containsExactly(true);
        assertThat(ask(STANDARD_READ, "{\"page\":2}").allowed()).isFalse();
    }


    @Test
    @DisplayName("카탈로그를 읽지 못하면 승인 줄의 grantAllowed 가 거짓이고 기간을 실은 승인은 VALIDATION_FAILED 이며 줄은 PENDING 그대로다")
    void grantIsRefusedWhenCatalogIsUnreadable() {
        catalogBecomes(legacyManifest());
        UUID actionId = ask(WRITE, ARGS).actionId();
        ConnectorCatalogTimes.expire();
        when(connector.readCatalog()).thenThrow(new IllegalStateException());

        assertThat(service.listForConversation(me, CONVERSATION))
            .extracting(ConnectorActionView::actionId, ConnectorActionView::grantAllowed)
            .containsExactly(tuple(actionId, false));
        assertCode(() -> service.approve(me, actionId, GrantPeriod.HOUR), ErrorCode.VALIDATION_FAILED);

        assertThat(onlyAction().status()).isEqualTo(ActionStatus.PENDING);
        assertThat(grants().tools()).isEmpty();
        verify(connector, never()).execute(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("같은 연결을 붙인 다른 에이전트의 실행이 만든 승인 줄은 승인하면 그 에이전트의 profile 에서 실행한다")
    void approvalExecutesInProfileOfTheAgentThatDecided() {
        Agent other = agents.save(Agent.of(
            "action-other-" + UUID.randomUUID(),
            "다른 비서",
            OTHER_PROFILE,
            "http://localhost",
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            owner.id()));
        bind(other, connections.findByUserIdAndConnectorId(owner.id(), DEMO).orElseThrow(), true);
        String otherRoot = "fos-" + UUID.randomUUID();
        executions.save(AgentExecution.builder()
            .userId(owner.id())
            .agentId(other.id())
            .conversationId(CONVERSATION)
            .profileName(OTHER_PROFILE)
            .hermesSessionId(otherRoot)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(Instant.parse("2026-10-01T00:00:00Z"))
            .build());
        UUID actionId = policies.decide(
            OTHER_PROFILE,
            otherRoot,
            otherRoot,
            "call_" + UUID.randomUUID(),
            "mcp__demo__" + WRITE,
            WRITE,
            ARGS)
            .actionId();

        ConnectorActionView approved = service.approve(me, actionId, null);

        assertThat(onlyAction().agentId()).isEqualTo(other.id());
        assertThat(approved.status()).isEqualTo(ActionStatus.SUCCEEDED);
        verify(connector, times(1)).execute(OTHER_PROFILE, DEMO, "mcp__demo__write_note", ARGS);
        verify(connector, never()).execute(eq(PROFILE), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("승인 줄을 만든 에이전트에서 연결을 떼었으면 승인해도 실행하지 않고 NOT_EXECUTABLE 로 끝난다")
    void approvalAfterBindingWasDetachedIsNotExecutable() {
        UUID actionId = ask(WRITE, ARGS).actionId();
        bindings.deleteAll();

        ConnectorActionView closed = service.approve(me, actionId, null);

        assertThat(closed.status()).isEqualTo(ActionStatus.REJECTED);
        assertThat(closed.errorCode()).isEqualTo(ConnectorAction.NOT_EXECUTABLE);
        verify(connector, never()).execute(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("승인할 때 그 에이전트의 바인딩이 반영 대기면 실행하지 않고 NOT_EXECUTABLE 로 끝난다")
    void approvalOfPendingBindingIsNotExecutable() {
        UUID actionId = ask(WRITE, ARGS).actionId();
        jdbc.update("UPDATE agent_connector_binding SET status = 'PENDING'");

        ConnectorActionView closed = service.approve(me, actionId, null);

        assertThat(closed.status()).isEqualTo(ActionStatus.REJECTED);
        assertThat(closed.errorCode()).isEqualTo(ConnectorAction.NOT_EXECUTABLE);
        verify(connector, never()).execute(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("승인할 때 연결이 PENDING 이면 실행하지 않고 REJECTED 줄을 오류 없이 돌려준다")
    void approvalOfNotReadyConnectionRejectsTheAction() {
        UUID actionId = ask(WRITE, ARGS).actionId();
        jdbc.update("UPDATE connector_connection SET status = 'PENDING'");

        ConnectorActionView closed = service.approve(me, actionId, null);

        assertThat(closed.status()).isEqualTo(ActionStatus.REJECTED);
        assertThat(closed.errorCode()).isEqualTo(ConnectorAction.NOT_EXECUTABLE);
        assertThat(onlyAction().status()).isEqualTo(ActionStatus.REJECTED);
        verify(connector, never()).execute(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("승인할 때 그 도구가 선언에서 빠졌으면 실행하지 않고 REJECTED 줄을 오류 없이 돌려준다")
    void approvalOfToolRemovedFromDeclarationRejectsTheAction() {
        UUID actionId = ask(WRITE, ARGS).actionId();
        catalogBecomes(manifest(List.of(new ConnectorTool("list_scopes", "READ", "none", null, null))));

        ConnectorActionView closed = service.approve(me, actionId, null);

        assertThat(closed.status()).isEqualTo(ActionStatus.REJECTED);
        assertThat(closed.errorCode()).isEqualTo(ConnectorAction.NOT_EXECUTABLE);
        assertThat(onlyAction().status()).isEqualTo(ActionStatus.REJECTED);
        verify(connector, never()).execute(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("승인할 때 그 도구의 위험도가 DESTRUCTIVE 로 바뀌었으면 실행하지 않고 REJECTED 줄을 오류 없이 돌려준다")
    void approvalOfToolThatBecameDestructiveRejectsTheAction() {
        UUID actionId = ask(WRITE, ARGS).actionId();
        catalogBecomes(manifest(List.of(
            new ConnectorTool("list_scopes", "READ", "none", null, null),
            new ConnectorTool(WRITE, "DESTRUCTIVE", "always", null, null))));

        ConnectorActionView closed = service.approve(me, actionId, null);

        assertThat(closed.status()).isEqualTo(ActionStatus.REJECTED);
        assertThat(closed.errorCode()).isEqualTo(ConnectorAction.NOT_EXECUTABLE);
        assertThat(onlyAction().status()).isEqualTo(ActionStatus.REJECTED);
        verify(connector, never()).execute(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("승인할 때 카탈로그를 읽지 못하면 실행하지 않고 REJECTED 줄을 오류 없이 돌려준다")
    void approvalWithUnreadableCatalogRejectsTheAction() {
        UUID actionId = ask(WRITE, ARGS).actionId();
        ConnectorCatalogTimes.expire();
        when(connector.readCatalog()).thenThrow(new IllegalStateException());

        ConnectorActionView closed = service.approve(me, actionId, null);

        assertThat(closed.status()).isEqualTo(ActionStatus.REJECTED);
        assertThat(closed.errorCode()).isEqualTo(ConnectorAction.NOT_EXECUTABLE);
        assertThat(onlyAction().status()).isEqualTo(ActionStatus.REJECTED);
        verify(connector, never()).execute(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("승인할 때 그 도구가 늘 승인을 받는 것으로 바뀌었으면 허락을 주지 않고 줄은 PENDING 그대로다")
    void grantIsRefusedWhenToolBecameAlwaysApproved() {
        UUID actionId = ask(WRITE, ARGS).actionId();
        catalogBecomes(manifest(List.of(
            new ConnectorTool("list_scopes", "READ", "none", null, null),
            new ConnectorTool(WRITE, "WRITE", "always", null, null))));

        assertCode(() -> service.approve(me, actionId, GrantPeriod.TODAY), ErrorCode.VALIDATION_FAILED);

        assertThat(onlyAction().status()).isEqualTo(ActionStatus.PENDING);
        assertThat(grants().tools()).isEmpty();
    }


    @Test
    @DisplayName("연결을 해제하면 그 연결의 PENDING 이 REJECTED 가 되고 허락이 거두어지며 사건이 나간다")
    void disconnectRejectsPendingActionsAndRevokesGrants() {
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false));
        service.approve(me, ask(WRITE, ARGS).actionId(), GrantPeriod.DAYS_30);
        UUID waiting = ask("send_note", ARGS).actionId();
        recorder.clear();

        connectionService.disconnect(me, DEMO);

        assertThat(actions.findAll())
            .extracting(ConnectorAction::status)
            .containsExactlyInAnyOrder(ActionStatus.SUCCEEDED, ActionStatus.REJECTED);
        assertThat(service.grants(me)).isEmpty();
        assertThat(grants().tools())
            .allSatisfy(grant -> assertThat(grant.revokedAt()).isNotNull());
        assertThat(recorder.seen())
            .extracting(Seen::event)
            .containsExactly(new ConnectorActionChanged(CONVERSATION, waiting));
        // 사건은 해제의 트랜잭션이 커밋한 직후 그 스레드에서 나간다. 그 자리에서도 전했다는 표시가 저장돼야 한다.
        assertThat(actions.findAll())
            .filteredOn(action -> action.publicId().equals(waiting))
            .extracting(ConnectorAction::resultDeliveredAt)
            .doesNotContainNull();
        assertCode(() -> service.approve(me, waiting, null), ErrorCode.CONNECTOR_ACTION_NOT_PENDING);
    }


    @Test
    @DisplayName("값을 다시 등록하면 앞선 값에 한 승인 요청이 REJECTED 가 되고 허락이 거두어진다")
    void registeringAgainRejectsPendingActionsAndRevokesGrants() {
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false));
        when(connector.call(anyString(), anyString(), anyMap(), nullable(String.class)))
            .thenReturn(CallResult.success(JSON.readTree("{\"scopes\":[]}")));
        service.approve(me, ask(WRITE, ARGS).actionId(), GrantPeriod.DAYS_30);
        UUID waiting = ask("send_note", ARGS).actionId();

        connectionService.register(me, DEMO, Map.of());

        assertThat(actions.findAll())
            .extracting(ConnectorAction::status)
            .containsExactlyInAnyOrder(ActionStatus.SUCCEEDED, ActionStatus.REJECTED);
        assertThat(service.grants(me)).isEmpty();
        assertThat(actions.findAll())
            .filteredOn(action -> action.publicId().equals(waiting))
            .extracting(ConnectorAction::errorCode)
            .containsExactly(ConnectorAction.CONNECTION_CHANGED);
        assertCode(() -> service.approve(me, waiting, null), ErrorCode.CONNECTOR_ACTION_NOT_PENDING);
        verify(connector, times(1)).execute(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("승인한 호출이 실행되는 동안 값을 다시 등록하면 CONNECTOR_ACTION_EXECUTING 이고 env 를 바꾸지 않는다")
    void registeringWhileAnApprovedCallExecutesIsRefused() throws Exception {
        when(connector.call(anyString(), anyString(), anyMap(), nullable(String.class)))
            .thenReturn(CallResult.success(JSON.readTree("{\"scopes\":[]}")));
        UUID actionId = ask(WRITE, ARGS).actionId();
        CountDownLatch executing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(connector.execute(anyString(), anyString(), anyString(), anyString()))
            .thenAnswer(invocation -> {
                executing.countDown();
                await(release);
                return CallResult.success(JSON.readTree("{\"saved\":true}"));
            });
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<ConnectorActionView> approving = pool.submit(() -> service.approve(me, actionId, null));
            await(executing);

            // 실행은 앞선 계정 값으로 돌고 있다. 그 사이 값을 바꾸면 그 승인이 새 계정으로 실행된다.
            assertCode(() -> connectionService.register(me, DEMO, Map.of()), ErrorCode.CONNECTOR_ACTION_EXECUTING);
            assertCode(() -> connectionService.disconnect(me, DEMO), ErrorCode.CONNECTOR_ACTION_EXECUTING);

            verify(connector, never()).putEnv(anyString(), anyString(), anyString());
            verify(connector, never()).deleteEnv(anyString(), anyString());

            assertThat(connections.findAll())
                .extracting(ConnectorConnection::status)
                .containsExactly(ConnectionStatus.READY);
            release.countDown();
            assertThat(approving.get(10, TimeUnit.SECONDS).status()).isEqualTo(ActionStatus.SUCCEEDED);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }


    @Test
    @DisplayName("실행이 끝난 뒤에는 값을 다시 등록할 수 있다")
    void registeringAfterTheApprovedCallFinishedIsAccepted() {
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false));
        when(connector.call(anyString(), anyString(), anyMap(), nullable(String.class)))
            .thenReturn(CallResult.success(JSON.readTree("{\"scopes\":[]}")));
        service.approve(me, ask(WRITE, ARGS).actionId(), null);

        connectionService.register(me, DEMO, Map.of());

        assertThat(onlyAction().status()).isEqualTo(ActionStatus.SUCCEEDED);
    }


    @Test
    @DisplayName("대화가 있는 실행의 승인 요청은 승인 카드와 결과 전달을 약속하고, 대화 없는 실행은 약속하지 않는다")
    void approvalMessagePromisesOnlyWhatHappens() {
        assertThat(ask(WRITE, ARGS).message()).contains("승인 카드", "결과가 이 대화로 온다");

        jdbc.update("UPDATE agent_execution SET conversation_id = NULL");

        assertThat(ask("send_note", ARGS).message())
            .contains("승인받을 화면이 없으므로 실행되지 않는다")
            .doesNotContain("결과가 이 대화로 온다");
    }


    @Test
    @DisplayName("오래 EXECUTING 으로 남은 줄만 UNKNOWN 으로 바꿔 그 연결의 다시 등록이 다시 열린다")
    void staleExecutionBecomesUnknown() {
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false));
        when(connector.call(anyString(), anyString(), anyMap(), nullable(String.class)))
            .thenReturn(CallResult.success(JSON.readTree("{\"scopes\":[]}")));
        ask(WRITE, ARGS);
        Instant decided = Instant.parse("2026-10-01T00:00:00Z");
        jdbc.update("UPDATE connector_action SET status = 'EXECUTING', decided_at = ?", Timestamp.from(decided));

        assertThat(service.markStale(decided, decided.plusSeconds(600)))
            .as("경계 시각의 줄")
            .isZero();
        assertCode(() -> connectionService.register(me, DEMO, Map.of()), ErrorCode.CONNECTOR_ACTION_EXECUTING);

        assertThat(service.markStale(decided.plusSeconds(1), decided.plusSeconds(600)))
            .isEqualTo(1);

        assertThat(onlyAction().status()).isEqualTo(ActionStatus.UNKNOWN);
        connectionService.register(me, DEMO, Map.of());
    }


    @Test
    @DisplayName("승인 줄 응답의 인자는 비밀처럼 보이는 값만 가리고 식별자는 그대로 보인다")
    void viewRedactsSecretsButKeepsIdentifiers() {
        String id = "0190a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b";
        ask(WRITE, "{\"page_id\":\"" + id + "\",\"api_token\":\"abc\",\"text\":\"안녕\"}");

        String shown = service.listForConversation(me, CONVERSATION).getFirst().argsJson();

        assertThat(shown).contains(id, "안녕", "[가림]").doesNotContain("abc");
        assertThat(onlyAction().argsJson()).as("실행에 쓰는 저장한 원문").contains("abc");
    }


    @Test
    @DisplayName("TODAY 허락은 서버 시간대와 상관없이 Asia/Seoul 의 다음 날 0시에 끝난다")
    void todayGrantEndsAtSeoulMidnightRegardlessOfServerZone() {
        UUID actionId = ask(WRITE, ARGS).actionId();

        service.approve(me, actionId, GrantPeriod.TODAY);

        // 다음 날 0시는 UTC 로는 15시다. 서버 시간대(UTC)의 그날 끝이면 0시가 된다.
        Instant expiresAt = grants().tools().getFirst().expiresAt();
        assertThat(expiresAt.atZone(ZoneId.of("Asia/Seoul")).toLocalTime()).isEqualTo(LocalTime.MIDNIGHT);
        assertThat(Duration.between(Instant.now(Clock.systemUTC()), expiresAt))
            .isBetween(Duration.ZERO, Duration.ofDays(1));
    }


    @Test
    @DisplayName("대화의 승인 줄은 PENDING 전부와 끝난 것 최근 20개를 만든 순으로 주고 판정만 한 줄은 뺀다")
    void listReturnsAllPendingAndLatestTwentyFinishedInCreationOrder() {
        List<UUID> finished = new ArrayList<>();
        for (int index = 0; index < 21; index++) {
            UUID actionId = ask(WRITE, "{\"index\":" + index + "}").actionId();
            service.reject(me, actionId);
            finished.add(actionId);
        }
        UUID firstPending = ask(WRITE, "{\"text\":\"기다림 1\"}").actionId();
        UUID secondPending = ask("send_note", "{\"text\":\"기다림 2\"}").actionId();
        ask("list_scopes", "{}");

        List<ConnectorActionView> listed = service.listForConversation(me, CONVERSATION);

        List<UUID> expected = new ArrayList<>(finished.subList(1, 21));
        expected.add(firstPending);
        expected.add(secondPending);
        assertThat(listed).extracting(ConnectorActionView::actionId).containsExactlyElementsOf(expected);
        // 이름은 카탈로그의 선언에서 읽고, 선언에 이름이 없으면 고정 문구다. 도구의 원래 이름은 싣지 않는다.
        assertThat(listed.get(20).title()).isEqualTo("메모 쓰기");
        assertThat(listed.get(20).argsJson()).isEqualTo("{\"text\":\"기다림 1\"}");
        assertThat(listed.get(21).title()).isEqualTo(ConnectorActionView.UNNAMED_TITLE);
        assertThat(listed.get(21).grantAllowed()).isFalse();
        assertThat(service.listForConversation(me, CONVERSATION + 1)).isEmpty();
    }


    @Test
    @DisplayName("카탈로그를 읽지 못해도 승인 줄 목록은 나오고 이름은 고정 문구다")
    void listSurvivesUnreadableCatalog() {
        UUID actionId = ask(WRITE, ARGS).actionId();
        ConnectorCatalogTimes.expire();
        when(connector.readCatalog()).thenThrow(new IllegalStateException());

        List<ConnectorActionView> listed = service.listForConversation(me, CONVERSATION);

        assertThat(listed)
            .extracting(ConnectorActionView::actionId, ConnectorActionView::title)
            .containsExactly(tuple(actionId, ConnectorActionView.UNNAMED_TITLE));
    }


    /** 주인의 연결을 만들어 에이전트에 붙인다. {@code ready} 가 거짓이면 연결과 바인딩을 {@code PENDING} 으로 둔다. */
    private void connect(boolean ready) {
        Instant now = Instant.parse("2026-10-01T00:00:00Z");
        ConnectorConnection connection = ConnectorConnection.pending(owner.id(), DEMO, now);
        if (ready) {
            connection.ready(now);
        }
        bind(agent, connections.save(connection), ready);
    }


    private ConnectorBinding bind(Agent target, ConnectorConnection connection, boolean ready) {
        Instant now = Instant.parse("2026-10-01T00:00:00Z");
        ConnectorBinding binding = ConnectorBinding.pending(target, connection, "demo", now);
        if (ready) {
            binding.ready(now);
        }
        return bindings.save(binding);
    }


    /** 루트 session 에서 부른 새 호출 하나의 판정을 묻는다. */
    private ConnectorPolicyAnswer ask(String tool, String args) {
        return policies.decide(PROFILE, root, root, "call_" + UUID.randomUUID(), "mcp__demo__" + tool, tool, args);
    }


    /**
     * 쓰기 도구를 허용한 살펴보기 turn 을 루트로 둔 커넥터 에이전트의 위임 실행을 만들고, 그 실행에서 부른 새 호출 하나를 판정한다.
     */
    private ConnectorPolicyAnswer askInWritesAllowedCheck(String tool, String args) {
        return askInCheck(tool, args, true);
    }


    private ConnectorPolicyAnswer askInCheck(String tool, String args, boolean allowWrites) {
        Instant started = Instant.parse("2026-10-01T00:00:00Z");
        AgentExecution checkTurn = executions.save(AgentExecution.builder()
            .userId(owner.id())
            .conversationId(CONVERSATION)
            .profileName(PROFILE)
            .hermesSessionId("fos-" + UUID.randomUUID())
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(started)
            .build());
        ProactiveCheck check = ProactiveCheck.started(owner.id(), agent.id(), CONVERSATION, CheckTrigger.MANUAL, allowWrites, started);
        check.attachRoot(checkTurn.id(), checkTurn.hermesSessionId());
        createdChecks.add(checks.save(check).id());
        String childRoot = "fos-" + UUID.randomUUID();
        executions.save(AgentExecution.builder()
            .userId(owner.id())
            .agentId(agent.id())
            .conversationId(CONVERSATION)
            .parentExecutionId(checkTurn.id())
            .rootExecutionId(checkTurn.id())
            .delegationKey("check-" + UUID.randomUUID())
            .profileName(PROFILE)
            .hermesSessionId(childRoot)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(started)
            .build());
        return policies.decide(
            PROFILE, childRoot, childRoot, "call_" + UUID.randomUUID(), "mcp__demo__" + tool, tool, args);
    }


    /** 카탈로그를 바꾸고, 다음 판정이 다시 읽게 보관 시간보다 멀리 옮긴다. */
    private void catalogBecomes(ConnectorManifest manifest) {
        when(connector.readCatalog()).thenReturn(List.of(manifest));
        ConnectorCatalogTimes.expire();
    }


    private ConnectorAction onlyAction() {
        List<ConnectorAction> rows = actions.findAll();
        assertThat(rows).as("connector_action 의 줄").hasSize(1);
        return rows.get(0);
    }


    private static void assertCode(ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call)
            .isInstanceOfSatisfying(
                ApiException.class, ex -> assertThat(ex.code()).isEqualTo(expected));
    }


    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }


    /** 판단 피드백을 {@code (subjectKey, eventType, actor, subjectVersion)} 로 남긴 순서대로 읽는다. */
    private List<Tuple> feedbackRows() {
        return jdbc
            .queryForList(
                "SELECT subject_key, event_type, actor, subject_version FROM decision_feedback_event ORDER BY id")
            .stream()
            .map(row -> tuple(
                row.get("SUBJECT_KEY"), row.get("EVENT_TYPE"), row.get("ACTOR"), row.get("SUBJECT_VERSION")))
            .toList();
    }


    private static CurrentUser currentUser(AppUser user) {
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    /** 도구를 선언하지 않는 판의 커넥터다. 대시보드가 부르는 읽기 도구만 담는다. */
    private static ConnectorManifest legacyManifest() {
        return new ConnectorManifest(
            DEMO,
            "검사용 메모",
            "",
            List.of(),
            "list_scopes",
            "demo",
            1,
            List.of(new ConnectorTool("list_scopes", "READ", "none", null, null)));
    }


    /** {@link #DECLARING} 에서 상시 허락을 닫은 도구가 식별자 인자를 선언한 커넥터다(ADR-089). */
    private static ConnectorManifest withMailIdentifiers(List<String> identifiers) {
        return manifest(List.of(
            new ConnectorTool("list_scopes", "READ", "none", null, null),
            new ConnectorTool(WRITE, "WRITE", "required", "메모 쓰기", null),
            new ConnectorTool("send_note", "WRITE", "always", null, null),
            new ConnectorTool(MAIL, "WRITE", "required", "메모 보내기", Boolean.FALSE, identifiers)));
    }


    /** 확인 도구와 도구 선언이 없는 표준 플러그인이다(ADR-20261101 / plugin-without-assistant-json). 서버 이름은 {@link #DECLARING} 와 같다. */
    private static ConnectorManifest standardManifest() {
        return new ConnectorManifest(DEMO, "검사용 메모", "", List.of(), null, "demo", 3, List.of());
    }


    /** 도구 하나만 선언하고 나머지를 호출마다 묻는 {@code default_tool_policy: ask} 커넥터다. 서버 이름은 {@link #DECLARING} 와 같다. */
    private static ConnectorManifest askManifest() {
        return new ConnectorManifest(
            DEMO, "검사용 메모", "", List.of(), "list_scopes", "demo", 2,
            List.of(new ConnectorTool("list_scopes", "READ", "none", null, null)),
            List.of(), null, false, false, null, null, null, null, null, ConnectorManifest.DEFAULT_TOOL_POLICY_ASK);
    }


    /** 연결 확인이 받은 도구 목록을 연결에 적는다. */
    private void markListedTools(Map<String, Boolean> tools) {
        ConnectorConnection connection = connections.findByUserIdAndConnectorId(owner.id(), DEMO).orElseThrow();
        connection.recordListedTools(new ListedTools(tools));
        connections.save(connection);
    }


    private static ConnectorManifest manifest(List<ConnectorTool> tools) {
        return new ConnectorManifest(DEMO, "검사용 메모", "", List.of(), "list_scopes", "demo", 2, tools);
    }


    /** {@code manifest} 에 결과를 모르는 코드 하나와 그 재시도 식별자 칸 선언을 더한다(ADR-20261013 unknown-retry-key). */
    private static ConnectorManifest declaringUnknown(ConnectorManifest manifest, String code, String retryKey) {
        return new ConnectorManifest(
            manifest.id(),
            manifest.title(),
            manifest.description(),
            manifest.fields(),
            manifest.verifyTool(),
            manifest.mcpServer(),
            manifest.schema(),
            manifest.tools(),
            manifest.skills(),
            manifest.appearance(),
            manifest.singleBinding(),
            manifest.ownerBrowser(),
            manifest.ownerBrowserLoginUrl(),
            manifest.executionGuard(),
            manifest.executionGuardManifestSha256(),
            manifest.snapshot(),
            new ConnectorUnknownErrors(Map.of(code, retryKey)));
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

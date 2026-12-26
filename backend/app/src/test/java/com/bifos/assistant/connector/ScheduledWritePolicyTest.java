package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.application.port.ScheduledWriteTools;
import com.bifos.assistant.connector.action.application.ConnectorActionDetails;
import com.bifos.assistant.connector.action.application.ScheduledWriteGrants;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDenyReason;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.GrantScope;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.approval.application.ConnectorActionService;
import com.bifos.assistant.connector.approval.application.ConnectorPolicyService;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.application.dto.ConnectorPolicyAnswer;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.HermesToolName;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorScheduledWrite;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.notification.infra.NotificationRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.ConversationMode;
import com.bifos.assistant.task.domain.type.MissedPolicy;
import com.bifos.assistant.task.domain.type.NotifyPolicy;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.infra.TaskRepository;
import com.bifos.assistant.task.infra.TaskRunRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ConnectorCatalogTimes;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 예약 작업의 도구 호출이 사람의 허용으로만 쓰기를 하는지 실제 DB 로 본다. 규칙은
 * {@code docs/features/proactive/scheduled-write-permission/design.md} 의 "판정" 과 "허용의 저장" 이 갖는다.
 */
@BackendIntegrationTest
class ScheduledWritePolicyTest {

    private static final String PROFILE = "scheduled-write-profile";
    private static final String DEMO = "scheduled-demo";
    private static final String OTHER = "scheduled-other";
    private static final String ARGS = "{\"subjects\":[\"할인 안내\"],\"note_ids\":[\"n1\"]}";
    /** 화면이 비밀로 보고 가리는 글이 제목에 든 인자다. */
    private static final String TOKEN_ARGS = "{\"subjects\":[\"ghp_synthetic_review_key\"],\"note_ids\":[\"n1\"]}";
    private static final ConnectorScheduledWrite OPEN = new ConnectorScheduledWrite("메모 {count}개를 옮기려고 해요", "subjects", "note_ids", "restore_notes");

    /** {@code trash_notes} 와 {@code label_notes} 만 열린 도구다. 나머지는 선언이 있어도 조건에 맞지 않거나 선언이 없다. */
    private static final ConnectorManifest OPENING = new ConnectorManifest(DEMO, "검사용 메모", "", List.of(), "list_notes", "demo", 2, List.of(
        tool("list_notes", "READ", "none", null, false, null),
        tool("trash_notes", "WRITE", "none", false, false, OPEN),
        tool("label_notes", "WRITE", "required", false, false, OPEN),
        tool("restore_notes", "WRITE", "none", false, false, null),
        tool("send_note", "WRITE", "required", true, false, OPEN),
        tool("book_note", "WRITE", "none", false, true, OPEN),
        tool("purge_notes", "DESTRUCTIVE", "always", false, false, OPEN),
        tool("share_note", "SENSITIVE", "required", false, false, OPEN),
        tool("pay_note", "FINANCIAL", "always", false, false, OPEN),
        tool("buy_note", "PURCHASE", "always", false, false, OPEN)));

    private static final ConnectorManifest OTHER_MANIFEST = new ConnectorManifest(OTHER, "다른 플러그인", "", List.of(), "read_other", "other", 2, List.of(
        tool("read_other", "READ", "none", null, false, null)));

    @Autowired
    ConnectorPolicyService policy;

    @Autowired
    ScheduledWriteGrants grants;

    @Autowired
    ScheduledWriteTools openTools;

    @Autowired
    ConnectorActionService approvals;

    @Autowired
    ConnectorConnectionService connectionService;

    @Autowired
    ConnectorActionRepository actions;

    @Autowired
    ConnectorConnectionRepository connections;

    @Autowired
    ConnectorBindingRepository bindings;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    NotificationRepository notifications;

    @Autowired
    TaskRepository tasks;

    @Autowired
    TaskRunRepository runs;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactionManager;

    private AppUser owner;
    private Agent agent;
    private Conversation conversation;
    private Task task;


    @BeforeEach
    void setUp() {
        deleteRows();
        catalog(OPENING, OTHER_MANIFEST);
        owner = users.save(AppUser.of("scheduled-write@example.com", "주인", 1L, UserRole.MEMBER));
        agent = agents.save(Agent.of("scheduled-write-" + UUID.randomUUID(), "비서", PROFILE, "http://localhost", CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, owner.id()));
        conversation = conversations.save(Conversation.startedBy(owner.id(), "기본 대화", agent.id(), Instant.now()));
        task = task(owner);
        connect(DEMO, "demo");
    }


    @AfterEach
    void tearDown() {
        deleteRows();
    }


    @Test
    @DisplayName("저장소의 실제 플러그인에는 열린 도구가 없어, 발화 번호와 영구 허용이 있어도 예약 작업은 읽기만 하고 승인 줄도 생기지 않는다")
    void shippedPluginsStayReadOnly() throws Exception {
        List<ConnectorManifest> shipped = shippedManifests();
        assertThat(shipped).as("읽은 플러그인 선언").hasSizeGreaterThanOrEqualTo(5);
        catalog(shipped.toArray(ConnectorManifest[]::new));
        shipped.forEach(manifest -> connect(manifest.id(), manifest.mcpServer()));
        grants.turnOnPermanent(owner.id(), Instant.now());
        String session = scheduledRun(task);

        assertThat(openTools.openTools(owner.id(), agent.id())).as("지시문에 적을 열린 도구").isEmpty();
        int writes = 0;
        for (ConnectorManifest manifest : shipped) {
            for (ConnectorTool tool : manifest.tools()) {
                if (!"READ".equals(tool.risk())) {
                    assertThat(call(session, manifest, tool.name(), ARGS).allowed()).as("%s %s", manifest.id(), tool.name()).isFalse();
                    writes++;
                }
            }
        }
        assertThat(writes).as("부른 쓰기 도구 수").isGreaterThan(10);
        assertThat(actions.findAll()).extracting(ConnectorAction::denyReason).contains(ActionDenyReason.READ_ONLY_RUN)
            .doesNotContain(ActionDenyReason.POLICY_UNAVAILABLE);
        assertThat(actions.findAll()).noneMatch(ConnectorAction::passed).allMatch(action -> action.status() == null);
        assertThat(notifications.count()).as("승인 알림").isZero();
    }


    @Test
    @DisplayName("허용이 없으면 열린 도구를 실행하지 않고 발화와 작업을 적은 승인 줄을 만들며, 남은 대상을 이어서 부르게 한다")
    void openToolWithoutGrantWaitsForPerson() {
        TaskRun run = run(task);
        String session = scheduledRun(run);

        ConnectorPolicyAnswer answer = call(session, "trash_notes");

        assertThat(answer.allowed()).isFalse();
        assertThat(answer.message()).startsWith("[승인 대기]").contains("같은 인자로는 다시 부르지 말고 남은 대상은 이어서 부른다", "할 일로 남기지 않는다")
            .doesNotContain("follow_up_propose");
        ConnectorAction action = onlyAction();
        assertThat(action.publicId()).isEqualTo(answer.actionId());
        assertThat(action.decision()).isEqualTo(ActionDecision.NEEDS_APPROVAL);
        assertThat(action.status()).isEqualTo(ActionStatus.PENDING);
        assertThat(action.passed()).isFalse();
        assertThat(action.scheduledRunId()).isEqualTo(run.id());
        assertThat(action.scheduledTaskId()).isEqualTo(task.id());
        assertThat(action.grant()).as("묻기만 한 줄의 허용").isNull();
        assertThat(workLogs()).as("작업 기록").isZero();

        assertThat(call(session, "trash_notes").actionId()).as("같은 인자로 다시 부른 호출").isEqualTo(answer.actionId());
        assertThat(callWith(session, "trash_notes", "{\"subjects\":[\"다른 안내\"],\"note_ids\":[\"n2\"]}").actionId())
            .as("남은 대상을 부른 호출").isNotNull().isNotEqualTo(answer.actionId());
    }


    @Test
    @DisplayName("영구로 켜면 그 사용자의 모든 예약 작업에서 열린 도구가 실행되고 작업 기록이 남으며, 끄면 다음 호출부터 다시 묻는다")
    void permanentGrantAllowsEveryTaskUntilTurnedOff() {
        grants.turnOnPermanent(owner.id(), Instant.now());
        String first = scheduledRun(task);

        assertThat(call(first, "trash_notes").allowed()).isTrue();
        assertThat(call(scheduledRun(task(owner)), "label_notes").allowed()).as("다른 예약 작업").isTrue();
        assertThat(workLogs()).as("작업 기록").isEqualTo(2);
        assertThat(actions.findAll()).allMatch(action -> action.status() == null && action.decision() == ActionDecision.ALLOWED);

        grants.turnOffPermanent(owner.id());
        assertThat(call(first, "trash_notes").allowed()).as("같은 발화에서 끈 뒤의 호출").isFalse();
        assertThat(workLogs()).isEqualTo(2);
    }


    @Test
    @DisplayName("24시간 허용은 누른 예약 작업의 다음 발화와 다른 열린 도구에 통하고, 다른 예약 작업과 다른 사용자에게는 통하지 않는다")
    void dayGrantCoversWholeTaskOnly() {
        String session = scheduledRun(task);
        grantDay(session);

        assertThat(call(session, "trash_notes").allowed()).as("같은 발화").isTrue();
        assertThat(call(scheduledRun(task), "label_notes").allowed()).as("다음 발화의 다른 도구").isTrue();

        assertThat(call(scheduledRun(task(owner)), "trash_notes").allowed()).as("다른 예약 작업").isFalse();
        AppUser stranger = users.save(AppUser.of("scheduled-stranger@example.com", "다른 사람", 1L, UserRole.MEMBER));
        assertThat(grants.active(stranger.id(), task.id(), Instant.now())).as("다른 사용자").isFalse();
    }


    @ParameterizedTest(name = "영구 허용 {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("허용은 하위 실행에 통하지 않는다. 다른 에이전트에게 맡긴 실행도, 부모의 실행으로 풀리는 내장 위임의 자식도 읽기만 한다")
    void grantDoesNotReachChildren(boolean permanent) {
        String session = scheduledRun(task);
        if (permanent) {
            grants.turnOnPermanent(owner.id(), Instant.now());
        } else {
            grantDay(session);
        }
        AgentExecution parent = executionOf(session);

        String delegated = "fos-" + UUID.randomUUID();
        executions.save(execution(delegated).parentExecutionId(parent.id()).rootExecutionId(parent.id()).fromUnattendedWork(true).viewOnly(true)
            .delegationKey(UUID.randomUUID().toString()).build());
        assertReadOnly(call(delegated, "trash_notes"));

        String nativeChild = "child-" + UUID.randomUUID();
        jdbc.update("INSERT INTO hermes_session_binding (profile_name, session_id, user_id, origin_execution_id, root_session_id, parent_session_id,"
            + " created_at, wake_eligible) VALUES (?, ?, ?, ?, ?, ?, ?, FALSE)",
            PROFILE, nativeChild, owner.id(), parent.id(), session, session, Timestamp.from(Instant.now()));
        assertReadOnly(policy.decide(PROFILE, session, nativeChild, newCall(), "mcp__demo__trash_notes", "trash_notes", ARGS));

        assertThat(call(session, "trash_notes").allowed()).as("기본 비서의 실행").isTrue();
        assertThat(actions.findAll()).filteredOn(action -> action.status() == ActionStatus.PENDING).hasSize(permanent ? 0 : 1);
    }


    @Test
    @DisplayName("결제, 구매, 영구 삭제, 민감한 도구, 보내기, 사람이 연 대화 전용, 선언 없는 도구는 영구로 켜도 실행되지 않고 묻지도 않는다")
    void noGrantOpensClosedTools() {
        String session = scheduledRun(task);
        grantDay(session);
        grants.turnOnPermanent(owner.id(), Instant.now());
        long asked = actions.count();

        for (String tool : List.of("pay_note", "buy_note", "purge_notes", "share_note", "send_note", "book_note", "restore_notes", "unknown_tool")) {
            ConnectorPolicyAnswer answer = call(session, tool);
            assertThat(answer.allowed()).as(tool).isFalse();
            assertThat(answer.actionId()).as("%s 의 승인 줄", tool).isNull();
        }

        List<ConnectorAction> refused = actions.findAll().subList((int)asked, (int)actions.count());
        assertThat(refused).extracting(ConnectorAction::denyReason).containsExactly(
            ActionDenyReason.RISK_NOT_OPEN, ActionDenyReason.RISK_NOT_OPEN, ActionDenyReason.READ_ONLY_RUN, ActionDenyReason.READ_ONLY_RUN,
            ActionDenyReason.READ_ONLY_RUN, ActionDenyReason.ATTENDED_ONLY, ActionDenyReason.READ_ONLY_RUN, ActionDenyReason.UNDECLARED);
        assertThat(openTools.openTools(owner.id(), agent.id())).as("지시문에 적을 열린 도구")
            .containsExactly("mcp__demo__label_notes", "mcp__demo__trash_notes");
    }


    @Test
    @DisplayName("발화 번호가 없거나, 발화가 없거나, 발화의 주인이 다르면 영구로 켜도 읽기만 한다")
    void unverifiedRunStaysReadOnly() {
        grants.turnOnPermanent(owner.id(), Instant.now());
        AppUser stranger = users.save(AppUser.of("scheduled-stranger@example.com", "다른 사람", 1L, UserRole.MEMBER));

        assertReadOnly(call(viewOnlyRun(null), "trash_notes"));
        assertReadOnly(call(viewOnlyRun(Long.MAX_VALUE), "trash_notes"));
        assertReadOnly(call(viewOnlyRun(run(task(stranger)).id()), "trash_notes"));
    }


    @Test
    @DisplayName("24시간이 지난 허용과 거둔 허용은 통하지 않고, 남의 줄과 이미 답한 줄에는 허용을 적지 못한다")
    void expiredRevokedAndForeignGrants() {
        String session = scheduledRun(task);
        call(session, "trash_notes");
        ConnectorAction asked = onlyAction();
        Instant now = Instant.now();
        AppUser stranger = users.save(AppUser.of("scheduled-stranger@example.com", "다른 사람", 1L, UserRole.MEMBER));
        assertThat(grants.grantDay(stranger.id(), asked.id(), now)).as("남의 줄").isFalse();

        assertThat(grants.grantDay(owner.id(), asked.id(), now)).isTrue();
        ConnectorAction granted = actions.findById(asked.id()).orElseThrow();
        assertThat(granted.grant().scope()).isEqualTo(GrantScope.SCHEDULED_TASK);
        assertThat(granted.grant().expiresAt()).isBetween(now.plus(Duration.ofHours(24)).minusMillis(1), now.plus(Duration.ofHours(24)).plusMillis(1));
        assertThat(grants.active(owner.id(), task.id(), now.plus(Duration.ofHours(24)).minusSeconds(1))).as("24시간 직전").isTrue();
        assertThat(grants.active(owner.id(), task.id(), now.plus(Duration.ofHours(24)).plusSeconds(1))).as("24시간 뒤").isFalse();

        assertThat(grants.revokeDay(stranger.id(), asked.id(), now)).as("남의 허용").isFalse();
        assertThat(grants.revokeDay(owner.id(), asked.id(), now)).isTrue();
        assertThat(grants.active(owner.id(), task.id(), now)).as("거둔 뒤").isFalse();
        assertThat(grants.grantDay(owner.id(), asked.id(), now)).as("이미 허용을 적었던 줄").isFalse();

        callWith(session, "trash_notes", "{\"subjects\":[\"둘째\"],\"note_ids\":[\"n2\"]}");
        ConnectorAction answered = actions.findAll().getLast();
        jdbc.update("UPDATE connector_action SET status = 'REJECTED' WHERE id = ?", answered.id());
        assertThat(grants.grantDay(owner.id(), answered.id(), now)).as("이미 답한 줄").isFalse();
    }


    @Test
    @DisplayName("다른 플러그인의 연결을 끊어도 24시간 허용을 모두 거두고 영구 허용은 남긴다. 상시 허락의 주기 정리는 24시간 허용을 건드리지 않는다")
    void disconnectRevokesDayGrantsOnly() {
        connect(OTHER, "other");
        grantDay(scheduledRun(task));
        Task second = task(owner);
        grantDay(scheduledRun(second));
        grants.turnOnPermanent(owner.id(), Instant.now());

        approvals.revokeClosedGrants(Instant.now());
        approvals.revokeClosedConversationGrants(Instant.now());
        grants.turnOffPermanent(owner.id());
        assertThat(grants.active(owner.id(), task.id(), Instant.now())).as("주기 정리 뒤").isTrue();
        grants.turnOnPermanent(owner.id(), Instant.now());

        connectionService.disconnect(new CurrentUser(owner.id(), owner.email(), owner.displayName(), owner.groupId(), owner.role()), OTHER);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM connector_action WHERE grant_scope = 'SCHEDULED_TASK' AND grant_revoked_at IS NULL",
            Integer.class)).as("남은 24시간 허용").isZero();
        assertThat(grants.active(owner.id(), task.id(), Instant.now())).as("영구 허용").isTrue();
        grants.turnOffPermanent(owner.id());
        assertThat(grants.active(owner.id(), task.id(), Instant.now())).isFalse();
        assertThat(grants.active(owner.id(), second.id(), Instant.now())).isFalse();
    }


    @Test
    @DisplayName("허용을 누르는 트랜잭션이 끝나기를 기다린 호출은 승인 줄을 남기지 않고 바로 실행된다")
    void callOverlappingGrantRunsInsteadOfWaiting() throws Exception {
        String session = scheduledRun(task);
        CompletableFuture<ConnectorPolicyAnswer> overlapped = new TransactionTemplate(transactionManager).execute(status -> {
            grants.turnOnPermanent(owner.id(), Instant.now());
            CompletableFuture<ConnectorPolicyAnswer> call = CompletableFuture.supplyAsync(() -> call(session, "trash_notes"));
            // 아직 커밋하지 않아 허용이 보이지 않는 호출이 승인 줄을 저장하려다 사용자 행에서 기다린다
            assertThat(call).as("허용을 켜는 중의 호출").satisfies(it -> {
                Thread.sleep(500);
                assertThat(it).isNotDone();
            });
            return call;
        });

        assertThat(overlapped.get(10, TimeUnit.SECONDS).allowed()).isTrue();
        ConnectorAction action = onlyAction();
        assertThat(action.decision()).isEqualTo(ActionDecision.ALLOWED);
        assertThat(action.status()).isNull();
    }


    @Test
    @DisplayName("가려지는 글이 든 인자여도 예약 작업의 승인 줄은 누를 수 있고, 같은 인자의 보통 승인 줄은 지금처럼 막는다")
    void hiddenArgumentRuleSkipsScheduledRows() {
        callWith(scheduledRun(task), "trash_notes", TOKEN_ARGS);
        ConnectorAction scheduled = onlyAction();
        jdbc.update("UPDATE connector_action SET tool_name = 'label_notes' WHERE id = ?", scheduled.id());
        ConnectorManifest closed = new ConnectorManifest(DEMO, "검사용 메모", "", List.of(), "list_notes", "demo", 2, List.of(
            new ConnectorTool("label_notes", "WRITE", "required", null, Boolean.FALSE)));

        assertThat(ConnectorActionDetails.hiddenArgs(Optional.of(closed), actions.findById(scheduled.id()).orElseThrow())).isFalse();
        jdbc.update("UPDATE connector_action SET scheduled_run_id = NULL, scheduled_task_id = NULL WHERE id = ?", scheduled.id());
        assertThat(ConnectorActionDetails.hiddenArgs(Optional.of(closed), actions.findById(scheduled.id()).orElseThrow())).isTrue();
    }


    private void grantDay(String session) {
        ConnectorPolicyAnswer asked = callWith(session, "trash_notes", "{\"subjects\":[\"먼저 물은 것\"],\"note_ids\":[\"n0\"]}");
        ConnectorAction row = actions.findAll().stream().filter(action -> action.publicId().equals(asked.actionId())).findFirst().orElseThrow();
        assertThat(grants.grantDay(owner.id(), row.id(), Instant.now())).isTrue();
    }


    private static void assertReadOnly(ConnectorPolicyAnswer answer) {
        assertThat(answer.allowed()).isFalse();
        assertThat(answer.actionId()).as("승인 줄").isNull();
        assertThat(answer.message()).contains("이 실행에서는 바깥 서비스에 쓰는 이 도구를 쓸 수 없어 실행하지 않았다.", "follow_up_propose");
    }


    private ConnectorPolicyAnswer call(String session, String tool) {
        return callWith(session, tool, ARGS);
    }


    private ConnectorPolicyAnswer callWith(String session, String tool, String args) {
        return call(session, OPENING, tool, args);
    }


    private ConnectorPolicyAnswer call(String session, ConnectorManifest manifest, String tool, String args) {
        return policy.decide(PROFILE, session, session, newCall(),
            HermesToolName.of(manifest.mcpServer(), tool), tool, args);
    }


    private static String newCall() {
        return "call-" + UUID.randomUUID();
    }


    private ConnectorAction onlyAction() {
        List<ConnectorAction> found = actions.findAll();
        assertThat(found).hasSize(1);
        return found.getFirst();
    }


    private int workLogs() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM work_log WHERE user_id = ?", Integer.class, owner.id());
    }


    private Task task(AppUser user) {
        Task created = Task.create(user.id(), agent.id(), "메모 정리", "광고 메모를 정리해 줘", ConversationMode.NEW_PER_RUN, NotifyPolicy.NEVER);
        created.reschedule(TriggerType.CRON, "0 9 * * *", null, Instant.now());
        created.changeMissedPolicy(MissedPolicy.SKIP);
        return tasks.save(created);
    }


    private TaskRun run(Task target) {
        return runs.save(TaskRun.queued(target.id(), target.ownerUserId(), Instant.now().plus(Duration.ofMinutes(runs.count())), Instant.now()));
    }


    private String scheduledRun(Task target) {
        return scheduledRun(run(target));
    }


    private String scheduledRun(TaskRun run) {
        return viewOnlyRun(run.id());
    }


    /** 예약 작업의 기본 비서 실행을 만들고 루트 session 을 돌려준다. */
    private String viewOnlyRun(Long runId) {
        String session = "fos-" + UUID.randomUUID();
        AgentExecution saved = executions.save(execution(session).fromUnattendedWork(true).viewOnly(true).scheduledRunId(runId).build());
        jdbc.update("UPDATE agent_execution SET unattended = TRUE WHERE id = ?", saved.id());
        return session;
    }


    private AgentExecution.Builder execution(String session) {
        return AgentExecution.builder().userId(owner.id()).agentId(agent.id()).conversationId(conversation.id()).profileName(PROFILE)
            .hermesSessionId(session).costMode(CostMode.SUBSCRIPTION).status(ExecutionStatus.RUNNING).startedAt(Instant.now());
    }


    private AgentExecution executionOf(String session) {
        return executions.findAll().stream().filter(execution -> session.equals(execution.hermesSessionId())).findFirst().orElseThrow();
    }


    private void connect(String connectorId, String server) {
        ConnectorConnection connection = ConnectorConnection.pending(owner.id(), connectorId, Instant.now());
        connection.ready(Instant.now());
        ConnectorBinding binding = ConnectorBinding.pending(agent, connections.save(connection), server, Instant.now());
        binding.ready(Instant.now());
        bindings.save(binding);
    }


    private void catalog(ConnectorManifest... manifests) {
        ConnectorCatalogTimes.expire();
        when(connector.readCatalog()).thenReturn(List.of(manifests));
    }


    private static ConnectorTool tool(String name, String risk, String approval, Boolean outbound, boolean attendedOnly, ConnectorScheduledWrite scheduled) {
        return new ConnectorTool(name, risk, approval, null, Boolean.FALSE, List.of(), null, Map.of(), null, outbound, null, attendedOnly, false, false,
            false, List.of(), scheduled);
    }


    /** 저장소의 {@code connectors/} 아래 선언을 판정이 보는 칸만 읽는다. */
    private static List<ConnectorManifest> shippedManifests() throws Exception {
        JsonMapper json = JsonMapper.builder().build();
        List<ConnectorManifest> manifests = new ArrayList<>();
        try (var files = Files.walk(Path.of("../connectors"), 3)) {
            for (Path file : files.filter(path -> path.getFileName().toString().equals("assistant.json")).sorted().toList()) {
                JsonNode declared = json.readTree(Files.readString(file));
                String id = declared.path("id").asString();
                List<ConnectorTool> tools = new ArrayList<>();
                declared.path("tools").properties().forEach(entry -> tools.add(tool(
                    entry.getKey(),
                    entry.getValue().path("risk").asString(),
                    entry.getValue().path("approval").asString(omittedApproval(entry.getValue())),
                    entry.getValue().has("outbound") ? entry.getValue().path("outbound").asBoolean() : null,
                    entry.getValue().path("attended_only").asBoolean(false),
                    ConnectorScheduledWrite.read(entry.getValue().get("scheduled_write")))));
                manifests.add(new ConnectorManifest(id, id, "", List.of(), declared.path("verify").path("tool").asString(null), "shipped-" + id, 2, tools));
            }
        }
        return manifests;
    }


    /** 승인 방식을 적지 않은 도구에 판정이 받는 가장 느슨한 값을 준다. 그래도 예약 작업에는 열리지 않아야 한다. */
    private static String omittedApproval(JsonNode tool) {
        ToolApproval floor = ToolRisk.valueOf(tool.path("risk").asString()).floor();
        return floor == ToolApproval.NONE && tool.path("outbound").asBoolean(false) ? "required" : floor.name().toLowerCase(Locale.ROOT);
    }


    private void deleteRows() {
        jdbc.update("DELETE FROM connector_action");
        notifications.deleteAll();
        bindings.deleteAll();
        connections.deleteAll();
        jdbc.update("DELETE FROM work_log");
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
        runs.deleteAll();
        tasks.deleteAll();
        agents.deleteAll();
        users.deleteAll();
    }
}

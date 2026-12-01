package com.bifos.assistant.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.connector.connection.application.ConnectorBindingLookup;
import com.bifos.assistant.connector.connection.domain.ConnectionFields;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.ConnectorField;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorScheduledTask;
import com.bifos.assistant.hermes.application.dto.ConnectorTool;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.skill.library.application.SkillService;
import com.bifos.assistant.skill.library.application.dto.SkillList;
import com.bifos.assistant.skill.library.application.dto.SkillListItem;
import com.bifos.assistant.skill.library.application.dto.SkillSource;
import com.bifos.assistant.task.application.TaskRunStarter;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.MissedPolicy;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.infra.TaskRepository;
import com.bifos.assistant.task.infra.TaskRunRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 플러그인이 선언한 정기 작업으로 만든 작업이 발화하면 그 연결의 바인딩으로 맡을 곳을 찾고, 입력 끝에 실행 시각 두 줄을 붙이는지 본다
 * (docs/features/proactive/spending-review/design.md 의 「발화」, fos-accountbook 요청 R40).
 */
@BackendIntegrationTest
class ConnectorTaskFiringTest {

    private static final Duration WAIT_LIMIT = Duration.ofSeconds(10);
    /** Asia/Seoul 2026-12-31 20:00 이다. */
    private static final Instant NOW = Instant.parse("2026-12-31T11:00:00Z");
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final String BOOK = "demo-book";
    private static final String SKILL = "book";
    private static final String KEY = "month-end-review";
    private static final String INSTRUCTION = "지출을 리뷰하고 절감 목표를 제안한다";

    @Autowired
    TaskRunStarter starter;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    HermesToolsetClient toolsets;

    @Autowired
    SkillService skillService;

    @Autowired
    TurnCancellation turns;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    TaskRepository tasks;

    @Autowired
    TaskRunRepository runs;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConnectorConnectionRepository connections;

    @Autowired
    ConnectorBindingRepository bindings;

    /** 공용 검사 설정이 감시 대역으로 바꾼 연결 조회다. 실행 시각 조회 실패를 끼운다. */
    @Autowired
    ConnectorBindingLookup lookup;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AgentExecutionRepository executions;

    private CurrentUser owner;
    private Agent primary;
    private Agent specialist;
    private Task task;


    @BeforeEach
    void setUp() {
        stub().reset();
        stub().willReturn(HermesRunResult.of("run-book", "session", "completed", "리뷰한 답", "model", "provider", TokenUsage.empty()));
        when(toolsets.readEnabled(anyString(), anyString())).thenReturn(List.of("web", "skills", "fos-assistant"));
        declare(true);
        clean();
        String email = "firing-" + UUID.randomUUID() + "@example.com";
        AppUser saved = users.save(AppUser.of(email, email, 1L, UserRole.MEMBER));
        owner = new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
        primary = primaries.make(owner, agent("비서"));
        specialist = agent("가계부 담당");
        withSkill(specialist, true);
        withSkill(primary, false);
        task = Task.fromConnector(owner.id(), primary.id(), BOOK, KEY, "말일 지출 리뷰", INSTRUCTION);
        task.reschedule(TriggerType.CRON, "0 20 L * *", null, SEOUL, NOW);
        task.changeMissedPolicy(MissedPolicy.SKIP);
        tasks.save(task);
    }


    @AfterEach
    void tearDown() {
        runs.findAll().stream().filter(run -> run.status() == TaskRunStatus.RUNNING).forEach(this::awaitFinished);
        clean();
    }


    @Test
    @DisplayName("그 연결이 붙은 전문 에이전트에게 선언한 스킬로 맡기고, 질문 글에는 없는 실행 시각 두 줄을 Hermes 입력 끝에 붙인다")
    void delegatesToBoundSpecialistWithTimeLines() {
        ConnectorConnection connection = connect(Map.of("family", "a"), NOW.minusSeconds(86_400));
        bind(specialist, connection);

        TaskRun first = fire(NOW);

        assertThat(first.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        AgentExecution delegated = executions.findById(first.executionId()).orElseThrow();
        assertThat(delegated.agentId()).isEqualTo(specialist.id());
        assertThat(lastInputTo(specialist)).contains(
            "skill_view(name=\"" + SKILL + "\")", INSTRUCTION,
            "이번 실행 시각: 2026-12-31T20:00:00+09:00", "직전 실행 시각: 없음");
        List<ChatMessage> history = messages.findByConversationIdOrderByIdAsc(first.conversationId());
        assertThat(history).filteredOn(message -> message.role() == MessageRole.USER)
            .extracting(ChatMessage::content).containsExactly(INSTRUCTION);

        Instant later = NOW.plusSeconds(60);
        fire(later);
        assertThat(lastInputTo(specialist)).contains("직전 실행 시각: 2026-12-31T20:00:00+09:00");
    }


    @Test
    @DisplayName("직전 실행 시각은 같은 연결 설정에서 성공한 발화만 쓴다. 실패한 발화는 빼고, 값이 바뀌면(A→B→A 포함) 없음이며, 같은 값의 다시 등록은 끊지 않는다")
    void previousRunFollowsSettingsGeneration() {
        ConnectorConnection connection = connect(Map.of("family", "a"), NOW.minusSeconds(86_400));
        bind(specialist, connection);
        fire(NOW);
        failedRun(NOW.plusSeconds(30));

        fire(NOW.plusSeconds(60));
        assertThat(lastInputTo(specialist)).contains("직전 실행 시각: 2026-12-31T20:00:00+09:00");

        connect(Map.of("family", "b"), NOW.plusSeconds(90));
        fire(NOW.plusSeconds(120));
        assertThat(lastInputTo(specialist)).contains("직전 실행 시각: 없음");
        fire(NOW.plusSeconds(180));
        assertThat(lastInputTo(specialist)).contains("직전 실행 시각: 2026-12-31T20:02:00+09:00");

        connect(Map.of("family", "a"), NOW.plusSeconds(200));
        fire(NOW.plusSeconds(240));
        assertThat(lastInputTo(specialist)).contains("직전 실행 시각: 없음");

        connect(Map.of("family", "a"), NOW.plusSeconds(260));
        fire(NOW.plusSeconds(300));
        assertThat(lastInputTo(specialist)).contains("직전 실행 시각: 2026-12-31T20:04:00+09:00");
    }


    @Test
    @DisplayName("실행 시각을 읽다 실패해도 발화를 FAILED 로 닫고 대화 잠금을 돌려줘, 다음 발화가 기본 대화를 연다")
    void timeLinesFailureClosesRunAndReleasesConversation() {
        ConnectorConnection connection = connect(Map.of("family", "a"), NOW.minusSeconds(86_400));
        bind(specialist, connection);
        doThrow(new IllegalStateException("db down")).when(lookup).settingsChangedAt(owner.id(), BOOK);

        TaskRun failed = fire(NOW);

        assertThat(failed.status()).isEqualTo(TaskRunStatus.FAILED);
        doCallRealMethod().when(lookup).settingsChangedAt(owner.id(), BOOK);
        assertThat(fire(NOW.plusSeconds(60)).status()).isEqualTo(TaskRunStatus.SUCCEEDED);
    }


    @Test
    @DisplayName("기본 비서에만 붙은 연결이어도 그 스킬이 기본 비서에 꺼져 있으면 AGENT_UNAVAILABLE 로 건너뛴다")
    void primaryOnlyConnectionWithoutSkillIsUnavailable() {
        bind(primary, connect(Map.of("family", "a"), NOW.minusSeconds(86_400)));

        TaskRun skipped = fire(NOW);

        assertThat(skipped.status()).isEqualTo(TaskRunStatus.SKIPPED);
        assertThat(skipped.reason()).isEqualTo(TaskRunReason.AGENT_UNAVAILABLE);
    }


    @Test
    @DisplayName("기본 비서에만 붙은 배포 전 연결은 기본 비서의 turn 으로 /<skill> 커맨드를 돌리고 실행 시각을 Hermes 입력에만 붙인다")
    void primaryOnlyConnectionRunsSkillCommand() {
        withSkill(primary, true);
        bind(primary, connect(Map.of("family", "a"), NOW.minusSeconds(86_400)));

        TaskRun ran = fire(NOW.plusSeconds(60));
        assertThat(ran.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(messages.findByConversationIdOrderByIdAsc(ran.conversationId()))
            .filteredOn(message -> message.role() == MessageRole.USER)
            .extracting(ChatMessage::content).containsExactly("/" + SKILL + " " + INSTRUCTION);
        assertThat(lastInputTo(primary))
            .contains("skill_view(name=\"" + SKILL + "\")", "이번 실행 시각: 2026-12-31T20:01:00+09:00");
    }


    @Test
    @DisplayName("붙은 곳이 없으면 AGENT_UNAVAILABLE, 카탈로그를 읽지 못하면 FAILED, 전문 에이전트에 스킬이 꺼져 있으면 FAILED 다")
    void closesWithoutUsableRoute() {
        connect(Map.of("family", "a"), NOW.minusSeconds(86_400));
        TaskRun unbound = fire(NOW);
        assertThat(unbound.status()).isEqualTo(TaskRunStatus.SKIPPED);
        assertThat(unbound.reason()).isEqualTo(TaskRunReason.AGENT_UNAVAILABLE);
        assertThat(unbound.conversationId()).isNull();

        doThrow(new IllegalStateException("catalog down")).when(connector).readCatalog();
        TaskRun unreadable = fire(NOW.plusSeconds(60));
        assertThat(unreadable.status()).isEqualTo(TaskRunStatus.FAILED);
        assertThat(unreadable.reason()).isEqualTo(TaskRunReason.FAILED);

        declare(true);
        bind(specialist, connections.findByUserIdAndConnectorId(owner.id(), BOOK).orElseThrow());
        withSkill(specialist, false);
        assertThat(fire(NOW.plusSeconds(120)).status()).isEqualTo(TaskRunStatus.FAILED);
    }


    @Test
    @DisplayName("카탈로그는 읽었는데 선언이 빠졌으면 보통 작업처럼 기본 비서의 turn 으로 지시를 돌리고 실행 시각을 붙이지 않는다")
    void missingDeclarationRunsAsPlainTask() {
        declare(false);

        TaskRun ran = fire(NOW);

        assertThat(ran.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(lastInputTo(primary)).contains(INSTRUCTION).doesNotContain("이번 실행 시각");
    }


    /** 발화 하나를 열고 끝날 때까지 기다린다. 앞 맡기기의 결과를 전하는 깨우기 turn 이 대화를 쥐고 있으면 다시 연다. */
    private TaskRun fire(Instant at) {
        TaskRun run = runs.save(TaskRun.queued(task.id(), owner.id(), at, at));
        long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
        while (runs.findById(run.id()).orElseThrow().status() == TaskRunStatus.QUEUED && System.nanoTime() < deadline) {
            starter.startQueued(at);
            sleep();
        }
        return awaitFinished(run);
    }


    /** 그 에이전트의 profile 로 간 마지막 Hermes 입력이다. 맡긴 결과를 전하는 깨우기 turn 은 기본 비서의 profile 로 가서 섞이지 않는다. */
    private String lastInputTo(Agent agent) {
        return stub().received().stream()
            .filter(command -> agent.hermesProfile().equals(command.profileName()))
            .reduce((first, second) -> second)
            .orElseThrow()
            .input();
    }


    private static void sleep() {
        try {
            Thread.sleep(20);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }


    private void failedRun(Instant at) {
        TaskRun run = TaskRun.queued(task.id(), owner.id(), at, at);
        run.start(at);
        run.fail(TaskRunReason.FAILED, at);
        runs.save(run);
    }


    private void declare(boolean withTask) {
        List<ConnectorScheduledTask> declared = withTask
            ? List.of(new ConnectorScheduledTask(KEY, "말일 지출 리뷰", INSTRUCTION, "0 20 L * *", SKILL))
            : List.of();
        ConnectorManifest manifest = new ConnectorManifest(BOOK, "검사용 가계부", "",
            List.of(new ConnectorField("token", "BOOK_TOKEN", "토큰", "", true, true, null, null)), "check", "book", 2,
            List.of(new ConnectorTool("check", "READ", "none", null, null)), List.of(SKILL), null, false, false, null,
            null, null, null, null, null, null, null, List.of(), declared);
        doReturn(List.of(manifest)).when(connector).readCatalog();
    }


    private ConnectorConnection connect(Map<String, String> values, Instant at) {
        ConnectorConnection connection = connections.findByUserIdAndConnectorId(owner.id(), BOOK)
            .orElseGet(() -> ConnectorConnection.pending(owner.id(), BOOK, at));
        connection.connected(new ConnectionFields(values, Map.of()), at);
        return connections.save(connection);
    }


    private void bind(Agent agent, ConnectorConnection connection) {
        ConnectorBinding binding = ConnectorBinding.pending(agent, connection, "book", NOW);
        binding.ready(NOW);
        bindings.save(binding);
    }


    private void withSkill(Agent agent, boolean enabled) {
        List<SkillListItem> items = enabled ? List.of(new SkillListItem(SKILL, "", SkillSource.UPLOADED, true, null)) : List.of();
        doReturn(new SkillList(items, false, true, 30))
            .when(skillService)
            .commandList(argThat(found -> found != null && agent.code().equals(found.code())));
    }


    private Agent agent(String name) {
        String code = "fire-" + UUID.randomUUID().toString().substring(0, 8);
        return agents.save(Agent.of(code, name, code, "http://agent-runtime.test/p/" + code, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, owner.id()));
    }


    private TaskRun awaitFinished(TaskRun run) {
        long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
        while (true) {
            TaskRun current = runs.findById(run.id()).orElseThrow();
            boolean open = current.status() == TaskRunStatus.QUEUED || current.status() == TaskRunStatus.RUNNING;
            boolean turnOpen = current.conversationId() != null && turns.markOf(current.conversationId()).running();
            if (!open && !turnOpen) {
                return current;
            }
            if (System.nanoTime() > deadline) {
                fail("발화 %d 가 %s 안에 끝나지 않았다. 상태 %s", run.id(), WAIT_LIMIT, current.status());
            }
            sleep();
        }
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    private void clean() {
        runs.deleteAll();
        tasks.deleteAll();
        bindings.deleteAll();
        connections.deleteAll();
    }
}

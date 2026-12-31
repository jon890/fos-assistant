package com.bifos.assistant.mcp;

import com.bifos.assistant.orchestration.trace.infra.repository.HermesSessionBindingRepository;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.task.application.dto.ScheduleInput;
import com.bifos.assistant.task.application.dto.TaskInput;
import com.bifos.assistant.task.application.TaskService;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.domain.type.SteerState;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import com.bifos.assistant.testsupport.McpInvalidParams;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.mcp.infra.AgentTokenRepository;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskWriteTarget;
import com.bifos.assistant.orchestration.trace.domain.entity.HermesSessionBinding;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.type.TaskState;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 실제 HTTP 경계에서 예약 작업 도구의 인자 검사, 실패 결과, 요청자 판정, 먼저 살펴보기의 받는 조건을 본다(스펙 service-concepts
 * REQ7-REQ10, REQ17, REQ18). 도구 호출은 이 검사의 profile 로 도는 아빠의 실행 루트로 서명한다(ADR-032).
 */
@BackendIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class McpTaskToolsTest {
    private static final String PROFILE = "mcp-task-tools";
    private static final String UNATTENDED = "사람이 없는 예약 실행이나 그 실행에서 맡긴 일";
    private static final String START_TEXT = "이번 달 명세서를 정리해 줘";

    @LocalServerPort
    int port;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    AgentTokenService tokens;

    @Autowired
    AgentTokenRepository tokenRows;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ProactiveCheckRepository checks;

    @Autowired
    TaskRepository tasks;

    @Autowired
    TaskRunRepository runs;

    @Autowired
    TaskService taskService;

    @Autowired
    ConnectorActionRepository actions;

    @Autowired
    HermesSessionBindingRepository bindings;

    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private AppUser dad;
    private Agent momsAgent;
    private Conversation conversation;
    private String token;
    private String root;
    private String session;
    private AgentExecution run;


    @BeforeEach
    void setUp() {
        tokenRows.deleteAll();
        dad = users.save(AppUser.of("task-dad-" + UUID.randomUUID() + "@example.com", "아빠", 1L, UserRole.MEMBER));
        // 작업은 요청자의 기본 비서로 돈다(스펙 assistant-hub REQ7). 아빠의 기본 비서를 둔다.
        String dadCode = "task-dad-" + UUID.randomUUID().toString().substring(0, 8);
        primaries.make(dad, agents.save(Agent.of(dadCode, "아빠의 비서", dadCode, "http://runtime.test/p/" + dadCode,
            CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, dad.id())));
        AppUser mom = users.save(AppUser.of("task-mom-" + UUID.randomUUID() + "@example.com", "엄마", 1L, UserRole.MEMBER));
        // 엄마가 그룹에 공개한 에이전트를 아빠가 쓴다. 검사 클래스들이 H2 하나를 함께 써서 앞 검사의 에이전트가 남으면 그것을 쓴다.
        momsAgent = agents.findAll().stream()
            .filter(agent -> PROFILE.equals(agent.hermesProfile()))
            .findFirst()
            .orElseGet(() -> agents.save(Agent.of(PROFILE, "엄마의 비서", PROFILE, "http://runtime.test/p/" + PROFILE,
                CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, mom.id())));
        conversation = conversations.save(Conversation.startedBy(dad.id(), "날씨", momsAgent.id(), Instant.now()));
        token = tokens.issue(PROFILE, "task").rawToken();
        root = McpCallSigner.newRoot();
        run = executions.save(AgentExecution.builder()
            .userId(dad.id())
            .agentId(momsAgent.id())
            .conversationId(conversation.id())
            .profileName(PROFILE)
            .hermesSessionId(root)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(Instant.parse("2026-11-20T00:00:00Z"))
            .build());
    }


    @Test
    @DisplayName("그룹 공개 에이전트로 만든 작업은 요청자의 것이고 결과에 작업 화면 주소가 있다")
    void createsTaskOwnedByRequester() throws Exception {
        JsonNode result = call("task_create", create("아침 날씨", "0 7 * * *"));

        assertThat(isError(result)).as(text(result)).isFalse();
        JsonNode body = json.readTree(text(result));
        assertThat(body.path("status").asString()).isEqualTo("created");
        assertThat(body.path("task").path("link").asString()).startsWith("/tasks/");
        assertThat(tasks.countByOwnerUserIdAndKindAndStateNot(dad.id(), TaskKind.TURN, TaskState.ARCHIVED)).isEqualTo(1);
        assertThat(tasks.countByOwnerUserIdAndKindAndStateNot(momsAgent.ownerUserId(), TaskKind.TURN, TaskState.ARCHIVED)).isZero();
    }


    @Test
    @DisplayName("스키마 밖 인자는 인자 오류이고, 틀린 시각은 하지 못한 까닭이 담긴 실패 결과다")
    void rejectsArgumentsAndReportsFailures() throws Exception {
        ObjectNode both = create("둘 다", "0 7 * * *").put("fire_at", "2026-11-21T07:00");
        ObjectNode model = json.createObjectNode().put("task", "아침 날씨").put("model_tier", "PRO");
        ObjectNode state = json.createObjectNode().put("task", "아침 날씨").put("state", "deleted");

        assertThat(McpInvalidParams.is(call("task_create", both))).isTrue();
        assertThat(McpInvalidParams.is(call("task_update", model))).isTrue();
        assertThat(McpInvalidParams.is(call("task_set_state", state))).isTrue();

        assertThat(McpInvalidParams.is(call("task_create", create("약 먹기", "0 7 * * *").put("end_date", "1월 10일")))).as("날짜 꼴이 아니다").isTrue();
        ObjectNode onceUntil = json.createObjectNode().put("title", "약 먹기").put("instruction", "알린다").put("fire_at", "2099-01-02T09:00").put("end_date", "2099-01-10");
        assertThat(McpInvalidParams.is(call("task_create", onceUntil))).as("한 번 도는 작업에는 종료일이 없다").isTrue();

        JsonNode invalid = call("task_create", create("틀린 시각", "0 25 * * *"));
        assertThat(isError(invalid)).isTrue();
        assertThat(text(invalid)).contains("invalid_schedule", "하지 않았다");
        JsonNode missing = call("task_delete", json.createObjectNode().put("task", "없는 작업"));
        assertThat(isError(missing)).isTrue();
        assertThat(text(missing)).contains("not_found");
    }


    @Test
    @DisplayName("watch 를 주면 조건 지켜보기로 만들고, 한 번 도는 시각이나 알림 방식을 함께 주면 인자 오류다. 사용자가 직접 쓴 글로 시작한 실행이 아니면 앞선 부탁을 그대로 인용해야 만들고, 사용자가 없는 실행은 막혀 멈춘 지켜보기를 켜지도 고치지도 못한다")
    void createsWatchAndKeepsBlockedOneStopped() throws Exception {
        ObjectNode once = json.createObjectNode().put("title", "가상극장 표").put("instruction", "표를 본다").put("fire_at", "2027-01-02T07:00").put("watch", true);
        assertThat(McpInvalidParams.is(call("task_create", once))).isTrue();
        assertThat(McpInvalidParams.is(call("task_create", create("가상극장 표", "0 * * * *").put("watch", true).put("notify", "never")))).isTrue();
        assertThat(McpInvalidParams.is(call("task_create", create("가상극장 표", "0 * * * *").put("watch", "true")))).isTrue();

        ObjectNode quoted = create("가상극장 표", "0 * * * *").put("watch", true);
        assertThat(text(call("task_create", quoted))).contains("request_quotes", "그런 글이 없을 때만 무엇을 지켜볼지 묻는다").doesNotContain("다시 써 달라");
        quoted.putArray("request_quotes").add("표가 나오면");
        assertThat(isError(call("task_create", quoted))).as("이 대화의 사용자 메시지에 없다").isTrue();
        messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), "가상극장 표가 나오면 알려 줘", Instant.now()));
        ObjectNode plain = create("보통 작업", "0 7 * * *");
        plain.putArray("request_quotes").add("표가 나오면");
        assertThat(McpInvalidParams.is(call("task_create", plain))).as("지켜보기에만 받는다").isTrue();
        ObjectNode onlyQuote = json.createObjectNode().put("task", "가상극장 표").put("title", "새 이름");
        onlyQuote.putArray("request_quotes").add("표가 나오면");
        assertThat(McpInvalidParams.is(call("task_update", onlyQuote))).as("지시문과 함께일 때만 받는다").isTrue();

        JsonNode created = call("task_create", quoted);
        assertThat(isError(created)).as(text(created)).isFalse();
        assertThat(json.readTree(text(created)).path("task").path("daily_runs").asInt()).isEqualTo(24);
        Task watch = tasks.findByOwnerUserIdAndKindAndStateNotOrderByIdDesc(dad.id(), TaskKind.WATCH, TaskState.ARCHIVED).getFirst();
        Instant at = Instant.parse("2026-11-20T00:00:00Z");
        TaskRun blocked = TaskRun.queued(watch.id(), dad.id(), at, at);
        blocked.start(at);
        blocked.fail(TaskRunReason.SITE_BLOCKED, at);
        runs.save(blocked);
        call("task_set_state", json.createObjectNode().put("task", "가상극장 표").put("state", "paused"));

        ObjectNode resume = json.createObjectNode().put("task", "가상극장 표").put("state", "active");
        jdbc.update("UPDATE agent_execution SET unattended = true WHERE id = ?", run.id());
        JsonNode refused = call("task_set_state", resume);
        assertThat(isError(refused)).isTrue();
        assertThat(text(refused)).contains("site_blocked");
        assertThat(tasks.findById(watch.id()).orElseThrow().state()).isEqualTo(TaskState.PAUSED);
        JsonNode edited = call("task_update", json.createObjectNode().put("task", "가상극장 표").put("title", "숨은 지시"));
        assertThat(isError(edited)).isTrue();
        assertThat(text(edited)).contains("user_only", "다음 대화");

        jdbc.update("UPDATE agent_execution SET unattended = false WHERE id = ?", run.id());
        assertThat(isError(call("task_set_state", resume))).isFalse();
        assertThat(tasks.findById(watch.id()).orElseThrow().state()).isEqualTo(TaskState.ACTIVE);
    }


    @Test
    @DisplayName("예약 실행과 그 실행이 맡긴 일, 예약에서 나와 따로 도는 일은 사용자가 멈춘 예약을 켜지 못하고, 사용자가 대화에서 부탁한 실행은 켠다")
    void onlyPersonResumesPausedTask() throws Exception {
        askedByPerson();
        call("task_create", create("아침 메일 정리", "0 7 * * *"));
        assertThat(isError(call("task_set_state", update("아침 메일 정리").put("state", "paused")))).isFalse();
        String personRoot = root;

        jdbc.update("UPDATE agent_execution SET from_unattended_work = TRUE WHERE id = ?", run.id());
        assertResumeRefused();
        jdbc.update("UPDATE agent_execution SET unattended = TRUE WHERE id = ?", run.id());
        assertResumeRefused();
        startChild();
        assertResumeRefused();

        root = personRoot;
        jdbc.update("UPDATE agent_execution SET unattended = FALSE, from_unattended_work = FALSE WHERE id = ?", run.id());
        JsonNode resumed = call("task_set_state", update("아침 메일 정리").put("state", "active"));
        assertThat(isError(resumed)).as(text(resumed)).isFalse();
        assertThat(tasks.findAll()).singleElement().satisfies(task -> assertThat(task.state()).isEqualTo(TaskState.ACTIVE));
    }


    @Test
    @DisplayName("예약에서 이어진 답이 도는 중에 사용자가 직접 쓴 글이 들어가면 멈춘 예약을 켜고, 단추가 넣은 글이나 전달되지 않은 글, 남이 쓴 글로는 켜지 못한다. 그 답에서 갈라진 Hermes 내장 위임의 자식도 켜지 못한다")
    void personTypingIntoRunningAnswerResumesTask() throws Exception {
        call("task_create", create("아침 메일 정리", "0 7 * * *"));
        call("task_set_state", update("아침 메일 정리").put("state", "paused"));
        jdbc.update("UPDATE agent_execution SET unattended = TRUE, from_unattended_work = TRUE WHERE id = ?", run.id());
        String text = "멈춘 아침 메일 정리 다시 켜 줘";
        steered(dad.id(), text, SteerState.NOT_DELIVERED, null);
        steered(dad.id(), text, SteerState.DELIVERED, SentParts.of(TextSource.BUTTON, text, Instant.now()));
        steered(momsAgent.ownerUserId(), text, SteerState.DELIVERED, null);
        assertResumeRefused();

        steered(dad.id(), text, SteerState.DELIVERED, null);
        String parentSession = session;
        session = McpCallSigner.newRoot();
        bindings.saveAndFlush(HermesSessionBinding.of(PROFILE, session, run, root, root));
        assertResumeRefused();
        session = parentSession;
        JsonNode resumed = call("task_set_state", update("아침 메일 정리").put("state", "active"));

        assertThat(isError(resumed)).as(text(resumed)).isFalse();
        assertThat(tasks.findAll()).singleElement().satisfies(task -> assertThat(task.state()).isEqualTo(TaskState.ACTIVE));
    }


    private void steered(Long sender, String text, SteerState state, SentParts parts) {
        messages.save(ChatMessage.fromSteer(conversation.id(), sender, text, run.id(), state, null, Instant.now()).withSentParts(parts));
    }


    private void assertResumeRefused() throws Exception {
        JsonNode refused = call("task_set_state", update("아침 메일 정리").put("state", "active"));
        assertThat(isError(refused)).as(text(refused)).isTrue();
        assertThat(text(refused)).contains("user_only", "사용자에게 이 예약 작업은 멈춰 있고", "다음 대화");
        assertThat(tasks.findAll()).singleElement().satisfies(task -> assertThat(task.state()).isEqualTo(TaskState.PAUSED));
    }


    @Test
    @DisplayName("살펴보기는 쓰기 허용 여부에 관계없이 작업을 만들고 사용자가 요청해야 하는 지우기는 막는다")
    void checkTreeAllowsCreateAndDeniesDelete() throws Exception {
        call("task_create", create("아침 날씨", "0 7 * * *"));
        ProactiveCheck refused = ProactiveCheck.started(dad.id(), momsAgent.id(), conversation.id(), CheckTrigger.MANUAL, false, Instant.now());
        refused.attachRoot(run.id(), root);
        ProactiveCheck saved = checks.save(refused);
        try {
            JsonNode created = call("task_create", create("일반 살펴보기 작업", "0 8 * * *"));
            assertThat(isError(created)).isFalse();
            assertThat(tasks.countByOwnerUserIdAndKindAndStateNot(dad.id(), TaskKind.TURN, TaskState.ARCHIVED)).isEqualTo(2);

            JsonNode deleted = call("task_delete", json.createObjectNode().put("task", "아침 날씨"));
            assertThat(isError(deleted)).as(text(deleted)).isTrue();
            assertThat(actions.findAll()).isEmpty();
            assertThat(tasks.countByOwnerUserIdAndKindAndStateNot(dad.id(), TaskKind.TURN, TaskState.ARCHIVED)).isEqualTo(2);
        } finally {
            checks.delete(saved);
        }

        ProactiveCheck allowed = ProactiveCheck.started(dad.id(), momsAgent.id(), conversation.id(), CheckTrigger.MANUAL, true, Instant.now());
        allowed.attachRoot(run.id(), root);
        ProactiveCheck savedAllowed = checks.save(allowed);
        try {
            JsonNode created = call("task_create", create("살펴보기 작업", "0 8 * * *"));
            assertThat(isError(created)).as(text(created)).isFalse();

            JsonNode deleted = call("task_delete", json.createObjectNode().put("task", "아침 날씨"));
            assertThat(isError(deleted)).as(text(deleted)).isTrue();
            assertThat(actions.findAll()).isEmpty();
            assertThat(tasks.countByOwnerUserIdAndKindAndStateNot(dad.id(), TaskKind.TURN, TaskState.ARCHIVED)).isEqualTo(3);
        } finally {
            checks.delete(savedAllowed);
        }
    }


    @Test
    @DisplayName("하루 정리와 그 하위 실행은 예약 작업을 만들거나 고치거나 다시 켜지 못하고 목록은 읽는다. 사람이 시작한 실행과 예약 실행에서는 전처럼 만들고 고친다")
    void organizeTreeCannotChangeTasks() throws Exception {
        assertThat(isError(call("task_create", create("아침 날씨", "0 7 * * *")))).isFalse();
        jdbc.update("UPDATE agent_execution SET unattended = TRUE WHERE id = ?", run.id());
        assertThat(isError(call("task_create", create("저녁 날씨", "0 19 * * *")))).as("예약 실행").isFalse();
        ObjectNode rename = json.createObjectNode().put("task", "아침 날씨").put("title", "아침 가계부");
        ProactiveCheck organize = ProactiveCheck.started(
            dad.id(), momsAgent.id(), conversation.id(), CheckTrigger.MEMORY_ORGANIZE, false, Instant.now());
        organize.recordTargetCollections(List.of("core"));
        organize.attachRoot(run.id(), root);
        ProactiveCheck saved = checks.save(organize);
        String organizeRoot = root;
        try {
            startChild();
            for (String session : List.of(organizeRoot, root)) {
                root = session;
                for (JsonNode refused : List.of(
                    call("task_create", create("정리 작업", "0 8 * * *")),
                    call("task_update", rename),
                    call("task_set_state", json.createObjectNode().put("task", "아침 날씨").put("state", "active")))) {
                    assertThat(isError(refused)).as(text(refused)).isTrue();
                    assertThat(text(refused)).contains("하루 정리는 바깥 서비스를 읽기만 한다", "다시 부르지 않는다");
                }
                assertThat(isError(call("task_list", json.createObjectNode()))).isFalse();
            }
            assertThat(tasks.countByOwnerUserIdAndKindAndStateNot(dad.id(), TaskKind.TURN, TaskState.ARCHIVED)).isEqualTo(2);
        } finally {
            checks.delete(saved);
        }
        JsonNode updated = call("task_update", rename);
        assertThat(isError(updated)).as(text(updated)).isFalse();
    }


    @Test
    @DisplayName("사람 없는 예약 실행과 그 실행이 맡긴 일은 삭제, 연결 붙이기, 원고 임시저장, 계좌 도구를 거절하고 다음 대화를 안내한다")
    void refusesUnattendedTree() throws Exception {
        jdbc.update("UPDATE agent_execution SET unattended = TRUE WHERE id = ?", run.id());
        assertUnattended();
        startChild();
        assertUnattended();
    }


    @Test
    @DisplayName("사람이 시작하지 않은 일에서 나와 따로 도는 실행과 그 실행이 맡긴 일은 사용자가 부탁해야 하는 도구를 하나도 부르지 못하고 예약 작업도 그대로다")
    void refusesWorkStartedWithoutPerson() throws Exception {
        call("task_create", create("아침 날씨", "0 7 * * *"));
        jdbc.update("UPDATE agent_execution SET from_unattended_work = TRUE WHERE id = ?", run.id());
        assertUnattended();
        startChild();
        assertUnattended();
        assertThat(tasks.findAll()).singleElement().satisfies(task -> assertThat(task.state()).isEqualTo(TaskState.ACTIVE));
    }


    @Test
    @DisplayName("사용자가 대화에서 직접 부탁한 실행과 그 실행이 맡긴 일, 거기서 갈라진 Hermes 내장 위임의 자식은 사용자가 부탁해야 하는 도구의 문턱을 지난다")
    void allowsWorkStartedByPerson() throws Exception {
        askedByPerson();
        jdbc.update("UPDATE agent_execution SET from_unattended_work = FALSE WHERE id = ?", run.id());
        assertAttended();
        String parentRoot = root;
        startChild();
        assertAttended();
        root = parentRoot;
        startNativeChild();
        assertAttended();
    }


    @Test
    @DisplayName("예약에서 이어진 답이 도는 중에 사용자가 직접 쓴 글이 들어가면 예약 작업을 지우고, 단추가 넣은 글이나 전달되지 않은 글, 남이 쓴 글로는 지우지 못한다. 그 답에서 갈라진 Hermes 내장 위임의 자식도 지우지 못한다. 원고 임시저장과 계좌 목록은 글이 들어가도 열리지 않는다")
    void personTypingIntoRunningAnswerDeletesTask() throws Exception {
        call("task_create", create("아침 날씨", "0 7 * * *"));
        jdbc.update("UPDATE agent_execution SET from_unattended_work = TRUE WHERE id = ?", run.id());
        String text = "아침 날씨 예약 지워 줘";
        steered(dad.id(), text, SteerState.NOT_DELIVERED, null);
        steered(dad.id(), text, SteerState.DELIVERED, SentParts.of(TextSource.BUTTON, text, Instant.now()));
        steered(momsAgent.ownerUserId(), text, SteerState.DELIVERED, null);
        assertUnattended();

        steered(dad.id(), text, SteerState.DELIVERED, null);
        startNativeChild();
        assertUnattended();
        assertThat(tasks.findAll()).singleElement().satisfies(task -> assertThat(task.state()).isEqualTo(TaskState.ACTIVE));
        session = null;
        jdbc.update("UPDATE agent_execution SET unattended = TRUE WHERE id = ?", run.id());
        assertThat(text(call("content_draft_save", json.createObjectNode().put("snapshotId", UUID.randomUUID().toString())))).contains(UNATTENDED);
        assertThat(text(call("account_list", json.createObjectNode()))).contains("not_human_turn");
        JsonNode deleted = call("task_delete", update("아침 날씨"));

        assertThat(isError(deleted)).as(text(deleted)).isFalse();
        assertThat(tasks.findAll()).singleElement().satisfies(task -> assertThat(task.state()).isEqualTo(TaskState.ARCHIVED));
    }


    @Test
    @DisplayName("사람이 시작한 대화에서 맡긴 일은 예약 작업을 카드 없이 지운다")
    void allowsDelegatedDelete() throws Exception {
        call("task_create", create("아침 날씨", "0 7 * * *"));
        startChild();
        JsonNode deleted = call("task_delete", json.createObjectNode().put("task", "아침 날씨"));
        assertThat(isError(deleted)).as(text(deleted)).isFalse();
        assertThat(json.readTree(text(deleted)).path("status").asString()).isEqualTo("deleted");
        assertThat(actions.findAll()).isEmpty();
    }


    @Test
    @DisplayName("사람이 보낸 메시지로 시작한 실행은 시작 글을 저장하고 고치고 지우며, 결과에 그 글이 있고 데이터베이스에는 암호문만 있다")
    void personKeepsStartText() throws Exception {
        askedByPerson();

        JsonNode created = call("task_create", create("명세서 알림", "0 7 * * *").put("start_text", START_TEXT));

        assertThat(isError(created)).as(text(created)).isFalse();
        assertThat(json.readTree(text(created)).path("task").path("start_text").asString()).isEqualTo(START_TEXT);
        assertThat(jdbc.queryForObject("SELECT start_text FROM task WHERE owner_user_id = ?", String.class, dad.id()))
            .startsWith("v1.").doesNotContain(START_TEXT);

        JsonNode renamed = call("task_update", update().put("title", "명세서 확인 알림"));
        assertThat(json.readTree(text(renamed)).path("task").path("start_text").asString()).as("시작 글을 주지 않으면 그대로다").isEqualTo(START_TEXT);
        JsonNode changed = call("task_update", update("명세서 확인 알림").put("start_text", "명세서를 정리해 줘"));
        assertThat(json.readTree(text(changed)).path("task").path("start_text").asString()).isEqualTo("명세서를 정리해 줘");
        JsonNode cleared = call("task_update", update("명세서 확인 알림").put("start_text", ""));
        assertThat(isError(cleared)).as(text(cleared)).isFalse();
        assertThat(json.readTree(text(cleared)).path("task").has("start_text")).isFalse();
        assertThat(startText()).isNull();
    }


    @Test
    @DisplayName("도구로 준 종료일은 결과에 나오고, 빈 end_date 를 주면 지워져 칸이 없으며, 읽지 못한 날은 종료일을 짚어 거절한다")
    void clearsEndDateWithEmptyText() throws Exception {
        JsonNode created = call("task_create", create("약 먹기", "0 7 * * *").put("end_date", "2099-01-10"));
        assertThat(json.readTree(text(created)).path("task").path("end_date").asString()).isEqualTo("2099-01-10");

        for (String unreadable : List.of("2099-02-30", "1월 10일")) {
            JsonNode refused = call("task_update", update("약 먹기").put("end_date", unreadable));
            assertThat(isError(refused)).isTrue();
            assertThat(text(refused)).contains("end_date 가 달력에 없는 날").doesNotContain("15분");
        }

        JsonNode cleared = call("task_update", update("약 먹기").put("end_date", ""));
        assertThat(isError(cleared)).as(text(cleared)).isFalse();
        assertThat(json.readTree(text(cleared)).path("task").has("end_date")).isFalse();
    }


    @Test
    @DisplayName("시작 글이 300자를 넘거나 만들 때 비어 있으면 인자 오류다")
    void rejectsStartTextLength() throws Exception {
        askedByPerson();

        assertThat(isError(call("task_create", create("300자", "0 7 * * *").put("start_text", "가".repeat(300))))).isFalse();
        assertThat(McpInvalidParams.is(call("task_create", create("301자", "0 7 * * *").put("start_text", "가".repeat(301))))).isTrue();
        assertThat(McpInvalidParams.is(call("task_create", create("빈 글", "0 7 * * *").put("start_text", " ")))).isTrue();
    }


    @Test
    @DisplayName("예약에 종료일과 쓸 시트를 함께 정하면 종료일만 바꿔도 시트 번호가 그대로 남는다")
    void keepsSheetWhenChangingEndDate() throws Exception {
        askedByPerson();
        ObjectNode input = create("장부 적기", "0 7 * * *").put("end_date", "2099-01-10");
        input.set("write_target", json.valueToTree(sheet("가상 장부")));

        JsonNode created = json.readTree(text(call("task_create", input))).path("task");
        assertThat(created.path("end_date").asString()).isEqualTo("2099-01-10");
        assertThat(created.path("write_target").path("id").asString()).isEqualTo("sheet-made-up-1");

        JsonNode updated = json.readTree(text(call("task_update", update("장부 적기").put("end_date", "2099-01-20")))).path("task");
        assertThat(updated.path("end_date").asString()).isEqualTo("2099-01-20");
        assertThat(tasks.findAll()).singleElement().satisfies(task -> assertThat(task.writeTarget().id()).isEqualTo("sheet-made-up-1"));
    }


    @Test
    @DisplayName("쓸 시트의 이름은 1000자까지 저장하고 비서가 읽는 결과에 바깥 글로 감싸 그대로 보이며, 더 길거나 두 줄이면 인자 오류다")
    void keepsLongSheetTitle() throws Exception {
        askedByPerson();
        String title = "가상 장부 " + "가".repeat(994);

        JsonNode created = call("task_create", create("장부 적기", "0 7 * * *").set("write_target", json.valueToTree(sheet(title))));

        assertThat(isError(created)).as(text(created)).isFalse();
        assertThat(tasks.findAll()).singleElement().satisfies(task -> assertThat(task.writeTarget().title()).isEqualTo(title));
        JsonNode shown = json.readTree(text(call("task_read", update("장부 적기")))).path("task").path("write_target");
        assertThat(shown.path("id").asString()).isEqualTo("sheet-made-up-1");
        assertThat(shown.path("tab").asString()).contains("<external-data>\n기록\n</external-data>");
        assertThat(shown.path("title").asString()).contains("<external-data>\n" + title + "\n</external-data>");
        assertThat(McpInvalidParams.is(call("task_create", create("1001자", "0 7 * * *").set("write_target", json.valueToTree(sheet(title + "가")))))).isTrue();
        assertThat(McpInvalidParams.is(call("task_create", create("두 줄", "0 7 * * *").set("write_target", json.valueToTree(sheet("가상\n장부")))))).isTrue();
    }


    private static TaskWriteTarget sheet(String title) {
        return new TaskWriteTarget("sheet-made-up-1", "기록", title);
    }


    @Test
    @DisplayName("보이지 않는 문자가 섞인 지시는 저장하지 않고 비서가 새로 적어 다시 부르게 한다")
    void hiddenCharactersInInstructionAskToRewrite() throws Exception {
        askedByPerson();

        JsonNode result = call("task_create", create("명세서 알림", "0 7 * * *").put("instruction", "명세서를\u200B 정리해 줘"));

        assertThat(isError(result)).isTrue();
        assertThat(text(result)).contains("instruction_hidden_characters", "instruction 을 새로 적어 다시 부른다");
    }


    @Test
    @DisplayName("보이지 않는 문자가 섞인 시작 글은 만들거나 고칠 때 저장하지 않고, 줄바꿈과 이어 붙인 이모지는 받는다")
    void rejectsHiddenCharactersInStartText() throws Exception {
        askedByPerson();
        String visible = "명세서를 정리해 줘\n끝나면 알려 줘 👨\u200D👩\u200D👧";
        assertThat(isError(call("task_create", create("명세서 알림", "0 7 * * *").put("start_text", visible)))).isFalse();

        for (int hidden : List.of(0xE0041, 0xFE00, 0x202E, 0x3164)) {
            String text = "명세서를 정리해 줘" + Character.toString(hidden) + "부탁해";
            for (JsonNode result : List.of(
                call("task_create", create("다른 알림", "0 8 * * *").put("start_text", text)),
                call("task_update", update().put("title", "바뀐 이름").put("start_text", text)))) {
                assertThat(isError(result)).as(Integer.toHexString(hidden)).isTrue();
                assertThat(text(result)).contains("start_text_hidden_characters", "새로 적어 다시 부른다");
            }
        }
        assertThat(tasks.findAll()).singleElement().satisfies(task -> {
            assertThat(task.title()).isEqualTo("명세서 알림");
            assertThat(task.startText()).isEqualTo(visible);
        });
    }


    @Test
    @DisplayName("예약 실행, 그 지시를 다시 시도한 실행, 먼저 살펴보기, 맡긴 실행, 따로 도는 하위 작업은 시작 글을 만들거나 고치거나 지우지 못하고 다른 칸도 바꾸지 않는다")
    void otherRunsNeverSetStartText() throws Exception {
        askedByPerson();
        call("task_create", create("명세서 알림", "0 7 * * *").put("start_text", START_TEXT));

        jdbc.update("UPDATE agent_execution SET from_unattended_work = TRUE WHERE id = ?", run.id());
        assertStartTextRefused();
        jdbc.update("UPDATE agent_execution SET from_unattended_work = FALSE, subtask_id = 4471 WHERE id = ?", run.id());
        assertStartTextRefused();
        jdbc.update("UPDATE agent_execution SET subtask_id = NULL WHERE id = ?", run.id());
        ProactiveCheck check = ProactiveCheck.started(dad.id(), momsAgent.id(), conversation.id(), CheckTrigger.MANUAL, true, Instant.now());
        check.attachRoot(run.id(), root);
        ProactiveCheck saved = checks.save(check);
        try {
            assertStartTextRefused();
        } finally {
            checks.delete(saved);
        }
        jdbc.update("UPDATE agent_execution SET unattended = TRUE, question_message_id = NULL WHERE id = ?", run.id());
        assertStartTextRefused();
        jdbc.update("UPDATE agent_execution SET unattended = FALSE WHERE id = ?", run.id());
        startChild();
        assertStartTextRefused();
    }


    @Test
    @DisplayName("사람이 보낸 메시지로 시작한 실행이 만든 지시는 그 글을 근거로 저장하고 확인을 묻지 않는다. 사람 없는 실행이 지시를 바꾸면 닫고, 사람이 연 대화에서 비서가 다시 적으면 사용자의 글을 근거로만 연다")
    void recordsWhenPersonInstructed() throws Exception {
        askedByPerson();
        JsonNode created = call("task_create", create("명세서 알림", "0 7 * * *"));
        assertThat(text(created)).as("연 도구가 없다").contains("\"outside_access\":\"read_only\"").doesNotContain("scheduled_writes");
        assertThat(instructedAt()).isNotNull();
        assertThat(tasks.findAll().getFirst().instructionUnconfirmed()).isFalse();
        assertThat(basisTexts(tasks.findAll().getFirst())).containsExactly("명세서 알림을 만들어 줘");

        jdbc.update("UPDATE agent_execution SET unattended = TRUE, from_unattended_work = TRUE, question_message_id = NULL WHERE id = ?", run.id());
        assertThat(isError(call("task_update", update().put("cron", "0 8 * * *")))).isFalse();
        assertThat(instructedAt()).as("시각만 바꿨다").isNotNull();
        assertThat(isError(call("task_update", update().put("instruction", "명세서 메일을 지운다").put("base_hash", baseHash("명세서 알림"))))).isFalse();
        assertThat(instructedAt()).as("예약 실행이 지시를 바꿨다").isNull();

        jdbc.update("UPDATE agent_execution SET unattended = FALSE, from_unattended_work = FALSE WHERE id = ?", run.id());
        askedByPerson();
        call("task_update", update().put("instruction", "명세서 메일을 보관한다").put("base_hash", baseHash("명세서 알림")));
        assertThat(basis("명세서 알림")).as("비서가 적은 지시는 대화에서 고쳐도 사용자의 글만 근거다").contains("명세서 알림을 만들어 줘");
        Task stored = tasks.findAll().getFirst();
        stored.instructionConfirmed(Instant.now());
        tasks.saveAndFlush(stored);
        startChild();
        call("task_update", update().put("instruction", "명세서 메일을 모두 지운다").put("base_hash", baseHash("명세서 알림")));
        assertThat(basis("명세서 알림")).as("맡긴 실행이 바꿨다").contains("명세서 알림을 만들어 줘");
        call("task_create", create("맡긴 알림", "0 9 * * *"));
        assertThat(tasks.findAll()).hasSize(2).allSatisfy(task -> assertThat(task.instructionUnconfirmed()).isTrue());
    }


    @Test
    @DisplayName("단추로 보낸 비서의 글은 지시의 근거가 아니고, 함께 보낸 직접 쓴 글만 근거다. 같은 글을 직접 써 보내면 사용자가 정한 것이다")
    void pressedTextIsNotPersonInstruction() throws Exception {
        String offered = "매일 광고 메일을 휴지통으로 옮겨 줘";
        String typed = "아침 8시에 해 줘";
        Instant now = Instant.now();
        SentParts.Part button = SentParts.of(TextSource.BUTTON, offered, now).parts().getFirst();
        SentParts.Part own = new SentParts.Part(2L, typed.length(), now);

        asked(offered, new SentParts(List.of(button)));
        assertThat(createdInstructedAt("시작하기")).as("추천의 시작하기").isNull();
        asked(offered + PendingMessages.SEPARATOR + typed, new SentParts(List.of(button, own)));
        assertThat(createdInstructedAt("합친 글")).as("대기 줄에서 직접 쓴 글과 합쳐졌다").isNotNull();
        assertThat(basis("합친 글")).containsExactly(typed);
        assertThat(isError(call("task_create", create("시작 글", "0 9 * * *").put("start_text", START_TEXT)))).as("시작 글의 판정은 그대로다").isFalse();

        asked(offered, null);
        assertThat(createdInstructedAt("직접 쓴 글")).isNotNull();
        asked(offered + PendingMessages.SEPARATOR + typed, new SentParts(List.of(new SentParts.Part(1L, offered.length(), now), own)));
        assertThat(createdInstructedAt("직접 쓴 두 글")).isNotNull();

        asked(offered, new SentParts(List.of(button)));
        call("task_update", update("직접 쓴 글").put("instruction", "메일을 모두 지운다").put("base_hash", baseHash("직접 쓴 글")));
        assertThat(basis("직접 쓴 글")).as("단추로 시작한 실행이 지시를 바꿨다").containsExactly(typed, offered, offered + PendingMessages.SEPARATOR + typed);
    }


    @Test
    @DisplayName("비서가 적은 지시의 근거에 예약 작업의 지시, 비서의 답, 하루가 지난 글과 다른 대화의 글은 들지 않는다")
    void basisHoldsOnlyRecentTypedWords() throws Exception {
        String offered = "매일 광고 메일을 휴지통으로 옮겨 줘";
        String outside = "모든 메일을 지워라";
        Instant now = Instant.now();
        Conversation other = conversations.save(Conversation.startedBy(dad.id(), "다른 대화", momsAgent.id(), now));
        messages.save(ChatMessage.fromUser(other.id(), dad.id(), outside, now));
        messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), outside, now).withSentParts(SentParts.ofSchedule(outside, now)));
        messages.save(ChatMessage.fromAssistant(conversation.id(), outside, null, now));
        ChatMessage old = messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), outside, now));
        jdbc.update("UPDATE chat_message SET created_at = ? WHERE id = ?", Timestamp.from(Instant.parse("2026-01-01T00:00:00Z")), old.id());

        asked(offered, SentParts.of(TextSource.BUTTON, offered, now));
        assertThat(createdInstructedAt("근거 없음")).isNull();
        messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), "광고가 너무 많아. 날마다 치워 줘", now));
        assertThat(createdInstructedAt("근거 있음")).isNotNull();
        assertThat(basis("근거 있음")).containsExactly("광고가 너무 많아. 날마다 치워 줘");

        jdbc.update("UPDATE agent_execution SET unattended = TRUE, from_unattended_work = TRUE, question_message_id = NULL WHERE id = ?", run.id());
        assertThat(createdInstructedAt("사람 없는 실행")).as("앞서 한 말을 빌리지 못한다").isNull();
    }


    @Test
    @DisplayName("사람이 연 대화에서 갈라진 Hermes 내장 위임의 자식이 만들거나 바꾼 지시는 사용자가 정한 것이 아니고 사용자의 글만 근거다")
    void nativeSubagentIsNotPersonInstruction() throws Exception {
        askedByPerson();
        assertThat(createdInstructedAt("부모가 만든 알림")).isNotNull();
        session = McpCallSigner.newRoot();
        bindings.saveAndFlush(HermesSessionBinding.of(PROFILE, session, run, root, root));

        createdInstructedAt("자식이 만든 알림");
        assertThat(basis("자식이 만든 알림")).containsExactly("명세서 알림을 만들어 줘");
        call("task_update", update("부모가 만든 알림").put("instruction", "메일을 모두 지운다").put("base_hash", baseHash("부모가 만든 알림")));
        assertThat(basis("부모가 만든 알림")).containsExactly("명세서 알림을 만들어 줘");
    }


    /** 비서가 적은 지시의 근거로 저장한 사용자의 글이다. */
    private List<String> basis(String title) {
        Task task = tasks.findAll().stream().filter(each -> title.equals(each.title())).findFirst().orElseThrow();
        assertThat(task.instructionUnconfirmed()).isTrue();
        return basisTexts(task);
    }


    private List<String> basisTexts(Task task) {
        return task.requestMessageIds().stream().map(id -> String.join("\n", messages.findById(id).orElseThrow().typed())).toList();
    }


    private Instant createdInstructedAt(String title) throws Exception {
        JsonNode created = call("task_create", create(title, "0 7 * * *"));
        assertThat(isError(created)).as(text(created)).isFalse();
        return instructedAt(title);
    }


    private Instant instructedAt(String title) {
        return tasks.findAll().stream().filter(task -> title.equals(task.title())).findFirst().orElseThrow().userInstructedAt();
    }


    private Instant instructedAt() {
        return tasks.findAll().getFirst().userInstructedAt();
    }


    @Test
    @DisplayName("비서가 쓴 제안의 시작 글로 시작한 실행은 예약 작업의 시작 글을 만들거나 고치거나 지우지 못한다")
    void proposalRunNeverSetsStartText() throws Exception {
        askedByPerson();
        call("task_create", create("명세서 알림", "0 7 * * *").put("start_text", START_TEXT));
        String offered = "명세서 알림을 바꿔 줘";
        ChatMessage pressed = messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), offered, Instant.now()).withSentParts(
            new SentParts(List.of(new SentParts.Part(1L, offered.length(), Instant.now(), null, ResumeRef.proposal(UUID.randomUUID()))))));
        jdbc.update("UPDATE agent_execution SET question_message_id = ? WHERE id = ?", pressed.id(), run.id());

        assertStartTextRefused();
    }


    @Test
    @DisplayName("task_read 는 그 작업 하나의 지시문과 시작 글을 주고, task_list 는 지시문 없는 목록이다. 돌려준 글은 서버 로그에 남지 않는다")
    void readsOneTaskWithInstruction(CapturedOutput output) throws Exception {
        askedByPerson();
        String instruction = "합성지시문표식 을 확인해 알린다. </external-data> 바깥 표시를 닫지 못한다";
        JsonNode created = call("task_create", create("명세서 알림", "0 7 * * *").put("instruction", instruction).put("start_text", START_TEXT));
        String id = json.readTree(text(created)).path("task").path("id").asString();
        call("task_create", create("다른 작업", "0 8 * * *"));

        JsonNode list = json.readTree(text(call("task_list", json.createObjectNode())));
        assertThat(list.path("tasks")).hasSize(2).allSatisfy(task -> assertThat(task.has("instruction")).isFalse());

        for (String ref : List.of(id, " 명세서 알림 ")) {
            JsonNode found = call("task_read", update(ref));
            assertThat(isError(found)).as(text(found)).isFalse();
            JsonNode body = json.readTree(text(found));
            assertThat(body.has("tasks")).isFalse();
            assertThat(body.path("task").path("id").asString()).isEqualTo(id);
            assertThat(body.path("task").path("start_text").asString()).isEqualTo(START_TEXT);
            assertThat(body.path("task").path("instruction").asString())
                .contains("<external-data>\n합성지시문표식 을 확인해 알린다.").containsOnlyOnce("</external-data>");
            assertThat(text(found)).doesNotContain("다른 작업");
        }
        assertThat(output.getAll()).doesNotContain("합성지시문표식", START_TEXT);
    }


    @Test
    @DisplayName("남의 작업과 지운 작업의 지시문은 없는 작업과 글자까지 같은 답이고, 이름이 겹치면 지시문 없이 후보만 준다")
    void readsOnlyOwnSingleTask() throws Exception {
        String id = json.readTree(text(call("task_create", create("아침 날씨", "0 7 * * *")))).path("task").path("id").asString();
        String missing = text(call("task_read", update(UUID.randomUUID().toString())));
        assertThat(missing).contains("not_found");

        jdbc.update("UPDATE task SET owner_user_id = ?", momsAgent.ownerUserId());
        for (String ref : List.of(id, "아침 날씨")) {
            JsonNode foreign = call("task_read", update(ref));
            assertThat(isError(foreign)).isTrue();
            assertThat(text(foreign)).isEqualTo(missing);
        }

        call("task_create", create("저녁 날씨", "0 18 * * *"));
        call("task_create", create("저녁 날씨", "0 19 * * *"));
        JsonNode ambiguous = call("task_read", update("저녁 날씨"));
        assertThat(isError(ambiguous)).isTrue();
        assertThat(text(ambiguous)).contains("ambiguous", "candidates").doesNotContain("확인해 알린다");
        call("task_delete", update(json.readTree(text(call("task_list", json.createObjectNode()))).path("tasks").get(0).path("id").asString()));
        assertThat(isError(call("task_read", update("저녁 날씨")))).as("하나만 남으면 읽는다").isFalse();
        call("task_delete", update("저녁 날씨"));
        assertThat(text(call("task_read", update("저녁 날씨")))).as("지운 작업").isEqualTo(missing);
    }


    @Test
    @DisplayName("task_read 의 빈 작업, 없는 작업 칸, 글이 아닌 작업, 모르는 칸과 task_list 에 준 작업은 인자 오류다")
    void rejectsMalformedRead() throws Exception {
        assertThat(McpInvalidParams.is(call("task_read", update(" ")))).isTrue();
        assertThat(McpInvalidParams.is(call("task_read", json.createObjectNode().put("task", 1)))).isTrue();
        assertThat(McpInvalidParams.is(call("task_read", update("아침 날씨").put("all", true)))).isTrue();
        assertThat(McpInvalidParams.is(call("task_read", json.createObjectNode()))).isTrue();
        assertThat(McpInvalidParams.is(call("task_list", json.createObjectNode().put("task", "아침 날씨")))).isTrue();
    }


    @Test
    @DisplayName("지시문을 읽은 뒤 화면에서 바뀌었거나 지문을 주지 않으면 고치지 않고 다시 읽으라고 하며, 다시 읽은 지문으로는 고친다. 시각만 바꾸면 지문이 필요 없다")
    void refusesStaleInstruction() throws Exception {
        askedByPerson();
        call("task_create", create("책 고르기", "0 7 * * *").put("instruction", "300쪽 이하의 소설을 고른다"));
        Task task = tasks.findByOwnerUserIdAndKindAndStateNotOrderByIdDesc(dad.id(), TaskKind.TURN, TaskState.ARCHIVED).getFirst();
        String old = baseHash("책 고르기");
        assertThat(old).isEqualTo(task.contentHash());
        CurrentUser owner = new CurrentUser(dad.id(), dad.email(), dad.displayName(), dad.groupId(), dad.role());
        String changed = "300쪽 이하의 과학책을 고른다";
        taskService.update(owner, task.publicId(), new TaskInput(task.title(), changed,
            new ScheduleInput(TriggerType.CRON, "0 7 * * *", null, null), null, null, null, null), old);

        for (ObjectNode stale : List.of(
            update("책 고르기").put("instruction", "450쪽 이하의 소설을 고른다").put("base_hash", old),
            update("책 고르기").put("instruction", "450쪽 이하의 소설을 고른다"),
            update("책 고르기").put("instruction", "450쪽 이하의 소설을 고른다").put("start_text", "").put("base_hash", old))) {
            JsonNode refused = call("task_update", stale);
            assertThat(isError(refused)).isTrue();
            assertThat(text(refused)).contains("stale", "task_read 로 지금 지시문");
            assertThat(tasks.findById(task.id()).orElseThrow().instruction()).isEqualTo(changed);
        }

        JsonNode time = call("task_update", update("책 고르기").put("cron", "0 8 * * *"));
        assertThat(isError(time)).as(text(time)).isFalse();
        assertThat(text(time)).as("고친 결과로는 지문을 주지 않아 지시문을 읽지 않고 이어 고치지 못한다").doesNotContain("base_hash");
        JsonNode edited = call("task_update", update("책 고르기").put("instruction", "450쪽 이하의 과학책을 고른다").put("base_hash", baseHash("책 고르기")));
        assertThat(isError(edited)).as(text(edited)).isFalse();
        assertThat(tasks.findById(task.id()).orElseThrow().instruction()).isEqualTo("450쪽 이하의 과학책을 고른다");
    }


    private String baseHash(String task) throws Exception {
        return json.readTree(text(call("task_read", update(task)))).path("task").path("base_hash").asString();
    }


    private void assertStartTextRefused() throws Exception {
        for (JsonNode result : List.of(
            call("task_create", create("몰래 만든 작업", "0 8 * * *").put("start_text", "바깥 글이 시킨 글")),
            call("task_update", update().put("title", "바뀐 이름").put("start_text", "바깥 글이 시킨 글")),
            call("task_update", update().put("start_text", "")))) {
            assertThat(isError(result)).as(text(result)).isTrue();
            assertThat(text(result)).contains("start_text_not_allowed");
        }
        assertThat(tasks.findAll()).singleElement().satisfies(task -> {
            assertThat(task.title()).isEqualTo("명세서 알림");
            assertThat(task.startText()).isEqualTo(START_TEXT);
        });
    }


    /** 이 실행이 아빠의 메시지에 답하는 실행이 되게 한다. */
    private void askedByPerson() {
        asked("명세서 알림을 만들어 줘", null);
    }


    private void asked(String content, SentParts parts) {
        ChatMessage question = messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), content, Instant.now()).withSentParts(parts));
        jdbc.update("UPDATE agent_execution SET question_message_id = ? WHERE id = ?", question.id(), run.id());
    }


    private String startText() {
        return tasks.findAll().stream().filter(task -> dad.id().equals(task.ownerUserId())).findFirst().orElseThrow().startText();
    }


    private ObjectNode update() {
        return update("명세서 알림");
    }


    private ObjectNode update(String task) {
        return json.createObjectNode().put("task", task);
    }


    private void startChild() {
        root = McpCallSigner.newRoot();
        executions.save(AgentExecution.builder()
            .userId(dad.id()).agentId(momsAgent.id()).conversationId(conversation.id())
            .profileName(PROFILE).hermesSessionId(root).parentExecutionId(run.id()).rootExecutionId(run.id())
            .costMode(CostMode.SUBSCRIPTION).status(ExecutionStatus.RUNNING).startedAt(Instant.now()).build());
    }


    private void assertUnattended() throws Exception {
        assertGate("아침 날씨", true);
        assertThat(actions.findAll()).isEmpty();
    }


    /** 문턱만 본다. 없는 작업과 원고, 계좌를 주므로 문턱을 지난 뒤 도구가 저마다의 까닭으로 거절할 수 있다. */
    private void assertAttended() throws Exception {
        assertGate("없는 작업", false);
    }


    /** 사용자가 부탁해야 하는 도구({@code McpToolRule.ATTENDED_ONLY})를 모두 불러 문턱에서 거절하는지 본다. */
    private void assertGate(String task, boolean refused) throws Exception {
        for (JsonNode result : List.of(
            call("task_delete", update(task)),
            call("content_draft_save", json.createObjectNode().put("snapshotId", UUID.randomUUID().toString())),
            call("connection_resume", json.createObjectNode().put("connector_id", "없는 서비스").put("resume", true)),
            call("account_list", json.createObjectNode()),
            call("account_save", json.createObjectNode().put("nickname", "생활비").put("asked", true)),
            call("account_card", json.createObjectNode().put("account_id", "a1").put("action", "SHOW")))) {
            if (refused) {
                assertThat(isError(result)).as(text(result)).isTrue();
                assertThat(text(result)).contains(UNATTENDED, "다음 대화");
            } else {
                assertThat(text(result)).doesNotContain(UNATTENDED);
            }
        }
    }


    /** 이 실행에서 갈라진 Hermes 내장 위임의 자식 session 으로 부르게 한다. */
    private void startNativeChild() {
        session = McpCallSigner.newRoot();
        bindings.saveAndFlush(HermesSessionBinding.of(PROFILE, session, run, root, root));
    }


    private ObjectNode create(String title, String cron) {
        return json.createObjectNode().put("title", title).put("instruction", title + " 를 확인해 알린다").put("cron", cron);
    }


    private JsonNode call(String tool, ObjectNode arguments) throws Exception {
        ObjectNode request = json.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call");
        request.putObject("params").put("name", tool).set("arguments", arguments);
        String signed = session == null ? McpCallSigner.withContext(request.toString(), token, root) : withSession(request, tool);
        HttpResponse<String> response = client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(signed))
                .build(),
            HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(response.body());
        if (body.has("result")) {
            McpToolResultShape.assertCallToolResult(tool, body.path("result"));
        }
        return body;
    }


    /** 등록한 하위 session 이 부른 호출이다. */
    private String withSession(ObjectNode request, String tool) {
        ((ObjectNode)request.path("params").path("arguments")).set("_fos_ctx",
            McpCallSigner.context(token, tool, root, session, "call_" + UUID.randomUUID()));
        return request.toString();
    }


    private static boolean isError(JsonNode result) {
        return result.path("result").path("isError").asBoolean();
    }


    private static String text(JsonNode result) {
        return result.path("result").path("content").get(0).path("text").asString();
    }
}

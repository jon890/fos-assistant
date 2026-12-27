package com.bifos.assistant.task;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.application.port.ScheduledRunIds;
import com.bifos.assistant.connector.action.application.RunWrites;
import com.bifos.assistant.connector.action.application.dto.RunWrite;
import com.bifos.assistant.connector.action.domain.type.RunWriteUndo;
import com.bifos.assistant.connector.approval.application.ConnectorPolicyService;
import com.bifos.assistant.connector.connection.application.dto.ConnectorPolicyAnswer;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.feedback.application.port.FeedbackConversations;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorScheduledWrite;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.hermes.domain.ConnectorUnknownErrors;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.orchestration.trace.application.dto.PluginCallEnded;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.task.directedwrite.application.service.TaskRunWrites;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.ConversationMode;
import com.bifos.assistant.task.domain.type.InstructionSource;
import com.bifos.assistant.task.domain.type.MissedPolicy;
import com.bifos.assistant.task.domain.type.NotifyPolicy;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import com.bifos.assistant.task.presentation.TaskRunWriteController;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ConnectorCatalogTimes;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 예약 작업이 한 일의 목록, 결과 모름, 되살린 대상의 거절을 실제 DB 로 본다. 규칙은 {@code docs/features/proactive/scheduled-write-permission/design.md} 의 「한
 * 일 목록과 되돌리기」 다.
 */
@BackendIntegrationTest
class ScheduledWriteResultsTest {

    private static final Instant NOW = Instant.parse("2026-12-26T00:00:00Z");
    private static final String PROFILE = "scheduled-results";
    private static final String DEMO = "demo-mail";
    private static final String TRASH = "trash_mail";
    private static final String RESTORE = "restore_mail";
    private static final String LABEL = "label_mail";
    private static final String SEND = "send_mail";

    private static final ConnectorManifest MANIFEST = new ConnectorManifest(DEMO, "검사용 메일", "", List.of(), "list_mail", "demo_mail", 2, List.of(
        new ConnectorTool("list_mail", "READ", "none", null, null),
        write(TRASH, "휴지통으로 옮기기", new ConnectorScheduledWrite("subjects", "ids", RESTORE)),
        write(RESTORE, "휴지통에서 되살리기", null),
        write(LABEL, "라벨 만들기", new ConnectorScheduledWrite("names", null, null)),
        write(SEND, "메일 보내기", null)), List.of(), null, false, false, null, null, null, null,
        new ConnectorUnknownErrors(Map.of("RESULT_LOST", "")));

    @Autowired
    ConnectorPolicyService policies;
    @Autowired
    RunWrites writes;
    @Autowired
    TaskRunWrites taskRunWrites;
    @Autowired
    ScheduledRunIds scheduledRuns;
    @Autowired
    ApplicationEventPublisher events;
    @Autowired
    HermesConnectorClient connector;
    @Autowired
    FeedbackConversations feedbackConversations;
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
    AgentExecutionRepository executions;
    @Autowired
    TaskRepository tasks;
    @Autowired
    TaskRunRepository runs;
    @Autowired
    JdbcTemplate jdbc;

    private AppUser owner;
    private Agent agent;
    private AgentExecution talk;
    private AgentExecution scheduled;
    private TaskRun run;


    @BeforeEach
    void setUp() {
        clean();
        doReturn(true).when(feedbackConversations).isActive(anyLong());
        ConnectorCatalogTimes.expire();
        when(connector.readCatalog()).thenReturn(List.of(MANIFEST));
        owner = users.save(AppUser.of("scheduled-results@example.com", "주인", 1L, UserRole.MEMBER));
        agent = agents.save(Agent.of("results-" + UUID.randomUUID(), "비서", PROFILE, "http://localhost", CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, owner.id()));
        ConnectorConnection connection = ConnectorConnection.pending(owner.id(), DEMO, NOW);
        connection.ready(NOW);
        ConnectorBinding binding = ConnectorBinding.pending(agent, connections.save(connection), "demo_mail", NOW);
        binding.ready(NOW);
        bindings.save(binding);
        talk = startRun();
        scheduled = startRun();
        jdbc.update("UPDATE agent_execution SET unattended = TRUE, from_unattended_work = TRUE, view_only = TRUE WHERE id = ?", scheduled.id());
        Task task = Task.create(owner.id(), agent.id(), "메일 정리", "광고 메일을 치워 줘", ConversationMode.NEW_PER_RUN, NotifyPolicy.NEVER);
        task.reschedule(TriggerType.CRON, "0 9 1 * *", null, Instant.parse("2099-12-01T00:00:00Z"));
        task.changeMissedPolicy(MissedPolicy.SKIP);
        task.instructedBy(InstructionSource.SCREEN, true, List.of(), NOW.minusSeconds(60));
        task = tasks.save(task);
        run = TaskRun.queued(task.id(), owner.id(), NOW, NOW);
        run.start(NOW);
        run.directWrites(List.of(hermes(TRASH), hermes(LABEL)));
        run = runs.save(run);
        jdbc.update("UPDATE task_run SET execution_id = ? WHERE id = ?", scheduled.id(), run.id());
    }


    @AfterEach
    void tearDown() {
        clean();
    }


    @Test
    @DisplayName("한 일 목록은 부른 순으로 플러그인 이름, 한 일, 대상 이름, 결과, 되돌리는 길을 주고 읽기와 거절당한 쓰기는 넣지 않는다")
    void listsWhatTheRunDid() {
        end(scheduled, allowed(scheduled, TRASH, "{\"subjects\":\"여름 할인\\n새 상품 소식\",\"ids\":\"m-1, m-2\"}"), null);
        end(scheduled, allowed(scheduled, LABEL, "{\"names\":[\"광고\"]}"), null);
        allowed(scheduled, "list_mail", "{}");
        assertThat(ask(scheduled, SEND, "{\"to\":\"x\"}").allowed()).isFalse();

        assertThat(writes.of(owner.id(), scheduled.id()))
            .extracting(RunWrite::service, RunWrite::title, RunWrite::items, RunWrite::result, RunWrite::undo)
            .containsExactly(
                tuple("검사용 메일", "휴지통으로 옮기기", List.of("여름 할인", "새 상품 소식"), WorkLogResult.DONE, RunWriteUndo.TOOL),
                tuple("검사용 메일", "라벨 만들기", List.of("광고"), WorkLogResult.DONE, RunWriteUndo.MANUAL));
        assertThat(writes.any(owner.id(), scheduled.id())).isTrue();
        assertThat(writes.any(owner.id(), talk.id())).isFalse();
    }


    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
        "tool_error, UNKNOWN, TOOL", "TimeoutError, UNKNOWN, TOOL", "-, UNKNOWN, TOOL", "RESULT_LOST, UNKNOWN, TOOL",
        "invalid_params, FAILED, NONE", "NOT_FOUND, FAILED, NONE"})
    @DisplayName("되지 않은 것이 분명한 오류만 실패로 적고, 시간이 지났거나 연결이 끊겼거나 플러그인이 결과 모름으로 선언한 오류는 결과 모름으로 준다")
    void unknownIsNotFailure(String errorType, WorkLogResult result, RunWriteUndo undo) {
        String call = allowed(scheduled, TRASH, trash("m-1"));

        events.publishEvent(new PluginCallEnded(PROFILE, scheduled.hermesSessionId(), scheduled.hermesSessionId(), call, true, errorType, false));

        assertThat(writes.of(owner.id(), scheduled.id())).extracting(RunWrite::result, RunWrite::undo).containsExactly(tuple(result, undo));
    }


    @Test
    @DisplayName("오류 없이 답했어도 로그인처럼 사람이 할 일에서 멈춘 쓰기는 완료로 적지 않는다")
    void handedOffWriteIsNotDone() {
        String call = allowed(scheduled, TRASH, trash("m-1"));

        events.publishEvent(new PluginCallEnded(PROFILE, scheduled.hermesSessionId(), scheduled.hermesSessionId(), call, false, null, true));

        assertThat(writes.of(owner.id(), scheduled.id())).extracting(RunWrite::result).containsExactly(WorkLogResult.UNKNOWN);
    }


    @Test
    @DisplayName("결과가 아직 오지 않은 쓰기는 결과 모름으로 주고, 대화를 지워 원문이 없으면 대상 이름만 비운다")
    void missingResultIsUnknown() {
        allowed(scheduled, TRASH, trash("m-1"));
        assertThat(writes.of(owner.id(), scheduled.id())).extracting(RunWrite::result).containsExactly(WorkLogResult.UNKNOWN);

        eraseRaw();

        assertThat(writes.of(owner.id(), scheduled.id())).extracting(RunWrite::title, RunWrite::items)
            .containsExactly(tuple("휴지통으로 옮기기", List.of()));
    }


    @Test
    @DisplayName("사용자가 되살린 대상이 섞인 예약 작업의 쓰기는 통째로 거절하고 그 번호를 알려 주며, 빼고 부르면 허용한다")
    void refusesRestoredTargets() {
        end(talk, allowed(talk, RESTORE, "{\"ids\":\"m-1,m-2\"}"), null);

        ConnectorPolicyAnswer refused = ask(scheduled, TRASH, "{\"subjects\":\"가\\n나\",\"ids\":[\"m-2\",\"m-3\"]}");

        assertThat(refused.allowed()).isFalse();
        assertThat(refused.message()).contains("되살린 번호: m-2\n", "다음 방법: ").doesNotContain("m-3", "m-1");
        assertThat(writes.of(owner.id(), scheduled.id())).as("거절한 쓰기는 한 일이 아니다").isEmpty();
        allowed(scheduled, TRASH, trash("m-3"));
        assertThat(ask(talk, TRASH, trash("m-1")).allowed()).as("대화에서 사람이 시킨 쓰기").isTrue();
    }


    @Test
    @DisplayName("되살리기의 결과를 모르면 되살린 것으로 보고, 되지 않은 것이 분명하면 보지 않는다")
    void countsUnknownRestore() {
        end(talk, allowed(talk, RESTORE, "{\"ids\":\"m-1\"}"), "tool_error");
        end(talk, allowed(talk, RESTORE, "{\"ids\":\"m-2\"}"), "NOT_FOUND");

        assertThat(ask(scheduled, TRASH, trash("m-1")).allowed()).isFalse();
        assertThat(ask(scheduled, TRASH, trash("m-2")).allowed()).isTrue();
    }


    @Test
    @DisplayName("번호에 줄바꿈 없는 공백이 붙어도 되살린 대상으로 알아보고, 번호로 읽을 수 없는 글자가 섞이면 쓰지 않는다")
    void specialSpacesDoNotHideRestoredTargets() {
        end(talk, allowed(talk, RESTORE, "{\"ids\":\"m-1\"}"), null);

        assertThat(ask(scheduled, TRASH, trash("m-1\\u00a0")).message()).contains("되살린 번호: m-1\n");
        assertThat(ask(scheduled, TRASH, trash("m\\u20101")).message()).contains("되살린 대상인지 확인하지 못해");
    }


    @Test
    @DisplayName("쓸 대상의 번호나 되살린 기록의 번호를 읽지 못하면 쓰지 않고, 대화를 지워 원문이 없는 되살린 기록은 보지 않는다")
    void refusesWhenTargetsAreUnreadable() {
        assertThat(ask(scheduled, TRASH, "{\"subjects\":\"가\"}").message()).contains("되살린 대상인지 확인하지 못해");

        end(talk, allowed(talk, RESTORE, "{\"ids\":\"m-9,password: hunter2-secret\"}"), "tool_error");
        assertThat(ask(scheduled, TRASH, trash("m-1")).message()).as("까닭과 사용자가 할 수 있는 길")
            .contains("되살린 대상인지 확인하지 못해", "어느 대상을 되살렸는지 알 수 없는", "대화에서 직접 시키면").doesNotContain("지우면");

        eraseRaw();
        assertThat(ask(scheduled, TRASH, trash("m-1")).allowed()).isTrue();
    }


    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"message\":\"번호 칸이 없다\"}", "{\"ids\":\"\"}", "{\"ids\":\" , \"}", "{\"ids\":[]}", "{\"ids\":null}"})
    @DisplayName("번호 없이 부른 되살리기는 결과를 몰라도 아무것도 되살리지 못했으므로 예약 작업의 쓰기를 막지 않는다")
    void restoreWithoutIdsDoesNotBlock(String args) {
        end(talk, allowed(talk, RESTORE, args), "tool_error");

        assertThat(ask(scheduled, TRASH, trash("m-1")).allowed()).isTrue();
    }


    @Test
    @DisplayName("되돌리는 도구가 없는 시킨 쓰기는 되살린 기록과 상관없이 허용한다")
    void writeWithoutUndoToolSkipsRestoredCheck() {
        end(talk, allowed(talk, RESTORE, "{}"), null);

        assertThat(ask(scheduled, LABEL, "{\"names\":\"광고\"}").allowed()).isTrue();
    }


    @Test
    @DisplayName("한 일 조회는 자기 발화에만 답하고 도구 이름 없이 계약대로 주며, 남의 발화와 없는 발화는 404 다")
    void endpointAnswersOwnRunOnly() throws Exception {
        end(scheduled, allowed(scheduled, TRASH, trash("m-1")), "tool_error");
        CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
        when(currentUser.require()).thenReturn(new CurrentUser(owner.id(), owner.email(), owner.displayName(), 1L, UserRole.MEMBER));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new TaskRunWriteController(currentUser, taskRunWrites))
            .setControllerAdvice(new GlobalExceptionHandler()).alwaysExpect(matchesContract("proactive")).build();

        String body = mvc.perform(get("/api/v1/tasks/runs/{id}/writes", run.publicId())).andExpect(status().isOk())
            .andExpect(jsonPath("$.writes.length()").value(1))
            .andExpect(jsonPath("$.writes[0].items[0]").value("광고 메일"))
            .andExpect(jsonPath("$.writes[0].result").value("UNKNOWN"))
            .andExpect(jsonPath("$.writes[0].undo").value("TOOL"))
            .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain(TRASH, "m-1");
        mvc.perform(get("/api/v1/tasks/runs/{id}/writes", UUID.randomUUID())).andExpect(status().isNotFound());

        AppUser other = users.save(AppUser.of("scheduled-results-other@example.com", "남", 1L, UserRole.MEMBER));
        when(currentUser.require()).thenReturn(new CurrentUser(other.id(), other.email(), other.displayName(), 1L, UserRole.MEMBER));
        mvc.perform(get("/api/v1/tasks/runs/{id}/writes", run.publicId())).andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("TASK_NOT_FOUND"));
    }


    @Test
    @DisplayName("대화의 답이 찾는 발화 번호는 그 사용자의 발화를 연 실행에만 있다")
    void findsRunIdByExecution() {
        assertThat(scheduledRuns.byExecution(owner.id(), List.of(scheduled.id(), talk.id()))).containsExactly(Map.entry(scheduled.id(), run.publicId()));
        assertThat(scheduledRuns.byExecution(owner.id() + 1, List.of(scheduled.id()))).isEmpty();
        assertThat(scheduledRuns.byExecution(owner.id(), List.of())).isEmpty();
    }


    private static ConnectorTool write(String name, String title, ConnectorScheduledWrite opened) {
        return new ConnectorTool(name, "WRITE", "none", title, null, List.of(), null, null, null, Boolean.FALSE, null, false, false, false, false,
            List.of(), opened);
    }


    private static String trash(String id) {
        return "{\"subjects\":\"광고 메일\",\"ids\":\"" + id + "\"}";
    }


    private static String hermes(String tool) {
        return "mcp__demo_mail__" + tool;
    }


    private ConnectorPolicyAnswer ask(AgentExecution from, String tool, String args) {
        return policies.decide(PROFILE, from.hermesSessionId(), from.hermesSessionId(), "call_" + UUID.randomUUID(), hermes(tool), tool, args);
    }


    /** 허용한 호출의 번호를 준다. */
    private String allowed(AgentExecution from, String tool, String args) {
        String call = "call_" + UUID.randomUUID();
        ConnectorPolicyAnswer answer = policies.decide(PROFILE, from.hermesSessionId(), from.hermesSessionId(), call, hermes(tool), tool, args);
        assertThat(answer.allowed()).as(answer.message()).isTrue();
        return call;
    }


    private void end(AgentExecution from, String call, String errorType) {
        events.publishEvent(new PluginCallEnded(PROFILE, from.hermesSessionId(), from.hermesSessionId(), call, errorType != null, errorType, false));
    }


    private void eraseRaw() {
        jdbc.update("UPDATE work_log SET raw_sealed = NULL, raw_key_id = NULL, raw_erased_at = ? WHERE user_id = ?", Timestamp.from(NOW),
            owner.id());
    }


    private AgentExecution startRun() {
        Conversation conversation = conversations.save(Conversation.startedBy(owner.id(), "메일", agent.id(), NOW));
        return executions.save(AgentExecution.builder().userId(owner.id()).agentId(agent.id()).conversationId(conversation.id()).profileName(PROFILE)
            .hermesSessionId("fos-" + UUID.randomUUID()).costMode(CostMode.SUBSCRIPTION).status(ExecutionStatus.RUNNING).startedAt(NOW).build());
    }


    private void clean() {
        jdbc.update("DELETE FROM work_log");
        jdbc.update("DELETE FROM decision_feedback_event");
        jdbc.update("DELETE FROM connector_action");
        runs.deleteAll();
        tasks.deleteAll();
        bindings.deleteAll();
        connections.deleteAll();
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
        agents.deleteAll();
        users.deleteAll();
    }
}

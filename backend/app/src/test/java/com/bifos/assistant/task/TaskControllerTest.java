package com.bifos.assistant.task;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.bifos.assistant.task.domain.type.InstructionSource;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.task.application.TaskFiring;
import com.bifos.assistant.task.application.TaskService;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import com.bifos.assistant.task.presentation.TaskController;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 예약 작업 경로의 응답 모양과 본문 검사를 본다. 계약은 {@code docs/features/proactive/schedule/flow.md} 의 「API(예약 작업)」 다. */
@BackendIntegrationTest
class TaskControllerTest {

    private static final Instant BASE = Instant.parse("2026-10-04T00:00:00Z");

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    TaskService service;

    @Autowired
    TaskRepository tasks;

    @Autowired
    TaskRunRepository runs;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final JsonMapper json = JsonMapper.builder().build();
    @Autowired
    TaskFiring firing;

    private MockMvc mvc;
    private Agent agent;


    @BeforeEach
    void setUp() {
        clean();
        String email = "task-api-" + UUID.randomUUID() + "@example.com";
        AppUser user = users.save(AppUser.of(email, "작업 주인", 1L, UserRole.MEMBER));
        when(currentUser.require())
            .thenReturn(new CurrentUser(user.id(), user.email(), user.displayName(), 1L, UserRole.MEMBER));
        String code = "task-api-" + UUID.randomUUID().toString().substring(0, 8);
        agent = primaries.make(user, agents.save(Agent.of(
            code,
            "커리어 비서",
            code,
            "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            user.id())));
        mvc = MockMvcBuilders.standaloneSetup(new TaskController(new ServiceTimeProperties("Asia/Seoul"), currentUser, service, firing))
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(matchesContract("proactive"))
            .build();
    }


    @AfterEach
    void tearDown() {
        clean();
    }


    @Test
    @DisplayName("옛 화면이 다른 시간대를 보내면 예약을 만들지 않는다")
    void rejectsLegacyZone() throws Exception {
        Map<String, Object> schedule = Map.of("type", "ONCE", "fireAt", "2099-12-05T07:00", "timeZone", "Europe/London");

        JsonNode error = body(send(post("/api/v1/tasks"), request("옛 작업", schedule)), 400);

        assertThat(error.path("code").asString()).isEqualTo("TASK_SCHEDULE_INVALID");
        assertThat(error.path("message").asString()).isEqualTo("화면을 새로 고친 뒤 다시 저장해 주세요");
    }


    @Test
    @DisplayName("만들기는 작업 칸과 시각과 기본값을 돌려준다")
    void createReturnsTaskView() throws Exception {
        JsonNode view = body(send(post("/api/v1/tasks"), request("  매달 정리  ", cronSchedule("0 9 1 * *"))), 200);

        assertThat(UUID.fromString(view.path("id").asString())).isNotNull();
        assertThat(view.path("title").asString()).isEqualTo("매달 정리");
        assertThat(view.path("agentCode").asString()).isEqualTo(agent.code());
        assertThat(view.path("agentName").asString()).isEqualTo("커리어 비서");
        assertThat(view.path("instruction").asString()).isEqualTo("지난달 기록을 보고 정리해 줘");
        assertThat(view.path("state").asString()).isEqualTo("ACTIVE");
        assertThat(view.path("schedule").path("type").asString()).isEqualTo("CRON");
        assertThat(view.path("schedule").path("cron").asString()).isEqualTo("0 9 1 * *");
        assertThat(view.path("schedule").has("timeZone")).isFalse();
        assertThat(view.path("schedule").path("fireAt").isNull())
            .as("CRON 의 fireAt: %s", view)
            .isTrue();
        assertThat(view.path("nextFireAt").isNull()).as("nextFireAt: %s", view).isFalse();
        assertThat(view.path("lastFiredAt").isNull())
            .as("lastFiredAt: %s", view)
            .isTrue();
        assertThat(view.path("conversationMode").asString()).isEqualTo("NEW_PER_RUN");
        assertThat(view.path("missedPolicy").asString()).isEqualTo("RUN_ONCE");
        assertThat(view.path("notify").asString()).isEqualTo("ALWAYS");
        assertThat(view.path("createdAt").isNull()).as("createdAt: %s", view).isFalse();
    }


    @Test
    @DisplayName("종료일을 보내면 응답의 시각에 실리고 끝나지 않았다고 답하며, 보내지 않으면 null 이다")
    void returnsEndDate() throws Exception {
        Map<String, Object> until = Map.of("type", "CRON", "cron", "0 9 * * *", "endDate", "2099-01-10");
        JsonNode view = body(send(post("/api/v1/tasks"), request("약 먹기", until)), 200);
        JsonNode endless = body(send(post("/api/v1/tasks"), request("계속 하기", cronSchedule("0 9 * * *"))), 200);

        assertThat(view.path("schedule").path("endDate").asString()).isEqualTo("2099-01-10");
        assertThat(view.path("ended").asBoolean()).isFalse();
        assertThat(endless.path("schedule").path("endDate").isNull()).isTrue();
    }


    @Test
    @DisplayName("만들기에 modelTier 를 보내면 응답에 그 단계가 실리고, 보내지 않으면 null 이다")
    void returnsModelTierInTaskView() throws Exception {
        Map<String, Object> withTier = request("단계 작업", cronSchedule("0 9 1 * *"));
        withTier.put("modelTier", "MEDIUM");

        JsonNode chosen = body(send(post("/api/v1/tasks"), withTier), 200);
        JsonNode empty = body(send(post("/api/v1/tasks"), request("단계 없는 작업", cronSchedule("0 9 1 * *"))), 200);

        assertThat(chosen.path("modelTier").asString()).as("고른 단계: %s", chosen).isEqualTo("MEDIUM");
        assertThat(empty.path("modelTier").isNull()).as("고르지 않은 단계: %s", empty).isTrue();
    }


    @Test
    @DisplayName("서울 정각이 아닌 순간에 저장된 한 번 실행은 서울 시각으로 보이고 제목을 고쳐도 실행 순간이 같다")
    void onceScheduleViewUsesServiceZone() throws Exception {
        Map<String, Object> schedule = Map.of("type", "ONCE", "fireAt", "2099-11-01T09:00", "timeZone", "Asia/Seoul");

        JsonNode view = body(send(post("/api/v1/tasks"), request("한 번", schedule)), 200);

        UUID id = UUID.fromString(view.path("id").asString());
        var legacy = tasks.findByPublicIdAndOwnerUserIdAndKind(id, currentUser.require().id(), TaskKind.TURN).orElseThrow();
        Instant moment = Instant.parse("2099-11-01T07:00:00Z");
        legacy.reschedule(TriggerType.ONCE, null, moment, moment);
        tasks.saveAndFlush(legacy);

        JsonNode stored = body(mvc.perform(get("/api/v1/tasks/{id}", id)).andReturn().getResponse(), 200);
        assertThat(stored.path("schedule").path("fireAt").asString()).startsWith("2099-11-01T16:00");
        view = body(send(put("/api/v1/tasks/{id}", id), edit(stored, "고친 제목",
            Map.of("type", "ONCE", "fireAt", stored.path("schedule").path("fireAt").asString()))), 200);

        assertThat(view.path("schedule").path("type").asString()).isEqualTo("ONCE");
        assertThat(view.path("schedule").path("fireAt").asString()).startsWith("2099-11-01T16:00");
        assertThat(view.path("schedule").path("cron").isNull()).isTrue();
        assertThat(Instant.parse(view.path("nextFireAt").asString())).isEqualTo(moment);
    }


    @Test
    @DisplayName("목록, 고치기, 멈추기, 다시 켜기, 지우기(204) 가 차례로 응답한다")
    void listUpdatePauseResumeArchive() throws Exception {
        String first = body(send(post("/api/v1/tasks"), request("첫째", cronSchedule("0 9 1 * *"))), 200)
            .path("id")
            .asString();
        String second = body(send(post("/api/v1/tasks"), request("둘째", cronSchedule("0 9 * * 1"))), 200)
            .path("id")
            .asString();

        JsonNode list = body(mvc.perform(get("/api/v1/tasks")).andReturn().getResponse(), 200).path("tasks");
        assertThat(list).hasSize(2);
        assertThat(list.get(0).path("id").asString()).as("만든 순서의 역순").isEqualTo(second);
        assertThat(list.get(1).path("id").asString()).isEqualTo(first);

        JsonNode updated = body(send(put("/api/v1/tasks/{id}", first), edit(list.get(1), "고친 첫째", cronSchedule("0 9 1 * *"))), 200);
        assertThat(updated.path("title").asString()).isEqualTo("고친 첫째");

        JsonNode paused = body(
            mvc.perform(post("/api/v1/tasks/{id}/pause", first)).andReturn().getResponse(), 200);
        assertThat(paused.path("state").asString()).isEqualTo("PAUSED");
        JsonNode resumed = body(
            mvc.perform(post("/api/v1/tasks/{id}/resume", first))
                .andReturn()
                .getResponse(),
            200);
        assertThat(resumed.path("state").asString()).isEqualTo("ACTIVE");

        MockHttpServletResponse deleted = mvc.perform(delete("/api/v1/tasks/{id}", first)).andReturn().getResponse();
        assertThat(deleted.getStatus()).isEqualTo(204);
        JsonNode gone = body(mvc.perform(get("/api/v1/tasks/{id}", first)).andReturn().getResponse(), 404);
        assertThat(gone.path("code").asString()).isEqualTo("TASK_NOT_FOUND");
        assertThat(body(mvc.perform(get("/api/v1/tasks")).andReturn().getResponse(), 200).path("tasks"))
            .hasSize(1);
    }


    @Test
    @DisplayName("발화 기록은 예정 시각의 역순이고 까닭은 enum 이름 그대로다")
    void runsReturnsShapeInScheduledDescOrder() throws Exception {
        String id = body(send(post("/api/v1/tasks"), request("기록", cronSchedule("0 9 * * *"))), 200)
            .path("id")
            .asString();
        Task task = tasks.findByPublicIdAndOwnerUserIdAndKind(
            UUID.fromString(id), currentUser.require().id(), TaskKind.TURN)
            .orElseThrow();
        Instant older = Instant.parse("2026-10-02T00:00:00Z");
        Instant newer = Instant.parse("2026-10-03T00:00:00Z");
        TaskRun skipped = runs.save(
            TaskRun.skipped(task.id(), task.ownerUserId(), older, TaskRunReason.MISSED, older));
        TaskRun queued = runs.save(TaskRun.queued(task.id(), task.ownerUserId(), newer, newer));

        JsonNode list = body(mvc.perform(get("/api/v1/tasks/{id}/runs", id)).andReturn().getResponse(), 200);

        assertThat(list).hasSize(2);
        JsonNode top = list.get(0);
        assertThat(top.path("id").asString()).isEqualTo(queued.publicId().toString());
        assertThat(Instant.parse(top.path("scheduledFor").asString())).isEqualTo(newer);
        assertThat(top.path("status").asString()).isEqualTo("QUEUED");
        assertThat(top.path("reason").isNull()).as("QUEUED 의 reason: %s", top).isTrue();
        assertThat(top.path("conversationId").isNull()).isTrue();
        assertThat(top.path("startedAt").isNull()).isTrue();
        assertThat(top.path("finishedAt").isNull()).isTrue();
        JsonNode bottom = list.get(1);
        assertThat(bottom.path("id").asString()).isEqualTo(skipped.publicId().toString());
        assertThat(bottom.path("status").asString()).isEqualTo("SKIPPED");
        assertThat(bottom.path("reason").asString()).isEqualTo("MISSED");
        assertThat(Instant.parse(bottom.path("finishedAt").asString())).isEqualTo(older);

        JsonNode limited = body(
            mvc.perform(get("/api/v1/tasks/{id}/runs", id).param("limit", "1"))
                .andReturn()
                .getResponse(),
            200);
        assertThat(limited).hasSize(1);
    }


    @Test
    @DisplayName("빈 이름, 시각 없음, 8000자를 넘는 지시는 400 VALIDATION_FAILED 다")
    void bodyValidationFailuresAreValidationFailed() throws Exception {
        Map<String, Object> noSchedule = Map.of("title", "이름", "agentCode", agent.code(), "instruction", "지시");
        Map<String, Object> longInstruction = request("이름", cronSchedule("0 9 * * *"));
        longInstruction.put("instruction", "가".repeat(8001));

        for (Map<String, Object> bad : List.of(request("   ", cronSchedule("0 9 * * *")), noSchedule, longInstruction)) {
            JsonNode error = body(send(post("/api/v1/tasks"), bad), 400);
            assertThat(error.path("code").asString()).as("본문: %s", bad.keySet()).isEqualTo("VALIDATION_FAILED");
        }
        assertThat(tasks.count()).isZero();
    }


    @Test
    @DisplayName("CRON 인데 cron 이 비면 400 TASK_SCHEDULE_INVALID 다")
    void cronWithoutExpressionIsScheduleInvalid() throws Exception {
        JsonNode error = body(send(post("/api/v1/tasks"), request("이름", Map.of("type", "CRON"))), 400);

        assertThat(error.path("code").asString()).isEqualTo("TASK_SCHEDULE_INVALID");
    }


    @Test
    @DisplayName("100자를 넘는 cron 은 400 TASK_SCHEDULE_INVALID 다")
    void rejectCronOverMaximumOnCreate() throws Exception {
        String cron = "0 9 1 * " + "1,".repeat(50) + "1";

        JsonNode error = body(send(post("/api/v1/tasks"), request("이름", cronSchedule(cron))), 400);

        assertThat(error.path("code").asString()).isEqualTo("TASK_SCHEDULE_INVALID");
        assertThat(tasks.count()).isZero();
    }


    @Test
    @DisplayName("고치기도 100자를 넘는 cron 을 거절한다")
    void rejectCronOverMaximumOnUpdate() throws Exception {
        String original = "0 9 1 * *";
        JsonNode opened = body(send(post("/api/v1/tasks"), request("이름", cronSchedule(original))), 200);
        String id = opened.path("id").asString();
        String cron = "0 9 1 * " + "1,".repeat(50) + "1";

        JsonNode error = body(send(put("/api/v1/tasks/{id}", id), edit(opened, "고친 이름", cronSchedule(cron))), 400);

        assertThat(error.path("code").asString()).isEqualTo("TASK_SCHEDULE_INVALID");
        assertThat(tasks.findAll())
            .singleElement()
            .extracting(Task::cronExpr)
            .isEqualTo(original);
        assertThat(tasks.findAll()).singleElement().extracting(Task::title).isEqualTo("이름");
    }


    @Test
    @DisplayName("앞뒤 공백을 뗀 100자 cron 은 길이로 거절하지 않는다")
    void acceptMaximumCronAfterStrippingWhitespace() throws Exception {
        String cron = "00 9 1 * " + "1,".repeat(45) + "1";
        assertThat(cron).hasSize(Task.CRON_MAX);

        JsonNode view = body(send(post("/api/v1/tasks"), request("이름", cronSchedule("  " + cron + "  "))), 200);

        assertThat(view.path("schedule").path("cron").asString()).isEqualTo(cron);
        assertThat(tasks.findAll())
            .singleElement()
            .extracting(Task::cronExpr)
            .isEqualTo(cron);
    }


    @Test
    @DisplayName("형식이 틀린 taskId 는 400 VALIDATION_FAILED 다")
    void malformedTaskIdIsValidationFailed() throws Exception {
        JsonNode error = body(
            mvc.perform(get("/api/v1/tasks/{id}", "not-a-uuid")).andReturn().getResponse(), 400);

        assertThat(error.path("code").asString()).isEqualTo("VALIDATION_FAILED");
    }


    @Test
    @DisplayName("화면을 연 뒤 다른 곳에서 시각이 바뀌었으면 옛 화면의 저장을 409 TASK_STALE 로 거절하고 바뀐 시각을 지킨다")
    void rejectsUpdateFromStaleScreen() throws Exception {
        JsonNode opened = body(send(post("/api/v1/tasks"), request("아침 정리", cronSchedule("0 9 * * *"))), 200);
        String id = opened.path("id").asString();
        body(send(put("/api/v1/tasks/{id}", id), edit(opened, "아침 정리", cronSchedule("0 7 * * *"))), 200);

        JsonNode error = body(send(put("/api/v1/tasks/{id}", id), edit(opened, "고친 이름", cronSchedule("0 9 * * *"))), 409);

        assertThat(error.path("code").asString()).isEqualTo("TASK_STALE");
        assertThat(tasks.findAll()).singleElement().extracting(Task::cronExpr, Task::title).containsExactly("0 7 * * *", "아침 정리");
    }


    @Test
    @DisplayName("화면을 연 뒤 작업이 발화하거나 멈춰도 고칠 값이 그대로면 저장을 받는다")
    void acceptsUpdateAfterFiringAndPause() throws Exception {
        JsonNode opened = body(send(post("/api/v1/tasks"), request("아침 정리", cronSchedule("0 9 * * *"))), 200);
        String id = opened.path("id").asString();
        Task fired = tasks.findAll().getFirst();
        fired.advance(fired.nextFireAt(), fired.nextFireAt().plusSeconds(86_400));
        tasks.saveAndFlush(fired);
        body(mvc.perform(post("/api/v1/tasks/{id}/pause", id)).andReturn().getResponse(), 200);

        JsonNode saved = body(send(put("/api/v1/tasks/{id}", id), edit(opened, "고친 이름", cronSchedule("0 9 * * *"))), 200);

        assertThat(saved.path("title").asString()).isEqualTo("고친 이름");
    }


    @Test
    @DisplayName("읽은 값의 지문 없이 고치면 400 VALIDATION_FAILED 다")
    void rejectsUpdateWithoutBaseHash() throws Exception {
        String id = body(send(post("/api/v1/tasks"), request("이름", cronSchedule("0 9 * * *"))), 200).path("id").asString();

        JsonNode error = body(send(put("/api/v1/tasks/{id}", id), request("고친 이름", cronSchedule("0 9 * * *"))), 400);

        assertThat(error.path("code").asString()).isEqualTo("VALIDATION_FAILED");
    }


    /** 화면이 {@code opened} 를 읽고 보내는 고치기 본문이다. */
    private Map<String, Object> edit(JsonNode opened, String title, Map<String, Object> schedule) {
        Map<String, Object> body = request(title, schedule);
        body.put("baseHash", opened.path("contentHash").asString());
        return body;
    }


    private Map<String, Object> request(String title, Map<String, Object> schedule) {
        Map<String, Object> body = new HashMap<>();
        body.put("title", title);
        body.put("agentCode", agent.code());
        body.put("instruction", "지난달 기록을 보고 정리해 줘");
        body.put("schedule", schedule);
        return body;
    }


    private static Map<String, Object> cronSchedule(String cron) {
        return Map.of("type", "CRON", "cron", cron);
    }


    private MockHttpServletResponse send(MockHttpServletRequestBuilder builder, Map<String, Object> body)
        throws Exception {
        return mvc.perform(builder.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))
            .andReturn()
            .getResponse();
    }


    private JsonNode body(MockHttpServletResponse response, int status) throws Exception {
        String text = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as("응답: %s", text).isEqualTo(status);
        return json.readTree(text);
    }


    private void clean() {
        runs.deleteAll();
        tasks.deleteAll();
    }


    @Test
    @DisplayName("비서가 적은 지시는 화면에서 시각만 고쳐 저장하면 확인 전으로 남고, 읽은 지문과 함께 확인하면 사용자가 정한 때를 적는다. 그 사이 지시가 바뀌었으면 확인을 거절한다")
    void assistantInstructionNeedsConfirmation() throws Exception {
        JsonNode view = body(send(post("/api/v1/tasks"), request("매달 정리", cronSchedule("0 9 1 * *"))), 200);
        UUID id = UUID.fromString(view.path("id").asString());
        assertThat(stored(id).userInstructedAt()).isNotNull();
        assertThat(view.path("instructionUnconfirmed").asBoolean()).isFalse();

        Task written = stored(id);
        written.edit(written.agentId(), written.title(), "광고 메일을 보관한다", written.conversationMode(), written.notifyPolicy());
        written.instructedBy(InstructionSource.ASSISTANT, true, List.of(), Instant.now());
        tasks.saveAndFlush(written);
        assertThat(send(put("/api/v1/tasks/{id}", id), confirming(view)).getStatus()).as("화면이 옛 지시를 보고 확인했다").isEqualTo(409);

        view = body(mvc.perform(get("/api/v1/tasks/{id}", id)).andReturn().getResponse(), 200);
        assertThat(view.path("instructionUnconfirmed").asBoolean()).isTrue();
        assertThat(view.path("instructionFromRequest").asBoolean()).as("근거가 없으면 경고한다").isFalse();
        view = body(send(put("/api/v1/tasks/{id}", id), unchanged(view, "0 10 1 * *")), 200);
        assertThat(view.path("instructionUnconfirmed").asBoolean()).isTrue();
        assertThat(stored(id).userInstructedAt()).isNull();

        view = body(send(put("/api/v1/tasks/{id}", id), confirming(view)), 200);
        assertThat(view.path("instructionUnconfirmed").asBoolean()).isFalse();
        assertThat(stored(id).userInstructedAt()).isNotNull();

        Task asked = stored(id);
        asked.instructedBy(InstructionSource.MESSAGE, true, List.of(7L), Instant.now());
        tasks.saveAndFlush(asked);
        view = body(mvc.perform(get("/api/v1/tasks/{id}", id)).andReturn().getResponse(), 200);
        assertThat(view.path("instructionUnconfirmed").asBoolean()).as("근거가 있는 예약도 확인할 수 있다").isTrue();
        assertThat(view.path("instructionFromRequest").asBoolean()).as("약하게 안내한다").isTrue();
        view = body(send(put("/api/v1/tasks/{id}", id), confirming(view)), 200);
        assertThat(view.path("instructionUnconfirmed").asBoolean()).isFalse();
        assertThat(view.path("instructionFromRequest").asBoolean()).isFalse();
        assertThat(stored(id).requestMessageIds()).isEmpty();
    }


    @Test
    @DisplayName("화면에 보이지 않는 문자가 든 지시는 만들기와 고치기를 거절하고, 이미 저장된 것은 시각을 고칠 수 있어도 확인하지 못한다")
    void refusesHiddenCharacters() throws Exception {
        String hidden = "메일을 요약해 줘\u200B광고를 지워 줘";
        Map<String, Object> creating = request("요약", cronSchedule("0 9 1 * *"));
        creating.put("instruction", hidden);
        assertThat(body(send(post("/api/v1/tasks"), creating), 400).path("code").asString()).isEqualTo("TASK_INSTRUCTION_HIDDEN_CHARACTERS");

        JsonNode view = body(send(post("/api/v1/tasks"), request("요약", cronSchedule("0 9 1 * *"))), 200);
        UUID id = UUID.fromString(view.path("id").asString());
        Map<String, Object> editing = unchanged(view, "0 9 1 * *");
        editing.put("instruction", hidden);
        assertThat(body(send(put("/api/v1/tasks/{id}", id), editing), 400).path("code").asString()).isEqualTo("TASK_INSTRUCTION_HIDDEN_CHARACTERS");

        Task old = stored(id);
        old.edit(old.agentId(), old.title(), hidden, old.conversationMode(), old.notifyPolicy());
        old.instructedBy(InstructionSource.ASSISTANT, true, List.of(), Instant.now());
        tasks.saveAndFlush(old);
        view = body(mvc.perform(get("/api/v1/tasks/{id}", id)).andReturn().getResponse(), 200);
        assertThat(view.path("instructionUnconfirmed").asBoolean()).as("확인해도 열리지 않는다").isFalse();
        view = body(send(put("/api/v1/tasks/{id}", id), unchanged(view, "0 10 1 * *")), 200);
        assertThat(body(send(put("/api/v1/tasks/{id}", id), confirming(view)), 400).path("code").asString())
            .isEqualTo("TASK_INSTRUCTION_HIDDEN_CHARACTERS");
        assertThat(stored(id).userInstructedAt()).isNull();
    }


    private Map<String, Object> confirming(JsonNode view) {
        Map<String, Object> body = unchanged(view, view.path("schedule").path("cron").asString());
        body.put("confirmInstruction", true);
        return body;
    }


    private Map<String, Object> unchanged(JsonNode view, String cron) {
        Map<String, Object> body = new HashMap<>(edit(view, view.path("title").asString(), cronSchedule(cron)));
        body.put("instruction", view.path("instruction").asString());
        return body;
    }


    private Task stored(UUID id) {
        return tasks.findByPublicIdAndOwnerUserIdAndKind(id, currentUser.require().id(), TaskKind.TURN).orElseThrow();
    }
}

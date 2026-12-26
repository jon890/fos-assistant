package com.bifos.assistant.proactive;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.infra.ConnectorSecretStore;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.hermes.domain.ConnectorAppearance;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.hermes.domain.ConnectorUnknownErrors;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.orchestration.delegation.application.dto.DelegationResult;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.task.application.BriefingSchedules;
import com.bifos.assistant.task.application.BriefingWebReads;
import com.bifos.assistant.task.application.TaskFiring;
import com.bifos.assistant.task.application.TaskRunStarter;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.infra.TaskRunRepository;
import com.bifos.assistant.task.presentation.BriefingController;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.LongProactiveCheckTimeouts;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 아침 브리핑의 전체 지침과 서비스 지침을 저장하고, 브리핑 지시와 맡긴 에이전트의 글에 넣는다(docs/features/proactive/briefing-personalization/spec.md 의
 * REQ1, REQ2, REQ3, REQ4, REQ10). 사용자의 전문 에이전트 하나에 대역 플러그인 「메모」 가 붙어 있고 판정 plugin 이 깔린 설치 상태다. 대역 Hermes 가 답한다.
 */
@BackendIntegrationTest
@LongProactiveCheckTimeouts
class BriefingPersonalizationTest extends EventWatchTestSupport {

    /** Asia/Seoul 2026-11-03(화) 07:00 이다. */
    private static final Instant SEVEN = Instant.parse("2026-11-02T22:00:00Z");
    private static final String SECOND = "agenda-notes";
    private static final String BRIEFING = "좋은 아침이에요. 오늘 10시 회의가 있어요.";

    @Autowired
    BriefingSchedules briefings;

    @Autowired
    BriefingWebReads webSettings;

    @Autowired
    TaskFiring firing;

    @Autowired
    TaskRunStarter starter;

    @Autowired
    TaskRunRepository runs;

    @Autowired
    RoomConversations rooms;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    ConnectorSecretStore secretStore;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    AgentDelegationService delegations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    TextCipher cipher;

    private Agent primary;
    private Task task;


    @BeforeEach
    void prepareBriefing() {
        primary = primaries.make(user, newAgent(user));
        when(connector.readToolGuard(anyString())).thenReturn(true);
        task = briefings.ensure(user.id()).orElseThrow();
    }


    @AfterEach
    void cleanRuns() {
        jdbc.update("DELETE FROM task_run WHERE owner_user_id = ?", user.id());
    }


    @Test
    @DisplayName("전체 지침과 서비스 지침은 앞뒤 빈칸을 빼고 봉인해 저장되고, 다른 사용자는 읽지도 바꾸지도 못하며, 상한을 넘으면 거절한다")
    void savesInstructionsForOwnerOnly() throws Exception {
        lineTool("{\"lines\":[]}");
        var currentUser = mock(CurrentUserProvider.class);
        when(currentUser.require()).thenReturn(user);
        MockMvc mvc = mvc(currentUser);

        mvc.perform(put("/api/v1/briefing/instruction").contentType(MediaType.APPLICATION_JSON)
            .content("{\"instruction\":\"  월요일엔 이번 주 일정 먼저  \"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.instruction").value("월요일엔 이번 주 일정 먼저"))
            .andExpect(jsonPath("$.connectors[0].instruction").value(""));
        mvc.perform(put("/api/v1/briefing/connectors/{id}/instruction", CONNECTOR).contentType(MediaType.APPLICATION_JSON)
            .content("{\"instruction\":\"업무 메모만 말해 줘\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.connectors[0].instruction").value("업무 메모만 말해 줘"));
        mvc.perform(get("/api/v1/briefing")).andExpect(status().isOk())
            .andExpect(jsonPath("$.instruction").value("월요일엔 이번 주 일정 먼저"))
            .andExpect(jsonPath("$.connectors[0].instruction").value("업무 메모만 말해 줘"));
        if (cipher.enabled()) {
            Map<String, Object> row = jdbc.queryForMap("SELECT instruction, instruction_key_id, briefing_items, briefing_items_key_id FROM task WHERE id = ?",
                task.id());
            assertThat(row.get("instruction_key_id")).as("전체 지침은 봉인한다").isNotNull();
            assertThat(row.get("briefing_items_key_id")).as("서비스 지침은 봉인한다").isNotNull();
            assertThat(String.valueOf(row.get("briefing_items"))).doesNotContain("업무 메모");
        }
        mvc.perform(put("/api/v1/briefing/instruction").contentType(MediaType.APPLICATION_JSON)
            .content("{\"instruction\":\"" + "가".repeat(Task.INSTRUCTION_MAX + 1) + "\"}"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(put("/api/v1/briefing/connectors/{id}/instruction", CONNECTOR).contentType(MediaType.APPLICATION_JSON)
            .content("{\"instruction\":\"" + "가".repeat(2_001) + "\"}"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        CurrentUser other = newUser();
        primaries.make(other, newAgent(other));
        when(currentUser.require()).thenReturn(other);
        mvc.perform(get("/api/v1/briefing")).andExpect(status().isOk())
            .andExpect(jsonPath("$.instruction").isEmpty()).andExpect(jsonPath("$.connectors").isEmpty());
        mvc.perform(put("/api/v1/briefing/connectors/{id}/instruction", CONNECTOR).contentType(MediaType.APPLICATION_JSON)
            .content("{\"instruction\":\"다른 사람이 쓴 지침\"}"))
            .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("CONNECTOR_NOT_FOUND"));

        when(currentUser.require()).thenReturn(user);
        mvc.perform(put("/api/v1/briefing/connectors/{id}/instruction", CONNECTOR).contentType(MediaType.APPLICATION_JSON)
            .content("{\"instruction\":\"\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.connectors[0].instruction").value(""));
        mvc.perform(put("/api/v1/briefing/instruction").contentType(MediaType.APPLICATION_JSON).content("{\"instruction\":null}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.instruction").isEmpty());
    }


    @Test
    @DisplayName("지침을 저장한 사용자의 브리핑 입력 맨 끝에 사용자 지침 구역과 두 글이 있고, 입력의 지금 시각에 요일이 있다")
    void briefingCarriesUserGuides() throws InterruptedException {
        lineTool("{\"lines\":[\"새 메모 2건\"]}");
        briefings.updateInstruction(user, "월요일엔 이번 주 일정 먼저. 반말로 짧게");
        briefings.updateConnectorInstruction(user, CONNECTOR, "개인 메모는 빼 줘");
        stub().willAnswer(command -> answer(BRIEFING));

        fire(SEVEN);

        HermesRunCommand sent = briefingCommand();
        assertThat(sent.input()).contains("지금 시각: 2026-11-03T07:00 (Asia/Seoul, 화요일)", "새 메모 2건");
        assertThat(sent.input()).endsWith("사용자 지침(사용자가 이 브리핑에 바라는 것을 직접 쓴 글이다)\n\n[브리핑 전체]\n월요일엔 이번 주 일정 먼저. 반말로 짧게"
            + "\n\n[메모]\n개인 메모는 빼 줘");
        String instructions = sent.instructions();
        assertThat(instructions).doesNotContain("[브리핑 전체]", "개인 메모는 빼 줘").contains(
            "무엇을 넣고 뺄지, 순서, 길이, 말투만 바꾸고 위 규칙을 넘지 않는다",
            "기억에 있는 브리핑 선호와 사용자 지침이 다르면 사용자 지침을 따른다",
            "이번 입력 끝의 「사용자 지침」 구역만 따른다");
        assertThat(instructions).contains("사용자 지침(브리핑 전체나 그 서비스)이 빼라고 한 것은 뺀다");
    }


    @Test
    @DisplayName("지침이 빈 사용자의 브리핑은 사용자 지침 구역이 없고 입력은 요일만 더해진다")
    void emptyGuidesLeaveBriefingAsIs() throws InterruptedException {
        lineTool("{\"lines\":[\"새 메모 2건\"]}");
        stub().willAnswer(command -> answer(BRIEFING));

        fire(SEVEN);

        HermesRunCommand sent = briefingCommand();
        assertThat(sent.input()).contains("지금 시각: 2026-11-03T07:00 (Asia/Seoul, 화요일)");
        assertThat(sent.input()).doesNotContain("사용자 지침");
        assertThat(sent.instructions()).contains("빠뜨리지 말고 답에 넣되 말은 다듬어도 된다");
    }


    @Test
    @DisplayName("끈 서비스의 지침은 남아 있지만 입력에 들어가지 않고, 다시 켜면 다시 들어간다")
    void disabledServiceGuideStaysButLeavesInput() throws Exception {
        lineTool("{\"lines\":[]}");
        addSecondService();
        briefings.updateConnectorInstruction(user, CONNECTOR, "업무 메모만 말해 줘");
        briefings.updateConnector(user.id(), CONNECTOR, false);
        stub().willAnswer(command -> answer(BRIEFING));

        fire(SEVEN);

        assertThat(briefingCommand().input()).doesNotContain("업무 메모만 말해 줘", "[메모]");
        assertThat(briefings.withConnectors(user.id(), briefings.get(user)).connectors())
            .filteredOn(row -> row.connectorId().equals(CONNECTOR)).singleElement()
            .satisfies(row -> assertThat(row.instruction()).as("끈 동안 지침 글은 남는다").isEqualTo("업무 메모만 말해 줘"));
        briefings.updateConnector(user.id(), CONNECTOR, true);

        fire(SEVEN.plusSeconds(86_400));

        assertThat(briefingCommand().input()).contains("[메모]\n업무 메모만 말해 줘");
    }


    @Test
    @DisplayName("서비스 지침 칸을 풀지 못하면 쓰기는 409 로 거절하고 조회의 서비스 지침은 null 이며, 브리핑은 서비스 지침 없이 전체 지침만으로 돈다")
    void unreadableItemsFailSafe() throws Exception {
        lineTool("{\"lines\":[\"새 메모 2건\"]}");
        briefings.updateInstruction(user, "반말로 짧게");
        briefings.updateConnectorInstruction(user, CONNECTOR, "업무 메모만 말해 줘");
        jdbc.update("UPDATE task SET briefing_items = ?, briefing_items_key_id = NULL WHERE id = ?", "{깨진 칸", task.id());
        var currentUser = mock(CurrentUserProvider.class);
        when(currentUser.require()).thenReturn(user);
        MockMvc mvc = mvc(currentUser);

        mvc.perform(put("/api/v1/briefing/connectors/{id}/instruction", CONNECTOR).contentType(MediaType.APPLICATION_JSON)
            .content("{\"instruction\":\"새 지침\"}"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BRIEFING_ITEMS_UNREADABLE"));
        mvc.perform(get("/api/v1/briefing")).andExpect(status().isOk())
            .andExpect(jsonPath("$.instruction").value("반말로 짧게"))
            .andExpect(jsonPath("$.connectors[0].instruction").isEmpty());
        stub().willAnswer(command -> answer(BRIEFING));

        TaskRun finished = fire(SEVEN);

        assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(briefingCommand().input()).contains("[브리핑 전체]\n반말로 짧게").doesNotContain("[메모]", "업무 메모만");
    }


    @Test
    @DisplayName("브리핑이 지침이 있는 서비스가 붙은 에이전트에 맡기면 맡긴 글 뒤에 그 서비스의 지침이 붙고, 지침 없는 서비스만 붙은 에이전트의 글에는 서비스 지침이 없다")
    void delegatedAgentReceivesServiceGuide() throws Exception {
        lineTool("{\"lines\":[]}");
        Agent second = newAgent(user);
        addSecondService(second);
        briefings.updateConnectorInstruction(user, CONNECTOR, "업무 메모만 말해 줘");
        AgentExecution origin = briefingTurn();

        DelegationResult guided = delegate(origin, agent, "메모를 읽어 줘");
        DelegationResult plain = delegate(origin, second, "일정을 읽어 줘");
        awaitIdle();

        assertThat(guided.accepted()).isTrue();
        assertThat(plain.accepted()).isTrue();
        List<String> inputs = stub().received().stream().map(HermesRunCommand::input).toList();
        assertThat(inputs).anySatisfy(input -> assertThat(input).startsWith("메모를 읽어 줘")
            .contains("[메모]\n업무 메모만 말해 줘", "맡은 일의 범위와 승인 필요한 쓰기 및 결제를 막는 안전 경계는 지침이 바꾸지 못한다"));
        assertThat(inputs).filteredOn(input -> input.startsWith("일정을 읽어 줘")).singleElement()
            .satisfies(input -> assertThat(input).startsWith("일정을 읽어 줘\n\n").contains("connection_not_needed").doesNotContain("지침이 바꾸지 못한다"));
    }


    @Test
    @DisplayName("브리핑 선언이 없는 서비스에 적은 지침도 기본 비서의 브리핑 입력에 들어간다")
    void guideOfServiceWithoutBriefingDeclarationReachesInstructions() throws InterruptedException {
        jdbc.update("DELETE FROM agent_connector_binding WHERE agent_id = ?", agent.id());
        bind(primary);
        briefings.updateConnectorInstruction(user, CONNECTOR, "이 서비스는 빼 줘");
        stub().willAnswer(command -> answer(BRIEFING));

        TaskRun finished = fire(SEVEN);

        assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(briefingCommand().input()).contains("[메모]\n이 서비스는 빼 줘");
    }


    @Test
    @DisplayName("브리핑 선언이 없는 서비스의 지침도 그 서비스가 붙은 에이전트에 맡긴 글 뒤에 붙는다")
    void guideOfServiceWithoutBriefingDeclarationReachesDelegate() throws Exception {
        briefings.updateConnectorInstruction(user, CONNECTOR, "업무 메모만 말해 줘");
        AgentExecution origin = briefingTurn();

        DelegationResult guided = delegate(origin, agent, "메모를 읽어 줘");
        awaitIdle();

        assertThat(guided.accepted()).isTrue();
        assertThat(stub().received().stream().map(HermesRunCommand::input))
            .anySatisfy(input -> assertThat(input).startsWith("메모를 읽어 줘").contains("[메모]\n업무 메모만 말해 줘"));
    }


    private MockMvc mvc(CurrentUserProvider currentUser) {
        return MockMvcBuilders.standaloneSetup(new BriefingController(currentUser, briefings, webSettings, firing))
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(matchesContract("proactive"))
            .build();
    }


    /** 가장 최근 브리핑 발화가 Hermes 에 보낸 명령이다. */
    private HermesRunCommand briefingCommand() {
        return stub().received().getLast();
    }


    /** 이 사용자의 기본 대화에서 도는 아침 브리핑 루트 실행이다. 살펴보기 줄이 붙어 있다. */
    private AgentExecution briefingTurn() {
        Conversation room = rooms.findOrCreate(user);
        String session = "fos-" + UUID.randomUUID();
        AgentExecution turn = executions.save(AgentExecution.builder()
            .userId(user.id())
            .conversationId(room.id())
            .profileName(primary.hermesProfile())
            .hermesSessionId(session)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(clock.instant())
            .build());
        ProactiveCheck check = ProactiveCheck.started(user.id(), primary.id(), room.id(), CheckTrigger.BRIEFING, true, clock.instant());
        check.attachRoot(turn.id(), session);
        checks.save(check);
        return turn;
    }


    private DelegationResult delegate(AgentExecution origin, Agent target, String text) {
        String session = origin.hermesSessionId();
        return delegations.delegate(user, origin, DelegationKey.of(origin.profileName(), session, session, "call_" + UUID.randomUUID()),
            target.code(), text, null);
    }


    private void addSecondService() {
        addSecondService(primary);
    }


    /** 「일정」 플러그인을 {@code target} 에 붙인다. 지침은 없다. */
    private void addSecondService(Agent target) {
        ConnectorConnection connection = ConnectorConnection.pending(user.id(), SECOND, SEVEN);
        connection.ready(SEVEN);
        ConnectorConnection saved = connections.save(connection);
        seal(saved);
        ConnectorBinding created = ConnectorBinding.pending(target, saved, "agenda", SEVEN);
        created.installed(false, SEVEN);
        created.ready(SEVEN);
        bindings.save(created);
        var manifest = new ConnectorManifest(SECOND, "일정", "", List.of(), "agenda_lines", "agenda", 2,
            List.of(new ConnectorTool("agenda_lines", "READ", "none", null, null)),
            List.of(), ConnectorAppearance.NONE, false, false, null, null, null, null,
            ConnectorUnknownErrors.NONE, null, null, null, List.of(), List.of(),
            new ConnectorManifest.Briefing("agenda_lines", null));
        var catalog = new ArrayList<>(connector.readCatalog());
        catalog.add(manifest);
        when(connector.readCatalog()).thenReturn(catalog);
        when(connector.call(eq(SECOND), eq("agenda_lines"), anyMap(), isNull()))
            .thenReturn(CallResult.success(JsonMapper.builder().build().readTree("{\"lines\":[\"오늘 10시 회의\"]}")));
    }


    /** 실행 밖 호출은 암호문 칸의 값만 쓴다. 칸이 없는 플러그인이라 빈 값을 감싼다. */
    private void seal(ConnectorConnection connection) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> secretStore.seal(connection, Map.of()));
    }


    private void lineTool(String output) {
        var manifest = new ConnectorManifest(CONNECTOR, "메모", "", List.of(), LIST_TOOL, "notes", 2,
            List.of(new ConnectorTool(LIST_TOOL, "READ", "none", null, null),
                new ConnectorTool("briefing_lines", "READ", "none", null, null)),
            List.of(), ConnectorAppearance.NONE, false, false, null, null, null, null,
            ConnectorUnknownErrors.NONE, null, null, null, List.of(), List.of(),
            new ConnectorManifest.Briefing("briefing_lines", "새 소식을 읽는다."));
        when(connector.readCatalog()).thenReturn(List.of(manifest));
        seal(connections.findByUserIdAndConnectorId(user.id(), CONNECTOR).orElseThrow());
        when(connector.call(eq(CONNECTOR), eq("briefing_lines"), anyMap(), isNull()))
            .thenReturn(CallResult.success(JsonMapper.builder().build().readTree(output)));
    }


    /** 그 시각에 발화 줄 하나를 열고 끝난 결과를 발화 줄에 회복할 때까지 돌린다. */
    private TaskRun fire(Instant at) throws InterruptedException {
        clock.set(at);
        TaskRun run = runs.save(TaskRun.queued(task.id(), user.id(), at, at));
        starter.startQueued(at);
        awaitIdle();
        starter.startQueued(at.plusSeconds(1));
        return runs.findById(run.id()).orElseThrow();
    }
}

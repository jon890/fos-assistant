package com.bifos.assistant.proactive;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.mockito.Mockito.mock;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.hermes.domain.ConnectorAppearance;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.hermes.domain.ConnectorUnknownErrors;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunEvent;
import com.bifos.assistant.hermes.infra.client.HermesRunEventStream;
import com.bifos.assistant.runtime.domain.ToolDetailScope;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.infra.repository.NotificationRepository;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.task.presentation.BriefingController;
import com.bifos.assistant.task.application.BriefingSchedules;
import com.bifos.assistant.task.application.BriefingWebReads;
import com.bifos.assistant.task.application.TaskFiring;
import com.bifos.assistant.connector.briefing.application.BriefingConnections;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.testsupport.PersonalAccountChoice;
import com.bifos.assistant.usage.quota.application.DailyQuotaService;
import java.util.Map;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import com.bifos.assistant.connector.connection.infra.ConnectorSecretStore;
import com.bifos.assistant.task.application.TaskRunStarter;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.LongProactiveCheckTimeouts;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 아침 브리핑 발화가 기본 대화에서 살펴보기 계기 BRIEFING 으로 돌아 답 하나와 푸시 한 줄을 남긴다(docs/features/chat/single-chat-ui/spec.md 의
 * REQ11, REQ12). 사용자의 전문 에이전트 하나에 대역 플러그인 연결이 붙어 있고 판정 plugin 이 깔린 설치 상태다. 대역 Hermes 가 답한다.
 */
@BackendIntegrationTest
@LongProactiveCheckTimeouts
class BriefingRunTest extends EventWatchTestSupport {

    /** Asia/Seoul 2026-11-03 07:00 이다. */
    private static final Instant SEVEN = Instant.parse("2026-11-02T22:00:00Z");
    private static final String SECOND = "agenda-notes";
    private static final String RECONNECT_REQUIRED = "{\"auth\":{\"method\":\"oauth\",\"provider\":\"demo\",\"reconnectRequired\":true}}";
    private static final String BRIEFING = "좋은 아침이에요. 오늘 10시 회의 전에 답장할 메일이 하나 있어요.";

    @Autowired
    DailyQuotaService quotas;

    @Autowired
    ApplicationContext context;

    @Autowired
    NotificationRepository notifications;

    @Autowired
    ConnectorSecretStore secretStore;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    BriefingSchedules briefings;

    @Autowired
    BriefingConnections connected;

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
    ChatMessageRepository messages;

    @Autowired
    ChatService chat;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    HermesRunEventStream eventStream;

    @Autowired
    TurnCancellation turns;

    private Agent primary;
    private Task task;


    @BeforeEach
    void prepareBriefing() {
        primary = primaries.make(user, newAgent(user));
        when(connector.readToolGuard(anyString())).thenReturn(true);
        task = briefings.ensure(user.id()).orElseThrow();
    }


    @Test
    @DisplayName("주인의 하루 한도가 다했으면 브리핑은 살펴보기 줄 없이 새 까닭으로 건너뛰고, 자기 구독이 있으면 그 구독으로 돈다")
    void skipsOrSwitchesWhenSharedQuotaIsExhausted() throws InterruptedException {
        quotas.changeLimit(user.id(), 0L);

        TaskRun skipped = fire(SEVEN);

        assertThat(skipped.status()).isEqualTo(TaskRunStatus.SKIPPED);
        assertThat(skipped.reason()).isEqualTo(TaskRunReason.SHARED_QUOTA_EXHAUSTED);
        assertThat(skipped.proactiveCheckId()).isNull();
        assertThat(stub().received()).isEmpty();
        assertThat(notifications.findAll().stream().filter(notification -> notification.userId().equals(user.id()))).as("브리핑의 건너뜀도 알린다")
            .singleElement().satisfies(notification -> {
                assertThat(notification.kind()).isEqualTo(NotificationKind.TASK_SKIPPED);
                assertThat(notification.body()).contains("한국 시간 0시부터");
            });

        PersonalAccountChoice account = new PersonalAccountChoice(context, user, primary);
        try {
            answerWith(BRIEFING);
            assertThat(fire(SEVEN.plusSeconds(86_400)).status()).isEqualTo(TaskRunStatus.SUCCEEDED);
            assertThat(stub().received()).extracting(HermesRunCommand::provider).containsOnly(PersonalAccountChoice.PERSONAL_PROVIDER);
            assertThat(notifications.findAll().stream().filter(notification -> notification.userId().equals(user.id())))
                .extracting(notification -> notification.kind()).as("넘어간 것도 한 번 알린다").contains(NotificationKind.SHARED_QUOTA_SWITCHED);
        } finally {
            awaitIdle();
            account.clear();
        }
    }


    @Test
    @DisplayName("7시 브리핑은 기본 대화에 답 하나와 첫 안내 줄을 남기고 MORNING_BRIEFING 한 건을 만든다. 옮긴 줄과 알림 줄은 없고 둘째 날은 안내 줄이 없다")
    void leavesAnswerAndPushInRoom() throws InterruptedException {
        answerWith(BRIEFING);

        TaskRun finished = fire(SEVEN);
        // 알림 줄과 옮긴 줄은 가상 스레드가 적는다. 다 끝난 뒤에도 답과 안내 줄만 있어야 한다
        awaitIdle();

        assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        Conversation room = rooms.find(user.id()).orElseThrow();
        List<ChatMessage> history = messages.findByConversationIdOrderByIdAsc(room.id());
        assertThat(history).extracting(ChatMessage::role).containsExactly(MessageRole.ASSISTANT, MessageRole.SYSTEM);
        assertThat(history.getFirst().content()).isEqualTo(BRIEFING);
        assertThat(history.getFirst().executionId()).as("작업 과정을 여는 실행 번호").isNotNull();
        assertThat(history.getLast().content()).contains("설정의 「아침 브리핑」");
        // 제목과 본문은 암호문으로 저장되므로 저장소로 읽어 푼 글을 본다(ADR-20261008 / data-encryption).
        assertThat(notifications.findAll())
            .filteredOn(notification -> notification.userId().equals(user.id()))
            .singleElement()
            .satisfies(notification -> {
                assertThat(notification.kind()).isEqualTo(NotificationKind.MORNING_BRIEFING);
                assertThat(notification.body()).as("요약 줄이 없으면 정한 글이다").isEqualTo("오늘 아침 브리핑이 도착했어요");
                assertThat(notification.targetPublicId()).as("누르면 기본 대화").isEqualTo(room.publicId());
            });
        HermesRunCommand sent = stub().received().getLast();
        assertThat(sent.input()).contains("지금 시각: 2026-11-03T07:00 (Asia/Seoul, 화요일)", agent.code())
            .doesNotContain(primary.code() + ",");
        assertThat(sent.instructions()).contains("아침 브리핑", "# 맡길 수 있는 에이전트", "줄 목록 결과 블록(<result>) 하나에", "# 정리된 결과")
            .doesNotContain("<fos-check-result>");
        assertThat(sent.instructions()).as("연결하지 않은 사이트가 든 목록은 넣지 않는다").contains("# 작업 지식").doesNotContain("공용 playbook: ");
        ProactiveCheck check = checks.findById(finished.proactiveCheckId()).orElseThrow();
        assertThat(check.trigger()).isEqualTo(CheckTrigger.BRIEFING);
        assertThat(check.conversationId()).isEqualTo(room.id());
        assertThat(check.delegateAgentIds()).containsExactly(agent.id());
        assertThat(check.writesAllowed()).as("쓰기는 승인 카드로 간다").isTrue();

        fire(SEVEN.plusSeconds(86_400));

        assertThat(messages.findByConversationIdOrderByIdAsc(room.id()))
            .filteredOn(message -> message.content().contains("설정의 「아침 브리핑」"))
            .as("끄는 길 안내는 첫 브리핑 뒤에만")
            .hasSize(1);
    }


    @Test
    @DisplayName("06:00 에 끝난 브리핑은 대화에 바로 남고 MORNING_BRIEFING 알림은 07:00 에 나가도록 미뤄 둔다")
    void quietHoursDeferPushToSeven() throws InterruptedException {
        answerWith(BRIEFING);

        fire(SEVEN.minusSeconds(3_600));

        assertThat(messages.findByConversationIdOrderByIdAsc(rooms.find(user.id()).orElseThrow().id()))
            .extracting(ChatMessage::content)
            .contains(BRIEFING);
        assertThat(notifications.findAll())
            .filteredOn(notification -> notification.userId().equals(user.id()))
            .singleElement()
            .satisfies(notification -> {
                assertThat(notification.kind()).isEqualTo(NotificationKind.MORNING_BRIEFING);
                assertThat(notification.deferred()).as("07시까지 목록과 푸시에 나오지 않는다").isTrue();
                assertThat(jdbc.queryForObject("SELECT deliver_after FROM notification WHERE id = ?", Timestamp.class,
                    notification.id()).toInstant()).as("보낼 시각").isEqualTo(SEVEN);
            });
    }


    @Test
    @DisplayName("브리핑 답 끝의 요약 줄은 대화에 남지 않고 MORNING_BRIEFING 알림 본문이 된다")
    void summaryLineBecomesPushBody() throws InterruptedException {
        answerWith(BRIEFING + "\n\n<notice>회의 1건, 답장할 메일 1건</notice>");

        fire(SEVEN);
        awaitIdle();

        Conversation room = rooms.find(user.id()).orElseThrow();
        assertThat(messages.findByConversationIdOrderByIdAsc(room.id()))
            .filteredOn(message -> message.role() == MessageRole.ASSISTANT)
            .singleElement()
            .extracting(ChatMessage::content)
            .isEqualTo(BRIEFING);
        assertThat(notifications.findAll())
            .filteredOn(notification -> notification.userId().equals(user.id()))
            .singleElement()
            .satisfies(notification -> {
                assertThat(notification.kind()).isEqualTo(NotificationKind.MORNING_BRIEFING);
                assertThat(notification.body()).isEqualTo("회의 1건, 답장할 메일 1건");
                assertThat(notification.targetPublicId()).as("누르면 기본 대화").isEqualTo(room.publicId());
            });
        assertThat(stub().received().getLast().instructions()).as("요약 줄을 쓰라는 지시").contains("<notice>");
    }


    @Test
    @DisplayName("셸을 부르려다 막힌 시도만 있는 브리핑 뒤에는 셸 사용 알림이 없고 MORNING_BRIEFING 하나만 남는다")
    void blockedShellAttemptLeavesNoShellNotice() throws InterruptedException {
        answerWith(BRIEFING);
        doAnswer(invocation -> {
            Consumer<HermesRunEvent> onEvent = invocation.getArgument(3);
            onEvent.accept(new HermesRunEvent("tool.started", null, "terminal", "call-shell", null, null));
            onEvent.accept(new HermesRunEvent("tool.started", null, "read_file", "call-file", null, null));
            return null;
        })
            .when(eventStream)
            .open(any(), any(), any(), any(), any(), any(ToolDetailScope.class));

        fire(SEVEN);
        awaitIdle();

        assertThat(notifications.findAll())
            .filteredOn(notification -> notification.userId().equals(user.id()))
            .extracting(notification -> notification.kind())
            .containsExactly(NotificationKind.MORNING_BRIEFING);
    }


    @Test
    @DisplayName("[SILENT] 로 답한 브리핑은 대화와 알림을 남기지 않는다")
    void silentLeavesNothing() throws InterruptedException {
        answerWith("  [SILENT]\n");

        TaskRun finished = fire(SEVEN);

        assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(messages.findByConversationIdOrderByIdAsc(rooms.find(user.id()).orElseThrow().id())).isEmpty();
        assertThat(notificationCount(user)).isZero();
    }


    @Test
    @DisplayName("기본 비서에만 붙은 서비스의 줄로 브리핑하고 무소식 답은 참고가 아닌 줄로 바꾼다")
    void primaryOnlyConnectionSuppliesFallback() throws InterruptedException {
        jdbc.update("DELETE FROM agent_connector_binding WHERE agent_id = ?", agent.id());
        bind(primary);
        var connection = lineTool("{\"lines\":[\"새 소식\",{\"text\":\"기준 날짜 2026-10-31\",\"reference\":true}]}");
        answerWith("[SILENT]");

        TaskRun finished = fire(SEVEN);

        assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        verify(connector).call(eq(CONNECTOR), eq("briefing_lines"), anyMap(), isNull());
        HermesRunCommand sent = stub().received().getLast();
        assertThat(sent.input()).contains("어제: 2026-11-02", "<external-data>\n플러그인 브리핑 줄",
            "기본 비서가 직접 읽는다", "[참고] 기준 날짜", "플러그인 브리핑 안내", "새 소식을 읽는다.", "code: 없음");
        assertThat(sent.instructions()).contains("빠뜨리지 말고", "[SILENT]로 답하지 않는다", "어제보다 앞");
        assertThat(messages.findByConversationIdOrderByIdAsc(rooms.find(user.id()).orElseThrow().id()))
            .filteredOn(message -> message.role() == MessageRole.ASSISTANT)
            .extracting(ChatMessage::content).containsExactly("메모: 새 소식");
        assertThat(notificationCount(user)).isEqualTo(1);
        assertThat(checks.findById(finished.proactiveCheckId()).orElseThrow().delegateAgentIds()).isEmpty();
    }


    @Test
    @DisplayName("서비스를 모두 끄면 줄을 부르지 않고 다시 켜면 브리핑한다")
    void disabledConnectionDoesNotContribute() throws InterruptedException {
        var connection = lineTool("{\"lines\":[\"새 소식\"]}");
        briefings.updateConnector(user.id(), CONNECTOR, false);

        TaskRun skipped = fire(SEVEN);

        assertThat(skipped.reason()).isEqualTo(TaskRunReason.NO_CONNECTIONS);
        verify(connector, never()).call(eq(CONNECTOR), eq("briefing_lines"), anyMap(), isNull());
        briefings.updateConnector(user.id(), CONNECTOR, true);
        answerWith(BRIEFING);
        TaskRun finished = fire(SEVEN.plusSeconds(86_400));

        assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        verify(connector).call(eq(CONNECTOR), eq("briefing_lines"), anyMap(), isNull());
        assertThat(checks.findById(finished.proactiveCheckId()).orElseThrow().delegateAgentIds()).containsExactly(agent.id());
        assertThat(messages.findByConversationIdOrderByIdAsc(rooms.find(user.id()).orElseThrow().id()))
            .filteredOn(message -> message.role() == MessageRole.ASSISTANT)
            .extracting(ChatMessage::content).containsExactly(BRIEFING);
    }


    @Test
    @DisplayName("다른 서비스가 켜진 날 끈 서비스의 안내는 입력에 없고 보지 않는 서비스로 적히며, 다시 켜면 안내가 들어간다. 권한이 만료된 서비스를 꺼도 같다")
    void disabledConnectionGuideLeavesInput() throws InterruptedException {
        lineTool("{\"lines\":[]}");
        ConnectorConnection second = ConnectorConnection.pending(user.id(), SECOND, SEVEN);
        second.ready(SEVEN);
        seal(connections.save(second));
        ConnectorBinding secondBinding = ConnectorBinding.pending(primary, second, "agenda", SEVEN);
        secondBinding.installed(false, SEVEN);
        secondBinding.ready(SEVEN);
        bindings.save(secondBinding);
        var secondManifest = new ConnectorManifest(SECOND, "일정", "", List.of(), "agenda_lines", "agenda", 2,
            List.of(new ConnectorTool("agenda_lines", "READ", "none", null, null)),
            List.of(), ConnectorAppearance.NONE, false, false, null, null, null, null,
            ConnectorUnknownErrors.NONE, null, null, null, List.of(), List.of(),
            new ConnectorManifest.Briefing("agenda_lines", null));
        var catalog = new ArrayList<>(connector.readCatalog());
        catalog.add(secondManifest);
        when(connector.readCatalog()).thenReturn(catalog);
        when(connector.call(eq(SECOND), eq("agenda_lines"), anyMap(), isNull()))
            .thenReturn(CallResult.success(JsonMapper.builder().build().readTree("{\"lines\":[\"오늘 10시 회의\"]}")));
        answerWith(BRIEFING);
        briefings.updateConnector(user.id(), CONNECTOR, false);

        fire(SEVEN);

        assertThat(stub().received().getLast().input()).contains("오늘 10시 회의", "브리핑에서 보지 않는 서비스: 메모")
            .doesNotContain("새 소식을 읽는다.", "플러그인 브리핑 안내");
        briefings.updateConnector(user.id(), CONNECTOR, true);

        fire(SEVEN.plusSeconds(86_400));

        assertThat(stub().received().getLast().input()).contains("플러그인 브리핑 안내", "새 소식을 읽는다.")
            .doesNotContain("브리핑에서 보지 않는 서비스");
        jdbc.update("UPDATE connector_connection SET status = 'PENDING', fields = ? WHERE id = ?", RECONNECT_REQUIRED,
            connections.findByUserIdAndConnectorId(user.id(), CONNECTOR).orElseThrow().id());
        briefings.updateConnector(user.id(), CONNECTOR, false);
        fire(SEVEN.plusSeconds(2 * 86_400));
        assertThat(stub().received().getLast().input()).as("만료된 서비스도 끄면 다시 연결하라고 하지 않고 읽지 않게 한다")
            .contains("브리핑에서 보지 않는 서비스: 메모").doesNotContain("다시 연결해야 하는 서비스: ");
    }


    @Test
    @DisplayName("꺼진 일정에서도 서비스 설정을 바꾸며, 해제 후 다시 연결해도 꺼짐을 보존한다")
    void connectionSettingSurvivesReconnect() throws Exception {
        var connection = lineTool("{\"lines\":[]}");
        briefings.update(user, false, "07:00");
        var currentUser = mock(CurrentUserProvider.class);
        when(currentUser.require()).thenReturn(user);
        var mvc = MockMvcBuilders.standaloneSetup(new BriefingController(currentUser, briefings, webSettings, firing))
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(matchesContract("proactive"))
            .build();

        mvc.perform(get("/api/v1/briefing")).andExpect(status().isOk())
            .andExpect(jsonPath("$.enabled").value(false))
            .andExpect(jsonPath("$.connectors[0].enabled").value(true));
        mvc.perform(put("/api/v1/briefing/connectors/{id}", CONNECTOR)
            .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.connectors[0].enabled").value(false));

        connection.disconnected(SEVEN);
        connections.saveAndFlush(connection);
        mvc.perform(get("/api/v1/briefing")).andExpect(jsonPath("$.connectors").isEmpty());
        connection.ready(SEVEN);
        connections.saveAndFlush(connection);
        mvc.perform(get("/api/v1/briefing")).andExpect(jsonPath("$.connectors[0].enabled").value(false));

        var other = newUser();
        when(currentUser.require()).thenReturn(other);
        mvc.perform(put("/api/v1/briefing/connectors/{id}", CONNECTOR)
            .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
            .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("CONNECTOR_NOT_FOUND"));
        assertThat(connections.findById(connection.id()).orElseThrow().briefingEnabled()).isFalse();
    }


    @Test
    @DisplayName("참고 줄만 있고 모델이 무소식이면 답과 알림을 남기지 않는다")
    void referenceLineAloneLeavesNothing() throws InterruptedException {
        lineTool("{\"lines\":[{\"text\":\"2026-10-31 기준 소식\",\"reference\":true}]}");
        answerWith("[SILENT]");

        fire(SEVEN);

        assertThat(stub().received().getLast().input()).contains("[참고] 2026-10-31 기준 소식");
        assertThat(messages.findByConversationIdOrderByIdAsc(rooms.find(user.id()).orElseThrow().id())).isEmpty();
        assertThat(notificationCount(user)).isZero();
    }


    /** 실행 밖 호출은 암호문 칸의 값만 쓴다. 칸이 없는 플러그인이라 빈 값을 감싼다. */
    private void seal(ConnectorConnection connection) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> secretStore.seal(connection, Map.of()));
    }


    private ConnectorConnection lineTool(String output) {
        var manifest = new ConnectorManifest(CONNECTOR, "메모", "", List.of(), LIST_TOOL, "notes", 2,
            List.of(new ConnectorTool(LIST_TOOL, "READ", "none", null, null),
                new ConnectorTool("briefing_lines", "READ", "none", null, null)),
            List.of(), ConnectorAppearance.NONE, false, false, null, null, null, null,
            ConnectorUnknownErrors.NONE, null, null, null, List.of(), List.of(),
            new ConnectorManifest.Briefing("briefing_lines", "새 소식을 읽는다."));
        when(connector.readCatalog()).thenReturn(List.of(manifest));
        ConnectorConnection connection = connections.findByUserIdAndConnectorId(user.id(), CONNECTOR).orElseThrow();
        seal(connection);
        when(connector.call(eq(CONNECTOR), eq("briefing_lines"), anyMap(), isNull()))
            .thenReturn(CallResult.success(JsonMapper.builder().build().readTree(output)));
        return connection;
    }


    @Test
    @DisplayName("맡길 연결이 없으면 Hermes 를 부르지 않고 NO_CONNECTIONS 로 건너뛴다")
    void noConnectionsSkipsBeforeHermes() throws InterruptedException {
        jdbc.update("DELETE FROM agent_connector_binding WHERE agent_id = ?", agent.id());

        TaskRun finished = fire(SEVEN);

        assertThat(finished.status()).isEqualTo(TaskRunStatus.SKIPPED);
        assertThat(finished.reason()).isEqualTo(TaskRunReason.NO_CONNECTIONS);
        assertThat(stub().received()).isEmpty();
        assertThat(notificationCount(user)).isZero();
    }


    /** 하나뿐인 연결이 놓인 자리다. 붙은 에이전트가 있고 켜져 있고 브리핑에 켜 둔 것만 브리핑이 닿는다. */
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
        켜진 에이전트에 붙은 연결           | SELECT 1 | true
        에이전트에서 직접 뗀 연결           | DELETE FROM agent_connector_binding WHERE agent_id = :agent | false
        꺼진 에이전트에만 붙은 연결         | UPDATE agent SET enabled = false WHERE id = :agent | false
        지운 에이전트에만 붙은 연결         | UPDATE agent SET deleted_at = created_at WHERE id = :agent | false
        브리핑에서 끈 연결                  | UPDATE connector_connection SET briefing_enabled = false WHERE user_id = :user | false
        """)
    @DisplayName("브리핑이 닿는 연결이면 준비된 것은 읽고 권한이 만료된 것은 다시 연결하라고 알리며, 닿지 않는 연결은 읽지도 알리지도 않는다")
    void readsAndTellsBySameReach(String place, String change, boolean reached) throws InterruptedException {
        if (!change.startsWith("SELECT")) {
            jdbc.update(change.replace(":agent", agent.id().toString()).replace(":user", user.id().toString()));
        }
        answerWith(BRIEFING);

        TaskRun ready = fire(SEVEN);

        assertThat(ready.reason()).as("준비된 연결").isEqualTo(reached ? null : TaskRunReason.NO_CONNECTIONS);
        if (reached) {
            assertThat(stub().received().getLast().input()).contains(agent.code()).doesNotContain("다시 연결해야 하는 서비스: ");
        }
        expire();

        TaskRun expired = fire(SEVEN.plusSeconds(86_400));

        assertThat(expired.reason()).as("만료된 연결").isEqualTo(reached ? null : TaskRunReason.NO_CONNECTIONS);
        if (reached) {
            assertThat(stub().received().getLast().input()).contains("다시 연결해야 하는 서비스: ").doesNotContain(agent.code());
        }
        assertThat(connected.listed(user.id())).as("만료된 연결도 설정에 남아 끄거나 켤 수 있다").singleElement()
            .satisfies(connection -> assertThat(connection.reconnectRequired()).isTrue());
    }


    @Test
    @DisplayName("연결을 마친 적 없거나 사용자가 끊은 연결은 설정에 보이지 않고 브리핑이 알리지도 않는다")
    void unfinishedOrDisconnectedConnectionIsNotTold() throws InterruptedException {
        jdbc.update("UPDATE connector_connection SET status = 'PENDING' WHERE user_id = ?", user.id());
        assertThat(fire(SEVEN).reason()).isEqualTo(TaskRunReason.NO_CONNECTIONS);
        assertThat(connected.listed(user.id())).isEmpty();
        expire();
        jdbc.update("UPDATE connector_connection SET status = 'DISCONNECTED' WHERE user_id = ?", user.id());
        assertThat(fire(SEVEN.plusSeconds(86_400)).reason()).isEqualTo(TaskRunReason.NO_CONNECTIONS);
        assertThat(connected.listed(user.id())).isEmpty();
    }


    private void expire() {
        jdbc.update("UPDATE connector_connection SET status = 'PENDING', fields = ? WHERE user_id = ?", RECONNECT_REQUIRED, user.id());
    }


    @Test
    @DisplayName("기본 비서에만 켜진 연결이 있으면 맡길 곳, 브리핑 줄, 웹 서비스가 없어도 브리핑이 돌아 Hermes 를 부른다")
    void primaryOnlyConnectionOpensBriefing() throws InterruptedException {
        jdbc.update("DELETE FROM agent_connector_binding WHERE agent_id = ?", agent.id());
        bind(primary);
        answerWith(BRIEFING);

        TaskRun finished = fire(SEVEN);

        assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(stub().received().getLast().input()).contains("code: 없음");
    }


    @Test
    @DisplayName("기본 비서에 붙은 연결이 브리핑에서 꺼져 있으면 Hermes 를 부르지 않고 NO_CONNECTIONS 로 건너뛴다")
    void primaryOnlyDisabledConnectionSkips() throws InterruptedException {
        jdbc.update("DELETE FROM agent_connector_binding WHERE agent_id = ?", agent.id());
        bind(primary);
        briefings.updateConnector(user.id(), CONNECTOR, false);

        TaskRun finished = fire(SEVEN);

        assertThat(finished.status()).isEqualTo(TaskRunStatus.SKIPPED);
        assertThat(finished.reason()).isEqualTo(TaskRunReason.NO_CONNECTIONS);
        assertThat(stub().received()).isEmpty();
    }


    @Test
    @DisplayName("다른 사용자가 브리핑에서 끈 서비스는 내 브리핑의 보지 않는 서비스에 들어가지 않는다")
    void othersDisabledServiceStaysOutOfMyBriefing() throws InterruptedException {
        var other = newUser();
        Instant now = clock.instant();
        ConnectorConnection connection = ConnectorConnection.pending(other.id(), "other-notes", now);
        connection.ready(now);
        ConnectorBinding created = ConnectorBinding.pending(newAgent(other), connections.save(connection), "other", now);
        created.installed(false, now);
        created.ready(now);
        bindings.save(created);
        briefings.updateConnector(other.id(), "other-notes", false);
        answerWith(BRIEFING);

        TaskRun finished = fire(SEVEN);

        assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(stub().received().getLast().input()).doesNotContain("other-notes", "브리핑에서 보지 않는 서비스");
        jdbc.update("DELETE FROM agent_connector_binding WHERE connection_id IN"
            + " (SELECT id FROM connector_connection WHERE user_id = ?)", other.id());
        jdbc.update("DELETE FROM connector_connection WHERE user_id = ?", other.id());
    }


    @Test
    @DisplayName("기본 비서와 전문 에이전트에 모두 붙은 서비스는 안내 제목에 기본 비서가 직접 읽는다고 적고 맡길 code 를 적지 않는다")
    void serviceOnBothIsHeadedAsDirectRead() throws InterruptedException {
        bind(primary);
        lineTool("{\"lines\":[\"새 메모 2건\"]}");
        answerWith(BRIEFING);

        fire(SEVEN);

        assertThat(stub().received().getLast().input()).contains("메모 (기본 비서가 직접 읽는다)")
            .doesNotContain("메모 (" + agent.code());
    }


    @Test
    @DisplayName("기본 비서의 profile 에 판정 plugin 이 없으면 BLOCKED 로 건너뛴다")
    void missingToolGuardBlocks() throws InterruptedException {
        when(connector.readToolGuard(primary.hermesProfile())).thenReturn(false);

        TaskRun finished = fire(SEVEN);

        assertThat(finished.reason()).isEqualTo(TaskRunReason.BLOCKED);
        assertThat(stub().received()).isEmpty();
    }


    @Test
    @DisplayName("살펴보기의 도구 호출 상한을 넘어도 브리핑은 멈추지 않는다")
    void briefingIgnoresToolLimit() throws InterruptedException {
        answerWith(BRIEFING);
        HermesRunEvent[] tools = new HermesRunEvent[60];
        for (int i = 0; i < tools.length; i++) {
            tools[i] = new HermesRunEvent("tool.started", null, "mcp__fos_assistant__agent_status", "call-" + i, null, null);
        }
        doAnswer(invocation -> {
            Consumer<HermesRunEvent> onEvent = invocation.getArgument(3);
            for (HermesRunEvent event : tools) {
                onEvent.accept(event);
            }
            return null;
        })
            .when(eventStream)
            .open(any(), any(), any(), any(), any(), any(ToolDetailScope.class));

        TaskRun finished = fire(SEVEN);

        assertThat(checks.findById(finished.proactiveCheckId()).orElseThrow().errorCode()).isNull();
        assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
    }


    @Test
    @DisplayName("날을 넘긴 첫 브리핑은 어제 이야기를 먼저 요약하고 그 요약 단락을 브리핑 입력 앞에 붙인다")
    void briefingRollsRoomDay() throws InterruptedException {
        stub().willAnswer(command -> command.input().startsWith("[대화 요약 요청]")
            ? answer("등산 준비를 이야기했다")
            : answer(BRIEFING));
        clock.set(SEVEN.minusSeconds(43_200));
        chat.send(user, rooms.findOrCreate(user).id(), "다음 주에 등산 가", null);

        fire(SEVEN);

        List<HermesRunCommand> sent = stub().received();
        assertThat(sent).anySatisfy(command -> assertThat(command.input()).startsWith("[대화 요약 요청]"));
        assertThat(sent.getLast().input()).contains("[어제까지의 대화 요약]", "등산 준비를 이야기했다", "아침 브리핑을 시작한다");
    }


    @Test
    @DisplayName("7시에 기본 대화의 답이 돌고 있으면 발화가 QUEUED 로 남고, 그 답이 끝난 뒤 tick 에서 돈다")
    void waitsForRunningTurn() throws InterruptedException {
        var connection = lineTool("{\"lines\":[\"새 소식\"]}");
        answerWith(BRIEFING);
        Conversation room = rooms.findOrCreate(user);
        clock.set(SEVEN);
        TaskRun run = runs.save(TaskRun.queued(task.id(), user.id(), SEVEN, SEVEN));
        TurnHandle busy = turns.open(user.id(), room.id());
        try {
            starter.startQueued(SEVEN);
            assertThat(runs.findById(run.id()).orElseThrow().status()).isEqualTo(TaskRunStatus.QUEUED);
            verify(connector, never()).call(eq(CONNECTOR), eq("briefing_lines"), anyMap(), isNull());
        } finally {
            turns.close(busy);
        }

        starter.startQueued(SEVEN.plusSeconds(30));
        awaitIdle();
        starter.startQueued(SEVEN.plusSeconds(31));

        assertThat(runs.findById(run.id()).orElseThrow().status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        verify(connector).call(eq(CONNECTOR), eq("briefing_lines"), anyMap(), isNull());
        assertThat(messages.findByConversationIdOrderByIdAsc(room.id())).extracting(ChatMessage::content).contains(BRIEFING);
    }


    @Test
    @DisplayName("열지 않은 앞 브리핑이 있어도 다음 날 브리핑이 돈다")
    void unreadBriefingDoesNotSkip() throws InterruptedException {
        answerWith(BRIEFING);
        fire(SEVEN);

        TaskRun second = fire(SEVEN.plusSeconds(86_400));

        assertThat(second.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(second.reason()).isNull();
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


    private void answerWith(String output) {
        stub().willAnswer(command -> answer(output));
    }

}

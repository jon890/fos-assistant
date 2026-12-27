package com.bifos.assistant.chat;

import com.bifos.assistant.chat.turn.application.port.ScheduledRunIds;
import com.bifos.assistant.testsupport.ApplicationSettings;
import com.bifos.assistant.testsupport.ChatResponseContract;
import com.bifos.assistant.chat.conversation.application.MessagePages;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryRecorder;
import com.bifos.assistant.chat.turn.presentation.MessageHistoryViews;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.chat.conversation.application.ConversationEntry;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.chat.artifact.application.ArtifactPutFiles;
import com.bifos.assistant.chat.artifact.application.GeneratedImageService;
import com.bifos.assistant.chat.delivery.application.AutoTurnNoticeStatuses;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.application.SourceReadSummaries;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.presentation.ChatController;
import com.bifos.assistant.chat.turn.presentation.ChatEventStreams;
import com.bifos.assistant.hermes.infra.HermesProfileKeyStore;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.hermes.infra.client.HermesRunEventStream;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.runtime.domain.ToolDetailScope;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.dto.HermesRunEvent;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.application.UserDisplayNameService;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 대화 스트림의 {@code tool} 사건이 도구의 명령 원문을, {@code subagent} 사건이 모델과 토큰을 관리자에게만
 * 싣는지 본다.
 *
 * <p>판정은 컨트롤러가 서비스에 넘기는 사건 소비자에서 하므로 컨트롤러를 거쳐 SSE 응답을 끝까지 읽는다.
 * 근거는 ADR-038 에 있다.
 */
@BackendIntegrationTest
class ToolDetailStreamTest {

    @Autowired
    ResultDeliveryRecorder resultDeliveries;

    @Autowired
    MessagePages messagePages;


    @Test
    @DisplayName("실제로 파싱한 관찰 사건은 ADMIN MEMBER의 대화 SSE와 저장에 본문을 남기지 않는다")
    void neverPersistsOrStreamsObservationBodiesAfterRealSseParsing() throws Exception {
        String marker = "SYNTHETIC_OCR_PRIVATE_1486";
        StringBuilder raw = new StringBuilder();
        for (boolean afterConnector : new boolean[] {false, true}) {
            if (afterConnector) {
                raw.append(
                    "data: {\"event\":\"tool.started\",\"tool\":\"mcp__demo__read\",\"preview\":\"connector\"}\n\n");
            }
            for (String tool : List.of(
                "list_media_observations",
                "record_media_observation",
                "mcp__fos_assistant__list_media_observations",
                "mcp__fos_assistant__record_media_observation",
                "content_draft_write", "content_draft_read", "content_draft_preview", "content_draft_save",
                "mcp__fos_assistant__content_draft_write", "mcp__fos_assistant__content_draft_read",
                "mcp__fos_assistant__content_draft_preview", "mcp__fos_assistant__content_draft_save")) {
                // tool.failed는 미지 wire 사건으로 버린다. 별도 호환 검사와 JSON 변환 검사가 그 범위를 확인한다.
                for (String event : List.of("tool.started", "tool.completed")) {
                    for (boolean nested : new boolean[] {false, true}) {
                        for (String field : List.of("preview", "detail", "result", "delta", "text", "output")) {
                            var root = json.createObjectNode();
                            var payload = nested ? root.putObject("data") : root;
                            payload.put("event", event).put("tool", tool).put(field, marker);
                            raw.append("data: ")
                                .append(json.writeValueAsString(root))
                                .append("\n\n");
                        }
                    }
                }
            }
        }
        raw.append("data: {\"event\":\"run.completed\"}\n\n");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/runs/run-one/events", exchange -> {
            byte[] body = raw.toString().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        server.start();
        try {
            var keys = mock(HermesProfileKeyStore.class);
            when(keys.resolve(anyString())).thenReturn("test-key");
            var parser = new HermesRunEventStream(
                keys, ApplicationSettings.of(HermesProperties.class), json);
            for (UserRole role : List.of(UserRole.ADMIN, UserRole.MEMBER)) {
                var parsed = new ArrayList<HermesRunEvent>();
                parser.open(
                    "http://127.0.0.1:" + server.getAddress().getPort(),
                    "test-profile",
                    "run-one",
                    parsed::add,
                    opened -> {
                    },
                    ToolDetailScope.prefixes(Set.of("mcp__demo__")));
                var observationEvents = parsed.stream()
                    .filter(event -> event.toolName() != null && (event.toolName().contains("media_observation") || event.toolName().contains("content_draft")))
                    .toList();
                assertThat(observationEvents).isNotEmpty().allSatisfy(event -> {
                    assertThat(event.detail()).isNull();
                    assertThat(event.text()).isNull();
                    assertThat(event.toString()).doesNotContain(marker);
                    assertThat(json.writeValueAsString(event)).doesNotContain(marker);
                });
                hermesStreams(parsed.toArray(HermesRunEvent[]::new));
                var current = signedIn("observation-stream-" + role, role);
                var emitted = sent(current);
                assertThat(json.writeValueAsString(emitted)).doesNotContain(marker);
                Long executionId = emitted.getLast().path("executionId").asLong();
                var stored = executionEvents
                    .findByExecutionIdInOrderByExecutionIdAscSequenceAsc(List.of(executionId))
                    .stream()
                    .filter(event -> event.toolName() != null
                        && (event.toolName().contains("media_observation") || event.toolName().contains("content_draft")))
                    .toList();
                long persistable = observationEvents.stream()
                    .filter(event -> !"tool.failed".equals(event.type()))
                    .count();
                assertThat(stored).hasSize((int)persistable).allSatisfy(event -> {
                    assertThat(event.detail()).isNull();
                    assertThat(event.eventType())
                        .isIn(ExecutionEventType.TOOL_STARTED, ExecutionEventType.TOOL_COMPLETED);
                });
            }
        } finally {
            server.stop(0);
        }
    }


    private static final String COMMAND = "python3 run.py";
    private static final String QUERY = "제주 날씨";
    private static final String GOAL = "숙소를 찾는다";
    private static final String SUBAGENT_MODEL = "example-model-small";

    @Autowired
    ConversationEntry conversationEntry;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    ChatService chat;

    @Autowired
    ConversationAccess access;

    @Autowired
    AgentService agentService;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository executionEvents;

    @Autowired
    AgentRepository agents;

    @Autowired
    MemoryRepository memories;

    @Autowired
    AppUserRepository users;

    @Autowired
    HermesRunsClient hermes;

    /** 도구 사건을 흘리려면 Hermes 의 사건 스트림을 우리가 열어 주어야 한다. */
    @Autowired
    HermesRunEventStream eventStream;

    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private MockMvc mvc;


    @BeforeEach
    void setUp() {
        ((StubHermesRunsClient)hermes).reset();
        ((StubHermesRunsClient)hermes)
            .willReturn(HermesRunResult.of(
                "run-one",
                "session-one",
                "completed",
                "답",
                "example-model-large",
                "anthropic",
                TokenUsage.empty()));
        executionEvents.deleteAll();
        executions.deleteAll();
        messages.deleteAll();
        conversations.deleteAll();
        agents.deleteAll();
        memories.deleteAll();
        users.deleteAll();
        mvc = MockMvcBuilders.standaloneSetup(new ChatController(
            chat, currentUser, agentService, access, new ChatEventStreams(Duration.ofSeconds(20)), List.of(), conversationEntry, new MessageHistoryViews(chat, new UserDisplayNameService(users), mock(SourceReadSummaries.class), new AutoTurnNoticeStatuses(List.of()), mock(GeneratedImageService.class), mock(ArtifactPutFiles.class), mock(NotificationService.class), resultDeliveries, messagePages, mock(ScheduledRunIds.class))))
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(ChatResponseContract.matches())
            .build();
        hermesStreams(
            new HermesRunEvent("tool.started", null, "terminal", COMMAND, null, null),
            new HermesRunEvent("tool.started", null, "web_search", QUERY, null, null),
            new HermesRunEvent("run.completed", null, null, null, null, null));
    }


    @Test
    @DisplayName("MEMBER 역할에게는 terminal 의 명령 원문을 싣지 않고 검색어는 싣는다")
    void memberGetsSearchQueryButNotTerminalCommandText() throws Exception {
        CurrentUser kid = signedIn("stream-kid", UserRole.MEMBER);

        List<JsonNode> events = sent(kid);

        assertThat(toolEvent(events, "terminal").hasNonNull("detail"))
            .as("MEMBER 역할의 terminal 사건에 detail 이 실렸다: %s", toolEvent(events, "terminal"))
            .isFalse();
        assertThat(toolEvent(events, "web_search").path("detail").asString()).isEqualTo(QUERY);
        assertThat(storedDetails(events)).containsExactly(COMMAND, QUERY);
    }


    @Test
    @DisplayName("ADMIN 역할에게는 terminal 의 명령 원문을 싣는다")
    void adminGetsTerminalCommandText() throws Exception {
        CurrentUser dad = signedIn("stream-dad", UserRole.ADMIN);

        List<JsonNode> events = sent(dad);

        assertThat(toolEvent(events, "terminal").path("detail").asString()).isEqualTo(COMMAND);
        assertThat(toolEvent(events, "web_search").path("detail").asString()).isEqualTo(QUERY);
        assertThat(toolEvent(events, "terminal").hasNonNull("shownDetail")).as("작업 과정 줄의 덧붙임에는 명령 원문이 없다").isFalse();
        assertThat(toolEvent(events, "web_search").path("shownDetail").asString()).isEqualTo(QUERY);
        assertThat(storedDetails(events)).containsExactly(COMMAND, QUERY);
    }


    @Test
    @DisplayName("MEMBER 역할이 답 없는 질문을 다시 시도해도 terminal 의 명령 원문을 싣지 않고 검색어는 싣는다")
    void memberRegeneratingReplyStillGetsNoTerminalCommandText() throws Exception {
        CurrentUser kid = signedIn("regenerate-kid", UserRole.MEMBER);
        ((StubHermesRunsClient)hermes)
            .willReturnInOrder(
                HermesRunResult.of(
                    "run-first",
                    "session-one",
                    "completed",
                    "첫 답",
                    "example-model-large",
                    "anthropic",
                    TokenUsage.empty()),
                HermesRunResult.of(
                    "run-again",
                    "session-one",
                    "completed",
                    "새 답",
                    "example-model-large",
                    "anthropic",
                    TokenUsage.empty()));
        Long number = chat.send(kid, null, "도구를 써 줘", kid.displayName()).conversationId();
        // 답을 받지 못한 다음 질문의 다시 시도를 검사한다.
        messages.save(ChatMessage.fromUser(number, kid.id(), "도구를 써 줘", Instant.now()));
        UUID conversationId = conversations.findById(number).orElseThrow().publicId();

        List<JsonNode> events = streamed(post("/api/v1/chat/conversations/{conversationId}/regenerate/stream", conversationId));

        assertThat(toolEvent(events, "terminal").hasNonNull("detail"))
            .as("MEMBER 역할이 다시 시도한 답의 terminal 사건에 detail 이 실렸다: %s", toolEvent(events, "terminal"))
            .isFalse();
        assertThat(toolEvent(events, "web_search").path("detail").asString()).isEqualTo(QUERY);
        assertThat(storedDetails(events)).containsExactly(COMMAND, QUERY);
    }


    @Test
    @DisplayName("MEMBER 역할의 subagent 사건에는 모델과 토큰이 비고 목표와 걸린 시간은 남는다")
    void memberSubagentEventHasNoModelOrTokensButKeepsGoalAndDuration() throws Exception {
        CurrentUser kid = signedIn("subagent-kid", UserRole.MEMBER);
        hermesStreamsSubagent();

        List<JsonNode> events = sent(kid);

        assertThat(subagentEvents(events)).hasSize(2).allSatisfy(event -> {
            assertThat(event.hasNonNull("model")).as("model 이 실렸다: %s", event).isFalse();
            assertThat(event.hasNonNull("inputTokens"))
                .as("inputTokens 가 실렸다: %s", event)
                .isFalse();
            assertThat(event.hasNonNull("outputTokens"))
                .as("outputTokens 가 실렸다: %s", event)
                .isFalse();
            assertThat(event.path("goal").asString()).isEqualTo(GOAL);
            assertThat(event.path("subagentId").asString()).isEqualTo("sub-1");
        });
        assertThat(subagentEvents(events).get(1).path("durationMs").asLong()).isEqualTo(900L);
        assertThat(events.getLast().path("type").asString()).isEqualTo("done");
    }


    @Test
    @DisplayName("ADMIN 역할의 subagent 사건에는 모델과 토큰이 그대로 실린다")
    void adminSubagentEventKeepsModelAndTokens() throws Exception {
        CurrentUser dad = signedIn("subagent-dad", UserRole.ADMIN);
        hermesStreamsSubagent();

        List<JsonNode> events = sent(dad);

        assertThat(subagentEvents(events))
            .hasSize(2)
            .allSatisfy(event -> assertThat(event.path("model").asString()).isEqualTo(SUBAGENT_MODEL));
        JsonNode completed = subagentEvents(events).get(1);
        assertThat(completed.path("inputTokens").asLong()).isEqualTo(70L);
        assertThat(completed.path("outputTokens").asLong()).isEqualTo(9L);
        assertThat(completed.path("durationMs").asLong()).isEqualTo(900L);
    }


    @Test
    @DisplayName("switched 사건은 MEMBER 역할에게 보내지 않고 ADMIN 역할에게는 그대로 보낸다")
    void switchedEventIsDroppedForMemberAndKeptForAdmin() {
        ChatEvent switched = ChatEvent.switched("example-provider/" + SUBAGENT_MODEL);

        assertThat(switched.forViewer(viewer(UserRole.MEMBER))).isEmpty();
        assertThat(switched.forViewer(viewer(UserRole.ADMIN))).contains(switched);
    }


    @Test
    @DisplayName("오류 코드와 답 조각은 MEMBER 역할에게도 그대로 보낸다")
    void errorCodeAndDeltaAreKeptForMember() {
        ChatEvent error = ChatEvent.error("PROVIDER_BLOCKED", "blocked");
        ChatEvent delta = ChatEvent.delta("조각");

        assertThat(error.forViewer(viewer(UserRole.MEMBER))).contains(error);
        assertThat(delta.forViewer(viewer(UserRole.MEMBER))).contains(delta);
    }


    private static CurrentUser viewer(UserRole role) {
        return new CurrentUser(1L, "viewer@example.com", "viewer", 1L, role);
    }


    /** Hermes 가 모델과 토큰을 실은 하위 에이전트의 시작과 완료를 보낸 것처럼 만든다. */
    private void hermesStreamsSubagent() {
        hermesStreams(
            new HermesRunEvent(
                "subagent.start",
                null,
                "researcher",
                null,
                null,
                null,
                "sub-1",
                GOAL,
                SUBAGENT_MODEL,
                null,
                null,
                null,
                null,
                null),
            new HermesRunEvent(
                "subagent.complete",
                null,
                "researcher",
                null,
                900L,
                false,
                "sub-1",
                GOAL,
                SUBAGENT_MODEL,
                "child-session",
                70L,
                9L,
                "completed",
                null),
            new HermesRunEvent("run.completed", null, null, null, null, null));
    }


    private static List<JsonNode> subagentEvents(List<JsonNode> events) {
        return events.stream()
            .filter(event -> "subagent".equals(event.path("type").asString()))
            .toList();
    }


    /** Hermes 가 스트림으로 이 사건들을 차례로 보낸 것처럼 만든다. */
    private void hermesStreams(HermesRunEvent... events) {
        doAnswer(invocation -> {
            Consumer<HermesRunEvent> onEvent = invocation.getArgument(3);
            for (HermesRunEvent event : events) {
                onEvent.accept(event);
            }
            return null;
        })
            .when(eventStream)
            .open(any(), any(), any(), any(), any(), any(ToolDetailScope.class));
    }


    /** 이 역할의 사용자와 그 사람의 에이전트를 만들고 로그인한 것으로 둔다. */
    private CurrentUser signedIn(String name, UserRole role) {
        AppUser user = users.save(AppUser.of(name + "@example.com", name, 1L, role));
        primaries.make(user, agents.save(Agent.of(
            name,
            name,
            name,
            "http://agent-runtime.test/p/" + name,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            user.id())));
        CurrentUser current = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), role);
        when(currentUser.require()).thenReturn(current);
        return current;
    }


    /** 새 대화로 turn 하나를 스트림으로 보낸다. */
    private List<JsonNode> sent(CurrentUser user) throws Exception {
        return streamed(post("/api/v1/chat/messages/stream")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"text\":\"도구를 써 줘\",\"agentCode\":\"" + user.displayName() + "\"}"));
    }


    private static JsonNode toolEvent(List<JsonNode> events, String toolName) {
        return events.stream()
            .filter(event -> "tool".equals(event.path("type").asString()))
            .filter(event -> toolName.equals(event.path("toolName").asString()))
            .findFirst()
            .orElseThrow(() -> new AssertionError(toolName + " 의 tool 사건이 없다: " + events));
    }


    /** 이 turn 의 실행에 저장된 도구 사건의 {@code detail} 을 차례로 읽는다. */
    private List<String> storedDetails(List<JsonNode> events) {
        JsonNode done = events.getLast();
        assertThat(done.path("type").asString()).as("마지막 사건: %s", done).isEqualTo("done");
        long executionId = done.path("executionId").asLong();
        return executionEvents.findByExecutionIdInOrderByExecutionIdAscSequenceAsc(List.of(executionId)).stream()
            .filter(event -> event.eventType() == ExecutionEventType.TOOL_STARTED)
            .map(ExecutionEvent::detail)
            .toList();
    }


    /** SSE 응답을 끝까지 받아 {@code data:} 줄마다 사건 하나로 읽는다. */
    private List<JsonNode> streamed(RequestBuilder builder) throws Exception {
        MvcResult result = mvc.perform(builder).andExpect(request().asyncStarted()).andReturn();
        // 스트림은 가상 스레드에서 돈다. 끝날 때까지 기다린 뒤 응답을 읽는다.
        result.getAsyncResult(10_000);
        String body = mvc.perform(asyncDispatch(result)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        List<JsonNode> events = new ArrayList<>();
        for (String line : body.split("\n")) {
            if (line.startsWith("data:")) {
                events.add(json.readTree(line.substring("data:".length())));
            }
        }
        return events;
    }
}

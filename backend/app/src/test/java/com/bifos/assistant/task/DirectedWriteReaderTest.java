package com.bifos.assistant.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.context.domain.DirectedWriting;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorScheduledWrite;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskChangeReply;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskOutsideAccess;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskToolInput;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskToolStatus;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskWriteTarget;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.task.application.TaskAgentRequests;
import com.bifos.assistant.task.application.TaskService;
import com.bifos.assistant.task.directedwrite.application.service.DirectedWriteReader;
import com.bifos.assistant.task.directedwrite.application.dto.DirectedWriteScope;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.ConversationMode;
import com.bifos.assistant.task.domain.type.InstructionSource;
import com.bifos.assistant.task.domain.type.MissedPolicy;
import com.bifos.assistant.task.domain.type.NotifyPolicy;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import com.bifos.assistant.task.presentation.TaskDtos.TaskView;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ConnectorCatalogTimes;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.application.LoginJudgeExecutions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 발화가 시작한 뒤 지시가 시킨 쓰기를 읽어 줄에 적는 것을 실제 DB 와 가짜 Hermes 로 본다(docs/features/proactive/scheduled-write-permission/design.md 의 「시킨 쓰기
 * 읽기」).
 */
@BackendIntegrationTest
@OverrideProperties("assistant.own-service.hosts=assistant.example")
class DirectedWriteReaderTest {

    private static final Instant NOW = Instant.parse("2026-12-26T00:00:00Z");
    private static final String INSTRUCTION = "광고 메일을 휴지통으로 옮겨 줘";
    private static final String TRASH = "mcp__demo_mail__trash";
    private static final String ANSWER = "{\"writes\": [\"" + TRASH + "\", \"mcp__demo_mail__send\"]}";

    @Autowired
    DirectedWriteReader reader;

    @Autowired
    TaskAgentRequests requests;

    @Autowired
    TaskService service;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    LoginJudgeExecutions judges;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConnectorConnectionRepository connections;

    @Autowired
    ConnectorBindingRepository bindings;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    TaskRepository tasks;

    @Autowired
    TaskRunRepository runs;

    private CurrentUser owner;
    private Agent agent;
    private Task task;
    private TaskRun run;


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    @BeforeEach
    void setUp() {
        clean();
        stub().reset();
        stub().willJudge(ANSWER);
        ConnectorCatalogTimes.expire();
        when(connector.readCatalog()).thenReturn(List.of(manifest(new ConnectorScheduledWrite("subjects", "ids", "restore"))));
        AppUser user = users.save(AppUser.of("directed-" + UUID.randomUUID() + "@example.com", "주인", 1L, UserRole.MEMBER));
        owner = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        String code = "directed-" + UUID.randomUUID().toString().substring(0, 8);
        agent = agents.save(Agent.of(code, "비서", code, "http://agent-runtime.test/p/" + code, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, user.id()));
        primaries.make(user, agent);
        ConnectorConnection connection = ConnectorConnection.pending(user.id(), "demo-mail", NOW);
        connection.ready(NOW);
        ConnectorBinding binding = ConnectorBinding.pending(agent, connections.save(connection), "demo-mail", NOW);
        binding.ready(NOW);
        bindings.save(binding);
        task = Task.create(user.id(), agent.id(), "메일 정리", INSTRUCTION, ConversationMode.NEW_PER_RUN, NotifyPolicy.NEVER);
        task.reschedule(TriggerType.CRON, "0 9 1 * *", null, Instant.parse("2099-12-01T00:00:00Z"));
        task.changeMissedPolicy(MissedPolicy.SKIP);
        task.instructedBy(InstructionSource.SCREEN, true, List.of(), NOW.minusSeconds(60));
        task = tasks.save(task);
        run = TaskRun.queued(task.id(), user.id(), NOW, NOW);
        run.start(NOW);
        run = runs.save(run);
    }


    @AfterEach
    void tearDown() {
        clean();
        bindings.deleteAll();
        connections.deleteAll();
    }


    @Test
    @DisplayName("지시와 열린 도구만 새 session 에 물어, 목록에 있는 답만 발화 줄에 적고 판단 줄은 보기만 하는 실행으로 남긴다")
    void recordsDirectedWrites() {
        assertThat(reading().tools()).containsExactly(new DirectedWriting.Tool(TRASH, "휴지통으로 옮기기"));

        assertThat(stored()).containsExactly(TRASH);
        assertThat(stub().judged()).singleElement().satisfies(sent -> {
            assertThat(RunSession.withoutTools(sent.sessionId())).isTrue();
            assertThat(sent.input()).contains(INSTRUCTION, TRASH).doesNotContain("restore\"", "__list", "__send");
        });
        AgentExecution judged = judgeRow();
        assertThat(judged.status()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(judged.viewOnly()).isTrue();
        assertThat(judged.conversationId()).isNull();
        assertThat(judged.parentExecutionId()).isNull();
        assertThat(judges.judgeIds(List.of(judged.id()))).containsExactly(judged.id());
        assertThat(stub().deletedSessions()).extracting(StubHermesRunsClient.SessionLookup::profileName).contains(agent.hermesProfile());
    }


    @Test
    @DisplayName("열린 도구가 없거나 사용자가 정한 지시가 아니면 모델에게 묻지 않는다")
    void asksOnlyWhenSomethingCanOpen() {
        ConnectorCatalogTimes.expire();
        when(connector.readCatalog()).thenReturn(List.of(manifest(null)));
        assertThat(read()).isEmpty();
        assertThat(reader.openTools(owner)).isEmpty();

        ConnectorCatalogTimes.expire();
        when(connector.readCatalog()).thenReturn(List.of(manifest(new ConnectorScheduledWrite("subjects", "ids", "restore"))));
        assertThat(reader.openTools(owner)).hasSize(1);
        Task unknown = tasks.findById(task.id()).orElseThrow();
        unknown.instructedBy(InstructionSource.ASSISTANT, true, List.of(), NOW);
        tasks.saveAndFlush(unknown);
        assertThat(read()).isEmpty();
        assertThat(stub().judged()).isEmpty();
    }


    @Test
    @DisplayName("판단이 도구를 부른 기록이 있으면 답이 맞아도 버리고 다시 묻지 않으며, 판단하지 못한 것으로 답한다")
    void dropsAnswerThatCalledTool() {
        stub().willJudge(command -> {
            assertThat(judges.recordTool(judgeRow().id(), command.sessionId(), "call_1", "web_search", true, 1L)).isTrue();
            return ANSWER;
        });

        assertThat(reading()).isEqualTo(DirectedWriting.UNDECIDED);
        assertThat(stored()).isEmpty();
        assertThat(stub().judged()).hasSize(1);
    }


    @Test
    @DisplayName("첫 판단에서 답을 읽지 못하면 새 session 으로 한 번 더 묻고 그 답을 쓴다")
    void asksOnceMoreAfterFailure() {
        AtomicInteger asked = new AtomicInteger();
        stub().willJudge(command -> asked.incrementAndGet() == 1 ? null : ANSWER);

        assertThat(read()).containsExactly(TRASH);
        assertThat(stored()).containsExactly(TRASH);
        assertThat(stub().judged()).extracting(HermesRunCommand::sessionId).hasSize(2).doesNotHaveDuplicates();
    }


    @Test
    @DisplayName("두 번 모두 실패하면 던지지 않고 판단하지 못한 것으로 답하고, 시키지 않았다는 답은 한 번만 묻는다")
    void failureIsNotSameAsNotDirected() {
        stub().willJudge("휴지통으로 옮기라고 했어요");
        assertThat(reading()).isEqualTo(DirectedWriting.UNDECIDED);
        assertThat(stub().judged()).hasSize(2);
        assertThat(judgeRow().status()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(stored()).isEmpty();

        stub().willJudge("{\"writes\": []}");
        assertThat(reading()).isEqualTo(DirectedWriting.NONE);
        assertThat(stub().judged()).hasSize(3);
    }


    @Test
    @DisplayName("비서가 적은 지시는 사용자가 직접 쓴 글을 함께 물어 그 답을 쓰고, 그 글이 지워졌으면 묻지 않고 읽기만 한다")
    void assistantInstructionIsJudgedWithUserWords() {
        Conversation room = conversations.save(Conversation.startedBy(owner.id(), "방", agent.id(), NOW.minusSeconds(120)));
        String said = "광고 메일은 매일 휴지통에 버려 줘";
        ChatMessage typed = messages.save(ChatMessage.fromUser(room.id(), owner.id(), said, NOW.minusSeconds(100)));
        writtenByAssistant(List.of(typed.id()));

        assertThat(read()).containsExactly(TRASH);
        assertThat(stub().judged()).singleElement().satisfies(sent -> assertThat(sent.input()).contains("\"requests\"", said, INSTRUCTION));

        messages.delete(typed);
        assertThat(reading()).isEqualTo(DirectedWriting.NONE);
        assertThat(stub().judged()).hasSize(1);
    }


    @Test
    @DisplayName("직접 쓴 글로 시작해 만든 예약도 그 글을 함께 물어, 부탁한 것만 있으면 열고 부탁하지 않은 휴지통이 섞이면 열지 않는다")
    void messageInstructionIsJudgedWithUserWords() {
        // 가짜 판단은 판단 글의 규칙대로 지시와 사용자의 글이 모두 휴지통을 바랄 때만 고른다
        stub().willJudge(command -> {
            JsonNode input = JsonMapper.builder().build().readTree(command.input());
            boolean asked = input.path("requests").isEmpty() || input.path("requests").valueStream().anyMatch(said -> said.asString().contains("휴지통"));
            return input.path("instruction").asString().contains("휴지통") && asked ? ANSWER : "{\"writes\": []}";
        });
        Conversation room = conversations.save(Conversation.startedBy(owner.id(), "방", agent.id(), NOW.minusSeconds(120)));
        ChatMessage summary = messages.save(ChatMessage.fromUser(room.id(), owner.id(), "아침마다 메일을 요약해 줘", NOW.minusSeconds(100)));
        ChatMessage trash = messages.save(ChatMessage.fromUser(room.id(), owner.id(), "광고 메일은 휴지통에 버려 줘", NOW.minusSeconds(90)));

        written(InstructionSource.MESSAGE, List.of(summary.id()));
        assertThat(reading()).isEqualTo(DirectedWriting.NONE);
        assertThat(stored()).isEmpty();
        assertThat(stub().judged()).singleElement().satisfies(sent -> assertThat(sent.input()).contains(INSTRUCTION, "아침마다 메일을 요약해 줘"));

        written(InstructionSource.MESSAGE, List.of(summary.id(), trash.id()));
        assertThat(read()).containsExactly(TRASH);
        assertThat(stored()).containsExactly(TRASH);
    }


    @Test
    @DisplayName("비서의 물음에 그러라고만 답해 만든 예약은 닫히고 여는 방법을 주며, 화면에서 확인하면 지시만 보고 연다")
    void shortConsentOpensAfterConfirming() {
        stub().willJudge(command -> JsonMapper.builder().build().readTree(command.input()).path("requests").isEmpty() ? ANSWER : "{\"writes\": []}");
        Conversation room = conversations.save(Conversation.startedBy(owner.id(), "방", agent.id(), NOW.minusSeconds(120)));
        messages.save(ChatMessage.fromAssistant(room.id(), "광고 메일을 매일 휴지통으로 옮길까요?", null, NOW.minusSeconds(110)));
        ChatMessage consent = messages.save(ChatMessage.fromUser(room.id(), owner.id(), "응, 그렇게 해 줘", NOW.minusSeconds(100)));
        written(InstructionSource.MESSAGE, List.of(consent.id()));

        assertThat(reading()).isEqualTo(DirectedWriting.NONE);
        assertThat(stub().judged()).singleElement().satisfies(sent -> assertThat(sent.input()).contains("응, 그렇게 해 줘").doesNotContain("옮길까요"));
        TaskToolInput rename = new TaskToolInput("광고 메일 정리", null, null, null, null, null);
        var reply = (TaskChangeReply)requests.update(owner, 0L, task.publicId().toString(), rename, false, true);
        assertThat(reply.message()).contains("「이대로 하기」 를 누르면 지시대로 한다고 안내한다");

        Task confirmed = tasks.findById(task.id()).orElseThrow();
        assertThat(DirectedWriteScope.of(confirmed).awaitsConfirmation()).as("화면이 확인 단추를 보인다").isTrue();
        confirmed.instructionConfirmed(NOW.minusSeconds(30));
        tasks.saveAndFlush(confirmed);
        assertThat(read()).containsExactly(TRASH);
        assertThat(DirectedWriteScope.of(tasks.findById(task.id()).orElseThrow()).awaitsConfirmation()).isFalse();
    }


    @Test
    @DisplayName("플러그인 목록을 읽지 못하면 시키지 않은 것이 아니라 판단하지 못한 것으로 답한다")
    void unreadableCatalogIsUndecided() {
        ConnectorCatalogTimes.expire();
        when(connector.readCatalog()).thenThrow(new IllegalStateException("catalog down"));

        assertThat(reading()).isEqualTo(DirectedWriting.UNDECIDED);
        assertThat(stub().judged()).isEmpty();
    }


    @Test
    @DisplayName("판단하는 사이에 지시가 바뀌거나 작업을 멈추면 적지 않는다")
    void dropsAnswerWhenTaskChangedMeanwhile() {
        stub().willJudge(command -> {
            Task changed = tasks.findById(task.id()).orElseThrow();
            changed.edit(changed.agentId(), changed.title(), "메일을 요약해 줘", changed.conversationMode(), changed.notifyPolicy());
            changed.instructedBy(InstructionSource.SCREEN, true, List.of(), NOW.plusSeconds(5));
            tasks.saveAndFlush(changed);
            return ANSWER;
        });

        assertThat(read()).isEmpty();
        assertThat(stored()).isEmpty();
    }


    @Test
    @DisplayName("예약을 고친 결과는 이 작업이 쓰는지 읽기만 하는지를 담고, 비서가 적은 지시라 닫혔으면 여는 방법을 준다")
    void toolResultTellsWhetherTaskWrites() {
        TaskToolInput rename = new TaskToolInput("광고 메일 정리", null, null, null, null, null);

        var open = (TaskChangeReply)requests.update(owner, 0L, task.publicId().toString(), rename, false, true);
        assertThat(open.outsideAccess()).isEqualTo(TaskOutsideAccess.DIRECTED_WRITES);
        assertThat(open.scheduledWrites()).containsExactly("휴지통으로 옮기기");

        Task written = tasks.findById(task.id()).orElseThrow();
        written.instructedBy(InstructionSource.ASSISTANT, true, List.of(), NOW);
        tasks.saveAndFlush(written);
        var closed = (TaskChangeReply)requests.update(owner, 0L, task.publicId().toString(), rename, false, true);
        assertThat(closed.outsideAccess()).isEqualTo(TaskOutsideAccess.READ_ONLY);
        assertThat(closed.scheduledWrites()).isNull();
        writtenByAssistant(List.of(1L));
        var byRequest = (TaskChangeReply)requests.update(owner, 0L, task.publicId().toString(), rename, false, true);
        assertThat(byRequest.outsideAccess()).isEqualTo(TaskOutsideAccess.DIRECTED_WRITES);
        assertThat(byRequest.message()).contains("사용자가 이 대화에서 직접 쓴 글이 시킨 일", "「지금 지시」를 읽고 「이대로 하기」를 누르는 방법");
        assertThat(closed.message()).contains("할 일로 남긴다고 알린다", "묻지 않고 한다고 말하지 않는다", "「지금 지시」를 읽고 「이대로 하기」를 누르는 방법");
    }


    @Test
    @DisplayName("쓸 곳을 정해야 하는 도구는 정하지 않은 예약에서 묻지 않고 닫혀 정하는 길을 알리고, 정하면 그곳을 함께 물어 실행에 넘긴다")
    void targetedToolNeedsSavedTarget() {
        ConnectorCatalogTimes.expire();
        when(connector.readCatalog()).thenReturn(List.of(manifest(new ConnectorScheduledWrite("subjects", null, null, "book_id", "https://books.example.com/d/{target}/edit"))));
        TaskToolInput rename = new TaskToolInput("장부 적기", null, null, null, null, null);
        Long origin = chatRun();

        assertThat(reading()).isEqualTo(DirectedWriting.NONE);
        assertThat(stub().judged()).isEmpty();
        var aimless = (TaskChangeReply)requests.update(owner, 0L, task.publicId().toString(), rename, false, true);
        assertThat(aimless.outsideAccess()).isEqualTo(TaskOutsideAccess.READ_ONLY);
        assertThat(aimless.message()).contains("휴지통으로 옮기기 도구는 이 작업에 쓸 시트를 정하지 않아 닫혀 있다", "write_target");

        TaskWriteTarget chosen = new TaskWriteTarget("book-made-up-1", "기록", "가상 장부");
        String hash = tasks.findById(task.id()).orElseThrow().contentHash();
        var aimed = (TaskChangeReply)requests.update(owner, origin, task.publicId().toString(),
            new TaskToolInput(null, null, null, null, null, null, false, List.of(), List.of(), hash, null, chosen), false, true);
        assertThat(aimed.outsideAccess()).as("사용자의 글이 근거로 없어 지시를 새로 확인받아야 한다").isEqualTo(TaskOutsideAccess.READ_ONLY);
        assertThat(aimed.task().writeTarget().id()).isEqualTo("book-made-up-1");
        assertThat(aimed.task().writeTarget().title()).contains("가상 장부");
        Task confirmed = tasks.findById(task.id()).orElseThrow();
        confirmed.instructionConfirmed(NOW.minusSeconds(30));
        tasks.saveAndFlush(confirmed);

        var open = (TaskChangeReply)requests.update(owner, 0L, task.publicId().toString(), rename, false, true);
        assertThat(open.outsideAccess()).isEqualTo(TaskOutsideAccess.DIRECTED_WRITES);
        assertThat(open.message()).contains("write_target 에만 쓰고 다른 시트에는 쓰지 못한다", "https://books.example.com/d/book-made-up-1/edit");
        assertThat(tasks.findById(task.id()).orElseThrow().writeTarget().link()).isEqualTo("https://books.example.com/d/book-made-up-1/edit");
        DirectedWriting writing = reading();
        assertThat(writing.tools()).extracting(DirectedWriting.Tool::name).containsExactly(TRASH);
        assertThat(writing.target()).isEqualTo(new DirectedWriting.Target("book-made-up-1", "기록", "가상 장부"));
        assertThat(stub().judged()).singleElement()
            .satisfies(sent -> assertThat(sent.input()).contains("\"target\"", "book-made-up-1", "가상 장부", "\"writes_to_target\":true"));
    }


    @Test
    @DisplayName("플러그인 목록을 읽지 못해 링크 없이 저장한 쓸 곳은 같은 곳을 다시 정하면 화면과 비서의 답에 링크가 보이고, 근거와 확인은 그대로다")
    void sameTargetFillsMissingLink() {
        Long origin = chatRun();
        TaskWriteTarget chosen = new TaskWriteTarget("book-made-up-1", "기록", "가상 장부");
        TaskToolInput rename = new TaskToolInput("장부 적기", null, null, null, null, null);
        ConnectorCatalogTimes.expire();
        when(connector.readCatalog()).thenThrow(new IllegalStateException("catalog down"));
        assertThat(requests.update(owner, origin, task.publicId().toString(), aimedAt(chosen), false, true).status()).isEqualTo(TaskToolStatus.UPDATED);
        Task confirmed = tasks.findById(task.id()).orElseThrow();
        confirmed.instructionConfirmed(NOW.minusSeconds(30));
        tasks.saveAndFlush(confirmed);

        ConnectorCatalogTimes.expire();
        doReturn(List.of(manifest(new ConnectorScheduledWrite("subjects", null, null, "book_id", "https://books.example.com/d/{target}/edit"))))
            .when(connector).readCatalog();
        var linkless = (TaskChangeReply)requests.update(owner, 0L, task.publicId().toString(), rename, false, true);
        assertThat(linkless.message()).as("주소 없이 링크를 적으라고 하지 않는다").contains("write_target 에만 쓰고").doesNotContain("링크");
        Task before = tasks.findById(task.id()).orElseThrow();
        assertThat(before.writeTarget().link()).isNull();

        var linked = (TaskChangeReply)requests.update(owner, origin, task.publicId().toString(), aimedAt(chosen), false, false);

        String link = "https://books.example.com/d/book-made-up-1/edit";
        assertThat(linked.message()).contains(link);
        assertThat(linked.outsideAccess()).isEqualTo(TaskOutsideAccess.DIRECTED_WRITES);
        assertThat(TaskView.from(service.get(owner, task.publicId()), ZoneOffset.UTC).writeTarget().link()).isEqualTo(link);
        Task after = tasks.findById(task.id()).orElseThrow();
        assertThat(after.contentHash()).isEqualTo(before.contentHash());
        assertThat(after.userInstructedAt()).isEqualTo(NOW.minusSeconds(30));
        assertThat(after.instructionUnconfirmed()).isFalse();
        assertThat(after.requestMessageIds()).isEqualTo(before.requestMessageIds());

        ConnectorCatalogTimes.expire();
        doThrow(new IllegalStateException("catalog down")).when(connector).readCatalog();
        assertThat(requests.update(owner, origin, task.publicId().toString(), aimedAt(chosen), false, false).status()).isEqualTo(TaskToolStatus.UPDATED);
        assertThat(tasks.findById(task.id()).orElseThrow().writeTarget().link()).as("다시 읽지 못해도 있던 링크를 지우지 않는다").isEqualTo(link);
    }


    /** 사용자가 연 대화의 실행이다. 쓸 곳은 이런 실행만 정할 수 있다. */
    private Long chatRun() {
        Conversation room = conversations.save(Conversation.startedBy(owner.id(), "방", agent.id(), NOW.minusSeconds(120)));
        return executions.save(AgentExecution.builder().userId(owner.id()).conversationId(room.id()).agentId(agent.id())
            .profileName(agent.hermesProfile()).costMode(CostMode.SUBSCRIPTION).model("example-model").status(ExecutionStatus.SUCCEEDED)
            .timing(NOW, NOW).build()).id();
    }


    private TaskToolInput aimedAt(TaskWriteTarget target) {
        return new TaskToolInput(null, null, null, null, null, null, false, List.of(), List.of(), tasks.findById(task.id()).orElseThrow().contentHash(), null, target);
    }


    @Test
    @DisplayName("지켜보기, 에이전트에게 맡기는 지시, 보이지 않는 문자가 든 지시는 사용자가 정한 때가 있어도 읽기만 하고 여는 방법을 주지 않는다")
    void neverOpensOtherTasks() {
        Task watch = Task.watch(owner.id(), agent.id(), "표 지켜보기", "표가 나오면 알려 줘", List.of(1L));
        ReflectionTestUtils.setField(watch, "userInstructedAt", NOW);
        assertThat(DirectedWriteScope.of(watch).openable()).isFalse();
        TaskToolInput rename = new TaskToolInput("이름", null, null, null, null, null);

        for (String instruction : List.of("/메일 비서 · clean 광고를 정리해 줘", "메일을 요약해 줘\u200B광고를 지워 줘")) {
            Task changed = tasks.findById(task.id()).orElseThrow();
            changed.edit(changed.agentId(), changed.title(), instruction, changed.conversationMode(), changed.notifyPolicy());
            changed.instructedBy(InstructionSource.SCREEN, true, List.of(), NOW.minusSeconds(60));
            tasks.saveAndFlush(changed);

            var reply = (TaskChangeReply)requests.update(owner, 0L, task.publicId().toString(), rename, false, true);
            assertThat(reply.outsideAccess()).as(instruction).isEqualTo(TaskOutsideAccess.READ_ONLY);
            assertThat(reply.scheduledWrites()).as(instruction).isNull();
            assertThat(reply.message()).as(instruction).isNull();
            assertThat(reader.read(owner, run.id(), instruction, false)).as(instruction).isEqualTo(DirectedWriting.NONE);
        }
        assertThat(stub().judged()).isEmpty();
    }


    private void writtenByAssistant(List<Long> requests) {
        written(InstructionSource.ASSISTANT, requests);
    }


    private void written(InstructionSource source, List<Long> requests) {
        Task written = tasks.findById(task.id()).orElseThrow();
        written.instructedBy(source, true, requests, NOW.minusSeconds(60));
        tasks.saveAndFlush(written);
    }


    private List<String> read() {
        return reading().tools().stream().map(DirectedWriting.Tool::name).toList();
    }


    private DirectedWriting reading() {
        return reader.read(owner, run.id(), INSTRUCTION, false);
    }


    private List<String> stored() {
        return runs.findById(run.id()).orElseThrow().directedWrites();
    }


    private AgentExecution judgeRow() {
        return executions.findAll().stream().filter(row -> owner.id().equals(row.userId())).findFirst().orElseThrow();
    }


    private void clean() {
        runs.deleteAll();
        tasks.deleteAll();
    }


    private static ConnectorManifest manifest(ConnectorScheduledWrite opened) {
        return new ConnectorManifest("demo-mail", "검사용 메일", "", List.of(), "list", "demo-mail", 2, List.of(
            new ConnectorTool("list", "READ", "none", null, null),
            new ConnectorTool("send", "WRITE", "required", "보내기", null),
            new ConnectorTool("trash", "WRITE", "required", "휴지통으로 옮기기", null, List.of(), "메일을 휴지통으로 옮긴다", null, null, false, null, false, false, false,
                false, List.of(), opened)),
            List.of(), null, false, false, null, null, null);
    }
}

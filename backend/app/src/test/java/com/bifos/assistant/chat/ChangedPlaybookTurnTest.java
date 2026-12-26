package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybooks;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookFile;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.testsupport.TestPlaybookData;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AllowedPerson;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AllowedPersonRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 앞 답에서 읽은 공용 작업 지식이 바뀌면 다음 turn 의 입력으로 알리는지 본다(docs/features/memory/task-knowledge/design.md). */
@BackendIntegrationTest
class ChangedPlaybookTurnTest {
    private static final String SITE = "oliveyoung";
    private static final String FLOW = "references/flow.md";
    private static final String CHANGED = "그 뒤 바뀌었다";
    private static final Instant DAY_ONE = Instant.parse("2026-11-11T01:00:00Z");
    private static final Instant DAY_TWO = Instant.parse("2026-11-12T01:00:00Z");

    @Autowired
    ChatService chat;

    @Autowired
    RoomConversations rooms;

    @Autowired
    AppUserRepository users;

    @Autowired
    AllowedPersonRepository people;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository executionEvents;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    TaskKnowledgeTrail trail;

    @Autowired
    ServicePlaybooks playbooks;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock clock;

    private final AtomicInteger answers = new AtomicInteger();
    private List<Map<String, Object>> originals;
    private AllowedPerson allowed;
    private CurrentUser dad;
    private Long room;


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    @BeforeEach
    void setUp() {
        stub().reset();
        stub().willAnswer(command -> HermesRunResult.of("changed-playbook-" + answers.incrementAndGet(), command.sessionId(), "completed", "답",
            "model", "provider", TokenUsage.empty()));
        executionEvents.deleteAll();
        executions.deleteAll();
        messages.deleteAll();
        conversations.deleteAll();
        agents.deleteAll();
        users.deleteAll();
        clock.set(DAY_ONE);
        TestPlaybookData.seed(jdbc);
        TestPlaybookData.seedCommon(jdbc);
        originals = jdbc.queryForList("select id, content, revision, status from memory where scope = 'SERVICE' and collection = 'task-knowledge'");
        String profile = "changed-playbook-" + UUID.randomUUID();
        allowed = people.save(AllowedPerson.of(profile + "@example.com", "dad", profile));
        AppUser user = users.save(AppUser.of(profile + "@example.com", "dad", 1L, UserRole.MEMBER));
        agents.save(Agent.of(profile, "비서", profile, "http://agent-runtime.test/p/" + profile, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, user.id()));
        dad = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        room = rooms.findOrCreate(dad).id();
    }


    @AfterEach
    void tearDown() {
        originals.forEach(row -> jdbc.update("update memory set content = ?, revision = ?, status = ? where id = ?",
            row.get("content"), row.get("revision"), row.get("status"), row.get("id")));
        people.delete(allowed);
    }


    @Test
    @DisplayName("읽은 절의 버전이 바뀌면 본문 없이 사이트 이름만 질문 앞에 알리고, 새 버전을 읽은 다음 turn 부터는 알리지 않는다")
    void noticesUntilNewVersionIsRead() {
        send("주문 내역 봐 줘");
        read(SITE, FLOW, "screen-flow");
        assertThat(send("고마워").input()).as("바뀌지 않았다").doesNotContain(CHANGED);

        edit(SITE, FLOW);
        HermesRunCommand noticed = send("다시 봐 줘");
        assertThat(noticed.input()).contains("이 대화에서 읽은 oliveyoung 작업 지식이 그 뒤 바뀌었다", "task_knowledge_read")
            .doesNotContain("목록을 연다", "브라우저 공통 요령").endsWith("[사용자 메시지]\n다시 봐 줘");
        assertThat(noticed.instructions()).as("대화 내내 같아야 하는 지침에는 넣지 않는다").doesNotContain(CHANGED);

        read(SITE, FLOW, "screen-flow");
        assertThat(send("고마워").input()).doesNotContain(CHANGED);
    }


    @Test
    @DisplayName("같은 파일의 다른 절이나 절 목록만 다시 읽으면 앞에서 읽은 절은 옛 글이라 계속 알린다")
    void keepsNoticeWhenOtherSectionWasRead() {
        send("주문 내역 봐 줘");
        read(SITE, PlaybookFormat.MAIN, "payment-history");
        edit(SITE, PlaybookFormat.MAIN);
        send("다시 봐 줘");
        read(SITE, PlaybookFormat.MAIN, "index");
        read(SITE, PlaybookFormat.MAIN, "returns");

        assertThat(send("한 번 더").input()).contains(CHANGED);
    }


    @Test
    @DisplayName("읽은 절의 이름이 바뀌면 알리고, 그 파일의 새 절을 읽으면 알리지 않는다")
    void clearsRenamedSectionByFile() {
        send("주문 내역 봐 줘");
        read(SITE, FLOW, "screen-flow");
        jdbc.update("update memory set content = ?, revision = revision + 1 where id = ?", "## 흐름 {#order-list}\n목록을 연다.", file(SITE, FLOW).id());
        assertThat(send("다시 봐 줘").input()).contains(CHANGED);

        read(SITE, FLOW, "order-list");
        assertThat(send("고마워").input()).doesNotContain(CHANGED);
    }


    @Test
    @DisplayName("브라우저 공통 요령도 바뀌면 화면 도구를 쓰기 전에 다시 읽으라고 알리고, 다시 읽으면 알리지 않는다")
    void noticesCommonPlaybook() {
        send("화면 봐 줘");
        read(PlaybookFormat.COMMON, PlaybookFormat.MAIN, PlaybookFormat.ALL);
        edit(PlaybookFormat.COMMON, PlaybookFormat.MAIN);
        assertThat(send("다시 봐 줘").input()).contains("브라우저 공통 요령(browser)이 그 뒤 바뀌었다").doesNotContain("작업 지식이 그 뒤");

        read(PlaybookFormat.COMMON, PlaybookFormat.MAIN, PlaybookFormat.ALL);
        assertThat(send("고마워").input()).doesNotContain(CHANGED);
    }


    @Test
    @DisplayName("중지한 답이 새 버전을 읽었으면 다음 답이 그 글을 이어받는지 알 수 없어 계속 알린다")
    void keepsNoticeWhenNewVersionWasReadByCancelledRun() {
        send("주문 내역 봐 줘");
        read(SITE, FLOW, "screen-flow");
        edit(SITE, FLOW);
        send("다시 봐 줘");
        read(SITE, FLOW, "screen-flow");
        jdbc.update("update agent_execution set status = 'CANCELLED' where id = ?", lastRun().id());

        assertThat(send("이어서 해 줘").input()).contains(CHANGED);
    }


    @Test
    @DisplayName("다른 대화에서 읽은 요령과 같은 대화의 하위 작업이 다른 session 에서 읽은 요령은 알리지 않는다")
    void ignoresReadsOfOtherSessions() {
        Long other = conversations.save(Conversation.startedBy(dad.id(), "다른 대화", conversations.findById(room).orElseThrow().agentId(), DAY_ONE)).id();
        send("주문 내역 봐 줘");
        read(SITE, FLOW, "screen-flow");
        jdbc.update("update agent_execution set conversation_id = ? where id = ?", other, lastRun().id());
        send("결제 내역 봐 줘");
        read(SITE, PlaybookFormat.MAIN, "payment-history");
        jdbc.update("update agent_execution set hermes_session_id = 'fos-subtask' where id = ?", lastRun().id());
        edit(SITE, FLOW);
        edit(SITE, PlaybookFormat.MAIN);

        assertThat(send("다시 봐 줘").input()).doesNotContain(CHANGED);
    }


    @Test
    @DisplayName("비서가 옛 버전을 읽은 뒤 하위 에이전트만 새 버전을 읽으면 계속 알리고, 하위 에이전트만 읽은 요령은 바뀌어도 알리지 않는다")
    void separatesSubagentReads() {
        send("주문 내역 봐 줘");
        read(SITE, FLOW, "screen-flow");
        readBySubagent(PlaybookFormat.COMMON, PlaybookFormat.MAIN, PlaybookFormat.ALL);
        edit(SITE, FLOW);
        edit(PlaybookFormat.COMMON, PlaybookFormat.MAIN);
        readBySubagent(SITE, FLOW, "screen-flow");

        assertThat(send("다시 봐 줘").input()).contains("oliveyoung 작업 지식이 그 뒤 바뀌었다").doesNotContain("브라우저 공통 요령(browser)");
    }


    @Test
    @DisplayName("날이 바뀌어 새 session 으로 시작하면 앞 session 에서 읽은 요령을 알리지 않는다")
    void forgetsReadsWhenDayRollsSession() {
        send("주문 내역 봐 줘");
        read(SITE, FLOW, "screen-flow");
        edit(SITE, FLOW);
        clock.set(DAY_TWO);

        assertThat(send("다시 봐 줘").input()).contains("[어제까지의 대화 요약]").doesNotContain(CHANGED);
    }


    @Test
    @DisplayName("읽은 뒤 사이트가 지워지면 다시 읽을 글이 없어 알리지 않는다")
    void ignoresDeletedPlaybook() {
        send("주문 내역 봐 줘");
        read(SITE, FLOW, "screen-flow");
        jdbc.update("update memory set status = 'FORGOTTEN', revision = revision + 1 where scope = 'SERVICE' and document_key like 'oliveyoung--file--%'");

        assertThat(send("다시 봐 줘").input()).doesNotContain(CHANGED);
    }


    private HermesRunCommand send(String text) {
        chat.send(dad, room, text, null);
        return stub().received().getLast();
    }


    /** 마지막 실행이 지금 버전의 그 절을 읽은 것으로 남긴다. */
    private void read(String site, String path, String section) {
        read(site, path, section, "call-" + UUID.randomUUID());
    }


    private void read(String site, String path, String section, String callId) {
        PlaybookFile file = file(site, path);
        trail.read(lastRun().id(), file.ref(section), file.version(), "INLINE", callId);
    }


    /** 하위 에이전트의 읽기는 부모 실행 줄에 남는다. */
    private void readBySubagent(String site, String path, String section) {
        PlaybookFile file = file(site, path);
        String callId = "call-" + UUID.randomUUID();
        trail.readBySubagent(lastRun().id(), file.ref(section), file.version(), callId);
        read(site, path, section, callId);
    }


    private void edit(String site, String path) {
        jdbc.update("update memory set revision = revision + 1 where id = ?", file(site, path).id());
    }


    private PlaybookFile file(String site, String path) {
        return playbooks.find(site).orElseThrow().files().get(path);
    }


    private AgentExecution lastRun() {
        return executions.findAll().stream().filter(run -> run.conversationId() != null).max(Comparator.comparing(AgentExecution::id)).orElseThrow();
    }
}

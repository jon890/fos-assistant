package com.bifos.assistant.taskcatalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.nextturn.application.PendingMessageService;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.connector.handoff.application.StoppedWorkReads;
import com.bifos.assistant.connector.handoff.application.StoppedWorkRelease;
import com.bifos.assistant.connector.handoff.application.dto.StopReleaseResult;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAskOpening;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.ResumeItems;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.task.application.BriefingResume;
import com.bifos.assistant.task.application.BriefingStops;
import com.bifos.assistant.task.application.dto.ResumeAnswer;
import com.bifos.assistant.task.application.dto.ResumeOutcome;
import com.bifos.assistant.taskcatalog.application.ResumeCards;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FinishedWorkFixture;
import com.bifos.assistant.testsupport.PendingQueueFixtures;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 할 일 보드 대기 카드의 [이어 하기] 가 모음에 없는 카드의 풀린 까닭을 브리핑과 같게 답하고, 선택 카드와 질문 열쇠도 요청자 것만 다루는지 본다(task-catalog 스펙 REQ7,
 * REQ8, REQ16, 설계 「검증 전략」 의 REQ7, REQ8 줄).
 */
@BackendIntegrationTest
class TaskCatalogResumeOutcomeTest {
    private static final Duration WAIT_LIMIT = Duration.ofSeconds(10);
    private static final String STORE = "가게를 골라 주세요.\n<ask>\n<question header=\"가게\">어디서 살까요?</question>\n"
        + "<option>마트</option>\n<option>시장</option>\n</ask>";

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    ProactiveCheckRepository checks;

    @Autowired
    DelegatedSubtaskRepository subtasks;

    @Autowired
    DelegatedAskOpening askOpening;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    TurnCancellation turns;

    @Autowired
    StoppedWorkReads reads;

    @Autowired
    StoppedWorkRelease releases;

    @Autowired
    PendingMessageService pending;

    @Autowired
    PendingMessageStore pendingRows;

    @Autowired
    ResumeCards cards;

    @Autowired
    BriefingStops stops;

    @Autowired
    BriefingResume briefingResume;

    private FinishedWorkFixture fixture;
    private CurrentUser owner;
    private Agent agent;
    private Conversation room;
    private Instant base;
    private long second;


    @BeforeEach
    void setUp() {
        PendingQueueFixtures.clearAll(jdbc);
        ((StubHermesRunsClient)hermes).reset();
        ((StubHermesRunsClient)hermes).willReturn(HermesRunResult.of("run", "session", "completed", "답", "model", "provider",
            TokenUsage.empty()));
        fixture = new FinishedWorkFixture(jdbc, users, agents, conversations, executions, messages);
        owner = fixture.user();
        agent = primaries.make(owner, fixture.agent(owner, "비서"));
        room = fixture.room(owner, agent, Instant.now().minus(Duration.ofDays(30)));
        base = Instant.now().minus(Duration.ofDays(3)).truncatedTo(ChronoUnit.SECONDS);
        second = 0;
    }


    @AfterEach
    void tearDown() {
        ((StubHermesRunsClient)hermes).releaseSubmits();
        awaitIdle();
        PendingQueueFixtures.clearAll(jdbc);
        jdbc.update("DELETE FROM decision_feedback_event WHERE user_id = ?", owner.id());
        jdbc.update("DELETE FROM notification WHERE user_id = ?", owner.id());
        jdbc.update("DELETE FROM proactive_check WHERE user_id = ?", owner.id());
        jdbc.update("DELETE FROM execution_event WHERE execution_id IN (SELECT id FROM agent_execution WHERE user_id = ?)", owner.id());
        fixture.cleanup();
    }


    @Test
    @DisplayName("모음에 없는 카드는 브리핑과 같은 까닭으로 답한다. 그만둔 맡긴 일과 그만둔 넘기기는 그만둔 일, 마지막 실행이 실패한 일은 끝난 일, 다 했어요로 닫은 넘기기는 이어 가는 중이다")
    void settledReasons() {
        AgentExecution stoppedAnswer = turn(archive(), "메일 보내 줘");
        UUID stoppedWork = fixture.action(workRun(stoppedAnswer, "메일 보내기", "STOPPED"), "gmail", "send_mail", "WRITE", "PENDING", null,
            null);
        AgentExecution failed = turn(room, "실패한 일");
        UUID failedApproval = fixture.action(failed, "gmail", "send_mail", "WRITE", "PENDING", null, null);
        fixture.failWith(failed, "HERMES_TIMEOUT");
        AgentExecution stopped = turn(archive(), "그만둔 로그인");
        UUID stoppedLogin = fixture.handoff(stopped, stopped.startedAt(), stopped.startedAt().plusSeconds(30), "STOPPED");
        AgentExecution done = turn(archive(), "로그인 마친 일");
        UUID doneLogin = fixture.handoff(done, done.startedAt(), done.startedAt().plusSeconds(30), "DONE");

        assertThat(openKeys(owner, "action:" + stoppedWork, "action:" + failedApproval, "action:" + stoppedLogin, "action:" + doneLogin)).isEmpty();
        assertThat(outcome("action:" + stoppedWork)).isEqualTo(ResumeOutcome.STOPPED);
        assertThat(outcome("action:" + stoppedLogin)).isEqualTo(ResumeOutcome.STOPPED);
        assertThat(outcome("action:" + failedApproval)).isEqualTo(ResumeOutcome.FINISHED);
        assertThat(outcome("action:" + doneLogin)).isEqualTo(ResumeOutcome.ALREADY_RUNNING);
        assertThat(userTexts()).isEmpty();
    }


    @Test
    @DisplayName("답하지 않은 채 하위 작업을 그만둔 질문은 그만둔 일, 실패한 질문은 끝난 일이고 열린 질문은 그 카드로 간다")
    void questionKeys() {
        AgentExecution answer = turn(room, "가계부 정리해 줘");
        AgentExecution open = question(workRun(answer, "카드 내역 정리", "PAUSED"));
        AgentExecution stopped = question(workRun(turn(room, "통장 정리해 줘"), "통장 내역 정리", "STOPPED"));
        AgentExecution failed = question(workRun(turn(room, "영수증 정리해 줘"), "영수증 정리", "FAILED"));

        assertThat(openKeys(owner, "question:" + open.id(), "question:" + stopped.id(), "question:" + failed.id())).containsExactly("question:" + open.id());
        ResumeAnswer live = cards.resume(owner, "question:" + open.id());
        assertThat(live.outcome()).isEqualTo(ResumeOutcome.LIVE);
        assertThat(live.target().kind()).isEqualTo("question");
        assertThat(outcome("question:" + stopped.id())).isEqualTo(ResumeOutcome.STOPPED);
        assertThat(outcome("question:" + failed.id())).isEqualTo(ResumeOutcome.FINISHED);
    }


    @Test
    @DisplayName("지운 대화의 선택 카드와 질문 열쇠는 그만둔 일이고, 남의 선택 카드와 질문 열쇠는 멈춤을 다시 읽지 않고 없는 열쇠와 같이 그만둔 일이며 아무것도 적지 않는다")
    void deletedAndForeignAskAndQuestionKeys() {
        Conversation archive = archive();
        ChatMessage ask = askStop(archive, "가게 골라 줘");
        AgentExecution asked = question(workRun(turn(archive, "가계부 정리해 줘"), "카드 내역 정리", "PAUSED"));
        assertThat(openKeys(owner, "ask:" + ask.id(), "question:" + asked.id())).containsExactlyInAnyOrder("ask:" + ask.id(), "question:" + asked.id());

        CurrentUser stranger = fixture.user();
        assertThat(cards.resume(stranger, "ask:" + ask.id()).outcome()).isEqualTo(ResumeOutcome.STOPPED);
        assertThat(cards.resume(stranger, "question:" + asked.id()).outcome()).isEqualTo(ResumeOutcome.STOPPED);
        assertThat(cards.resume(stranger, "question:987654321").outcome()).isEqualTo(ResumeOutcome.STOPPED);
        verify(stops, never()).revisit(argThat(user -> user != null && stranger.id().equals(user.id())), any(), any(), any());
        assertThat(openKeys(owner, "ask:" + ask.id(), "question:" + asked.id())).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM decision_feedback_event WHERE user_id IN (?, ?)", Integer.class, owner.id(),
            stranger.id())).isZero();

        fixture.delete(archive, Instant.now());
        assertThat(openKeys(owner, "ask:" + ask.id(), "question:" + asked.id())).isEmpty();
        assertThat(outcome("ask:" + ask.id())).isEqualTo(ResumeOutcome.STOPPED);
        assertThat(outcome("question:" + asked.id())).isEqualTo(ResumeOutcome.STOPPED);
    }


    @Test
    @DisplayName("탭에서 다시 시킨 하루 지난 선택 카드는 탭에서 빠지고, 그 카드를 짚은 브리핑 단추를 누르면 이미 이어 가고 있다")
    void tabResumedAskIsRunningForBriefing() {
        ChatMessage ask = askStop(room, "장 봐 줘");
        AgentExecution turn = executions.findById(ask.executionId()).orElseThrow();
        Long answerId = briefing("ask:" + ask.id(), turn, null);

        assertThat(cards.resume(owner, "ask:" + ask.id()).outcome()).isEqualTo(ResumeOutcome.RESUMED);
        awaitIdle();

        assertThat(userTexts().getLast()).contains("선택 카드에서 멈춘 일 이어서 해 줘");
        assertThat(openKeys(owner, "ask:" + ask.id())).isEmpty();
        assertThat(briefingResume.resume(owner, answerId, "r1").outcome()).isEqualTo(ResumeOutcome.ALREADY_RUNNING);
    }


    @Test
    @DisplayName("하다 만 일에는 직접 더한 할 일과 예약 작업 트리의 카드, 브리핑에서 다시 시킨 선택 카드가 없다")
    void skipsFollowUpsUnattendedAndBriefingResumed() {
        AgentExecution asked = turn(room, "할 일 더해 줘");
        fixture.followUp(owner, room, asked, "치과 예약하기", "OPEN", null);
        AgentExecution scheduled = turn(room, "예약 작업");
        fixture.unattended(scheduled);
        fixture.action(scheduled, "gmail", "send_mail", "WRITE", "PENDING", null, null);
        ChatMessage resumedAsk = askStop(room, "장 봐 줘");
        briefing("ask:" + resumedAsk.id(), executions.findById(resumedAsk.executionId()).orElseThrow(), Instant.now());

        assertThat(cards.names(owner)).isEmpty();
        assertThat(cards.resume(owner, "ask:" + resumedAsk.id()).outcome()).isEqualTo(ResumeOutcome.ALREADY_RUNNING);
    }


    @Test
    @DisplayName("다시 시키려고 하위 작업을 그만둬 놓은 로그인 일은 대기 글을 취소하면 카드 그만둠으로 빠지지 않고 탭에 다시 들며 다시 누르면 다시 시킨다")
    void stoppedSubtaskReleaseComesBack() {
        AgentExecution run = workRun(turn(room, "두유 주문해 줘"), "두유 주문", "PAUSED");
        UUID handoff = fixture.handoff(run, run.startedAt().plusSeconds(2), null, null);
        String key = "action:" + handoff;
        assertThat(openKeys(owner, key)).containsExactly(key);
        Long subtaskId = jdbc.queryForObject("SELECT subtask_id FROM agent_execution WHERE id = ?", Long.class, run.id());
        doAnswer(invocation -> {
            jdbc.update("UPDATE delegated_subtask SET status = 'STOPPED' WHERE id = ?", subtaskId);
            jdbc.update("UPDATE connector_action SET handoff_closed_at = ?, handoff_outcome = 'STOPPED' WHERE public_id = ?",
                Timestamp.from(Instant.now()), FinishedWorkFixture.bytes(handoff));
            return StopReleaseResult.SUBTASK_STOPPED;
        }).when(releases).release(any(), any());
        PendingQueueFixtures.queue(pendingRows, room.id(), "멈춰 둔 글", true, Instant.now());
        ResumeAnswer first;
        try {
            first = cards.resume(owner, key);
        } finally {
            Mockito.reset(releases);
        }
        assertThat(first.outcome()).isEqualTo(ResumeOutcome.RESUMED);

        pending.cancel(owner, room.id(), first.queue().items().getLast().id());

        assertThat(openKeys(owner, key)).containsExactly(key);
        PendingQueueFixtures.clearAll(jdbc);
        assertThat(cards.resume(owner, key).outcome()).isEqualTo(ResumeOutcome.RESUMED);
        awaitIdle();
    }


    @Test
    @DisplayName("탭 카드를 동시에 두 번 눌러도 둘 다 판정을 마친 뒤 사용자 줄 잠금에서 한 번만 다시 시킨다")
    void concurrentTabPressesSendOnce() throws Exception {
        AgentExecution turn = turn(room, "두유 주문해 줘");
        UUID handoff = fixture.handoff(turn, turn.startedAt().plusSeconds(1), null, null);
        CountDownLatch judged = new CountDownLatch(2);
        doAnswer(invocation -> {
            judged.countDown();
            if (!judged.await(WAIT_LIMIT.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new IllegalStateException("두 요청이 판정에 함께 닿지 않았다");
            }
            return invocation.callRealMethod();
        }).when(reads).resumable(any());

        List<ResumeOutcome> outcomes;
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<ResumeAnswer> first = pool.submit(() -> cards.resume(owner, "action:" + handoff));
            Future<ResumeAnswer> second = pool.submit(() -> cards.resume(owner, "action:" + handoff));
            outcomes = List.of(first.get(WAIT_LIMIT.toSeconds(), TimeUnit.SECONDS).outcome(),
                second.get(WAIT_LIMIT.toSeconds(), TimeUnit.SECONDS).outcome());
        } finally {
            Mockito.reset(reads);
        }
        awaitIdle();

        assertThat(outcomes).containsExactlyInAnyOrder(ResumeOutcome.RESUMED, ResumeOutcome.ALREADY_RUNNING);
        assertThat(userTexts()).singleElement().satisfies(text -> assertThat(text).endsWith("\"두유 주문해 줘\" 하다 naver-shopping 로그인에서 멈춘 일 이어서 해 줘"));
    }


    /** 그 열쇠들 가운데 지금 이어 할 수 있는 것이다. 보드 대기 카드에 이어 하기 열쇠를 붙이는 판정과 같다. */
    private Set<String> openKeys(CurrentUser user, String... keys) {
        return cards.leads(user, Instant.now().minus(Duration.ofDays(30)),
            Stream.of(keys).collect(Collectors.toMap(Function.identity(), Set::of))).keySet();
    }


    private ResumeOutcome outcome(String key) {
        return cards.resume(owner, key).outcome();
    }


    @Test
    @DisplayName("20일 전에 실패한 질문은 끝난 일이고 20일 전에 그만둔 질문은 그만둔 일이다. 이어 하기가 열쇠의 멈춘 때부터 다시 보아 고정 폭에 잘리지 않는다")
    void twentyDayOldQuestionKeys() {
        base = Instant.now().minus(Duration.ofDays(20)).truncatedTo(ChronoUnit.SECONDS);
        AgentExecution stopped = question(workRun(turn(room, "통장 정리해 줘"), "통장 내역 정리", "STOPPED"));
        AgentExecution failed = question(workRun(turn(room, "영수증 정리해 줘"), "영수증 정리", "FAILED"));

        assertThat(outcome("question:" + stopped.id())).isEqualTo(ResumeOutcome.STOPPED);
        assertThat(outcome("question:" + failed.id())).isEqualTo(ResumeOutcome.FINISHED);
        assertThat(userTexts()).isEmpty();
    }


    private Conversation archive() {
        return fixture.archive(owner, agent, base.minus(Duration.ofDays(1)));
    }


    /** 그 대화에서 내 질문으로 돈 루트 turn 이다. 사흘 전부터 1분씩 늦게 시작한다. */
    private AgentExecution turn(Conversation conversation, String question) {
        second += 60;
        Instant at = base.plusSeconds(second);
        AgentExecution run = fixture.root(owner, agent, conversation, at, at.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        ChatMessage message = messages.save(ChatMessage.fromUser(conversation.id(), owner.id(), question, at));
        jdbc.update("UPDATE agent_execution SET question_message_id = ? WHERE id = ?", message.id(), run.id());
        return executions.findById(run.id()).orElseThrow();
    }


    /** 플러그인 판정 줄을 남기고 답하지 않은 선택 카드로 끝난 답이다. */
    private ChatMessage askStop(Conversation conversation, String question) {
        AgentExecution turn = turn(conversation, question);
        fixture.action(turn, "gmail", "search_mail", "READ", "SUCCEEDED", turn.startedAt().plusSeconds(61), null);
        return messages.save(ChatMessage.fromAssistant(conversation.id(), STORE, turn.id(), turn.startedAt().plusSeconds(4)));
    }


    /** 그 답이 맡긴 일의 하위 작업 한 줄과 그 실행이다. */
    private AgentExecution workRun(AgentExecution answer, String name, String status) {
        DelegatedSubtask line = subtasks.save(DelegatedSubtask.waiting(null, 0, "catalog-" + UUID.randomUUID(), owner.id(),
            answer.conversationId(), answer.id(), null, agent.id(), name, name + " 해 줘", List.of(), "fos-" + UUID.randomUUID(), null,
            answer.startedAt()));
        jdbc.update("UPDATE delegated_subtask SET work_id = id, status = ? WHERE id = ?", status, line.id());
        AgentExecution run = fixture.delegation(answer, agent, answer.startedAt().plusSeconds(1), answer.startedAt().plusSeconds(30),
            ExecutionStatus.SUCCEEDED);
        jdbc.update("UPDATE agent_execution SET subtask_id = ? WHERE id = ?", line.id(), run.id());
        return executions.findById(run.id()).orElseThrow();
    }


    /** 그 하위 작업 실행이 사람에게 연 질문이다. */
    private AgentExecution question(AgentExecution run) {
        transactions.executeWithoutResult(status -> askOpening.open(run.id(), AskContent.of(List.of(new AskContent.Question("카드",
            "어느 카드부터 볼까요?", "정리 순서를 정하려고요", false,
            List.of(new AskContent.Option("신용", null, null, true), new AskContent.Option("체크", null, null, false)), "더 자주 써요")))));
        jdbc.update("UPDATE agent_execution SET asked_at = ? WHERE id = ?", Timestamp.from(run.startedAt().plusSeconds(5)), run.id());
        return run;
    }


    /** 기본 대화에 그 멈춤 하나를 짚은 브리핑 답을 남긴다. 답 메시지 번호다. */
    private Long briefing(String key, AgentExecution turn, Instant resumedAt) {
        Instant at = Instant.now().minusSeconds(600);
        AgentExecution run = fixture.root(owner, agent, room, at, at.plusSeconds(10), ExecutionStatus.SUCCEEDED);
        ProactiveCheck check = transactions.execute(status -> checks.save(
            ProactiveCheck.started(owner.id(), agent.id(), room.id(), CheckTrigger.BRIEFING, false, at)));
        jdbc.update("UPDATE proactive_check SET root_execution_id = ? WHERE id = ?", run.id(), check.id());
        transactions.executeWithoutResult(status -> checks.recordResumeItems(check.id(), ResumeItems.of(List.of(
            new ResumeItems.Item("r1", List.of(key), key, room.id(), "answer:" + turn.id(), turn.startedAt(), resumedAt, List.of())))));
        return messages.save(ChatMessage.fromAssistant(room.id(), "<result title=\"아침 브리핑\">\n<item resume=\"r1\">장보기</item>\n</result>",
            run.id(), at.plusSeconds(10))).id();
    }


    private List<String> userTexts() {
        return messages.findByConversationIdOrderByIdAsc(room.id()).stream()
            .filter(message -> message.role() == MessageRole.USER && message.createdAt().isAfter(Instant.now().minus(Duration.ofHours(1))))
            .map(ChatMessage::content)
            .toList();
    }


    private void awaitIdle() {
        long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
        BooleanSupplier idle = () -> !turns.markOf(room.id()).running();
        while (!idle.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                fail("기본 대화의 turn 종료를 %s 안에 보지 못했다", WAIT_LIMIT);
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                fail("기다리는 중에 끊겼다");
            }
        }
    }
}

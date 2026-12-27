package com.bifos.assistant.taskcatalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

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
import com.bifos.assistant.context.domain.UnattendedInstructions;
import com.bifos.assistant.connector.handoff.application.StoppedWorkReads;
import com.bifos.assistant.feedback.application.ReactionLedger;
import com.bifos.assistant.feedback.application.dto.ControlEntry;
import com.bifos.assistant.feedback.application.dto.FeedbackEntry;
import com.bifos.assistant.feedback.domain.type.FeedbackActor;
import com.bifos.assistant.feedback.domain.type.FeedbackEventType;
import com.bifos.assistant.feedback.domain.type.FeedbackSubjectType;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.ResumeItems;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.contract.agent.WorkTreeItem;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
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
import com.bifos.assistant.worktree.application.WorkTreeService;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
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
 * 보드 대기 카드의 "이어 하기" 가 브리핑과 같은 멈춘 일 판정으로 일을 고르고 브리핑 이어 하기와 같은 결과를 내는지 본다(task-catalog 스펙 REQ7, REQ8,
 * REQ16, REQ33). 사이트 넘기기의 플러그인은 연결하지 않았으므로 이어 갈 수 없는 넘기기다.
 */
@BackendIntegrationTest
class TaskCatalogResumeTest {
    private static final Duration WAIT_LIMIT = Duration.ofSeconds(10);
    private static final String QUESTION = "두유 주문해 줘\n저번 거랑 같은 걸로";
    private static final String STORE = "가게를 골라 주세요.\n<ask>\n<question header=\"가게\">어디서 살까요?</question>\n"
        + "<option>쿠팡</option>\n<option>네이버</option>\n</ask>";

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
    TransactionTemplate transactions;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    TurnCancellation turns;

    @Autowired
    PendingMessageService pending;

    @Autowired
    PendingMessageStore pendingRows;

    @Autowired
    StoppedWorkReads reads;

    @Autowired
    ResumeCards cards;

    @Autowired
    BriefingResume briefingResume;

    @Autowired
    WorkTreeService workTree;

    @Autowired
    BriefingStops briefingStops;

    @Autowired
    ReactionLedger ledger;

    private FinishedWorkFixture fixture;
    private CurrentUser owner;
    private Agent agent;
    private Conversation room;
    private Instant yesterday;


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    @BeforeEach
    void setUp() {
        PendingQueueFixtures.clearAll(jdbc);
        stub().reset();
        stub().willReturn(HermesRunResult.of("run", "session", "completed", "답", "model", "provider", TokenUsage.empty()));
        fixture = new FinishedWorkFixture(jdbc, users, agents, conversations, executions, messages);
        owner = fixture.user();
        agent = primaries.make(owner, fixture.agent(owner, "비서"));
        room = fixture.room(owner, agent, Instant.now().minus(Duration.ofDays(30)));
        yesterday = Instant.now().minus(Duration.ofDays(1)).truncatedTo(ChronoUnit.SECONDS);
    }


    @AfterEach
    void tearDown() {
        stub().releaseSubmits();
        awaitIdle();
        PendingQueueFixtures.clearAll(jdbc);
        jdbc.update("DELETE FROM decision_feedback_event WHERE user_id = ?", owner.id());
        jdbc.update("DELETE FROM notification WHERE user_id = ?", owner.id());
        jdbc.update("DELETE FROM proactive_check WHERE user_id = ?", owner.id());
        jdbc.update("DELETE FROM execution_event WHERE execution_id IN (SELECT id FROM agent_execution WHERE user_id = ?)", owner.id());
        fixture.cleanup();
    }


    @Test
    @DisplayName("아침 브리핑이 짚은 로그인 멈춤도 비서 제안 입력의 하다 만 일에 들고, 이름은 내 질문의 첫 줄이며 8일 전에 멈춘 일은 없다")
    void namesStopsRegardlessOfBriefing() {
        AgentExecution turn = turn(yesterday);
        UUID handoff = fixture.handoff(turn, turn.startedAt().plusSeconds(1), null, null);
        briefing("action:" + handoff, turn, null);
        AgentExecution old = turn(Instant.now().minus(Duration.ofDays(8)));
        fixture.handoff(old, old.startedAt().plusSeconds(1), null, null);

        assertThat(cards.names(owner)).containsExactly("두유 주문해 줘");
    }


    @Test
    @DisplayName("이어 갈 수 없는 로그인 카드를 이어 하면 넘기기를 닫고 기본 대화에 정해 둔 글을 보내며, turn 입력에 기록 구역이 들고 그 카드는 탭에서 빠진다")
    void resumesLogin() {
        UUID handoff = login();

        ResumeAnswer answer = cards.resume(owner, "action:" + handoff);
        awaitIdle();

        assertThat(answer.outcome()).isEqualTo(ResumeOutcome.RESUMED);
        assertThat(userTexts().getLast()).isEqualTo("어제 \"두유 주문해 줘\" 하다 naver-shopping 로그인에서 멈춘 일 이어서 해 줘");
        assertThat(outcome(handoff)).isEqualTo("UNAVAILABLE");
        String input = stub().received().getLast().input();
        String record = input.substring(input.indexOf("[멈춘 일 기록]"), input.indexOf("이 일을 어디까지 했는지 위 기록으로"));
        assertThat(record).contains("<external-data>", "일: 두유 주문해 줘", QUESTION, "멈춘 자리: naver-shopping 로그인");
        assertThat(openKeys(owner, "action:" + handoff)).isEmpty();
        assertThat(jdbc.queryForList("SELECT subject_key FROM decision_feedback_event WHERE user_id = ?", String.class, owner.id()))
            .isNotEmpty()
            .allSatisfy(key -> assertThat(key).startsWith("task_catalog_stop:").doesNotContain("두유"));
    }


    @Test
    @DisplayName("할 일 보드 대기 카드의 일을 이어 하면, 예약 작업에서 나온 일은 보기만 하고 사람이 시작한 일은 쓸 수 있다")
    void resumedWorkFollowsFirstExecution() {
        for (boolean viewOnly : new boolean[] {true, false}) {
            AgentExecution turn = turn(yesterday);
            jdbc.update("UPDATE agent_execution SET view_only = ? WHERE id = ?", viewOnly, turn.id());
            UUID handoff = fixture.handoff(turn, turn.startedAt().plusSeconds(1), null, null);

            assertThat(cards.resume(owner, "action:" + handoff).outcome()).isEqualTo(ResumeOutcome.RESUMED);
            awaitIdle();

            assertThat(stub().received().getLast().instructions().contains(UnattendedInstructions.SECTION)).as("지시문에 보기만 하는 기준이 드는지")
                .isEqualTo(viewOnly);
            assertThat(jdbc.queryForObject("SELECT view_only FROM agent_execution WHERE user_id = ? ORDER BY id DESC LIMIT 1", Boolean.class, owner.id()))
                .as("실행 줄에 적힌 값").isEqualTo(viewOnly);
        }
    }


    @Test
    @DisplayName("살아 있는 승인 카드를 이어 하면 그 카드로 가고 아무것도 적지 않아 카드가 남는다")
    void liveApprovalStays() {
        AgentExecution turn = turn(yesterday);
        UUID approval = fixture.action(turn, "gmail", "send_mail", "WRITE", "PENDING", null, null);
        jdbc.update("UPDATE connector_action SET expires_at = ? WHERE public_id = ?", Timestamp.from(Instant.now().plusSeconds(3600)),
            FinishedWorkFixture.bytes(approval));

        ResumeAnswer answer = cards.resume(owner, "action:" + approval);

        assertThat(answer.outcome()).isEqualTo(ResumeOutcome.LIVE);
        assertThat(answer.target().kind()).isEqualTo("approval");
        assertThat(openKeys(owner, "action:" + approval)).containsExactly("action:" + approval);
        assertThat(userTexts()).containsExactly(QUESTION);
    }


    @Test
    @DisplayName("대기 글을 취소하거나 대기 줄이 가득 차 넣지 못하면 닫은 넘기기의 일이 탭에 다시 들고 다시 누르면 다시 시킨다")
    void cancelAndFullQueueReturnCard() {
        UUID handoff = login();
        String key = "action:" + handoff;
        PendingQueueFixtures.queue(pendingRows, room.id(), "멈춰 둔 글", true, Instant.now());

        ResumeAnswer first = cards.resume(owner, key);
        assertThat(openKeys(owner, key)).isEmpty();
        pending.cancel(owner, room.id(), first.queue().items().getLast().id());

        assertThat(outcome(handoff)).isEqualTo("UNAVAILABLE");
        assertThat(openKeys(owner, key)).containsExactly(key);

        for (int index = 0; index < 4; index++) {
            PendingQueueFixtures.queue(pendingRows, room.id(), "글 " + index, true, Instant.now());
        }
        assertThatThrownBy(() -> cards.resume(owner, key)).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.PENDING_QUEUE_FULL));
        assertThat(openKeys(owner, key)).containsExactly(key);

        PendingQueueFixtures.clearAll(jdbc);
        ResumeAnswer again = cards.resume(owner, key);
        awaitIdle();
        assertThat(again.outcome()).isEqualTo(ResumeOutcome.RESUMED);
        assertThat(userTexts().getLast()).contains("naver-shopping 로그인에서 멈춘 일 이어서 해 줘");
    }


    @Test
    @DisplayName("놓은 뒤 같은 일에 새 판정 줄이 생기면 그 일은 탭에 다시 들지 않고, 열린 화면에서 누르면 이미 이어 가는 중이다")
    void releasedThenContinuedElsewhere() {
        AgentExecution turn = turn(yesterday);
        UUID handoff = fixture.handoff(turn, turn.startedAt().plusSeconds(1), null, null);
        String key = "action:" + handoff;
        PendingQueueFixtures.queue(pendingRows, room.id(), "멈춰 둔 글", true, Instant.now());
        ResumeAnswer first = cards.resume(owner, key);
        pending.cancel(owner, room.id(), first.queue().items().getLast().id());
        assertThat(openKeys(owner, key)).containsExactly(key);

        UUID later = fixture.action(turn, "naver-shopping", "search_products", "READ", "SUCCEEDED", Instant.now().plusSeconds(120), null);
        jdbc.update("UPDATE connector_action SET created_at = ? WHERE public_id = ?", Timestamp.from(Instant.now().plusSeconds(1)),
            FinishedWorkFixture.bytes(later));

        assertThat(openKeys(owner, key)).isEmpty();
        assertThat(cards.resume(owner, key).outcome()).isEqualTo(ResumeOutcome.ALREADY_RUNNING);
    }


    @Test
    @DisplayName("브리핑 단추로 다시 시킨 일은 탭에서 빠지고, 탭에서 다시 시킨 일을 브리핑 단추로 누르면 이미 이어 가고 있다")
    void briefingAndTabSeeEachOther() {
        AgentExecution turn = turn(yesterday);
        UUID handoff = fixture.handoff(turn, turn.startedAt().plusSeconds(1), null, null);
        Long answerId = briefing("action:" + handoff, turn, null);

        assertThat(cards.resume(owner, "action:" + handoff).outcome()).isEqualTo(ResumeOutcome.RESUMED);
        awaitIdle();
        assertThat(briefingResume.resume(owner, answerId, "r1").outcome()).isEqualTo(ResumeOutcome.ALREADY_RUNNING);

        AgentExecution other = turn(yesterday.plusSeconds(60));
        UUID second = fixture.handoff(other, other.startedAt().plusSeconds(1), null, null);
        Long secondAnswer = briefing("action:" + second, other, null);
        assertThat(briefingResume.resume(owner, secondAnswer, "r1").outcome()).isEqualTo(ResumeOutcome.RESUMED);
        awaitIdle();
        assertThat(openKeys(owner, "action:" + second)).isEmpty();
        assertThat(cards.resume(owner, "action:" + second).outcome()).isEqualTo(ResumeOutcome.ALREADY_RUNNING);
    }


    @Test
    @DisplayName("브리핑 단추와 탭 단추를 동시에 눌러도 메시지는 하나다")
    void concurrentBriefingAndTabSendOnce() throws Exception {
        AgentExecution turn = turn(yesterday);
        UUID handoff = fixture.handoff(turn, turn.startedAt().plusSeconds(1), null, null);
        Long answerId = briefing("action:" + handoff, turn, null);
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
            Future<ResumeAnswer> tab = pool.submit(() -> cards.resume(owner, "action:" + handoff));
            Future<ResumeAnswer> briefing = pool.submit(() -> briefingResume.resume(owner, answerId, "r1"));
            outcomes = List.of(tab.get(WAIT_LIMIT.toSeconds(), TimeUnit.SECONDS).outcome(),
                briefing.get(WAIT_LIMIT.toSeconds(), TimeUnit.SECONDS).outcome());
        } finally {
            Mockito.reset(reads);
        }
        awaitIdle();

        assertThat(outcomes).containsExactlyInAnyOrder(ResumeOutcome.RESUMED, ResumeOutcome.ALREADY_RUNNING);
        assertThat(userTexts()).hasSize(2);
    }


    @Test
    @DisplayName("없는 열쇠, 남의 열쇠, 지운 대화의 열쇠는 모두 그만둔 일이고, 남의 열쇠로 이어 해도 주인의 일은 그대로다")
    void foreignAndMissingKeysAreStopped() {
        UUID handoff = login();
        CurrentUser stranger = fixture.user();

        assertThat(cards.resume(stranger, "action:" + handoff).outcome()).isEqualTo(ResumeOutcome.STOPPED);
        assertThat(cards.resume(owner, "action:" + UUID.randomUUID()).outcome()).isEqualTo(ResumeOutcome.STOPPED);
        assertThat(cards.resume(owner, "ask:987654321").outcome()).isEqualTo(ResumeOutcome.STOPPED);
        assertThat(openKeys(owner, "action:" + handoff)).containsExactly("action:" + handoff);
        assertThat(outcome(handoff)).isNull();
        assertThat(openKeys(stranger, "action:" + handoff)).isEmpty();

        fixture.delete(room, Instant.now());
        assertThat(cards.resume(owner, "action:" + handoff).outcome()).isEqualTo(ResumeOutcome.STOPPED);
    }


    @Test
    @DisplayName("20일 전에 로그인에서 멈춘 일도 보드의 그 turn 카드에 이어 하기 열쇠가 있고, 비서 제안 입력의 하다 만 일에는 없으며, 그 열쇠로 이어 하면 다시 시키고 turn 입력의 기록 구역에 그 일이 든다")
    void resumesTwentyDayOldStopFromBoard() {
        AgentExecution turn = turn(Instant.now().minus(Duration.ofDays(20)).truncatedTo(ChronoUnit.SECONDS));
        UUID handoff = fixture.handoff(turn, turn.startedAt().plusSeconds(1), null, null);
        String key = "action:" + handoff;

        assertThat(resumeKeys()).contains(key);
        assertThat(cards.names(owner)).isEmpty();

        ResumeAnswer answer = cards.resume(owner, key);
        awaitIdle();

        assertThat(answer.outcome()).isEqualTo(ResumeOutcome.RESUMED);
        assertThat(userTexts().getLast()).contains("naver-shopping 로그인에서 멈춘 일 이어서 해 줘");
        String input = stub().received().getLast().input();
        String record = input.substring(input.indexOf("[멈춘 일 기록]"), input.indexOf("이 일을 어디까지 했는지 위 기록으로"));
        assertThat(record).contains("일: 두유 주문해 줘", "멈춘 자리: naver-shopping 로그인");
        assertResumedOnce(key);
    }


    @Test
    @DisplayName("옛 화면에서 숨긴 기록이 남은 일도 보드 대기 카드에 이어 하기 열쇠가 있고, 그 열쇠로 이어 하면 다시 시킨 뒤 보드에서 열쇠가 없어진다")
    void hiddenStopStillResumesFromBoard() {
        UUID handoff = login();
        String key = "action:" + handoff;
        FeedbackEntry hidden = FeedbackEntry.ofKey(owner.id(), FeedbackSubjectType.TASK_CATALOG_STOP,
            FeedbackSubjectType.TASK_CATALOG_STOP.key(key), FeedbackEventType.DISMISSED, FeedbackActor.USER, Instant.now())
            .reason("TASK_CATALOG_HIDE").version(key).conversation(room.id());
        transactions.executeWithoutResult(status -> ledger.append(new ControlEntry(hidden, "TASK_CATALOG", null, null)));

        assertThat(resumeKeys()).contains(key);
        assertThat(cards.resume(owner, key).outcome()).isEqualTo(ResumeOutcome.RESUMED);
        awaitIdle();

        assertThat(resumeKeys()).doesNotContain(key);
        assertResumedOnce(key);
    }


    @Test
    @DisplayName("묶음 안 다른 승인이 방금 만들어졌어도 열흘 전부터 기다린 승인 묶음에 이어 하기 열쇠가 있고, 실행하지 못한 승인 카드와 할 일에는 없다")
    void approvalGroupUsesEarliestStopAndRefusedHasNone() {
        AgentExecution old = turn(Instant.now().minus(Duration.ofDays(10)).truncatedTo(ChronoUnit.SECONDS));
        UUID first = fixture.action(old, "gmail", "send_mail", "WRITE", "PENDING", null, null);
        UUID second = fixture.action(old, "gmail", "send_mail", "WRITE", "PENDING", null, null);
        jdbc.update("UPDATE connector_action SET created_at = ? WHERE public_id = ?", Timestamp.from(Instant.now().minusSeconds(60)),
            FinishedWorkFixture.bytes(second));
        AgentExecution failed = turn(yesterday);
        UUID lost = fixture.action(failed, "drive", "upload", "WRITE", "REJECTED", yesterday.plusSeconds(30), null);
        fixture.refuse(lost, "not_executable", null);
        UUID followUp = fixture.followUp(owner, room, null, "치과 예약하기", "OPEN", null);

        Map<String, WorkTreeItem> items = board();

        assertThat(items.get("approvals:" + first).resumeKey()).isIn("action:" + first, "action:" + second);
        assertThat(items.get("approval:" + lost).resumeKey()).isNull();
        assertThat(items.get("follow-up:" + followUp).resumeKey()).isNull();
    }


    @Test
    @DisplayName("플러그인을 쓰다 물은 선택 카드에는 이어 하기 열쇠가 있고, 도구를 쓰지 않고 먼저 물은 선택 카드에는 없다")
    void onlyAskWhileWorkingHasResumeKey() {
        Instant recent = Instant.now().minus(Duration.ofHours(2)).truncatedTo(ChronoUnit.SECONDS);
        AgentExecution working = turn(recent);
        fixture.action(working, "gmail", "search_mail", "READ", "SUCCEEDED", recent.plusSeconds(2), null);
        ChatMessage workingAsk = messages.save(ChatMessage.fromAssistant(room.id(), STORE, working.id(), recent.plusSeconds(4)));
        AgentExecution talking = turn(recent.plusSeconds(600));
        ChatMessage talkingAsk = messages.save(ChatMessage.fromAssistant(room.id(), STORE, talking.id(), recent.plusSeconds(604)));

        Map<String, WorkTreeItem> items = board();

        assertThat(items).containsKeys("ask:" + workingAsk.id(), "ask:" + talkingAsk.id());
        assertThat(items.get("ask:" + workingAsk.id()).resumeKey()).isEqualTo("ask:" + workingAsk.id());
        assertThat(items.get("ask:" + talkingAsk.id()).resumeKey()).isNull();
    }


    @Test
    @DisplayName("요청한 멈춤보다 앞선 기간에 보드에 없는 보관함 대화의 선택 카드가 50건을 넘어도, 20일 전 로그인 카드의 이어 하기 열쇠가 있고 그 열쇠로 이어 하면 다시 시킨다")
    void boardKeysSurviveOverLimitOfUnrelatedStops() {
        Instant target = Instant.now().minus(Duration.ofDays(20)).truncatedTo(ChronoUnit.SECONDS);
        for (int index = 0; index < 51; index++) {
            askStop(target.minus(Duration.ofMinutes(60 + index)));
        }
        AgentExecution turn = turn(target);
        UUID handoff = fixture.handoff(turn, turn.startedAt().plusSeconds(1), null, null);
        String key = "action:" + handoff;

        assertThat(resumeKeys()).contains(key);
        assertThat(cards.resume(owner, key).outcome()).isEqualTo(ResumeOutcome.RESUMED);
        awaitIdle();
    }


    @Test
    @DisplayName("보드가 이어 하기 열쇠를 구하다 그 안의 읽기 트랜잭션이 실패해도 보드는 오류 없이 오고 열쇠만 비며, 다음 보드에서는 열쇠가 다시 있다")
    void boardSurvivesResumeKeyFailure() {
        UUID handoff = login();
        doAnswer(invocation -> transactions.execute(status -> {
            throw new IllegalStateException("멈춘 일 읽기 실패");
        })).when(briefingStops).collectOpen(any(), any(), any(), any());

        List<WorkTreeItem> waiting = workTree.board(owner).waiting();

        assertThat(waiting).isNotEmpty().allSatisfy(item -> assertThat(item.resumeKey()).isNull());
        Mockito.reset(briefingStops);
        assertThat(resumeKeys()).contains("action:" + handoff);
    }


    @Test
    @DisplayName("로그인에서 멈춘 맡긴 일 카드에 그보다 먼저 실행을 마친 승인 줄이 함께 있어도, 그 카드의 이어 하기 열쇠는 끝난 승인이 아니라 로그인 멈춤이다")
    void finishedApprovalRowIsNotResumeKey() {
        AgentExecution turn = turn(yesterday);
        UUID done = fixture.action(turn, "gmail", "send_mail", "WRITE", "SUCCEEDED", turn.startedAt().plusSeconds(61),
            turn.startedAt().plusSeconds(62));
        UUID handoff = fixture.handoff(turn, turn.startedAt().plusSeconds(120), null, null);

        List<String> keys = resumeKeys();

        assertThat(keys).contains("action:" + handoff).doesNotContain("action:" + done);
    }


    @Test
    @DisplayName("보드에서 열쇠를 받은 로그인 멈춤을 대화에서 로그인을 마쳐 닫고 이어 간 뒤 같은 열쇠로 이어 하면, 20일 전 일도 어제 일도 이어 가고 있거나 끝난 일이고 다시 시키지 않는다")
    void loginFinishedInChatAnswersWithoutResend() {
        for (Instant at : List.of(Instant.now().minus(Duration.ofDays(20)).truncatedTo(ChronoUnit.SECONDS), yesterday)) {
            AgentExecution turn = turn(at);
            UUID handoff = fixture.handoff(turn, turn.startedAt().plusSeconds(1), null, null);
            String key = "action:" + handoff;
            assertThat(resumeKeys()).contains(key);

            jdbc.update("UPDATE connector_action SET handoff_closed_at = ?, handoff_outcome = 'DONE' WHERE public_id = ?",
                Timestamp.from(at.plusSeconds(60)), FinishedWorkFixture.bytes(handoff));
            UUID continued = fixture.action(turn, "naver-shopping", "search_products", "READ", "SUCCEEDED", at.plusSeconds(120), null);
            jdbc.update("UPDATE connector_action SET created_at = ? WHERE public_id = ?", Timestamp.from(at.plusSeconds(90)),
                FinishedWorkFixture.bytes(continued));
            int texts = userTexts().size();
            int submitted = stub().received().size();

            ResumeAnswer answer = cards.resume(owner, key);
            awaitIdle();

            assertThat(answer.outcome()).as("%s 에 멈춘 일", at).isIn(ResumeOutcome.ALREADY_RUNNING, ResumeOutcome.FINISHED);
            assertThat(userTexts()).hasSize(texts);
            assertThat(stub().received()).hasSize(submitted);
            assertThat(resumeKeys()).doesNotContain(key);
        }
    }


    /** 그 열쇠로 한 번 더 이어 하면 다시 시키지 않고 기본 대화에 글이 늘지 않는다. */
    private void assertResumedOnce(String key) {
        int texts = userTexts().size();
        int submitted = stub().received().size();

        ResumeAnswer again = cards.resume(owner, key);
        awaitIdle();

        assertThat(again.outcome()).isNotEqualTo(ResumeOutcome.RESUMED);
        assertThat(userTexts()).hasSize(texts);
        assertThat(stub().received()).hasSize(submitted);
    }


    /** 그 열쇠들 가운데 지금 이어 할 수 있는 것이다. 보드 대기 카드에 이어 하기 열쇠를 붙이는 판정과 같다. */
    private Set<String> openKeys(CurrentUser user, String... keys) {
        return cards.leads(user, Instant.now().minus(Duration.ofDays(30)),
            Stream.of(keys).collect(Collectors.toMap(Function.identity(), Set::of))).keySet();
    }


    /** 보드 대기 항목들의 이어 하기 열쇠다. 기본 대화 turn 의 로그인 넘기기는 그 turn 의 맡긴 일 카드 항목이 담는다. */
    private List<String> resumeKeys() {
        return workTree.board(owner).waiting().stream().map(WorkTreeItem::resumeKey).toList();
    }


    /** 보드 대기 항목을 열쇠마다 읽는다. */
    private Map<String, WorkTreeItem> board() {
        return workTree.board(owner).waiting().stream().collect(Collectors.toMap(WorkTreeItem::key, Function.identity()));
    }


    /**
     * 그때 보관함 대화 하나의 답이 답하지 않은 선택 카드로 끝난 일이다. 기본 대화가 아니라 보드에는 없고 멈춘 일 모으기에는 든다. 대화마다 따로 두어 뒤 turn 의 사용자
     * 글이 이 카드에 답한 것으로 읽히지 않게 한다.
     */
    private void askStop(Instant at) {
        Conversation archive = fixture.archive(owner, agent, at.minusSeconds(60));
        AgentExecution run = fixture.root(owner, agent, archive, at, at.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        ChatMessage question = messages.save(ChatMessage.fromUser(archive.id(), owner.id(), QUESTION, at));
        jdbc.update("UPDATE agent_execution SET question_message_id = ? WHERE id = ?", question.id(), run.id());
        fixture.action(executions.findById(run.id()).orElseThrow(), "gmail", "search_mail", "READ", "SUCCEEDED", at.plusSeconds(61), null);
        messages.save(ChatMessage.fromAssistant(archive.id(), STORE, run.id(), at.plusSeconds(4)));
    }


    /** 어제 사이트 로그인에서 멈춘 일이다. */
    private UUID login() {
        AgentExecution turn = turn(yesterday);
        return fixture.handoff(turn, turn.startedAt().plusSeconds(1), null, null);
    }


    /** 기본 대화에서 내 질문으로 돈 루트 turn 이다. */
    private AgentExecution turn(Instant at) {
        AgentExecution run = fixture.root(owner, agent, room, at, at.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        ChatMessage question = messages.save(ChatMessage.fromUser(room.id(), owner.id(), QUESTION, at));
        jdbc.update("UPDATE agent_execution SET question_message_id = ? WHERE id = ?", question.id(), run.id());
        return executions.findById(run.id()).orElseThrow();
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
        String content = "<result title=\"아침 브리핑\">\n<item resume=\"r1\">두유 주문</item>\n</result>";
        return messages.save(ChatMessage.fromAssistant(room.id(), content, run.id(), at.plusSeconds(10))).id();
    }


    private List<String> userTexts() {
        return messages.findByConversationIdOrderByIdAsc(room.id()).stream()
            .filter(message -> message.role() == MessageRole.USER)
            .map(ChatMessage::content)
            .toList();
    }


    private String outcome(UUID handoff) {
        return jdbc.queryForObject("SELECT handoff_outcome FROM connector_action WHERE public_id = ?", String.class,
            FinishedWorkFixture.bytes(handoff));
    }


    private void awaitIdle() {
        awaitUntil("기본 대화의 turn 종료", () -> !turns.markOf(room.id()).running());
    }


    private static void awaitUntil(String what, BooleanSupplier condition) {
        long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                fail("%s 을(를) %s 안에 보지 못했다", what, WAIT_LIMIT);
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

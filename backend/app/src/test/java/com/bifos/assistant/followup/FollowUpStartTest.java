package com.bifos.assistant.followup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;

import com.bifos.assistant.task.domain.type.InstructionSource;
import com.bifos.assistant.followup.domain.ProposalText;
import com.bifos.assistant.chat.turn.application.TurnQuestions;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.nextturn.application.PendingMessageService;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskCards;
import com.bifos.assistant.crypto.application.DataKeyService;
import com.bifos.assistant.followup.application.FollowUpAgentRequests;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.FollowUpStarts;
import com.bifos.assistant.followup.application.dto.FollowUpPatch;
import com.bifos.assistant.followup.application.dto.FollowUpProposalOutcome;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.application.dto.FollowUpStart;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.task.application.TaskRunStarter;
import com.bifos.assistant.task.application.TaskService;
import com.bifos.assistant.task.application.dto.ScheduleInput;
import com.bifos.assistant.task.application.dto.TaskInput;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FinishedWorkFixture;
import com.bifos.assistant.testsupport.MysqlCase;
import com.bifos.assistant.testsupport.PendingQueueFixtures;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import com.bifos.assistant.followup.application.service.FollowUpProgress;
import com.bifos.assistant.followup.application.dto.NewFollowUp;
import com.bifos.assistant.followup.application.dto.FollowUpFinish;
import com.bifos.assistant.followup.infra.repository.FollowUpRepository;
import org.junit.jupiter.params.provider.EnumSource;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;

/**
 * 예약 작업에 저장한 시작 글이 할 일에 붙고 「지금 하기」 가 그 글로 새 사용자 메시지를 보내는지 본다(docs/features/connectors/card-statement/design.md 의
 * 「할 일에서 시작하기」, 「두 번 누르기 막기」). 대기 줄과 turn 은 실제로 돌고 Hermes 만 대역이다.
 */
@BackendIntegrationTest
class FollowUpStartTest {

    private static final Duration WAIT_LIMIT = Duration.ofSeconds(10);
    private static final String START_TEXT = "평문-표식-7711 이번 달 명세서를 정리해 줘";
    private static final ProposalText TEXT = new ProposalText("반납일이 금요일이에요.", "Gmail", "목요일 저녁 7시에 알림을 보내 드려요.",
        "목요일 저녁 7시에 책 반납을 알려 줘");
    private static final String ASK_ANSWER = "기간을 골라 주세요.\n<ask>\n<question header=\"기간\">언제까지 볼까요?</question>\n"
        + "<option>이번 달</option>\n<option>지난달</option>\n</ask>";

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
    TestPrimaryAgents primaries;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    TurnCancellation turns;

    @Autowired
    ChatService chat;

    @Autowired
    TurnQuestions questions;

    @Autowired
    PendingMessageService pending;

    @Autowired
    PendingMessageStore pendingRows;

    @Autowired
    FollowUpService followUps;

    @Autowired
    FollowUpAgentRequests agentRequests;

    @Autowired
    FollowUpRepository rows;

    @Autowired
    FollowUpStarts starts;

    @Autowired
    FollowUpProgress progress;

    @Autowired
    EntityManagerFactory entityManagers;

    @Autowired
    TaskService tasks;

    @Autowired
    TaskRunRepository runs;

    @Autowired
    TaskRunStarter starter;

    @Autowired
    DataKeyService dataKeys;

    @Autowired
    DelegatedSubtaskRepository subtasks;

    @Autowired
    DelegatedTaskCards cards;

    @Autowired
    TestClock clock;

    @Autowired
    TrackingBackgroundTasks backgroundTasks;

    private FinishedWorkFixture fixture;
    private CurrentUser owner;
    private Agent agent;
    private Conversation room;


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    @BeforeEach
    void setUp() {
        clock.set(Instant.now());
        stub().reset();
        stub().willReturn(HermesRunResult.of("run", "session", "completed", "답", "model", "provider", TokenUsage.empty()));
        fixture = new FinishedWorkFixture(jdbc, users, agents, conversations, executions, messages);
        owner = fixture.user();
        agent = primaries.make(owner, fixture.agent(owner, "비서"));
        room = fixture.room(owner, agent, Instant.now().minus(Duration.ofDays(30)));
    }


    @AfterEach
    void tearDown() {
        stub().releaseSubmits();
    }


    @Test
    @DisplayName("예약 실행이 처음 만든 할 일 하나에만 저장한 글이 암호문으로 붙고, 실행이 끝나거나 예약 작업이 아니면 붙지 않는다")
    void attachesToFirstFollowUpOfScheduledRun() {
        AgentExecution run = scheduledRun(START_TEXT);

        assertThat(open(run, "명세서 확인")).isEqualTo(FollowUpProposalOutcome.OPENED);
        open(run, "우유 사기");

        assertThat(row("명세서 확인").startText()).isEqualTo(START_TEXT);
        assertThat(row("우유 사기").startText()).isNull();
        assertThat(jdbc.queryForObject("SELECT detail_json FROM follow_up WHERE user_id = ? AND detail_json IS NOT NULL", String.class, owner.id()))
            .startsWith("v1.").doesNotContain("평문-표식");

        jdbc.update("UPDATE task_run SET status = 'SUCCEEDED' WHERE owner_user_id = ?", owner.id());
        AgentExecution person = fixture.root(owner, agent, room, Instant.now(), null, ExecutionStatus.RUNNING);
        open(person, "택배 찾기");
        assertThat(row("택배 찾기").startText()).isNull();
        finish(run);
        finish(person);
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"제안을 받아들인 뒤 새로 만든다", "제안 둘을 받아들인다", "새로 만든 뒤 제안을 받아들인다"})
    @DisplayName("예약 실행이 할 일을 둘 남기면 제안을 받아들였든 새로 만들었든 처음 한 할 일에만 저장한 글이 붙고, 뒤에 받아들인 제안의 글은 그대로다")
    void attachesOnceEvenWhenRunAcceptsProposal(String how) {
        String proposed = "책 반납을 다시 알려 드릴까요?";
        String other = "보험 서류를 정리해 드릴까요?";
        proposal();
        if (how.startsWith("제안 둘")) {
            AgentExecution past = fixture.root(owner, agent, room, Instant.now(), Instant.now(), ExecutionStatus.SUCCEEDED);
            followUps.propose(owner, room.id(), past.id(), other, null, false, TEXT);
        }
        AgentExecution run = scheduledRun(START_TEXT);
        clock.set(Instant.now());
        boolean createsFirst = how.startsWith("새로");

        assertThat(open(run, createsFirst ? other : proposed)).isEqualTo(FollowUpProposalOutcome.OPENED);
        assertThat(open(run, createsFirst ? proposed : other)).isEqualTo(FollowUpProposalOutcome.OPENED);

        assertThat(row(createsFirst ? other : proposed).startText()).as("처음 한 할 일").isEqualTo(START_TEXT);
        assertThat(row(createsFirst ? proposed : other).startText()).as("뒤에 한 할 일")
            .isEqualTo(how.startsWith("제안을") ? null : TEXT.startText());
        finish(run);
    }


    @Test
    @DisplayName("예약 작업에 저장한 글은 그 실행이 남긴 제안에 붙지 않아, 받아들여도 시작 글이 없고 누르지 못한다")
    void savedTextNeverAttachesToProposal() {
        AgentExecution run = scheduledRun(START_TEXT);
        followUps.propose(owner, room.id(), run.id(), "명세서 확인", null, false, null);
        FollowUpSnapshot proposed = row("명세서 확인");

        assertThat(proposed.status()).isEqualTo(FollowUpStatus.PROPOSED);
        assertThat(proposed.startText()).isNull();
        assertThat(proposed.proposal()).isNull();
        assertCode(() -> starts.start(owner, proposed.publicId(), true), ErrorCode.FOLLOW_UP_STATE_CONFLICT);
        assertThat(followUps.accept(owner, proposed.publicId()).startText()).isNull();
        finish(run);
    }


    @Test
    @DisplayName("사용자가 시킨 할 일이 같은 제목의 제안을 받아들이면 이번 기한과 예약 작업에 저장한 글이 비서의 것을 대신하고, 주지 않은 값은 제안의 것을 남긴다")
    void requestFillsAcceptedProposal() {
        String title = "책 반납을 다시 알려 드릴까요?";
        UUID id = proposal();
        Instant due = Instant.parse("2027-01-08T09:00:00Z");
        AgentExecution person = fixture.root(owner, agent, room, Instant.now(), null, ExecutionStatus.RUNNING);

        assertThat(agentRequests.openNow(owner, room.id(), person.id(), title, due, true)).isEqualTo(FollowUpProposalOutcome.OPENED);
        assertThat(row(title)).satisfies(kept -> {
            assertThat(kept.publicId()).isEqualTo(id);
            assertThat(kept.dueAt()).isEqualTo(due);
            assertThat(kept.waiting()).isTrue();
            assertThat(kept.startText()).as("예약 작업의 글이 없으면 제안의 글을 남긴다").isEqualTo(TEXT.startText());
        });
        finish(person);

        jdbc.update("DELETE FROM follow_up WHERE user_id = ?", owner.id());
        proposal();
        AgentExecution run = scheduledRun(START_TEXT);
        assertThat(open(run, title)).isEqualTo(FollowUpProposalOutcome.OPENED);
        assertThat(row(title).startText()).isEqualTo(START_TEXT);
        assertThat(row(title).proposal()).as("사용자가 저장한 글이라 비서가 쓴 글이라는 표시가 없다").isNull();
        finish(run);
    }


    @Test
    @DisplayName("비서의 제안은 카드에 보인 시작 글을 그대로 보내며 한 번에 받아들이고 시작하고, 보낸 메시지에 비서가 쓴 글이라는 표시가 남는다")
    void proposalAcceptsAndStartsAtOnce() {
        UUID id = proposal();
        FollowUpSnapshot shown = row("책 반납을 다시 알려 드릴까요?");
        assertThat(shown.startText()).isEqualTo(TEXT.startText());
        assertThat(shown.proposal().offer()).isEqualTo(TEXT.offer());

        assertThat(starts.start(owner, id, true)).isEqualTo(new FollowUpStart(true, room.publicId()));
        awaitSent(1);

        assertThat(userTexts()).containsExactly(TEXT.startText());
        FollowUpSnapshot opened = row("책 반납을 다시 알려 드릴까요?");
        assertThat(opened.status()).isEqualTo(FollowUpStatus.OPEN);
        assertThat(opened.proposal()).as("시작 표시를 적어도 카드 글이 남는다").isNotNull();
        assertThat(sent().getLast().sentParts().resumes()).singleElement().satisfies(ref -> assertThat(ref.proposed()).isTrue());
        assertThat(questions.outsideTextArrived(room.id(), null)).as("비서가 쓴 글은 바깥 글처럼 본다").isTrue();
        AgentExecution run = executions.findByConversationIdAndQuestionMessageId(room.id(), sent().getLast().id()).getFirst();
        assertThat(questions.questionOf(run.id(), owner.id())).as("사람이 시작한 실행이다").contains(TEXT.startText());
        assertThat(questions.saidByUser(run.id(), owner.id())).as("사용자의 말은 아니다").isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM decision_feedback_event WHERE user_id = ? AND event_type = 'ACCEPTED'", Long.class, owner.id()))
            .isEqualTo(1);
    }


    @Test
    @DisplayName("다른 기기에 남은 제안 카드로 다시 눌러도, 일이 도는 동안은 그 대화로 가고 끝난 뒤에는 409 라 같은 일을 다시 시작하지 않는다")
    void staleProposalCardNeverRestarts() {
        UUID id = proposal();
        stub().holdSubmits();
        assertThat(starts.start(owner, id, true).started()).isTrue();
        awaitUntil("시작 글의 제출", () -> !stub().received().isEmpty());
        assertThat(starts.start(owner, id, true)).as("도는 중").isEqualTo(new FollowUpStart(false, room.publicId()));
        stub().releaseSubmits();
        awaitSent(1);

        assertCode(() -> starts.start(owner, id, true), ErrorCode.FOLLOW_UP_STATE_CONFLICT);

        assertThat(userTexts()).containsExactly(TEXT.startText());
        assertThat(starts.start(owner, id, false).started()).as("챙기는 할 일의 「지금 하기」 는 다시 시작한다").isTrue();
        awaitSent(2);
    }


    @Test
    @DisplayName("받아들이지 않은 제안을 챙기는 할 일로 보고 눌렀다는 요청은 409 이고 제안 그대로 남는다")
    void proposalNeedsProposalPress() {
        UUID id = proposal();

        assertCode(() -> starts.start(owner, id, false), ErrorCode.FOLLOW_UP_STATE_CONFLICT);

        assertThat(row("책 반납을 다시 알려 드릴까요?").status()).isEqualTo(FollowUpStatus.PROPOSED);
        assertThat(userTexts()).isEmpty();
    }


    @Test
    @DisplayName("사용자가 예약 작업에 저장한 글로 시작한 일은 사용자가 쓴 글이라 바깥 글로 보지 않는다")
    void savedTextIsNotOutsideText() {
        AgentExecution run = startedRun(startable());

        assertThat(questions.outsideTextArrived(room.id(), null)).isFalse();
        assertThat(questions.saidByUser(run.id(), owner.id())).contains(START_TEXT);
    }


    @Test
    @DisplayName("거절했거나 만료된 제안은 누르지 못하고 아무 글도 보내지 않는다")
    void refusesRejectedAndExpiredProposal() {
        UUID rejected = proposal();
        followUps.reject(owner, rejected);
        assertCode(() -> starts.start(owner, rejected, true), ErrorCode.FOLLOW_UP_STATE_CONFLICT);

        jdbc.update("DELETE FROM follow_up WHERE user_id = ?", owner.id());
        UUID expired = proposal();
        jdbc.update("UPDATE follow_up SET expires_at = created_at, open_marker = NULL WHERE public_id = ?", FinishedWorkFixture.bytes(expired));
        // 만든 시각은 데이터베이스가 반올림한다. 멈춘 시계를 옮겨 이미 지난 시각으로 만든다
        clock.set(clock.instant().plusSeconds(1));
        assertCode(() -> starts.start(owner, expired, true), ErrorCode.FOLLOW_UP_STATE_CONFLICT);
        assertThat(userTexts()).isEmpty();
    }


    @Test
    @DisplayName("제안을 눌렀는데 대기 줄이 가득 차면 받아들이기도 되돌아가 제안 그대로 남고, 자리가 나면 시작한다")
    void fullQueueKeepsProposal() {
        UUID id = proposal();
        for (int index = 0; index < 5; index++) {
            PendingQueueFixtures.queue(pendingRows, room.id(), "글 " + index, true, Instant.now());
        }

        assertCode(() -> starts.start(owner, id, true), ErrorCode.PENDING_QUEUE_FULL);

        assertThat(row("책 반납을 다시 알려 드릴까요?").status()).isEqualTo(FollowUpStatus.PROPOSED);
        PendingQueueFixtures.clearAll(jdbc);
        assertThat(starts.start(owner, id, true).started()).isTrue();
        awaitSent(1);
    }


    @Test
    @DisplayName("예약 실행의 대화가 바깥 글을 읽었어도 글이 붙고, 누르면 그 글 그대로 새 사용자 메시지로 들어가 보기 전용이 아닌 실행이 돈다")
    void startsAsNewUserMessage() {
        AgentExecution run = scheduledRun(START_TEXT);
        jdbc.update("UPDATE agent_execution SET external_read_at = ? WHERE id = ?", Timestamp.from(Instant.now()), run.id());
        open(run, "명세서 확인");
        finish(run);

        FollowUpStart started = starts.start(owner, row("명세서 확인").publicId(), false);
        awaitSent(1);

        assertThat(started).isEqualTo(new FollowUpStart(true, room.publicId()));
        assertThat(userTexts()).containsExactly(START_TEXT);
        assertThat(stub().received().getLast().input())
            .as("비서가 일을 마친 뒤 끝낼 할 일을 안다")
            .contains(START_TEXT, "[할 일에서 시작한 일]", "follow-up:" + row("명세서 확인").publicId(), "follow_up_done")
            .doesNotContain("[멈춘 일 기록]");
        AgentExecution opened = executions.findAll().stream()
            .filter(execution -> sent().getLast().id().equals(execution.questionMessageId())).findFirst().orElseThrow();
        assertThat(jdbc.queryForMap("SELECT unattended, view_only, from_unattended_work FROM agent_execution WHERE id = ?", opened.id()).values())
            .as("사람이 없는 실행, 보기 전용, 무인 출처 표시").allMatch(FollowUpStartTest::unset);
    }


    @Test
    @DisplayName("예약 작업이 실제로 때가 되면 도는 동안 만든 할 일에 글이 붙고, 예약 실행은 그 글을 보내지 않는다")
    void scheduledTurnLeavesOnlyFollowUp() {
        Task task = task(START_TEXT);
        Instant now = Instant.now();
        TaskRun queued = runs.save(TaskRun.queued(task.id(), owner.id(), now.minusSeconds(60), now));
        stub().holdSubmits();
        starter.startQueued(now);
        awaitUntil("예약 turn 의 제출", () -> !stub().received().isEmpty());

        Long rootId = runs.findById(queued.id()).orElseThrow().executionId();
        assertThat(rootId).as("도는 발화의 루트 실행").isNotNull();
        open(executions.findById(rootId).orElseThrow(), "명세서 확인");
        stub().releaseSubmits();
        awaitUntil("발화의 끝", () -> runs.findById(queued.id()).orElseThrow().status() == TaskRunStatus.SUCCEEDED);
        awaitIdle();

        assertThat(runs.findById(queued.id()).orElseThrow().executionId()).isEqualTo(rootId);
        assertThat(row("명세서 확인").startText()).isEqualTo(START_TEXT);
        assertThat(stub().received()).hasSize(1);
        assertThat(userTexts()).doesNotContain(START_TEXT);
    }


    @Test
    @DisplayName("다른 할 일로 옮긴 암호문은 열리지 않아 글이 보이지 않고 시작하지 못한다")
    void movedCiphertextNeverOpens() {
        AgentExecution run = scheduledRun(START_TEXT);
        open(run, "명세서 확인");
        open(run, "우유 사기");
        finish(run);
        UUID other = row("우유 사기").publicId();
        var sealed = jdbc.queryForMap("SELECT detail_json, detail_key_id FROM follow_up WHERE user_id = ? AND detail_json IS NOT NULL", owner.id());
        jdbc.update("UPDATE follow_up SET detail_json = ?, detail_key_id = ? WHERE public_id = ?",
            sealed.get("detail_json"), sealed.get("detail_key_id"), FinishedWorkFixture.bytes(other));
        dataKeys.forgetCachedKeys();

        assertThat(row("우유 사기").startText()).isNull();
        assertCode(() -> starts.start(owner, other, false), ErrorCode.FOLLOW_UP_STATE_CONFLICT);
        assertThat(userTexts()).isEmpty();
    }


    @Test
    @DisplayName("없는 할 일과 다른 사용자의 할 일은 찾지 못하고, 끝낸 할 일은 시작하지 못한다")
    void refusesMissingForeignAndClosed() {
        UUID id = startable();
        CurrentUser stranger = fixture.user();

        assertCode(() -> starts.start(owner, UUID.randomUUID(), false), ErrorCode.FOLLOW_UP_NOT_FOUND);
        assertCode(() -> starts.start(stranger, id, false), ErrorCode.FOLLOW_UP_NOT_FOUND);
        followUps.done(owner, id);
        assertCode(() -> starts.start(owner, id, false), ErrorCode.FOLLOW_UP_STATE_CONFLICT);
        assertThat(userTexts()).isEmpty();
    }


    @ParameterizedTest(name = "비서의 제안={0}")
    @ValueSource(booleans = {false, true})
    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @DisplayName("같은 할 일이나 제안을 동시에 두 번 눌러도 시작은 한 번이고 메시지는 하나다")
    void concurrentPressesSendOnce(boolean proposed) throws Exception {
        UUID id = proposed ? proposal() : startable();
        stub().holdSubmits();
        CountDownLatch ready = new CountDownLatch(2);

        List<FollowUpStart> answers = together(() -> {
            ready.countDown();
            assertThat(ready.await(WAIT_LIMIT.toSeconds(), TimeUnit.SECONDS)).isTrue();
            return starts.start(owner, id, proposed);
        });
        awaitUntil("시작 글의 제출", () -> !stub().received().isEmpty());

        assertThat(answers).extracting(FollowUpStart::started).containsExactlyInAnyOrder(true, false);
        assertThat(answers).extracting(FollowUpStart::conversationId).containsOnly(room.publicId());
        stub().releaseSubmits();
        awaitIdle();
        assertThat(userTexts()).containsExactly(proposed ? TEXT.startText() : START_TEXT);
        assertThat(pendingRows.read(room.id()).items()).isEmpty();
    }


    @Test
    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @DisplayName("한 예약 실행이 할 일 둘을 동시에 적어도 글은 하나에만 붙는다")
    void concurrentOpensAttachOnce() throws Exception {
        AgentExecution run = scheduledRun(START_TEXT);
        CountDownLatch ready = new CountDownLatch(2);

        together(() -> {
            ready.countDown();
            assertThat(ready.await(WAIT_LIMIT.toSeconds(), TimeUnit.SECONDS)).isTrue();
            return open(run, "할 일 " + UUID.randomUUID());
        });

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM follow_up WHERE user_id = ?", Long.class, owner.id())).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM follow_up WHERE user_id = ? AND detail_json IS NOT NULL", Long.class, owner.id()))
            .isEqualTo(1);
        finish(run);
    }


    @Test
    @DisplayName("답이 도는 중에 두 번 눌러도 대기 글은 하나이고 도는 turn 에 끼워 넣지 않으며, 그 답이 끝난 뒤 새 메시지로 보낸다")
    void queuesOnceWhileBusy() {
        UUID id = startable();
        stub().holdSubmits();
        Thread running = Thread.ofVirtual().start(() -> chat.stream(owner, room.id(), "다른 질문", null, event -> {
        }));
        awaitUntil("앞 turn 의 제출", () -> !stub().received().isEmpty());

        assertThat(starts.start(owner, id, false).started()).isTrue();
        assertThat(starts.start(owner, id, false).started()).isFalse();

        assertThat(pendingRows.read(room.id()).items()).singleElement().satisfies(item -> {
            assertThat(item.content()).isEqualTo(START_TEXT);
            assertThat(item.holdsTurn()).as("판단이나 끼워 넣기를 기다리지 않는다").isFalse();
        });
        stub().releaseSubmits();
        awaitUntil("앞 turn 의 끝", () -> !running.isAlive());
        awaitSent(2);
        assertThat(userTexts()).containsExactly("다른 질문", START_TEXT);
        assertThat(sent()).noneMatch(message -> message.steerState() != null);
        assertThat(stub().received().getFirst().input()).doesNotContain(START_TEXT);
    }


    @ParameterizedTest(name = "중복 완료 요청 뒤 답 실행이 {0}으로 끝난다")
    @EnumSource(value = ExecutionStatus.class, names = {"FAILED", "CANCELLED", "SUCCEEDED"})
    @DisplayName("비서의 중복 완료 요청은 답을 저장해야 한 번만 끝나고 실패하거나 취소하면 다시 고른다")
    void finishesOnlyWithSavedAnswer(ExecutionStatus outcome) {
        UUID id = startable();
        if (outcome == ExecutionStatus.FAILED) {
            stub().willFail(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "실패"));
        }
        stub().beforeAwait(() -> {
            AgentExecution run = currentRun();
            requestFinish(id, run);
            requestFinish(id, run);
            assertThat(stateOf(id)).isEqualTo(FollowUpStatus.OPEN);
            assertThat(successes(id)).isZero();
            if (outcome == ExecutionStatus.CANCELLED) {
                chat.stop(owner, run.id());
            }
        });

        AgentExecution run = startedRun(id);

        assertThat(run.status()).isEqualTo(outcome);
        boolean success = outcome == ExecutionStatus.SUCCEEDED;
        assertThat(stateOf(id)).isEqualTo(success ? FollowUpStatus.DONE : FollowUpStatus.OPEN);
        assertThat(successes(id)).isEqualTo(success ? 1 : 0);
        assertThat(userTexts()).containsExactly(START_TEXT);
        if (!success) {
            stub().reset();
            stub().willReturn(HermesRunResult.of("next", "session", "completed", "다음 답", "model", "provider", TokenUsage.empty()));
            assertThat(starts.start(owner, id, false).started()).isTrue();
            awaitSent(2);
            assertThat(currentRun().status()).isEqualTo(ExecutionStatus.SUCCEEDED);
            assertThat(stateOf(id)).isEqualTo(FollowUpStatus.OPEN);
            assertThat(successes(id)).isZero();
        }
    }


    @ParameterizedTest(name = "사용자가 답을 기다리다 직접 완료했는가 {0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("답을 쓰는 사이 사용자가 직접 끝내거나 하지 않기를 누르면 즉시 닫고 뒤의 답이 덮지 않는다")
    void keepsManualChoice(boolean done) {
        UUID id = startable();
        FollowUpStatus expected = done ? FollowUpStatus.DONE : FollowUpStatus.DROPPED;
        stub().beforeAwait(() -> {
            requestFinish(id, currentRun());
            if (done) {
                followUps.done(owner, id);
            } else {
                followUps.drop(owner, id);
            }
            assertThat(stateOf(id)).isEqualTo(expected);
        });

        assertThat(startedRun(id).status()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(stateOf(id)).isEqualTo(expected);
        assertThat(successes(id)).isEqualTo(done ? 1 : 0);
    }


    private AgentExecution currentRun() {
        return executions.findByConversationIdAndQuestionMessageId(room.id(), sent().getLast().id()).getFirst();
    }


    private void requestFinish(UUID id, AgentExecution run) {
        assertThat(agentRequests.finish(owner, id.toString(), run.id(), FollowUpFinish.Source.DIRECT).status()).isEqualTo(FollowUpFinish.Status.REQUESTED);
    }


    private FollowUpStatus stateOf(UUID id) {
        return rows.findByPublicIdAndUserId(id, owner.id()).orElseThrow().status();
    }


    private int successes(UUID id) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM decision_feedback_event WHERE user_id = ? AND subject_key = ? AND event_type = 'EXECUTION_SUCCEEDED'",
            Integer.class, owner.id(), "follow_up:" + id);
    }


    @Test
    @DisplayName("보낸 글의 실행이 끝나지 않았으면 이미 시작했다고 답하고, 끝났는데 할 일이 열려 있으면 다시 시작한다")
    void restartsAfterRunEnds() {
        UUID id = startable();
        stub().holdSubmits();
        starts.start(owner, id, false);
        awaitUntil("시작 글의 제출", () -> !stub().received().isEmpty());

        assertThat(starts.start(owner, id, false).started()).isFalse();
        stub().releaseSubmits();
        awaitSent(1);
        assertThat(starts.start(owner, id, false).started()).isTrue();
        awaitSent(2);

        assertThat(userTexts()).containsExactly(START_TEXT, START_TEXT);
    }


    @Test
    @DisplayName("시작한 일이 로그인 카드를 띄우고 끝났으면 다시 눌러도 보내지 않고, 카드가 만료되면 다시 시작한다")
    void waitsForLoginCard() {
        UUID id = startable();
        AgentExecution run = startedRun(id);
        UUID card = fixture.handoff(run, Instant.now(), null, null);

        assertThat(starts.start(owner, id, false)).isEqualTo(new FollowUpStart(false, room.publicId()));
        assertThat(userTexts()).containsExactly(START_TEXT);

        closeCard(card, "LOGIN_EXPIRED");
        assertThat(starts.start(owner, id, false).started()).isTrue();
        awaitSent(2);
    }


    @Test
    @DisplayName("로그인 뒤 서버가 이어 간 실행이 돌거나 그 실행이 다시 카드를 띄웠으면 보내지 않고, 그 뒤의 관계없는 질문이 띄운 카드는 막지 않는다")
    void followsContinuationAfterLogin() {
        UUID id = startable();
        AgentExecution run = startedRun(id);
        Instant closedAt = Instant.now();
        fixture.handoff(run, closedAt, closedAt, "DONE");
        AgentExecution continued = fixture.root(owner, agent, room, closedAt.plusMillis(5), null, ExecutionStatus.RUNNING);
        ask(continued, sent().getLast());

        assertThat(starts.start(owner, id, false).started()).as("이어 간 실행이 돈다").isFalse();
        finish(continued);
        UUID second = fixture.handoff(continued, Instant.now(), null, null);
        assertThat(starts.start(owner, id, false).started()).as("이어 간 실행이 다시 띄운 카드").isFalse();
        closeCard(second, "STOPPED");
        AgentExecution unrelated = fixture.root(owner, agent, room, closedAt.plusMillis(20), null, ExecutionStatus.SUCCEEDED);
        ask(unrelated, fixture.said(room, owner, "관계없는 질문", Instant.now()));
        fixture.handoff(unrelated, Instant.now(), null, null);

        assertThat(starts.start(owner, id, false).started()).as("관계없는 질문의 카드").isTrue();
        awaitSent(3);
    }


    @Test
    @DisplayName("맡긴 일이 실패해 결과를 전한 답이 새 일을 맡겼으면, 그 일이 끝날 때까지 보내지 않는다")
    void followsAnswerOfFailedWork() {
        UUID id = startable();
        AgentExecution run = startedRun(id);
        Instant longAgo = Instant.now().minusSeconds(120);
        Long failed = work(run, "FAILED", longAgo);
        AgentExecution answer = fixture.root(owner, agent, room, Instant.now(), Instant.now(), ExecutionStatus.SUCCEEDED);
        delivered(failed, answer);
        Long again = work(answer, "RUNNING", Instant.now());

        assertThat(starts.start(owner, id, false).started()).as("결과 답이 다시 맡긴 일").isFalse();
        end(again, "STOPPED");
        assertThat(starts.start(owner, id, false).started()).isTrue();
        awaitSent(2);
    }


    @ParameterizedTest
    @ValueSource(strings = {"DONE", "DONE_UNCONFIRMED"})
    @DisplayName("로그인 카드를 마치거나 확인하지 못한 채 닫고 서버가 이어 갈 실행을 만들기 전이면 보내지 않고, 이어 가지 않았으면 다시 시작한다")
    void waitsForContinuationToStart(String outcome) {
        UUID id = startable();
        AgentExecution run = startedRun(id);
        Instant closedAt = Instant.now();
        fixture.handoff(run, closedAt, closedAt, outcome);
        TurnHandle handle = turns.open(owner.id(), room.id());
        try {
            assertThat(starts.start(owner, id, false).started()).as("이어 갈 실행 줄이 아직 없다").isFalse();
        } finally {
            turns.close(handle);
        }
        assertThat(starts.start(owner, id, false).started()).isTrue();
        awaitSent(2);
    }


    @ParameterizedTest
    @ValueSource(strings = {"DONE", "DONE_UNCONFIRMED"})
    @DisplayName("결과를 전한 답의 로그인 카드를 마치거나 확인하지 못한 채 이어 간 실행이 돌면 보내지 않고, 끝나면 다시 시작한다")
    void followsContinuationOfDeliveredAnswer(String outcome) {
        UUID id = startable();
        AgentExecution run = startedRun(id);
        Long failed = work(run, "FAILED", Instant.now().minusSeconds(120));
        AgentExecution answer = fixture.root(owner, agent, room, Instant.now(), Instant.now(), ExecutionStatus.SUCCEEDED);
        delivered(failed, answer);
        Instant closedAt = Instant.now();
        fixture.handoff(answer, closedAt, closedAt, outcome);
        AgentExecution continued = fixture.root(owner, agent, room, closedAt.plusMillis(5), null, ExecutionStatus.RUNNING);

        assertThat(starts.start(owner, id, false).started()).as("질문이 붙지 않은 이어 간 실행이 돈다").isFalse();
        finish(continued);
        assertThat(starts.start(owner, id, false).started()).isTrue();
        awaitSent(2);
    }


    @Test
    @DisplayName("카드 없이 빨리 끝난 일의 결과를 아직 전하지 않았거나 전하는 중이거나 그 답이 띄운 로그인 카드가 열려 있으면 보내지 않는다")
    void followsAnswerOfQuickWork() {
        UUID id = startable();
        AgentExecution run = startedRun(id);
        Long quick = work(run, "SUCCEEDED", Instant.now());
        AgentExecution child = fixture.delegation(run, agent, Instant.now(), Instant.now(), ExecutionStatus.SUCCEEDED);
        jdbc.update("UPDATE agent_execution SET subtask_id = ? WHERE id = ?", quick, child.id());
        assertThat(cards.cards(owner, room.id()).cards()).as("빨리 끝난 일은 카드가 없다").isEmpty();
        assertThat(starts.start(owner, id, false).started()).as("일은 끝났고 전달 기록이 아직 없다").isFalse();
        assertThat(sent()).as("다시 보내지 않는다").hasSize(1);
        AgentExecution answer = fixture.root(owner, agent, room, Instant.now(), Instant.now(), ExecutionStatus.SUCCEEDED);
        delivered(quick, answer);
        jdbc.update("UPDATE agent_execution SET result_delivered_at = ? WHERE id = ?", Timestamp.from(Instant.now()), child.id());
        jdbc.update("UPDATE result_delivery SET status = 'DELIVERING' WHERE work_id = ?", quick);
        assertThat(starts.start(owner, id, false).started()).as("결과를 전하는 중").isFalse();
        jdbc.update("UPDATE result_delivery SET status = 'DELIVERED' WHERE work_id = ?", quick);
        UUID card = fixture.handoff(answer, Instant.now(), null, null);

        assertThat(starts.start(owner, id, false).started()).as("결과 답의 로그인 카드").isFalse();
        closeCard(card, "LOGIN_EXPIRED");
        assertThat(starts.start(owner, id, false).started()).isTrue();
        awaitSent(2);
    }


    @Test
    @DisplayName("맡긴 지 얼마 안 된 하위 작업이 브라우저 차례를 기다리면 보내지 않고, 끝나면 다시 시작한다")
    void waitsForBrowserTurn() {
        UUID id = startable();
        AgentExecution run = startedRun(id);
        Long waiting = work(run, "BROWSER_WAIT", Instant.now());
        assertThat(cards.cards(owner, room.id()).cards()).as("아직 카드가 없다").isEmpty();

        assertThat(starts.start(owner, id, false).started()).isFalse();
        end(waiting, "STOPPED");
        assertThat(starts.start(owner, id, false).started()).isTrue();
        awaitSent(2);
    }


    @Test
    @DisplayName("답은 끝났지만 맡긴 실행이 돌거나 하위 작업이 차례를 기다리면 보내지 않고, 끝나면 다시 시작한다")
    void waitsForDelegatedWork() {
        UUID id = startable();
        AgentExecution run = startedRun(id);
        AgentExecution child = fixture.delegation(run, agent, Instant.now(), null, ExecutionStatus.RUNNING);

        assertThat(starts.start(owner, id, false).started()).as("맡긴 실행이 돈다").isFalse();
        jdbc.update("UPDATE agent_execution SET status = 'CANCELLED', finished_at = started_at WHERE id = ?", child.id());
        DelegatedSubtask queued = subtasks.save(DelegatedSubtask.waiting(null, 0, "start-" + UUID.randomUUID(), owner.id(), room.id(), run.id(),
            null, agent.id(), "명세서 찾기", "명세서를 찾는다", List.of(), "fos-" + UUID.randomUUID(), null, Instant.now()));
        jdbc.update("UPDATE delegated_subtask SET work_id = id WHERE id = ?", queued.id());
        assertThat(starts.start(owner, id, false).started()).as("차례를 기다리는 하위 작업").isFalse();
        jdbc.update("UPDATE delegated_subtask SET status = 'STOPPED', work_stopped_at = ? WHERE id = ?", Timestamp.from(Instant.now()), queued.id());

        assertThat(starts.start(owner, id, false).started()).isTrue();
        awaitSent(2);
    }


    @Test
    @DisplayName("시작한 일의 답이 선택 카드로 물으면 보내지 않고, 그 뒤에 다른 글을 보냈으면 다시 시작한다")
    void waitsForAnswerToChoiceCard() {
        UUID id = startable();
        stub().willReturn(HermesRunResult.of("run", "session", "completed", ASK_ANSWER, "model", "provider", TokenUsage.empty()));
        startedRun(id);

        assertThat(starts.start(owner, id, false).started()).isFalse();
        assertThat(userTexts()).containsExactly(START_TEXT);

        fixture.said(room, owner, "그건 됐어", Instant.now());
        assertThat(starts.start(owner, id, false).started()).isTrue();
        awaitSent(3);
    }


    @Test
    @DisplayName("선택 카드에 답해 이어 간 실행이 돌거나 로그인 카드를 띄웠으면 보내지 않고, 그 일이 끝나면 다시 시작한다")
    void followsRunOfChoiceAnswer() {
        UUID id = startable();
        stub().willReturn(HermesRunResult.of("run", "session", "completed", ASK_ANSWER, "model", "provider", TokenUsage.empty()));
        startedRun(id);
        AgentExecution answered = fixture.root(owner, agent, room, Instant.now(), null, ExecutionStatus.RUNNING);
        ask(answered, fixture.said(room, owner, "기간: 이번 달", Instant.now()));

        assertThat(starts.start(owner, id, false).started()).as("카드에 답해 이어 간 실행이 돈다").isFalse();
        finish(answered);
        UUID card = fixture.handoff(answered, Instant.now(), null, null);
        assertThat(starts.start(owner, id, false).started()).as("이어 간 실행이 띄운 로그인 카드").isFalse();
        assertThat(userTexts()).containsExactly(START_TEXT, "기간: 이번 달");

        closeCard(card, "STOPPED");
        assertThat(starts.start(owner, id, false).started()).as("이어 간 일이 끝났다").isTrue();
        awaitSent(3);
    }


    @Test
    @DisplayName("선택 카드가 든 답에 답장해 자기 말로 답했어도, 그 글로 이어 간 실행이 돌면 보내지 않는다")
    void followsRunOfQuotedReply() {
        UUID id = startable();
        stub().willReturn(HermesRunResult.of("run", "session", "completed", ASK_ANSWER, "model", "provider", TokenUsage.empty()));
        AgentExecution run = startedRun(id);
        Long answer = jdbc.queryForObject("SELECT id FROM chat_message WHERE execution_id = ? AND role = 'ASSISTANT'", Long.class, run.id());
        ChatMessage reply = fixture.said(room, owner, "지난달까지 다 봐 줘", Instant.now());
        jdbc.update("UPDATE chat_message SET reply_message_id = ? WHERE id = ?", answer, reply.id());
        AgentExecution answered = fixture.root(owner, agent, room, Instant.now(), null, ExecutionStatus.RUNNING);
        ask(answered, reply);

        assertThat(starts.start(owner, id, false).started()).isFalse();
        finish(answered);
        assertThat(starts.start(owner, id, false).started()).isTrue();
        awaitSent(3);
    }


    @Test
    @DisplayName("선택 카드 뒤에 카드와 관계없는 글을 보냈으면, 그 글의 실행이 돌아도 지나간 것으로 보고 다시 시작한다")
    void ignoresRunOfUnrelatedMessageAfterChoice() {
        UUID id = startable();
        stub().willReturn(HermesRunResult.of("run", "session", "completed", ASK_ANSWER, "model", "provider", TokenUsage.empty()));
        startedRun(id);
        AgentExecution unrelated = fixture.root(owner, agent, room, Instant.now(), null, ExecutionStatus.RUNNING);
        ask(unrelated, fixture.said(room, owner, "오늘 날씨 어때?", Instant.now()));

        assertThat(starts.start(owner, id, false).started()).isTrue();
        awaitSent(3);
    }


    @Test
    @DisplayName("다른 일이 띄운 로그인 카드는 다시 시작하는 것을 막지 않는다")
    void ignoresCardsOfOtherWork() {
        UUID id = startable();
        AgentExecution other = fixture.root(owner, agent, room, Instant.now().minusSeconds(60), Instant.now().minusSeconds(50), ExecutionStatus.SUCCEEDED);
        fixture.handoff(other, Instant.now().minusSeconds(50), null, null);
        startedRun(id);

        assertThat(starts.start(owner, id, false).started()).isTrue();
        awaitSent(2);
    }


    @Test
    @DisplayName("대기 말풍선을 취소하면 시작 표시가 지워져 다시 누르면 새로 시작한다")
    void cancelAllowsRestart() {
        UUID id = startable();
        PendingQueueFixtures.queue(pendingRows, room.id(), "멈춰 둔 글", true, Instant.now());

        assertThat(starts.start(owner, id, false).started()).isTrue();
        String marked = detail();
        assertThat(starts.start(owner, id, false).started()).isFalse();
        pending.cancel(owner, room.id(), queued().getLast().id());

        assertThat(detail()).as("취소하면 표시를 다시 적는다").isNotEqualTo(marked);
        assertThat(starts.start(owner, id, false).started()).isTrue();
        assertThat(queued()).extracting(PendingMessage::content).containsExactly("멈춰 둔 글", START_TEXT);
    }


    @Test
    @DisplayName("대기 글과 보낸 메시지가 모두 없어졌으면 표시가 남아 있어도 다시 시작한다")
    void restartsWhenConversationWasCleared() {
        UUID id = startable();
        PendingQueueFixtures.queue(pendingRows, room.id(), "멈춰 둔 글", true, Instant.now());
        starts.start(owner, id, false);
        PendingQueueFixtures.clearAll(jdbc);

        assertThat(starts.start(owner, id, false).started()).isTrue();
        awaitSent(1);
        assertThat(userTexts()).containsExactly(START_TEXT);
    }


    @Test
    @DisplayName("대기 줄이 가득 차면 그 오류이고 시작 표시가 남지 않아, 자리가 나면 시작한다")
    void fullQueueLeavesNoMark() {
        UUID id = startable();
        for (int index = 0; index < 5; index++) {
            PendingQueueFixtures.queue(pendingRows, room.id(), "글 " + index, true, Instant.now());
        }
        String before = detail();

        assertCode(() -> starts.start(owner, id, false), ErrorCode.PENDING_QUEUE_FULL);

        assertThat(detail()).isEqualTo(before);
        assertThat(queued()).extracting(PendingMessage::content).doesNotContain(START_TEXT);
        PendingQueueFixtures.clearAll(jdbc);
        assertThat(starts.start(owner, id, false).started()).isTrue();
        awaitSent(1);
    }


    @Test
    @DisplayName("지금 하기를 누르면 대기하거나 도는 동안 그 대화로 진행 중이라고 읽히고, 마치지 못하고 끝나면 표시가 사라져 다시 고를 수 있다")
    void showsRunningOnlyWhileWorkIsLeft() {
        UUID id = startable();
        assertThat(running(id)).as("누르기 전").isNull();
        stub().holdSubmits();
        starts.start(owner, id, false);
        awaitUntil("시작 글의 제출", () -> !stub().received().isEmpty());

        assertThat(running(id)).as("도는 실행").isEqualTo(room.publicId());
        assertThat(progress.of(fixture.user(), List.of(id))).as("다른 사용자").isEmpty();
        stub().releaseSubmits();
        awaitSent(1);
        assertThat(running(id)).as("마치지 못하고 끝남").isNull();
        assertThat(row("명세서 확인").status()).isEqualTo(FollowUpStatus.OPEN);

        AgentExecution run = executions.findByConversationIdAndQuestionMessageId(room.id(), sent().getLast().id()).getFirst();
        UUID card = fixture.handoff(run, Instant.now(), null, null);
        assertThat(running(id)).as("열린 로그인 카드").isEqualTo(room.publicId());
        followUps.drop(owner, id);
        assertThat(running(id)).as("닫은 할 일").isNull();
        closeCard(card, "STOPPED");
    }


    @Test
    @DisplayName("대기 글도 진행 중이고, 여러 할 일의 진행을 한 번에 읽어도 할 일마다 자기 일만 보며 조회 수가 할 일 수만큼 늘지 않는다")
    void readsProgressOfManyFollowUpsAtOnce() {
        UUID ended = startable();
        startedRun(ended);
        UUID carded = startedOther("카드가 남은 일");
        fixture.handoff(executions.findByConversationIdAndQuestionMessageId(room.id(), sent().getLast().id()).getFirst(), Instant.now(), null, null);
        PendingQueueFixtures.queue(pendingRows, room.id(), "멈춰 둔 글", true, Instant.now());
        UUID queued = userFollowUp("기다리는 일");
        starts.redirect(owner, queued, false, "내일 해 줘");

        assertThat(progress.of(owner, List.of(ended, carded, queued))).containsOnlyKeys(carded, queued).containsValue(room.publicId());

        long one = queries(() -> progress.of(owner, List.of(ended)));
        List<UUID> many = new ArrayList<>(List.of(ended));
        PendingQueueFixtures.clearAll(jdbc);
        for (int index = 0; index < 4; index++) {
            many.add(startedOther("끝난 일 " + index));
        }
        assertThat(queries(() -> assertThat(progress.of(owner, many)).isEmpty())).as("할 일 다섯").isLessThanOrEqualTo(one);
    }


    @Test
    @DisplayName("다르게 하기는 할 일의 글과 사용자가 적은 글을 함께 보내고, 사용자가 적은 글만 직접 한 말로 센다")
    void redirectSendsSubjectAndDirection() {
        UUID id = startable();

        assertThat(starts.redirect(owner, id, false, "  메일 말고 문자를 확인해 줘  ")).isEqualTo(new FollowUpStart(true, room.publicId()));
        awaitSent(1);

        ChatMessage said = sent().getLast();
        assertThat(said.content()).contains("명세서 확인", START_TEXT).endsWith("\n\n메일 말고 문자를 확인해 줘");
        assertThat(said.typed()).containsExactly("메일 말고 문자를 확인해 줘");
        assertThat(questions.outsideTextArrived(room.id(), null)).as("비서가 쓴 제목은 바깥 글처럼 본다").isTrue();
        AgentExecution run = executions.findByConversationIdAndQuestionMessageId(room.id(), said.id()).getFirst();
        assertThat(questions.saidByUser(run.id(), owner.id())).contains("메일 말고 문자를 확인해 줘");
        assertThat(stub().received()).as("한 번의 부탁이다").hasSize(1);
        assertThat(stub().received().getLast().input()).contains("[할 일에서 시작한 일]", "사용자가 적은 방향: \"메일 말고 문자를 확인해 줘\"", "follow-up:" + id, "due_at");
        assertThat(row("명세서 확인").startText()).as("시작 글은 그대로다").isEqualTo(START_TEXT);
    }


    @Test
    @DisplayName("시작 글이 없는 할 일도 다르게 하기로 시작하고, 진행 중에는 지금 하기든 다르게 하기든 다시 눌러도 새로 보내지 않는다")
    void redirectWithoutStartTextRunsOnce() {
        UUID mine = userFollowUp("우유 사기");
        assertCode(() -> starts.start(owner, mine, false), ErrorCode.FOLLOW_UP_STATE_CONFLICT);
        stub().holdSubmits();

        assertThat(starts.redirect(owner, mine, false, "두유로 바꿔 줘").started()).isTrue();
        awaitUntil("보낸 글의 제출", () -> !stub().received().isEmpty());
        assertThat(starts.redirect(owner, mine, false, "그냥 우유로 해 줘")).isEqualTo(new FollowUpStart(false, room.publicId()));
        assertThat(running(mine)).isEqualTo(room.publicId());

        stub().releaseSubmits();
        awaitSent(1);
        assertThat(sent()).singleElement().satisfies(message -> assertThat(message.content()).contains("우유 사기").doesNotContain("그냥 우유로"));
        assertThat(questions.outsideTextArrived(room.id(), null)).as("제목도 사용자가 썼다").isFalse();
        assertCode(() -> starts.start(owner, mine, false), ErrorCode.FOLLOW_UP_STATE_CONFLICT);
        assertThat(starts.redirect(owner, mine, false, "다음 주로 미뤄 줘").started()).as("끝난 뒤에는 다시 고른다").isTrue();
        awaitSent(2);
    }


    @Test
    @DisplayName("다르게 하기로 보낸 결제 할 일의 이어 갈 상태를 확인하지 못하면 이미 결제됐을 수 있다는 사실과 주문 내역을 직접 확인하라는 안내가 들어간다")
    void redirectedPaymentTellsItMayBeDone() {
        UUID payment = userFollowUp("가게 결제 마치기");
        // 실제 결제 묶음이 없는 번호다. 이어 갈 상태를 어느 쪽으로도 확인하지 못한다.
        jdbc.update("UPDATE follow_up SET payment_action_id = 987654321 WHERE user_id = ?", owner.id());
        UUID plain = userFollowUp("우유 사기");
        FollowUpSnapshot shown = row("가게 결제 마치기");
        assertThat(shown.paymentResumable()).isFalse();
        assertThat(shown.paymentWorkEnded()).isFalse();
        assertThat(shown.paymentWorkWaiting()).isFalse();

        starts.redirect(owner, payment, false, "다른 카드로 해 줘");
        awaitSent(1);
        assertThat(stub().received().getLast().input().lines().filter(line -> line.startsWith("follow-up:" + payment + " 는 결제 할 일이고,")).toList())
            .singleElement().satisfies(line -> assertThat(line).contains("이 결제는 이미 됐을 수 있다", "이어 갈 수 있는지 확인하지 못했다",
                "버튼을 단정하지 않고", "주문 내역을 직접 확인", "follow_up_done 으로 끝내지 않는다", "새로 맡기거나 선택, 승인 카드를 열지 않는다")
                .doesNotContain("「지금 하기」", "「하지 않기」"));

        starts.redirect(owner, plain, false, "두유로 바꿔 줘");
        awaitSent(2);
        assertThat(stub().received().getLast().input()).contains("follow-up:" + plain).doesNotContain("이미 됐을 수 있다");
    }


    @Test
    @DisplayName("다르게 하던 할 일을 고쳐도 실행 중인 대화와 중복 시작 방지를 보존하고 새 시작만 다시 완료할 수 있다")
    void revisionKeepsRunningStart() {
        UUID id = startable();
        stub().holdSubmits();
        assertThat(starts.redirect(owner, id, false, "다음 주로 미뤄 줘").started()).isTrue();
        awaitUntil("보낸 글의 제출", () -> !stub().received().isEmpty());
        assertThat(running(id)).isEqualTo(room.publicId());
        AgentExecution run = currentRun();
        requestFinish(id, run);

        assertThat(agentRequests.revise(owner, id, new FollowUpPatch("다음 주에 명세서 확인", false, null, null))).isPresent();
        assertThat(running(id)).as("고친 뒤에도 기존 일이 진행 중이다").isEqualTo(room.publicId());
        assertThat(starts.start(owner, id, false)).isEqualTo(new FollowUpStart(false, room.publicId()));
        assertThat(starts.redirect(owner, id, false, "다시 해 줘")).isEqualTo(new FollowUpStart(false, room.publicId()));
        // 고치기 전에 받은 옛 완료 요청만 남긴다. 같은 시작에서 고친 뒤 새로 요청하는 완료는 별도 HTTP 검사로 본다.

        stub().releaseSubmits();
        awaitSent(1);
        assertThat(userTexts()).hasSize(1);
        assertThat(stateOf(id)).as("고치기 전의 완료 요청도 답 저장에서 닫지 않는다").isEqualTo(FollowUpStatus.OPEN);
        assertThat(successes(id)).isZero();
        assertThat(running(id)).isNull();

        stub().reset();
        stub().willReturn(HermesRunResult.of("next", "session", "completed", "다음 답", "model", "provider", TokenUsage.empty()));
        stub().beforeAwait(() -> requestFinish(id, currentRun()));
        assertThat(starts.start(owner, id, false).started()).isTrue();
        awaitSent(2);
        assertThat(stateOf(id)).isEqualTo(FollowUpStatus.DONE);
        assertThat(successes(id)).isOne();
    }


    @Test
    @DisplayName("지금 하기로 시작한 일이 진행 중이면 다르게 하기도 새로 보내지 않는다")
    void redirectWaitsForStartedWork() {
        UUID id = startable();
        stub().holdSubmits();
        starts.start(owner, id, false);
        awaitUntil("시작 글의 제출", () -> !stub().received().isEmpty());

        assertThat(starts.redirect(owner, id, false, "문자를 봐 줘").started()).isFalse();
        stub().releaseSubmits();
        awaitSent(1);

        assertThat(userTexts()).containsExactly(START_TEXT);
    }


    @Test
    @DisplayName("비서의 제안을 다르게 하면 받아들이며 시작하고, 사용자가 적어 달라고 한 제안은 받아들이기 전에는 다르게 하지 못한다")
    void redirectAcceptsOnlyAssistantProposal() {
        UUID id = proposal();
        assertCode(() -> starts.redirect(owner, id, false, "금요일에 알려 줘"), ErrorCode.FOLLOW_UP_STATE_CONFLICT);
        assertThat(starts.redirect(owner, id, true, "금요일에 알려 줘").started()).isTrue();
        awaitSent(1);
        assertThat(row("책 반납을 다시 알려 드릴까요?").status()).isEqualTo(FollowUpStatus.OPEN);

        AgentExecution run = fixture.root(owner, agent, room, Instant.now(), Instant.now(), ExecutionStatus.SUCCEEDED);
        followUps.proposeRequested(owner, room.id(), run.id(), "우산 챙기기", null, false);
        UUID requested = row("우산 챙기기").publicId();
        assertCode(() -> starts.redirect(owner, requested, true, "모자로 바꿔 줘"), ErrorCode.FOLLOW_UP_STATE_CONFLICT);
        assertThat(row("우산 챙기기").status()).isEqualTo(FollowUpStatus.PROPOSED);
    }


    @Test
    @DisplayName("적은 글이 비었거나 500자를 넘으면 400 이고, 남의 할 일은 찾지 못하며, 닫은 할 일은 다르게 하지 못한다")
    void refusesInvalidRedirect() {
        UUID id = userFollowUp("우유 사기");

        for (String wrong : new String[] {null, "  ", "가".repeat(501)}) {
            assertCode(() -> starts.redirect(owner, id, false, wrong), ErrorCode.VALIDATION_FAILED);
        }
        assertCode(() -> starts.redirect(fixture.user(), id, false, "두유로"), ErrorCode.FOLLOW_UP_NOT_FOUND);
        followUps.drop(owner, id);
        assertCode(() -> starts.redirect(owner, id, false, "두유로"), ErrorCode.FOLLOW_UP_STATE_CONFLICT);
        assertThat(userTexts()).isEmpty();
    }


    @Test
    @DisplayName("다르게 하기로 넣은 대기 말풍선을 모두 취소하면 진행 중 표시가 사라지고, 자리가 하나뿐이면 아무 글도 넣지 않는다")
    void redirectIsAllOrNothing() {
        UUID id = userFollowUp("우유 사기");
        PendingQueueFixtures.queue(pendingRows, room.id(), "멈춰 둔 글", true, Instant.now());
        starts.redirect(owner, id, false, "두유로 바꿔 줘");
        List<Long> added = queued().stream().filter(item -> item.resume() != null).map(PendingMessage::id).toList();
        assertThat(added).hasSize(2);

        pending.cancel(owner, room.id(), added.getFirst());
        assertThat(running(id)).as("사용자가 적은 글이 남았다").isEqualTo(room.publicId());
        pending.cancel(owner, room.id(), added.getLast());
        assertThat(running(id)).isNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM follow_up WHERE user_id = ? AND detail_json IS NOT NULL", Long.class, owner.id())).isZero();

        for (int index = 0; index < 3; index++) {
            PendingQueueFixtures.queue(pendingRows, room.id(), "글 " + index, true, Instant.now());
        }
        assertCode(() -> starts.redirect(owner, id, false, "두유로 바꿔 줘"), ErrorCode.PENDING_QUEUE_FULL);
        assertThat(queued()).as("할 일의 글만 남지 않는다").hasSize(4).allMatch(item -> item.resume() == null);
        assertThat(running(id)).isNull();
    }


    private UUID running(UUID id) {
        return progress.of(owner, List.of(id)).get(id);
    }


    private UUID userFollowUp(String title) {
        return followUps.create(owner, new NewFollowUp(title, null, false, null)).publicId();
    }


    /** 한 번 시작해 답이 끝난, 시작 글이 없는 할 일이다. */
    private UUID startedOther(String title) {
        int before = sent().size();
        UUID id = userFollowUp(title);
        assertThat(starts.redirect(owner, id, false, "해 줘").started()).isTrue();
        awaitSent(before + 1);
        return id;
    }


    /** 그 일을 하는 동안 데이터베이스에 보낸 문장 수다. 통계는 서버 전체를 세어 뒤에서 도는 작업의 조회가 섞이므로, 여러 번 재고 가장 적은 수를 쓴다. */
    private long queries(Runnable read) {
        return LongStream.range(0, 5).map(ignored -> queriesOnce(read)).min().orElseThrow();
    }


    private long queriesOnce(Runnable read) {
        var statistics = entityManagers.unwrap(SessionFactory.class).getStatistics();
        boolean enabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        try {
            long before = statistics.getPrepareStatementCount();
            read.run();
            return statistics.getPrepareStatementCount() - before;
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }
    }


    /** 비서가 스스로 낸, 아직 누르지 않은 제안이다. */
    private UUID proposal() {
        AgentExecution run = fixture.root(owner, agent, room, Instant.now(), Instant.now(), ExecutionStatus.SUCCEEDED);
        assertThat(followUps.propose(owner, room.id(), run.id(), "책 반납을 다시 알려 드릴까요?", null, false, TEXT)).isEqualTo(FollowUpProposalOutcome.CREATED);
        return row("책 반납을 다시 알려 드릴까요?").publicId();
    }


    /** 시작 글이 붙은 챙기는 할 일이다. 만든 예약 실행은 끝났다. */
    private UUID startable() {
        AgentExecution run = scheduledRun(START_TEXT);
        open(run, "명세서 확인");
        finish(run);
        return row("명세서 확인").publicId();
    }


    /** 한 번 눌러 보낸 글의 끝난 실행이다. */
    private AgentExecution startedRun(UUID id) {
        assertThat(starts.start(owner, id, false).started()).isTrue();
        awaitSent(1);
        return executions.findByConversationIdAndQuestionMessageId(room.id(), sent().getLast().id()).getFirst();
    }


    /** 그 실행이 맡긴 하위 작업 하나짜리 일이다. 끝 상태로 만들면 일도 함께 끝낸다. */
    private Long work(AgentExecution origin, String status, Instant queuedAt) {
        DelegatedSubtask line = subtasks.save(DelegatedSubtask.waiting(null, 0, "start-" + UUID.randomUUID(), owner.id(), room.id(), origin.id(),
            null, agent.id(), "명세서 찾기", "명세서를 찾는다", List.of(), "fos-" + UUID.randomUUID(), null, queuedAt));
        jdbc.update("UPDATE delegated_subtask SET work_id = id, created_at = ?, status = ? WHERE id = ?", Timestamp.from(queuedAt), status, line.id());
        if ("SUCCEEDED".equals(status) || "FAILED".equals(status)) {
            end(line.id(), status);
        }
        return line.id();
    }


    private void end(Long workId, String status) {
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("UPDATE delegated_subtask SET status = ?, ended_at = ?, work_finished_at = ? WHERE work_id = ?", status, now, now, workId);
    }


    /** 그 일의 결과를 전한 답이다. 결과를 전하는 실행에는 질문이 없다. */
    private void delivered(Long workId, AgentExecution answer) {
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("INSERT INTO result_delivery (conversation_id, status, attempt_count, updated_at, items_json, last_attempt_status,"
            + " last_attempt_execution_id, last_attempt_started_at, last_attempt_finished_at, work_id, created_at)"
            + " VALUES (?, 'DELIVERED', 1, ?, '{\"version\":1,\"items\":[]}', 'SUCCEEDED', ?, ?, ?, ?, ?)",
            room.id(), now, answer.id(), now, now, workId, now);
    }


    private void ask(AgentExecution run, ChatMessage question) {
        jdbc.update("UPDATE agent_execution SET question_message_id = ? WHERE id = ?", question.id(), run.id());
    }


    private void closeCard(UUID card, String outcome) {
        jdbc.update("UPDATE connector_action SET handoff_closed_at = ?, handoff_outcome = ? WHERE public_id = ?",
            Timestamp.from(Instant.now()), outcome, FinishedWorkFixture.bytes(card));
    }


    /** 도는 예약 발화의 루트 실행이다. */
    private AgentExecution scheduledRun(String startText) {
        Task task = task(startText);
        AgentExecution run = fixture.root(owner, agent, room, Instant.now(), null, ExecutionStatus.RUNNING);
        fixture.unattended(run);
        TaskRun row = runs.save(TaskRun.queued(task.id(), owner.id(), Instant.now().minusSeconds(60), Instant.now()));
        jdbc.update("UPDATE task_run SET status = 'RUNNING', execution_id = ?, conversation_id = ? WHERE id = ?", run.id(), room.id(), row.id());
        return run;
    }


    private Task task(String startText) {
        return tasks.createInConversation(owner, new TaskInput("명세서 알림", "명세서를 확인할 때가 되면 할 일을 남긴다",
            new ScheduleInput(TriggerType.CRON, "0 9 1 * *", null, null), null, null, null, null), startText, null, List.of(), InstructionSource.ASSISTANT, false).task();
    }


    private void finish(AgentExecution run) {
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", run.id());
        jdbc.update("UPDATE task_run SET status = 'SUCCEEDED' WHERE execution_id = ?", run.id());
    }


    private FollowUpProposalOutcome open(AgentExecution run, String title) {
        return agentRequests.openNow(owner, room.id(), run.id(), title, null, false);
    }


    private FollowUpSnapshot row(String title) {
        return followUps.list(owner).stream().filter(row -> title.equals(row.title())).findFirst().orElseThrow();
    }


    private String detail() {
        return jdbc.queryForObject("SELECT detail_json FROM follow_up WHERE user_id = ? AND detail_json IS NOT NULL", String.class, owner.id());
    }


    private List<PendingMessage> queued() {
        return pendingRows.read(room.id()).items();
    }


    private List<ChatMessage> sent() {
        return messages.findByConversationIdOrderByIdAsc(room.id()).stream().filter(message -> message.role() == MessageRole.USER).toList();
    }


    private List<String> userTexts() {
        return sent().stream().map(ChatMessage::content).toList();
    }


    private static boolean unset(Object value) {
        return value == null || Boolean.FALSE.equals(value) || value instanceof Number number && number.intValue() == 0;
    }


    private static <T> List<T> together(Callable<T> call) throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            List<Future<T>> futures = List.of(pool.submit(call), pool.submit(call));
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get(WAIT_LIMIT.toSeconds(), TimeUnit.SECONDS));
            }
            return results;
        }
    }


    private static void assertCode(Runnable call, ErrorCode code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(code));
    }


    private void awaitSent(int count) {
        awaitUntil("보낸 메시지 " + count + "개", () -> sent().size() >= count);
        awaitIdle();
    }


    /**
     * 기본 대화의 turn 과 그 뒤처리가 끝날 때까지 기다린다. turn 표시는 다음에 전할 결과를 찾기 전에 꺼진다. 표시만 보고 지나가면 검사가 만든 끝난 일을
     * 앞 turn 의 뒤처리가 먼저 전한다.
     */
    private void awaitIdle() {
        awaitUntil("기본 대화의 turn 종료", () -> !turns.markOf(room.id()).running());
        try {
            backgroundTasks.awaitIdle(WAIT_LIMIT);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            fail("기다리는 중에 끊겼다");
        }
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
